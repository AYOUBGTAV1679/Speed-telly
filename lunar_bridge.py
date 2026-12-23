"""EXPERIMENTAL telly-style bridge for clients where the agent can only read (Lunar).

Not the original Speed Telly logic: that needs world access we do not have here. This is a small
closed-loop controller: hop and sprint forward; in the air turn to look back at the front face of the
last block, sweep the pitch until the game's own crosshair reports that face, right-click; turn
forward again before landing. Everything it knows comes from the agent's read-only frame.
"""
from __future__ import annotations

import math
import random
import time

from mouse_look import wrap
import flat_line
import turn_keys

SIDE_FOR_YAW = {0: 3, 90: 4, 180: 2, 270: 5}   # yaw -> EnumFacing ordinal of the face pointing along travel
FORWARD_PITCH = 56.0
SWEEP_LO, SWEEP_HI, SWEEP_DEG_PER_S = 52.0, 88.0, 110.0
CLICK_COOLDOWN, CLICK_HOLD = 0.11, 0.05
TURN_SECONDS = 0.15    # ENTRY_TICKS = 3 in SprintBridge.java
MAX_SWEEP = 178.0      # TurnPath.MAX_SAMPLED_SWEEP
# Reference turn shapes from TurnPath.java of Speed Telly (DanielAtias, GPL-3.0).
TO_FORWARD = ((0, .008, .048, .150, .335, .559, .831, .974, 1),
              (0, .016, .059, .173, .351, .573, .805, .935, 1),
              (0, .042, .126, .281, .473, .695, .910, .994, 1))
TO_BLOCKS = ((0, .006, .079, .232, .514, .729, .921, .989, 1),
             (0, .027, .128, .255, .523, .772, .933, .993, 1),
             (0, .040, .149, .389, .617, .823, .960, .998, 1))


def _ramped(t, ramp):
    area, edge = 1 - ramp, min(t, 1 - t)
    if edge < ramp:
        d = (edge - ramp / math.pi * math.sin(math.pi * edge / ramp)) / (2 * area)
        return d if t < .5 else 1 - d
    return (t - ramp / 2) / area


def turn_progress(to_blocks, mix, t):
    """TurnPath.useReferenceStroke + progress(), for t in 0..1."""
    if t <= 0:
        return 0.0
    if t >= 1:
        return 1.0
    family = TO_BLOCKS if to_blocks else TO_FORWARD
    first = min(1, int(mix))
    points = [0.0, 0.0]
    for i in range(9):
        v = family[first][i] + (mix - first) * (family[first + 1][i] - family[first][i])
        points.append(.55 * v + .45 * i / 8 if to_blocks else v)
    points += [1.0, 1.0]
    while len(points) > 1:
        points = [x + (y - x) * t for x, y in zip(points, points[1:])]
    cruise = .80 if to_blocks else 0.0
    return points[0] + cruise * (_ramped(t, .075 + .015 * mix) - points[0])


def snap_heading(yaw: float) -> int:
    return int(round((yaw % 360.0) / 90.0) * 90) % 360


class LunarBridge:
    def __init__(self, frame, keys, look, heading, now=time.monotonic, log=lambda m: None, solid=None, calibrate=None):
        self.solid, self.calibrate, self.world_ok = solid, calibrate, None
        self.frame, self.keys, self.look = frame, keys, look
        self.heading = heading
        self.back = (heading + 180) % 360
        self.side = SIDE_FOR_YAW[heading]
        self.now, self.log = now, log
        self.y0 = None
        self.support_y = None
        self.placed = self.jumps = 0
        self.missing = 0
        self.last_click = -9.0
        self.release_at = None
        self.air_since = None
        self.hold_until = 0.0
        self.last_pitch = None
        self.stopped = None
        self.refused = None
        # Stages follow BridgeCycle.java: takeoff, flight, placing, landing, then rebound.
        self.stage = "TAKEOFF"
        self.lane = None
        self.line, self.line_t, self.takeoff_cell, self.side_sign = None, 0.0, None, 1
        self.jump_blocks = 0
        self.turn = None
        self.turn_keys, self.keys_phase, self.strafe = turn_keys.TurnKeys(), None, "a"

    # -- helpers
    def stop(self, reason):
        self.stopped = reason
        self.keys.release_all()
        self.log("Bridge stopped: %s (jumps=%d, blocks=%d)" % (reason, self.jumps, self.placed))
        return False

    def _aim(self, f, yaw, pitch):
        if abs(wrap(yaw - f["yaw"])) > 0.05 or abs(pitch - f["pitch"]) > 0.05:
            reply = self.look(yaw % 360, pitch)
            if reply != "OK|AIM":
                self.refused = reply or "no reply"

    def _turn_yaw(self, f, target, to_blocks, t):
        """Yaw to hold now on the way to target, on the original mod's turn path."""
        if self.turn is None or self.turn[0] != target:
            travel = max(-MAX_SWEEP, min(MAX_SWEEP, wrap(target - f["yaw"])))
            self.turn = (target, f["yaw"], travel, t - 0.025, random.random() * 2)
        _, start, travel, begun, mix = self.turn
        done = (t - begun) / TURN_SECONDS
        return target if done >= 1 else wrap(start + travel * turn_progress(to_blocks, mix, done))

    def _direction(self):
        return {0: (0, 1), 90: (-1, 0), 180: (0, -1), 270: (1, 0)}[self.heading]

    def _last_block(self, f):
        """(x, z) of the furthest block of the row, read from the world."""
        if not self.world_ok:
            return None
        dx, dz = self._direction()
        x, z, last = math.floor(f["x"]), math.floor(f["z"]), None
        for i in range(-4, 3):   # contiguous row from behind the player forwards
            if self.solid(x + dx * i, self.support_y, z + dz * i):
                last = (x + dx * i, z + dz * i)
            elif last:
                break
        return last

    def _walk(self, f, to_placement, t):
        """Hold the keys the original holds at this camera angle."""
        now, angle = t * 20 * flat_line.STEP, abs(wrap(f["yaw"] - self.heading))
        if self.keys_phase != to_placement:
            self.keys_phase = to_placement
            if to_placement:   # turning right (yaw up) strafes left, and the reverse
                travel = self.turn[2] if self.turn else wrap(self.back - f["yaw"])
                self.strafe = "a" if travel > 0 else "d"
            self.turn_keys.begin(now, to_placement, angle)
        self.turn_keys.update(now, angle)
        k = self.turn_keys
        for key, down in (("w", k.forward()), ("ctrl", k.forward()), ("s", k.back()),
                          ("a", k.side() and self.strafe == "a"), ("d", k.side() and self.strafe == "d")):
            self.keys.set(key, down)

    def _lateral(self, f):
        """Blocks right of the row's centre line (positive = right of the heading)."""
        if self.lane is None:
            return 0.0
        r = math.radians(self.heading)
        right = (-math.cos(r), -math.sin(r))
        return (f["x"] - self.lane[0]) * right[0] + (f["z"] - self.lane[1]) * right[1]

    def _plan_stroke(self, f, t):
        """One flat-row stroke from the live view, once the camera is looking back."""
        cell = self._last_block(f) or self.takeoff_cell
        if not cell:
            return
        lateral = self._lateral(f)
        if abs(lateral) > 0.9:
            self.refused = "drifted %.1f blocks off the row" % lateral
            return
        # Looking right of straight-back carries the player right, so lean against the drift.
        self.side_sign = -1 if lateral > .12 else 1 if lateral < -.12 else -self.side_sign
        end = f["yaw"] + wrap(self.back + self.side_sign * (3.0 + 5.5 * random.random()) - f["yaw"])
        bend = self.side_sign * random.uniform(0.55, 1.3) * random.choice((1, -1))
        self.line = flat_line.plan((f["x"], f["y"], f["z"]), (f.get("mx", 0), f["my"], f.get("mz", 0)),
                                   self.support_y + 1, (cell[0], self.support_y, cell[1]), self._direction(),
                                   f["yaw"], f["pitch"], end, bend)
        self.line_t = t

    def _face_pitch(self, f):
        """Pitch to the forward face of the last block placed, read from the world; None if unknown."""
        dx, dz = self._direction()
        y = self.support_y
        last = self._last_block(f)
        if not last:
            return None
        face_x, face_z = last[0] + .5 + dx * .5, last[1] + .5 + dz * .5
        if (f["x"] - face_x) * dx + (f["z"] - face_z) * dz <= 0.02:
            return None   # not yet past the face, so it cannot be seen
        flat = math.hypot(face_x - f["x"], face_z - f["z"])
        pitch = math.degrees(math.atan2(f["y"] + 1.62 - (y + .5), flat))
        return max(SWEEP_LO, min(SWEEP_HI, pitch))

    def _sweep_pitch(self, t):
        span = SWEEP_HI - SWEEP_LO
        phase = (t * SWEEP_DEG_PER_S) % (2 * span)
        return SWEEP_LO + (phase if phase <= span else 2 * span - phase)

    # -- one control step; returns False once stopped
    def step(self):
        if self.stopped:
            return False
        f = self.frame()
        t = self.now()
        if self.release_at is not None and t >= self.release_at:
            self.keys.right_button(False); self.release_at = None
        if not f:
            self.missing += 1
            return self.stop("lost the agent") if self.missing > 40 else True
        self.missing = 0
        if f["screen_open"]:
            return self.stop("a menu opened or the mouse was released")
        if self.refused:
            return self.stop("camera refused: " + self.refused)
        if f["ground"]:
            if self.y0 is None:
                self.y0, self.support_y = f["y"], math.floor(f["y"] - 1e-3)
                self.lane = (f["x"], f["z"])   # block layer under the feet
            elif abs(f["y"] - self.y0) > 0.05:
                return self.stop("height changed; only flat bridging is supported")
            if self.air_since is not None:   # just landed
                self.air_since = None
                if not self.jump_blocks:
                    return self.stop("landed without placing a block")
                self.jump_blocks, self.stage = 0, "TAKEOFF"
            self.line, self.takeoff_cell = None, (math.floor(f["x"]), math.floor(f["z"]))
            if self.world_ok is None and self.solid:
                # Trust block answers only if the floor reads solid and the sky reads empty.
                x, z = math.floor(f["x"]), math.floor(f["z"])
                self.world_ok = ((self.calibrate is None or self.calibrate(x, self.support_y, z))
                                 and self.solid(x, self.support_y, z) is True
                                 and self.solid(x, self.support_y + 220, z) is False)
                self.log("World reading: %s" % ("on" if self.world_ok else "off, using the pitch sweep"))
            facing = abs(wrap(self.heading - f["yaw"])) < 25
            self.keys_phase = None
            for key, down in (("a", False), ("d", False), ("s", False), ("w", facing), ("ctrl", facing), ("space", facing)):
                self.keys.set(key, down)
            yaw = self.heading if not self.jumps else self._turn_yaw(f, self.heading, False, t)
            self._aim(f, yaw, FORWARD_PITCH)
            return True
        # airborne
        if self.y0 is None:
            return True
        if f["y"] < self.y0 - 1.2:
            return self.stop("fell below the bridge")
        if self.air_since is None:
            self.air_since, self.jumps, self.stage = t, self.jumps + 1, "FLIGHT"
        self.keys.set("space", False)
        if f["my"] < 0 and f["y"] - self.y0 < 0.9:
            self.stage = "LANDING"
        if self.stage == "LANDING":
            self._aim(f, self._turn_yaw(f, self.heading, False, t), FORWARD_PITCH)
            self._walk(f, False, t)
            return True
        looking_back = abs(wrap(self.back - f["yaw"])) < 45
        if looking_back:
            self.stage = "PLACING"
        if self.line is None and abs(wrap(self.back - f["yaw"])) < 15:
            self._plan_stroke(f, t)
        valid = (f["hit"] == 1 and f["side"] == self.side and f["by"] == self.support_y
                 and abs(wrap(self.back - f["yaw"])) < (30 if self.line else 12))
        if self.line:   # follow the original flat stroke: yaw is a function of pitch
            pitch = self.line.pitch((t - self.line_t) * 20 * flat_line.STEP)
            self._aim(f, wrap(self.line.yaw(pitch)), pitch)
            self._walk(f, True, t)
            self._click(valid, t)
            return True
        if valid:
            self.hold_until = t + 0.09
        pitch = f["pitch"] if t < self.hold_until else self._face_pitch(f)
        if pitch is None:
            pitch = self._sweep_pitch(t - self.air_since)
        self._aim(f, self._turn_yaw(f, self.back, True, t), pitch)
        self._walk(f, True, t)
        self._click(valid, t)
        return True

    def _click(self, valid, t):
        # One use per game tick at most, as the original's cadence.
        if valid and t - self.last_click >= (0.05 if self.line else CLICK_COOLDOWN):
            self.keys.right_button(True)
            self.release_at, self.last_click, self.placed = t + (0.025 if self.line else CLICK_HOLD), t, self.placed + 1
            self.jump_blocks += 1

"""EXPERIMENTAL telly-style bridge for clients where the agent can only read (Lunar).

Not the original Speed Telly logic: that needs world access we do not have here. This is a small
closed-loop controller: hop and sprint forward; in the air turn to look back at the front face of the
last block, sweep the pitch until the game's own crosshair reports that face, right-click; turn
forward again before landing. Everything it knows comes from the agent's read-only frame.
"""
from __future__ import annotations

import math
import time

from mouse_look import wrap

SIDE_FOR_YAW = {0: 3, 90: 4, 180: 2, 270: 5}   # yaw -> EnumFacing ordinal of the face pointing along travel
FORWARD_PITCH = 28.0
SWEEP_LO, SWEEP_HI, SWEEP_DEG_PER_S = 52.0, 88.0, 110.0
CLICK_COOLDOWN, CLICK_HOLD = 0.11, 0.05
TURN_SECONDS = 0.2
# Angular travel at eighths of a turn, from TurnPath.java of Speed Telly (DanielAtias, GPL-3.0), middle curve.
TO_FORWARD = (0, .016, .059, .173, .351, .573, .805, .935, 1)
TO_BLOCKS = (0, .027, .128, .255, .523, .772, .933, .993, 1)


def curve(table, t):
    t = max(0.0, min(1.0, t)) * 8
    i = min(7, int(t))
    return table[i] + (table[i + 1] - table[i]) * (t - i)


def snap_heading(yaw: float) -> int:
    return int(round((yaw % 360.0) / 90.0) * 90) % 360


class LunarBridge:
    def __init__(self, frame, keys, mouse, deg_x, deg_y, heading, now=time.monotonic, log=lambda m: None):
        self.frame, self.keys, self.mouse = frame, keys, mouse
        self.deg_x, self.deg_y, self.heading = deg_x, deg_y, heading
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
        # Stages follow BridgeCycle.java: takeoff, flight, placing, landing, then rebound.
        self.stage = "TAKEOFF"
        self.jump_blocks = 0
        self.turn = None

    # -- helpers
    def stop(self, reason):
        self.stopped = reason
        self.keys.release_all()
        self.log("Bridge stopped: %s (jumps=%d, blocks=%d)" % (reason, self.jumps, self.placed))
        return False

    def _aim(self, f, yaw, pitch):
        dyaw, dpitch = wrap(yaw - f["yaw"]), pitch - f["pitch"]
        dx = max(-3000, min(3000, round(0.85 * dyaw / self.deg_x))) if abs(dyaw) > 0.4 else 0
        dy = max(-3000, min(3000, round(0.85 * dpitch / self.deg_y))) if abs(dpitch) > 0.4 else 0
        if dx or dy:
            self.mouse(dx, dy)

    def _turn_yaw(self, f, target, table, t):
        """Yaw to hold now on the way to target, shaped like the original mod's turn."""
        if self.turn is None or self.turn[0] != target:
            self.turn = (target, f["yaw"], wrap(target - f["yaw"]), t - 0.025)
        _, start, travel, begun = self.turn
        return wrap(start + travel * curve(table, (t - begun) / TURN_SECONDS))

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
        if f["ground"]:
            if self.y0 is None:
                self.y0, self.support_y = f["y"], math.floor(f["y"] - 1e-3)   # block layer under the feet
            elif abs(f["y"] - self.y0) > 0.05:
                return self.stop("height changed; only flat bridging is supported")
            if self.air_since is not None:   # just landed
                self.air_since = None
                if not self.jump_blocks:
                    return self.stop("landed without placing a block")
                self.jump_blocks, self.stage = 0, "TAKEOFF"
            facing = abs(wrap(self.heading - f["yaw"])) < 25
            for key, down in (("s", False), ("w", facing), ("ctrl", facing), ("space", facing)):
                self.keys.set(key, down)
            yaw = self.heading if not self.jumps else self._turn_yaw(f, self.heading, TO_FORWARD, t)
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
        facing = abs(wrap(self.heading - f["yaw"])) < 45
        if f["my"] < 0 and f["y"] - self.y0 < 0.9:
            self.stage = "LANDING"
        if self.stage == "LANDING":
            self.keys.set("s", False)
            self.keys.set("w", facing); self.keys.set("ctrl", facing)
            self._aim(f, self._turn_yaw(f, self.heading, TO_FORWARD, t), FORWARD_PITCH)
            return True
        looking_back = abs(wrap(self.back - f["yaw"])) < 45
        if looking_back:
            self.stage = "PLACING"
        self.keys.set("w", facing); self.keys.set("ctrl", facing)
        self.keys.set("s", looking_back)   # facing back, S carries the player along the bridge
        valid = (f["hit"] == 1 and f["side"] == self.side and f["by"] == self.support_y
                 and abs(wrap(self.back - f["yaw"])) < 12)
        if valid:
            self.hold_until = t + 0.09
        pitch = f["pitch"] if t < self.hold_until else self._sweep_pitch(t - self.air_since)
        self._aim(f, self._turn_yaw(f, self.back, TO_BLOCKS, t), pitch)
        if valid and t - self.last_click >= CLICK_COOLDOWN:
            self.keys.right_button(True)
            self.release_at, self.last_click, self.placed = t + CLICK_HOLD, t, self.placed + 1
            self.jump_blocks += 1
        return True

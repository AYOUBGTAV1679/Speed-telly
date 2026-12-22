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
            if self.air_since is not None:
                self.air_since = None
            facing = abs(wrap(self.heading - f["yaw"])) < 25
            for key, down in (("w", facing), ("ctrl", facing), ("space", facing)):
                self.keys.set(key, down)
            self._aim(f, self.heading, FORWARD_PITCH)
            return True
        # airborne
        if self.y0 is None:
            return True
        if f["y"] < self.y0 - 1.2:
            return self.stop("fell below the bridge")
        if self.air_since is None:
            self.air_since, self.jumps = t, self.jumps + 1
        landing = f["my"] < 0 and f["y"] - self.y0 < 0.9
        self.keys.set("space", False)
        if landing:
            facing = abs(wrap(self.heading - f["yaw"])) < 25
            self.keys.set("w", facing); self.keys.set("ctrl", facing)
            self._aim(f, self.heading, FORWARD_PITCH)
            return True
        self.keys.set("w", False); self.keys.set("ctrl", False)
        valid = (f["hit"] == 1 and f["side"] == self.side and f["by"] == self.support_y
                 and abs(wrap(self.back - f["yaw"])) < 12)
        if valid:
            self.hold_until = t + 0.09
        pitch = f["pitch"] if t < self.hold_until else self._sweep_pitch(t - self.air_since)
        self._aim(f, self.back, pitch)
        if valid and t - self.last_click >= CLICK_COOLDOWN:
            self.keys.right_button(True)
            self.release_at, self.last_click, self.placed = t + CLICK_HOLD, t, self.placed + 1
        return True

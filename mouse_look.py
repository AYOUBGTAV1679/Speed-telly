"""Steer the camera with relative mouse input, for clients where the agent can only read.

Minecraft grabs the mouse in-game, so a relative move is just input: the Windows cursor does not
move. The EXE measures how many degrees one mouse count turns the view (it depends on the
sensitivity setting) and then corrects until the agent-reported angle matches the target.
"""
from __future__ import annotations

import ctypes
import time


def send_relative(dx: int, dy: int) -> None:
    from ctypes import wintypes as W

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [("dx", W.LONG), ("dy", W.LONG), ("mouseData", W.DWORD), ("dwFlags", W.DWORD),
                    ("time", W.DWORD), ("dwExtraInfo", ctypes.c_size_t)]

    class INPUT(ctypes.Structure):
        _fields_ = [("type", W.DWORD), ("mi", MOUSEINPUT)]

    item = INPUT(0, MOUSEINPUT(int(dx), int(dy), 0, 0x0001, 0, 0))  # MOUSEEVENTF_MOVE
    if ctypes.windll.user32.SendInput(1, ctypes.byref(item), ctypes.sizeof(INPUT)) != 1:
        raise RuntimeError("Windows rejected the mouse input (is a higher-privilege window focused?)")


def focus(hwnd: int) -> None:
    if hwnd:
        ctypes.windll.user32.ShowWindow(hwnd, 9)
        ctypes.windll.user32.SetForegroundWindow(hwnd)


def wrap(angle: float) -> float:
    return (angle + 180.0) % 360.0 - 180.0


class MouseLook:
    def __init__(self, read, send=send_relative, sleep=time.sleep, cancelled=lambda: False):
        self.read, self.send, self.sleep, self.cancelled = read, send, sleep, cancelled
        self.deg_x = self.deg_y = 0.0

    def _state(self):
        state = self.read()
        if not state:
            raise RuntimeError("Player not available; enter a world first")
        if state.get("screen_open"):
            raise RuntimeError("A menu is open or the mouse is not captured; close it and click into the game")
        return state

    def calibrate(self):
        start = self._state()
        self.send(60, 0); self.sleep(0.15)
        mid = self._state()
        self.deg_x = wrap(mid["yaw"] - start["yaw"]) / 60.0
        self.send(-60, 0); self.sleep(0.15)
        self.send(0, 30); self.sleep(0.15)
        after = self._state()
        self.deg_y = (after["pitch"] - mid["pitch"]) / 30.0
        self.send(0, -30); self.sleep(0.15)
        if abs(self.deg_x) < 1e-4 or abs(self.deg_y) < 1e-4:
            raise RuntimeError("The game did not react to mouse input. Click into the game window first.")

    def turn_to(self, yaw=None, pitch=None, tolerance=0.4, attempts=25):
        if not (self.deg_x and self.deg_y):
            self.calibrate()
        for _ in range(attempts):
            if self.cancelled():
                raise RuntimeError("Cancelled")
            now = self._state()
            err_yaw = wrap(yaw - now["yaw"]) if yaw is not None else 0.0
            err_pitch = (pitch - now["pitch"]) if pitch is not None else 0.0
            if abs(err_yaw) <= tolerance and abs(err_pitch) <= tolerance:
                return now
            dx = max(-2500, min(2500, round(err_yaw / self.deg_x))) if abs(err_yaw) > tolerance else 0
            dy = max(-2500, min(2500, round(err_pitch / self.deg_y))) if abs(err_pitch) > tolerance else 0
            self.send(dx, dy)
            self.sleep(0.07)
        raise RuntimeError("Could not reach the target angle; check sensitivity and window focus")

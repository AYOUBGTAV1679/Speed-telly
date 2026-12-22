"""Keyboard and mouse input for the experimental Lunar bridge (Windows SendInput, scan codes)."""
from __future__ import annotations

import ctypes
import sys

SCAN = {"w": 0x11, "a": 0x1E, "s": 0x1F, "d": 0x20, "space": 0x39, "ctrl": 0x1D, "shift": 0x2A}


def _send(kind, **fields):
    from ctypes import wintypes as W

    class KEYBDINPUT(ctypes.Structure):
        _fields_ = [("wVk", W.WORD), ("wScan", W.WORD), ("dwFlags", W.DWORD), ("time", W.DWORD),
                    ("dwExtraInfo", ctypes.c_size_t)]

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [("dx", W.LONG), ("dy", W.LONG), ("mouseData", W.DWORD), ("dwFlags", W.DWORD),
                    ("time", W.DWORD), ("dwExtraInfo", ctypes.c_size_t)]

    class _U(ctypes.Union):
        _fields_ = [("ki", KEYBDINPUT), ("mi", MOUSEINPUT)]

    class INPUT(ctypes.Structure):
        _fields_ = [("type", W.DWORD), ("u", _U)]

    item = INPUT()
    if kind == "key":
        item.type = 1
        item.u.ki = KEYBDINPUT(0, fields["scan"], 0x0008 | (0x0002 if fields["up"] else 0), 0, 0)
    else:
        item.type = 0
        item.u.mi = MOUSEINPUT(fields.get("dx", 0), fields.get("dy", 0), 0, fields["flags"], 0, 0)
    if ctypes.windll.user32.SendInput(1, ctypes.byref(item), ctypes.sizeof(INPUT)) != 1:
        raise RuntimeError("Windows rejected the input")


class Keys:
    """Tracks what is held so everything can always be released."""

    def __init__(self, send_key=None, send_mouse=None):
        self.send_key = send_key or (lambda scan, up: _send("key", scan=scan, up=up))
        self.send_mouse = send_mouse or (lambda flags, dx=0, dy=0: _send("mouse", flags=flags, dx=dx, dy=dy))
        self.held = set()
        self.right = False

    def set(self, name, down):
        if down and name not in self.held:
            self.send_key(SCAN[name], False); self.held.add(name)
        elif not down and name in self.held:
            self.send_key(SCAN[name], True); self.held.discard(name)

    def right_button(self, down):
        if down != self.right:
            self.send_mouse(0x0008 if down else 0x0010); self.right = down

    def release_all(self):
        for name in list(self.held):
            try:
                self.set(name, False)
            except Exception:
                self.held.discard(name)
        try:
            self.right_button(False)
        except Exception:
            self.right = False


def emergency_key_down() -> bool:
    """F9 anywhere stops the bridge, even while the game has focus."""
    return sys.platform == "win32" and bool(ctypes.windll.user32.GetAsyncKeyState(0x78) & 0x8000)


def toggle_key_down() -> bool:
    """B starts and stops the Lunar bridge."""
    return sys.platform == "win32" and bool(ctypes.windll.user32.GetAsyncKeyState(0x42) & 0x8000)


def foreground_window() -> int:
    return int(ctypes.windll.user32.GetForegroundWindow() or 0) if sys.platform == "win32" else 0

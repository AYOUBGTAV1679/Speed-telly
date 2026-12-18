#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
SPEED TELLY BRIDGE - Windows Controller
External (open-loop) controller for Minecraft 1.8.9 (Lunar Client / vanilla).
Drives the game window with keyboard + mouse input. Nothing is injected into the game.

Activation scheme and segment timings follow the Speed Telly mod by DanielAtias
(GPL-3.0-only, https://github.com/DanielAtiasYT/speed-telly): hold B = start (4BF opener),
hold V at start = 5BF opener, hold N = flats, V = speed-4, ] = turn direction.
This file is a separate re-implementation that sends timed inputs; see NOTICE.txt.

Intended for singleplayer / your own private world or a server whose owner allows it.
"""
from __future__ import annotations
import json, math, os, queue, random, sys, threading, time

IS_WIN = sys.platform.startswith("win")
APP_NAME = "SPEED TELLY BRIDGE \u2014 Windows Controller"
CFG_PATH = os.path.join(os.path.dirname(os.path.abspath(sys.argv[0] or __file__)), "speed_telly_bridge.json")

# ---------------------------------------------------------------- key tables
VK = {chr(c): c for c in range(ord('A'), ord('Z') + 1)}
VK.update({str(i): 0x30 + i for i in range(10)})
VK.update({f"F{i}": 0x6F + i for i in range(1, 13)})
VK.update({"RSHIFT": 0xA1, "LSHIFT": 0xA0, "RCTRL": 0xA3, "LCTRL": 0xA2, "END": 0x23, "HOME": 0x24,
           "INSERT": 0x2D, "DELETE": 0x2E, "[": 0xDB, "]": 0xDD, "TAB": 0x09, "CAPSLOCK": 0x14,
           "MOUSE4": 0x05, "MOUSE5": 0x06, "SPACE": 0x20})
SCAN = {"Q": 0x10, "W": 0x11, "E": 0x12, "R": 0x13, "T": 0x14, "Y": 0x15, "U": 0x16, "I": 0x17, "O": 0x18,
        "P": 0x19, "A": 0x1E, "S": 0x1F, "D": 0x20, "F": 0x21, "G": 0x22, "H": 0x23, "J": 0x24, "K": 0x25,
        "L": 0x26, "Z": 0x2C, "X": 0x2D, "C": 0x2E, "V": 0x2F, "B": 0x30, "N": 0x31, "M": 0x32,
        "SPACE": 0x39, "LCTRL": 0x1D, "LSHIFT": 0x2A, "TAB": 0x0F}

DEFAULTS = {
    # activation (same defaults as the mod)
    "key_main": "B", "key_flats": "N", "key_gain": "V", "key_direction": "]", "key_panic": "END",
    # in-game bindings (vanilla defaults)
    "g_forward": "W", "g_back": "S", "g_left": "A", "g_right": "D", "g_jump": "SPACE", "g_sprint": "LCTRL",
    # clicks: every single interval stays inside [cps_min, cps_max]
    "cps_min": 28.0, "cps_max": 32.0,
    # mouse
    "sens": 0.5,          # vanilla options.txt mouseSensitivity (0.5 = 100%)
    "mouse_scale": 1.0,   # fine tune with the "Test 180" button
    "turn_deg": 170.0, "direction": "right", "runup_ms": 450,
    # segment lengths in game ticks (50 ms)
    "t_opener4": 21, "t_opener5": 22, "t_flat": 20, "t_speed": 19, "t_speed4": 16,
}

# fractions of a segment: (turn-back start, end), (place window), (turn-forward start, end)
SEGMENTS = {
    "opener4": dict(key="t_opener4", back=(.08, .32), place=(.30, .78), fwd=(.78, .97), fp=(20, 34), pp=(76, 84)),
    "opener5": dict(key="t_opener5", back=(.08, .32), place=(.30, .80), fwd=(.80, .97), fp=(20, 34), pp=(76, 84)),
    "flat":    dict(key="t_flat",    back=(.08, .30), place=(.28, .78), fwd=(.78, .97), fp=(52, 61), pp=(76, 84)),
    "speed":   dict(key="t_speed",   back=(.08, .34), place=(.32, .76), fwd=(.76, .97), fp=(20, 34), pp=(76, 84)),
    "speed4":  dict(key="t_speed4",  back=(.08, .34), place=(.32, .74), fwd=(.74, .97), fp=(20, 34), pp=(76, 84)),
}


def smooth(x: float) -> float:
    x = 0.0 if x < 0 else 1.0 if x > 1 else x
    return x * x * (3 - 2 * x)


def ramp(t, a, b):
    return smooth((t - a) / (b - a)) if b > a else (1.0 if t >= b else 0.0)


# ---------------------------------------------------------------- CPS generator
class CPSGen:
    """Bounded random walk. Each interval is clamped so instantaneous CPS stays in [lo, hi]."""
    def __init__(self, lo, hi, rng):
        self.lo, self.hi = min(lo, hi), max(lo, hi)
        self.rng = rng
        self.cps = rng.uniform(self.lo, self.hi)

    def next_interval(self) -> float:
        span = max(0.01, self.hi - self.lo)
        self.cps += self.rng.gauss(0, span * 0.22)
        self.cps += (self.lo + span / 2 - self.cps) * 0.08       # gentle pull to the middle
        self.cps = min(self.hi, max(self.lo, self.cps))
        iv = 1.0 / self.cps * (1 + self.rng.gauss(0, 0.035))
        return min(1.0 / self.lo, max(1.0 / self.hi, iv))


# ---------------------------------------------------------------- backends
class Backend:
    """Dry-run backend (records events). Used for tests and on non-Windows."""
    def __init__(self):
        self.events = []; self.hwnd = None; self.title = ""; self.fg = True; self.phys = set()
    def refresh(self): return self.hwnd
    def focus_game(self): pass
    def game_foreground(self): return self.fg
    def key(self, scan, down): self.events.append((time.perf_counter(), "key", scan, down))
    def mouse_move(self, dx, dy): self.events.append((time.perf_counter(), "move", dx, dy))
    def mouse_button(self, down): self.events.append((time.perf_counter(), "rmb", down))
    def phys_down(self, vk): return vk in self.phys


if IS_WIN:
    import ctypes
    from ctypes import wintypes
    U32 = ctypes.windll.user32
    ULONG_PTR = ctypes.c_size_t

    class MOUSEINPUT(ctypes.Structure):
        _fields_ = [("dx", wintypes.LONG), ("dy", wintypes.LONG), ("mouseData", wintypes.DWORD),
                    ("dwFlags", wintypes.DWORD), ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]

    class KEYBDINPUT(ctypes.Structure):
        _fields_ = [("wVk", wintypes.WORD), ("wScan", wintypes.WORD), ("dwFlags", wintypes.DWORD),
                    ("time", wintypes.DWORD), ("dwExtraInfo", ULONG_PTR)]

    class _U(ctypes.Union):
        _fields_ = [("mi", MOUSEINPUT), ("ki", KEYBDINPUT)]

    class INPUT(ctypes.Structure):
        _anonymous_ = ("u",)
        _fields_ = [("type", wintypes.DWORD), ("u", _U)]

    EnumProc = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)

    class Win32Backend(Backend):
        def __init__(self):
            super().__init__()
            try: ctypes.windll.winmm.timeBeginPeriod(1)
            except Exception: pass

        @staticmethod
        def _title(h):
            n = U32.GetWindowTextLengthW(h)
            if n <= 0: return ""
            buf = ctypes.create_unicode_buffer(n + 1)
            U32.GetWindowTextW(h, buf, n + 1)
            return buf.value

        def refresh(self):
            found = []
            def cb(h, _):
                if U32.IsWindowVisible(h):
                    t = self._title(h)
                    if t.startswith("Lunar Client") or t.startswith("Minecraft"):
                        found.append((h, t))
                return True
            U32.EnumWindows(EnumProc(cb), 0)
            self.hwnd, self.title = found[0] if found else (None, "")
            return self.hwnd

        def focus_game(self):
            if self.hwnd:
                U32.ShowWindow(self.hwnd, 9)
                U32.SetForegroundWindow(self.hwnd)

        def game_foreground(self):
            return bool(self.hwnd) and U32.GetForegroundWindow() == self.hwnd

        @staticmethod
        def _send(inp): U32.SendInput(1, ctypes.byref(inp), ctypes.sizeof(INPUT))

        def key(self, scan, down):
            i = INPUT(type=1); i.ki = KEYBDINPUT(0, scan, 0x0008 | (0 if down else 0x0002), 0, 0)
            self._send(i)

        def mouse_move(self, dx, dy):
            i = INPUT(type=0); i.mi = MOUSEINPUT(int(dx), int(dy), 0, 0x0001, 0, 0)
            self._send(i)

        def mouse_button(self, down):
            i = INPUT(type=0); i.mi = MOUSEINPUT(0, 0, 0, 0x0008 if down else 0x0010, 0, 0)
            self._send(i)

        def phys_down(self, vk):
            return bool(U32.GetAsyncKeyState(vk) & 0x8000)


# ---------------------------------------------------------------- engine
class Engine(threading.Thread):
    def __init__(self, backend, cfg, log):
        super().__init__(daemon=True)
        self.b, self.cfg, self.log = backend, cfg, log
        self.rng = random.Random()
        self.armed = False; self.quit = False; self.panic = False
        self.test_request = False; self.focus_request = False
        self.down = set(); self.rmb = False
        self.pitch_deg = 25.0
        self.total_segments = 0; self.last_cps = 0.0

    # --- helpers
    def cpd(self):
        f = self.cfg["sens"] * 0.6 + 0.2
        return 1.0 / (f ** 3 * 8 * 0.15) * self.cfg["mouse_scale"]

    def vk(self, name): return VK.get(str(self.cfg[name]).upper(), 0)
    def phys(self, name):
        v = self.vk(name); return bool(v) and self.b.phys_down(v)

    def press(self, g, down):
        scan = SCAN.get(str(self.cfg["g_" + g]).upper())
        if scan and (scan in self.down) != down:
            self.b.key(scan, down)
            (self.down.add if down else self.down.discard)(scan)

    def release_all(self):
        for s in list(self.down): self.b.key(s, False)
        self.down.clear()
        if self.rmb: self.b.mouse_button(False); self.rmb = False

    def wait_until(self, t):
        while True:
            d = t - time.perf_counter()
            if d <= 0: return
            if d > 0.003: time.sleep(d - 0.0015)

    def sleep(self, s):
        end = time.perf_counter() + s
        while time.perf_counter() < end and not self.panic: self.wait_until(min(end, time.perf_counter() + 0.01))

    def move_counts(self, dx, dy, chunk=120):
        while (dx or dy) and not self.panic:
            sx = max(-chunk, min(chunk, dx)); sy = max(-chunk, min(chunk, dy))
            self.b.mouse_move(sx, sy); dx -= sx; dy -= sy; time.sleep(0.002)

    def zero_pitch(self, to):
        self.move_counts(0, -int(round(200 * self.cpd())))      # pitch clamps at -90 (looking up)
        self.move_counts(0, int(round((90 + to) * self.cpd())))
        self.pitch_deg = float(to)

    def travel_keys(self, yaw_deg):
        rel = -yaw_deg                                           # travel direction = yaw at session start
        s = int(round(rel / 45.0))
        self.press("forward", abs(s) <= 1); self.press("back", abs(s) >= 3)
        self.press("left", -3 <= s <= -1);  self.press("right", 1 <= s <= 3)

    def pick(self, first):
        if first: return "opener5" if self.phys("key_gain") else "opener4"
        if self.phys("key_flats"): return "flat"
        if self.phys("key_gain"): return "speed4"
        return "speed"

    def hold_ok(self):
        return (not self.panic) and self.phys("key_main") and self.b.game_foreground()

    # --- one jump
    def segment(self, kind, jump=True):
        cfg, rng, P = self.cfg, self.rng, SEGMENTS[kind]
        dur = cfg[P["key"]] * 0.05 * rng.uniform(.98, 1.02)
        sign = 1 if cfg["direction"] == "right" else -1
        turn = cfg["turn_deg"] * rng.uniform(.97, 1.0) * sign
        p_start, pp, p_end = self.pitch_deg, rng.uniform(*P["pp"]), rng.uniform(*P["fp"])
        lag = rng.uniform(.05, .10)
        b0, b1 = (x * dur for x in P["back"]); k0, k1 = (x * dur for x in P["place"]); f0, f1 = (x * dur for x in P["fwd"])
        cpd = self.cpd(); sx = sy = 0
        gen = CPSGen(cfg["cps_min"], cfg["cps_max"], rng)

        def yaw_at(t): return turn * (ramp(t, b0, b1) - ramp(t, f0, f1))
        def pit_at(t):
            down = ramp(t, max(0, b0 - .06 * dur), b1 + .02 * dur); up = ramp(t, f0, f1)
            return p_start + (pp - p_start) * down + (p_end - pp) * up

        self.press("sprint", True)
        t0 = time.perf_counter(); jump_off = t0 + rng.uniform(.055, .085)
        if jump: self.press("jump", True)
        nxt = t0 + k0 + rng.uniform(0, .012); up_at = 0.0; clicks = 0; first_click = last_click = None
        while not self.panic:
            now = time.perf_counter(); t = now - t0
            if t >= dur: break
            if not self.b.game_foreground(): break
            dx = int(round(yaw_at(t) * cpd)) - sx; dy = int(round((pit_at(t) - p_start) * cpd)) - sy
            if dx or dy: self.b.mouse_move(dx, dy); sx += dx; sy += dy
            if "jump" and now >= jump_off: self.press("jump", False)
            self.travel_keys(yaw_at(max(0.0, t - lag)))
            if self.rmb and now >= up_at: self.b.mouse_button(False); self.rmb = False
            if (not self.rmb) and k0 <= t <= k1 and now >= nxt:
                self.b.mouse_button(True); self.rmb = True; up_at = now + rng.uniform(.006, .013)
                nxt += gen.next_interval(); clicks += 1
                if first_click is None: first_click = now
                last_click = now
            wake = now + 0.002
            if self.rmb: wake = min(wake, up_at)
            elif k0 <= t <= k1: wake = min(wake, nxt)
            self.wait_until(wake)
        # land exactly on the final pose so nothing drifts between segments
        dx = int(round(yaw_at(dur) * cpd)) - sx; dy = int(round((pit_at(dur) - p_start) * cpd)) - sy
        if dx or dy: self.b.mouse_move(dx, dy)
        if self.rmb: self.b.mouse_button(False); self.rmb = False
        self.press("jump", False); self.travel_keys(0.0)
        self.pitch_deg = p_end
        self.total_segments += 1
        if clicks > 1 and last_click > first_click:
            self.last_cps = (clicks - 1) / (last_click - first_click)
        self.log(f"{kind}: {clicks} clicks, ~{self.last_cps:.1f} CPS")

    # --- main activation (hold key)
    def session(self):
        cfg = self.cfg; self.log("hold detected - running"); n = 0
        try:
            self.zero_pitch(rng_fp := self.rng.uniform(20, 34))
            self.press("forward", True); self.press("sprint", True)
            self.sleep(cfg["runup_ms"] / 1000.0)
            first = True
            while self.hold_ok() or first:
                if not self.hold_ok(): break
                self.segment(self.pick(first), jump=True); n += 1; first = False
        finally:
            self.release_all()
        self.log(f"SEQUENCE COMPLETE - segments sent: {n}")

    def test_turn(self):
        self.log("Test 180: switching to the game in 3 s ...")
        self.b.focus_game(); self.sleep(3.0)
        cpd = self.cpd(); total = int(round(180 * cpd))
        sent = 0; t0 = time.perf_counter()
        while sent < total and not self.panic:
            tgt = int(round(total * smooth((time.perf_counter() - t0) / 0.6)))
            if tgt - sent: self.b.mouse_move(tgt - sent, 0); sent = tgt
            time.sleep(0.003)
        self.b.mouse_move(total - sent, 0); self.sleep(1.2)
        self.move_counts(-total, 0)
        self.log("Test 180 done: you should have turned exactly half a circle and come back.")

    def run(self):
        last_refresh = 0.0
        while not self.quit:
            now = time.time()
            if now - last_refresh > 0.7: self.b.refresh(); last_refresh = now
            if self.phys("key_panic"):
                self.panic = True; self.release_all(); time.sleep(0.05); continue
            if self.panic and not self.phys("key_panic"): self.panic = False; self.log("panic released")
            if self.phys("key_direction"):
                self.cfg["direction"] = "left" if self.cfg["direction"] == "right" else "right"
                self.log("turn direction: " + self.cfg["direction"])
                while self.phys("key_direction") and not self.quit: time.sleep(0.02)
            if self.focus_request: self.focus_request = False; self.b.refresh(); self.b.focus_game()
            if self.test_request: self.test_request = False; self.test_turn()
            if self.armed and self.b.game_foreground() and self.phys("key_main"):
                self.session()
                while self.phys("key_main") and not self.quit: time.sleep(0.02)
            time.sleep(0.004)


# ---------------------------------------------------------------- GUI
def load_cfg():
    cfg = dict(DEFAULTS)
    try:
        with open(CFG_PATH, "r", encoding="utf-8") as f: cfg.update(json.load(f))
    except Exception: pass
    return cfg


def save_cfg(cfg):
    try:
        with open(CFG_PATH, "w", encoding="utf-8") as f: json.dump(cfg, f, indent=2)
    except Exception: pass


def main():
    import tkinter as tk
    from tkinter import ttk
    cfg = load_cfg(); q = queue.Queue()
    backend = Win32Backend() if IS_WIN else Backend()
    eng = Engine(backend, cfg, lambda m: q.put(m)); eng.start()

    BG, PANEL, FG, ACC, OK = "#0d0e22", "#171a3a", "#e8e8ff", "#8b7bff", "#7dffb0"
    root = tk.Tk(); root.title(APP_NAME); root.configure(bg=BG); root.geometry("640x780")
    st = ttk.Style(); st.theme_use("clam")
    st.configure("TFrame", background=BG); st.configure("TLabel", background=BG, foreground=FG)
    st.configure("TLabelframe", background=BG, foreground=ACC); st.configure("TLabelframe.Label", background=BG, foreground=ACC)
    st.configure("TButton", background=PANEL, foreground=FG, padding=6)
    st.configure("TCheckbutton", background=BG, foreground=FG); st.configure("TRadiobutton", background=BG, foreground=FG)

    tk.Label(root, text="SPEED TELLY  BRIDGE", bg=BG, fg=FG, font=("Segoe UI", 20, "bold")).pack(pady=(10, 0))
    tk.Label(root, text="Windows Controller (external)", bg=BG, fg=ACC).pack()
    status = tk.Label(root, text="", bg=PANEL, fg=OK, font=("Segoe UI", 11, "bold"), anchor="w", padx=10, pady=8)
    status.pack(fill="x", padx=12, pady=8)

    vars_ = {}
    def var(name, kind=str):
        v = (tk.StringVar if kind is str else tk.DoubleVar)(value=cfg[name]); vars_[name] = (v, kind); return v

    def push(*_):
        for k, (v, kind) in vars_.items():
            try: cfg[k] = kind(v.get()) if kind is not str else v.get()
            except Exception: pass
        cfg["cps_min"], cfg["cps_max"] = min(cfg["cps_min"], cfg["cps_max"]), max(cfg["cps_min"], cfg["cps_max"])
        save_cfg(cfg)

    top = ttk.Frame(root); top.pack(fill="x", padx=12)
    armed = tk.BooleanVar(value=False)
    def toggle_arm(): eng.armed = armed.get(); q.put("ARMED - hold %s inside the game" % cfg["key_main"] if eng.armed else "disarmed")
    ttk.Checkbutton(top, text="ARMED", variable=armed, command=toggle_arm).pack(side="left")
    ttk.Button(top, text="Link / focus Minecraft", command=lambda: setattr(eng, "focus_request", True)).pack(side="left", padx=8)
    ttk.Button(top, text="Test 180\u00b0 turn", command=lambda: (push(), setattr(eng, "test_request", True))).pack(side="left")
    ttk.Button(top, text="PANIC", command=lambda: (setattr(eng, "panic", True), eng.release_all())).pack(side="right")

    def row(parent, label, name, values=None, kind=str, width=8):
        f = ttk.Frame(parent); f.pack(fill="x", pady=1)
        ttk.Label(f, text=label, width=24).pack(side="left")
        v = var(name, kind)
        w = ttk.Combobox(f, textvariable=v, values=values, width=width) if values else ttk.Entry(f, textvariable=v, width=width)
        w.pack(side="left"); v.trace_add("write", push)

    keys = sorted(VK, key=lambda k: (len(k) > 1, k))
    lf = ttk.LabelFrame(root, text="Activation (same layout as the mod)"); lf.pack(fill="x", padx=12, pady=6)
    row(lf, "Hold = start (4BF opener)", "key_main", keys); row(lf, "Hold at start = 5BF opener / V = speed-4", "key_gain", keys)
    row(lf, "Hold = flats", "key_flats", keys); row(lf, "Toggle turn direction", "key_direction", keys); row(lf, "Panic (release everything)", "key_panic", keys)
    lf = ttk.LabelFrame(root, text="Clicks"); lf.pack(fill="x", padx=12, pady=6)
    row(lf, "CPS min", "cps_min", kind=float); row(lf, "CPS max", "cps_max", kind=float)
    lf = ttk.LabelFrame(root, text="Mouse / turn"); lf.pack(fill="x", padx=12, pady=6)
    row(lf, "Sensitivity (options.txt, 0.5 = 100%)", "sens", kind=float); row(lf, "Mouse scale fine-tune", "mouse_scale", kind=float)
    row(lf, "Turn angle (deg)", "turn_deg", kind=float); row(lf, "Run-up before first jump (ms)", "runup_ms", kind=float)
    f = ttk.Frame(lf); f.pack(fill="x")
    ttk.Label(f, text="Turn direction", width=24).pack(side="left"); dv = var("direction")
    for t in ("right", "left"): ttk.Radiobutton(f, text=t, value=t, variable=dv, command=push).pack(side="left")
    lf = ttk.LabelFrame(root, text="Segment length (ticks, 20 ticks = 1 s)"); lf.pack(fill="x", padx=12, pady=6)
    for lab, nm in (("4BF opener", "t_opener4"), ("5BF opener", "t_opener5"), ("Flat", "t_flat"), ("Speed", "t_speed"), ("Speed-4", "t_speed4")):
        row(lf, lab, nm, kind=float)
    logbox = tk.Text(root, height=9, bg=PANEL, fg=FG, bd=0, font=("Consolas", 9)); logbox.pack(fill="both", expand=True, padx=12, pady=8)
    tk.Label(root, text="Based on Speed Telly by DanielAtias (GPL-3.0). Use only where it is allowed.", bg=BG, fg="#6d6f99", font=("Segoe UI", 8)).pack(pady=(0, 6))

    def tick():
        while not q.empty():
            logbox.insert("end", q.get() + "\n"); logbox.see("end")
        if backend.hwnd: status.config(text="Connected: " + backend.title, fg=OK)
        else: status.config(text="Minecraft / Lunar Client window not found", fg="#ff8f8f")
        root.after(150, tick)
    tick()
    root.protocol("WM_DELETE_WINDOW", lambda: (setattr(eng, "quit", True), eng.release_all(), save_cfg(cfg), root.destroy()))
    root.mainloop()


if __name__ == "__main__":
    main()

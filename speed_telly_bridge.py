#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
SPEED TELLY BRIDGE — standalone launcher for the embedded Speed Telly 1.7.13 core.

The EXE attaches a Java Agent to a running Minecraft 1.8.9 + Forge client, loads
the original Speed Telly gameplay core from the Agent bundle, and registers it
in memory. Nothing is installed in the instance's mods directory. All movement,
camera, placement timing, settings, presets and key handling remain in the
original in-game core. This Python UI only attaches, reports status and sends
an emergency-stop request.
"""
from __future__ import annotations
import glob, json, math, os, queue, random, re, shutil, socket, subprocess, sys, threading, time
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
    "copy_mod": False,      # copy the movement recorded from the original mod (Record mod, then tick this)
    "profile_path": "",
    "align_yaw": True,      # face the bridge axis exactly at the start of a sequence
    "face_pitch": True,     # exact per-face pitch from the mod (raycast), like BridgeAim in the original mod
    "crosshair_aim": True,  # with the link: search the pitch and click only while the crosshair is on a valid face
    "use_link": True,     # direct link to the game via the StbLink Weave mod (exact angles); falls back to screen assist
    "vision": True,       # screen assist: horizon pitch check + frozen-screen stop (needs mss + numpy)
    "fov_v": 70.0,        # only used until Auto-calibrate has measured px_per_deg
    "px_per_deg": 0.0,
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


# Taken from the mod (TurnPath): normalized angular travel at eighths of a turn.
TO_FORWARD = ((0, .008, .048, .150, .335, .559, .831, .974, 1), (0, .016, .059, .173, .351, .573, .805, .935, 1),
              (0, .042, .126, .281, .473, .695, .910, .994, 1))
TO_BLOCKS = ((0, .006, .079, .232, .514, .729, .921, .989, 1), (0, .027, .128, .255, .523, .772, .933, .993, 1),
             (0, .040, .149, .389, .617, .823, .960, .998, 1))


def table_ease(tbl, x):
    """Smooth (cubic Hermite) interpolation through the mod's 9-point travel table."""
    if x <= 0: return 0.0
    if x >= 1: return 1.0
    i = min(7, int(x * 8)); u = x * 8 - i
    p0, p1 = tbl[i], tbl[i + 1]
    m0 = (tbl[i + 1] - tbl[i - 1]) / 2 if i > 0 else (tbl[1] - tbl[0])
    m1 = (tbl[i + 2] - tbl[i]) / 2 if i < 7 else (tbl[8] - tbl[7])
    return (2*u**3 - 3*u**2 + 1) * p0 + (u**3 - 2*u**2 + u) * m0 + (-2*u**3 + 3*u**2) * p1 + (u**3 - u**2) * m1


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


# ---------------------------------------------------------------- screen helpers
def phase_shift(a, b, mask=None):
    """Sub-pixel (dx, dy) translation between two gray images (phase correlation).
    mask=True pixels (static HUD) are ignored."""
    import numpy as np
    a = np.asarray(a, np.float32); b = np.asarray(b, np.float32)
    if mask is not None:
        keep = ~mask; a = a - a[keep].mean(); b = b - b[keep].mean(); a = a * keep; b = b * keep
    else:
        a = a - a.mean(); b = b - b.mean()
    win = np.hanning(a.shape[0])[:, None] * np.hanning(a.shape[1])[None, :]
    A = np.fft.fft2(a * win); B = np.fft.fft2(b * win)
    R = A * np.conj(B); R /= np.abs(R) + 1e-9
    r = np.fft.ifft2(R).real
    iy, ix = np.unravel_index(int(r.argmax()), r.shape)
    H, W = r.shape

    def sub(l, c, rr):
        d = l - 2 * c + rr
        return 0.5 * (l - rr) / d if abs(d) > 1e-9 else 0.0
    dx = ix + sub(r[iy, (ix - 1) % W], r[iy, ix], r[iy, (ix + 1) % W])
    dy = iy + sub(r[(iy - 1) % H, ix], r[iy, ix], r[(iy + 1) % H, ix])
    if dx > W / 2: dx -= W
    if dy > H / 2: dy -= H
    return float(dx), float(dy)


def measure_pitch(g, f_px):
    """Pitch (degrees, + = looking down) from the horizon line, or None when it can't be seen.
    Uses 8 vertical strips and a median so single objects don't fool it."""
    import numpy as np
    g = np.asarray(g, np.float32); H, W = g.shape
    r0, r1 = max(2, int(H * .04)), int(H * .72)
    ys = []
    for k in range(8):
        strip = g[:, k * W // 8:(k + 1) * W // 8].mean(axis=1)
        strip = (np.roll(strip, 1) + 2 * strip + np.roll(strip, -1)) / 4
        grad = strip[2:] - strip[:-2]                        # grad[i] ~ change around row i+1
        seg = -grad[r0:r1]                                   # sky is brighter than ground: brightness DROPS downward
        rng = float(strip[r0:r1].max() - strip[r0:r1].min())
        j = int(seg.argmax())
        if rng < 1e-6 or seg[j] < 0.12 * rng: continue
        off = 0.0
        if 0 < j < len(seg) - 1:
            d = seg[j - 1] - 2 * seg[j] + seg[j + 1]
            if d < -1e-9: off = 0.5 * (seg[j - 1] - seg[j + 1]) / d
        ys.append(r0 + j + 1 + off)
    if len(ys) < 4: return None
    m = float(np.median(ys)); inl = [y for y in ys if abs(y - m) <= 2.0]
    if len(inl) < 4: return None
    yh = float(np.mean(inl)) + 0.5
    return math.degrees(math.atan((H / 2.0 - yh) / f_px))


# ---------------------------------------------------------------- screen-based calibration (no F3)
def calibrate_spin(grab, move, cpd_est, step_deg=2.0, settle=0.035):
    """Spin the camera and watch the screen until the view repeats (= one full 360).
    Returns (counts_for_360, total_counts_sent, quality). Independent of FOV and resolution."""
    import numpy as np

    def norm(a):
        a = np.asarray(a, dtype=np.float32)
        for _ in range(2):                                   # light blur: wider, more reliable match dip
            a = (np.roll(a, 1, 1) + 2 * a + np.roll(a, -1, 1)) / 4
        a = a - a.mean(); sd = float(a.std()) or 1.0
        return a / sd

    base_raw = grab(); base = norm(base_raw)
    per = max(1, int(round(step_deg * cpd_est)))
    lo, hi = 0.40 * 360 * cpd_est, 2.3 * 360 * cpd_est
    sent = 0; xs = []; ys = []; peak = 0.0; early = []; far = []
    while sent < hi:
        move(per); sent += per; time.sleep(settle)
        fr = grab()
        if len(early) < 8: early.append((sent, fr))
        if sent >= lo and len(ys) % 10 == 0 and len(far) < 8: far.append(fr)
        sc = float(np.abs(norm(fr) - base).mean()); peak = max(peak, sc)
        if sent >= lo: xs.append(sent); ys.append(sc)
        if len(ys) > 14:
            v = np.array(ys); i = int(v.argmin())
            if v[i] < 0.5 * float(np.median(v)) and len(v) - 1 - i >= 6 and v[-1] > 1.5 * v[i]:
                break
    if len(ys) < 5: raise ValueError("not enough frames captured")
    v = np.array(ys); i = int(v.argmin()); quality = float(v[i] / max(float(np.median(v)), 1e-6))
    if peak < 0.15:
        raise ValueError("the view did not move - is the game focused with no menu open?")
    if i == 0 or i == len(v) - 1:
        raise ValueError("no full turn detected - try again from a scene with more detail")
    if not quality <= 0.6:
        raise ValueError("no clear match - face a scene with objects (not an empty sky/flat floor)")
    best = float(xs[i])
    if 0 < i < len(v) - 1:
        d = v[i - 1] - 2 * v[i] + v[i + 1]
        if d > 1e-9: best += 0.5 * (v[i - 1] - v[i + 1]) / d * per
    ppd = 0.0
    try:                                                     # horizontal px per degree, from the first small turns
        dpc = 360.0 / best; est = []
        stack = np.stack([base_raw] + far).astype(np.float32)
        sdv = stack.std(axis=0); mask = sdv < 0.15 * float(np.median(sdv))      # pixels that never change = HUD
        for cnt, fr in early:
            dx, _ = phase_shift(base_raw, fr, mask); deg = cnt * dpc
            if deg > 0.5 and abs(dx) > 0.5: est.append(abs(dx) / deg)
        if len(est) >= 4: ppd = float(np.median(est))
    except Exception:
        if os.environ.get("STB_DEBUG"):
            import traceback; traceback.print_exc()
        ppd = 0.0
    return best, sent, quality, ppd


# ---------------------------------------------------------------- recording the original mod's movement -> profile
def _wrap180(d): return (d + 180.0) % 360.0 - 180.0


def edge_dist(pos, out):
    """Distance from the player to the far edge of the block under the feet, along the travel direction."""
    x, _, z = pos; ox, oz = out
    c, o = (x, ox) if ox else (z, oz)
    return (math.floor(c) + 1 - c) if o > 0 else (c - math.floor(c))


def interp(pts, t):
    """Linear interpolation in a [[t, value], ...] list (sorted by t)."""
    if not pts: return 0.0
    if t <= pts[0][0]: return pts[0][1]
    if t >= pts[-1][0]: return pts[-1][1]
    lo, hi = 0, len(pts) - 1
    while hi - lo > 1:
        mid = (lo + hi) // 2
        if pts[mid][0] <= t: lo = mid
        else: hi = mid
    (t0, v0), (t1, v1) = pts[lo], pts[hi]
    return v0 + (v1 - v0) * ((t - t0) / (t1 - t0) if t1 > t0 else 0.0)


def build_profile(events):
    """events: ('T', t, tickdict) / ('F', t, yaw, pitch, owned) / ('E', t, 'use').  One segment = jump press to next jump press."""
    ticks = [e for e in events if e[0] == "T"]; frames = [e for e in events if e[0] == "F"]
    clicks = [e[1] for e in events if e[0] == "E" and e[2] == "use"]
    own = [i for i, e in enumerate(ticks) if e[2]["owned"]]
    if len(own) < 20: return None
    a0, a1 = own[0], own[-1]
    A = round(ticks[a0][2]["yaw"] / 90.0) * 90.0                      # forward axis of the bridge
    out = ((0, 1), (-1, 0), (0, -1), (1, 0))[int(round(A / 90.0)) % 4]
    jumps, prev = [], 0
    for i in range(a0, a1 + 1):
        j = ticks[i][2]["jump"]
        if j and not prev: jumps.append(i)
        prev = j
    segs = []
    for a, b in zip(jumps, jumps[1:]):
        t0, t1 = ticks[a][1], ticks[b][1]; dur = t1 - t0
        if not (0.25 <= dur <= 1.4): continue
        keys = [[round(ticks[i][1] - t0, 4)] + [ticks[i][2][k] for k in ("fwd", "back", "left", "right", "jump")] for i in range(a, b)]
        fr = [(f[1] - t0, f[2], f[3]) for f in frames if t0 - 0.001 <= f[1] < t1 + 0.04]
        if len(fr) < 6: fr = [(ticks[i][1] - t0, ticks[i][2]["yaw"], ticks[i][2]["pitch"]) for i in range(a, b + 1)]
        yaw, rel, prevy = [], None, None
        for dt, y, pch in fr:
            rel = _wrap180(y - A) if rel is None else rel + _wrap180(y - prevy)
            prevy = y; yaw.append([round(dt, 4), round(rel, 3)])
        pitch = [[round(dt, 4), round(pch, 3)] for dt, y, pch in fr]
        ck = [round(c - t0, 4) for c in clicks if t0 <= c < t1]
        land = None
        for i in range(a + 1, b + 1):
            if ticks[i][2]["ground"] and not ticks[i - 1][2]["ground"]: land = round(ticks[i][1] - t0, 4); break
        q = ticks[a][2]
        segs.append({"dur": round(dur, 4), "keys": keys, "yaw": yaw, "pitch": pitch, "clicks": ck, "land": land,
                     "edge": round(edge_dist((q["x"], q["y"], q["z"]), out), 3)})
    return {"version": 1, "segments": segs} if segs else None


# ---------------------------------------------------------------- direct link to the game (StbLink Weave mod)
class LinkReader(threading.Thread):
    """Receives the REAL camera angles from the StbLink mod: UDP 127.0.0.1:25577, text 'STB1 yaw pitch screenOpen seq'."""
    def __init__(self, port=25577):
        super().__init__(daemon=True)
        self.lock = threading.Lock(); self.last = None; self.stop_flag = False; self.sock = None
        self.rec_on = False; self.rec = []; self._fseq = 0
        try:
            import socket
            self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
            self.sock.bind(("127.0.0.1", port)); self.sock.settimeout(0.2)
        except OSError:
            self.sock = None

    def run(self):
        while self.sock and not self.stop_flag:
            try:
                data, _ = self.sock.recvfrom(256)
                p = data.decode("ascii", "ignore").split(); now_t = time.perf_counter()
                if p and p[0] == "STR1" and len(p) >= 24:                    # the ORIGINAL mod (trace build) streaming its own movement
                    v = p[1:]
                    d = {"tick": int(v[0]), "x": float(v[1]), "y": float(v[2]), "z": float(v[3]), "yaw": float(v[7]), "pitch": float(v[8]),
                         "ground": int(v[9]), "sprint": int(v[10]), "fwd": int(v[11]), "back": int(v[12]), "left": int(v[13]), "right": int(v[14]),
                         "jump": int(v[15]), "use": int(v[16]), "owned": int(v[17]), "hit": int(v[18]),
                         "block": (int(v[19]), int(v[20]), int(v[21])), "side": int(v[22])}
                    ex = {"pos": (d["x"], d["y"], d["z"]), "ground": d["ground"], "hit": d["hit"], "block": d["block"], "side": d["side"]}
                    with self.lock:
                        self.last = (d["yaw"], d["pitch"], 0, d["tick"], now_t, ex)
                        if self.rec_on: self.rec.append(("T", now_t, d))
                    continue
                if p and p[0] == "STF1" and len(p) >= 4:
                    with self.lock:
                        if self.rec_on: self.rec.append(("F", now_t, float(p[1]), float(p[2]), int(p[3])))
                        if self.last: self._fseq += 1; self.last = (float(p[1]), float(p[2]), 0, 10 ** 9 + self._fseq, now_t, self.last[5])
                    continue
                if p and p[0] == "STE1" and len(p) >= 2:
                    with self.lock:
                        if self.rec_on: self.rec.append(("E", now_t, p[1]))
                    continue
                if len(p) >= 5 and p[0] in ("STB1", "STB2", "STB3", "STB4"):
                    ex = None
                    if p[0] in ("STB2", "STB3", "STB4") and len(p) >= 14:
                        ex = {"pos": (float(p[5]), float(p[6]), float(p[7])), "ground": int(p[8]), "hit": int(p[9]),
                              "block": (int(p[10]), int(p[11]), int(p[12])), "side": int(p[13])}
                        f = None
                        if p[0] == "STB4" and len(p) >= 47:
                            f = [(float(p[17 + 3 * i]), float(p[18 + 3 * i]), int(p[19 + 3 * i])) for i in range(10)]
                        elif p[0] == "STB3" and len(p) >= 37:
                            f = [(float(p[17 + 2 * i]), float("nan"), int(p[18 + 2 * i])) for i in range(10)]
                        if f:
                            ex["ledge"] = (int(p[14]), int(p[15]), int(p[16])); ex["faces"] = {"speed": f[:5], "flat": f[5:]}
                    with self.lock: self.last = (float(p[1]), float(p[2]), int(p[3]), int(p[4]), time.perf_counter(), ex)
            except Exception:
                pass

    def angles(self, max_age=0.5):
        """(yaw, pitch, screen_open, seq) or None when the mod is not sending."""
        with self.lock: l = self.last
        if not l or time.perf_counter() - l[4] > max_age: return None
        return l[0], l[1], l[2], l[3]

    def send(self, text):
        """Command to the mod (UDP 127.0.0.1:25578)."""
        try:
            if self.sock: self.sock.sendto(text.encode("ascii"), ("127.0.0.1", 25578))
        except OSError:
            pass

    def info(self, max_age=0.5):
        """Extra data from the STB2 packet (position, onGround, block under the crosshair) or None."""
        with self.lock: l = self.last
        if not l or time.perf_counter() - l[4] > max_age: return None
        return l[5]

    def wait_new(self, seq, timeout=0.3):
        end = time.perf_counter() + timeout
        while time.perf_counter() < end:
            a = self.angles()
            if a and a[3] != seq: return a
            time.sleep(0.002)
        return self.angles()


# ---------------------------------------------------------------- backends
class Backend:
    """Dry-run backend (records events). Used for tests and on non-Windows."""
    def __init__(self):
        self.events = []; self.hwnd = None; self.title = ""; self.fg = True; self.phys = set()
    def refresh(self): return self.hwnd
    def linear_mouse(self, on): pass
    def grab_gray(self, full=False): raise RuntimeError("screen capture is only available on Windows")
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
            try: U32.SetProcessDPIAware()          # so the capture rectangle is in real pixels
            except Exception: pass
            self._sct = None

        def grab_rgb(self):
            """Capture the full Lunar/Minecraft client in RGB for F3 OCR."""
            import mss, numpy as np
            if not self.hwnd: raise RuntimeError("game window not found")
            r = wintypes.RECT(); U32.GetClientRect(self.hwnd, ctypes.byref(r))
            p = wintypes.POINT(0, 0); U32.ClientToScreen(self.hwnd, ctypes.byref(p))
            if r.right <= 0 or r.bottom <= 0: raise RuntimeError("game client has zero size")
            if self._sct is None: self._sct = mss.mss()
            img = np.asarray(self._sct.grab({"left": p.x, "top": p.y, "width": r.right, "height": r.bottom}))
            return np.ascontiguousarray(img[:, :, :3][:, :, ::-1])

        def grab_gray(self, full=False):
            import mss, numpy as np
            if not self.hwnd: raise RuntimeError("game window not found")
            r = wintypes.RECT(); U32.GetClientRect(self.hwnd, ctypes.byref(r))
            p = wintypes.POINT(0, 0); U32.ClientToScreen(self.hwnd, ctypes.byref(p))
            if self._sct is None: self._sct = mss.mss()
            img = np.asarray(self._sct.grab({"left": p.x, "top": p.y, "width": r.right, "height": r.bottom}))
            h, w = img.shape[:2]; st = max(1, w // 320)
            g = img[::st, ::st, :3].mean(axis=2)                   # ~320 px wide, cheap
            h2, w2 = g.shape; h2 -= h2 % 2; w2 -= w2 % 2
            g = g[:h2, :w2].reshape(h2 // 2, 2, w2 // 2, 2).mean(axis=(1, 3))   # ~160 px wide, square pixels
            if not full:
                n = g.shape[0]; g = g[int(n * .10):int(n * .78)]   # skip the HUD rows
            return g

        @staticmethod
        def _title(h):
            n = U32.GetWindowTextLengthW(h)
            if n <= 0: return ""
            buf = ctypes.create_unicode_buffer(n + 1)
            U32.GetWindowTextW(h, buf, n + 1)
            return buf.value

        def linear_mouse(self, on):
            """Disable 'Enhance pointer precision' for this session (restored when switched off)."""
            try:
                if on and not hasattr(self, "_saved"):
                    arr = (ctypes.c_int * 3)(); U32.SystemParametersInfoW(0x0003, 0, arr, 0)
                    spd = ctypes.c_int(0); U32.SystemParametersInfoW(0x0070, 0, ctypes.byref(spd), 0)
                    self._saved = (list(arr), spd.value)
                    flat = (ctypes.c_int * 3)(0, 0, 0); U32.SystemParametersInfoW(0x0004, 0, flat, 0)
                    U32.SystemParametersInfoW(0x0071, 0, ctypes.c_void_p(10), 0)
                elif not on and hasattr(self, "_saved"):
                    arr = (ctypes.c_int * 3)(*self._saved[0]); U32.SystemParametersInfoW(0x0004, 0, arr, 0)
                    U32.SystemParametersInfoW(0x0071, 0, ctypes.c_void_p(self._saved[1]), 0)
                    del self._saved
            except Exception:
                pass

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



def _camera_resource(name):
    root = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(root, "camera-agent", name)


class NoModLink:
    """Compatibility shim: no UDP telemetry mod is required or started."""
    def __init__(self):
        self.lock = threading.Lock()
        self.rec = []
        self.rec_on = False
    def angles(self): return None
    def info(self): return None
    def send(self, _message): return False
    def wait_new(self, _sequence, _timeout=0.3): return False


class CameraAgentClient:
    """Persistent loopback client plus dynamic JVM attach for the in-process camera agent."""
    PORT = 47623
    def __init__(self, log=lambda _m: None):
        self.log = log
        self._sock = None
        self._file = None
        self._lock = threading.RLock()
        self.java = None
        self.last_error = "Camera Agent is not attached"

    @staticmethod
    def _no_window():
        return getattr(subprocess, "CREATE_NO_WINDOW", 0)

    def _java_candidates(self):
        found = []
        home = os.environ.get("JAVA_HOME")
        if home:
            p = os.path.join(home, "bin", "java.exe")
            if os.path.isfile(p): found.append(p)
        path_java = shutil.which("java.exe") or shutil.which("java")
        if path_java: found.append(path_java)
        for base in (os.environ.get("ProgramFiles", r"C:\Program Files"),
                     os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")):
            for pattern in ("Eclipse Adoptium/*/bin/java.exe", "Java/jdk*/bin/java.exe",
                            "Microsoft/jdk*/bin/java.exe", "Zulu/*/bin/java.exe"):
                try:
                    for p in glob.glob(os.path.join(base, pattern)):
                        if os.path.isfile(p): found.append(p)
                except Exception:
                    pass
        return list(dict.fromkeys(found))

    def _run_helper(self, args, timeout=10):
        helper = _camera_resource("AttachHelper.jar")
        if not os.path.isfile(helper):
            raise RuntimeError("AttachHelper.jar is missing from the EXE package")
        errors = []
        candidates = [self.java] if self.java else self._java_candidates()
        for java in candidates:
            if not java: continue
            try:
                ver = subprocess.run([java, "-version"], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                     text=True, timeout=4, creationflags=self._no_window())
                text_ver = ver.stderr or ver.stdout or ""
                m = re.search(r'version "(?:1\.)?(\d+)', text_ver)
                major = int(m.group(1)) if m else 8
                cp = helper
                command = [java]
                if major >= 9:
                    command += ["--add-modules", "jdk.attach"]
                else:
                    jdk_home = os.path.dirname(os.path.dirname(java))
                    tools = os.path.join(jdk_home, "lib", "tools.jar")
                    if os.path.isfile(tools): cp += os.pathsep + tools
                command += ["-cp", cp, "dev.ayoub.stbcamera.attach.AttachHelper"] + list(args)
                proc = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                                      timeout=timeout, creationflags=self._no_window())
                if proc.returncode == 0:
                    self.java = java
                    return (proc.stdout or "").strip()
                errors.append("%s: %s" % (java, (proc.stderr or proc.stdout or "Attach helper failed").strip()))
                self.java = None
            except Exception as exc:
                errors.append("%s: %s" % (java, exc))
        raise RuntimeError(" | ".join(errors[-3:]) or
                           "A JDK with Java Attach API is required. Set JAVA_HOME to a JDK.")

    def _close_socket(self):
        try:
            if self._file: self._file.close()
        except Exception: pass
        try:
            if self._sock: self._sock.close()
        except Exception: pass
        self._file = self._sock = None

    def _request(self, command, timeout=0.6):
        with self._lock:
            try:
                if self._sock is None:
                    self._sock = socket.create_connection(("127.0.0.1", self.PORT), timeout=timeout)
                    self._sock.settimeout(timeout)
                    self._file = self._sock.makefile("rwb")
                self._file.write((command.strip() + "\n").encode("ascii"))
                self._file.flush()
                line = self._file.readline()
                if not line: raise OSError("Camera Agent closed the connection")
                return line.decode("utf-8", errors="replace").strip()
            except OSError as exc:
                self.last_error = str(exc)
                self._close_socket()
                return None

    def connected(self):
        return self._request("PING", 0.35) == "PONG|1.0"

    def core_status(self):
        """Return the load state of the complete embedded Speed Telly game core."""
        raw = self._request("CORE_STATUS", 0.5)
        if raw and raw.startswith("CORE|"):
            parts = raw.split("|", 2)
            return (parts[1], parts[2] if len(parts) > 2 else "")
        self.last_error = raw or "Embedded Speed Telly core is not responding"
        return None

    def attach(self):
        agent = _camera_resource("CameraAgent.jar")
        if not os.path.isfile(agent):
            raise RuntimeError("CameraAgent.jar is missing from the EXE package")
        output = self._run_helper(["list"], timeout=10)
        candidates = []
        for line in output.splitlines():
            bits = line.split("|", 1)
            if len(bits) != 2: continue
            pid, name = bits
            low = name.lower()
            score = sum(weight for token, weight in (
                ("net.minecraft", 5), ("launchwrapper", 5), ("minecraft", 4),
                ("lunar", 3), ("moonsworth", 3), ("clientmain", 2)) if token in low)
            if score: candidates.append((score, pid, name))
        if not candidates:
            raise RuntimeError("No Minecraft/Lunar Java process found. Start Minecraft 1.8.9 and enter a world.")
        candidates.sort(reverse=True)
        score, pid, name = candidates[0]
        self.log("Game JVM found: PID %s — %s" % (pid, name[:100]))
        result = self._run_helper(["attach", pid, agent], timeout=15)
        if "ATTACHED|" not in result:
            raise RuntimeError(result or "Attach helper did not confirm injection")
        deadline = time.time() + 12.0
        while time.time() < deadline:
            if self.connected():
                self.last_error = "connected"
                return "Camera Agent attached to Minecraft PID %s" % pid
            time.sleep(0.2)
        raise RuntimeError("Agent loaded but Minecraft did not answer on 127.0.0.1:47623")

    def status(self):
        raw = self._request("STATUS", 0.5)
        if not raw or not raw.startswith("OK|"): return None
        p = raw.split("|")
        try:
            return {"yaw": float(p[1]), "pitch": float(p[2]), "screen_open": bool(int(p[3])),
                    "sequence": int(p[4]), "x": float(p[5]), "y": float(p[6]), "z": float(p[7]),
                    "control": p[8] if len(p) > 8 else "FREE"}
        except (ValueError, IndexError):
            self.last_error = "Invalid Camera Agent status: " + raw
            return None

    def angles(self):
        state = self.status()
        if not state: return None
        return state["yaw"], state["pitch"], state["screen_open"], state["sequence"]

    def rotate_degrees(self, yaw, pitch):
        raw = self._request("ROTATE %.6f %.6f" % (yaw, pitch), 0.5)
        if raw and raw.startswith("OK|"): return True
        self.last_error = raw or "Camera Agent is disconnected"
        return False

    def look(self, yaw, pitch):
        raw = self._request("LOOK %.6f %.6f" % (yaw, pitch), 0.5)
        return bool(raw and raw.startswith("OK|"))

    def wait_new(self, sequence, timeout=0.5):
        end = time.perf_counter() + timeout
        while time.perf_counter() < end:
            state = self.status()
            if state and state["sequence"] != sequence: return True
            time.sleep(0.01)
        return False

    def disable(self):
        self._request("DISABLE", 0.3)

    def panic_core(self):
        raw = self._request("CORE_PANIC", 0.5)
        return bool(raw and raw.startswith("OK|"))

    def close(self):
        self.panic_core()
        self.disable()
        with self._lock: self._close_socket()


# ---------------------------------------------------------------- engine
class Engine(threading.Thread):
    def __init__(self, backend, cfg, log):
        super().__init__(daemon=True)
        self.b, self.cfg, self.log = backend, cfg, log
        self.rng = random.Random()
        self.armed = False; self.quit = False; self.panic = False
        self.test_request = False; self.focus_request = False; self.calib_request = False
        self.down = set(); self.rmb = False
        self.pitch_deg = 25.0
        self.total_segments = 0; self.last_cps = 0.0
        self._prev_view = None; self._frozen = 0
        self.link = NoModLink()  # No Minecraft mod / UDP link is loaded.
        self.camera = CameraAgentClient(self.log)
        self._camera_state = None
        self._core_state = None
        self._camera_error_reported = False
        self.screen_reader = None
        if hasattr(self.b, "grab_rgb"):
            try:
                self.screen_reader = ScreenStateReader(self.b.grab_rgb, self.log, interval=0.08)
                self.screen_reader.start()
            except Exception as exc:
                self.log("F3 screen reader could not start: %s" % exc)
        self.yaw_ref = None; self._link_state = None; self.ledge = None; self.outward = None; self.start_y = None
        self.profile = None; self.rec_toggle = False; self.recording = False; self.load_profile()

    # --- helpers
    def cpd(self):
        # The in-game agent accepts degrees directly; Windows mouse sensitivity is irrelevant.
        return 1.0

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
        try: self.camera.disable()
        except Exception: pass

    def wait_until(self, t):
        while True:
            d = t - time.perf_counter()
            if d <= 0: return
            if d > 0.003: time.sleep(d - 0.0015)

    def sleep(self, s):
        end = time.perf_counter() + s
        while time.perf_counter() < end and not self.panic: self.wait_until(min(end, time.perf_counter() + 0.01))

    def move_counts(self, dx, dy, chunk=120):
        # dx/dy are now degree deltas. Apply them inside Minecraft, never to the Windows cursor.
        while (dx or dy) and not self.panic:
            sx = max(-chunk, min(chunk, dx)); sy = max(-chunk, min(chunk, dy))
            if not self.camera.rotate_degrees(float(sx) / self.cpd(), float(sy) / self.cpd()):
                if not self._camera_error_reported:
                    self.log("CAMERA SAFE STOP: attach Camera Agent first. No mouse-injection fallback is used. " + self.camera.last_error)
                    self._camera_error_reported = True
                self.panic = True
                return
            dx -= sx; dy -= sy
            time.sleep(0.002)

    # --- record the original mod, then copy its movement
    def _profile_dir(self):
        d = os.path.join(os.path.expanduser("~"), "stb_profiles"); os.makedirs(d, exist_ok=True); return d

    def load_profile(self):
        try:
            path = self.cfg.get("profile_path") or os.path.join(self._profile_dir(), "current.json")
            with open(path, "r", encoding="utf-8") as f: self.profile = json.load(f)
            if not self.profile or not self.profile.get("segments"): self.profile = None
        except Exception:
            self.profile = None

    def mod_rec_toggle(self):
        if not self.recording:
            with self.link.lock: self.link.rec = []; self.link.rec_on = True
            self.recording = True
            self.log("RECORDING the mod: play with the original Speed Telly mod now (Forge 1.8.9 trace build). Press 'Record mod' again to stop.")
            return
        with self.link.lock: self.link.rec_on = False; events = list(self.link.rec); self.link.rec = []
        self.recording = False
        prof = build_profile(events)
        if not prof:
            self.log("Recording stopped: no bridging found (is the trace mod running and was it used?). Packets: %d" % len(events)); return
        d = self._profile_dir(); path = os.path.join(d, time.strftime("profile_%Y%m%d_%H%M%S.json"))
        for pth in (path, os.path.join(d, "current.json")):
            with open(pth, "w", encoding="utf-8") as f: json.dump(prof, f)
        self.cfg["profile_path"] = os.path.join(d, "current.json"); save_cfg(self.cfg); self.profile = prof
        sg = prof["segments"]
        self.log("Profile saved (%d segments, avg %.2f s, avg %.1f clicks): %s" % (
            len(sg), sum(x["dur"] for x in sg) / len(sg), sum(len(x["clicks"]) for x in sg) / len(sg), path))

    def copy_on(self):
        # Recorded replay needs per-tick mod telemetry; in no-mod mode use the
        # live F3 face-target path instead of falling back to blind replay.
        return bool(self.cfg.get("copy_mod")) and bool(self.profile) and self.link_ok()

    def pick_replay(self, first):
        sg = self.profile["segments"]
        if first or len(sg) < 3: return sg[0]
        return self.rng.choice(sg[1:])

    def segment_replay(self, seg):
        """Re-run one recorded segment of the original mod: same camera curves, same key timing, same click times;
        corrected with the live link (start pose, exact face aim, landing sync)."""
        cfg, rng = self.cfg, self.rng
        cpd = self.cpd(); dur = seg["dur"]; keys, yaw_pts, pit_pts = seg["keys"], seg["yaw"], seg["pitch"]
        clicks = list(seg["clicks"])
        yaw0, p_start = interp(yaw_pts, 0.0), interp(pit_pts, 0.0)
        use_faces = bool(cfg.get("face_pitch", True)) and self.link_ok() and self.outward is not None
        if use_faces: self.refresh_ledge()
        if self.link_ok():                                       # absolute start pose = recorded start pose
            a = self.link.angles()
            if a:
                if self.yaw_ref is None: self.yaw_ref = a[0]
                ey = self._wrap(self.yaw_ref + yaw0 - a[0]); ep = p_start - a[1]
                dx0 = int(round(ey * cpd)) if abs(ey) < 30 else 0; dy0 = int(round(ep * cpd)) if abs(ep) < 25 else 0
                if dx0 or dy0: self.move_counts(dx0, dy0)
        aim_on = bool(cfg.get("crosshair_aim", True)) and self.link_ok() and self.link.info() is not None and self.outward is not None
        k0 = clicks[0] - 0.12 * dur if clicks else 9e9; k1 = clicks[-1] + 0.04 if clicks else -1.0
        self.mark("replay start dur=%.2f clicks=%d" % (dur, len(clicks)))
        self.press("sprint", True)
        sx = sy = trim = xtrim = 0; kidx = cidx = 0; n_click = 0; yaw_t = None; yseq = -1; pp_over = None
        srch = {"off": 0.0, "dir": -1.0, "t": 0.0, "found": False}; up_at = 0.0
        t0 = time.perf_counter()
        while not self.panic and self.hold_ok():
            now = time.perf_counter(); t = now - t0
            if t >= dur:
                inf = self.link.info()
                if not (inf and inf["ground"] == 0 and t < dur + 0.12): break       # wait for the real landing, like the original timing
            while kidx < len(keys) and keys[kidx][0] <= t:
                _, f, bk, l, r, j = keys[kidx]
                self.press("forward", bool(f)); self.press("back", bool(bk)); self.press("left", bool(l)); self.press("right", bool(r)); self.press("jump", bool(j)); kidx += 1
            tt = min(t, dur)
            yt = interp(yaw_pts, tt) - yaw0; pt = interp(pit_pts, tt)
            in_win = k0 <= t <= k1
            if use_faces and in_win:
                v = self.face_aim("speed")
                if v is not None: pp_over = v[0]; yaw_t = v[1] if v[1] == v[1] else None
                a = self.link.angles()
                if yaw_t is not None and a and a[3] != yseq:
                    yseq = a[3]; e = self._wrap(yaw_t - a[0])
                    if abs(e) <= 25.0: xtrim += int(round(max(-3.0, min(3.0, 0.4 * e)) * cpd))
            elif xtrim:
                xtrim = int(xtrim * 0.92)
            if pp_over is not None and in_win: pt = pp_over
            if aim_on and in_win and not srch["found"] and pp_over is None:
                if self.crosshair_ok(): srch["found"] = True
                elif now - srch["t"] >= 0.015:
                    srch["t"] = now; step = 2.5 * srch["dir"]
                    if abs(srch["off"] + step) > 14.0: srch["dir"] = -srch["dir"]; step = 2.5 * srch["dir"]
                    srch["off"] += step; trim += int(round(step * cpd))
            if aim_on and t > k1 and srch["off"]: trim -= int(round(srch["off"] * cpd)); srch["off"] = 0.0
            dx = int(round(yt * cpd)) + xtrim - sx; dy = int(round((pt - p_start) * cpd)) + trim - sy
            if dx or dy: self.move_counts(dx, dy); sx += dx; sy += dy
            if self.rmb and now >= up_at: self.b.mouse_button(False); self.rmb = False
            if cidx < len(clicks) and t >= clicks[cidx] and not self.rmb:
                if not aim_on or self.crosshair_ok():
                    self.b.mouse_button(True); self.rmb = True; up_at = now + rng.uniform(.006, .013); self.mark("click"); cidx += 1; n_click += 1
                elif t > clicks[cidx] + 0.08: cidx += 1           # the aim was not valid in time: skip this click, never place wrong
            self.wait_until(now + 0.002)
        dx = int(round((interp(yaw_pts, dur) - yaw0) * cpd)) - sx
        if dx: self.move_counts(dx, 0)
        if self.rmb: self.b.mouse_button(False); self.rmb = False
        self.press("jump", False)
        self.mark("replay end clicks=%d/%d" % (n_click, len(clicks)))
        self.total_segments += 1
        self.log("copy: %d/%d clicks, %.2f s" % (n_click, len(clicks), time.perf_counter() - t0))

    def link_ok(self):
        # Legacy StbLink telemetry is deliberately disabled; camera control is provided by CameraAgent.
        return False

    def screen_state(self, max_age=0.65):
        return self.screen_reader.get(max_age) if self.screen_reader is not None else None

    def pose_snapshot(self, max_age=0.65):
        """Current in-game camera pose; Camera Agent is authoritative when attached."""
        a = self.camera.angles()
        if a and not a[2]: return a[0], a[1], a[3]
        s = self.screen_state(max_age)
        if s: return s.yaw, s.pitch, s.sequence
        return None

    def wait_screen_after(self, sequence, timeout=0.9):
        end = time.perf_counter() + timeout
        while time.perf_counter() < end and not self.panic:
            pose = self.pose_snapshot(max_age=1.0)
            if pose and pose[2] != sequence: return pose
            time.sleep(0.01)
        return self.pose_snapshot(max_age=1.0)

    def screen_steer(self, yaw=None, pitch=None, iterations=12, tolerance=0.45):
        """Closed-loop correction from exact camera angles read inside Minecraft."""
        for _ in range(iterations):
            pose = self.pose_snapshot(max_age=0.8)
            if not pose: return False
            ey = self._wrap(yaw - pose[0]) if yaw is not None else 0.0
            ep = pitch - pose[1] if pitch is not None else 0.0
            if abs(ey) <= tolerance and abs(ep) <= tolerance: return True
            dx = max(-8.0, min(8.0, ey * 0.72))
            dy = max(-8.0, min(8.0, ep * 0.72))
            if abs(dx) > 0.01 or abs(dy) > 0.01: self.move_counts(dx, dy)
            self.wait_screen_after(pose[2], 0.7)
        pose = self.pose_snapshot(max_age=0.8)
        if not pose: return False
        return (yaw is None or abs(self._wrap(yaw - pose[0])) <= 1.25) and (pitch is None or abs(pitch - pose[1]) <= 1.25)

    @staticmethod
    def _wrap(d): return (d + 180.0) % 360.0 - 180.0

    _OUT = {3: (0, 1), 4: (-1, 0), 2: (0, -1), 5: (1, 0)}      # EnumFacing index -> (dx, dz): south, west, north, east

    def init_bridge(self):
        """Find the takeoff block and straight bridge axis from live game telemetry."""
        self.ledge = self.outward = None
        a = self.link.angles(); inf = self.link.info()
        if a and inf:
            self.outward = cardinal_from_yaw(a[0])
            x, y, z = inf["pos"]
            self.ledge = (int(math.floor(x)), int(math.floor(y)) - 1, int(math.floor(z)))
            self.start_y = y
            self.bridge_set()
            return

        # Standalone path: vanilla 1.8.9 F3 exposes XYZ, numeric yaw/pitch and
        # Looking at coordinates, so no Forge/Weave/mod is required.
        s = self.screen_state(max_age=0.8)
        if not s: return
        self.outward = cardinal_from_yaw(s.yaw)
        self.ledge = (int(math.floor(s.x)), int(math.floor(s.y)) - 1, int(math.floor(s.z)))
        self.start_y = s.y
        self.yaw_ref = s.yaw
        self.log("Standalone telemetry: F3 pose and block coordinates detected.")

    def bridge_set(self, ledge=None):
        """Tell the mod which ledge/direction to compute the exact face pitches for."""
        if ledge is not None: self.ledge = ledge
        if self.ledge is not None and self.outward is not None:
            self.link.send("SET %d %d %d %d" % (*self.ledge, self.outward))

    def refresh_ledge(self):
        """New takeoff block = the block under the feet right now."""
        if self.outward is None: return
        inf = self.link.info() if self.link_ok() else None
        if inf:
            x, y, z = inf["pos"]
            ledge = (int(math.floor(x)), int(math.floor(y)) - 1, int(math.floor(z)))
        else:
            s = self.screen_state(max_age=0.6)
            if not s: return
            x, y, z = s.position
            ledge = (int(math.floor(x)), int(math.floor(y)) - 1, int(math.floor(z)))
        if self.link_ok():
            self.bridge_set(ledge)
        else:
            self.ledge = ledge

    def face_aim(self, series):
        """(pitch, yaw) from the mod's raycast for the first face of this series that is not built yet, or None. yaw may be NaN."""
        inf = self.link.info()
        if not inf or "faces" not in inf or inf.get("ledge") != self.ledge: return None
        for pitch, yaw, placed in inf["faces"][series]:
            if placed: continue
            return (pitch, yaw) if (pitch == pitch and 35.0 <= pitch <= 89.0) else None
        return None

    def screen_face_aim(self, series, index, candidate_index=0):
        """Return one exact target (pitch,yaw,Face) using the same five-face layout as BridgeAim."""
        s = self.screen_state(max_age=0.28)
        if not s or self.ledge is None or self.outward is None or index >= 5:
            return None
        face = screen_face_for(series, self.ledge, self.outward, index)
        candidates = screen_aim_candidates(s.position, face, self.outward)
        if not candidates: return None
        candidate_index = max(0, min(candidate_index, len(candidates) - 1))
        pitch, yaw = candidates[candidate_index]
        return pitch, yaw, face, len(candidates)

    def screen_crosshair_ok(self, face):
        # Placement requires a very recent F3 frame; stale camera/target data is unsafe.
        s = self.screen_state(max_age=0.20)
        return bool(s and face is not None and screen_validate_face(s, face))

    def face_pitch(self, series):
        r = self.face_aim(series); return r[0] if r else None

    def align_yaw(self):
        """Face the bridge axis exactly at the start using live pose feedback."""
        if self.outward is None: return
        axis = {3: 0.0, 4: 90.0, 2: 180.0, 5: 270.0}[self.outward]
        if self.link_ok():
            for _ in range(8):
                a = self.link.angles()
                if not a: return
                err = self._wrap(axis - a[0])
                if abs(err) < 0.25: break
                seq = a[3]; self.move_counts(int(round(err * self.cpd())), 0); self.link.wait_new(seq, 0.3); self.sleep(0.04)
            a = self.link.angles()
            if a: self.yaw_ref = a[0]
        else:
            self.screen_steer(yaw=axis, iterations=14, tolerance=0.4)
            s = self.screen_state(max_age=0.8)
            if s: self.yaw_ref = s.yaw

    # --- run recorder: one CSV per sequence in %USERPROFILE%\stb_logs (send it to whoever is debugging)
    def rec_start(self):
        try:
            d = os.path.join(os.path.expanduser("~"), "stb_logs"); os.makedirs(d, exist_ok=True)
            self.rec_path = os.path.join(d, time.strftime("run_%Y%m%d_%H%M%S.csv"))
            self.rec_f = open(self.rec_path, "w", buffering=1); self.rec_lock = threading.Lock(); self.rec_t0 = time.perf_counter(); self.rec_on = True
            self.rec_f.write("t,yaw,pitch,x,y,z,ground,hit,side,bx,by,bz,ledge,event\n")
            threading.Thread(target=self._rec_loop, daemon=True).start()
        except Exception:
            self.rec_on = False

    def _rec_row(self, ev=""):
        a = self.link.angles(); inf = self.link.info()
        if not a:
            s = self.screen_state(max_age=0.7)
            if not s:
                row = "%.3f,,,,,,,,,,,,,%s\n" % (time.perf_counter() - self.rec_t0, ev)
            else:
                blk = s.target or (0, 0, 0)
                row = "%.3f,%.2f,%.2f,%.3f,%.3f,%.3f,-1,%d,-1,%d,%d,%d,%s,%s\n" % (
                    time.perf_counter() - self.rec_t0, s.yaw, s.pitch, s.x, s.y, s.z,
                    1 if s.target else 0, blk[0], blk[1], blk[2],
                    "%d:%d:%d" % self.ledge if self.ledge else "", ev)
        else:
            x, y, z = inf["pos"] if inf else (0, 0, 0)
            blk = inf["block"] if inf else (0, 0, 0)
            row = "%.3f,%.2f,%.2f,%.3f,%.3f,%.3f,%d,%d,%d,%d,%d,%d,%s,%s\n" % (
                time.perf_counter() - self.rec_t0, a[0], a[1], x, y, z, inf["ground"] if inf else -1, inf["hit"] if inf else -1,
                inf["side"] if inf else -1, blk[0], blk[1], blk[2], "%d:%d:%d" % self.ledge if self.ledge else "", ev)
        with self.rec_lock:
            try: self.rec_f.write(row)
            except Exception: pass

    def _rec_loop(self):
        while getattr(self, "rec_on", False):
            self._rec_row(); time.sleep(1 / 30)

    def mark(self, ev):
        if getattr(self, "rec_on", False): self._rec_row(ev)

    def rec_stop(self):
        if getattr(self, "rec_on", False):
            self.rec_on = False; time.sleep(0.1)
            try: self.rec_f.close()
            except Exception: pass
            self.log("run log saved: " + self.rec_path)

    def fell(self):
        inf = self.link.info() if self.link_ok() else None
        if inf:
            return self.start_y is not None and inf["pos"][1] < self.start_y - 4.0
        s = self.screen_state(max_age=0.7)
        return bool(s) and self.start_y is not None and s.y < self.start_y - 4.0

    def crosshair_ok(self):
        """True when the crosshair is on a face the bridge can be extended from (same idea as the original mod's raycast check)."""
        inf = self.link.info()
        if not inf or not inf["hit"] or self.outward is None: return False
        if inf["side"] not in (self.outward, 1): return False
        if self.ledge is None: return True
        ox, oz = self._OUT[self.outward]
        dx, dy, dz = (inf["block"][i] - self.ledge[i] for i in range(3))
        along = dx * ox + dz * oz; lateral = dx * oz - dz * ox
        return -1 <= along <= 12 and lateral == 0 and 0 <= dy <= 3

    def link_calibrate(self):
        """Exact calibration from the game's own numbers: send known counts, read how many degrees they turned."""
        cpd0 = self.cpd(); scale0 = self.cfg["mouse_scale"]
        a0 = self.link.angles()
        if not a0 or a0[2]:
            self.log("Link calibrate: no data from the game (mod not loaded?) or a menu is open."); return False
        start_yaw, ratios = a0[0], []
        for deg in (20.0, -20.0, 20.0):
            a = self.link.angles(); seq = a[3]
            self.move_counts(int(round(deg * cpd0)), 0); self.link.wait_new(seq, 0.4); self.sleep(0.25)
            b = self.link.angles()
            if not b: self.log("Link calibrate: lost the link."); return False
            ratios.append(abs(b[0] - a[0]) / abs(deg))
        ratios.sort(); k = ratios[1]
        if k < 0.02:
            self.log("Link calibrate: the camera did not move - is the game focused (Raw Input OFF)?"); return False
        new = max(0.05, min(40.0, scale0 / k))
        self.cfg["mouse_scale"] = round(new, 4); self.cfg["calibrated"] = True; save_cfg(self.cfg)
        self.new_scale = new
        for _ in range(4):                                     # return to the starting view
            a = self.link.angles()
            if not a: break
            err = self._wrap(start_yaw - a[0])
            if abs(err) < 0.2: break
            seq = a[3]; self.move_counts(int(round(err * self.cpd())), 0); self.link.wait_new(seq, 0.3); self.sleep(0.1)
        self.log(f"Link calibrate OK: mouse scale {scale0:.4f} -> {new:.4f} (exact, from the game's own angles). Saved.")
        self.log("@scale=%.4f" % new)
        return True

    def screen_calibrate(self):
        """Calibrate mouse counts against Minecraft's actual F3 yaw values, without a mod."""
        s0 = self.screen_state(max_age=1.0)
        if not s0:
            self.log("F3 calibration unavailable: press F3 and keep the debug text visible.")
            return False
        cpd0 = self.cpd(); scale0 = self.cfg["mouse_scale"]
        start_yaw = s0.yaw
        ratios = []
        for degrees in (18.0, -18.0, 18.0):
            before = self.screen_state(max_age=0.8)
            if not before:
                self.log("F3 calibration stopped: debug text became unreadable.")
                return False
            self.move_counts(int(round(degrees * cpd0)), 0)
            after = self.wait_screen_after(before.sequence, 1.2)
            if not after:
                self.log("F3 calibration stopped: no fresh yaw reading.")
                return False
            actual = abs(self._wrap(after.yaw - before.yaw))
            ratios.append(actual / abs(degrees))
        ratios.sort()
        factor = ratios[1]
        if factor < 0.05 or factor > 3.0:
            self.log("F3 calibration rejected: camera response was not stable.")
            return False
        new = max(0.05, min(40.0, scale0 / factor))
        self.cfg["mouse_scale"] = round(new, 4)
        self.cfg["calibrated"] = True
        save_cfg(self.cfg)
        restored = self.screen_steer(yaw=start_yaw, iterations=16, tolerance=0.5)
        self.log("F3 calibration %s: mouse scale %.4f -> %.4f (median response %.3f)." % (
            "OK" if restored else "saved; view restore needs adjustment", scale0, new, factor))
        self.log("@scale=%.4f" % new)
        return restored

    def zero_pitch(self, to):
        # Closed-loop pitch alignment using exact in-game camera telemetry.
        try:
            for _ in range(10):
                a = self.camera.angles()
                if not a or a[2]: break
                err = to - a[1]
                if abs(err) < 0.3: break
                seq = a[3]; self.move_counts(0, err); self.camera.wait_new(seq, 0.3); self.sleep(0.04)
            a = self.camera.angles()
            if a and not a[2]:
                self.pitch_deg = a[1]
                return
        except Exception:
            pass
        # Standalone: use the numeric F3 pitch as closed-loop feedback; never assume
        # the configured mouse sensitivity is exact.
        s = self.screen_state(max_age=0.8)
        if s:
            self.screen_steer(pitch=float(to), iterations=14, tolerance=0.45)
            s = self.screen_state(max_age=0.8)
            if s:
                self.pitch_deg = s.pitch
                self.log("F3 pitch aligned: %.2f deg" % s.pitch)
                return
        self.log("SAFE STOP: exact camera angles are unavailable; pitch was not moved blindly.")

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

    # --- screen assist (all optional: any failure just switches it off)
    def vision_on(self):
        if not self.cfg.get("vision"): return False
        try:
            import numpy  # noqa
            if not hasattr(self.b, "grab_gray_sim"): import mss  # noqa
            return True
        except Exception:
            return False

    def grab_full(self):
        g = self.b.grab_gray_sim(True) if hasattr(self.b, "grab_gray_sim") else self.b.grab_gray(full=True)
        return g

    def f_px(self, H):
        ppd = float(self.cfg.get("px_per_deg") or 0.0)
        if ppd > 0: return ppd * 180.0 / math.pi
        return (H / 2.0) / math.tan(math.radians(self.cfg.get("fov_v", 70.0)) / 2.0)

    def pitch_error(self, target):
        """Returns (error_deg, measured_deg) from the live in-process camera."""
        a = self.camera.angles()
        if a and not a[2]: return target - a[1], a[1]
        s = self.screen_state(max_age=0.65)
        if s: return target - s.pitch, s.pitch
        try:
            g = self.grab_full()
            est = measure_pitch(g, self.f_px(g.shape[0]))
            self._watch(g)
            if est is None: return None
            return target - est, est
        except Exception as e:
            self.log("screen assist off: %s" % e); self.cfg["vision"] = False
            return None

    def _watch(self, g):
        """Stop when the picture stops changing (menu open, game frozen, wrong window)."""
        import numpy as np
        a = np.asarray(g, np.float32); a = (a - a.mean()) / (float(a.std()) or 1.0)
        if self._prev_view is not None and float(np.abs(a - self._prev_view).mean()) < 0.008:      # truly identical frames only
            self._frozen += 1
            if self._frozen >= 2:
                self.log("Screen is not changing - stopped (menu open or game frozen?)"); self.panic = True
        else:
            self._frozen = 0
        self._prev_view = a

    # --- one jump
    def segment(self, kind, jump=True):
        cfg, rng, P = self.cfg, self.rng, SEGMENTS[kind]
        dur = cfg[P["key"]] * 0.05 * rng.uniform(.98, 1.02)
        sign = 1 if cfg["direction"] == "right" else -1
        turn = cfg["turn_deg"] * rng.uniform(.97, 1.0) * sign
        p_start, pp, p_end = self.pitch_deg, rng.uniform(*P["pp"]), rng.uniform(*P["fp"])
        lag = rng.uniform(.05, .10)
        b0, b1 = (x * dur for x in P["back"]); k0, k1 = (x * dur for x in P["place"]); f0, f1 = (x * dur for x in P["fwd"])
        cpd = self.cpd(); sx = sy = 0; trim = 0; xtrim = 0; measured = False; yaw_t = None; yseq = -1
        link_mode = self.link_ok()
        screen_mode = not link_mode
        if screen_mode:
            initial_pose = self.screen_state(max_age=0.8)
            if initial_pose:
                p_start = initial_pose.pitch
                self.pitch_deg = initial_pose.pitch
        if screen_mode and not self.screen_state(max_age=0.8):
            self.log("SAFE STOP: no readable Minecraft F3 data. Press F3; no blind clicks were sent.")
            return
        if screen_mode and (self.ledge is None or self.outward is None):
            self.init_bridge()
        if screen_mode and (self.ledge is None or self.outward is None):
            self.log("SAFE STOP: player position / bridge direction could not be read from F3.")
            return
        self.mark("seg %s start" % kind)
        vis = self.vision_on() or link_mode
        if link_mode:                                               # absolute pose correction: errors can never pile up
            a = self.link.angles()
            if a:
                if self.yaw_ref is None: self.yaw_ref = a[0]
                ey = self._wrap(self.yaw_ref - a[0]); ep = p_start - a[1]
                dx0 = int(round(ey * cpd)) if abs(ey) < 30 else 0; dy0 = int(round(ep * cpd)) if abs(ep) < 25 else 0
                if dx0 or dy0: self.move_counts(dx0, dy0)
        elif screen_mode:
            s = self.screen_state(max_age=0.8)
            if s:
                if self.yaw_ref is None: self.yaw_ref = s.yaw
                ey = self._wrap(self.yaw_ref - s.yaw); ep = p_start - s.pitch
                dx0 = int(round(ey * cpd)) if abs(ey) < 30 else 0
                dy0 = int(round(ep * cpd)) if abs(ep) < 25 else 0
                if dx0 or dy0: self.move_counts(dx0, dy0)
        series = "flat" if kind in ("opener4", "opener5", "flat") else "speed"
        if kind not in ("opener4", "opener5") and self.outward is not None:
            self.refresh_ledge()
        pp_box = [pp]
        # Without a mod, F3 telemetry is the only source of world state. Always
        # target a known face and verify the exact block+side before every click.
        use_faces = self.outward is not None and (screen_mode or bool(cfg.get("face_pitch", True)))
        if link_mode: use_faces = use_faces and bool(cfg.get("face_pitch", True))
        aim_on = (screen_mode and self.outward is not None) or (
            bool(cfg.get("crosshair_aim", True)) and link_mode and self.link.info() is not None and self.outward is not None
        )
        screen_face_index = 0; screen_candidate_index = 0; screen_candidate_since = time.perf_counter()
        current_screen_face = None
        srch = {"off": 0.0, "dir": -1.0, "t": 0.0, "found": False}
        gen = CPSGen(cfg["cps_min"], cfg["cps_max"], rng)

        to_back, to_fwd = rng.choice(TO_BLOCKS), rng.choice(TO_FORWARD)

        def yaw_at(t):
            a = table_ease(to_back, (t - b0) / (b1 - b0)); r = table_ease(to_fwd, (t - f0) / (f1 - f0))
            return turn * (a - r)
        def pit_at(t):
            down = ramp(t, max(0, b0 - .06 * dur), b1 + .02 * dur); up = ramp(t, f0, f1)
            return p_start + (pp_box[0] - p_start) * down + (p_end - pp_box[0]) * up

        self.press("sprint", True)
        t0 = time.perf_counter(); jump_off = t0 + rng.uniform(.055, .085)
        if jump: self.press("jump", True)
        nxt = t0 + k0 + rng.uniform(0, .012); up_at = 0.0; clicks = 0; first_click = last_click = None
        while not self.panic:
            now = time.perf_counter(); t = now - t0
            if t >= dur: break
            if not self.b.game_foreground(): break
            dx = int(round(yaw_at(t) * cpd)) + xtrim - sx; dy = int(round((pit_at(t) - p_start) * cpd)) + trim - sy
            if dx or dy: self.move_counts(dx, dy); sx += dx; sy += dy
            if vis and not measured and t >= f1:
                measured = True
                r = self.pitch_error(p_end)
                if r and 1.5 <= abs(r[0]) <= 12.0:
                    trim += int(round(r[0] * cpd)); self.log("pitch fix: saw %.1f, wanted %.1f" % (r[1], p_end))
            if use_faces and (k0 - 0.12 * dur) <= t <= k1:
                if link_mode:
                    v = self.face_aim(series)
                    if v is not None:
                        pp_box[0] = v[0]; yaw_t = v[1] if v[1] == v[1] else None
                    a = self.link.angles()
                    if yaw_t is not None and a and a[3] != yseq:
                        yseq = a[3]; e = self._wrap(yaw_t - a[0])
                        if abs(e) <= 25.0:
                            xtrim += int(round(max(-3.0, min(3.0, 0.4 * e)) * cpd))
                else:
                    s = self.screen_state(max_age=0.28)
                    v = self.screen_face_aim(series, screen_face_index, screen_candidate_index)
                    if s and v is not None:
                        pp_box[0], yaw_t, current_screen_face, candidate_count = v
                        if s.sequence != yseq:
                            yseq = s.sequence
                            ey = self._wrap(yaw_t - s.yaw)
                            ep = pp_box[0] - s.pitch
                            if abs(ey) <= 35.0:
                                xtrim += int(round(max(-5.0, min(5.0, 0.55 * ey)) * cpd))
                            if abs(ep) <= 25.0:
                                trim += int(round(max(-3.5, min(3.5, 0.40 * ep)) * cpd))
                        if screen_validate_face(s, current_screen_face):
                            screen_candidate_index = 0
                            screen_candidate_since = now
                        elif now - screen_candidate_since >= 0.28 and screen_candidate_index + 1 < candidate_count:
                            screen_candidate_index += 1
                            screen_candidate_since = now
                    else:
                        current_screen_face = None
            elif xtrim:
                xtrim = int(xtrim * 0.92)
            if aim_on and not screen_mode and k0 <= t <= k1 and not srch["found"]:
                if self.crosshair_ok(): srch["found"] = True
                elif now - srch["t"] >= 0.015:
                    srch["t"] = now; step = 2.5 * srch["dir"]
                    if abs(srch["off"] + step) > 14.0: srch["dir"] = -srch["dir"]; step = 2.5 * srch["dir"]
                    srch["off"] += step; trim += int(round(step * cpd))
            if aim_on and not screen_mode and t > k1 and srch["off"]:
                trim -= int(round(srch["off"] * cpd)); srch["off"] = 0.0
            if jump and now >= jump_off: self.press("jump", False)
            self.travel_keys(yaw_at(max(0.0, t - lag)))
            if self.rmb and now >= up_at: self.b.mouse_button(False); self.rmb = False
            crosshair_valid = (not aim_on) or (self.crosshair_ok() if link_mode else (
                current_screen_face is not None and self.screen_crosshair_ok(current_screen_face)
            ))
            if (not self.rmb) and k0 <= t <= k1 and now >= nxt and crosshair_valid:
                self.b.mouse_button(True); self.rmb = True; up_at = now + rng.uniform(.006, .013); self.mark("click")
                if screen_mode:
                    screen_face_index += 1
                    screen_candidate_index = 0
                    screen_candidate_since = now
                    current_screen_face = None
                nxt = max(nxt + gen.next_interval(), now + 1.0 / gen.hi); clicks += 1      # never faster than cps_max
                if first_click is None: first_click = now
                last_click = now
            wake = now + 0.002
            if self.rmb: wake = min(wake, up_at)
            elif k0 <= t <= k1: wake = min(wake, nxt)
            self.wait_until(wake)
        # land exactly on the final pose so nothing drifts between segments
        dx = int(round(yaw_at(dur) * cpd)) + xtrim - sx; dy = int(round((pit_at(dur) - p_start) * cpd)) + trim - sy
        if dx or dy: self.move_counts(dx, dy)
        self.mark("seg %s end clicks=%d" % (kind, clicks))
        if self.rmb: self.b.mouse_button(False); self.rmb = False
        self.press("jump", False); self.travel_keys(0.0)
        if screen_mode:
            final_pose = self.screen_state(max_age=0.7)
            self.pitch_deg = final_pose.pitch if final_pose else p_end
        else:
            self.pitch_deg = p_end
        self.total_segments += 1
        if clicks > 1 and last_click > first_click:
            self.last_cps = (clicks - 1) / (last_click - first_click)
        self.log(f"{kind}: {clicks} clicks, ~{self.last_cps:.1f} CPS")

    # --- main activation (hold key)
    def session(self):
        cfg = self.cfg; self.log("hold detected - running"); n = 0
        try:
            camera_state = self.camera.status()
            if not camera_state or camera_state["screen_open"]:
                self.log("SAFE STOP: Camera Agent is not attached to an active Minecraft world.")
                return
            if not self.link_ok() and not self.screen_state(max_age=0.9):
                self.log("SAFE STOP: press F3 and keep XYZ / Facing / Looking at visible. No automation started.")
                return
            self.yaw_ref = None; self.init_bridge()
            if self.ledge is None or self.outward is None:
                self.log("SAFE STOP: unable to determine the starting ledge and bridge direction.")
                return
            if cfg.get("copy_mod") and self.profile and not self.link_ok():
                self.log("Recorded-mod replay needs StbLink; standalone F3 face-aim mode will be used.")
            self.rec_start()
            start_fp = self.rng.uniform(20, 34); self.zero_pitch(start_fp)
            if self.cfg.get("align_yaw", True): self.align_yaw()
            if self.vision_on():
                self._prev_view = None; self._frozen = 0
                r = self.pitch_error(start_fp)
                if r and 1.5 <= abs(r[0]) <= 25.0:
                    self.move_counts(0, int(round(r[0] * self.cpd()))); self.log("start pitch fix: saw %.1f, wanted %.1f" % (r[1], start_fp))
            self.press("forward", True); self.press("sprint", True)
            self.sleep(cfg["runup_ms"] / 1000.0)
            first = True
            while self.hold_ok() or first:
                if not self.hold_ok(): break
                if self.copy_on(): self.segment_replay(self.pick_replay(first))
                else: self.segment(self.pick(first), jump=True)
                n += 1; first = False
                if self.fell(): self.log("FELL off the bridge - stopping."); self.mark("FELL"); break
        finally:
            self.release_all(); self.rec_stop()
        self.log(f"SEQUENCE COMPLETE - segments sent: {n}")

    def test_turn(self):
        self.log("Test 180: switching to the game in 3 s ...")
        self.b.focus_game(); self.sleep(3.0)
        cpd = self.cpd(); total = int(round(180 * cpd))
        sent = 0; t0 = time.perf_counter()
        while sent < total and not self.panic:
            tgt = int(round(total * smooth((time.perf_counter() - t0) / 0.6)))
            if tgt - sent: self.move_counts(tgt - sent, 0); sent = tgt
            time.sleep(0.003)
        self.move_counts(total - sent, 0); self.sleep(1.2)
        self.move_counts(-total, 0)
        self.log("Test 180 done: you should have turned exactly half a circle and come back.")

    def auto_calibrate(self):
        state = self.camera.status()
        if not state or state["screen_open"]:
            self.log("Camera check failed: attach the agent and enter a world first.")
            return False
        self.log("Camera Agent OK: yaw/pitch are applied as degrees inside Minecraft; mouse calibration is unnecessary.")
        return True

    def attach_camera(self):
        def worker():
            try:
                self.log(self.camera.attach())
                self._camera_error_reported = False
            except Exception as exc:
                self.log("Camera Agent attach failed: " + str(exc))
        threading.Thread(target=worker, name="CameraAgentAttach", daemon=True).start()

    def run(self):
        last_refresh = 0.0
        last_camera_check = 0.0
        while not self.quit:
            now = time.time()
            if now - last_refresh > 0.7: self.b.refresh(); last_refresh = now
            if self.phys("key_panic"):
                self.panic = True; self.release_all()
                try: self.camera.panic_core()
                except Exception: pass
                time.sleep(0.05); continue
            if self.panic and not self.phys("key_panic"): self.panic = False; self.log("panic released")
            if self.phys("key_direction"):
                self.cfg["direction"] = "left" if self.cfg["direction"] == "right" else "right"
                self.log("turn direction: " + self.cfg["direction"])
                while self.phys("key_direction") and not self.quit: time.sleep(0.02)
            if now - last_camera_check > 0.4:
                last_camera_check = now
                st_agent = self.camera.connected()
                if st_agent != self._camera_state:
                    self._camera_state = st_agent
                    if st_agent: self.log("CAMERA AGENT: attached inside Minecraft; camera bypasses Windows mouse.")
                    elif self.screen_state(max_age=0.8): self.log("CAMERA AGENT: not attached; click Attach Camera. Macro is locked.")
                    else: self.log("CAMERA AGENT: waiting for attachment and F3 telemetry.")
                if st_agent:
                    core = self.camera.core_status()
                    core_state = core[0] if core else "DISCONNECTED"
                    if core_state != self._core_state:
                        self._core_state = core_state
                        if core_state == "ACTIVE":
                            self.log("NATIVE SPEED TELLY 1.7.13: ACTIVE — original B/V/N controls and settings are loaded.")
                        elif core_state.startswith("ERROR") or core_state.startswith("PANIC_ERROR"):
                            self.log("NATIVE SPEED TELLY: " + core_state)
                        else:
                            self.log("NATIVE SPEED TELLY: waiting for a Forge 1.8.9 world (" + core_state + ").")
            if self.rec_toggle: self.rec_toggle = False; self.mod_rec_toggle()
            if self.focus_request: self.focus_request = False; self.b.refresh(); self.b.focus_game()
            if self.test_request: self.test_request = False; self.test_turn()
            if self.calib_request: self.calib_request = False; self.auto_calibrate()
            if self.armed and self.b.game_foreground() and self.phys("key_main"):
                native = self.camera.core_status() if self.camera.connected() else None
                if not native or native[0] != "ACTIVE":
                    state = native[1] if native else self.camera.last_error
                    if not self._camera_error_reported:
                        self.log("B blocked: the complete embedded Speed Telly core is not active yet. " + str(state))
                        self._camera_error_reported = True
                    time.sleep(0.02)
                    continue
                if self._camera_error_reported:
                    self.log("Native Speed Telly 1.7.13 core is active. B/V/N and the original in-game controls are handled inside Minecraft.")
                    self._camera_error_reported = False
                # Do not run the old external macro in parallel. The original
                # Forge core receives B directly and owns camera, movement and use timing.
                while self.phys("key_main") and not self.quit: time.sleep(0.004)
            time.sleep(0.004)
        if self.screen_reader is not None:
            self.screen_reader.stop()
        try: self.camera.close()
        except Exception: pass

# ---------------------------------------------------------------- GUI
def load_cfg():
    cfg = dict(DEFAULTS)
    try:
        with open(CFG_PATH, "r", encoding="utf-8") as f: cfg.update(json.load(f))
    except Exception: pass
    cfg["copy_mod"] = False  # this build does not import/replay recorded profiles
    return cfg


def save_cfg(cfg):
    try:
        with open(CFG_PATH, "w", encoding="utf-8") as f: json.dump(cfg, f, indent=2)
    except Exception: pass


def main():
    import tkinter as tk
    from tkinter import ttk

    messages = queue.Queue()
    client = CameraAgentClient(lambda message: messages.put(message))
    state = {"agent": None, "core": None, "attaching": False, "closing": False}

    BG = "#101326"
    PANEL = "#1a2039"
    FG = "#edf0ff"
    ACCENT = "#9b8cff"
    GREEN = "#7cf0b0"
    WARNING = "#ffca72"
    RED = "#ff7f91"

    root = tk.Tk()
    root.title(APP_NAME)
    root.configure(bg=BG)
    root.geometry("700x540")
    root.minsize(620, 480)

    style = ttk.Style()
    style.theme_use("clam")
    style.configure("TFrame", background=BG)
    style.configure("TLabel", background=BG, foreground=FG)
    style.configure("TButton", background=PANEL, foreground=FG, padding=8)
    style.configure("TLabelFrame", background=BG, foreground=ACCENT)
    style.configure("TLabelFrame.Label", background=BG, foreground=ACCENT)

    tk.Label(root, text="SPEED TELLY", bg=BG, fg=FG,
             font=("Segoe UI", 23, "bold")).pack(pady=(15, 0))
    tk.Label(root, text="Standalone EXE • No Speed Telly JAR in mods",
             bg=BG, fg=ACCENT, font=("Segoe UI", 10, "bold")).pack(pady=(0, 12))

    note = ("Minecraft 1.8.9 + Forge 11.15.1.2318 is required. Open the game, "
            "enter a world, then attach. The original in-game B / V / N controls, "
            "camera paths, block placement logic and Right Shift settings screen are used.")
    tk.Label(root, text=note, bg=BG, fg=WARNING, wraplength=650,
             justify="center").pack(padx=18, pady=(0, 12))

    status_box = tk.Frame(root, bg=PANEL, padx=14, pady=12)
    status_box.pack(fill="x", padx=16, pady=6)
    agent_label = tk.Label(status_box, text="Agent: not attached", bg=PANEL,
                           fg=WARNING, font=("Segoe UI", 11, "bold"), anchor="w")
    agent_label.pack(fill="x")
    core_label = tk.Label(status_box, text="Speed Telly core: waiting", bg=PANEL,
                          fg=WARNING, font=("Segoe UI", 11, "bold"), anchor="w")
    core_label.pack(fill="x", pady=(5, 0))
    telemetry_label = tk.Label(status_box, text="Player: —", bg=PANEL, fg=FG,
                                font=("Consolas", 9), anchor="w")
    telemetry_label.pack(fill="x", pady=(7, 0))

    controls = tk.Frame(root, bg=BG)
    controls.pack(fill="x", padx=16, pady=10)

    def log(message):
        log_box.configure(state="normal")
        log_box.insert("end", message + "\n")
        log_box.see("end")
        log_box.configure(state="disabled")

    def attach_worker():
        try:
            messages.put("ATTACH|" + client.attach())
        except Exception as exc:
            messages.put("ERROR|Attach failed: " + str(exc))
        finally:
            messages.put("ATTACH_DONE")

    def attach():
        if state["attaching"]:
            return
        state["attaching"] = True
        attach_button.configure(state="disabled")
        log("Looking for the Minecraft / Forge Java process…")
        threading.Thread(target=attach_worker, name="SpeedTellyAttach",
                         daemon=True).start()

    def panic_worker():
        try:
            ok = client.panic_core()
            messages.put("PANIC|" + ("Emergency stop requested in Minecraft." if ok
                                     else "Agent is not connected; nothing was sent."))
        except Exception as exc:
            messages.put("ERROR|PANIC failed: " + str(exc))

    def panic():
        threading.Thread(target=panic_worker, name="SpeedTellyPanic",
                         daemon=True).start()

    attach_button = ttk.Button(controls, text="Attach to Minecraft", command=attach)
    attach_button.pack(side="left", padx=(0, 8))
    ttk.Button(controls, text="PANIC — Emergency Stop", command=panic).pack(side="left")

    log_frame = ttk.LabelFrame(root, text="Activity")
    log_frame.pack(fill="both", expand=True, padx=16, pady=(4, 10))
    log_box = tk.Text(log_frame, height=12, bg=PANEL, fg=FG, bd=0,
                      font=("Consolas", 9), wrap="word", padx=10, pady=8,
                      state="disabled")
    log_box.pack(fill="both", expand=True, padx=6, pady=6)

    footer = ("After CORE ACTIVE appears, use B to start, V for the Gain / speed options, "
              "N for flats, and Right Shift for the original in-game settings.")
    tk.Label(root, text=footer, bg=BG, fg="#aeb4d6",
             wraplength=650, justify="center", font=("Segoe UI", 9)).pack(pady=(0, 10))

    def poll():
        if state["closing"]:
            return
        while not messages.empty():
            message = messages.get()
            if message == "ATTACH_DONE":
                state["attaching"] = False
                attach_button.configure(state="normal")
            elif message.startswith("ATTACH|"):
                log(message.split("|", 1)[1])
            elif message.startswith("ERROR|"):
                log(message.split("|", 1)[1])
            elif message.startswith("PANIC|"):
                log(message.split("|", 1)[1])
            else:
                log(message)

        connected = client.connected()
        if connected:
            agent_label.configure(text="Agent: attached to Minecraft", fg=GREEN)
            core = client.core_status()
            core_state = core[0] if core else "DISCONNECTED"
            if core_state == "ACTIVE":
                core_label.configure(text="Speed Telly core: ACTIVE", fg=GREEN)
            elif core_state.startswith("ERROR") or core_state.startswith("PANIC_ERROR"):
                core_label.configure(text="Speed Telly core: " + core_state, fg=RED)
            else:
                core_label.configure(text="Speed Telly core: " + core_state.replace("_", " ").lower(),
                                     fg=WARNING)
            telemetry = client.status()
            if telemetry:
                telemetry_label.configure(
                    text="Player  X={:.2f}  Y={:.2f}  Z={:.2f}   Yaw={:.1f}°  Pitch={:.1f}°".format(
                        telemetry["x"], telemetry["y"], telemetry["z"],
                        telemetry["yaw"], telemetry["pitch"])
                )
            if core_state != state["core"]:
                state["core"] = core_state
                if core_state == "ACTIVE":
                    log("Native Speed Telly 1.7.13 is loaded. The original in-game controls are ready.")
                elif core_state.startswith("ERROR"):
                    log("Native core error: " + core_state)
        else:
            agent_label.configure(text="Agent: not attached", fg=WARNING)
            core_label.configure(text="Speed Telly core: waiting for attachment", fg=WARNING)
            telemetry_label.configure(text="Player: —")
            state["core"] = None
        root.after(400, poll)

    def close():
        state["closing"] = True
        try:
            client.close()
        except Exception:
            pass
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", close)
    poll()
    root.mainloop()


if __name__ == "__main__":
    main()

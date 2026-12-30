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
try:
    import flat_line                      # the mod's flat-row stroke planner (ported, checked against the Java)
    import speed_finish                   # the mod's Speed-mode planner (ported, checked against the Java)
except ImportError:
    flat_line = speed_finish = None
FACING_NAME = {(0, 1): "south", (0, -1): "north", (1, 0): "east", (-1, 0): "west"}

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
    "sens": 0.5,          # used only when auto_sens is off or options.txt cannot be found (0.5 = 100%)
    "auto_sens": True,    # read mouseSensitivity and invertYMouse from the game's options.txt
    "mouse_scale": 1.0,   # fine tune with the "Test 180" button
    "turn_deg": 170.0, "direction": "right", "runup_ms": 450,
    # segment lengths in game ticks (50 ms)
    "t_opener4": 21, "t_opener5": 22, "t_flat": 20, "t_speed": 19, "t_speed4": 16,
    "planner": False, "tracking": True}

# fractions of a segment: (turn-back start, end), (place window), (turn-forward start, end)
SEGMENTS = {
    "opener4": dict(key="t_opener4", back=(.08, .32), place=(.30, .78), fwd=(.78, .97), fp=(20, 34), pp=(76, 84)),
    "opener5": dict(key="t_opener5", back=(.08, .32), place=(.30, .80), fwd=(.80, .97), fp=(20, 34), pp=(76, 84)),
    "flat":    dict(key="t_flat",    back=(.08, .30), place=(.28, .78), fwd=(.78, .97), fp=(52, 61), pp=(76, 84)),
    "speed":   dict(key="t_speed",   back=(.08, .34), place=(.32, .76), fwd=(.76, .97), fp=(20, 34), pp=(76, 84)),
    "speed4":  dict(key="t_speed4",  back=(.08, .34), place=(.32, .74), fwd=(.74, .97), fp=(20, 34), pp=(76, 84)),
}


PLAN_KINDS = ("opener4", "flat", "speed", "speed4")   # flat modes use the flat stroke, the others the Speed planner


def cardinal(yaw):
    """Row direction (dx, dz) when the heading is within 10 degrees of an axis, else None."""
    a = yaw % 360
    for c, d in ((0, (0, 1)), (90, (-1, 0)), (180, (0, -1)), (270, (1, 0))):
        if abs((a - c + 180) % 360 - 180) <= 10: return d
    return None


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


# Exact turn shape of the mod (TurnPath.useReferenceStroke): Bezier through the table, blended with a
# straight line and a ramped cruise when turning towards the blocks. Checked against the Java in 330 points.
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


# ---------------------------------------------------------------- game options
def find_options():
    """Newest options.txt among the usual vanilla / Lunar Client locations (Windows)."""
    import glob
    home = os.path.expanduser("~")
    roots = [os.path.join(os.environ.get("APPDATA", ""), ".minecraft"),
             os.path.join(home, ".minecraft")]
    found = [os.path.join(r, "options.txt") for r in roots if r]
    for pat in ("profiles/*/options.txt", "offline/*/options.txt", "offline/*/*/options.txt", "settings/game/options.txt"):
        found += glob.glob(os.path.join(home, ".lunarclient", pat))
    found = [f for f in found if os.path.isfile(f)]
    return max(found, key=os.path.getmtime) if found else None


def read_options():
    """Returns (sensitivity, invert_y, path) from options.txt, or (None, False, None)."""
    path = find_options()
    if not path: return None, False, None
    sens, inv = None, False
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            for line in f:
                k, _, v = line.strip().partition(":")
                if k == "mouseSensitivity":
                    sens = float(v)
                elif k == "invertYMouse":
                    inv = v.strip().lower() == "true"
    except Exception:
        return None, False, path
    return sens, inv, path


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
    def describe(self): return ""
    def linear_mouse(self, on): pass
    def focus_game(self): pass
    def game_foreground(self): return self.fg
    def key(self, scan, down): self.events.append((time.perf_counter(), "key", scan, down))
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

    def _elevated(pid):
        """True / False when the process token can be read, None when it cannot."""
        k32, adv = ctypes.windll.kernel32, ctypes.windll.advapi32
        k32.OpenProcess.restype = wintypes.HANDLE
        k32.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
        proc = k32.OpenProcess(0x1000, False, pid)           # PROCESS_QUERY_LIMITED_INFORMATION
        if not proc: return None
        token = wintypes.HANDLE()
        try:
            adv.OpenProcessToken.argtypes = [wintypes.HANDLE, wintypes.DWORD, ctypes.POINTER(wintypes.HANDLE)]
            if not adv.OpenProcessToken(proc, 0x0008, ctypes.byref(token)): return None   # TOKEN_QUERY
            elev, size = wintypes.DWORD(0), wintypes.DWORD(0)
            adv.GetTokenInformation.argtypes = [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(wintypes.DWORD)]
            ok = adv.GetTokenInformation(token, 20, ctypes.byref(elev), ctypes.sizeof(elev), ctypes.byref(size))  # TokenElevation
            return bool(elev.value) if ok else None
        finally:
            if token: k32.CloseHandle(token)
            k32.CloseHandle(proc)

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

        @staticmethod
        def _class(h):
            buf = ctypes.create_unicode_buffer(256)
            U32.GetClassNameW(h, buf, 256)
            return buf.value

        def refresh(self):
            found = []
            def cb(h, _):
                if U32.IsWindowVisible(h):
                    t = self._title(h)
                    if t.startswith("Lunar Client") or t.startswith("Minecraft"):
                        found.append((h, t, self._class(h)))
                return True
            U32.EnumWindows(EnumProc(cb), 0)
            # The launcher window is also called "Lunar Client"; the game window has class LWJGL.
            games = [f for f in found if f[2] == "LWJGL"] or found
            keep = [f for f in games if f[0] == self.hwnd]      # do not hop between windows
            pick = (keep or games or [(None, "", "")])[0]
            self.hwnd, self.title, self.cls = pick
            return self.hwnd

        def describe(self):
            if not self.hwnd: return "no game window found"
            pid = wintypes.DWORD(0); U32.GetWindowThreadProcessId(self.hwnd, ctypes.byref(pid))
            game_admin = _elevated(pid.value)
            mine = bool(ctypes.windll.shell32.IsUserAnAdmin())
            text = f'game window: "{self.title}" class={getattr(self, "cls", "?")} pid={pid.value}'
            if game_admin and not mine:
                text += ("  WARNING: the game runs as administrator, so Windows blocks this app's keys and mouse."
                         " Close both and start this app with right-click > Run as administrator.")
            return text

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

        def mouse_button(self, down):
            i = INPUT(type=0); i.mi = MOUSEINPUT(0, 0, 0, 0x0008 if down else 0x0010, 0, 0)
            self._send(i)

        def phys_down(self, vk):
            return bool(U32.GetAsyncKeyState(vk) & 0x8000)


# ---------------------------------------------------------------- engine
class Engine(threading.Thread):
    def __init__(self, backend, cfg, log):
        super().__init__(daemon=True)
        self.b, self.cfg, self._raw_log = backend, cfg, log
        self._trace, self._trace_size, self._tgt = None, 0, (0.0, 0.0)
        self.rng = random.Random()
        self.armed = False; self.quit = False; self.panic = False
        self.test_request = False; self.focus_request = False
        self.down = set(); self.rmb = False
        self.pitch_deg = 25.0
        self.total_segments = 0; self.last_cps = 0.0
        self.test_pitch_request = False
        self.opt_sens, self.opt_invert, self.opt_path = None, False, None
        # view: read-only look at the game ({"yaw", "pitch", position ...}).
        # aim:  puts the camera at exact angles inside the game, like the mod's setAngles. No mouse is used for the camera.
        self.view = None
        self.aim = None
        self.solid = self.calibrate = None      # world reading (optional): is this block a full cube
        self.world_ok = None
        self.heading0 = None
        self.halt = False
        self._last_aim = (None, None)
        self.reload_options()

    # --- trace file: what the game really did, to send back for checking
    def log(self, m):
        self._raw_log(m); self.write_trace("LOG " + str(m))

    def open_trace(self, path):
        try:
            self._trace = open(path, "w", encoding="utf-8"); self._trace_size = 0
            self._trace.write("# unix_time  S kind seg_seconds view_yaw view_pitch x y z motion_y on_ground target_yaw/target_pitch clicks\n")
            return True
        except OSError:
            self._trace = None; return False

    def write_trace(self, text):
        f = self._trace
        if not f or self._trace_size > 5_000_000: return
        try:
            line = f"{time.time():.3f} {text}\n"; f.write(line); self._trace_size += len(line); f.flush()
        except (OSError, ValueError):
            self._trace = None

    def sample(self, kind, t, clicks):
        st = self.read_state()
        if st: self.write_trace("S %s %.3f %.2f %.2f %.3f %.3f %.3f %.3f %d %.2f/%.2f %d" % (
            kind, t, st["yaw"], st["pitch"], st["x"], st["y"], st["z"], st.get("my", 0.0), 1 if st.get("ground") else 0,
            self._tgt[0], self._tgt[1], clicks))

    # --- helpers
    def reload_options(self):
        """Pick up the game's real sensitivity / inverted-mouse setting (a wrong value tilts the camera)."""
        self.opt_sens, self.opt_invert, self.opt_path = read_options() if self.cfg.get("auto_sens", True) else (None, False, None)
        if self.opt_path:
            self.log(f"options.txt: {self.opt_path}  sensitivity={self.opt_sens}  invert_y={self.opt_invert}")
        elif self.cfg.get("auto_sens", True):
            self.log("options.txt not found - using the Sensitivity value below")

    def sens(self):
        return self.opt_sens if (self.cfg.get("auto_sens", True) and self.opt_sens is not None) else self.cfg["sens"]

    def ysign(self):
        return -1 if (self.cfg.get("auto_sens", True) and self.opt_invert) else 1

    # --- feedback from the game (optional)
    @staticmethod
    def wrap(a): return (a + 180.0) % 360.0 - 180.0

    def read_view(self):
        if not self.view: return None
        try:
            v = self.view()
            return (float(v["yaw"]), float(v["pitch"])) if v else None
        except Exception:
            return None

    def find_ledge(self, start, d, support_y):
        """(x, z) of the last block of the row ahead of the player, read from the world."""
        cx, cz = math.floor(start["x"]), math.floor(start["z"])
        if not self.solid: return (cx, cz)
        if self.world_ok is None:
            self.world_ok = bool(self.calibrate(cx, support_y, cz)) if self.calibrate else True
        if not self.world_ok: return (cx, cz)
        last = None
        for i in range(-3, 5):
            x, z = cx + d[0] * i, cz + d[1] * i
            if self.solid(x, support_y, z): last = (x, z)
            elif last: break
        return last or (cx, cz)

    @staticmethod
    def aim_at_face(st, last, support_y, d):
        """(yaw, pitch) that point the crosshair at the middle of the front face of the row's last block."""
        centre = (last[0] + 0.5 + d[0] * 0.5, last[1] + 0.5 + d[1] * 0.5)
        vx, vz = centre[0] - st["x"], centre[1] - st["z"]
        if vx * d[0] + vz * d[1] > -0.05: return None            # the face must be behind us
        flat = math.hypot(vx, vz)
        if flat < 0.15: return None
        drop = st["y"] + 1.62 - (support_y + 0.5)
        return math.degrees(math.atan2(-vx, vz)), max(20.0, min(89.0, math.degrees(math.atan2(drop, flat))))

    def read_state(self):
        """Full view of the game ({yaw, pitch, x, y, z, my, ground}) plus a timestamp, or None."""
        if not self.view: return None
        try:
            v = self.view()
            if not v or "x" not in v: return None
            return dict(v, t=time.perf_counter())
        except Exception:
            return None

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

    def look(self, yaw, pitch):
        """Put the camera exactly here (degrees) inside the game. Singleplayer only; a refusal stops the run."""
        if not self.aim or self.panic: return
        last = self._last_aim
        if last[0] is not None and abs(yaw - last[0]) < 0.01 and abs(pitch - last[1]) < 0.01: return
        reply = self.aim(yaw, max(-90.0, min(90.0, pitch)))
        if reply != "OK|AIM":
            self.log("camera control stopped: " + (str(reply).split("|", 2)[-1] if reply else "no reply from the game"))
            self.halt = self.panic = True
            self.release_all()
            return
        self._last_aim = self._tgt = (yaw, pitch)

    def zero_pitch(self, to):
        to = max(-90.0, min(90.0, float(to)))
        v = self.read_view()
        if v: self.look(v[0], to)
        self.pitch_deg = to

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
        base = self.heading0                                   # the camera is placed at base + yaw change, always exact
        start = self.read_state() if self.view else None
        why = "no plan"
        d = cell = support_y = None
        if kind in PLAN_KINDS and flat_line and speed_finish and (cfg.get("planner", True) or cfg.get("tracking", True)) and start and self.heading0 is not None:
            d = cardinal(self.heading0)
            if d is None: why = "heading is not along an axis"
            elif not start.get("ground"): why = "not on the ground at takeoff"
            else:
                support_y = math.floor(start["y"] - 1e-3)
                cell = self.find_ledge(start, d, support_y)          # the row's last block, not where we happen to stand
                why = None
        planning = why is None and cell is not None and cfg.get("planner", True)
        pl = {"pre": rng.uniform(52, 61)} if planning else {}; before = None
        track = bool(cell and d and kind in ("opener4", "flat") and self.solid and self.world_ok and cfg.get("tracking", True))
        tr = {"last": cell, "pitch": None, "yaw": 0.0, "at": -1.0}
        gen = CPSGen(cfg["cps_min"], cfg["cps_max"], rng)

        mix_back, mix_fwd = rng.uniform(0, 2), rng.uniform(0, 2)   # the mod draws nextDouble(2) for both

        def yaw_at(t):
            a = turn_progress(True, mix_back, (t - b0) / (b1 - b0)); r = turn_progress(False, mix_fwd, (t - f0) / (f1 - f0))
            return turn * (a - r)
        def pit_at(t):
            down = ramp(t, max(0, b0 - .06 * dur), b1 + .02 * dur); up = ramp(t, f0, f1)
            level = pp
            if "pre" in pl:                      # flat jumps look down only to the mod's 52-61 until a stroke is planned
                level = pl["pre"]
                if "fail_t" in pl: level += (pp - pl["pre"]) * smooth((t - pl["fail_t"]) / 0.08)
            return p_start + (level - p_start) * down + (p_end - level) * up

        def pose(t):
            """Where the camera should be: (yaw change from the segment start, pitch)."""
            if "pitch" not in pl or t < pl["t0"]: return yaw_at(t), pit_at(t)
            if t < f0: return pl["yaw"](t), pl["pitch"](t)
            if "hand" not in pl: pl["hand"] = (pl["yaw"](f0), pl["pitch"](f0))
            yaw0, pitch0 = pl["hand"]
            return yaw0 * (1 - turn_progress(False, mix_fwd, (t - f0) / (f1 - f0))), pitch0 + (p_end - pitch0) * ramp(t, f0, f1)

        self.press("sprint", True)
        t0 = time.perf_counter(); jump_off = t0 + rng.uniform(.055, .085)
        if jump: self.press("jump", True)
        nxt = t0 + k0 + rng.uniform(0, .012); up_at = 0.0; clicks = 0; first_click = last_click = None; last_trace = -1.0
        while not self.panic:
            now = time.perf_counter(); t = now - t0
            if t >= dur: break
            if not self.b.game_foreground(): break
            if planning and "pitch" not in pl and "tried" not in pl and t >= 0.07:
                st = self.read_state()                           # the mod plans just after takeoff, over the next 7 ticks
                if st and (not st.get("ground") or t > 0.25):
                    pl["tried"] = True
                    if st.get("ground"): why = "never left the ground"
                    else:
                        pos, vel = (st["x"], st["y"], st["z"]), (st.get("mx", 0.0), st["my"], st.get("mz", 0.0))   # the game's own motion
                        ledge = (cell[0], support_y, cell[1])
                        side = rng.choice((-1, 1))
                        if kind in ("opener4", "flat"):
                            end_yaw = st["yaw"] + sign * (180 + side * rng.uniform(3, 8.5))         # looking back, a little to one side
                            line = flat_line.plan(pos, vel, support_y + 1, ledge, d, st["yaw"], st["pitch"], end_yaw,
                                                  side * rng.uniform(.55, 1.3) * rng.choice((1, -1)))
                            if line and line.b < 89.5:
                                tp = t
                                pl.update(t0=tp, pitch=lambda tt, ln=line, tp=tp: ln.pitch((tt - tp) * 20 * flat_line.STEP),
                                          yaw=lambda tt, ln=line, tp=tp: ln.yaw(ln.pitch((tt - tp) * 20 * flat_line.STEP)) - base)
                                span = max(0.2, line.duration / (20.0 * flat_line.STEP))
                                k0, k1 = t + 0.05, min(f0 - 0.02, t + 0.05 + span + 0.05)       # click while the stroke sees the faces
                                nxt = now + 0.05 + rng.uniform(0, .012)
                                why = f"planned {line.blocks} blocks, end pitch {line.b:.1f}"
                            else: why = "no stroke fits this jump"
                        else:                                   # Speed: the mod's look through four contacts, then the dip
                            aim = speed_finish.BridgeAim((cell[0], support_y - 1, cell[1]), FACING_NAME[d])   # Speed's ledge is the block under the one you stand on
                            fin = speed_finish.SpeedFinish(aim, pos, vel, False, st["pitch"], st["yaw"] + turn)
                            look = fin.classic_look(0, False, False)
                            if look:
                                tp, p_now = t, st["pitch"]
                                reach = max(0.05, (look.turn_ticks - 1) * 0.05)
                                span = max(0.05, (look.dip_until - look.dip_from) * 0.05)
                                pl.update(t0=tp, yaw=lambda tt: yaw_at(tt),
                                          pitch=lambda tt, tp=tp, p_now=p_now, lk=look, reach=reach, span=span:
                                              p_now + (lk.pitch - p_now) * smooth((tt - tp) / reach)
                                              + lk.dip * smooth((tt - tp - lk.dip_from * 0.05) / span))
                                why = f"planned look {look.pitch:.1f} dip {look.dip:.1f}"
                            else: why = "no look fits this jump"
                    if "pitch" not in pl: pl["fail_t"] = t                       # fall back to the timed look-down
            yd, pt = pose(t)
            if track and "pitch" not in pl and b1 <= t < f0:         # no planned stroke: follow the real face of the last block
                if t - tr["at"] >= 0.015:
                    tr["at"] = t; st = self.read_state()
                    if st:
                        while self.solid(tr["last"][0] + d[0], support_y, tr["last"][1] + d[1]): tr["last"] = (tr["last"][0] + d[0], tr["last"][1] + d[1])
                        want = self.aim_at_face(st, tr["last"], support_y, d)
                        if want is not None:
                            cur_y, cur_p = (base + yd, pt) if tr["pitch"] is None else (base + tr["yaw"], tr["pitch"])
                            yaw_t = cur_y + self.wrap(want[0] - cur_y)
                            tr["yaw"] = cur_y - base + max(-6.0, min(6.0, yaw_t - cur_y))        # at most 6 / 3 degrees per update
                            tr["pitch"] = cur_p + max(-3.0, min(3.0, want[1] - cur_p))
                if tr["pitch"] is not None: yd, pt = tr["yaw"], tr["pitch"]
            elif track and "pitch" not in pl and t >= f0 and tr["pitch"] is not None:      # hand the camera over to the forward turn
                r = turn_progress(False, mix_fwd, (t - f0) / (f1 - f0))
                yd, pt = tr["yaw"] * (1 - r), tr["pitch"] + (p_end - tr["pitch"]) * ramp(t, f0, f1)
            if base is not None: self.look(base + yd, pt)
            if self._trace and t - last_trace >= 0.05: last_trace = t; self.sample(kind, t, clicks)
            if "jump" and now >= jump_off: self.press("jump", False)
            self.travel_keys(pose(max(0.0, t - lag))[0])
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
        yd, pt = pose(dur)
        if base is not None: self.look(base + yd, pt)
        if self.rmb: self.b.mouse_button(False); self.rmb = False
        self.press("jump", False); self.travel_keys(0.0)
        self.pitch_deg = p_end
        self.total_segments += 1
        if clicks > 1 and last_click > first_click:
            self.last_cps = (clicks - 1) / (last_click - first_click)
        self.log(f"{kind}: {clicks} clicks, ~{self.last_cps:.1f} CPS" + (f" [{why or ('tracking the last block' if track else 'timed')}]" if kind in PLAN_KINDS and self.view else ""))

    # --- main activation (hold key)
    def session(self):
        cfg = self.cfg; self.log("hold detected - running"); n = 0
        try:
            self.halt = False; self._last_aim = (None, None)
            v = self.read_view(); self.heading0 = v[0] if v else None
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
        v = self.read_view()
        if not v or not self.aim: self.log("Test 180 needs the game connection (Attach first)"); return
        t0 = time.perf_counter()
        while time.perf_counter() - t0 < 0.6 and not self.panic:
            self.look(v[0] + 180 * smooth((time.perf_counter() - t0) / 0.6), v[1]); time.sleep(0.003)
        self.look(v[0] + 180, v[1]); self.sleep(1.2); self.look(v[0], v[1])
        self.log("Test 180 done: you should have turned exactly half a circle and come back.")

    def test_pitch(self):
        self.log("Test pitch: switching to the game in 3 s ... (watch the crosshair)")
        self.b.focus_game(); self.sleep(3.0)
        for deg, text in ((0, "horizon (crosshair on the sky/ground line)"), (45, "halfway down"), (90, "straight down")):
            self.zero_pitch(deg); self.log(f"pitch {deg}: should be {text}"); self.sleep(2.0)
        self.zero_pitch(25)
        self.log("Test pitch done.")

    def run(self):
        last_refresh = 0.0
        while not self.quit:
            now = time.time()
            if now - last_refresh > 0.7:
                self.b.refresh(); last_refresh = now
                info = self.b.describe()
                if info != getattr(self, "_last_info", None):
                    self._last_info = info; self.log(info)
            if self.phys("key_panic"):
                self.panic = True; self.release_all(); time.sleep(0.05); continue
            if self.panic and not self.halt and not self.phys("key_panic"): self.panic = False; self.log("panic released")
            if self.phys("key_direction"):
                self.cfg["direction"] = "left" if self.cfg["direction"] == "right" else "right"
                self.log("turn direction: " + self.cfg["direction"])
                while self.phys("key_direction") and not self.quit: time.sleep(0.02)
            if self.focus_request: self.focus_request = False; self.b.refresh(); self.b.focus_game()
            if self.test_request: self.test_request = False; self.test_turn()
            if self.test_pitch_request: self.test_pitch_request = False; self.test_pitch()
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
    def toggle_arm(): eng.armed = armed.get(); backend.linear_mouse(eng.armed); q.put("ARMED - hold %s inside the game" % cfg["key_main"] if eng.armed else "disarmed")
    ttk.Checkbutton(top, text="ARMED", variable=armed, command=toggle_arm).pack(side="left")
    ttk.Button(top, text="Link / focus Minecraft", command=lambda: setattr(eng, "focus_request", True)).pack(side="left", padx=8)
    ttk.Button(top, text="Test 180\u00b0 turn", command=lambda: (push(), backend.linear_mouse(True), setattr(eng, "test_request", True))).pack(side="left")
    ttk.Button(top, text="Test pitch", command=lambda: (push(), backend.linear_mouse(True), setattr(eng, "test_pitch_request", True))).pack(side="left", padx=8)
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
    fa = ttk.Frame(lf); fa.pack(fill="x", pady=1)
    av = tk.BooleanVar(value=bool(cfg.get("auto_sens", True)))
    def on_auto(): cfg["auto_sens"] = av.get(); eng.reload_options(); save_cfg(cfg)
    ttk.Checkbutton(fa, text="Read sensitivity + invert from the game's options.txt (recommended)", variable=av, command=on_auto).pack(side="left")
    row(lf, "Sensitivity if not auto (0.5 = 100%)", "sens", kind=float); row(lf, "Mouse scale fine-tune", "mouse_scale", kind=float)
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
    root.protocol("WM_DELETE_WINDOW", lambda: (setattr(eng, "quit", True), eng.release_all(), backend.linear_mouse(False), save_cfg(cfg), root.destroy()))
    root.mainloop()


if __name__ == "__main__":
    main()

import sys, os, time, subprocess, json, math
sys.path.insert(0, '/home/claude/Speed-telly')
os.environ["DISPLAY"] = ":99"
import speed_telly_bridge as STB
import openloop19 as S
from Xlib import X, display, XK
from Xlib.ext import xtest

KIND = sys.argv[1] if len(sys.argv) > 1 else "flat"
PLANNER = (sys.argv[4] == "1") if len(sys.argv) > 4 else False
JUMPS = int(sys.argv[2]) if len(sys.argv) > 2 else 5
YAW = float(sys.argv[3]) if len(sys.argv) > 3 else 0.0

class XBackend(S.Backend):
    def __init__(self):
        super().__init__(); self.d = display.Display(":99")
        self.map = {17: XK.XK_w, 30: XK.XK_a, 31: XK.XK_s, 32: XK.XK_d, 57: XK.XK_space, 29: XK.XK_Control_L, 42: XK.XK_Shift_L}
    def key(self, scan, down):
        if scan in self.map:
            xtest.fake_input(self.d, X.KeyPress if down else X.KeyRelease, self.d.keysym_to_keycode(self.map[scan])); self.d.sync()
    def mouse_button(self, down):
        xtest.fake_input(self.d, X.ButtonPress if down else X.ButtonRelease, 3); self.d.sync()
    def tap(self, keysym):
        kc = self.d.keysym_to_keycode(keysym)
        xtest.fake_input(self.d, X.KeyPress, kc); self.d.sync(); time.sleep(0.05)
        xtest.fake_input(self.d, X.KeyRelease, kc); self.d.sync(); time.sleep(0.3)

def sh(cmd): return subprocess.run(cmd, shell=True, capture_output=True, text=True, stdin=subprocess.DEVNULL).stdout

def wid(): return sh('xdotool search --name "Minecraft 1.8.9" | head -1').strip()
def geo():
    g = dict(l.split("=") for l in sh(f"xdotool getwindowgeometry --shell {wid()}").split()); return int(g["X"]), int(g["Y"])
OX, OY = geo()
def click(x, y, wait=1.5):
    sh(f"xdotool mousemove {OX+x} {OY+y}"); time.sleep(0.3); sh("xdotool click 1"); time.sleep(wait)
def shot(name): sh(f"import -window root /tmp/shot_{name}.png")
def chat(text, b):
    b.tap(XK.XK_t); sh(f"xdotool type --delay 35 '{text}'"); time.sleep(0.3); b.tap(XK.XK_Return); time.sleep(1.0)

_orig_look = S.Engine.look
def slow_look(self, yaw, pitch):                      # sandbox only: one CPU core, keep the game fed
    now = time.perf_counter()
    if now - getattr(self, "_lt", 0) < 0.02: return
    self._lt = now; _orig_look(self, yaw, pitch)
S.Engine.look = slow_look
b = XBackend(); c = STB.CameraAgentClient()
sh(f"xdotool windowfocus {wid()}"); time.sleep(1)
click(160, 103); click(160, 45, 1); click(81, 137, 2)
t0 = time.time()
while time.time() - t0 < 90:
    f = c.frame()
    if f: break
    time.sleep(1)
else: print("NO FRAME", c.state()); sys.exit(1)
print("in the world after %.0f s: yaw=%.1f pitch=%.1f pos=(%.1f,%.1f,%.1f)" % (time.time() - t0, f["yaw"], f["pitch"], f["x"], f["y"], f["z"]))
time.sleep(2)
chat("/give Dev stone 64", b); chat("/tp Dev 0 125 0", b); time.sleep(2)
chat("/fill -4 119 -4 4 119 4 stone", b)
chat("/tp Dev 0.5 121 4.5 %d 0" % YAW if False else "/tp Dev 0.5 121 4.5 0 0", b); time.sleep(3)
f = c.frame(); shot("start")
print("start: pos=(%.2f,%.2f,%.2f) ground=%s yaw=%.1f pitch=%.1f" % (f["x"], f["y"], f["z"], f["ground"], f["yaw"], f["pitch"]))
print("calibrate:", c.calibrate(0, 119, 4), "solid under:", c.solid(0, 119, 4), "air above:", c.solid(0, 121, 4))

# ---- the real engine
logs = []
import flat_line as FL
_plan = FL.plan
def spy(pos, vel, floor_y, ledge, d, yaw, pitch, end_yaw, bend):
    r = _plan(pos, vel, floor_y, ledge, d, yaw, pitch, end_yaw, bend)
    print("PLAN pos=(%.3f,%.3f,%.3f) vel=(%.3f,%.3f,%.3f) floor=%s ledge=%s d=%s yaw=%.1f pitch=%.1f end_yaw=%.1f bend=%.2f -> %s" % (pos + vel + (floor_y, ledge, d, yaw, pitch, end_yaw, bend, None if r is None else (r.blocks, round(r.b, 1)))))
    arc = FL.Arc(yaw, pitch, end_yaw, bend)
    for blocks in (4, 3):
        faces, support = FL._faces(pos, vel, floor_y, ledge, d, arc, pitch, blocks)
        print("   faces(first 3 ticks each):", [[None if w is None else (round(w[0]), round(w[1])) for w in row[1:6]] for row in faces], "support", support)
        break
    return r
FL.plan = spy
cfg = dict(S.DEFAULTS); cfg['planner'] = PLANNER
e = S.Engine(b, cfg, lambda m: (logs.append(m), print("LOG", m)))
e.view, e.aim, e.solid, e.calibrate = c.frame, c.aim, c.solid, c.calibrate
e.open_trace("/tmp/bench/trace.txt")
e.heading0 = f["yaw"]
e.zero_pitch(27.0)
def reset():
    chat("/fill -6 117 -6 6 135 45 air", b)
    chat("/fill -4 119 -4 4 119 4 stone", b)
    chat("/tp Dev 0.5 121 -3.5 0 0", b); time.sleep(2.2)

import functools
chat("/tp Dev 0 250 0", b); time.sleep(0.4)
rows = []; t_end = time.time() + 2.6
while time.time() < t_end:
    f = c.frame()
    if f: rows.append((time.perf_counter(), f["my"]))
    time.sleep(0.01)
tk = tt = 0.0
for (t0, m0), (t1, m1) in zip(rows, rows[1:]):
    k = min(range(0, 9), key=lambda k: abs(functools.reduce(lambda v, _: (v - 0.08) * 0.98, range(k), m0) - m1)); tk += k; tt += t1 - t0
TPS = tk / tt if tt else 13.0
SCALE = max(1.0, min(4.0, 20.0 / max(5.0, TPS)))
print("game runs at %.1f ticks/s -> engine clock slowed x%.2f" % (TPS, SCALE))
class ScaledTime:
    def __init__(self, k): self.k, self.t0 = k, time.perf_counter()
    def perf_counter(self): return self.t0 + (time.perf_counter() - self.t0) / self.k
    def sleep(self, d): time.sleep(d * self.k)
    def time(self): return time.time()
S.time = ScaledTime(SCALE)
chat("/fill -6 117 -6 6 135 60 air", b); chat("/fill -4 119 -4 4 119 4 stone", b)
chat("/tp Dev 0.5 121 -3.5 0 0", b); time.sleep(2.5)
b.key(17, True); b.key(29, True)
t_run = time.time()
while time.time() - t_run < 4.0:
    f0 = c.frame()
    if f0 and f0["z"] >= 3.2: break
placed_prev = 0
for j in range(JUMPS):
    logs.clear(); e.panic = False
    e.segment(KIND)
    g = c.frame()
    row = [(x, y, z) for x in range(-3, 4) for y in (118, 119, 120, 121) for z in range(5, 16) if c.solid(x, y, z)]
    note = next((m for m in logs if m.startswith(KIND + ":")), "?")
    print("seg %d: +%d blocks (row z=%s) | player y=%.2f z=%.2f ground=%s | %s" % (j + 1, len(row) - placed_prev, sorted(row)[:8], g["y"], g["z"], g["ground"], note))
    placed_prev = len(row)
    if g["y"] < 117: print("FELL"); break
e.release_all()
shot("end")
print("total blocks placed:", placed_prev)

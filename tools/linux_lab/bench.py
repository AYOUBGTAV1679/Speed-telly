import sys, os, time, subprocess, json, math
sys.path.insert(0, '/home/claude/Speed-telly')
os.environ["DISPLAY"] = ":99"
import speed_telly_bridge as STB
import openloop19 as S
from Xlib import X, display, XK
from Xlib.ext import xtest

KIND = sys.argv[1] if len(sys.argv) > 1 else "flat"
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

b = XBackend(); c = STB.CameraAgentClient()
sh(f"xdotool windowfocus {wid()}"); time.sleep(1)
click(320, 148); click(308, 45, 1); click(241, 317, 2)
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
cfg = dict(S.DEFAULTS)
e = S.Engine(b, cfg, lambda m: (logs.append(m), print("LOG", m)))
e.view, e.aim, e.solid, e.calibrate = c.frame, c.aim, c.solid, c.calibrate
e.open_trace("/tmp/bench/trace.txt")
e.heading0 = f["yaw"]
e.zero_pitch(27.0)
def reset():
    chat("/fill -6 117 -6 6 135 45 air", b)
    chat("/fill -4 119 -4 4 119 4 stone", b)
    chat("/tp Dev 0.5 121 -3.5 0 0", b); time.sleep(2.2)

results = []
for j in range(JUMPS):
    reset()
    b.key(17, True); b.key(29, True)                      # run up to the edge like a real bridge
    t_run = time.time()
    while time.time() - t_run < 3.0:
        f0 = c.frame()
        if f0 and f0["z"] >= 3.7: break
    print("   before jump: y=%.3f z=%.3f ground=%s my=%.3f" % (f0["y"], f0["z"], f0["ground"], f0["my"])); logs.clear(); e.panic = False
    e.segment(KIND); e.release_all(); time.sleep(1.2)
    g = c.frame()
    row = [z for z in range(5, 40) if c.solid(0, 119, z)]
    note = next((m for m in logs if m.startswith(KIND + ":")), "?")
    results.append(len(row))
    print("trial %d: start ground=%s | end y=%.1f z=%.1f | blocks placed=%d %s | %s" % (j + 1, f0["ground"], g["y"], g["z"], len(row), row[:6], note))
shot("end")
print("blocks per jump:", results, "(a jump should place 3-4)")

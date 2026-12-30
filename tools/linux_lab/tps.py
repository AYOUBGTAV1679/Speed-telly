import sys, os, time, subprocess
sys.path.insert(0, '/home/claude/Speed-telly'); os.environ["DISPLAY"] = ":99"
import speed_telly_bridge as STB
exec(open('/tmp/bench/bench.py').read().split("b = XBackend()")[0].split("KIND =")[0])   # imports only
from Xlib import X, display, XK
from Xlib.ext import xtest
os.nice(10)
c = STB.CameraAgentClient()
def sh(cmd): return subprocess.run(cmd, shell=True, capture_output=True, text=True, stdin=subprocess.DEVNULL).stdout
wid = sh('xdotool search --name "Minecraft 1.8.9" | head -1').strip()
g = dict(l.split("=") for l in sh(f"xdotool getwindowgeometry --shell {wid}").split()); OX, OY = int(g["X"]), int(g["Y"])
def click(x, y, w=1.5): sh(f"xdotool mousemove {OX+x} {OY+y}"); time.sleep(0.3); sh("xdotool click 1"); time.sleep(w)
d = display.Display(":99")
def tap(ks):
    kc = d.keysym_to_keycode(ks); xtest.fake_input(d, X.KeyPress, kc); d.sync(); time.sleep(0.05); xtest.fake_input(d, X.KeyRelease, kc); d.sync(); time.sleep(0.3)
def chat(t): tap(XK.XK_t); sh(f"xdotool type --delay 35 '{t}'"); time.sleep(0.3); tap(XK.XK_Return); time.sleep(1.0)
sh(f"xdotool windowfocus {wid}"); time.sleep(1)
click(320, 148); click(308, 45, 1); click(241, 317, 2)
for _ in range(90):
    f = c.frame()
    if f: break
    time.sleep(1)
time.sleep(2); chat("/tp Dev 0 250 0"); time.sleep(0.3)
rows = []; t_end = time.time() + 3.0
while time.time() < t_end:
    f = c.frame()
    if f: rows.append((time.perf_counter(), f["y"], f["my"]))
    time.sleep(0.02)
# ticks between consecutive samples from vertical velocity: my' = (my - 0.08) * 0.98
ks = []
for (t0, y0, m0), (t1, y1, m1) in zip(rows, rows[1:]):
    best = min(range(0, 9), key=lambda k: abs(__import__('functools').reduce(lambda v, _: (v - 0.08) * 0.98, range(k), m0) - m1))
    ks.append((best, t1 - t0))
tk = sum(k for k, _ in ks); tt = sum(t for _, t in ks)
print("samples", len(rows), "| game ticks per real second: %.1f (20 = real time)" % (tk / tt if tt else 0), "| stalled pairs", sum(1 for k, _ in ks if k == 0), "of", len(ks))

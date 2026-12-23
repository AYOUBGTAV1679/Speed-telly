import sys, re
sys.path.insert(0, '/home/claude/Speed-telly')
import speed_finish as S
def f(v): return "%.6f" % v
def w(x): return "null" if x is None else f(x[0]) + ".." + f(x[1])
def rec(r):
    if r is None: return "null"
    return "t=[%s] p=[%s ] cap=%s skip=%s rise=%d turnout=%d" % (", ".join(map(str, r.ticks)), " ".join(f(v) for v in r.pitch), str(r.cap_last).lower(), str(r.skip_cap).lower(), r.rise, r.turnout)
aim = S.BridgeAim((0, 26, 0), "south")
cases = [[0.5, 28.4, 1.6, 0, .33, .10, 0], [0.5, 28.9, 1.9, 0.02, .2, .22, 0], [0.7, 29.4, 2.3, -.03, .1, .3, 0],
         [0.5, 28.2, 1.4, 0, .42, .05, 0], [0.4, 28.7, 2.6, .02, .0, .30, 0], [0.5, 29.0, 1.2, 0, .25, .12, 0],
         [0.5, 28.6, 2.0, 0.0, .30, .20, 0], [0.55, 28.3, 2.9, -.02, .05, .26, 0]]
out = []
for c in cases:
    for yaw in (172., 180., 188., 176.):
        for sign in (0, 1, -1):
            m = S.SpeedFinish(aim, (c[0], c[1], c[2]), (c[3], c[4], c[5]), False, 56., yaw, sign=sign)
            def js(v): return ("%s" % v)
            out.append("CASE [%s] yaw=%s sign=%d" % ("", yaw, sign))
            out.append(" metrics tl=%d adv=%s fwd=%s foot=%s sideC=%s sideU=%s" % (m.ticks_to_landing(), f(m.landing_advance()), f(m.forward_speed_at_landing()), str(m.has_landing_footing()).lower(), f(m.side_exit_cost(1, True)), f(m.side_exit_cost(-1, False))))
            pos = (c[0], c[1], c[2]); eye = (pos[0], pos[1] + S.f32(1.62), pos[2]); h = S.rotation(0, yaw)
            for i in range(5): out.append(" window%d=%s" % (i, w(S.window(aim, aim.speed_face(i), eye, h, 4.5, .035))))
            for entry in (0, 2, 3, 4):
                for exact in (True, False):
                    for fb in (False, True):
                        l = m.classic_look(entry, exact, fb)
                        out.append(" look(%d,%s,%s)=%s" % (entry, str(exact).lower(), str(fb).lower(), "null" if l is None else "%s turn=%d dip=%s cap=%s from=%d until=%d fourth=%d" % (f(l.pitch), l.turn_ticks, f(l.dip), str(l.cap_last).lower(), l.dip_from, l.dip_until, l.fourth_tick)))
            for first in (2, 3, 4):
                out.append(" recovery(%d,f,f)=%s" % (first, rec(m.recovery(first, False, False))))
                out.append(" recovery(%d,t,t)=%s" % (first, rec(m.recovery(first, True, True))))
                out.append(" recovery(%d,t,f)=%s" % (first, rec(m.recovery(first, True, False))))
                for rise in range(4): out.append(" supports(%d,%d)=%s" % (first, rise, rec(m.supports_only(first, rise))))
java = open('/tmp/dump.txt').read().splitlines()
tok = re.compile(r'-?\d+\.\d+|-?\d+|[A-Za-z_]+|[^\sA-Za-z0-9]')
bad = n = 0; worst = 0; shown = 0
if len(java) != len(out): print("LINE COUNT", len(java), len(out))
for a, b in zip(java, out):
    if a.startswith("CASE"): continue
    n += 1
    ta, tb = tok.findall(a), tok.findall(b)
    ok = len(ta) == len(tb)
    if ok:
        for x, y in zip(ta, tb):
            try:
                d = abs(float(x) - float(y)); worst = max(worst, d if d < 5 else 0)
                if d > 2e-3: ok = False
            except ValueError:
                if x != y: ok = False
    if not ok:
        bad += 1
        if shown < 6: shown += 1; print("JAVA:", a[:200]); print("PY  :", b[:200])
print(n, "lines compared,", bad, "differ, worst numeric diff", worst)

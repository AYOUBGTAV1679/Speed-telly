import sys, math
sys.path.insert(0, '/home/claude/Speed-telly')
import classic_rebound as C, finish_stroke as F
def fl(s): return float(s)
bad = n = 0; worst = 0.0
for line in open('/tmp/dump2.txt').read().splitlines():
    if line.startswith("CR "):
        left, right = line[3:].split(" -> ")
        a = left.split(); args = [fl(x) for x in a[:10]] + [a[10] == "true"]
        l = C.choose(*args); r = right.split()
        got = [l.yaw, l.diagonal, l.first_air_diagonal, l.third_air_back, l.second_air_side]
        exp = [fl(r[0])] + [x == "true" for x in r[1:]]
        n += 1
        if abs(got[0]-exp[0]) > 1e-9 or got[1:] != exp[1:]:
            bad += 1; print("CR differ", line[:120], got)
    elif line.startswith("ST "):
        tk = line[3:].split(); s = F.FinishStroke(fl(tk[1]), fl(tk[2]), fl(tk[3]), fl(tk[4])); i = 5; last = 0
        while i < len(tk):
            c = tk[i]
            if c == "L": s.continue_lift(fl(tk[i+1])); i += 2
            elif c == "R": s.approach_roof(int(tk[i+1]), fl(tk[i+2]), fl(tk[i+3])); i += 4
            elif c == "A": s.add(int(tk[i+1]), fl(tk[i+2]), fl(tk[i+3])); last = int(tk[i+1]); i += 4
            elif c == "F": s.return_from_roof(); i += 1
            elif c == "T": last = int(tk[i+1]); i += 2
        mine = []; t = 0.0
        # replicate Java tick: highest contact tick
        top = last
        while t <= top + 1:
            r = s.render(t)
            if r: mine.append(r)
            t += .37
    elif line.startswith("OUT"):
        n += 1
        exp = [tuple(map(fl, x.split('/'))) for x in line[3:].split()]
        if len(exp) != len(mine): bad += 1; print("OUT length", len(exp), len(mine)); continue
        d = max([abs(a-b) for e, m in zip(exp, mine) for a, b in zip(e, m)] or [0])
        worst = max(worst, d)
        if d > 5e-3: bad += 1; print("OUT differ", d, line[:100])
print(n, "checks,", bad, "differ, worst diff", worst)

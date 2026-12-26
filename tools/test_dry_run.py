import sys, os
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import speed_telly_bridge as S

cfg = dict(S.DEFAULTS); logs = []
for kind in S.SEGMENTS:
    b = S.Backend(); e = S.Engine(b, cfg, logs.append)
    e.segment(kind)
    clicks = sum(1 for x in b.events if x[1] == "rmb" and x[2])
    assert clicks >= 8, (kind, clicks)
    e.release_all()                                             # what the session does when it ends
    assert not e.down and not e.rmb, kind
    presses = {}
    for x in b.events:
        if x[1] == "key": presses[x[2]] = presses.get(x[2], 0) + (1 if x[3] else -1)
    assert all(v == 0 for v in presses.values()), (kind, presses)   # no key left held
    assert any(x[1] == "move" for x in b.events), kind
print("dry run OK:", ", ".join(S.SEGMENTS))

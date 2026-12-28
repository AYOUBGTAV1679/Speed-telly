import sys, os
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import openloop19 as S
import lunar_bridge as L


class Game(S.Backend):
    """A game that only accepts exact camera angles. Any mouse movement would be an error."""
    def __init__(self, refuse=None):
        super().__init__(); self.yaw, self.pitch, self.calls, self.refuse = 37.0, 10.0, 0, refuse
    def mouse_move(self, dx, dy): raise AssertionError("the camera must not use the mouse")
    def view(self): return {"yaw": self.yaw, "pitch": self.pitch}
    def aim(self, yaw, pitch):
        self.calls += 1
        if self.refuse: return self.refuse
        self.yaw, self.pitch = yaw, pitch
        return "OK|AIM"


def engine(game):
    e = S.Engine(game, dict(S.DEFAULTS), lambda m: logs.append(m)); e.view, e.aim = game.view, game.aim
    e.heading0 = game.yaw
    return e

logs = []
# 1. every jump ends exactly on the heading and on its end pitch, without a single mouse movement
g = Game(); e = engine(g); e.zero_pitch(27.0)
for kind in ("opener4", "flat", "speed"): e.segment(kind)
e.release_all()
assert g.calls > 100, g.calls
assert abs(g.yaw - 37.0) < 0.05 and abs(g.pitch - e.pitch_deg) < 0.05, (g.yaw, g.pitch, e.pitch_deg)
assert not any(x[1] == "move" for x in g.events)

# 2. in a server (the game refuses) the run stops and nothing keeps pressing keys
logs.clear(); g = Game(refuse="ERR|NOT_SINGLEPLAYER|camera control works only in your own world"); e = engine(g)
e.segment("flat"); e.release_all()
assert e.halt and e.panic and any("camera control stopped" in m for m in logs), logs
assert not e.down and not e.rmb and g.calls == 1, g.calls

# 3. the turn curve is the verified one
for to_blocks in (True, False):
    for mix in (0.0, .4, 1.0, 1.7, 2.0):
        for i in range(0, 41):
            assert abs(S.turn_progress(to_blocks, mix, i / 40) - L.turn_progress(to_blocks, mix, i / 40)) < 1e-12
print("camera OK: exact angles, no mouse, stops when the game refuses, turn curve verified")

# 4. the trace file records what the game did
import tempfile
g = Game(); logs.clear(); e = engine(g)
class St(Game):
    def view(self): return {"yaw": self.yaw, "pitch": self.pitch, "x": 0.5, "y": 27.0, "z": 1.0, "my": 0.1, "ground": True}
g = St(); e = engine(g)
path = os.path.join(tempfile.gettempdir(), "stb-trace-test.txt")
assert e.open_trace(path)
e.segment("flat"); e.release_all(); e._trace.close()
text = open(path).read()
assert text.count(" S flat ") > 5 and "LOG flat:" in text, text[:300]
print("trace file OK:", text.count(" S flat "), "samples")

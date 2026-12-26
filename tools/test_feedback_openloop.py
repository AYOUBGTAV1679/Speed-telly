import sys, os
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import openloop19 as S


class Sim(S.Backend):
    """A game whose real mouse scale the app does not know."""
    def __init__(self, kx, ky, invert=False):
        super().__init__(); self.kx, self.ky, self.inv = kx, ky, invert
        self.yaw, self.pitch = 37.0, 10.0
    def mouse_move(self, dx, dy):
        self.yaw += dx * self.kx
        self.pitch = max(-90, min(90, self.pitch + dy * self.ky * (-1 if self.inv else 1)))
    def view(self): return {"yaw": self.yaw, "pitch": self.pitch}


def run(feedback, kx=0.21, ky=0.17):
    b = Sim(kx, ky); cfg = dict(S.DEFAULTS); cfg["auto_sens"] = False; cfg["sens"] = 0.5   # app guesses wrong
    e = S.Engine(b, cfg, lambda m: None)
    if feedback: e.view = b.view
    if feedback: e.calibrate_scale()
    v = e.read_view(); e.heading0 = v[0] if v else None
    e.zero_pitch(27.0)
    for kind in ("opener4", "flat", "speed"): e.segment(kind)
    return b, e

b, e = run(True)
assert abs(abs(e.cpd_x) - 1 / 0.21) < 0.2 and abs(abs(e.cpd_y) - 1 / 0.17) < 0.2, (e.cpd_x, e.cpd_y)
assert abs(b.yaw - 37.0) < 1.0, ("yaw not back on heading", b.yaw)
assert abs(b.pitch - e.pitch_deg) < 1.0, ("pitch off", b.pitch, e.pitch_deg)
b2, e2 = run(False)
err_open = max(abs(b2.yaw - 37.0), abs(b2.pitch - e2.pitch_deg))
assert err_open > 5, "open loop should drift with a wrong scale"
bi = Sim(0.21, 0.17, invert=True); ei = S.Engine(bi, dict(S.DEFAULTS, auto_sens=False), lambda m: None); ei.view = bi.view
ei.opt_invert = True; ei.cfg["auto_sens"] = True; ei.opt_sens = 0.5
assert ei.calibrate_scale() and abs(ei.cpd_y) > 1
print("feedback OK: closed loop within %.2f deg, open loop %.1f deg off" % (max(abs(b.yaw - 37.0), abs(b.pitch - e.pitch_deg)), err_open))

import lunar_bridge as L
for to_blocks in (True, False):
    for mix in (0.0, .4, 1.0, 1.7, 2.0):
        for i in range(0, 41):
            assert abs(S.turn_progress(to_blocks, mix, i / 40) - L.turn_progress(to_blocks, mix, i / 40)) < 1e-12
print("turn curve identical to the verified port")

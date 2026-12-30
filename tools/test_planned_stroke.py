import sys, os, time, random, math
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import openloop19 as S


class World(S.Backend):
    """A flat world: stand on the ledge at takeoff, then a sprint-jump flight (20 ticks per second)."""
    def __init__(self, kx=0.21, ky=0.17, land=27.0):
        super().__init__(); self.kx, self.ky, self.land = kx, ky, land
        self.yaw, self.pitch, self.jump_at = 0.0, 25.0, None
        self.log_moves = []
    def key(self, scan, down):
        super().key(scan, down)
        if scan == 57 and down and self.jump_at is None: self.jump_at = time.perf_counter()
        if scan == 57 and not down: pass
    def mouse_move(self, dx, dy): raise AssertionError("the camera must not use the mouse")
    def solid(self, x, y, z): return y == 26 and x == 0 and z <= 0          # the ledge row: blocks up to z=0
    def calibrate(self, x, y, z): return True
    def aim(self, yaw, pitch):
        self.log_moves.append((time.perf_counter(), yaw - self.yaw, pitch - self.pitch))
        self.yaw, self.pitch = yaw, pitch
        return "OK|AIM"
    def view(self):
        x, y, z, my, ground = 0.5, 27.0, 0.75, 0.0, True
        if self.jump_at is not None:
            ticks = (time.perf_counter() - self.jump_at) * 20
            vy, vz, yy, zz = 0.42, 0.30, 27.0, 0.75
            for _ in range(int(ticks)):
                yy += vy; zz += vz; vy = (vy - 0.08) * 0.98; vz = vz * 0.91 + 0.0196
                if yy <= self.land and vy < 0: yy, vy = self.land, 0.0; break
            frac = ticks - int(ticks)
            y, z, my, ground = yy + (vy * frac if yy > self.land else 0), zz + vz * frac, vy, yy <= self.land
            if ground and self.land > 27.0: z += 0.0
            if ticks > 24: self.jump_at = None
        mz = vz if self.jump_at is not None else 0.0
        return {"yaw": self.yaw, "pitch": self.pitch, "x": x, "y": y, "z": z, "my": my, "mx": 0.0, "mz": mz, "ground": ground}


planned = 0
for seed in range(8):
    b = World(); cfg = dict(S.DEFAULTS); cfg["planner"] = True
    logs = []; e = S.Engine(b, cfg, logs.append); e.rng = random.Random(seed); e.view = b.view; e.aim = b.aim
    e.heading0 = b.view()["yaw"]; e.zero_pitch(27.0)
    b.log_moves.clear(); b.jump_at = None
    e.segment("flat")
    e.release_all()
    note = [m for m in logs if m.startswith("flat:")][-1]
    planned += "planned" in note
    assert abs(b.yaw - e.heading0) < 0.05, ("yaw not back on heading", seed, b.yaw, note)
    assert abs(b.pitch - e.pitch_deg) < 0.05, ("pitch off", seed, b.pitch, e.pitch_deg, note)
    biggest = max(abs(dy_) + abs(dp) for _, dy_, dp in b.log_moves)
    assert biggest < 30, ("a single camera step is too large", biggest, note)
    print(seed, note)
print("planner (optional, off by default): %d of 8 jumps planned; every jump ends on the heading" % planned)


speed_planned = 0
for kind in ("speed", "speed4"):
    for seed in range(8):
        b = World(); cfg = dict(S.DEFAULTS); cfg["planner"] = True
        logs = []; e = S.Engine(b, cfg, logs.append); e.rng = random.Random(seed); e.view = b.view; e.aim = b.aim
        e.heading0 = b.view()["yaw"]; e.zero_pitch(27.0)
        b.log_moves.clear(); b.jump_at = None
        e.segment(kind); e.release_all()
        note = [m for m in logs if m.startswith(kind + ":")][-1]
        speed_planned += "planned" in note
        assert abs(b.yaw - e.heading0) < 0.05, ("yaw not back on heading", kind, seed, b.yaw, note)
        assert abs(b.pitch - e.pitch_deg) < 0.05, ("pitch off", kind, seed, b.pitch, e.pitch_deg, note)
        assert max(abs(dy_) + abs(dp) for _, dy_, dp in b.log_moves) < 30, note
        if seed < 2: print(note)
print("speed planner (optional): %d of 16 jumps planned; every jump ends on the heading" % speed_planned)


# ---- tracking: the crosshair must follow the front face of the row's last block
def hits_face(w, yaw, pitch):
    v = w.view(); yr, pr = math.radians(yaw), math.radians(pitch)
    dx, dy, dz = -math.sin(yr) * math.cos(pr), -math.sin(pr), math.cos(yr) * math.cos(pr)
    if dz > -1e-6: return False
    t = (1.0 - v["z"]) / dz                                   # plane of the front face of the block at z=0
    if t <= 0 or t > 5: return False
    x, y = v["x"] + dx * t, v["y"] + 1.62 + dy * t
    return 0.0 <= x <= 1.0 and 26.0 <= y <= 27.0

import math
good = 0
for seed in range(4):
    b = World(); cfg = dict(S.DEFAULTS); cfg["planner"] = False; cfg["tracking"] = True
    seen = []
    orig = b.aim
    b.aim = lambda yaw, pitch, w=b, o=orig: (seen.append(hits_face(w, yaw, pitch)), o(yaw, pitch))[1]
    logs = []; e = S.Engine(b, cfg, logs.append); e.rng = random.Random(seed)
    e.view, e.aim, e.solid, e.calibrate = b.view, b.aim, b.solid, b.calibrate
    e.heading0 = b.view()["yaw"]; e.zero_pitch(27.0); b.jump_at = None
    e.segment("flat"); e.release_all()
    note = [m for m in logs if m.startswith("flat:")][-1]
    assert "tracking the last block" in note, note
    good += sum(seen) >= 3
    assert abs(b.yaw - e.heading0) < 0.05
print("tracking OK: the crosshair is on the last block's front face in %d of 4 jumps" % good)
assert good >= 3

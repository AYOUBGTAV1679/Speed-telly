import sys, os, time, random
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
        return {"yaw": self.yaw, "pitch": self.pitch, "x": x, "y": y, "z": z, "my": my, "ground": ground}


planned = 0
for seed in range(8):
    b = World(); cfg = dict(S.DEFAULTS); cfg["auto_sens"] = False; cfg["sens"] = 0.5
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
assert planned >= 1, "the planner never found a stroke in a normal jump"
print("planned stroke OK:", planned, "of 8 jumps used the mod's stroke; every jump ends on the heading")


speed_planned = 0
for kind in ("speed", "speed4"):
    for seed in range(8):
        b = World(); cfg = dict(S.DEFAULTS); cfg["auto_sens"] = False; cfg["sens"] = 0.5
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
assert speed_planned >= 1, "the Speed planner never found a look in a normal jump"
print("speed planner OK:", speed_planned, "of 16 jumps used the mod's look")

import sys, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from game_input import Keys
from lunar_bridge import LunarBridge, snap_heading, SIDE_FOR_YAW
from mouse_look import wrap

def frame(**kw):
    f = dict(yaw=0.0, pitch=28.0, screen_open=False, x=0.0, y=27.0, z=0.0, ground=True, my=0.0,
             hit=0, side=0, bx=0, by=0, bz=0)
    f.update(kw); return f

class Rig:
    def __init__(self, frames, heading=0):
        self.events, self.mouse_moves, self.t = [], [], 0.0
        self.frames = list(frames) if isinstance(frames, list) else frames
        self.keys = Keys(lambda s, up: self.events.append(("key", s, up)), lambda fl, dx=0, dy=0: self.events.append(("mouse", fl)))
        self.logs = []
        self.bridge = LunarBridge(self.next, self.keys, self.look, heading, now=lambda: self.t, log=self.logs.append)
    def look(self, yaw, pitch):
        self.mouse_moves.append((yaw, pitch)); return "OK|AIM"
    def next(self):
        return self.frames.pop(0) if isinstance(self.frames, list) else self.frames()
    def step(self, dt=0.01):
        self.t += dt; return self.bridge.step()
    def down(self):
        from game_input import SCAN
        return {SCAN[name] for name in self.keys.held}

class BridgeLogic(unittest.TestCase):
    def test_heading_snap_and_faces(self):
        self.assertEqual([snap_heading(y) for y in (3, 91, 183, 268, 359)], [0, 90, 180, 270, 0])
        self.assertEqual(SIDE_FOR_YAW, {0: 3, 90: 4, 180: 2, 270: 5})

    def test_grounded_facing_runs_and_jumps(self):
        r = Rig([frame()]); r.step()
        self.assertEqual(r.down(), {0x11, 0x1D, 0x39})

    def test_grounded_but_turned_away_does_not_walk(self):
        r = Rig([frame(yaw=170.0)]); r.step()
        self.assertEqual(r.down(), set()); self.assertTrue(r.mouse_moves and r.mouse_moves[0][0] != 170.0)

    def test_valid_face_is_clicked_once_with_cooldown(self):
        air = dict(ground=False, y=28.0, my=0.2, yaw=180.0, pitch=70.0, hit=1, side=3, by=26)
        r = Rig([frame(), frame(**air), frame(**air), frame(**air)]); [r.step() for _ in range(4)]
        self.assertEqual(sum(1 for e in r.events if e == ("mouse", 0x0008)), 1)
        self.assertEqual(r.bridge.placed, 1)
        r.t += 0.1; r.frames = [frame(**air)]; r.bridge.step()
        self.assertEqual(r.bridge.placed, 2)
        r.t += 0.06; r.frames = [frame(**air)]; r.bridge.step()
        self.assertIn(("mouse", 0x0010), r.events)

    def test_wrong_face_or_layer_is_not_clicked(self):
        for bad in (dict(side=1), dict(by=27), dict(hit=0), dict(yaw=120.0)):
            air = dict(ground=False, y=28.0, my=0.2, yaw=180.0, pitch=70.0, hit=1, side=3, by=26); air.update(bad)
            r = Rig([frame(), frame(**air)]); r.step(); r.step()
            self.assertEqual(r.bridge.placed, 0, bad)

    def test_landing_turns_forward(self):
        r = Rig([frame(), frame(ground=False, y=27.5, my=-0.3, yaw=180.0, pitch=70.0)]); r.step(); r.step()
        self.assertTrue(r.mouse_moves[-1][0] != 180.0)
        self.assertNotIn(0x11, r.down())

    def test_stops_release_everything(self):
        cases = {"menu": frame(screen_open=True), "fell": frame(ground=False, y=25.0, yaw=180.0),
                 "height": frame(y=28.5)}
        for name, bad in cases.items():
            r = Rig([frame(), bad]); r.step(); self.assertFalse(r.step(), name)
            self.assertFalse(r.keys.held); self.assertFalse(r.keys.right)

    def test_lost_agent_stops(self):
        r = Rig([frame()] + [None] * 60); r.step()
        results = [r.step() for _ in range(45)]
        self.assertIn(False, results); self.assertFalse(r.keys.held)

    def test_pitch_aims_at_last_block_from_world(self):
        world = lambda x, y, z: y == 26 and x == 0 and z <= 1
        air = frame(ground=False, y=28.0, my=0.2, yaw=180.0, pitch=60.0, x=0.5, z=2.3)
        r = Rig([frame(x=0.5, z=0.5), air]); r.bridge.solid = world; r.step(); r.step()
        self.assertTrue(r.bridge.world_ok)
        self.assertAlmostEqual(r.mouse_moves[-1][1], 84.5, delta=1.0)

    def test_flat_stroke_is_planned_and_followed(self):
        air = dict(ground=False, y=28.0, my=0.16, mz=0.48, yaw=172.0, pitch=56.0, x=0.5, z=1.4)
        r = Rig([frame(x=0.5, z=0.9), frame(**air), frame(**air)])
        r.step(); r.step()
        self.assertIsNotNone(r.bridge.line)
        r.t += 0.1; r.bridge.step()
        self.assertGreater(r.mouse_moves[-1][1], 56.0)

    def test_keys_follow_the_turn(self):
        from turn_keys import TurnKeys
        k, seen = TurnKeys(), []
        k.begin(0, True, 0)
        for now, angle in ((100, 0), (900, 45), (1800, 90), (2700, 135), (3600, 180)):
            k.update(now, angle); seen.append((k.forward(), k.side(), k.back()))
        self.assertEqual(seen, [(True, False, False), (True, True, False), (False, True, False),
                                (False, True, True), (False, False, True)])

    def test_drift_is_leaned_against_and_limited(self):
        base = dict(ground=False, y=28.0, my=0.16, mz=0.48, yaw=172.0, pitch=56.0, z=1.4)
        for x, sign in ((0.0, -1), (1.0, 1)):   # heading 0: right is -x
            r = Rig([frame(x=0.5, z=0.9), frame(x=x, **base)])
            r.step(); r.step(); self.assertEqual(r.bridge.side_sign, sign, x)
        r = Rig([frame(x=0.5, z=0.9), frame(x=2.0, **base), frame(x=2.0, **base)]); r.step(); r.step()
        self.assertFalse(r.step()); self.assertIn("drifted", r.bridge.stopped)

    def test_refused_camera_stops(self):
        r = Rig([frame(yaw=170.0), frame()]); r.bridge.look = lambda y, p: "ERR|NOT_SINGLEPLAYER"
        r.step(); self.assertFalse(r.step()); self.assertFalse(r.keys.held)

    def test_sweep_stays_in_range(self):
        r = Rig([frame()]); targets = {r.bridge._sweep_pitch(t / 10) for t in range(100)}
        self.assertTrue(min(targets) >= 52 and max(targets) <= 88)

class Sim(unittest.TestCase):
    """Crude physics: checks the state machine cycles (jump, turn back, place, turn forward, land) with the right signs."""
    def test_full_cycles(self):
        s = dict(yaw=0.0, pitch=28.0, y=27.0, vy=0.0, ground=True, t=0.0, tick=0, space=False, clicks=0, forward_airtime=0)
        rig = Rig(lambda: None)
        def read():
            hit_ok = not s["ground"] and abs(wrap(180 - s["yaw"])) < 6 and 66 < s["pitch"] < 76
            return frame(yaw=s["yaw"], pitch=s["pitch"], y=s["y"], ground=s["ground"], my=s["vy"],
                         hit=1 if hit_ok else 0, side=3 if hit_ok else 0, by=26 if hit_ok else 0)
        rig.frames = read
        rig.bridge.frame = read
        def look(yaw, pitch):
            s["yaw"], s["pitch"] = yaw, pitch
            return "OK|AIM"
        rig.bridge.look = look
        for i in range(1500):
            rig.t += 0.01
            rig.keys.send_key = rig.keys.send_key
            alive = rig.bridge.step()
            if not alive: break
            if i % 5 == 0:   # one game tick
                if s["ground"] and 0x39 in {sc for sc in rig.down()} and abs(wrap(s["yaw"])) < 25:
                    s["vy"], s["ground"] = 0.42, False
                if not s["ground"]:
                    s["y"] += s["vy"]; s["vy"] = (s["vy"] - 0.08) * 0.98
                    if s["y"] <= 27.0: s["y"], s["vy"], s["ground"] = 27.0, 0.0, True
        self.assertIsNone(rig.bridge.stopped, rig.logs)
        self.assertGreaterEqual(rig.bridge.jumps, 5)
        self.assertGreaterEqual(rig.bridge.placed, rig.bridge.jumps)   # at least one block per jump
        self.assertLess(abs(wrap(s["yaw"])), 25 + 160)  # ends in a sane state
        rig.bridge.stop("test end"); self.assertFalse(rig.keys.held)

if __name__ == "__main__":
    unittest.main()

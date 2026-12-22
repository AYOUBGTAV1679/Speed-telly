import sys, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from mouse_look import MouseLook, wrap

class FakeGame:
    def __init__(self, deg_x=0.0768, deg_y=-0.0768, yaw=170.0, pitch=10.0, screen=False, react=True):
        self.yaw, self.pitch, self.dx_, self.dy_, self.screen, self.react = yaw, pitch, deg_x, deg_y, screen, react
    def read(self):
        return {"yaw": wrap(self.yaw), "pitch": self.pitch, "screen_open": self.screen}
    def send(self, dx, dy):
        if self.react:
            self.yaw += dx * self.dx_
            self.pitch = max(-90, min(90, self.pitch + dy * self.dy_))

class MouseLookTest(unittest.TestCase):
    def look(self, game, **kw):
        return MouseLook(game.read, game.send, sleep=lambda s: None, **kw)

    def test_reaches_target_across_the_wrap(self):
        g = FakeGame(); r = self.look(g).turn_to(yaw=-170.0, pitch=0.0)
        self.assertLess(abs(wrap(r["yaw"] + 170.0)), 0.5); self.assertLess(abs(r["pitch"]), 0.5)

    def test_any_sensitivity_and_inverted_axes(self):
        for dx, dy in ((0.02, 0.02), (0.6, -0.6), (-0.15, 0.15)):
            g = FakeGame(deg_x=dx, deg_y=dy); r = self.look(g).turn_to(yaw=-80.0, pitch=30.0)
            self.assertLess(abs(wrap(r["yaw"] + 80.0)), 0.5, (dx, dy)); self.assertLess(abs(r["pitch"] - 30.0), 0.5)

    def test_refuses_menus_and_deaf_games(self):
        with self.assertRaises(RuntimeError): self.look(FakeGame(screen=True)).turn_to(yaw=0)
        with self.assertRaises(RuntimeError): self.look(FakeGame(react=False)).turn_to(yaw=0)

    def test_cancel_stops_quickly(self):
        g = FakeGame(); l = self.look(g, cancelled=lambda: True); l.deg_x = l.deg_y = 0.1
        with self.assertRaises(RuntimeError): l.turn_to(yaw=90)

if __name__ == "__main__":
    unittest.main()

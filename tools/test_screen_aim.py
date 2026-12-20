import math
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from screen_aim import (
    DebugState,
    Face,
    aim_candidates,
    cardinal_from_yaw,
    face_for,
    parse_debug_text,
    ray_aabb_face,
    validate_face,
)


class DebugTextTests(unittest.TestCase):
    def test_parse_minecraft_189_f3(self):
        sample = """
Minecraft 1.8.9 (1.8.9/vanilla)
XYZ: -12.375 / 65.00000 / 104.625
Block: -13 65 104
Facing: south (Towards positive Z) (0.0 / 24.5)
Biome: Plains
Looking at: -12 64 105
"""
        state = parse_debug_text(sample, timestamp=12.0)
        self.assertIsNotNone(state)
        self.assertAlmostEqual(state.x, -12.375)
        self.assertAlmostEqual(state.y, 65.0)
        self.assertAlmostEqual(state.z, 104.625)
        self.assertAlmostEqual(state.yaw, 0.0)
        self.assertAlmostEqual(state.pitch, 24.5)
        self.assertEqual(state.target, (-12, 64, 105))

    def test_no_target_is_not_a_valid_hit(self):
        sample = "XYZ: 1.000 / 65.00000 / 2.000\nFacing: west (Towards negative X) (90.0 / 10.0)"
        state = parse_debug_text(sample, timestamp=5.0)
        self.assertIsNotNone(state)
        self.assertIsNone(state.target)

    def test_missing_pose_fails_closed(self):
        self.assertIsNone(parse_debug_text("Minecraft 1.8.9\nLooking at: 1 2 3"))


class GeometryTests(unittest.TestCase):
    def test_cardinal_mapping_matches_minecraft_yaw(self):
        self.assertEqual(cardinal_from_yaw(0), 3)
        self.assertEqual(cardinal_from_yaw(90), 4)
        self.assertEqual(cardinal_from_yaw(180), 2)
        self.assertEqual(cardinal_from_yaw(-90), 5)

    def test_original_speed_and_flat_face_order(self):
        ledge = (10, 64, 20)
        self.assertEqual(face_for("flat", ledge, 3, 2), Face((10, 64, 22), 3))
        self.assertEqual(face_for("speed", ledge, 3, 0), Face((10, 64, 20), 3))
        self.assertEqual(face_for("speed", ledge, 3, 1), Face((10, 64, 21), 1))
        self.assertEqual(face_for("speed", ledge, 3, 2), Face((10, 65, 21), 3))
        self.assertEqual(face_for("speed", ledge, 3, 4), Face((10, 65, 22), 1))

    def test_ray_side_all_six_faces(self):
        block = (0, 0, 0)
        # The player's feet position is passed; the eye is 1.62 blocks higher.
        cases = [
            ((0.5, -1.12, -2.0), 0.0, 0.0, 2),    # eye at y=0.5, from north
            ((0.5, -1.12, 3.0), 180.0, 0.0, 3),   # eye at y=0.5, from south
            ((-2.0, -1.12, 0.5), -90.0, 0.0, 4),  # eye at y=0.5, from west
            ((3.0, -1.12, 0.5), 90.0, 0.0, 5),    # eye at y=0.5, from east
            ((0.5, -3.62, 0.5), 0.0, -90.0, 0),   # eye below, enter DOWN
            ((0.5, 1.38, 0.5), 0.0, 90.0, 1),     # eye above, enter UP
        ]
        for pos, yaw, pitch, expected in cases:
            with self.subTest(pos=pos, yaw=yaw, pitch=pitch):
                self.assertEqual(ray_aabb_face(pos, yaw, pitch, block), expected)

    def test_exact_face_validation_requires_coordinate_and_side(self):
        # Player on the south side, looking north at the south face of block (0,0,0).
        state = DebugState(1.0, 0.5, -1.12, 3.0, 180.0, 0.0, (0, 0, 0), "", 1000)
        self.assertTrue(validate_face(state, Face((0, 0, 0), 3)))
        self.assertFalse(validate_face(state, Face((0, 0, 0), 2)))
        self.assertFalse(validate_face(state, Face((1, 0, 0), 3)))

    def test_aim_candidates_are_finite(self):
        candidates = aim_candidates((0.5, 65.0, 3.0), Face((0, 64, 0), 3), 3)
        self.assertGreaterEqual(len(candidates), 1)
        for pitch, yaw in candidates:
            self.assertTrue(math.isfinite(pitch))
            self.assertTrue(math.isfinite(yaw))
            self.assertLessEqual(abs(pitch), 90.0)

    def test_aim_candidates_point_at_the_requested_face(self):
        cases = [
            ((0.5, -1.12, -2.0), Face((0, 0, 0), 2), 3),
            ((0.5, -1.12, 3.0), Face((0, 0, 0), 3), 3),
            ((-2.0, -1.12, 0.5), Face((0, 0, 0), 4), 4),
            ((3.0, -1.12, 0.5), Face((0, 0, 0), 5), 5),
            ((0.5, -3.62, 0.5), Face((0, 0, 0), 0), 3),
            ((0.5, 1.38, 0.5), Face((0, 0, 0), 1), 3),
        ]
        for position, face, outward in cases:
            with self.subTest(position=position, side=face.side):
                candidates = aim_candidates(position, face, outward)
                self.assertTrue(candidates)
                self.assertTrue(any(
                    ray_aabb_face(position, yaw, pitch, face.anchor) == face.side
                    for pitch, yaw in candidates
                ))


if __name__ == "__main__":
    unittest.main(verbosity=2)

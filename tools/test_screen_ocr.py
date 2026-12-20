#!/usr/bin/env python3
"""Windows-only smoke test of the bundled Tesseract + F3 text parser."""
import os
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from screen_aim import ScreenStateReader, parse_debug_text


class ScreenOcrTests(unittest.TestCase):
    def test_rendered_189_overlay_is_readable(self):
        try:
            from PIL import Image, ImageDraw, ImageFont
            import numpy as np
            import pytesseract  # noqa: F401
        except Exception as exc:
            self.skipTest("OCR Python packages unavailable: %s" % exc)

        ScreenStateReader._configure_tesseract()
        cmd = getattr(__import__("pytesseract").pytesseract, "tesseract_cmd", "tesseract")
        if not os.path.isfile(cmd) and cmd != "tesseract":
            self.fail("Configured Tesseract executable does not exist: %s" % cmd)

        image = Image.new("RGB", (1280, 720), (25, 25, 25))
        draw = ImageDraw.Draw(image)
        font_path = r"C:\Windows\Fonts\arial.ttf"
        font = ImageFont.truetype(font_path, 22) if os.path.isfile(font_path) else ImageFont.load_default()
        lines = [
            "XYZ: -12.375 / 65.00000 / 104.625",
            "Block: -13 65 104",
            "Facing: south (Towards positive Z) (0.0 / 24.5)",
            "Biome: Plains",
            "Looking at: -12 64 105",
        ]
        y = 20
        for line in lines:
            draw.text((18, y), line, font=font, fill=(245, 245, 245), stroke_width=1, stroke_fill=(0, 0, 0))
            y += 38

        text = ScreenStateReader._ocr(np.asarray(image))
        state = parse_debug_text(text, timestamp=42.0)
        self.assertIsNotNone(state, "OCR did not yield XYZ/Facing lines:\n%s" % text)
        self.assertAlmostEqual(state.x, -12.375, delta=0.02)
        self.assertAlmostEqual(state.yaw, 0.0, delta=0.2)
        self.assertAlmostEqual(state.pitch, 24.5, delta=0.2)
        self.assertEqual(state.target, (-12, 64, 105))


if __name__ == "__main__":
    unittest.main(verbosity=2)

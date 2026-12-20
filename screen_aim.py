# -*- coding: utf-8 -*-
"""No-mod Minecraft 1.8.9 debug-screen reader and bridge face geometry.

The reader uses the vanilla F3 overlay (XYZ, Facing yaw/pitch, Looking at).
It never reads or writes the Minecraft process. If the overlay cannot be read,
the controller must fail closed instead of sending blind placement clicks.
"""
from __future__ import annotations

from dataclasses import dataclass
import math
import os
from pathlib import Path
import re
import sys
import threading
import time
from typing import Callable, Optional, Tuple


_NUMBER = r"[+-]?(?:\d+(?:\.\d*)?|\.\d+)"
_XYZ_RE = re.compile(
    rf"\bXYZ\s*[:;]?\s*({_NUMBER})\s*[/,]\s*({_NUMBER})\s*[/,]\s*({_NUMBER})",
    re.IGNORECASE,
)
_FACING_RE = re.compile(
    rf"\bFacing\b[^\r\n]*?\(\s*({_NUMBER})\s*/\s*({_NUMBER})\s*\)",
    re.IGNORECASE,
)
_LOOK_RE = re.compile(
    r"\bLooking\s+at\s*[:;]?\s*(-?\d+)\s+(-?\d+)\s+(-?\d+)",
    re.IGNORECASE,
)


@dataclass(frozen=True)
class DebugState:
    timestamp: float
    x: float
    y: float
    z: float
    yaw: float
    pitch: float
    target: Optional[Tuple[int, int, int]]
    raw_text: str
    sequence: int

    @property
    def position(self) -> Tuple[float, float, float]:
        return self.x, self.y, self.z


@dataclass(frozen=True)
class Face:
    anchor: Tuple[int, int, int]
    side: int


def wrap180(degrees: float) -> float:
    return (degrees + 180.0) % 360.0 - 180.0


def parse_debug_text(text: str, timestamp: Optional[float] = None) -> Optional[DebugState]:
    """Parse the exact 1.8.9 F3 lines; tolerate common OCR spacing/colon errors."""
    if not text:
        return None

    normalized = text.replace("\u2212", "-").replace("\u2013", "-")
    xyz_match = _XYZ_RE.search(normalized)
    facing_match = _FACING_RE.search(normalized)

    # A few OCR engines split a line or omit punctuation. The line-scoped
    # fallback avoids accidentally reading version numbers from the header.
    if xyz_match is None:
        for line in normalized.splitlines():
            if "XYZ" not in line.upper():
                continue
            values = re.findall(_NUMBER, line)
            if len(values) >= 3:
                xyz_values = values[:3]
                break
        else:
            xyz_values = None
    else:
        xyz_values = xyz_match.groups()

    if facing_match is None:
        yaw_pitch = None
        for line in normalized.splitlines():
            if "FACING" not in line.upper():
                continue
            values = re.findall(_NUMBER, line)
            if len(values) >= 2:
                yaw_pitch = values[-2:]
                break
    else:
        yaw_pitch = facing_match.groups()

    if xyz_match is not None:
        xyz_values = xyz_match.groups()
    if facing_match is not None:
        yaw_pitch = facing_match.groups()

    if not xyz_values or not yaw_pitch:
        return None

    try:
        x, y, z = (float(v) for v in xyz_values)
        yaw, pitch = (float(v) for v in yaw_pitch)
    except (TypeError, ValueError):
        return None

    if not all(math.isfinite(v) for v in (x, y, z, yaw, pitch)):
        return None
    if abs(x) > 30_000_000 or abs(z) > 30_000_000 or not (-2048 <= y <= 4096):
        return None
    if not (-360.1 <= yaw <= 360.1 and -90.1 <= pitch <= 90.1):
        return None

    look_match = _LOOK_RE.search(normalized)
    target = tuple(int(v) for v in look_match.groups()) if look_match else None
    ts = time.perf_counter() if timestamp is None else float(timestamp)
    return DebugState(ts, x, y, z, wrap180(yaw), pitch, target, text, int(ts * 1000))


def cardinal_from_yaw(yaw: float) -> int:
    """Minecraft EnumFacing horizontal side: south=3, west=4, north=2, east=5."""
    q = int(math.floor(((yaw % 360.0) + 45.0) / 90.0)) % 4
    return (3, 4, 2, 5)[q]


_OUT = {3: (0, 1), 4: (-1, 0), 2: (0, -1), 5: (1, 0)}
_SIDE_FRACTIONS = (0.55, 0.85, 0.25, 0.96)
_TOP_FRACTIONS = (0.5, 0.15, 0.85, 0.03, 0.97)


def face_for(series: str, ledge: Tuple[int, int, int], outward: int, index: int) -> Face:
    """Port of the original 1.8.9 BridgeAim face order."""
    if outward not in _OUT:
        raise ValueError("outward must be a horizontal Minecraft face")
    if not 0 <= index < 5:
        raise IndexError("a bridge stroke contains five aim faces")
    x, y, z = ledge
    ox, oz = _OUT[outward]
    if series == "flat":
        return Face((x + ox * index, y, z + oz * index), outward)
    if series != "speed":
        raise ValueError("series must be 'flat' or 'speed'")

    first = (x + ox, y, z + oz)
    if index == 0:
        return Face((x, y, z), outward)
    if index == 1:
        return Face(first, 1)  # top face
    if index == 2:
        return Face((first[0], y + 1, first[2]), outward)
    if index == 3:
        return Face((first[0] + ox, y + 1, first[2] + oz), outward)
    return Face((first[0] + ox, y + 1, first[2] + oz), 1)


def aim_candidates(
    position: Tuple[float, float, float],
    face: Face,
    outward: int,
) -> Tuple[Tuple[float, float], ...]:
    """Return (pitch, yaw) candidates in the original BridgeAim probe order."""
    if outward not in _OUT:
        return ()
    ox, oz = _OUT[outward]
    px, py, pz = position
    eye = (px, py + 1.62, pz)
    ax, ay, az = face.anchor
    cx, cz = ax + 0.5, az + 0.5
    is_top = face.side == 1
    fractions = _TOP_FRACTIONS if is_top else _SIDE_FRACTIONS
    result = []
    for fraction in fractions:
        if is_top:
            tx = cx + ox * (0.5 - fraction)
            tz = cz + oz * (0.5 - fraction)
            ty = ay + 1.0
        else:
            tx = cx + ox * 0.5
            tz = cz + oz * 0.5
            ty = ay + fraction

        dx, dy, dz = tx - eye[0], ty - eye[1], tz - eye[2]
        horizontal = math.hypot(dx, dz)
        if horizontal < 1e-5 or math.sqrt(dx * dx + dy * dy + dz * dz) > 4.5:
            continue
        yaw = wrap180(math.degrees(math.atan2(-dx, dz)))
        pitch = math.degrees(math.atan2(-dy, horizontal))
        if math.isfinite(yaw) and math.isfinite(pitch) and -90.0 <= pitch <= 90.0:
            result.append((pitch, yaw))
    return tuple(result)


def ray_aabb_face(
    position: Tuple[float, float, float],
    yaw: float,
    pitch: float,
    block: Tuple[int, int, int],
) -> Optional[int]:
    """Infer the entry face of the view ray through a 1x1x1 block AABB."""
    px, py, pz = position
    eye = (px, py + 1.62, pz)
    yr, pr = math.radians(yaw), math.radians(pitch)
    cp = math.cos(pr)
    direction = (-math.sin(yr) * cp, -math.sin(pr), math.cos(yr) * cp)
    mins = tuple(float(v) for v in block)
    maxs = tuple(v + 1.0 for v in mins)

    near = -float("inf")
    far = float("inf")
    entry_side: Optional[int] = None
    # For positive ray direction, the near plane is the negative-side face;
    # for negative direction, it is the positive-side face.
    negative_faces = (4, 0, 2)  # WEST, DOWN, NORTH
    positive_faces = (5, 1, 3)  # EAST, UP, SOUTH

    for axis in range(3):
        origin = eye[axis]
        delta = direction[axis]
        if abs(delta) < 1e-10:
            if origin < mins[axis] or origin > maxs[axis]:
                return None
            continue

        t1 = (mins[axis] - origin) / delta
        t2 = (maxs[axis] - origin) / delta
        side = negative_faces[axis] if delta > 0 else positive_faces[axis]
        if t1 > t2:
            t1, t2 = t2, t1
        if t1 > near:
            near = t1
            entry_side = side
        far = min(far, t2)
        if near > far:
            return None

    if far < 0 or near < 0:
        return None
    return entry_side


def validate_face(state: DebugState, face: Face) -> bool:
    """True only if F3's live target block and the view ray match this exact face."""
    if state.target != face.anchor:
        return False
    hit_side = ray_aabb_face(state.position, state.yaw, state.pitch, state.target)
    return hit_side == face.side


class ScreenStateReader:
    """Background OCR reader for the vanilla F3 overlay. Capture callback returns RGB pixels."""

    def __init__(
        self,
        capture_rgb: Callable[[], object],
        log: Optional[Callable[[str], None]] = None,
        interval: float = 0.12,
    ) -> None:
        self.capture_rgb = capture_rgb
        self.log = log or (lambda _message: None)
        self.interval = max(0.08, float(interval))
        self._lock = threading.Lock()
        self._latest: Optional[DebugState] = None
        self._stop = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._error_reported = False
        self.last_ocr_text = ""

    def start(self) -> None:
        if self._thread and self._thread.is_alive():
            return
        self._thread = threading.Thread(target=self._run, name="STB-F3-reader", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread and self._thread.is_alive():
            self._thread.join(timeout=1.0)

    def get(self, max_age: float = 0.65) -> Optional[DebugState]:
        with self._lock:
            state = self._latest
        if state is None or time.perf_counter() - state.timestamp > max_age:
            return None
        return state

    @staticmethod
    def _configure_tesseract():
        import pytesseract

        roots = []
        if getattr(sys, "_MEIPASS", None):
            roots.append(Path(sys._MEIPASS) / "vendor" / "tesseract")
        roots.append(Path(__file__).resolve().parent / "vendor" / "tesseract")
        for root in roots:
            exe = root / "tesseract.exe"
            tessdata = root / "tessdata"
            if exe.is_file():
                pytesseract.pytesseract.tesseract_cmd = str(exe)
                if tessdata.is_dir():
                    # Tesseract reads this environment variable without shell
                    # quoting issues on Windows paths containing spaces.
                    os.environ["TESSDATA_PREFIX"] = str(tessdata)
                return
        # Allows developer runs when Tesseract is installed system-wide.
        return

    @staticmethod
    def _ocr(frame) -> str:
        from PIL import Image, ImageOps
        import pytesseract

        image = Image.fromarray(frame)
        if image.mode not in ("RGB", "L"):
            image = image.convert("RGB")
        width, height = image.size
        # All three required 1.8.9 fields (XYZ, Facing, Looking at) are
        # emitted in GuiOverlayDebug.call() in the upper-left text column.
        crop = image.crop((0, 0, max(1, int(width * 0.72)), max(1, int(height * 0.88))))
        crop = ImageOps.grayscale(crop)
        crop = ImageOps.autocontrast(crop)
        crop = crop.resize((max(2, crop.width * 2), max(2, crop.height * 2)), Image.Resampling.LANCZOS)
        # Preserve white F3 glyphs while removing most of the scene texture.
        crop = crop.point(lambda value: 255 if value >= 145 else 0)
        config = "--oem 1 --psm 6 -c preserve_interword_spaces=1"
        return pytesseract.image_to_string(crop, lang="eng", config=config)

    def _run(self) -> None:
        try:
            self._configure_tesseract()
            import pytesseract  # noqa: F401
            from PIL import Image  # noqa: F401
        except Exception as exc:
            if not self._error_reported:
                self.log("F3 reader unavailable: install the packaged OCR runtime (%s)" % exc)
                self._error_reported = True
            return

        while not self._stop.is_set():
            started = time.perf_counter()
            try:
                frame = self.capture_rgb()
                captured_at = time.perf_counter()
                text = self._ocr(frame)
                self.last_ocr_text = text
                state = parse_debug_text(text, timestamp=captured_at)
                if state is not None:
                    with self._lock:
                        self._latest = state
            except Exception as exc:
                if not self._error_reported:
                    self.log("F3 screen read error: %s" % exc)
                    self._error_reported = True
            elapsed = time.perf_counter() - started
            self._stop.wait(max(0.01, self.interval - elapsed))

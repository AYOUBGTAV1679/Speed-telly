"""Flat-row camera stroke, ported from FlatLine.java and FlatStrokePlanner.fitStroke
of Speed Telly (DanielAtias, GPL-3.0). One click per tick, four blocks per jump.
Not ported: the planner's special opening/rebound schedules."""
import math

STEP = 400                      # camera samples per game tick (TurnPath.SAMPLES_PER_TICK)
HORIZON, BLOCKS, REACH, EYE, HALF = 7, 4, 4.5, 1.62, 0.3
BIASES = (-0.85, -0.60, -0.35, 0, 0.35, 0.60, 0.85)


class Arc:
    def __init__(self, yaw, pitch, end_yaw, bend):
        dx, dy = end_yaw - yaw, max(8.0, 86 - pitch)
        chord = math.hypot(dx, dy)
        sag = math.copysign(max(0.08, min(abs(bend), abs(dx) * 0.1)), bend)
        off = chord * chord / (8 * sag) - sag / 2
        self.cy = yaw + dx / 2 + dy / chord * off
        self.cp = pitch + dy / 2 - dx / chord * off
        x, y = yaw - self.cy, pitch - self.cp
        self.r2 = x * x + y * y
        self.sign = (x > 0) - (x < 0)

    def yaw(self, pitch):
        y = pitch - self.cp
        return self.cy + self.sign * math.sqrt(max(0.0, self.r2 - y * y))


class FlatLine:
    def __init__(self, duration, arc, from_pitch, to_pitch, bias):
        self.duration, self.arc = duration, arc
        self.a, self.b, self.bias = from_pitch, to_pitch, bias

    def pitch(self, sample):
        t = min(1.0, max(0.0, sample / self.duration))
        u = t + self.bias * t * (1 - t)
        return self.a + (self.b - self.a) * u * u * (3 - 2 * u)

    def yaw(self, pitch):
        return self.arc.yaw(pitch)


def _window(eye, cell, d, arc):
    """Pitch range that hits the face of `cell` that looks along d=(dx,dz)."""
    center = (cell[0] + .5 + d[0] * .5, cell[2] + .5 + d[1] * .5)
    distance = (eye[0] - center[0]) * d[0] + (eye[2] - center[1]) * d[1]
    if distance <= .015:
        return None
    low, high = 90.0, -90.0
    for n in range(1, 20):
        drop = eye[1] - cell[1] - n / 20
        r = math.radians(arc.yaw(math.degrees(math.atan2(drop, distance))))
        vx, vz = -math.sin(r), math.cos(r)
        along = -(vx * d[0] + vz * d[1])
        if along <= 1e-6:
            continue
        run = distance / along
        width = eye[2] + vz * run - cell[2] if d[0] else eye[0] + vx * run - cell[0]
        if run * run + drop * drop > REACH * REACH or not .025 <= width <= .975:
            continue
        p = math.degrees(math.atan2(drop, run))
        low, high = min(low, p), max(high, p)
    return (low, high) if low <= high else None


def _faces(pos, velocity, floor_y, ledge, d, arc, pitch, BLOCKS):
    """Predict seven ticks of S held in the air and the face windows seen on each."""
    eye, v, feet = [pos[0], pos[1] + EYE, pos[2]], list(velocity), pos[1]
    faces = [[None] * (HORIZON + 1) for _ in range(BLOCKS)]
    support = [0] * (HORIZON + 1)
    landing = HORIZON
    edge = (ledge[0] + .5 + d[0] * (BLOCKS - .5), ledge[2] + .5 + d[1] * (BLOCKS - .5))
    for tick in range(1, HORIZON + 1):
        r = math.radians(arc.yaw(min(87, pitch + 8 * tick)))
        move = [v[0] + math.sin(r) * .0196, v[1], v[2] - math.cos(r) * .0196]
        travel = (eye[0] - edge[0]) * d[0] + (eye[2] - edge[1]) * d[1]
        supported = travel < HALF
        support[tick] = support[tick - 1]
        if move[1] <= 0 and feet + move[1] <= floor_y:
            landing = min(landing, tick)
            support[tick] = max(support[tick], int(math.floor(travel + BLOCKS - 1 - HALF + .025)) + 1)
        new_feet = max(floor_y, feet + move[1]) if supported else feet + move[1]
        eye = [eye[0] + move[0], eye[1] + new_feet - feet, eye[2] + move[2]]
        lands = supported and new_feet <= floor_y and move[1] <= 0
        v = [move[0] * .91, ((0 if lands else move[1]) - .08) * .98, move[2] * .91]
        feet = new_feet
        for i in range(BLOCKS):
            cell = (ledge[0] + d[0] * i, ledge[1], ledge[2] + d[1] * i)
            x, z = cell[0] + d[0], cell[2] + d[1]     # the block that would be placed
            overlaps = (x < eye[0] + HALF and x + 1 > eye[0] - HALF and z < eye[2] + HALF
                        and z + 1 > eye[2] - HALF and feet < ledge[1] + 1 and feet + 1.8 > ledge[1])
            if not overlaps:
                faces[i][tick] = _window(eye, cell, d, arc)
    return faces, support


def _score(line, faces, support):
    BLOCKS = len(faces)
    index, previous, worst, total = 0, 0, 1.0, 0.0
    for tick in range(1, HORIZON + 1):          # one click per tick
        if index >= BLOCKS or support[tick] > index:
            break
        face = faces[index][tick]
        if face is None:
            continue
        p = line.pitch((tick - 1) * STEP)
        margin = min(p - face[0], face[1] - p) / max(.03, face[1] - face[0])
        if margin < .10:
            continue
        worst, total, index, previous = min(worst, margin), total + margin, index + 1, tick
    if index != BLOCKS:
        return None
    return 10 * index + worst + total * .15 - previous * .12


def plan(pos, velocity, floor_y, ledge, d, yaw, pitch, end_yaw, bend):
    """Best single stroke that sees all four faces in turn, or None."""
    arc = Arc(yaw, pitch, end_yaw, bend)
    for blocks in (BLOCKS, BLOCKS - 1):      # three when the jump cannot reach a fourth face
        line = _fit(arc, pitch, *_faces(pos, velocity, floor_y, ledge, d, arc, pitch, blocks))
        if line:
            line.blocks = blocks
            return line
    return None


def _fit(arc, pitch, faces, support):
    best, best_score = None, -1e18
    for tick in range(len(faces), HORIZON + 1):
        last = faces[-1][tick]
        if last is None:
            continue
        for fraction in (.25, .5, .75):
            end = last[0] + (last[1] - last[0]) * fraction
            if end <= pitch:
                continue
            for shift in range(-STEP, STEP + 1, STEP // 5):
                line = FlatLine(max(STEP, (tick - 1) * STEP + shift), arc, pitch, end, 0)
                for bias in BIASES:
                    line.bias = bias
                    s = _score(line, faces, support)
                    if s is not None and s - .04 * tick > best_score:
                        best, best_score = FlatLine(line.duration, arc, pitch, end, bias), s - .04 * tick
    return best

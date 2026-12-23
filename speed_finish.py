"""Speed-mode planning, ported from BridgeAim.java and SpeedFinish.java of Speed Telly
(DanielAtias, GPL-3.0): the movement prediction, face pitch windows and the contact
schedule (recovery / supportsOnly). Floats are rounded to 32 bit where Java uses float.
Not ported here: the Speed state machine and the opening schedules."""
import math
import struct

CLASSIC_FRONT_EDGE = 3.5
FACING = {"north": (0, 0, -1), "south": (0, 0, 1), "west": (-1, 0, 0), "east": (1, 0, 0), "up": (0, 1, 0)}
EYE_HEIGHT = 1.62
WIDTH = 0.6
INF = float("inf")


def f32(x):
    return struct.unpack("f", struct.pack("f", x))[0]


_SIN = [f32(math.sin(i * math.pi * 2.0 / 65536.0)) for i in range(65536)]


def _sin(f):
    return _SIN[int(f32(f * f32(10430.378))) & 65535]


def _cos(f):
    return _SIN[int(f32(f32(f * f32(10430.378)) + f32(16384.0))) & 65535]


def rotation(pitch, yaw):
    k = f32(0.017453292)
    c = _cos(f32(f32(-yaw * k) - f32(math.pi)))
    s = _sin(f32(f32(-yaw * k) - f32(math.pi)))
    h = -_cos(f32(-pitch * k))
    return (float(s * h), float(_sin(f32(-pitch * k))), float(c * h))


def add(a, b):
    return (a[0] + b[0], a[1] + b[1], a[2] + b[2])


def mul(a, s):
    return (a[0] * s, a[1] * s, a[2] * s)


def dot(a, b):
    return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]


def sub(a, b):
    return (a[0] - b[0], a[1] - b[1], a[2] - b[2])


def box_offset(b, v):
    return (b[0] + v[0], b[1] + v[1], b[2] + v[2], b[3] + v[0], b[4] + v[1], b[5] + v[2])


def box_expand(b, x, y, z):
    return (b[0] - x, b[1] - y, b[2] - z, b[3] + x, b[4] + y, b[5] + z)


def box_hits(a, b):
    return a[3] > b[0] and a[0] < b[3] and a[4] > b[1] and a[1] < b[4] and a[5] > b[2] and a[2] < b[5]


def block_box(p):
    return (p[0], p[1], p[2], p[0] + 1, p[1] + 1, p[2] + 1)


def center(b):
    return ((b[0] + b[3]) / 2, (b[1] + b[4]) / 2, (b[2] + b[5]) / 2)


def offset(pos, side, n=1):
    d = FACING[side]
    return (pos[0] + d[0] * n, pos[1] + d[1] * n, pos[2] + d[2] * n)


class Face:
    def __init__(self, anchor, side):
        self.anchor, self.side = anchor, side

    def destination(self):
        return offset(self.anchor, self.side)


class BridgeAim:
    """ledge: (x, y, z) block of the takeoff; outward: facing name of the bridge direction."""
    def __init__(self, ledge, outward):
        self.ledge, self.outward = ledge, outward

    def unit(self):
        return tuple(float(v) for v in FACING[self.outward])

    def flat_face(self, i):
        return Face(offset(self.ledge, self.outward, i), self.outward)

    def speed_face(self, i):
        first = offset(self.ledge, self.outward)
        up = lambda p: (p[0], p[1] + 1, p[2])
        if i == 0: return Face(self.ledge, self.outward)
        if i == 1: return Face(first, "up")
        if i == 2: return Face(up(first), self.outward)
        if i == 3: return Face(offset(up(first), self.outward), self.outward)
        if i == 4: return Face(offset(up(first), self.outward), "up")
        raise ValueError(i)

    def recovery_face(self, i, rise):
        if i < rise: return self.flat_face(i)
        if i == rise: return Face(offset(self.ledge, self.outward, rise), "up")
        a = offset(self.ledge, self.outward, i - 1)
        return Face((a[0], a[1] + 1, a[2]), self.outward)


def ticks_to_floor(y, vy, floor_y):
    for tick in range(1, 21):
        y += vy
        if vy < 0 and y <= floor_y:
            return tick
        vy = (vy - 0.08) * 0.98
    return 21


def window(aim, face, eye, heading, reach, inset, side_inset=.02):
    """Pitch range that hits `face` from `eye`, or None."""
    outward = aim.unit()
    front = add((face.anchor[0] + .5, face.anchor[1] + .5, face.anchor[2] + .5), mul(outward, .5))
    toward = -dot(heading, outward)
    if toward == 0:
        return None
    run = dot(sub(eye, front), outward) / toward
    top = face.side == "up"
    if toward <= 0 or (run <= 0 and not top):
        return None
    drop = eye[1] - face.anchor[1] - 1
    near = max(0.001, run + inset / toward) if top else run
    far = run + (1 - inset) / toward if top else run
    if (far <= near and top) or far <= 0 or drop <= 0:
        return None
    along_x = FACING[aim.outward][0] == 0
    start = eye[0] - face.anchor[0] if along_x else eye[2] - face.anchor[2]
    drift = heading[0] if along_x else heading[2]
    if abs(drift) > 0.0001:
        lo, hi = (side_inset - start) / drift, (1 - side_inset - start) / drift
        near = max(near, min(lo, hi))
        far = min(far, max(lo, hi))
    elif start < side_inset or start > 1 - side_inset:
        return None
    if far < near or near * near + drop * drop > reach * reach:
        return None
    lo = math.degrees(math.atan2(drop + (inset if not top else 0), far))
    hi = math.degrees(math.atan2(drop + ((1 - inset) if not top else 0), near))
    return (f32(f32(lo) + f32(0.08)), f32(f32(hi) - f32(0.08)))


class Recovery:
    def __init__(self, ticks, pitch, cap_last, skip_cap, rise):
        self.ticks, self.pitch, self.cap_last, self.skip_cap, self.rise = ticks, pitch, cap_last, skip_cap, rise
        self.turnout = ticks[-1]

    def peak_dip(self):
        rate = 0.0
        for i in range(1, len(self.pitch)):
            rate = max(rate, (self.pitch[i] - self.pitch[i - 1]) / (self.ticks[i] - self.ticks[i - 1]))
        return rate

    def contact_index(self, placed):
        return placed + 1 if self.skip_cap and not self.cap_last and placed >= 3 else placed

    def contact_tick(self, placed):
        return self.ticks[self.contact_index(placed)]

    def set_landing_pitch(self, sight):
        for i in range(self.contact_index(3), len(self.pitch)):
            self.pitch[i] = f32(sight)

    def _tangent(self, i):
        if i == 0 or i == len(self.pitch) - 1:
            return 0.0
        left = (self.pitch[i] - self.pitch[i - 1]) / (self.ticks[i] - self.ticks[i - 1])
        right = (self.pitch[i + 1] - self.pitch[i]) / (self.ticks[i + 1] - self.ticks[i])
        return 2 * left * right / (left + right) if left * right > 0 else 0.0

    def pitch_at(self, time):
        for i in range(1, len(self.ticks)):
            if time <= self.ticks[i]:
                span = self.ticks[i] - self.ticks[i - 1]
                t = max(0.0, (time - self.ticks[i - 1]) / span)
                step = self.pitch[i] - self.pitch[i - 1]
                sin_, sout = self._tangent(i - 1) * span, self._tangent(i) * span
                return f32(self.pitch[i - 1] + t * (sin_ + t * (3 * step - 2 * sin_ - sout + t * (sin_ + sout - 2 * step))))
        return self.pitch[-1]


class ClassicLook:
    def __init__(self, pitch, turn_ticks, dip, cap_last, dip_from, dip_until, fourth_tick):
        self.pitch, self.turn_ticks, self.dip, self.cap_last = f32(pitch), turn_ticks, f32(dip), cap_last
        self.dip_from, self.dip_until, self.fourth_tick = dip_from, dip_until, fourth_tick

    def gradual_dip(self):
        return self.dip_from < self.fourth_tick


class SpeedFinish:
    def __init__(self, aim, pos, velocity, on_ground, pitch, yaw, coast_ticks=0, coast_delay=0, late_coast=0,
                 brake_ticks=0, sign=0, sight_fraction=.5, preferred_dip=0.0, turning_inputs=None, reach=4.5):
        self.aim, self.sight_fraction, self.preferred_dip = aim, f32(sight_fraction), f32(preferred_dip)
        self.incoming_pitch, self.reach = f32(pitch), reach
        self.heading = rotation(0, yaw)
        ledge_y = aim.ledge[1]
        self.touchdown = 0 if on_ground else ticks_to_floor(pos[1], velocity[1], ledge_y + 2)
        n = self.touchdown + 4
        h = self.heading
        diagonal = rotation(0, f32(yaw + 180 - sign * 45))
        eye_h = f32(EYE_HEIGHT)
        self.eyes = [(pos[0], pos[1] + eye_h, pos[2])]
        half = f32(WIDTH) / 2
        self.bodies = [(pos[0] - .3, pos[1], pos[2] - .3, pos[0] + .3, pos[1] + 1.8, pos[2] + .3)]
        v = velocity
        for t in range(1, n):
            accel = 0.098 if t > self.touchdown else .0196
            inp = (-h[0], -h[1], -h[2])
            if t <= brake_ticks:
                inp = _normalize(add(inp, (h[2] * sign, 0, -h[0] * sign)))
            if t <= self.touchdown and (coast_delay < t <= coast_delay + coast_ticks or t > self.touchdown - late_coast):
                accel = 0
            if turning_inputs is not None and t <= len(turning_inputs) and accel != 0 and t <= self.touchdown:
                movement = turning_inputs[t - 1]
            else:
                movement = mul(inp, accel)
            if turning_inputs is not None and t >= len(turning_inputs):
                movement = mul(diagonal, 0.098 if t > self.touchdown else .0196)
            if self.touchdown >= t > self.touchdown - late_coast:
                movement = (0.0, 0.0, 0.0)
            step = add(v, movement)
            if t >= self.touchdown:
                step = (step[0], ledge_y + 2 - self.bodies[t - 1][1], step[2])
            self.eyes.append(add(self.eyes[t - 1], step))
            self.bodies.append(box_offset(self.bodies[t - 1], step))
            drag = 0.546 if t > self.touchdown else 0.91
            v = (step[0] * drag, (step[1] - 0.08) * 0.98, step[2] * drag)

    # -- landing metrics
    def has_landing_footing(self):
        if self.touchdown == 0:
            return True
        b = self.bodies[self.touchdown - 1]
        cap = self.aim.speed_face(3).destination()
        x = min(b[3], cap[0] + 1) - max(b[0], cap[0])
        z = min(b[5], cap[2] + 1) - max(b[2], cap[2])
        return x > .018 and z > .018

    def _ledge_center(self):
        return (self.aim.ledge[0] + .5, self.aim.ledge[1] + .5, self.aim.ledge[2] + .5)

    def landing_advance(self):
        return dot(sub(center(self.bodies[self.touchdown]), self._ledge_center()), self.aim.unit())

    def ticks_to_landing(self):
        return self.touchdown

    def side_exit_cost(self, sign, centered):
        row = self.aim.unit()
        side = (-row[2] * sign, 0.0, row[0] * sign)
        rel = sub(center(self.bodies[self.touchdown]), self._ledge_center())
        td = self.touchdown
        vel = 0 if td == 0 else .91 * dot(sub(self.eyes[td], self.eyes[td - 1]), side)
        ex = dot(rel, side) + 3 * vel
        if centered:
            return .12 * abs(ex) + 2 * max(0, abs(ex) - .25)
        return 3 * max(0, -.20 - ex) + 3 * max(0, ex - .62)

    def forward_speed_at_landing(self):
        if self.touchdown == 0:
            return 0.0
        return dot(sub(self.eyes[self.touchdown], self.eyes[self.touchdown - 1]), self.aim.unit()) * .91

    # -- the classic look (one sight through four contacts, then the dip)
    def classic_look(self, entry_ticks, exact, fourth_block):
        look = self._look(entry_ticks, False, False, exact, fourth_block)
        if entry_ticks == 0 or (look is not None and (not exact or look.dip_until == entry_ticks + 4)):
            return look
        other = self._look(entry_ticks, True, False, exact, fourth_block)
        if other is not None and (look is None or other.dip_until < look.dip_until):
            look = other
        if look is None:
            look = self._look(entry_ticks, False, True, exact, fourth_block)
        if look is None:
            look = self._look(entry_ticks, True, True, exact, fourth_block)
        return look

    def _look(self, entry_ticks, cap_last, allow_landing, exact, fourth_block):
        order = (0, 1, 2, 3, 4) if cap_last else (0, 1, 2, 4, 3)
        td, aim = self.touchdown, self.aim
        supported = td > 0 and (self._supports(self.bodies[td - 1], aim.speed_face(2).destination())
                                or (cap_last and self._supports(self.bodies[td - 1], aim.speed_face(3).destination())))
        limit = td + (1 if allow_landing and supported else 0)
        first_tick = 2 if entry_ticks == 0 else entry_ticks - 1
        earliest = 0 if entry_ticks == 0 else first_tick
        if limit - earliest < len(order):
            return None
        windows = [[None] * limit for _ in order]
        for index, o in enumerate(order):
            face = aim.speed_face(o)
            blk = block_box(face.destination())
            reachable = False
            for tick in range(earliest + index, limit - (len(order) - index) + 1):
                if tick == td and index != len(order) - 1:
                    continue
                body = box_expand(self.bodies[tick], .035, 0, .035) if entry_ticks > 0 else self.bodies[tick]
                if box_hits(body, blk):
                    continue
                fit = (self._window(face, self.eyes[tick], .045, .06) if entry_ticks > 0
                       else self._window(face, self.eyes[tick], .035, .02))
                windows[index][tick] = fit
                reachable = reachable or fit is not None
            if not reachable:
                return None
        for first in range(first_tick, earliest - 1, -1):
            for end in range(first + 4, limit):
                if fourth_block:
                    ext = Face(aim.speed_face(3).destination(), aim.outward)
                    if end + 1 > td or self._window(ext, self.eyes[end + 1], .035, .02) is None:
                        continue
                last = windows[4][end]
                if last is None:
                    continue
                for fourth in range(end - 1, first + 2, -1):
                    if windows[3][fourth] is None:
                        continue
                    best = self._fit_first_three(windows, first, fourth, end, cap_last, exact, entry_ticks == 0)
                    if best is not None:
                        return best
        return None

    @staticmethod
    def _entry_can_dip(low, high, fourth, last):
        return low <= fourth[1] and low <= last[1] and high + 12 >= last[0]

    def _fit_first_three(self, windows, first, fourth, end, cap_last, exact, allow_early_dip):
        pen, last = windows[3][fourth], windows[4][end]
        best = gradual = None
        best_margin = 0.0
        last_first = first if exact else fourth - 3
        for t in range(first, last_first + 1):
            w1 = windows[0][t]
            if w1 is None:
                continue
            for second in range(t + 1, fourth - 1):
                w2 = windows[1][second]
                if w2 is None:
                    continue
                for third in range(second + 1, fourth):
                    w3 = windows[2][third]
                    if w3 is None:
                        continue
                    base_low, base_high = max(w1[0], w2[0], w3[0]), min(w1[1], w2[1], w3[1])
                    if base_low >= base_high:
                        continue
                    low, high = max(base_low, pen[0]), min(base_high, pen[1])
                    if allow_early_dip and gradual is None and self._entry_can_dip(base_low, base_high, pen, last):
                        gradual = self._fit_gradual_dip(base_low, base_high, pen, last, t, third, fourth, end, cap_last)
                    if low > high or low > last[1]:
                        continue
                    dip = f32(min(12, max(0, min(f32(last[1] - low),
                                                 max(self.preferred_dip, f32(f32(last[0] - high) + f32(.8)))))))
                    low = max(low, f32(last[0] - dip))
                    high = min(high, f32(last[1] - dip))
                    if f32(high - low) <= best_margin:
                        continue
                    best_margin = f32(high - low)
                    best = ClassicLook(f32(low + f32(self.sight_fraction * f32(high - low))), t + 1, dip, cap_last,
                                       fourth + 1, end + 1, fourth + 1)
        return best if best is not None else gradual

    def _fit_gradual_dip(self, low, high, fourth, last, first_tick, third_tick, fourth_tick, end_tick, cap_last):
        t = (fourth_tick - third_tick) / (end_tick - third_tick)
        progress = t * t * (3 - 2 * t)
        min_dip = max(0, max(last[0] - high, max((fourth[0] - high) / progress, (last[0] - fourth[1]) / (1 - progress))))
        max_dip = min(12, min(last[1] - low, min((fourth[1] - low) / progress, (last[1] - fourth[0]) / (1 - progress))))
        if min_dip >= max_dip:
            return None
        margin = .2 * (max_dip - min_dip)
        dip = f32(max(min_dip + margin, min(max_dip - margin, float(self.preferred_dip))))
        lo = f32(max(low, max(fourth[0] - progress * dip, last[0] - dip)))
        hi = f32(min(high, min(fourth[1] - progress * dip, last[1] - dip)))
        if hi <= lo:
            return None
        return ClassicLook(f32(lo + f32(self.sight_fraction * f32(hi - lo))), first_tick + 1, dip, cap_last,
                           third_tick + 1, end_tick + 1, fourth_tick + 1)

    # -- costs
    def opener_cost(self, s):
        travel = sum(abs(s.pitch[i] - s.pitch[i - 1]) for i in range(1, len(s.pitch)))
        return (self.recovery_cost(s) + .65 * travel + .20 * abs(s.pitch[0] - self.incoming_pitch)
                + .15 * (s.turnout - s.ticks[0]))

    def recovery_cost(self, s):
        td = self.touchdown
        return (16 * max(0, s.turnout - td) + 1.1 * max(0, s.turnout - td + 1)
                + .48 * s.peak_dip() + .12 * abs(s.pitch[0] - self.incoming_pitch))

    def _sight_travel(self, s):
        return (s.pitch[-1] - s.pitch[0]) + .2 * abs(s.pitch[0] - self.incoming_pitch)

    def _supports(self, body, pos):
        return pos[1] == self.aim.ledge[1] + 1 and body[3] > pos[0] and body[0] < pos[0] + 1 and body[5] > pos[2] and body[2] < pos[2] + 1

    def _window(self, face, eye, inset, side):
        return window(self.aim, face, eye, self.heading, self.reach, inset, side)

    # -- the five-contact schedule
    def recovery(self, first, quick_rebound, five_recovery):
        td = self.touchdown
        if td < first + 3 or td > 12:
            return None
        best, best_cost = None, INF
        for cap_last in (False, True):
            order = (0, 1, 2, 3, 4) if cap_last else (0, 1, 2, 4, 3)
            end = td - 1
            if self._supports(self.bodies[end], self.aim.speed_face(3 if cap_last else 2).destination()):
                end += 1
            start = first - 1
            span = end - start + 1
            if span < len(order):
                continue
            ranges = [[None] * span for _ in order]
            for i, o in enumerate(order):
                face = self.aim.speed_face(o)
                blk = block_box(face.destination())
                for j in range(i, span - len(order) + i + 1):
                    tick = start + j
                    if not box_hits(box_expand(self.bodies[tick], .015, 0, .015), blk):
                        ranges[i][j] = self._window(face, self.eyes[tick], .07, .07)
            for mask in range(1, 1 << span, 2):
                if bin(mask).count("1") != len(order):
                    continue
                ticks, pitches, cost, index = [0] * 5, [0.0] * 5, 0.0, 0
                for j in range(span):
                    if not mask & (1 << j):
                        continue
                    w = ranges[index][j]
                    if w is None or w[0] >= w[1]:
                        break
                    margin = f32(min(f32(.8), f32(f32(w[1] - w[0]) * f32(.2))))
                    if index == 0:
                        pitches[index] = f32(f32(.5) * f32(w[0] + w[1]))
                    else:
                        pitches[index] = max(f32(w[0] + margin), min(f32(w[1] - margin), pitches[index - 1]))
                    ticks[index] = start + j + 1
                    if index > 0:
                        cost += abs(pitches[index] - pitches[index - 1]) / (ticks[index] - ticks[index - 1])
                    index += 1
                if index == len(order):
                    cost += .8 * (ticks[-1] - first)
                    if cost < best_cost:
                        lift = any(pitches[k] < pitches[k - 1] for k in range(1, 5))
                        if lift and not self._fit_supports(ranges, start, ticks, pitches, cap_last):
                            continue
                        best_cost, best = cost, Recovery(ticks, pitches, cap_last, lift, 1)
        if quick_rebound and five_recovery:
            if best is not None and best.skip_cap:
                best.turnout = best.contact_tick(3)
            return self._smooth_opener(first, best)
        if quick_rebound and (best is None or best.skip_cap):
            if best is not None:
                best.turnout = best.contact_tick(3)
            at_landing = INF if best is None else self.recovery_cost(best)
            for choice in range(1, 5):
                option = self._supports_only(first, choice % 4, True)
                if option is None:
                    continue
                c = self.recovery_cost(option)
                if c < at_landing:
                    best, at_landing = option, c
            return best
        if best is not None and best.skip_cap:
            turnout, best_travel = best.turnout, self._sight_travel(best)
            rise = 1
            while rise <= 3 and best_travel > .01:
                option = self.supports_only(first, rise)
                if option is not None and option.turnout <= turnout:
                    travel = self._sight_travel(option)
                    if travel + .25 < best_travel:
                        option.turnout = turnout
                        best, best_travel = option, travel
                rise += 1
        return best

    def _smooth_opener(self, first, current):
        best = INF if current is None else self.opener_cost(current)
        for rise in range(4):
            option = self._supports_only(first, rise, True)
            if option is None or option.turnout > self.touchdown:
                continue
            c = self.opener_cost(option)
            if c < best:
                current, best = option, c
        return current

    def _fit_supports(self, windows, start, ticks, pitch, cap_last):
        cap = 4 if cap_last else 3
        n = len(ticks)
        last = n - 2 if cap_last else n - 1
        low, high, progress = [0.0] * n, [0.0] * n, [0.0] * n
        min_drop, max_drop = 0.0, 180.0
        for i in range(n):
            if i == cap:
                continue
            w = windows[i][ticks[i] - start - 1]
            margin = f32(min(f32(.8), f32(f32(.2) * f32(w[1] - w[0]))))
            low[i], high[i] = f32(w[0] + margin), f32(w[1] - margin)
            t = (ticks[i] - ticks[0]) / (ticks[last] - ticks[0])
            progress[i] = t * t * (3 - 2 * t)
            for j in range(i):
                if j == cap:
                    continue
                span = progress[i] - progress[j]
                min_drop = max(min_drop, (low[i] - high[j]) / span)
                max_drop = min(max_drop, (high[i] - low[j]) / span)
        if min_drop <= max_drop:
            floor_, roof = -90.0, 90.0
            for i in range(n):
                if i == cap:
                    continue
                floor_ = max(floor_, low[i] - min_drop * progress[i])
                roof = min(roof, high[i] - min_drop * progress[i])
            start_p = max(floor_, min(roof, self.incoming_pitch))
            for i in range(n):
                t = min(1.0, (ticks[i] - ticks[0]) / (ticks[last] - ticks[0]))
                pitch[i] = f32(start_p + min_drop * t * t * (3 - 2 * t))
            return True
        ceiling, upper = [0.0] * n, INF
        for i in range(n - 1, -1, -1):
            if i == cap:
                continue
            w = windows[i][ticks[i] - start - 1]
            margin = f32(min(f32(.8), f32(f32(.2) * f32(w[1] - w[0]))))
            upper = min(upper, f32(w[1] - margin))
            if upper < f32(w[0] + margin):
                return False
            ceiling[i] = upper
        previous = -90.0
        for i in range(n):
            if i == cap:
                pitch[i] = previous
            else:
                w = windows[i][ticks[i] - start - 1]
                margin = f32(min(f32(.8), f32(f32(.2) * f32(w[1] - w[0]))))
                desired = self.incoming_pitch if i == 0 else previous
                previous = min(ceiling[i], max(desired, f32(w[0] + margin)))
                pitch[i] = previous
        return True

    def supports_only(self, first, rise):
        return self._supports_only(first, rise, False)

    def _supports_only(self, first, rise, quick):
        td, aim = self.touchdown, self.aim
        start = first - 1
        if td < start + 3 or td > 12:
            return None
        end = td - 1
        if self._supports(box_expand(self.bodies[end], -.08, 0, -.08), aim.recovery_face(2, rise).destination()):
            end += 1
        faces = [[None] * (end + 1) for _ in range(4)]
        for i in range(4):
            face = aim.recovery_face(i, rise)
            blk = block_box(face.destination())
            for tick in range(start + i, end - (3 - i) + 1):
                if not box_hits(box_expand(self.bodies[tick], .015, 0, .015), blk):
                    faces[i][tick] = self._window(face, self.eyes[tick], .07, .07)
        first_face = faces[0][start]
        if first_face is None:
            return None
        best, best_cost = None, INF
        for second in range(start + 1, end - 1):
            two = faces[1][second]
            if two is None:
                continue
            for third in range(second + 1, end):
                three = faces[2][third]
                if three is None:
                    continue
                low = max(first_face[0], two[0], three[0])
                high = min(first_face[1], two[1], three[1])
                if low >= high:
                    continue
                for last in range(third + 1, end + 1):
                    landing = faces[3][last]
                    if landing is None:
                        continue
                    lo = max(low, f32(landing[0] - self.preferred_dip))
                    hi = min(high, landing[1])
                    if lo >= hi:
                        continue
                    start_p = f32(lo + f32(self.sight_fraction * f32(hi - lo)))
                    if landing[0] < hi:
                        m = max(lo, landing[0])
                        start_p = f32(m + f32(self.sight_fraction * f32(hi - m)))
                    margin = f32(min(f32(.4), f32(f32(.15) * f32(landing[1] - landing[0]))))
                    end_p = max(start_p, min(f32(start_p + self.preferred_dip), f32(landing[0] + margin)))
                    if end_p < landing[0] or end_p > landing[1]:
                        continue
                    cost = end_p - start_p + .35 * (last - start) + (12 * max(0, last + 1 - td) if quick else 0)
                    if cost < best_cost:
                        best_cost = cost
                        best = Recovery([first, second + 1, third + 1, last + 1], [start_p, start_p, start_p, end_p], True, True, rise)
        return best


def _normalize(v):
    n = math.sqrt(dot(v, v))
    return (0.0, 0.0, 0.0) if n < 1e-4 else mul(v, 1 / n)

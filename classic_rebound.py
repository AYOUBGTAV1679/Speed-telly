"""Rebound launch choice, ported from ClassicRebound.java of Speed Telly (DanielAtias, GPL-3.0)."""
import math

CLASSIC_FRONT_EDGE = 3.5


def clamp(v, lo, hi):
    return min(hi, max(lo, v))


def needs_straight_input(projected_side):
    return projected_side < -.06


def center_angle(side):
    return clamp(math.degrees(math.atan2(side, 2.1)), -10, 10)


class Launch:
    def __init__(self, yaw, diagonal, first_air_diagonal, third_air_back, second_air_side):
        self.yaw, self.diagonal, self.first_air_diagonal = yaw, diagonal, first_air_diagonal
        self.third_air_back, self.second_air_side = third_air_back, second_air_side


def choose(along, side, along_speed, side_speed, max_yaw, tail, side_target, lead, preferred_yaw, inset, centered):
    best_cost, best = math.inf, Launch(0, False, False, False, False)
    angle_weight = .001 if centered else .004 + .037 * clamp((side - .23) / .18, 0, 1)
    for keys in range(16):
        diagonal, air_diagonal, third_back, second_side = bool(keys & 1), bool(keys & 2), bool(keys & 4), bool(keys & 8)
        yaw = max_yaw
        while yaw >= min(-34, max_yaw - 6):
            cost = _score(along, side, along_speed, side_speed, yaw, tail, diagonal, air_diagonal, third_back,
                          second_side, side_target, lead, inset, centered)
            cost += angle_weight * abs(yaw - preferred_yaw)
            if cost < best_cost:
                best_cost, best = cost, Launch(yaw, diagonal, air_diagonal, third_back, second_side)
            yaw -= 1.5
    return best


def _round(v):   # Math.round on a double, ties up
    return math.floor(v + .5)


def _score(z, x, vz, vx, yaw, tail, diagonal, air_diagonal, third_back, second_side, side_target, lead, inset, centered):
    finite = math.isfinite(inset)
    take_side = x + 4 * vx
    view = math.radians(yaw)
    keys = math.radians(yaw + (45 if diagonal else 0))
    vz += .2 * math.cos(view) + .1274 * math.cos(keys)
    vx += .2 * math.sin(view) + .1274 * math.sin(keys)
    z += vz
    x += vx
    vz *= .546
    vx *= .546
    oblique = center_angle(take_side) if centered else clamp(math.degrees(math.atan2(.425 + take_side, 1.8)) - 1.5, 1, 34)
    oblique = max(oblique, yaw + tail + 2)
    back = -180 + oblique
    ray_penalty = cap_penalty = 0.0
    sprint = True
    for tick in range(1, 9):
        fraction = 0 if tick == 1 else .29 if tick == 2 else .70 if tick == 3 else 1
        heading = yaw + tail + fraction * (back - yaw - tail)
        sector = int(_round(abs(heading) / 45))
        if tick == 1 and air_diagonal:
            sector = max(sector, 1)
        if tick == 2 and second_side:
            sector = 2
        if tick == 3 and third_back:
            sector = 4
        if tick >= 4:
            sector = 4 if (centered or (finite and needs_straight_input(take_side))) else 3
        if tick == 8:
            heading += lead
            sector = 4
        if sector >= 2:
            sprint = False
        movement = math.radians(heading + sector * 45)
        accel = .02548 if sprint else .0196
        vz += accel * math.cos(movement)
        vx += accel * math.sin(movement)
        z += vz
        x += vx
        vz *= .91
        vx *= .91
        if tick == 3:
            ray_side = x - (z - .5) * math.tan(math.radians(oblique))
            ray_penalty = 7 * max(0, abs(ray_side) - .40)
        if tick == 6:
            clearance = max(z - 2.5, abs(x) - .5)
            cap_penalty = 12 * max(0, .355 - clearance)
    forward_cost = 2 * abs(z + 4 * (vz - .25) - 3.60)
    if finite and (centered or take_side >= .14 or inset < -.36):
        shortfall = CLASSIC_FRONT_EDGE - inset - z
        forward_cost = 20 * max(0, shortfall - .012) + 20 * max(0, -shortfall - .032) + 2 * abs(shortfall)
    lateral = x + 1.4 * vx - side_target
    if finite and inset < -.30 and not centered:
        forward_cost += min(1, (-inset - .30) * 5) * 6 * abs(lateral)
    return (forward_cost + 12 * max(0, .26 - vz) + (7 if centered else 2.3) * abs(lateral) + ray_penalty + cap_penalty
            + 6 * max(0, 3.45 - z) + 5 * max(0, z - 3.76 - (max(0, -.30 - inset) if finite else 0))
            + 3 * max(0, abs(x) - .58) + .0015 * (yaw + 24))

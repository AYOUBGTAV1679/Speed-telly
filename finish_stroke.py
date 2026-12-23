"""Timed camera path, ported from FinishStroke.java of Speed Telly (DanielAtias, GPL-3.0).
Floats are rounded to 32 bit where Java stores or computes in float."""
import math
import struct


def f32(x):
    return struct.unpack("f", struct.pack("f", x))[0]


class FinishStroke:
    def __init__(self, yaw, pitch, easing, bend):
        self.time = [0.0] * 5
        self.yaw, self.pitch = [0.0] * 5, [0.0] * 5
        self.yaw[0], self.pitch[0] = f32(yaw), f32(pitch)
        self.easing, self.bend = easing, bend
        self.count, self.incoming_pitch = 1, 0.0
        self.lower_lift = self.smooth_pitch = False

    def return_from_roof(self):
        self.smooth_pitch = self.count == 2 and abs(f32(self.pitch[1] - self.pitch[0])) >= 20

    def continue_lift(self, rate):
        self.lower_lift, self.incoming_pitch = True, rate

    def pitch_rate(self, tick):
        u = tick / self.time[1]
        return 0.0 if u <= 0 or u >= 1 else f32(self.pitch[1] - self.pitch[0]) * 6 * u * (1 - u) / self.time[1]

    def approach_roof(self, tick, end_yaw, end_pitch):
        end_yaw, end_pitch = f32(end_yaw), f32(end_pitch)
        if self.count != 1 or tick < 2 or self.pitch[0] <= end_pitch or end_pitch >= 0:
            return
        prior = f32(min(-.5, end_pitch * (.20 if self.lower_lift and self.incoming_pitch == 0 else .47)))
        if not self.lower_lift and f32(self.pitch[0] - prior) >= 10 * (tick - 1):
            self.smooth_pitch = True
            prior = f32(min(-.5, end_pitch * .30))
        prior = max(end_pitch, min(prior, self.pitch[0]))
        u = f32(f32(self.pitch[0] - prior) / f32(self.pitch[0] - end_pitch))
        delta = f32(end_yaw - self.yaw[0])
        delta = f32(delta - f32(f32(360.0) * f32(math.floor((delta + 180) / 360))))
        self.add(tick - 1, f32(self.yaw[0] + u * delta), prior)

    def add(self, tick, end_yaw, end_pitch):
        if tick <= self.time[self.count - 1] or self.count == len(self.time):
            raise ValueError("Invalid finish contact")
        end_yaw = f32(end_yaw)
        self.time[self.count] = float(tick)
        delta = f32(end_yaw - self.yaw[self.count - 1])
        self.yaw[self.count] = f32(end_yaw - 360 * math.floor((delta + 180) / 360))
        self.pitch[self.count] = f32(end_pitch)
        self.count += 1

    def _slope(self, value, i):
        if i == 0 and value is self.pitch and self.incoming_pitch < 0:
            secant = f32(self.pitch[1] - self.pitch[0]) / self.time[1]
            return max(self.incoming_pitch, 2 * secant) if secant < 0 else 0.0
        if i == 0 or i == self.count - 1:
            return 0.0
        left = f32(value[i] - value[i - 1]) / (self.time[i] - self.time[i - 1])
        right = f32(value[i + 1] - value[i]) / (self.time[i + 1] - self.time[i])
        return 0.0 if left * right <= 0 else 2 * left * right / (left + right)

    def _ramped_pitch(self, u):
        rise, fall = .16, .30
        out = self._slope(self.pitch, 1) * self.time[1]
        cruise = (f32(self.pitch[1] - self.pitch[0]) - .5 * fall * out) / (1 - .5 * (rise + fall))
        if u < rise:
            t = u / rise
            return f32(self.pitch[0] + cruise * rise * t * t * t * (1 - .5 * t))
        if u > 1 - fall:
            t = (1 - u) / fall
            return f32(self.pitch[1] - fall * (out * t + (cruise - out) * t * t * t * (1 - .5 * t)))
        return f32(self.pitch[0] + cruise * (u - .5 * rise))

    def _sample(self, value, i, u):
        if self.lower_lift and self.incoming_pitch == 0 and i == 0 and value is self.pitch:
            return self._ramped_pitch(u)
        h = self.time[i + 1] - self.time[i]
        s = u * u * (3 - 2 * u)
        off = u * (1 - u) * h * ((1 - u) * self._slope(value, i) - u * self._slope(value, i + 1))
        return f32(value[i] + f32(value[i + 1] - value[i]) * s + off)

    @staticmethod
    def _ease_edge(u, width):
        if u >= width:
            return u
        left = 1 - u / width
        return u * (1 - left * left * left)

    def render(self, tick):
        """(yaw, pitch) the camera shows at this tick, or None before any contact is planned."""
        if self.count == 1:
            return None
        i = 0
        while i + 2 < self.count and self.time[i + 1] < tick:
            i += 1
        duration = self.time[i + 1] - self.time[i]
        u = max(0.0, min(1.0, (tick - self.time[i]) / duration))
        linear = u
        width = min(.38, 1.25 / duration)
        if i == 0 and not self.lower_lift and u < width:
            u = self._ease_edge(u, width)
        if i == self.count - 2 and u > 1 - width:
            u = 1 - self._ease_edge(1 - u, width)
        envelope = 16 * u * u * (1 - u) * (1 - u)
        t = u + (self.easing - .55) * (.12 if self.lower_lift else .27) * envelope
        arc = 0.0
        if i == 0:
            travel = t * t * (3 - 2 * t)
            scale = min(1, abs(f32(self.pitch[1] - self.pitch[0])) / 28.0)
            arc = 4 * travel * (1 - travel) * self.bend * scale
        if self.smooth_pitch and i == 0:
            window = 16 * linear * linear * (1 - linear) * (1 - linear)
            vertical = self._ramped_pitch(linear + (self.easing - .55) * .12 * window)
        else:
            vertical = self._sample(self.pitch, i, t)
        return (f32(self._sample(self.yaw, i, t) + arc), vertical)

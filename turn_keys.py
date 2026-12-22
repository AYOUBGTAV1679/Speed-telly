"""Which movement keys to hold while the camera turns; port of TurnKeys.java
of Speed Telly (DanielAtias, GPL-3.0). Time is in camera samples (400 per tick)."""
import random


class TurnKeys:
    def __init__(self):
        self.sector = self.direction = 0
        self.due = 0

    def begin(self, now, to_placement, angle):
        self.sector = max(0, min(4, int(angle / 45 + .5)))
        self.direction = 1 if to_placement else -1
        self._schedule(now)

    def _schedule(self, now):
        self.due = now + random.randrange(400, 801)

    def update(self, now, angle):
        while self.direction and 0 <= self.sector + self.direction <= 4:
            beyond = (angle - 45 * (self.sector + self.direction * .5)) * self.direction
            if beyond < -3 or (now < self.due and beyond < 3):
                break
            self.sector += self.direction
            self._schedule(now)

    def forward(self):
        return self.sector <= 1

    def back(self):
        return self.sector >= 3

    def side(self):
        return 0 < self.sector < 4

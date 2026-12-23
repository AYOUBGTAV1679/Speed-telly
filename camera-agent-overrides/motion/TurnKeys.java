package dev.ayoub.replay.motion;

import dev.ayoub.replay.motion.AimRandom;

/** Overlap adjacent directions as the camera crosses each 45-degree input sector. */
public final class TurnKeys {
    private int sector;
    private int direction;
    private long due;
    private int timingOffset;
    public void setTimingOffset(int samples) { timingOffset = samples; }

    public void begin(long now, boolean toPlacement, double currentAngle) {
        sector = Math.max(0, Math.min(4, (int) Math.round(currentAngle / 45)));
        direction = toPlacement ? 1 : -1;
        schedule(now);
    }

    private void schedule(long now) {
        due = now + timingOffset + AimRandom.current().nextInt(400, 801);
    }

    public void update(long now, double angle) {
        while (direction != 0 && sector + direction >= 0 && sector + direction <= 4) {
            double boundary = 45 * (sector + direction * 0.5);
            double beyond = (angle - boundary) * direction;
            // A fast sweep can exhaust a direction's useful angular window before its timer.
            if (beyond < -3 || (now < due && beyond < 3)) break;
            sector += direction;
            schedule(now);
        }
    }

    public boolean forward() { return sector <= 1; }
    public boolean back() { return sector >= 3; }
    public boolean right() { return sector > 0 && sector < 4; }
}

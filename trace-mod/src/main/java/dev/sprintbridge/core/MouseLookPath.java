package dev.sprintbridge.core;

/**
 * Adapts physical mouse movement to the same sampled angular path used by
 * Speed Telly's automated camera strokes. The result is returned as virtual
 * MouseHelper deltas so vanilla still applies sensitivity, pitch limits,
 * smooth-camera handling, and its normal camera update order.
 */
public final class MouseLookPath {
    private final TurnPath path = new TurnPath();
    private long sample;
    private long lastNanos;
    private boolean initialized;
    private float targetYaw;
    private float targetPitch;
    private double remainderX;
    private double remainderY;

    public int[] transform(float currentYaw, float currentPitch,
                           int rawDeltaX, int rawDeltaY,
                           float mouseSensitivity, boolean invertMouse,
                           long nowNanos) {
        if (!initialized) {
            initialized = true;
            sample = 0;
            lastNanos = nowNanos;
            targetYaw = currentYaw;
            targetPitch = currentPitch;
        }

        long elapsedNanos = Math.max(1L, nowNanos - lastNanos);
        long elapsedSamples = Math.max(1L, Math.min(4000L, elapsedNanos / 125000L));
        sample += elapsedSamples;
        lastNanos = nowNanos;

        float sensitivity = mouseSensitivity * 0.6F + 0.2F;
        float sensitivityScale = sensitivity * sensitivity * sensitivity * 8.0F;
        double degreesPerMouseUnit = sensitivityScale * 0.15;

        if (rawDeltaX != 0 || rawDeltaY != 0) {
            targetYaw += (float)(rawDeltaX * degreesPerMouseUnit);
            double pitchDelta = -rawDeltaY * degreesPerMouseUnit * (invertMouse ? -1.0 : 1.0);
            targetPitch = clamp((float)(targetPitch + pitchDelta), -90.0F, 90.0F);

            int duration = (int)Math.max(1L, Math.min(4000L, elapsedSamples * 2L));
            long start = sample - elapsedSamples;
            double incomingYawSpeed = Math.abs(rawDeltaX * degreesPerMouseUnit)
                    / Math.max(1L, elapsedSamples);
            path.begin(start, duration, currentYaw, currentPitch,
                    targetYaw, targetPitch, incomingYawSpeed, 0.65, 0.0);
            path.useEvenSpeed(0.20);
        }

        float nextYaw = currentYaw;
        float nextPitch = currentPitch;
        if (path.active()) {
            nextYaw = path.yawAt(sample);
            nextPitch = clamp(path.pitchAt(sample), -90.0F, 90.0F);
            if (path.finished(sample)) {
                path.clear();
                targetYaw = nextYaw;
                targetPitch = nextPitch;
            }
        } else if (rawDeltaX == 0 && rawDeltaY == 0) {
            targetYaw = currentYaw;
            targetPitch = currentPitch;
        }

        double scale = Math.max(1.0e-6, degreesPerMouseUnit);
        double requestedX = (nextYaw - currentYaw) / scale + remainderX;
        int outputX = (int)Math.round(requestedX);
        remainderX = requestedX - outputX;

        double verticalSign = invertMouse ? -1.0 : 1.0;
        double requestedY = (currentPitch - nextPitch) / (scale * verticalSign) + remainderY;
        int outputY = (int)Math.round(requestedY);
        remainderY = requestedY - outputY;

        return new int[] { outputX, outputY };
    }

    public void reset() {
        path.clear();
        sample = 0;
        lastNanos = 0;
        initialized = false;
        targetYaw = 0;
        targetPitch = 0;
        remainderX = 0;
        remainderY = 0;
    }

    private static float clamp(float value, float minimum, float maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }
}

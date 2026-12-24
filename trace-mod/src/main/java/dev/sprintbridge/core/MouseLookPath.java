package dev.sprintbridge.core;

/**
 * Shapes manual mouse deltas with the same sampled TurnPath curve used by
 * Speed Telly's automated camera strokes. Vanilla still applies the returned
 * deltas through its normal MouseHelper/player camera pipeline.
 */
public final class MouseLookPath {
    private final TurnPath path = new TurnPath();
    private long sample;
    private boolean initialized;
    private float targetYaw;
    private float targetPitch;
    private double remainderX;
    private double remainderY;

    public int[] transform(float currentYaw, float currentPitch,
                           int rawDeltaX, int rawDeltaY,
                           float mouseSensitivity, boolean invertMouse) {
        if (!initialized) {
            initialized = true;
            targetYaw = currentYaw;
            targetPitch = currentPitch;
            sample = 0;
        }

        sample++;
        float sensitivity = mouseSensitivity * 0.6F + 0.2F;
        float sensitivityScale = sensitivity * sensitivity * sensitivity * 8.0F;
        double degreesPerMouseUnit = sensitivityScale * 0.15;

        if (rawDeltaX != 0 || rawDeltaY != 0) {
            targetYaw += (float)(rawDeltaX * degreesPerMouseUnit);
            double pitchDelta = -rawDeltaY * degreesPerMouseUnit * (invertMouse ? -1.0 : 1.0);
            targetPitch = clamp((float)(targetPitch + pitchDelta), -90.0F, 90.0F);

            // A three-input-sample stroke eases each new mouse impulse while
            // allowing the path to finish naturally when the mouse stops.
            path.begin(sample - 1, 3, currentYaw, currentPitch,
                    targetYaw, targetPitch, 0.0, 0.65, 0.0);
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

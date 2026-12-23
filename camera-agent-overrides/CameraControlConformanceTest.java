import dev.ayoub.replay.ReplayAgent;
import java.lang.reflect.Method;

/**
 * JVM-level conformance test for the camera output equation copied from
 * Speed Telly 1.7.13 Forge 1.8.9 SprintBridge.applyLook().
 * No Minecraft or Forge runtime is required; the mock reproduces Entity#setAngles.
 */
public final class CameraControlConformanceTest {
    public static final class MockMinecraft {
        public final MockPlayer thePlayer = new MockPlayer();
    }

    public static final class MockPlayer {
        public float rotationYaw = 32.0f;
        public float rotationPitch = 18.0f;
        public float rotationYawHead = 20.0f;
        public float prevRotationYawHead = 15.0f;

        // Minecraft 1.8.9 Entity#setAngles behavior for a supplied mouse delta.
        public void setAngles(float yawDelta, float pitchDelta) {
            rotationYaw += yawDelta * 0.15f;
            rotationPitch -= pitchDelta * 0.15f;
            rotationPitch = Math.max(-90.0f, Math.min(90.0f, rotationPitch));
        }
    }

    public static void main(String[] args) throws Exception {
        Method apply = ReplayAgent.class.getDeclaredMethod(
                "applyLook", Object.class, Float.TYPE, Float.TYPE);
        apply.setAccessible(true);

        MockMinecraft mc = new MockMinecraft();
        apply.invoke(null, mc, 92.0f, -27.0f);
        assertNear("yaw", mc.thePlayer.rotationYaw, 92.0f, 0.001f);
        assertNear("pitch", mc.thePlayer.rotationPitch, -27.0f, 0.001f);
        assertNear("head yaw", mc.thePlayer.rotationYawHead, 92.0f, 0.001f);
        assertNear("previous head yaw", mc.thePlayer.prevRotationYawHead, 87.0f, 0.001f);

        // Confirm that a second command uses the live pose, not a stale baseline.
        apply.invoke(null, mc, 101.0f, 12.0f);
        assertNear("second yaw", mc.thePlayer.rotationYaw, 101.0f, 0.001f);
        assertNear("second pitch", mc.thePlayer.rotationPitch, 12.0f, 0.001f);
        assertNear("second head yaw", mc.thePlayer.rotationYawHead, 101.0f, 0.001f);

        System.out.println("CameraControlConformanceTest: PASS");
    }

    private static void assertNear(String label, float actual, float expected, float tolerance) {
        if (Float.isNaN(actual) || Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }
}

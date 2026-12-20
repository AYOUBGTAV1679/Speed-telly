package dev.sprintbridge.client;

import java.util.HashMap;
import java.util.Map;
import java.util.Iterator;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import org.lwjgl.LWJGLUtil;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

/** Delivers changes in the six movement bindings, relinquishing them when the bridge ends. */
final class MovementKeys {
    private static final Map<Integer, Boolean> owned = new HashMap<>();
    private static final Map<Integer, Boolean> requested = new HashMap<>();
    private static final Map<Integer, Boolean> levels = new HashMap<>();
    private static final KeyBinding[] bindings = new KeyBinding[6];
    private static final boolean WINDOWS = LWJGLUtil.getPlatform() == LWJGLUtil.PLATFORM_WINDOWS;

    static boolean hardwareDown(int code) {
        if (code == 0) return false;
        if (WINDOWS && code > 0) return WindowKeys.hardwareDown(code);
        return code < 0 ? Mouse.isCreated() && code + 100 >= 0 && code + 100 < Mouse.getButtonCount() && Mouse.isButtonDown(code + 100)
                : Keyboard.isCreated() && code < Keyboard.KEYBOARD_SIZE && Keyboard.isKeyDown(code);
    }

    private static void emit(int code, boolean pressed) {
        if (WINDOWS && code > 0) {
            WindowKeys.send(code, pressed);
        } else {
            KeyBinding.setKeyBindState(code, pressed);
            if (pressed) KeyBinding.onTick(code);
        }
    }

    // A roof placed during runTick can unlock the jump after LWJGL's
    // keyboard queue has already drained. Deliver the normal down event
    // and make its level visible to the imminent movement sample too.
    static void landingTap(Minecraft mc) {
        update(mc);
        int code=mc.gameSettings.keyBindJump.getKeyCode();
        if (Boolean.TRUE.equals(owned.get(code)) && !mc.gameSettings.keyBindJump.isKeyDown())
            KeyBinding.setKeyBindState(code,true);
    }

    // A key-up can arrive after tick START but before the player moves.
    // Relinquish only a synthetic down that we still own.
    static void releaseFinishTap(Minecraft mc) {
        int code=mc.gameSettings.keyBindJump.getKeyCode();
        if (!Boolean.TRUE.equals(owned.get(code))) return;
        owned.remove(code);
        boolean manual=hardwareDown(code);
        if (!manual) emit(code,false);
        KeyBinding.setKeyBindState(code,manual);
    }

    static void update(Minecraft mc) {
        boolean controlling = SprintBridge.controlsMovement() && Display.isCreated()
                && mc.inGameHasFocus && mc.currentScreen == null && Display.isActive();
        if (owned.isEmpty() && !controlling) return;
        requested.clear();
        levels.clear();
        if (controlling) {
            GameSettings g = mc.gameSettings;
            bindings[0] = g.keyBindForward;
            bindings[1] = g.keyBindBack;
            bindings[2] = g.keyBindLeft;
            bindings[3] = g.keyBindRight;
            bindings[4] = g.keyBindJump;
            bindings[5] = g.keyBindSprint;
            for (KeyBinding k : bindings) {
                int code = k.getKeyCode();
                if (code != 0) {
                    boolean physical = levels.computeIfAbsent(code, MovementKeys::hardwareDown);
                    boolean desired = SprintBridge.desiredMovementKey(k, physical);
                    requested.put(code, desired || Boolean.TRUE.equals(requested.get(code)));
                }
            }
        }
        Iterator<Map.Entry<Integer, Boolean>> it = owned.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Boolean> last = it.next();
            int code = last.getKey();
            boolean physical = levels.computeIfAbsent(code, MovementKeys::hardwareDown);
            Boolean want = requested.get(code);
            if (want == null || want == physical) {
                if (last.getValue() != physical && (!physical || mc.currentScreen == null && mc.inGameHasFocus && Display.isActive())) {
                    emit(code, physical);
                }
                it.remove();
            }
        }
        for (Map.Entry<Integer, Boolean> want : requested.entrySet()) {
            int code = want.getKey();
            boolean desired = want.getValue();
            // A real key transition can change LWJGL while we temporarily own a binding.
            boolean changedInWindow = WINDOWS && code > 0 && code < Keyboard.KEYBOARD_SIZE
                    && Keyboard.isCreated() && Keyboard.isKeyDown(code) != desired;
            if (desired != levels.get(code) && (!want.getValue().equals(owned.get(code)) || changedInWindow)) {
                emit(code, desired);
                owned.put(code, desired);
            }
        }
    }
    private MovementKeys() {}
}

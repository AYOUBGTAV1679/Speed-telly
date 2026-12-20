package dev.sprintbridge.client;

import com.sun.jna.platform.win32.User32;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.lwjgl.opengl.Display;
import org.lwjgl.input.Keyboard;

/** Keyboard messages for the Minecraft window. No global desktop input. */
final class WindowKeys {
    private static final Object impl;
    private static final Method hwnd, sendMessage;
    static {
        try {
            Field f = Display.class.getDeclaredField("display_impl"); f.setAccessible(true);
            impl = f.get(null);
            hwnd = impl.getClass().getDeclaredMethod("getHwnd");
            sendMessage = impl.getClass().getDeclaredMethod("sendMessage", long.class, long.class, long.class, long.class);
            hwnd.setAccessible(true); sendMessage.setAccessible(true);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Could not access the LWJGL2 game window", ex);
        }
    }

    private static final int[] virtualKeys = readGameKeyMap();

    // Invert the same table LWJGL uses to interpret WM_KEYDOWN. PC scan codes
    // alone alias Numpad 7 with Home and depend on the active keyboard layout.
    private static int[] readGameKeyMap() {
        int[] keys = new int[Keyboard.KEYBOARD_SIZE];
        try {
            Class<?> table = Class.forName("org.lwjgl.opengl.WindowsKeycodes");
            Method decode = table.getDeclaredMethod("mapVirtualKeyToLWJGLCode", int.class);
            decode.setAccessible(true);
            for (int vk = 1; vk <= 255; vk++) {
                if (vk >= 0x10 && vk <= 0x12) continue; // Use the side-specific modifier codes.
                int code = (Integer) decode.invoke(null, vk);
                if (code > 0 && code < keys.length && keys[code] == 0) keys[code] = vk;
            }
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Could not read LWJGL's Windows keyboard mapping", ex);
        }
        return keys;
    }

    private static int virtualKey(int code) {
        return code > 0 && code < virtualKeys.length ? virtualKeys[code] : 0;
    }

    static boolean hardwareDown(int code) {
        int key = virtualKey(code);
        return key != 0 && User32.INSTANCE.GetAsyncKeyState(key) < 0;
    }
    static void send(int code, boolean down) {
        if (!Display.isCreated()) return;
        int key = virtualKey(code);
        if (key == 0) return;
        int vk = key;
        if (key == 0xa0 || key == 0xa1) vk = 0x10;
        if (key == 0xa2 || key == 0xa3) vk = 0x11;
        if (key == 0xa4 || key == 0xa5) vk = 0x12;
        long flags = 1L | ((long)(code & 0x7f) << 16) | (code >= 0x80 ? 1L << 24 : 0) | (down ? 0 : 3L << 30);
        try {
            long window = (Long) hwnd.invoke(impl);
            if (window != 0) sendMessage.invoke(null, window, down ? 0x100L : 0x101L, (long) vk, flags);
            Keyboard.poll();
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Could not deliver key transition to the Minecraft window",ex);
        }
    }
    private WindowKeys() {}
}

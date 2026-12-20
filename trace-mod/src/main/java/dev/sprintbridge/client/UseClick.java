package dev.sprintbridge.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import com.sun.jna.platform.win32.User32;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import org.lwjgl.LWJGLUtil;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

final class UseClick {
    private static String blocker;
    private static boolean pressed;
    private static long releaseAt;
    private static boolean bindingPulse;
    private static int pulseCode;
    static String lastBlocker() { return blocker; }

    static boolean press(Minecraft mc) {
        release(mc);
        KeyBinding key=mc.gameSettings.keyBindUseItem;
        int code=key.getKeyCode();
        if (!mc.inGameHasFocus || mc.currentScreen!=null || code==0 || pressed || key.isKeyDown()) {
            blocker="Use binding unavailable or held";
            return false;
        }
        if (code>=0) {
            KeyBinding.onTick(code);
            TraceLog.mark("use");
            return true;
        }
        int button=code+100;
        if (button<0 || button>=Mouse.getButtonCount() || Mouse.isButtonDown(button)) {
            blocker="Mouse binding unavailable or physically held";
            return false;
        }
        boolean windows=LWJGLUtil.getPlatform()==LWJGLUtil.PLATFORM_WINDOWS && button==1;
        if (windows && WindowButton.physicallyDown()) { blocker="Physical right mouse button held"; return false; }
        // Fabric starts the 12 ms pulse before the window delivers the button event.
        releaseAt=System.nanoTime()+12000000L;
        bindingPulse=!(windows && WindowButton.send(true));
        if (bindingPulse) {
            KeyBinding.setKeyBindState(code,true);
            KeyBinding.onTick(code);
        }
        pulseCode=code;
        pressed=true;
        TraceLog.mark("use");
        return true;
    }

    static void release(Minecraft mc) {
        if (!pressed) return;
        if (bindingPulse) {
            KeyBinding.setKeyBindState(pulseCode,Mouse.isButtonDown(pulseCode+100));
        } else {
            if (WindowButton.physicallyDown()) return;
            WindowButton.send(false);
            // LWJGL has accepted the release but runTick may not have drained
            // it yet. Clear only our owned level so adjacent tick presses work.
            KeyBinding.setKeyBindState(pulseCode,false);
        }
        pressed=false;
    }

    static void update(Minecraft mc) {
        if (pressed && (System.nanoTime()>=releaseAt || !mc.inGameHasFocus || mc.currentScreen!=null)) release(mc);
    }

    private static final class WindowButton {
        private static final Object display;
        private static final Method hwnd, message;
        static {
            Object d=null;
            Method h=null,m=null;
            try {
                Field impl=Display.class.getDeclaredField("display_impl");
                impl.setAccessible(true);
                d=impl.get(null);
                h=d.getClass().getDeclaredMethod("getHwnd");
                m=d.getClass().getDeclaredMethod("sendMessage",long.class,long.class,long.class,long.class);
                h.setAccessible(true);
                m.setAccessible(true);
            } catch (ReflectiveOperationException | SecurityException ex) { h=null; m=null; }
            display=d; hwnd=h; message=m;
        }
        static boolean physicallyDown() { return User32.INSTANCE.GetAsyncKeyState(2)<0; }
        static boolean send(boolean down) {
            if (hwnd==null || message==null || !Display.isCreated()) return false;
            try {
                long handle=(Long)hwnd.invoke(display);
                if (handle==0) return false;
                long pos=((long)(Display.getHeight()-1-Mouse.getY())&65535L)<<16 | (Mouse.getX()&65535L);
                message.invoke(null,handle,down?0x204L:0x205L,down?2L:0L,pos);
                Mouse.poll();
                return true;
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Could not deliver local Use input",ex); }
        }
    }
    private UseClick() {}
}

package dev.ayoub.stbcamera;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.lang.instrument.Instrumentation;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
/**
 * Reflection-only Minecraft 1.8.9 adapter. Uses the in-game Entity.setAngles
 * application path used by Speed Telly's camera routine, not Windows SendInput.
 */
public final class GameCamera {
    private static final AtomicBoolean RUNNING = new AtomicBoolean(false), PENDING = new AtomicBoolean(false);
    private static volatile boolean enabled, targetValid;
    private static volatile double targetYaw, targetPitch, fromYaw, fromPitch;
    private static volatile long turnStart, turnDuration, sequence;
    private static volatile Snapshot latest;
    private static volatile String error = "waiting for Minecraft";
    private static volatile Class<?> mcType;
    private static volatile Instrumentation instrumentation;
    private static volatile boolean mouseHookInstalled;
    private static volatile boolean coreAttached;
    private static volatile String coreState = "WAITING_FOR_WORLD";
    private static volatile long coreRetryAt;
    private static volatile ClassLoader embeddedLoader;
    private static final AtomicBoolean CORE_PANIC_REQUESTED = new AtomicBoolean(false);
    private GameCamera() { }

    static void start(Instrumentation inst) {
        instrumentation = inst;
        if (!RUNNING.compareAndSet(false, true)) return;
        Thread pump = new Thread(new Runnable() {
            @Override public void run() {
                while (RUNNING.get()) {
                    if (PENDING.compareAndSet(false, true)) {
                        try {
                            final Object mc = minecraft();
                            if (mc == null) PENDING.set(false);
                            else {
                                try { installMouseHook(mc); } catch (Throwable hookError) { error = "mouse hook pending: " + hookError.getMessage(); }
                                Runnable task = new Runnable() {
                                    @Override public void run() {
                                        try { update(mc); }
                                        catch (Throwable ex) { error = ex.getClass().getSimpleName() + ": " + ex.getMessage(); }
                                        finally { PENDING.set(false); }
                                    }
                                };
                                if (!schedule(mc, task)) PENDING.set(false);
                            }
                        } catch (Throwable ex) { error = ex.getClass().getSimpleName() + ": " + ex.getMessage(); PENDING.set(false); }
                    }
                    try { Thread.sleep(8L); } catch (InterruptedException ex) { return; }
                }
            }
        }, "STB-Camera-Pump");
        pump.setDaemon(true); pump.start();
    }
    static synchronized void enable() {
        Snapshot s = latest;
        if (s != null && s.ready) { targetYaw = s.yaw; targetPitch = s.pitch; targetValid = true; }
        enabled = true;
    }
    static synchronized void disable() { enabled = false; targetValid = false; turnDuration = 0L; }
    static synchronized void reset() { targetValid = false; turnDuration = 0L; }
    static synchronized void rotate(double yaw, double pitch) {
        Snapshot s = latest;
        if (!targetValid && s != null && s.ready) { targetYaw = s.yaw; targetPitch = s.pitch; targetValid = true; }
        if (!targetValid) throw new IllegalStateException("player not ready; enter a world first");
        targetYaw += yaw; targetPitch = clamp(targetPitch + pitch, -90.0, 90.0);
        turnDuration = 0L; enabled = true;
    }
    static synchronized void look(double yaw, double pitch) {
        targetYaw = wrap(yaw); targetPitch = clamp(pitch, -90.0, 90.0);
        targetValid = true; turnDuration = 0L; enabled = true;
    }
    static synchronized void turn(double yaw, double pitch, long millis) {
        Snapshot s = latest;
        if (s == null || !s.ready) throw new IllegalStateException("player not ready");
        fromYaw = s.yaw; fromPitch = s.pitch; targetYaw = wrap(yaw); targetPitch = clamp(pitch, -90.0, 90.0);
        targetValid = true; turnStart = System.nanoTime(); turnDuration = millis * 1000000L; enabled = true;
    }
    static String status() {
        Snapshot s = latest;
        if (s == null || !s.ready) return "WAITING|" + error.replace('|', '/');
        return String.format(java.util.Locale.ROOT, "OK|%.4f|%.4f|%d|%d|%.4f|%.4f|%.4f|%s",
                s.yaw, s.pitch, s.screen ? 1 : 0, s.seq, s.x, s.y, s.z, enabled ? "CONTROLLED" : "FREE");
    }
    private static void update(Object mc) throws Exception {
        Object player = player(mc);
        if (player == null) { latest = Snapshot.waiting(++sequence); error = "player/world not ready"; return; }
        boolean screen = currentScreen(mc) != null;
        if (enabled && !screen && targetValid) {
            clearMouseDelta(mc);
            double[] target = targetNow(); applyLook(player, (float)target[0], (float)target[1]);
        }
        latest = snapshot(player, screen, ++sequence); error = "connected";
        if (!screen && player != null) {
            installEmbeddedSpeedTelly(mc);
            serviceCorePanic();
        }
    }
    static void requestCorePanic() { CORE_PANIC_REQUESTED.set(true); }

    private static void serviceCorePanic() {
        if (!CORE_PANIC_REQUESTED.compareAndSet(true, false) || !coreAttached || embeddedLoader == null) return;
        try {
            Class<?> bridge = Class.forName("dev.sprintbridge.client.SprintBridge", true, embeddedLoader);
            bridge.getMethod("standalonePanic").invoke(null);
        } catch (Throwable ex) {
            coreState = "PANIC_ERROR:" + ex.getClass().getSimpleName() + ":" + String.valueOf(ex.getMessage());
        }
    }

    /** Status of the original Speed Telly 1.7.13 Forge core embedded in this Agent. */
    static String embeddedCoreStatus() {
        return "CORE|" + coreState.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
    }

    /**
     * Loads the upstream Forge 1.8.9 implementation into LaunchClassLoader after
     * Forge has started. It is not registered through the mods directory.
     */
    private static synchronized void installEmbeddedSpeedTelly(Object mc) {
        if (coreAttached || System.nanoTime() < coreRetryAt) return;
        try {
            ClassLoader gameLoader = mc.getClass().getClassLoader();
            File embedded = extractEmbeddedCore();
            Method addUrl = gameLoader.getClass().getMethod("addURL", URL.class);
            addUrl.invoke(gameLoader, embedded.toURI().toURL());
            embeddedLoader = gameLoader;

            // The original FML coremod transformer runs too early for a late attach.
            // Reapply its two constructor guards to the already-loaded connection GUI.
            Class<?> connecting = Class.forName(
                    "net.minecraft.client.multiplayer.GuiConnecting", false, gameLoader);
            if (instrumentation == null || !instrumentation.isModifiableClass(connecting))
                throw new IllegalStateException("GuiConnecting cannot be retransformed; server protection unavailable");
            JoinGuardTransformer joinGuard = new JoinGuardTransformer(connecting, gameLoader);
            instrumentation.addTransformer(joinGuard, true);
            try {
                instrumentation.retransformClasses(connecting);
            } finally {
                instrumentation.removeTransformer(joinGuard);
            }
            if (joinGuard.patchedConstructors() != 2)
                throw new IllegalStateException("Could not install both original server join guards");

            Class<?> handlerType = Class.forName("dev.sprintbridge.client.SpeedTellyForge", true, gameLoader);
            Object handler = handlerType.getDeclaredConstructor().newInstance();
            Method modInit = handlerType.getMethod("init",
                    Class.forName("net.minecraftforge.fml.common.event.FMLInitializationEvent", true, gameLoader));
            // The original init method registers the Forge-bus listeners and ServerJoinGuard.
            modInit.invoke(handler, new Object[] { null });

            // Forge 1.8.9 posts client/render tick events on the FML event bus.
            Class<?> fmlType = Class.forName("net.minecraftforge.fml.common.FMLCommonHandler", true, gameLoader);
            Object fml = fmlType.getMethod("instance").invoke(null);
            Object fmlBus = fmlType.getMethod("bus").invoke(fml);
            Method register = fmlBus.getClass().getMethod("register", Object.class);
            register.invoke(fmlBus, handler);

            coreState = "ACTIVE";
            coreAttached = true;
            System.out.println("[STB Camera Agent] Embedded Speed Telly 1.7.13 core is active.");
        } catch (Throwable ex) {
            Throwable cause = ex;
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            coreState = "ERROR:" + cause.getClass().getSimpleName() + ":" + String.valueOf(cause.getMessage());
            coreRetryAt = System.nanoTime() + 5000000000L;
            System.err.println("[STB Camera Agent] Embedded core attach failed: " + cause);
        }
    }

    private static File extractEmbeddedCore() throws Exception {
        File folder = new File(System.getProperty("java.io.tmpdir"), "SpeedTellyBridge");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IllegalStateException("cannot create temporary core directory");
        File jar = new File(folder, "speed-telly-forge-1.8.9-1.7.13.jar");
        try (InputStream in = CameraAgent.class.getResourceAsStream("/embedded-speedtelly.jar")) {
            if (in == null) throw new IllegalStateException("embedded-speedtelly.jar is missing from CameraAgent.jar");
            Files.copy(in, jar.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        jar.deleteOnExit();
        return jar;
    }

    private static double[] targetNow() {
        synchronized (GameCamera.class) {
            if (turnDuration <= 0L) return new double[] {targetYaw, targetPitch};
            double t = (System.nanoTime() - turnStart) / (double)turnDuration;
            if (t >= 1.0) { turnDuration = 0L; return new double[] {targetYaw, targetPitch}; }
            t = clamp(t, 0.0, 1.0); double e = t*t*(3.0-2.0*t);
            return new double[] {wrap(fromYaw + wrap(targetYaw-fromYaw)*e), fromPitch+(targetPitch-fromPitch)*e};
        }
    }
    private static void applyLook(Object player, float yaw, float pitch) throws Exception {
        Field yf = field(player.getClass(), "rotationYaw", "field_70177_z");
        Field pf = field(player.getClass(), "rotationPitch", "field_70125_A");
        if (yf == null || pf == null) throw new IllegalStateException("player yaw/pitch fields not found");
        float cy=yf.getFloat(player), cp=pf.getFloat(player);
        float dy=(float)wrap(yaw-cy), dp=pitch-cp;
        Method setter=setAngles(player.getClass());
        if (setter != null) setter.invoke(player, Float.valueOf(dy/0.15f), Float.valueOf(-dp/0.15f));
        else { yf.setFloat(player, cy+dy); pf.setFloat(player, (float)clamp(cp+dp,-90.0,90.0)); }
        Field head=field(player.getClass(),"rotationYawHead","field_70759_as");
        Field prev=field(player.getClass(),"prevRotationYawHead","field_70758_at");
        if (head != null) {
            float now=yf.getFloat(player), old=head.getFloat(player);
            if (prev != null) prev.setFloat(player, prev.getFloat(player)+now-old);
            head.setFloat(player,now);
        }
    }
    private static Method setAngles(Class<?> type) {
        for (Class<?> c=type;c!=null;c=c.getSuperclass()) for (Method m:c.getDeclaredMethods()) {
            Class<?>[] p=m.getParameterTypes();
            if (("setAngles".equals(m.getName()) || "func_70082_c".equals(m.getName()))
                    && p.length==2 && p[0]==Float.TYPE && p[1]==Float.TYPE) {
                try { m.setAccessible(true); } catch (Throwable ignored) { } return m;
            }
        }
        return null;
    }
    private static void clearMouseDelta(Object mc) {
        try {
            Field mf=field(mc.getClass(),"mouseHelper","field_71417_B");
            Object mouse=mf==null?findMouse(mc):mf.get(mc);
            clearMouseObject(mouse);
        } catch(Throwable ignored) { }
    }

    /** Called immediately after vanilla MouseHelper.mouseXYChange(), matching SpeedTelly's ControlledMouse. */
    public static void afterMouseXYChange(Object mouse) {
        if (enabled) clearMouseObject(mouse);
    }

    private static void clearMouseObject(Object mouse) {
        if (mouse == null) return;
        try {
            Field dx=field(mouse.getClass(),"deltaX","field_74377_a");
            Field dy=field(mouse.getClass(),"deltaY","field_74376_b");
            if(dx!=null)dx.setInt(mouse,0);
            if(dy!=null)dy.setInt(mouse,0);
        } catch(Throwable ignored) { }
    }

    private static synchronized void installMouseHook(Object mc) throws Exception {
        if (mouseHookInstalled || instrumentation == null || !instrumentation.isRetransformClassesSupported()) return;
        Field mf=field(mc.getClass(),"mouseHelper","field_71417_B");
        Object mouse=mf==null?findMouse(mc):mf.get(mc);
        if(mouse==null)return;
        Class<?> owner=null;
        String methodName=null;
        for(Class<?> c=mouse.getClass();c!=null && owner==null;c=c.getSuperclass()) {
            for(Method m:c.getDeclaredMethods()) {
                if(m.getParameterTypes().length==0 && m.getReturnType()==Void.TYPE
                        && ("mouseXYChange".equals(m.getName()) || "func_74374_c".equals(m.getName()))) {
                    owner=c; methodName=m.getName(); break;
                }
            }
        }
        if(owner==null) { error="MouseHelper.mouseXYChange method was not found"; return; }
        String internalName=owner.getName().replace('.', '/');
        instrumentation.addTransformer(new MouseHelperTransformer(internalName,methodName),true);
        instrumentation.retransformClasses(owner);
        mouseHookInstalled=true;
    }
    private static Object findMouse(Object mc) {
        for(Field f:fields(mc.getClass()))try{f.setAccessible(true);Object v=f.get(mc);
            if(v!=null && v.getClass().getName().contains("MouseHelper"))return v;}catch(Throwable ignored){}
        return null;
    }
    private static Object player(Object mc) throws Exception {
        Field f=field(mc.getClass(),"thePlayer","field_71439_g"); if(f!=null)return f.get(mc);
        for(Field candidate:fields(mc.getClass()))try{candidate.setAccessible(true);Object v=candidate.get(mc);
            if(v!=null && field(v.getClass(),"rotationYaw","field_70177_z")!=null
                    && field(v.getClass(),"rotationPitch","field_70125_A")!=null)return v;}catch(Throwable ignored){}
        return null;
    }
    private static Object currentScreen(Object mc) {
        try{Field f=field(mc.getClass(),"currentScreen","field_71462_r");return f==null?null:f.get(mc);}catch(Throwable ignored){return null;}
    }
    private static Snapshot snapshot(Object p,boolean screen,long seq) {
        try{return new Snapshot(true,field(p.getClass(),"rotationYaw","field_70177_z").getFloat(p),
                field(p.getClass(),"rotationPitch","field_70125_A").getFloat(p),screen,seq,
                number(p,"posX","field_70165_t"),number(p,"posY","field_70163_u"),number(p,"posZ","field_70161_v"));}
        catch(Throwable ex){return Snapshot.waiting(seq);}
    }
    private static double number(Object o,String...names)throws Exception{
        Field f=field(o.getClass(),names);if(f==null)throw new NoSuchFieldException(names[0]);return ((Number)f.get(o)).doubleValue();
    }
    private static Object minecraft() throws Exception {
        Class<?> type=minecraftType();if(type==null)return null;
        for(Method m:type.getDeclaredMethods())if(Modifier.isStatic(m.getModifiers())&&m.getParameterTypes().length==0&&type.isAssignableFrom(m.getReturnType()))
            try{m.setAccessible(true);Object o=m.invoke(null);if(o!=null)return o;}catch(Throwable ignored){}
        for(Field f:fields(type))if(Modifier.isStatic(f.getModifiers())&&type.isAssignableFrom(f.getType()))
            try{f.setAccessible(true);Object o=f.get(null);if(o!=null)return o;}catch(Throwable ignored){}
        return null;
    }
    private static Class<?> minecraftType() {
        if(mcType!=null)return mcType;
        List<ClassLoader> loaders=new ArrayList<ClassLoader>();
        for(Thread t:Thread.getAllStackTraces().keySet()){ClassLoader cl=t.getContextClassLoader();if(cl!=null&&!loaders.contains(cl))loaders.add(cl);}
        ClassLoader sys=ClassLoader.getSystemClassLoader();if(sys!=null&&!loaders.contains(sys))loaders.add(sys);
        for(ClassLoader cl:loaders)try{mcType=Class.forName("net.minecraft.client.Minecraft",false,cl);return mcType;}catch(Throwable ignored){}
        try{mcType=Class.forName("net.minecraft.client.Minecraft");return mcType;}catch(Throwable ignored){return null;}
    }
    private static boolean schedule(Object mc,Runnable task)throws Exception {
        for(Method m:mc.getClass().getMethods()){Class<?>[] p=m.getParameterTypes();
            if(p.length==1&&p[0]==Runnable.class&&(m.getName().contains("addScheduledTask")||m.getName().contains("152343")||m.getName().contains("152344"))){m.invoke(mc,task);return true;}}
        for(Class<?> c=mc.getClass();c!=null;c=c.getSuperclass())for(Method m:c.getDeclaredMethods()){Class<?>[] p=m.getParameterTypes();
            if(p.length==1&&p[0]==Runnable.class)try{m.setAccessible(true);m.invoke(mc,task);return true;}catch(Throwable ignored){}}
        error="Minecraft main-thread scheduler not found";return false;
    }
    private static Field field(Class<?> type,String...names){
        for(Class<?> c=type;c!=null;c=c.getSuperclass())for(String n:names)try{Field f=c.getDeclaredField(n);f.setAccessible(true);return f;}catch(Throwable ignored){}
        return null;
    }
    private static List<Field> fields(Class<?> type){List<Field> out=new ArrayList<Field>();
        for(Class<?> c=type;c!=null;c=c.getSuperclass())for(Field f:c.getDeclaredFields())out.add(f);return out;}
    private static double wrap(double d){d%=360.0;if(d>=180)d-=360;if(d< -180)d+=360;return d;}
    private static double clamp(double d,double min,double max){return Math.max(min,Math.min(max,d));}
    private static final class Snapshot{
        final boolean ready,screen;final float yaw,pitch;final long seq;final double x,y,z;
        Snapshot(boolean r,float yw,float pt,boolean sc,long s,double px,double py,double pz){ready=r;yaw=yw;pitch=pt;screen=sc;seq=s;x=px;y=py;z=pz;}
        static Snapshot waiting(long s){return new Snapshot(false,0,0,true,s,0,0,0);}
    }
}

package dev.ayoub.stbcamera;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only access to a client whose class and field names are scrambled (Lunar).
 * Everything is found by structure: a short-named class with a static self-typed field and a
 * Runnable method is Minecraft; its field whose type sits 3+ levels above Object in a hierarchy
 * rooted at a class with many doubles and floats is the player.
 */
final class ObfClient {
    private ObfClient() { }
    private static Class<?> mc;
    private static Field self;
    private static final List<Field> PLAYERS = new ArrayList<Field>();
    private static Field[] doubles = new Field[0], floats = new Field[0];
    private static Class<?> root;
    private static Method grabbed;
    private static int posBase = -1;
    private static Field hitField, hitType, hitSide, hitPos;
    private static Field[] posInts = new Field[0];
    private static Field[] bools = new Field[0];
    private static volatile String watchResult = "NONE";
    private static Field worldField;
    private static Method worldGetBlock, blockFullCube;
    private static Class<?> blockPosClass, blockStateClass;

    static synchronized boolean find(Instrumentation inst) {
        if (mc != null) return true;
        Class<?> best = null; Field bestSelf = null; int bestCount = -1;
        for (Class<?> c : inst.getAllLoadedClasses()) {
            String n = c.getName();
            if (n.indexOf('.') >= 0 || n.length() > 4 || n.startsWith("[")) continue;
            try {
                Field s = null; boolean runnable = false;
                for (Field f : c.getDeclaredFields()) if (Modifier.isStatic(f.getModifiers()) && f.getType() == c) s = f;
                for (Method m : c.getDeclaredMethods()) for (Class<?> p : m.getParameterTypes()) if (p == Runnable.class) runnable = true;
                if (s != null && runnable && c.getDeclaredFields().length > bestCount) {
                    best = c; bestSelf = s; bestCount = c.getDeclaredFields().length;
                }
            } catch (Throwable ignored) { }
        }
        if (best == null) return false;
        try {
            List<Field> found = new ArrayList<Field>();
            Class<?> entityRoot = null;
            for (Field f : best.getDeclaredFields()) {
                Class<?> t = f.getType();
                if (Modifier.isStatic(f.getModifiers()) || t.isPrimitive() || t.isArray() || t.getName().startsWith("java.")) continue;
                Class<?> top = t; int depth = 0;
                while (top.getSuperclass() != null && top.getSuperclass() != Object.class) { top = top.getSuperclass(); depth++; }
                if (depth < 3) continue;
                int d = 0, fl = 0;
                for (Field e : top.getDeclaredFields()) {
                    if (Modifier.isStatic(e.getModifiers())) continue;
                    if (e.getType() == double.class) d++;
                    if (e.getType() == float.class) fl++;
                }
                if (d >= 9 && fl >= 4 && (entityRoot == null || entityRoot == top)) { entityRoot = top; found.add(f); }
            }
            if (found.isEmpty()) return false;
            List<Field> ds = new ArrayList<Field>(), fs = new ArrayList<Field>();
            for (Field e : entityRoot.getDeclaredFields()) {
                if (Modifier.isStatic(e.getModifiers())) continue;
                e.setAccessible(true);
                if (e.getType() == double.class) ds.add(e);
                if (e.getType() == float.class) fs.add(e);
            }
            for (Field f : found) f.setAccessible(true);
            bestSelf.setAccessible(true);
            try {
                grabbed = Class.forName("org.lwjgl.input.Mouse", true, best.getClassLoader()).getMethod("isGrabbed");
            } catch (Throwable ex) { grabbed = null; }
            List<Field> bs = new ArrayList<Field>();
            for (Field e : entityRoot.getDeclaredFields())
                if (!Modifier.isStatic(e.getModifiers()) && e.getType() == boolean.class) { e.setAccessible(true); bs.add(e); }
            bools = bs.toArray(new Field[0]);
            for (Field f : best.getDeclaredFields()) {   // what is under the crosshair: 3-value enum + 6-value enum
                Class<?> t = f.getType();
                if (Modifier.isStatic(f.getModifiers()) || t.isPrimitive() || t.isArray() || t.getName().startsWith("java.")) continue;
                Field type = null, side = null;
                for (Field e : t.getDeclaredFields()) {
                    if (Modifier.isStatic(e.getModifiers()) || !e.getType().isEnum()) continue;
                    int n = e.getType().getEnumConstants().length;
                    if (n == 3) type = e; else if (n == 6) side = e;
                }
                Field blockPos = null; Field[] ints = new Field[0];
                for (Field e : t.getDeclaredFields()) {   // BlockPos: a class whose ancestor holds three ints
                    Class<?> et = e.getType();
                    if (Modifier.isStatic(e.getModifiers()) || et.isPrimitive() || et.getName().startsWith("java.")) continue;
                    for (Class<?> k = et; k != null && k != Object.class; k = k.getSuperclass()) {
                        List<Field> iv = new ArrayList<Field>();
                        for (Field x : k.getDeclaredFields()) if (!Modifier.isStatic(x.getModifiers()) && x.getType() == int.class) iv.add(x);
                        if (iv.size() == 3) { blockPos = e; ints = iv.toArray(new Field[0]); break; }
                    }
                    if (blockPos != null) break;
                }
                if (type != null && side != null) {
                    if (blockPos != null) { blockPos.setAccessible(true); for (Field x : ints) x.setAccessible(true); hitPos = blockPos; posInts = ints; blockPosClass = blockPos.getType(); } f.setAccessible(true); type.setAccessible(true); side.setAccessible(true); hitField = f; hitType = type; hitSide = side; break; }
            }
            PLAYERS.addAll(found);
            doubles = ds.toArray(new Field[0]); floats = fs.toArray(new Field[0]);
            root = entityRoot; self = bestSelf; mc = best;
            return true;
        } catch (Throwable ex) { return false; }
    }

    private static int bit(boolean b) { return b ? 1 : 0; }

    private static Object player() throws Exception {
        Object game = self.get(null);
        if (game == null) return null;
        for (Field f : PLAYERS) { Object p = f.get(game); if (p != null) return p; }
        return null;
    }

    /** {x, y, z, yaw, pitch, menuOpen} or null while no world is loaded. */
    static double[] read() throws Exception {
        Object p = player();
        if (p == null || floats.length < 2) return null;
        double[] d = new double[doubles.length];
        for (int i = 0; i < d.length; i++) d[i] = doubles[i].getDouble(p);
        if (posBase < 0) posBase = locate(d);
        double menu = 0;
        if (grabbed != null) try { menu = Boolean.TRUE.equals(grabbed.invoke(null)) ? 0 : 1; } catch (Throwable ignored) { }
        return new double[] {
            posBase < 0 ? 0 : d[posBase + 3], posBase < 0 ? 0 : d[posBase + 4], posBase < 0 ? 0 : d[posBase + 5],
            floats[0].getFloat(p), floats[1].getFloat(p), menu };
    }

    /** ground, motion and the crosshair target; ground is the third boolean, as in vanilla Entity. */
    /** Sets the view angles directly, as the original mod does with setAngles. Singleplayer only. */
    static synchronized String aim(double yaw, double pitch) throws Exception {
        boolean own = false;
        for (Thread t : Thread.getAllStackTraces().keySet()) if ("Server thread".equals(t.getName()) && t.isAlive()) own = true;
        if (!own) return "ERR|NOT_SINGLEPLAYER|camera control works only in your own world";
        Object p = player();
        if (p == null || floats.length < 4) return "ERR|NO_PLAYER";
        float dy = (float) (((yaw - floats[0].getFloat(p)) % 360 + 540) % 360 - 180);
        float next = (float) Math.max(-90, Math.min(90, pitch));
        float dp = next - floats[1].getFloat(p);
        // floats 2 and 3 are the previous-tick angles; moving both keeps rendering smooth.
        floats[0].setFloat(p, floats[0].getFloat(p) + dy);
        floats[2].setFloat(p, floats[2].getFloat(p) + dy);
        floats[1].setFloat(p, next);
        floats[3].setFloat(p, floats[3].getFloat(p) + dp);
        return "OK|AIM";
    }

    static String extra() throws Exception {
        Object p = player();
        if (p == null) return "EXTRA|WAITING";
        double[] d = new double[doubles.length];
        for (int i = 0; i < d.length; i++) d[i] = doubles[i].getDouble(p);
        if (posBase < 0) posBase = locate(d);
        int m = posBase < 0 ? -1 : posBase + 6;
        StringBuilder o = new StringBuilder("EXTRA|ground=").append(bools.length > 2 && bools[2].getBoolean(p) ? 1 : 0);
        o.append(String.format(java.util.Locale.ROOT, "|mx=%.4f|my=%.4f|mz=%.4f", m < 0 ? 0 : d[m], m < 0 ? 0 : d[m + 1], m < 0 ? 0 : d[m + 2]));
        int type = -1, side = -1; String pos = "|bx=0|by=0|bz=0";
        Object hit = hitField == null ? null : hitField.get(self.get(null));
        if (hit != null) {
            Object ty = hitType.get(hit), sd = hitSide.get(hit);
            type = ty == null ? -1 : ((Enum<?>) ty).ordinal(); side = sd == null ? -1 : ((Enum<?>) sd).ordinal();
            Object bp = hitPos == null ? null : hitPos.get(hit);
            if (bp != null && posInts.length == 3) pos = "|bx=" + posInts[0].getInt(bp) + "|by=" + posInts[1].getInt(bp) + "|bz=" + posInts[2].getInt(bp);
        }
        return o.append("|hit=").append(type).append("|side=").append(side).append(pos).toString();
    }

    /** prevPos then pos are two consecutive near-equal triples of doubles. */
    static int locate(double[] d) {
        for (int i = 0; i + 5 < d.length; i++) {
            boolean close = true;
            for (int k = 0; k < 3; k++) if (Math.abs(d[i + k] - d[i + 3 + k]) > 4) close = false;
            if (close && (Math.abs(d[i + 3]) + Math.abs(d[i + 4]) + Math.abs(d[i + 5])) > 0.001) return i;
        }
        return -1;
    }

    /** Samples the player for a few seconds and reports which fields changed. Names only, no secrets. */
    static String startWatch(final long millis) {
        if (mc == null) return "ERR|NO_CLIENT";
        if ("RUNNING".equals(watchResult)) return "OK|WATCH_RUNNING";
        watchResult = "RUNNING";
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try {
                    int nd = doubles.length, nf = floats.length, nb = bools.length;
                    double[] dmin = new double[nd], dmax = new double[nd]; float[] fmin = new float[nf], fmax = new float[nf];
                    int[] toggles = new int[nb]; boolean[] last = new boolean[nb], seen = new boolean[nb];
                    java.util.TreeSet<Integer> types = new java.util.TreeSet<Integer>(), sides = new java.util.TreeSet<Integer>();
                    boolean first = true; long end = System.currentTimeMillis() + millis; int samples = 0;
                    while (System.currentTimeMillis() < end) {
                        Object p = player();
                        if (p != null) {
                            samples++;
                            for (int i = 0; i < nd; i++) { double v = doubles[i].getDouble(p); if (first || v < dmin[i]) dmin[i] = v; if (first || v > dmax[i]) dmax[i] = v; }
                            for (int i = 0; i < nf; i++) { float v = floats[i].getFloat(p); if (first || v < fmin[i]) fmin[i] = v; if (first || v > fmax[i]) fmax[i] = v; }
                            for (int i = 0; i < nb; i++) { boolean v = bools[i].getBoolean(p); if (seen[i] && v != last[i]) toggles[i]++; last[i] = v; seen[i] = true; }
                            first = false;
                            if (hitField != null) {
                                Object hit = hitField.get(self.get(null));
                                if (hit != null) {
                                    Object ty = hitType.get(hit), sd = hitSide.get(hit);
                                    if (ty != null) types.add(((Enum<?>) ty).ordinal());
                                    if (sd != null && ty != null && ((Enum<?>) ty).ordinal() == 1) sides.add(((Enum<?>) sd).ordinal());
                                }
                            }
                        }
                        Thread.sleep(40L);
                    }
                    StringBuilder o = new StringBuilder("WATCH|samples=" + samples + "|hit_field=" + (hitField != null ? 1 : 0));
                    o.append("|booleans=");
                    for (int i = 0; i < nb; i++) o.append(i).append(":toggles=").append(toggles[i]).append(",last=").append(last[i] ? 1 : 0).append(' ');
                    o.append("|doubles_range=");
                    for (int i = 0; i < Math.min(nd, 18); i++) o.append(i).append(':').append(String.format(java.util.Locale.ROOT, "%.2f..%.2f", dmin[i], dmax[i])).append(' ');
                    o.append("|floats_range=");
                    for (int i = 0; i < Math.min(nf, 10); i++) o.append(i).append(':').append(String.format(java.util.Locale.ROOT, "%.1f..%.1f", fmin[i], fmax[i])).append(' ');
                    o.append("|hit_types_seen=").append(types).append("|block_sides_seen=").append(sides);
                    watchResult = o.toString();
                } catch (Throwable ex) { watchResult = "WATCH|error=" + ex.getClass().getSimpleName() + ":" + ex.getMessage(); }
            }
        }, "STB-Watch");
        t.setDaemon(true); t.start();
        return "OK|WATCH_STARTED";
    }
    static String watchResult() { return "RUNNING".equals(watchResult) || "NONE".equals(watchResult) ? "WATCH|" + watchResult : watchResult; }

    private static Method stateGetBlock, blockCube;
    private static java.util.List<Method> cubeCandidates = new java.util.ArrayList<>();

    /** Looks for the world by shape: a position in, a block state out, whose block has many boolean queries. */
    private static boolean findWorld() {
        if (worldGetBlock != null) return true;
        if (blockPosClass == null) return false;
        try {
            WorldShape shape = WorldShape.pick(mc, blockPosClass);
            if (shape == null) return false;
            shape.world.setAccessible(true); shape.state.setAccessible(true); shape.block.setAccessible(true);
            if (shape.world.get(self.get(null)) == null) return false;
            worldField = shape.world; worldGetBlock = shape.state; stateGetBlock = shape.block;
            blockStateClass = shape.state.getReturnType();
            cubeCandidates = WorldShape.booleans(shape.blockClass);
            for (Method c : cubeCandidates) c.setAccessible(true);
            return true;
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean[] answers(Object world, int x, int y, int z) throws Exception {
        Object state = query(world, x, y, z), block = state == null ? null : stateGetBlock.invoke(state);
        boolean[] out = new boolean[cubeCandidates.size()];
        for (int i = 0; i < out.length; i++) { try { out[i] = block != null && (Boolean) cubeCandidates.get(i).invoke(block); } catch (Throwable e) { out[i] = false; } }
        return out;
    }

    /** Keep the boolean block query that is true for the floor and false for the feet and the sky above. */
    static synchronized String calibrate(int x, int y, int z) {
        try {
            if (!findWorld()) return "CAL|?";
            Object world = worldField.get(self.get(null));
            boolean[] floor = answers(world, x, y, z), feet = answers(world, x, y + 1, z), sky = answers(world, x, y + 220, z);
            Method pick = null; int survivors = 0;
            for (int i = 0; i < floor.length; i++)
                if (floor[i] && !feet[i] && !sky[i]) { survivors++; if (pick == null) pick = cubeCandidates.get(i); }
            blockCube = pick;
            return "CAL|" + (pick != null ? 1 : 0) + "|candidates=" + floor.length + "|survivors=" + survivors;
        } catch (Throwable ex) { return "CAL|?"; }
    }

    /** Diagnostic only: reads one block state below the player's feet and one far above, by shape. Names only. */
    static String probeWorld() {
        try {
            if (!findWorld()) return "WORLDPROBE|found=0";
            Object game = self.get(null), player = player();
            if (player == null) return "WORLDPROBE|found=1|no_player=1";
            double[] d = new double[doubles.length];
            for (int i = 0; i < d.length; i++) d[i] = doubles[i].getDouble(player);
            if (posBase < 0) posBase = locate(d);
            if (posBase < 0) return "WORLDPROBE|found=1|no_position=1";
            int bx = (int) Math.floor(d[posBase + 3]), by = (int) Math.floor(d[posBase + 4]) - 1, bz = (int) Math.floor(d[posBase + 5]);
            Object world = worldField.get(game);
            String cal = calibrate(bx, by, bz);
            return "WORLDPROBE|found=1|world=" + worldField.getType().getName() + "|state=" + blockStateClass.getName()
                    + "|block=" + stateGetBlock.getReturnType().getName() + "|" + cal.replace("CAL|", "calibrated=");
        } catch (Throwable ex) {
            return "WORLDPROBE|error=" + ex.getClass().getSimpleName() + ":" + ex.getMessage();
        }
    }

    private static java.lang.reflect.Constructor<?> blockPosCtor;
    private static Object query(Object world, int x, int y, int z) throws Exception {
        if (blockPosCtor == null) {
            blockPosCtor = blockPosClass.getDeclaredConstructor(int.class, int.class, int.class);
            blockPosCtor.setAccessible(true);
        }
        return worldGetBlock.invoke(world, blockPosCtor.newInstance(x, y, z));
    }

    /** Is the block at these coordinates a full cube? "?" when this client cannot be asked. */
    static String solid(int x, int y, int z) {
        try {
            if (!findWorld()) return "SOLID|?";
            if (blockCube == null) return "SOLID|?";
            Object world = worldField.get(self.get(null)), state = query(world, x, y, z);
            Object block = state == null ? null : stateGetBlock.invoke(state);
            return "SOLID|" + (block != null && (Boolean) blockCube.invoke(block) ? "1" : "0");
        } catch (Throwable ex) { return "SOLID|?"; }
    }

    static String dump() {
        if (mc == null) return "|obf=0";
        StringBuilder out = new StringBuilder("|obf=1|obf_mc=").append(mc.getName())
                .append("|obf_entity_root=").append(root.getName()).append("|obf_pos_base=").append(posBase)
                .append("|obf_mouse_grab_api=").append(grabbed != null ? 1 : 0);
        try {
            Object p = player();
            out.append("|obf_player_now=").append(p != null ? 1 : 0);
            if (p != null) {
                out.append("|obf_doubles=");
                for (int i = 0; i < Math.min(14, doubles.length); i++) out.append(i).append('=').append(String.format(java.util.Locale.ROOT, "%.2f", doubles[i].getDouble(p))).append(',');
                out.append("|obf_floats=");
                for (int i = 0; i < Math.min(8, floats.length); i++) out.append(i).append('=').append(String.format(java.util.Locale.ROOT, "%.2f", floats[i].getFloat(p))).append(',');
            }
        } catch (Throwable ex) { out.append("|obf_error=").append(ex.getClass().getSimpleName()); }
        return out.toString();
    }
}

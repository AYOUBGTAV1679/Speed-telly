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
            PLAYERS.addAll(found);
            doubles = ds.toArray(new Field[0]); floats = fs.toArray(new Field[0]);
            root = entityRoot; self = bestSelf; mc = best;
            return true;
        } catch (Throwable ex) { return false; }
    }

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

    /** prevPos then pos are two consecutive near-equal triples of doubles. */
    static int locate(double[] d) {
        for (int i = 0; i + 5 < d.length; i++) {
            boolean close = true;
            for (int k = 0; k < 3; k++) if (Math.abs(d[i + k] - d[i + 3 + k]) > 4) close = false;
            if (close && (Math.abs(d[i + 3]) + Math.abs(d[i + 4]) + Math.abs(d[i + 5])) > 0.001) return i;
        }
        return -1;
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

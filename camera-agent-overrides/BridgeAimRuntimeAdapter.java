package dev.ayoub.replay;

import dev.ayoub.replay.motion.BridgeAimPlanner;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

/**
 * Best-effort runtime adapter for Speed Telly's BridgeAim face/pitch solver.
 * It starts from the current vanilla player ray-hit and uses World.rayTraceBlocks
 * to validate the candidate face at each candidate pitch. Reflection keeps the
 * Agent independent of a compile-time Forge/Minecraft dependency.
 */
public final class BridgeAimRuntimeAdapter {
    private static final double DEFAULT_REACH = 4.5;
    private BridgeAimRuntimeAdapter() { }

    public static float adjustPitch(final Object minecraft, final Object player,
                                    final float yaw, final float currentPitch) {
        if (minecraft == null || player == null || !finite(yaw) || !finite(currentPitch)) return currentPitch;
        try {
            Object world = readField(minecraft, new String[]{"theWorld", "field_71441_e"});
            if (world == null) return currentPitch;

            // Entity#rayTrace uses the same vanilla crosshair ray that block placement sees.
            Object currentHit = playerRayTrace(player, DEFAULT_REACH);
            BridgeAimPlanner.Face target = faceFromHit(currentHit);
            if (target == null) return currentPitch;

            Object eyeObject = playerEye(player);
            if (eyeObject == null) return currentPitch;
            final BridgeAimPlanner.Vec3 eye = new BridgeAimPlanner.Vec3(
                    component(eyeObject, new String[]{"xCoord", "x", "field_72450_a"}),
                    component(eyeObject, new String[]{"yCoord", "y", "field_72448_b"}),
                    component(eyeObject, new String[]{"zCoord", "z", "field_72449_c"}));
            double radians = Math.toRadians(yaw);
            BridgeAimPlanner.Vec3 heading = new BridgeAimPlanner.Vec3(-Math.sin(radians), 0.0, Math.cos(radians));
            return BridgeAimPlanner.pitch(eye, target, heading, 0.5, currentPitch,
                    DEFAULT_REACH, new BridgeAimPlanner.Raycaster() {
                        @Override public BridgeAimPlanner.Face raycast(BridgeAimPlanner.Vec3 start,
                                                                        BridgeAimPlanner.Vec3 end) {
                            try {
                                Object hit = worldRayTrace(world, start, end);
                                return faceFromHit(hit);
                            } catch (Throwable ignored) {
                                return null;
                            }
                        }
                    });
        } catch (Throwable ignored) {
            // If this client mapping/version does not expose the expected ray APIs,
            // keep the planned curve untouched rather than breaking camera playback.
            return currentPitch;
        }
    }

    private static Object playerRayTrace(Object player, double reach) throws Exception {
        for (Class<?> c = player.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 2 || !(p[0] == double.class || p[0] == Double.class)
                        || !(p[1] == float.class || p[1] == Float.class)) continue;
                m.setAccessible(true);
                try {
                    Object hit = m.invoke(player, reach, 1.0f);
                    if (faceFromHit(hit) != null) return hit;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Object playerEye(Object player) throws Exception {
        for (Class<?> c = player.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 1 || !(p[0] == float.class || p[0] == Float.class)
                        || m.getReturnType() == void.class || m.getReturnType().isPrimitive()) continue;
                String name = m.getName().toLowerCase();
                if (!(name.contains("positioneyes") || name.contains("174824") || name.equals("e"))) continue;
                m.setAccessible(true);
                try {
                    Object value = m.invoke(player, 1.0f);
                    if (value != null && hasVectorCoordinates(value.getClass())) return value;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Object worldRayTrace(Object world, BridgeAimPlanner.Vec3 start,
                                        BridgeAimPlanner.Vec3 end) throws Exception {
        for (Class<?> c = world.getClass(); c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length != 5 || p[0] != p[1]
                        || !(p[2] == boolean.class || p[2] == Boolean.class)
                        || !(p[3] == boolean.class || p[3] == Boolean.class)
                        || !(p[4] == boolean.class || p[4] == Boolean.class)) continue;
                String name = m.getName().toLowerCase();
                if (!(name.contains("raytraceblocks") || name.contains("72933a") || name.equals("a"))) continue;
                try {
                    Object from = makeVector(p[0], start);
                    Object to = makeVector(p[1], end);
                    m.setAccessible(true);
                    Object hit = m.invoke(world, from, to, false, false, true);
                    if (faceFromHit(hit) != null) return hit;
                } catch (Throwable ignored) { }
            }
        }
        return null;
    }

    private static Object makeVector(Class<?> type, BridgeAimPlanner.Vec3 v) throws Exception {
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            Class<?>[] p = ctor.getParameterTypes();
            if (p.length == 3 && isNumber(p[0]) && isNumber(p[1]) && isNumber(p[2])) {
                ctor.setAccessible(true);
                return ctor.newInstance(v.x, v.y, v.z);
            }
        }
        throw new NoSuchMethodException("Minecraft Vec3(double,double,double)");
    }

    private static BridgeAimPlanner.Face faceFromHit(Object hit) {
        if (hit == null) return null;
        try {
            Object blockPos = readField(hit, new String[]{"blockPos", "field_178784_b"});
            if (blockPos == null) blockPos = invokeNoArgs(hit, new String[]{"getBlockPos", "func_178782_a"});
            Object side = readField(hit, new String[]{"sideHit", "field_178784_ba", "field_178784_b"});
            if (side == null) side = invokeNoArgs(hit, new String[]{"getSideHit"});
            if (blockPos == null || side == null) return null;
            int x = (int)component(blockPos, new String[]{"getX", "func_177958_n", "x"});
            int y = (int)component(blockPos, new String[]{"getY", "func_177956_o", "y"});
            int z = (int)component(blockPos, new String[]{"getZ", "func_177952_p", "z"});
            int sx = sideOffset(side, "X");
            int sy = sideOffset(side, "Y");
            int sz = sideOffset(side, "Z");
            if (sx == 0 && sy == 0 && sz == 0) return null;
            return new BridgeAimPlanner.Face(x, y, z, sx, sy, sz);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int sideOffset(Object side, String axis) throws Exception {
        String methodName = "getFrontOffset" + axis;
        String fieldName = "offset" + axis;
        Object value = invokeNoArgs(side, new String[]{methodName});
        if (value instanceof Number) return ((Number)value).intValue();
        value = readField(side, new String[]{fieldName, fieldName.toLowerCase()});
        if (value instanceof Number) return ((Number)value).intValue();
        return 0;
    }

    private static Object invokeNoArgs(Object owner, String[] names) throws Exception {
        for (String name : names) {
            for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod(name);
                    m.setAccessible(true);
                    return m.invoke(owner);
                } catch (NoSuchMethodException ignored) { }
            }
        }
        return null;
    }

    private static Object readField(Object owner, String[] names) throws Exception {
        if (owner == null) return null;
        for (String name : names) {
            for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f.get(owner);
                } catch (NoSuchFieldException ignored) { }
            }
        }
        return null;
    }

    private static double component(Object owner, String[] names) throws Exception {
        Object value = invokeNoArgs(owner, names);
        if (!(value instanceof Number)) value = readField(owner, names);
        if (!(value instanceof Number)) throw new NoSuchFieldException("Vector component " + java.util.Arrays.toString(names));
        return ((Number)value).doubleValue();
    }

    private static boolean hasVectorCoordinates(Class<?> type) {
        String n = type.getName().toLowerCase();
        if (n.contains("vec3")) return true;
        try {
            readField(type.newInstance(), new String[]{"xCoord", "x", "field_72450_a"});
            return true;
        } catch (Throwable ignored) {
            for (Class<?> c = type; c != null; c = c.getSuperclass()) {
                try { c.getDeclaredField("xCoord"); return true; } catch (Throwable ignored2) { }
                try { c.getDeclaredField("x"); return true; } catch (Throwable ignored2) { }
            }
            return false;
        }
    }

    private static boolean isNumber(Class<?> c) {
        return c == double.class || c == Double.class || c == float.class || c == Float.class
                || Number.class.isAssignableFrom(c);
    }
    private static boolean finite(float v) { return !Float.isNaN(v) && !Float.isInfinite(v); }
}
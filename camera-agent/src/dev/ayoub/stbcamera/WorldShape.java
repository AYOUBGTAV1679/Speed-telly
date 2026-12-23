package dev.ayoub.stbcamera;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Finds the client's world and block reading methods purely from class shapes (names are scrambled). */
final class WorldShape {
    final Field world;
    final Method state;       // World.getBlockState(BlockPos)
    final Method block;       // IBlockState.getBlock()
    final Class<?> blockClass;

    private WorldShape(Field world, Method state, Method block) {
        this.world = world; this.state = state; this.block = block; this.blockClass = block.getReturnType();
    }

    private static boolean plain(Class<?> t) {
        return t.isPrimitive() || t.isArray() || t.getName().startsWith("java.") || t.getName().startsWith("com.google.");
    }

    /** The state interface's one getter that returns a block class with many boolean queries. */
    private static Method blockGetter(Class<?> stateType) {
        Method found = null;
        for (Method m : stateType.getMethods()) {
            Class<?> r = m.getReturnType();
            if (m.getParameterTypes().length != 0 || plain(r) || r == stateType || r.isInterface() || Modifier.isStatic(m.getModifiers())) continue;
            if (booleans(r).size() < 5) continue;
            if (found != null) return null;   // ambiguous
            found = m;
        }
        return found;
    }

    static List<Method> booleans(Class<?> block) {
        List<Method> out = new ArrayList<>();
        for (Class<?> c = block; c != null && c != Object.class; c = c.getSuperclass())
            for (Method m : c.getDeclaredMethods())
                if (m.getParameterTypes().length == 0 && m.getReturnType() == boolean.class && !Modifier.isStatic(m.getModifiers()))
                    out.add(m);
        return out;
    }

    /** The client field holding the world: its type has a method taking a position and returning a block state. */
    static WorldShape pick(Class<?> game, Class<?> pos) {
        WorldShape best = null;
        int matches = 0;
        for (Field f : game.getDeclaredFields()) {
            Class<?> t = f.getType();
            if (plain(t) || t == pos || Modifier.isStatic(f.getModifiers())) continue;
            for (Class<?> c = t; c != null && c != Object.class; c = c.getSuperclass()) {
                for (Method m : c.getDeclaredMethods()) {
                    Class<?>[] p = m.getParameterTypes();
                    if (p.length != 1 || p[0] != pos || !m.getReturnType().isInterface() || plain(m.getReturnType())) continue;
                    Method getter = blockGetter(m.getReturnType());
                    if (getter == null) continue;
                    matches++;
                    if (best == null) best = new WorldShape(f, m, getter);
                }
            }
        }
        return matches >= 1 ? best : null;
    }
}

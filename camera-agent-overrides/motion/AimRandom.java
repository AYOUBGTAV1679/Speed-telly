package dev.ayoub.replay.motion;

import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/** Optional repeatable client-side inputs for comparison recordings. */
public final class AimRandom {
    private static final AimRandom INSTANCE = new AimRandom();
    private final Random seeded;
    private AimRandom() {
        String seed = System.getProperty("speedtelly.aimSeed");
        seeded = seed == null ? null : new Random(Long.parseLong(seed));
    }
    public static AimRandom current() { return INSTANCE; }
    public int nextInt(int bound) { return seeded == null ? ThreadLocalRandom.current().nextInt(bound) : seeded.nextInt(bound); }
    public int nextInt(int from, int to) { return seeded == null ? ThreadLocalRandom.current().nextInt(from,to) : from+seeded.nextInt(to-from); }
    public boolean nextBoolean() { return seeded == null ? ThreadLocalRandom.current().nextBoolean() : seeded.nextBoolean(); }
    public double nextDouble() { return seeded == null ? ThreadLocalRandom.current().nextDouble() : seeded.nextDouble(); }
    public double nextDouble(double bound) { return seeded == null ? ThreadLocalRandom.current().nextDouble(bound) : nextDouble(0,bound); }
    public double nextDouble(double from,double to) {
        if (seeded == null) return ThreadLocalRandom.current().nextDouble(from,to);
        return Math.min(Math.nextDown(to), from + seeded.nextDouble()*(to-from));
    }
}

package dev.sprintbridge.client;

import java.lang.reflect.*;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.util.*;
import net.minecraft.world.WorldSettings;

public class Dump {
    static sun.misc.Unsafe U;
    static void set(Object o, Class<?> c, String name, Object v) throws Exception {
        Field f = c.getDeclaredField(name); f.setAccessible(true); f.set(o, v);
    }
    static EntityPlayerSP player(double x, double y, double z, double mx, double my, double mz, boolean ground, float pitch) throws Exception {
        EntityPlayerSP p = (EntityPlayerSP) U.allocateInstance(EntityPlayerSP.class);
        Class<?> e = net.minecraft.entity.Entity.class;
        p.posX = x; p.posY = y; p.posZ = z; p.motionX = mx; p.motionY = my; p.motionZ = mz;
        p.onGround = ground; p.rotationPitch = pitch; p.width = .6f; p.height = 1.8f;
        p.setEntityBoundingBox(new AxisAlignedBB(x - .3, y, z - .3, x + .3, y + 1.8, z + .3));
        net.minecraft.entity.DataWatcher dw = (net.minecraft.entity.DataWatcher) U.allocateInstance(net.minecraft.entity.DataWatcher.class);
        Map<Integer, net.minecraft.entity.DataWatcher.WatchableObject> map = new HashMap<>();
        Constructor<net.minecraft.entity.DataWatcher.WatchableObject> wc = net.minecraft.entity.DataWatcher.WatchableObject.class.getDeclaredConstructor(int.class, int.class, Object.class);
        wc.setAccessible(true);
        map.put(0, wc.newInstance(0, 0, (byte) 0));
        set(dw, net.minecraft.entity.DataWatcher.class, "watchedObjects", map);
        set(dw, net.minecraft.entity.DataWatcher.class, "lock", new java.util.concurrent.locks.ReentrantReadWriteLock());
        set(p, e, "dataWatcher", dw);
        return p;
    }
    static String f(double v) { return String.format(Locale.ROOT, "%.6f", v); }
    static String w(SpeedFinish.Window x) { return x == null ? "null" : f(x.low) + ".." + f(x.high); }
    static String rec(SpeedFinish.Recovery r) {
        if (r == null) return "null";
        StringBuilder s = new StringBuilder("t=" + Arrays.toString(r.ticks) + " p=[");
        for (float v : r.pitch) s.append(f(v)).append(' ');
        return s + "] cap=" + r.capLast + " skip=" + r.skipCap + " rise=" + r.rise + " turnout=" + r.turnoutTick;
    }
    public static void main(String[] a) throws Exception {
        Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe"); uf.setAccessible(true); U = (sun.misc.Unsafe) uf.get(null);
        Minecraft mc = (Minecraft) U.allocateInstance(Minecraft.class);
        PlayerControllerMP pc = (PlayerControllerMP) U.allocateInstance(PlayerControllerMP.class);
        set(pc, PlayerControllerMP.class, "currentGameType", WorldSettings.GameType.SURVIVAL);
        mc.playerController = pc;
        Field sf = Minecraft.class.getDeclaredField("theMinecraft"); sf.setAccessible(true);
        U.putObject(U.staticFieldBase(sf), U.staticFieldOffset(sf), mc);

        BridgeAim aim = new BridgeAim(new BlockPos(0, 26, 0), EnumFacing.SOUTH, new Vec3d(0, 0, -1));
        double[][] cases = {
            {0.5, 28.4, 1.6, 0, .33, .10, 0}, {0.5, 28.9, 1.9, 0.02, .2, .22, 0}, {0.7, 29.4, 2.3, -.03, .1, .3, 0},
            {0.5, 28.2, 1.4, 0, .42, .05, 0}, {0.4, 28.7, 2.6, .02, .0, .30, 0}, {0.5, 29.0, 1.2, 0, .25, .12, 0},
            {0.5, 28.6, 2.0, 0.0, .30, .20, 0}, {0.55, 28.3, 2.9, -.02, .05, .26, 0},
        };
        float[] yaws = {172f, 180f, 188f, 176f};
        for (double[] c : cases) for (float yaw : yaws) for (int sign : new int[]{0, 1, -1}) {
            EntityPlayerSP p = player(c[0], c[1], c[2], c[3], c[4], c[5], false, 56f);
            SpeedFinish m = new SpeedFinish(aim, p, yaw, 0, 0, 0, 0, sign, .5f, 0f, null);
            System.out.println("CASE " + Arrays.toString(c) + " yaw=" + yaw + " sign=" + sign);
            System.out.println(" metrics tl=" + m.ticksToLanding() + " adv=" + f(m.landingAdvance()) + " fwd=" + f(m.forwardSpeedAtLanding())
                + " foot=" + m.hasLandingFooting() + " sideC=" + f(m.sideExitCost(1, true)) + " sideU=" + f(m.sideExitCost(-1, false)));
            Vec3d heading = rotation(0, yaw);
            Vec3d eye = getEyePos(p);
            for (int i = 0; i < 5; i++) System.out.println(" window" + i + "=" + w(SpeedFinish.window(aim, aim.speedFace(i), eye, heading, 4.5, .035)));
            for (int entry : new int[]{0, 2, 3, 4}) for (boolean exact : new boolean[]{true, false}) for (boolean fb : new boolean[]{false, true}) {
                SpeedFinish.ClassicLook l = m.classicLook(entry, exact ? SpeedFinish.FirstContact.EXACT : SpeedFinish.FirstContact.WIDEST, fb);
                System.out.println(" look(" + entry + "," + exact + "," + fb + ")=" + (l == null ? "null" : f(l.pitch) + " turn=" + l.turnTicks + " dip=" + f(l.dip) + " cap=" + l.capLast + " from=" + l.dipFrom + " until=" + l.dipUntil + " fourth=" + l.fourthTick));
            }
            for (int first = 2; first <= 4; first++) {
                System.out.println(" recovery(" + first + ",f,f)=" + rec(m.recovery(first, false, false)));
                System.out.println(" recovery(" + first + ",t,t)=" + rec(m.recovery(first, true, true)));
                System.out.println(" recovery(" + first + ",t,f)=" + rec(m.recovery(first, true, false)));
                for (int rise = 0; rise <= 3; rise++) System.out.println(" supports(" + first + "," + rise + ")=" + rec(m.supportsOnly(first, rise)));
            }
        }
    }
    static Vec3d rotation(float pitch, float yaw) { return Legacy.rotation(pitch, yaw); }
    static Vec3d getEyePos(EntityPlayerSP p) { return Legacy.getEyePos(p); }
}

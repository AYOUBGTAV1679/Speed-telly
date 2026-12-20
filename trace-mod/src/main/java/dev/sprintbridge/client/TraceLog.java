package dev.sprintbridge.client;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MovingObjectPosition;

/**
 * MODIFICATION NOTICE (GPL-3.0-only, see LICENSE): this file was ADDED on 2026-12-20 to the original Speed Telly mod
 * by DanielAtias. It only RECORDS what the mod does (position, camera angles, keys, clicks) into a CSV so the
 * movement can be studied and reproduced. It changes no behaviour of the mod.
 *
 * Output: <minecraft dir>/speedtelly-trace/trace_yyyyMMdd_HHmmss.csv
 *   T rows = once per client tick (20/s), F rows = once per rendered frame (camera angles only), E rows = events.
 */
final class TraceLog {
    private static BufferedWriter out;
    private static long t0;
    private static long tickNo;
    private static boolean wasOwned;
    private static DatagramSocket sock;
    private static InetAddress local;

    /** live stream to the Speed Telly Bridge app (UDP 127.0.0.1:25577): lets the app record this mod's movement */
    private static void send(String text) {
        try {
            if (sock == null) { sock = new DatagramSocket(); local = InetAddress.getByName("127.0.0.1"); }
            byte[] b = text.getBytes("US-ASCII");
            sock.send(new DatagramPacket(b, b.length, local, 25577));
        } catch (Throwable ignored) { }
    }

    private static void open() {
        if (out != null) return;
        try {
            File dir = new File(Minecraft.getMinecraft().mcDataDir, "speedtelly-trace");
            dir.mkdirs();
            File f = new File(dir, "trace_" + new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date()) + ".csv");
            out = new BufferedWriter(new FileWriter(f), 1 << 16);
            t0 = System.nanoTime();
            out.write("kind,ms,tick,x,y,z,mx,my,mz,yaw,pitch,ground,sprint,fwd,back,left,right,jump,use,owned,hit,bx,by,bz,side,event\n");
        } catch (Throwable ignored) { out = null; }
    }

    private static String ms() { return String.format(Locale.ROOT, "%.2f", (System.nanoTime() - t0) / 1e6); }

    private static void write(String s) { try { if (out != null) out.write(s); } catch (Throwable ignored) { } }

    /** end of every client tick */
    static void tick(Minecraft mc) {
        try {
            EntityPlayer p = mc.thePlayer;
            if (p == null || mc.theWorld == null) { close(); return; }
            boolean owned = SprintBridge.controlsLook();
            tickNo++;
            MovingObjectPosition m = mc.objectMouseOver;
            int hit = 0, bx = 0, by = 0, bz = 0, side = -1;
            if (m != null && m.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
                hit = 1; bx = m.getBlockPos().getX(); by = m.getBlockPos().getY(); bz = m.getBlockPos().getZ(); side = m.sideHit.ordinal();
            }
            send(String.format(Locale.ROOT, "STR1 %d %.4f %.4f %.4f %.4f %.4f %.4f %.3f %.3f %d %d %d %d %d %d %d %d %d %d %d %d %d %d",
                    tickNo, p.posX, p.posY, p.posZ, p.motionX, p.motionY, p.motionZ, p.rotationYaw, p.rotationPitch,
                    p.onGround ? 1 : 0, p.isSprinting() ? 1 : 0,
                    mc.gameSettings.keyBindForward.isKeyDown() ? 1 : 0, mc.gameSettings.keyBindBack.isKeyDown() ? 1 : 0,
                    mc.gameSettings.keyBindLeft.isKeyDown() ? 1 : 0, mc.gameSettings.keyBindRight.isKeyDown() ? 1 : 0,
                    mc.gameSettings.keyBindJump.isKeyDown() ? 1 : 0, mc.gameSettings.keyBindUseItem.isKeyDown() ? 1 : 0,
                    owned ? 1 : 0, hit, bx, by, bz, side));
            // only the CSV is limited to bridging: while the bridge owns the camera, plus 3 s after it lets go
            if (out == null) { if (!owned) return; open(); }
            write(String.format(Locale.ROOT, "T,%s,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%.4f,%.3f,%.3f,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,\n",
                    ms(), tickNo, p.posX, p.posY, p.posZ, p.motionX, p.motionY, p.motionZ, p.rotationYaw, p.rotationPitch,
                    p.onGround ? 1 : 0, p.isSprinting() ? 1 : 0,
                    mc.gameSettings.keyBindForward.isKeyDown() ? 1 : 0, mc.gameSettings.keyBindBack.isKeyDown() ? 1 : 0,
                    mc.gameSettings.keyBindLeft.isKeyDown() ? 1 : 0, mc.gameSettings.keyBindRight.isKeyDown() ? 1 : 0,
                    mc.gameSettings.keyBindJump.isKeyDown() ? 1 : 0, mc.gameSettings.keyBindUseItem.isKeyDown() ? 1 : 0,
                    owned ? 1 : 0, hit, bx, by, bz, side));
            if (owned) idle = 0; else idle++;
            if (idle > 60) { close(); }
        } catch (Throwable ignored) { }
    }

    private static int idle;

    /** start of every rendered frame: the camera angles the mod produced for that frame */
    static void frame(Minecraft mc, float partial) {
        try {
            if (mc.thePlayer == null) return;
            EntityPlayer p = mc.thePlayer;
            send(String.format(Locale.ROOT, "STF1 %.3f %.3f %d", p.rotationYaw, p.rotationPitch, SprintBridge.controlsLook() ? 1 : 0));
            if (out == null) return;
            write(String.format(Locale.ROOT, "F,%s,%d,,,,,,,%.3f,%.3f,,,,,,,,,,,,,,,\n", ms(), tickNo, p.rotationYaw, p.rotationPitch));
        } catch (Throwable ignored) { }
    }

    /** the mod fired a place-block click */
    static void mark(String what) {
        send("STE1 " + what);
        try { if (out != null) write(String.format(Locale.ROOT, "E,%s,%d,,,,,,,,,,,,,,,,,,,,,,,%s\n", ms(), tickNo, what)); } catch (Throwable ignored) { }
    }

    private static void close() {
        try { if (out != null) { out.flush(); out.close(); } } catch (Throwable ignored) { }
        out = null; idle = 0;
    }
}

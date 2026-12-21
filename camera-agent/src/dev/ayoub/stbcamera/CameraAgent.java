package dev.ayoub.stbcamera;
import java.lang.instrument.Instrumentation;
/** Dynamically loaded into Minecraft; this is not a Forge mod. */
public final class CameraAgent {
    private CameraAgent() { }
    public static void premain(String args, Instrumentation inst) { start(args, inst); }
    public static void agentmain(String args, Instrumentation inst) { start(args, inst); }
    private static synchronized void start(String args, Instrumentation inst) {
        int port = 47623;
        if (args != null) for (String item : args.split(",")) {
            String[] pair = item.trim().split("=", 2);
            if (pair.length == 2 && "port".equalsIgnoreCase(pair[0]))
                try { port = Integer.parseInt(pair[1]); } catch (NumberFormatException ignored) { }
        }
        CameraServer.start(port, inst);
    }
}

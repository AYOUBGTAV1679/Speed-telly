package dev.ayoub.stbcamera;
import java.lang.instrument.Instrumentation;
/** Dynamically loaded into Minecraft; this is not a Forge mod. */
public final class CameraAgent {
    private CameraAgent() { }
    public static void premain(String args, Instrumentation inst) { start(args, inst); }
    public static void agentmain(String args, Instrumentation inst) { start(args, inst); }
    private static synchronized void start(String args, Instrumentation inst) {
        int port = 47623;
        boolean diagOnly = args != null && args.contains("mode=diag");
        if (args != null) for (String item : args.split(",")) {
            String[] pair = item.trim().split("=", 2);
            if (pair.length == 2 && "port".equalsIgnoreCase(pair[0]))
                try { port = Integer.parseInt(pair[1]); } catch (NumberFormatException ignored) { }
        }
        System.clearProperty("stbcamera.error");
        try {
            boolean minecraft = diagOnly;
            for (Class<?> c : inst.getAllLoadedClasses())
                if ("net.minecraft.client.Minecraft".equals(c.getName())) { minecraft = true; break; }
            String mode = diagOnly ? "diag" : minecraft ? "normal" : ObfClient.find(inst) ? "obf" : null;
            if (mode == null) throw new IllegalStateException(
                    "This JVM has no net.minecraft.client.Minecraft class. It is not Minecraft Forge, or Forge is still loading.");
            CameraServer.start(port, inst, mode);
        } catch (Exception ex) {
            String why = ex instanceof java.net.BindException
                    ? "Port " + port + " is already in use (another attached Minecraft?). Close it and retry."
                    : String.valueOf(ex.getMessage());
            System.setProperty("stbcamera.error", why);
            throw new IllegalStateException(why, ex);
        }
    }
}

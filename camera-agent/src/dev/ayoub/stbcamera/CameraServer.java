package dev.ayoub.stbcamera;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.lang.instrument.Instrumentation;

/** Loopback-only persistent protocol: PING, STATUS, ENABLE, DISABLE, ROTATE, LOOK, TURN. */
final class CameraServer {
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private CameraServer() { }

    static synchronized void start(final int port, Instrumentation instrumentation, String mode) throws java.io.IOException {
        if (STARTED.get()) return;
        // Bind on the caller's thread so a failure reaches the EXE as a failed attach.
        final ServerSocket server = new ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"));
        STARTED.set(true);
        if ("diag".equals(mode)) GameCamera.diagOnly(instrumentation);
        else if ("obf".equals(mode)) GameCamera.startReadOnly(instrumentation);
        else GameCamera.start(instrumentation);
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try (ServerSocket owned = server) {
                    while (true) {
                        final Socket client = server.accept();
                        Thread h = new Thread(new Runnable() {
                            @Override public void run() { handle(client); }
                        }, "STB-Camera-Client");
                        h.setDaemon(true);
                        h.start();
                    }
                } catch (Exception ex) {
                    System.err.println("[STB Camera Agent] " + ex);
                    STARTED.set(false);
                }
            }
        }, "STB-Camera-Server");
        t.setDaemon(true);
        t.start();
    }

    /** Keep the connection open: the EXE reuses one TCP socket to avoid per-frame handshakes. */
    private static void handle(Socket socket) {
        boolean controlling = false;
        try (Socket s = socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(new java.io.OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true)) {
            s.setSoTimeout(0);
            String line;
            while ((line = in.readLine()) != null) {
                if (line.length() > 256) { out.println("ERR|BAD_REQUEST"); continue; }
                if (line.endsWith("HTTP/1.1")) break; // refuse browser requests
                String reply = dispatch(line);
                if (reply.matches("OK\\|(ENABLED|ROTATE|LOOK|TURN)")) controlling = true;
                out.println(reply);
                if (out.checkError()) break;
            }
        } catch (Exception ignored) {
        } finally {
            // A crashed or closed controller must never leave the camera held.
            if (controlling) GameCamera.disable();
        }
    }

    private static String dispatch(String line) {
        if (line == null || line.trim().isEmpty()) return "ERR|BAD_REQUEST";
        String[] p = line.trim().split("\\s+");
        String cmd = p[0].toUpperCase(Locale.ROOT);
        try {
            if ("PING".equals(cmd) && p.length == 1) return "PONG|1.0";
            if ("STATUS".equals(cmd) && p.length == 1) return GameCamera.status();
            if (GameCamera.readOnly && ("ENABLE".equals(cmd) || "LOOK".equals(cmd) || "ROTATE".equals(cmd)
                    || "TURN".equals(cmd) || "RESET".equals(cmd)))
                return "ERR|READ_ONLY|This client has no Forge; camera control is done by the EXE with mouse input";
            if ("CAL".equals(cmd) && p.length == 4)
                return GameCamera.readOnly ? ObfClient.calibrate(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])) : "CAL|?";
            if ("SOLID".equals(cmd) && p.length == 4)
                return GameCamera.readOnly ? ObfClient.solid(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])) : "SOLID|?";
            if ("AIM".equals(cmd) && p.length == 3)
                return GameCamera.readOnly ? ObfClient.aim(num(p[1]), num(p[2])) : "ERR|UNSUPPORTED";
            if ("STATE".equals(cmd) && p.length == 1) return GameCamera.state();
            if ("FRAME".equals(cmd) && p.length == 1) {
                if (!GameCamera.readOnly) return "FRAME|UNSUPPORTED";
                String s = GameCamera.status(), e = ObfClient.extra();
                return s.startsWith("OK|") && e.startsWith("EXTRA|ground") ? "FRAME|" + s.substring(3) + "|" + e.substring(6) : "FRAME|WAITING";
            }
            if ("EXTRA".equals(cmd) && p.length == 1) return GameCamera.readOnly ? ObfClient.extra() : "EXTRA|UNSUPPORTED";
            if ("WATCH".equals(cmd) && p.length <= 2) return ObfClient.startWatch(p.length == 2 ? Math.max(1000L, Math.min(15000L, Long.parseLong(p[1]))) : 8000L);
            if ("WATCH_RESULT".equals(cmd) && p.length == 1) return ObfClient.watchResult();
            if ("DIAG".equals(cmd) && p.length == 1) return GameCamera.diagnose();
            if ("CORE_STATUS".equals(cmd) && p.length == 1) return GameCamera.embeddedCoreStatus();
            if ("CORE_PANIC".equals(cmd) && p.length == 1) { GameCamera.disable(); GameCamera.requestCorePanic(); return "OK|CORE_PANIC_QUEUED"; }
            if ("ENABLE".equals(cmd) && p.length == 1) { GameCamera.enable(); return "OK|ENABLED"; }
            if (("DISABLE".equals(cmd) || "STOP".equals(cmd)) && p.length == 1) {
                GameCamera.disable(); return "OK|DISABLED";
            }
            if ("ROTATE".equals(cmd) && p.length == 3) {
                GameCamera.rotate(num(p[1]), num(p[2])); return "OK|ROTATE";
            }
            if ("LOOK".equals(cmd) && p.length == 3) {
                GameCamera.look(num(p[1]), num(p[2])); return "OK|LOOK";
            }
            if ("TURN".equals(cmd) && p.length == 4) {
                GameCamera.turn(num(p[1]), num(p[2]), Math.max(1L, Math.min(10000L, Long.parseLong(p[3]))));
                return "OK|TURN";
            }
            if ("RESET".equals(cmd) && p.length == 1) {
                GameCamera.disable(); GameCamera.reset(); return "OK|RESET";
            }
            return "ERR|UNKNOWN_COMMAND";
        } catch (Exception ex) {
            String message = String.valueOf(ex.getMessage()).replace('|', '/').replace('\n', ' ');
            return "ERR|" + message;
        }
    }

    private static double num(String text) {
        double n = Double.parseDouble(text);
        if (Double.isNaN(n) || Double.isInfinite(n) || Math.abs(n) > 100000.0)
            throw new NumberFormatException("invalid range");
        return n;
    }
}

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
/** Loopback-only protocol: PING, STATUS, ENABLE, DISABLE, ROTATE, LOOK, TURN. */
final class CameraServer {
    private static final AtomicBoolean STARTED = new AtomicBoolean(false);
    private CameraServer() { }
    static void start(final int port) {
        if (!STARTED.compareAndSet(false, true)) return;
        GameCamera.start();
        Thread t = new Thread(new Runnable() {
            @Override public void run() {
                try (ServerSocket server = new ServerSocket(port, 32, InetAddress.getByName("127.0.0.1"))) {
                    while (true) {
                        final Socket client = server.accept();
                        Thread h = new Thread(new Runnable() {
                            @Override public void run() { handle(client); }
                        }, "STB-Camera-Client");
                        h.setDaemon(true); h.start();
                    }
                } catch (Exception ex) {
                    System.err.println("[STB Camera Agent] " + ex); STARTED.set(false);
                }
            }
        }, "STB-Camera-Server");
        t.setDaemon(true); t.start();
    }
    private static void handle(Socket socket) {
        try (Socket s = socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             PrintWriter out = new PrintWriter(s.getOutputStream(), true)) {
            s.setSoTimeout(1000);
            String line = in.readLine();
            if (line == null || line.length() > 256) { out.println("ERR|BAD_REQUEST"); return; }
            String[] p = line.trim().split("\\s+");
            String cmd = p[0].toUpperCase(Locale.ROOT);
            try {
                if ("PING".equals(cmd)) out.println("PONG|1.0");
                else if ("STATUS".equals(cmd)) out.println(GameCamera.status());
                else if ("ENABLE".equals(cmd)) { GameCamera.enable(); out.println("OK|ENABLED"); }
                else if ("DISABLE".equals(cmd) || "STOP".equals(cmd)) { GameCamera.disable(); out.println("OK|DISABLED"); }
                else if ("ROTATE".equals(cmd) && p.length == 3) { GameCamera.rotate(num(p[1]), num(p[2])); out.println("OK|ROTATE"); }
                else if ("LOOK".equals(cmd) && p.length == 3) { GameCamera.look(num(p[1]), num(p[2])); out.println("OK|LOOK"); }
                else if ("TURN".equals(cmd) && p.length == 4) {
                    GameCamera.turn(num(p[1]), num(p[2]), Math.max(1L, Math.min(10000L, Long.parseLong(p[3]))));
                    out.println("OK|TURN");
                } else if ("RESET".equals(cmd)) { GameCamera.disable(); GameCamera.reset(); out.println("OK|RESET"); }
                else out.println("ERR|UNKNOWN_COMMAND");
            } catch (Exception ex) {
                out.println("ERR|" + String.valueOf(ex.getMessage()).replace('|', '/').replace('\n', ' '));
            }
        } catch (Exception ignored) { }
    }
    private static double num(String text) {
        double n = Double.parseDouble(text);
        if (Double.isNaN(n) || Double.isInfinite(n) || Math.abs(n) > 100000.0) throw new NumberFormatException("invalid range");
        return n;
    }
}

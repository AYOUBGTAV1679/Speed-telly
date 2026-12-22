package dev.ayoub.stbcamera.attach;
import com.sun.tools.attach.AgentInitializationException;
import com.sun.tools.attach.AgentLoadException;
import com.sun.tools.attach.VirtualMachine;
import java.io.File;
import java.util.Properties;

/** Probes, or loads the camera agent into, one JVM identified by PID. */
public final class AttachHelper {
    private AttachHelper() { }
    public static void main(String[] args) {
        try {
            if (args.length == 2 && "probe".equals(args[0])) {
                VirtualMachine vm = VirtualMachine.attach(args[1]);
                try {
                    Properties p = vm.getSystemProperties();
                    // Only the main class: the rest of the command holds access tokens.
                    String main = p.getProperty("sun.java.command", "").split(" ", 2)[0];
                    out("java.version", p.getProperty("java.version", ""));
                    out("java.home", p.getProperty("java.home", ""));
                    out("main", main);
                } finally { vm.detach(); }
                return;
            }
            if ((args.length == 3 || args.length == 4) && "attach".equals(args[0])) {
                File jar = new File(args[2]).getAbsoluteFile();
                if (!jar.isFile()) throw new IllegalArgumentException("Agent JAR not found: " + jar);
                VirtualMachine vm = VirtualMachine.attach(args[1]);
                try {
                    try {
                        vm.loadAgent(jar.getPath(), "port=47623" + (args.length == 4 ? "," + args[3] : ""));
                    } catch (AgentLoadException | AgentInitializationException ex) {
                        // A newer tool with a Java 8 target reports results as bare numbers:
                        // "0" is success, others (e.g. 102) mean agentmain threw.
                        String why = vm.getSystemProperties().getProperty("stbcamera.error", "");
                        if (why.length() > 0) throw new IllegalStateException(why);
                        String m = String.valueOf(ex.getMessage());
                        if (!m.equals("0") && !m.endsWith(": 0")) throw ex;
                    }
                    System.out.println("ATTACHED|" + args[1]);
                } finally { vm.detach(); }
                return;
            }
            System.err.println("Usage: probe <pid> | attach <pid> <agent.jar>");
            System.exit(2);
        } catch (Throwable ex) {
            System.err.println("ATTACH_ERROR|" + ex.getClass().getSimpleName() + "|" + ex.getMessage());
            System.exit(1);
        }
    }
    private static void out(String key, String value) { System.out.println(key + "=" + value); }
}

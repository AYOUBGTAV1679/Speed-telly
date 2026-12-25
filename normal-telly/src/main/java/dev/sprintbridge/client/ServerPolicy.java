package dev.sprintbridge.client;

import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Local exact-host policy. Checking a name never performs a DNS lookup. */
public final class ServerPolicy {
    private ServerPolicy() {}

    public interface GuardedConnection {}
    public static final String BLOCKED = "Speed Telly is disabled on this server. Remove the mod and restart Minecraft to join.";
    static final String INVALID = "Speed Telly is disabled because its server protection did not load. Reinstall the original mod.";
    private static final String[] NAMES = {
        "bridger.land", "cracked.bridger.land", "sword.rip", "mcplayhd.net"
    };
    private static final Set<String> DENIED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(NAMES)));

    public static boolean blocked(String address) {
        if (address == null) return false;
        String host = address.trim();
        int colon = host.indexOf(':');
        if (colon > 0 && colon == host.lastIndexOf(':')) host = host.substring(0, colon).trim();
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length()-1);
        if (host.isEmpty() || host.indexOf(':') >= 0) return false;
        try {
            host = IDN.toASCII(host).toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalidHost) {
            return false;
        }
        if (host.endsWith(".")) host = host.substring(0, host.length()-1);
        return DENIED.contains(host);
    }

    // Pin the distributed list independently of the matcher. This is an
    // integrity check for this release, not proof against a rebuilt client.
    static boolean verified(Class<?> connectScreen) {
        if (!GuardedConnection.class.isAssignableFrom(connectScreen)) return false;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(String.join("\n", NAMES).getBytes(StandardCharsets.US_ASCII));
            if (!MessageDigest.isEqual(digest, Base64.getDecoder().decode("8YcYq1V1ilhRGr3P5+5DdJFsSKTqFYJtZrLrcCWmM6E="))) return false;
            for (String host : NAMES) {
                if (!blocked(host) || !blocked(host.toUpperCase(Locale.ROOT) + ".:25565")
                        || blocked(host + ".invalid")) return false;
            }
            return true;
        } catch (NoSuchAlgorithmException unavailable) {
            return false;
        }
    }
}

package dev.sprintbridge.client;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.Properties;

/** Portable preset. Physical units stay here so both game versions use the same scale. */
final class OffsetProfile {
    enum Axis {
        EDGE_TRAVEL("Landing target", (MAX_LANDING - MIN_LANDING) / 1000.0), RELEASE_SPREAD("Final turn spread", 9.9), TURN_YAW("Turnout yaw", 0.8), PLACEMENT_YAW("Classic placement yaw", 1.0),
        FLAT_ENTRY("Flat entry yaw", 0.8), FLAT_EXIT("Flat exit yaw", 0.8),
        FORWARD_PITCH("Forward pitch", 1.0), RETURN_PITCH("Return pitch", 0.4),
        FACE("Classic hit height", 0.025), DIP("Final pitch dip", 0.6),
        FLAT_FACE("Flat hit height", 0.025), LIFT("Opening pre-aim height", 0.09),
        BOW("Flat stroke curvature", 0.15), RETURN_BOW("Return curvature", 0.06),
        LANE("Lateral lane target", 0.012), LANDING("Landing inset", 0.006),
        PLACE_PEAK("Placement turn peak", 0.015), RETURN_PEAK("Return turn peak", 0.015),
        EASE("Last-block easing", 0.025), FLAT_RETURN_PEAK("Return turn peak", 0.015),
        FLAT_RETURN_BOW("Return curvature", 0.06), FLAT_LANE("Exit lane", 0.012),
        FLAT_TURNOUT("Turnout yaw", 0.8), OPEN_GROUND("Opening ground aim", 0.025),
        OPEN_CORNER("Opening corner radius", 0.15), SPEED_ENTRY("Placement turn timing", 0.015),
        POST_FLAT("Post-flat turn lead-in", 0.02),
        START_YAW("Run-up starting yaw", 0.8), START_PITCH("Run-up starting pitch", 1.2),
        START_VAR("Starting aim spread", 0.65), OPEN_TIME("Opening sight hold", 0.08),
        FLAT_VAR("Flat turn variation", 0.025), SPEED_VAR("Speed turn variation", 0.06),
        SPEED_KEYS("Strafe timing", 0.06), FLAT_KEYS("Strafe timing", 0.06),
        SPEED_CLICK("First contact preference", 2.0), FLAT_CLICK("Use contact phase", 0.012),
        SPEED_PITCH_ARC("Entry pitch curvature", 0.08), SPEED_DIP_TIME("Entry pitch timing", 0.025),
        SPEED_YAW_SPREAD("Placement yaw spread", 0.08), FLAT_YAW_SPREAD("Entry yaw spread", 0.15),
        OPEN_RATE("Run-up look speed", 0.18), FLAT_RATE("Stroke entry speed", 0.15),
        FLAT_CREST("Chained pre-aim timing", 0.015),
        SPEED_RHYTHM("Turn speed variation", 0.040), FLAT_RHYTHM("Turn speed variation", 0.040),
        GAIN_HEADING("4B final yaw", 0.25), GAIN_HEIGHT("4B final contact height", 0.018),
        CLUTCH_SIDE("Clutch aim across face", .14), CLUTCH_HEIGHT("Clutch hit height", .18),
        CLUTCH_SPREAD("Clutch aim spread", .035), CLUTCH_EASE("Clutch easing", .4),
        HH_SIDE("HH aim across face", .14), HH_HEIGHT("HH hit height", .18),
        HH_SPREAD("HH aim spread", .035), HH_EASE("HH easing", .4);

        boolean finish() { return name().startsWith("CLUTCH_") || name().startsWith("HH_"); }
        boolean flat() {
            switch (this) {
                case FLAT_RHYTHM: case FLAT_YAW_SPREAD: case OPEN_RATE: case FLAT_RATE: case FLAT_CREST: case START_YAW: case START_PITCH: case START_VAR: case OPEN_TIME: case FLAT_VAR:
                case FLAT_KEYS: case FLAT_CLICK: case FLAT_ENTRY: case FLAT_EXIT: case FORWARD_PITCH: case FLAT_FACE: case LIFT:
                case BOW: case PLACE_PEAK: case FLAT_RETURN_PEAK: case FLAT_RETURN_BOW:
                case FLAT_LANE: case FLAT_TURNOUT: case OPEN_GROUND: case OPEN_CORNER: return true;
                default: return false;
            }
        }
        int minimum() {
            if (this == EDGE_TRAVEL) return LEGACY_LANDING;
            return this == RELEASE_SPREAD ? 0 : 1;
        }

        int maximum() {
            if (this == EDGE_TRAVEL) return MAX_LANDING;
            return this == RELEASE_SPREAD ? 99 : 100;
        }

        final String label;
        final double range;
        Axis(String label, double range) { this.label = label; this.range = range; }
    }
    static final int MIN_LANDING = 270;
    // The first slider stop selects the original footprint rule. It is not a coordinate.
    static final int LEGACY_LANDING = MIN_LANDING - 1;
    static final int MAX_LANDING = 570;
    static final String EXT = ".telly";
    enum Group {
        SPEED("Speeds"), FLAT("4BF"), FIVE("5BF"), FOUR("4B speed"), BUILDUP("Buildup"), CLUTCH("Clutch"), HH("HH");

        final String label;
        Group(String label) { this.label = label; }

        boolean centered() { return this == FOUR || this == BUILDUP; }

        boolean shows(Axis axis) {
            if (this == CLUTCH) return axis.name().startsWith("CLUTCH_");
            if (this == HH) return axis.name().startsWith("HH_");
            if (axis.finish()) return false;
            if (this == FIVE && (axis == Axis.FLAT_CREST || axis == Axis.FLAT_LANE)) return false;
            if (axis == Axis.EDGE_TRAVEL) return true;
            if (axis.flat()) return this == FLAT || this == FIVE;
            if (this == FLAT || this == FIVE) return false;
            if (axis == Axis.GAIN_HEADING || axis == Axis.GAIN_HEIGHT) return this == FOUR;
            if (axis == Axis.LANE && centered()) return false;
            // The six-block extension has its own yaw and contact height.
            return this != FOUR || axis != Axis.EASE;
        }
    }

    // Speeds and flats retain the original shared landing target. Each centered
    // speed type owns a complete set of values, including its landing target.
    private static final Group[] SEPARATE_GROUPS = {Group.FOUR, Group.BUILDUP};
    private final int[] levels = new int[Axis.values().length];
    private final int[] four = new int[levels.length], buildup = new int[levels.length];
    private final int[] five = new int[levels.length];
    boolean enabled = true, center = true, fiveFlat = true;
    int turn = 100;
    private int fourTurn = 100, buildupTurn = 100;

    OffsetProfile() {
        Arrays.fill(levels, 50);
        set(Axis.START_VAR, 1);
        set(Axis.RELEASE_SPREAD, 30);
        set(Axis.EDGE_TRAVEL, MAX_LANDING);
        inheritSpeedValues();
    }

    private void inheritSpeedValues() {
        System.arraycopy(levels, 0, five, 0, levels.length);
        System.arraycopy(levels, 0, four, 0, levels.length);
        System.arraycopy(levels, 0, buildup, 0, levels.length);
        fourTurn = buildupTurn = turn;
    }

    OffsetProfile copy() {
        OffsetProfile p = new OffsetProfile();
        System.arraycopy(levels, 0, p.levels, 0, levels.length);
        System.arraycopy(four, 0, p.four, 0, levels.length);
        System.arraycopy(buildup, 0, p.buildup, 0, levels.length);
        System.arraycopy(five, 0, p.five, 0, levels.length);
        p.fiveFlat = fiveFlat;
        p.center = center;
        p.enabled = enabled;
        p.turn = turn;
        p.fourTurn = fourTurn;
        p.buildupTurn = buildupTurn;
        return p;
    }

    int turn(Group group) {
        if (group == Group.FOUR) return fourTurn;
        if (group == Group.BUILDUP) return buildupTurn;
        return turn;
    }

    void setTurn(Group group, int value) {
        if (value < 0 || value > 100) throw new IllegalArgumentException("Turn must be 0 to 100");
        if (group == Group.FOUR) fourTurn = value;
        else if (group == Group.BUILDUP) buildupTurn = value;
        else turn = value;
    }

    private int[] values(Group group) {
        if (group == Group.FIVE) return five;
        if (group == Group.FOUR) return four;
        if (group == Group.BUILDUP) return buildup;
        return levels;
    }

    int level(Axis axis) { return level(Group.SPEED, axis); }
    int level(Group group, Axis axis) { return values(group)[axis.ordinal()]; }
    void set(Axis axis, int value) { set(Group.SPEED, axis, value); }
    void set(Group group, Axis axis, int value) {
        if (value < axis.minimum() || value > axis.maximum()) {
            throw new IllegalArgumentException(axis.label + " must be " + axis.minimum() + " to " + axis.maximum());
        }
        values(group)[axis.ordinal()] = value;
    }
    boolean usesLegacyLanding(Group group) {
        return enabled && level(group, Axis.EDGE_TRAVEL) == LEGACY_LANDING;
    }
    boolean hasLandingTarget(Group group) {
        return enabled && level(group, Axis.EDGE_TRAVEL) != LEGACY_LANDING;
    }
    double delta(Group group, Axis axis) {
        if (!enabled) return 0;
        int value = level(group, axis);
        if (axis == Axis.EDGE_TRAVEL) return Math.max(0, value - MIN_LANDING) / 1000.0;
        if (axis == Axis.RELEASE_SPREAD) return value / 10.0;
        if (axis == Axis.START_VAR) return axis.range * (value - 1) / 99.0;
        int d = value - 50;
        return axis.range * d / (d < 0 ? 49.0 : 50.0);
    }
    static OffsetProfile stock(boolean center) {
        OffsetProfile p = new OffsetProfile(); p.center = center; return p;
    }
    String encode() {
        StringBuilder s = new StringBuilder("format=SpeedTellyOffsets4\n");
        s.append("style=").append(center ? "Center" : "Side").append('\n');
        s.append("enabled=").append(enabled).append("\nlastBlockTurn=").append(turn).append('\n');
        for (Axis axis : Axis.values()) {
            if (Group.SPEED.shows(axis) || axis.flat() || axis.finish()) s.append(axis.name()).append('=').append(level(axis)).append('\n');
        }
        for (Group group : SEPARATE_GROUPS) {
            String prefix = group.name() + ".";
            s.append(prefix).append("lastBlockTurn=").append(turn(group)).append('\n');
            for (Axis axis : Axis.values()) {
                if (group.shows(axis)) s.append(prefix).append(axis.name()).append('=').append(level(group, axis)).append('\n');
            }
        }
        s.append("fiveFlat=").append(fiveFlat).append('\n');
        for (Axis axis : Axis.values()) {
            if (Group.FIVE.shows(axis)) s.append("FIVE.").append(axis.name()).append('=').append(level(Group.FIVE, axis)).append('\n');
        }
        return s.toString();
    }
    static OffsetProfile decode(String text) throws IOException {
        return decode(text, false);
    }
    private static OffsetProfile decode(String text, boolean activeSettings) throws IOException {
        Properties data = new Properties();
        try {
            data.load(new StringReader(text));
            boolean legacy = "SpeedTellyOffsets1".equals(data.getProperty("format"));
            boolean previous = "SpeedTellyOffsets2".equals(data.getProperty("format"));
            boolean separate = "SpeedTellyOffsets4".equals(data.getProperty("format"));
            if (!separate && !legacy && !previous && !"SpeedTellyOffsets3".equals(data.getProperty("format"))) throw new IllegalArgumentException();
            String style = data.getProperty("style"), enabled = data.getProperty("enabled");
            if (!("Side".equals(style) || "Center".equals(style)) ||
                !("true".equals(enabled) || "false".equals(enabled))) throw new IllegalArgumentException();
            OffsetProfile p = stock("Center".equals(style));
            p.enabled = Boolean.parseBoolean(enabled);
            p.turn = Integer.parseInt(data.getProperty("lastBlockTurn"));
            if (p.turn < 0 || p.turn > 100) throw new IllegalArgumentException();
            for (Axis a : Axis.values()) {
                // Finish values extend v4. Old readers ignore them and old files get neutral defaults.
                if (a.finish() && !data.containsKey(a.name())) continue;
                if (separate && !Group.SPEED.shows(a) && !a.flat() && !a.finish()) continue;
                if (!separate && a == Axis.RELEASE_SPREAD && !data.containsKey(a.name())) continue;
                int value = Integer.parseInt(data.getProperty(a.name()));
                if (a == Axis.EDGE_TRAVEL && legacy) {
                    if (value < 1 || value > 100) throw new IllegalArgumentException();
                    value = MIN_LANDING + (int)Math.round((value - 1) * (500 - MIN_LANDING) / 99.0);
                }
                p.set(a, value);
            }
            // Only the original percentage-based stock setting follows the current default.
            // Presets with a numeric landing coordinate retain that exact target.
            if (activeSettings && legacy && p.enabled && p.turn == 100) {
                OffsetProfile previousStock = stock(p.center);
                previousStock.set(Axis.EDGE_TRAVEL, p.level(Axis.EDGE_TRAVEL));
                if ((p.level(Axis.EDGE_TRAVEL) == 500 || p.level(Axis.EDGE_TRAVEL) == MIN_LANDING) && Arrays.equals(p.levels, previousStock.levels)) p.set(Axis.EDGE_TRAVEL, MAX_LANDING);
            }
            p.inheritSpeedValues();
            // Older v4 profiles inherit their flat settings until customized.
            String enableFive = data.getProperty("fiveFlat", "true");
            if (!enableFive.equals("true") && !enableFive.equals("false")) throw new IllegalArgumentException();
            p.fiveFlat = Boolean.parseBoolean(enableFive);
            for (Axis a : Axis.values()) {
                String key = "FIVE." + a.name();
                if (Group.FIVE.shows(a) && data.containsKey(key))
                    p.set(Group.FIVE, a, Integer.parseInt(data.getProperty(key)));
            }
            if (separate) {
                for (Group group : SEPARATE_GROUPS) {
                    String prefix = group.name() + ".";
                    p.setTurn(group, Integer.parseInt(data.getProperty(prefix + "lastBlockTurn")));
                    for (Axis axis : Axis.values()) {
                        if (group.shows(axis)) p.set(group, axis, Integer.parseInt(data.getProperty(prefix + axis.name())));
                    }
                }
            }
            return p;
        } catch (IllegalArgumentException e) { throw new IOException("Invalid Speed Telly offset preset", e); }
    }
    static OffsetProfile read(Path file) throws IOException {
        return read(file, false);
    }
    static OffsetProfile readActive(Path file) throws IOException {
        return read(file, true);
    }
    private static OffsetProfile read(Path file, boolean activeSettings) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[8193]; int n = 0, k;
            while (n < buf.length && (k = in.read(buf, n, buf.length - n)) > 0) n += k;
            if (n == buf.length) throw new IOException("Preset exceeds 8 KB");
            return decode(new String(buf, 0, n, StandardCharsets.UTF_8), activeSettings);
        }
    }
    void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = Files.createTempFile(file.getParent(), "offset-", ".tmp");
        try {
            Files.write(tmp, encode().getBytes(StandardCharsets.UTF_8));
            try { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
            catch (AtomicMoveNotSupportedException ex) { Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(tmp); }
    }
}

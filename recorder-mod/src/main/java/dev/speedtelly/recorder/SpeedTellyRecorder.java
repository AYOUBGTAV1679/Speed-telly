package dev.speedtelly.recorder;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

@Mod(modid = SpeedTellyRecorder.MODID, name = "SpeedTelly Recorder", version = "0.1.0", clientSideOnly = true)
public class SpeedTellyRecorder {
    public static final String MODID = "speedtellyrecorder";
    private final Minecraft mc = Minecraft.getMinecraft();
    private KeyBinding toggle;
    private boolean recording;
    private long startNanos;
    private JsonArray events = new JsonArray();
    private final boolean[] lastMouse = new boolean[3];
    private final boolean[] lastKeys = new boolean[7];
    private float lastYaw, lastPitch;
    private double pendingMouseX, pendingMouseY;
    private volatile JsonArray playbackEvents;
    private volatile JsonArray pendingPlaybackEvents;
    private volatile boolean playbackStopRequested;
    private int playbackIndex;
    private long playbackStartNanos;
    private Thread commandThread;

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        toggle = new KeyBinding("key.speedtellyrecorder.toggle", Keyboard.KEY_R, "key.categories.speedtellyrecorder");
        ClientRegistry.registerKeyBinding(toggle);
        MinecraftForge.EVENT_BUS.register(this);
        FMLCommonHandler.instance().bus().register(this);
        startCommandServer();
    }

    @SubscribeEvent
    public void onKey(InputEvent.KeyInputEvent event) {
        while (toggle.isPressed()) {
            if (recording) stopAndSave(); else startRecording();
        }
    }

    private void startRecording() {
        if (mc.thePlayer == null || mc.theWorld == null) return;
        events = new JsonArray();
        recording = true;
        startNanos = System.nanoTime();
        for (int i = 0; i < 3; i++) lastMouse[i] = Mouse.isButtonDown(i);
        lastYaw = mc.thePlayer.rotationYaw;
        lastPitch = mc.thePlayer.rotationPitch;
        pendingMouseX = pendingMouseY = 0.0;
        int[] startKeys = movementKeyCodes();
        for (int i = 0; i < 7; i++) {
            lastKeys[i] = keyState(i);
            // Record keys already held at the exact start edge; otherwise their key-down
            // transition happened before recording and playback would never see it.
            if (lastKeys[i]) add("k", startKeys[i], true);
        }
        for (int i = 0; i < 3; i++) {
            if (lastMouse[i]) add("b", i == 0 ? 2 : i == 1 ? 8 : 32, true);
        }
        mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText("§c● RECORDING §7— press R again to save"));
    }

    private void stopAndSave() {
        recording = false;
        try {
            File dir = new File(mc.mcDataDir, "speedtelly-recordings");
            if (!dir.exists() && !dir.mkdirs()) throw new IllegalStateException("Cannot create recordings directory");
            File out = new File(dir, "recording-" + System.currentTimeMillis() + ".stbr");
            JsonObject root = new JsonObject();
            root.addProperty("format", 1);
            root.addProperty("source", "SpeedTellyRecorder-Forge-1.8.9");
            root.addProperty("minecraft", "1.8.9");
            root.addProperty("created", System.currentTimeMillis() / 1000.0);
            root.add("events", events);
            try (DeflaterOutputStream deflater = new DeflaterOutputStream(new FileOutputStream(out));
                 Writer writer = new OutputStreamWriter(deflater, StandardCharsets.UTF_8)) {
                writer.write(root.toString());
            }
            mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText("§a[SpeedTelly] Saved " + events.size() + " events: " + out.getName()));
        } catch (Exception ex) {
            if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText("§c[SpeedTelly] Save failed: " + ex.getMessage()));
        }
    }

    private void add(String type, Object... values) {
        JsonArray row = new JsonArray();
        row.add(new JsonPrimitive((System.nanoTime() - startNanos) / 1000000.0));
        row.add(new JsonPrimitive(type));
        for (Object value : values) {
            if (value instanceof Boolean) row.add(new JsonPrimitive((Boolean) value));
            else if (value instanceof Number) row.add(new JsonPrimitive((Number) value));
            else row.add(new JsonPrimitive(String.valueOf(value)));
        }
        events.add(row);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        // Playback state is owned by the client thread. Network commands only publish
        // a pending recording, preventing races that could start at an old event index.
        if (pendingPlaybackEvents != null || playbackEvents != null || playbackStopRequested) {
            tickPlayback();
            return;
        }
        if (mc.thePlayer == null || !recording) return;
        float yaw = mc.thePlayer.rotationYaw;
        float pitch = mc.thePlayer.rotationPitch;
        float dyaw = yaw - lastYaw;
        while (dyaw > 180.0F) dyaw -= 360.0F;
        while (dyaw < -180.0F) dyaw += 360.0F;
        float dpitch = pitch - lastPitch;
        float sensitivity = mc.gameSettings.mouseSensitivity * 0.6F + 0.2F;
        float degreesPerMousePixel = sensitivity * sensitivity * sensitivity * 1.2F;
        pendingMouseX += dyaw / degreesPerMousePixel;
        pendingMouseY += -dpitch / degreesPerMousePixel;
        int mouseX = (int) Math.round(pendingMouseX);
        int mouseY = (int) Math.round(pendingMouseY);
        pendingMouseX -= mouseX;
        pendingMouseY -= mouseY;
        if (mouseX != 0 || mouseY != 0) add("m", mouseX, mouseY);
        lastYaw = yaw;
        lastPitch = pitch;
        int[] virtualKeys = movementKeyCodes();
        for (int i = 0; i < virtualKeys.length; i++) {
            boolean down = keyState(i);
            if (down != lastKeys[i]) add("k", virtualKeys[i], down);
            lastKeys[i] = down;
        }
        add("s", yaw, pitch, mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ, keyState(0), keyState(1), keyState(2), keyState(3),
                keyState(4), keyState(5), keyState(6));
        for (int i = 0; i < 3; i++) {
            boolean down = Mouse.isButtonDown(i);
            if (down != lastMouse[i]) add("b", i == 0 ? 2 : i == 1 ? 8 : 32, down);
            lastMouse[i] = down;
        }
    }

    private void startCommandServer() {
        commandThread = new Thread(() -> {
            try (DatagramSocket socket = new DatagramSocket(47621, InetAddress.getByName("127.0.0.1"))) {
                socket.setSoTimeout(1000);
                byte[] buffer = new byte[4096];
                while (!Thread.currentThread().isInterrupted()) {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    try {
                        socket.receive(packet);
                        String command = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                        String reply;
                        if (command.equals("STOP")) {
                            pendingPlaybackEvents = null;
                            playbackStopRequested = true;
                            reply = "OK STOP";
                        } else if (command.startsWith("START|")) {
                            String path = command.substring(6).trim();
                            try {
                                JsonObject root = readRecording(new File(path));
                                JsonArray rows = root.getAsJsonArray("events");
                                if (rows == null || rows.size() == 0) throw new IllegalArgumentException("Empty recording");
                                // Do not mutate client-thread playback fields from this socket thread.
                                // Publish a pending sequence; tickPlayback installs it atomically.
                                pendingPlaybackEvents = rows;
                                playbackStopRequested = false;
                                reply = "OK START";
                            } catch (Exception ex) {
                                reply = "ERR " + ex.getMessage();
                            }
                        } else {
                            reply = "ERR Unknown command";
                        }
                        byte[] response = reply.getBytes(StandardCharsets.UTF_8);
                        socket.send(new DatagramPacket(response, response.length, packet.getAddress(), packet.getPort()));
                    } catch (java.net.SocketTimeoutException ignored) {
                    }
                }
            } catch (Exception ex) {
                // Another game instance may already own the local control port.
            }
        }, "SpeedTelly-Local-Control");
        commandThread.setDaemon(true);
        commandThread.start();
    }

    private JsonObject readRecording(File file) throws Exception {
        try (InflaterInputStream in = new InflaterInputStream(new java.io.FileInputStream(file));
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) out.write(chunk, 0, n);
            return new com.google.gson.JsonParser().parse(new String(out.toByteArray(), StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    private void tickPlayback() {
        JsonArray pending = pendingPlaybackEvents;
        if (pending != null) {
            pendingPlaybackEvents = null;
            playbackIndex = 0;
            playbackStartNanos = System.nanoTime();
            playbackEvents = pending; // volatile publish after index and clock are initialized
        }
        if (playbackStopRequested) {
            playbackEvents = null;
            playbackStopRequested = false;
            releasePlaybackInputs();
            return;
        }
        JsonArray rows = playbackEvents;
        if (rows == null) return;
        double elapsed = (System.nanoTime() - playbackStartNanos) / 1000000.0;
        // Never let a large overdue batch monopolize Minecraft's render/client thread.
        // Process a bounded number of events per tick; remaining due events continue next tick.
        final int maxEventsPerTick = 128;
        int processed = 0;
        while (playbackIndex < rows.size() && processed < maxEventsPerTick) {
            JsonArray row = rows.get(playbackIndex).getAsJsonArray();
            if (row == null || row.size() < 2) {
                playbackIndex++;
                processed++;
                continue;
            }
            if (row.get(0).getAsDouble() > elapsed) break;
            applyPlaybackEvent(row);
            playbackIndex++;
            processed++;
        }
        if (playbackIndex >= rows.size()) {
            playbackEvents = null;
            releasePlaybackInputs();
            if (mc.thePlayer != null) mc.thePlayer.addChatMessage(new net.minecraft.util.ChatComponentText("§a[SpeedTelly] Playback finished."));
        }
    }

    private void applyPlaybackEvent(JsonArray row) {
        String type = row.get(1).getAsString();
        if ("s".equals(type) && mc.thePlayer != null) {
            mc.thePlayer.rotationYaw = row.get(2).getAsFloat();
            mc.thePlayer.rotationPitch = row.get(3).getAsFloat();
            // The snapshot is authoritative: restore all movement-key states every tick.
            // This prevents a missed edge or a key-state reset by Minecraft from freezing replay.
            if (row.size() >= 14) {
                int[] keys = movementKeyCodes();
                for (int i = 0; i < 7; i++) {
                    KeyBinding.setKeyBindState(keys[i], row.get(7 + i).getAsBoolean());
                }
            }
        } else if ("k".equals(type)) {
            KeyBinding.setKeyBindState(row.get(2).getAsInt(), row.get(3).getAsBoolean());
        } else if ("b".equals(type)) {
            int flag = row.get(2).getAsInt();
            boolean down = row.get(3).getAsBoolean();
            if (flag == 2) KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), down);
            else if (flag == 8) KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), down);
        }
    }

    private void releasePlaybackInputs() {
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
    }

    private int[] movementKeyCodes() {
        return new int[] {
            mc.gameSettings.keyBindForward.getKeyCode(),
            mc.gameSettings.keyBindBack.getKeyCode(),
            mc.gameSettings.keyBindLeft.getKeyCode(),
            mc.gameSettings.keyBindRight.getKeyCode(),
            mc.gameSettings.keyBindJump.getKeyCode(),
            mc.gameSettings.keyBindSprint.getKeyCode(),
            mc.gameSettings.keyBindSneak.getKeyCode()
        };
    }

    private boolean keyState(int index) {
        switch (index) {
            case 0: return mc.gameSettings.keyBindForward.isKeyDown();
            case 1: return mc.gameSettings.keyBindBack.isKeyDown();
            case 2: return mc.gameSettings.keyBindLeft.isKeyDown();
            case 3: return mc.gameSettings.keyBindRight.isKeyDown();
            case 4: return mc.gameSettings.keyBindJump.isKeyDown();
            case 5: return mc.gameSettings.keyBindSprint.isKeyDown();
            case 6: return mc.gameSettings.keyBindSneak.isKeyDown();
            default: return false;
        }
    }

    @SubscribeEvent
    public void onInteract(PlayerInteractEvent event) {
        if (!recording || event.world == null || !event.world.isRemote || event.entityPlayer != mc.thePlayer) return;
        if (event.action == PlayerInteractEvent.Action.LEFT_CLICK_BLOCK) add("a", "left_block", event.pos.getX(), event.pos.getY(), event.pos.getZ());
        else if (event.action == PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK) add("a", "right_block", event.pos.getX(), event.pos.getY(), event.pos.getZ());
        else if (event.action == PlayerInteractEvent.Action.RIGHT_CLICK_AIR) add("a", "right_air");
    }

    @SubscribeEvent
    public void onOverlay(RenderGameOverlayEvent.Text event) {
        if (recording) event.left.add("§c§l● RECORDING §f" + String.format("%.1fs", (System.nanoTime() - startNanos) / 1.0e9));
    }
}
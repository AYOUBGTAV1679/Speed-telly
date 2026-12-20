package dev.speedtelly.recorder;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraftforge.client.ClientRegistry;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.zip.DeflaterOutputStream;

@Mod(modid = SpeedTellyRecorder.MODID, name = "SpeedTelly Recorder", version = "0.1.0", clientSideOnly = true)
public class SpeedTellyRecorder {
    public static final String MODID = "speedtellyrecorder";
    private final Minecraft mc = Minecraft.getMinecraft();
    private KeyBinding toggle;
    private boolean recording;
    private long startNanos;
    private final JsonArray events = new JsonArray();
    private final boolean[] lastMouse = new boolean[3];

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        toggle = new KeyBinding("key.speedtellyrecorder.toggle", Keyboard.KEY_R, "key.categories.speedtellyrecorder");
        ClientRegistry.registerKeyBinding(toggle);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onKey(InputEvent.KeyInputEvent event) {
        while (toggle.isPressed()) {
            if (recording) stopAndSave(); else startRecording();
        }
    }

    private void startRecording() {
        if (mc.thePlayer == null || mc.theWorld == null) return;
        while (events.size() > 0) events.remove(0);
        recording = true;
        startNanos = System.nanoTime();
        for (int i = 0; i < 3; i++) lastMouse[i] = Mouse.isButtonDown(i);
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
        row.add((System.nanoTime() - startNanos) / 1000000.0);
        row.add(type);
        for (Object value : values) {
            if (value instanceof Boolean) row.add((Boolean) value);
            else if (value instanceof Number) row.add((Number) value);
            else row.add(String.valueOf(value));
        }
        events.add(row);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !recording || mc.thePlayer == null) return;
        add("s", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                mc.gameSettings.keyBindForward.isKeyDown(), mc.gameSettings.keyBindBack.isKeyDown(),
                mc.gameSettings.keyBindLeft.isKeyDown(), mc.gameSettings.keyBindRight.isKeyDown(),
                mc.gameSettings.keyBindJump.isKeyDown(), mc.gameSettings.keyBindSprint.isKeyDown(),
                mc.gameSettings.keyBindSneak.isKeyDown());
        for (int i = 0; i < 3; i++) {
            boolean down = Mouse.isButtonDown(i);
            if (down != lastMouse[i]) add("b", i == 0 ? 1 : i == 1 ? 2 : 4, down);
            lastMouse[i] = down;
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
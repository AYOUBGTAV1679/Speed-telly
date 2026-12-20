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
    private JsonArray events = new JsonArray();
    private final boolean[] lastMouse = new boolean[3];
    private final boolean[] lastKeys = new boolean[7];
    private float lastYaw, lastPitch;
    private double pendingMouseX, pendingMouseY;

    @Mod.EventHandler
    public void init(FMLInitializationEvent event) {
        toggle = new KeyBinding("key.speedtellyrecorder.toggle", Keyboard.KEY_R, "key.categories.speedtellyrecorder");
        ClientRegistry.registerKeyBinding(toggle);
        MinecraftForge.EVENT_BUS.register(this);
        FMLCommonHandler.instance().bus().register(this);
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
        for (int i = 0; i < 7; i++) lastKeys[i] = keyState(i);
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
        if (event.phase != TickEvent.Phase.END || !recording || mc.thePlayer == null) return;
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
        int[] virtualKeys = {0x57, 0x53, 0x41, 0x44, 0x20, 0x11, 0x10};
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
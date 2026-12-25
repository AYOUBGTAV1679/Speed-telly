package com.example.telly;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.input.Keyboard;

@Mod(modid = "tellybridge", name = "Telly Bridge Practice", version = "1.0", clientSideOnly = true)
public class TellyBridgeMod {
    private final Minecraft mc = Minecraft.getMinecraft();
    private final KeyBinding toggle = new KeyBinding("Hold to Telly", Keyboard.KEY_B, "Telly Bridge");

    private boolean active;
    private EnumFacing dir;
    private BlockPos start;   // the block under the player when starting
    private int placed;       // blocks placed in front of start
    private int tick;          // position inside the current cycle
    private static final int CYCLE = 20;
    private float baseYaw;

    // Degrees away from forward on each tick of the cycle
    private static final float[] TURN = {0, 0, 45, 120, 180, 180, 180, 180, 180, 180,
                                         180, 180, 180, 180, 180, 180, 180, 135, 60, 0};
    private float fromYaw, fromPitch, toYaw, toPitch;
    private boolean smoothing;

    // Interpolate the camera between ticks so turns are not choppy
    @SubscribeEvent
    public void onRender(TickEvent.RenderTickEvent e) {
        EntityPlayerSP p = mc.thePlayer;
        if (e.phase != TickEvent.Phase.START || !smoothing || !active || p == null) return;
        float t = e.renderTickTime;
        p.rotationYaw = p.prevRotationYaw = fromYaw + (toYaw - fromYaw) * t;
        p.rotationPitch = p.prevRotationPitch = fromPitch + (toPitch - fromPitch) * t;
    }

    @Mod.EventHandler
    public void init(FMLInitializationEvent e) {
        ClientRegistry.registerKeyBinding(toggle);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.START) return;
        EntityPlayerSP p = mc.thePlayer;
        if (p == null || mc.theWorld == null) { active = false; return; }

        if (smoothing) {
            p.rotationYaw = toYaw;
            p.rotationPitch = toPitch;
            smoothing = false;
        }
        if (!toggle.isKeyDown()) {
            if (active) stop();
            return;
        }
        if (!active) begin(p);
        if (!active) return;

        // Singleplayer only; stop on menu or fall
        if (!mc.isSingleplayer() || mc.currentScreen != null || p.posY < start.getY() - 0.5) {
            stop();
            return;
        }
        if (!holdingBlock(p) && !selectBlock(p)) { stop(); return; }

        // Wait for the landing before starting the next jump
        if (tick == 0 && !p.onGround) return;

        // Cycle measured from the video: short forward look, eased 3-tick turns
        boolean lookBack = tick >= 4 && tick <= 16;
        fromYaw = p.rotationYaw;
        fromPitch = p.rotationPitch;
        if (!lookBack) turn(p, baseYaw + TURN[tick], tick <= 1 || tick == 19 ? 35F : 55F);

        boolean facingForward = Math.abs(MathHelper.wrapAngleTo180_float(p.rotationYaw - baseYaw)) < 90F;
        press(mc.gameSettings.keyBindForward, facingForward);
        press(mc.gameSettings.keyBindBack, !facingForward);
        press(mc.gameSettings.keyBindSprint, true);
        press(mc.gameSettings.keyBindJump, tick == 0);

        if (lookBack) placeNext(p);
        toYaw = p.rotationYaw;
        toPitch = p.rotationPitch;
        smoothing = true;
        tick = (tick + 1) % CYCLE;
    }

    private void begin(EntityPlayerSP p) {
        if (!mc.isSingleplayer() || !p.onGround) return;
        dir = p.getHorizontalFacing();
        baseYaw = dir.getHorizontalIndex() * 90F;
        start = new BlockPos(p.posX, p.posY - 0.5, p.posZ);
        if (mc.theWorld.isAirBlock(start)) return;
        placed = 0;
        tick = 0;
        active = true;
    }

    // Aim at the front face of the last block and click only if the crosshair really hits it
    private void placeNext(EntityPlayerSP p) {
        BlockPos support = start.offset(dir, placed);
        if (!mc.theWorld.isAirBlock(support.offset(dir))) { placed++; return; }

        double dx = support.getX() + 0.5 + dir.getFrontOffsetX() * 0.5 - p.posX;
        double dy = support.getY() + 0.5 - (p.posY + p.getEyeHeight());
        double dz = support.getZ() + 0.5 + dir.getFrontOffsetZ() * 0.5 - p.posZ;
        float yaw = (float) (Math.atan2(dz, dx) * 180 / Math.PI) - 90F;
        float pitch = (float) (-Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)) * 180 / Math.PI);

        // The face is only visible once we are past it
        double past = -(dx * dir.getFrontOffsetX() + dz * dir.getFrontOffsetZ());
        if (past <= 0.05) { turn(p, baseYaw + 180F, 75F); return; }
        turn(p, yaw, pitch);

        MovingObjectPosition hit = p.rayTrace(4.5, 1.0F);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
                || !hit.getBlockPos().equals(support) || hit.sideHit != dir) return;

        ItemStack stack = p.getHeldItem();
        if (mc.playerController.onPlayerRightClick(p, mc.theWorld, stack, support, dir, hit.hitVec)) {
            p.swingItem();
            placed++;
            if (stack.stackSize == 0) p.inventory.mainInventory[p.inventory.currentItem] = null;
        }
    }

    private void turn(EntityPlayerSP p, float yaw, float pitch) {
        float diff = MathHelper.wrapAngleTo180_float(yaw - p.rotationYaw);
        p.rotationYaw += MathHelper.clamp_float(diff, -90F, 90F);
        p.rotationPitch += MathHelper.clamp_float(pitch - p.rotationPitch, -35F, 35F);
    }

    private boolean holdingBlock(EntityPlayerSP p) {
        return p.getHeldItem() != null && p.getHeldItem().getItem() instanceof ItemBlock;
    }

    private boolean selectBlock(EntityPlayerSP p) {
        for (int i = 0; i < 9; i++) {
            ItemStack s = p.inventory.mainInventory[i];
            if (s != null && s.getItem() instanceof ItemBlock) {
                p.inventory.currentItem = i;
                return true;
            }
        }
        return false;
    }

    private void press(KeyBinding key, boolean down) {
        KeyBinding.setKeyBindState(key.getKeyCode(), down);
    }

    private void stop() {
        active = false;
        press(mc.gameSettings.keyBindForward, false);
        press(mc.gameSettings.keyBindBack, false);
        press(mc.gameSettings.keyBindSprint, false);
        press(mc.gameSettings.keyBindJump, false);
    }
}

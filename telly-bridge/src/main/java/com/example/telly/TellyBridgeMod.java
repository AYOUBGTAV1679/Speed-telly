/*
 * Telly Bridge Practice. SPDX-License-Identifier: GPL-3.0-only
 * The turn curves are adapted from TurnPath in Speed Telly Mod,
 * Copyright (C) 2026 DanielAtias (original developer).
 * Modified 2026-12-25: one curve per direction, sampled each frame for a plain telly.
 */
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
    // Values tuned in a simulation of 1.8.9 movement
    private static final int PLACE_FROM = 2, RETURN_AT = 14, RETURN_TICKS = 3, TURN_TICKS = 5;
    private static final double EDGE_JUMP = -0.45, EDGE_STOP = -0.2;
    private boolean turning;
    private float baseYaw;

    // Share of the turn done at each eighth of its duration
    private static final double[] TO_BLOCKS = {0, .027, .128, .255, .523, .772, .933, .993, 1};
    private static final double[] TO_FORWARD = {0, .016, .059, .173, .351, .573, .805, .935, 1};

    private static double curve(double[] c, double t) {
        double x = Math.max(0, Math.min(1, t)) * 8;
        int i = Math.min(7, (int) x);
        return c[i] + (c[i + 1] - c[i]) * (x - i);
    }

    // Degrees away from forward at any moment of the cycle (in ticks)
    private static float yawOffset(double t) {
        if (t < 10) return (float) (180 * curve(TO_BLOCKS, t / TURN_TICKS));
        return (float) (180 * (1 - curve(TO_FORWARD, (t - RETURN_AT) / RETURN_TICKS)));
    }

    private int frameTick;
    private float fromYaw, fromPitch, toYaw, toPitch;
    private boolean smoothing;

    // Interpolate the camera between ticks so turns are not choppy
    @SubscribeEvent
    public void onRender(TickEvent.RenderTickEvent e) {
        EntityPlayerSP p = mc.thePlayer;
        if (e.phase != TickEvent.Phase.START || !smoothing || !active || p == null) return;
        float t = e.renderTickTime;
        float yaw = fromYaw + (toYaw - fromYaw) * t;
        float pitch = fromPitch + (toPitch - fromPitch) * t;
        double time = frameTick - 1 + t;
        if (turning) {
            float off = yawOffset(time);
            yaw = toYaw + MathHelper.wrapAngleTo180_float(baseYaw + off - toYaw);
            pitch = 30F + 45F * off / 180F;
        }
        p.rotationYaw = p.prevRotationYaw = yaw;
        p.rotationYawHead = p.prevRotationYawHead = yaw;
        p.rotationPitch = p.prevRotationPitch = pitch;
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
            p.rotationYaw = p.rotationYawHead = toYaw;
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

        // How close the player is to the far edge of the last block (0 = at the edge)
        double lead = (p.posX - (start.getX() + 0.5)) * dir.getFrontOffsetX()
                    + (p.posZ - (start.getZ() + 0.5)) * dir.getFrontOffsetZ() - placed - 0.5;

        // Keep facing the blocks until landed and near enough to the edge for the next jump
        boolean waiting = tick == RETURN_AT && !(p.onGround && lead >= EDGE_JUMP);
        boolean lookBack = waiting || (tick >= PLACE_FROM && tick < RETURN_AT);

        fromYaw = p.rotationYaw;
        fromPitch = p.rotationPitch;
        frameTick = tick;
        turning = !lookBack;
        if (!lookBack) {
            float off = yawOffset(tick);
            turn(p, baseYaw + off, p.rotationPitch);
            p.rotationPitch = 30F + 45F * off / 180F;
        }

        boolean facingForward = Math.abs(MathHelper.wrapAngleTo180_float(p.rotationYaw - baseYaw)) < 90F;
        boolean hold = p.onGround && tick != 0 && lead > EDGE_STOP;  // don't walk off the edge
        press(mc.gameSettings.keyBindForward, !hold && facingForward);
        press(mc.gameSettings.keyBindBack, !hold && !facingForward);
        press(mc.gameSettings.keyBindSprint, true);
        press(mc.gameSettings.keyBindJump, tick == 0);

        if (lookBack) placeNext(p);
        toYaw = p.rotationYaw;
        toPitch = p.rotationPitch;
        smoothing = true;
        if (!waiting) tick = (tick + 1) % (RETURN_AT + RETURN_TICKS);
    }

    private void begin(EntityPlayerSP p) {
        if (!mc.isSingleplayer() || !p.onGround) return;
        dir = p.getHorizontalFacing();
        baseYaw = dir.getHorizontalIndex() * 90F;
        start = new BlockPos(p.posX, p.posY - 0.5, p.posZ);
        // Allow standing over the edge, but require open air ahead
        if (mc.theWorld.isAirBlock(start)) start = start.offset(dir.getOpposite());
        if (mc.theWorld.isAirBlock(start) || !mc.theWorld.isAirBlock(start.offset(dir))) return;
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
        p.rotationYaw += MathHelper.clamp_float(diff, -100F, 100F);
        p.rotationYawHead = p.rotationYaw;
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

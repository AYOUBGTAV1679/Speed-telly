package dev.sprintbridge.client;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.*;
import net.minecraft.util.*;
import dev.sprintbridge.core.AimRandom;
import static dev.sprintbridge.client.Legacy.*;


import java.util.Arrays;

/** Select the next hotbar slot using the same local selection as the scroll wheel. */
final class BlockStackCycle {
    // Resolve the vanilla method name in both development and reobfuscated clients.
    private static final java.lang.reflect.Method ACTIVATE = ReflectionHelper.findMethod(Block.class, null,
            new String[]{"onBlockActivated", "func_180639_a"}, World.class, BlockPos.class, IBlockState.class,
            EntityPlayer.class, EnumFacing.class, float.class, float.class, float.class);
    private static final ClassValue<Boolean> HAS_PLAIN_USE = new ClassValue<Boolean>() {
        @Override protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod(ACTIVATE.getName(), ACTIVATE.getParameterTypes()).getDeclaringClass() == Block.class;
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("Cannot inspect the block's Use action", e);
            }
        }
    };

    static boolean eligible(ItemStack stack) {
        if (stack == null || stack.stackSize <= 0 || !(stack.getItem() instanceof ItemBlock)) return false;
        Block block = ((ItemBlock)stack.getItem()).getBlock();
        return block.isFullCube() && HAS_PLAIN_USE.get(block.getClass());
    }

    private int slot = -1;
    private int switchAt, visitLeft;
    private final Item[] items = new Item[9];
    private final int[] remaining = new int[items.length];
    private final long[] lastUse = new long[items.length];

    void reset() {
        slot = -1;
        Arrays.fill(items, null);
        Arrays.fill(lastUse, -100);
    }

    void placed(InventoryPlayer inventory, long tick, boolean creative) {
        int selected = inventory.currentItem;
        if (slot == selected && visitLeft > 0) visitLeft--;
        if (!creative) remaining[selected] = Math.max(0, remaining[selected] - 1);
        lastUse[selected] = tick;
        update(inventory, tick);
    }

    boolean update(InventoryPlayer inventory, long tick) {
        int selected = inventory.currentItem;
        for (int i = 0; i < items.length; i++) {
            ItemStack observed = inventory.getStackInSlot(i);
            // Between inventory acknowledgements the client can briefly show a
            // count from before the last use. Keep our own count of confirmed
            // placements. An idle slot can resync after a pickup or refill.
            boolean idle = tick - lastUse[i] > 20;
            if ((count(observed) > 0 && item(observed) != items[i]) || idle) {
                if (i == slot && item(observed) != items[i]) slot = -1;
                items[i] = item(observed);
                remaining[i] = count(observed);
            } else {
                remaining[i] = Math.min(remaining[i], count(observed));
            }
        }
        ItemStack stack = inventory.getStackInSlot(selected);
        boolean currentEligible = eligible(stack);
        if (count(stack) > 0 && !(item(stack) instanceof ItemBlock)) {
            // Respect a manually selected tool or weapon.
            slot = -1;
            return false;
        }
        if (currentEligible) {
            if (selected != slot) track(selected);
            if (remaining[selected] > switchAt && visitLeft > 0) return true;
        }
        for (int offset = 1; offset < items.length; offset++) {
            int next = (selected + offset) % items.length;
            if (remaining[next] > 0 && eligible(inventory.getStackInSlot(next))) {
                inventory.currentItem = next;
                track(next);
                return true;
            }
        }
        return currentEligible && remaining[selected] > 0;
    }

    private void track(int selected) {
        slot = selected;
        int count = remaining[selected];
        // Consume small remnants on this visit so every stack can eventually finish.
        switchAt = count <= 4 ? 0 : (int)Math.round(count * AimRandom.current().nextDouble(.40, .60));
        visitLeft = count - switchAt;
    }
}

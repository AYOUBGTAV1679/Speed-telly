package dev.sprintbridge.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.settings.*;
import net.minecraft.block.*;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.*;
import net.minecraft.util.*;
import dev.sprintbridge.core.AimRandom;
import static dev.sprintbridge.client.Legacy.*;



import java.util.Set;

/** Pitch-only targeting along the placement heading. The actual use still uses the vanilla crosshair. */
final class BridgeAim {
    final BlockPos ledge;
    final EnumFacing outward;
    final Vec3d back;
    BridgeAim(BlockPos ledge, EnumFacing outward, Vec3d back) {
        this.ledge = ledge;
        this.outward = outward;
        this.back = back;
    }
    BlockPos ledge() { return ledge; }
    EnumFacing outward() { return outward; }
    Vec3d back() { return back; }

    // Three blocks of travel plus half of the last block, measured from the takeoff center.
    static final double CLASSIC_FRONT_EDGE = 3.5;
    private static final double[] SIDE_HEIGHTS = {0.55, 0.85, 0.25, 0.96};
    private static final double[] TOP_DEPTHS = {0.5, 0.15, 0.85, 0.03, 0.97};

    static final class Face {

        final BlockPos anchor;

        final EnumFacing side;

        Face(BlockPos anchor, EnumFacing side) {

            this.anchor = anchor;

            this.side = side;

        }

        BlockPos anchor() { return anchor; }

        EnumFacing side() { return side; }

        BlockPos destination() { return anchor.offset(side); }

        boolean matches(MovingObjectPosition hit) {
            return hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                    && anchor.equals(hit.getBlockPos()) && hit.sideHit == side;
        }
    }

    Face flatFace(int index) { return new Face(ledge.offset(outward, index), outward); }

    // Two supports below a level row of three, rising one block over the jump.
    Face flatSpeedFace(int index) {
        BlockPos first = ledge.offset(outward);
        BlockPos second = first.offset(outward);
        switch (index) {
            case 0: return new Face(ledge, outward);
            case 1: return new Face(first, EnumFacing.UP);
            case 2: return new Face(first, outward);
            case 3: return new Face(second, EnumFacing.UP);
            case 4: return new Face(second.up(), outward);
            default: throw new IllegalArgumentException("Flat speed placement index " + index);
        }
    }

    // Five blocks observed on a normal speed, relative to the takeoff ledge.
    Face speedFace(int index) {
        BlockPos first = ledge.offset(outward);
        switch (index) {
            case 0: return new Face(ledge, outward);
            case 1: return new Face(first, EnumFacing.UP);
            case 2: return new Face(first.up(), outward);
            case 3: return new Face(first.up().offset(outward), outward);
            case 4: return new Face(first.up().offset(outward), EnumFacing.UP);
            default: throw new IllegalArgumentException("Speed placement index " + index);
        }
    }

    // Four connected supports, climbing once. All rise positions end on
    // the same block and each use attaches to the preceding confirmed block.
    Face recoveryFace(int index, int rise) {
        if (index < rise) return flatFace(index);
        if (index == rise) return new Face(ledge.offset(outward, rise), EnumFacing.UP);
        return new Face(ledge.offset(outward, index - 1).up(), outward);
    }

    Face fourBlockExtension() {
        return new Face(speedFace(3).destination(), outward());
    }

    boolean wouldLeaveFooting(EntityPlayerSP player) {
        int ticks = FlatBridge.ticksToFloor(player, ledge().getY() + 2);
        if (ticks != 2 && ticks != 3) return false;
        Vec3d along = unit(outward());
        double edge = getEntityPos(player).subtract(Vec3d.ofCenter(ledge())).dotProduct(along) - CLASSIC_FRONT_EDGE;
        double speed = getVelocity(player).dotProduct(along);
        for (int t = 1; t < ticks; t++) {
            speed += .0196;
            edge += speed;
            speed *= .91;
        }
        return edge > player.width * .5 - .007;
    }

    boolean needsCenterBlock(Set<BlockPos> placed) {
        if (placed.size() != 4) return false;
        for (int i = 0; i < 4; i++) {
            if (!placed.contains(speedFace(i).destination())) return false;
        }
        return true;
    }

    float pitch(WorldClient world, EntityPlayerSP player, Face target, Vec3d heading, double preferred) {
        return pitch(world, player, target, heading, preferred, Float.NaN);
    }

    float pitch(WorldClient world, EntityPlayerSP player, Face target, Vec3d heading, double preferred, float currentPitch) {
        return pitch(world, player, getEyePos(player), target, heading, preferred, currentPitch);
    }

    float pitch(WorldClient world, EntityPlayerSP player, Vec3d eye, Face target, Vec3d heading, double preferred, float currentPitch) {
        float closest = Float.NaN;
        Vec3d outer = Vec3d.ofCenter(target.anchor()).add(unit(outward).multiply(0.5));
        double reach = getBlockInteractionRange(player);
        boolean top = target.side() == EnumFacing.UP;
        double[] fractions = top ? TOP_DEPTHS : SIDE_HEIGHTS;
        for (int index = -1; index < fractions.length; index++) {
            double fraction = index < 0 ? preferred : fractions[index];
            Vec3d point = top ? outer.subtract(unit(outward).multiply(fraction)) : outer;
            double run = outward.getAxis() == EnumFacing.Axis.X ? (point.x - eye.x) / heading.x : (point.z - eye.z) / heading.z;
            if (!(run > 0 && run < reach)) continue;
            double rise = target.anchor().getY() + (top ? 1 : fraction) - eye.y;
            Vec3d ray = heading.multiply(run).add(0, rise, 0);
            if (ray.lengthSquared() > reach * reach) continue;
            MovingObjectPosition hit = raycast(world, eye, eye.add(ray.normalize().multiply(reach)));
            if (target.matches(hit)) {
                float pitch = (float) Math.toDegrees(Math.atan2(-rise, run));
                if (!Float.isFinite(currentPitch)) return pitch;
                if (!Float.isFinite(closest) || Math.abs(pitch-currentPitch) < Math.abs(closest-currentPitch)) closest = pitch;
            }
        }
        return closest;
    }
}

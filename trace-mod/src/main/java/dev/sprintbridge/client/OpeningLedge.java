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


import java.util.List;

/** First 4BF attachment, selected from exposed surfaces of the launch block. */
final class OpeningLedge {
    final BlockPos ledge;
    final EnumFacing outward;
    OpeningLedge(BlockPos ledge, EnumFacing outward) {
        this.ledge = ledge;
        this.outward = outward;
    }
    BlockPos ledge() { return ledge; }
    EnumFacing outward() { return outward; }

    private static final double[] WIDTHS = {0.5, 0.25, 0.75, 0.125, 0.875, 0.02, 0.98};
    private static final double[] HEIGHTS = {0.5, 0.25, 0.75, 0.05, 0.95, 0.01, 0.99};
    private static final double[] APPROACH_DISTANCES = {2.25, 2.75, 1.75};
    static final class Angles {
        final float yaw;
        final float pitch;
        Angles(float yaw, float pitch) {
            this.yaw = yaw;
            this.pitch = pitch;
        }
        float yaw() { return yaw; }
        float pitch() { return pitch; }
}

    float approachYaw(EntityPlayerSP player, float laneYaw) {
        Vec3d pos = getEntityPos(player);
        Vec3d side = rotation(0, laneYaw + 90);
        double offset = pos.subtract(Vec3d.ofCenter(ledge)).dotProduct(side);
        // The first sprint jump starts while the view is still turning onto the lane.
        // Its sideways impulse and the existing velocity carry into the approach.
        double initialStrafe = rotation(0, player.rotationYaw).dotProduct(side);
        double drift = offset + 1.75 * initialStrafe + 4 * getVelocity(player).dotProduct(side);
        double inward = Legacy.clamp(drift, -0.18, 0.18) - drift;
        double runway = Vec3d.ofCenter(ledge).subtract(pos).dotProduct(unit(outward)) + 0.5;
        // Keep most of the second jump's sprint impulse along the row.
        float correction = (float)Math.toDegrees(Math.atan2(inward, Math.max(2, runway)));
        return laneYaw + Legacy.clamp(correction, -5, 5);
    }

    static boolean partial(WorldClient world, EntityPlayerSP player, BlockPos pos) {
        return !world.getBlockState(pos).getBlock().isFullCube();
    }

    private static final double CARPET_HEIGHT = 1.0 / 16;

    private static boolean carpet(WorldClient world, BlockPos pos) {
        return world.getBlockState(pos).getBlock() instanceof net.minecraft.block.BlockCarpet;
    }

    // Carpet changes the feet height, but the bridge attaches to the side of its support.
    static BlockPos launchBase(WorldClient world, BlockPos footing) {
        return carpet(world, footing) ? footing.down() : footing;
    }

    // Check the visible runway before claiming the player's keys. A longer runway is
    // checked again at takeoff, when its actual supporting block is known.
    static OpeningLedge upcoming(WorldClient world, EntityPlayerSP player, float approachYaw) {
        BlockPos footing = support(player).orElseGet(() -> stepping(player));
        Surface last = new Surface(launchBase(world, footing), player.posY);
        Vec3d direction = rotation(0, approachYaw);
        Vec3d origin = getEntityPos(player);
        if (Math.abs(direction.x) < 1e-5) {
            origin = new Vec3d(Math.max(footing.getX() + .001, Math.min(footing.getX() + .999, origin.x)), origin.y, origin.z);
        } else if (Math.abs(direction.z) < 1e-5) {
            origin = new Vec3d(origin.x, origin.y, Math.max(footing.getZ() + .001, Math.min(footing.getZ() + .999, origin.z)));
        }
        for (double distance = 0.25; distance <= 10.0; distance += 0.25) {
            Vec3d sample = origin.add(direction.multiply(distance));
            Surface next = supportAt(world, player, sample, last, 1.001);
            if (next == null) return along(last.block(), player, direction);
            last = next;
        }
        return null;
    }

    static final class Surface {

        final BlockPos block;

        final double height;

        Surface(BlockPos block, double height) {

            this.block = block;

            this.height = height;

        }

        BlockPos block() { return block; }

        double height() { return height; }
}

    static final class LandingSight {

        final int ticks;

        final float pitch;

        LandingSight(int ticks, float pitch) {

            this.ticks = ticks;

            this.pitch = pitch;

        }

        int ticks() { return ticks; }

        float pitch() { return pitch; }
}

    /** Use the first setup jump whose touchdown carries into the next takeoff. */
    boolean shouldJumpNow(WorldClient world, EntityPlayerSP player, float approachYaw) {
        Vec3d normal = unit(outward);
        double edge = Vec3d.ofCenter(ledge).dotProduct(normal) + .5;
        if (edge - getEntityPos(player).dotProduct(normal) < 1) return true;
        Box bounds = getBoundingBox(player);
        Vec3d forward = rotation(0, approachYaw);
        Vec3d launch = rotation(0, player.rotationYaw);
        Block floor = world.getBlockState(player.getPosition().down()).getBlock();
        float friction = floor.slipperiness;
        double speed = player.getEntityAttribute(net.minecraft.entity.SharedMonsterAttributes.movementSpeed).getAttributeValue();
        double groundInput = .98 * speed * .21600002 / (friction * friction * friction);
        double rise = 0.42F
                * 1 + jumpBoost(player);
        boolean lowerSlab = bottomSlab(world, ledge);
        // A one-carpet height change still uses the flat run-up. The descending
        // solver assumes in-air braking that is only enabled for a real drop.
        double ledgeTop = ledge.getY() + (lowerSlab ? .5 : 1) + (carpet(world, ledge.up()) ? CARPET_HEIGHT : 0);
        boolean levelRunway = !partial(world, player, ledge) && Math.abs(player.posY - ledgeTop) <= CARPET_HEIGHT + .001;
        Vec3d cross = new Vec3d(normal.z, 0, -normal.x);
        double lane = getEntityPos(player).subtract(Vec3d.ofCenter(ledge)).dotProduct(cross);
        // At an outside corner, keep walking forward while the view aligns with the runway.
        // Jumping into the side edge here leaves too little forward speed on the next landing.
        if (levelRunway && edge - getEntityPos(player).dotProduct(normal) > 2
                && Math.abs(lane) > .26 && lane * launch.dotProduct(cross) > .025) return false;
        // A slab above a descending runway gives the setup jump more time in the air.
        // Aim the setup at the final full block using its actual top.
        boolean lowerFullBlock = !partial(world, player, ledge) && player.posY > ledgeTop + CARPET_HEIGHT + .001;
        if ((lowerSlab || levelRunway || lowerFullBlock) && player.isSprinting()) {
            if (edge - getEntityPos(player).dotProduct(normal) > 5) return false;
            int steps = poweredStepsToJump(player, approachYaw, rise, groundInput, friction, lowerSlab, ledgeTop);
            if (steps >= 0) return steps == 0;
        }
        Vec3d velocity = getVelocity(player).multiply(1, 0, 1)
                .add(launch.multiply((player.isSprinting() ? .2 : 0) + groundInput)).add(0, rise, 0);
        double airInput = player.isSprinting() ? .02548 : .0196;
        double gravity = .08;
        for (int tick = 0; tick < 40; tick++) {
            Vec3d step = Legacy.adjustMovementForCollisions(player, velocity, bounds, world, java.util.Collections.emptyList());
            bounds = bounds.offset(step);
            double overhang = bounds.center().dotProduct(normal) - edge;
            if (velocity.y < 0 && step.y > velocity.y + 1e-7) {
                double target = launchOverhang(world, player, bounds.minY);
                return overhang >= target;
            }
            if (overhang > player.width || bounds.minY < ledge.getY() - 1) return true;
            double drag = tick == 0 ? friction * .91 : .91;
            velocity = new Vec3d(step.x * drag, ((step.y == velocity.y ? velocity.y : 0) - gravity) * .98,
                    step.z * drag).add(forward.multiply(airInput));
        }
        return true;
    }

    // Fit the setup jump to the runway. A high edge target favors a fast touchdown
    // on the last tile so the following flat can use its natural sprint impulse.
    private int poweredStepsToJump(EntityPlayerSP player, float yaw, double rise, double acceleration,
                                   double friction, boolean lowerSlab, double floor) {
        Vec3d forward = rotation(0, yaw);
        Vec3d along = unit(outward), cross = new Vec3d(-along.z, 0, along.x);
        Vec3d poweredStep = forward.multiply(acceleration);
        double drag = friction * .91, gravity = .08;
        int flight = 0;
        double y = player.posY;
        do {
            y += rise;
            rise = (rise - gravity) * .98;
            flight++;
        } while (flight < 40 && y > floor);
        double retention = Math.pow(.91, flight - 1);
        double carry = (1 - retention) / (1 - .91);
        double airTravel = .02548 * ((flight - 1) - .91 * carry) / (1 - .91);
        // Includes the sprint impulse and ground acceleration on the takeoff tick.
        Vec3d jumpInput = rotation(0, player.rotationYaw).multiply(.2 + acceleration);
        Vec3d origin = getEntityPos(player).subtract(Vec3d.ofCenter(ledge));
        double flatTarget = SprintBridge.flatLandingTarget();
        boolean edgeStart = !lowerSlab && flatTarget > .465;
        boolean descending = player.posY > floor + CARPET_HEIGHT + .001;
        double best = Double.POSITIVE_INFINITY;
        int bestSteps = -1;
        Vec3d position = origin, velocity = getVelocity(player);
        double halfWidth = player.width * .5;
        for (int steps = 0; steps <= 8; steps++) {
            Vec3d launch = velocity.add(jumpInput);
            Vec3d landing = position.add(launch.multiply(1 + drag * carry)).add(forward.multiply(airTravel));
            double touchdown = landing.dotProduct(along) - .5;
            double touchdownSpeed = launch.dotProduct(along) * drag * retention + .02548 * .91 * carry * forward.dotProduct(along);
            double beforeTouchdown = touchdown - touchdownSpeed / .91;
            double side = Math.abs(landing.dotProduct(cross));
            if (edgeStart && descending && side <= .55 && touchdown >= -.08 && beforeTouchdown < halfWidth + 1.1) {
                // A stride that overshoots under continuous W can still reach the
                // requested flat if the setup jump sheds some speed early enough.
                double firstEdge = position.add(launch).dotProduct(along) - .5;
                double firstSpeed = launch.dotProduct(along) * drag;
                SetupInputs plan = new SetupInputs(flight - 1, firstEdge, firstSpeed, flatTarget, halfWidth - .005, true);
                plan.solve();
                double cost = plan.best + .12 * side + .002 * steps;
                if (cost < best) {
                    best = cost;
                    bestSteps = steps;
                }
            } else if (!(edgeStart && descending) && touchdown >= (lowerSlab ? .435 : -.08) && beforeTouchdown < halfWidth - .006 && side <= .60) {
                double goal = edgeStart ? flatTarget - 6.4 * (touchdownSpeed - .258) : (lowerSlab ? .55 : .465);
                double cost = Math.abs(touchdown - goal) + .12 * side + .002 * steps;
                if (cost < best) {
                    best = cost;
                    bestSteps = steps;
                }
            }
            Vec3d step = velocity.add(poweredStep);
            position = position.add(step);
            velocity = step.multiply(drag);
        }
        return bestSteps;
    }

    double distanceToEdge(EntityPlayerSP player) {
        return Vec3d.ofCenter(ledge).subtract(getEntityPos(player)).dotProduct(unit(outward)) + .5;
    }

    double supportedSetupRoom(WorldClient world, EntityPlayerSP player) {
        double initial = distanceToEdge(player);
        Vec3d back = unit(outward).negate();
        Surface surface = new Surface(ledge, player.posY);
        double available = initial;
        for (double offset = .125; offset <= 5; offset += .125) {
            Vec3d pos = getEntityPos(player).add(back.multiply(offset));
            Surface next = supportAt(world, player, pos, surface);
            if (next == null) break;
            surface = next;
            available = initial + offset;
        }
        // Leave a braking distance on the supported surface behind the player.
        return Math.min(4.5, available - .27);
    }

    /** Choose a setup-jump input while leaving enough of the slab under the landing footprint. */
    int setupAirInput(EntityPlayerSP player) {
        Vec3d along = unit(outward);
        double distance = Vec3d.ofCenter(ledge).subtract(getEntityPos(player)).dotProduct(along) + .5;
        double y = player.posY;
        double vy = player.motionY;
        int ticks = 0;
        do {
            if (Math.abs(vy) < .005) vy = 0;
            y += vy;
            vy = (vy - .08) * .98;
            ticks++;
        } while (y > ledge.getY() + .50001 && ticks < 40);
        // Collision with the slab uses the footprint before the landing tick's
        // horizontal travel. Accelerate late enough to still overlap it then.
        double target = distance + player.width * .5 - .025;
        double initialSpeed = getVelocity(player).dotProduct(along);
        int best = 0;
        double bestError = Double.POSITIVE_INFINITY;
        for (int initial : new int[] {0, -1}) {
            for (int wait = 0; wait <= ticks; wait++) {
                double v = initialSpeed, beforeLanding = 0;
                for (int i = 0; i < ticks - 1; i++) {
                    int input = i < wait ? initial : 1;
                    v += input * (input > 0 ? .02548 : .0196);
                    beforeLanding += v;
                    v *= .91;
                }
                double error = Math.abs(beforeLanding - target);
                if (beforeLanding > target + .022) error += 2;
                if (error < bestError) {
                    bestError = error;
                    best = wait == 0 ? 1 : initial;
                }
            }
        }
        return best;
    }

    // On a descending setup, select inputs for the landing on block four.
    // An early backward input on a short runway leaves time to sprint again.
    int descendingInput(EntityPlayerSP player, double target) {
        Vec3d along = unit(outward);
        double height = player.posY, gravity = .08;
        Vec3d velocity = getVelocity(player);
        double rise = velocity.y, speed = velocity.dotProduct(along);
        double edge = getEntityPos(player).subtract(Vec3d.ofCenter(ledge)).dotProduct(along) - .5;
        int ticks = 0;
        do {
            height += rise;
            rise = (rise - gravity) * .98;
            ticks++;
        } while (ticks < 40 && height > ledge.getY() + 1);
        if (ticks < 2) return 1;
        double support = player.width * .5 - .005;
        double requested = Double.isFinite(target) ? Math.max(.465, target) : .465;
        SetupInputs plan = new SetupInputs(ticks, edge, speed, requested, support, player.isSprinting());
        plan.solve();
        return plan.firstInput;
    }

    private static final class SetupInputs {
        final int ticks;
        final double edge, speed, target, support;
        final boolean sprinting;
        double best = Double.POSITIVE_INFINITY;
        int firstInput = 1;

        SetupInputs(int ticks, double edge, double speed, double target, double support, boolean sprinting) {
            this.ticks = ticks;
            this.edge = edge;
            this.speed = speed;
            this.target = target;
            this.support = support;
            this.sprinting = sprinting;
        }

        void solve() {
            for (int back = 0; back <= Math.min(6, ticks - 2); back++) {
                consider(back, -1, 0, -1, 0);
                // After the initial brake, leave the last input powered. Two separated
                // key changes can reach a landing between adjacent whole-tick choices.
                for (int first = back; first < ticks - 1; first++) {
                    for (int firstKey = -1; firstKey <= 0; firstKey++) {
                        consider(back, first, firstKey, -1, 0);
                        for (int second = first + 1; second < ticks - 1; second++) {
                            consider(back, first, firstKey, second, -1);
                            consider(back, first, firstKey, second, 0);
                        }
                    }
                }
            }
        }

        void consider(int brakeTicks, int first, int firstKey, int second, int secondKey) {
            double position = edge, velocity = speed;
            boolean sprint = sprinting;
            for (int tick = 0; tick < ticks; tick++) {
                int key = 1;
                if (tick < brakeTicks) key = -1;
                else if (tick == first) key = firstKey;
                else if (tick == second) key = secondKey;
                // Legacy samples its air acceleration before it updates sprint.
                double acceleration = sprint ? .02548 : .0196;
                sprint = key > 0;
                velocity += key * acceleration;
                position += velocity;
                velocity *= .91;
            }
            double cost = setupCost(position, velocity, target, support);
            if (cost < best) {
                best = cost;
                firstInput = brakeTicks > 0 ? -1 : first == 0 ? firstKey : 1;
            }
        }
    }

    private static double setupCost(double edge, double speed, double target, double support) {
        double previous = edge - speed / .91;
        // Propagate the launch velocity through ground drag and eleven airborne
        // moves. A low exit speed shortens the next jump even from the same spot.
        double flatEdge = edge + 4.92 * (speed - .259);
        return Math.abs(flatEdge - target) + 36 * Math.max(0, previous - support)
                + 1.8 * Math.max(0, .259 - speed);
    }

    boolean readyOnLanding(WorldClient world, EntityPlayerSP player, BlockPos footing) {
        if (!footing.equals(ledge)) return false;
        double overhang = getEntityPos(player).subtract(Vec3d.ofCenter(ledge)).dotProduct(unit(outward)) - .5;
        return overhang >= launchOverhang(world, player, player.posY);
    }

    private double launchOverhang(WorldClient world, EntityPlayerSP player, double feetY) {
        if (partial(world, player, ledge) && feetY < ledge.getY() + .99) return .435;
        return -.08;
    }

    static boolean bottomSlab(WorldClient world, BlockPos pos) {
        IBlockState state = world.getBlockState(pos);
        return state.getBlock() instanceof BlockSlab && !((BlockSlab) state.getBlock()).isDouble() && (state.getBlock().getMetaFromState(state) & 8) == 0;
    }

    /** Project the airborne footprint through the actual collision shapes, including overhead blocks. */
    static LandingSight landingSight(WorldClient world, EntityPlayerSP player, float heading, double ahead, double runwayY) {
        Box bounds = getBoundingBox(player);
        Vec3d velocity = getVelocity(player);
        Vec3d forward = rotation(0, heading);
        Vec3d input = forward.multiply(player.isSprinting() ? .02548 : .0196);
        double gravity = .08;
        int levelCrossing = 0;
        Vec3d crossing = getEntityPos(player);
        for (int ticks = 1; ticks <= 40; ticks++) {
            Vec3d travel = velocity.add(input);
            Vec3d step = Legacy.adjustMovementForCollisions(player, travel, bounds, world, java.util.Collections.emptyList());
            bounds = bounds.offset(step);
            Vec3d center = bounds.center();
            Vec3d feet = new Vec3d(center.x, bounds.minY, center.z);
            if (travel.y < 0 && step.y > travel.y + 1e-7)
                return sightAt(world, player, forward, feet, ahead, ticks);
            if (levelCrossing == 0 && travel.y < 0 && feet.y <= runwayY) {
                levelCrossing = ticks;
                crossing = new Vec3d(feet.x, runwayY, feet.z);
            }
            velocity = new Vec3d(step.x * .91, ((step.y == travel.y ? step.y : 0) - gravity) * .98, step.z * .91);
        }
        // The row the opener will build does not exist in the world yet.
        return sightAt(world, player, forward, crossing, ahead, levelCrossing > 0 ? levelCrossing : 40);
    }

    private static LandingSight sightAt(WorldClient world, EntityPlayerSP player, Vec3d forward, Vec3d feet, double ahead, int ticks) {
        Surface footing = new Surface(new BlockPos(feet.x, feet.y - .001, feet.z), feet.y);
        Vec3d sight = feet.add(forward.multiply(ahead));
        Surface nearby = supportAt(world, player, sight, footing);
        double height = nearby == null ? footing.height() : nearby.height();
        double eye = feet.y + getEyePos(player).y - player.posY;
        return new LandingSight(ticks, (float)Math.toDegrees(Math.atan2(eye - height, ahead)));
    }

    static boolean runwayContinues(WorldClient world, EntityPlayerSP player, Surface footing, Vec3d rear, float laneYaw) {
        if (supportAt(world, player, rear, footing) != null) return true;
        EnumFacing lane = EnumFacing.fromAngle(laneYaw);
        if (Math.abs(Legacy.wrap(laneYaw - lane.getHorizontalIndex() * 90f)) > 0.01f) return false;
        // The center of the feet can overhang the side while the player is still
        // standing on the runway. Check the supported strip at the same forward distance.
        BlockPos block = footing.block();
        boolean alongX = lane.getAxis() == EnumFacing.Axis.X;
        double cross = alongX ? rear.z : rear.x;
        int cell = alongX ? block.getZ() : block.getX();
        if (cross >= cell && cross < cell + 1) return false;
        double inside = Legacy.clamp(cross, cell + .001, cell + .999);
        Vec3d supportedRear = alongX ? new Vec3d(rear.x, rear.y, inside) : new Vec3d(inside, rear.y, rear.z);
        return supportAt(world, player, supportedRear, footing) != null;
    }

    static Surface supportAt(WorldClient world, EntityPlayerSP player, Vec3d sample, Surface from) {
        return supportAt(world, player, sample, from, .601);
    }

    private static Surface supportAt(WorldClient world, EntityPlayerSP player, Vec3d sample, Surface from, double maxDrop) {
        BlockPos cell = new BlockPos(sample.x, from.block().getY(), sample.z);
        Surface best = null;
        for (int dy = -1; dy <= 1; dy++) {
            BlockPos candidate = cell.up(dy);
            java.util.List<Box> shape = shape(world, candidate);
            for (Box box : shape) {
                double top = candidate.getY() + box.maxY;
                double x = sample.x - candidate.getX(), z = sample.z - candidate.getZ();
                if (x < box.minX || x > box.maxX || z < box.minZ || z > box.maxZ
                        || top > from.height() + .601 || top < from.height() - maxDrop || (best != null && top <= best.height())) continue;
                // At a tread boundary, sample just inside this surface. A box centered
                // on the seam would also collide with the neighboring, higher tread.
                double px = candidate.getX() + Legacy.clamp(x, box.minX + 0.002, box.maxX - 0.002);
                double pz = candidate.getZ() + Legacy.clamp(z, box.minZ + 0.002, box.maxZ - 0.002);
                Box headroom = new Box(px - 0.001, top + 0.001, pz - 0.001,
                        px + 0.001, top + player.height, pz + 0.001);
                if (world.getCollidingBoundingBoxes(player,headroom).isEmpty()) best = new Surface(launchBase(world, candidate), top);
            }
        }
        return best;
    }

    static OpeningLedge atTakeoff(BlockPos footing, EntityPlayerSP player, OpeningLedge runwayEnd) {
        Vec3d heading = rotation(0, player.rotationYaw);
        // A foot can overhang the side as well as the front of the launch block.
        // Keep the exposed face found along the runway in that case.
        if (runwayEnd != null && footing.equals(runwayEnd.ledge) && replaceable(player.worldObj, footing.offset(runwayEnd.outward))) return runwayEnd;
        OpeningLedge actual = along(footing, player, heading);
        if (runwayEnd == null || actual.outward != runwayEnd.outward) return actual;

        // At a seam vanilla reports one supporting block even when both rows
        // support the player. Keep the planned row if the jump is moving into it.
        EnumFacing.Axis cross = actual.outward.getAxis() == EnumFacing.Axis.Z ? EnumFacing.Axis.X : EnumFacing.Axis.Z;
        int offset = axis(runwayEnd.ledge,cross) - axis(footing,cross);
        if (Math.abs(offset) != 1 || !footing.offset(cross == EnumFacing.Axis.X ? EnumFacing.EAST : EnumFacing.SOUTH, offset).equals(runwayEnd.ledge)) return actual;
        WorldClient world = (WorldClient)player.worldObj;
        if (partial(world, player, footing) || partial(world, player, runwayEnd.ledge)
                || !replaceable(world,runwayEnd.ledge.offset(runwayEnd.outward))) return actual;
        double edge = Math.max(axis(footing,cross), axis(runwayEnd.ledge,cross));
        Box feet = getBoundingBox(player);
        if (feet.getMin(cross) >= edge || feet.getMax(cross) <= edge) return actual;
        double lateral = getVelocity(player).getComponentAlongAxis(cross);
        return lateral * offset > 0 && heading.getComponentAlongAxis(cross) * offset >= 0 ? runwayEnd : actual;
    }

    private static OpeningLedge along(BlockPos pos, EntityPlayerSP player, Vec3d heading) {
        double tx = Math.abs(heading.x) < 1e-6 ? Double.POSITIVE_INFINITY
                : (pos.getX() + (heading.x > 0 ? 1 : 0) - player.posX) / heading.x;
        double tz = Math.abs(heading.z) < 1e-6 ? Double.POSITIVE_INFINITY
                : (pos.getZ() + (heading.z > 0 ? 1 : 0) - player.posZ) / heading.z;
        EnumFacing xSide = heading.x > 0 ? EnumFacing.EAST : EnumFacing.WEST;
        EnumFacing zSide = heading.z > 0 ? EnumFacing.SOUTH : EnumFacing.NORTH;
        EnumFacing side = tx < tz ? xSide : zSide;
        EnumFacing other = tx < tz ? zSide : xSide;
        // Near a runway corner the ray can cross into the adjacent runway block
        // before it crosses the exposed front face used by the four-block row.
        if (!replaceable(((WorldClient)player.worldObj),pos.offset(side))
                && heading.dotProduct(unit(other)) > 0.7
                && replaceable(((WorldClient)player.worldObj),pos.offset(other))) side = other;
        return new OpeningLedge(pos, side);
    }

    boolean canApproach(WorldClient world, EntityPlayerSP player, float approachYaw) {
        Vec3d forward = rotation(0, approachYaw);
        Vec3d normal = unit(outward);
        double along = forward.dotProduct(normal);
        if (along <= 0) return false;
        double toFace = Vec3d.ofCenter(ledge).subtract(getEyePos(player)).dotProduct(normal) + 0.5;
        // Preview the descending approach from beyond the ledge. The live click
        // repeats the raycast and the item-specific placement check from the real eye.
        for (double run : APPROACH_DISTANCES) {
            Vec3d point = getEyePos(player).add(forward.multiply((toFace + run) / along));
            Vec3d eye = new Vec3d(point.x, ledge.getY() + 3.35, point.z);
            if (find(world, player, eye, approachYaw - 180, false) != null) return true;
        }
        return false;
    }

    Angles find(WorldClient world, EntityPlayerSP player, Vec3d eye, float backYaw, boolean live) {
        return find(world, player, eye, backYaw, live, 0.5);
    }

    Angles find(WorldClient world, EntityPlayerSP player, Vec3d eye, float backYaw, boolean live, double preferredHeight) {
        if (!(item(player.getHeldItem()) instanceof ItemBlock)) return null;
        BridgeAim.Face face = new BridgeAim.Face(ledge, outward);
        java.util.List<Box> shape = shape(world, ledge);
        boolean xNormal = outward.getAxis() == EnumFacing.Axis.X;
        Vec3d back = rotation(0, backYaw);
        double reach = getBlockInteractionRange(player);
        Angles best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Box box : shape) {
            double plane = outward.getAxisDirection() == EnumFacing.AxisDirection.POSITIVE
                    ? box.getMax(outward.getAxis()) : box.getMin(outward.getAxis());
            double run = xNormal ? (ledge.getX() + plane - eye.x) / back.x : (ledge.getZ() + plane - eye.z) / back.z;
            if (!(run > 0)) continue;
            double lo = xNormal ? box.minZ : box.minX, hi = xNormal ? box.maxZ : box.maxX;
            double aligned = xNormal ? eye.z + back.z * run - ledge.getZ() : eye.x + back.x * run - ledge.getX();
            for (int i = -1; i < WIDTHS.length; i++) {
                double width = i < 0 ? Legacy.clamp(aligned, lo + 0.001, hi - 0.001) : lo + (hi - lo) * WIDTHS[i];
                for (int j = -1; j < HEIGHTS.length; j++) {
                    double fraction = j < 0 ? preferredHeight : HEIGHTS[j];
                    double height = box.minY + (box.maxY - box.minY) * fraction;
                    Vec3d target = new Vec3d(ledge.getX() + (xNormal ? plane : width), ledge.getY() + height,
                            ledge.getZ() + (xNormal ? width : plane));
                    Vec3d delta = target.subtract(eye);
                    if (delta.lengthSquared() > reach * reach) continue;
                    float yaw = (float) Math.toDegrees(Math.atan2(-delta.x, delta.z));
                    double score = Math.abs(Legacy.wrap(yaw - backYaw)) + Math.abs(fraction - preferredHeight) * 0.01;
                    if (score >= bestScore) continue;
                    MovingObjectPosition hit = raycast(world, eye, eye.add(delta.normalize().multiply(reach)));
                    if (!face.matches(hit) || vec(hit.hitVec).squaredDistanceTo(target) > 1.0e-6
                            || !placeable(player, hit, live)) continue;
                    bestScore = score;
                    best = new Angles(yaw, (float) Math.toDegrees(Math.atan2(-delta.y, delta.horizontalLength())));
                }
            }
        }
        return best;
    }

    boolean placeable(EntityPlayerSP player, MovingObjectPosition hit, boolean live) {
        if (!(item(player.getHeldItem()) instanceof ItemBlock)) return false;
        BlockPos destination = ledge.offset(outward);
        if (!destination.equals(destination(player, hit))) return false;
        // At takeoff the player can still overhang the future placement cell.
        // Check that collision from the actual pose before sending the first Use.
        if (!live && getBoundingBox(player).intersects(new Box(destination))) return true;
        return canPlace(player, hit);
    }
}

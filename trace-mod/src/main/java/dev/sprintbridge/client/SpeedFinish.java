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




/** Predict visible block faces using ordinary movement before committing the next input. */
final class SpeedFinish {
    static final class Window {
        final float low;
        final float high;
        Window(float low, float high) {
            this.low = low;
            this.high = high;
        }
        float low() { return low; }
        float high() { return high; }
}
    private final BridgeAim aim;
    private final Vec3d[] eyes;
    private final Box[] bodies;
    private final Vec3d heading;
    private final int touchdown;
    private final double reach;
    private final float sightFraction, preferredDip, incomingPitch;

    SpeedFinish(BridgeAim aim, EntityPlayerSP player, float yaw, int coastTicks, int coastDelay, int lateCoast, int brakeTicks, int sign,
                float sightFraction, float preferredDip, Vec3d[] turningInputs) {
        this.aim = aim;
        this.sightFraction = sightFraction;
        this.preferredDip = preferredDip;
        incomingPitch = player.rotationPitch;
        reach = getBlockInteractionRange(player);
        heading = rotation(0, yaw);
        touchdown = player.onGround ? 0 : FlatBridge.ticksToFloor(player, aim.ledge().getY() + 2);
        eyes = new Vec3d[touchdown + 4];
        bodies = new Box[eyes.length];
        Vec3d diagonal = rotation(0, yaw + 180 - sign * 45);
        Vec3d origin = getEntityPos(player);
        eyes[0] = origin.add(0, player.getEyeHeight(), 0);
        bodies[0] = getBoundingBox(player);
        Vec3d velocity = getVelocity(player);
        for (int t = 1; t < eyes.length; t++) {
            double acceleration = t > touchdown ? 0.098 : .0196;
            Vec3d input = heading.negate();
            if (t <= brakeTicks) input = input.add(heading.z * sign, 0, -heading.x * sign).normalize();
            if (t <= touchdown && (t > coastDelay && t <= coastDelay + coastTicks || t > touchdown - lateCoast)) acceleration = 0;
            Vec3d movement = turningInputs != null && t <= turningInputs.length && acceleration != 0 && t <= touchdown
                    ? turningInputs[t - 1] : input.multiply(acceleration);
            // A press is consumed before movement. From the first Classic use
            // onward the entire placement phase holds the mirrored diagonal.
            if (turningInputs != null && t >= turningInputs.length)
                movement = diagonal.multiply(t > touchdown ? .098 : .0196);
            if (t <= touchdown && t > touchdown - lateCoast) movement = Vec3d.ZERO;
            Vec3d step = velocity.add(movement);
            if (t >= touchdown) step = new Vec3d(step.x, aim.ledge().getY() + 2 - bodies[t-1].minY, step.z);
            eyes[t] = eyes[t-1].add(step);
            bodies[t] = bodies[t-1].offset(step);
            double drag = t > touchdown ? 0.546 : 0.91;
            velocity = new Vec3d(step.x * drag, (step.y - 0.08) * 0.98, step.z * drag);
        }
    }

    // The last horizontal step follows the vertical collision in vanilla.
    // Check both axes on the touchdown block using the preceding footprint.
    boolean hasLandingFooting() {
        if (touchdown == 0) return true;
        Box body = bodies[touchdown - 1];
        BlockPos cap = aim.speedFace(3).destination();
        double x = Math.min(body.maxX, cap.getX()+1) - Math.max(body.minX, cap.getX());
        double z = Math.min(body.maxZ, cap.getZ()+1) - Math.max(body.minZ, cap.getZ());
        return x > .018 && z > .018;
    }

    double landingAdvance() {
        return bodies[touchdown].center().subtract(Vec3d.ofCenter(aim.ledge())).dotProduct(unit(aim.outward()));
    }

    int ticksToLanding() { return touchdown; }

    double sideExitCost(int sign, boolean centered) {
        Vec3d row = unit(aim.outward());
        Vec3d side = new Vec3d(-row.z * sign, 0, row.x * sign);
        Vec3d relative = bodies[touchdown].center().subtract(Vec3d.ofCenter(aim.ledge()));
        double velocity = touchdown == 0 ? 0 : .91 * eyes[touchdown].subtract(eyes[touchdown - 1]).dotProduct(side);
        double exit = relative.dotProduct(side) + 3 * velocity;
        if (centered) return .12 * Math.abs(exit) + 2 * Math.max(0, Math.abs(exit) - .25);
        return 3 * Math.max(0, -.20 - exit) + 3 * Math.max(0, exit - .62);
    }

    double forwardSpeedAtLanding() {
        if (touchdown == 0) return 0;
        return eyes[touchdown].subtract(eyes[touchdown - 1]).dotProduct(unit(aim.outward())) * .91;
    }

    static final class ClassicLook {

        final float pitch;

        final int turnTicks;

        final float dip;

        final boolean capLast;

        final int dipFrom;

        final int dipUntil;

        final int fourthTick;

        ClassicLook(float pitch, int turnTicks, float dip, boolean capLast, int dipFrom, int dipUntil, int fourthTick) {

            this.pitch = pitch;

            this.turnTicks = turnTicks;

            this.dip = dip;

            this.capLast = capLast;

            this.dipFrom = dipFrom;

            this.dipUntil = dipUntil;

            this.fourthTick = fourthTick;

        }

        float pitch() { return pitch; }

        int turnTicks() { return turnTicks; }

        float dip() { return dip; }

        boolean capLast() { return capLast; }

        int dipFrom() { return dipFrom; }

        int dipUntil() { return dipUntil; }

        int fourthTick() { return fourthTick; }

        boolean gradualDip() { return dipFrom < fourthTick; }
    }

    static final class Recovery {
        final int[] ticks;
        final float[] pitch;
        final boolean capLast;
        final boolean skipCap;
        final int rise;
        int turnoutTick;

        Recovery(int[] ticks, float[] pitch, boolean capLast, boolean skipCap, int rise) {
            this.rise = rise;
            this.ticks = ticks;
            this.turnoutTick = ticks[ticks.length - 1];
            this.pitch = pitch;
            this.capLast = capLast;
            this.skipCap = skipCap;
        }

        double peakDip() {
            double rate = 0;
            for (int i = 1; i < pitch.length; i++)
                rate = Math.max(rate, (pitch[i] - pitch[i - 1]) / (ticks[i] - ticks[i - 1]));
            return rate;
        }

        private int contactIndex(int placed) {
            return skipCap && !capLast && placed >= 3 ? placed + 1 : placed;
        }

        int contactTick(int placed) {
            return ticks[contactIndex(placed)];
        }

        void setLandingPitch(float sight) {
            // A dropped cap can leave a virtual sample after the actual last use.
            java.util.Arrays.fill(pitch, contactIndex(3), pitch.length, sight);
        }

        float pitchAt(double time) {
            for (int i = 1; i < ticks.length; i++) {
                if (time <= ticks[i]) {
                    double t = Math.max(0, (time - ticks[i - 1]) / (ticks[i] - ticks[i - 1]));
                    double span = ticks[i] - ticks[i - 1];
                    double step = pitch[i] - pitch[i - 1];
                    double slopeIn = tangent(i - 1) * span, slopeOut = tangent(i) * span;
                    return (float)(pitch[i - 1] + t * (slopeIn + t * (3 * step - 2 * slopeIn - slopeOut
                            + t * (slopeIn + slopeOut - 2 * step))));
                }
            }
            return pitch[pitch.length - 1];
        }

        // Shared tangents carry pitch speed through contacts without overshoot.
        private double tangent(int index) {
            if (index == 0 || index == pitch.length - 1) return 0;
            double left = (pitch[index] - pitch[index-1]) / (ticks[index] - ticks[index-1]);
            double right = (pitch[index+1] - pitch[index]) / (ticks[index+1] - ticks[index]);
            return left * right > 0 ? 2 * left * right / (left + right) : 0;
        }
    }

    // Landing on the sixth block can leave the player inside the space for the
    // next raised center. Find five separate, reachable contacts for that Classic.
    Recovery recovery(int first, boolean quickRebound, boolean fiveRecovery) {
        if (touchdown < first + 3 || touchdown > 12) return null;
        Recovery best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (boolean capLast : new boolean[]{false, true}) {
            int[] order = capLast ? new int[]{0, 1, 2, 3, 4} : new int[]{0, 1, 2, 4, 3};
            int end = touchdown - 1;
            if (supports(bodies[end], aim.speedFace(capLast ? 3 : 2).destination())) end++;
            int start = first - 1;
            int span = end - start + 1;
            if (span < order.length) continue;
            Window[][] ranges = new Window[order.length][span];
            for (int i = 0; i < order.length; i++) {
                BridgeAim.Face face = aim.speedFace(order[i]);
                Box block = new Box(face.destination());
                for (int j = i; j <= span - order.length + i; j++) {
                    int tick = start + j;
                    if (!bodies[tick].expand(.015, 0, .015).intersects(block))
                        ranges[i][j] = window(aim, face, eyes[tick], heading, reach, .07, .07);
                }
            }
            // Bit zero is the first contact. The remaining four set bits choose
            // later ticks. Prefer a short continuous stroke with little pitch travel.
            for (int mask = 1; mask < (1 << span); mask += 2) {
                if (Integer.bitCount(mask) != order.length) continue;
                int[] ticks = new int[order.length];
                float[] pitches = new float[order.length];
                double cost = 0;
                int index = 0;
                for (int j = 0; j < span; j++) {
                    if ((mask & (1 << j)) == 0) continue;
                    Window window = ranges[index][j];
                    if (window == null || window.low() >= window.high()) break;
                    float margin = Math.min(.8f, (window.high() - window.low()) * .2f);
                    pitches[index] = index == 0 ? .5f * (window.low() + window.high())
                            : Math.max(window.low() + margin, Math.min(window.high() - margin, pitches[index - 1]));
                    ticks[index] = start + j + 1;
                    if (index > 0) cost += Math.abs(pitches[index] - pitches[index - 1]) / (ticks[index] - ticks[index - 1]);
                    index++;
                }
                if (index == order.length) {
                    cost += .8 * (ticks[index - 1] - first);
                    if (cost < bestCost) {
                        boolean lift = false;
                        for (int k = 1; k < pitches.length; k++) lift |= pitches[k] < pitches[k - 1];
                        if (lift && !fitSupports(ranges, start, ticks, pitches, capLast)) continue;
                        bestCost = cost;
                        best = new Recovery(ticks, pitches, capLast, lift, 1);
                    }
                }
            }
        }
        if (quickRebound && fiveRecovery) {
            if (best != null && best.skipCap) best.turnoutTick = best.contactTick(3);
            return smoothOpenerRecovery(first, best);
        }
        if (quickRebound && (best == null || best.skipCap)) {
            if (best != null) best.turnoutTick = best.contactTick(3);
            double bestCostAtLanding = best == null ? Double.POSITIVE_INFINITY : recoveryCost(best);
            for (int choice = 1; choice <= 4; choice++) {
                Recovery option = supportsOnly(first, choice % 4, true);
                if (option == null) continue;
                double cost = recoveryCost(option);
                if (cost < bestCostAtLanding) {
                    best = option;
                    bestCostAtLanding = cost;
                }
            }
            return best;
        }
        if (best != null && best.skipCap) {
            // Choose the gentlest supported step on this heading. Keep the same
            // takeoff boundary even when the alternate support appears earlier.
            int turnout = best.turnoutTick;
            double bestTravel = sightTravel(best);
            for (int rise = 1; rise <= 3 && bestTravel > .01; rise++) {
                Recovery option = supportsOnly(first, rise);
                if (option == null || option.turnoutTick > turnout) continue;
                double travel = sightTravel(option);
                if (travel + .25 < bestTravel) {
                    option.turnoutTick = turnout;
                    best = option;
                    bestTravel = travel;
                }
            }
        }
        return best;
    }

    // Prefer a common sight through the first three supports. Only the last
    // contact needs to dip, and it must leave time for the rebound.
    private Recovery smoothOpenerRecovery(int first, Recovery current) {
        double best = current == null ? Double.POSITIVE_INFINITY : openerCost(current);
        for (int rise = 0; rise <= 3; rise++) {
            Recovery option = supportsOnly(first, rise, true);
            if (option == null || option.turnoutTick > touchdown) continue;
            double cost = openerCost(option);
            if (cost < best) {
                current = option;
                best = cost;
            }
        }
        return current;
    }

    double openerCost(Recovery stroke) {
        double travel = 0;
        for (int i = 1; i < stroke.pitch.length; i++)
            travel += Math.abs(stroke.pitch[i] - stroke.pitch[i - 1]);
        return recoveryCost(stroke) + .65 * travel
                + .20 * Math.abs(stroke.pitch[0] - incomingPitch)
                + .15 * (stroke.turnoutTick - stroke.ticks[0]);
    }

    double recoveryCost(Recovery stroke) {
        // A use consumed after touchdown costs a full grounded movement sample.
        // Reserve the final airborne tick for the beginning of the forward turn.
        return 16 * Math.max(0, stroke.turnoutTick - touchdown)
                + 1.1 * Math.max(0, stroke.turnoutTick - touchdown + 1)
                + .48 * stroke.peakDip() + .12 * Math.abs(stroke.pitch[0] - incomingPitch);
    }

    private double sightTravel(Recovery stroke) {
        float drop = stroke.pitch[stroke.pitch.length - 1] - stroke.pitch[0];
        return drop + .2 * Math.abs(stroke.pitch[0] - incomingPitch);
    }

    // Drop the cosmetic raised center if a five-contact stroke reverses pitch.
    // Intersect the remaining four windows from the end first so early contacts
    // cannot force a later lift. Tick and movement timing stay with the original stroke.
    private boolean fitSupports(Window[][] windows, int start, int[] ticks, float[] pitch, boolean capLast) {
        int cap = capLast ? 4 : 3;
        // Fit one smooth downward stroke through the true support windows.
        // A pair of windows bounds how steep the whole stroke may be.
        int last = capLast ? ticks.length - 2 : ticks.length - 1;
        float[] low = new float[ticks.length], high = new float[ticks.length];
        double[] progress = new double[ticks.length];
        double minDrop = 0, maxDrop = 180;
        for (int i = 0; i < ticks.length; i++) {
            if (i == cap) continue;
            Window window = windows[i][ticks[i] - start - 1];
            float margin = Math.min(.8f, .2f * (window.high() - window.low()));
            low[i] = window.low() + margin;
            high[i] = window.high() - margin;
            double t = (ticks[i] - ticks[0]) / (double)(ticks[last] - ticks[0]);
            progress[i] = t*t*(3-2*t);
            for (int j = 0; j < i; j++) {
                if (j == cap) continue;
                double span = progress[i] - progress[j];
                minDrop = Math.max(minDrop, (low[i] - high[j]) / span);
                maxDrop = Math.min(maxDrop, (high[i] - low[j]) / span);
            }
        }
        if (minDrop <= maxDrop) {
            double floor = -90, roof = 90;
            for (int i = 0; i < ticks.length; i++) {
                if (i == cap) continue;
                floor = Math.max(floor, low[i] - minDrop * progress[i]);
                roof = Math.min(roof, high[i] - minDrop * progress[i]);
            }
            double from = Math.max(floor, Math.min(roof, incomingPitch));
            for (int i = 0; i < ticks.length; i++) {
                double t = Math.min(1, (ticks[i] - ticks[0]) / (double)(ticks[last] - ticks[0]));
                pitch[i] = (float)(from + minDrop * t*t*(3-2*t));
            }
            return true;
        }
        float[] ceiling = new float[ticks.length];
        float upper = Float.POSITIVE_INFINITY;
        for (int i = ticks.length - 1; i >= 0; i--) {
            if (i == cap) continue;
            Window window = windows[i][ticks[i] - start - 1];
            float margin = Math.min(.8f, .2f * (window.high() - window.low()));
            upper = Math.min(upper, window.high() - margin);
            if (upper < window.low() + margin) return false;
            ceiling[i] = upper;
        }
        float previous = -90;
        for (int i = 0; i < ticks.length; i++) {
            if (i == cap) {
                pitch[i] = previous;
            } else {
                Window window = windows[i][ticks[i] - start - 1];
                float margin = Math.min(.8f, .2f * (window.high() - window.low()));
                float desired = i == 0 ? incomingPitch : previous;
                previous = Math.min(ceiling[i], Math.max(desired, window.low() + margin));
                pitch[i] = previous;
            }
        }
        return true;
    }

    Recovery supportsOnly(int first, int rise) {
        return supportsOnly(first, rise, false);
    }

    private Recovery supportsOnly(int first, int rise, boolean quick) {
        int start = first - 1;
        if (touchdown < start + 3 || touchdown > 12) return null;
        int end = touchdown - 1;
        // Only defer the landing block if the preceding block firmly supports the feet.
        if (supports(bodies[end].expand(-.08, 0, -.08), aim.recoveryFace(2, rise).destination())) end++;
        Window[][] faces = new Window[4][end + 1];
        for (int i = 0; i < faces.length; i++) {
            BridgeAim.Face face = aim.recoveryFace(i, rise);
            Box block = new Box(face.destination());
            for (int tick = start + i; tick <= end - (3 - i); tick++) {
                if (!bodies[tick].expand(.015, 0, .015).intersects(block))
                    faces[i][tick] = window(aim, face, eyes[tick], heading, reach, .07, .07);
            }
        }
        Window firstFace = faces[0][start];
        if (firstFace == null) return null;
        Recovery best = null;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int second = start + 1; second <= end - 2; second++) {
            Window two = faces[1][second];
            if (two == null) continue;
            for (int third = second + 1; third < end; third++) {
                Window three = faces[2][third];
                if (three == null) continue;
                float low = Math.max(firstFace.low(), Math.max(two.low(), three.low()));
                float high = Math.min(firstFace.high(), Math.min(two.high(), three.high()));
                if (low >= high) continue;
                for (int last = third + 1; last <= end; last++) {
                    Window landing = faces[3][last];
                    if (landing == null) continue;
                    float lo = Math.max(low, landing.low() - preferredDip);
                    float hi = Math.min(high, landing.high());
                    if (lo >= hi) continue;
                    // Favor a shared angle when both faces allow it. Stay inside
                    // the valid pitch window on narrow side contacts.
                    float startPitch = lo + sightFraction * (hi - lo);
                    if (landing.low() < hi)
                        startPitch = Math.max(lo, landing.low()) + sightFraction * (hi - Math.max(lo, landing.low()));
                    float margin = Math.min(.4f, .15f * (landing.high() - landing.low()));
                    float endPitch = Math.max(startPitch, Math.min(startPitch + preferredDip, landing.low() + margin));
                    if (endPitch < landing.low() || endPitch > landing.high()) continue;
                    double cost = endPitch - startPitch + .35 * (last - start) + (quick ? 12 * Math.max(0, last + 1 - touchdown) : 0);
                    if (cost < bestCost) {
                        bestCost = cost;
                        best = new Recovery(new int[]{first, second + 1, third + 1, last + 1}, new float[]{startPitch, startPitch, startPitch, endPitch}, true, true, rise);
                    }
                }
            }
        }
        return best;
    }

    enum FirstContact { EXACT, WIDEST }

    ClassicLook classicLook(int entryTicks, FirstContact contact, boolean fourthBlock) {
        ClassicLook look = classicLook(entryTicks, false, false, contact, fourthBlock);
        if (entryTicks == 0 || (look != null && (contact != FirstContact.EXACT || look.dipUntil() == entryTicks + 4))) return look;
        ClassicLook otherOrder = classicLook(entryTicks, true, false, contact, fourthBlock);
        if (otherOrder != null && (look == null || otherOrder.dipUntil() < look.dipUntil())) look = otherOrder;
        if (look == null) look = classicLook(entryTicks, false, true, contact, fourthBlock);
        if (look == null) look = classicLook(entryTicks, true, true, contact, fourthBlock);
        return look;
    }

    private ClassicLook classicLook(int entryTicks, boolean capLast, boolean allowLanding, FirstContact contact, boolean fourthBlock) {
        int[] order = capLast ? new int[]{0, 1, 2, 3, 4} : new int[]{0, 1, 2, 4, 3};
        boolean supported = touchdown > 0 && (supports(bodies[touchdown-1], aim.speedFace(2).destination())
                || capLast && supports(bodies[touchdown-1], aim.speedFace(3).destination()));
        int limit = touchdown + (allowLanding && supported ? 1 : 0);
        int firstTick = entryTicks == 0 ? 2 : entryTicks - 1;
        int earliestTick = entryTicks == 0 ? 0 : firstTick;
        if (limit - earliestTick < order.length) return null;
        Window[][] windows = new Window[order.length][limit];
        for (int index = 0; index < order.length; index++) {
            BridgeAim.Face face = aim.speedFace(order[index]);
            Box block = new Box(face.destination());
            // Reserve a different tick for every earlier and later placement.
            boolean reachable = false;
            int lastTick = limit - (order.length - index);
            for (int tick = earliestTick + index; tick <= lastTick; tick++) {
                if (tick == touchdown && index != order.length - 1) continue;
                if ((entryTicks > 0 ? bodies[tick].expand(.035, 0, .035) : bodies[tick]).intersects(block)) continue;
                Window fit = entryTicks > 0
                        ? window(aim, face, eyes[tick], heading, reach, .045, .06)
                        : window(face, eyes[tick]);
                windows[index][tick] = fit;
                if (fit != null) reachable = true;
            }
            if (!reachable) return null;
        }
        // Plan the high sight and the final dip together. The first four real
        // contacts share one angle. The last samples a slightly steeper ray.
        for (int first = firstTick; first >= earliestTick; first--) {
            for (int end = first + 4; end < limit; end++) {
                if (fourthBlock && (end + 1 > touchdown ||
                        window(aim.fourBlockExtension(), eyes[end + 1], .035) == null)) continue;
                Window last = windows[4][end];
                if (last == null) continue;
                for (int fourth = end - 1; fourth >= first + 3; fourth--) {
                    Window penultimate = windows[3][fourth];
                    if (penultimate == null) continue;
                    ClassicLook best = fitFirstThree(windows, first, fourth, end, capLast, contact, entryTicks == 0);
                    if (best != null) return best;
                }
            }
        }
        return null;
    }

    private ClassicLook fitFirstThree(Window[][] windows, int first, int fourth, int end,
                                      boolean capLast, FirstContact contact, boolean allowEarlyDip) {
        Window penultimate = windows[3][fourth], last = windows[4][end];
        ClassicLook best = null, gradual = null;
        float bestMargin = 0;
        int lastFirst = contact == FirstContact.EXACT ? first : fourth - 3;
        for (int t = first; t <= lastFirst; t++) {
            Window firstFace = windows[0][t];
            if (firstFace == null) continue;
            for (int second = t+1; second < fourth-1; second++) {
                Window w2 = windows[1][second];
                if (w2 == null) continue;
                for (int third = second+1; third < fourth; third++) {
                    Window w3 = windows[2][third];
                    if (w3 == null) continue;
                    float baseLow = Math.max(firstFace.low, Math.max(w2.low, w3.low));
                    float baseHigh = Math.min(firstFace.high, Math.min(w2.high, w3.high));
                    if (baseLow >= baseHigh) continue;
                    float low = Math.max(baseLow, penultimate.low), high = Math.min(baseHigh, penultimate.high);
                    if (allowEarlyDip && gradual == null && entryCanDip(baseLow, baseHigh, penultimate, last)) {
                        gradual = fitGradualDip(baseLow, baseHigh, penultimate, last, t, third, fourth, end, capLast);
                    }
                    // Prefer a modest dip. A tight face may permit less; both endpoints must fit.
                    if (low > high || low > last.high) continue;
                    float dip = Math.min(12, Math.max(0, Math.min(last.high - low,
                            Math.max(preferredDip, last.low - high + .8f))));
                    low = Math.max(low, last.low - dip);
                    high = Math.min(high, last.high - dip);
                    if (high - low <= bestMargin) continue;
                    bestMargin = high - low;
                    best = new ClassicLook(low + sightFraction * (high - low), t + 1, dip, capLast, fourth + 1,
                            end + 1, fourth + 1);
                }
            }
        }
        return best != null ? best : gradual;
    }

    private static boolean entryCanDip(float low, float high, Window fourth, Window last) {
        return low <= fourth.high && low <= last.high && high + 12 >= last.low;
    }

    /** Keep a fixed pitch through contact three, then follow one downward curve through four and five. */
    private ClassicLook fitGradualDip(float low, float high, Window fourth, Window last,
                                      int firstTick, int thirdTick, int fourthTick, int endTick, boolean capLast) {
        double t = (fourthTick - thirdTick) / (double)(endTick - thirdTick);
        double progress = t * t * (3 - 2 * t);
        // At the last two contacts the pitch must be base + progress*dip and base + dip.
        // Intersect the allowed separations for each pair of face windows first.
        double minDip = Math.max(0, Math.max(last.low - high,
                Math.max((fourth.low - high) / progress, (last.low - fourth.high) / (1 - progress))));
        double maxDip = Math.min(12, Math.min(last.high - low,
                Math.min((fourth.high - low) / progress, (last.high - fourth.low) / (1 - progress))));
        if (minDip >= maxDip) return null;
        double margin = .2 * (maxDip - minDip);
        float dip = (float)Legacy.clamp(preferredDip, minDip + margin, maxDip - margin);
        float lo = (float)Math.max(low, Math.max(fourth.low - progress * dip, last.low - dip));
        float hi = (float)Math.min(high, Math.min(fourth.high - progress * dip, last.high - dip));
        if (hi <= lo) return null;
        return new ClassicLook(lo + sightFraction * (hi - lo), firstTick + 1, dip, capLast, thirdTick + 1,
                endTick + 1, fourthTick + 1);
    }

    // Ease from the fourth contact through the fifth, then carry that rate into the turnout.
    static double placementProgress(double t, double ease) {
        return t*t*t * (1 - (1-ease)*t*(1-t));
    }

    static double placementSlope(double t, double ease) {
        return t*t * (3 + (1-ease)*t*(5*t - 4));
    }

    static double placementAcceleration(double t, double ease) {
        return t * (6 + (1-ease)*t*(20*t - 12));
    }

    private boolean supports(Box body, BlockPos pos) {
        return pos.getY() == aim.ledge().getY() + 1 && body.maxX > pos.getX() && body.minX < pos.getX() + 1
                && body.maxZ > pos.getZ() && body.minZ < pos.getZ() + 1;
    }

    private Window window(BridgeAim.Face face, Vec3d eye) {
        return window(face, eye, .035);
    }

    private Window window(BridgeAim.Face face, Vec3d eye, double inset) {
        return window(aim, face, eye, heading, reach, inset);
    }

    static Window window(BridgeAim aim, BridgeAim.Face face, Vec3d eye, Vec3d heading, double reach, double inset) {
        return window(aim, face, eye, heading, reach, inset, .02);
    }

    static Window window(BridgeAim aim, BridgeAim.Face face, Vec3d eye, Vec3d heading, double reach, double inset, double sideInset) {
        Vec3d outward = unit(aim.outward());
        Vec3d front = Vec3d.ofCenter(face.anchor()).add(outward.multiply(0.5));
        double toward = -heading.dotProduct(outward);
        double run = eye.subtract(front).dotProduct(outward) / toward;
        boolean top = face.side() == EnumFacing.UP;
        if (toward <= 0 || run <= 0 && !top) return null;
        double drop = eye.y - face.anchor().getY() - 1;
        double near = top ? Math.max(0.001, run + inset / toward) : run;
        double far = top ? run + (1 - inset) / toward : run;
        if (far <= near && top || far <= 0 || drop <= 0) return null;
        boolean alongX = aim.outward().getFrontOffsetX() == 0;
        double start = alongX ? eye.x - face.anchor().getX() : eye.z - face.anchor().getZ();
        double drift = alongX ? heading.x : heading.z;
        if (Math.abs(drift) > 0.0001) {
            double lo = (sideInset - start) / drift, hi = (1 - sideInset - start) / drift;
            near = Math.max(near, Math.min(lo, hi));
            far = Math.min(far, Math.max(lo, hi));
        } else if (start < sideInset || start > 1 - sideInset) return null;
        if (far < near || near * near + drop * drop > reach * reach) return null;
        double lo = Math.toDegrees(Math.atan2(drop + (top ? 0 : inset), far));
        double hi = Math.toDegrees(Math.atan2(drop + (top ? 0 : 1 - inset), near));
        return new Window((float)lo + 0.08f, (float)hi - 0.08f);
    }
}

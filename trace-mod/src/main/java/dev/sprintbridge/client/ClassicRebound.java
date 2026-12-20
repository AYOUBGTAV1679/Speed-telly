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


/** Plan a rebound in row coordinates. Positive sideways is the mirrored turnout direction. */
final class ClassicRebound {
    static final class Launch {
        final double yaw;
        final boolean diagonal;
        final boolean firstAirDiagonal;
        final boolean thirdAirBack;
        final boolean secondAirSide;
        Launch(double yaw, boolean diagonal, boolean firstAirDiagonal, boolean thirdAirBack, boolean secondAirSide) {
            this.yaw = yaw;
            this.diagonal = diagonal;
            this.firstAirDiagonal = firstAirDiagonal;
            this.thirdAirBack = thirdAirBack;
            this.secondAirSide = secondAirSide;
        }
        double yaw() { return yaw; }
        boolean diagonal() { return diagonal; }
        boolean firstAirDiagonal() { return firstAirDiagonal; }
        boolean thirdAirBack() { return thirdAirBack; }
        boolean secondAirSide() { return secondAirSide; }
}

    static boolean needsStraightInput(double projectedSide) {
        // On this side the usual placement diagonal carries the feet away from
        // the next attachment face. S retains the forward component of the jump.
        return projectedSide < -.06;
    }

    static double centerAngle(double side) {
        return Legacy.clamp(Math.toDegrees(Math.atan2(side, 2.1)), -10, 10);
    }

    static Launch choose(double along, double side, double alongSpeed, double sideSpeed,
                         double maxYaw, double tail, double sideTarget, double lead, double preferredYaw, double inset, boolean centered) {
        double bestCost = Double.POSITIVE_INFINITY;
        Launch best = new Launch(0, false, false, false, false);
        // Shortening the sweep is feasible once the runner can sight diagonally
        // across the row. Until then, favor steering toward that side at takeoff.
        double angleWeight = centered ? .001 : .004 + .037 * Legacy.clamp((side - .23) / .18, 0, 1);
        for (int keys = 0; keys < 16; keys++) {
            boolean diagonal = (keys & 1) != 0;
            boolean airDiagonal = (keys & 2) != 0;
            boolean thirdBack = (keys & 4) != 0;
            boolean secondSide = (keys & 8) != 0;
            for (double yaw = maxYaw; yaw >= Math.min(-34, maxYaw - 6); yaw -= 1.5) {
                double cost = score(along, side, alongSpeed, sideSpeed, yaw, tail,
                        diagonal, airDiagonal, thirdBack, secondSide, sideTarget, lead, inset, centered);
                cost += angleWeight * Math.abs(yaw - preferredYaw);
                if (cost < bestCost) {
                    bestCost = cost;
                    best = new Launch(yaw, diagonal, airDiagonal, thirdBack, secondSide);
                }
            }
        }
        return best;
    }

    private static double score(double z, double x, double vz, double vx, double yaw, double tail,
                                boolean diagonal, boolean airDiagonal, boolean thirdBack, boolean secondSide, double sideTarget, double lead, double inset, boolean centered) {
        double takeoffSide = x + 4 * vx;
        // The sprint impulse follows the camera. Ground acceleration follows W or W+D.
        double view = Math.toRadians(yaw);
        double keys = Math.toRadians(yaw + (diagonal ? 45 : 0));
        vz += .2 * Math.cos(view) + .1274 * Math.cos(keys);
        vx += .2 * Math.sin(view) + .1274 * Math.sin(keys);
        z += vz;
        x += vx;
        vz *= .546;
        vx *= .546;
        double oblique = centered ? centerAngle(takeoffSide) : Legacy.clamp(Math.toDegrees(Math.atan2(.425 + takeoffSide, 1.8)) - 1.5, 1, 34);
        oblique = Math.max(oblique, yaw + tail + 2);
        double back = -180 + oblique;
        double rayPenalty = 0;
        double capClearancePenalty = 0;
        boolean sprint = true;
        for (int tick = 1; tick <= 8; tick++) {
            // Estimate the two interior headings of the three-tick placement turn.
            double fraction = tick==1 ? 0 : tick==2 ? .29 : tick==3 ? .70 : 1;
            double heading = yaw + tail + fraction * (back - yaw - tail);
            int sector = (int)Math.round(Math.abs(heading) / 45);
            if (tick == 1 && airDiagonal) sector = Math.max(sector, 1);
            if (tick == 2 && secondSide) sector = 2;
            if (tick == 3 && thirdBack) sector = 4;
            if (tick >= 4) sector = centered || Double.isFinite(inset) && needsStraightInput(takeoffSide) ? 4 : 3;
            if (tick == 8) {
                heading += lead;
                sector = 4;
            }
            if (sector >= 2) sprint = false;
            double movement = Math.toRadians(heading + sector * 45);
            double acceleration = sprint ? .02548 : .0196;
            vz += acceleration * Math.cos(movement);
            vx += acceleration * Math.sin(movement);
            z += vz;
            x += vx;
            vz *= .91;
            vx *= .91;
            if (tick == 3) {
                double raySide = x - (z - .5) * Math.tan(Math.toRadians(oblique));
                rayPenalty = 7 * Math.max(0, Math.abs(raySide) - .40);
            }
            if (tick == 6) {
                // The fourth contact can only add the raised center once the
                // feet clear its front or side, one movement before touchdown.
                double clearance = Math.max(z - 2.5, Math.abs(x) - .5);
                capClearancePenalty = 12 * Math.max(0, .355 - clearance);
            }
        }
        // Carry landing velocity into the score. A short landing followed by a slow
        // launch can miss the raised center even when the current five blocks fit.
        double forwardCost = 2 * Math.abs(z + 4 * (vz - .25) - 3.60);
        if (Double.isFinite(inset) && (centered || takeoffSide >= .14 || inset < -.36)) {
            // The final one or two air inputs can trim an overshoot. A short launch
            // cannot add those same centimeters back once the fifth block is down.
            double shortfall = BridgeAim.CLASSIC_FRONT_EDGE - inset - z;
            forwardCost = 20 * Math.max(0, shortfall - .012) + 20 * Math.max(0, -shortfall - .032)
                    + 2 * Math.abs(shortfall);
        }
        double lateralError = x + 1.4 * vx - sideTarget;
        if (Double.isFinite(inset) && inset < -.30 && !centered) {
            // Build the side lane before extending the landing. A fast jump straight
            // out of the lane makes the first placement face unreachable.
            forwardCost += Math.min(1, (-inset - .30) * 5) * 6 * Math.abs(lateralError);
        }
        return forwardCost + 12 * Math.max(0, .26 - vz) + (centered ? 7 : 2.3) * Math.abs(lateralError) + rayPenalty + capClearancePenalty
                + 6 * Math.max(0, 3.45 - z) + 5 * Math.max(0, z - 3.76 - (Double.isFinite(inset) ? Math.max(0, -.30 - inset) : 0))
                + 3 * Math.max(0, Math.abs(x) - .58) + .0015 * (yaw + 24);
    }

    private ClassicRebound() {}
}

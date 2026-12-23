package dev.sprintbridge.client;

import java.util.*;

public class Dump2 {
    static String d(double v) { return Double.toString(v); }
    public static void main(String[] a) throws Exception {
        Random r = new Random(11);
        double[] insets = {Double.POSITIVE_INFINITY, -.5, -.35, -.2, 0, .1};
        for (int n = 0; n < 500; n++) {
            double along = .2 + r.nextDouble() * .8, side = r.nextDouble() * .7 - .15, vz = r.nextDouble() * .3, vx = r.nextDouble() * .1 - .05;
            double maxYaw = r.nextDouble() * 50 - 25, tail = r.nextDouble() * 20, sideTarget = r.nextDouble() * .4 - .2, lead = r.nextDouble() * 6;
            double pref = r.nextDouble() * 40 - 20, inset = insets[r.nextInt(insets.length)];
            boolean centered = r.nextBoolean();
            ClassicRebound.Launch l = ClassicRebound.choose(along, side, vz, vx, maxYaw, tail, sideTarget, lead, pref, inset, centered);
            System.out.println("CR " + d(along) + " " + d(side) + " " + d(vz) + " " + d(vx) + " " + d(maxYaw) + " " + d(tail) + " " + d(sideTarget) + " " + d(lead) + " " + d(pref) + " " + d(inset) + " " + centered
                + " -> " + d(l.yaw) + " " + l.diagonal + " " + l.firstAirDiagonal + " " + l.thirdAirBack + " " + l.secondAirSide);
        }
        for (int n = 0; n < 400; n++) {
            float y0 = r.nextFloat() * 360 - 180, p0 = r.nextFloat() * 100 - 20;
            double easing = .35 + r.nextDouble() * .4, bend = r.nextDouble() * 2 - 1;
            FinishStroke s = new FinishStroke(y0, p0, easing, bend);
            StringBuilder ops = new StringBuilder("S " + Float.toString(y0) + " " + Float.toString(p0) + " " + d(easing) + " " + d(bend));
            boolean lift = r.nextInt(4) == 0; double rate = -r.nextDouble() * 3 * (r.nextBoolean() ? 1 : 0);
            if (lift) { s.continueLift(rate); ops.append(" L " + d(rate)); }
            int tick = 1 + r.nextInt(2), contacts = 1 + r.nextInt(4);
            if (r.nextInt(3) == 0) {
                float ey = r.nextFloat() * 360 - 180, ep = -r.nextFloat() * 70;
                int t = 2 + r.nextInt(4); s.approachRoof(t, ey, ep); ops.append(" R " + t + " " + Float.toString(ey) + " " + Float.toString(ep));
                tick = Math.max(tick, t + 1);
            }
            for (int k = 0; k < contacts && s != null; k++) {
                tick += 1 + r.nextInt(4); float ey = r.nextFloat() * 360 - 180, ep = r.nextFloat() * 100 - 20;
                try { s.add(tick, ey, ep); ops.append(" A " + tick + " " + Float.toString(ey) + " " + Float.toString(ep)); } catch (IllegalArgumentException e) { break; }
            }
            if (r.nextInt(3) == 0) { s.returnFromRoof(); ops.append(" F"); }
            ops.append(" T " + tick); System.out.println("ST " + ops);
            final StringBuilder out = new StringBuilder();
            ClutchFinish.View v = new ClutchFinish.View() {
                public boolean solid(int x, int y, int z) { return false; }
                public boolean clear(int x, int y, int z) { return true; }
                public boolean canBuild() { return false; }
                public int available() { return 0; }
                public boolean use(int x, int y, int z, int dx, int dz) { return false; }
                public void look(float yaw, float pitch) { out.append(' ').append(Float.toString(yaw)).append('/').append(Float.toString(pitch)); }
            };
            for (double t = 0; t <= tick + 1; t += .37) s.render(v, t);
            System.out.println("OUT" + out);
        }
    }
}

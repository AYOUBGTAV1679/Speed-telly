package dev.ayoub.replay.motion;

/**
 * Minecraft-independent port of the predictive parts of FlatBridge.
 * The runtime must supply the live pose/velocity and collision-derived runway;
 * this class never reads Minecraft state or writes OS input.
 */
public final class FlatBridgePlanner {
    public static final double FIVE_FLAT_THRESHOLD = .450;
    private static final double AIR_DRAG = .91;

    public static final class Vec {
        public final double x,y,z;
        public Vec(double x,double y,double z) {
            if(!finite(x)||!finite(y)||!finite(z)) throw new IllegalArgumentException("non-finite vector");
            this.x=x;this.y=y;this.z=z;
        }
        public Vec add(Vec b){return new Vec(x+b.x,y+b.y,z+b.z);}
        public Vec subtract(Vec b){return new Vec(x-b.x,y-b.y,z-b.z);}
        public Vec multiply(double n){return new Vec(x*n,y*n,z*n);}
        public double dot(Vec b){return x*b.x+y*b.y+z*b.z;}
        public double length(){return Math.sqrt(dot(this));}
        public Vec normalize(){double n=length();return n<1e-12?new Vec(0,0,0):multiply(1/n);}
    }

    private FlatBridgePlanner(){}

    /** Exact FlatBridge five-block reach forecast, parameterized by source runtime values. */
    public static double fiveAdvance(Vec positionFromLedgeCenter,Vec velocity,Vec facing,
            Vec outward,double feetY,double floorY,double playerHalfWidth) {
        Vec n=outward.normalize(), f=facing.normalize();
        double alignment=f.dot(n);
        if(alignment<.94||velocity.dot(n)<=0)return 0;
        Vec move=velocity.add(f.multiply(.3274));
        Vec travel=positionFromLedgeCenter.add(move);
        Vec speed=move.multiply(.546);
        double feet=feetY+.42;
        double rise=(.42-.08)*.98;
        for(int tick=2;tick<=20;tick++){
            move=speed.add(n.multiply(tick<=7?.02548:.0196));
            feet+=rise;
            travel=travel.add(move);
            if(rise<=0&&feet<=floorY)break;
            speed=move.multiply(AIR_DRAG);
            rise=(rise-.08)*.98;
        }
        double lateral=Math.abs(n.x)<.5?travel.x:travel.z;
        return lateral<=playerHalfWidth+.05?Math.abs(travel.dot(n)):0;
    }

    public static boolean canReachFive(double advance,double interactionReach) {
        return finite(advance)&&finite(interactionReach)
                &&advance-interactionReach>=FIVE_FLAT_THRESHOLD;
    }

    public static int ticksToFloor(double feetY,double motionY,double floorY) {
        double y=feetY,v=motionY;
        for(int tick=1;tick<=20;tick++){
            y+=v;
            if(v<0&&y<=floorY)return tick;
            v=(v-.08)*.98;
        }
        return 21;
    }

    /** Select the source's early-air diagonal correction; returns -1, 0, or +1. */
    public static int sprintStrafe(Vec positionRelativeToBlock,Vec velocity,Vec outward,
            Vec facing,double target,int ticks,double playerHalfWidth,boolean sprinting) {
        if(!(target>=.465)||!sprinting||ticks<8||ticks>11)return 0;
        Vec along=outward.normalize(),across=new Vec(-along.z,0,along.x);
        Vec projected=positionRelativeToBlock.add(velocity.multiply((1-Math.pow(AIR_DRAG,ticks))/(1-AIR_DRAG)));
        double edge=projected.dot(along)-.5;
        double lane=projected.dot(across),travel=0;
        for(int remaining=1;remaining<=ticks;remaining++){
            travel=1+AIR_DRAG*travel;
            double input=remaining>6||remaining==1?.02548:.0196;
            edge+=input*travel;
        }
        if(edge<=target+.012)return 0;
        Vec straight=facing.normalize();
        int best=0;
        double bestCost=Math.abs(edge-target)+.12*Math.abs(lane);
        for(int side=-1;side<=1;side+=2){
            Vec diagonal=rotate45(straight,side);
            Vec delta=diagonal.subtract(straight).multiply(.02548*((1-Math.pow(AIR_DRAG,ticks))/(1-AIR_DRAG)));
            double nextLane=lane+delta.dot(across);
            if(Math.abs(nextLane)>Math.max(.19,Math.abs(lane)-.025))continue;
            double cost=Math.abs(edge+delta.dot(along)-target)+.12*Math.abs(nextLane);
            if(cost+.004<bestCost){bestCost=cost;best=side;}
        }
        return best;
    }

    private static Vec rotate45(Vec v,int side) {
        double c=Math.sqrt(.5),s=side*c;
        return new Vec(v.x*c-v.z*s,0,v.x*s+v.z*c);
    }
    private static boolean finite(double v){return !Double.isNaN(v)&&!Double.isInfinite(v);}
}

package dev.ayoub.replay.motion;

/**
 * Minecraft-independent camera/runway math ported from Speed Telly's OpeningLedge.
 * World collision queries are supplied by the runtime adapter through SurfaceProbe.
 */
public final class OpeningLedgePlanner {
    public static final class Vec3 {
        public final double x,y,z;
        public Vec3(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        public Vec3 add(Vec3 v){return new Vec3(x+v.x,y+v.y,z+v.z);}
        public Vec3 subtract(Vec3 v){return new Vec3(x-v.x,y-v.y,z-v.z);}
        public Vec3 multiply(double n){return new Vec3(x*n,y*n,z*n);}
        public double dot(Vec3 v){return x*v.x+y*v.y+z*v.z;}
        public double horizontalLength(){return Math.sqrt(x*x+z*z);}
    }
    public static final class Block {
        public final int x,y,z;
        public Block(int x,int y,int z){this.x=x;this.y=y;this.z=z;}
    }
    public static final class Surface {
        public final Block block;
        public final double height;
        public Surface(Block block,double height){this.block=block;this.height=height;}
    }
    public interface SurfaceProbe {
        /** Return the collision support under this point, constrained by the prior surface and maxStep. */
        Surface supportAt(Vec3 point,Surface previous,double maxStep);
    }
    public static final class Runway {
        public final Block ledge;
        public final int outwardX,outwardZ;
        public Runway(Block ledge,int outwardX,int outwardZ) {
            if(Math.abs(outwardX)+Math.abs(outwardZ)!=1)throw new IllegalArgumentException("Outward must be cardinal");
            this.ledge=ledge;this.outwardX=outwardX;this.outwardZ=outwardZ;
        }
    }

    private OpeningLedgePlanner(){}

    /** Exact OpeningLedge.approachYaw() drift correction. */
    public static float approachYaw(Vec3 player,float currentYaw,Vec3 velocity,
                                    double ledgeX,double ledgeZ,float laneYaw,
                                    int outwardX,int outwardZ) {
        Vec3 side=rotation(0,laneYaw+90);
        Vec3 center=new Vec3(ledgeX+.5,0,ledgeZ+.5);
        Vec3 pos=new Vec3(player.x,0,player.z);
        double offset=pos.subtract(center).dot(side);
        double initialStrafe=rotation(0,currentYaw).dot(side);
        double drift=offset+1.75*initialStrafe+4*velocity.dot(side);
        double inward=clamp(drift,-.18,.18)-drift;
        double runway=(center.subtract(pos).dot(unit(new Vec3(outwardX,0,outwardZ))))+.5;
        float correction=(float)Math.toDegrees(Math.atan2(inward,Math.max(2,runway)));
        return laneYaw+(float)clamp(correction,-5,5);
    }

    /**
     * Trace a prospective runway using the original 0.25-block sampling cadence.
     * The caller supplies Minecraft's actual collision-shape support query.
     */
    public static Runway upcoming(Vec3 player,Block footing,float approachYaw,SurfaceProbe probe) {
        if(player==null||footing==null||probe==null)return null;
        Vec3 direction=rotation(0,approachYaw);
        Vec3 origin=player;
        if(Math.abs(direction.x)<1e-5)
            origin=new Vec3(clamp(origin.x,footing.x+.001,footing.x+.999),origin.y,origin.z);
        else if(Math.abs(direction.z)<1e-5)
            origin=new Vec3(origin.x,origin.y,clamp(origin.z,footing.z+.001,footing.z+.999));
        Surface last=new Surface(footing,player.y);
        for(double distance=.25;distance<=10.0001;distance+=.25) {
            Surface next=probe.supportAt(origin.add(direction.multiply(distance)),last,1.001);
            if(next==null)return along(last.block, direction);
            last=next;
        }
        return null;
    }

    /** Select the first input used by OpeningLedge.setupAirInput(). */
    public static int setupAirInput(double distanceToEdge,double feetY,double motionY,
                                    double velocityAlong,double playerWidth,int ledgeY) {
        double y=feetY,vy=motionY;int ticks=0;
        do {
            if(Math.abs(vy)<.005)vy=0;
            y+=vy;vy=(vy-.08)*.98;ticks++;
        }while(y>ledgeY+.50001&&ticks<40);
        double target=distanceToEdge+playerWidth*.5-.025;
        int best=0;double bestError=Double.POSITIVE_INFINITY;
        for(int initial:new int[]{0,-1})for(int wait=0;wait<=ticks;wait++) {
            double v=velocityAlong,beforeLanding=0;
            for(int i=0;i<ticks-1;i++) {
                int input=i<wait?initial:1;
                v+=input*(input>0?.02548:.0196);
                beforeLanding+=v;v*=.91;
            }
            double error=Math.abs(beforeLanding-target);
            if(beforeLanding>target+.022)error+=2;
            if(error<bestError){bestError=error;best=wait==0?1:initial;}
        }
        return best;
    }

    /** Predict whether the opening approach has reached the jump boundary. */
    public static boolean shouldJumpByDistance(double distanceToEdge) {
        return distanceToEdge<1.0;
    }

    private static Runway along(Block start,Vec3 direction) {
        // OpeningLedge.along() follows the cardinal component of the approach.
        int dx=Math.abs(direction.x)>Math.abs(direction.z)?(direction.x>0?1:-1):0;
        int dz=dx==0?(direction.z>0?1:-1):0;
        return new Runway(start,dx,dz);
    }
    private static Vec3 rotation(float pitch,float yaw) {
        double p=Math.toRadians(pitch),y=Math.toRadians(yaw);
        return new Vec3(-Math.sin(y)*Math.cos(p),-Math.sin(p),Math.cos(y)*Math.cos(p));
    }
    private static Vec3 unit(Vec3 v) {
        double n=Math.sqrt(v.x*v.x+v.y*v.y+v.z*v.z);
        return n==0?new Vec3(0,0,0):v.multiply(1/n);
    }
    private static double clamp(double v,double min,double max){return Math.max(min,Math.min(max,v));}
}

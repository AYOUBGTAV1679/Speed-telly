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
        /** Is the neighboring block cell replaceable from this outward face? */
        default boolean faceOpen(Block block,int outwardX,int outwardZ) { return true; }
    }
    public static final class LocalBox {
        public final double minX,minY,minZ,maxX,maxY,maxZ;
        public LocalBox(double minX,double minY,double minZ,double maxX,double maxY,double maxZ) {
            this.minX=minX;this.minY=minY;this.minZ=minZ;
            this.maxX=maxX;this.maxY=maxY;this.maxZ=maxZ;
        }
    }
    public static final class Hit {
        public final BridgeAimPlanner.Face face;
        public final Vec3 point;
        public Hit(BridgeAimPlanner.Face face,Vec3 point){this.face=face;this.point=point;}
    }
    public static final class Angles {
        public final float yaw,pitch;
        public Angles(float yaw,float pitch){this.yaw=yaw;this.pitch=pitch;}
    }
    public interface Raycaster {
        Hit raycast(Vec3 start,Vec3 end);
    }
    public interface PlacementValidator {
        boolean canPlace(Hit hit,boolean live);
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
            if(next==null)return along(last.block, origin, direction, probe);
            last=next;
        }
        return null;
    }

    /**
     * Source-equivalent OpeningLedge.find(): scan real local collision boxes,
     * test candidate points on each exposed surface, and accept only a ray that
     * hits the exact point on the requested ledge face.
     */
    public static Angles findAngles(Block ledge,int outwardX,int outwardZ,
                                    LocalBox[] shape,Vec3 eye,float backYaw,
                                    double reach,double preferredHeight,boolean live,
                                    Raycaster raycaster,PlacementValidator validator) {
        if(ledge==null||shape==null||shape.length==0||eye==null||raycaster==null||validator==null)return null;
        if(Math.abs(outwardX)+Math.abs(outwardZ)!=1||reach<=0||!finite(reach))return null;
        final boolean xNormal=outwardX!=0;
        Vec3 outward=new Vec3(outwardX,0,outwardZ);
        Vec3 back=rotation(0,backYaw);
        double[] widths={.5,.25,.75,.125,.875,.02,.98};
        double[] heights={.5,.25,.75,.05,.95,.01,.99};
        BridgeAimPlanner.Face required=new BridgeAimPlanner.Face(ledge.x,ledge.y,ledge.z,outwardX,0,outwardZ);
        Angles best=null;double bestScore=Double.POSITIVE_INFINITY;
        for(LocalBox box:shape) {
            double plane=outwardX>0?box.maxX:outwardX<0?box.minX:outwardZ>0?box.maxZ:box.minZ;
            double run=xNormal?(ledge.x+plane-eye.x)/back.x:(ledge.z+plane-eye.z)/back.z;
            if(!(run>0)||!finite(run))continue;
            double lo=xNormal?box.minZ:box.minX,hi=xNormal?box.maxZ:box.maxX;
            double aligned=xNormal?eye.z+back.z*run-ledge.z:eye.x+back.x*run-ledge.x;
            for(int wi=-1;wi<widths.length;wi++) {
                double width=wi<0?clamp(aligned,lo+.001,hi-.001):lo+(hi-lo)*widths[wi];
                for(int hiIndex=-1;hiIndex<heights.length;hiIndex++) {
                    double fraction=hiIndex<0?preferredHeight:heights[hiIndex];
                    double height=box.minY+(box.maxY-box.minY)*fraction;
                    Vec3 target=new Vec3(ledge.x+(xNormal?plane:width),ledge.y+height,
                            ledge.z+(xNormal?width:plane));
                    Vec3 delta=target.subtract(eye);double distanceSquared=delta.dot(delta);
                    if(distanceSquared>reach*reach||distanceSquared<=1e-12)continue;
                    float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
                    double score=Math.abs(wrap(yaw-backYaw))+Math.abs(fraction-preferredHeight)*.01;
                    if(score>=bestScore)continue;
                    Hit hit=raycaster.raycast(eye,eye.add(delta.multiply(reach/Math.sqrt(distanceSquared))));
                    if(hit==null||hit.face==null||!required.same(hit.face)||hit.point==null)continue;
                    if(hit.point.subtract(target).dot(hit.point.subtract(target))>1.0e-6)continue;
                    if(!validator.canPlace(hit,live))continue;
                    bestScore=score;
                    best=new Angles(yaw,(float)Math.toDegrees(Math.atan2(-delta.y,delta.horizontalLength())));
                }
            }
        }
        return best;
    }

    private static double wrap(double degrees) {
        double value=degrees%360.0;
        if(value>=180)value-=360;
        if(value< -180)value+=360;
        return value;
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

    private static Runway along(Block start,Vec3 player,Vec3 direction,SurfaceProbe probe) {
        // Match OpeningLedge.along(): choose the first block edge crossed by
        // the approach ray, not merely the dominant direction component.
        double tx=Math.abs(direction.x)<1e-6?Double.POSITIVE_INFINITY
                :(start.x+(direction.x>0?1:0)-player.x)/direction.x;
        double tz=Math.abs(direction.z)<1e-6?Double.POSITIVE_INFINITY
                :(start.z+(direction.z>0?1:0)-player.z)/direction.z;
        int sx=direction.x>0?1:-1, sz=direction.z>0?1:-1;
        int dx=tx<tz?sx:0, dz=tx<tz?0:sz;
        int otherX=tx<tz?0:sx, otherZ=tx<tz?sz:0;
        double otherDot=direction.x*otherX+direction.z*otherZ;
        if(!probe.faceOpen(start,dx,dz)&&otherDot>.7&&probe.faceOpen(start,otherX,otherZ)) {
            dx=otherX;dz=otherZ;
        }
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
    private static boolean finite(double v){return !Double.isNaN(v)&&!Double.isInfinite(v);}
    private static double clamp(double v,double min,double max){return Math.max(min,Math.min(max,v));}
}

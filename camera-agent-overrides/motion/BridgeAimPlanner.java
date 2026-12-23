package dev.ayoub.replay.motion;

import java.util.Set;

/** Standalone port of Speed Telly 1.7.13 BridgeAim face layout and pitch solver. */
public final class BridgeAimPlanner {
    public static final double CLASSIC_FRONT_EDGE = 3.5;
    private static final double[] SIDE_HEIGHTS = {0.55, 0.85, 0.25, 0.96};
    private static final double[] TOP_DEPTHS = {0.5, 0.15, 0.85, 0.03, 0.97};

    public interface Raycaster { Face raycast(Vec3 start, Vec3 end); }
    public enum Pattern { DIRECT, FLAT, FLAT_SPEED, SPEED, RECOVERY }

    public static final class Vec3 {
        public final double x,y,z;
        public Vec3(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        public Vec3 add(Vec3 v){return new Vec3(x+v.x,y+v.y,z+v.z);}
        public Vec3 subtract(Vec3 v){return new Vec3(x-v.x,y-v.y,z-v.z);}
        public Vec3 multiply(double n){return new Vec3(x*n,y*n,z*n);}
        public double dot(Vec3 v){return x*v.x+y*v.y+z*v.z;}
        public double horizontalLength(){return Math.sqrt(x*x+z*z);}
        public double lengthSquared(){return x*x+y*y+z*z;}
        public Vec3 normalize(){double l=Math.sqrt(lengthSquared());return l==0?new Vec3(0,0,0):multiply(1.0/l);}
    }
    public static final class Face {
        public final int x,y,z,sx,sy,sz;
        public Face(int x,int y,int z,int sx,int sy,int sz){
            this.x=x;this.y=y;this.z=z;this.sx=sx;this.sy=sy;this.sz=sz;
        }
        public int destinationX(){return x+sx;}
        public int destinationY(){return y+sy;}
        public int destinationZ(){return z+sz;}
        public boolean same(Face f){return f!=null&&x==f.x&&y==f.y&&z==f.z&&sx==f.sx&&sy==f.sy&&sz==f.sz;}
        public String key(){return x+":"+y+":"+z+":"+sx+":"+sy+":"+sz;}
    }

    private BridgeAimPlanner(){}

    /** Same target-face layouts as BridgeAim.flatFace/speedFace/flatSpeedFace/recoveryFace. */
    public static Face faceFor(Face ledge, Pattern pattern, int index, int recoveryRise) {
        if (ledge == null || !horizontal(ledge.sx,ledge.sz) || index < 0) return null;
        int x=ledge.x,y=ledge.y,z=ledge.z,sx=ledge.sx,sz=ledge.sz;
        if (pattern == Pattern.DIRECT) return index==0?ledge:null;
        if (pattern == Pattern.FLAT) return index<=64?new Face(x+sx*index,y,z+sz*index,sx,0,sz):null;
        if (pattern == Pattern.FLAT_SPEED) {
            switch(index) {
                case 0:return new Face(x,y,z,sx,0,sz);
                case 1:return new Face(x+sx,y,z+sz,0,1,0);
                case 2:return new Face(x+sx,y,z+sz,sx,0,sz);
                case 3:return new Face(x+sx*2,y,z+sz*2,0,1,0);
                case 4:return new Face(x+sx*2,y+1,z+sz*2,sx,0,sz);
                default:return null;
            }
        }
        if (pattern == Pattern.SPEED) {
            switch(index) {
                case 0:return new Face(x,y,z,sx,0,sz);
                case 1:return new Face(x+sx,y,z+sz,0,1,0);
                case 2:return new Face(x+sx,y+1,z+sz,sx,0,sz);
                case 3:return new Face(x+sx*2,y+1,z+sz*2,sx,0,sz);
                case 4:return new Face(x+sx*2,y+1,z+sz*2,0,1,0);
                default:return null;
            }
        }
        if (pattern == Pattern.RECOVERY) {
            int rise=Math.max(1,recoveryRise);
            if(index<rise) return new Face(x+sx*index,y,z+sz*index,sx,0,sz);
            if(index==rise) return new Face(x+sx*rise,y,z+sz*rise,0,1,0);
            return new Face(x+sx*(index-1),y+1,z+sz*(index-1),sx,0,sz);
        }
        return null;
    }

    public static boolean needsCenterBlock(Face ledge, Set<String> placedKeys) {
        if (ledge==null || placedKeys==null || placedKeys.size()!=4) return false;
        for(int i=0;i<4;i++){
            Face f=faceFor(ledge,Pattern.SPEED,i,1);
            if(f==null || !placedKeys.contains((f.destinationX())+":"+(f.destinationY())+":"+(f.destinationZ()))) return false;
        }
        return true;
    }

    /** Port of BridgeAim.wouldLeaveFooting() using a player-state snapshot. */
    public static boolean wouldLeaveFooting(Vec3 position,Vec3 velocity,double width,int ledgeY,
                                            int ticksToFloor,Vec3 outward) {
        if(position==null||velocity==null||outward==null||ticksToFloor<2||ticksToFloor>3)return false;
        Vec3 center=new Vec3(0.5,ledgeY+0.5,0.5);
        double edge=position.subtract(center).dot(outward)-CLASSIC_FRONT_EDGE;
        double speed=velocity.dot(outward);
        for(int t=1;t<ticksToFloor;t++){
            speed+=.0196;
            edge+=speed;
            speed*=.91;
        }
        return edge>width*.5-.007;
    }

    /** Port of SprintBridge.predictedAirEye() for a planned heading and tick horizon. */
    public static Vec3 predictedAirEye(Vec3 eye,Vec3 velocity,Vec3 acceleration,int ticks,
                                       boolean ordinarySpeed,boolean[] coastAtTick) {
        if(eye==null||velocity==null||acceleration==null)return eye;
        Vec3 pos=eye,vel=velocity;
        for(int i=0;i<Math.max(0,ticks);i++){
            boolean coast=ordinarySpeed&&coastAtTick!=null&&i<coastAtTick.length&&coastAtTick[i];
            Vec3 movement=coast?vel:vel.add(acceleration);
            pos=pos.add(movement);
            vel=new Vec3(movement.x*.91,(movement.y-.08)*.98,movement.z*.91);
        }
        return pos;
    }

    /** Matches BridgeAim.pitch(), keeping the bridge's horizontal outward vector separate from face normal. */
    public static float pitch(Vec3 eye,Face target,Vec3 outward,Vec3 heading,double preferred,
                              float currentPitch,double reach,Raycaster raycaster){
        if(eye==null||target==null||outward==null||heading==null||raycaster==null||!(reach>0))return Float.NaN;
        boolean top=target.sy==1;
        if(Math.abs(outward.x)+Math.abs(outward.z)<1e-9)return Float.NaN;
        Vec3 outer=new Vec3(target.x+.5,target.y+.5,target.z+.5).add(outward.multiply(.5));
        double[] fractions=top?TOP_DEPTHS:SIDE_HEIGHTS;
        float closest=Float.NaN;
        for(int index=-1;index<fractions.length;index++){
            double fraction=index<0?preferred:fractions[index];
            Vec3 point=top?outer.subtract(outward.multiply(fraction)):outer;
            double denom=Math.abs(outward.x)>0.5?heading.x:heading.z;
            double delta=Math.abs(outward.x)>0.5?point.x-eye.x:point.z-eye.z;
            if(Math.abs(denom)<1e-9)continue;
            double run=delta/denom;
            if(!(run>0&&run<reach))continue;
            double rise=target.y+(top?1:fraction)-eye.y;
            Vec3 ray=heading.multiply(run).add(new Vec3(0,rise,0));
            if(ray.lengthSquared()>reach*reach)continue;
            Face hit=raycaster.raycast(eye,eye.add(ray.normalize().multiply(reach)));
            if(target.same(hit)){
                float angle=(float)Math.toDegrees(Math.atan2(-rise,run));
                if(!finite(currentPitch))return angle;
                if(!finite(closest)||Math.abs(angle-currentPitch)<Math.abs(closest-currentPitch))closest=angle;
            }
        }
        return closest;
    }

    /** Compatibility overload for side-only callers. */
    public static float pitch(Vec3 eye,Face target,Vec3 heading,double preferred,float currentPitch,
                              double reach,Raycaster raycaster){
        return pitch(eye,target,new Vec3(target.sx,0,target.sz),heading,preferred,currentPitch,reach,raycaster);
    }
    private static boolean horizontal(int x,int z){return Math.abs(x)+Math.abs(z)==1;}
    private static boolean finite(float n){return !Float.isNaN(n)&&!Float.isInfinite(n);}
}
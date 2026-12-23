package dev.ayoub.replay.motion;

/** Reflection-friendly port of Speed Telly's BridgeAim target-face geometry. */
public final class BridgeAimPlanner {
    private static final double[] SIDE_HEIGHTS = {0.55, 0.85, 0.25, 0.96};
    private static final double[] TOP_DEPTHS = {0.5, 0.15, 0.85, 0.03, 0.97};
    public interface Raycaster { Face raycast(Vec3 start, Vec3 end); }
    public static final class Vec3 {
        public final double x,y,z;
        public Vec3(double x,double y,double z){this.x=x;this.y=y;this.z=z;}
        public Vec3 add(Vec3 v){return new Vec3(x+v.x,y+v.y,z+v.z);}
        public Vec3 subtract(Vec3 v){return new Vec3(x-v.x,y-v.y,z-v.z);}
        public Vec3 multiply(double n){return new Vec3(x*n,y*n,z*n);}
        public double lengthSquared(){return x*x+y*y+z*z;}
        public Vec3 normalize(){double l=Math.sqrt(lengthSquared());return l==0?new Vec3(0,0,0):multiply(1.0/l);}
    }
    public static final class Face {
        public final int x,y,z,sx,sy,sz;
        public Face(int x,int y,int z,int sx,int sy,int sz){this.x=x;this.y=y;this.z=z;this.sx=sx;this.sy=sy;this.sz=sz;}
        public boolean same(Face f){return f!=null&&x==f.x&&y==f.y&&z==f.z&&sx==f.sx&&sy==f.sy&&sz==f.sz;}
    }
    private BridgeAimPlanner(){}
    /** Mirrors BridgeAim.pitch(): try preferred then the mod's face sample fractions. */
    public static float pitch(Vec3 eye,Face target,Vec3 heading,double preferred,float currentPitch,double reach,Raycaster raycaster){
        if(eye==null||target==null||heading==null||raycaster==null||!(reach>0))return Float.NaN;
        float closest=Float.NaN;
        Vec3 outward=new Vec3(target.sx,target.sy,target.sz);
        Vec3 outer=new Vec3(target.x+.5,target.y+.5,target.z+.5).add(outward.multiply(.5));
        boolean top=target.sy==1;
        double[] fractions=top?TOP_DEPTHS:SIDE_HEIGHTS;
        for(int index=-1;index<fractions.length;index++){
            double fraction=index<0?preferred:fractions[index];
            Vec3 point=top?outer.subtract(outward.multiply(fraction)):outer;
            double denom=target.sx!=0?heading.x:heading.z;
            double delta=target.sx!=0?point.x-eye.x:point.z-eye.z;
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
    private static boolean finite(float n){return !Float.isNaN(n)&&!Float.isInfinite(n);}
}
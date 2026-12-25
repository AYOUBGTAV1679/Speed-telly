package dev.sprintbridge.client;

import java.util.List;
import net.minecraft.util.*;

final class Box extends AxisAlignedBB {
    Box(double x,double y,double z,double x2,double y2,double z2) { super(x,y,z,x2,y2,z2); }
    Box(BlockPos p) { this(p.getX(),p.getY(),p.getZ(),p.getX()+1,p.getY()+1,p.getZ()+1); }
    Box(AxisAlignedBB b) { this(b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ); }
    public Box offset(double x,double y,double z) { return new Box(super.offset(x,y,z)); }
    Box offset(Vec3d v) { return offset(v.x,v.y,v.z); }
    public Box expand(double x,double y,double z) { return new Box(super.expand(x,y,z)); }
    Vec3d center() { return new Vec3d((minX+maxX)/2,(minY+maxY)/2,(minZ+maxZ)/2); }
    boolean intersects(Box b) { return intersectsWith(b); }
    double getMin(EnumFacing.Axis a) { return a==EnumFacing.Axis.X ? minX : a==EnumFacing.Axis.Y ? minY : minZ; }
    double getMax(EnumFacing.Axis a) { return a==EnumFacing.Axis.X ? maxX : a==EnumFacing.Axis.Y ? maxY : maxZ; }
    static MovingObjectPosition raycast(List<Box> boxes,Vec3d eye,Vec3d end,BlockPos p) {
        MovingObjectPosition best=null;
        for(Box box:boxes) {
            MovingObjectPosition hit=box.offset(p.getX(),p.getY(),p.getZ()).calculateIntercept(eye.nativeVec(),end.nativeVec());
            if(hit!=null && (best==null || eye.nativeVec().squareDistanceTo(hit.hitVec)<eye.nativeVec().squareDistanceTo(best.hitVec)))
                best=new MovingObjectPosition(hit.hitVec,hit.sideHit,p);
        }
        return best;
    }
}

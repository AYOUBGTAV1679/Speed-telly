package dev.sprintbridge.client;

import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.Vec3;

final class Vec3d {
    final double x,y,z;
    static final Vec3d ZERO = new Vec3d(0,0,0);
    Vec3d(double x,double y,double z) { this.x=x; this.y=y; this.z=z; }
    static Vec3d ofCenter(BlockPos p) { return new Vec3d(p.getX()+.5,p.getY()+.5,p.getZ()+.5); }
    Vec3 nativeVec() { return new Vec3(x,y,z); }
    Vec3d add(double dx,double dy,double dz) { return new Vec3d(x+dx,y+dy,z+dz); }
    Vec3d add(Vec3d v) { return add(v.x,v.y,v.z); }
    Vec3d subtract(Vec3d v) { return add(-v.x,-v.y,-v.z); }
    Vec3d multiply(double a,double b,double c) { return new Vec3d(x*a,y*b,z*c); }
    Vec3d multiply(double s) { return multiply(s,s,s); }
    Vec3d negate() { return multiply(-1); }
    double dotProduct(Vec3d v) { return x*v.x+y*v.y+z*v.z; }
    double lengthSquared() { return dotProduct(this); }
    double horizontalLength() { return Math.sqrt(x*x+z*z); }
    Vec3d normalize() { double n=Math.sqrt(lengthSquared()); return n<1e-4 ? ZERO : multiply(1/n); }
    double squaredDistanceTo(Vec3d v) { return subtract(v).lengthSquared(); }
    double getComponentAlongAxis(EnumFacing.Axis a) { return a==EnumFacing.Axis.X ? x : a==EnumFacing.Axis.Y ? y : z; }
}

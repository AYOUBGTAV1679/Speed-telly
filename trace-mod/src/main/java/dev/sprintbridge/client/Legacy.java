package dev.sprintbridge.client;

import java.nio.file.*;
import java.nio.charset.*;
import java.io.IOException;
import java.util.*;
import java.lang.reflect.Method;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.potion.Potion;
import net.minecraft.item.*;
import net.minecraft.util.*;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

final class Legacy {
    private static final Method USE = ReflectionHelper.findMethod(Minecraft.class,null,new String[]{"rightClickMouse","func_147121_ag"});
    static void use(Minecraft mc) {
        try { USE.invoke(mc); } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Minecraft Use input failed",ex); }
    }
    static KeyBinding bind(String id,int code) {
        KeyBinding key=new KeyBinding("key.sprintbridge."+id,code,"key.categories.movement");
        ClientRegistry.registerKeyBinding(key);
        return key;
    }
    static float lerp(float delta, float start, float end) { return start + delta * (end - start); }
    static float wrap(float v) { return MathHelper.wrapAngleTo180_float(v); }
    static double wrap(double v) { return MathHelper.wrapAngleTo180_double(v); }
    static float clamp(float v,float lo,float hi) { return Math.min(hi,Math.max(lo,v)); }
    static double clamp(double v,double lo,double hi) { return Math.min(hi,Math.max(lo,v)); }
    static int clamp(int v,int lo,int hi) { return Math.min(hi,Math.max(lo,v)); }
    static long clamp(long v,long lo,long hi) { return Math.min(hi,Math.max(lo,v)); }
    static String readString(Path p) throws IOException { return new String(Files.readAllBytes(p),StandardCharsets.UTF_8); }
    static void writeString(Path p,String s) throws IOException { writeString(p,s,StandardCharsets.UTF_8); }
    static void writeString(Path p,String s,Charset cs) throws IOException { Files.createDirectories(p.getParent()); Files.write(p,s.getBytes(cs)); }
    static Vec3d unit(EnumFacing f) { return new Vec3d(f.getFrontOffsetX(),f.getFrontOffsetY(),f.getFrontOffsetZ()); }
    static Vec3d rotation(float pitch,float yaw) {
        float c=MathHelper.cos(-yaw*.017453292F-(float)Math.PI), s=MathHelper.sin(-yaw*.017453292F-(float)Math.PI);
        float h=-MathHelper.cos(-pitch*.017453292F);
        return new Vec3d(s*h,MathHelper.sin(-pitch*.017453292F),c*h);
    }
    static Vec3d vec(Vec3 v) { return new Vec3d(v.xCoord,v.yCoord,v.zCoord); }
    static Vec3d getEntityPos(EntityPlayerSP p) { return new Vec3d(p.posX,p.posY,p.posZ); }
    static Vec3d getVelocity(EntityPlayerSP p) { return new Vec3d(p.motionX,p.motionY,p.motionZ); }
    static Vec3d getEyePos(EntityPlayerSP p) { return getEntityPos(p).add(0,p.getEyeHeight(),0); }
    static double getEyeY(EntityPlayerSP p) { return p.posY+p.getEyeHeight(); }
    static Box getBoundingBox(EntityPlayerSP p) { return new Box(p.getEntityBoundingBox()); }
    static double getBlockInteractionRange(EntityPlayerSP p) { return Minecraft.getMinecraft().playerController.getBlockReachDistance(); }
    static int getBlockX(EntityPlayerSP p) { return MathHelper.floor_double(p.posX); }
    static int getBlockZ(EntityPlayerSP p) { return MathHelper.floor_double(p.posZ); }
    static BlockPos stepping(EntityPlayerSP p) { return new BlockPos(p.posX,p.posY-.001,p.posZ); }
    static Optional<BlockPos> support(EntityPlayerSP p) {
        if(!p.onGround) return Optional.empty();
        Box feet=getBoundingBox(p);
        Optional<BlockPos> current = supportAt(p, feet);
        if (current.isPresent()) return current;
        // 1.8 resolves the downward collision before applying horizontal travel.
        // On an overhanging landing the supporting block is beneath the previous footprint.
        return supportAt(p, feet.offset(p.prevPosX-p.posX, 0, p.prevPosZ-p.posZ));
    }
    private static Optional<BlockPos> supportAt(EntityPlayerSP p, Box feet) {
        BlockPos best=null;
        double nearest=Double.POSITIVE_INFINITY;
        for(BlockPos pos:BlockPos.getAllInBox(new BlockPos(feet.minX,feet.minY-.001,feet.minZ),new BlockPos(feet.maxX,feet.minY-.001,feet.maxZ))) {
            for(Box box:shape((WorldClient)p.worldObj,pos)) {
                if(Math.abs(pos.getY()+box.maxY-feet.minY)>.001 || !feet.offset(0,-.001,0).intersects(box.offset(pos.getX(),pos.getY(),pos.getZ()))) continue;
                double dist=Vec3d.ofCenter(pos).squaredDistanceTo(getEntityPos(p));
                if(dist<nearest) { best=pos; nearest=dist; }
            }
        }
        return Optional.ofNullable(best);
    }
    static List<Box> shape(WorldClient w,BlockPos p) {
        IBlockState state=w.getBlockState(p);
        List<AxisAlignedBB> boxes=new ArrayList<>();
        state.getBlock().addCollisionBoxesToList(w,p,state,new Box(p).expand(.01,.01,.01),boxes,null);
        List<Box> local=new ArrayList<>();
        for(AxisAlignedBB b:boxes) local.add(new Box(b).offset(-p.getX(),-p.getY(),-p.getZ()));
        return local;
    }
    static Vec3d adjustMovementForCollisions(EntityPlayerSP player,Vec3d v,Box box,WorldClient w,List<?> ignored) {
        List<AxisAlignedBB> boxes=w.getCollidingBoundingBoxes(player,box.addCoord(v.x,v.y,v.z));
        double x=v.x,y=v.y,z=v.z;
        for(AxisAlignedBB b:boxes) y=b.calculateYOffset(box,y);
        box=box.offset(0,y,0);
        for(AxisAlignedBB b:boxes) x=b.calculateXOffset(box,x);
        box=box.offset(x,0,0);
        for(AxisAlignedBB b:boxes) z=b.calculateZOffset(box,z);
        return new Vec3d(x,y,z);
    }
    static MovingObjectPosition raycast(WorldClient w,Vec3d eye,Vec3d end) {
        MovingObjectPosition hit=w.rayTraceBlocks(eye.nativeVec(),end.nativeVec(),false,false,false);
        return hit!=null ? hit : new MovingObjectPosition(MovingObjectPosition.MovingObjectType.MISS,end.nativeVec(),null,new BlockPos(end.x,end.y,end.z));
    }
    static int axis(BlockPos p,EnumFacing.Axis a) { return a==EnumFacing.Axis.X?p.getX():a==EnumFacing.Axis.Z?p.getZ():p.getY(); }
    static int count(ItemStack s) { return s==null?0:s.stackSize; }
    static Item item(ItemStack s) { return s==null?null:s.getItem(); }
    static boolean replaceable(net.minecraft.world.World w,BlockPos p) { return w.getBlockState(p).getBlock().isReplaceable(w,p); }
    static BlockPos destination(EntityPlayerSP p,MovingObjectPosition hit) {
        return replaceable(p.worldObj,hit.getBlockPos())?hit.getBlockPos():hit.getBlockPos().offset(hit.sideHit);
    }
    static boolean canPlace(EntityPlayerSP p,MovingObjectPosition hit) {
        ItemStack stack=p.getHeldItem();
        if(!(item(stack) instanceof ItemBlock)) return false;
        return ((ItemBlock)item(stack)).canPlaceBlockOnSide(p.worldObj,hit.getBlockPos(),hit.sideHit,p,stack);
    }
    static double jumpBoost(EntityPlayerSP p) { return p.isPotionActive(Potion.jump)?(p.getActivePotionEffect(Potion.jump).getAmplifier()+1)*.1:0; }
}

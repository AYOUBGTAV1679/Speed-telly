package dev.sprintbridge.client;

import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.block.BlockBasePressurePlate;

/** Read only the live player's world and use the same input path as a Classic. */
final class FinishView implements ClutchFinish.View {
    private final Minecraft mc;
    FinishView(Minecraft client) { mc=client; }

    public boolean solid(int x,int y,int z) {
        BlockPos p=new BlockPos(x,y,z);
        return !mc.theWorld.isAirBlock(p) && mc.theWorld.getBlockState(p).getBlock().isFullCube();
    }
    public ClutchFinish.Face anchorFace(int x,int y,int z) {
        BlockPos pos=new BlockPos(x,y,z);
        if (mc.theWorld.isAirBlock(pos)) return ClutchFinish.Face.NONE;
        net.minecraft.block.state.IBlockState state=mc.theWorld.getBlockState(pos);
        if (state.getBlock().isFullCube()) return ClutchFinish.Face.FULL;
        if (state.getBlock() instanceof net.minecraft.block.BlockSlab)
            return state.getValue(net.minecraft.block.BlockSlab.HALF)==net.minecraft.block.BlockSlab.EnumBlockHalf.TOP
                    ? ClutchFinish.Face.TOP : ClutchFinish.Face.BOTTOM;
        if (state.getBlock() instanceof net.minecraft.block.BlockStairs)
            return state.getValue(net.minecraft.block.BlockStairs.HALF)==net.minecraft.block.BlockStairs.EnumHalf.TOP
                    ? ClutchFinish.Face.TOP : ClutchFinish.Face.BOTTOM;
        // Non-cubes such as farmland can still expose a full-width band.
        // Ignore narrow posts and thin edges that the planned ray could miss.
        for (Box box : Legacy.shape(mc.theWorld,pos)) {
            if (box.minX>0 || box.minZ>0 || box.maxX<1 || box.maxZ<1) continue;
            if (box.minY<=0 && box.maxY>=.5) return ClutchFinish.Face.BOTTOM;
            if (box.minY<=.5 && box.maxY>=1) return ClutchFinish.Face.TOP;
        }
        return ClutchFinish.Face.NONE;
    }
    public boolean clear(int x,int y,int z) {
        BlockPos p=new BlockPos(x,y,z);
        return mc.theWorld.isAirBlock(p) || mc.theWorld.getBlockState(p).getBlock() instanceof BlockBasePressurePlate;
    }
    public boolean canBuild() {
        return !mc.thePlayer.isUsingItem() && BlockStackCycle.eligible(mc.thePlayer.getHeldItem())
                && mc.gameSettings.keyBindUseItem.getKeyCode()!=0;
    }
    public int available() { return mc.thePlayer.capabilities.isCreativeMode ? 64 : mc.thePlayer.getHeldItem().stackSize; }
    public boolean use(int x,int y,int z,int dx,int dz) {
        if (mc.gameSettings.keyBindUseItem.isKeyDown() || !mc.theWorld.isAirBlock(new BlockPos(x+dx,y,z+dz))) return false;
        mc.entityRenderer.getMouseOver(1);
        MovingObjectPosition hit=mc.objectMouseOver;
        return hit!=null && hit.typeOfHit==MovingObjectPosition.MovingObjectType.BLOCK
                && new BlockPos(x,y,z).equals(hit.getBlockPos())
                && hit.sideHit.getFrontOffsetX()==dx && hit.sideHit.getFrontOffsetZ()==dz && UseClick.press(mc);
    }
    public void look(float yaw,float pitch) {
        mc.thePlayer.setAngles((yaw-mc.thePlayer.rotationYaw)/.15f,(mc.thePlayer.rotationPitch-pitch)/.15f);
        mc.thePlayer.prevRotationYawHead+=mc.thePlayer.rotationYaw-mc.thePlayer.rotationYawHead;
        mc.thePlayer.rotationYawHead=mc.thePlayer.rotationYaw;
    }
}

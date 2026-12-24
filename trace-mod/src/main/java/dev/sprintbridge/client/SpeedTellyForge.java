package dev.sprintbridge.client;

import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.common.MinecraftForge;
import org.lwjgl.input.Keyboard;

@Mod(modid="sprintbridge", name="Speed Telly", version="1.7.13", clientSideOnly=true, acceptableRemoteVersions="*")
public final class SpeedTellyForge {
    @SubscribeEvent public void creditsKey(net.minecraftforge.fml.common.gameevent.InputEvent.KeyInputEvent event) {
        Minecraft mc=Minecraft.getMinecraft();
        if(Keyboard.getEventKey()==Keyboard.KEY_UP && Keyboard.getEventKeyState() && !Keyboard.isRepeatEvent()
                && mc.currentScreen==null && mc.thePlayer!=null) mc.displayGuiScreen(SpeedTellyScreen.notice());
    }
    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        SprintBridge.init();
        MinecraftForge.EVENT_BUS.register(new ServerJoinGuard());
        MinecraftForge.EVENT_BUS.register(this);
    }
    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        Minecraft mc=Minecraft.getMinecraft();
        if(event.phase==TickEvent.Phase.START) {
            SprintBridge.tickLook();
            SprintBridge.queueUse(mc);
            MovementKeys.update(mc);
        } else {
            SprintBridge.finishUse(mc);
            SprintBridge.nextInputs(mc);
            MovementKeys.update(mc);
            TraceLog.tick(mc);
        }
    }
    @SubscribeEvent public void beforeMovement(TickEvent.PlayerTickEvent event) {
        Minecraft mc=Minecraft.getMinecraft();
        if(event.phase==TickEvent.Phase.START && event.player==mc.thePlayer) {
            SprintBridge.finishUse(mc);
        }
    }
    @SubscribeEvent public void controls(net.minecraftforge.client.event.GuiScreenEvent.InitGuiEvent.Post event) {
        if (event.gui instanceof net.minecraft.client.gui.GuiControls)
            event.buttonList.add(new MenuButton());
    }
    private static final class MenuButton extends net.minecraft.client.gui.GuiButton {
        MenuButton() { super(1628, 3, 3, 20, 16, "ST"); }
    }
    @SubscribeEvent public void open(net.minecraftforge.client.event.GuiScreenEvent.ActionPerformedEvent.Pre event) {
        if (event.button instanceof MenuButton) {
            event.setCanceled(true);
            Minecraft.getMinecraft().displayGuiScreen(new SpeedTellyScreen(event.gui));
        }
    }
    private static final class ControlledMouse extends net.minecraft.util.MouseHelper {
        private final net.minecraft.util.MouseHelper original;
        ControlledMouse(net.minecraft.util.MouseHelper original) { this.original=original; }
        @Override public void mouseXYChange() {
            original.mouseXYChange();
            if (SprintBridge.controlsLook()) {
                // The automated Speed Telly stroke owns the camera for this frame.
                SprintBridge.resetMousePath();
                deltaX=0;
                deltaY=0;
            } else {
                // Keep vanilla's sensitivity and camera pipeline, but curve manual
                // input through the same TurnPath engine as the automated strokes.
                int[] routed=SprintBridge.routeMouse(original.deltaX,original.deltaY);
                deltaX=routed[0];
                deltaY=routed[1];
            }
        }
        @Override public void grabMouseCursor() { original.grabMouseCursor(); deltaX=original.deltaX; deltaY=original.deltaY; }
        @Override public void ungrabMouseCursor() { original.ungrabMouseCursor(); }
    }
    @SubscribeEvent public void frame(TickEvent.RenderTickEvent event) {
        if(event.phase!=TickEvent.Phase.START) return;
        Minecraft mc=Minecraft.getMinecraft();
        SprintBridge.frameLook(mc,event.renderTickTime);
        TraceLog.frame(mc,event.renderTickTime);
        MovementKeys.update(mc);
        if (SprintBridge.controlsLook()) SprintBridge.resetMousePath();
        // Keep the adapter installed in normal play as well as during an
        // automated stroke, so manual mouse input uses the shared TurnPath.
        // It wraps whichever helper is active, including OptiFine replacements.
        if (mc.mouseHelper != null && !(mc.mouseHelper instanceof ControlledMouse))
            mc.mouseHelper = new ControlledMouse(mc.mouseHelper);
    }
}

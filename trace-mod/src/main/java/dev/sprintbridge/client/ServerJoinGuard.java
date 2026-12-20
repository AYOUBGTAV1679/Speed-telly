package dev.sprintbridge.client;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

public final class ServerJoinGuard {
    private static final boolean READY = ServerPolicy.verified(GuiConnecting.class);
    private static final Map<Object, GuiScreen> REJECTIONS = new WeakHashMap<>();
    private static String lastAddress;
    private static boolean restricted;
    private static Object warned;

    // The hook uses Object parameters so the signature is stable under reobfuscation.
    public static boolean deny(Object connection, Object parent, Object target) {
        String address = target instanceof ServerData ? ((ServerData) target).serverIP : (String) target;
        if (!ServerPolicy.blocked(address)) return false;
        REJECTIONS.put(connection, new GuiDisconnected((GuiScreen) parent,
                "connect.failed", new ChatComponentText(ServerPolicy.BLOCKED)));
        return true;
    }

    @SubscribeEvent public void showReason(GuiOpenEvent event) {
        GuiScreen reason = REJECTIONS.remove(event.gui);
        if (reason != null) event.gui = reason;
    }

    static boolean allowed(Minecraft mc) {
        ServerData info = mc.getCurrentServerData();
        String address = info == null ? null : info.serverIP;
        if (!java.util.Objects.equals(lastAddress, address)) {
            lastAddress = address;
            restricted = ServerPolicy.blocked(address);
        }
        return READY && !restricted;
    }

    static void checkSession() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null) { warned = null; return; }
        if (allowed(mc) || warned == mc.thePlayer) return;
        warned = mc.thePlayer;
        if (restricted && mc.getNetHandler() != null)
            mc.getNetHandler().getNetworkManager().closeChannel(new ChatComponentText(ServerPolicy.BLOCKED));
        else mc.thePlayer.addChatMessage(new ChatComponentText(ServerPolicy.INVALID));
    }
}

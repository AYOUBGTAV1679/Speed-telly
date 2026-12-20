package dev.stb.link

import net.minecraft.client.Minecraft
import net.weavemc.api.ModInitializer
import net.weavemc.api.event.EventBus
import net.weavemc.api.event.RenderGameOverlayEvent
import java.lang.instrument.Instrumentation
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Locale

/**
 * Sends the real camera angles to 127.0.0.1:25577 once per rendered frame:
 *   "STB1 <yaw> <pitch> <screenOpen 0|1> <sequence>"
 * yaw is NOT wrapped (it keeps counting past 360), pitch is -90 (up) .. +90 (down).
 * Singleplayer/private-world helper for the Speed Telly Bridge app. Reads only; changes nothing in the game.
 */
class StbLink : ModInitializer {
    private var seq = 0L

    override fun preInit(inst: Instrumentation) {
        val socket = DatagramSocket()
        val target = InetAddress.getByName("127.0.0.1")
        EventBus.subscribe<RenderGameOverlayEvent.Pre> {
            try {
                val mc = Minecraft.getMinecraft()
                val player = mc.thePlayer ?: return@subscribe
                val text = String.format(
                    Locale.ROOT, "STB1 %.4f %.4f %d %d",
                    player.rotationYaw, player.rotationPitch, if (mc.currentScreen != null) 1 else 0, seq++
                )
                val bytes = text.toByteArray(Charsets.US_ASCII)
                socket.send(DatagramPacket(bytes, bytes.size, target, 25577))
            } catch (_: Throwable) {
                // never let telemetry break the game
            }
        }
        println("[StbLink] sending camera angles to 127.0.0.1:25577")
    }
}

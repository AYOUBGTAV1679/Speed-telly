package dev.stb.link

import net.minecraft.client.Minecraft
import net.minecraft.util.MovingObjectPosition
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
 *   "STB2 <yaw> <pitch> <screenOpen> <seq> <x> <y> <z> <onGround> <hit 0|1> <bx> <by> <bz> <side>"
 * hit/bx/by/bz/side describe the block under the crosshair (side: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east).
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
                var hit = 0; var bx = 0; var by = 0; var bz = 0; var side = -1
                val mop = mc.objectMouseOver
                if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
                    val bp = mop.blockPos
                    hit = 1; bx = bp.x; by = bp.y; bz = bp.z; side = mop.sideHit.ordinal
                }
                val text = String.format(
                    Locale.ROOT, "STB2 %.4f %.4f %d %d %.4f %.4f %.4f %d %d %d %d %d %d",
                    player.rotationYaw, player.rotationPitch, if (mc.currentScreen != null) 1 else 0, seq++,
                    player.posX, player.posY, player.posZ, if (player.onGround) 1 else 0,
                    hit, bx, by, bz, side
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

package dev.stb.link

import net.minecraft.client.Minecraft
import net.minecraft.util.BlockPos
import net.minecraft.util.EnumFacing
import net.minecraft.util.MovingObjectPosition
import net.minecraft.util.Vec3
import net.weavemc.api.ModInitializer
import net.weavemc.api.event.EventBus
import net.weavemc.api.event.RenderGameOverlayEvent
import java.lang.instrument.Instrumentation
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Locale
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Link between the game and the Speed Telly Bridge app (singleplayer / private worlds).
 *
 * Game -> app, once per rendered frame, UDP 127.0.0.1:25577:
 *   STB5 yaw pitch screenOpen seq x y z onGround hit bx by bz side  lx ly lz  (pitch yaw placed) x5 speed faces, x5 flat faces, singleplayer
 *   hit/bx/by/bz/side = block under the crosshair (side: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east)
 *   lx ly lz = the ledge the face list was computed for
 *   face pitch/yaw = the camera angles that put the crosshair on the centre of that face (raycast-checked, like BridgeAim of the original mod), NaN if unreachable
 *   placed = 1 when the block that this face would create already exists
 * App -> game, UDP 127.0.0.1:25578:  "SET x y z side" (takeoff ledge + travel direction)  /  "CLEAR"
 */
class StbLink : ModInitializer {
    private class Setup(val ledge: BlockPos, val out: EnumFacing)
    private class Face(val anchor: BlockPos, val side: EnumFacing)

    @Volatile private var setup: Setup? = null
    private var seq = 0L

    override fun preInit(inst: Instrumentation) {
        val socket = DatagramSocket()
        val target = InetAddress.getByName("127.0.0.1")

        Thread {
            try {
                val rx = DatagramSocket(25578, target)
                val buf = ByteArray(128)
                while (true) {
                    try {
                        val pk = DatagramPacket(buf, buf.size)
                        rx.receive(pk)
                        val t = String(pk.data, 0, pk.length, Charsets.US_ASCII).trim().split(" ")
                        if (t[0] == "SET" && t.size >= 5) {
                            setup = Setup(BlockPos(t[1].toInt(), t[2].toInt(), t[3].toInt()), EnumFacing.values()[t[4].toInt()])
                        } else if (t[0] == "CLEAR") setup = null
                    } catch (_: Throwable) { }
                }
            } catch (_: Throwable) { }
        }.apply { isDaemon = true; name = "StbLink-commands"; start() }

        EventBus.subscribe<RenderGameOverlayEvent.Pre> {
            try {
                val mc = Minecraft.getMinecraft()
                val player = mc.thePlayer ?: return@subscribe
                val world = mc.theWorld ?: return@subscribe
                var hit = 0; var bx = 0; var by = 0; var bz = 0; var side = -1
                val mop = mc.objectMouseOver
                if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
                    val bp = mop.blockPos
                    hit = 1; bx = bp.x; by = bp.y; bz = bp.z; side = mop.sideHit.ordinal
                }
                val sb = StringBuilder()
                sb.append(String.format(
                    Locale.ROOT, "STB4 %.4f %.4f %d %d %.4f %.4f %.4f %d %d %d %d %d %d",
                    player.rotationYaw, player.rotationPitch, if (mc.currentScreen != null) 1 else 0, seq++,
                    player.posX, player.posY, player.posZ, if (player.onGround) 1 else 0, hit, bx, by, bz, side
                ))
                val s = setup
                if (s == null) {
                    sb.append(" 0 0 0")
                    for (i in 0 until 10) sb.append(" NaN NaN 0")
                } else {
                    sb.append(" ${s.ledge.x} ${s.ledge.y} ${s.ledge.z}")
                    val eye = player.getPositionEyes(1.0f)
                    val reach = mc.playerController.blockReachDistance.toDouble()
                    for (i in 0 until 5) appendFace(sb, mc, eye, reach, s, speedFace(s, i))
                    for (i in 0 until 5) appendFace(sb, mc, eye, reach, s, flatFace(s, i))
                }
                // Automation telemetry is explicitly authorized only in an integrated singleplayer world.
                // Multiplayer servers always send 0, so the companion can refuse to run there.
                val integratedServer = mc.getIntegratedServer()
                val localOnly = mc.isSingleplayer() && integratedServer != null && !integratedServer.getPublic()
                sb.append(" ").append(if (localOnly) 1 else 0)
                val bytes = sb.toString().toByteArray(Charsets.US_ASCII)
                socket.send(DatagramPacket(bytes, bytes.size, target, 25577))
            } catch (_: Throwable) {
                // never let telemetry break the game
            }
        }
        println("[StbLink] STB5 link ready: 127.0.0.1:25577 (out), 25578 (commands)")
    }

    // ---- faces, same layout as BridgeAim of the original mod
    private fun flatFace(s: Setup, i: Int) = Face(s.ledge.offset(s.out, i), s.out)

    private fun speedFace(s: Setup, i: Int): Face {
        val first = s.ledge.offset(s.out)
        return when (i) {
            0 -> Face(s.ledge, s.out)
            1 -> Face(first, EnumFacing.UP)
            2 -> Face(first.up(), s.out)
            3 -> Face(first.up().offset(s.out), s.out)
            else -> Face(first.up().offset(s.out), EnumFacing.UP)
        }
    }

    private fun appendFace(sb: StringBuilder, mc: Minecraft, eye: Vec3, reach: Double, s: Setup, f: Face) {
        val world = mc.theWorld
        val placed = if (world != null && !world.isAirBlock(f.anchor.offset(f.side))) 1 else 0
        val aim = faceAim(mc, eye, reach, s, f)
        if (aim == null) sb.append(String.format(Locale.ROOT, " NaN NaN %d", placed))
        else sb.append(String.format(Locale.ROOT, " %.3f %.3f %d", aim[0], aim[1], placed))
    }

    /** Port of BridgeAim.pitch, extended: returns [pitch, yaw] that put the crosshair on this face (centre line), or null. */
    private fun faceAim(mc: Minecraft, eye: Vec3, reach: Double, s: Setup, f: Face): DoubleArray? {
        val world = mc.theWorld ?: return null
        val o = s.out
        val ox = o.frontOffsetX.toDouble(); val oz = o.frontOffsetZ.toDouble()
        val top = f.side == EnumFacing.UP
        val fractions = if (top) doubleArrayOf(0.5, 0.15, 0.85, 0.03, 0.97) else doubleArrayOf(0.55, 0.85, 0.25, 0.96)
        val cx = f.anchor.x + 0.5; val cz = f.anchor.z + 0.5
        for (frac in fractions) {
            val along = if (top) 0.5 - frac else 0.5
            val px = cx + ox * along; val pz = cz + oz * along
            val py = f.anchor.y + (if (top) 1.0 else frac)
            val dx = px - eye.xCoord; val dy = py - eye.yCoord; val dz = pz - eye.zCoord
            if ((eye.xCoord - px) * ox + (eye.zCoord - pz) * oz <= 0.0) continue      // must stand on the outward side, looking back
            val len = sqrt(dx * dx + dy * dy + dz * dz)
            if (len < 1e-6 || len > reach) continue
            val end = Vec3(eye.xCoord + dx / len * reach, eye.yCoord + dy / len * reach, eye.zCoord + dz / len * reach)
            val hit = world.rayTraceBlocks(eye, end, false, false, false)
            if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK &&
                hit.blockPos == f.anchor && hit.sideHit == f.side) {
                val horiz = sqrt(dx * dx + dz * dz)
                return doubleArrayOf(Math.toDegrees(atan2(-dy, horiz)), Math.toDegrees(atan2(-dx, dz)))
            }
        }
        return null
    }
}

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
 *   STB3 yaw pitch screenOpen seq x y z onGround hit bx by bz side  lx ly lz  (pitch placed) x5 speed faces, x5 flat faces
 *   hit/bx/by/bz/side = block under the crosshair (side: 0 down, 1 up, 2 north, 3 south, 4 west, 5 east)
 *   lx ly lz = the ledge the face list was computed for
 *   face pitch = the pitch that puts the crosshair on that face (raycast, like BridgeAim of the original mod), NaN if unreachable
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
                    Locale.ROOT, "STB3 %.4f %.4f %d %d %.4f %.4f %.4f %d %d %d %d %d %d",
                    player.rotationYaw, player.rotationPitch, if (mc.currentScreen != null) 1 else 0, seq++,
                    player.posX, player.posY, player.posZ, if (player.onGround) 1 else 0, hit, bx, by, bz, side
                ))
                val s = setup
                if (s == null) {
                    sb.append(" 0 0 0")
                    for (i in 0 until 10) sb.append(" NaN 0")
                } else {
                    sb.append(" ${s.ledge.x} ${s.ledge.y} ${s.ledge.z}")
                    val eye = player.getPositionEyes(1.0f)
                    val reach = mc.playerController.blockReachDistance.toDouble()
                    for (i in 0 until 5) appendFace(sb, mc, eye, reach, s, speedFace(s, i))
                    for (i in 0 until 5) appendFace(sb, mc, eye, reach, s, flatFace(s, i))
                }
                val bytes = sb.toString().toByteArray(Charsets.US_ASCII)
                socket.send(DatagramPacket(bytes, bytes.size, target, 25577))
            } catch (_: Throwable) {
                // never let telemetry break the game
            }
        }
        println("[StbLink] link ready: 127.0.0.1:25577 (out), 25578 (commands)")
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
        val pitch = facePitch(mc, eye, reach, s, f)
        sb.append(String.format(Locale.ROOT, " %.3f %d", pitch, placed))
    }

    /** Port of BridgeAim.pitch: the pitch that makes a raycast from the eye hit exactly this face. */
    private fun facePitch(mc: Minecraft, eye: Vec3, reach: Double, s: Setup, f: Face): Double {
        val world = mc.theWorld ?: return Double.NaN
        val o = s.out
        val ox = o.frontOffsetX.toDouble(); val oz = o.frontOffsetZ.toDouble()
        val hx = -ox; val hz = -oz                                   // looking back along the bridge
        val outerX = f.anchor.x + 0.5 + ox * 0.5
        val outerZ = f.anchor.z + 0.5 + oz * 0.5
        val top = f.side == EnumFacing.UP
        val fractions = if (top) doubleArrayOf(0.5, 0.15, 0.85, 0.03, 0.97) else doubleArrayOf(0.55, 0.85, 0.25, 0.96)
        for (frac in fractions) {
            val px = outerX - (if (top) ox * frac else 0.0)
            val pz = outerZ - (if (top) oz * frac else 0.0)
            val run = if (o.axis == EnumFacing.Axis.X) (px - eye.xCoord) / hx else (pz - eye.zCoord) / hz
            if (!(run > 0 && run < reach)) continue
            val rise = f.anchor.y + (if (top) 1.0 else frac) - eye.yCoord
            val rx = hx * run; val rz = hz * run
            val len2 = rx * rx + rise * rise + rz * rz
            if (len2 > reach * reach) continue
            val len = sqrt(len2)
            val end = Vec3(eye.xCoord + rx / len * reach, eye.yCoord + rise / len * reach, eye.zCoord + rz / len * reach)
            val hit = world.rayTraceBlocks(eye, end, false, false, false)
            if (hit != null && hit.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK &&
                hit.blockPos == f.anchor && hit.sideHit == f.side) {
                return Math.toDegrees(atan2(-rise, run))
            }
        }
        return Double.NaN
    }
}

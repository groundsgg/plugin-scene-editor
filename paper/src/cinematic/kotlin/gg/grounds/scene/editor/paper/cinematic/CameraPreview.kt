package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Aim
import gg.grounds.cinematic.core.Flight
import gg.grounds.cinematic.core.Pose
import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.CompiledCinematic
import java.util.UUID
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.util.Vector

internal val cinematicPackId = UUID.fromString("7702cc31-2148-4870-98d9-619b7d25ea86")
internal val filters = listOf("vignette", "warm", "noir")

internal fun Flight.location(world: World, seconds: Double): Location =
    sample(seconds).location(world)

private fun Pose.location(world: World): Location {
    val p = position
    val look = lookAt
    return Location(world, p.x, p.y, p.z)
        .setDirection(Vector(look.x - p.x, look.y - p.y, look.z - p.z))
}

// Paper's spectatorTarget changes the server-side spectator's position. Keep the
// camera and game mode client-only. Resolve the Mojang-mapped bindings before use.
private class ClientCamera(private val player: Player) {
    private fun game(name: String) =
        Class.forName("net.minecraft.network.protocol.game.Clientbound${name}Packet")

    private val handle = player.javaClass.getMethod("getHandle").invoke(player)
    private val connection = handle.javaClass.getField("connection").get(handle)
    private val sendPacket =
        connection.javaClass.getMethod(
            "send",
            Class.forName("net.minecraft.network.protocol.Packet"),
        )
    private val camera =
        game("SetCamera").getConstructor(Class.forName("net.minecraft.world.entity.Entity"))
    private val event = game("GameEvent")
    private val mode = event.getField("CHANGE_GAME_MODE").get(null)
    private val change = event.getConstructor(mode.javaClass, Float::class.javaPrimitiveType)
    private val abilities = handle.javaClass.getMethod("onUpdateAbilities")

    private fun send(packet: Any) {
        sendPacket.invoke(connection, packet)
    }

    fun enter(display: Entity) {
        val target = display.javaClass.getMethod("getHandle").invoke(display)
        send(change.newInstance(mode, 3f))
        send(camera.newInstance(target))
    }

    @Suppress("DEPRECATION")
    fun restore() {
        send(camera.newInstance(handle))
        send(change.newInstance(mode, player.gameMode.value.toFloat()))
        abilities.invoke(handle)
    }
}

internal class CameraPreview(
    private val plugin: JavaPlugin,
    private val player: Player,
    private val plan: CompiledCinematic,
    filter: String?,
    packed: Boolean,
    target: LivingEntity? = null,
) : AutoCloseable {
    private val cues = CuePlayer(player, plan, packed, filter)
    private val world = player.world
    private val aim = target?.let { subject ->
        Aim { _, _ ->
            if (
                !subject.isValid ||
                    subject.isDead ||
                    subject.world !== world ||
                    !player.canSee(subject) ||
                    !subject.isTrackedBy(player)
            )
                null
            else subject.eyeLocation.let { Vec3(it.x, it.y, it.z) }
        }
    }
    private var display: BlockDisplay? = null
    private var client: ClientCamera? = null
    private var started = 0L
    private var waiting = 0

    enum class State {
        RUNNING,
        FINISHED,
        UNAVAILABLE,
    }

    // Wait for Paper to pair the private display before sending the camera packet.
    fun tick(now: Long): State {
        val active = client != null
        val elapsed = if (active) (now - started) / 1e9 else 0.0
        val at = plan.sample(elapsed, aim).location(world)
        if (!player.isChunkSent(Chunk.getChunkKey(at.blockX shr 4, at.blockZ shr 4)))
            return State.UNAVAILABLE
        val camera =
            display
                ?: world
                    .spawn(at, BlockDisplay::class.java) {
                        it.isVisibleByDefault = false
                        it.isPersistent = false
                        it.teleportDuration = 2
                    }
                    .also {
                        display = it
                        player.showEntity(plugin, it)
                    }
        if (!camera.isValid) return State.UNAVAILABLE
        if (!camera.isTrackedBy(player))
            return if (!active && ++waiting < 40) State.RUNNING else State.UNAVAILABLE
        if (!active) {
            val view = ClientCamera(player)
            client = view
            view.enter(camera)
            started = now
            cues.advance(0.0)
        } else {
            val snap = cues.advance(elapsed)
            if (cues.finished(elapsed)) return State.FINISHED
            val ticks = if (snap) 0 else 2
            if (camera.teleportDuration != ticks) camera.teleportDuration = ticks
            if (!camera.teleport(at)) return State.UNAVAILABLE
        }
        return State.RUNNING
    }

    override fun close() {
        val view = client
        client = null
        try {
            if (player.isOnline) view?.restore()
        } finally {
            try {
                cues.close()
            } finally {
                display?.remove()
                display = null
            }
        }
    }
}

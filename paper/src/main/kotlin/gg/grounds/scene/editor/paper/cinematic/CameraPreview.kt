package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Aim
import gg.grounds.cinematic.core.Flight
import gg.grounds.cinematic.core.Pose
import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.CompiledCinematic
import gg.grounds.cinematic.editor.PreviewClock
import java.util.UUID
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.WeatherType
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

    private val weatherEvents by lazy {
        listOf("START_RAINING", "STOP_RAINING", "RAIN_LEVEL_CHANGE", "THUNDER_LEVEL_CHANGE").map {
            event.getField(it).get(null)
        }
    }
    private var raining: Boolean? = null
    private var priorTime: Pair<Long, Boolean>? = null

    private fun sky(rain: Float, thunder: Float) {
        val wet = rain > 0f
        if (raining != wet) {
            raining = wet
            send(change.newInstance(weatherEvents[if (wet) 0 else 1], 0f))
        }
        send(change.newInstance(weatherEvents[2], rain))
        send(change.newInstance(weatherEvents[3], thunder))
    }

    fun environment(state: gg.grounds.cinematic.editor.Environment) {
        // A backwards seek may land before the first key on either track.
        if (state.timeOfDay == null) restoreTime()
        else {
            if (priorTime == null)
                priorTime = player.playerTimeOffset to player.isPlayerTimeRelative
            player.setPlayerTime(requireNotNull(state.timeOfDay).toLong(), false)
        }
        val rain = state.rain
        if (rain == null) restoreSky() else sky(rain, requireNotNull(state.thunder))
    }

    private fun restoreTime() {
        priorTime?.let { (offset, relative) -> player.setPlayerTime(offset, relative) }
        priorTime = null
    }

    private fun restoreSky() {
        if (raining == null) return
        val wet =
            player.playerWeather?.let { it == WeatherType.DOWNFALL } ?: player.world.hasStorm()
        sky(if (wet) 1f else 0f, if (wet && player.world.isThundering) 1f else 0f)
        raining = null
    }

    fun enter(display: Entity) {
        val target = display.javaClass.getMethod("getHandle").invoke(display)
        send(change.newInstance(mode, 3f))
        send(camera.newInstance(target))
    }

    @Suppress("DEPRECATION")
    fun restore() {
        try {
            send(camera.newInstance(handle))
            send(change.newInstance(mode, player.gameMode.value.toFloat()))
            abilities.invoke(handle)
        } finally {
            try {
                restoreTime()
            } finally {
                restoreSky()
            }
        }
    }
}

internal class CameraPreview(
    private val plugin: JavaPlugin,
    private val player: Player,
    private val plan: CompiledCinematic,
    filter: String?,
    packed: Boolean,
    target: LivingEntity? = null,
    private val messages: Messages = Messages(player.locale()),
    npcs: List<gg.grounds.scene.format.Npc> = emptyList(),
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
    private val clock = PreviewClock(plan)
    private var seekPending = false
    private var lastPose: Location? = null
    private var hintTicks = 0
    private var previousInput = player.currentInput

    private val actors =
        gg.grounds.cinematic.editor.ActorSession(
            plan.stage,
            { actor ->
                PaperRole(
                    plugin,
                    player,
                    actor,
                    actorModel(actor, npcs),
                    npcs.firstOrNull {
                        actor.source != gg.grounds.cinematic.editor.ActorSource.MODEL &&
                            it.id.value == actor.reference
                    },
                )
            },
            { _, anchor, _ ->
                (if (anchor == "feet") player.location else player.eyeLocation).let {
                    Vec3(it.x, it.y, it.z)
                }
            },
        )

    fun control(op: String, point: Int? = null) {
        when (op) {
            "pause" -> {
                if (clock.paused) return
                clock.pause()
                if (client != null) cues.freeze(clock.seconds) else seekPending = true
            }
            "resume" -> {
                if (!clock.paused) return
                clock.resume()
                if (client != null) cues.restoreCaption(clock.seconds)
            }
            else -> {
                when (op) {
                    "prev" -> clock.previous()
                    "next" -> clock.next()
                    "jump" -> clock.jump(requireNotNull(point) - 1)
                    else -> throw IllegalArgumentException()
                }
                seekPending = true
                lastPose = null
            }
        }
        hintTicks = 0
    }

    fun input(input: org.bukkit.Input) {
        val old = previousInput
        previousInput = input
        when {
            input.isJump && !old.isJump -> control(if (clock.paused) "resume" else "pause")
            input.isLeft && !old.isLeft -> control("prev")
            input.isRight && !old.isRight -> control("next")
        }
    }

    private fun hint() {
        if (clock.paused && hintTicks-- <= 0) {
            hintTicks = 20
            cues.caption(messages["paused", clock.index + 1, clock.count, clock.seconds])
        }
    }

    private var waiting = 0

    enum class State {
        RUNNING,
        FINISHED,
        UNAVAILABLE,
    }

    // Wait for Paper to pair the private display before sending the camera packet.
    fun tick(now: Long): State {
        val active = client != null
        val elapsed = if (active) clock.tick(now) else clock.seconds
        val at =
            if (clock.paused && lastPose != null) requireNotNull(lastPose)
            else plan.sample(elapsed, aim, actors).location(world)
        if (!player.isChunkSent(Chunk.getChunkKey(at.blockX shr 4, at.blockZ shr 4)))
            return State.UNAVAILABLE
        actors.render(elapsed.coerceAtMost(plan.duration), Vec3(at.x, at.y, at.z))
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
            clock.tick(now)
        }
        if (plan.hasEnvironment) client?.environment(plan.environment(elapsed))
        val snap =
            if (seekPending) {
                cues.seek(elapsed)
                seekPending = false
                true
            } else if (clock.paused) false else cues.advance(elapsed)
        if (!clock.paused && cues.finished(elapsed)) return State.FINISHED
        // A jump can arrive while Paper is still pairing the display at its original pose.
        if (snap || (active && !clock.paused)) {
            val ticks = if (snap) 0 else 2
            if (camera.teleportDuration != ticks) camera.teleportDuration = ticks
            if (!camera.teleport(at)) return State.UNAVAILABLE
        }
        lastPose = at
        hint()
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
                actors.use { display?.remove() }
                display = null
            }
        }
    }
}

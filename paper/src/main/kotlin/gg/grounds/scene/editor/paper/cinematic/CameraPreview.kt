package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Aim
import gg.grounds.cinematic.core.Flight
import gg.grounds.cinematic.core.Pose
import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.scene.CompiledCinematic
import gg.grounds.cinematic.scene.PreviewClock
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

    fun environment(state: gg.grounds.cinematic.scene.Environment) {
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
    fun restore(attached: Boolean) {
        try {
            if (!attached) return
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

internal data class Bookmark(
    val time: Double,
    val speed: Double,
    val loop: ClosedFloatingPointRange<Double>?,
    val external: Boolean,
    val filter: String?,
)

internal class CameraPreview(
    private val plugin: JavaPlugin,
    private val player: Player,
    private val plan: CompiledCinematic,
    private val filter: String?,
    private val packed: Boolean,
    target: LivingEntity? = null,
    private val messages: Messages = Messages(player.locale()),
    private val npcs: List<gg.grounds.scene.format.Npc> = emptyList(),
    private val guide: RouteView? = null,
    private val mix: Mix = Mix(),
    privateCopy: Boolean = false,
    val editable: Boolean = true,
    private val story: StoryPreview? = null,
) : AutoCloseable {
    private val cues = CuePlayer(player, plan, packed, filter, mix, external = guide != null)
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
        gg.grounds.cinematic.actor.ActorSession(
            if (mix.enabled(Track.ACTORS)) plan.stage else gg.grounds.cinematic.actor.Stage(),
            { actor ->
                PaperRole(
                    plugin,
                    player,
                    actor,
                    actorModel(actor, npcs),
                    npcs.firstOrNull {
                        actor.source != gg.grounds.cinematic.actor.ActorSource.MODEL &&
                            it.id.value == actor.reference
                    },
                    privateCopy,
                )
            },
            { _, anchor, _ ->
                (if (anchor == "feet") player.location else player.eyeLocation).let {
                    Vec3(it.x, it.y, it.z)
                }
            },
        )

    val external
        get() = guide != null

    val paused
        get() = clock.paused

    val time
        get() = clock.seconds

    val duration
        get() = plan.duration

    val speed
        get() = clock.speed

    fun bookmark() = Bookmark(time, speed, clock.range, external, filter)

    fun restore(mark: Bookmark) {
        clock.speed = mark.speed
        mark.loop
            ?.takeIf { it.endInclusive <= duration }
            ?.let { clock.loop(it.start, it.endInclusive) }
        clock.seek(mark.time.coerceAtMost(duration))
        snap()
    }

    private fun snap() {
        seekPending = true
        lastPose = null
        hintTicks = 0
    }

    /** Scrubbing never advances the one-shot cue cursor through intermediate events. */
    fun transport(args: List<String>) {
        fun number(i: Int) = requireNotNull(args.getOrNull(i)).replace(',', '.').toDouble()
        when (args.first()) {
            "seek" -> clock.seek(number(1))
            "step" -> clock.step(requireNotNull(args.getOrNull(1)).toInt())
            "rate" -> {
                clock.speed = number(1)
                cues.freeze(time)
                return
            }
            "loop" ->
                if (args.getOrNull(1) == "off") {
                    clock.clearLoop()
                    return
                } else clock.loop(number(1), number(2))
            else -> throw IllegalArgumentException()
        }
        snap()
    }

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

    val choosing
        get() = story?.blocked == true

    fun scroll(delta: Int) {
        story?.input(delta)
    }

    fun successor(): CameraPreview? {
        val next = story?.next() ?: return null
        return CameraPreview(
            plugin,
            player,
            next.plan,
            filter,
            packed,
            null,
            messages,
            npcs,
            null,
            mix,
            true,
            false,
            next,
        )
    }

    fun input(input: org.bukkit.Input) {
        val old = previousInput
        previousInput = input
        if (story != null && story.blocked) {
            when {
                input.isJump && !old.isJump -> story.input(0)
                input.isLeft && !old.isLeft -> story.input(-1)
                input.isRight && !old.isRight -> story.input(1)
            }
            return
        }
        when {
            input.isJump && !old.isJump -> control(if (clock.paused) "resume" else "pause")
            input.isLeft && !old.isLeft -> control("prev")
            input.isRight && !old.isRight -> control("next")
        }
    }

    private fun hint() {
        if (clock.paused && hintTicks-- <= 0) {
            hintTicks = 20
            player.sendActionBar(
                net.kyori.adventure.text.Component.text(
                    if (external) messages["externalPaused", time]
                    else messages["paused", clock.index + 1, clock.count, clock.seconds]
                )
            )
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
        val wraps = clock.wraps
        val raw = if (active && !choosing) clock.tick(now) else clock.seconds
        val elapsed = story?.limit(raw) ?: raw
        if (elapsed != raw) clock.seek(elapsed)
        if (clock.wraps != wraps) snap()
        val at =
            if (clock.paused && lastPose != null) requireNotNull(lastPose)
            else
                plan
                    .sample(elapsed, aim, actors)
                    .let { story?.render(elapsed, it) ?: it }
                    .location(world)
        if (!player.isChunkSent(Chunk.getChunkKey(at.blockX shr 4, at.blockZ shr 4)))
            return State.UNAVAILABLE
        actors.render(elapsed.coerceAtMost(plan.duration), Vec3(at.x, at.y, at.z), story?.speaker)
        val camera =
            if (guide != null) {
                guide.guide(at)
                null
            } else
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
        if (camera != null && !camera.isValid) return State.UNAVAILABLE
        if (camera != null && !camera.isTrackedBy(player))
            return if (!active && ++waiting < 40) State.RUNNING else State.UNAVAILABLE
        if (!active) {
            val view = ClientCamera(player)
            client = view
            if (camera != null) view.enter(camera)
            clock.tick(now)
        }
        if (mix.enabled(Track.ENVIRONMENT) && plan.hasEnvironment)
            client?.environment(plan.environment(elapsed))
        val snap =
            if (seekPending) {
                cues.seek(elapsed)
                seekPending = false
                true
            } else if (clock.paused) false else cues.advance(elapsed, clock.speed != 1.0)
        if (story?.frame(elapsed, now, actors, clock.paused) == true) return State.FINISHED
        if (!choosing && !clock.paused && cues.finished(elapsed)) return State.FINISHED
        // A jump can arrive while Paper is still pairing the display at its original pose.
        if (camera != null && (snap || (active && !clock.paused))) {
            val ticks = if (snap) 0 else 2
            if (camera.teleportDuration != ticks) camera.teleportDuration = ticks
            if (!camera.teleport(at)) return State.UNAVAILABLE
        }
        lastPose = at
        if (!choosing) hint()
        return State.RUNNING
    }

    override fun close() {
        val view = client
        client = null
        try {
            if (player.isOnline) {
                if (paused) player.sendActionBar(net.kyori.adventure.text.Component.empty())
                view?.restore(!external)
            }
        } finally {
            try {
                try {
                    story?.close()
                } finally {
                    cues.close()
                }
            } finally {
                actors.use {
                    try {
                        display?.remove()
                    } finally {
                        guide?.clearGuide()
                    }
                }
                display = null
            }
        }
    }
}

package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.editor.*
import net.kyori.adventure.key.Key
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player

/** Only remove passes installed by this preview, preserving other plugins' effects. */
private class Passes(player: Player) {
    private val method = Player::class.java.getMethod("postEffects")
    private val effects = method.invoke(player)
    private val values = method.returnType.getMethod("values")
    private val set = method.returnType.getMethod("set", java.util.SequencedCollection::class.java)
    private var owned = emptyList<Key>()

    fun change(names: List<String>) {
        val current = (values.invoke(effects) as List<*>).filterIsInstance<Key>()
        val base = current - owned.toSet()
        val additions = names.map { Key.key("cinematic", it) }.filterNot { it in base }
        val next = base + additions
        if (current != next) set.invoke(effects, next)
        owned = additions
    }
}

internal class CuePlayer(
    private val player: Player,
    private val draft: CameraDraft,
    private val packed: Boolean,
    filter: String?,
) : AutoCloseable {
    private val timeline = Timeline(draft)
    private var grade = filter
    private var fade: String? = null
    private var bars: String? = null
    private var fadeEnd = Double.POSITIVE_INFINITY
    private var barsEnd = Double.POSITIVE_INFINITY
    private var passes: Passes? = null
    private var caption = false
    private val sounds = mutableSetOf<Sound>()
    private var end = requireNotNull(draft.flight).duration + 0.1
    private var snapUntil = -1.0

    fun finished(time: Double) = time >= end

    fun advance(time: Double): Boolean {
        var changed = false
        // Release the animated passes after the ramp. Their clocks are relative
        // to the first rendered frame and must restart on the next trigger.
        if (time >= fadeEnd) {
            fade = if (fade == "fade_out") "fade_20" else null
            fadeEnd = Double.POSITIVE_INFINITY
            changed = true
        }
        if (time >= barsEnd) {
            bars = if (bars == "bars_in") "letterbox_20" else null
            barsEnd = Double.POSITIVE_INFINITY
            changed = true
        }
        timeline.advance(time) { i, cue ->
            if (i > 0 && draft.nodes[i - 1].outgoing.cut) snapUntil = time + 0.08
            if (cue.caption.isNotBlank()) {
                player.sendActionBar(Component.text(cue.caption))
                caption = true
                end = maxOf(end, time + 2.0)
            }
            val key =
                when (cue.sound) {
                    CueSound.NONE -> null
                    CueSound.CLICK -> "ui.button.click"
                    CueSound.WIND -> "entity.breeze.wind_burst"
                    CueSound.PORTAL -> "entity.enderman.teleport"
                    CueSound.SPLASH -> "entity.generic.splash"
                }
            if (key != null) {
                val sound = Sound.sound(Key.key("minecraft", key), Sound.Source.PLAYER, 0.65f, 1f)
                sounds.add(sound)
                player.playSound(sound, Sound.Emitter.self())
                end = maxOf(end, time + 0.8)
            }
            if (!packed) return@advance
            when (cue.grade) {
                Grade.KEEP -> Unit
                Grade.CLEAR -> grade = null
                Grade.BLOOM -> grade = "bloom_12"
                else -> grade = cue.grade.name.lowercase()
            }
            val pass = cue.transition.name.lowercase()
            when (cue.transition) {
                Transition.NONE -> Unit
                Transition.FADE_IN,
                Transition.FADE_OUT -> {
                    fade = pass
                    fadeEnd = time + 0.8
                }
                Transition.BARS_IN,
                Transition.BARS_OUT -> {
                    bars = pass
                    barsEnd = time + 0.8
                }
            }
            if (cue.transition != Transition.NONE) end = maxOf(end, time + 0.85)
            changed = true
        }
        if (changed) {
            val names = listOfNotNull(grade, bars, fade)
            if (names.isNotEmpty() && passes == null) passes = Passes(player)
            passes?.change(names)
        }
        return time < snapUntil
    }

    override fun close() {
        try {
            if (player.isOnline) {
                if (caption) player.sendActionBar(Component.empty())
                sounds.forEach { player.stopSound(it.asStop()) }
            }
        } finally {
            passes?.change(emptyList())
        }
    }
}

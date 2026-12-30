package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.scene.CompiledCinematic
import gg.grounds.cinematic.scene.CueOutput
import gg.grounds.cinematic.scene.CueTrack
import net.kyori.adventure.key.Key
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player

/** Only remove passes installed by this preview, preserving other plugins' effects. */
internal class Passes(player: Player) {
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
    plan: CompiledCinematic,
    packed: Boolean,
    filter: String?,
    private val mix: Mix = Mix(),
    private val external: Boolean,
) : AutoCloseable, CueOutput {
    private val track = CueTrack(plan, this, packed, filter, external)
    private var passes: Passes? = null
    private var caption = false
    private val sounds = mutableSetOf<Sound>()

    private fun silence() {
        sounds.forEach { player.stopSound(it.asStop()) }
        sounds.clear()
    }

    fun seek(time: Double) {
        silence()
        track.seek(time)
    }

    fun freeze(time: Double) {
        silence()
        track.freeze(time)
    }

    fun restoreCaption(time: Double) = caption(track.captionAt(time))

    fun finished(time: Double) = track.finished(time)

    fun advance(time: Double, manual: Boolean = false) = track.advance(time, manual)

    override fun caption(text: String) {
        if (!mix.enabled(Track.CAPTIONS)) return
        caption = true
        player.sendActionBar(Component.text(text))
    }

    override fun sound(key: String) {
        if (!mix.enabled(Track.AUDIO)) return
        val sound = Sound.sound(Key.key("minecraft", key), Sound.Source.PLAYER, 0.65f, 1f)
        sounds.add(sound)
        player.playSound(sound, Sound.Emitter.self())
    }

    override fun effects(names: List<String>) {
        // Keep cue timing in sync while the builder observes the shot outside its lens.
        if (external || !mix.enabled(Track.EFFECTS)) return
        if (names.isNotEmpty() && passes == null) passes = Passes(player)
        passes?.change(names)
    }

    override fun close() {
        try {
            if (player.isOnline) {
                if (caption) player.sendActionBar(Component.empty())
                silence()
            }
        } finally {
            passes?.change(emptyList())
        }
    }
}

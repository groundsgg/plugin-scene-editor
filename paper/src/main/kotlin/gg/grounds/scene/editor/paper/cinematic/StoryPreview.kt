package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.actor.ActorSession
import gg.grounds.cinematic.asset.SceneDocument
import gg.grounds.cinematic.audio.*
import gg.grounds.cinematic.dialogue.*
import gg.grounds.cinematic.story.DecisionEnd
import gg.grounds.cinematic.visual.*
import net.kyori.adventure.key.Key
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.entity.Player

/** Retain a single immutable scene and catalogue across all branch changes. */
internal class StoryPreview(
    private val player: Player,
    private val document: SceneDocument,
    private val catalog: StoryCatalog,
    private val mix: Mix,
    private val packed: Boolean,
    private val id: String = document.id,
    private val remaining: Int = document.graph.maxTransitions,
) : AutoCloseable {
    val plan = document.graph.scenes.getValue(id).plan
    private val chapter = document.chapters.getValue(id)
    private val visuals =
        if (mix.enabled(Track.EFFECTS)) chapter.visuals.open(previewVisuals(player, packed))
        else null

    fun render(time: Double, pose: gg.grounds.cinematic.core.Pose) =
        visuals?.render(time, pose) ?: pose

    private var question: Panel? = null
    private var finished = false
    private var link = chapter.automatic
    private val messages = Messages(player.locale())
    private var now = 0L
    private val dialogue =
        DialogueTrack(
            plan,
            chapter.dialogue,
            player::locale,
            { _, _ -> null },
            { prompt ->
                Panel(prompt).also { question = it }
            },
        ) { result ->
            finished = true
            link =
                when (result.kind) {
                    ReplyKind.ANSWER -> chapter.branches[result.answer]
                    ReplyKind.TIMEOUT -> chapter.fallbacks[DecisionEnd.TIMEOUT]
                    else -> chapter.fallbacks[DecisionEnd.CANCELLED]
                }
        }
    private val audio =
        if (mix.enabled(Track.AUDIO))
            AudioTrack(
                plan,
                chapter.audio,
                player.locale(),
                { key, _ -> StoryCatalog.soundKey(key) },
                object : AudioRenderer {
                    override val capabilities = AudioCapabilities(spatial = true)

                    override fun start(frame: AudioFrame): AudioVoice {
                        val sound =
                            Sound.sound(
                                Key.key(frame.key),
                                if (frame.bus == AudioBus.SPEECH) Sound.Source.VOICE
                                else Sound.Source.PLAYER,
                                frame.volume.toFloat(),
                                1f,
                            )
                        val at = frame.position
                        if (at == null) player.playSound(sound, Sound.Emitter.self())
                        else player.playSound(sound, at.x, at.y, at.z)
                        return object : AudioVoice {
                            override fun close() {
                                player.stopSound(sound.asStop())
                            }
                        }
                    }
                },
            )
        else null
    val blocked
        get() = dialogue.blocked

    val speaker
        get() = dialogue.speaker

    fun limit(time: Double) = dialogue.limit(time)

    fun frame(time: Double, stamp: Long, actors: ActorSession, paused: Boolean): Boolean {
        now = stamp
        if (!blocked) dialogue.frame(time, stamp, actors)
        question?.tick()
        dialogue.waiting(stamp)
        audio?.frame(time, paused || blocked)
        return finished
    }

    fun input(delta: Int) {
        question?.input(delta)
    }

    fun next(): StoryPreview? {
        val target = link?.target ?: return null
        require(remaining > 0)
        return StoryPreview(player, document, catalog, mix, packed, target, remaining - 1)
    }

    override fun close() {
        try {
            dialogue.close()
        } finally {
            try {
                audio?.close()
            } finally {
                visuals?.close()
            }
        }
    }

    private inner class Panel(private val prompt: DialoguePrompt) : DialoguePanel {
        private val opened = now
        private var selection = 0
        private var label = Component.empty()
        private val graphemes = java.util.regex.Pattern.compile("\\X")
        private var visit: Long? = null
        private var sound: Sound? = null

        private fun stopVoice() {
            sound?.let { player.stopSound(it.asStop()) }
            sound = null
        }

        private val session =
            prompt.line.reference?.let { ref ->
                PreviewDialogue(
                    catalog.entries.getValue(ref.id),
                    player.locale().toLanguageTag(),
                ) { view ->
                    if (
                        packed &&
                            mix.enabled(Track.AUDIO) &&
                            visit != view.nodeVisitId &&
                            view.text.isNotEmpty()
                    ) {
                        visit = view.nodeVisitId
                        stopVoice()
                        PreviewRecordings.sound(ref.id, view)?.let { key ->
                            val voice = Sound.sound(Key.key(key), Sound.Source.VOICE, 0.8f, 1f)
                            sound = voice
                            val head = prompt.head
                            if (head == null) player.playSound(voice, Sound.Emitter.self())
                            else player.playSound(voice, head.x, head.y, head.z)
                        }
                    }
                    val revealed = graphemes.matcher(view.text)
                    var end = 0
                    repeat(view.revealedGraphemes) { if (revealed.find()) end = revealed.end() }
                    show(
                        view.text.substring(0, end),
                        view.choices.map { it.label },
                        view.choices.indexOfFirst { it.id == view.selectedChoiceId },
                    )
                }
            }

        private fun show(body: String, choices: List<String>, selected: Int) {
            val hint =
                if (choices.isEmpty()) {
                    if (blocked) messages["storyContinue"] else ""
                } else if (selected < 0) messages["storySelect"]
                else messages["storyChoice", selected + 1, choices.size, choices[selected]]
            label =
                Component.text(body, NamedTextColor.WHITE)
                    .append(Component.text("  " + hint, NamedTextColor.GOLD))
        }

        fun tick() {
            if (session != null) {
                val exit = session.frame(now - opened)
                if (exit != null && blocked) prompt.answer(exit)
            } else show(requireNotNull(prompt.text), prompt.choices.values.toList(), selection)
            player.sendActionBar(label)
        }

        fun input(delta: Int) {
            if (session != null) {
                if (delta == 0) stopVoice()
                session.input(delta)
            } else if (prompt.choices.isNotEmpty()) {
                if (delta == 0) prompt.answer(prompt.choices.keys.elementAt(selection))
                else selection = Math.floorMod(selection + delta, prompt.choices.size)
            }
        }

        override fun close() {
            question = null
            stopVoice()
            session?.close()
            if (player.isOnline) player.sendActionBar(Component.empty())
        }
    }
}

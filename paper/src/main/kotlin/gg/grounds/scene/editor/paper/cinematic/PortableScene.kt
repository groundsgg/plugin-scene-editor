package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.asset.SceneDocument
import gg.grounds.cinematic.asset.SceneResult
import gg.grounds.cinematic.asset.SceneStore
import gg.grounds.cinematic.scene.CameraDraft
import gg.grounds.cinematic.scene.CameraNode
import gg.grounds.cinematic.scene.Cue
import gg.grounds.cinematic.story.StoryChapter
import gg.grounds.cinematic.validation.SceneError
import java.io.IOException

/** Keep the document as the revision and project just the editable chapter into route history. */
internal class PortableScene(private val source: SceneDocument, private val chapter: String) {
    val id = source.id
    private val part = requireNotNull(source.chapters[chapter])
    val dialogue
        get() = part.dialogue

    private val shot = requireNotNull(part.sequence.shots.singleOrNull())

    init {
        // Editing shared motion would silently retime other chapters.
        require(
            source.chapters.values.sumOf { it.sequence.shots.count { s -> s.path == shot.path } } ==
                1
        )
    }

    fun draft() =
        CameraDraft(
            source.paths.getValue(shot.path).points.mapIndexed { index, node ->
                CameraNode(node.point, node.outgoing, shot.cues[index] ?: Cue())
            },
            shot.pan,
            part.sequence.stage,
        )

    fun save(store: SceneStore, draft: CameraDraft): PortableScene {
        val edited =
            StoryChapter(
                draft.cinematic(shot.path),
                part.dialogue,
                part.automatic,
                part.branches,
                part.rule,
                part.fallbacks,
                part.audio,
                part.visuals,
            )
        val chapters = source.chapters + (chapter to edited)
        val document =
            SceneDocument(
                id,
                source.paths + (shot.path to requireNotNull(draft.path)),
                chapters.getValue(id),
                chapters - id,
                source.graph.maxTransitions,
                source.template,
            )
        if (store.load(id).document?.toJson() != source.toJson()) throw WorldRoute.Conflict()
        return PortableScene(store.save(id, document.toJson()).checked(), chapter)
    }

    companion object {
        fun open(store: SceneStore, id: String, chapter: String) =
            PortableScene(store.load(id).checked(), chapter)

        fun export(store: SceneStore, id: String, draft: CameraDraft) {
            val document =
                SceneDocument(id, mapOf(id to requireNotNull(draft.path)), draft.cinematic(id))
            if (store.load(id).problem?.code != SceneError.NOT_FOUND) throw WorldRoute.Conflict()
            store.save(id, document.toJson()).checked()
        }

        private fun SceneResult.checked(): SceneDocument {
            if (problem?.code == SceneError.IO_ERROR) throw IOException()
            return requireNotNull(document)
        }
    }
}

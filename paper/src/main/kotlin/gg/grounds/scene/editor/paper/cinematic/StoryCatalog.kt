package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.actor.ActorSource
import gg.grounds.cinematic.asset.SceneDocument
import gg.grounds.cinematic.visual.*
import gg.grounds.dialogue.core.definition.DialogueDefinition
import gg.grounds.dialogue.core.validation.ValidatedDialogue
import gg.grounds.dialogue.json.DialogueCatalogLoader
import gg.grounds.scene.format.Npc
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import org.bukkit.NamespacedKey
import org.bukkit.Registry

internal class StoryProblem(val pointer: String) : IllegalArgumentException(pointer)

/** One bounded world snapshot per export or preview. Never run map-supplied host actions. */
internal class StoryCatalog(val entries: Map<String, ValidatedDialogue>) {
    fun exits(id: String): Set<String>? {
        val graph = entries[id]?.definition ?: return null
        val ends =
            graph.nodes
                .filterValues { it is DialogueDefinition.End && it.reason == "completed" }
                .keys
        if (ends.isEmpty()) return null
        val first = graph.nodes[graph.entry]
        if (first is DialogueDefinition.Message && first.choices.isEmpty() && first.next in ends)
            return emptySet()
        return ends
    }

    fun validate(
        document: SceneDocument,
        npcs: List<Npc>,
        sound: (String) -> Boolean = ::knownSound,
    ) {
        document.checkDialogues(::exits)?.let { throw StoryProblem(it.path) }
        document.checkVisuals(visuals)?.let { throw StoryProblem(it.path) }
        for ((id, part) in document.chapters) {
            val prefix = if (id == document.id) "$" else "$.chapters.$id"
            document.graph.scenes.getValue(id).plan.stage.actors.forEachIndexed { index, actor ->
                val path = "$prefix.stage.actors[$index]"
                if (
                    actor.source == ActorSource.WORLD ||
                        (actor.source == ActorSource.TEMPLATE &&
                            npcs.none { it.visible && it.id.value == actor.reference })
                )
                    throw StoryProblem("$path.reference")
                val clips =
                    if (actor.source == ActorSource.MODEL && actor.reference == "guard") guardClips
                    else
                        runCatching { actorModel(actor, npcs)?.lengths() }.getOrNull()
                            ?: throw StoryProblem("$path.reference")
                actor.clips.forEachIndexed { j, clip ->
                    if (clip.clip !in clips) throw StoryProblem("$path.clips[$j].clip")
                }
                actor.points.forEachIndexed { j, point ->
                    if (point.custom != null && point.custom !in clips)
                        throw StoryProblem("$path.points[$j].custom")
                }
            }
            part.audio.forEachIndexed { index, clip ->
                if (!sound(clip.asset)) throw StoryProblem("$prefix.audio[$index].asset")
            }
        }
    }

    companion object {
        private val visuals =
            VisualRegistry(true)
                .register(VisualEffect(VisualChannel.PACK, "cinematic:vignette")) {
                    error("Validation only")
                }
                .register(VisualEffect(VisualChannel.PARTICLE, "demo:sparks")) {
                    error("Validation only")
                }

        fun soundKey(id: String) =
            when (id) {
                "gate" -> "minecraft:block.wooden_door.open"
                "step" -> "minecraft:block.wood.step"
                else -> id
            }

        private fun knownSound(id: String): Boolean {
            if (id == "gate" || id == "step") return true
            if (!id.startsWith("minecraft:")) return false
            val key = NamespacedKey.fromString(id) ?: return false
            return Registry.SOUNDS.get(key) != null
        }

        fun read(root: Path): StoryCatalog {
            if (!Files.exists(root.resolve("dialogues"), NOFOLLOW_LINKS))
                return StoryCatalog(emptyMap())
            var remaining = 16 * 1024 * 1024
            fun readFile(path: Path, limit: Int): ByteArray {
                require(Files.isRegularFile(path, NOFOLLOW_LINKS))
                val bytes =
                    Files.newInputStream(path, NOFOLLOW_LINKS).use {
                        it.readNBytes(minOf(remaining, limit) + 1)
                    }
                remaining -= bytes.size
                require(bytes.size <= limit && remaining >= 0)
                return bytes
            }
            fun sources(folder: String, locale: Boolean): Map<String, ByteArray> {
                val dir = root.resolve(folder)
                require(Files.isDirectory(dir, NOFOLLOW_LINKS))
                val files = linkedMapOf<String, ByteArray>()
                Files.walk(dir, if (locale) 1 else 12).use { paths ->
                    paths.forEach { file ->
                        if (Files.isDirectory(file, NOFOLLOW_LINKS)) return@forEach
                        val path = dir.relativize(file).joinToString("/")
                        require(path.endsWith(".json") && files.size < if (locale) 64 else 1024)
                        files[if (locale) path.removeSuffix(".json") else path] =
                            readFile(file, if (locale) 4194304 else 1048576)
                    }
                }
                return files
            }
            require(Files.isDirectory(root.resolve("context"), NOFOLLOW_LINKS))
            val result =
                DialogueCatalogLoader()
                    .reload(
                        DialogueCatalogLoader.ContentSources(
                            sources("dialogues", false),
                            sources("texts", true),
                            readFile(root.resolve("context/host-catalog.json"), 1048576),
                        )
                    )
            if (!result.isValid() || !result.activated) throw StoryProblem("dialogues/")
            return StoryCatalog(requireNotNull(result.candidate).entries)
        }
    }
}

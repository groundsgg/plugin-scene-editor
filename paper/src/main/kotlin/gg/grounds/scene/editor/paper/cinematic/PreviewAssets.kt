package gg.grounds.scene.editor.paper.cinematic

import com.google.gson.JsonParser
import gg.grounds.cinematic.core.Pose
import gg.grounds.cinematic.visual.*
import gg.grounds.dialogue.core.runtime.DialogueView
import java.security.MessageDigest
import kotlin.math.roundToInt
import org.bukkit.Particle
import org.bukkit.entity.Player

/** Resolve only shipped speech with the same node, locale and source text. */
internal object PreviewRecordings {
    private val catalog by lazy {
        val path = "/grounds-dialogue/grounds-26.3/assets/dialogue/guide/utterances.json"
        javaClass.getResourceAsStream(path)?.bufferedReader()?.use {
            JsonParser.parseReader(it).asJsonObject
        }
    }

    fun sound(id: String, view: DialogueView): String? {
        val content = catalog ?: return null
        if (content["dialogueId"].asString != id) return null
        val row =
            content["messages"]
                .asJsonObject
                .entrySet()
                .singleOrNull { it.value.asJsonObject["nodeId"].asString == view.nodeId }
                ?.value
                ?.asJsonObject ?: return null
        val expected =
            row["expectedTextSha256"].asJsonObject[view.localeTag.substringBefore('-')]?.asString
                ?: return null
        val digest =
            java.util.HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(view.text.toByteArray()))
        return row["soundEvent"].asString.takeIf { digest == expected }
    }
}

/** Per-viewer effects only. The external route camera never opens this registry. */
internal fun previewVisuals(player: Player, packed: Boolean): VisualRegistry =
    VisualRegistry(packed)
        .register(VisualEffect(VisualChannel.PACK, "cinematic:vignette")) {
            object : VisualLease {
                private val passes = Passes(player)

                override fun render(seconds: Double, intensity: Double, pose: Pose): Pose {
                    val level = (20 * intensity).roundToInt()
                    passes.change(if (level == 0) emptyList() else listOf("vignette_$level"))
                    return pose
                }

                override fun close() {
                    passes.change(emptyList())
                }
            }
        }
        .register(VisualEffect(VisualChannel.PARTICLE, "demo:sparks")) {
            object : VisualLease {
                private var previous = -1

                override fun render(seconds: Double, intensity: Double, pose: Pose): Pose {
                    val step = (seconds * 5).toInt()
                    val at = pose.lookAt
                    if (previous != step && intensity > 0)
                        player.spawnParticle(
                            Particle.END_ROD,
                            at.x,
                            at.y,
                            at.z,
                            (6 * intensity).roundToInt().coerceAtLeast(1),
                            1.3,
                            0.6,
                            0.2,
                            0.01,
                        )
                    previous = step
                    return pose
                }

                override fun close() {}
            }
        }

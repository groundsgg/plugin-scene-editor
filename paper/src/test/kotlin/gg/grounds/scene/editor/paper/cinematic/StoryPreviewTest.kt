package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.*
import gg.grounds.scene.editor.paper.BuildWorldTarget
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class StoryPreviewTest {
    @TempDir lateinit var root: Path

    private fun write(path: String, text: String) {
        val file = root.resolve(path)
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun catalog() {
        write(
            "context/host-catalog.json",
            """{"schemaVersion":1,"generation":"harbor","speakers":["guide"],"conditions":{},"actions":{},"gestures":[],"capabilities":["dialogue.choices"],"durableOutcomes":false}""",
        )
        write("texts/en.json", """{"where":"Where to?","one":"Pier","two":"Beacon"}""")
        write(
            "dialogues/harbor.json",
            """{
            "schemaVersion":1,"id":"test:harbor","contentVersion":"1.0.0","entry":"start",
            "locales":{"default":"en","supported":["en"]},
            "interaction":{"lookAway":{"enabled":false,"exitAngleDegrees":110,"exitDelayMs":600,"resetAngleDegrees":95},"maxDistanceBlocks":6},
            "presentation":{"focus":"none","hideHud":[],"nearFraming":"none","vignette":"none"},
            "capabilities":{"required":[],"optional":[]},
            "nodes":{"start":{"type":"message","speaker":"guide","text":"where","choices":[
                {"id":"left","default":true,"text":"one","to":"dock"},
                {"id":"right","default":false,"text":"two","to":"light"}]},
                "dock":{"type":"end","reason":"completed"},"light":{"type":"end","reason":"completed"}}}""",
        )
    }

    private fun WorldRoute.command(cmd: String, x: Double = 0.0) {
        edit(cmd.split(" ")) { Point(Vec3(x, 65.0, 0.0), Vec3(x, 66.0, 5.0)) }
    }

    @Test
    fun savedRoutesAndDialogueSurviveEditorRestartAndBothChoices() {
        catalog()
        val target = BuildWorldTarget(UUID.randomUUID(), root)
        fun draft(x: Double) =
            WorldRoute(target).apply {
                command("add")
                command("add", x)
            }
        draft(5.0).use { it.command("save pier") }
        draft(-5.0).use { it.command("save beacon") }
        draft(3.0).use {
            it.command("story harbor 0.5 test:harbor - dock=pier light=beacon")
            assertThrows(WorldRoute.Conflict::class.java) {
                it.command("story harbor 0.5 test:harbor - dock=pier light=beacon")
            }
            assertThrows(StoryProblem::class.java) {
                it.command("story broken 0.5 test:harbor - typo=pier light=beacon")
            }
            assertFalse(Files.exists(root.resolve("cinematics/scenes/broken.json")))
        }
        WorldRoute(target).use { route ->
            route.command("open harbor")
            route.command("save harbor")
            val scene = requireNotNull(route.story("harbor"))
            val entry = scene.chapters.getValue("harbor")
            val id = requireNotNull(entry.dialogue.single().reference).id
            val graph = route.catalog().entries.getValue(id)
            for ((delta, expected) in listOf(0 to "pier", 1 to "beacon")) {
                var painted = false
                PreviewDialogue(graph, "en") { view -> if (view.choices.size == 2) painted = true }
                    .use { session ->
                        session.frame(0)
                        session.frame(2000000000L)
                        if (delta != 0) session.input(delta)
                        session.input(0)
                        val exit = requireNotNull(session.frame(2100000000L))
                        assertEquals(expected, entry.branches[exit]?.target)
                        assertTrue(painted)
                    }
                route.command("open harbor $expected")
                assertEquals(2, route.editor.draft.nodes.size)
            }
        }
    }
}

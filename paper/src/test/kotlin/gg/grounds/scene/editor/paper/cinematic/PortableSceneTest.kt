package gg.grounds.scene.editor.paper.cinematic

import com.google.gson.JsonParser
import gg.grounds.cinematic.actor.Actor
import gg.grounds.cinematic.actor.Stage
import gg.grounds.cinematic.asset.SceneStore
import gg.grounds.cinematic.core.Point
import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.StudioFiles
import gg.grounds.scene.editor.paper.BuildWorldTarget
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito

class PortableSceneTest {
    @TempDir lateinit var root: Path
    private val world
        get() = BuildWorldTarget(UUID.randomUUID(), root)

    private val scenes
        get() = root.resolve("cinematics/scenes")

    private val file
        get() = scenes.resolve("market.json")

    // Unmodified example from library-cinematic 0.8.0, shared with the Maps validator.
    private fun market() {
        Files.createDirectories(scenes)
        javaClass.getResourceAsStream("/cinematics/scenes/market.json")!!.use {
            Files.copy(it, file)
        }
    }

    private fun WorldRoute.run(command: String) =
        edit(command.split(" ")) { error("Unexpected capture") }

    @Test
    fun dialogueModeFollowsTheOpenChapterWithoutSubmittingChoices() {
        market()
        val route = WorldRoute(world)
        assertTrue(route.dialogue.isEmpty())
        route.run("open market")
        assertEquals(listOf(.7, 2.1, 5.0, 7.0), route.dialogue.map { it.seconds })
        assertEquals("guard", route.dialogue.last().speaker)
        assertEquals(2, route.dialogue.last().choices.size)
        for (locale in listOf(java.util.Locale.GERMAN, java.util.Locale.ENGLISH)) {
            val text = Messages(locale)
            for (line in route.dialogue) {
                val kind = text["line" + line.mode.name]
                assertTrue(text["lineAt", line.seconds, kind].contains(kind))
            }
            assertTrue(text["linePage", 1, 2].contains("1/2"))
        }
        assertFalse(route.unsaved)
        assertTrue(readAction(listOf("dialogue", "0")))
        assertFalse(readAction(listOf("applyCue")))
        assertEquals("dialogue", StudioMode.DIALOGUE.shortcut(Tool.ADD)?.command)
        assertEquals("cue", StudioMode.DIALOGUE.shortcut(Tool.SETTINGS)?.command)
        route.close()
    }

    @Test
    fun editCameraAndGuardWithoutChangingOtherTracks() {
        market()
        val store = SceneStore(scenes)
        val original = store.load("market").document!!
        val route = WorldRoute(world)
        route.run("open market")
        route.run("speed 1 2")
        val stage = route.editor.draft.stage
        val guard = stage.actors.single()
        assertEquals("guard", guard.id)
        val points = guard.points.toMutableList()
        points[0] = points[0].copy(hold = 2.5)
        route.editor.setStage(
            Stage(
                listOf(
                    Actor(guard.id, guard.reference, points, guard.source, guard.clips, guard.gaze)
                ),
                stage.focus,
            )
        )
        val preview = route.editor.draft.compile()
        assertTrue(preview.duration > original.plan.duration)
        val player = Mockito.mock(Player::class.java)
        CuePlayer(player, preview, true, "noir", external = true).use {
            it.advance(0.0)
            it.seek(1.0)
            it.advance(preview.duration)
        }
        assertFalse(
            Mockito.mockingDetails(player).invocations.any { it.method.name == "postEffects" }
        )
        route.run("save market")
        assertFalse(route.unsaved)
        val saved = store.load("market").document!!
        assertEquals(preview.sample(1.0), saved.plan.sample(1.0))
        assertEquals(preview.sample(3.0), route.sequence("market").sample(3.0))
        assertEquals(2.5, saved.plan.stage.actors.single().points.first().hold)
        val expected = JsonParser.parseString(original.toJson()).asJsonObject
        expected["paths"]
            .asJsonArray
            .single { it.asJsonObject["id"].asString == "market" }
            .asJsonObject["points"]
            .asJsonArray[0]
            .asJsonObject
            .addProperty("speed", 2)
        expected["stage"]
            .asJsonObject["actors"]
            .asJsonArray[0]
            .asJsonObject["points"]
            .asJsonArray[0]
            .asJsonObject
            .addProperty("hold", 2.5)
        assertEquals(expected, JsonParser.parseString(saved.toJson()))
        route.run("open market gate")
        assertEquals(2, route.editor.draft.nodes.size)
        route.run("export market")
        assertEquals(saved.toJson(), store.load("market").document!!.toJson())
    }

    @Test
    fun failedExportLeavesPublishedSceneUntouched() {
        market()
        val before = Files.readAllBytes(file)
        val route = WorldRoute(world)
        route.run("open market")
        for (i in 1..3) route.run("speed $i 100")
        assertThrows(IllegalArgumentException::class.java) { route.run("export market") }
        assertArrayEquals(before, Files.readAllBytes(file))
        assertTrue(route.unsaved)
    }

    @Test
    fun leaseAndRevisionProtectOtherEditors() {
        market()
        val studio = StudioFiles(root.resolve("studio"))
        val stale = WorldRoute(world)
        stale.run("open market")
        WorldRoute(world, UUID.randomUUID(), studio).use { a ->
            a.run("open market")
            WorldRoute(world, UUID.randomUUID(), studio).use { b ->
                b.run("open market")
                assertTrue(b.readOnly)
                assertThrows(WorldRoute.Conflict::class.java) { b.run("export market") }
            }
            a.run("speed 1 2")
            a.run("export market")
        }
        assertThrows(WorldRoute.Conflict::class.java) { stale.run("save market") }
    }

    @Test
    fun draftExportCreatesValidatedSceneWithoutReplacingExistingFiles() {
        val route = WorldRoute(world)
        for (x in listOf(1.0, 5.0)) route.edit(listOf("add")) {
            Point(Vec3(x, 65.0, 0.0), Vec3(x, 65.0, 1.0))
        }
        route.run("save route")
        route.run("export intro")
        assertNotNull(SceneStore(scenes).load("intro").document)
        assertThrows(WorldRoute.Conflict::class.java) { route.run("export intro") }
        route.run("open intro")
        route.run("load route")
        route.run("save copy")
        assertTrue(Files.exists(root.resolve("cinematics/copy.json")))
    }
}

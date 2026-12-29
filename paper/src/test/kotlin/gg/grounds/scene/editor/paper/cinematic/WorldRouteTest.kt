package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.*
import gg.grounds.cinematic.editor.Beam
import gg.grounds.cinematic.editor.Kind
import gg.grounds.cinematic.editor.Label
import gg.grounds.cinematic.editor.StudioFiles
import gg.grounds.cinematic.editor.Tint
import gg.grounds.cinematic.scene.CameraDraft
import gg.grounds.cinematic.scene.Cue
import gg.grounds.cinematic.scene.PreviewClock
import gg.grounds.cinematic.scene.SceneCue
import gg.grounds.cinematic.scene.Sky
import gg.grounds.scene.editor.paper.BuildWorldTarget
import java.nio.file.Files
import java.nio.file.Path
import java.util.*
import java.util.jar.JarFile
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import org.joml.Vector3f
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class WorldRouteTest {
    @TempDir lateinit var root: Path

    private fun world(folder: Path = root) = BuildWorldTarget(UUID.randomUUID(), folder)

    private fun WorldRoute.command(op: String, x: Double = 0.0) {
        edit(op.split(" ")) { Point(Vec3(x, 65.0, 0.0), Vec3(x, 66.0, 5.0)) }
    }

    @Test
    fun exportedSequenceIsIndependentOfDraftAndScopedToWorld() {
        val route = WorldRoute(world())
        route.command("add")
        route.command("add", 5.0)
        route.assets.export("intro", route.editor.draft)
        route.command("add", 10.0)
        assertEquals(
            2,
            WorldRoute(world()).assets.load("intro").let { plan ->
                var count = 0
                plan.timeline().advanceTo(plan.duration) { count++ }
                count
            },
        )
        assertEquals(3, route.editor.draft.nodes.size)
        assertThrows(IllegalArgumentException::class.java) {
            WorldRoute(world(root.resolve("other"))).assets.load("intro")
        }
    }

    @Test
    fun worldFilesAreSharedWithoutSilentOverwrites() {
        val target = world()
        val a = WorldRoute(target)
        val b = WorldRoute(target)
        a.command("add")
        a.command("add", 4.0)
        a.command("save intro")
        b.command("add", 8.0)
        assertThrows(WorldRoute.Conflict::class.java) { b.command("save intro") }
        b.command("load intro")
        a.command("speed 1 1")
        a.command("save intro")
        assertThrows(WorldRoute.Conflict::class.java) { b.command("save intro") }
        val json = Files.readString(root.resolve("cinematics/intro.json"))
        assertEquals(4.0, CameraDraft.fromJson(json).flight!!.duration, 1e-6)
        assertThrows(IllegalArgumentException::class.java) {
            WorldRoute(world(root.resolve("other"))).command("load intro")
        }
        assertFalse(Files.exists(root.resolve("scene.json")))
    }

    @Test
    fun cameraUsesEyePositionAndInterpolatedAim() {
        val route = WorldRoute(world())
        route.command("add")
        route.command("add", 10.0)
        val flight = requireNotNull(route.editor.draft.flight)
        val world = mock(org.bukkit.World::class.java)
        val mid = flight.location(world, flight.duration / 2)
        assertSame(world, mid.world)
        assertEquals(5.0, mid.x, 1e-5)
        assertEquals(65.0, mid.y, 1e-5)
        assertEquals(0.0, mid.direction.x, 1e-5)
        assertEquals(0.2, mid.direction.y / mid.direction.z, 1e-5)
        assertEquals(10.0, flight.location(world, flight.duration + 0.05).x, 1e-5)
    }

    @Test
    fun rejectsDirectoryEscape() {
        val route = WorldRoute(world())
        route.command("add")
        assertThrows(IllegalArgumentException::class.java) { route.command("save ../test") }
        val other = Files.createDirectory(root.resolve("elsewhere"))
        Files.createSymbolicLink(root.resolve("cinematics"), other)
        assertThrows(IllegalArgumentException::class.java) { route.command("save intro") }
        assertFalse(Files.exists(other.resolve("intro.json")))
    }

    @Test
    fun geometryFacesBothHorizontalAndVerticalDirections() {
        val start = Vec3(0.0, 0.0, 0.0)
        for (end in listOf(Vec3(0.0, 3.0, 0.0), Vec3(0.0, -2.0, 0.0), Vec3(-3.0, 1.0, 2.0))) {
            val matrix = beamMatrix(Beam(start, end, 0.05, Tint.DIAMOND_BLOCK))
            val center = matrix.transformPosition(Vector3f(0.5f))
            assertTrue(center.length() < 0.0001f)
            val delta = matrix.transformDirection(Vector3f(0f, 0f, 1f))
            assertTrue(
                delta.distance(Vector3f(end.x.toFloat(), end.y.toFloat(), end.z.toFloat())) < 0.01f
            )
        }
    }

    @Test
    fun packagesOnlySharedModules() {
        JarFile(System.getProperty("paper.shadowJar")).use { jar ->
            val descriptor = jar.getInputStream(jar.getJarEntry("plugin.yml")).reader().readText()
            assertTrue(descriptor.contains("  cine:"))
            assertNotNull(jar.getEntry("gg/grounds/cinematic/editor/RouteEditor.class"))
            assertNotNull(jar.getEntry("gg/grounds/cinematic/core/Flight.class"))
            assertFalse(jar.entries().asSequence().any { it.name.startsWith("net/minestom/") })
        }
        assertEquals(
            "Blickziel",
            Messages(Locale.GERMAN).label(Label(Vec3(0.0, 0.0, 0.0), Kind.TARGET)),
        )
        assertEquals(
            "Look target",
            Messages(Locale.ENGLISH).label(Label(Vec3(0.0, 0.0, 0.0), Kind.TARGET)),
        )
    }

    @Test
    fun permissionsAndWorldAreRecheckedBeforeSave() {
        val p = mock(Player::class.java)
        val worldMock = mock(org.bukkit.World::class.java)
        `when`(p.world).thenReturn(worldMock)
        val plugin = mock(JavaPlugin::class.java)
        `when`(plugin.dataFolder).thenReturn(root.resolve("plugin").toFile())
        `when`(p.uniqueId).thenReturn(UUID.randomUUID())
        `when`(p.isOnline).thenReturn(true)
        `when`(p.locale()).thenReturn(Locale.GERMAN)
        `when`(p.eyeLocation).thenReturn(Location(null, 2.0, 66.0, 1.0))
        var active: BuildWorldTarget? = world()
        val editor = Cinematics(plugin) { active }
        fun run(vararg args: String) = editor.execute(p, args)
        val target = root.resolve("cinematics/intro.json")
        run("add")
        `when`(p.hasPermission(EDIT)).thenReturn(true)
        `when`(p.hasPermission(SAVE)).thenReturn(true)
        run("save", "intro")
        assertFalse(Files.exists(target))
        run("add")
        `when`(p.hasPermission(SAVE)).thenReturn(false)
        run("save", "intro")
        assertFalse(Files.exists(target))
        `when`(p.hasPermission(SAVE)).thenReturn(true)
        run("save", "intro")
        assertTrue(Files.exists(target))
        active = world(root.resolve("other"))
        run("save", "copy")
        assertFalse(Files.exists(root.resolve("other/cinematics/copy.json")))
        active = null
        run("add")
        run("save", "invalid")
        assertFalse(Files.exists(root.resolve("cinematics/invalid.json")))
    }

    @Test
    fun panOnlyEditsAreIncludedInConflictChecks() {
        val a = WorldRoute(world())
        val b = WorldRoute(world())
        a.command("add")
        a.command("add", 5.0)
        a.command("save pan")
        b.command("load pan")
        a.command("pan 0 SMOOTHSTEP")
        a.command("pan end CONSTANT")
        a.command("save pan")
        assertThrows(WorldRoute.Conflict::class.java) { b.command("save pan") }
        b.command("load pan")
        assertEquals(2, b.editor.draft.pan!!.keys.size)
        b.command("pan clear")
        b.command("save pan")
        a.command("load pan")
        assertNull(a.editor.draft.pan)
    }

    @Test
    fun sceneSettingsSurviveSaveAndExport() {
        val route = WorldRoute(world())
        route.command("add")
        route.command("add", 5.0)
        val scene = sceneSettings(listOf("23000", "THUNDER", "2,5", "1,5", "demo:storm"))
        assertEquals(SceneCue(23000, Sky.THUNDER, 2.5, 1.5, "demo:storm"), scene)
        route.editor.timeline(0, Cue(scene = scene), false)
        route.command("save storm")
        val restored = WorldRoute(world())
        restored.command("load storm")
        restored.assets.export("show", restored.editor.draft)
        val plan = restored.assets.load("show")
        assertEquals(1f, plan.environment(0.0).thunder)
        assertEquals(23000.0, plan.environment(0.0).timeOfDay)
        assertEquals(scene, restored.editor.draft.nodes.first().cue.scene)
        assertNull(sceneSettings(listOf("", "KEEP", "", "1", "")))
        assertThrows(IllegalArgumentException::class.java) {
            sceneSettings(listOf("", "SUN", "12", "1", ""))
        }
    }

    @Test
    fun writerLeaseReadOnlyReloadAndReconnect() {
        val store = StudioFiles(root.resolve("studio"))
        val target = world()
        val user = UUID.randomUUID()
        val reader = WorldRoute(target, UUID.randomUUID(), store)
        WorldRoute(target, user, store).use { writer ->
            writer.command("add")
            writer.command("add", 4.0)
            writer.command("save route")
            writer.assets.export("published", writer.editor.draft)
            reader.command("load route")
            assertTrue(reader.readOnly)
            assertNotNull(reader.editor.draft.compile())
            assertThrows(WorldRoute.Conflict::class.java) { reader.command("add", 9.0) }
            assertThrows(WorldRoute.Conflict::class.java) { reader.command("save route") }
            writer.command("add", 8.0)
            writer.checkpoint()
            writer.command("add", 12.0)
            assertThrows(IllegalArgumentException::class.java) { writer.command("load missing") }
            assertNull(store.claim("route"))
        }
        reader.use {
            it.command("load route")
            assertFalse(it.readOnly)
            assertEquals(2, it.editor.draft.nodes.size)
            assertFalse(it.editor.canUndo)
        }
        WorldRoute(target, user, store).use {
            it.recover()
            assertEquals(4, it.editor.draft.nodes.size)
            assertNull(it.editor.name)
            assertThrows(WorldRoute.Conflict::class.java) { it.command("save route") }
            it.command("save copy")
            assertEquals(2, PreviewClock(it.assets.load("published")).count)
        }
    }

    @Test
    fun modeCommandsAreLocalizedAndReadOnlyExcludesMutations() {
        for (locale in listOf(Locale.GERMAN, Locale.ENGLISH)) {
            val text = Messages(locale)
            for (mode in StudioMode.entries) {
                assertTrue(text["mode" + mode.name].isNotBlank())
                for (tool in Tool.entries) assertTrue(
                    text[mode.shortcut(tool)?.key ?: tool.key].isNotBlank()
                )
            }
        }
        for (op in
            listOf(
                "save intro",
                "undo",
                "redo",
                "applyCue",
                "export intro",
                "actor guard remove",
                "actor guard point",
                "pan clear",
                "shareTarget",
            )) assertFalse(readAction(op.split(" ")), op)
        val mix = Mix().toggle(Track.AUDIO)
        assertFalse(mix.enabled(Track.AUDIO))
        assertTrue(mix.copy(solo = Track.AUDIO).enabled(Track.AUDIO))
        assertFalse(mix.copy(solo = Track.AUDIO).enabled(Track.EFFECTS))
    }
}

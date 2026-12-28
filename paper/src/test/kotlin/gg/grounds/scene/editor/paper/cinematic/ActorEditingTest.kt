package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.*
import gg.grounds.cinematic.editor.*
import gg.grounds.scene.editor.paper.BuildWorldTarget
import java.nio.file.Path
import java.util.*
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.java.JavaPlugin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.*

class ActorEditingTest {
    @TempDir lateinit var folder: Path

    @Test
    fun editExportAndUndo() {
        val player = mock(Player::class.java)
        `when`(player.world).thenReturn(mock(org.bukkit.World::class.java))
        val pos = Location(null, 0.0, 65.0, 1.0)
        `when`(player.location).thenReturn(pos)
        val text = Messages(Locale.GERMAN)
        val world = WorldRoute(BuildWorldTarget(UUID.randomUUID(), folder))
        val session =
            Session(player, world, RouteView(mock(JavaPlugin::class.java), player, text), text)
        fun edit(input: String) = editActor(session, input.split(" "), RouteMenu(session) {})
        val eye = Vec3(0.0, 68.0, 0.0)
        world.edit(listOf("add")) { Point(eye, Vec3(2.0, 66.0, 1.0)) }
        world.edit(listOf("add")) { Point(Vec3(4.0, 68.0, 0.0), Vec3(2.0, 66.0, 1.0)) }
        world.editor.properties(0, 1.0, 4.0, Easing.CONSTANT, false)
        edit("guard add model guard")
        pos.x = 4.0
        edit("guard point 2 1 walk")
        edit("guard clip wave 3 2 true 1.5")
        edit("guard focus 0 1 head")
        edit("guard look 3 camera head 0.5")
        val draft = world.editor.draft
        assertEquals(3, actorGeometry(draft.stage).size)
        assertEquals(3.0, draft.stage.actors.single().end)
        assertThrows(IllegalArgumentException::class.java) { edit("guard clip unknown 0 2") }
        assertThrows(IllegalArgumentException::class.java) { edit("b add world missing") }
        assertSame(draft, world.editor.draft)
        world.assets.export("market", draft)
        val plan = world.assets.load("market")
        assertEquals(1.5, plan.stage.actors.single().clips.single().speed)
        assertEquals("camera", plan.stage.actors.single().gaze.single().target)
        edit("guard rename captain")
        assertEquals("captain", world.editor.draft.stage.focus.single().target)
        assertEquals(draft.nodes, world.editor.draft.nodes)
        world.edit(listOf("undo")) { error("capture") }
        edit("guard remove")
        assertTrue(world.editor.draft.stage.empty)
        world.edit(listOf("undo")) { error("capture") }
        assertSame(draft, world.editor.draft)
    }
}

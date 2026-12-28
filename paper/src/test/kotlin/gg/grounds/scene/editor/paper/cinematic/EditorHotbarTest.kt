package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Vec3
import java.util.Locale
import org.bukkit.Location
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class EditorHotbarTest {
    private val eye = Location(null, 0.0, 65.0, 0.0)
    private val near = Vec3(0.0, 65.0, 4.0)
    private val far = Vec3(0.1, 65.0, 10.0)

    @Test
    fun nearestVisibleNodeWinsRegardlessOfRouteOrder() {
        val points = listOf(far, near)
        assertEquals(1, pickNode(eye, points, points.toSet(), 48.0))
        assertEquals(0, pickNode(eye, points, setOf(far), 48.0))
        assertNull(pickNode(eye, points, points.toSet(), 3.0))
        assertNull(pickNode(eye, points, emptySet(), 48.0))
        assertEquals(1, pickNode(eye, points, setOf(near.copy(z = Math.nextUp(near.z))), 48.0))
    }

    @Test
    fun skipsEyePositionAndNodesBehindOrBesidePlayer() {
        val points = listOf(Vec3(0.0, 65.0, 0.0), Vec3(0.0, 65.0, -4.0), Vec3(2.0, 65.0, 4.0))
        assertNull(pickNode(eye, points, points.toSet(), 48.0))
    }

    @Test
    fun toolsRespectSelectionAndWrapAtEndpoints() {
        assertEquals(9, Tool.entries.size)
        assertEquals(listOf("select", "3"), Tool.SELECT.command(3, null, 2))
        assertEquals(listOf("select", "3"), Tool.PREVIOUS.command(3, 0, null))
        assertEquals(listOf("select", "1"), Tool.NEXT.command(3, 2, null))
        assertEquals(listOf("move", "2"), Tool.MOVE.command(3, 1, null))
        assertEquals(listOf("target", "3"), Tool.TARGET.command(3, 2, null))
        assertNull(Tool.PLAY.command(1, null, null))
        assertEquals(listOf("camera"), Tool.PLAY.command(2, null, null))
        for (tool in Tool.entries) {
            for (locale in listOf(Locale.GERMAN, Locale.ENGLISH)) assertTrue(
                Messages(locale)[tool.key].isNotBlank()
            )
            if (tool !in listOf(Tool.ADD, Tool.MENU)) assertNull(tool.command(0, null, null))
        }
    }
}

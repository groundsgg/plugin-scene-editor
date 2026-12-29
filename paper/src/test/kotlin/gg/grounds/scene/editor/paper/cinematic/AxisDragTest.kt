package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.asset.DraftFiles
import gg.grounds.cinematic.core.*
import gg.grounds.cinematic.editor.RouteEditor
import java.nio.file.Path
import org.bukkit.Location
import org.bukkit.util.Vector
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class AxisDragTest {
    private val point = Vec3(0.0, 65.0, 10.0)

    private fun eye(x: Double) = Location(null, 0.0, 65.0, 0.0).setDirection(Vector(x, 0.0, 10.0))

    @Test
    fun projectedHandleRespectsWallsAndRejectsParallelRays() {
        val hit = requireNotNull(Axis.X.project(eye(1.7), point))
        assertTrue(hit.hits(20.0))
        assertFalse(hit.hits(8.0))
        assertFalse(requireNotNull(Axis.X.project(eye(0.0), point)).hits(20.0))
        assertNull(Axis.Z.project(eye(0.0), point))
        assertEquals(Vec3(0.0, 66.0, 10.0), Axis.Y.shift(point, 1.0))
        assertEquals(Vec3(0.0, 65.0, 9.0), Axis.Z.shift(point, -1.0))
    }

    @Test
    fun draggingTargetDoesNotMoveCameraAndCanBeUndone(@TempDir dir: Path) {
        val editor = RouteEditor(DraftFiles(dir))
        val camera = Axis.X.shift(point, 2.0)
        editor.edit(listOf("add")) { Point(camera, point) }
        editor.properties(0, 3.0, 1.0, Easing.SMOOTHSTEP)
        val before = editor.draft
        val drag = AxisDrag(before, 0, Axis.X, 1.5, Handle.TARGET)
        assertTrue(drag.update(eye(2.5)))
        assertFalse(drag.update(eye(3.5)))
        assertSame(before, editor.draft)
        drag.commit(editor)
        assertEquals(
            Point(camera, Axis.X.shift(point, 1.0), 1.0),
            editor.draft.nodes.single().point,
        )
        assertEquals(before.nodes.single().outgoing, editor.draft.nodes.single().outgoing)
        assertEquals(0, editor.selected)
        editor.edit(listOf("undo")) { error("unexpected capture") }
        assertEquals(before.nodes, editor.draft.nodes)
    }

    @Test
    fun previewLeavesDraftIntactAndOneUndoRestoresTimingAndAim(@TempDir dir: Path) {
        val editor = RouteEditor(DraftFiles(dir))
        val target = Vec3(1.0, 67.0, 15.0)
        editor.edit(listOf("add")) { Point(point, target) }
        editor.edit(listOf("add")) { Point(Axis.X.shift(point, 3.0), target) }
        editor.properties(0, 4.0, 0.5, Easing.SMOOTHSTEP)
        val before = editor.draft
        val drag = AxisDrag(before, 0, Axis.X, 1.5)
        assertTrue(drag.update(eye(2.0)))
        assertTrue(drag.update(eye(2.51)))
        assertEquals(1.0, drag.amount)
        assertFalse(drag.update(eye(4.5)))
        assertSame(before, editor.draft)
        assertEquals(Axis.X.shift(point, 1.0), drag.preview.nodes.first().point.position)
        drag.commit(editor)
        assertEquals(drag.preview.nodes, editor.draft.nodes)
        assertEquals(target, editor.draft.nodes.first().point.lookAt)
        assertEquals(0.5, editor.draft.nodes.first().point.holdSeconds)
        assertEquals(before.nodes.first().outgoing, editor.draft.nodes.first().outgoing)
        editor.edit(listOf("undo")) { error("unexpected capture") }
        assertEquals(before.nodes, editor.draft.nodes)
    }
}

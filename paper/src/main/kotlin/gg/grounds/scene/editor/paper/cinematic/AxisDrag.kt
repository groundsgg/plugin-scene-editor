package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.CameraDraft
import gg.grounds.cinematic.editor.RouteEditor
import kotlin.math.round
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.util.Vector

internal enum class Axis(
    val material: Material,
    private val dx: Double,
    private val dy: Double,
    private val dz: Double,
) {
    X(Material.RED_CONCRETE, 1.0, 0.0, 0.0),
    Y(Material.LIME_CONCRETE, 0.0, 1.0, 0.0),
    Z(Material.BLUE_CONCRETE, 0.0, 0.0, 1.0);

    fun shift(p: Vec3, distance: Double) =
        Vec3(p.x + dx * distance, p.y + dy * distance, p.z + dz * distance)

    // Closest points on the view ray and the axis through the selected node.
    // Avoid unstable projections when looking straight down the axis.
    fun project(eye: Location, origin: Vec3): Projection? {
        val ray = eye.direction
        val axis = Vector(dx, dy, dz)
        val offset = Vector(origin.x - eye.x, origin.y - eye.y, origin.z - eye.z)
        val dot = ray.dot(axis)
        val denominator = 1.0 - dot * dot
        if (denominator < 0.015) return null
        val depth = (offset.dot(ray) - dot * offset.dot(axis)) / denominator
        if (depth !in 0.35..48.0) return null
        val along = depth * dot - offset.dot(axis)
        val gap = offset.add(axis.multiply(along)).subtract(ray.multiply(depth)).length()
        return Projection(along, depth, gap)
    }

    companion object {
        const val LENGTH = 1.8
    }
}

internal data class Projection(val along: Double, val depth: Double, val gap: Double) {
    fun hits(limit: Double) =
        depth < limit && along in 0.42..(Axis.LENGTH + 0.22) && gap < 0.16 + depth * 0.006
}

internal enum class Handle {
    CAMERA,
    TARGET;

    fun origin(point: gg.grounds.cinematic.core.Point) =
        if (this == TARGET) point.lookAt else point.position
}

internal class AxisDrag(
    private val original: CameraDraft,
    val index: Int,
    val axis: Axis,
    private val start: Double,
    val handle: Handle = Handle.CAMERA,
) {
    private val node = original.nodes[index]
    private val origin = handle.origin(node.point)
    var preview = original
        private set

    var amount = 0.0
        private set

    fun update(eye: Location): Boolean {
        val projection = axis.project(eye, origin) ?: return false
        val next = round((projection.along - start) * 20.0) / 20.0
        if (next == amount) return true
        if (kotlin.math.abs(next) > 32.0) return false
        val nodes = original.nodes.toMutableList()
        try {
            val moved = axis.shift(origin, next)
            val point =
                if (handle == Handle.TARGET) node.point.copy(lookAt = moved)
                else node.point.copy(position = moved)
            nodes[index] = node.copy(point = point)
            preview = original.withNodes(nodes)
        } catch (_: IllegalArgumentException) {
            return false
        }
        amount = next
        return true
    }

    // Only the final pose enters the editor's undo history.
    fun commit(editor: RouteEditor) {
        require(editor.draft === original && editor.selected == index)
        if (amount == 0.0) return
        if (handle == Handle.TARGET) editor.aim(index..index, preview.nodes[index].point.lookAt)
        else editor.edit(listOf("move", (index + 1).toString())) { preview.nodes[index].point }
    }
}

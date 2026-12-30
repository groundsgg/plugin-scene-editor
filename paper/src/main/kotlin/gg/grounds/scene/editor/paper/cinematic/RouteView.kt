package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.Beam
import gg.grounds.cinematic.editor.Kind
import gg.grounds.cinematic.editor.Label
import gg.grounds.cinematic.editor.RouteEditor
import gg.grounds.cinematic.editor.RoutePart
import gg.grounds.cinematic.editor.Tint
import gg.grounds.cinematic.editor.frustum
import gg.grounds.cinematic.editor.routeGeometry
import gg.grounds.cinematic.scene.CameraDraft
import gg.grounds.cinematic.scene.CueSound
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.*
import org.bukkit.plugin.java.JavaPlugin
import org.joml.Matrix4f
import org.joml.Vector3f

internal class RouteView(
    private val plugin: JavaPlugin,
    private val player: Player,
    private val messages: Messages,
) : AutoCloseable {
    val layers = Layer.entries.toMutableSet()
    private val guides = mutableListOf<BlockDisplay>()
    private val world = player.world
    private val displays = mutableMapOf<RoutePart, Display>()
    private var parts = emptyList<RoutePart>()
    private val handles = mutableMapOf<Beam, Axis>()
    private var rendered: CameraDraft? = null
    private var axes: Handle? = null
    private var active: Axis? = null
    private var dirty = true
    private var last: Location? = null
    private var marker: BlockDisplay? = null
    private var started: Long? = null

    fun changed() {
        dirty = true
        stop()
    }

    private fun wallDistance(): Double {
        val eye = player.eyeLocation
        return world
            .rayTraceBlocks(eye, eye.direction, 48.0, org.bukkit.FluidCollisionMode.NEVER, true)
            ?.hitPosition
            ?.distance(eye.toVector()) ?: 48.0
    }

    fun grab(editor: RouteEditor, handle: Handle): AxisDrag? {
        val index = editor.selected ?: return null
        if (dirty || axes != handle || rendered !== editor.draft) return null
        val origin = handle.origin(editor.draft.nodes[index].point)
        val eye = player.eyeLocation
        val limit = wallDistance()
        val (axis, hit) =
            handles.entries
                .mapNotNull { (beam, axis) ->
                    if (displays[beam]?.isTrackedBy(player) != true) return@mapNotNull null
                    val hit = axis.project(eye, origin) ?: return@mapNotNull null
                    if (hit.hits(limit)) axis to hit else null
                }
                .minByOrNull { it.second.gap } ?: return null
        return AxisDrag(editor.draft, index, axis, hit.along, handle)
    }

    data class Hit(val index: Int, val handle: Handle)

    fun pick(editor: RouteEditor): Hit? {
        if (dirty || !editor.visible) return null
        val eye = player.eyeLocation
        val limit = wallDistance()
        val visible =
            displays.entries
                .filter { (part, entity) ->
                    part is Beam && entity.isValid && entity.isTrackedBy(player)
                }
                .map { it.key.center }
                .toSet()
        val positions = editor.draft.nodes.map { it.point.position }.toMutableList()
        val selected = editor.selected
        if (selected != null) positions.add(editor.draft.nodes[selected].point.lookAt)
        val hit = pickNode(eye, positions, visible, limit) ?: return null
        return if (selected != null && hit == positions.lastIndex) Hit(selected, Handle.TARGET)
        else Hit(hit, Handle.CAMERA)
    }

    fun play() {
        started = System.nanoTime()
    }

    fun stop() {
        marker?.remove()
        marker = null
        started = null
    }

    fun clearGuide() {
        guides.forEach { it.remove() }
        guides.clear()
    }

    /** Move the eight private edges in place while the viewer flies around the shot. */
    fun guide(at: Location) {
        val towards = at.clone().add(at.direction)
        val lines = frustum(Vec3(at.x, at.y, at.z), Vec3(towards.x, towards.y, towards.z))
        if (guides.any { !it.isValid }) clearGuide()
        for ((i, edge) in lines.withIndex()) {
            val pos = edge.center.location()
            val entity =
                guides.getOrNull(i)
                    ?: display(pos, BlockDisplay::class.java) {
                            it.teleportDuration = 1
                            it.block = Material.GOLD_BLOCK.createBlockData()
                        }
                        .also { guides += it }
            if (entity.location.distanceSquared(pos) > 1e-10) entity.teleport(pos)
            entity.setTransformationMatrix(beamMatrix(edge))
        }
    }

    fun pickRole(editor: RouteEditor): String? {
        if (dirty || !editor.visible || Layer.ACTORS !in layers) return null
        val points =
            editor.draft.stage.actors.flatMap { actor ->
                actor.points.map { actor.id to actorHandle(it.position).center }
            }
        val visible =
            displays
                .filterValues { it.isValid && it.isTrackedBy(player) }
                .keys
                .map { it.center }
                .toSet()
        val index =
            pickNode(player.eyeLocation, points.map { it.second }, visible, wallDistance())
                ?: return null
        return points[index].first
    }

    override fun close() {
        clearGuide()
        stop()
        displays.values.forEach { it.remove() }
        displays.clear()
        handles.clear()
        rendered = null
        parts = emptyList()
        last = null
    }

    private fun Vec3.location() = Location(world, x, y, z)

    private fun nearby(location: Location, viewer: Location) =
        location.distanceSquared(viewer) < 48 * 48 &&
            world.isChunkLoaded(location.blockX shr 4, location.blockZ shr 4)

    private fun geometry(draft: CameraDraft, index: Int?): List<RoutePart> {
        val route =
            buildList<RoutePart> {
                addAll(routeGeometry(draft, index, Layer.PATH in layers, Layer.GAZE in layers))
                if (Layer.ACTORS in layers) addAll(actorGeometry(draft.stage))
                for (node in draft.nodes) {
                    val p = node.point.position
                    if (Layer.AUDIO in layers && node.cue.sound != CueSound.NONE)
                        add(
                            Beam(
                                Vec3(p.x - .33, p.y + .2, p.z),
                                Vec3(p.x - .33, p.y + .62, p.z),
                                .14,
                                Tint.DIAMOND_BLOCK,
                            )
                        )
                    if (Layer.EVENTS in layers && node.cue.scene?.event != null)
                        add(
                            Beam(
                                Vec3(p.x + .33, p.y + .2, p.z),
                                Vec3(p.x + .33, p.y + .62, p.z),
                                .14,
                                Tint.RED_CONCRETE,
                            )
                        )
                }
            }
        val handle = axes ?: return route
        if (index == null) return route
        if (
            handle == Handle.CAMERA && Layer.PATH !in layers ||
                handle == Handle.TARGET && Layer.GAZE !in layers
        )
            return route
        val p = handle.origin(draft.nodes[index].point)
        for (axis in Axis.entries) {
            val end = axis.shift(p, Axis.LENGTH)
            val width = if (axis == active) 0.115 else 0.075
            handles[Beam(axis.shift(p, 0.25), end, width, Tint.GOLD_BLOCK)] = axis
            handles[Beam(axis.shift(end, -0.13), axis.shift(end, 0.13), 0.26, Tint.GOLD_BLOCK)] =
                axis
        }
        // Keep the vertical handle clear of the normal arrival-time label.
        return handles.keys.toList() +
            route.filterNot {
                it is Label &&
                    (it.kind == Kind.SELECTED ||
                        (handle == Handle.TARGET && it.kind == Kind.TARGET))
            }
    }

    fun tick(editor: RouteEditor, handle: Handle? = null, drag: AxisDrag? = null) {
        val viewer = player.location
        val draft = drag?.preview ?: editor.draft
        val showAxes = handle?.takeIf {
            editor.visible && editor.selected != null && started == null
        }
        val redraw = dirty || rendered !== draft || axes != showAxes || active != drag?.axis
        if (redraw) {
            handles.clear()
            rendered = draft
            axes = showAxes
            active = drag?.axis
            parts = if (editor.visible) geometry(draft, editor.selected) else emptyList()
            dirty = false
        }
        if (
            redraw ||
                last?.let { it.distanceSquared(viewer) >= 1.0 } != false ||
                displays.values.any { !it.isValid }
        ) {
            last = viewer
            val wanted =
                parts
                    .filter { nearby(it.center.location(), viewer) }
                    .sortedBy {
                        if (handles.containsKey(it)) -1.0
                        else it.center.location().distanceSquared(viewer)
                    }
                    .take(256)
                    .toSet()
            // Reuse the private display entities during a drag. Stable geometry order
            // keeps unrelated sections from jumping between different displays.
            val reusable = ArrayDeque<BlockDisplay>()
            try {
                displays.entries.removeIf { (key, value) ->
                    if (key in wanted && value.isValid) false
                    else {
                        if (redraw && value is BlockDisplay && value.isValid) reusable.add(value)
                        else value.remove()
                        true
                    }
                }
                for (part in parts) if (part in wanted)
                    displays.getOrPut(part) {
                        if (part is Beam && reusable.isNotEmpty()) {
                            val entity = reusable.first()
                            configure(entity, part)
                            if (
                                entity.location.distanceSquared(part.center.location()) > 1e-12 &&
                                    !entity.teleport(part.center.location())
                            ) {
                                entity.remove()
                                reusable.removeFirst()
                                spawn(part)
                            } else reusable.removeFirst()
                        } else spawn(part)
                    }
            } finally {
                reusable.forEach { it.remove() }
            }
        }
        val start = started ?: return
        val elapsed = (System.nanoTime() - start) / 1e9
        val flight = editor.draft.flight ?: return stop()
        if (elapsed >= flight.duration) return stop()
        val at = flight.sample(elapsed).position.location()
        if (!nearby(at, viewer)) {
            marker?.remove()
            marker = null
        } else if (marker?.isValid != true) {
            marker =
                display(at, BlockDisplay::class.java) {
                    it.block = Material.ORANGE_CONCRETE.createBlockData()
                    it.glowColorOverride = org.bukkit.Color.ORANGE
                    it.isGlowing = true
                    it.setTransformationMatrix(
                        Matrix4f().scale(0.40f).translate(-0.5f, -0.5f, -0.5f)
                    )
                    it.teleportDuration = 2
                }
        } else marker?.teleport(at)
    }

    private fun <T : Display> display(at: Location, type: Class<T>, configure: (T) -> Unit): T {
        val entity =
            world.spawn(at, type) {
                it.isVisibleByDefault = false
                it.isPersistent = false
                it.brightness = Display.Brightness(15, 15)
                configure(it)
            }
        try {
            player.showEntity(plugin, entity)
        } catch (failure: RuntimeException) {
            entity.remove()
            throw failure
        }
        return entity
    }

    private fun configure(entity: BlockDisplay, beam: Beam) {
        val axis = handles[beam]
        val material = axis?.material ?: Material.valueOf(beam.tint.name)
        if (entity.block.material != material) entity.block = material.createBlockData()
        entity.isGlowing = axis != null && axis == active
        entity.setTransformationMatrix(beamMatrix(beam))
    }

    private fun spawn(part: RoutePart): Display =
        when (part) {
            is Beam ->
                display(part.center.location(), BlockDisplay::class.java) {
                    configure(it, part)
                }
            is Label ->
                display(part.center.location().add(0.0, 0.32, 0.0), TextDisplay::class.java) {
                    it.billboard = Display.Billboard.CENTER
                    it.text(Component.text(messages.label(part)))
                    it.setTransformationMatrix(Matrix4f().scale(1.28f))
                }
        }
}

internal fun beamMatrix(beam: Beam): Matrix4f {
    val axis =
        Vector3f(
            (beam.b.x - beam.a.x).toFloat(),
            (beam.b.y - beam.a.y).toFloat(),
            (beam.b.z - beam.a.z).toFloat(),
        )
    val width = beam.width.toFloat()
    val length = axis.length()
    require(length > 0)
    return Matrix4f()
        .rotateTowards(
            axis.normalize(),
            if (kotlin.math.abs(axis.y) > 0.99f) Vector3f(1f, 0f, 0f) else Vector3f(0f, 1f, 0f),
        )
        .scale(width, width, length + 0.12f * width)
        .translate(-0.5f, -0.5f, -0.5f)
}

// Give distant nodes a little more room under the crosshair, without selecting
// the node at the editor's own eye position or one behind a wall.
internal fun pickNode(eye: Location, points: List<Vec3>, visible: Set<Vec3>, limit: Double): Int? {
    val direction = eye.direction
    var best = limit
    var hit: Int? = null
    for ((i, point) in points.withIndex()) {
        // A cube center is reconstructed from its two endpoints and can differ
        // from the captured position by a few floating point units.
        if (
            point !in visible &&
                visible.none {
                    it.x == point.x && it.y == point.y && kotlin.math.abs(it.z - point.z) < 1e-7
                }
        )
            continue
        val offset = org.bukkit.util.Vector(point.x - eye.x, point.y - eye.y, point.z - eye.z)
        val depth = direction.dot(offset)
        if (depth < 0.35 || depth >= best) continue
        val radius = 0.32 + depth * 0.012
        if (offset.lengthSquared() - depth * depth <= radius * radius) {
            best = depth
            hit = i
        }
    }
    return hit
}

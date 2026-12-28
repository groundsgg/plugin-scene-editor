package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.*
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
    private val world = player.world
    private val displays = mutableMapOf<RoutePart, Display>()
    private var parts = emptyList<RoutePart>()
    private var dirty = true
    private var last: Location? = null
    private var marker: BlockDisplay? = null
    private var started: Long? = null

    fun changed() {
        dirty = true
        stop()
    }

    fun play() {
        started = System.nanoTime()
    }

    fun stop() {
        marker?.remove()
        marker = null
        started = null
    }

    override fun close() {
        stop()
        displays.values.forEach { it.remove() }
        displays.clear()
        parts = emptyList()
        last = null
    }

    private fun Vec3.location() = Location(world, x, y, z)

    private fun nearby(location: Location, viewer: Location) =
        location.distanceSquared(viewer) < 48 * 48 &&
            world.isChunkLoaded(location.blockX shr 4, location.blockZ shr 4)

    fun tick(editor: RouteEditor) {
        val viewer = player.location
        if (dirty) {
            close()
            if (editor.visible) parts = routeGeometry(editor.draft, editor.selected)
            dirty = false
        }
        if (
            last?.let { it.distanceSquared(viewer) >= 1.0 } != false ||
                displays.values.any { !it.isValid }
        ) {
            last = viewer
            val wanted =
                parts
                    .filter { nearby(it.center.location(), viewer) }
                    .sortedBy { it.center.location().distanceSquared(viewer) }
                    .take(256)
                    .toSet()
            displays.entries.removeIf { (key, value) ->
                if (key in wanted && value.isValid) false
                else {
                    value.remove()
                    true
                }
            }
            for (part in wanted) displays.getOrPut(part) { spawn(part) }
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

    private fun spawn(part: RoutePart): Display =
        when (part) {
            is Beam ->
                display(part.center.location(), BlockDisplay::class.java) {
                    it.block = Material.valueOf(part.tint.name).createBlockData()
                    it.setTransformationMatrix(beamMatrix(part))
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

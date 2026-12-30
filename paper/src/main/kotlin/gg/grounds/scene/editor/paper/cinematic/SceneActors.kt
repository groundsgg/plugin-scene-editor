package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.actor.Actor
import gg.grounds.cinematic.actor.ActorBinding
import gg.grounds.cinematic.actor.ActorSource
import gg.grounds.cinematic.actor.ClipPose
import gg.grounds.cinematic.actor.RootPose
import gg.grounds.cinematic.actor.Stage
import gg.grounds.cinematic.core.Pose
import gg.grounds.cinematic.core.Vec3
import gg.grounds.cinematic.editor.Beam
import gg.grounds.cinematic.editor.Tint
import gg.grounds.resourcepacks.catalog.GroundsAssetCatalog
import gg.grounds.resourcepacks.npc.NpcModel
import gg.grounds.resourcepacks.npc.NpcModels
import gg.grounds.scene.format.Npc
import java.util.UUID
import kotlin.math.*
import org.bukkit.*
import org.bukkit.entity.*
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.util.EulerAngle
import org.joml.Matrix4f

internal val actorModels by lazy {
    NpcModels.load(GroundsAssetCatalog.catalog).mapKeys { it.key.value }
}
internal val stockRoles = listOf("guard", "scout", "miner")

internal fun taggedCast(player: Player): Map<String, ArmorStand> {
    val roles =
        player.world
            .getNearbyEntities(player.location, 64.0, 64.0, 64.0)
            .filterIsInstance<ArmorStand>()
            .filter {
                player.canSee(it) && it.isValid && !it.isInsideVehicle && it.passengers.isEmpty()
            }
            .flatMap { stand ->
                stand.scoreboardTags
                    .filter { it.matches(Regex("cine[.][a-z0-9_-]{1,48}")) }
                    .map { it to stand }
            }
    return roles
        .groupBy({ it.first }, { it.second })
        .filterValues { it.size == 1 }
        .mapValues { it.value.single() }
}

internal val guardClips =
    mapOf(
        "walk" to .8,
        "run" to .48,
        "idle" to 3.0,
        "sneak" to 1.4,
        "fly" to 2.0,
        "wave" to 2.0,
        "talk" to 1.0,
    )

internal fun Npc.origin() = transform.position.let { Vec3(it.x, it.y, it.z) }

internal fun actorModel(actor: Actor, npcs: List<Npc>): NpcModel? {
    if (actor.source == ActorSource.MODEL && actor.reference in stockRoles) return null
    if (actor.source != ActorSource.MODEL && actor.reference.startsWith("cine.")) return null
    val key =
        if (actor.source == ActorSource.MODEL) actor.reference
        else requireNotNull(npcs.find { it.id.value == actor.reference }).body.value
    return requireNotNull(actorModels[key])
}

internal fun NpcModel.lengths() =
    animations.filterValues { it.length > 0 }.mapValues { it.value.length }

// Paper's editor renders one NPC per authorized viewer. A world lease drives those
// existing displays, including viewers joining mid-shot, without changing scene.json.
internal object WorldPerformances {
    private val current = mutableMapOf<Pair<UUID, String>, PaperRole>()

    fun claim(world: UUID, id: String, role: PaperRole) {
        require(current.putIfAbsent(world to id, role) == null)
    }

    fun release(world: UUID, id: String, role: PaperRole) {
        current.remove(world to id, role)
    }

    fun get(world: UUID, id: String) = current[world to id]
}

internal class PaperRole(
    private val plugin: JavaPlugin,
    private val viewer: Player,
    private val actor: Actor,
    private val model: NpcModel?,
    private val npc: Npc?,
    privateCopy: Boolean = false,
) : ActorBinding {
    private val world = viewer.world
    private val shared = !privateCopy && actor.source == ActorSource.WORLD
    private val stand =
        if (model == null && actor.source != ActorSource.MODEL)
            requireNotNull(taggedCast(viewer)[actor.reference])
        else null
    private val original = stand?.location
    private val originalPose = stand?.let {
        listOf(it.headPose, it.leftArmPose, it.rightArmPose, it.leftLegPose, it.rightLegPose)
    }
    private val leaseKey = stand?.uniqueId?.toString() ?: actor.reference
    private val displays = mutableListOf<ItemDisplay>()
    private var guard: ArmorStand? = null
    private var frame: Triple<RootPose, ClipPose, Pose>? = null
    override val clips = model?.lengths() ?: guardClips

    init {
        if (shared) {
            require(
                viewer.hasPermission(SAVE) && viewer.hasPermission("grounds.scene.cinematic.world")
            )
            WorldPerformances.claim(world.uid, leaseKey, this)
        }
    }

    override fun anchor(name: String, root: RootPose): Vec3? {
        val m = model ?: return null
        val scale = npc?.transform?.scale
        val p = root.position
        val bone = m.bones.firstOrNull { it.id.equals(name, true) }
        if (bone == null) {
            val y =
                when (name) {
                    "head" -> m.bounds.center.y + m.bounds.size.y * .36
                    "body" -> m.bounds.center.y
                    else -> return null
                }
            return Vec3(p.x, p.y + y * (scale?.y ?: 1.0), p.z)
        }
        val yaw = Math.toRadians(root.yaw)
        val x = bone.origin.x * (scale?.x ?: 1.0)
        val z = bone.origin.z * (scale?.z ?: 1.0)
        return Vec3(
            p.x - x * cos(yaw) + z * sin(yaw),
            p.y + bone.origin.y * (scale?.y ?: 1.0),
            p.z - x * sin(yaw) - z * cos(yaw),
        )
    }

    override fun render(root: RootPose, clip: ClipPose, head: Pose) {
        val at = location(root)
        require(world.isChunkLoaded(at.blockX shr 4, at.blockZ shr 4))
        frame = Triple(root, clip, head)
        if (shared) {
            require(
                viewer.hasPermission(SAVE) && viewer.hasPermission("grounds.scene.cinematic.world")
            )
            if (stand != null) renderGuard(at, root, clip, head)
            return
        }
        if (model == null) {
            renderGuard(at, root, clip, head)
            return
        }
        if (displays.isEmpty())
            for (part in model.parts) {
                val item = ItemStack(Material.PAPER)
                item.editMeta {
                    it.setItemModel(requireNotNull(NamespacedKey.fromString(part.model)))
                }
                val display =
                    world.spawn(at, ItemDisplay::class.java) {
                        it.isPersistent = false
                        it.isVisibleByDefault = false
                        it.itemDisplayTransform = ItemDisplay.ItemDisplayTransform.NONE
                        it.setItemStack(item)
                        it.teleportDuration = 1
                        it.interpolationDuration = 1
                    }
                displays.add(display)
                viewer.showEntity(plugin, display)
            }
        apply(displays)
    }

    private fun location(root: RootPose) = root.position.let { Location(world, it.x, it.y, it.z) }

    private fun angles(head: Pose, yaw: Double): Pair<Double, Double> {
        val x = head.lookAt.x - head.position.x
        val z = head.lookAt.z - head.position.z
        val pitch = atan2(head.position.y - head.lookAt.y, hypot(x, z))
        return Math.IEEEremainder(atan2(-x, z) - Math.toRadians(yaw), PI * 2)
            .coerceIn(-1.35, 1.35) to pitch.coerceIn(-1.25, 1.25)
    }

    fun apply(parts: List<ItemDisplay>): Boolean {
        val (root, clip, head) = frame ?: return false
        val m = requireNotNull(model)
        if (parts.size != m.parts.size) return false
        val at = location(root)
        val scale = npc?.transform?.scale
        val base = Matrix4f().rotateY((PI - Math.toRadians(root.yaw)).toFloat())
        if (scale != null) base.scale(scale.x.toFloat(), scale.y.toFloat(), scale.z.toFloat())
        val (yaw, pitch) = angles(head, root.yaw)
        val pivot = m.bones.firstOrNull { it.id.equals("head", true) }
        val aimed = Matrix4f(base)
        if (pivot != null) {
            val o = pivot.origin
            aimed
                .translate(o.x.toFloat(), o.y.toFloat(), o.z.toFloat())
                .rotateY(-yaw.toFloat())
                .rotateX(-pitch.toFloat())
                .translate(-o.x.toFloat(), -o.y.toFloat(), -o.z.toFloat())
        }
        m.itemDisplayPose(clip.clip, clip.seconds).forEachIndexed { i, pose ->
            val display = parts[i]
            if (!display.isValid) return false
            if (display.location.distanceSquared(at) > 1e-10) check(display.teleport(at))
            val local = Matrix4f().set(FloatArray(16) { pose.values[it].toFloat() }).transpose()
            var bone = m.parts[i].bone
            var headPart = false
            for (step in m.bones.indices) {
                if (bone == null) break
                if (bone == pivot?.id) {
                    headPart = true
                    break
                }
                bone = m.bones.firstOrNull { it.id == bone }?.parent
            }
            display.setTransformationMatrix(Matrix4f(if (headPart) aimed else base).mul(local))
            display.interpolationDelay = 0
        }
        return true
    }

    private fun renderGuard(at: Location, root: RootPose, clip: ClipPose, head: Pose) {
        at.yaw = root.yaw.toFloat()
        val g =
            (if (shared) requireNotNull(stand) else guard)
                ?: world
                    .spawn(at, ArmorStand::class.java) {
                        it.isVisibleByDefault = false
                        it.isPersistent = false
                        it.isInvulnerable = true
                        it.setGravity(false)
                        it.isMarker = true
                        it.setBasePlate(false)
                        it.setArms(true)
                        it.isVisible = false
                        it.equipment.setHelmet(ItemStack(Material.PLAYER_HEAD))
                        it.equipment.setChestplate(ItemStack(Material.IRON_CHESTPLATE))
                        it.equipment.setLeggings(ItemStack(Material.CHAINMAIL_LEGGINGS))
                        it.equipment.setBoots(ItemStack(Material.IRON_BOOTS))
                        it.equipment.setItemInMainHand(ItemStack(Material.GOLDEN_AXE))
                        if (actor.reference == "scout") {
                            it.equipment.setChestplate(ItemStack(Material.LEATHER_CHESTPLATE))
                            it.equipment.setItemInMainHand(ItemStack(Material.BOW))
                        } else if (actor.reference == "miner") {
                            it.equipment.setChestplate(ItemStack(Material.GOLDEN_CHESTPLATE))
                            it.equipment.setItemInMainHand(ItemStack(Material.IRON_PICKAXE))
                        }
                        if (stand != null) {
                            it.equipment.setArmorContents(stand.equipment.armorContents)
                            it.equipment.setItemInMainHand(stand.equipment.itemInMainHand)
                            it.equipment.setItemInOffHand(stand.equipment.itemInOffHand)
                            it.isSmall = stand.isSmall
                            it.isVisible = stand.isVisible
                            it.customName(stand.customName())
                        }
                    }
                    .also {
                        guard = it
                        viewer.showEntity(plugin, it)
                    }
        check(g.isValid && g.teleport(at))
        val (yaw, pitch) = angles(head, root.yaw)
        g.headPose = EulerAngle(pitch, yaw, 0.0)
        val u = clip.seconds / (guardClips[clip.clip] ?: 1.0)
        val stride =
            when (clip.clip) {
                "walk",
                "run",
                "sneak" -> sin(2 * PI * u) * .64
                else -> 0.0
            }
        g.leftLegPose = EulerAngle(stride, 0.0, 0.0)
        g.rightLegPose = EulerAngle(-stride, 0.0, 0.0)
        g.leftArmPose = EulerAngle(-stride, 0.0, -.08)
        val wave = if (clip.clip == "wave") min(1.0, min(u, 1 - u) * 6) else 0.0
        g.rightArmPose =
            EulerAngle(stride - .18 - wave * 1.83, 0.0, -.08 - wave * (.84 + .28 * sin(u * 6 * PI)))
    }

    override fun close() {
        if (shared)
            try {
                if (stand != null && stand.isValid && frame != null) {
                    val poses = requireNotNull(originalPose)
                    stand.headPose = poses[0]
                    stand.leftArmPose = poses[1]
                    stand.rightArmPose = poses[2]
                    stand.leftLegPose = poses[3]
                    stand.rightLegPose = poses[4]
                    check(stand.teleport(requireNotNull(original)))
                }
            } finally {
                WorldPerformances.release(world.uid, leaseKey, this)
            }
        guard?.remove()
        displays.forEach { it.remove() }
        displays.clear()
    }
}

internal fun actorHandle(p: Vec3) =
    Beam(Vec3(p.x, p.y + .14, p.z), Vec3(p.x, p.y + .47, p.z), .22, Tint.LIME_CONCRETE)

internal fun actorGeometry(stage: Stage): List<Beam> = buildList {
    for (actor in stage.actors) {
        for ((i, point) in actor.points.withIndex()) {
            val p = point.position
            val start = Vec3(p.x, p.y + .14, p.z)
            add(actorHandle(p))
            val next = actor.points.getOrNull(i + 1) ?: continue
            val end = next.position
            if (!point.cut)
                add(Beam(start, Vec3(end.x, end.y + .14, end.z), .075, Tint.LIME_CONCRETE))
        }
    }
}

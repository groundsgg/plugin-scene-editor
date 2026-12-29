package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.actor.Actor
import gg.grounds.cinematic.actor.ActorSource
import gg.grounds.cinematic.actor.ClipWindow
import gg.grounds.cinematic.actor.FocusKey
import gg.grounds.cinematic.actor.Motion
import gg.grounds.cinematic.actor.Stage
import gg.grounds.cinematic.actor.Waypoint
import gg.grounds.cinematic.core.*

internal fun editActor(s: Session, args: List<String>, menu: RouteMenu) {
    val stage = s.editor.draft.stage
    if (args.isEmpty()) {
        menu.actors()
        return
    }
    val id = args[0]
    val a = stage.actors.firstOrNull { it.id == id }
    if (args.size == 1) {
        menu.role(requireNotNull(a))
        return
    }
    val op = args[1]
    if (op in listOf("route", "animation", "gaze")) {
        menu.role(requireNotNull(a), op)
        return
    }
    val values = args.drop(2)
    fun num(index: Int, default: Double = 0.0) =
        values.getOrNull(index)?.replace(',', '.')?.toDoubleOrNull()
            ?: if (index >= values.size) default else throw IllegalArgumentException()
    fun str(index: Int) = requireNotNull(values.getOrNull(index))
    if (op == "rename") {
        val actor = requireNotNull(a)
        val newId = str(0)
        s.editor.renameActor(id, newId)
        s.view.changed()
        s.tell("actorUpdated", newId, actor.points.size, actor.clips.size)
        return
    }
    val pos = s.player.location
    val here = Vec3(pos.x, pos.y, pos.z)
    val yaw = pos.yaw.toDouble()
    var focus = stage.focus
    val next =
        if (op == "add") {
            require(a == null)
            val source = ActorSource.valueOf(str(0).uppercase())
            if (source == ActorSource.WORLD)
                require(
                    s.player.hasPermission(SAVE) &&
                        s.player.hasPermission("grounds.scene.cinematic.world")
                )
            val ref = str(1)
            val npc =
                if (source == ActorSource.MODEL || ref.startsWith("cine.")) null
                else requireNotNull(s.npcs.firstOrNull { it.id.value == ref })
            val stand =
                if (source != ActorSource.MODEL && npc == null)
                    requireNotNull(taggedCast(s.player)[ref]).location
                else null
            Actor(
                    id,
                    ref,
                    listOf(
                        Waypoint(
                            npc?.origin() ?: stand?.let { Vec3(it.x, it.y, it.z) } ?: here,
                            npc?.transform?.rotation?.yaw?.unaryMinus()
                                ?: stand?.yaw?.toDouble()
                                ?: yaw,
                        )
                    ),
                    source,
                )
                .also { actorModel(it, s.npcs) }
        } else {
            requireNotNull(a)
            val points = a.points.toMutableList()
            var clips = a.clips
            var gaze = a.gaze
            when (op) {
                "point",
                "move",
                "leg" -> {
                    val index = if (op == "point") points.lastIndex else str(0).toInt() - 1
                    val point = requireNotNull(points.getOrNull(index))
                    if (op == "move") points[index] = point.copy(position = here, yaw = yaw)
                    else {
                        val i = if (op == "point") 0 else 1
                        val mode = values.getOrNull(i + 2)?.uppercase() ?: "WALK"
                        val motion = if (mode == "CUT") Motion.WALK else Motion.valueOf(mode)
                        val custom = if (motion == Motion.CUSTOM) str(i + 3) else null
                        if (custom != null)
                            require(custom in (actorModel(a, s.npcs)?.lengths() ?: guardClips))
                        points[index] =
                            point.copy(
                                speed = num(i, 2.0),
                                hold = num(i + 1),
                                motion = motion,
                                custom = custom,
                                cut = mode == "CUT",
                            )
                        if (op == "point") points += Waypoint(here, yaw)
                    }
                }
                "pop" -> {
                    require(points.size > 1)
                    points.removeLast()
                }
                "clip" -> {
                    val name = str(0)
                    require(name in (actorModel(a, s.npcs)?.lengths() ?: guardClips))
                    val c =
                        ClipWindow(
                            num(1),
                            num(2),
                            name,
                            values.getOrNull(3)?.toBooleanStrict() ?: false,
                            num(4, 1.0),
                            num(5),
                        )
                    clips = (clips.filterNot { it.start == c.start } + c).sortedBy { it.start }
                }
                "focus",
                "look" -> {
                    val camera = op == "focus"
                    val k =
                        FocusKey(
                            num(0),
                            if (camera) id else str(1),
                            values.getOrNull(2) ?: "head",
                            if (camera) Vec3(num(3), num(4), num(5))
                            else Vec3(num(4), num(5), num(6)),
                            num(if (camera) 1 else 3),
                            values.getOrNull(if (camera) 6 else 7)?.let {
                                Easing.valueOf(it.uppercase())
                            } ?: Easing.SMOOTHSTEP,
                        )
                    fun add(keys: List<FocusKey>) =
                        (keys.filterNot { it.start == k.start } + k).sortedBy { it.start }
                    if (camera) focus = add(focus) else gaze = add(gaze)
                }
                "clear" ->
                    when (str(0)) {
                        "focus" -> focus = focus.filterNot { it.target == id }
                        "clips" -> clips = emptyList()
                        "look" -> gaze = emptyList()
                        else -> throw IllegalArgumentException()
                    }
                "remove" -> focus = focus.filterNot { it.target == id }
                else -> throw IllegalArgumentException()
            }
            if (op == "remove") null else Actor(id, a.reference, points, a.source, clips, gaze)
        }
    val roles =
        if (a == null) stage.actors + requireNotNull(next)
        else stage.actors.mapNotNull { if (it.id == id) next else it }
    s.editor.setStage(Stage(roles, focus))
    s.view.changed()
    s.tell("actorUpdated", id, next?.points?.size ?: 0, next?.clips?.size ?: 0)
}

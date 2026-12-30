package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.asset.CinematicFiles
import gg.grounds.cinematic.asset.DraftFiles
import gg.grounds.cinematic.asset.SceneStore
import gg.grounds.cinematic.core.*
import gg.grounds.cinematic.editor.RouteEditor
import gg.grounds.cinematic.editor.StudioFiles
import gg.grounds.cinematic.scene.CueEffects
import gg.grounds.cinematic.scene.CueSound
import gg.grounds.cinematic.scene.Grade
import gg.grounds.cinematic.scene.SceneCue
import gg.grounds.cinematic.scene.Sky
import gg.grounds.cinematic.scene.Transition
import gg.grounds.cinematic.validation.SceneError
import gg.grounds.scene.editor.paper.*
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.logging.Level
import net.kyori.adventure.text.Component
import org.bukkit.command.CommandExecutor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.event.*
import org.bukkit.event.player.*
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.plugin.java.JavaPlugin

internal const val EDIT = "grounds.scene.edit"
internal const val SAVE = "grounds.scene.save"

internal class WorldRoute(
    val target: BuildWorldTarget,
    private val owner: UUID? = null,
    private val studio: StudioFiles? = null,
) : AutoCloseable {
    private var lease: AutoCloseable? = null
    var readOnly = false
        private set

    fun checkpoint() {
        if (studio == null || owner == null || readOnly || checkpointed === editor.draft) return
        studio.checkpoint(owner, editor.draft)
        checkpointed = editor.draft
    }

    fun recover() {
        val snapshot = requireNotNull(studio).recover(requireNotNull(owner))
        editor.recover(snapshot)
        lease?.close()
        lease = null
        revision = null
        portable = null
        readOnly = false
        checkpointed = snapshot
    }

    override fun close() {
        try {
            checkpoint()
        } finally {
            lease?.close()
            lease = null
        }
    }

    private val directory = target.worldFolder.resolve("cinematics")
    private val files = DraftFiles(directory)
    private val scenes = SceneStore(directory.resolve("scenes"))
    private var portable: PortableScene? = null
    val dialogue
        get() = portable?.dialogue.orEmpty()

    val editingScene
        get() = portable != null

    val name
        get() = portable?.id ?: editor.name

    val assets = CinematicFiles(directory)
    var npcs: List<gg.grounds.scene.format.Npc> = emptyList()

    fun catalog() = StoryCatalog.read(target.worldFolder)

    fun drafts(): List<String> {
        require(!Files.isSymbolicLink(directory))
        if (!Files.isDirectory(directory)) return emptyList()
        return Files.list(directory).use { paths ->
            paths
                .filter {
                    Files.isRegularFile(it, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
                        it.fileName.toString().matches(Regex("[a-z0-9_-]{1,48}[.]json"))
                }
                .map { it.fileName.toString().removeSuffix(".json") }
                .sorted()
                .limit(256)
                .toList()
        }
    }

    fun story(id: String) = scenes.load(id).document

    private fun validate(scene: gg.grounds.cinematic.asset.SceneDocument) =
        catalog().validate(scene, npcs)

    private fun compose(args: List<String>) {
        require(args.size >= 5 && !Files.isSymbolicLink(directory) && !readOnly)
        val id = args[1]
        val borrowed = id == name && lease != null
        val claim = if (borrowed) lease else studio?.claim(id)
        if (studio != null && claim == null) throw Conflict()
        try {
            if (scenes.load(id).problem?.code != SceneError.NOT_FOUND) throw Conflict()
            val links =
                args.drop(5).associate { value ->
                    require('=' in value)
                    value.substringBefore('=') to value.substringAfter('=')
                }
            require(links.size == args.size - 5)
            val scene =
                PortableScene.compose(
                    id,
                    editor.draft,
                    args[2].replace(',', '.').toDouble(),
                    args[3],
                    args[4].takeUnless { it == "-" },
                    links,
                    files::load,
                )
            validate(scene)
            require(scenes.save(id, scene.toJson()).document != null)
        } finally {
            if (!borrowed) claim?.close()
        }
    }

    fun sequence(id: String) =
        scenes.load(id).let { result ->
            if (result.problem?.code == SceneError.NOT_FOUND) assets.load(id)
            else requireNotNull(result.document).plan
        }

    val editor = RouteEditor(files)
    private var checkpointed = editor.draft
    private var baseline = editor.draft
    val unsaved
        get() = editor.draft !== baseline

    private var revision: Pair<String, String>? = null

    fun edit(args: List<String>, capture: () -> Point) {
        val op = args.first()
        if (readOnly && op !in listOf("open", "load", "select", "overview", "show", "hide"))
            throw Conflict()
        if (op == "story") return compose(args)
        if (op in listOf("save", "load", "open", "export")) {
            require(
                (args.size == 2 || (op == "open" && args.size == 3)) &&
                    !Files.isSymbolicLink(directory)
            )
            val name = args[1]
            val same = name == this.name && lease != null
            val acquired = if (same) lease else studio?.claim(name)
            if (op in listOf("save", "export") && studio != null && acquired == null)
                throw Conflict()
            try {
                val current = portable
                when {
                    op == "open" -> {
                        val scene = PortableScene.open(scenes, name, args.getOrElse(2) { name })
                        val draft = scene.draft()
                        checkpoint()
                        editor.recover(draft)
                        portable = scene
                    }
                    op == "load" -> {
                        require(files.exists(name))
                        checkpoint()
                        editor.edit(args, capture)
                        portable = null
                    }
                    current != null -> {
                        require(name == current.id)
                        portable = current.save(scenes, editor.draft, ::validate)
                    }
                    op == "export" -> {
                        PortableScene.export(scenes, name, editor.draft, ::validate)
                        if (!same) acquired?.close()
                        return
                    }
                    else -> {
                        val seen = revision?.takeIf { it.first == name }?.second
                        if (files.exists(name)) {
                            if (seen == null || files.load(name).toJson() != seen) throw Conflict()
                        } else if (seen != null) throw Conflict()
                        editor.edit(args, capture)
                    }
                }
            } catch (e: Exception) {
                if (!same) acquired?.close()
                throw e
            }
            if (!same) lease?.close()
            lease = acquired
            readOnly = studio != null && acquired == null
            revision = if (portable == null) name to editor.draft.toJson() else null
            val hadChanges = unsaved
            baseline = editor.draft
            checkpointed = editor.draft
            if (op in listOf("save", "export") && owner != null && hadChanges)
                studio?.discard(owner)
            return
        }
        editor.edit(args, capture)
    }

    class Conflict : Exception()
}

internal class Session(
    val player: Player,
    val route: WorldRoute,
    val view: RouteView,
    val messages: Messages,
) {
    var npcs: List<gg.grounds.scene.format.Npc> = emptyList()
    var mix = Mix()
    var mode = StudioMode.CAMERA
    var actorId: String? = null
    var checkpointFailed = false
    var tools: EditorHotbar? = null
    var drag: AxisDrag? = null
    var showingAxes: Handle? = null
    var camera: CameraPreview? = null

    fun stopCamera() {
        val preview = camera ?: return
        camera = null
        view.changed()
        preview.close()
    }

    var generation = 0L
    val editor
        get() = route.editor

    fun capture(): Point {
        val eye = player.eyeLocation
        val look = eye.clone().add(eye.direction.multiply(5.0))
        return Point(Vec3(eye.x, eye.y, eye.z), Vec3(look.x, look.y, look.z))
    }

    fun tell(key: String, vararg values: Any) =
        player.sendActionBar(Component.text(messages.get(key, *values)))
}

internal fun JavaPlugin.installCinematics(
    service: gg.grounds.scene.editor.session.EditorSessionService
): AutoCloseable = Cinematics(this, service).also { it.register() }

internal class Cinematics(
    private val plugin: JavaPlugin,
    private val service: gg.grounds.scene.editor.session.EditorSessionService? = null,
    private val resolver: gg.grounds.scene.editor.paper.command.SceneWorldResolver =
        PaperSessionResolver(),
) : Listener, AutoCloseable {
    private var task: org.bukkit.scheduler.BukkitTask? = null
    private val packed = mutableSetOf<UUID>()
    private val sessions = mutableMapOf<UUID, Session>()

    fun register() {
        val command = requireNotNull(plugin.getCommand("cine"))
        command.setExecutor(
            CommandExecutor { sender, _, _, args ->
                execute(sender, args)
                true
            }
        )
        command.tabCompleter =
            org.bukkit.command.TabCompleter { _, _, _, args ->
                if (args.size == 1)
                    listOf(
                            "studio",
                            "mode",
                            "external",
                            "layer",
                            "layers",
                            "seek",
                            "step",
                            "loop",
                            "rate",
                            "mute",
                            "solo",
                            "mix",
                            "transport",
                            "undo",
                            "redo",
                            "recover",
                            "menu",
                            "actor",
                            "dialogue",
                            "story",
                            "add",
                            "play",
                            "camera",
                            "pan",
                            "track",
                            "sequence",
                            "export",
                            "pause",
                            "resume",
                            "jump",
                            "prev",
                            "next",
                            "stop",
                            "select",
                            "focus",
                            "timeline",
                            "effects",
                            "scene",
                            "properties",
                            "open",
                            "load",
                            "save",
                            "exit",
                        )
                        .filter { it.startsWith(args[0]) }
                else emptyList()
            }
        plugin.server.pluginManager.registerEvents(this, plugin)
        task =
            plugin.server.scheduler.runTaskTimer(
                plugin,
                Runnable {
                    for (s in sessions.values.toList()) {
                        if (!valid(s)) {
                            exit(s.player)
                            continue
                        }
                        try {
                            val tools =
                                s.tools
                                    ?: EditorHotbar(s.player, s.messages).also {
                                        it.install()
                                        s.tools = it
                                    }
                            if (s.player.ticksLived % 40 == 0) {
                                try {
                                    s.route.checkpoint()
                                    s.checkpointFailed = false
                                } catch (_: IOException) {
                                    if (!s.checkpointFailed) s.tell("autosaveFailed")
                                    s.checkpointFailed = true
                                } catch (_: IllegalArgumentException) {
                                    if (!s.checkpointFailed) s.tell("autosaveFailed")
                                    s.checkpointFailed = true
                                }
                            }
                            tools.switch(
                                s.mode,
                                s.camera?.external == true,
                                s.camera?.paused == true,
                            )
                            if (s.drag != null && s.drag?.handle != tools.handle) cancelDrag(s)
                            val delta = tools.takeWheel()
                            if (delta != 0 && s.camera?.choosing == true) s.camera?.scroll(delta)
                            val input = tools.tick()
                            if (input != null && (s.camera == null || s.camera?.external == true)) {
                                if (s.camera != null && input == Tool.MENU)
                                    action(s, listOf("transport"))
                                else if (s.camera != null && input == Tool.PLAY)
                                    action(
                                        s,
                                        listOf(if (s.camera?.paused == true) "resume" else "pause"),
                                    )
                                else if (
                                    s.camera != null && input in listOf(Tool.PREVIOUS, Tool.NEXT)
                                )
                                    action(
                                        s,
                                        listOf("step", if (input == Tool.PREVIOUS) "-1" else "1"),
                                    )
                                else if (s.camera == null || s.camera?.paused == true) use(s, input)
                            }
                            val camera = s.camera
                            if (camera != null) {
                                if (camera.external && s.player.ticksLived % 2 == 0)
                                    s.view.tick(s.editor)
                                when (camera.tick(System.nanoTime())) {
                                    CameraPreview.State.RUNNING -> Unit
                                    CameraPreview.State.FINISHED -> {
                                        s.stopCamera()
                                        s.camera = camera.successor()
                                    }
                                    CameraPreview.State.UNAVAILABLE -> {
                                        s.stopCamera()
                                        s.tell("range")
                                    }
                                }
                            } else if (s.player.ticksLived % 2 == 0) {
                                val axes =
                                    tools.handle?.takeIf {
                                        s.editor.visible && s.editor.selected != null
                                    }
                                val drag = s.drag
                                if (drag != null) {
                                    if (!drag.update(s.player.eyeLocation)) s.tell("axisInvalid")
                                    else s.tell("dragging", drag.axis.name, drag.amount)
                                } else if (axes != null && axes != s.showingAxes)
                                    s.tell(if (axes == Handle.TARGET) "targetAxes" else "axes")
                                s.showingAxes = axes
                                s.view.tick(s.editor, axes, drag)
                            }
                        } catch (error: Exception) {
                            exit(s.player)
                            s.tell("failed")
                            plugin.logger.log(
                                Level.WARNING,
                                "Cinematic preview failed (worldId=${s.route.target.worldId})",
                                error,
                            )
                        }
                    }
                },
                1L,
                1L,
            )
    }

    override fun close() {
        task?.cancel()
        task = null
        try {
            sessions.values.toList().forEach { exit(it.player) }
        } finally {
            HandlerList.unregisterAll(this)
        }
    }

    private fun canUse(sender: CommandSender) = sender is Player && sender.hasPermission(EDIT)

    private fun valid(s: Session) =
        s.player.isOnline && canUse(s.player) && resolver.resolve(s.player) == s.route.target

    internal fun execute(sender: CommandSender, args: Array<out String>) {
        val p = sender as? Player ?: return
        if (args.firstOrNull() == "exit") {
            exit(p)
            return
        }
        val target = resolver.resolve(p)
        if (target == null || !canUse(p)) {
            exit(p)
            p.sendMessage(Component.text(Messages(p.locale())["denied"]))
            return
        }
        if (sessions[p.uniqueId]?.route?.target != target) exit(p)
        val session =
            sessions.getOrPut(p.uniqueId) {
                val text = Messages(p.locale())
                Session(
                    p,
                    WorldRoute(
                        target,
                        p.uniqueId,
                        StudioFiles(
                            plugin.dataFolder
                                .toPath()
                                .resolve("studio")
                                .resolve(target.worldId.toString())
                        ),
                    ),
                    RouteView(plugin, p, text),
                    text,
                )
            }
        action(session, args.toList())
    }

    private fun cancelDrag(s: Session) {
        s.drag = null
        s.tell("axisCancelled")
    }

    private fun use(s: Session, tool: Tool) {
        if (s.mode == StudioMode.ACTOR && tool == Tool.SELECT) {
            val id = s.view.pickRole(s.editor)
            if (id != null) {
                action(s, listOf("actor", id))
                return
            }
        }
        val shortcut = s.mode.shortcut(tool)
        if (shortcut != null) {
            val role =
                s.editor.draft.stage.actors.firstOrNull { it.id == s.actorId }
                    ?: s.editor.draft.stage.actors.firstOrNull()
            val command =
                when (shortcut.command) {
                    "roleRoute",
                    "roleGaze",
                    "roleAdd" ->
                        if (role == null) listOf("actor")
                        else
                            listOf(
                                "actor",
                                role.id,
                                when (shortcut.command) {
                                    "roleRoute" -> "route"
                                    "roleGaze" -> "gaze"
                                    else -> "point"
                                },
                            )
                    else -> shortcut.command.split(" ")
                }
            action(s, command)
            return
        }
        val drag = s.drag
        if (drag != null) {
            if (tool != Tool.SELECT) {
                cancelDrag(s)
                return
            }
            if (!drag.update(s.player.eyeLocation)) {
                s.tell("axisInvalid")
                return
            }
            try {
                drag.commit(s.editor)
                s.drag = null
                s.view.changed()
                s.tell(
                    if (drag.handle == Handle.TARGET) "aimMoved" else "axisMoved",
                    drag.index + 1,
                    drag.axis.name,
                    drag.amount,
                )
            } catch (_: IllegalArgumentException) {
                s.tell("axisInvalid")
            }
            return
        }
        val handle = s.tools?.handle?.takeUnless { s.route.readOnly || s.camera != null }
        if (tool == Tool.SELECT && handle != null) {
            val grabbed = s.view.grab(s.editor, handle)
            if (grabbed != null) {
                s.generation++
                s.drag = grabbed
                return
            }
        }
        val editor = s.editor
        val hit = if (tool == Tool.SELECT) s.view.pick(editor) else null
        if (hit?.handle == Handle.TARGET) {
            action(s, listOf(if (handle == Handle.TARGET) "focus" else "targetAxes"))
            return
        }
        val command = tool.command(editor.draft.nodes.size, editor.selected, hit?.index)
        if (command != null) action(s, command)
        else
            s.tell(
                when (tool) {
                    Tool.SELECT -> "aim"
                    Tool.PLAY -> "needTwo"
                    Tool.PREVIOUS,
                    Tool.NEXT -> "needPoint"
                    else -> "needSelection"
                }
            )
    }

    private fun action(s: Session, args: List<String>) {
        if (sessions[s.player.uniqueId] !== s || !valid(s)) return
        val editor = s.editor
        s.generation++
        s.drag = null
        val before = editor.draft
        val oldMix = s.mix
        val preview = s.camera
        try {
            val control = args.firstOrNull()
            if (control in listOf("seek", "step", "loop", "rate", "transport")) {
                if (preview == null) {
                    s.tell("noPreview")
                    return
                }
                if (control == "transport") {
                    val nonce = s.generation
                    RouteMenu(s) { next -> if (s.generation == nonce) action(s, next) }
                        .transport(preview, args.getOrNull(1))
                } else preview.transport(args)
                return
            }
            if (control in listOf("pause", "resume", "prev", "next", "jump")) {
                val point =
                    if (control == "jump") {
                        require(args.size == 2)
                        args[1].toInt()
                    } else {
                        require(args.size == 1)
                        null
                    }
                val current = s.camera
                if (current != null) {
                    current.control(requireNotNull(control), point)
                    return
                }
                if (point == null) {
                    s.tell("noPreview")
                    return
                }
                require(point in 1..editor.draft.nodes.size)
            }
            if (s.route.readOnly && !readAction(args)) {
                s.tell("locked")
                return
            }
            if (
                control in
                    listOf(
                        "open",
                        "load",
                        "recover",
                        "stop",
                        "camera",
                        "external",
                        "sequence",
                        "jump",
                        "track",
                        "play",
                        "exit",
                    )
            )
                s.stopCamera()
            else if (preview != null && !preview.paused) preview.control("pause")
            s.npcs =
                service
                    ?.previewSnapshot(s.player.world.uid)
                    ?.document
                    ?.elements
                    ?.filterIsInstance<gg.grounds.scene.format.Npc>()
                    ?.filter { it.visible }
                    .orEmpty()
            s.route.npcs = s.npcs
            val nonceStudio = s.generation
            fun studioMenu() =
                RouteMenu(s) { next -> if (s.generation == nonceStudio) action(s, next) }
            when (val op = args.firstOrNull()) {
                "studio" -> {
                    studioMenu().studio()
                    return
                }
                "bindDialogue" -> {
                    studioMenu().bindings(args.getOrNull(1))
                    return
                }
                "dialogue" -> {
                    studioMenu().dialogue(args.getOrNull(1)?.toInt() ?: 0)
                    return
                }
                "layers" -> {
                    studioMenu().layers()
                    return
                }
                "mix" -> {
                    studioMenu().mix()
                    return
                }
                "mode" -> {
                    s.mode = StudioMode.valueOf(requireNotNull(args.getOrNull(1)).uppercase())
                    s.tools?.switch(s.mode, s.camera?.external == true, s.camera?.paused == true)
                    s.tell("mode" + s.mode.name)
                    return
                }
                "layer" -> {
                    val layer = Layer.valueOf(requireNotNull(args.getOrNull(1)).uppercase())
                    if (!s.view.layers.add(layer)) s.view.layers.remove(layer)
                    s.view.changed()
                    if (args.size > 2) studioMenu().layers()
                    return
                }
                "solo",
                "mute" -> {
                    val value = requireNotNull(args.getOrNull(1))
                    val track = if (value == "off") null else Track.valueOf(value.uppercase())
                    s.mix =
                        if (op == "mute") s.mix.toggle(requireNotNull(track))
                        else s.mix.copy(solo = track?.takeUnless { it == s.mix.solo })
                    if (args.size > 2) studioMenu().mix()
                    else if (track != null)
                        s.tell(
                            if (s.mix.enabled(track)) "enabled" else "disabled",
                            s.messages["track" + track.name],
                        )
                    return
                }
                "recover" -> {
                    if (s.route.unsaved) {
                        s.tell("protectDraft")
                        return
                    }
                    try {
                        s.route.recover()
                    } catch (_: IllegalArgumentException) {
                        s.tell("noRecovery")
                        return
                    }
                    s.view.changed()
                    s.tell("recovered")
                    return
                }
                null,
                "menu",
                "properties" -> {
                    val nonce = s.generation
                    RouteMenu(s) { next ->
                            if (s.generation == nonce) action(s, next)
                        }
                        .show(op == "properties")
                    return
                }
                "exit" -> {
                    exit(s.player)
                    return
                }
                "timeline",
                "cue",
                "effects",
                "scene",
                "timing" -> {
                    val index = if (args.size == 1) editor.selected ?: 0 else args[1].toInt() - 1
                    require(index in editor.draft.nodes.indices)
                    val nonce = s.generation
                    val menu = RouteMenu(s) { next -> if (s.generation == nonce) action(s, next) }
                    when (op) {
                        "timeline" -> menu.timeline(index)
                        "cue" -> menu.cue(index)
                        "effects" -> menu.effects(index)
                        "scene" -> menu.scene(index)
                        else -> {
                            s.route.edit(listOf("select", (index + 1).toString()), s::capture)
                            s.view.changed()
                            menu.show(true, returnToTimeline = true)
                        }
                    }
                    return
                }
                "applyFx" -> {
                    require(args.size == 7)
                    val index = args[1].toInt() - 1
                    val node = requireNotNull(editor.draft.nodes.getOrNull(index))
                    fun layer(value: String) = if (value == "keep") null else value.toInt()
                    val effects =
                        CueEffects(args[3].toInt(), args[4].toInt(), layer(args[5]), layer(args[6]))
                    editor.timeline(
                        index,
                        node.cue.copy(transition = Transition.valueOf(args[2]), effects = effects),
                        node.outgoing.cut,
                    )
                    s.view.changed()
                    action(s, listOf("timeline", args[1]))
                    return
                }
                "applyScene" -> {
                    require(args.size == 7)
                    val index = args[1].toInt() - 1
                    val node = requireNotNull(editor.draft.nodes.getOrNull(index))
                    editor.timeline(
                        index,
                        node.cue.copy(scene = sceneSettings(args.drop(2))),
                        node.outgoing.cut,
                    )
                    s.view.changed()
                    action(s, listOf("timeline", args[1]))
                    return
                }
                "cueScene",
                "cueFx",
                "applyCue" -> {
                    require(args.size == 6)
                    val index = args[1].toInt() - 1
                    val node = requireNotNull(editor.draft.nodes.getOrNull(index))
                    val cue =
                        node.cue.copy(
                            caption = args[2].trim(),
                            sound = CueSound.valueOf(args[3]),
                            grade = Grade.valueOf(args[4]),
                            transition = Transition.valueOf(args[5]),
                        )
                    editor.timeline(index, cue, node.outgoing.cut)
                    s.view.changed()
                    val next =
                        when (op) {
                            "cueFx" -> "effects"
                            "cueScene" -> "scene"
                            else -> "timeline"
                        }
                    action(s, listOf(next, args[1]))
                    return
                }
                "focus" -> {
                    val index = requireNotNull(editor.selected)
                    val nonce = s.generation
                    RouteMenu(s) { next -> if (s.generation == nonce) action(s, next) }.focus(index)
                    return
                }
                "targetAxes" -> {
                    requireNotNull(editor.selected)
                    s.tools?.selectTarget()
                    s.tell("targetAxes")
                    return
                }
                "shareTarget" -> {
                    require(args.size == 3)
                    val source = requireNotNull(editor.selected)
                    val first = args[1].trim().toInt()
                    val last = args[2].trim().toInt()
                    require(first in 1..last && last <= editor.draft.nodes.size)
                    val before = editor.draft
                    editor.aim((first - 1)..(last - 1), before.nodes[source].point.lookAt)
                    if (before === editor.draft) {
                        s.tell("sameTarget")
                        return
                    }
                    s.view.changed()
                    s.tell("sharedTarget", first, last)
                    return
                }
                "pan",
                "panPage" -> {
                    requireNotNull(editor.draft.flight)
                    if (op == "pan" && args.size > 1) {
                        try {
                            s.route.edit(args, s::capture)
                        } catch (_: IllegalArgumentException) {
                            s.tell("panInvalid", requireNotNull(editor.draft.flight).duration)
                            return
                        }
                        s.view.changed()
                        s.tell("panUpdated", s.messages.panCount(editor.draft.pan?.keys?.size ?: 0))
                    } else {
                        val page = args.getOrNull(1)?.toInt() ?: 0
                        val nonce = s.generation
                        RouteMenu(s) { next -> if (s.generation == nonce) action(s, next) }
                            .pan(page)
                    }
                    return
                }
                "actor" -> {
                    val nonce = s.generation
                    val menu = RouteMenu(s) { next -> if (s.generation == nonce) action(s, next) }
                    try {
                        editActor(s, args.drop(1), menu)
                        args.getOrNull(1)?.let {
                            s.actorId = if (args.getOrNull(2) == "rename") args.getOrNull(3) else it
                        }
                    } catch (_: IllegalArgumentException) {
                        s.tell("actorInvalid")
                    }
                    return
                }
                "lenses" -> {
                    val nonce = s.generation
                    RouteMenu(s) { next -> if (s.generation == nonce) action(s, next) }
                        .camera(s.player.uniqueId in packed)
                    return
                }
                "jump",
                "sequence",
                "external",
                "track",
                "camera" -> {
                    val story =
                        if (op == "sequence" && args.size == 2)
                            s.route.story(args[1])?.let {
                                val catalog = s.route.catalog()
                                catalog.validate(it, s.npcs)
                                StoryPreview(
                                    s.player,
                                    it,
                                    catalog,
                                    s.mix,
                                    s.player.uniqueId in packed,
                                )
                            }
                        else null
                    val plan =
                        story?.plan
                            ?: if (op == "sequence") {
                                require(args.size == 2)
                                try {
                                    s.route.sequence(args[1])
                                } catch (_: IllegalArgumentException) {
                                    s.tell("sequenceInvalid")
                                    return
                                }
                            } else editor.draft.compile()
                    val target =
                        if (op == "track") {
                            require(args.size == 1)
                            val entity =
                                s.player.getTargetEntity(48) as? org.bukkit.entity.LivingEntity
                            if (
                                entity == null ||
                                    !s.player.canSee(entity) ||
                                    !s.player.hasLineOfSight(entity)
                            ) {
                                s.tell("trackMissing")
                                return
                            }
                            entity
                        } else null
                    val filter =
                        when {
                            op == "camera" && args.size == 2 -> args[1]
                            preview?.editable == true &&
                                ((op == "external" && !preview.external) ||
                                    (op == "camera" && preview.external)) ->
                                preview.bookmark().filter
                            else -> null
                        }
                    require(args.size <= 2 && (filter == null || filter in filters))
                    if (filter != null && s.player.uniqueId !in packed) {
                        s.tell("pack")
                        return
                    }
                    if (op != "external") s.view.close() else s.view.changed()
                    s.player.sendActionBar(Component.empty())
                    s.camera =
                        CameraPreview(
                            plugin,
                            s.player,
                            plan,
                            filter,
                            s.player.uniqueId in packed,
                            target,
                            s.messages,
                            s.npcs,
                            if (op == "external") s.view else null,
                            s.mix,
                            s.route.readOnly,
                            op != "sequence" && op != "track",
                            story,
                        )
                    if (op == "jump" || op == "external" || op == "camera") {
                        if (preview?.editable == true && op != "jump" && args.size == 1) {
                            s.camera?.restore(preview.bookmark())
                            if (!preview.paused) s.camera?.control("resume")
                        }
                    }
                    if (op == "jump") s.camera?.control("jump", args[1].toInt())
                    return
                }
                "play" -> {
                    require(editor.draft.flight != null)
                    if (!editor.visible) {
                        s.route.edit(listOf("show"), s::capture)
                        s.view.changed()
                    }
                    s.view.tick(editor)
                    s.view.play()
                    s.tell("playing")
                    return
                }
                "stop" -> {
                    s.view.stop()
                    s.tell("stopped")
                    return
                }
                "applyTiming",
                "apply" -> {
                    require(args.size == 4)
                    val index = requireNotNull(editor.selected)
                    val speed = args[1].replace(',', '.').toDouble()
                    val hold = args[2].replace(',', '.').toDouble()
                    val cut = args[3] == "CUT"
                    val ease =
                        if (cut) editor.draft.nodes[index].outgoing.easing
                        else Easing.valueOf(args[3])
                    editor.properties(index, speed, hold, ease, cut)
                    if (op == "applyTiming") {
                        s.view.changed()
                        action(s, listOf("timeline", (index + 1).toString()))
                        return
                    }
                }
                else -> {
                    if (op in listOf("save", "export", "story") && !s.player.hasPermission(SAVE)) {
                        s.tell("saveDenied")
                        return
                    }
                    s.route.edit(args, s::capture)
                }
            }
            s.view.changed()
            when (args.first()) {
                "save" -> s.tell(if (s.route.editingScene) "exported" else "saved", args[1])
                "export",
                "story" -> s.tell("exported", args[1])
                "open",
                "load" -> s.tell(if (s.route.readOnly) "readOnly" else "loaded", args[1])
                "select" -> s.tell("picked", args[1])
                else ->
                    if (editor.draft.nodes.size == 1) s.tell("single")
                    else
                        s.tell(
                            "status",
                            editor.draft.nodes.size,
                            editor.draft.flight?.duration ?: 0.0,
                        )
            }
        } catch (error: StoryProblem) {
            s.tell("storyProblem", error.pointer)
        } catch (error: WorldRoute.Conflict) {
            s.tell(if (s.route.editingScene) "sceneConflict" else "conflict")
        } catch (error: IllegalArgumentException) {
            s.tell(
                if (
                    args.firstOrNull() in listOf("open", "export") ||
                        (args.firstOrNull() == "save" && s.route.editingScene)
                )
                    "invalidScene"
                else "invalid"
            )
        } catch (error: IOException) {
            s.tell("io")
        } finally {
            if (
                preview != null &&
                    preview === s.camera &&
                    (before !== editor.draft || oldMix != s.mix)
            ) {
                val mark = preview.bookmark()
                s.stopCamera()
                if (preview.editable && editor.draft.flight != null) {
                    try {
                        s.camera =
                            CameraPreview(
                                plugin,
                                s.player,
                                editor.draft.compile(),
                                mark.filter,
                                s.player.uniqueId in packed,
                                null,
                                s.messages,
                                s.npcs,
                                if (mark.external) s.view else null,
                                s.mix,
                                s.route.readOnly,
                            )
                        s.camera?.restore(mark)
                    } catch (_: IllegalArgumentException) {
                        s.stopCamera()
                        s.tell("sequenceInvalid")
                    }
                }
            }
        }
    }

    private fun exit(player: Player) {
        val session = sessions.remove(player.uniqueId) ?: return
        try {
            session.stopCamera()
            session.view.close()
        } finally {
            try {
                session.tools?.close()
            } finally {
                try {
                    session.route.close()
                } catch (e: Exception) {
                    if (player.isOnline)
                        player.sendMessage(Component.text(session.messages["autosaveFailed"]))
                    plugin.logger.log(
                        Level.WARNING,
                        "Studio checkpoint failed (worldId=${session.route.target.worldId}, playerId=${player.uniqueId})",
                        e,
                    )
                }
            }
        }
        if (player.isOnline) session.tell("closed")
    }

    @EventHandler(ignoreCancelled = true)
    fun swap(event: PlayerSwapHandItemsEvent) {
        val session = sessions[event.player.uniqueId] ?: return
        if (!valid(session)) return
        event.isCancelled = true
        action(session, if (session.camera != null) listOf("stop") else emptyList())
    }

    @EventHandler
    fun quit(event: PlayerQuitEvent) {
        packed.remove(event.player.uniqueId)
        exit(event.player)
    }

    @EventHandler
    fun joined(event: PlayerJoinEvent) {
        val url = System.getProperty("cinematic.packUrl") ?: return
        val hash = System.getProperty("cinematic.packSha1") ?: return
        val player = event.player
        if (canUse(player) && hash.matches(Regex("[a-fA-F0-9]{40}"))) {
            player.addResourcePack(
                cinematicPackId,
                url,
                java.util.HexFormat.of().parseHex(hash),
                null,
                false,
            )
        }
    }

    @EventHandler
    fun pack(event: PlayerResourcePackStatusEvent) {
        if (event.id != cinematicPackId) return
        val id = event.player.uniqueId
        if (event.status == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) packed.add(id)
        else if (packed.remove(id)) sessions[id]?.stopCamera()
    }

    @EventHandler
    fun input(event: PlayerInputEvent) {
        val session = sessions[event.player.uniqueId] ?: return
        if (session.camera?.external == true) return
        if (event.input.isSneak) session.stopCamera() else session.camera?.input(event.input)
    }

    @EventHandler(ignoreCancelled = true)
    fun move(event: PlayerMoveEvent) {
        if (event is PlayerTeleportEvent) return
        if (
            sessions[event.player.uniqueId]?.camera?.external == false && event.hasChangedPosition()
        )
            event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.LOWEST)
    fun interact(event: PlayerInteractEvent) {
        val session = sessions[event.player.uniqueId] ?: return
        if (event.action == org.bukkit.event.block.Action.PHYSICAL) return
        event.isCancelled = true
        if (
            event.action == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK && session.camera == null
        )
            use(session, Tool.SELECT)
    }

    @EventHandler
    fun entity(event: PlayerInteractEntityEvent) {
        if (event.player.uniqueId in sessions) event.isCancelled = true
    }

    @EventHandler
    fun drop(event: PlayerDropItemEvent) {
        if (event.player.uniqueId in sessions) event.isCancelled = true
    }

    @EventHandler
    fun inventory(event: org.bukkit.event.inventory.InventoryClickEvent) {
        if (event.whoClicked.uniqueId in sessions) event.isCancelled = true
    }

    @EventHandler
    fun drag(event: org.bukkit.event.inventory.InventoryDragEvent) {
        if (event.whoClicked.uniqueId in sessions) event.isCancelled = true
    }

    @EventHandler fun change(event: PlayerChangedWorldEvent) = exit(event.player)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(event: WorldUnloadEvent) {
        sessions.values
            .filter { it.route.target.worldId == event.world.uid }
            .forEach { exit(it.player) }
    }
}

internal fun sceneSettings(fields: List<String>): SceneCue? {
    require(fields.size == 5)
    val (time, sky, intensity, duration, marker) = fields
    val shake = intensity.takeIf { it.isNotBlank() }?.replace(',', '.')?.toDouble()
    val scene =
        SceneCue(
            time.takeIf { it.isNotBlank() }?.toInt(),
            when (sky) {
                "KEEP" -> null
                "SUN" -> Sky.CLEAR
                else -> Sky.valueOf(sky)
            },
            shake,
            if (shake == null || duration.isBlank()) 1.0 else duration.replace(',', '.').toDouble(),
            marker.takeIf { it.isNotBlank() },
        )
    return scene.takeUnless { it == SceneCue() }
}

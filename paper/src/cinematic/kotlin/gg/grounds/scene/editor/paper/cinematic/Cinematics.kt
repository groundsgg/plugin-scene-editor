package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.*
import gg.grounds.cinematic.editor.*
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

internal class WorldRoute(val target: BuildWorldTarget) {
    private val directory = target.worldFolder.resolve("cinematics")
    private val files = DraftFiles(directory)
    val editor = RouteEditor(files)
    private var revision: Pair<String, List<CameraNode>>? = null

    fun edit(args: List<String>, capture: () -> Point) {
        val op = args.first()
        if (op == "save" || op == "load") {
            require(args.size == 2 && !Files.isSymbolicLink(directory))
            val name = args[1]
            if (op == "save") {
                val seen = revision?.takeIf { it.first == name }?.second
                if (files.exists(name)) {
                    if (seen == null || files.load(name).nodes != seen) throw Conflict()
                } else if (seen != null) throw Conflict()
            }
        }
        editor.edit(args, capture)
        if (op == "save" || op == "load") revision = args[1] to editor.draft.nodes
    }

    class Conflict : Exception()
}

internal class Session(
    val player: Player,
    val route: WorldRoute,
    val view: RouteView,
    val messages: Messages,
) {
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

internal fun JavaPlugin.installCinematics(): AutoCloseable = Cinematics(this).also { it.register() }

internal class Cinematics(
    private val plugin: JavaPlugin,
    private val resolver: gg.grounds.scene.editor.paper.command.SceneWorldResolver =
        PaperSessionResolver(),
) : Listener, AutoCloseable {
    private var task: org.bukkit.scheduler.BukkitTask? = null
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
                            "menu",
                            "add",
                            "play",
                            "stop",
                            "select",
                            "properties",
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
                            s.view.tick(s.editor)
                        } catch (error: RuntimeException) {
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
                2L,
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
                Session(p, WorldRoute(target), RouteView(plugin, p, text), text)
            }
        action(session, args.toList())
    }

    private fun action(s: Session, args: List<String>) {
        if (sessions[s.player.uniqueId] !== s || !valid(s)) return
        val editor = s.editor
        s.generation++
        try {
            when (val op = args.firstOrNull()) {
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
                "apply" -> {
                    require(args.size == 4)
                    val index = requireNotNull(editor.selected)
                    val speed = args[1].replace(',', '.').toDouble()
                    val hold = args[2].replace(',', '.').toDouble()
                    val ease = Easing.valueOf(args[3])
                    editor.properties(index, speed, hold, ease)
                }
                else -> {
                    if (op == "save" && !s.player.hasPermission(SAVE)) {
                        s.tell("saveDenied")
                        return
                    }
                    s.route.edit(args, s::capture)
                }
            }
            s.view.changed()
            when (args.first()) {
                "save" -> s.tell("saved", args[1])
                "load" -> s.tell("loaded", args[1])
                else ->
                    if (editor.draft.nodes.size == 1) s.tell("single")
                    else
                        s.tell(
                            "status",
                            editor.draft.nodes.size,
                            editor.draft.flight?.duration ?: 0.0,
                        )
            }
        } catch (error: WorldRoute.Conflict) {
            s.tell("conflict")
        } catch (error: IllegalArgumentException) {
            s.tell("invalid")
        } catch (error: IOException) {
            s.tell("io")
        }
    }

    private fun exit(player: Player) {
        val session = sessions.remove(player.uniqueId) ?: return
        session.view.close()
        if (player.isOnline) session.tell("closed")
    }

    @EventHandler(ignoreCancelled = true)
    fun swap(event: PlayerSwapHandItemsEvent) {
        val session = sessions[event.player.uniqueId] ?: return
        if (!valid(session)) return
        event.isCancelled = true
        action(session, emptyList())
    }

    @EventHandler fun quit(event: PlayerQuitEvent) = exit(event.player)

    @EventHandler fun change(event: PlayerChangedWorldEvent) = exit(event.player)

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun unload(event: WorldUnloadEvent) {
        sessions.values
            .filter { it.route.target.worldId == event.world.uid }
            .forEach { exit(it.player) }
    }
}

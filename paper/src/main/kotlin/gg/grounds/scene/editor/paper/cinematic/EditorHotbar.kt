package gg.grounds.scene.editor.paper.cinematic

import io.netty.channel.Channel
import io.netty.channel.ChannelDuplexHandler
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelPromise
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

internal enum class Tool(val icon: Material, val key: String) {
    ADD(Material.AMETHYST_SHARD, "add"),
    SELECT(Material.SPECTRAL_ARROW, "pick"),
    MOVE(Material.STICK, "move"),
    TARGET(Material.ENDER_EYE, "target"),
    SETTINGS(Material.BOOK, "properties"),
    PREVIOUS(Material.ARROW, "previous"),
    NEXT(Material.TIPPED_ARROW, "next"),
    PLAY(Material.LIME_DYE, "camera"),
    MENU(Material.COMPASS, "menu"),
}

internal fun Tool.command(count: Int, selected: Int?, hit: Int?): List<String>? {
    val number = selected?.plus(1)?.toString()
    return when (this) {
        Tool.ADD -> listOf("add")
        Tool.SELECT -> hit?.let { listOf("select", (it + 1).toString()) }
        Tool.MOVE -> number?.let { listOf("move", it) }
        Tool.TARGET -> number?.let { listOf("target", it) }
        Tool.SETTINGS -> number?.let { listOf("properties") }
        Tool.PREVIOUS ->
            if (count > 0) listOf("select", (((selected ?: 0) + count - 1) % count + 1).toString())
            else null
        Tool.NEXT ->
            if (count > 0) listOf("select", (((selected ?: -1) + 1) % count + 1).toString())
            else null
        Tool.PLAY -> if (count >= 2) listOf("camera") else null
        Tool.MENU -> listOf("menu")
    }
}

// Paper skips right-click-air events for empty server slots. Read only the virtual
// controls on the connection thread. The editor consumes input on the server tick.
internal class EditorHotbar(private val player: Player, private val messages: Messages) :
    ChannelDuplexHandler(), AutoCloseable {
    private val playerHandle = player.javaClass.getMethod("getHandle").invoke(player)
    private val listener = playerHandle.javaClass.getField("connection").get(playerHandle)
    private val connection = listener.javaClass.getField("connection").get(listener)
    private val pipeline =
        (connection.javaClass.getField("channel").get(connection) as Channel).pipeline()
    private val send =
        listener.javaClass.getMethod("send", Class.forName("net.minecraft.network.protocol.Packet"))
    private val ack =
        listener.javaClass.getMethod("ackBlockChangesUpTo", Int::class.javaPrimitiveType)

    private fun packet(name: String) =
        Class.forName("net.minecraft.network.protocol.game.${name}Packet")

    private val held = packet("ClientboundSetHeldSlot").getConstructor(Int::class.javaPrimitiveType)
    private val readSlot = packet("ServerboundSetCarriedItem").getMethod("getSlot")
    private val playerAction = packet("ServerboundPlayerAction").getMethod("getAction")
    private var mode = StudioMode.CAMERA

    private var external = false
    private var paused = false

    fun switch(next: StudioMode, outside: Boolean, holding: Boolean) {
        if (next == mode && external == outside && paused == holding) return
        external = outside
        paused = holding
        mode = next
        pending.set(-1)
        items = packets()
        dirty.set(true)
    }

    private var items = packets()

    private fun packets() = run {
        val copy =
            Class.forName("org.bukkit.craftbukkit.inventory.CraftItemStack")
                .getMethod("asNMSCopy", ItemStack::class.java)
        val slot =
            packet("ClientboundSetPlayerInventory")
                .getConstructor(Int::class.javaPrimitiveType, copy.returnType)
        Tool.entries.mapIndexed { i, tool ->
            val shortcut =
                if (!external) mode.shortcut(tool)
                else
                    when (tool) {
                        Tool.PLAY ->
                            Shortcut(
                                if (paused) Material.LIME_DYE else Material.ORANGE_DYE,
                                if (paused) "studioresume" else "studiopause",
                                "",
                            )
                        Tool.MENU -> Shortcut(Material.COMPASS, "transport", "")
                        Tool.PREVIOUS -> Shortcut(Material.ARROW, "stepBack", "")
                        Tool.NEXT -> Shortcut(Material.TIPPED_ARROW, "stepAhead", "")
                        else -> mode.shortcut(tool)
                    }
            val item = ItemStack(shortcut?.icon ?: tool.icon)
            item.editMeta { meta ->
                meta.displayName(
                    Component.text(messages[shortcut?.key ?: tool.key], NamedTextColor.AQUA)
                        .decoration(TextDecoration.ITALIC, false)
                )
                meta.lore(listOf(Component.text(messages["controls"], NamedTextColor.GRAY)))
            }
            slot.newInstance(i, copy.invoke(null, item))
        }
    }

    private val dirty = AtomicBoolean(true)
    private val sequence = AtomicInteger(-1)
    private val wheel = AtomicInteger()

    fun takeWheel() = wheel.getAndSet(0)

    private val pending = AtomicInteger(-1)
    @Volatile private var selected = player.inventory.heldItemSlot
    val handle: Handle?
        get() =
            if (mode != StudioMode.CAMERA) null
            else
                when (selected) {
                    Tool.MOVE.ordinal -> Handle.CAMERA
                    Tool.TARGET.ordinal -> Handle.TARGET
                    else -> null
                }

    fun selectTarget() {
        selected = Tool.TARGET.ordinal
        send.invoke(listener, held.newInstance(selected))
    }

    private var cooldown = 0

    fun install() {
        pipeline.addBefore("packet_handler", null, this)
    }

    override fun write(ctx: ChannelHandlerContext, msg: Any, promise: ChannelPromise) {
        when (msg.javaClass.simpleName) {
            "ClientboundContainerSetContentPacket",
            "ClientboundContainerSetSlotPacket" -> dirty.set(true)
        }
        ctx.write(msg, promise)
    }

    override fun channelRead(ctx: ChannelHandlerContext, msg: Any) {
        when (msg.javaClass.simpleName) {
            "ServerboundSetCarriedItemPacket" -> {
                val slot = readSlot.invoke(msg) as Int
                if (slot in 0..8 && slot != selected) {
                    wheel.addAndGet(if (Math.floorMod(slot - selected, 9) <= 4) 1 else -1)
                    selected = slot
                }
            }
            "ServerboundUseItemPacket",
            "ServerboundUseItemOnPacket" -> {
                val id = msg.javaClass.getMethod("sequence").invoke(msg) as Int
                sequence.accumulateAndGet(id, Math::max)
                if ((msg.javaClass.getMethod("hand").invoke(msg) as Enum<*>).ordinal == 0)
                    pending.compareAndSet(-1, selected)
            }
            "ServerboundPunchPacket",
            "ServerboundAttackPacket" -> pending.compareAndSet(-1, Tool.SELECT.ordinal)
            "ServerboundPlayerActionPacket" -> {
                when ((playerAction.invoke(msg) as Enum<*>).name) {
                    "DROP_ITEM",
                    "DROP_ALL_ITEMS" -> dirty.set(true)
                    else -> ctx.fireChannelRead(msg)
                }
            }
            "ServerboundSetCreativeModeSlotPacket",
            "ServerboundPickItemFromBlockPacket",
            "ServerboundPickItemFromEntityPacket" -> dirty.set(true)
            else -> ctx.fireChannelRead(msg)
        }
    }

    fun tick(): Tool? {
        val id = sequence.getAndSet(-1)
        if (id >= 0) ack.invoke(listener, id)
        if (dirty.getAndSet(false)) items.forEach { send.invoke(listener, it) }
        val click = pending.getAndSet(-1)
        if (cooldown > 0) {
            cooldown--
            return null
        }
        if (click < 0) return null
        cooldown = 2
        return Tool.entries[click]
    }

    override fun close() {
        if (pipeline.context(this) != null) pipeline.remove(this)
        if (player.isOnline) {
            player.updateInventory()
            send.invoke(listener, held.newInstance(player.inventory.heldItemSlot))
        }
    }
}

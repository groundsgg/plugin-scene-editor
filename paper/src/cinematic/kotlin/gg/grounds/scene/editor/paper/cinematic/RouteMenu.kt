package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.core.Easing
import gg.grounds.cinematic.editor.Kind
import gg.grounds.cinematic.editor.Label
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.dialog.DialogResponseView
import io.papermc.paper.registry.data.dialog.*
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import java.util.Locale
import java.util.ResourceBundle
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback

internal class Messages(requested: Locale) {
    private val locale = if (requested.language == "de") Locale.GERMAN else Locale.ROOT
    private val bundle =
        ResourceBundle.getBundle(
            "gg.grounds.scene.editor.cinematic.messages",
            locale,
            javaClass.classLoader,
        )

    operator fun get(key: String, vararg args: Any) = bundle.getString(key).format(locale, *args)

    fun label(part: Label) =
        when (part.kind) {
            Kind.START -> get("start", part.number)
            Kind.END -> get("end", part.number)
            Kind.POINT -> part.number.toString()
            Kind.TARGET -> get("look")
            Kind.SELECTED ->
                if (part.number == 1) get("first", part.number, part.arrival)
                else get("point", part.number, part.arrival, part.travel)
        }
}

internal class RouteMenu(private val s: Session, private val run: (List<String>) -> Unit) {
    private val text = s.messages
    private var columns = 2
    private val buttons = mutableListOf<ActionButton>()
    private val inputs = mutableListOf<DialogInput>()

    private fun button(key: String, next: (DialogResponseView) -> List<String>) {
        val action =
            DialogAction.customClick(
                { view, viewer ->
                    if (viewer === s.player) run(next(view))
                },
                ClickCallback.Options.builder().uses(1).build(),
            )
        buttons +=
            ActionButton.create(
                Component.text(text[key]),
                null,
                if (columns == 3) 98 else 140,
                action,
            )
    }

    private fun field(key: String, value: String) {
        inputs += DialogInput.text(key, 250, Component.text(text[key]), true, value, 48, null)
    }

    fun show(properties: Boolean) {
        val editor = s.editor
        val count = editor.draft.nodes.size
        val i = editor.selected
        if (!properties && i != null) columns = 3
        val title =
            if (properties && i != null) {
                val node = editor.draft.nodes[i]
                field("speed", node.outgoing.speed.toString())
                field("hold", node.point.holdSeconds.toString())
                for (easing in Easing.entries) {
                    button(easing.name) {
                        listOf(
                            "apply",
                            it.getText("speed").orEmpty(),
                            it.getText("hold").orEmpty(),
                            easing.name,
                        )
                    }
                }
                text["settings", i + 1, text[node.outgoing.easing.name]]
            } else {
                field("name", editor.name ?: "intro")
                button("add") { listOf("add") }
                button("overview") { listOf("overview") }
                if (count > 0) {
                    button("previous") {
                        listOf("select", (((i ?: 0) + count - 1) % count + 1).toString())
                    }
                    button("next") { listOf("select", (((i ?: -1) + 1) % count + 1).toString()) }
                }
                if (i != null) {
                    button("move") { listOf("move", (i + 1).toString()) }
                    button("focus") { listOf("focus") }
                    for (key in listOf("insert", "delete")) button(key) {
                        listOf(key, (i + 1).toString())
                    }
                    button("properties") { listOf("properties") }
                }
                if (count >= 2) {
                    button("play") { listOf("play") }
                    button("camera") { listOf("lenses") }
                }
                button("undo") { listOf("undo") }
                if (count > 0 && s.player.hasPermission(SAVE))
                    button("save") { listOf("save", it.getText("name").orEmpty()) }
                button("load") { listOf("load", it.getText("name").orEmpty()) }
                button("exit") { listOf("exit") }
                text["title", i?.plus(1)?.toString() ?: "–", count]
            }
        dialog(title)
    }

    fun focus(index: Int) {
        val count = s.editor.draft.nodes.size
        button("editTarget") { listOf("targetAxes") }
        button("targetHere") { listOf("target", (index + 1).toString()) }
        if (count > 1) {
            field("fromPoint", "1")
            field("toPoint", count.toString())
            button("copyTarget") {
                listOf(
                    "shareTarget",
                    it.getText("fromPoint").orEmpty(),
                    it.getText("toPoint").orEmpty(),
                )
            }
        }
        button("back") { listOf("menu") }
        dialog(text["targetTitle", index + 1])
    }

    fun camera(packed: Boolean) {
        button("plain") { listOf("camera") }
        if (packed) for (key in filters) button(key) { listOf("camera", key) }
        button("back") { listOf("menu") }
        dialog(text[if (packed) "lenses" else "noPack"])
    }

    private fun dialog(title: String) {
        s.player.showDialog(
            Dialog.create { factory ->
                factory
                    .empty()
                    .base(
                        DialogBase.builder(Component.text(title))
                            .inputs(inputs)
                            .canCloseWithEscape(true)
                            .build()
                    )
                    .type(
                        DialogType.multiAction(
                            buttons,
                            ActionButton.create(Component.text(text["close"]), null, 140, null),
                            columns,
                        )
                    )
            }
        )
    }
}

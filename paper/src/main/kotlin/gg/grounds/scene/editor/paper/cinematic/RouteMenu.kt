package gg.grounds.scene.editor.paper.cinematic

import gg.grounds.cinematic.actor.Actor
import gg.grounds.cinematic.core.Easing
import gg.grounds.cinematic.editor.Kind
import gg.grounds.cinematic.editor.Label
import gg.grounds.cinematic.scene.CueEffects
import gg.grounds.cinematic.scene.CueSound
import gg.grounds.cinematic.scene.Grade
import gg.grounds.cinematic.scene.Sky
import gg.grounds.cinematic.scene.Transition
import io.papermc.paper.dialog.Dialog
import io.papermc.paper.dialog.DialogResponseView
import io.papermc.paper.registry.data.dialog.*
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry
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

    fun panCount(count: Int) = get(if (count == 1) "panSingle" else "panCount", count)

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

    private fun choices(key: String, values: List<String>) {
        inputs +=
            DialogInput.singleOption(
                key,
                250,
                values.mapIndexed { i, v -> OptionEntry.create(v, Component.text(v), i == 0) },
                Component.text(text[key]),
                true,
            )
    }

    fun actors() {
        val roles = s.editor.draft.stage.actors
        field("actorId", if (roles.isEmpty()) "guard" else "actor_${roles.size+1}")
        choices("actorModel", stockRoles + actorModels.keys.sorted())
        button("actorCreate") {
            listOf(
                "actor",
                it.getText("actorId").orEmpty(),
                "add",
                "model",
                it.getText("actorModel").orEmpty(),
            )
        }
        val npcIds = s.npcs.map { it.id.value } + taggedCast(s.player).keys
        if (npcIds.isNotEmpty()) {
            choices("actorNpc", npcIds)
            button("actorCopy") {
                listOf(
                    "actor",
                    it.getText("actorId").orEmpty(),
                    "add",
                    "template",
                    it.getText("actorNpc").orEmpty(),
                )
            }
            if (
                s.player.hasPermission(SAVE) &&
                    s.player.hasPermission("grounds.scene.cinematic.world")
            )
                button("actorWorld") {
                    listOf(
                        "actor",
                        it.getText("actorId").orEmpty(),
                        "add",
                        "world",
                        it.getText("actorNpc").orEmpty(),
                    )
                }
        }
        for (a in roles) button("actors", "${a.id} · ${a.points.size}") { listOf("actor", a.id) }
        button("back") { listOf("menu") }
        dialog(text["actors"])
    }

    fun role(a: Actor, tab: String = "main") {
        val prefix = listOf("actor", a.id)
        val clips =
            runCatching { actorModel(a, s.npcs)?.lengths() ?: guardClips }.getOrNull().orEmpty()
        fun DialogResponseView.value(key: String) = getText(key).orEmpty()
        when (tab) {
            "main" -> {
                field("actorId", a.id)
                button("actorRename") { prefix + listOf("rename", it.value("actorId")) }
                for (key in listOf("route", "animation", "gaze")) {
                    if (key != "animation" || clips.isNotEmpty())
                        button("actor_$key") { prefix + key }
                }
                button("actorRemove") { prefix + "remove" }
                if (s.editor.draft.flight != null) button("camera") { listOf("camera") }
                button("back") { listOf("actor") }
            }
            "route" -> {
                field("speed", "2.0")
                field("hold", "0")
                option(
                    "actorMode",
                    listOf("WALK", "RUN", "SNEAK", "FLY", "CUT") +
                        if (clips.isNotEmpty()) listOf("CUSTOM") else emptyList(),
                    "WALK",
                )
                if (clips.isNotEmpty()) choices("actorCustom", clips.keys.sorted())
                choices("actorPointIndex", a.points.indices.reversed().map { (it + 1).toString() })
                fun leg(view: DialogResponseView) =
                    listOf(
                        view.value("speed"),
                        view.value("hold"),
                        view.value("actorMode"),
                        view.value("actorCustom"),
                    )
                button("actorPoint") { prefix + "point" + leg(it) }
                button("actorMove") { prefix + listOf("move", it.value("actorPointIndex")) }
                button("actorLeg") { prefix + listOf("leg", it.value("actorPointIndex")) + leg(it) }
                if (a.points.size > 1) button("actorPop") { prefix + "pop" }
            }
            "animation" -> {
                require(clips.isNotEmpty())
                choices("actorClip", clips.keys.sorted())
                field("actorStart", a.clips.lastOrNull()?.start?.toString() ?: a.end.toString())
                field("actorDuration", "1.0")
                field("actorRate", "1.0")
                option("actorLoop", listOf("once", "repeatClip"), "once")
                button("actorAnimate") {
                    prefix +
                        listOf(
                            "clip",
                            it.value("actorClip"),
                            it.value("actorStart"),
                            it.value("actorDuration"),
                            (it.value("actorLoop") == "repeatClip").toString(),
                            it.value("actorRate"),
                        )
                }
                button("actorClearClips") { prefix + listOf("clear", "clips") }
            }
            "gaze" -> {
                field("actorStart", a.end.toString())
                field("actorDuration", "0.5")
                val anchors =
                    listOf("head", "body", "feet") +
                        runCatching { actorModel(a, s.npcs)?.bones?.map { it.id }.orEmpty() }
                            .getOrDefault(emptyList())
                choices("actorAnchor", anchors.distinct())
                choices(
                    "actorLookAt",
                    listOf("camera", "player", "recorded") +
                        s.editor.draft.stage.actors.map { it.id }.filter { it != a.id },
                )
                button("actorFocus") {
                    prefix +
                        listOf(
                            "focus",
                            it.value("actorStart"),
                            it.value("actorDuration"),
                            it.value("actorAnchor"),
                        )
                }
                button("actorLook") {
                    prefix +
                        listOf(
                            "look",
                            it.value("actorStart"),
                            it.value("actorLookAt"),
                            it.value("actorAnchor"),
                            it.value("actorDuration"),
                        )
                }
                button("actorClearFocus") { prefix + listOf("clear", "focus") }
                button("actorClearLook") { prefix + listOf("clear", "look") }
            }
        }
        if (tab != "main") button("back") { prefix }
        dialog(text["actorTitle", a.id, a.points.size, a.clips.size])
    }

    private fun button(
        key: String,
        label: String = text[key],
        hint: String? = null,
        next: (DialogResponseView) -> List<String>,
    ) {
        val action =
            DialogAction.customClick(
                { view, viewer ->
                    if (viewer === s.player) run(next(view))
                },
                ClickCallback.Options.builder().uses(1).build(),
            )
        buttons +=
            ActionButton.create(
                Component.text(label),
                hint?.let { Component.text(it) },
                if (columns == 3) 98 else 140,
                action,
            )
    }

    private fun field(key: String, value: String) {
        inputs += DialogInput.text(key, 250, Component.text(text[key]), true, value, 48, null)
    }

    fun show(properties: Boolean, returnToTimeline: Boolean = false) {
        val editor = s.editor
        val count = editor.draft.nodes.size
        val i = editor.selected
        if (!properties && (i != null || count >= 2)) columns = 3
        val title =
            if (properties && i != null) {
                val node = editor.draft.nodes[i]
                val last = i == count - 1
                val speed = node.outgoing.speed.toString()
                val mode = if (node.outgoing.cut) "CUT" else node.outgoing.easing.name
                if (!last) field("speed", speed)
                field("hold", node.point.holdSeconds.toString())
                if (!last) option("leg", Easing.entries.map { it.name } + "CUT", mode)
                button("applyCue") {
                    listOf(
                        if (returnToTimeline) "applyTiming" else "apply",
                        it.getText("speed") ?: speed,
                        it.getText("hold").orEmpty(),
                        it.getText("leg") ?: mode,
                    )
                }
                button("back") {
                    if (returnToTimeline) listOf("timeline", (i + 1).toString()) else listOf("menu")
                }
                text["timingTitle", i + 1]
            } else {
                field("name", s.route.name ?: "intro")
                button("studio") { listOf("studio") }
                button("add") { listOf("add") }
                button("overview") { listOf("overview") }
                button("actors") { listOf("actor") }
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
                }
                if (count > 0) button("timeline") { listOf("timeline") }
                if (count >= 2) {
                    button("play") { listOf("play") }
                    button("camera") { listOf("lenses") }
                    button("pan") { listOf("pan") }
                }
                if (editor.canUndo) button("undo") { listOf("undo") }
                if (editor.canRedo) button("redo") { listOf("redo") }
                if (count > 0 && s.player.hasPermission(SAVE))
                    button("save") { listOf("save", it.getText("name").orEmpty()) }
                if (!s.route.editingScene && count > 1 && s.player.hasPermission(SAVE))
                    button("export") { listOf("export", it.getText("name").orEmpty()) }
                button("open") { listOf("open", it.getText("name").orEmpty()) }
                button("load") { listOf("load", it.getText("name").orEmpty()) }
                button("exit") { listOf("exit") }
                text["title", i?.plus(1)?.toString() ?: "–", count]
            }
        dialog(title)
    }

    fun timeline(index: Int) {
        val draft = s.editor.draft
        val page = index / 5
        val start = page * 5
        val end = minOf(start + 5, draft.nodes.size)
        val flight = draft.flight
        for (i in start until end) {
            val node = draft.nodes[i]
            val n = (i + 1).toString()
            val cue = node.cue
            val row = text["row", i + 1, flight?.arrivals?.get(i) ?: 0.0]
            val marks = buildList {
                if (cue.caption.isNotEmpty()) add("T")
                if (cue.sound != CueSound.NONE) add("S")
                if (cue.scene != null) add(text["sceneMark"])
                if (
                    cue.grade != Grade.KEEP ||
                        cue.transition != Transition.NONE ||
                        cue.effects != CueEffects()
                )
                    add("FX")
            }
            val hint =
                listOf(
                        cue.caption,
                        cue.scene?.event.orEmpty(),
                        text["sound"] + " · " + text[cue.sound.name],
                        text["grade"] + " · " + text[cue.grade.name],
                        text["transition"] + " · " + text[cue.transition.name],
                        if (cue.transition != Transition.NONE)
                            "${cue.effects.durationMs} ms · ${cue.effects.strength}%"
                        else "",
                        cue.effects.vignette?.let { text["VIGNETTE"] + " · $it%" }.orEmpty(),
                        cue.effects.bloom?.let { text["BLOOM"] + " · $it%" }.orEmpty(),
                    )
                    .filter { it.isNotBlank() }
                    .joinToString("\n")
            button("row", (row + "  " + marks.joinToString(" ")).trim(), hint) { listOf("cue", n) }
            val key =
                when {
                    i == draft.nodes.lastIndex -> "endHold"
                    node.outgoing.cut -> "cutLength"
                    else -> "travelTime"
                }
            val duration =
                if (flight == null || i == draft.nodes.lastIndex) node.point.holdSeconds
                else flight.arrivals[i + 1] - flight.arrivals[i]
            button(key, text[key, duration]) { listOf("timing", n) }
        }
        if (start > 0) button("previous") { listOf("timeline", start.toString()) }
        if (end < draft.nodes.size) button("next") { listOf("timeline", (end + 1).toString()) }
        if (flight != null)
            button("previewTimeline", hint = text["previewControls"]) { listOf("camera") }
        button("back") { listOf("menu") }
        dialog(text["timelineTitle", flight?.duration ?: 0.0, page + 1, (draft.nodes.size + 4) / 5])
    }

    private fun option(key: String, options: List<String>, current: String) {
        inputs +=
            DialogInput.singleOption(
                key,
                250,
                options.map { OptionEntry.create(it, Component.text(text[it]), it == current) },
                Component.text(text[key]),
                true,
            )
    }

    fun cue(index: Int) {
        val draft = s.editor.draft
        val node = draft.nodes[index]
        val cue = node.cue
        inputs +=
            DialogInput.text(
                "caption",
                250,
                Component.text(text["caption"]),
                true,
                cue.caption,
                64,
                null,
            )
        option("sound", CueSound.entries.map { it.name }, cue.sound.name)
        option("grade", Grade.entries.map { it.name }, cue.grade.name)
        option("transition", Transition.entries.map { it.name }, cue.transition.name)
        fun values(view: DialogResponseView, action: String) =
            listOf(
                action,
                (index + 1).toString(),
                view.getText("caption").orEmpty(),
                view.getText("sound").orEmpty(),
                view.getText("grade").orEmpty(),
                view.getText("transition").orEmpty(),
            )
        button("applyCue") { values(it, "applyCue") }
        button("editScene", hint = text["editSceneHint"]) { values(it, "cueScene") }
        button("editFx", hint = text["editFxHint"]) { values(it, "cueFx") }
        if (draft.flight != null)
            button("jumpPoint", hint = text["previewControls"]) {
                listOf("jump", (index + 1).toString())
            }
        button("back") { listOf("timeline", (index + 1).toString()) }
        dialog(text["cueTitle", index + 1, draft.flight?.arrivals?.get(index) ?: 0.0])
    }

    fun scene(index: Int) {
        val scene = s.editor.draft.nodes[index].cue.scene
        field("timeOfDay", scene?.timeOfDay?.toString().orEmpty())
        option(
            "sky",
            listOf("KEEP", "SUN", "RAIN", "THUNDER"),
            when (scene?.weather) {
                null -> "KEEP"
                Sky.CLEAR -> "SUN"
                else -> scene.weather!!.name
            },
        )
        field("shake", scene?.shake?.toString().orEmpty())
        field("shakeSeconds", scene?.shakeSeconds?.toString() ?: "1")
        inputs +=
            DialogInput.text(
                "marker",
                250,
                Component.text(text["marker"]),
                true,
                scene?.event.orEmpty(),
                129,
                null,
            )
        button("applyCue") { view ->
            listOf("applyScene", (index + 1).toString()) +
                listOf("timeOfDay", "sky", "shake", "shakeSeconds", "marker").map {
                    view.getText(it).orEmpty().trim()
                }
        }
        button("back") { listOf("cue", (index + 1).toString()) }
        dialog(text["sceneTitle", index + 1])
    }

    fun effects(index: Int) {
        val cue = s.editor.draft.nodes[index].cue
        val fx = cue.effects
        fun levels(key: String, values: List<Int?>, current: Int?, suffix: String = "%") {
            val options = values.map { v ->
                OptionEntry.create(
                    v?.toString() ?: "keep",
                    Component.text(if (v == null) text["KEEP"] else "$v$suffix"),
                    v == current,
                )
            }
            inputs += DialogInput.singleOption(key, 250, options, Component.text(text[key]), true)
        }
        option("transition", Transition.entries.map { it.name }, cue.transition.name)
        levels("fxDuration", CueEffects.durations, fx.durationMs, " ms")
        levels("fxStrength", CueEffects.strengths, fx.strength)
        fun layer(key: String, current: Int?) {
            val choices = (listOf(0, 25, 50, 75, 100) + listOfNotNull(current)).distinct().sorted()
            levels(key, listOf(null) + choices, current)
        }
        layer("VIGNETTE", fx.vignette)
        layer("BLOOM", fx.bloom)
        button("applyCue") { view ->
            listOf("applyFx", (index + 1).toString()) +
                listOf("transition", "fxDuration", "fxStrength", "VIGNETTE", "BLOOM").map {
                    view.getText(it).orEmpty()
                }
        }
        button("back") { listOf("cue", (index + 1).toString()) }
        dialog(text["fxTitle", index + 1])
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

    fun pan(page: Int) {
        val draft = s.editor.draft
        val flight = requireNotNull(draft.flight)
        val keys = draft.pan?.keys.orEmpty()
        require(page in 0..(keys.lastIndex.coerceAtLeast(0) / 4))
        val time = s.editor.selected?.let { flight.arrivals[it] } ?: 0.0
        val initialTime = text["panSeconds", time]
        field("panTime", initialTime)
        option(
            "panEase",
            Easing.entries.map { it.name },
            (draft.pan?.easing ?: Easing.SMOOTHSTEP).name,
        )
        button("panRecord", hint = text["panHint"]) {
            val value = it.getText("panTime").orEmpty().trim()
            listOf(
                "pan",
                if (value == initialTime) time.toString() else value,
                it.getText("panEase").orEmpty(),
            )
        }
        button("panEnd", hint = text["panHint"]) {
            listOf("pan", "end", it.getText("panEase").orEmpty())
        }
        val start = page * 4
        for (i in start until minOf(start + 4, keys.size)) {
            val key = keys[i]
            button(
                "panDelete",
                text["panDelete", i + 1, key.seconds],
                text["panAngles", key.yaw, key.pitch],
            ) {
                listOf("pan", "remove", (i + 1).toString())
            }
        }
        if (page > 0) button("previous") { listOf("panPage", (page - 1).toString()) }
        if (start + 4 < keys.size) button("next") { listOf("panPage", (page + 1).toString()) }
        if (keys.isNotEmpty()) button("panClear") { listOf("pan", "clear") }
        button("previewTimeline", hint = text["previewControls"]) { listOf("camera") }
        button("track", hint = text["trackHint"]) { listOf("track") }
        button("back") { listOf("menu") }
        dialog(text["panTitle", text.panCount(keys.size), flight.duration])
    }

    /** Inspect chapter lines without opening prompts or dispatching choices. */
    fun bindings(id: String?) {
        val catalog = s.route.catalog()
        if (id == null) {
            val ids = catalog.entries.keys.sorted()
            if (ids.isEmpty()) {
                s.tell("noCatalog")
                return
            }
            choices("dialogueId", ids)
            button("next") { listOf("bindDialogue", it.getText("dialogueId").orEmpty()) }
            dialog(text["bindDialogue"])
            return
        }
        val exits = requireNotNull(catalog.exits(id)).sorted()
        val drafts = s.route.drafts()
        if (exits.isNotEmpty() && drafts.isEmpty()) {
            s.tell("noDrafts")
            return
        }
        field("name", "")
        field("lineSeconds", "0")
        choices("actorId", listOf("-") + s.editor.draft.stage.actors.map { it.id })
        exits.forEachIndexed { index, exit ->
            inputs +=
                DialogInput.singleOption(
                    "exit$index",
                    250,
                    drafts.mapIndexed { n, name ->
                        OptionEntry.create(name, Component.text(name), n == 0)
                    },
                    Component.text(text["ending", exit]),
                    true,
                )
        }
        button("export") { view ->
            listOf(
                "story",
                view.getText("name").orEmpty(),
                view.getText("lineSeconds").orEmpty(),
                id,
                view.getText("actorId").orEmpty(),
            ) + exits.mapIndexed { i, exit -> exit + "=" + view.getText("exit$i").orEmpty() }
        }
        dialog(id)
    }

    fun dialogue(page: Int) {
        if (s.editor.draft.flight != null && s.player.hasPermission(SAVE))
            button("bindDialogue") { listOf("bindDialogue") }
        if (s.route.editingScene)
            button("previewTimeline") { listOf("sequence", requireNotNull(s.route.name)) }
        val lines = s.route.dialogue
        val last = (lines.size - 1).coerceAtLeast(0) / 8
        require(page in 0..last)
        val flight = s.editor.draft.flight
        for (line in lines.drop(page * 8).take(8)) {
            val label = text["lineAt", line.seconds, line.speaker ?: text["line" + line.mode.name]]
            val hint =
                (line.reference?.let { listOf(it.id) + it.outcomes }
                        ?: (listOfNotNull(line.text) + line.choices).map { it.fallback })
                    .joinToString("\n")
            val index = flight?.arrivals?.indexOfLast { it <= line.seconds } ?: -1
            button("lines", label, if (index < 0) hint else hint + "\n" + text["lineHint"]) {
                if (index < 0) listOf("studio") else listOf("timeline", (index + 1).toString())
            }
        }
        if (page > 0) button("previous") { listOf("dialogue", (page - 1).toString()) }
        if (page < last) button("next") { listOf("dialogue", (page + 1).toString()) }
        if (s.editor.draft.nodes.isNotEmpty()) button("caption") { listOf("cue") }
        button("back") { listOf("studio") }
        dialog(if (lines.isEmpty()) text["noLines"] else text["linePage", page + 1, last + 1])
    }

    fun studio() {
        columns = 3
        for (mode in StudioMode.entries) {
            val key = "mode" + mode.name
            button(key, (if (mode == s.mode) "● " else "") + text[key]) {
                listOf("mode", mode.name)
            }
        }
        button("layers") { listOf("layers") }
        button("mix") { listOf("mix") }
        if (s.editor.draft.flight != null) {
            button("external") { listOf("external") }
            button("camera") { listOf("camera") }
        }
        if (s.camera != null) button("transport") { listOf("transport") }
        button("recover") { listOf("recover") }
        button("back") { listOf("menu") }
        dialog(text[if (s.route.readOnly) "locked" else "studio"])
    }

    fun layers() {
        for (layer in Layer.entries) {
            val key = "layer" + layer.name
            button(key, (if (layer in s.view.layers) "● " else "○ ") + text[key]) {
                listOf("layer", layer.name, "menu")
            }
        }
        button("back") { listOf("studio") }
        dialog(text["layers"])
    }

    fun mix() {
        for (track in Track.entries) {
            val label = text["track" + track.name]
            button("mute", (if (track in s.mix.muted) "● " else "○ ") + text["mute", label]) {
                listOf("mute", track.name, "menu")
            }
            button("solo", (if (track == s.mix.solo) "● " else "○ ") + text["solo", label]) {
                listOf("solo", track.name, "menu")
            }
        }
        button("back") { listOf("studio") }
        dialog(text["mix"])
    }

    fun transport(preview: CameraPreview, page: String?) {
        fun seconds(t: Double) =
            java.math.BigDecimal.valueOf(t)
                .setScale(3, java.math.RoundingMode.DOWN)
                .stripTrailingZeros()
                .toPlainString()
        when (page) {
            "loop" -> {
                field("inPoint", seconds(preview.bookmark().loop?.start ?: 0.0))
                field(
                    "outPoint",
                    seconds(preview.bookmark().loop?.endInclusive ?: preview.duration),
                )
                button("loop") {
                    listOf(
                        "loop",
                        it.getText("inPoint").orEmpty(),
                        it.getText("outPoint").orEmpty(),
                    )
                }
                button("clearLoop") { listOf("loop", "off") }
            }
            "rate" -> {
                field("rate", preview.speed.toString())
                button("rate") { listOf("rate", it.getText("rate").orEmpty()) }
                for (speed in listOf("0.25", "0.5", "1", "2", "4")) button("rate", "$speed×") {
                    listOf("rate", speed)
                }
            }
            null -> {
                field("seek", seconds(preview.time.coerceAtMost(preview.duration)))
                button("seek") { listOf("seek", it.getText("seek").orEmpty()) }
                button("rate", text["rate"] + " · " + preview.speed + "×") {
                    listOf("transport", "rate")
                }
                button("stepBack") { listOf("step", "-1") }
                button("stepAhead") { listOf("step", "1") }
                button("loopEdit") { listOf("transport", "loop") }
                val command = if (preview.paused) "resume" else "pause"
                button("studio" + command) { listOf(command) }
                if (preview.editable)
                    button(if (preview.external) "camera" else "external") {
                        listOf(if (preview.external) "camera" else "external")
                    }
                button("studio") { listOf("studio") }
                button("studioStop") { listOf("stop") }
            }
            else -> throw IllegalArgumentException()
        }
        if (page != null) button("back") { listOf("transport") }
        dialog(text["transport"])
    }

    fun camera(packed: Boolean) {
        button("external") { listOf("external") }
        button("plain", hint = text["previewControls"]) { listOf("camera") }
        s.editor.selected?.let { index ->
            button("jumpPoint", hint = text["previewControls"]) {
                listOf("jump", (index + 1).toString())
            }
        }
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

package gg.grounds.scene.editor.paper.cinematic

import org.bukkit.Material

internal enum class Layer {
    PATH,
    GAZE,
    ACTORS,
    AUDIO,
    EVENTS,
}

internal enum class Track {
    ACTORS,
    AUDIO,
    EFFECTS,
    ENVIRONMENT,
    CAPTIONS,
}

internal data class Mix(val muted: Set<Track> = emptySet(), val solo: Track? = null) {
    fun enabled(track: Track) = if (solo != null) track == solo else track !in muted

    fun toggle(track: Track) = copy(muted = if (track in muted) muted - track else muted + track)
}

internal data class Shortcut(val icon: Material, val key: String, val command: String)

internal enum class StudioMode(val primary: Shortcut, val secondary: Shortcut) {
    CAMERA(
        Shortcut(Material.AMETHYST_SHARD, "add", "add"),
        Shortcut(Material.BOOK, "properties", "properties"),
    ),
    ACTOR(
        Shortcut(Material.ARMOR_STAND, "actors", "actor"),
        Shortcut(Material.LEAD, "roleRoute", "roleRoute"),
    ),
    DIALOGUE(
        Shortcut(Material.WRITABLE_BOOK, "lines", "dialogue"),
        Shortcut(Material.NAME_TAG, "caption", "cue"),
    ),
    AUDIO(
        Shortcut(Material.NOTE_BLOCK, "sound", "cue"),
        Shortcut(Material.JUKEBOX, "muteAudio", "mute audio"),
    ),
    EFFECTS(
        Shortcut(Material.BLAZE_POWDER, "studioEffects", "effects"),
        Shortcut(Material.ENDER_EYE, "lenses", "lenses"),
    ),
    ENVIRONMENT(
        Shortcut(Material.CLOCK, "studioEnvironment", "scene"),
        Shortcut(Material.SUNFLOWER, "timeline", "timeline"),
    ),
    SEQUENCE(
        Shortcut(Material.WRITABLE_BOOK, "timeline", "timeline"),
        Shortcut(Material.SPYGLASS, "external", "external"),
    ),
    SETTINGS(
        Shortcut(Material.COMPARATOR, "layers", "layers"),
        Shortcut(Material.REPEATER, "mix", "mix"),
    );

    fun shortcut(tool: Tool): Shortcut? {
        if (this == CAMERA) return null
        return when (tool) {
            Tool.ADD -> primary
            Tool.SETTINGS -> secondary
            Tool.MOVE ->
                if (this == ACTOR) Shortcut(Material.FEATHER, "roleAdd", "roleAdd")
                else Shortcut(Material.ARROW, "undo", "undo")
            Tool.TARGET ->
                if (this == ACTOR) Shortcut(Material.ENDER_EYE, "roleGaze", "roleGaze")
                else Shortcut(Material.SPECTRAL_ARROW, "redo", "redo")
            Tool.MENU -> Shortcut(Material.COMPASS, "studio", "studio")
            Tool.PLAY -> Shortcut(Material.LIME_DYE, "external", "external")
            else -> null
        }
    }
}

internal fun readAction(args: List<String>): Boolean =
    when (args.firstOrNull()) {
        null,
        "open",
        "load",
        "recover",
        "menu",
        "studio",
        "mode",
        "layers",
        "layer",
        "mix",
        "mute",
        "solo",
        "external",
        "camera",
        "sequence",
        "track",
        "lenses",
        "jump",
        "play",
        "stop",
        "select",
        "overview",
        "show",
        "hide",
        "exit",
        "dialogue",
        "timeline",
        "cue",
        "scene",
        "effects",
        "properties",
        "timing",
        "focus",
        "panPage" -> true
        "actor" -> args.size <= 2 || args.getOrNull(2) in listOf("route", "animation", "gaze")
        "pan" -> args.size == 1
        else -> false
    }

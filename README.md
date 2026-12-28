# plugin-scene-editor

Paper scene authoring for Grounds build servers.

The repository contains a Bukkit-free `common` API and a runnable `paper` plugin artifact.

New scenes use the current lobby action catalog. Existing scenes retain their serialized action
catalog pin and are validated against that exact supported lobby catalog revision.

NPC bounce distance is an approximate travel distance in blocks. Use
`/scene npc <id> collision distance <blocks>` with a value from 0 through 20; the resulting travel
can vary with the runtime collision environment.

Scene-editor feedback uses the general system-message category because it describes editor
operations rather than an in-game story. Info, success, warning and error remain independent
levels that control visual emphasis without replacing the category label.

## Cinematic authoring on Paper

[Deutsche Kurzanleitung für Builder](docs/cinematics-de.md)

Use JDK 25, access to the plugin's Grounds packages and a local checkout of [library-cinematic](https://github.com/groundsgg/library-cinematic/tree/62e0dc08438852153c2523f3a522902472ef03d6) containing the `cinematic-editor` module. The linked revision is the tested companion to this editor. Gradle reads GitHub Packages credentials from `github.user` and `github.token` in your user Gradle properties or from `GITHUB_USER` and `GITHUB_TOKEN`. This is an opt-in build while the editor is unpublished. The standard build keeps its existing command set.

```sh
./gradlew -PcinematicLibrary=/absolute/path/to/library-cinematic test build
```

The resulting `paper/build/libs/plugin-scene-editor-paper.jar` contains the shared camera core, route editor and Paper adapter. Use it as the Scene Editor in a build server with BuildSystem installed. The camera adapter was tested on Paper 26.4.1. Minestom is not needed.

1. Open a loaded BuildSystem world with `grounds.scene.edit` and run `/cine`. While editing, press the swap-hand key (default F) for the dialog. Your building inventory stays in place.
2. Add points at eye level. Use Next or Previous to select a point, then move it, aim it at your current eye position or change its timing. Choose the movement and apply the timing values together.
3. Preview the route with `/cine play`. A private marker follows the trajectory in world space. Choose Camera flight or run `/cine camera` to see the shot through a private camera. Hold Sneak to return to the editor or use `/cine stop` for either preview.
4. Save with `/cine save intro` and `grounds.scene.save`. Another builder can use `/cine load intro` in the same world. If the file exists, load its current revision before replacing it. A conflict leaves your draft open so you can save under a different name.
5. Save before `/cine exit`, changing worlds or disconnecting. All three actions discard the open draft and remove its displays.

Routes live in `<world>/cinematics/<name>.json` alongside the scene. The plugin reads draft versions 1–4. A pan requires at least version 3 and custom effect settings require version 4. See the [asset format reference](https://github.com/groundsgg/library-cinematic/blob/feat/minestom-camera/docs/formats.md). This build handles world-local authoring only. Map publication and quest or NPC triggers are separate integrations.

### Editing with the Paper hotbar

Left-click a visible node with any tool to select it. Aim for the cube. The closest node under the crosshair wins and solid blocks obstruct selection. Right-click to use a tool.

| Slot | Action                                                    |
| ---- | --------------------------------------------------------- |
| 1    | Add a point at eye level                                  |
| 2    | Select the node under the crosshair                       |
| 3    | Move the selected point to your view                      |
| 4    | Set the selected point’s target to your eye position      |
| 5    | Edit timing and easing                                    |
| 6, 7 | Select the previous or next point                         |
| 8    | Play the camera and timeline                              |
| 9    | Open the editor menu, including effects and route preview |

Select a node and hold slot 3 to show the X (red), Y (green) and Z (blue) handles. Left-click a handle, aim along its axis, then left-click again to apply the move. Right-click or change slots to cancel. A side view works best. The route updates in steps of 0.05 blocks. The target and timing settings stay fixed. Use `/cine undo` to reverse the whole move. Outside a drag, right-clicking with slot 3 still moves the point to your current view.

Left-click the gold look target or select slot 4 to move the target with the same axes. Right-clicking outside a drag sets the target at your eyes. Click the gold target again or open Look target from the editor menu to copy its coordinates to a range of points. Both endpoints are included. The range defaults to the whole route. The copy is a single undo step. Targets are fixed world coordinates and stay independent after copying.

The Paper 26.4.1 adapter uses a private client hotbar. Inventory edits and drops are blocked during editing. Save and run `/cine exit` to return to building with your original items and slot.

### Timeline

Load a route and choose Timeline in the F menu or run `/cine timeline`. Each page shows up to five points. The left column opens events at the listed arrival time. T marks a subtitle, S a sound and FX a visual change. Hover for details. The right column edits speed, hold and movement. A hard cut holds the outgoing shot for its normal travel time and then jumps directly to the next point. The last row edits the final hold.

Events move with their points. Subtitles use plain text in the action bar. Short sound effects play for the viewer. The optional pack adds warm, monochrome, vignette and bloom filters, fades and animated letterbox bars. Filters persist until changed or cleared. Pair fade to black with fade from black, and show bars with hide bars. The default transition lasts 650 ms. Allow the chosen duration plus about 150 ms for the animated pass to settle. The client animates each transition using game time. Final captions and effects can extend playback slightly beyond the route duration.

Use the timeline preview button or slot 8 for a private camera preview. Hold Sneak to stop. Use `/cine undo` to revert the last edit and `/cine save <name>` to save a route. The marker-only preview follows the camera path without running the events.

### Recording a pan and following a subject

1. Add at least two points. Look in the starting direction and choose **Pan** from the F menu or run `/cine pan`.
2. Record your view at zero seconds. Selecting a point before opening the menu defaults the time to its arrival. You can enter another time in seconds.
3. Face the final direction, reopen the menu and choose **Record at end**. Choose smooth or constant rotation for the whole pan. Preview with `/cine camera`.
4. Record at the same time to replace a key. Hover over a key to inspect its angles and click × to delete it. Clear the pan to use the original path targets. Use `/cine undo` to undo the last change.

You can also use `/cine pan 0`, `/cine pan 1.5` and `/cine pan end`. The pan overrides path targets during camera playback, including holds. Its times scale with total duration. Deleting down to one point clears the pan. Saving and exporting keep the pan.

For a temporary live preview, look at a visible player or mob within 48 blocks and run `/cine track` or choose **Follow target** in the pan menu. The camera follows the subject's eyes. When the subject leaves tracking range, the saved pan or path target takes over. The subject is never saved.

### Combining visual effects

Open a point in the timeline and choose **Apply + effects**, or run `/cine effects 2` for point 2. Choose a fade or letterbox transition, its duration and its peak strength. Use the same strength when reversing a transition. Vignette and bloom can be layered over a color filter. **Keep** preserves a layer across points. Choose 0% to remove it. Apply your changes and save the draft.

Build and serve the matching cinematic pack before previewing custom transitions. The duration choices are 250, 650, 1000, 1500, 2000 and 3000 ms. The menu offers transition strengths of 25%, 50%, 75% and 100%. Update both the configured URL and SHA-1 when replacing an older pack. The library's `layers` sequence and `terrace` path provide a ready-to-play example.

### Reusing a path

Use `/cine export <id>` with scene save permission and at least two points. This takes a snapshot of your current edit in the build world's `cinematics/` directory. It creates `paths/<id>.json` for motion and `sequences/<id>.json` for the ordered shots and their events. Choose a new ID if either file exists. IDs use 1–48 lowercase ASCII letters, digits, underscores or hyphens.

Use `/cine sequence <id>` to preview a sequence in this world without replacing your draft. Each shot references a path by ID. To try two shots with different events on the same path, copy the library's `examples/cinematics/paths` and `examples/cinematics/sequences` into the world's `cinematics/` directory and run `/cine sequence reprise` near the example coordinates.

Keep using `/cine save` and `/cine load` for editable drafts. Saving a draft leaves previous exports unchanged.

### Inspecting camera points

During camera playback, press **Space** to pause or resume and **Shift** to stop. Use **A** to return to the start of the current leg, or to the previous point when already on a point. **D** jumps to the next point. A jump leaves the camera paused. The pause indicator shows your point number, the number of visible stops and elapsed seconds.

Use `/cine jump 3` to inspect point 3 directly or choose **Go to point** in the camera menu with a point selected. The event editor also offers this shortcut. Save any pending field changes before leaving the event editor. Without an active preview, jumping opens your draft. Within a sequence the numbers count visible stops across all shots. A simultaneous cut counts once and shows the incoming shot.

Command equivalents are `/cine pause`, `/cine resume`, `/cine prev`, `/cine next` and `/cine stop`. Pausing stops sounds already playing. Seeking restores visual effects without replaying skipped sounds. The pause indicator temporarily replaces captions. Continuing restores a caption if it is still active.

### Camera preview on Paper 26.4.1

The camera uses Mojang-mapped client packets and a private display. Verify the adapter when updating Paper. Stand close enough to keep the route in your tracked area. If tracking or terrain becomes unavailable, the flight ends. Your server game mode and inventory stay unchanged. Normal HUD elements and route displays disappear during playback. Client notifications, chat and debug overlays may remain visible.

For optional effects, build the pack with `./gradlew :examples:minestom:cinematicPack` in the cinematic checkout. Use `sha1sum examples/minestom/build/packs/cinematic-pack-26.4.1.zip` to obtain the hash. Serve that ZIP at a URL accessible to players and set the JVM properties `-Dcinematic.packUrl=<url>` and `-Dcinematic.packSha1=<40-hex-digit-hash>` before `-jar`. The plugin offers it to editors on join. Once the client confirms loading, you can choose `/cine camera vignette`, `/cine camera warm` or `/cine camera noir`. These choices apply to one preview and leave saved routes unchanged.

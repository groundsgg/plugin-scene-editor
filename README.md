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

## Cinematics

Use `/cine export <id>` to publish a draft as `cinematics/scenes/<id>.json` inside the build world. Open it with `/cine open <id> [chapter]`, preview with `/cine camera` or `/cine external`, then use `/cine save <id>` to validate and replace the complete scene. Use `/cine load <id>` for local drafts.

Try the [market scene](paper/src/test/resources/cinematics/scenes/market.json) by copying it to the world's `cinematics/scenes/` folder and running `/cine open market`. Save before switching to `/cine open market gate`. The editor supports single-shot chapters with their own path. It previews camera and actor tracks and preserves dialogue, branches, spatial audio, visual presets and template inputs for playback.

[Paper setup and controls](https://github.com/groundsgg/docs/blob/b3bed621b49e7252b8f6bca88603df807130686b/build/content/cinematics/paper.mdx) · [Deutsche Kurzanleitung](https://github.com/groundsgg/docs/blob/b3bed621b49e7252b8f6bca88603df807130686b/build/content/cinematics/builder-de.mdx)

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

The optional `/cine` editor records and previews camera paths in BuildSystem worlds. Enable it at build time with a checkout of [Grounds Cinematic](https://github.com/groundsgg/library-cinematic/tree/62e0dc08438852153c2523f3a522902472ef03d6).

[Paper setup and controls](https://github.com/groundsgg/docs/blob/b3bed621b49e7252b8f6bca88603df807130686b/build/content/cinematics/paper.mdx) · [Deutsche Kurzanleitung](https://github.com/groundsgg/docs/blob/b3bed621b49e7252b8f6bca88603df807130686b/build/content/cinematics/builder-de.mdx)

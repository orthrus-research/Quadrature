# Changelog

Releases, when there are any, are on this project's [releases page](https://github.com/orthrus-research/Quadrature/releases).
Versions follow `mod_version` in `gradle.properties`.

## 0.1.0-dev.1 (2026-12-26): in-dev release

The first in-dev release. Phases 0 to 3 are closed and Phase 4 (distant terrain) is in progress
([docs/PLAN.md](docs/PLAN.md) gives each phase's status).

### What Quadrature does now

- **Platform gate.** Checks the platform at start (OpenGL 4.6 compatibility profile, NVIDIA Turing or later, driver
  branch, foreign renderers) and stops with a message where it is not supported.
- **Frame.** A pass graph hosting the game's own drawing, with stage boundaries taken from the game's world pass, a
  state envelope around hosted stages, and reversed depth for the whole frame (on by default; `-Dquadrature.reversedDepth=false`
  turns it off).
- **Timing.** CPU and GPU time for each stage of the frame.
- **Near terrain.** Meshed directly from Cubature's cube source on Cubature's build pool, drawn with indirect
  multi-draw from a paged arena in the game's vertex format, with face records. On by default in cubic worlds;
  `-Dquadrature.terrain=game` leaves terrain to the game. Without Cubature the game stops at loading with a message.
- **Mod interface.** The provider side of OrthLib's render interface, bridged from a source set that loads only where
  OrthLib is installed.
- **Behind switches, off by default.**
  - `-Dquadrature.distant=own`: distant terrain sampled from the client terrain preview.
  - `-Dquadrature.shadow=true`: the light's view drawn for depth.
  - `-Dquadrature.scene=true`: the scene for lighting (a state number per cell, what each state does to light).
  - `-Dquadrature.stage=true`: a shading stage handed over in a folder.

### Terrain details and connected textures

- **Models past a cube's border.** Parts of a model that stand out past its 16-block cube, by up to a block, are now
  drawn in most views where the cube itself lies just off screen. They can still be missing where the cube is closed
  off from view, or where no cube the view searches borders it on the side toward the player, which can happen at a
  cube's edge or corner.
- **Layers by position.** With an OrthLib whose render interface has `LayersByPosition`, a block that implements it is
  asked once a position which of the layers its state allows it draws there, game and declared layers together, and
  is not drawn in the others. Its chunk meshes without the time spent drawing layers that hold nothing.
- **Declared layers after a resource reload.** Whether a block state is drawn in a declared layer is asked again after
  a resource reload, as for the game's layers; an answer that follows the models was kept from before.
- **Changes at the edge.** A block or light change in an already drawn cube at the edge of what the client holds is
  shown, where the cube could keep its old picture even after the player walked up to it.
- **Glass, ice and see-through parts with water.** Glass, ice and the see-through parts of block entities show what is
  behind and inside water. `-Dquadrature.terrain.waterGlass=off` and `-Dquadrature.terrain.waterParts=off` turn it off.
- **Connected textures.** Blocks whose texture carries a `quadrature:connected` section are drawn joined to their
  neighbors in near terrain, in every layer, glowing ones included ([docs/CONNECTED_TEXTURES.md](docs/CONNECTED_TEXTURES.md)).
  `-Dquadrature.terrain.connected=off` turns it off.
- **Connected texture styles.** A `quadrature:connected` section can join left and right only, up and down only, or
  nothing (`join`), and `fill` can be up to 16 textures picked at random by a block's position, or one sheet repeating
  over the blocks. All entries together have at most 16,384 tiles in the atlas.
- **Animated connected textures.** A connected texture with an `animation` section moves joined, in step with the
  unjoined faces of the same block, by the plain texture's frames, order and times. A texture with a sprite class of
  its own stays plain. What such textures may upload in a tick is limited (74 textures of 16 x 16 pixels, fewer of
  larger ones or with `interpolate`); those beyond it stay plain and still move.
- **Resource reloads.** A changed resource pack or F3+T shows on blocks already placed: near terrain is meshed again
  whole, and distant terrain takes the new colors, images and biome tints.
- **Older `ctm` sections.** Textures that carry the `ctm` section of type `CTM`, as GTCEu: Reloaded's coils, fusion
  casings, glass and lamps do, are drawn joined from their sheets with no new art. A block set against such a wall draws
  a line only if the wall joins with it, unless the section says `connect_inside`; a `quadrature:connected` section asks
  for the same with `"covered": "fold"`. The glow of a lamp or of a running multiblock's coils joins as the face under it
  does. With the CTM mod installed these sections are left to it.
- **Connection rules and block appearance.** With OrthLib 0.7.1 or newer (render interface 1.2), `{"rule": "mod:name"}`
  entries join by a rule a mod declares, at any time and without a resource reload, and blocks such as facades and covers join by the state they
  show.
- **Connected textures from afar.** Distant terrain colors a block with a connected texture by the tile it shows joined
  on every side, so a far wall is not tinted by the frames that near terrain draws only at a wall's edges.
- **Distant terrain over near builds.** Seen from far above, a wall or tower whose ground lay at or under the lowest
  loaded row of cubes was drawn by distant terrain as well as near terrain, in blotches. Near terrain's cubes there are
  now its own, and a column's surface is asked for again when ground under such a build loads later.

### Build and checks

- The build takes Cubature's API and OrthLib's bridge from the files the Set names, by SHA-256.
- Workbench's gate: the build with every module's tests, the offline Mixin check, shader validation with glslang
  (`./gradlew validateShaders`), and the tool tests.
- The mod JAR is `quadrature-0.1.0-dev.1.jar`; its artifact pattern in `project.toml` no longer assumes a `-dev` version.

### Known limits

- NVIDIA only; the Vulkan handoff module is Windows-only at runtime.
- The Minecraft host module has no unit tests; it is covered by the Mixin check, shader validation and game sessions.
- Not part of the gate: frame comparisons, tours and stage times, which need a GPU session.

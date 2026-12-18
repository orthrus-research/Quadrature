# Changelog

Releases are published as pre-releases on this project's [releases page](https://github.com/orthrus-research/Quadrature/releases), each with its JARs, built from one
landed Set. Versions follow `mod_version` in `gradle.properties`.

## 0.1.0-dev: in-dev release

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

### Build and checks

- The build takes Cubature's API and OrthLib's bridge from the files the Set names, by SHA-256.
- Workbench's gate: the build with every module's tests, the offline Mixin check, shader validation with glslang
  (`./gradlew validateShaders`), and the tool tests.
- The mod JAR is `quadrature-0.1.0-dev.jar`; its artifact pattern in `project.toml` no longer assumes a `-dev` version.

### Known limits

- NVIDIA only; the Vulkan handoff module is Windows-only at runtime.
- The Minecraft host module has no unit tests; it is covered by the Mixin check, shader validation and game sessions.
- Not part of the gate: frame comparisons, tours and stage times, which need a GPU session.

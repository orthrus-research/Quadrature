<p align="center"><img src=".github/assets/banner.svg" alt="Quadrature by Orthrus Research" width="100%"></p>

<p align="center">
<a href="#status"><img alt="Status: in development" src="https://img.shields.io/badge/status-in%20development-000000?style=flat-square&labelColor=000000"></a>
<a href="LICENSE"><img alt="License: Apache-2.0" src="https://img.shields.io/badge/license-Apache--2.0-000000?style=flat-square&labelColor=000000"></a>
<a href="https://discord.gg/qCVqhXtSzR"><img alt="Discord" src="https://img.shields.io/badge/discord-join-000000?style=flat-square&labelColor=000000"></a>
</p>

Quadrature is a rendering pipeline for Minecraft 1.12.2 cubic worlds on
[Cleanroom](https://github.com/CleanroomMC/Cleanroom) with
[Cubature](https://github.com/orthrus-research/Cubature). It draws the whole frame.

## Status

In development: Phases 0 to 3 are closed and Phase 4, distant terrain replacing Distant
Horizons, is in progress. By default the mod checks the platform, stops with a message where it is not
supported, draws near terrain meshed from Cubature's cube source in the whole frame's reversed
depth, and times each stage of the frame on the CPU and the GPU; `-Dquadrature.terrain=game`
leaves terrain to the game. Behind switches, off by default, it draws distant terrain sampled
from the client terrain preview (`-Dquadrature.distant=own`) and a shading stage handed over in
a folder (`-Dquadrature.stage=true`). [PLAN.md](docs/PLAN.md) gives each phase's status.

## What Quadrature draws

- **Near terrain:** meshed directly from cubes.
- **Distant terrain:** as levels of detail.
- **Entities and block entities:** hosted from the game's own renderers.
- **Lighting and post-processing:** through its own shaders.

It is a new implementation. It contains no code from other renderers, shader loaders or
level-of-detail mods.

## For players and pack makers

| | |
|---|---|
| World | Cubic worlds (Cubature) |
| Loader | Cleanroom, Java 26 |
| Graphics API | OpenGL 4.6, compatibility profile |
| GPU | NVIDIA, Turing generation (RTX 20 series) or later, with at least 8 GB of memory |
| Driver | NVIDIA R580 branch or later; a warning below the current production branch |
| Other renderers | None installed; the game stops with a message if one is found |

These requirements are narrow on purpose. The design keeps each of them behind a named seam
so support can widen later without rewriting what sits above it; see
[the design frame](docs/REQUIREMENTS.md#design-frame).

## Building from source

You need JDK 26 (the project builds with Temurin) and Git; the Gradle wrapper fetches Gradle. Python 3 runs the tool
tests, and `glslangValidator` is needed only for `./gradlew validateShaders`. The platform (the JDK, Cleanroom,
CleanroomGradle and the build plugins) comes from [orthrus-set](https://github.com/orthrus-research/orthrus-set), the
shared build settings of Orthrus Research's mods. Clone it beside this repository and pass it to the build:

```sh
git clone https://github.com/orthrus-research/orthrus-set.git ../orthrus-set
./gradlew build -Pset.dir=../orthrus-set
```

Once this repository commits a `set.pin` naming a revision of the Set, a plain `./gradlew build` clones that revision
into the Gradle user home by itself. Until then the Set you clone decides which platform and files the build uses. Use
`gradlew.bat` on Windows.

`./gradlew build` compiles every module, runs their tests, and writes the jars to `build/libs`:

- `quadrature-<version>.jar`, the mod;
- `quadrature-<version>-sources.jar`, its sources;
- `quadrature-<version>-mcp.jar`, the mod with the game's development names, for use in a development environment.

The NVIDIA bridge module builds its own jar, `quadrature-nvidia-<version>.jar`, in `quadrature-nvidia/build/libs`. It
needs no NVIDIA SDK: built without one, it holds no NVIDIA material and its DLSS reports unavailable. With
`-PdlssSdk=<folder>`, a DLSS SDK you have accepted under NVIDIA's terms, the build reads NGX's values from the SDK's
headers.

The Set names the Cubature and OrthLib files the build compiles against, each by SHA-256, and the build checks every
file it downloads. `-Pset.with.<project>=<folder or jar>` replaces one sibling's files with your own, for a development
build.

The tools in `tools/` have their own tests, which need only Python's standard library:

```sh
python3 -B -m unittest discover -s tools/tests -p 'test_*.py'
```

`./gradlew validateShaders` compiles every GLSL stage the mod holds with glslang, without a game.
`tools/mixin_check.py --refmap` applies the mod's Mixins to the game's classes offline once the build has run; it takes
the same `-P` arguments as the build, such as `-Pset.dir=<the clone>`. [VERIFICATION.md](docs/VERIFICATION.md#checks)
says what each check covers. `tools/diagnostics.py` and `tools/game_session.py` are the maintainers' lab tooling and run only in their lab.

[project.toml](project.toml) is the maintainers' gate manifest for Workbench, the tool they land changes with; each check
in it is one of the commands above. To contribute, open a pull request against `main`; the maintainers land it.

Releases are published as pre-releases on this project's [releases page](https://github.com/orthrus-research/Quadrature/releases), each with its JARs. The current one is the in-dev release, 0.1.0-dev; [CHANGELOG.md](CHANGELOG.md) says what it holds.

`./gradlew runClient` starts a development client. Adding `-PdevWorld=<seconds>` enters a
flat development world unattended, logs each stage's CPU and GPU time every five seconds,
and quits after that many seconds. Adding `-PstateAudit` also reads OpenGL state at every
stage boundary and reports what each stage leaves changed. The whole frame uses reversed depth
unless `-Dquadrature.reversedDepth=false` (`-PconventionalDepth` in the development client, which
leaves terrain to the game, having no Cubature); `-PdepthSelfTest` checks the projection
translations against the driver. `-Pprobe=offscreen` or `-Pprobe=visible` runs a
development stage of Quadrature's own inside the world pass.

Own terrain needs a cubic world, so it runs in an instance with Cubature, not in the development
client; without Cubature the game stops at loading with a message, unless started with
`-Dquadrature.terrain=game`. The build takes Cubature's API, and the bridge to OrthLib's render
interface takes OrthLib, from the files the set names, re-hashed before any compile (`setVerify`). A new Cubature or OrthLib reaches Quadrature
through a new revision of the Set, with no commit here. Adding `-PtestMemoryFloorMiB=<n>`
raises the GPU memory floor for that run, to see the stop screen on a supported card; the
property can only raise the floor.

[graphics.json](graphics.json) is Quadrature's own graphics floor (the API, the vendor, the driver branches). The
root module is the Minecraft host; `core` has
no Minecraft dependency.

## Documentation

- [docs/DECISIONS.md](docs/DECISIONS.md): standing decisions and their reasons
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): how the pipeline is put together, and which
  choices are decided, default or still candidates
- [docs/API.md](docs/API.md): each technique's switches, entry points, inputs and outputs,
  threads, measured costs, and where its design is recorded
- [docs/PLAN.md](docs/PLAN.md): phases, what closes each one, and the first work orders
- [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md): what each part of the pipeline must do, and
  the questions a research pass has to answer before implementation

- [docs/VERIFICATION.md](docs/VERIFICATION.md): how frames are captured and compared, and
  the measured repeatability
- [docs/BASELINE.md](docs/BASELINE.md): what the stack measured before Quadrature, Phase 2's
  bar
- [docs/research/](docs/research/README.md): research findings per work order, with the
  basis of each and what is still open

- [docs/CUBE-SOURCE.md](docs/CUBE-SOURCE.md): what Quadrature relies on from Cubature's cube
  source contract
- [docs/PROVENANCE.md](docs/PROVENANCE.md): where each technique came from, and the rules
  for what may be used

## Community

Questions and discussion: [Discord](https://discord.gg/qCVqhXtSzR). Bugs and requests: this repository's issues. Security
and private matters: admin@orthrus.cc. Pull requests are welcome; see
[CONTRIBUTING.md](https://github.com/orthrus-research/.github/blob/main/CONTRIBUTING.md).

## License

Original Quadrature material is licensed under the [Apache License 2.0](LICENSE). Material
offered up to 2026-11-17 was offered under NRR 1.0, a public-domain dedication, and keeps
that grant. The `quadrature-nvidia` module's own code is licensed under the [MIT License](quadrature-nvidia/LICENSE), not the
Apache License; NVIDIA's SDK and runtimes are NVIDIA's, under NVIDIA's terms. [NOTICE.md](NOTICE.md) lists what is covered separately.

## Related projects

- [Cubature](https://github.com/orthrus-research/Cubature): cubic world storage, delivery and
  lighting; supplies cubes to Quadrature
- [Riven](https://github.com/orthrus-research/Riven): terrain generation; supplies distant terrain
  without building cubes
- [OrthLib](https://orthrus.cc/projects/orthlib): shared library; carries the interface other mods
  use to reach Quadrature

---

<sub>Quadrature is an [Orthrus Research](https://orthrus.cc) project ·
[All projects](https://orthrus.cc/projects) · [Texts](https://orthrus.cc/texts) ·
[Discord](https://discord.gg/qCVqhXtSzR)</sub>

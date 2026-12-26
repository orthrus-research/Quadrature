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

In development: Phases 0 to 3 are closed and Phase 4, distant terrain replacing Distant Horizons, is in progress. By
default the mod checks the platform, stops with a message where it is not supported, draws near terrain meshed from
Cubature's cube source in the whole frame's reversed depth, and times each stage of the frame on the CPU and the GPU.
Without Cubature the game stops at loading with a message, unless `-Dquadrature.terrain=game` leaves terrain to the
game. With Cubature installed, that option needs Cubature's reference build, the last that lets the game draw cubic
worlds. Behind switches, off by default, it draws distant terrain sampled from the client terrain preview
(`-Dquadrature.distant=own`) and a shading stage handed over in a folder (`-Dquadrature.stage=true`).
[PLAN.md](docs/PLAN.md) gives each phase's status.

## What Quadrature draws

- **Near terrain:** meshed directly from cubes.
- **Distant terrain:** as levels of detail.
- **Entities and block entities:** hosted from the game's own renderers.
- **Lighting and post-processing:** through its own shaders.
- **Connected textures:** from pack and mod files ([docs/CONNECTED_TEXTURES.md](docs/CONNECTED_TEXTURES.md)).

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

You need JDK 26 (the project builds with Temurin); the Gradle wrapper fetches Gradle. Python 3 runs the tool
tests, and `glslangValidator` is needed only for `./gradlew validateShaders`. The platform and the Cubature and OrthLib
files the build compiles against come from [orthrus-set](https://github.com/orthrus-research/orthrus-set), the shared
build settings of Orthrus Research's mods. `set.pin` names the revision, and a plain clone builds with nothing beside
it:

```sh
./gradlew build
python3 -B -m unittest discover -s tools/tests -p 'test_*.py'
```

Use `gradlew.bat` on Windows. To build against a local clone of the Set instead, pass `-Pset.dir=<clone>`. The build
writes the mod, its sources and a development-name (`-mcp`) jar to `build/libs`, and the NVIDIA bridge,
`quadrature-nvidia-<version>.jar`, to `quadrature-nvidia/build/libs`. The bridge needs no NVIDIA SDK; built without one,
it holds no NVIDIA material and its DLSS reports unavailable. [ARCHITECTURE.md](docs/ARCHITECTURE.md) covers building it
with a DLSS SDK.

Pre-releases, when there are any, are on the
[releases page](https://github.com/orthrus-research/Quadrature/releases); otherwise build from source.
[CHANGELOG.md](CHANGELOG.md) says what each version holds.

`./gradlew runClient` starts a development client. It has no Cubature, so own terrain needs an instance with it. The
development switches are described in [API.md](docs/API.md) and [PLAN.md](docs/PLAN.md). Three more:
`-PconventionalDepth` turns off reversed depth, `-Pprobe=offscreen` or `visible` runs a development stage inside the
world pass, and `-PtestMemoryFloorMiB=<n>` raises the GPU memory floor to show the stop screen.

[VERIFICATION.md](docs/VERIFICATION.md#checks) says what each check covers. [graphics.json](graphics.json) is the
graphics floor. The root module is the Minecraft host; `core` has no Minecraft dependency. To contribute, open a pull
request against `main`; the maintainers land it with Workbench, and [project.toml](project.toml) lists their checks.

## Documentation

| Document | Contents |
| --- | --- |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Standing decisions and their reasons |
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | How the pipeline is put together |
| [docs/API.md](docs/API.md) | Each technique's switches, entry points and costs |
| [docs/PLAN.md](docs/PLAN.md) | Phases and what closes each one |
| [docs/REQUIREMENTS.md](docs/REQUIREMENTS.md) | What each part of the pipeline must do |
| [docs/CONNECTED_TEXTURES.md](docs/CONNECTED_TEXTURES.md) | Connected texture file format |
| [docs/DISTANT.md](docs/DISTANT.md) | Distant terrain |
| [docs/CUBE-SOURCE.md](docs/CUBE-SOURCE.md) | What Quadrature relies on from Cubature |
| [docs/DIAGNOSTICS.md](docs/DIAGNOSTICS.md) | Where frame time goes, by mod |
| [docs/VERIFICATION.md](docs/VERIFICATION.md) | Capture, comparison and checks |
| [docs/BASELINE.md](docs/BASELINE.md) | Measurements taken before Quadrature |
| [docs/PROVENANCE.md](docs/PROVENANCE.md) | Where each technique came from |
| [docs/research/](docs/research/README.md) | Research findings |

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

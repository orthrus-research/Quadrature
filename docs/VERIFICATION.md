# Verification

How rendered frames are captured and compared, and what is checked before a build reaches a GPU.
This describes what exists; requirement 13 in [REQUIREMENTS.md](REQUIREMENTS.md) states what
verification must eventually cover. The commands below are the maintainers' (`wb run <command> key=value ...`);
the public build is `./gradlew build`.

## Checks

The maintainers' landing tool, Workbench, runs Quadrature's checks from a clean clone, on the JDK the set's
platform names (Temurin 26.0.2.1+1), and keeps the passes; a landing needs the gate list passed. Each check is
one Gradle task or one test command, listed in [project.toml](../project.toml):

| Check | What it checks |
|---|---|
| `build` | The build against the OrthLib and Cubature files the set names (from the Store, re-hashed before any compile), and the tests of every module |
| `mixins` | Quadrature's Mixins applied to the game's classes offline by OrthLib's `mixinkit`, strictly, so that an injector that hooks nothing fails: by development names, then from the shipped JAR through its refmap to the classes renamed to production names; no `@Shadow` (`tools/mixin_check.py --refmap`) |
| `shaders` | Every GLSL stage the mod's classes hold, written out without a game (`./gradlew dumpShaders`) and compiled by glslang (`./gradlew validateShaders`) |
| `tools` | The tests of the Python tools in `tools/` |

```powershell
wb check                                  # the worktree you stand in, its changes included
wb check --with orthlib=<ref or folder>   # against a stand-in for a sibling's line; no pass is recorded
wb run ci.status project=quadrature       # whether HEAD's tree has passed the gate list
```

A changed program is validated this way before it runs on a GPU. Nothing in these checks starts
the game: game runs are Workbench sessions on the GPU host.

## Capturing

Frames come from game runs on the host's GPU, which Workbench plays as sessions of Riven's launch
under the machine's one GPU lease. Quadrature is one of that launch's members (`quadrature:mod`,
the JAR the set's line names by SHA-256, the one CI built), so the game runs the bytes the build
made and the instance's receipt records them:

```powershell
wb play riven --tour tools/tours/<tour>.json --window 1920x1080 --jvm client:-Dquadrature.terrain=own
```

`wb play` resolves the launch at the set revision it stands on, builds the instance from the
launch file (or reuses it), and plays the tour: a server and a client, the player teleported
through the tour's views, one screenshot per view, filed by label as `tour/NN-<label>.png` in
the session folder, and both games closed. A tour fixes the time of day and the weather with
its first view's commands. The session's JVM options, window and views go into its
`session.json`, never into the instance. `--fresh-world` starts a tour on a new world;
`--measure` plays it as evidence on a fresh copy of the instance.

## Comparing

```powershell
wb run frames.compare reference=REFERENCE candidate=CANDIDATE profile=near --out OUT
wb run frames.measure 'runs=["RUN_A", "RUN_B", "RUN_C"]'
wb run frames.check run=RUN other=OTHER_RUN_OF_THE_INSTANCE
wb run frames.quality reference=REFERENCE candidate=CANDIDATE
```

`compare` matches frames by file name and passes only if every frame passes; otherwise it
settles as a finding that names the frames that failed. A pixel counts as changed when any
channel differs by more than the profile's `channelThreshold`; a frame passes when its
changed fraction and its mean absolute difference are within the profile's limits. A
missing, extra or resized frame fails, and so does an empty comparison. It writes
`report.json` and, for each failed frame, the reference in gray with changed pixels in red.
The commands are deterministic, so Workbench keeps their results: the same frames under the
same profile are scored once.

`measure` reports the differences between repeated captures without judging them. It is
how a profile's limits are set: a limit below the noise of two identical runs cannot pass.

`check` names the frames of a run that differ from another capture of the same instance in
a fifth of their pixels or more, and exits 0 only if there are none. Such a frame was
captured facing elsewhere. Twice on 2026-11-15 a game-drawn reference held one: 76% and 87%
of pixels apart from every other run of the view, in a different view each time. The
client's log shows the same teleports at the same times as the good runs, no step retried
and every cube loaded; only the game's count of chunks drawn differs, 403 for 411 and 315
for 319. The camera stood in the right place and faced another way; the cause is not
established. A reference is checked against the settling run before anything is scored
against it, and retaken when a frame is named. `compare` marks such a frame as not the
same view.

| Profile | Use |
|---|---|
| `exact` | Frames must be identical |
| `near` | Near terrain only: 0.1% changed, mean 0.05 |
| `repeat` | Distant terrain shown, captured settled: 2% changed, mean 1.0 |

`repeat`'s limits were set on 2026-11-13 from runs with Distant Horizons drawing the distance
(measured repeatability, below). Quadrature's own distant terrain, captured settled, passes it
with a worst changed fraction of 0.0012% (settled captures, below).

`profile` also takes the path of a profile of one's own: a JSON file with `channelThreshold`,
`maxChangedFraction` and `maxMeanAbsolute`.

`quality` scores frames meant to differ from a reference, such as a scaled picture against the
native one: PSNR, structural similarity, and edge detail, the frame's mean luma gradient over the
reference's.

## Stage times by view

A client run with `-Dquadrature.frameLog=true` logs a stage report every five seconds: the
median and 95th percentile of each stage's CPU and GPU time over the last 256 frames, about
two seconds, and the terrain summary. A tour captures a view once the player has held still
for the settle time, 400 ticks, and with distant terrain once its picture has settled (Settled
captures, below), so the last report before a capture is that view.

```sh
python tools/stage_views.py views LOG [--tour TOUR] [--stage NAME]
python tools/stage_views.py summary LOG [LOG ...] [--stage NAME] [--json OUT]
```

`views` prints a row per captured view: the stage's times, the meshes still waiting, the
cubes the main view saw and the vertices of the last frame. A view is settled when no mesh
waits at its report. A view whose terrain is still arriving draws less and reads cheaper,
so `summary` takes its statistics over the views settled in every log it is given, which
makes runs of different settings comparable view for view. It also gives the median over
all of a log's reports, the statistic stage reports were read by before 2026-11-18, which
mixes settled views with the loading between them.

## Recorded results

Formal results are kept in Workbench's ledger, one database for the runs, findings and costs of
every project. A run records what ran (client jar, Cubature, Riven, options, tour, window, radius)
and where (operating system, host, card and driver), and its measurements one value a row: the
tier benchmark's probes, each captured view's stage times (`tools/stage_views.py summary --json`)
and the per-frame scores of a `frames.compare` report. A finding states a result in a sentence or
two, is established, a hypothesis, refuted or superseded, and names the runs it rests on and the
Workbench jobs whose evidence it keeps. The ledger holds every run and finding Quadrature recorded
before it.

```powershell
wb run ledger.add-run label=LABEL 'fields={"card": "...", "tour": "..."}' 'measurements=[{"source": "stage", "view": "...", "metric": "...", "value": 0.0}]'
wb run ledger.add-finding id=ID title=T statement=S status=established 'runs=["A", "B"]'
wb run ledger.runs like=PATTERN
wb run ledger.findings status=established
wb run ledger.show ref=LABEL_OR_ID
wb run ledger.query 'sql=SELECT ...'
```

A tier benchmark record holds every tour an instance played. `ledger.query` opens the ledger
read-only and adds `median(x)`: a place's repeated probes carry the odd clock dip, which a mean
takes in.

The ledger also keeps what machines cost, as Workbench's `vast` commands record it. A machine is
ours or a rented host by the provider's machine id, with its specs (card, effective cores, CPU,
memory, PCIe and memory bandwidth, network). An offer is a host's listing seen on the market at a
moment, with its price; a rental holds each phase's time (to running, to SSH, upload, bootstrap,
the plan's work, fetch), the bytes moved, its price when rented and once created, and its outcome;
charges are what the provider billed, by instance, day and kind (GPU, disk, bandwidth). A run
names its machine or rental.

```powershell
wb run vast.market            # a market snapshot: each reference card's offers, asked three times
wb run vast.charges days=7    # the charges billed in the last seven days
wb run ledger.costs
wb run ledger.calls since=2026-11-20
```

The view `ledger_rental_cost` sets each rental's specs, time and price beside its estimated cost
(time by price) and its billed cost; `ledger_run_cost` shares a rental's cost among its runs and
counts the places each benchmarked, so that the cost of a measurement can be compared across
hosts. Offers are recorded with the provider's own field names.

Every request made to the provider is kept in `ledger_api_call`: the time it was sent (UTC, to
the millisecond), the endpoint, the request body (never a credential), the status, how long it
took, and the response, compressed (`inflate(response)` gives its JSON). Each offer a listing
returned is an observation at that time, with the price split as listed: the host's price for
the card (`dph_base`), the default disk's hourly cost, the floor for an interruptible rental
(`min_bid`) and discounts. `ledger_offer_price` adds the hour and weekday of each observation and
the machine's specs and host; `ledger_price_change` lists each listing's changes of price or bid
floor between consecutive observations. A model of the average price is a grouping of
`ledger_offer_price`, for example by card, effective cores and hour:

```sql
SELECT gpu, cpu_cores_effective >= 8 AS cores_8, hour, count(*) AS n, median(dph) AS dph, median(min_bid) AS bid
FROM ledger_offer_price WHERE observed >= '2026-11-20' GROUP BY 1, 2, 3;
```

The search samples: one request returns part of the matching offers and the next another part,
so a snapshot asks each card several times. A listing changes price between observations minutes
apart (a host's price and the interruptible floor both move), so a price series needs snapshots
taken regularly.

## Measured repeatability

Measured 2026-11-13: the forest tour (`forests-2485331`, 17 views, 1280 by 720) captured
three times on each of two fresh instances (seed 2485331, scale 4, vanilla near renderer),
channel threshold 8.

| Instance | Pair | Identical frames | Worst changed fraction | Worst mean difference |
|---|---|---|---|---|
| Near terrain only | Run 1 against run 2 | 3 of 17 | 0.93% | 0.116 |
| Near terrain only | Run 2 against run 3 | 13 of 17 | 0.055% | 0.018 |
| With Distant Horizons | Run 1 against run 2 | 0 of 17 | 21.9% | 11.05 |
| With Distant Horizons | Run 2 against run 3 | 1 of 17 | 1.67% | 0.73 |

What changed in each case:

- **Distant terrain, first run.** Views with a horizon changed by 1.8% to 21.9%: distant
  terrain was coarse placeholders in run 1 and refined in run 2. A capture fires after a
  fixed number of ticks, before refinement finishes; later runs load it from disk.
- **Distant terrain, settled.** Up to 1.67% still changes on the horizon. The source has
  not been identified.
- **Near terrain, first run.** One view (`16-temperate_rainforest-near`) changed by 0.93%:
  patches of ground under the canopy lit differently. The same 0.9297% appeared on both
  instances between runs 1 and 2 and was gone between runs 2 and 3. The two instances'
  run 1 frames are pixel-identical to each other, as are their run 2 frames, so the
  first-run state is deterministic; in every changed pixel run 1 is the darker. Light on
  freshly generated terrain differs there from light after a save and reload. Every other
  view changed by 0.086% at most.
- **Near terrain, settled.** One view changed by 0.055%; the rest by nothing, or by a few
  pixels under the threshold.

What this establishes:

- The capture process repeats. Without distant terrain, a settled instance reproduces
  13 of 17 frames exactly.
- The first run on a fresh instance is not a valid reference, with or without distant
  terrain. Capture a tour once to settle the instance and discard that run.
- `near.json` passes run 2 against run 3 on the near-terrain instance and fails run 1
  against run 2 on view 16. `repeat.json` passes run 2 against run 3 with Distant Horizons
  and fails run 1 against run 2 on nine frames.

### Settled captures

With Quadrature's own distant terrain, a capture after the fixed hold alone does not repeat: tiles
are still arriving when it fires. Measured 2026-11-24 on Riven's forest tour (`forest-8675309`,
8 views, seed 8675309, view distance 12): a fresh join wants 912 to 1,008 tiles over seven levels,
and the coarsest take about 5.5 s each to sample, so the first view's tiles are all stored about
2,400 ticks after the 400-tick hold; later views took 0 to 370 ticks more. Captured after the hold
alone, run 2 against fresh copies restoring its world passed `repeat` in 3 of 5 copies, failing on
far terrain still arriving and on the line where near terrain meets distant terrain.

`DistantHook.settledPasses()` counts the world passes in a row whose picture is settled: every tile
the selection wants that can arrive is stored (a failed or spared tile will not), none is being
built, none kept past its rings waits for its replacement, the last one stored has faded in, near
terrain has no cube waiting to be meshed, and the cube source calls its view settled
(`settled(20)`) for a held box around the viewer. `DistantHook.unsettled()` says what the last
pass still waited on. A capture meant to repeat waits for some of these passes after its hold
(Riven's tour waits for 40 and fails the view at 6,000 ticks). Captured so, on the same tour,
run 1 on a fresh world, run 2 on its world and five fresh copies restoring run 2's kept world:
every copy passed `repeat` against run 2 in all 8 views, 31 of the 40 frames byte-identical to
run 2's, the worst changed fraction 0.0012% and the worst mean difference 0.14 (view 01, every
changed pixel within 4 of run 2's). Run 1 against run 2 passed the same way. The first view waited
2,308 to 2,442 ticks past the hold in every run, the others 0 to 367: the horizon noise of the
captures after the hold alone was terrain still arriving.

Animated textures break this for water. Measured 2026-11-20 on the water tour
(`bricks-water-8675309`, seed 8675309, 7 views, no distant terrain): the game's terrain played twice
on a fresh instance changed the three views of water from above by 0.50% to 2.16%, in pixels
scattered over every surface under water, because the water texture's animation stands at a
different frame in each capture. With `-Dquadrature.textures.still=true`, which holds every animated
texture of the block atlas at the frame stitched first, the same pair on another fresh instance
changed those views by 0.0000% to 0.0594%. Hold textures still in every run of an instance whose
views show water, lava or fire, the game's runs as well as Quadrature's.

## Quadrature against the vanilla reference

Measured 2026-11-13, at the commit that added the timed baseline graph. Quadrature was
installed from its JAR on a fresh instance prepared like the near-terrain reference (seed
2485331, scale 4, no Distant Horizons), the forest tour was captured twice, and the second
run was compared with the reference's settled run under `near.json`.

| Result | |
|---|---|
| Frames passing | 17 of 17 |
| Pixel-identical frames | 6 |
| Worst changed fraction | 0.039% (`07-boreal_forest`, the same view that differs between two vanilla runs) |

At this commit Quadrature observes the game's world pass and draws nothing, so this shows
that observing it does not change the frame. Stage times from that run, at the last view,
medians: opaque terrain 0.73 ms on the CPU and 2.55 ms on the GPU; translucent terrain
0.12 ms and 0.31 ms; all stages together 1.09 ms and 2.89 ms.

## A stage of Quadrature's own

Measured 2026-11-13 on one instance prepared like the near-terrain reference, with reversed
depth on, the forest tour captured after a settling run, under `near.json`.

| Comparison | Result |
|---|---|
| Probe drawing into its own framebuffer, against no probe | 17 of 17 pass; 16 identical, one at 0.077% |
| Probe also drawing into the frame: reversed against conventional depth | 16 of 17 pass, worst 0.042%; one view at 1.6%, where the conventional run shows two coplanar surfaces fighting |

## Own terrain against the game's terrain

Own terrain is scored against a game-drawn run of the same instance, not against the
near-terrain reference instance, because light around some terrain differs between
instances prepared identically. In `07-boreal_forest` a tree's trunk and the grass at its
foot are 1.6 times brighter in 5 of 24 instances than in the other 19, about two sky-light
levels; an instance shows the same value in every run, in the game's own draw as in
Quadrature's. A game-drawn run of a bright instance fails that view against the reference
at 0.31% and differs in no other view by more than 0.013%. The cause is not established;
it lies in the world's light, which is Cubature's.

Since the game's chunk system is taken over (D24), the game draws a cubic world only with
Cubature's reference build, the last that carries its integration with that system
(Cubature's reference build), and an instance holds one Cubature for all its runs. A game-drawn reference is
therefore taken in an instance prepared with the reference build; a run of the current
Cubature is set beside a run of the reference build in a second instance prepared with a
copy of the first one's world (Riven's `adopt_world`), whose saved light is the same.

Measured 2026-11-15 on a fresh instance prepared like the near-terrain reference, with the
Cubature build that carries the cube source. The forest tour was captured four times: the
game's terrain to settle the instance, the game's terrain again, `-Dquadrature.terrain=own`,
and own terrain drawing every meshed cube in the view (`-Dquadrature.terrain.visibility=all`).
The third run is compared with the second under `near.json`.

| Result | |
|---|---|
| Frames passing | 17 of 17 |
| Worst changed fraction | 0.0624% (`07-boreal_forest`, 452 of its 575 changed pixels on the river) |
| Changed pixels, all 17 views | 1,680, of which 1,228 lie outside the river |

| View | Changed | View | Changed | View | Changed |
|---|---|---|---|---|---|
| 01 | 0.0077% | 07 | 0.0624% | 13 | 0.0125% |
| 02 | 0.0022% | 08 | 0.0041% | 14 | 0.0013% |
| 03 | 0.0078% | 09 | 0.0059% | 15 | 0.0214% |
| 04 | 0.0056% | 10 | 0.0015% | 16 | 0.0059% |
| 05 | 0.0154% | 11 | 0.0092% | 17 | 0.0144% |
| 06 | 0.0042% | 12 | 0.0009% | | |
Three things the game does are reproduced to reach this:

- **The light map's filter.** The game restores the light map's linear filter inside the
  draw Quadrature replaces, so Quadrature sets it itself; without that, faces flickered
  between two light levels and up to 6.8% of pixels differed.
- **When a cube is meshed.** Beyond 24 blocks from the player the game meshes a cube only
  once the six cubes sharing a face with it are loaded, and a cube that cannot be meshed
  keeps the mesh it has. Without the rule Quadrature drew terrain at the horizon that the
  game does not, and 11 of 17 views passed against the reference instance.
- **The chunk matrix.** After moving to a chunk the game multiplies by a matrix each render
  chunk carries: a scale of 1.00000095 and an offset of 7.62939453e-06 on each axis. It
  moves a vertex by at most 2.3e-05 blocks, a few thousandths of a pixel on a face one and
  a half blocks away, which is enough to carry a boundary between two rows of a texture
  across a pixel center. Without it 14 of 17 views passed, 9,580 pixels differed, and the
  differences were rows one pixel high, up to 433 pixels long, where Quadrature showed the
  game's row above. Quadrature applies the matrix while the vanilla image is the reference.

What remains outside the river is single pixels with no direction: as many match the
game's image moved one pixel up as down, left as right; on the instance measured when the
matrix was added, 935 of 1,251 changed pixels had no changed neighbor. In a test that let
the driver compose the same matrices and used the fixed-function transform, 465 pixels
differed, 375 of them on the river. The rest is therefore attributed to composing the
matrices in single precision outside the driver and multiplying by them in two steps in
the shader. That attribution comes from the code, not from a measurement.

### The river in view 07

The river in `07-boreal_forest` is water, whose texture the game animates. Inside a box
around it (x 1000 to 1279, y 540 to 719, 5.5% of the frame) two captures with the animation
running differ by anything from nothing to 1,158 pixels, which at its largest fails the view
alone (0.143% while its terrain differs by 0.019%), whatever was changed between them. With
`-Dquadrature.textures.still=true` in every run of the instance the river stands still:

| Pair, one fresh instance, 2026-11-21, textures still | Changed in the box | Changed elsewhere in the view | The tour under `near.json` |
|---|---|---|---|
| The game's settling run against its reference | 0 | 63 | 17 of 17 |
| The game's reference against a second reference after the run below | 0 | 0 | 17 of 17, every view identical byte for byte |
| Own terrain, no switches, against the game's reference | 50 | 1,001 | 17 of 17, worst 0.0579%, view 07 0.0189% |

The forest tour, like any tour that shows water, therefore runs with textures held still in
every run of its instance, the game's runs included; a run with the animation scored against
one without it differs by the animation.

### What a view sees

What is drawn is found once per view per frame by a search outward from the cube the eye
is in, through the faces of cubes that see each other ([ARCHITECTURE.md](ARCHITECTURE.md),
section 6.4). Set beside the chunks the game selected, on settled frames of the run above,
121 times across the tour:

| | With the search | Every meshed cube in the view |
|---|---|---|
| Cubes drawn, median per frame | 383, the game 365 | 1,145, the game 400 |
| Drawn by Quadrature and not by the game, all comparisons | 446 | 90,583 |
| Draws per settled frame, average and most | 963 and 1,370 | 2,243 and 3,631 |
| Opaque terrain at the last view, CPU | 0.74 ms | 1.26 ms |
| Opaque terrain at the last view, GPU | 2.27 ms | 2.48 ms |

The game's own draw took 0.65 ms on the CPU and 2.36 ms on the GPU at that view. On an
earlier instance the search's draw took 0.54 ms against the game's 0.69 ms. All were timed
with the comparison running.

- **The frames agree.** The two own-terrain runs differ in no view by more than 0.0275%,
  and outside the river by no more than 0.0075%; four views are pixel-identical and two
  more have no pixel over the threshold. The cubes the search leaves out change no pixels.
- **What the search still draws beyond the game.** 197 of the 446 because none of the
  cube's six neighbors was reached by the game, 88 where the game was blocked from some
  neighbors by line of sight and from the others by direction, 87 where the game would have
  had to travel back the way it came, 60 where every reached neighbor blocked the line of
  sight, and 14 whose box lies just outside the game's frustum. The search admits ways on
  that the game's does not; none of these cubes changes a pixel.
- **What the game draws and Quadrature does not.** One cube in one comparison of 121, in
  the second a teleport lands: the cube beside the camera, which the cube source did not
  report as loaded while the game still held a mesh for it. No search can draw it. Every
  other comparison has none.
- **The search costs** 0.25 ms when it runs, and is kept while neither the view nor any
  cube's links change: 29,498 of 43,621 frames reused the last one. Finding the face links
  adds nothing measurable to meshing: 1.15 ms a cube.
- **A second view.** A view along the sun's direction holding what the player's view sees
  is found every frame and not drawn: 1,914 cubes on average, 2,315 at most, in 0.15 ms.

### Terrain memory and submission

Meshes lie in an arena of pages and each layer is drawn with one indirect multi-draw per
page ([ARCHITECTURE.md](ARCHITECTURE.md), sections 6.3 and 6.4). Measured 2026-11-15 on
three fresh instances prepared like the near-terrain reference; every own-terrain run is
compared under `near.json` with a game-drawn run of its own instance, and all were timed
with the selection comparison running. Times are for the opaque terrain stage: the median
and the most over the reports of a tour, one every five seconds.

Pages mapped for writing for as long as they exist were built first.

| One instance | Game | Mapped pages, indirect | Mapped pages, one call per cube and layer | A buffer per cube and layer |
|---|---|---|---|---|
| Frames passing | reference | 17 of 17 | 17 of 17 | 17 of 17 |
| Worst changed fraction | | 0.0224% | 0.0581% | 0.0571% |
| Draws per settled frame, average and most | | 34 and 42 | 928 and 1,370 | 904 and 1,370 |
| CPU, median and most | 0.64 and 1.22 ms | 0.96 and 6.50 ms | 0.66 and 6.09 ms | 0.65 and 5.86 ms |
| GPU, median and most | 1.54 and 2.36 ms | 7.40 and 28.11 ms | 6.58 and 16.77 ms | 1.73 and 2.32 ms |
| Frames per second at the captures, least | 120 | 43 | 57 | 119 |

The image is the same in all three; the GPU time is not. With mapped pages it follows the
vertices drawn, 2.4 to 3 ms per million whatever the number of pages, where a buffer per
cube and layer draws the last view's 7.1 million in 2.3 ms. The driver's own messages name
the cause. For a mapped page: "has been mapped WRITE_ONLY in SYSTEM HEAP memory" and "will
use SYSTEM HEAP memory as the source for buffer object operations". For a page created
with dynamic storage only, never mapped and written through the driver: "will use VIDEO
memory as the source for buffer object operations". On a second instance, with nothing
else changed between two runs:

| Second instance | Mapped pages | Pages written through the driver |
|---|---|---|
| GPU, median and most | 5.36 and 21.52 ms | 1.76 and 2.32 ms |
| CPU, median | 0.77 ms | 0.41 ms |
| Placing a mesh, each and the worst frame | 0.007 and 3.19 ms | 0.009 and 1.57 ms |
| Frames per second at the captures, least | 47 | 120 |

Pages are therefore written through the driver. Scored on a third instance:

| Third instance | Game | Indirect | One call per cube and layer |
|---|---|---|---|
| Frames passing | reference | 17 of 17 | 17 of 17 |
| Worst changed fraction | | 0.0507% (`07-boreal_forest`) | 0.0214% (`15-temperate_rainforest`) |
| Changed pixels, all 17 views, and outside the river | | 1,593 and 1,255 | 1,263 and 1,239 |
| Cubes drawn, median per frame | 365 | 383 | 383 |
| Draws per settled frame, average and most | | 35 and 42 | 938 and 1,370 |
| CPU, median and most | 0.63 and 1.34 ms | 0.58 and 6.05 ms | 0.59 and 6.01 ms |
| GPU, median and most | 1.62 and 2.40 ms | 1.43 and 2.33 ms | 1.57 and 2.45 ms |
| CPU and GPU at the last view | 0.71 and 2.40 ms | 0.40 and 2.15 ms | 0.56 and 1.97 ms |
| Frames per second at the captures, least | 120 | 120 | 119 |

- **The two ways of drawing agree.** They differ in no view by more than 0.0868%, 770 of
  904 changed pixels on the river; five views are identical byte for byte. In 122
  comparisons the game drew no cube that Quadrature did not.
- **Commands.** 968 a settled frame on average and 1,370 at most, for 396 cubes, written
  in 0.11 ms. The light view's list, written and not drawn, is 3,888 commands on average
  and 4,872 at most, in 0.12 ms.
- **Memory.** 14 pages, 896 MiB, for 592 MiB in use at the end of the tour, 584 MiB of
  meshes and 8 MiB lost to rounding sizes up to a granule. Up to 714 MiB was freed and
  free for reuse during the tour and 292 MiB at its end: a freed block is reused only by
  a mesh of the same size. No mesh was refused.
- **Reuse.** At most two fences were open at once, and no more than 0.4 MiB was waiting on
  one.
- **Placing.** 0.012 ms a mesh. The worst frame spent 8.7 ms placing in one run and 2.5 ms
  in the other, against the budget of 1 ms; a buffer per cube and layer spent 19.4 ms in
  its worst. What the worst frames hold is not established.
- **The first game-drawn reference of the third instance was retaken.** Its view
  `09-boreal_highlands` showed another place, 76% of pixels apart from every other run of
  that view, while the own-terrain runs matched the settling run's there within 0.006%.
  The cause in the capture is not established.

Free blocks were then split and joined, pages made ahead of need, and placing capped at
1 ms a frame. Scored on a fourth instance, the two ways of reusing blocks in one build:

| Fourth instance | Game | Reuse by exact size | Blocks split and joined |
|---|---|---|---|
| Frames passing | reference | 16 of 17 | 17 of 17 |
| Worst changed fraction | | 0.1158% (`07-boreal_forest`) | 0.0310% (`07-boreal_forest`) |
| Changed pixels, all 17 views, and outside the river | | 2,190 and 1,264 | 1,391 and 1,240 |
| Pages and memory taken | | 14, 896 MiB | 10, 640 MiB |
| In use at the end and at most | | 592.1 and 594.5 MiB | 592.1 and 594.5 MiB |
| Taken over in use, at the end | | 151% | 108% |
| Draws per settled frame, average and most | | 35 and 42 | 18 and 30 |
| CPU, median and most | 0.63 and 0.94 ms | 0.53 and 5.78 ms | 0.49 and 5.66 ms |
| GPU, median and most | 1.57 and 2.31 ms | 1.79 and 2.38 ms | 1.72 and 2.32 ms |
| Placing a mesh, each and the worst frame | | 0.012 and 3.47 ms | 0.010 and 1.79 ms |
| Frames per second at the captures, least | 119 | 120 | 120 |

- **The frame that fails** does so on the river: 926 of the tour's 2,190 changed pixels lie
  in its box, and outside it the two runs differ from the game by 1,264 and 1,240 pixels.
  The two runs differ from each other in no view by more than 0.0352%, 284 of 426 changed
  pixels on the river; five views are identical byte for byte.
- **Memory follows the most in use, not what is in use.** Between views everything is
  unloaded and use falls as low as 15 MiB; pages are not given back. With joining the
  free memory lies in few ranges: 1 to 20 through the tour and 96 at its end, the largest
  40 MiB.
- **Fewer pages are fewer draws**, since a layer is drawn with one call per page.
- **Making a page** takes 0.05 ms on average and 0.12 ms at most, and with pages made
  ahead none was made in the way of a mesh. It is not what the worst frames hold.
- **The worst frame held one mesh**, 37.4 KiB, in both runs, and placing it took 3.47 and
  1.79 ms; the cap stopped meshing in one frame of each run. A cap between meshes cannot
  bound one placement.
- **The first game-drawn reference was retaken**: its view `04-cold_rainforest-near` was
  captured facing elsewhere, which `frames.check` names.

Where that one placement's time goes was looked for on a fifth instance, with every write
through the driver timed and those over 0.5 ms logged, and beside it a second way of
writing: a frame's meshes staged in one buffer whose storage is replaced each frame, then
copied into their pages on the GPU.

| Fifth instance | Written into the page | Staged and copied |
|---|---|---|
| Placing a mesh, each | 0.011 ms | 0.039 ms |
| The worst frame | 1.91 ms, one mesh of 37.4 KiB | 5.38 ms, one mesh of 859 KiB |
| GPU, median and most | 1.13 and 2.25 ms | 1.27 and 2.29 ms |
| Frames per second at the captures, least | 115 | 120 |

- **The driver's write is not the stall.** One write in the tour took over 0.5 ms: 0.56 ms,
  the first into the first page. The worst frame's 1.91 ms is therefore spent in placing
  outside the driver. In four runs it was the same event: one mesh of 37.4 KiB within the
  first seconds after the world starts, about the thousandth placed, and no later frame
  exceeded it. What it is has not been established.
- **A further run of the same build, scored:** 17 of 17 against a game-drawn run of the
  instance, the worst `07-boreal_forest` at 0.0648%, 1,701 changed pixels and 1,246 outside
  the river; CPU 0.44 ms and GPU 1.57 ms at the median against the game's 0.63 and
  1.71 ms. Its worst frame placed one mesh of 250 KiB in 2.81 ms and two frames were
  stopped by the cap. Five writes took over 0.5 ms and none over 0.81 ms: two were the
  first into a page, three went to a page drawn from in the frame before.
- **Copying loses.** It takes longer per mesh and in its worst frame, and for each of the
  10 pages the driver reported "is being copied/moved from VIDEO memory to HOST memory".
- **Writing a page once when it is made** was built and not measured: the first write into
  a page is not what takes long.

The driver also warns, on every frame of every run, that texture object 0 is bound to
texture units 0 to 3 without a base level. The warning is raised outside the terrain draw.

### The light's view

The view along the light is drawn for depth alone ([ARCHITECTURE.md](ARCHITECTURE.md),
section 4.7). Measured 2026-11-15 on a fresh instance: the game's terrain twice, own
terrain, and own terrain with `-Dquadrature.shadow=true`. Times are for the opaque terrain
stage, in which the light's view is drawn.

| | Game | Own terrain | Own terrain, the light's view drawn |
|---|---|---|---|
| Frames passing | reference | 17 of 17 | 17 of 17 |
| Worst changed fraction | | 0.0214% (`15-temperate_rainforest`) | 0.0495% (`07-boreal_forest`) |
| Changed pixels, all 17 views, and outside the river | | 1,233 and 1,230 | 1,561 and 1,241 |
| CPU, median and at the last view | 0.80 and 0.93 ms | 0.72 and 0.67 ms | 1.05 and 0.70 ms |
| GPU, median and most | 1.58 and 2.23 ms | 1.61 and 2.22 ms | 2.64 and 4.51 ms |
| Frames per second at the captures, least | 119 | 119 | 119 |

- **The player's image is unchanged.** With and without the light's view, 13 of 17 views
  are identical byte for byte; 384 pixels differ over the tour, 362 of them on the river
  and 22 elsewhere.
- **What it costs.** Between its own two timestamps the draw takes 2.08 ms of GPU time on
  average and 3.81 ms at most. On the client thread the draw takes 0.18 ms and writing
  its commands 0.24 ms. The first frame, which makes the target and compiles the program,
  took 22.6 ms.
- **What it draws.** Every meshed cube the client holds: at the last view 4,090 cubes and
  8,749 commands in 30 draws, where the player's view drew 497 cubes.
- **The game's threshold** for a cutout layer, read where the game sets it, was 0.5.
- **The depth as an image.** With `-Dquadrature.shadow.image=true` the depth is written as
  a gray image, nearer the light brighter, once for each place the player stands still at:
  10 over the tour. About half of each holds depth, the square of cubes the client holds
  inside the larger box, with the terrain's relief and tree crowns in it.
- **The generation** changed on every frame, since the sun moves. A second generation,
  added after this run, changes only when a mesh changes or the box moves to another
  texel.
- **The driver** reported no error. While the light's view is drawn it repeats its warning
  that texture object 0 is bound to texture units 1 to 3; the depth program reads unit 0.

**Its spikes against the spread, 2026-11-20.** Both layers drawn by tiles, on one fresh forest instance
(jar from tree ffd9c980), a new box spread over 8 frames in the first run and over 32 in the second, with each
frame over 2 ms of the light's GPU time counted by the layers that drew part of a new box in it:

| Spread | Frames that drew | GPU a frame that drew, mean | Over all frames | Over 1 ms | Over 2 ms: both, near, wide, neither | Worst |
|---|---|---|---|---|---|---|
| 8 | 6,384 of 43,818 | 1.044 ms | 0.152 ms | 2,074 | 565: 251, 13, 2, 299 | 15.76 ms, frame 0 |
| 32 | 4,884 of 43,945 | 0.475 ms | 0.053 ms | 245 | 10: 9, 0, 1, 0 | 15.38 ms, frame 0 |

- **A larger spread removes nearly every slow frame**, those where both layers begin a box together and those
  that redraw dirty tiles, which take the same share. The spread is 32 since this run.
- **The first frame's 15 ms was the copy of an empty box.** Split by timestamps (`quadrature.shadow.splitFirst`), the
  first frame took 0.005 ms to set state, 0.14 ms a layer to attach and clear, and 7.40 and 7.44 ms to copy each
  layer's scratch over its published one: no mesh has arrived, so the first box draws no cube and is whole at once.
  A box that drew no cube now clears the published layer instead, the same texels: the first frame took 0.55 ms
  in all, and the light's check found 0 of 16,777,216 texels differing in either layer.

### The light's depth kept, and the scene for lighting

Measured 2026-11-16 on a fresh instance: the game's terrain twice, own terrain, and own
terrain with the light's view, the scene for lighting and its buffers all on
(`-Dquadrature.shadow=true -Dquadrature.scene=true -Dquadrature.scene.gpu=true`).

| | Game | Own terrain | Own terrain, all three on |
|---|---|---|---|
| Frames passing | reference | 17 of 17 | 17 of 17 |
| Worst changed fraction | | 0.0214% (`15-temperate_rainforest`) | 0.0536% (`07-boreal_forest`) |
| Changed pixels, all 17 views, and outside the river | | 1,295 and 1,236 | 1,599 and 1,234 |
| CPU, median | 0.64 ms | 0.45 ms | 0.17 ms |
| GPU, median and most | 1.68 and 2.27 ms | 1.71 and 2.28 ms | 1.72 and 4.00 ms |
| Meshing a cube | | 1.112 ms | 1.122 ms |
| Frames per second at the captures, least | 120 | 120 | 112 |

- **The player's image is unchanged:** 13 of 17 views are identical byte for byte with and
  without the three; 829 pixels differ, 789 on the river and 40 elsewhere.
- **The light's depth** was drawn in 14,047 frames and kept in 29,510. Nearly every draw
  was for a mesh placed or released while terrain arrived after a teleport; 42 were for
  another texel and none for the light turning, since the tour holds the hour still. Over
  all frames the draw took 0.58 ms of GPU time a frame, 1.80 ms in a frame that drew.
  Client-thread time fell below own terrain's without it, because a frame that keeps the
  map neither searches the light's view nor writes its commands.
- **The scene** held 13,179 of the 15,625 cubes loaded at the last view; the 2,446 others
  are loaded and not meshed. 5,617 cubes had cells of their own, 46.6 MiB, and at most
  6,406, 53.2 MiB; the rest held one state.
- **The buffers:** 5,617 bricks in use at the end, none waiting; 43,829 bricks and 210,137
  entries copied over the tour, the whole lookup 19 times; 0.019 ms a frame on the client
  thread on average and 17.5 ms in the worst, a jump of the box.
- **The driver** reported no error.

Each cell's state was then published as well (`-Dquadrature.scene.states=true`), cubes
taken from the scene 512 a frame, and what the buffers hold read back and set beside the
scene (`-Dquadrature.scene.check=true`). On a further instance, the same four runs:

| | Game | Own terrain | Own terrain, scene with states, and the light's view |
|---|---|---|---|
| Frames passing | reference | 17 of 17 | 16 of 17 |
| Worst changed fraction | | 0.0550% (`07-boreal_forest`) | 0.1434% (`07-boreal_forest`) |
| Changed pixels, all 17 views, and outside the river | | 1,611 and 1,230 | 2,427 and 1,269 |
| CPU, median | 0.56 ms | 0.48 ms | 0.19 ms |
| GPU, median and most | 1.73 and 2.28 ms | 1.41 and 2.22 ms | 1.70 and 4.01 ms |
| Meshing a cube | | 1.120 ms | 1.166 ms |
| Frames per second at the captures, least | 120 | 119 | 119 |

- **The frame that fails does so on the river**, 1,158 of its pixels in the river's box.
  The two own-terrain runs differ in no view by more than 0.0387%: 12 of 17 are identical
  byte for byte, and of 358 changed pixels 351 are on the river.
- **What the buffers hold is what the scene holds.** 72 times over the tour the lookup
  and 16 bricks were read back, 1,136 bricks in all, each cell followed through its
  cube's list to its state number: no difference.
- **No cube was clamped,** and no state failed to fit 16 bits. The state table was sent
  289 times, once for each time a state was first met.
- **Slots in use:** 6,406 at most, 5,617 at the end, of the 15,625 there is room for.
- **Copying** took 0.027 ms a frame on the client thread on average. The worst frame took
  13.1 ms, where the jump of the box took 17.5 ms before cubes were taken a bounded
  number a frame; what that frame holds is not established, and the first frame makes
  78 MiB of buffers.
- **Meshing a cube** took 0.05 ms longer with the scene in this pair of runs and 0.01 ms
  in the pair before; meshing time varies by about that between runs.

### Coverage, the search's edge and the walk

One instance, the forest tour, each run scored against the game's terrain in the same
instance (2026-11-16).

| Run | Passing views | Worst view | Against the run with every switch off |
|---|---|---|---|
| Every switch off | 17 of 17 | 07 | |
| Coverage and the walk's check | 17 of 17 | 07, 0.0374% | 17 of 17, 12 views identical, 193 pixels changed |
| Faces | 17 of 17 | 07, 0.0379% | no pixel changed |

- **Coverage.** Of 625 columns at a settled frame, 552 have their surface meshed and 73
  have it waiting: the outermost columns, whose cubes lack a neighbor. None reads as
  having no surface or as not loaded. The map was worked out 1,146 times, in 0.46 ms on
  average and 2.5 ms at most; 166,481 cubes that cannot be meshed were asked whether they
  are empty.
- **The edge.** At the last view the search came to four of the box's six faces in 729
  steps, through no cube that is not loaded.
- **The walk.** 58,018 cubes were meshed by the walk and by the game's dispatcher and no
  layer of any differs by a byte; of 201 million blocks none was left to the dispatcher.
  The check doubles meshing, 2.1 ms a cube.
- **Faces.** The run draws through the walk and is identical to the default, but of 28.6
  million quads none became a record: 26.4 million whole faces were refused because their
  texture coordinates are not the sprite's own corners. Drawing from records, and a
  vertex array with no attributes, are not exercised by it. The builder has since taken
  the rectangle from the quad; see below.

### Coverage brought up to date

One instance with the cube source of the time, which gives surface heights; the
forest tour, own terrain, each run scored against the game's terrain in the same instance
(2026-11-16).

| Run | Passing views | Passes | Mean | Worst | Checks that differed |
|---|---|---|---|---|---|
| Coverage with its check | 17 of 17 | 786 | 0.606 ms, the check within it | 6.129 ms | 0 of 745 |
| Coverage | 16 of 17 | 847 | 0.182 ms | 3.714 ms | |

- **The map brought up to date is the map filled anew**: in 745 of 745 passes that
  brought it up to date, a second map filled anew held the same state for every column.
- **No column is left without an answer**: at every summary of both runs, no column with
  its surface meshed lacked heights from the cube source. At the last view 552 of 625
  columns have their surface meshed and 73 have it waiting.
- **Cost.** Filling the map anew on every pass, with heights asked in the pass, took
  0.558 ms on average; bringing it up to date takes 0.182 ms, of which 0.100 ms is the
  scan and 0.078 ms asking for heights. The machine was under a load that was not
  identified during the second run, in which meshes were built at a third of the first
  run's rate at the slowest, so 0.182 ms is an upper bound. The mean is within 0.46 ms.
- **The worst pass is open.** 3.714 ms came in the first 15 passes, while the world was
  loading, and one ask of the cube source for a column's heights took up to 3.345 ms of
  it. A worst pass under 2.5 ms depends on that call.
- The second run's view 03 differs by 2.66%: it was captured with 11,608 meshes still
  waiting under that load, and lacks the farthest terrain. It is not a difference of
  coverage, which draws nothing.

### A stage handed over in a folder

One instance, the forest tour, own terrain with faces, reversed depth and the targets for
shading, each run scored against the game's terrain in the same instance (2026-11-16).
The folder's manifest is of the fifth version: two passes, lighting and display, and a
diagnostic pass that probes the shadow lookup.

| Run | Passing views | View 07 |
|---|---|---|
| The check, the stage not run on the frame | 17 of 17 | 174 pixels |
| The stage run on the frame with the light's depth, not shown | 17 of 17 | 481 pixels |

- **The check passes.** At 480 by 270, with files standing for the host's inputs: of
  128,063 pixels compared, lighting's output differs from the expected at none, by at most
  0.0019 a channel; display's at none, by at most one level of 255; of 129,600, the
  probe's at none, by at most 0.0005. The driver reports no error.
- **The frame's block is laid out as it is filled.** For each of the three programs the
  driver gives the block 592 bytes at binding 0 and every one of its 13 members the
  offset the host fills it at.
- **Run on the frame**, the stage's two passes ran in all 42,966 frames at 1280 by 720
  and dropped history in 27, the tour's teleports and the first frame. Not shown, it
  leaves the player's picture as the game's. Its targets take 7.0 MiB and its display
  3.5 MiB.
- **Cost, medians over the run:** 0.043 ms on the CPU and 0.176 ms on the GPU for the
  stage, timed as a stage of its own; the two passes are not timed apart.
- **An earlier folder failed its check and the fault was the folder's.** Against a
  manifest of the third version the host's output agreed at 99.0% of pixels and showed no
  shadow at the other 1,283. The folder's program found the light view's layer in a
  function that used its output parameter as the loop's counter and returned from inside
  the loop; on this driver the caller was left with the next layer, whose scale is zero,
  and the depth's span read as nothing. The block, its offsets and the textures were as
  the host gives them now.
- **Not verified here:** the stage shown, the built scene, a light that is not straight
  overhead, a target
  kept from frame to frame, an asset of three dimensions and a target smaller than the
  window. The folder has none of the last three.

### The earlier cube source

One instance prepared with the cube source at that commit, the forest tour, own terrain
with every switch off scored against the game's terrain in the same instance (2026-11-16).

- The game's two runs: no view captured facing elsewhere; no error, no Mixin that failed
  to apply and no linkage error in the client's or the server's log.
- Own terrain: 16 of 17 views pass. View 07 fails at 0.1125% on the river alone: 885
  changed pixels in the river's box and 152 outside it, where the game's own two runs on
  this instance differ by 399 in the box.
- In 111 comparisons of what is selected, no cube the game draws is missing from what
  Quadrature draws.
- Timings are not recorded: a build on the same machine overlapped the run.

### Faces drawn from records

The instance of the section above, each run scored against the game's terrain in it
(2026-11-16).

| Run | Passing views | View 07, in the river's box and outside | Against the faces run |
|---|---|---|---|
| Faces | 17 of 17 | 0.0870%: 653 and 149 | |
| Faces, coverage, the light's depth and the scene | 16 of 17 | 0.1075%, failing: 829 and 162 | 17 of 17; 65 pixels in view 07 |

- **Records.** 25.7 of 27.9 million quads are records, 92.1%; the rest are not a whole
  face of their cell. None was refused for its texture coordinates, and no record failed
  to give its vertices back. 836 rectangles of texture.
- **Drawing.** No error from the driver and no message during a terrain draw, in the main
  pass or the light's depth pass. Against own terrain with every switch off, no pixel of
  fifteen views differs past the threshold, and no channel by more than 3 levels.
- **Memory.** 164.8 MiB of records in 3 pages and 44 MiB of kept vertices in 2, where the
  game's vertices take 592 MiB in 10.
- In 118 and 120 comparisons of what is selected, no cube the game draws is missing.
- With faces on the walk is not also compared with the dispatcher; that comparison stands
  as made above.
- Timings are not recorded: builds on the same machine overlapped both runs.

### The later cube source

One instance prepared with the cube source at that commit, the forest tour, scored
against the game's terrain in the same instance (2026-11-16).

- The game's two runs: no view captured facing elsewhere; no error, no Mixin that failed
  to apply and no linkage error in the client's or the server's log. The client joins and
  stays, so the messages this cube source adds between server and client are understood
  on both sides.
- Own terrain with every switch off: 16 of 17 views pass. View 15 fails at 0.41%, 3,747
  changed pixels in a strip at the horizon, where own terrain shows sky and the game shows
  terrain: a CPU-heavy build on the same machine overlapped the capture, and 11,400 cubes
  were still waiting to be meshed shortly before it. In the next run on the same instance,
  own terrain with coverage on, views 13 and 15 pass at 0.013% and 0.021%.
- That next run: 16 of 17, view 07 failing at 0.13% on the river alone, 1,060 changed
  pixels in the river's box and 152 outside it.
- In 109 and 105 comparisons of what is selected, no cube the game draws is missing from
  what Quadrature draws.
- 57,871 and 58,537 meshes were built over a tour, against 59,043 on the cube source
  before: the light this cube source sends again when it changes does not multiply meshes.
- Timings of those two runs are not recorded: builds on the same machine overlapped both.
- Own terrain with every switch off again, with nothing else at work on the machine but a
  build of 11 seconds two and a half minutes in: 17 of 17, view 07 at 0.023%, views 13 and
  15 at 0.013% and 0.021%. 59,658 meshes built at 1.141 ms each, against 59,043 at 1.130 ms
  on the cube source before: about one mesh in a hundred more, for the light sent again.
  Stage medians at the last view: opaque terrain 0.435 ms on the CPU and 2.217 ms on the
  GPU; in sum 0.890 and 2.521 ms, against 0.746 and 2.511 ms on another instance before.
- Faces and the targets for shading, reversed depth: 17 of 17 against the game, view 07 at
  0.087%. The targets measure as on the cube source before.

### Targets for shading

One instance, the forest tour, the earlier cube source (2026-11-16). Reversed depth,
which the targets need, changes a picture a little by itself, so each run is set beside the
run that differs from it in one thing.

| Run | Against | Passing views | Note |
|---|---|---|---|
| The game, reversed depth | The game | 17 of 17 | Worst 0.056%; scattered distant pixels |
| Faces, reversed depth | The game | 16 of 17 | View 07 fails at 0.150% on the river: 1,180 in its box, 205 outside |
| Faces, reversed depth | The game, reversed depth | 16 of 17 | View 07: 1,297 in the box, 77 outside |
| Faces and the targets, reversed depth | Faces, reversed depth | 17 of 17 | 13 views identical to the byte; view 07 0.079%, the river |
| Faces and the targets, reversed depth | The game | 17 of 17 | |

- **The player's picture is unchanged by the targets.**
- **The program.** Every stage compiles and links; the framebuffer is complete; no error
  from the driver. The targets were drawn in 42,992 frames.
- **What the targets hold,** from ten sets of images written where the tour stops, three
  measured: B's alpha is 0.375 on every pixel of terrain and 0 on every other, with no
  third value; normals are of unit length and lie along the axes a camera facing south
  can see (none faces south), plants' quads between them; roughness 0.85, reflectance
  0.04 and subsurface 0 or 0.55 as forest has them; cutout edges are sharp in all four.
- **The forward color worked out again from the targets** (the texel and tint from C, the
  game's shade from the normal, its occlusion from D) on pixels in full sky light, set
  beside the captured frame: a median error of 2 levels of 255. Inside a forest every
  pixel of an axis-aligned face is within 12 levels. In wide views 84 to 94% are; the
  rest are distant pixels in fog and plants' quads, which the game does not shade by the
  way they are turned.
- **Not seen, so not verified:** glass, emitters, block light and metals. The tour shows
  none.
- The list of kinds in the build these runs used was revision 3, in which lamps' states
  were named the wrong way about and lava's emission was 0.95. Neither bears on whether
  the program writes the targets as the table says. Revision 4's two changes are unit
  tested and have not been run in the game.
- **The list read from a folder named at start** (2026-11-16, one instance): revision 6 of
  the list, written over continued lines, gives 519 names, the count the list states; its
  hash is the one the folder's manifest gives; of 1,058 blocks the list and the rule differ
  on 179 and the rule gives no kind to a block the list does not name. A reader that took
  each line by itself read 75 of the 519, which nothing else showed: a list read short is
  now logged as `MATERIAL KINDS FAILED`.
- **Cost, one view, not a measurement:** opaque terrain 2.21 to 3.37 ms on the GPU and
  0.45 to 0.67 ms on the CPU at the median, for drawing each opaque layer a second time.

Own terrain with every switch off, the same instance: 17 of 17 against the game, view 07
at 0.021%. Stage medians at the last view: opaque terrain 0.375 ms on the CPU and 2.207 ms
on the GPU; in sum 0.746 and 2.511 ms. 59,043 meshes built at 1.130 ms each. A measurement
on the same machine began 13 seconds before the run's end.

### Opaque terrain against the near radius

Measured 2026-11-18 on an RTX 3060 12 GB, driver 610.88, at 1280 by 720, with one build.
One instance at the lab's baseline had its horizontal radius raised to 16 and 20 for a run,
its vertical radius held at 12; a second was prepared with the reduced profile near-8, 8
each way. Two configurations were run at each radius: drawn forward (own terrain, reversed
depth, face records), and with the targets for shading as well. The light's depth, the
stage and every diagnostic were off.

The forest tour does not settle past radius 12. At 20 none of its 17 views had its terrain
meshed at the capture: 11,000 to 31,000 cubes were waiting. Meshing runs on the client
thread within 4 ms a frame, so a place takes longer to fill than the tour's 20-second views.
The runs used a tour of three of its places instead. Each place is held for five captures
9 blocks apart before its far and near views, and the forest tour's last view ends the
tour. Every measured view of every run was settled. Times are `stage_views.py summary` over
the seven measured views: the median of the views' medians, and the worst view.

| Horizontal radius | 8 | 12 | 16 | 20 |
|---|---|---|---|---|
| Vertical radius | 8 | 12 | 12 | 12 |
| Cubes the main view sees, median | 623 | 1,401 | 2,666 | 4,267 |
| Opaque terrain drawn forward, GPU, median and worst | 0.96 and 1.94 ms | 1.81 and 2.30 ms | 2.23 and 2.49 ms | 2.32 and 2.73 ms |
| With the targets as well | 2.15 and 2.69 ms | 2.72 and 3.37 ms | 2.86 and 4.59 ms | 3.74 and 6.73 ms |
| CPU, median, drawn forward | 0.13 ms | 0.19 ms | 0.27 ms | 0.45 ms |
| Records and kept vertices in use | 64 and 15 MiB | 165 and 43 MiB | 307 and 85 MiB | 497 and 129 MiB |
| A new place settles in | 8 to 9 s | 10 to 18 s | 30 to 43 s | 70 to 88 s |
| Cubes waiting, most after arriving | 2,700 | 15,000 | 36,000 | 68,000 |

- **The forward draw grows far more slowly than what it draws.** From radius 8 to 20 the
  cubes seen grow 6.8 times and the GPU time 2.4 times; from 16 to 20, 1.6 times and 1.04
  times. Most of the stage's time does not follow the cubes drawn. Distant cubes add
  triangles that cover few pixels.
- **The targets' second draw grows past radius 12:** on average over the views it adds
  0.85, 0.74, 1.07 and 1.81 ms, and 4.0 ms at the last view at radius 20.
- **Memory** is 0.33 to 0.37 MiB a column held at a vertical radius of 12, 626 MiB at
  radius 20. The arenas' capacity was 704 MiB at 20, inside near terrain's 1.5 GiB.
- **Filling a place limits the radius before drawing does.** While cubes are waiting the
  client thread meshes or finds empty about 1,000 cubes a second at every radius, so the
  time to settle grows with the volume held: 70 to 88 seconds at radius 20.
- The terrain summary's vertices are only the kept vertices, about 8% of quads; records
  are not counted. The line gives no figure for the geometry a frame draws.
- Radius 8 ran on its own instance: its views compare with the others by place.
- These runs were measured before the card's clock was found to follow its load (the tier
  benchmark, below), and record no clock state: under the game alone the card runs at 1.3 to
  1.4 GHz or lower, and its times read up to a quarter above a settled card's. For
  calibration the tier benchmark's table at settled clocks supersedes this one.

**The targets' pass alone, and the vertical radius, 2026-11-20.** On one fresh forest instance, a jar from
tree ffd9c980, own terrain at radius 12 with reversed depth, face records and the light's two layers on both
runs, the second with the targets for shading as well:

- **The targets cost half the forward draw again.** Opaque terrain took a median 1.768 ms of GPU over the 17
  views without the targets and 2.679 ms with them (worst views 2.357 and 3.273 ms): the targets' own pass is
  0.91 ms, 0.52 of the forward draw, as the tier table assumed.
- **What a smaller vertical radius leaves out** (`quadrature.terrain.byHeight=true`): at the tour's last view
  the meshes held, by cubes above or below the player's, and their vertices:

  | Cubes away | 0 | 1 | 2 | 3 | 4 | 5 | 6 | 7 to 12 |
  |---|---|---|---|---|---|---|---|---|
  | Meshes | 41 | 544 | 552 | 127 | 197 | 368 | 348 | 1,913 |
  | Vertices, millions | 0.01 | 9.56 | 7.07 | 0.17 | 0.22 | 0.79 | 0.84 | 3.22 |

  Over the forest, 80% of the vertices lie one or two cubes from the player's height and half the meshes lie
  seven or more away, mostly cave walls and terrain far below with few faces each: a vertical radius of 6 would
  leave out 1,913 of 4,045 meshes and 15% of the vertices. Builds, not drawing, are what it saves; the
  views beyond six cubes in a mountain range or above a chasm are what it would cost.

### Meshes built on Cubature's build pool

Measured 2026-11-18 on one fresh instance at the lab's baseline, with Cubature at the pinned
commit and its build pool of 4 threads. The radius figures before are those of the section
above, from builds on the client thread within 4 ms a frame.

- **The picture.** Own terrain against a game-drawn run of the same instance, forest tour
  at radius 12: 17 of 17 views pass `near.json`, the worst view 07 at 0.039%. The
  reference was checked against its settling run; no view was captured facing elsewhere.
  No driver message came during a terrain draw.
- **What is drawn** is unchanged at every measured view of the dwell tour: the same cubes
  seen, vertices and memory. Opaque terrain drawn forward takes 2.23 ms on the GPU at
  radius 16 either way, and 2.61 against 2.32 ms at radius 20, on another instance.
- **Settling.** Every view of the forest tour at radius 12 was settled at its capture,
  where builds on the client thread left 3,000 to 5,000 cubes waiting at two views.

| Dwell tour, a new place | Builds on the client thread | On the build pool |
|---|---|---|
| Radius 20, settled in | 74 and 87 s | 44 and 37 s |
| Radius 20, cubes waiting at most | 65,000 and 68,000 | 21,000 and 20,000 |
| Radius 16, settled in | 34 and 42 s | 24 and 18 s |
| Radius 16, cubes waiting at most | 33,000 and 34,000 | 12,000 and 11,000 |

- **The client thread.** Opaque terrain took 0.12 to 0.20 ms of CPU at the settled views
  of the forest tour, where a view whose terrain was still arriving took 5.4 ms with
  builds on the client thread. While a place arrives the frame's terrain setup takes
  0.77 ms at the median and 1.5 ms at the 95th percentile. Its worst frame took 30.5 ms
  in the pool's calls during an arrival, which is not explained, and 11.8 ms in the first
  frames of the world, as the pool started.
- **Empty cubes** are settled from the source's own count, without a snapshot: 330,268
  times over the forest tour, against 68,847 builds. Builds on the client thread took a
  snapshot for each of the 60,283 empty cubes of a tour.
- **The light's depth** with both layers and the check every 600 frames: 137 checks, none
  with a texel off by a step of depth. 5,680 meshes put in place with the shape of the
  one they replaced kept their tiles.
- **Builds a second.** At radius 20, with 4 permits and 20,000 builds waiting, the pool
  built about 950 a second, 1.16 ms each: it takes snapshots only when it is pumped, for
  as many builds as the permits and one a thread, and is pumped about once a frame, so its
  threads stood idle for most of each frame.
- **What the client allocates.** On the lab's former G1 profile with an 8 GiB heap, the
  client's long frames were its collector's pauses, wherever they landed. Measured on
  2026-11-18 over a radius-20 dwell tour, with a build of Cubature whose pool keeps its threads busy: before
  the walk made its own face test, 61% of what the client allocated was on the build
  threads, 47% of everything a position the game's face test makes for each face. With the
  face test below and the consumer's offset kept at the origin, the client allocates 57 GB
  over the tour where it allocated 128 GB, and pauses of 20 ms or more fall from 40 to 29;
  the build threads' share falls to 25%. The face check meshes 110,866 cubes both ways with
  none differing. The longest pauses remained mixed collections with the heap near full,
  once with an evacuation failure at 7.6 GiB.
- **Kept cube copies and the collector.** Cubature lets go of a cube's copy for
  snapshots once no snapshot has asked for it in 200 ticks: the client's live heap after a
  place settles falls from 1,492 to 1,777 MiB to 838 to 1,132 MiB at radius 20, at the cost
  of 28% more copies (0.35 s of client time over the tour). G1's pauses were unchanged by
  it: their length followed the young generation's survivors while a place arrived. On ZGC
  with the same fixed 8 GiB heap, the lab's default since a Cubature commit, the longest
  pause is 0.07 ms on the client and 0.03 ms on the server, against 179 and 140 ms on G1,
  with no allocation stalls; places settle in the same 24 and 27 s, client CPU is the same,
  and the worst frame in the build pool's calls falls from 32.8 to 9.1 ms.

### The handoff from OpenGL to Vulkan

Measured 2026-11-19 on the RTX 3060 12 GB, driver 610.88, with a commit that merges
feat/build-pool on one fresh instance, behind `-Dquadrature.handoff=measure`
(ARCHITECTURE.md 4.9). The window was 1920x1080 or 2560x1440, the render scale two thirds
(1280x720 and 1707x960 inputs). The handoff's parts took turns in segments of 120 frames over
the forest tour (1440p) and over the forest tour followed by the Nether and back (1080p): nothing,
the round trip alone, the round trip with the stand-in, OpenGL's copies alone, and all of it.
An `nvidia-smi` sampler every 250 ms tagged each frame with the GPU's power state; the card sat
in P3 (885 to 997 MHz) for most frames and in P0 (1,282 and 1,395 MHz median) for the rest, so
P0 is given first and P3 after. The lab caps the game at 120 frames a second without vsync.

| Median GPU time, P0 (P3) | 1920x1080 | 2560x1440 |
|---|---|---|
| Round trip alone: OpenGL's signal to its resumption | 0.374 (0.499) ms | 0.355 (0.466) ms |
| of which signal to Vulkan's start | 0.197 (0.261) ms | 0.192 (0.248) ms |
| of which Vulkan's end to resumption | 0.173 (0.234) ms | 0.162 (0.210) ms |
| Round trip with the stand-in | 0.477 (0.679) ms | 0.525 (0.739) ms |
| of which the stand-in on Vulkan | 0.115 (0.162) ms | 0.182 (0.263) ms |
| The stand-in's copies: in, out | 0.113, 0.083 ms | 0.150, 0.118 ms |
| All of it | 0.651 (0.913) ms | 0.773 (1.048) ms |
| Client time a frame: round trip alone, all of it | 0.056, 0.102 ms | 0.058, 0.104 ms |
| GPU memory: the images (their texels) | 31.9 (29.9) MiB | 56.8 (53.1) MiB |

- **The handoff costs a fixed latency, not bandwidth.** The round trip with no work on Vulkan
  takes 0.36 to 0.37 ms at P0 and 0.47 to 0.50 ms at P3 at both sizes, split nearly evenly
  between the way into Vulkan and the way back; the barriers that hand the images between the
  queues take no measurable time of their own (Vulkan's batch, 0.000 ms). The 99th percentile
  of the round trip is 0.76 to 0.78 ms at P0. On the client, the round trip costs 0.014 ms in
  `vkQueueSubmit`, 0.028 ms in OpenGL's semaphore calls and 0.004 ms on fences.
- **Against DLSS's published cost.** NVIDIA gives the RTX 3060 1.45 ms at 1080p and 2.39 ms at
  1440p with presets J and K in Performance mode, 2.81 and 5.05 ms with preset M (research R1,
  1.9). With the round trip measured here, a DLSS evaluation in this handoff would take about
  1.82 and 2.75 ms (J and K) or 3.18 and 5.41 ms (M) at P0, before its own inputs at Quality
  mode's larger render size. The copies are the stand-in's: in the bridge OpenGL draws into the
  shared images and the post effects read the output, so they do not count.
- **Memory.** Opening the Vulkan device takes 5 to 6 MiB of GPU memory; the images take what
  their allocations say, 31.9 and 56.8 MiB, so the handoff holds about 38 and 63 MiB beside
  DLSS's own 85.8 to 119.3 MB at 1080p and 143.5 to 207.4 MB at 1440p. VK_EXT_memory_budget's
  usage for the process rose 246 to 455 MiB over a run with the handoff's allocations unchanged:
  on this driver it counts the process's OpenGL memory too.
- **The frame interval** stays at the cap, 8.33 to 8.34 ms in every part: under the cap the
  handoff's time fits in the frame's slack, so its cost shows in a GPU-bound frame only.
- **Checks.** 81 of 81 stamp checks passed at 1080p and 73 of 73 at 1440p, with no OpenGL error
  on a checked frame and no result dropped; the first two round trips were proved in 1.2 to 1.5 ms.
- **Formats.** The game's depth renderbuffer is `GL_DEPTH24_STENCIL8`, shared as
  `VK_FORMAT_D24_UNORM_S8_UINT`; color and output as `RGBA16F`, motion as `RG16F`. The driver
  accepted every image with every usage its format supports and the mutable-format bit, and
  prefers, without requiring, dedicated memory for them.
- **The picture.** With the whole round trip on every frame and the output not written into it,
  at 1280x720, 17 of 17 forest views pass `near.json` against a game-drawn run of the same
  instance, 15 of them with no changed pixel and the worst view 07 at 0.0679%. The reference was
  checked against that run; no view was captured facing elsewhere.

Failure modes, on a later commit and a fresh instance of its own (its handoff differs from
the first only in the frame's wall-clock column and in how the check reads the stamp):

- **A device that does not match.** Every opening lists each Vulkan device with its verdict; the
  integrated UHD 770 beside the card is refused because its driver UUID differs. Forced onto it
  (`quadrature.handoff.device=other`), the handoff opened a Vulkan device there and OpenGL
  refused the first handle it was given, the semaphore's, with `GL_INVALID_VALUE`; the handoff
  turned off with that reason and the frame went on, with no hang.
- **A window resize** (to 1440x810 and back, with Vulkan's validation layer on): the images were
  made again in 8.0 and 6.8 ms, and the next round trip's check passed each time.
- **A world change** (the Nether and back, and leaving the world): the images were kept and the
  next round trip's check passed each time, on both instances. Nothing in the handoff depends on
  the world.
- **Validation.** Over the smoke run, Vulkan's validation layer reported nothing.

The first build measured never opened: the RTX 3060's driver lists 276 device
extensions, and reading them on LWJGL's 64 KiB thread stack overflowed it. LWJGL reports that
as an `OutOfMemoryError`, which escaped into the game's loop, and the game dropped the world.
Since a later commit, Vulkan's enumerations read into memory allocated for them, image sizes are
bounded before anything is allocated, and no error leaves the handoff for the game.

Not measured: DLSS itself, which needs its SDK; a GPU-bound frame, where the round trip's time
adds to the frame's; a queue of compute alone; binary semaphores.

### DLSS through the handoff

Measured 2026-11-19 on the RTX 3060 12 GB, driver 610.88, with the DLSS SDK 310.9.16's
`nvngx_dlss.dll`, on one fresh instance, behind `-Dquadrature.handoff=measure
-Dquadrature.handoff.evaluate=dlss` (ARCHITECTURE.md 4.9) in Performance mode at a render scale of
one half: 960x540 to 1920x1080 and 1280x720 to 2560x1440, the sizes DLSS's optimal settings ask
for. The handoff's parts took turns in segments of 120 frames as in the handoff's own measurement,
over a five-view tour that visits the Nether and comes back; the parts that evaluate ran DLSS. An
`nvidia-smi` sampler every 250 ms tagged each frame with the GPU's power state. P0 held most frames,
its median graphics clock 1,605 MHz in the 1080p K run and 1,920 to 1,927 MHz in the others. DLSS
evaluated on the game's frame copied down, with zero motion and no jitter: enough to time it, not to
judge its picture.

| Median GPU time at P0 | 1080p, preset K | 1080p, preset M | 1440p, preset K | 1440p, preset M |
|---|---|---|---|---|
| NGX's own commands | 1.544 ms | 2.553 ms | 2.201 ms | 4.531 ms |
| their 99th percentile | 3.249 ms | 5.848 ms | 3.587 ms | 8.795 ms |
| NVIDIA's published cost, RTX 3060 | 1.45 ms | 2.81 ms | 2.39 ms | 5.05 ms |
| Round trip with DLSS | 1.887 ms | 2.852 ms | 2.514 ms | 4.844 ms |
| Round trip alone, same run | 0.380 ms | 0.291 ms | 0.285 ms | 0.282 ms |
| All of it (copies in, round trip, copy out) | 1.985 ms | 2.944 ms | 2.646 ms | 4.979 ms |
| DLSS's feature, GPU memory | 82 MiB | 124 MiB | 142 MiB | 209 MiB |

- **DLSS costs here what NVIDIA publishes, and the handoff adds its fixed latency.** NGX's own
  commands come within 0.09 to 0.52 ms of the guide's figures, under them except at 1080p with
  preset K. The round trip with DLSS exceeds NGX's work by 0.30 to 0.34 ms in every
  configuration, the handoff's cost measured alone, so the handoff's measurement predicted
  DLSS's cost through it.
- **The clock.** NGX's time is the same within 0.3 ms at every graphics clock the sampler saw
  above 1,000 MHz (1440p, preset M: 4.52 to 4.54 ms from 800 to 1,999 MHz). Either the 250 ms
  samples do not follow the clock within a frame, or the evaluation does not depend on it; these
  runs cannot tell which.
- **The frame interval** at P0 stays at the cap, 8.32 to 8.38 ms, in every part of every run,
  preset M at 1440p included: under the cap DLSS fits in the frame's slack. The longer intervals
  at P3 come in the parts without DLSS too (11.3 ms with the handoff off at 1080p).
- **The client** spends 0.096 to 0.103 ms a frame in recording and submitting the DLSS batch,
  against 0.015 ms for the stand-in's prerecorded one, since NGX records its evaluation into the
  batch each frame; the handoff in all takes 0.19 to 0.20 ms a frame.
- **Memory.** Starting NGX adds about 19 MiB to the Vulkan device (24 MiB against 5 to 6).
  DLSS's feature is the fall in the driver's available memory over making the images and the
  feature, less the images' 26.25 and 45.00 MiB; the guide gives 85.8 to 119.3 MB at 1080p and
  143.5 to 207.4 MB at 1440p.
- **Checks.** Every stamp check passed, 18 to 22 a run, with no OpenGL error on a checked frame
  and no result dropped; the stamp is written into the output's first pixel after DLSS, so the
  check proves the round trip, not DLSS's picture. Over three world changes a run, DLSS's history
  started afresh each time and the images were kept. NGX's logs show it mapped the project's
  identifier as an engine of its own, loaded the SDK's `nvngx_dlss.dll` 310.9.16 from the path the
  run gave, and took the preset asked for in every quality mode.
- **Validation.** On the first build, Vulkan's validation layer reported 14 messages, all of them
  NGX using buffer device addresses on a device that had not enabled them: NGX's list of the
  extensions it needs does not name the feature. With the feature enabled for DLSS, a validated
  run with three world changes reported nothing. NGX's time on the first build matched the second
  (1.550 against 1.544 ms at 1080p with preset K).
### DLSS taking the scaler's picture

Measured 2026-11-19 on the RTX 3060 12 GB, driver 610.88, with the DLSS SDK 310.9.16's
`nvngx_dlss.dll` and preset K, on one fresh instance at 2560x1440 with own terrain, over the
scaler's short tour (three places far and near and the glowing golem, seven views), scored by
`frames.quality` against own terrain at the output's size with both switches off, run in
the same instance and checked against its settling run. DLSS took the scaler's picture in every
composite of its runs (17,950 at 0.67, 17,915 at 0.5), with the offset taken as the scaler makes
it, x +1 and y +1.

| Against native, short tour | Drawn | PSNR | SSIM | Edge detail | GPU for the picture |
|---|---|---|---|---|---|
| Own scaler, 0.67 with the temporal pass | 1715x965 | 28.31 dB | 0.811 | 0.513 | 1.03 ms |
| DLSS, Quality mode, 0.67 | 1715x965 | 30.37 dB | 0.897 | 0.773 | 2.91 ms |
| DLSS, Performance mode, 0.5 | 1280x720 | 29.21 dB | 0.858 | 0.709 | 2.77 ms |

The GPU time is the sum of the medians of the scaler's passes that ran: the depth copies, motion,
and either the temporal and scale passes or the handoff, and the depth stretch. The clocks differ:
while the GPU worked, the own scaler's run sat in P3 for 500 of 574 samples, at a median 1,020 MHz,
and both DLSS runs in P0 for every frame, at 1,927 MHz.

- **DLSS makes the better picture, at either scale.** At 0.67 it scores 2.06 dB and 0.086 in
  structural similarity above the own scaler, on every view; at 0.5, drawing 44% fewer pixels,
  it still scores 0.90 dB above the own scaler at 0.67. The own scaler's scores repeat its
  measurement on another instance to the third decimal (28.30 dB, 0.811, 0.512).
- **What it costs.** NGX's own work takes 2.246 ms at 0.67 and 2.215 ms at 0.5, all at P0: set by
  the output's size, not the drawn one, as in DLSS through the handoff (2.20 ms at this output in
  Performance mode). The round trip adds 0.26 ms, the copies in 0.14 ms at 0.67 and 0.09 ms at
  0.5, the copy out 0.09 ms, so the picture costs 1.9 ms more than the own scaler's at 0.67, and
  the client 0.17 ms a frame. The own scaler's time was taken at about half DLSS's clock, so at
  equal clocks the difference is larger; and DLSS's load held the card in P0, where the own
  scaler's let it fall to P3. The frame stayed at the cap, 8.33 ms.
- **Mode and range.** NGX takes render sizes from 1280x720 to 2560x1440 for this output in
  Quality mode, so the scaler's 1715x965 at 0.67, a few pixels above Quality's optimal 1707x960,
  is accepted; 0.5 is Performance mode's optimal size. The scaler cycled through 18 and 32 offsets.
- **The offset's sign, shown.** With the y offset's sign flipped DLSS scores 27.44 dB and 0.793,
  and with both flipped 26.57 dB and 0.746, against 30.37 dB and 0.897 as the scaler makes it.
  Edge detail rises as the sign goes wrong (0.796 and 0.840): misplaced samples alias, which adds
  gradient, so edge detail alone does not rank a scaler.
- **Validation.** Over a validated run of the tour, Vulkan's validation layer reported nothing.
- **The refusals.** With the stand-in asked for beside the scaler, and with DLSS asked for beside
  a scale of 0.67 without the temporal pass, the handoff was turned away with its message and
  opened no Vulkan device, and the scaler ran: 7 of 7 views each.
- **Not measured.** The views are still; a picture in motion is not scored, and the scaler's
  motion is the camera's, so entities and particles carry none (D21). No texture LOD bias is
  applied for the scale, which DLSS's guide recommends.
### The scaler's costs

Measured 2026-11-19 on the RTX 3060 12 GB, driver 610.88, on one fresh instance with own terrain
over the scaler's short tour, at 2560x1440 and 3840x2160 (the window ran at the full size). The
jar, built from tree d06c9696, carried three cuts to the scaler's cost, and with
`quadrature.scale.compare=true` ran every other 120 composites with the programs and barrier as
they had been, so both were timed in the same seconds: the temporal pass's nine neighborhood
weights computed once a frame on the CPU against nine exponentials a pixel, the scale pass's 16
taps read straight from its shared tile against copied into registers first, and a barrier for
framebuffer access, texture fetches and texture updates against one for everything. A pass's time
is the median over the run's reports of each report's median, by power state.

| Median GPU time at P0, ms, with the cut / without | Temporal | Scale (at 1, the copy) | Barrier |
|---|---|---|---|
| LOW, 0.67 of 2560x1440 | 0.317 / 0.317 | 0.385 / 0.386 | 0.002 / 0.002 |
| MEDIUM, 0.77 of 2560x1440 | 0.361 / 0.360 | 0.335 / 0.334 | 0.002 / 0.002 |
| HIGH, the temporal pass alone at 2560x1440 | 0.493 / 0.493 | 0.095 / 0.095 | 0.001 / 0.001 |
| LOW, 0.67 of 3840x2160 | 0.483 / 0.484 | 0.607 / 0.609 | 0.001 / 0.001 |
| MEDIUM, 0.77 of 3840x2160 | 0.643 / 0.646 | 0.617 / 0.617 | 0.001 / 0.001 |
| HIGH at 3840x2160 | 1.081 / 1.086 | 0.182 / 0.182 | 0.001 / 0.001 |

- **None of the three cuts saves time**: with and without, the passes agree within 0.005 ms at
  P0 and within 0.011 ms either way at P3. The programs stay as they were; the barrier is
  narrowed to what follows. With all three cuts the picture at 0.67 of 2560x1440 scored 28.31 dB,
  SSIM 0.811 and edge detail 0.513 against own terrain at the output's size in the same instance,
  as the programs before them did on another (DLSS taking the scaler's picture).
- **The scaler's whole cost** at P0, its two depth copies, motion, the temporal pass, the scale or
  copy, the barrier, the depth's stretch and what lies between them: LOW 0.982 ms at 2560x1440 and
  1.520 at 3840x2160, MEDIUM 0.972 and 1.781, HIGH 0.957 and 2.010. The scaler stage takes 0.008
  to 0.014 ms more than its passes; the 0.28 ms counted between them before came from medians
  over different mixes of clock states. For two and a quarter times the pixels the passes take
  1.55 times as long at LOW, 1.83 at MEDIUM and 2.10 at HIGH.
- **At 3840x2160 the scaler does not pay on today's frame.** Over the short tour's seven views,
  opaque and translucent terrain took 2.357 ms at the output's size; with the scaler, terrain and
  the scaler stage took 2.807 ms at 0.67 and 3.293 ms at 0.77. Opaque terrain, mostly a cost per
  vertex, fell only from 1.189 to 0.949 and 1.104 ms; translucent terrain, the water filling
  pixels, from 1.168 to 0.424 and 0.521 ms.
- **DLSS at 3840x2160**, taking the scaler's picture at 0.5 in Performance mode: NGX's own work
  4.820 ms (NVIDIA gives 5.05), the round trip 5.095 ms, the whole step 5.482 ms, all at P0; the
  frame held the cap.
- **The tier model** (ARCHITECTURE 12.1.1) now carries each tier's scaler as a line through its
  two outputs, and DLSS as 0.39 ms fixed and 0.61 ms an output megapixel from its two steps. On
  the stored run its unit test holds, this card's choices stand: HIGH to 2560x1440, at 5.65 ms of
  the 7 there (a fit of 1.24, before 1.37, as HIGH's temporal pass at the output's size had been
  carried at 0.41 ms), and MEDIUM at 3840x2160, at 6.31 ms (a fit of 1.11, before 1.07). DLSS fits
  above HIGH at 1920x1080 (1.19) and not at 2560x1440 (0.84).
- **Not run on its own:** the jar committed, which is the programs before the cuts with the
  narrowed barrier; each part ran above, the programs in DLSS taking the scaler's picture and the
  barrier here.

### The light scene's slots by place

Measured 2026-11-19 with a jar built from the commit before the build causes, own terrain and the scene's buffers
(`quadrature.scene=true`, `quadrature.scene.gpu=true`) at reach twelve, a box of 15,625 cubes, on
fresh instances without distant terrain: seed 8675309 at the default scale for Riven's own tours
of caves (24 views from a chasm down to a lava river) and of water (reef, kelp and waterweed
underwater, three shallows), and seed 101 for its rock forms (fin arches, tower karst, tsingy,
hoodoos, basalt), standing in for a built-up area. The most slots in use over each run, against
6,406 over the forest tour:

| Run | Most slots in use | Held at the captures |
|---|---|---|
| Caves | 11,632 | 3,246 above the chasm to 11,632 in the ink-cap cave at y -52; 8,656 to 10,304 at every view from y -150 down to a lava river at -466 |
| Water | 9,262 | 2,405 to 9,262 |
| Rock forms | 5,377 | 529 to 5,377, most at the tsingy |

- **A cave system holds most of the box as bricks**, three quarters of it at the worst view: what
  lies around a deep view is mixed cubes in every direction. One and a half times 11,632 is
  17,448, more than the box, so the buffers keep room for every cube (ARCHITECTURE 5.1).
- **The copy kept up**: at the end of each run no cube or entry waited, and the most one frame's
  copy took on the client thread was 19.7 ms in the caves and 13.2 ms over water.
### Why cubes are built

Measured 2026-11-19 with a jar built from that commit and the build causes on one
fresh instance of seed 8675309 without distant terrain, own terrain at reach twelve, with
`quadrature.terrain.causes=true`: eight views of Riven's underground tour at falling depth (the chasm
from above to a lava river 466 blocks down), then nine of its standard surface views. Each hand-in is
counted under the first of the events since the cube's last one: its arrival, a resend, a change of
blocks, light or biomes, or a change of a cube touching it alone (the source's NEIGHBOR, raised when a
touching cube arrives, leaves or changes at their boundary, and carrying the whole cube). Each
rebuild's vertices and records are hashed and compared with the mesh it replaced.

| Hand-ins | Underground, 8 views | Surface, 9 views |
|---|---|---|
| In all | 156,085 | 136,579 |
| First builds, the cube's arrival | 68,036 | 53,431 |
| A touching cube alone | 86,851 | 82,203 |
| Light | 1,336 | 1,527 |
| Resends, blocks, biomes | 0 | 0 |
| Rebuilds after a touching cube that drew the same as before | 76,129 of 83,203 | 71,648 of 78,485 |
| Rebuilds after light that drew the same | 485 of 1,156 | 628 of 1,262 |

- **About half of all building is redone for nothing.** A touching cube alone brings 56% of the
  hand-ins underground and 60% at the surface, and 91% of those rebuilds draw exactly what they
  replace: 49% and 52% of every build, at 1.2 ms each on Cubature's threads.
- **The source raised 8.3 and 7.8 NEIGHBOR events a cube's arrival** (872,309 and 1,151,114 events
  for 105,266 and 147,817 arrivals), merged into a cube's pending hand-in where several come before it.
- **Underground costs more by its volume:** 19,500 hand-ins a view against 15,200 at the surface,
  as more of the cubes around a cave view are mixed.
### Side-aware rebuilds

Measured 2026-11-19 with a jar built from the commit with the side-aware rebuilds,
own terrain at reach twelve with `quadrature.terrain.causes=true`, against the rule before it
(`quadrature.terrain.neighbors=all`) in the same jar. Caves: eight views of Riven's underground tour,
seed 8675309, on one instance after a run that generated them, and on a second, fresh instance whose
first run generated them. Forest: the forest tour on a fresh instance of seed 2485331 at scale four,
the game's terrain twice (settling, reference), then own terrain with each rule.

| | Builds | Rebuilt for a touching cube | Of them drawing the same | All air settled again | Build time |
|---|---|---|---|---|---|
| Caves, generating, old rule | 149,126 | 75,478 | 69,269 | 99,523 | 202 s |
| Caves, generating, side-aware (another instance) | 99,577 | 27,432 | 18,559 | 20,822 | 163 s |
| Caves, generated, old rule | 88,875 | 16,987 | 14,156 | 83,409 | 125 s |
| Caves, generated, side-aware | 79,155 | 6,603 | 2,916 | 22,311 | 109 s |
| Forest, old rule | 73,349 | 15,482 | 12,915 | 292,910 | 119 s |
| Forest, side-aware | 63,043 | 5,433 | 3,051 | 70,832 | 103 s |

- **Most of what was redone for nothing is no longer done**: rebuilds that drew the same fell by
  73% to 79%, and builds in all by a third while the world generates around the player and by 11% to
  14% through terrain already generated, where far fewer touching changes come. Changes passed by as
  unread: 835,995 while generating, 787,356 and 1,523,111 through generated caves and forest.
- **Generation is where touching changes come from**: through the same eight cave views the old rule
  rebuilt 75,478 cubes for a touching cube while the world generated and 16,987 once it had.
- **The pictures are unchanged.** Own terrain passes all 17 forest views against the game's own draw
  with either rule (the side-aware run's worst view 07, 0.0401%), and the two rules' runs pass against
  each other, 8 of 17 identical byte for byte and the worst view 07 at 0.0311%, within the 0.0387% two
  runs of one rule differ by. In the caves the two rules' runs pass at seven views, closer than two
  runs of the old rule; at the eighth, a lava lake, they caught the lava's animated texture at another
  frame, with the same geometry.
- **Reading through the wrapper costs nothing measurable**: a build took 1.41 and 1.37 ms through the
  generated caves and 1.62 and 1.63 ms through the forest, old rule and side-aware. The generating runs,
  1.36 and 1.64 ms, ran on two instances while their servers generated.
- **What is still redone for nothing** (2,916 to 18,559 rebuilds) comes from cubes that read the
  touching cube's side and drew the same anyway: a change's bounds reach a whole face where the cube
  read one layer of it, and a change of light over the whole cube reaches every side.

### The game's chunk rebuild without the opaque layers, and the walk as the default mesher

Measured 2026-11-19 with a jar built from the commit with PLAN item 12a and the
walk as the default mesher for model blocks), the forest tour on a fresh instance of seed 2485331 at
scale four: the game's terrain twice (settling, reference), then own terrain with both changes, then
own terrain with both switched back (`quadrature.terrain.gameOpaque=build`,
`quadrature.terrain.mesh=dispatcher`). The game's rebuilds are timed in the rebuild itself, on the
clock, from start to end.

| | Game's rebuilds on its threads | Each | On the client thread | Quadrature's builds | Each |
|---|---|---|---|---|---|
| Game's terrain (reference) | 83,847, 101.4 s | 1.209 ms | 1,027, 0.59 s | | |
| Own terrain, both changes | 80,973, 44.1 s | 0.545 ms | 970, 0.14 s | 62,817 | 1.609 ms |
| Own terrain, both switched back | 76,070, 111.1 s | 1.460 ms | 943, 0.65 s | 63,060 | 2.083 ms |

- **The game's rebuilds take 60% less time** (44.1 against 111.1 s over the tour) once they leave out
  the opaque layers, and those it does at once near the player on the client thread 78% less (0.14
  against 0.65 s). Every rebuild under own terrain left them out (81,943 of 81,943).
- **The pictures are unchanged.** Own terrain passes all 17 views against the game's own draw with
  both changes (worst view 15, 0.0214%) and with both switched back (worst view 07, 0.0257%); the two
  own-terrain runs are identical byte for byte at 12 views and differ by at most 0.0012% at the rest.
- **Quadrature's build time is not settled by these runs.** A build took 1.609 ms with both changes and
  2.083 ms without them, but the configuration without them took 1.62 to 1.63 ms on the side-aware runs
  of the same day, so a build's time on the clock moves by a quarter between runs, and the run with
  both changes also had the game's threads doing 60% less beside it. The walk's vertices are the
  dispatcher's, as the face check shows; what it saves is left to measures a run's other load does not
  move: the build threads' own CPU, and the face check timing both ways on the same blocks.

### The light matrix from a table of the cube

`TableLighter` fills Forge's smooth lighter's matrix from a table of the cube, each cell asked once.
Checked first offline against Forge's own lighter, by a program kept with the run's evidence: random worlds of
proxy states in four mixes of opacity, light, occlusion and covered sides, every block of 40 cubes a seed
lit both ways, every value of the matrix compared bit for bit: 491,520 blocks over three seeds, none
differing; with a fill rule or the corner rule changed by one character, 144,827 and 155,025 of 163,840
differ, so the comparison sees a wrong matrix.

Then in the game, 2026-11-19, a jar from the commit with the table, the build
threads' own CPU in the terrain line, and the face check timing both ways), on the generating cave tour
of seed 8675309, each run on a fresh instance with one Cubature build:

- **The same vertices.** With the face check every cube is meshed through the game's dispatcher and
  through the walk, which lights from the table: 92,566 cubes, none differing in any layer.
- **No time saved that shows.** On those same blocks, one after the other on the same threads, the
  dispatcher took 107,725 ms and the walk with the table 107,668 ms, the walk's notes for face records
  included. A check run on another fresh instance with `quadrature.terrain.lightTable=off` separates the
  table's own share, each run's walk time taken over its own dispatcher time: 1.029 without the table
  (121,364 against 117,952 ms over 95,896 cubes, none differing), 0.9995 with it. The table saves about 3%
  of the walk's time on the same blocks, about what the walk's notes for face records cost.
- **Without the check**, a build took 1.291 ms on the clock and 1.220 ms of its thread's CPU over 97,555
  builds; the game's rebuilds left the opaque layers out in all 126,663, 50.7 s on its threads, 29.3 s of
  their CPU, and 0.76 s on the client thread.

The table and the walk are kept for being exact and for what the walk does not allocate; neither is
counted as a saving of time.

**Quads lit straight into the buffer, 2026-11-20.** A recording of the meshing pool (forest tour, recorder chunks of
1 MiB, 14,534 samples) put Forge's per-vertex pipeline at 42% of it once the table had taken the light matrix: each
element of each vertex unpacked to floats, gathered, lit and packed back. TableLighter.putQuad writes what that
pipeline writes, reading the quad's integers and calling Forge's own per-vertex light and occlusion. Offline against
Forge's pipeline: 53,934 of 60,000 random quads in random worlds written directly (the rest ask for a normal to be
made and go through Forge), every one the same byte for byte. In the game, with a jar from tree b31fc380 on the
generating cave tour on fresh instances:

- **The same vertices.** The face check meshed 91,227 cubes both ways, none differing in any layer.
- **A sixth less time on the same blocks.** The walk took 0.833 of the dispatcher's time (91,958 against 110,444 ms),
  where with the table alone it took 0.9995.
- **Without the check** a build took 1.233 ms on the clock and 1.167 ms of its thread's CPU over 105,075 builds.
### Translucent terrain

Measured 2026-11-20 with a jar built from tree 9f052a98 (`feat/translucent-terrain` with PLAN item 12e
and the still-texture switch), the water tour (`bricks-water-8675309`: a reef and kelp from under water,
kelp from above, river, wetland and lake shallows from above at 45 degrees) on a fresh instance of seed
8675309, textures held still in every run: the game's terrain twice (settling, reference), then own
terrain with the translucent layer its own (now the default), then own terrain with the game drawing the
translucent layer (`quadrature.terrain.translucent=game`, the control).

| | Game's rebuilds on its threads | Each | On the client thread |
|---|---|---|---|
| Game's terrain (reference) | 101,806, 106.7 s | 1.048 ms | 825, 0.75 s |
| Own terrain, the game's translucent layer | 105,804, 36.8 s | 0.348 ms | 842, 0.11 s |
| Own terrain, own translucent layer | 103,043, 26.2 s | 0.254 ms | 799, 0.07 s |

- **Own translucent terrain draws what the game draws.** Against the control, which differs from it in
  the translucent layer alone, all 7 views pass; the worst, `06-wetland-shallows`, changes by 0.098% in
  735 scattered pixels, particles that differ between the game's own runs at that view as well (0.059%).
- **Against the game's own draw 6 of 7 pass.** `03-kelp-from-above` fails by 0.191% with own translucent
  and by 0.191% in the control: through an opening far below, both own runs draw terrain faint in the fog
  where the game draws none. That difference belongs to own opaque terrain, not to this step. The selection
  comparison, run there with the game's full rebuild, names it: 86 cubes 12 below the camera, on the
  outermost row of the game's grid, which the game selects and never marks for building. The client holds
  a row of cubes beyond the grid vertically, so those cubes have all six neighbors and Quadrature meshes and
  draws them under the game's own rule for meshing (1,813 cubes drawn against the game's 1,726).
- **The game's rebuilds lose another quarter.** With the translucent layer left out as well, they took
  26.2 s on its threads against 36.8 s with only the opaque layers left out, and 106.7 s with none; those
  on the client thread 0.07 against 0.11 and 0.75 s.
- **Sorting costs little.** 422 cubes held 778,000 translucent vertices at the end of the tour; 1,432
  first sorts and 8 sorts after the eye moved took 0.054 ms a frame on average.
- **The forest tour passes too.** On a fresh instance of seed 2485331 at scale four, textures still, own
  terrain with own translucent passes all 17 views against the game's draw (worst view 15, 0.021%); the
  game's rebuilds took 34.6 s on its threads against its own 103.8 s, and 0.09 against 0.47 s on the client
  thread.
- **The order is the game's.** `QuadOrder` matches the library's stable sort, the game's, over 200 random
  cubes of half-block centers with many equal distances, and fails that test where its rule for equal
  distances is reversed.

### Distant terrain's cost

Measured 2026-11-20 for the tier model (ARCHITECTURE 12.1.1) on fresh instances of the 32 km
world (seed 2485331, scale four, reversed depth, own terrain, distant terrain own, Riven's preview
build), the forest tour. A first turn, reach 256 and 512 at 1280 by 720, showed that each of
distant terrain's reports covers its own window of about 600 frames but names only its last frame's
faces, while tiles arrive throughout; distant terrain's report now also gives the mean faces of the
frames it timed. A second turn, on a fresh instance, ran reach 512 at 1280 by 720 and at 2560 by
1440.

- **The line.** Over the windows of the six runs below, each its frames' mean faces against their
  mean GPU time, weighted by frames: 0.973 ms, 0.928 ms a million faces and 0.181 ms a million render
  pixels; the windows stand 0.33 ms from it on average. Fitted on the tour's windows alone it read
  0.646, 0.999 and 0.233, which fell 0.01 to 0.53 ms short of every place held still: windows taken
  while tiles arrive weigh less, a frame, than a settled view.
- **Faces a reach draws once its tiles are stored.** The forest tour moves on before reach 512's
  1,400 tiles are all built, so two more turns held two forest places, a woodland and a highland,
  about four minutes each at every reach, on the same instance. The faces (medians of 31 to 55
  windows a place and reach) are 0.96 and 1.53 million at 256, 1.30 and 2.65 at 384, 1.87 and 3.76
  at 512, 2.21 and 6.39 at 768; the tier model takes each reach's mean, 1.25, 1.98, 2.82 and 4.30
  million. The line comes within 0.08 ms over and 0.36 ms under each held place's time (2.18 to
  7.43 ms).
- **What it does to the tiers.** Counted (benchmark version 6), distant terrain is about 2.4, 3.2,
  4.3 and 5.6 ms at 2560 by 1440 on the reference card. This card's stored run now takes HIGH at
  1280 by 720, MEDIUM at 1920 by 1080 and 2560 by 1440 (6.42 ms of the 7 there, a fit of 1.09) and
  LOW at 3840 by 2160 (6.56 ms, a fit of 1.07), a tier below its choices before from 1920 by 1080
  up; LOW and MEDIUM keep 0.67 and 0.77 at every output.

### Layers kept per state

The mesher asks each block which layers it draws in (`Block.canRenderInLayer`), four times a block
with the translucent layer. Another mod's handler of that call can be dear: GTCEu Reloaded's reads
Forge's mod list and looks up the block's model each call, 3 to 5% of the build threads' CPU in the
cross-mod diagnostics. Since 2026-11-20 each mesher asks once a state and keeps the answers, dropped
when resources reload. Measured on a fresh instance of seed 2485331 at scale four, the forest tour,
own terrain:

- **Builds take 6.4% less CPU.** With `quadrature.terrain.layerCache=alternate`, the answers are kept
  for every other build and asked for the rest, timed apart by the build threads' own CPU over one
  tour: 1.148 ms a build kept against 1.227 ms asked, over 49,196 and 49,192 builds. The gap held
  through the tour, 4 to 6.4% at every point read.
- **The answers do not change.** With `quadrature.terrain.layerCache.check=true` every kept answer
  was asked again, 221,995,009 times over the tour: none differed. The two tours' pictures pass all
  17 views against each other.

A block that implements OrthLib's `LayersByPosition` is also asked, once a position, which of the kept layers it draws
there. Under the check, a layer it removes is drawn all the same, and geometry found there, with the block still
removing the layer when asked again, fails the check.

### Cubes arriving around the player

Cubature ranks the cubes it sends each player near (within two cubes on every axis), then those in
their column's surface band, then those between the player and the band, then the rest. For a
player below the band that sends the surface ahead of the player's own level beyond two cubes, and
every cube below the player last. Measured 2026-11-20 whether that order costs a player anything,
with `quadrature.terrain.arrivals`: on a fresh instance of seed 8675309, the motion helper flew a
2,400-block loop at 16 blocks a second at y = 10, under the surface band, then the same loop over
other ground at y = 200, counting once a second the cubes within 11 across and 11 up and down that
the client did not hold.

- **Nothing at the player's level was ever missing**, under the band or above it. A second after
  the teleport into ground no one had visited, the player's level was whole; above and below it,
  everything arrived within two seconds.
- **The world kept up with the flight.** Over both loops the helper held for the world 0 ticks, and
  apart from those first two seconds no cube in any band was missing at any sample, while about
  500 new cubes came into reach each second, many of them generated as the player arrived.
- **So the order does not show at a player's pace on this machine**, faster than walking (4.3
  blocks a second) or creative flight (about 11). Changing it would be measured again only if a
  slower server or a faster player shows cubes missing at the player's level.

### Own terrain by default

Since 2026-11-21 own terrain, reversed depth and face records are on with no switches set
(`quadrature.terrain=game`, `quadrature.reversedDepth=false` and `quadrature.faces=false` turn each off),
and without Cubature the game stops at loading with a message. On the RTX 3060:

- **Pictures.** On a fresh forest instance with textures held still in every run, settled and drawn by
  the game in conventional depth, then drawn with no switches: 17 of 17 views pass under `near.json`, the
  worst 0.0579%, view 07 0.0189% (the river in view 07). A first instance, run without textures held
  still, passed 16 of 17, view 07 failing on its river at 0.1277%. The state audit is unchanged, and the
  development client, which has no Cubature, starts with terrain left to the game.
- **The baseline flight.** The lifecycle flight of BASELINE.md, Distant Horizons on, back to back on fresh
  instances, one capture each:

  | Creative flight | The game's renderer | Quadrature, no switches |
  |---|---|---|
  | Frame time, 95th and 99th percentile | 16.95 and 24.54 ms | 17.11 and 25.26 ms |
  | Frames over 16.7 and 33.3 ms | 333 and 9 | 336 and 10 |
  | Render work, median | 6.26 ms | 6.73 ms |
  | Render work, 99th percentile and worst | 15.95 and 28.7 ms | 14.30 and 22.2 ms |
  | Render work over 16.7 ms | 53 frames | 19 frames |

  Frame times agree within 1 to 3%; the median render work is 7.6% higher and its tail lower, within
  the 7% two captures of one configuration differ by. Both captures ran the Cubature of Riven's accepted
  pin, not the one Quadrature pins.

### The game's chunk system taken over

Since 2026-11-21 Quadrature takes over the game's chunk system in cubic worlds (ARCHITECTURE 6.7,
D24); `quadrature.terrain.gameChunks=keep` keeps it running beside own terrain. On the RTX 3060, one
fresh instance with Cubature's reference build, textures held still in every run:

- **The forest tour.** Taken over, with the state audit: all 17 views pass under `near.json` against the
  game's drawing, worst 0.0579%, and against own terrain with the game's system kept, 16 identical byte for
  byte and the last 0.0001%. The state each stage leaves is the same as before the takeover. Kept, the game
  made 80,619 chunk rebuilds over the tour, 28.9 s on its threads; taken over, none.
- **Entities and block entities.** A tour of its own builds the same row three times, at heights 200 and
  300 in the air and at -40 in a room lit by sea lanterns: a chest, a sign, a bed, a skull, a shulker box, a
  structure block showing its box (a global renderer), a GTCEu: Reloaded lamp whose glowing face is drawn in
  its bloom layer, a still golem and an armor stand. Taken over, every one is drawn at every height. Set
  against the game's system kept, the views differ within what two kept runs differ by, and only where those
  do: on the items the tour's golems drop, which turn, and where the game's flickering block light moves its
  light map's levels (the room at -40). With the lamps lit, the lamp and the light it casts are the same
  taken over and kept.

**Cubature without its chunk-render integration.** A second instance, prepared with the Cubature that drops the integration and
the same jar of Quadrature and given a copy of the first instance's world after its runs: its forest tour is
identical byte for byte, all 17 views, to the first instance's taken-over run, and its entity tour draws
every entity and block entity, differing from the first instance's taken-over run within the spread of two
runs of one configuration.

### Mods that read depth back

Two mods of the surveyed pack read the depth under the pointer and unproject it to name a block in a
preview: GregTech's world scene renderer and ModularUI's schema renderer (research R1, 9a.7). Behind
`-Dquadrature.check.picking=true` (`dev/PickingCheck`), once the player has been ten seconds in a world, a
screen of Quadrature's own is open for one frame, in which each renderer, reached by reflection, draws the
same twelve blocks of stone from the same camera, at 61 pointer positions: a grid of 25 over its picture
and the centers of each block's top face and two faces toward the camera. GregTech's
`ImmediateWorldSceneRenderer` draws once a pointer, into the screen. ModularUI's `SchemaRenderer` draws
once into its own framebuffer, 1,080 pixels a side, and from its after-render callback, while that
framebuffer and its matrices are current, it is asked for each pointer for the point it unprojects
(`screenToWorldPos`) and the block its trace from there names (`rayTrace`). In both, the depth read, the
matrices read back and the trace run in the mod's own classes, which the depth call rewriter translates;
for each pointer the check sets the block named and the point unprojected beside the block and surface
point found on the CPU along the same ray from the same camera.

On the RTX 3060, 2026-11-21, one instance run with reversed depth and then conventional: in both, all 61
pointers of each renderer named the expected block. The unprojected point lay from the surface, in both
modes alike, 0.0124 blocks on average and 0.0279 at worst over GregTech's 39 pointers on blocks, and
0.0051 and 0.0114 over ModularUI's 41, half a pixel's offset at each one's scale; between the two modes
each pointer named the same block and its point moved by at most 0.00004 blocks.

### What a depth pyramid would leave out

Before culling on the GPU is built (ARCHITECTURE 6.4, steps 2 to 4), what it can save was measured
with `quadrature.terrain.occlusion=measure` (`OcclusionMeasure`, the arithmetic of `DepthPyramid` in
`core`), which leaves nothing out of a draw. For the player's view, each frame once the opaque layers
are drawn, the frame's depth is copied, a pyramid built from it, and every cube the search found that
draws anything is tested against it; a cube cannot hide itself, so what is counted is terrain that drew
no pixel and lies wholly behind other terrain, the most a test against the frame's own depth can save.
For the light's wide box, every 600 frames once it is drawn whole, every drawable cube it holds is
tested against its published depth. On the RTX 3060 at 1280 by 720, radius 12, four fresh instances
(2026-11-20):

| | Forest tour | Cave tour |
|---|---|---|
| Player's view, drawn vertices behind other terrain | 34.0%, 33.5% (cubes 31%) | 44.5%, 44.7% (cubes 45%) |
| By view | 0 to 8% from above the canopy, 39 to 88% among the trees | 6 to 90%, five of eight views over 50% |
| Light's wide box, vertices hidden from the light | 27.5% (median 33.8% a measure; cubes 58%) | 56.1% (cubes 56%) |
| The player's pyramid and test, GPU a frame | 0.55 and 0.03 ms | 0.68 and 0.04 ms |

- **The test is cheap; the pyramid as built is not.** It is a full-resolution copy and a dispatch with
  a barrier for each of eleven levels, 0.2 to 0.8 ms by view at one resolution; the card spent 2% of
  both tours in P0 and 49 to 69% in P5, so those times are at low clocks. A pyramid built in fewer
  passes from half resolution is the first thing culling needs.
- **The light hides more cubes than vertices**: the cubes hidden from it are mostly under the ground,
  solid and with few faces. Since the light is drawn by tiles over frames, culling it lowers the cost
  of drawing a new box more than a frame's.
- **Nothing is left changed.** With the measure on, opaque terrain leaves the same five fixed-function
  changes in the 41 audited items as own terrain without it.

### Culling on the GPU, first form

Behind `quadrature.terrain.cull=gpu` (`GpuCulling`), in two phases: the cubes visible the frame before
are drawn first, from the commands the client thread wrote; after the last opaque layer the frame's depth
is blitted into a texture of its own (`quadrature.terrain.cull.depth=copy` copies it whole instead) and a
pyramid built from it, from half resolution up, four levels a dispatch; every record is tested, the newly
visible cubes drawn, each earlier layer under the state the game drew it in, and each cube's bit kept for
the next frame. `quadrature.terrain.cull.check=true` compares the pyramid with `DepthPyramid` built on
the CPU from the same depth every 600 frames, and a blitted depth with the same frame's depth copied.
`quadrature.terrain.cull=alternate` culls or draws whole, and `quadrature.terrain.cull.depth=alternate`
blits or copies, frame by frame in an order taken from a hash of the frame's number, each frame's opaque
terrain timed. On the RTX 3060, 2026-11-20 and 21:

- **No picture changes.** Culled against the same instance drawn whole, all 17 forest views pass under
  `near.json`, the worst 0.0012% of pixels, most identical. Every one of 406 pyramid checks over eight
  tours was exact to the bit, and the blitted depth equal to the copied one in all 87 checks. The state
  audit is unchanged.
- **It leaves out nearly what the measure found possible**: 32.1% of the player's drawn vertices over the
  forest tour and 44.0% over the caves at 1280 by 720, radius 12, against 34% and 45%; phase 2 draws
  0.04% to 0.85%.
- **On this card it does not pay.** Interleaved frame by frame at 2560 by 1440, radius 16, the light on,
  and paired window by window (medians of 95 and 88 windows of 300 culled frames):

  | | Caves | Dwell tour |
  |---|---|---|
  | Vertices left out | 48.8% | 7.0% |
  | Opaque terrain drawn whole | 0.834 ms | 1.751 ms |
  | Culled (blit) minus whole | +0.322 ms, culling ahead in 24 of 95 windows | +0.326 ms, 7 of 88 |
  | Culled (copy) minus whole | +0.378 ms | +0.318 ms |
  | Depth transfer, blit and copy | 0.170 and 0.236 ms | 0.131 and 0.141 ms |

  It breaks even only in the fifth of cave windows leaving out 78% or more (+0.015 ms). The card stayed
  mostly in P3 even here: terrain at radius 16 does not load it. It is off by default.
- **Conditions are compared frame by frame.** Taking them by turns of fixed length (600 frames) locked
  onto the tours' timing (the dwell tour holds each place 20 seconds): the same culled path measured
  0.19 ms dearer than whole in one run and 0.21 ms cheaper in another, and blitted frames 0.5 ms dearer
  than copied ones whose transfers cost the same. Interleaved by a hash of the frame's number, each
  20-second wait holds 48 to 52% of either condition.

### Rays through the scene

Measured 2026-11-18 and 19 on the RTX 3060 12 GB, driver 610.88, with the benchmark of ARCHITECTURE
5.2 (`-Dquadrature.rays.bench=true -Dquadrature.rays.check=true`) and the scene's buffers on, on three
fresh instances, over the dwell tour of three places: radius 12 with the first jars, radius 20 and
12 again with a second set, radius 16 and 20 again with a third. Each set traces three classes at three
lengths in each tier's batch: probe rays from a grid about the player in directions spread over the
sphere; shadow
rays from just above the first thing met straight down at each point of a square 256 blocks across,
toward the hour's light, which the tour holds overhead at noon; and the same toward a sun 20 degrees
above the horizon ("low sun"). GPU clocks were sampled beside every tour.

**The trace is the reference's, to the bit.** `BrickTrace`'s eight unit tests require it to end
where a walk of single cells over the scene as defined ends, outcome, distance and cell, on terrain,
scattered cells at three fills, a wrapped origin and a moved box, and to agree with points along the
ray in double precision except where a cell is crossed in under two of their steps; with the tie rule
broken, four of the eight fail. On the GPU, after each measurement two runs of 256 rays and their
results were read back and traced again on the CPU over the buffers the trace read:

| Run | Sets | Rays compared | The same word for word | Differing | Passed over |
|---|---|---|---|---|---|
| Radius 12, dwell tour | 21 | 580,608 | 580,608 | 0 | 0 |
| Radius 12, underground | 41 | 1,133,568 | 1,133,568 | 0 | 0 |
| Radius 20, dwell tour | 5 | 138,240 | 138,240 | 0 | 0 |
| Radius 12, dwell tour, again | 20 | 552,960 | 552,960 | 0 | 0 |
| Radius 16, dwell tour | 17 | 470,016 | 470,016 | 0 | 0 |
| Radius 20, dwell tour, again | 12 | 317,952 | 317,952 | 0 | 13,824 |
| Radius 16, dwell tour, the walk as shipped | 17 | 470,016 | 470,016 | 0 | 0 |
| Radius 20, dwell tour, the walk as shipped | 12 | 317,952 | 317,952 | 0 | 13,824 |

Every compared word was equal, 3,981,312 rays in all: the distance's bits, the cell, the outcome
and the nodes visited, through storage blocks and through buffer textures in the first four runs,
from the scene's buffers and from a copy of them on the GPU in the last four. The first six traced
the earlier walk, which also passed blocks of two cells a side by the bricks' coarser bits; the last
two, the walk as shipped, which reads no coarser bit (ARCHITECTURE 5.2). The rays passed over
were traced while a cube arrived, under another generation than the copy read back. The light scene
checks of the first four runs found no difference between the scene and its buffers.

**Memory.** The lookup and room for a brick for every cube of the box:

| Box | Lookup | Brick room | Bricks in use, most seen | With each cell's state as well |
|---|---|---|---|---|
| Radius 12, vertical 12 | 61 KiB | 8.6 MiB | 5,863 (4,273 underground) | 77.8 MiB |
| Radius 16, vertical 12 | 106 KiB | 15.0 MiB | 10,969 | 135 MiB |
| Radius 20, vertical 12 | 164 KiB | 23.1 MiB | 17,401 | 208 MiB |
| Radius 20, vertical 8 | 112 KiB | 15.7 MiB | | 142 MiB |

The trace reads the lookup and bricks alone. The benchmark's own buffers take 96 MiB, room for the
largest batch.

**What disturbed the first timings.** Two things, each found from evidence the runs carried:

- *The clock.* Under the game's light load the card idles in P5 or P3 (memory at 810 or 5,001 MHz)
  and reaches P0 (1,935 MHz, memory 7,501 MHz) 0.7 to 2.0 seconds into a set's load, once 3.3. In the
  first sets probe rays ran first and so met the lower clocks. Sets now trace in rounds, every
  measurement once a round, untimed for two seconds; within a set the five repeats then agree to a few
  percent.
- *Where the driver keeps the brick buffer.* With the clock settled, the same probe work still ran 3 to
  12 times slower in some sets than in others, with the same node counts and the same longest rays,
  while coherent rays in the same sets held steady and GPU utilization was no higher. With
  `-Dquadrature.glDebug=true` the driver reported moving buffers from video to host memory: the
  benchmark's rays, results and census, which the check read back after every measurement, over a
  thousand times a run; the scene's lookup and bricks, which the light scene check and the end of each
  set read back, ten to twenty times. In both runs at radius 12 the scene's brick buffer was first moved
  to "DMA cached" memory 11 and 12 seconds before the slow stretch began, and the sets before it were
  fast. A trace whose rays miss the cache reads such memory across the bus; coherent rays mostly hit
  the cache. The CPU now reads only staging buffers filled by copies on the GPU.

**With neither disturbance** (radius 16 and 20, the light scene check off, every read through a
staging copy, the driver's moves counted per set): no buffer was moved in any of 29 whole sets, and
the same work took the same time wherever it was measured. Probe rays at 256 blocks in HIGH's batch
took 2.36 to 3.08 ms at the far views of every place at radius 16 (1.48 to 1.94 ms at the near views,
where more probes begin among trees) and 2.42 to 2.80 ms at radius 20, where a set at radius 20 had
taken 30 ms before. Each measurement was also timed from a copy of the lookup and bricks made on the
GPU at the set's start and never read back. Over 783 measurements the ratio of the copy's median to
the scene's was 1.000 at its middle and within 2% in 88% of them at radius 16 and 95% at 20; the few
further apart fell either way, the copy faster in 30 and slower in 40. The scene's buffers, made with
`glNamedBufferStorage` and `GL_DYNAMIC_STORAGE_BIT` and written with `glNamedBufferSubData`, are as
fast to trace as a copy the CPU never touches, so long as the CPU does not read them. The light scene
check (`-Dquadrature.scene.check=true`) reads them every 600 frames through a staging buffer filled by
`glCopyNamedBufferSubData`, as the ray check does; a buffer used only as a copy's source was not moved
in any measured set.

**Speed.** GPU time of a batch at radius 20, the median over 12 sets of each set's median of five,
from the scene's own buffers: the walk as shipped (2026-11-19); in brackets the earlier
walk with coarser bits, at P0 clocks. The walk as shipped was run without clock
samples, the sampler not having been started for those tours; the five repeats of each of its sets
agreed as closely as the earlier walk's did at P0: the most less the least, over the median, was
0.6 to 0.7% at its median over the measurements, against 0.8 to 1.6%.

| Class, length in blocks | 65,536 rays (MEDIUM) | 524,288 (HIGH) | 2,097,152 (MAX) | Nodes a ray, MAX's batch |
|---|---|---|---|---|
| Probes, 16 | 0.062 ms (0.057) | 0.339 ms (0.308) | 1.056 ms (0.917) | 5.8 (4.0) |
| Probes, 64 | 0.220 ms (0.176) | 1.413 ms (1.183) | 4.892 ms (3.928) | 17.3 (11.3) |
| Probes, 256 | 0.528 ms (0.409) | 3.340 ms (2.676) | 12.170 ms (9.344) | 34.1 (23.6) |
| Low sun, 16 | 0.058 ms (0.072) | 0.359 ms (0.385) | 1.353 ms (1.328) | 15.1 (9.3) |
| Low sun, 64 | 0.197 ms (0.190) | 1.038 ms (0.948) | 3.550 ms (3.192) | 31.5 (18.3) |
| Low sun, 256 | 0.336 ms (0.285) | 1.615 ms (1.476) | 5.438 ms (4.784) | 40.5 (25.6) |
| Noon, 16 | 0.051 ms (0.055) | 0.294 ms (0.276) | 1.179 ms (1.054) | 14.6 (8.4) |
| Noon, 64 | 0.097 ms (0.081) | 0.514 ms (0.426) | 1.952 ms (1.604) | 21.3 (13.2) |
| Noon, 256 | 0.137 ms (0.114) | 0.781 ms (0.653) | 2.955 ms (2.502) | 32.1 (24.0) |

In million rays a second, MAX's batch as shipped: probes 1,985, 429 and 172 at 16, 64 and 256
blocks; toward the low sun 1,550, 591 and 386; at noon 1,780, 1,075 and 710.

- **Without the coarser bits** the walk visits 1.3 to 1.7 times the nodes and takes 1.07 to 1.30
  times as long for probe rays and 0.79 to 1.22 times as long for rays toward the sun: a cell's step
  costs less than a block's, so the time grows more slowly than the nodes. It ends every ray in the
  same cell at the same distance.
- **Probe rays run at well under half the rate of coherent ones per node.** In MAX's batch at 256
  blocks a probe ray visits 34.1 nodes and a ray toward the low sun 40.5, but the batch takes 12.2
  against 5.4 ms: 5.9 against 15.6 billion nodes a second (with coarser bits, 5.3 against 11.2).
- **The radius barely matters.** Probe rays at 256 blocks in MAX's batch, as shipped: 11.44 and
  12.17 ms at radii 16 and 20; with coarser bits 7.40, 9.08 and 9.34 ms at 12, 16 and 20, where 43%
  of them left the box at radius 12, 18% at 16 and 13% at 20.
- **Small batches leave the card idle:** 65,536 rays run at 50 to 74% of the rate of two million.
- **Noon is the easy case.** The tour holds the sun overhead; rays toward it climb out of the box,
  97 to 100% leaving it, so far shadows are priced from the low sun.
- **Where each ends, probes:** at 256 blocks in the MEDIUM and HIGH batches 54 to 60% hit; in every
  batch 9 to 23% began in a cell that blocks (probes are not moved out of terrain), and 0.2 to 5% met a
  cube not known; in HIGH's batch 11 to 27% left the box.
- **Underground**, at y 22 and 30 inside rock, with the earlier walk, 97% of probes begin in a cell
  that blocks and every probe batch takes under 0.6 ms (the shadow classes start from the surface and
  cost what they do above); the tour's capture never fires inside rock, so only this one place was
  measured, and no open cave was found for this seed.

**Each tier's batch as it would run**, the walk as shipped, at its own radius (HIGH 16, MAX 20;
MEDIUM at 16 as well, radius 12 not being measured again: with coarser bits it took 0.18 and 0.37 ms
there against 0.18 and 0.41 at 16), and spread over frames; in brackets the earlier walk:

| Tier | Batch | Whole update | A quarter a frame |
|---|---|---|---|
| MEDIUM | 16x8x16 probes, 32 rays: 65,536 rays at 64 blocks; at 256 | 0.22 ms; 0.53 ms (0.18; 0.41) | 0.06 ms; 0.13 ms |
| HIGH | 32x8x32 probes, 64 rays: 524,288 rays at 64 blocks; at 256 | 1.45 ms; 3.47 ms (1.19; 2.66) | 0.36 ms; 0.87 ms |
| MAX | two cascades of 32x8x32 probes, 128 rays: the near one (4 blocks apart) at 64 blocks and the far one (16 apart) at 256 | about 8.5 ms (6.6) | about 2.1 ms |
| MAX far shadows | a ray toward the low sun at 256 blocks, a million of them | 2.59 ms (2.28) | 0.65 ms |

MAX's two cascades were measured together at one length (4.89 ms at 64, 12.17 ms at 256); the line
above takes half of each. The far-shadow line is per million rays: a whole 2560 by 1440 picture is
3.7 million.

**Two more kinds of place, 2026-11-19.** The same benchmark and check on the brick-slot tours, each on a
fresh instance with a jar from tree 362b8b38: open water (seed 8675309, 12 whole sets) and rugged rock forms
with open caves (seed 101, 14 whole sets). MAX's batch of two million rays, at 16, 64 and 256 blocks:

| Place | Probes | Toward a low sun | Shadows from above |
|---|---|---|---|
| The dwell tour's places (above) | 1.1, 4.9, 12.2 ms | 1.4, 3.6, 5.4 ms | |
| Open water | 0.50, 0.87, 1.01 ms (75% hit) | 1.61, 3.81, 5.31 ms | 1.31, 1.93, 2.54 ms |
| Rugged rock and open caves | 0.63, 1.63, 9.62 ms | 1.19, 2.76, 3.72 ms | 1.04, 1.45, 2.55 ms |
| A town of 36 stone buildings, 2026-11-20 | 0.98, 3.97, 8.76 ms | 1.34, 3.44, 4.68 ms | 1.18, 2.10, 3.22 ms |

Probes over water end at its surface. Over rugged ground they pass through open air at 16 and 64 blocks
without meeting anything and cost most only at 256. No place measured here is dearer than the dwell tour's
places for any class, so the tier costs taken from them stand. The check found no difference in either run. The
town, built by its own tour (	own-2485331) on a platform above the forest tour's last places on a fresh instance:
36 hollow buildings ten blocks square and twelve high with glass bands, streets three to six blocks wide; it too is no
dearer for any class.

### The tier benchmark

Measured 2026-11-18 and 19 on an RTX 3060 12 GB, driver 610.88, window 1280 by 720, with
`-Dquadrature.tierBench=calibrate`, which runs the benchmark wherever the player holds still with
near terrain caught up, three times a place, and appends each run to the client's
`quadrature-tier-runs.jsonl`. The card's clocks were sampled beside every tour by `nvidia-smi`,
as evidence only. Instances are fresh, seed 2485331, scale 4, without distant terrain;
`quadrature-tier-02` ran an exploratory build without the settling load, `quadrature-tier-03`
and `-04` a build of the committed branch, and `quadrature-tier-05` the calibrated
build.

**The picture is unchanged with the benchmark on.** Own terrain with the benchmark running
(54 runs over the tour) against the game's terrain in the same instance, forest tour at radius
12: 17 of 17 views pass `near.json`, the worst view 07 at 0.024%. The reference was checked
against its settling run; no view was captured facing elsewhere. The captures fall seconds
after each place's runs, so they also show that the probes leave no state behind. No driver
error came during the tour.

**The card's clock decides what a probe reads.** One place, one build, the view held still, a
radius of 20, six runs: the first three timed while the card sat in a low state, the last three
once it had reached its top one.

| Runs | Bandwidth, 256 MiB | Opaque terrain at 1280 by 720 | At 2560 by 1440 | At 3840 by 2160 | The light's box |
|---|---|---|---|---|---|
| 1 to 3 | 137 to 193 GB/s | 2.51 to 2.64 ms | 2.96 to 4.25 ms | 5.36 to 7.50 ms | 7.27 to 9.11 ms |
| 4 to 6 | 348 to 351 GB/s | 1.305 to 1.309 ms | 1.714 to 1.726 ms | 3.11 to 3.13 ms | 4.04 to 4.11 ms |

- Under the game alone the card moves among P5, P3 and P0, graphics 510 to 1,440 MHz and
  memory 810, 5,001 or 7,501 MHz, and reaches about 1,950 MHz and 7,501 MHz only under added
  load. A whole run left in P3 reads the bandwidth kernel at two thirds, the ratio of the
  memory clocks.
- At one place and one state the runs agree to a tenth of a percent: over the forest tour's
  places, the median spread of a figure over a place's runs was 0.03 to 0.07%.
- Without a settling load the first run at each place was the slow one; the benchmark now runs
  one until two series of its own times agree (ARCHITECTURE 12.1.1).
- **A place whose cubes have not arrived** reads as caught up, since nothing waits to be
  meshed: 13 of the first tour's 65 runs drew no terrain. A run now also needs the count of
  meshes held to stay the same, and above none, while the view stands still.

**Repeatability, with the settling load.** The committed branch on two fresh
instances, the forest tour at radius 12, own terrain drawn forward with both layers of the
light's depth and the light scene on the GPU: 100 runs, three a place, 93 of them settled and
drawn. The other 7 never met the 2% agreement then asked of the settling load, with times at
the top state's; the rule now asks 5%. The settling load agreed after 13 to 15 frames in most
runs and within 40 in nearly all. A place's first run now reads as its later ones: 0.841 ms at
1280 by 720 at the first place, where an instance's settled runs before read 0.838.

| The score's spread, (max - min) / median | Median | Worst |
|---|---|---|
| The runs at one still view, one instance | 0.46% | 18.3% |
| One place, two fresh instances, each place's median | 0.48% | 15.2% |
| The 17 places, each place's median | 26.3% | standard deviation 6.8% |

- By probe, across places: terrain a standard deviation of 8.6%, the light's box 7.1%,
  bandwidth 1.9%, the trace 26.5%. At one place the trace read 4,267 million rays a second,
  against 290 to 460 at the rest: its rays met the light scene's copy before it had caught up
  (below, the light scene's copy), which the benchmark now waits for.
- **The band exceeds the spread.** At 15% of the budget it is thirty times the spread at one
  place and on two instances, and 2.2 standard deviations of the spread between places. A card
  that sits exactly on a boundary changes tier on a run at another place about once in seventy
  runs; elsewhere, less.
- The worst cases at one place came from interference that recurs every few frames landing on
  one resolution, since each round took the sizes in one order: 1280 by 720 read 1.39 ms where
  1920 by 1080 read 1.23. The order now turns each round.
- The card's score against the calibration fitted on these runs: 0.97 at the median,
  0.86 to 1.17 over the 93 runs; against the one refitted over three radii, 0.96, 0.85
  to 1.14 over 128.

**Radii 16 and 20, and the calibrated choice.** The calibrated build on a fresh
instance, the short dwell tour (two waits a place, 13 views) at radius 20 and then 16, with the
light's depth, the scene on the GPU and the trace probe. Opaque terrain at the views where the
dwell tour and the forest tour stand alike, against radius 12 on the two instances above:

| Against radius 12, the same views | 1280 by 720 | 1920 by 1080 | 2560 by 1440 | 3840 by 2160 |
|---|---|---|---|---|
| Radius 16, seven views, median | 1.46 | 1.39 | 1.37 | 1.24 |
| Radius 20, two views (this tour's one sound view and the exploratory build's) | 1.95 | 1.83 | 1.72 | 1.44 |

- The step falls with the resolution: a farther radius adds primitives, and their share of the
  time falls as the pixels rise. The table holds a curve for each radius.
- **At 1280 by 720, the window, every counted run chose HIGH** for speed and MAX for memory,
  8,637 MiB being free at the first screen; the scores ran 0.78 to 1.06, 0.98 to 1.06 at most
  places. DLSS had room above HIGH there.
- **At radius 20 four runs measured a place still arriving.** The count of meshes held still for
  the 240 frames between batches while the view's search passed through about 9,600 cubes not
  loaded; the probe drew about 5,000 primitives, read the card at 3.6 times the reference and
  chose MAX, which the band does not stop, before the place's later runs chose HIGH again. A run
  now needs the search to meet no cube that is not loaded, or that count to stand still for 15
  seconds, and one whose terrain drew under 200,000 primitives chooses nothing (below).
- **The calibration was then refitted** over 128 runs at the three radii, with item 4's trace
  costs and item 6's costs of own temporal anti-aliasing and the scaler priced in. That commit
  changes no code path: this tour's choices were made with the calibrated table, and a unit test
  feeds the new table this card's measured run (radius 16, the rainforest's high view) at four
  outputs. It takes HIGH at 1280 by 720, 1920 by 1080 and 2560 by 1440, as the calibrated table did,
  and MEDIUM at 3840 by 2160 as it did, a boundary case with LOW (below, the walk and the
  scaler as they ship).

**The final code on the GPU.** The final branch, its settle rule and its floor of
primitives with the refitted table (the scaler's and the rays' costs since changed under the test
above, below), on a fresh instance: the dwell tour at radius 20, five waits a place, then the
forest tour at radius 12.

| Tour | Runs | Caught up, after the view came to rest | Meshes held then | Primitives drawn | Tier at 1280 by 720 |
|---|---|---|---|---|---|
| Dwell, radius 20 | 14 at 5 views | 6 to 19 s, every one with no cube of the box not loaded | 12,668 to 18,456 | 1.22 to 7.76 million | HIGH in all, memory MAX |
| Forest, radius 12 | 50 at all 17 places | 0 to 13 s, every one with no cube of the box not loaded | 2,609 to 4,651 | 0.27 to 3.53 million | HIGH in all, memory MAX |

- No run settled by the count standing still, so no run of a place partly arrived; no run drew
  fewer than 200,000 primitives, and none was turned away. At radius 20 the rainforest's place
  caught up only at its last view: its earlier views had cubes still to come when they ended.
- The scores ran 0.91 to 1.05 at radius 20 and 0.88 to 1.13 at 12, the window's choices those
  the test asserts. No driver error, no out-of-memory notice.
- 8 of the 50 forest runs reached the settling load's 300 frames without its times agreeing
  within 5%, at the top state's times all the same (the arithmetic pass 2.01 to 2.23 ms against
  2.03 at the median of the rest); one late reading off by more kept the agreement from holding,
  and the cap let them go on.

**The walk and the scaler as they ship.** With item 4 merged, the table takes the
rays' costs of the walk that reads no coarser bits (rays through the scene, above; that run
sampled no clocks, and its figures are taken as the top state's): MEDIUM 0.53 ms a frame, HIGH
0.87, MAX's cascades 2.13 and its far shadows 5.43. The scaler's are its plain kernel's, the one
it ships, at 2560 by 1440 output: 0.92 ms of passes at 0.67 and 0.78 at 0.77, the 0.28 ms
between them held fixed. The unit test of this card's measured run gives the tiers it gave
before: HIGH at 1280 by 720, 1920 by 1080 and 2560 by 1440, with fits of 2.29, 1.82 and 1.37,
and MEDIUM at 3840 by 2160 with 1.07 (the table before, 1.03); memory MAX at all four. On the
reference card MEDIUM takes 6.62 ms of the 7 at 3840 by 2160, or 6.97 ms were the gaps to
follow the pixels too, and this run MEDIUM either way. The trace probe walks the same way, so
its reference rate, measured on the walk that read the coarser bits, is scaled by the probe's
batch's own times on the two walks, 0.180 against 0.222 ms, to 305 million rays a second, and
the run's trace in the test by the same factor (ARCHITECTURE 12.1.1); the benchmark's version is
2. No run was made on the GPU for it.

**The light scene's copy.** On the merged branch the benchmark ran 51 times on a fresh instance
over the forest tour at radius 12, at version 2: every run chose HIGH at the window, and at 15
of the 17 places the trace read 0.78 to 0.82 times the final code's run above (median 0.79,
against 0.81 from the walk's own times), 290 million rays a second at the median against the
305 of the reference. Place by place the two set apart one place of the final code's run (runs 7
to 12, two views at -15873.5): its trace took 0.015 ms for 65,536 rays, 4,267 million a second,
where the merged jar read 230 to 290 million. The scene's copy says why: after the view's jump
there it held no brick, with about two million cubes queued to be taken from the scene, 512 a
frame, and held none for about 35 s while near terrain stood caught up, so the rays left at
once. The queue held each cube many times over, a box being 15,625 cubes. The same held for ten
runs of the repeatability tours, at two places on two instances, the copy holding no brick with
100,000 to 1.8 million cubes queued; nine of them are among the 128 calibration runs, whose
median trace is the same without them.
The queue now holds each of the box's entries at most once, and an entry is taken for the cube that
lies there when it is taken. Under the same conditions, a dwell at radius 20 and then the
forest tour at radius 12 on one fresh instance, the queue held at most 15,113 cubes for the box of
15,625; the copy caught up within 0.026 s of near terrain all 33 times a place came to rest; the
light scene's check found no difference in 17 checks; and the trace at the two views that had met the
empty copy read 0.228 to 0.291 billion rays a second.

- **Nothing is timed until the copy has caught up**: nothing left to take from the scene or to
  copy, and some bricks held (`TerrainSettle`, through one read-only figure of the copy's,
  `TerrainHook.sceneCopyWaiting`). A unit test holds a place whose meshes have all arrived and
  whose copy works through two million queued cubes to running nothing until the copy is done.
- **A trace far from the other probes chooses nothing.** Over the 128 runs, the 118 others
  read the trace within 1.29 times of the geometric mean of the run's other ratios, a standard
  deviation of 1.14 times in the logarithm; the runs that met the empty copy stood 10.6 to 12.7
  times above, and the first run at one place at radius 16 3.5 times below (0.110 billion rays
  a second, then 0.309 and 0.315 at the same view). A run whose trace stands past twice or half
  the others now chooses nothing: 5.2 standard deviations past the sound runs and far inside
  both kinds of fault. A unit test feeds two of those runs' measured figures to the table, and
  neither chooses; this card's run of the tiers test agrees. With both changes the benchmark is
  at version 3.
- **The stored tiers set the groups at startup** (2026-11-20, jar from the commit with
  `TierStartup`): on a fresh instance of the 32 km world, the forest tour twice with the first-launch
  path on. The first run found nothing stored, benchmarked at the first still view and stored speed
  MEDIUM and memory MAX with the render scales 0.67, 0.77, 1.00 and 1.00. The second applied them
  before the game's classes loaded (`quadrature.taa=true`, `quadrature.scale=0.77`,
  `quadrature.distant.reach=384`, `quadrature.shadow.near=false`); the scaler started at 0.77 with the
  temporal pass and distant terrain at a reach of 384, and the benchmark did not run again.
- **Version 4 changes only the scoring** (2026-11-20): LOW and MEDIUM are priced at their own scale
  with the scaler and at the output's resolution with the temporal pass alone, and render below
  the output only where that costs less (D23). The probes are unchanged and no GPU run was made for
  it. On this card's stored run the same speed tiers were chosen at all four outputs; MEDIUM kept
  0.77 at every one, and LOW kept 0.67 from 1920 by 1080 up but drew natively at 1280 by 720, where
  at its radius it saved less than the scaler cost. Version 5 counts distant terrain, whose pixels
  make the scale pay there too (distant terrain's cost).
- **The settling load does not wait on the copy for its own sake.** It begins only once the
  place has caught up, the copy included, so it waits by construction. Its high times at the
  first run of a place (5 of the 50 runs: 2.99 to 4.49 ms of arithmetic against 2.01 to 2.20)
  are a lower clock state held steady, not the copy's work: in four of them the pass over the
  large set read 1.15 ms against 0.77, 1.50 times, the ratio of the memory clocks of 7,501 and
  5,001 MHz. Three
  of them came with the copy at rest, one while it was still copying bricks and one with it
  empty and doing nothing on the GPU; one run at the empty copy settled at 2.01 ms. Each of those
  runs' probes read as its place's later runs (bandwidth 0.99 to 1.00): the warm-up repetitions
  and the untimed load brought the clocks up before the timed ones.

**A driver update, left to be run.** Every run so far is on driver 610.88. A driver is the
user's to install, so the repeat across one is a step left:

1. With the new driver installed, confirm its version (`nvidia-smi --query-gpu=driver_version
   --format=csv`) and that the capability dump's driver fingerprint has changed.
2. Play one tour on an instance that holds a stored result from 610.88 at the current benchmark
   version (`quadrature-driver-01`, stored 2026-11-20 at version 6), with
   `-Dquadrature.tierBench.firstLaunch=true` and the light's and the scene's switches: the log
   must say the first-launch path runs because the stored result is under another key, the
   same GPU and another driver, and that the band holds to the stored tiers. The tiers applied at
   startup on that launch are still 610.88's ("Tiers at startup, as chosen last"); play one more
   tour, whose startup must apply the new run's tiers and whose benchmark must not run again.
3. Play the forest tour with `-Dquadrature.tierBench=calibrate` on that instance and on a
   freshly prepared one, and set the scores beside 610.88's at the same places: the driver's
   effect is the difference of the medians against the spread at one place, and a tier may move
   only where a fit lies past the band.

The same path was run without a driver change, on the calibrated build on a fresh
instance, by replacing the stored result's driver and key between two tours. The second tour's
gate said: "the first-launch path runs the benchmark: the stored result is under another key,
the same GPU, another driver; the band holds to speed HIGH and memory MAX". Its 33 runs chose
HIGH, and the result was stored again under the true key.

**Switches.** `-Dquadrature.tierBench=calibrate` (every still place, `.repeat` runs a place,
3; `.stillFrames`, 240; `.heights`, 720,1080,1440,2160) or `once`;
`-Dquadrature.tierBench.firstLaunch=true`, the player's path; `-Dquadrature.tier.memoryLimitMiB`
takes the card to have that much memory; `-Dquadrature.tier.<group>=<tier>` overrides a group.

### Own temporal anti-aliasing and scaler

Measured 2026-11-19 at 2560 by 1440 on one fresh instance, with a jar built from commit
the final commit, on the RTX 3060 with driver 610.88 and `quadrature.exitOnOutOfMemory=true` on every
run. The scaler is Keys' separable cubic, the plain kernel, which that jar ran behind a switch
since removed; the shader shipped computes the same, without the luma lane only the other
kernel read. A kernel steered along edges by the structure tensor was measured beside it in
the same jar and declined (D23); its figures are kept as the comparison, marked *steered*. The
short tour has seven views: six of the forest tour, three places far and near, and one of a
glowing iron golem on a red team. Quality is scored against own terrain at the output's size
with both switches off, by `frames.quality`: PSNR, structural similarity, and edge
detail, the frame's mean luma gradient over the native frame's.

- **A first design failed**, on an instance before this one. It shrank every viewport of the
  display's size inside the world pass. GTCEu Reloaded's bloom copies the game's picture into
  framebuffers of its own and draws it back through viewports of the display's size every
  frame, so the scene came out shrunk twice, 1151 by 649 in a corner. The framebuffer and
  display size that stand in for the pass replaced it (ARCHITECTURE 4.8).
- **Both switches off.** Own terrain against a game-drawn run of the same instance over the
  full forest tour: 16 of 17 views pass `near.json`. View 07 differs in 0.2046% of its pixels,
  within the 0.2131% by which the game-drawn run differs from its own settling run there (the
  river in view 07).
- **Motion from depth.** With `quadrature.taa.check=true`, every reading of the motion target
  at the still views, 29 or 30 a run, had a mean of at most 0.00005 px and a greatest of
  0.0001 px.
- **Where the picture lands.** The global shift of each scaled view against the native one
  (the `shift` measure of Workbench's frames module) is 0.00 px in six of the seven views at 0.67 and at
  0.77, the
  golem's view among them, and in the last, a near view, 0.20 px down at 0.67 and 0.25 px down
  at 0.77, 0.05 px left at both; the steered kernel gave the same. The measure finds a real
  frame moved by a known fraction of a pixel to the twentieth of a pixel it resolves.
- **Glowing entities.** The golem's outline is laid on at the output's size in place, after
  the scaler: in frames captured at the end of the game's frame, after the outlines, the native
  run and a run at 0.67 (steered) show the same 3,064 red pixels with the same bounds. Tour
  captures are taken in the last world drawing, before the game lays outlines on, so they show
  none at any scale.
- **Framebuffers.** 29 are made at startup with the scaler on and none afterward, counted in
  each timing report.

The scaler's passes at the median of the short tour's views, GPU ms. The `scaler` stage holds
the composite, passes from the depth copy on; the terrain depth is copied at the entities
boundary. The rest of the stage, 0.1 to 0.4 ms, is the work between the timed passes.

| Pass | 0.67 | 0.77 | 0.67, steered | 0.77, steered |
|---|---|---|---|---|
| Terrain depth copy | 0.035 | 0.040 | 0.033 | 0.040 |
| Depth copy | 0.035 | 0.040 | 0.033 | 0.040 |
| Motion | 0.059 | 0.061 | 0.056 | 0.061 |
| Temporal | 0.313 | 0.294 | 0.287 | 0.293 |
| Scale | 0.385 | 0.274 | 0.613 | 0.475 |
| Depth stretch | 0.096 | 0.072 | 0.088 | 0.071 |
| The `scaler` stage | 1.000 | 1.072 | 1.386 | 1.328 |

- **What the frame saves.** Opaque and translucent terrain take 2.00 and 2.03 ms native on
  the two native runs, and 1.24 ms at 0.67 and 1.44 ms at 0.77 scaled (1.08 and 1.26 ms in the
  steered runs). Opaque terrain differs by 0.13 ms between the plain and the steered run at
  each scale, though the kernel runs after it: these stage times vary between runs by about
  that much. The frame's GPU sum rises from 2.11 ms native to 2.39 ms at 0.67 and 2.58 ms at
  0.77 (2.45 and 2.64 ms steered): on this tour the world is too light for the composite to pay
  for itself.
- **Break-even.** The composite pays for itself once the world's stages that scale with the
  drawn size take more at the output's size than the figures below. Scaling with the pixel
  count is the best case; this tour's terrain saved less, since part of its cost is per vertex.

| World time at the output's size to break even, ms | 0.67 | 0.77 | 0.67, steered | 0.77, steered |
|---|---|---|---|---|
| If the stages scale with the pixel count | 1.8 | 2.6 | 2.5 | 3.3 |
| At the share this tour's terrain saved | 2.6 | 3.9 | 3.0 | 3.6 |

| Against native, short tour | PSNR, dB | SSIM | Edge detail |
|---|---|---|---|
| 0.67 | 28.30 | 0.811 | 0.512 |
| 0.77 | 28.89 | 0.837 | 0.559 |
| 0.67, steered | 28.22 | 0.808 | 0.500 |
| 0.77, steered | 28.83 | 0.835 | 0.548 |

- **The steered kernel** scored no better than the plain one at either scale, nor over the six
  views both 0.67 runs share with one native run (28.44 against 28.50 dB, 0.802 against 0.805,
  0.497 against 0.508), and its scale pass cost 0.23 ms more at 0.67 and 0.20 ms more at 0.77.
  Against the plain kernel at 0.77 it is 47.2 dB and SSIM 0.997. It is declined (D23).
- **Under motion**, from frames captured at the end of the game's frame along one scripted
  path, native against 0.67 with the temporal pass, from the same pose. That run's scaler was
  the steered kernel; the kernel works on the temporal pass's result and never feeds the
  history, so the recovery and the trailing below are the plain kernel's too. While the camera
  holds still the structural similarity is 0.677, and a frame changes from the last by 0.37
  levels of 255 against 0.16 native: the offset leaves 0.2 levels of flicker. After a cut the
  similarity recovers in four frames, 0.624, 0.654, 0.668, 0.673, then 0.675 to 0.678; a resize
  drops the history and recovers the same way. Panning 0.23 degrees a tick, about 4 px at the
  center for the default field of view, the scaled frame lies 0.41 px behind the native frame
  of the same tick on average; the two runs captured at different points within the tick, and
  the poses' difference accounts for 0.54 px, which leaves -0.12 px, from -0.34 to +0.15: no
  trailing beyond a third of a pixel. The similarity while panning, 0.610, carries the same
  difference in pose and does not measure ghosting by itself.
- **Not measured:** the picture with a mod's post-processing that keeps the game's framebuffer
  from before the pass. Variance clipping is not used and its gain is not measured (D23).

### Entities' own motion

Measured 2026-11-20 with a jar built from tree 0ab0e7c4, on a fresh instance of seed 2485331 at
scale four: the forest tour with three iron golems summoned beside the player at three views, own
terrain, the scaler at 0.67 with the temporal pass and `quadrature.taa.check=true`, which reads the
motion target back every 600 composites. The first tour ran without entity motion, the second with
`quadrature.taa.entityMotion=true` (research R4, 7b.5). At a still view the camera gives every pixel
no motion, so pixels that move there carry an entity's own.

- **Without it, a walking golem has no motion.** All 12 reads at the golem views had a greatest
  motion of 0.0001 px and no pixel past 0.01 px, while the golems wandered.
- **With it, the golems' pixels move with them.** At the same views 10 of 12 reads had 16 to 3,284
  pixels past 0.01 px, the greatest from 0.04 to 4.72 px; the other two fell where the golems stood
  still. 21,426 entity records were written over 12,319 frames.
- **Nothing else moves.** Of the 73 reads at the other views, the only two with moving pixels were
  at the two views beside the last golems' place, where they were still in sight.
- **The history it reads is twice as near.** A moving entity's place on screen follows the
  server's ticks and the network, so no two runs, native or scaled, show it alike, and no
  reference holds the same picture. The measure is taken in the same frame instead, with
  `quadrature.taa.entityMotion.measure=true`: where an entity's own motion moves a pixel, the
  temporal pass reads the history there and where the camera's motion alone would have read it,
  and sums how far each lies in luma from the frame, unclipped. On a fresh instance, the same tour
  and settings (jar built from the commit with the measure): over 1,156,870 such pixels the
  history entity motion read lay 0.0436 from the frame, the camera's 0.0827. In the three 600-frame
  windows with the most moving pixels (97,000 to 470,000) it was 0.044 against 0.056 to 0.092;
  in windows of a few hundred pixels, where the golems barely moved, the two were about equal,
  and in one of 469 pixels the camera's read nearer.
- **Against native, the moving body is nearer.** One subject does repeat between runs: the
  player's own body seen from behind, which the motion helper moves by ticks (helper 0.2.2 adds
  third person and a flying creative player, since a spectator is not drawn). The camera follows
  it, so it holds still on screen while the world moves, which the camera's motion alone gets
  wrong. On a fresh instance, the helper's pan (80 ticks moving 3 blocks and turning 18 degrees,
  40 held, a cut) at 1920 by 1080 was captured every tick natively and at 0.67 with the temporal
  pass, by the camera's motion and by entity motion. The instance's first run is left out: its
  light differs from every later run's, as the forest's does (measured repeatability). Scored by
  PSNR over the box around the body, against each of two later native runs:

  | Against | Phase | Camera's motion | Entity motion |
  |---|---|---|---|
  | Native, run 4 | Moving | 23.15 dB | 23.50 dB |
  | | Held | 23.34 dB | 23.61 dB |
  | | After the cut | 24.31 dB | 24.76 dB |
  | Native, run 5 | Moving | 22.72 dB | 23.05 dB |
  | | Held | 22.78 dB | 23.00 dB |
  | | After the cut | 23.80 dB | 24.13 dB |

  Entity motion stands 0.22 to 0.45 dB nearer in every phase against both; over the whole frame,
  where the body is a small part, 0.02 to 0.11 dB. The two native runs stand 29.0 dB apart on
  the body while moving, the frames drawn at partial ticks 0.06 and 0.12, and the same after the
  cut: the scaled runs' distance is the scale's.

### The four together

Measured 2026-11-19 at 1280 by 720 on one fresh instance, with a jar built from the commit that
merges the rays through the bricks, the tier benchmark, own temporal anti-aliasing and scaler, and the
handoff to Vulkan onto the build pool.

- **Every switch off.** Own terrain against the game-drawn run of the same instance: 17 of 17 forest
  views within `near.json`, 15 of them under 0.02% changed; view 07 reads 0.0779%, where two
  game-drawn runs of the instance differ by 0.0698%.
- **The scaler at 0.67, plain kernel.** The picture's shift against own native is within 0.05 px on
  all six views of the short tour; history is kept in 17,676 of 17,694 composites; motion reads
  0.0001 px at most in still views. Quality at this output is not that of 2560 by 1440 and is not
  compared with it.
- **The tier benchmark** (`calibrate`, radius 12): 51 runs, each choosing HIGH at the window. The
  trace probe's rate per place is 0.78 to 0.82 times that of the walk with coarser bits at 15 of 17
  places (median 0.79), against 0.81 for the probe's batch in the ray benchmark.
- No out-of-memory notice, failed check, OpenGL error or exception from Quadrature in any run.

Since that jar, the tier benchmark waits for the light scene's copy and turns away a trace far from
the run's other ratios; those paths are unit tested, and no run above traced outside the
bound. The handoff's refusal beside the scaler ran later the same day, on that code with the
DLSS shim beside it: with the scaler at LOW and DLSS asked for, and at HIGH with the stand-in,
the handoff turned itself off at its first frame with one warning and opened no Vulkan device,
and the scaler ran, 5 of 5 views each. Since then DLSS takes the scaler's picture instead (DLSS
taking the scaler's picture).

### Bloom and emissive geometry through the render interface

Since 2026-11-21 GTCEu: Reloaded draws no bloom of its own: it declares its emissive layer and submits
its fusion reactor ring and cable heat glow through OrthLib's render interface, and Quadrature, the
interface's provider, draws them with its own glow (D25, D27, D28; ARCHITECTURE 10). Measured on the
RTX 3060 at 1280 by 720, every run in a queued turn with textures held still, on a tour of GTCEu:
Reloaded's emissive blocks: the entity tour's rows at heights 200, 300 and -40, each with lit lamps of
every color and active coils, and after the row at 200 three views of working machines on a platform
of their own, built by the tour's own commands: a formed electric blast furnace whose coils run
active, a fusion reactor Mk1 running with its ring, and a tin wire held at a glow by pulses. Every
command succeeds, the machines stand and run in the instance's next run, and the views the tour
shares with the entity tour are unchanged. One instance holds GTCEu: Reloaded before the interface,
with its own bloom pass; a second, given the first's world, holds GTCEu: Reloaded on the interface,
OrthLib and Quadrature as provider. GTCEu: Reloaded's own pass lays its glow with full-screen quads at
depth 0 and the depth test on, which reversed depth rejects over all geometry, so the runs set beside
it use conventional depth.

- **Without glow.** Quadrature with the glow off against GTCEu: Reloaded's own path with its bloom
  setting off: 7 of 11 views pass `near.json`, the running fusion reactor and its ring identical byte
  for byte. The blast furnace and the hot wire differ only by GTCEu: Reloaded's smoke particles, which
  fall anywhere; the room at -40 differs on up to 54% of its pixels by at most 92 levels, where two
  runs of GTCEu: Reloaded's own path differ on 71% of them (the room's flickering block light).
- **The glow.** In the images both glow around every lamp, the active coils, the casings' emissive
  borders, the ring and the hot wire. Set against GTCEu: Reloaded's, each less its run without glow,
  over seven views, with the six levels and the gain the chain now has (set by switches on the jar
  measured here): Quadrature adds 1.05 of the light, 0.98 to 1.00 of it at the two rows in the air and
  the blast furnace, 1.35 at the fusion reactor and 1.14 at the hot wire, and 0.71 to 0.85 in the dark
  room at -40, over whose dark background GTCEu: Reloaded's wider glow reaches farther. Quadrature's is
  tighter, by design: within 32 pixels of the glowing faces lies 23% of the light it adds against 17%
  of GTCEu: Reloaded's, beyond 65 pixels 55% against 64%. With five levels it added 0.91 of the light at
  its gain of 1.5 and reached less far still: the ratio of the two glows by distance from the faces
  spanned 2.2 times its least, against 1.6 with six. With the levels weighed equally, a gain bright
  enough for the halo blew the cores out.
- **The default gain.** The glow check above set the gain by switch. Without the switch the stage's
  gain was 0, so nothing glowed: its default was set before the calibrated gain it names. `BloomStageTest`
  now holds the gain the stage uses with no switch to 9/7 at six levels.
- **Cost.** The glow's GPU time, translucent terrain's median at each view with glow less without:
  GTCEu: Reloaded's own pass adds 0.31 to 1.78 ms (median 0.94), each group of its tickets blurred
  whether or not in view; Quadrature's glow 0 to 0.83 ms (median 0.43), and nothing at the four views
  where nothing glowing is in view. At band-200, where GTCEu: Reloaded's pass is at its least (the
  lamps alone), Quadrature's costs more: 0.43 against 0.31 ms, in two runs of each. Windows of
  identical work differ between runs by as much as one view's 0.35 and 0.64 ms, the card's clocks
  following its load; power states were not sampled. Within one run, glowing on frames a mix of the
  frame number picks, the glowing frames' draws take 0.057 ms against 0.015 on plain ones and the
  glow's passes 0.513 ms, of which the products and the first halving, at full size, take 0.247; the
  sixth level adds 0.013 ms.
- **State.** The state audit, taken in a window of 120 frames every 600 through the tour with no
  consumer but GTCEu: Reloaded, read 55 windows: in 51 its own callbacks ran (the ring's and the hot
  wire's), in 32 the glow. In every one the mods' callbacks and the glow leave nothing changed, each
  change the emissive stage makes is undone within it the same number of frames, and the passes after
  it, the game's last and the hand, find what they found before. A first run, its window at the
  tour's start, audited the interface's self-test squares the same way.
- **The temporal pass.** With the temporal pass making the picture, the glow is laid after the scale
  pass on every frame that glows, from the weight the pass resolves in its history: around the lamps,
  the coils and the ring as without the pass. It costs 0.327 ms there, its small passes a quarter
  quicker than the same passes in the lighter frames measured above.
- **Without Quadrature.** A third instance, given the first's world, holds GTCEu: Reloaded on the
  interface and OrthLib but neither Quadrature nor any other provider, with Cubature's reference build
  drawing the world: emissive textures are drawn at full brightness in their fallback layer and
  nothing glows, and OrthLib draws the fusion reactor's ring and the wire's heat plainly at the end of
  the world pass, where the tour's capture finds them. Against Quadrature with the glow off, the views
  away from the machines differ by 0.19% of their pixels at most, the blast furnace and the wire by
  their smoke, as two runs of this instance do, and the reactor's view by 1.2%: the controller's
  animated screen, which only Quadrature holds still, shows another frame, and block edges in the
  distance differ between the game's drawing and Quadrature's.
- No out-of-memory notice, failed check, OpenGL error, retired contribution or exception in any run.

### Connected textures

Checked 2026-12-22 with a resource pack giving five textures a `quadrature:connected` section: a frame
with a fill, a border whose covered faces break, one whose covered faces join, a border on glass in the
cutout layer and one on stained glass in the translucent layer.

- **Pictures.** Walls and three-sided corners of 8 blocks, each centered where eight cubes meet, are
  joined without a seam on all three axes. With the block at a meeting point removed, the faces around
  it show their edges and the inner corners at the diagonals; put back, they are whole again.
- **Reloading resources.** Eight reloads in a row leave 3,315 sprites each time, 235 of them tiles,
  one tile table, and as many rectangle numbers after the eighth as after the first. The heap in use after
  a collection is 744 MiB after the first and 738 MiB after the eighth.
- **The light's depth kept.** A see-through face can change its tile when a block changes in a cube
  that shares only an edge or a corner with its own. The light's depth, kept while no cube's shape
  changed, then held the old tile's holes. Over a 64 by 64 sheet of glass with a wide border, the same
  nine blocks were set and cleared five times at cube corners, and the kept wide layer compared with one
  drawn afresh: 138 to 178 of 16,777,216 texels differed after each clearing before the correction, and
  none after it. With plain glass none differed before it either.
- **Saving and loading, and the switch.** The same walls are joined after the world is saved and opened
  again. With the switch off they show the plain textures, no sprite is added (3,079 in all) and no tile
  table or quad store exists.
- **Cost.** Measured 2026-12-23 by building each cube both ways in one run, on a computer that was busy
  with other work (load 30 to 45). A cube with about 2,850 connected faces takes 17 to 19 % longer in the
  solid layer and in the cutout layer. One with 53 to 60 connected faces and hardly anything else, 0.15 to
  0.24 ms in all, takes 9 to 12 % longer, 17 to 21 microseconds. A cube without a connected face differs
  by -1.2 to +1.2 %, which is the noise of the run. With no connected texture loaded a build
  does less than that, one test for null a quad; two runs, with the feature and before it, spread far too
  widely to show a difference that small. The translucent layer cannot be compared so: its plain
  way goes through the game's dispatcher, and its joined way, through Quadrature's own walk, takes about
  a third less time.

The older `ctm` section was checked 2026-12-23 with GTCEu: Reloaded in a cubic world.

- **What is read.** Of its 82 textures with the section, 76 are of type `CTM`. 72 are joined: 72 entries and
  3,384 tiles, inside both limits. One is animated and stays plain. Three generic coil textures are named only
  by blockstate variants that never match, so they are never put in the atlas. Of the other six, one is of
  type `normal` and is left plain with one line in the log, and five are never put in the atlas.
- **Pictures.** Walls of coils, fusion casings, glass and lamps, taken without this and with it: with it the
  frame around each block is gone. The lines that stay inside a wall of fusion casings or laminated glass are
  drawn by their sheets.
- **Cost, in the game.** Each cube built both ways, over sheets and small patches of lamps with bloom, coils
  and fusion casings, with `fold` (load 15 to 16). A cube without a joined face differs by +0.5 % (7,830
  cubes). With 1 to 256 joined faces it takes 5.2 % longer, 0.012 ms (713 cubes of 70 faces), and with more,
  5.7 % longer, 0.11 ms (898 cubes of 533 faces).
- **Cost, outside the game.** The quads alone, on warmed-up code, both ways in turn (load 19 to 21). The
  fixed work of a build is left out, so the shares are higher than in the game. GTCEu: Reloaded makes the
  full-bright quads of its lamps anew at every request, so a store that knows a quad by its identity never
  finds one. `RemadeQuads` finds them by their values:

  | Quads | Faces a cube | By identity only (cubes) | With `RemadeQuads` (cubes) |
  | --- | --- | --- | --- |
  | Made anew | 650 | +36.2 % (219) | +16.9 % (253) |
  | Made anew | 64 | +19.0 % (996) | +4.1 % (1,135) |
  | A lamp: kept and made anew | 1,300 | +32.8 % (187) | +17.9 % (237) |
  | A lamp: kept and made anew | 129 | +16.9 % (1,464) | +8.3 % (1,491) |
  | Kept | 650 | +11.7 % (621) | +11.8 % (619) |

  Code that is not yet compiled costs more: over the first 20 cubes of a run, quads made anew take 32 %
  longer, and 49 % by identity only. An earlier measurement in the game, by identity only, gave +44 % over
  19 cubes. Code not yet compiled may explain what that has over the figures above; this is not proven.
- **Not checked.** The layers drawn only by a formed multiblock, and a client with CTM installed: both were
  checked later the same day, below. The scene of the figures in the game was never built by identity only, so
  they show no difference between the two. Quads
  whose values change at every request are still never found, and now cost one more reading, hash and
  allocation each; what that comes to was not measured.

`covered` `fold` was checked the same day in the same kind of world.

- **Pictures.** A lamp wall with a patch of stone, one of a cupronickel coil and one of the same lamp set
  against it, with the lamp off, lit and lit without bloom. The wall draws no line around the stone or the
  coil and draws one around the lamp.
- **Cost.** The figures above include it. Outside the game, a lamp of 1,300 faces a cube takes 17.9 % longer
  with `fold` and 16.8 % without it (237 and 153 cubes).

The layers mods add, those declared through OrthLib and the glows in them were checked the same day with GTCEu:
Reloaded, in a cubic world.

- **In tests.** A cube of a joined texture drawn in a layer a mod adds, in a declared one and in the translucent one
  shows the tile that the solid layer shows, also at a cube's border. With any of the three sent through the game's
  dispatcher, the tests fail.
- **Pictures.** Four formed electric blast furnaces, running, and walls of lit lamps, by day and by night, taken
  without this and with it. Without it the coils' glow has a dark band where two cubes meet and the lamps' glow shows
  a grid; with it both run through as the faces under them do. The coils are joined in both.
- **With CTM 1.0.2.31 installed.** One line in the log says that 74 `ctm` sections are left to the CTM mod. A pack with
  `quadrature:connected` sections for planks, stained glass and iron blocks is read and joined. CTM draws the lamps,
  the coils and their glows joined in Quadrature's terrain. In one of three runs one coil of one furnace was drawn
  with a frame line missing, in the face and in its glow alike; it did not come back, and why is not known.
- **Cost, in the game.** Each cube built both ways, over the sheets and patches of the figures above (load 11 to 15).
  A cube without a joined face differs by +0.2 % (9,527 cubes). With 1 to 256 joined faces it takes 12.0 % longer,
  0.030 ms (615 cubes of 94 faces), and with more, 10.8 % longer, 0.23 ms (802 cubes of 715 faces). There are more
  joined faces than above since the glows count now. A joined face costs about 0.32 microseconds, against 0.39 and 0.32
  above. Before the answers for a face served its glow and before tiles for Forge's pipeline were kept unpacked,
  the same scene gave +0.8 %, +14.7 % and +14.3 %.
- **Not checked.** In the game, a layer a mod adds to the game's own: GTCEu: Reloaded declares its glow through
  OrthLib, so that is the one the pictures show; multiblocks other than the blast furnace; and what the walk costs
  against the game's dispatcher in these layers: both ways of the figures go through the walk.

They were checked again on 2026-12-24, after a block that cannot be drawn came to be lost alone and each build to hand
the models a world object of its own (commit e9d9d25).

- **In tests.** A model that throws an exception or an error in the solid, the translucent, an added or a declared layer
  loses its own block's quads there and no other block's, and moves none; running out of memory still fails the cube. A
  block that cannot give its actual state is drawn in the state it has. The tiles agree at two opposite corners of a cube,
  with a neighbor beyond one side alone, with ambient occlusion and at full light. Two builds of one mesher hand the
  models different world objects; with one object for both, that test fails.
- **With CTM 1.0.2.31 installed.** The lamps, the coils, their glows and the pack's three textures are drawn joined as
  before, with no frame line missing, and the log holds no kind of error that the runs before lacked.
- **Cost, in the game.** The same scene, one run (load 3 to 5): without a joined face +0.3 % (8,607 cubes), with 1 to 256
  9.8 % longer, 0.022 ms (618 cubes of 94 faces), with more 9.2 % longer, 0.17 ms (859 cubes of 708 faces), 0.23
  microseconds a joined face. Nothing in the change makes joining cheaper; the computer was less busy than for the
  figures above, and the plain builds were faster too.
- **Not checked.** What CTM answers from an earlier build when it is handed the same world object: that was read in its
  JAR and not seen in the game.

Animated textures came to be joined on 2026-12-24 (commit e72aa6a). The game run was one client with GTCEu: Reloaded,
a fresh world and no CTM. A resource pack of the test's own gave the white lamp's plain textures, sheets and glow four
tinted frames each; GTCEu: Reloaded's one animated `ctm` file is a controller front that its own renderer draws.

- **In tests.** Every frame of every tile, held sheets, unequal counts, a custom order with its own times, skipped
  frame numbers, `interpolate`, the limits counting frames, sheets of the older section and a custom sprite class. With
  animated textures refused as before, ten of these tests fail.
- **In the game.** A wall of 4 by 4 lamps is drawn joined and a lone lamp beside it unjoined, both in the same frame in
  every picture, by day and at night, before and after resources were reloaded. The reload was made by choosing a
  language; F3+T itself was not pressed. Changed packs were read again at each reload, with nothing left of the last.
- **Cost, in the game.** Time a tick in the atlas's animated textures, the game's own included, over windows of 200
  ticks on a quiet machine, with textures of 16 x 16 pixels, four frames and a new frame every tick:

  | Added textures | None | 1 | 10 | 50 |
  |---|---|---|---|---|
  | Plain | 1.28 ms | 1.29 ms | 1.38 ms | 1.86 ms |
  | Joined | 1.28 ms | 1.85 ms | 6.93 ms | 29.72 ms |

  A joined texture costs about 0.57 ms at each change of frame, some 48 times a plain one. Its frames take 250 KiB
  of memory (2.5 MiB for 10, 12.2 MiB for 50); with 50 the atlas grew from 2048 x 1024 to 2048 x 2048. The limits
  still allow about 256 such textures, which at this rate would be near 150 ms a tick: that was not measured.
- **Not checked.** Other graphics cards and drivers, larger textures, `interpolate` and a sheet of the older section
  in the game, and a mod's own sprite class in the game.

The tiles of an animated texture came to lie in one sprite, with a limit on what animated ones upload in a tick, on
2026-12-24 (commits 94d4704 to c6ceb8f). The game runs were clients with GTCEu: Reloaded and no CTM, each in a fresh
world, on the reference machine. "Before" is commit e72aa6a. The limit was first 16 MiB, at which the fullest packs
took 4.7 to 5.25 ms, and was lowered to 14 MiB for that.

- **In tests.** Every tile of every frame and mipmap level against the tile made alone, no color of one tile in its
  neighbor at any level, sheets of any size, the limit, what stays plain beyond it and still moves, its one log line,
  and the counts in CONNECTED_TEXTURES.md. Thirteen rules were broken on purpose, one at a time, among them the layout,
  mipmaps made over the whole sheet and each part of the limit: the tests failed each time.
- **Pictures, before and after.** Walls of 4 by 4 and lone blocks of six textures: a lamp with its glow and an older
  compact sheet, `interpolate`, two custom orders of frames, a texture in the solid layer and glass. Wherever both sets
  caught the same frame, no pixel of a block differs, from 16 blocks away and from 40. With `interpolate`, up to 4 of
  19,008 pixels differ by 1 of 255 in six of eight pictures near by; the other two, and those from 40 blocks away, caught
  no matching moment. Of two floors 60 blocks long seen at a low angle, one is the same and one differs in 4 pixels by
  1 of 255.
- **In the game.** A wall and the lone block beside it are in the same frame in every picture, by day and at night. The
  compact sheet moves, `interpolate` blends, and the custom order that shows every frame does so as written. An order
  that leaves a frame out shows what the game shows for a plain texture. Resources were reloaded by choosing a language,
  which loads them twice here. With 98 joined textures 74 are joined, and the wool among the 24 others is drawn plain and
  changes its frame together with the joined concrete. Each load writes one line for them.
- **Cost, in the game.** Measured as above, the means of windows of 200 ticks at a load under 4, a new frame every tick,
  16 x 16 pixels and four frames where nothing else is said:

  | Added textures | None | 1 | 10 | 50 |
  |---|---|---|---|---|
  | Plain, before | 1.27 ms | 1.28 ms | 1.38 ms | 1.87 ms |
  | Plain, after | 1.25 ms | 1.28 ms | 1.55 ms | 1.94 ms |
  | Joined, before | 1.27 ms | 1.84 ms | 7.00 ms | 29.52 ms |
  | Joined, after | 1.25 ms | 1.30 ms | 1.63 ms | 3.26 ms |

  A joined texture costs about 0.04 ms at each change of frame where it cost 0.57 ms. Nothing in the change touches plain
  textures: their differences are those between runs. Ten joined textures of other kinds, after: 2.15 ms at 32 x 32,
  3.80 ms at 64 x 64 (before: 10.0 ms), 2.03 ms with `interpolate` (before: 7.4 ms), 3.48 ms with it at 32 x 32 and
  9.34 ms at 64 x 64. Six of 128 x 128 take 6.86 ms. This was measured without the limit. It comes to about 0.03 ms a
  texture and 0.22 to 0.23 ms a MiB of tiles with mipmaps, 3.5 times that with `interpolate`.
- **What the limit allows, in the game.** More textures were given than the limit holds, so the times include the
  others, which are plain and move:

  | Texture | Given | Joined | A tick |
  |---|---|---|---|
  | None | 0 | 0 | 1.28 to 1.31 ms |
  | 16 x 16 | 98 | 74 | 4.73 to 4.74 ms, the first window 5.16 ms |
  | 32 x 32 | 50 | 36 | 4.51 to 4.66 ms |
  | 128 x 128, two frames | 6 | 3 | 4.19 to 4.24 ms |
  | 16 x 16, `interpolate` | 50 | 40 | 4.34 to 4.40 ms |
  | 64 x 64, `interpolate` | 10 | 3 | 3.80 ms |

  Single ticks took up to 7.8 ms, against 3.2 ms with none.
- **Atlas and memory.** The atlas has the same size before and after with none, 1 and 10 joined textures (2048 x 1024),
  with 50 (2048 x 2048) and with 10 of 64 x 64 (2048 x 2048). The frames of a texture take 261 KiB of memory where they
  took 250 KiB.
- **Not checked.** Other graphics cards and drivers, a mod's own sprite class in the game, and F3+T itself.

One-axis and lone joins and picked fills came on 2026-12-24 (commit 52ed53f). The game runs were clients with GTCEu:
Reloaded and no CTM, each in a fresh world, on the reference machine, with resource packs of the test's own. "Before" is
commit 8455e4e.

- **In tests.** The reads and tiles of a one-axis join for all eight ways a picture lies, a turned model, the hash of a
  random pick against fixed values, the share of each weight, a repeat's columns and rows across negative positions, a
  glow that takes its face's pick at 10,000 positions, every refusal with its fallback, and the tile budget.
- **In the game.** A lettered 3 x 2 sheet reads the right way on all six sides and on a log lying on its side. A random
  set picks per block and per face, a glow over it matches its face, horizontal and vertical joins show with a frame and
  with a border, a random set lies under a joined frame, and an animated random set moves. The builds crossed cube borders
  and negative positions.
- **Budgets, in the game.** Sets of 16 pictures joined `all` take 752 tiles each. At 32 x 32 the 64 MiB limit left 5 such
  textures plain and the atlas was 4096 x 4096. At 16 x 16 the limit of 16,384 tiles left 7 plain, with 16,168 tiles
  in a 4096 x 2048 atlas. Animated ones met the limit of 14 MiB in a tick and moved without joining. Each load wrote one
  line for them.
- **Cost of meshing.** CPU time of the plain and the joined mesh of the same cubes
  (`quadrature.terrain.connected=measure`), as the joined time over the plain one. The machine was shared and absolute
  times differed by up to 40% between runs, so only the two ways of one run are compared. The big cubes have about 4,200
  joined faces each.

  | Run | Cubes without joined faces | Big cubes |
  |---|---|---|
  | Before, 6 runs, `join` `all` only | -0.9 to +3.7% | +14.8 to +17.2% |
  | After, 5 runs, the same pack | -1.0 to +2.0% | +16.3 to +18.0% |
  | After, 2 runs, a pack of the new styles | not told apart | +9.5 and +9.7% |

  Cubes without joined faces show no difference. On the big cubes the mean rose from 16.0 to 17.1% with the same pack,
  with the ranges overlapping: a cost of about 1% of the plain mesh time on such cubes is not ruled out. The pack of new
  styles is another mix of blocks and is not comparable with the other two rows.
- **Cost of loading.** The same pack of 82 textures gave 3,854 tiles in a 2048 x 2048 atlas before and after, read in 134
  to 163 ms before (218 ms in one run on a loaded machine) and 141 to 172 ms after. The pack of new styles, 84 textures
  and 3,619 tiles, was read in 133 to 142 ms.
- **Not checked.** Other graphics cards and drivers, F3+T itself, the cost of meshing while an animated set moves, times
  on a quiet machine, and a pixel comparison in the game of `all` entries before and after.

Connection rules and shown appearance came on 2026-12-24, with OrthLib's render interface 1.2. The game runs were
clients with GTCEu: Reloaded and no CTM on the reference machine, with OrthLib at commit 8bd543f and, for the pictures,
a test-only mod and pack that declare rules and a facade block and are not shipped. "Before" is commit aa2a8f1.

- **In tests.** A rule declared after the tiles were made, and closed again; an undeclared rule, which leaves the face
  to the next entry; an asymmetric rule, whose first block is always the drawn one; a facade showing stone between stone
  blocks, joined from both sides, its block word read as 0; what each block is told that asks; `covered` by the real
  blocks and a fold by what the cover shows; a facade changed where eight cubes meet; the rules' generation; a rule
  name that no key allows, which is not taken; a rule entry read where the name is taken; what a rule and a block that
  shows another state are asked with; an extended state shown; loaded cubes marked again when the rules change, the
  reads of a build by other rules not kept, and the rules counted in a cube's shape; and, with the types of version 1.2
  hidden, the check for them and the bridge's classes without them. `start` itself, which registers with OrthLib, is run
  by no test.
- **In the game.** Rules declared in a mod's `init`, after the first stitch, joined with no resource reload. A rule's
  blocks joined across cube borders, stopped joining when the rule was closed and joined again when it was declared
  again. A one-way rule drew no border on the side of the block that joins and a border on the other. A rule that throws
  left its blocks framed and OrthLib reported it once. A facade among panels where eight cubes meet joined from both
  sides while it showed them, was framed while it showed itself, and was right after more than 20 changes.
- **Cost of meshing.** The plain and the joined mesh of the same cubes of one build, as above, in two runs before and two
  after, alternating, each in a fresh world: walls of two GTCEu: Reloaded casings with about 1,300 joined faces a cube,
  and plain ground. No block implemented `BlockAppearance` and no rule was declared.

  | Run | Cubes without joined faces | Cubes with over 256 joined faces |
  |---|---|---|
  | Before, 2 runs | -0.1 to +0.5% | +3.8 to +4.4% |
  | After, 2 runs | -0.1 to +0.5% | +4.1 to +4.7% |

  Cubes without joined faces show no difference. On the walls the mean rose from 4.0 to 4.4%, with the ranges
  overlapping: a cost of about 0.4% of the plain mesh time on such cubes is not ruled out. The machine was shared.
- **Not checked.** A block that implements `BlockAppearance` or a declared rule in the cost runs, an OrthLib older than
  1.2 in the game, other graphics cards and drivers, F3+T, and times on a quiet machine.

### Faces past a cube's border

Checked 2026-12-24 with a resource pack whose gold block has one element reaching a block west of it.

- **Pictures.** With the block's own cube just off the screen's right edge, at two distances and straight down, the
  element was missing before and is drawn now. With the cube on screen, and with the element seen down a tunnel,
  it was drawn before and after.
- **Cost.** Ordinary ground with no such block, three views, before and after in turn on a fresh world of one seed.
  A build's own CPU was 1.15 and 1.01 ms before and 1.11 and 1.06 after; a third run before, beside other load,
  read 1.59 and is left out. Median frame times overlap from run to run, on the processor and on the card, whose
  clocks were not held. No difference is shown.
- **Not checked.** Such faces in other mods' layers or declared ones, in the light's depth or past a block, in the
  game, and other graphics cards and drivers. Nothing reads the light's depth yet. The machine was shared.

### Diagnostics

Own terrain carries switches for finding where a frame differs and what a choice costs.
Each is a system property, read once, and costs nothing when unset.

| Property | Effect |
|---|---|
| `quadrature.terrain.gameChunks=keep` | The game's chunk system keeps running beside own terrain in cubic worlds, as before the takeover; needs Cubature's reference build (The game's chunk system taken over). The selection diagnostics (`terrain.compare`, `terrain.gameSelection`) read the game's search and need it |
| `quadrature.terrain.compare=true` | On one settled frame in 240, logs the cubes Quadrature draws beside the chunks the game selected; for each cube only Quadrature draws, which of the game's conditions left it out; for each cube only the game draws, whether a mesh is held, whether the cube is loaded and whether the view sees it |
| `quadrature.terrain.layerCache=off` | The mesher asks each block for its layers every time instead of once a state; `=alternate` keeps them for every other build and times both kinds apart (Layers kept per state) |
| `quadrature.terrain.connected=off` | Connected textures stay plain and the atlas gets no tiles; `=measure` meshes each cube three more times plain and three more joined, in turns on its build thread, and adds both CPU times to the terrain summary by how many joined faces the cube has. Both ways draw every layer through the walk, so the difference is the joining alone |
| `quadrature.terrain.layerCache.check=true` | Every kept answer is asked again and differences counted, and every layer a block removes by position is drawn and its geometry counted; `LAYER CHECK FAILED` in the terrain line on either |
| `quadrature.terrain.arrivals=true` | Once a second, logs the cubes around the player the client does not hold yet, at its level, above and below, near and far (Cubes arriving around the player) |
| `quadrature.taa.entityMotion=true` | Entities that moved or turned since the frame before get motion of their own in the temporal pass (Entities' own motion) |
| `quadrature.taa.entityMotion.measure=true` | With entity motion: where it moves a pixel, the temporal pass weighs the history read against what the camera's motion alone would have read, logged every 600 composites |
| `quadrature.textures.still=true` | Animated textures stay at the first frame stitched, so water and lava look the same in every capture; for comparing runs, set in all of them (Measured repeatability) |
| `quadrature.textures.measure=true` | Logs the mean, median and longest time the block atlas's animated textures take on the render thread in a tick, over each 200 ticks; nothing with `quadrature.textures.still` |
| `quadrature.terrain.visibility=all` | Quadrature draws every meshed cube in the view's volume and reach, with no search |
| `quadrature.terrain.gameSelection=true` | Quadrature draws only the cubes the game selected |
| `quadrature.terrain.gameSelection=inverse` | Quadrature draws only the cubes the game did not select |
| `quadrature.terrain.probeRect=x0,y0,x1,y1` | On one settled frame in 240, logs the nearest cubes holding faces in that rectangle of a captured frame, with each face's position, facing and light, and whether the held mesh is identical to one made afresh from the cube source; then the translucent layer's cubes there, each face with its vertex color and texture coordinate, read from the quads as built (never from the buffer drawn). Add `,width,height` when the capture's size is not the viewport's |
| `quadrature.terrain.probePoints=x,y;x,y` | With `probeRect`: logs the color and depth the frame holds at those pixels after each opaque layer, after distant terrain and after the translucent layer; and, for each point, the coverage map's columns the pixel's ray crosses, with each column's state, the lowest cube of its surface band, the ray's heights in it and whether near terrain holds the place there, and the eye's own column, and whether the eye is under the ground |
| `quadrature.distant.popLog=true` | With `quadrature.distant.travelCapture`: follows which level draws each place within 48 level 0 tiles of the viewer since the last jump (`Cover.drawnLevel`), and logs beside each capture how many places were drawn coarser than they had already been since the jump, from which finest level, and how many of those finer again (`Pops`) |
| `quadrature.terrain.probeAfterJump=4000,5000` | With `probeRect`: runs the probe on the first frame past each delay in milliseconds after the viewer jumps more than 8 blocks, settled or not, in place of one settled frame in 240. It reads held buffers back, which moves them to host memory: not for timing |
| `quadrature.terrain.translucent.sampling=plain` | The translucent layer keeps the game's texture coordinates, on their sprites' edges, and reads the block texture as the opaque layers do, in place of pulling coordinates off the edge and reading the two coarsest levels at texel centers (PROVENANCE, translucent terrain kept to its own sprite) |
| `quadrature.terrain.translucent.debug=cubes\|texture\|alpha\|light\|lod\|cell\|within` | Each cube's translucent draw writes opaque fragments showing one factor: `cubes`, one color a cube, picked by its x, z and y each modulo 2 (bits 0 to 2 of an index into red, green, blue, yellow, magenta, cyan, orange, white), so a capture says which cube's draw wrote a pixel and a pixel none wrote keeps what lay under the layer; `texture`, the block texture's color; `alpha`, its alpha as gray; `light`, vertex color times light map; `lod`, the level of detail the texture is read at, a quarter of white a level; `cell`, the 16-texel atlas cell the texture coordinate lies in (x in red, y in green, as byte values) and the texture's levels times 16 in blue; `within`, where in that cell |
| `quadrature.terrain.draw=direct` | Each layer of each cube is drawn with a call of its own, its matrix in a uniform, from the same pages |
| `quadrature.terrain.pages=mapped` | Pages stay mapped for writing and meshes are copied into them |
| `quadrature.terrain.blocks=classes` | A freed block serves only a mesh of its own size and is neither split nor joined |
| `quadrature.terrain.write=copy` | A frame's meshes are staged in one buffer and copied into their pages on the GPU |
| `quadrature.terrain.touch=true` | A page is written once, whole, when it is made |
| `quadrature.terrain.storage=buffers` | No arena: each layer of each cube has a buffer of its own, drawn with a call of its own |
| `quadrature.coverage=true` | Works out the coverage map and adds its counts and cost to the terrain summary; on by default with `quadrature.distant=own`, where `=false` turns it off and leaves distant terrain the box rule |
| `quadrature.coverage.check=true` | With coverage: each time the map is brought up to date, fills a second map anew, with each column's heights read place by place, and logs any column whose state, floor or settled cubes differ; its time is counted in the pass |
| `quadrature.faces.count=true` | Counts over every cube meshed the quads that are whole faces of a cell |
| `quadrature.faces.check=true` | With `quadrature.faces=false`: meshes every cube by the walk and by the game's dispatcher and logs any layer that differs |
| `quadrature.faces=false` | Draws the walk's vertices alone, with no face records; records, the default, need indirect draws |
| `quadrature.terrain=game` | Leaves terrain to the game: own terrain, the default, draws nothing, and the game's chunk rebuild and draw run as without Quadrature |
| `quadrature.reversedDepth=false` | Conventional depth for the whole frame, where reversed depth is the default (D17) |
| `quadrature.check.picking=true` | Ten seconds into a world, draws GregTech's world scene renderer and ModularUI's schema renderer in a screen for one frame at 61 pointers each and logs, for each pointer, the block named and how far the unprojected depth lies from the surface (Mods that read depth back) |
| `quadrature.exitOnOutOfMemory=true` | After the `CLIENT OUT OF MEMORY` notice, the client quits, so a launcher waiting on it fails at once instead of waiting on a world the game has dropped. Every lab run sets it |
| `quadrature.testOutOfMemory=<seconds>` | That many seconds after the first world is entered, the game loop asks for an array no heap holds, to show the notice and the quit in a real run |
| `quadrature.gbuffer=true` | With faces and reversed depth: each opaque layer is drawn again into the targets for shading |
| `quadrature.gbuffer.image=true` | Writes the targets as images into the client's `quadrature-gbuffer/` where the player stands still |
| `quadrature.materials.audit=true` | Logs each block where the list of kinds and the rule differ, each the rule gives a kind that the list does not name, and the states of blocks that hold a material in each state |
| `quadrature.glDebug=true` | Logs the driver's messages of every severity, each distinct one when first seen and again when its count reaches ten, a hundred and so on, marked with whether it arrived during a terrain layer's draw |
| `quadrature.rays.bench=true` | With the scene's buffers: at a settled view, traces probe and shadow rays at three lengths in each tier's batch, from the scene's buffers and from a copy on the GPU, and logs GPU times, how the rays ended and the driver's moves of each buffer per set. `quadrature.rays.bench.settle`, `.every` and `.warm` set its seconds (3, 20, 2) |
| `quadrature.rays.check=true` | With the benchmark: traces a sample of each batch's rays again on the CPU over the buffers read back through staging copies, and logs `RAYS CHECK FAILED` where any word differs |
| `quadrature.terrain.neighbors=all` | Every change of a touching cube rebuilds a cube, as before the side-aware rebuilds: the source's own NEIGHBOR changes are followed and what a build read is not consulted |
| `quadrature.terrain.causes=true` | Counts each cube's hand-in to be built by the first of its causes (arrival, resend, blocks, light, biomes, a touching cube alone) and whether each rebuild drew the same as the mesh it replaced, by a hash of its vertices made on the build's thread; appended to the terrain's summary |
| `quadrature.rays.fetch=texture` | The trace reads the lookup and bricks through their buffer textures instead of storage blocks |
| `quadrature.test.rejoin=<seconds>` | When the server closes the connection, as a kick does, the client joins the same server again that many seconds after its disconnection screen opens, at most `quadrature.test.rejoinTimes` times (1), with the server's entry where the game held one: a tour leaves and rejoins a world in one client by kicking the player at a view (DISTANT 28) |
| `quadrature.test.screenShots=<ms>,...` | After each jump of more than 8 blocks, at each delay, saves the whole screen as the player sees it, the hand and the interface included, as `screen-<jump>-<delay>ms.png` among the game's screenshots; a tour's own captures come before the hand |
| `quadrature.test.flight=<ticks>` | A chat line `quadrature flight <wait> <seconds> <speed>`, sent to the player by a view's `tellraw`, flies the player straight ahead at a fixed height after the wait, one step a client tick, and saves the whole screen every that many ticks as `screen-flight-<flight>-<tick>.png` |
| `quadrature.distant.technique=mesh` | Distant terrain's opaque and leaf layers are drawn by task and mesh stages, where mesh shaders are present: clusters of 32 faces outside the view, or turned away from the eye, are skipped (`quadrature.distant.mesh.facing=off` keeps those turned away), the rest expanded 16 faces a mesh work group (`quadrature.distant.mesh.faces=8`, 8); `=alternate` draws a frame either way by a mix of its number and times the two apart; with either, a chat line `quadrature technique <vertex\|mesh\|alternate> [facing\|all]`, sent by a view's `tellraw`, changes it from then on (DISTANT 31) |

An out-of-memory error from the game loop is one the game catches itself: it frees what it can,
drops the world, shows its memory screen and logs nothing, so a run then waits on views that never
come. Quadrature logs it always, switch or none: `CLIENT OUT OF MEMORY in the game loop`, with the
error's stack trace, which names the allocation that failed, and the heap and direct buffers in use
once the game has freed what it could. An out-of-memory error on one of Cubature's build threads,
which fails that build, is logged the same way, as `in a build thread`.

In a real run, one forest tour with `quadrature.testOutOfMemory=45` and
`quadrature.exitOnOutOfMemory=true`, two views were captured with the hooks applied. The notice
then came once, 45 s after the world was entered, naming the forced allocation, with 574 of
8,192 MiB of heap and 70.7 MiB in 400 direct buffers in use. The client stopped within 3 s, and the
launcher failed at once, 2 min 21 s into the run. In that last second the game's warnings about
packets for the dropped world and four NullPointerExceptions appear: its own handling, ended by
the quit.

A settled frame is one with no cube waiting to be meshed.
## Limits

- The harness cannot wait for a settled state; it relies on discarding the first run.
- The first-run lighting difference, the light that differs between instances, the river
  in view 07 and the settled horizon difference are unexplained.
- One tour, one machine (RTX 3060), one resolution.
- Captured frames and references are kept out of the repository.

### When another card is measured

PLAN's capability work items 1 and 8 wait for a Turing card and an RTX 3050 8 GB. Each card's first runs
check predictions written before it arrives, in this order, on a fresh instance of the forest tour:

1. **The capability dump** (`-Dquadrature.capabilities=true`): the client's `quadrature-capabilities.txt`,
   set beside the RTX 3060's line by line. Expected to differ on a Turing card: the mesh shader limits
   (smaller task and mesh payloads), sparse page sizes, and memory; expected the same: every extension
   the capability set names (D20). A missing capability is a gate refusal, recorded as such, not worked
   around.
2. **The tier benchmark** (`-Dquadrature.tierBench`): its stored result against the prediction the
   calibration makes from the card's published speed relative to the RTX 3060 (ARCHITECTURE, 12.1.1, the
   four clusters). A score more than the band away from the prediction means a probe stands for its groups
   less well on this card than on the reference, which is looked for probe by probe before the tiers are
   trusted.
3. **The lowest tier's budgets** (D22): LOW's groups at 1920 by 1080 and 2560 by 1440 under the card's own
   8 GB, measured, against the budgets scaled from the RTX 3060 under an enforced 8 GB
   (`quadrature.tier.memoryLimitMiB`). The memory tier is read from the eviction count and the 1% low over
   the tour, as at run time.

**Rented cards, the gate and the extensions (2026-11-20).** Consumer cards rented by the hour (Vast,
Linux containers with the driver's graphics libraries) give the client's OpenGL on the GPU through VirtualGL's
EGL back end on a virtual display: each reported "OpenGL 4.6.0 NVIDIA", compatibility profile, renderer the
GeForce itself (without VirtualGL, the display renders in software). Each card's full extension list and
standard limits were set beside the RTX 3060's own dump from Windows (driver 610.88):

| Card | Driver | Gate | Extensions Quadrature names, missing | Limits apart |
|---|---|---|---|---|
| RTX 3060 12 GB | 610.57 (Linux) | Accepted | None | None |
| RTX 2070 8 GB (Turing) | 595.99 (Linux) | Accepted | `GL_EXT_shader_realtime_clock`, `GL_NV_primitive_shading_rate` | `GL_MAX_TEXTURE_BUFFER_SIZE` 134,217,728 (half) |
| RTX 2060 12 GB (Turing) | 580.178 (Linux) | Accepted | The same two | The same |

- **The Linux RTX 3060 matches the Windows one** in every extension and limit Quadrature names; the extensions apart
  are each system's own (Win32 interop, multi-GPU and legacy vertex-array ones on Windows; EGL image ones on Linux),
  and Linux has the file-descriptor interop (`GL_EXT_memory_object_fd`, `GL_EXT_semaphore_fd`) in place of Win32's.
  A rented Linux card stands for its Windows self in what the gate and the capability set read.
- **Turing passes the gate and lacks exactly the two optional extensions** D22 gives fallbacks for, so a Turing run
  exercises those fallbacks, which the RTX 3060 never does.
- **What a rented Linux card cannot test yet:** the handoff to Vulkan imports memory and semaphores by Win32 handles,
  and the DLSS shim is a Windows library. Vulkan 1.4 is present on all three.

The RTX 3060's side of step 3, measured 2026-11-20 on a fresh instance of the 32 km world (the forest tour,
own terrain, LOW's groups given outright: scale 0.67 with the temporal pass, distant reach 256, the light's one
layer; near terrain at radius 12), with `quadrature.tier.memoryLimitMiB=8192` and the first-launch path:

| Output | Available under 8 GB | MAX needs | Memory tier | GPU memory in use, median and peak | Speed tier |
|---|---|---|---|---|---|
| 1920 by 1080 | 4,667 MiB | 1,315 MiB | MAX | 3,745 and 4,032 MiB | MEDIUM |
| 2560 by 1440 | 4,644 MiB | 1,348 MiB | MAX | 3,717 and 4,041 MiB | LOW |

No eviction was logged. An 8 GB card is expected to take the same memory tier and to be held by speed alone.

A card is recorded under its own heading here, with its driver branch, and the four clusters' bounds are
revised from it.

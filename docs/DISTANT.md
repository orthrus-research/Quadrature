# Distant terrain

Status: built, and run in a game. The part with no graphics in it is in `core`
(`cc.orthrus.quadrature.core.lod`): the run tile, the run mesher, the face record, the ring
selection, the schedule with a version for each tile, the draw list, the tile file and the overlay's patches. The
rest is in `cc.orthrus.quadrature.distant` (section 8): sampling, materials, an arena, the draw, the store on disk
(section 24) and the overlay of edits the server sends (section 25). In a game (sections 9 to 13, 15 to 17, 21 and
24 to 29): tiles are sampled on Cubature's client
preview pool, stored and drawn in the right places; land shows beyond near terrain to the
horizon under one fog; distant land begins where near land ends with no band of sky; near and
distant water meet at one level and in one color; on land and over the sea the near box does
not stand open; an entity 150 blocks out is drawn in front of distant land; near terrain's
coverage map stands in for the box with no hole; levels fade into each other with no line;
distant crowns have near crowns' color; with the shading stage shown, distant ground is lit by
it as near ground is (16.9). Leaving and rejoining a world, a change of dimension, teleports, a
short view distance, a flight, the hand and caves have run in a game (section 28). **Untested still:**
whether images near the join show, a tile's fade in motion (frames a tick apart), and the rest of section 14.
Phase 4's services and work orders are in [PLAN.md](PLAN.md).
Section 7 of
[ARCHITECTURE.md](ARCHITECTURE.md) states the structure this fills in.

## 1. What a tile is

Distant terrain is columns of vertical runs at every level. A tile is 64 by 64 columns; at
level k a column is a cell `1 << k` blocks wide, and height stays at one block, so a cliff
or a shoreline keeps its exact level however coarse the cell. A run is a top, a material
index and a kind (air, opaque, leaves, water, detail); a column's runs are contiguous from
the tile's floor to its ceiling. Runs are what Riven's terrain preview emits, so a tile is
filled from the sampler with no conversion, and any volume can be written this way,
overhangs included.

`RunTile` holds a tile with a ring of one more column all round, 66 by 66. The apron makes
no face; it tells the mesher what stands beside the tile. Each column also carries a tint
value for its biome, which the tile does not interpret.

**Buried strata.** `collapseBuried` joins the runs of a column that end at or below the
lowest space in it and in the four columns beside it. No face can stand on them, so the mesh
is unchanged, record for record. Measured on Riven's sampler, a column goes from 13 to 27
runs to 2.7 to 4.6 (section 5), which is what makes keeping tiles for re-meshing affordable.

## 2. Faces

`RunMesher` turns a tile into faces. Space is a stretch of a column with no opaque run.

| Rule | |
|---|---|
| Opaque tops and bottoms | Where the run above or below is space |
| Opaque sides | Against each of the four columns beside: one face for each stretch of that column's space that an unbroken stretch of opaque runs overlaps, whatever materials it crosses. The face carries the material at its top |
| Leaves | The same, run by run; no face against opaque runs or other leaves |
| Water | In their own layer: tops where the run above is neither water nor opaque, and against each of the four columns beside, a side face for each stretch of that column's space that is neither water nor opaque. The bed is meshed as opaque |
| Detail | Plants and snow layers are space and make no face |
| Merged tops | Top faces of one layer, material, height, sky light and occlusion join into rectangles, along the axes on which their corners' occlusion agrees |
| Closed tile | On the four outer sides, what the neighbor hides of each stretch of opaque runs becomes skirt faces, one a hidden piece, so the sides are covered from floor to surface |
| Exposure | Off unless asked for: space counts only if reachable from the tile's top or sides. For tiles built from stored cubes, where sealed caves exist; generated terrain's sampler already fills what the sky cannot reach |
| Sky light | 15, less one for each block of leaves and three for each of water above, none under an opaque run; a side face takes it at its top |
| Occlusion | Two bits a corner of a top or side face: the opaque cells that close the corner in, the two beside it and the one diagonal, 3 when both sides are closed |

A side face is one quad however tall, which is why one-block height costs nothing. A closed
tile needs no stitching: two tiles of any two levels, or a tile beside one that has not
arrived, cannot show a gap, because each is covered on its own sides.

**Layers and groups.** A mesh has four layers (opaque, cutout for leaves, water, skirt) and
each layer six groups by direction. A view that cannot see a direction skips the group; the
skirt is its own layer so that a renderer can leave it out where both neighbors of a level
are present.

**The record.** A face is 64 bits (`FaceRecord`), to be expanded to a quad in the vertex
stage:

| Field | Bits | |
|---|---|---|
| x, z | 6 + 6 | The column within the tile |
| y | 12 | Blocks above the tile's floor; a tile is at most 4,096 blocks tall |
| extent | 12 | A side face: height less one. A top or bottom face: width less one and depth less one, 6 + 6 |
| direction | 3 | |
| material | 13 | |
| sky light | 4 | |
| occlusion | 8 | Two bits a corner |

`TileMesh` holds a tile's records by group and writes them, group after group, into a
buffer the caller owns, in the machine's byte order, with each group's offset and count, the
lowest and highest level any face reaches, and the 64 by 64 tints. Meshing allocates nothing
for a face; the mesher and the mesh are reused from tile to tile and grow when they must.

## 3. Rings

`Rings` selects the tiles a camera wants. Ring k is the square of level-k tiles within
`reach << k` blocks of the camera, less the square of the ring below. Every square is moved
to even tile positions, so the hole in a ring is a whole number of its tiles and a tile has
all four of its children in the ring below or none. Each level then holds the same number of
tiles: with a reach of 384 blocks, 144 at level 0 and 108 at each level above, 900 for eight
levels. Reaches of 256 and 512 give 64 and 256 a square.

Tiles outside the world's bounds are left out. The selection lists the coarsest level first
and, within a level, the nearest tile first. `coarsestNeeded` is the lowest level whose
square holds the whole world; no tile above it is selected. An 8 km world seen from
(0, -2560) is 478 tiles in levels 4 to 0; a 32 km world seen from (10240, -8192) is 664 in
levels 6 to 0.

`TileKey` packs a tile's level and position into a long and gives its parent, its four
children and whether one tile lies under another.

## 4. What is not built

- The light's view of distant tiles: far shadows read a height field per tile (section 26), built in Phase 5. A
  stage of its own in the frame graph.
- Images beyond level 0, and below a side face's top block except on cut-out leaves; rotated and mirrored images.
  Leaves are cut out only on level 0 within the images' reach, and solid elsewhere (section 30).
- Detail runs tinting the top under them.
- Cubature's kinds. A carrier state stands for many kinds, told apart by the block word at its position; distant
  terrain will draw each kind by its block word, designed with how pipes look in the distance (D32).
- Where the world ends: the terrain preview does not say, so a bound is a setting.
- A coarse level kept for the whole world. Rings alone are selected; ground whose tile has
  not arrived is empty.

## 5. Measurements

Riven's sampler at seed 8675309, layout scale 1, the two windows of the size survey (a
forest around (3584, 7168) and mountains around (0, -2560)), every tile sampled once and
given to both the survey's mesher and this one. Faces include the skirt. "Survey rules" is
the survey's count under the same rules except occlusion, which it did not compute: its
merged tops, its sides with material ignored, its skirt. Mesh time is one thread's best of
five warm passes with the write into a native buffer, while seven other threads sampled.

| Window | Level | Tiles | Faces a column | Survey rules | Difference | KiB a tile | Runs a column, as sampled to collapsed | Mesh ms, p50 / p95 |
|---|---|---|---|---|---|---|---|---|
| forest | 5 | 16 | 2.54 | 2.37 | +7% | 81 | 18.4 to 4.6 | 2.8 / 4.6 |
| forest | 4 | 16 | 3.06 | 2.87 | +7% | 98 | 19.4 to 4.6 | 2.5 / 5.7 |
| forest | 3 | 16 | 3.98 | 3.69 | +8% | 127 | 27.0 to 4.5 | 4.1 / 5.9 |
| forest | 2 | 64 | 3.09 | 2.76 | +12% | 99 | 27.0 to 4.1 | 3.2 / 5.4 |
| forest | 1 | 256 | 4.28 | 4.02 | +6% | 137 | 27.3 to 4.0 | 3.5 / 11.1 |
| forest | 0 | 1,024 | 3.50 | 3.28 | +7% | 112 | 27.3 to 3.8 | 3.5 / 15.0 |
| mountain | 5 | 16 | 2.61 | 2.43 | +8% | 83 | 13.4 to 4.5 | 2.9 / 3.7 |
| mountain | 4 | 16 | 2.70 | 2.53 | +7% | 86 | 16.9 to 4.1 | 3.5 / 5.2 |
| mountain | 3 | 16 | 2.52 | 2.35 | +7% | 81 | 16.1 to 3.7 | 2.4 / 3.6 |
| mountain | 2 | 64 | 2.21 | 1.98 | +12% | 71 | 16.1 to 3.3 | 1.8 / 3.5 |
| mountain | 1 | 256 | 1.94 | 1.66 | +17% | 62 | 16.1 to 3.0 | 1.6 / 3.2 |
| mountain | 0 | 1,024 | 1.44 | 1.14 | +26% | 46 | 16.1 to 2.7 | 1.5 / 2.7 |

- In every row the bottoms, the opaque sides, the leaf sides, the skirt and the runs left
  after collapsing equal the survey's counts exactly.
- The whole difference is top faces, and its cause is occlusion: a top face whose corners
  differ from its neighbors' cannot join them. On open slopes most ground cells have a
  higher neighbor, so at level 0 in the mountains tops rise from 1.16 million to 2.38
  million. Joining along the axis on which corners agree (ground along a straight wall)
  recovered about a tenth of that; without it the mountain level 0 figure was +32%.
- Whether tops keep their occlusion is open (section 6).

## 6. Open

- **Occlusion on tops.** It costs 6 to 26% more faces. The tiers set it (section 29): level 0's
  tops always carry it, coarser levels' on HIGH and MAX only. Computing it in the fragment stage
  from the tile's heights would keep it at no faces.
- **A side face's light and occlusion** are taken at its ends; a tall face under a canopy
  is lit as its top is. Splitting a face where light changes would cost faces.
- **The record's bits** are as the design proposed; the sprite texture array and the
  material table they index are near terrain's to define.

## 7. Provenance

The records for the techniques here are in [PROVENANCE.md](PROVENANCE.md), from "Run tiles"
to "Writer audit". No renderer's or level-of-detail mod's source was read for any of it. The
published sources they cite were read again on 2026-11-17; Rakos's chapter itself was not
available, and its record rests on the chapter's published sample shaders.

## 8. First frames

Off unless `-Dquadrature.distant=own`, which needs `-Dquadrature.terrain=own`.

| Setting | Default | |
|---|---|---|
| `quadrature.distant.reach` | 384 | How far ring 0 reaches, in blocks; a multiple of 128 |
| `quadrature.distant.levels` | 7 | Levels 0 to 6, which reach 24.5 km |
| `quadrature.distant.world` | none | Half the side of the world's square in blocks; no tile is built outside it |
| `quadrature.distant.threads` | 2 | The fallback pool's threads, 1 to 8. No effect while Cubature's pool is used, whose size is Cubature's `clientPreviewThreads` |
| `quadrature.distant.fog` | `own` | `own`: one fog for near and distant terrain. `game`: the game's fog on near terrain and none on distant terrain, as the first two runs drew |
| `quadrature.distant.fogStart` | the reach (384) | Where the shared fog begins, in blocks from the eye |
| `quadrature.distant.fogEnd` | the outermost ring's reach less one of its tiles (20,480) | Where the shared fog is complete: no farther than the nearest side of the outermost square can be (section 16.10) |
| `quadrature.distant.debug` | none | `box`, `level` or `join` (see Debug views) |
| `quadrature.distant.crossfade` | `on` | `on`: two levels are drawn over a band where they meet and fade into each other, and a tile fades in when it arrives. `off`: each level ends on a line |
| `quadrature.distant.fill` | `on` | `on`: every level also takes the tiles inside its own hole and draws them until finer tiles are stored, so no hole is open while distant terrain arrives (section 18). `off`: each level its ring only |
| `quadrature.distant.enclosed` | `on` | `on`: no tile is drawn in a pass in which none can show (section 28.9). `off`: they are drawn all the same, for comparing |
| `quadrature.distant.order` | `near` | `near`: the coarsest level's fill tiles, then every level from the finest outward. `coarse`: the coarsest level first. Needs fill tiles (sections 18, 19) |
| `quadrature.distant.shaded` | `off` | `on`: the opaque layers are also drawn into near terrain's targets for shading, where it makes them (section 16.8). The forward picture is unchanged |
| `quadrature.distant.joinFade` | `off` | `on`: distant terrain fades in across near terrain's last blocks. No effect unless near terrain says it fades (section 20) |
| `quadrature.distant.joinFadeBand` | none | `start,end` in blocks: a debug view of distant terrain's half of that fade alone, whatever near terrain does |
| `quadrature.distant.detail` | `images` | `images`: level 0's faces show their materials' images near the join. `flat`: flat colors everywhere |
| `quadrature.distant.detailStart` | 224 | Up to this distance from the eye, in blocks, a level 0 face shows its image whole |
| `quadrature.distant.detailEnd` | 352 | From this distance on, flat color only |
| `quadrature.distant.leaves` | `cutout` | `cutout`: level 0's leaves are cut out against their images near the join, with fancy graphics. `solid`: leaves solid everywhere. `alternate`: the two interleaved by frame and timed apart (section 30) |
| `quadrature.distant.leaves.farSides` | `off` | `on`: while leaves are cut out, level 0's crowns also draw their away-facing leaf faces (section 30) |
| `quadrature.distant.materialsAFrame` | 32 | New materials colored in one frame at most; the rest draw black for the frames their turn takes (section 23) |
| `quadrature.distant.travelCapture` | none | Delays in milliseconds, `500,2000,5000,12000`: after every jump of the viewer a frame is saved at each, as `travel-<jump>-<delay>ms.png` in the game's screenshots, with the log's summary beside it, and one more when the place is whole, `travel-<jump>-whole-<ms>ms.png` (section 17) |
| `quadrature.distant.writerAudit` | off | A diagnostic: reads a wide list of the driver's state before and after the first three passes into the targets and logs what was left changed (section 16.9) |
| `quadrature.distant.frameTail` | off | A diagnostic: once a second, the tail of the last 120 whole frame intervals as Cubature's preview governor reads it, and what made the long ones (section 19.2) |

**Source.** The terrain preview comes from Cubature's cube source (`terrainPreview()`). It is
looked for once a frame: the source has one listener, which near terrain holds, so its
changed event is not used. A new world, or a preview that came or went, lets every tile go
and refuses, by a generation number, whatever is still being built. A withdrawn preview's
exception ends a task quietly.

**Building.** A task samples a tile's 66 by 66 columns, each at its cell's middle with the
cell's width as its footprint, joins the buried strata, meshes, and leaves faces and tints in
one buffer on a queue. The client thread stores finished tiles for at most a millisecond a
frame. `TileSchedule` hands tiles out in the selection's order, coarsest level first and
nearest first, at most two for each thread at a time. A tile that leaves every ring is
dropped if it was waiting, told to stop at its next row if it is being sampled, and refused
if it arrives. A stored tile that leaves the rings is kept, and drawn, until the tiles of
the selection over the same ground are stored, so ground does not turn empty while its
replacement is built; for that long two levels are drawn over one another there.

**Threads.** Quadrature starts no threads for terrain work. Tiles are built on Cubature's
client preview pool (`ICubeSource.previewWork()`, Cubature's docs/CUBE-SOURCE.md, section 8):
Cubature keeps the threads (`clientPreviewThreads`, by default a quarter of the processors,
1 to 4) and a sampler for each, and its governor lets fewer tiles run at once while frames
run longer than `clientPreviewFrameBudgetMs` or the integrated server's ticks run long. A
tile is handed in with its place in the schedule's order as its priority, checks between
rows whether it was cancelled and waits there if the governor has lowered the count. A tile
that leaves every ring has its task cancelled. A task withdrawn because its preview went is
told as abandoned and asked for again if still wanted. Each tile's end is told once, by its
job or by the client thread, whichever comes first.

The fallback, for a cube source with no such pool: a pool of distant terrain's own,
`quadrature.distant.threads` threads at the lowest priority, as the first two runs used. A
warning is logged when it is used. The log's lines say which pool builds tiles, its threads
and how many run at once.

Not run in a game on Cubature's pool (section 12).

**Materials.** Each block state met gets an index as tiles are sampled. On the client thread
each index gets two colors, for its top and for its sides: the mean, weighted by alpha, of
the image the block's model shows on that face, with a mark where the biome tints it (grass,
foliage, water). A face with a connected texture takes, in the image's place, the picture near terrain
draws for a face joined on every side ([CONNECTED_TEXTURES.md](CONNECTED_TEXTURES.md),
"What Quadrature draws joined"), made at the stitch. A column's tint is its biome's number, one byte, stored after the tile's
faces; each biome's three tints are a small buffer. A merged top face takes the tint of its
first column. A connection rule declared or closed can change which picture a material has,
so every material is then colored again as after a reload, and likewise when near terrain stops or starts joining
(Forge's lighting pipeline switched). A change that comes during a round carries the round on from where it is, for one
whole round from the change, so that changes that keep coming leave no material waiting. A resource reload can change the models, the images and the tints: when the
block atlas has been stitched again, the tints are written again at once and every material
is colored again, `materialsAFrame` a frame, those never colored first (`ColorTurns`). Until
its turn a material keeps its old colors and images; grass, foliage and water, which the biome
tints, draw the new tint over them for those frames. The tiles stay as they are, since they
hold materials' numbers and no place in the atlas.

**Arena.** A second arena, like near terrain's: 64 MiB pages written through the driver and
never mapped, eight at most (512 MiB), a tile in one block, a freed block reused only after
a fence. A tile the arena has no room for is left out until it leaves the rings and returns.

**Draw.** A tile's page is bound as a shader storage buffer and the vertex stage builds a
face's six vertices from its record: the vertex number names the face and the corner, the
draw's base instance names the tile's record (its place from the view's origin, worked out
in doubles; its cell width; where its tints lie). This was chosen over integer vertex
attributes with an instance a face because it leaves the base instance for the tile, needs
no vertex layout, and makes a page's layer one indirect draw of plain ranges. There are three
draw layers: opaque with the skirt, leaves (solid), and water, blended over the others.

A tile is not drawn when all of it lies in the box near terrain covers, when the view's
volume misses its bounds, and, group by group, when its faces turn away from the eye. Faces
are not culled by winding.

**Where it is drawn, and depth.** Before the game's first draw of entities in the world
pass: after near terrain's opaque layers, with the matrices the driver holds for the world.
The injection is on that call and not on the profiler section before it, whose argument the
Mixin that reads section names has already rewritten; an injection that looked for the
section's name beside the call found nothing and stopped the first start of the game. Depth state is left as the game set it, so the draw is correct with reversed depth
on or off, and distant fragments behind near terrain are rejected before they are shaded.
Without reversed depth the integer depth buffer cannot separate distant faces (about 30
blocks at 5 km) and they will flicker; a warning is logged.

**The far distance.** While distant terrain is on, the far distance of every projection the
game builds in the world pass is raised to 65,536 blocks: terrain and entities, the sky and
the projection restored after it, the clouds, the hand. One far distance for all of them is
what keeps depth consistent: with the game's own, about 543 blocks at a view distance of 24
chunks, a second projection for distant terrain would map distance to depth differently, and
distant ground between 300 and 670 blocks would draw in front of near ground at 300. What
this changes for hosted drawing: anything drawn beyond the old far distance is no longer
clipped; the volume the game culls chunks and entities against reaches farther, though its
own distance limits still apply; depth precision near the eye is unchanged, since the near
distance sets it.

**Fog.** The game fogs the world between three quarters of its view distance and the whole of
it. Left alone, that hides near terrain's last cubes in front of clear distant land (section
10). With `quadrature.distant.fog=own`, the default, near and distant terrain take one fog:

- Which calls. `EntityRenderer.setupFog` sets the game's fog several times a world pass. After
  each call that is not the sky's (`startCoords` -1) and not made inside `renderCloudsCheck`,
  `MixinEntityRendererFog` hands the game's view distance to `DistantHook.fog`. If the fog the
  game has just set is its ordinary one, linear and complete at the view distance, its start
  and end are replaced through `GlStateManager.setFogStart` and `setFogEnd` by
  `quadrature.distant.fogStart` and `fogEnd`. The color, the mode and the density are the
  game's.
- Under which switch. Only with `-Dquadrature.distant=own`, `quadrature.distant.fog` not
  `game`, the debug view not `level`, and while distant terrain has a preview to draw from. In a
  world with no preview, or before the first world pass has found one, the game's fog stands.
- What is left alone. The sky's fog, which shades the dome toward the horizon; the clouds' fog;
  and every fog that is not the ordinary one: under water or lava, in blindness, inside a cloud,
  or one another mod has set to other distances.
- What it changes for hosted drawing. Everything the game draws in the world between those
  calls is fogged by the new distances: near terrain's layers, entities and block entities, the
  block outline, particles, rain and snow, and whatever other mods draw there. With the
  defaults nothing within 384 blocks is fogged at all, so entities and particles at the edge of
  the view distance no longer fade. The sky and the clouds look as they did. Clouds still fade
  at the game's view distance, which will now look early beside clear terrain.
- Distant terrain's program applies the fog the fixed-function state holds when it draws, by
  distance from the eye, with the code near terrain's program uses. It draws between two of the
  calls above, so it reads the same distances and color near terrain did.
- Until the first tiles arrive, near terrain ends on a clear edge against the sky.

The defaults follow the rings: fog begins where ring 0 ends, so everything at full detail is
clear, and is complete at the outermost ring's reach, so the last tiles fade into the horizon's
color and do not end on an edge. Both are untried in a game.

**Water's surface.** The game draws still water a ninth of a block below its block's top. A
distant water face at the block's top stood that much higher than near water, and through the
slot between them at the box's edge the unlit bed beyond showed: a third of a pixel at 190
blocks, which the second run drew as a row of dark dashes along the join (section 10). The
water layer's top faces are now lowered by `NearCover.WATER_SURFACE_DROP`.

**Images near the join.** Near terrain's images used to end on a line, with flat colors
beyond. A face of level 0 now shows its material's image out to `detailStart` and fades into
its flat color by `detailEnd`. The flat color is the image's mean, so nothing changes where
the fade ends, and it ends inside ring 0's reach, so no other level needs images.

- The images are the layers of one array texture, 16 texels a side with every smaller copy,
  repeated a block apart, nearest texel when magnified. Two layers a material, as its colors
  are: its top and its side, each the first frame of the image the game's model shows on that
  face, resampled to 16 texels by nearest texel, with the block's own fixed color multiplied
  in and every texel made opaque. A clear texel takes the one color that makes the image's
  plain mean equal its color from afar (the leaves' rule below), since the image's smaller
  copies are plain means. In the fifth run clear texels were black: an acacia's image then
  averaged 0.52 to 0.59 of its flat color, and crowns within 352 blocks came out 0.84 as
  bright as near crowns, where they had been 1.45. 2,048 layers, or as many as the driver
  has, hold 1,024 materials in under 3 MiB; a material past that draws its flat color.
- A face finds its texel from its place within its tile, whose corner is a block's corner: a
  top or bottom face by its two horizontal coordinates, a side face by its horizontal one and
  its height. Images are not rotated or mirrored as some of the game's models are.
- A side face carries the material at its top, whatever it crosses below (section 2). Only
  its top block shows that image; below it the face is its flat color, or a cliff would
  repeat its turf down its whole height. So a cliff near the join has one row of image over
  flat color, and what it is made of below its top still does not show.
- Water has no image.
- The biome's tint multiplies the image as it multiplies the flat color.
- In the fragment stage the surface (image or flat color, with tint), its light (sky light,
  the day, occlusion, the shade of its direction) and the fog are worked out one after
  another and kept apart, so that a stage that lights the frame later can take the surface
  and its direction and light them by its own means.

Cost: one texture look-up for fragments of level 0 within `detailEnd`. Not seen in a game.

**Leaves.** Drawn solid, in the color the game's own far leaves have. Measured in the fourth
run from above, near crowns were (44, 50, 31) to (49, 58, 38) and distant crowns (65, 75, 47):
distant crowns were the lighter, near ones 0.68 as bright. The cause is how the game makes
the smaller copies of an image: it averages light, not stored values, counts a clear texel as
black, and its alpha test passes what is left. From some tens of blocks out a near leaf face
is therefore solid and darker than the leaf. For Riven's umbrella acacia, whose image is 34
to 41% leaf, that mean comes to 0.65 to 0.71 of the leaf's color, which is the ratio
measured; mesquite 0.58, baobab and mahogany 0.81 to 0.93. A distant leaf's material now takes
that color (`MaterialTable.seenFromAfar`, the same mean), where it took the color of the leaf
texels alone.

Level 0's leaves are cut out against their images near the join, as near terrain's are (section 30); every other
leaf face is drawn solid in that color. Past the images' reach a texel is a third of a pixel or less, and a cut-out
that small would be a pattern at the scale of a pixel, which crawls as the camera moves, or would need a multisampled
frame, which the game's is not; no texel of Riven's leaf images is dropped in the copies coarser levels read. What makes a far tree line read dark against the sky
is that it is solid and little fogged at a kilometer, not that its color is wrong: a tree
line was (46, 55, 37) from the ground, the color of a near crown. More haze would be a change
to the fog's two distances. Not seen in a game.

**Water's color.** Distant water is the last layer and is blended over the distant sea bed by
the alpha of the game's water image, which its material carries as cover (the mean alpha, in
the top six bits of the material's entry). The game draws near water so. Drawn opaque, as in
the first four runs, distant water was the image's own color, (47, 68, 244), where near water
over its dark bed was (36, 51, 173); that ratio is the image's alpha, about 0.71. The biome's
water tint and the shared fog apply as before; there are no waves and no reflection. Opaque
layers are drawn with blending off and water with the game's usual blend, and the blend state
is put back as found. Not seen in a game.

**Debug views.** `-Dquadrature.distant.debug=box` shows where near terrain's hold stands open. After
the ordinary draw, which leaves out what near terrain holds (its coverage map, or the box without
it), the faces it holds are drawn again, each moved straight away from the eye by a hundredth of
its distance: in magenta where the column's surface is meshed or the box holds it, in cyan where
the place lies under a surface band, and in yellow where its own cube is settled
(`CoverageMap.settled`, section 28.9). They
keep their place on the screen and lose to anything at their own depth or nearer, so a pixel
is magenta only where distant terrain has ground in the box and near terrain drew nothing in
front: a cube not yet meshed, a hole in near terrain, or a box larger than what near terrain
meshes. Near terrain's cut-out leaves let it through between their texels, where distant
terrain's solid crowns stand behind, which is not a fault. Distant water is left out of the
second draw: its faces lie over the sea bed, and near water, which writes no depth, cannot
hide them (the fourth run's water read purple all over for that reason). Without them, near
water with no near sea bed behind it shows as magenta seen through water, which is a fault. The
tiles the box holds whole are drawn for this view only, and the log says how many.

`-Dquadrature.distant.debug=join` paints in orange, in flat color, each pixel distant terrain
keeps over a column near terrain has meshed: the pixels it trades with near terrain in the
join's band (section 20). Outside the band, and wherever the band is not read, it draws as
usual.

The first box view (section 11) drew those faces at their own depth. Distant ground lies in
the plane of near ground, so depth tied and magenta covered near terrain almost everywhere.

`=level` gives every face a color for its tile's level (0 red, 1 orange, 2 yellow, 3 green, 4
cyan, 5 blue, 6 violet), with no fog on distant terrain and the game's fog on near terrain.

**What near terrain covers.** Fragments inside a box round the camera are discarded: the
loaded cubes' reach on each axis less one cube, since near terrain first meshes a cube only among
loaded neighbors and so never first the outermost. The reach is the cube source's held box where
the server states one (`ICubeSource.heldBox()`: the cubes it keeps sent, around where it has
the player, which can trail the viewer by a tick or two and can be smaller than the client
asked for), and the client's own view distances around the viewer's cube where it states
none; `NearCover.box` takes either. This box is what is used without the coverage map; with
the map the rule is by column and the box gives only the heights. It is a box, not a column:
above and below the vertical reach distant terrain shows. `NearCover` holds the rule, and a test checks it against
near terrain's (a cube is meshed when its six neighbors are loaded) over whole neighborhoods.

**With near terrain's coverage map**, on by default while distant terrain is drawn since section 28
(`-Dquadrature.coverage=false` gives the box rule), the box gives way to what near terrain says it has done. The map holds a state for
every chunk column of its box; distant terrain is left out only over columns whose surface is
meshed, and shows over those not loaded, with no surface known, or still waiting. Near
terrain never builds a cube first in its outermost ring of columns, which lacks a neighbor,
so distant terrain shows where the ring was never drawn, as it did under the box rule; a
cube already drawn is kept and rebuilt there.

- After a teleport, or wherever near terrain has not reached, distant terrain stays under
  the ground not yet meshed and gives way column by column as the map changes. There is no
  hole while near terrain catches up, which the box left.
- Heights. A meshed column is left to near terrain over the heights the box spans, and no
  further: above and below the cubes near terrain holds, distant terrain shows as before. The
  map's surface cube is not used to cut finer. Above a column's surface cube everything is
  air near terrain has meshed, so nothing distant is wanted there. Below its surface band,
  near terrain's cubes may still be waiting, at the foot of a cliff or in a pit; distant
  terrain is left out there too. Drawn, it would lie in the plane of near terrain's faces
  once they arrive and flicker against them; left out, a deep pit in a meshed column can
  show the sky until its lower cubes are meshed. The second was chosen as the rarer and the
  shorter.
- A side face is counted to the column of the block it belongs to, not the one it looks at:
  its position is taken a hundredth of a block into its own block.
- The map is a texture of one byte a column, written when the map's generation moves. A tile
  is not drawn at all when every column it touches is meshed and it lies within the box's
  heights (`NearCover.covered`).
- Near terrain works the map out at most once in 20 frames. For that long after a column is
  meshed both terrains draw it, in one plane; for that long after near terrain lets a column
  go at the trailing edge of a move, neither does. Both are near terrain's interval to set.
- Without the switch `TerrainHook.coverage()` is null and the box rule stands. The log says
  which is in use, and the map's counts by state.

Not seen in a game.

**Where images fade** follows what near terrain reaches: the fade never begins within 32
blocks of near terrain's edge and ends at least 32 blocks inside ring 0 (`NearCover.imageFade`).
At the usual view distance that is the 224 and 352 blocks asked for; at 16 chunks and more the
start moves out and the fade is squeezed against ring 0's edge.

**Light.** Sky light and corner occlusion from the record, the day's brightness, and a fixed
shade for each direction. A corner is darkened by 0.08 for each of the up to three
cells that close it in. The game's own figure, about a fifth, drew a dark line along every
one-block step of the ground in the first frame.

**What this simple rule will show.**
- A change at the box's edge from near terrain's lighting to distant terrain's simpler light.
- Gaps where a cube inside the box is not yet loaded or meshed, and at the box's edge if
  the cube arithmetic is off by one from what near terrain meshes.
- Empty ground wherever a tile has not arrived: on joining, most of the view for the first
  minute or more in a 32 km world.
- No block light, no shadows, no waves or reflection on water, leaves as solid blocks.

**Log.** With `-Dquadrature.frameLog=true`, every five seconds: tiles wanted and stored by
level, being built, kept past the rings, resident; tiles, faces and draws of the last frame;
GPU time from timestamp queries and the client thread's time; tiles built, sampled and
meshed milliseconds a tile, stored, abandoned, failed, refused, let go; the arena's pages
and bytes; materials. The GPU time is distant terrain's own, from timestamps; the frame
log's stage times count the draw under "entities", since a stage of its own would need the
frame graph changed. With `-Dquadrature.glDebug=true` the driver's messages are logged as near terrain's
are, marked "during distant terrain".

## 9. The first run, 2026-11-16

One turn under the lease, in a 32 km world (seed 2485331, layout scale 4), dedicated server
and client, reversed depth on, RTX 3060, 1280 by 720.

**What happened.** The first start stopped while the game loaded `EntityRenderer`: the
injection that draws distant terrain found no target (section 8, where it is drawn). With
that corrected the game ran. The tour was meant to capture three views and captured one: its
second view stood where the first did, and Riven's launcher does not capture a view closer
than 9 blocks to the last, so it waited out its 15 minutes. There was no reference run.

**What the run showed**, from a camera 340 blocks up looking down at 45 degrees:

| | |
|---|---|
| The join | Riven's factory built the preview on the client from the server's message; identities agreed |
| Tiles | 642 wanted in levels 0 to 6 (144, 108, 108, 108, 84, 66, 24), all stored, none failed, none refused |
| Time from the first request, two threads, nothing built before | First tiles about 30 s; the coarsest level complete about 62 s; everything about 130 s |
| A tile | 401 ms to sample, 1.0 ms to mesh; storing took at most 0.13 ms of a frame |
| Drawn | 272 to 335 tiles, 1.41 to 1.61 million faces, 3 draws |
| GPU time | 2.2 to 2.6 ms mean, 3.1 ms at most |
| Client thread | 0.11 to 0.15 ms a frame |
| Arena | One page, 31.4 MiB of 64 |
| Materials | 281 |
| Driver | No error. One warning, since removed: the biome tints' usage hint |

**The frame.** The ground is in the right place and whole: two rivers with their banks, the
steps of the ground, single trees, a braided channel with its bars, and no gap or misplaced
face where tiles of different levels meet. Colors are flat and strong: water an unbroken
blue, red sand a vivid orange. Occlusion drew a dark line along every contour, which the
softer step answers. A dark disc about 100 blocks in radius is real: a sabkha, a salt-flat
biome whose top block is mud, round as Riven places it, at (-4317, 12851); sampling the
preview there offline gives mud on red sand.

**What it did not test.** At that height the ground lies below the loaded cubes' vertical
reach, so near terrain had no mesh and the whole frame was distant terrain. The box near
terrain covers, depth against near terrain and the far distance against the game's own
drawing were not exercised, and no view showed the horizon.

## 10. The second run, 2026-11-16

One turn under the lease, two tours of four views on one fresh instance
(`quadrature-distant-03`, the 32 km world of section 9), a reference with distant terrain off
and a run with it on, reversed depth on, the game's fog as it was. Three views stood where near
terrain is meshed under the camera; the tour is `tools/tours/distant-2485331.json`.

| | |
|---|---|
| Both runs | Started, captured 4 of 4 views and stopped; no error in either log |
| The preview | Built by Riven's factory from the server's definitions |
| Tiles | Stored equal to wanted at every capture (658, 658, 642, 676); failed 0, refused 0 |
| Arrival, nothing built before | First tiles about 27 s after sampling began, level 6 complete about 75 s, all 658 about 155 s; after a move, 15 to 45 s |
| Drawn | 240 to 335 tiles, 1.14 to 1.61 million faces, 3 draws |
| GPU time | 2.1 to 2.6 ms mean, 2.7 ms at most |
| A tile | 292 to 455 ms to sample, 0.93 to 1.09 ms to mesh |
| Arena | One page, 31.4 to 35.7 MiB |
| Driver, during distant terrain | Notifications only (buffer placement) |

**What it showed.** Land where the reference has sky: a range beyond the savanna, a plain with
its river and a far sea, the far shore of a strait. Nothing distant drew over near terrain.
Where near terrain is drawn the two runs agree pixel for pixel in two views (no pixel differs
below the horizon band); in the third, near water differs only as its animated image does. The
sky is identical in two views and differs by at most 4 of 255 in one, unexplained. The softer
occlusion reads as fine contour lines.

**What it did not settle.** Whether a band of sky stands between near and distant terrain. At a
view distance of 12 chunks the game's fog is complete where the box ends, and fog is the
horizon's color, so near terrain in full fog and empty sky look alike. The band of fog between
near and distant terrain in `above_west` is the same in the reference and has fogged trees in
it, so most of it is near terrain. The shared fog and the box view (section 8) are for this.

**The dashed row on the water.** In `coast_strait` a one-pixel row of evenly spaced dark dashes
ran along the join. Worked out afterwards, without a game: the box is where near terrain's
meshes end (`NearCover` and its test), so there is no missing block. The cause is height. Near
water is drawn a ninth of a block below distant water, and a sight line passing just over near
water's edge runs under the distant water face to the unlit sea bed. The slot is a third of a
pixel tall at that distance, which a slightly sloping edge samples as dashes. Distant water is
now drawn at the game's level (section 8). Not yet seen in a game.

**Two shapes in `high_down`**, sampled from the preview at full detail under the frame:

- The straight brown strip is Riven's. It is a slot about 8 blocks wide and 280 long, open
  from the surface at 81 down to between -20 and -116, straight to within a few blocks: a joint
  slot of the broken basement, or a gallery where a dike weathered out, that reaches the
  surface. The preview gives it at one-block cells, so it is not made by a level, a tile edge
  or a tint. Whether generated cubes hold the same open slot was not checked.
- The straight boundary between savanna and desert, with its rounded corner, is Riven's biome
  boundary: `riven:savanna` against `riven:hot_desert`, grass against red sand, with the same
  straight runs and rounded turns at one-block cells.

**Also seen, not distant terrain's:** lighter patches of water at near terrain's outer edge in
both runs, where near water has nothing opaque drawn behind it.

## 11. The third run, 2026-11-16

One turn under the lease, two starts. The build is tagged `lod-turn-3`: Cubature at the build of that turn,
distant terrain's own two threads, the shared fog, the lowered water surface and the first
box view. The tour is `tools/tours/distant-join-2485331.json`.

**The first start stopped** while the game loaded `EntityRenderer`: "@Shadow field
farPlaneDistance was not located in the target class". The fog's Mixin shadowed a private
field, and this build does not carry a shadowed member's name into the released jar. The
offline check had passed, since it reads development names, where the field resolves. The fog
now reads the view distance from the game's settings, the same number.

**Rule: no Mixin of this mod shadows a game member.** Use an accessor, whose name the build
does record, or the game's public state. `tools/mixin_check.py` refuses a Mixin with a
`@Shadow`, because it cannot see this fault otherwise.

**The second start** ran the box view on a fresh instance (`quadrature-distant-06`: that build
with the correction, branch `fix/lod-turn-3-fog`) and captured 4 of 4 views with no error.

| | |
|---|---|
| Fog | The log: the world's fog runs from 384 to 24,576 blocks for near and distant terrain alike, in place of the game's 144 to 192 |
| Tiles | Stored equal to wanted at every view (658, 658, 676, 676); failed 0, refused 0 |
| Arrival | First tiles 30 s after sampling began, level 6 complete at 75 s, all 658 at 150 s |
| Drawn | 240 to 332 tiles, 1.14 to 1.59 million faces, 3 draws |
| GPU time | 2.2 to 2.4 ms mean, 3.5 ms at most |
| Driver, during distant terrain | Notifications only |

**What it showed.**

- The shared fog works. Near terrain is clear to its edge; distant terrain fades gently and
  meets the horizon's color without an edge. The sky is unchanged from the second run's
  reference (identical in one view, within 2 of 255 in another).
- In `above_west`, near terrain's plants and images run up to a clean line and distant terrain
  continues the same ground at the same height from there: no band of sky, no band of fog,
  and no strip of solid magenta along the edge, which a box larger than near terrain's
  meshes would have drawn at ground level.
- In `coast_join` the box's corner is a sharp angle in the water where it was expected.

**What it did not show.**

- Whether the box stands open. The box view was wrong: magenta covered most of near terrain
  (116,000 to 535,000 pixels a frame), because distant ground ties with near ground in
  depth, distant crowns are solid where near leaves are cut out, and near water, drawn
  later, loses to distant water at its own level. It marked where the two coincide. Section 8
  describes the corrected view.
- The lowered water surface and the dashed row: under magenta in both water views.
- Clouds and entities under the shared fog: the instance's client has clouds off and no
  animals, and the player is a spectator.
- The normal look: the turn's second tour went to the retry.

**Open: GPU memory.** It peaked at 3,189 MiB against the second run's 2,633. Not explained.
The box view drew the tiles the box holds as well, and its client held a different set of
other programs' memory; the sampler counts the whole GPU, not the game. The next run samples
memory in both of its runs, and its log says how many tiles the box view adds.

## 12. The fourth run, 2026-11-16

One turn under the lease, two tours on a fresh instance (`quadrature-distant-07`): the normal
look, then the box view. Cubature, one build, on both sides, tiles built on its client preview
pool, the shared fog, the lowered water surface. Clouds were turned on in the client and
animals allowed. The tour is `tools/tours/distant-fourth-2485331.json`.

| | |
|---|---|
| Both runs | Started, captured 4 of 4 views and stopped; no error in either client log |
| Cubature with Riven's jar built against Cubature's build of the turn | Links and runs: the preview was built by Riven's factory from the server's definitions; no Mixin failed |
| The pool | "tiles are built on Cubature's client preview pool, 4 threads, 2 at once to start"; the governor went to 3 and to 4 and stayed; 120 frames a second at every capture |
| Arrival, nothing built before | First tiles 30 s after sampling began, level 6 complete at 65 to 70 s, all 658 at 110 to 120 s; the third run's two threads took 150 s |
| Tiles | Stored equal to wanted at every view (658, 658, 676, 676); failed 0, refused 0, none left in flight; 514 let go across the moves |
| A tile | 390 to 650 ms to sample with four at once, 1.0 to 1.1 ms to mesh |
| Drawn | 240 to 332 tiles, 1.14 to 1.59 million faces, 3 draws; 6 in the box view |
| GPU time | 2.2 to 2.5 ms mean; the box view's second draw adds 0.3 to 0.7 ms |
| Driver, during distant terrain | Notifications only |

**What it showed.**

- The water join is clean: the row of dark dashes is gone, two stray dark pixels remain, and
  no step of level shows. Near water is (36, 51, 173) and distant water (47, 68, 244) where
  they meet: distant water is flat and much brighter.
- From above, near terrain runs straight into distant terrain, contour lines continuing
  across; the only seam is from images to flat colors.
- Clouds draw as before over clear terrain. Cows stand unfogged in front of distant land and
  are drawn correctly against it.
- The box view on land: magenta only through near crowns' cut-outs (1,518 pixels from above,
  all in crowns), none on the ground and none along the box's edge. On land the box is closed
  and no larger than what near terrain meshes.
- Outside magenta the two runs agree: 0.03% of pixels differ from above, about 1.5% over
  water, which is the water's animation.

**What it did not show.**

- The near sea bed. All near water read purple in the box view, because the second draw
  included distant water's faces (section 8, since corrected).
- The pool's threads when a world is left: the launcher ends the client itself.
- Entities between 144 and 192 blocks, where the game's fog used to lie: the cows stood
  nearer.

**The camera.** In the first tour the first view faced another way than asked, though the
server's teleport was as asked: something turned the camera afterwards, most likely the mouse
over the game's window. The tour now gives the first view's teleport again as one of its
commands, and the second tour's first view was right. A view that does not look like its
neighbor run's is to be checked for this before anything else.

**GPU memory.** 2,745 to 3,136 MiB in the first tour and 2,355 to 2,810 in the second: each
adds 400 to 450 MiB over its own floor, and the floor moved 390 MiB between them. The sampler
counts the whole GPU. The box view added no tile at any capture. The third run's 3,189 MiB is
taken to have been the floor.

## 13. The fifth run, 2026-11-16

One turn under the lease, two tours on a fresh instance (`quadrature-distant-08`): the normal
look, then the box view, with blended distant water, far-leaf colors, images near the join and
the box view without water. The same Cubature. The tour is
`tools/tours/distant-fifth-2485331.json`.

| | |
|---|---|
| Both runs | Started, captured 4 of 4 views and stopped; no error; the driver took the changed shaders |
| Tiles | Stored equal to wanted at every view (658, 658, 676, 676); failed 0, refused 0, none left in flight |
| The pool | 4 threads; the governor's count ranged 1 to 4 and settled at 4; first tiles 30 s after sampling began, level 6 complete at 80 s, all 658 at 125 s |
| GPU time | 2.0 to 2.4 ms mean: reading an image costs nothing that shows |
| Driver, during distant terrain | Notifications only |

**What it showed.**

- Water. At the join distant water is (37 to 43, 52 to 58, 175 to 182) beside near water at
  (36, 51, 172); it had been (47, 68, 244). From above the strait the box's corner, a bright
  angle in the fourth run, cannot be found. No dashes, no step.
- An ender dragon 150 blocks out, between the 144 and 192 blocks where the game's fog used to
  lie, is drawn in front of the distant range and unfogged.
- The box view over the sea shows no magenta through near water: the near sea bed is there
  under all near water in view, the lighter patches included. Those patches are something in
  near terrain's own drawing of water. On land, as in the fourth run, magenta only through near
  crowns' cut-outs.
- Outside magenta the two runs agree to within 0.4% of pixels.

**What it showed wrong.**

- Crowns. From above, distant crowns were (37, 43, 26) to (41, 47, 29) beside near crowns at
  (44, 50, 31) to (49, 58, 38): 0.84 as bright, where they had been 1.45. The far color is
  right; the leaf images drawn within 352 blocks were too dark, their clear texels being
  black (section 8, since corrected).

**What it did not show.**

- Images near the join. From above, grass and soil average to their flat color at 200 blocks
  and an image cannot be told from it. The seam left in `above_west` is where near terrain's
  plants end. The next tour has a view at ground level 200 blocks from trees.
- The pool's threads when a world is left. The client's threads were listed four times in the
  last second of each tour, and all four fell before the disconnect, with the pool's four
  threads alive as they should be. The launcher ends the client too soon after it stops the
  server for this to be seen from outside.

## 14. Design: transitions and the shading targets

Not built, but for the pattern (14.5). What comes after the first pass on looks: the crossfade between levels and at the
near join, and distant terrain writing the targets near terrain writes for shading. Read for
it, and not changed: near terrain's targets on its own branch (`GBufferTarget` and
`TerrainProgram` there), and the Riven shader's `docs/TARGET.md` and
`renderer-contract.json`, which state what a shading stage needs and are a design, not an
interface either side runs.

### 14.1 Crossfade between levels

**Now.** Ring k is level k's square less level k-1's. Where they meet, one level stops and
the next begins on a line, and when the camera crosses a snapping step that line jumps by two
tiles (128 blocks at level 0, 8 km at level 6) and the ground between changes level at once.
Tiles close themselves with skirts, so nothing gapes; what shows is a change of detail on a
line, and a pop.

**Design.** Over a band on the inside of each line both levels are drawn, and each pixel
keeps one of them by a threshold that runs from all-fine to all-coarse across the band.

- *Selection.* Ring k keeps, besides its own tiles, the ring of level k tiles just inside its
  hole. The hole is a whole number of level k tiles, so this is one more tile inward on each
  side: with a reach of 384, 20 more tiles a level (108 to 128, a fifth more), none at level
  0. `Rings` selects them and marks them as band tiles; a test checks that every column
  inside the outermost square is covered by exactly one level outside bands and by exactly
  two inside.
- *The band.* For level k-1 meeting level k: the last level k tile inside the hole, so its
  width is 64 << k blocks, a sixth of level k-1's reach. It moves with the snapped square,
  not with the eye, so both levels are certain to have tiles under all of it.
- *The threshold.* A tile's record carries its square's inner and outer edges from the view's
  origin (two more floats a record; the record has four bytes spare and grows by one word).
  In the fragment stage `t` runs 0 to 1 across the band by the fragment's distance from the
  edge, measured on the axis it is nearest the edge on. Level k-1 keeps a fragment where a
  pattern value is at or above `t`; level k keeps it where the value is below `t`. One
  pattern and complementary tests: where both levels have a surface at a pixel, exactly one
  is kept.
- *The pattern.* Ordered, 4 by 4, from the pixel's place on the screen. It does not crawl
  over a still frame. Under motion it stays with the screen while the ground moves under it,
  which reads as fine grain in the band, not as a moving edge. When a stage accumulates over
  frames, the pattern is offset by the frame's index, so the band resolves to a true blend;
  the frame's index is an input that stage already needs. A pattern fixed to the ground was
  weighed and set aside for the reason leaves past level 0 have no cut-out: far out its cells are
  smaller than a pixel.
- *A tile that has not arrived.* The other level is then drawn whole in the band: a tile
  without its partner is told so in its record (the spare `shows` value), and the schedule
  knows which are stored.
- *A tile arriving.* The same value fades a newly stored tile in over a few frames by the same
  pattern, in place of today's appearing at once.
- *Depth.* Both levels write depth. The coarser surface lies up to a cell away from the finer
  one, so in the band the two can cross; the pattern hides that as it hides the change of
  detail.
- *Skirts* in a band are behind the other level's surface and cost fragments only where they
  were already drawn.

**Cost.** A fifth more tiles and faces at levels 1 and up (about 35 MiB to 41 by the fourth
run's figures), no more draws, and a pattern look-up and a compare in fragments of band
tiles. Fragments in a band are shaded twice at most.

**Alternative.** Moving the finer level's vertices toward the coarser surface across the
band (geomorphing). It needs each fine face to know its coarse parent's height, which a run
tile does not hold, and it cannot fade a tree in. Set aside.

**Built** (not seen in a game), with these differences from the design above:

- The band's edges are not in the tile's record. Each level's hole is a uniform, set each
  frame from the camera the rings were last selected for, and the band's width is the level's
  tile. The record's spare word says which of the tile's partners are stored.
- A tile gives pixels up only to a partner that is stored and past its fading in: a coarser
  tile to its four children, a finer tile to the tile over it. So there is no level-wide
  switch: while a level is still arriving, each tile fades against what is there, and what
  is not there leaves the other drawn whole. Nothing depends on a whole level being stored,
  which under travel is rarely so.
- A tile kept past its ring is drawn whole and is no one's partner.
- A newly stored tile comes in over 24 frames by the same pattern.
- The box view draws without the crossfade. The level view draws with it, each level in its
  color, which shows the bands.
- The pattern's frame is 0.

`Rings.overlap`, `Rings.holeStart`, `Rings.holeSide`, `TileSchedule.kept`,
`TileDraws.FINER_STORED` and `COARSER_STORED`; in the mod, `Distant.bands` and
`Distant.partners`, and the fragment stage of `DistantProgram`.

### 14.2 The near join

**Now.** Fragments inside the near box are left out. With images out to 224 blocks the colors
meet, and what is left at the box's edge is that near terrain has plants, cut-out leaves,
block light and smooth lighting and distant terrain has not.

**What a crossfade here needs.** Distant terrain can fade itself in over the last cube inside
the box by the pattern above. Near terrain must fade itself out over the same cube by the
complementary test, or the two are simply both drawn there. That is a change in near
terrain's fragment stage: the box and band as uniforms and the same pattern function. It is
near terrain's to make.

**And the box itself is provisional.** Near terrain is building a coverage map that says,
column by column, what it has meshed. When distant terrain leaves out what the map covers in
place of what the box holds, a cube not yet meshed is filled by distant terrain and not left
open, and the band can follow the map's edge. The order proposed: the coverage map first,
then the fade on both sides against it.

### 14.3 Writing the shading targets

**What near terrain writes** (its branch, read 2026-11-16). Four targets of 8 bits a channel
and reversed 32-bit float depth, no lit color:

| Target | Red, green, blue | Alpha |
|---|---|---|
| A | The world normal, n * 0.5 + 0.5 | Perceptual roughness |
| B | Sky light, emission strength, block light, each 0 to 1 over the game's 0 to 15 | A response class: 0.375 on terrain, 0 where nothing was written |
| C | The square root of linear albedo after tint | 1 for a conductor |
| D | Reflectance and subsurface (a conductor: its colored reflectance) | The material's occlusion times the game's vertex occlusion |

Its material values come from a buffer of two words a block state: roughness, reflectance,
subsurface and emission in the first, flags in the second.

**What distant terrain has for each.**

| Wanted | Distant terrain | Gap |
|---|---|---|
| World normal | The face's direction, one of six, exact | None. A flat value from the record |
| Roughness, reflectance, subsurface, emission, conductor | Nothing: a distant material is two colors | Distant materials are numbered as they are met, near terrain's by block state. The distant table must carry the block state's number, or the same two words, so both read one material |
| Albedo | The image near the join, the flat color beyond, with the biome's tint, as stored values | Convert to linear and write its square root. Leaves' far color is already what the game shows |
| Sky light | 4 bits a face, from the runs above it | None for open ground. Under canopy it is the face's top (section 6) |
| Block light | None. The preview has no lights | Written as 0. Lava, glowstone and the like beyond the box do not light anything until the preview says where emitters are (Cubature's preview excludes emitters today) |
| Occlusion | 2 bits a corner, softened to 0.08 a step | Write 1 - 0.08 * closed as the vertex occlusion; the material's own is 1 |
| Response class | - | 0.375 as terrain. Whether distant terrain should have a class of its own, so a stage can tell them apart, is open |
| Depth | The frame's own, reversed float | None, with one far distance for the pass (section 8) |
| Coverage, transmission | Water blended by its cover; leaves solid | Water is a translucent: it is not written to these targets but shaded forward after them, as near water will be. Its bed is written |
| Motion, identity | Nothing | Terrain does not move: motion is the camera's, which a stage can work out from depth. A material identity can be the block state's number once the table carries it |

**The shape of the change.** The fragment stage already works out surface, light and fog
apart (section 8). With the targets on, it writes the surface's parts to A to D and applies
no light and no fog: those become the shading stage's, as for near terrain. The forward path
stays for when the targets are off. The opaque and leaf layers draw into near terrain's
framebuffer, after its layers and before shading; water draws after shading with the
translucents. So distant terrain needs: the targets' framebuffer from near terrain, a place
in the frame for "distant opaque" before shading and "distant translucent" after, and the
material words.

**The fog.** The shared fog (section 8) is the game's fixed-function fog with other
distances. A shading stage that brings its own aerial perspective replaces it; until then
the shading stage must apply the same two distances to both terrains, or leave the fog where
it is now, in each terrain's forward path.

### 14.4 Decided, 2026-11-16

Answers to the questions this design raised, from near terrain and from the Riven shader.
Near terrain's targets and material table compile and have not run; its names may move.

**The pattern.** One function for both terrains, in core: `FadePattern` (built, section
14.5). Near terrain calls it; distant terrain owns it.

**The near join.** The coverage map first, then the fade on both sides. Near terrain's fade is
behind a switch that is off by default, since it breaks its pixel parity with the game in the
band; the band is a uniform, so cubes outside it pay nothing; the light's depth pass does not
fade.

**The targets.** Distant terrain draws into near terrain's targets. Order: near opaque, near
cut-out, distant opaque, then shading; translucents after, forward. The targets come from
`TerrainHook.shadingTargets()`: a framebuffer, its size, and a generation that moves when it
is resized. Rules for distant terrain's pass: write the encodings of 14.3 exactly; never
clear; test against the targets' reversed float depth, greater or equal, cleared to 0; turn
the fixed-function alpha test off, since target A's alpha is roughness. No new line of GPU
memory.

**Materials.** One table for both terrains: 8 bytes a block state (roughness, reflectance,
subsurface, emission, flags, a kind), indexed by the 20-bit state number the light scene uses
(the registry's `Block.BLOCK_STATE_IDS`, block id times 16 plus metadata). The class is in core and the host publishes the filled table;
distant terrain reads it and drops its own numbering. Where a coarse cell stands for several
states, distant terrain picks the dominant one.

**Response class.** The same as near terrain's, 0.375. A stage that must tell the two apart
uses depth against the box's edge.

**Block light.** None beyond the box is accepted. One addition where the preview knows the
state: emission strength in target B's green for surfaces that light themselves, lava above
all, so distant lava glows. Emitters lighting distant terrain are not needed.

**The pattern over frames.** There is an accumulating stage: temporal antialiasing with
history, whose sampling shifts over a cycle of 8 frames. The pattern is offset each frame
from the published frame index, the one the history targets use, so a band resolves to a
smooth blend. It must still be tolerable in one frame: history resets on a camera cut, a
change of dimension or a resize, and a lower profile may run without it. So the pattern
stays ordered, and bands stay narrow.

**Fog.** On the shaded path distant terrain writes unfogged albedo: the shader's aerial
perspective replaces both distances. 384 and 24,576 stay as settings of the forward path
only. Distant terrain publishes instead the farthest distance it is drawn to, with a signal
when that changes, so that the shader fades to the sky before the edge.

**Water.** Near translucent terrain stays forward after the targets, reading the opaque color
and depth; distant water the same way, its order against near water to be settled when both
exist. Beyond color, cover, normal and depth the shader wants of water:

- a way to tell water from other translucent surfaces: a material kind (100) or a class
  code, since it lights water itself;
- sky light at the surface;
- the water's color as a tint apart from its image, not a lit color;
- water kept out of the opaque depth, with the opaque color and depth under it available
  for absorption and refraction;
- a flat upward normal: it adds the waves.

If distant water gives normal, tint, sky light and kind as inputs, near and far water shade
alike. Distant water has all four today, worked out apart (section 8).

### 14.5 Built: the pattern

`cc.orthrus.quadrature.core.fade.FadePattern`. Ordered, 4 by 4, from the pixel's place in the
window; thresholds are the sixteen odd thirty-seconds in Bayer's order.

```java
static boolean keeps(int x, int y, float fade, boolean complement, int frame)
static String glsl()   // declares: bool quadratureFadeKeeps(vec2 window, float fade, bool complement, int frame)
```

`fade` is how much of the primary side shows, 0 to 1. The primary side asks with
`complement` false, the other with true and the same fade, and exactly one of them keeps any
pixel. `frame` is 0 with no accumulating stage; with one it is the published frame index, and
the pattern moves through its 16 places, one a frame. Over the shader's cycle of 8 frames a
pixel sees 8 of them, so a band resolves in eighths. A fragment stage passes
`gl_FragCoord.xy` and discards where the function is false. Nothing uses it yet.

### 14.6 Still open

- Which side is the primary at the near join. Proposed: distant terrain, its fade rising from
  0 at the band's inner edge to 1 at the box's edge.
- Whether the pattern's walk should be 8 places to fit the shader's cycle.
- The order of distant water against near water.
- Emission: how distant terrain learns a state's emission before the shared table exists.

## 15. The sixth run

Done 2026-11-16; what it showed is at the end of this section. The plan as it was written: one
GPU turn under Riven's lease, two tours on one fresh instance
(`quadrature-distant-09`), on the current build: near terrain's coverage map in place of the
box, the crossfade between levels with tiles fading in, and leaf images filled to their far
color. The same Cubature.

**Before it, without a game.** Gradle on Eclipse Adoptium 25.0.5 (`JAVA_HOME`); the Mixin
check with `--mixinkit <orthlib-mixinkit jar>`: 36 hooks on 6 targets, no shadowed member.

**Instance**, prepared as the fifth run's: `--spawn-animals`, `renderClouds:true` set in the
prepared client's options. The lab's launcher runs only at a view distance of 12 and refuses
an instance with any other, so the join stays about 180 blocks out, where a block is 4 to 5
pixels: images near the join can be judged only on trunks, crowns and steps.

**Tour**, `tools/tours/distant-sixth-2485331.json`: `ground_west`; `ground_join`, at ground
level 200 blocks east of it looking west, so that trees first seen from `ground_west` stand
just past near terrain; `above_west`; `coast_join`.

**Runs**, each `play --name quadrature-distant-09 --tour <the tour>` with `JAVA_TOOL_OPTIONS`
set, GPU memory sampled beside both, bounded from outside at 24 minutes:

1. Normal look: `-Dquadrature.terrain=own -Dquadrature.reversedDepth=true
   -Dquadrature.frameLog=true -Dquadrature.distant=own -Dquadrature.distant.world=16384
   -Dquadrature.glDebug=true -Dquadrature.coverage=true`.
2. Level view: the same, and `-Dquadrature.distant.debug=level`. Every level in its own color,
   with the crossfade on, so the bands and the pattern between levels show, and where each
   level begins can be read off. Distant terrain takes no fog in this view.

**Pass, run 1:**

1. Starts and finishes the tour; no error; the driver takes the shaders. The log says near
   terrain's cover is its coverage map, with the counts by state, and that the crossfade is on.
2. No hole and no band of sky at the near join in any view: distant terrain shows under the
   outer ring of columns, where near terrain builds no cube first, as it did under the box.
3. While near terrain is still meshing after each teleport, the log's count of meshed columns
   rises and distant terrain is drawn under the rest: recorded from the log between a
   teleport and its capture (tiles drawn falling as columns are meshed).
4. Near terrain within 144 blocks agrees with the fifth run's frame of the same view, where
   there is one (`ground_west`, `above_west`, `coast_join`).
5. Crowns: distant crowns from above within a tenth of near crowns' color (the fifth run:
   0.84; the fourth: 1.45).
6. Between levels: no line where one level stops, in `above_west` and `coast_join`; in a
   band, a fine grain of the two levels and no gap.
7. Tiles: stored equal to wanted, with about a fifth more wanted at levels 1 and up than the
   fifth run's 658 and 676; failed 0, refused 0; arena and GPU time beside the fifth run's
   35.6 MiB and 2.0 to 2.4 ms.
8. `ground_join`: looked at and described: whether trunks and crowns just past near terrain
   show their images, and whether the join can be found.

**Pass, run 2:**

9. Each level's color covers its ring; in each band the two colors are mixed by the pattern
   and shade from one to the other across it; no pixel of sky inside the outermost ring.
10. The bands lie where expected: one coarser tile inside each ring's inner edge.
11. Near terrain is as in run 1.

**Still not covered by this run:** a tile arriving in view (stills are captured after a
settle), anything in motion, the pool's threads when a world is left, and a short view
distance.

### 15.1 What it showed

Both tours ran to the end with no error, on that build.

| | Result |
|---|---|
| 1 | Pass. The log names the coverage map and the crossfade |
| 2 | Pass: no hole and no band of sky at the near join in any view |
| 3 | Meshed columns rise after a teleport (the coast: 0, 355, 529 of 625; `ground_join`: 264, 284, 562). The tiles drawn beside them were not read off |
| 4 | Pass: the rows near terrain fills are identical to the fifth run's in `ground_west` and `above_west`. In `coast_join` near water differs by about 1.5 of 255 on a sixth to a quarter of its pixels; not traced |
| 5 | Pass, once measured rightly: 0.94 of near crowns' brightness where images show (the fifth run: 0.88) and 0.92 beyond. See below |
| 6 | Pass by eye in `above_west` and `coast_join` |
| 7 | Pass: 764 to 788 tiles wanted and stored (the fifth run: 658 and 676), failed 0, refused 0. Arena 42.4 MiB (35.6); GPU 2.6 ms mean, 3.1 at most (2.0 to 2.4); 386 tiles and 1.9 million faces in 3 draws |
| 8 | The join cannot be found by eye; trunks and crowns go on past near terrain. At 4 to 5 pixels a block an image cannot be told from a flat color |
| 9 | Pass: levels 0 to 4 in order up the frame, each pair mixed by the pattern across its band; sky-colored pixels inside the leveled ground 0.00 to 0.05 % |
| 10 | In part: every band is there and in order; that each lies one coarser tile inside its ring's edge was not measured |
| 11 | Not a test: in the level view the shared fog is off, so near terrain stands in the game's own fog, 144 to 192 blocks, and fades out before level 0 begins |

At rest the coverage map read 529 of 625 columns meshed and 96 waiting, the 96 being its outer
ring, where near terrain builds no cube first; after a short move, 562 and 63.

**Crowns.** The first measure gave 0.88 and 0.86, and 0.83 for the fifth run. It counted every
dark green pixel as crown, and near terrain's rows hold small blue-green plants that distant
terrain does not draw, which are brighter than leaves. With those left out (blue below red)
the figures are 0.94 and 0.92, and 0.88 for the fifth run, so the filled leaf images moved the
band where they show from 0.88 to 0.94. What is left is not a color:

- A distant crown's pixels are three colors and no others in number: (55, 64, 39), and 0.8 and
  0.6 of it. Those are the top face and the two shades the game gives side faces, which near
  terrain gives too. The top color is near crowns' commonest, (56, 64, 38) and (54, 63, 38).
  So the far color is right, and corner occlusion, which would show as steps of 0.08, is not
  what darkens them.
- Farther crowns are seen at a flatter angle and show more of their sides: the darkest class
  is 26 % of near crown pixels, 37 % where images show and 45 % beyond. The view looks west,
  at east faces, which have the darker of the two shades.
- Grass, as a control: (108.5, 103.8, 48.3) near against (109.3, 104.5, 48.8) and
  (109.2, 104.8, 50.4) distant, so the light on top faces and the biome's tint agree.

Nothing was changed. Seen beside it and not looked into: distant trunks under a crown are
nearly black where near trunks are brown, which would be the sky light the preview gives
under leaves.

**Seen in the level view at the coast.** With the coverage map, distant sea bed shows through
near water over a wide area, entered from some 50 blocks out. In a column near terrain has
meshed, a distant fragment within the heights of its cubes is discarded (there, Y -80 to 288),
so what shows is in columns it has not meshed, 176 blocks out and farther, or below Y -80.
It is the first. Riven's own sampler gives the bed along the view's line (north-east from the
camera, in the 32 km layout): a shelf from Y 54 under the camera to 41 at 120 blocks, then a
drop to 20 at 158 blocks, -7 at 182 and -45 by 290, never near -80. A line of sight steeper
than about 27 degrees below level meets the shelf, which near terrain draws; a flatter one
passes over the shelf's edge and comes down on the deep bed 180 to 400 blocks out, beyond near
terrain. In the frame the edge between the two lies at about 28 degrees. So near terrain's bed
is not missing and nothing lies below its cubes: the ground past it is completed. In the normal look that area is lighter
by about 2 of 255 (37, 52, 173 against 35, 49, 170), which makes it a candidate for the
lighter patches in near water; that it is their cause is not shown.

## 16. Plan: the shaded path

Not built. How distant terrain comes to be shaded with near terrain, by what section 14.4
decided. It names what distant terrain changes, what it waits for from near terrain, and the
order.

### 16.1 What exists and what does not, 2026-11-16

In this branch, with near terrain merged:

| Needed | In the tree | |
|---|---|---|
| `TerrainHook.shadingTargets()`: the framebuffer, its size, a generation | No | Near terrain has its targets and their program written and not committed |
| The material table: a class in core, 8 bytes a state, published by the host | No | Likewise. Near terrain numbers a state by its registry number, `Block.BLOCK_STATE_IDS` (`StateNumbers`), for its light scene already (`CubeMesher`) |
| A place in the frame for "distant opaque" between near cut-out and shading | No | Distant terrain is drawn from a Mixin before the first draw of entities; the frame graph has no stage for it |
| The opaque color and depth under translucents, for water | No | With the targets |
| A published frame index, for the pattern | No | The shader's history targets define it |
| A place to publish the farthest distance drawn | No | `TerrainHook` publishes the light's depth, the light scene and the coverage map; nothing of distant terrain |
| The pattern both terrains share | Yes | `FadePattern` |
| The coverage map | Yes | `TerrainHook.coverage()` |

So everything below but 16.2 waits on near terrain's commit of its targets and table. Their
names may differ when they come; what is fixed is section 14.3's encodings.

### 16.2 Materials: what the face record and the tile must gain

**The record does not change.** Its 13 bits of material stay distant terrain's own index,
numbered as states are met, 8,192 at most; a world's preview has met about 300. A state
number is 16 bits and does not fit, and it need not: the index leads to it.

**The material's entry gains a word.** Today two words a material: top and side, each a
color, a tint and a cover. A third holds the state number, the registry's 20-bit `Block.BLOCK_STATE_IDS` number,
the number near terrain's table is indexed by. In the vertex stage a face reads its entry,
takes the state number, and passes it on flat; the fragment stage reads the shared table by
it for roughness, reflectance, subsurface, emission, the conductor flag and the kind. The
color, tint and cover stay distant terrain's own, since the shared table has no flat colors
and no far-leaf color.

**The tile does not change.** A run is a state already; the preview chooses the state a
coarse cell stands for, by its footprint, and that is the dominant state. A tile holds runs,
tints and faces as now.

**Sky light, occlusion, direction:** in the record already. **Block light:** written as 0.
**Emission:** from the shared table by state, so lava and the like glow with no change to a
tile. Until the table exists there is nothing to read emission from; distant terrain does not
make its own list of bright blocks.

**Water's kind:** from the table by state (100, or what near terrain settles), so the shader
tells water from other translucents by the same value on both sides.

### 16.3 The opaque pass

With the targets present (`shadingTargets()` not null) and the shaded path asked for:

- Drawn after near terrain's cut-out layer and before shading, into near terrain's
  framebuffer: four targets and its reversed float depth. Never cleared by distant terrain;
  depth test greater or equal against what near terrain wrote; the fixed-function alpha test
  off; blending off.
- The opaque and leaf layers only. Water is not written here.
- The fragment stage's last step changes and nothing before it: where the forward path
  multiplies the surface by its light and mixes in the fog, the shaded path writes
  - A: the face's direction as a world normal, n * 0.5 + 0.5; roughness from the table;
  - B: sky light as light / 15; emission from the table; block light 0; the class 0.375;
  - C: the square root of linear albedo, the albedo being the image or flat color with the
    biome's tint, converted from stored values as near terrain converts; the conductor flag;
  - D: reflectance and subsurface from the table (a conductor: its albedo); occlusion as
    1 - 0.08 for each cell that closes the corner in.
  No light, no fog.
- What near terrain covers is left out as on the forward path, by the coverage map, and the
  crossfade between levels and the fade at the near join run as there: a discard is a
  discard in either path.
- The far distance stays raised for the pass (section 8), so the targets' depth holds distant
  terrain at its true depth.

The forward path stays, for when the targets are absent, and is what the runs so far drew.

### 16.4 Water

After shading, with near terrain's translucents, forward, reading the opaque color and depth:
distant water gives the shader a flat upward normal, the biome's water tint apart from any
image, sky light at the surface, cover, depth, and the kind. It writes no opaque depth. The
order against near water waits until both exist; the box or the coverage map already keeps
them from overlapping except in a fade band.

### 16.5 What distant terrain publishes

- The farthest distance it draws to: the outermost ring that has tiles, `reach << level`, less
  nothing; and the nearer of that and the world's bound where one is set. With a signal, a
  generation that moves, when it changes: the rings' levels are fixed for a session, so in
  practice when a world is joined or its bound is learned. The shader fades to the sky before
  it.
- Whether the shaded path is in use this frame.
- Through `DistantHook`, as near terrain publishes through `TerrainHook`.

### 16.6 Order of commits

Those marked (wait) need near terrain's targets and table in this branch first. The first three
are built and not yet run in a game; none changes what the forward path draws.

1. Built. The material entry's third word, the state number, filled and unused
   (`MaterialTable.ENTRY_WORDS`, `put`). The top and side words are packed as before, which
   `MaterialTableTest` pins beside the layout.
2. Built. `DistantHook.farthest()` and `farthestGeneration()`: the reach of the highest ring
   that has tiles, or the distance to the world's far edge where a bound is set and that is
   nearer, along an axis (`Rings.drawnTo`, tested with a bound and without). The ring's
   square is moved to even tile positions, so its edges lie within one of its tiles of that.
3. Built. The fragment stage's last step is its own text (`FORWARD_OUTPUT` in
   `DistantProgram`): `finish`, the surface times the face's light and then the fog, and
   `finishFlat` for a debug color. The targets path will be a second such text. Checked
   without a game: the vertex stage's text is unchanged, and the fragment stage holds the
   same statements in the same order within `finish`, with only the two functions' wrappers
   and their calls added. Its frames are still to be compared with a run's.
4. (wait) Read the shared table by state number in place of nothing: roughness and the rest.
5. (wait) The opaque pass into near terrain's targets at the place the frame gives it, with
   the encodings of 16.3. Checked first by reading the targets back at a known pixel over
   distant ground: normal, sky light, albedo.
6. (wait) Water after shading, as inputs.
7. (wait) The near join's fade on both sides, with near terrain's half behind its switch.
8. The pattern's frame from the published frame index, once there is one.

### 16.7 What near terrain exposes now, and what it does not yet

In this branch since near terrain's merge: `TerrainHook.shadingTargets()` (the
framebuffer, four textures, the depth, their size, a generation that moves each frame they are
drawn), `TerrainHook.materials()` (the table, eight bytes a state) and
`TerrainHook.material(state)` (a state's number, filling its row). Its contract is
[ARCHITECTURE.md](ARCHITECTURE.md), section 6.6, which is the authority for the targets'
layout; where 16.3 differed it is corrected here:

- B is sky light in red, emission in green, block light in blue; alpha 0.375.
- D for a surface that is not a metal is reflectance in red and subsurface in green, blue 0;
  for a metal its linear albedo. Its alpha is occlusion.
- Albedo is made linear by the exact sRGB curve before its square root is taken.

Not there yet: a stage in the frame for distant opaque terrain (it is drawn from the Mixin
that draws the forward pass, which runs after near terrain's last cutout layer); the opaque
color and depth under translucent surfaces; a frame index.

### 16.8 Built: the opaque pass into the targets

Behind `quadrature.distant.shaded`, off by default; not run in a game.

After the forward draw, in every world pass in which near terrain drew the targets
(`ShadedGate`: its count of passes, `TerrainHook.frame()`, equals the targets' `drawnFrame()`),
the opaque and leaf layers are drawn again through the published
framebuffer: its viewport, the alpha test and blending off, nothing cleared, the depth test as
the frame has it, which with reversed depth is nearer-or-equal against near terrain's own
depth; the framebuffer, the viewport and those two states are put back. The faces, the
coverage rule, the fades and the surface are the forward pass's; only the fragment stage's
last step differs (`TARGETS_OUTPUT` for `FORWARD_OUTPUT`):

- A: the face's direction as a world normal; roughness from the table.
- B: the face's sky light over 15, emission from the table, block light 0, 0.375.
- C: the square root of the linear albedo, which is the image or flat color with the biome's
  tint; 1 for a conductor.
- D: reflectance and subsurface from the table, or the linear albedo for a conductor; alpha,
  occlusion on the game's scale, which near terrain writes: 1 open, 0.2 less for each closed
  neighbor of a corner, 0.4 where both edge neighbors are closed. At a coarse level the
  darkening is divided by the cell's size: the mean over the cell of what the blocks along
  its edge would have had, not a deeper value.
- Crowns (`quadrature.distant.shaded.leaves`, default `far`): C holds the far color the
  forward path draws, with occlusion as for any block, which is what near terrain's leaves
  write at a distance: their images are read from smaller copies that average the gaps in.
  `plain` writes the leaves' own albedo, the far color in light over the share of the image
  that is leaf, and multiplies D's alpha by 0.8 for the gaps. The ninth run measured `plain`
  three times brighter than near crowns in albedo (0.155 against 0.052 in green) and 0.80
  against 0.94 in occlusion, so `far` is the default. With `far` the run after it measured
  albedo equal across the join, (0.040, 0.053, 0.021) against (0.039, 0.052, 0.020), and
  occlusion 0.999 against near terrain's 0.936: near crowns' tops are open on 57 % of their
  pixels and closed in by other leaves on the rest, which the game's occlusion shows and this
  mesher's, counting opaque cells only, does not. So in `far` a crown's occlusion is
  multiplied by that mean, 0.936, in the targets only. A per-corner value for leaves over
  leaves would need a place in the face record. Both sides are to go to `plain` when
  near terrain's images keep a leaf's color in their smaller copies; that waits on near
  terrain.

**Settled since, by near terrain and the shader thread:**

- The targets' generation counts how often they were made anew and is no sign of a frame.
  The first version of this pass waited for it to move; the second drew whenever the targets
  stood. Near terrain now publishes the pass the targets were drawn in beside its count of
  passes, and the pass draws when they are equal, which `ShadedGateTest` holds: pass after
  pass with the generation unchanged, and not in a pass the targets were not drawn in.
- The material table is read from near terrain's own storage buffer
  (`TerrainHook.materialsBuffer()`), asked for after distant terrain's materials have had
  their rows filled; where it is 0 the pass is skipped. Distant terrain keeps no copy and
  reads no list of kinds: a state's row is near terrain's to fill.
- The pattern's frame. On the shaded path the fades between levels and of arriving tiles take
  near terrain's count of passes, since a later stage accumulates over frames; on the forward
  path they take 0. The near join's band takes 0 on both paths, because near terrain's half
  of it does, and the two halves must use one pattern.
- Occlusion and leaves as above.
- Sky light by column is accepted: open ground is exactly 15 and under a canopy it falls one a
  block of leaves, which `RunMesherTest` holds (a flat top at 15; 15 less 3 under three blocks
  of leaves).
- A pixel in a fade carries one surface whole in all four targets and depth.
- Block light 0 and no distant water are accepted for now.

**Images of the targets.** `quadrature.distant.shaded.image=true` writes the four targets,
their alphas and the depth as images beside each travel capture, after this pass
(`TargetImages`). Near terrain's own images are written before distant terrain draws and show
near terrain alone.

**The ninth run, planned:** at noon, a view across the near join from above and one from the
ground, each with the targets written, with crowns `plain` and again with `far`; read from
them that a surface has the same albedo, normal, sky light and occlusion just inside and just
outside near terrain, which is the shader thread's test.

### 16.9 The pass as a writer of near terrain's targets

**Registered.** The pass is a writer of near terrain's targets
(`TerrainHook.addTargetWriter`): near terrain calls it after its cutout layer has written the
targets and before its shading stage reads them, stage on or off, in every world pass in
which the targets were drawn. Distant terrain registers it while the shaded path is on and a
terrain preview is attached, and takes it off when the preview goes. Between near terrain
the commit that moved the stage in front of entities, and this registration the pass wrote
after the stage had read the targets: no run from a jar of that span with the stage on is to
be read for distant terrain.

**A pass has two places now.** The writer, where near terrain calls it, and the Mixin's place
at the first draw of entities, where the forward layers and the water are drawn. The pass's
preparation (the view, the tiles that finished, the selection, the frame's list) is done
once, by whichever place the pass reaches first: the writer in a pass whose targets were
drawn, the Mixin's place otherwise. The view is near terrain's own where it has one
(`TerrainHook.mainView()`: the projection and model-view read when its first opaque layer
began and the origin they are relative to), and the driver's matrices with the viewer's
interpolated place only where own terrain is off. Inside the writer's call the pass gives
`TerrainHook.targetsEdge(DistantHook.nearestEdge())` (16.10), also in a pass in which it
drew nothing yet, since the value is the selection's.

**The contract.** `TerrainHook.addTargetWriter(Runnable)` and `removeTargetWriter(Runnable)`: writers are
called on the client thread in the order registered, once in every world pass in which the
targets were drawn, after its cutout layer wrote them and before the stage reads them,
stage on or off. On entry only documented state is promised; on return the writer has put
back what it changed.

**What near terrain says of the call:**

- `TerrainHook.mainView()` is this frame's at the call: it is filled when the frame's first
  opaque layer begins, and writers are called after terrain's layers, in front of entities.
- On entry, from its source: the game's framebuffer bound and the viewport the window's; no
  program and no vertex array; array and element buffers none; sampler objects on units 0
  and 1 none; shader storage points 0 to 3 unbound. From the game's sequence, to be
  confirmed by the state audit: depth test on, depth written, depth function
  greater-or-equal under reversed depth; culling on; blending off; alpha test on. A writer
  therefore sets what it needs and counts on none of it.
- A writer added or removed from inside a call takes effect from the next pass.
- The state audit lists each writer as a stretch of its own, so what one leaves changed is
  listed under it.
- After the writers nothing of near terrain's trusts a binding.
- `TerrainHook.targetsEdge(float)`, called from inside a writer: how far the targets hold
  terrain without an edge (16.10), for that pass only; the largest of several writers'
  stands, and near terrain's own edge where none is given.

**The pass.** It is one piece, `Distant.writeTargets`, held as a `Runnable`. It asks the gate and the material table itself, binds the
targets' framebuffer for drawing, sets the viewport to their size and every switch it
depends on, draws, and puts back what it touched. What it sets and does not merely find:
depth test on, nearer-or-equal (greater-or-equal in reversed depth), depth written, alpha
test off, blending off; the draw turns face culling off.

**Its whole footprint,** all of it read before the pass and written back after where it
reads differently (`WriterState`, through `StateGuard`):

| State | What the pass does with it |
|---|---|
| Draw framebuffer binding | Binds near terrain's targets |
| Read framebuffer binding | Not used; the draw's leaving binds the game's framebuffer to both |
| Viewport | The targets' size |
| Depth test, depth function, depth mask | On, nearer-or-equal, written |
| Blending, alpha test, face culling | Off |
| Program | The targets' program |
| Vertex array | Distant terrain's own, which has no attributes |
| Element buffer and array buffer bindings | Not used; the draw's leaving sets both to none |
| Draw-indirect buffer binding | The frame's commands |
| Shader storage points 0 to 4, and the general binding | 0 the frame's tile records, 1 each arena page in turn, 2 distant terrain's materials, 3 biome tints, 4 near terrain's material table |
| Texture unit 6, 2D | The cover map, an 8-bit unsigned integer texture |
| Texture unit 7, 2D array | The materials' images |
| Sampler objects on units 0 and 1 | Not used; the draw's leaving sets both to none |
| Pack and unpack alignment | Not used; the draw's leaving sets both to 4 |
| Active texture unit | Not changed: textures are bound by unit directly |

It binds no uniform buffer, no transform feedback, no image unit and no atomic counter; it
changes no color mask, stencil, scissor, polygon offset or draw-buffer list, and so draws
with those as found. It writes two buffers of its own by name each call (commands and
records) and uniforms of its own program. Blend functions are read and set only by the water
layer, which this pass does not draw.

Before this the pass put back the framebuffer, the viewport, the alpha test and blending
only. It left the program, vertex array, array and element buffers and samplers 0 and 1 at
none and the alignments at 4, which is what the frame's state envelope asks of a stage
drawing where the game expects its own state; it left storage points 0 to 4, the general
storage binding and the indirect binding at none, and units 6 and 7 bound; and it took the
depth test, function and mask as it found them.

**What a test holds, and what it cannot.** `StateGuardTest` holds the rule over state made
of numbers: every listed slot reads afterwards as found, only changed ones are written, in
the list's order where one write disturbs another, and a slot not listed is not touched.
There is no recording stand-in for the driver in this tree, so nothing offline shows that
each slot reads and writes the driver's state it names, or that the list is complete. The
frame's state audit (`-Dquadrature.stateAudit=true`) reads state at stage boundaries, but in
a window of 120 frames that begins 240 frames after a world is joined, which on a cold
client is before any tile is stored: it does not see this pass draw. So the pass has a check
of its own, `-Dquadrature.distant.writerAudit=true` (`WriterAudit`): the first three times it
draws, a list of state made apart from the pass's own and wider than it (bindings on every
storage and uniform point to 7 and every texture unit to 9, the blend functions, masks,
tests and stacks, 80-odd items) is read just before and just after, and whatever reads
differently is logged, with the state found on entry once.

**The forward layers go first.** Near terrain draws its forward color into the game's
framebuffer and the same layers into the targets; where the stage is shown it then writes its
result over the whole picture, color alone, and the game's depth stays as terrain left it.
Distant terrain does the same: in a pass in which near terrain calls the writer, the forward
opaque and leaf layers are drawn in that call, into the framebuffer bound on entry and under
the same guard of state, and then the targets. The stage's result covers their color and
their depth stays for entities, translucents and the water. In a pass without a writer's
call (the shaded path off, or no targets made) they are drawn at the Mixin's place as
before. Water on the shaded path stays at the Mixin's place, after the stage and out of the
depth (21.2), since the stage does not shade it.

The first build of the registration drew the forward layers at the Mixin's place in every
pass, on the belief that the stage's result would cover them. It is the other way round: the
stage runs when the game enters its entities section and the Mixin's place is the first draw
of entities, after it. The twelfth run showed it: with the stage shown, near ground was lit
by the stage and distant ground was the forward picture, identical on every pixel to the
run with the stage off.

**The twelfth run.** The arrival tour twice on one instance, with the writer registered: the
stage off, then near terrain's stage on and shown. Neither had an error. In both the audit
read 94 items before and after each of the first three passes and found none changed, and
the targets were drawn into in every summary after the first tile. With the stage off the
picture was the eleventh run's but for the fog's nearer end. With it shown the targets held
distant terrain (albedo alike near and far) and the picture showed the fault above. Whole
frames came 66 and 67 s after the joins, 22 s after the jump of 2 km and a little over 2 s
after the steps. Distant terrain took 2.0 ms of GPU time forward and 2.3 ms in the writers'
stretch; the stage's own passes 0.28 ms.

**The thirteenth run, with the forward layers in front of the stage.** The same two runs on
a fresh instance. Neither had an error, and the audit, which now brackets the forward draw
too, again found none of 94 items changed in each of the first three passes. In every
summary after the first tile the forward layers were drawn in the writer's call; the game's
fog there and in front of entities read the same (on, linear, 384 to 20,480 blocks). With
the stage off the far-jump view is the twelfth run's on every pixel of sky and distant
ground. With the stage shown distant ground is lit by the stage as near ground is: the rows
that were the forward picture in the twelfth run now differ from the stage-off run on every
pixel. Distant water is still the forward draw's, unlit by the stage (21.1). The forward
step took 2.0 ms of GPU time as before; the writers' stretch, which now holds it and the
pass into the targets, 4.3 ms; the stage's passes 0.28 ms. Whole frames 64 to 69 s after
the joins, 21 to 22 s after the jump, 2.1 to 2.8 s after the steps.

**Emission.** Target B's green is near terrain's rule in near terrain's own text
(`KindEmission.GLSL`, included in the targets step as near terrain's stage includes it):
from the surface's kind, byte 5 of its row in near terrain's material table, and the linear
albedo this pass writes to C. The row's byte 3 is not read. The rule's worked values are
held by near terrain's `KindEmissionTest` against the Java twin; distant terrain has no copy
of its own to drift. Before this the pass wrote byte 3, which after near terrain's change
to the rule made the two sides differ at the join for every block that gives light.
No run can show the rule on distant terrain yet: Riven's preview gives stone where native
cubes hold lava, since the preview carries no emitting blocks, and a block placed in the
world is not in the preview. Until the preview carries emitters every distant face has a
kind that gives no light and B's green is 0, as it was in the twelfth run on both sides of a
desert without a lamp.

**The eleventh run, the writer alone.** Before the registration, with the stage off: the
arrival tour with the shaded path on, the frame tail and the writer's audit. The audit read
94 items before and after each of the first three drawing passes and found none left
changed. The whole frame came 117.5 s after a cold join, past the last fixed delay of 60 s,
21.6 s after a jump of 2 km, and 2.3 and 2.1 s after steps of 32 blocks. No error; distant
terrain 1.93 ms of GPU time a frame.

### 16.10 The far edge

**Where it is.** A level's square is centered on the nearest even boundary of its tiles to
the viewer (`Rings.squareStart`), not on the viewer, so that boundary is up to one tile from
the viewer on each axis and the square's sides are between the level's reach less a tile and
the reach plus a tile away. For the outermost of 7 levels at a reach of 384 that is 24,576
blocks give or take 4,096: the nearest side can be at 20,480, five sixths of the reach, at
any reach and number of levels.

**What is published.**

- `DistantHook.farthest()`, as before: the reach of the outermost level that has tiles, or
  the distance to the world's farthest side where that is nearer, along x or z. The nominal
  distance: sides lie within a tile of it.
- `DistantHook.nearestEdge()`: the smallest of the distances along x or z from the viewer to
  the four sides of the outermost selected level's square (`FarEdge.distance`). It moves with
  the viewer from pass to pass, between the reach less a tile and the reach, without a jump,
  and is a value of the pass with no generation. A fade into the sky complete by here hides
  the edge. This is the number the target writer is to hand to near terrain for the stage
  (`TerrainHook.targetsEdge`, not yet in this tree and not called).

**Two choices in it.**

- *Of the selection, not of what is stored.* While the outermost level arrives its edge is
  ragged by whole tiles, and a kept tile stands in only where one was stored. The value does
  not shrink to the next level in for that: the stage's fade then lies over sky where tiles
  are missing, which shows nothing wrong, where a value that followed arrival would move the
  fade inward and out again as levels fill.
- *The world's bound is not an edge.* A side of the square at or beyond the world's bound is
  left out, and where all four are the world's the value is the distance to the farthest of
  them. Nothing lies beyond the bound to hide, and with the bound counted a viewer standing
  beside it would have the whole world faded away from a few blocks on.

**The forward path's fog** was complete at the nominal distance, so a side nearer than that
showed through fog not yet complete (83 % at five sixths). `quadrature.distant.fogEnd` now
defaults to `FarEdge.least`, the reach less a tile, 20,480: complete before any side for any
viewer in a world without bounds. The forward picture changes a little in the far distance:
fog is denser everywhere beyond 384 blocks by the ratio of the two spans, and the last
4,096 blocks of the nominal reach are wholly fog. The shaded path writes no fog and is not
changed.

## 17. A tour of distant terrain in travel

Run once, 2026-11-16 (17.1). Every run so far captured stills after a settle, which never show a tile
arriving, its fade over 24 frames, the coverage map handing columns over, or a ring moving.

**What the lab's tools do today.** A tour is a list of views; the launcher teleports to each
and waits for the client to say it captured one. The capture is made by Riven's client, once
a view, when the player has stood still for the instance's settle time (`--capture-ticks` at
prepare, 100 ticks at least, one value for the whole instance) at a place more than 8 blocks
from the last capture. There is no capture before the settle and no settle time for one view.
None of that is changed.

**What is added, in this mod and its own runner only.**
`-Dquadrature.distant.travelCapture=500,2000,5000,12000` (`TravelCapture`): each time the
viewer jumps more than 8 blocks, a frame is saved at every listed delay after the jump, at the
end of that frame's world pass, as `travel-<jump>-<delay>ms.png` in the game's
screenshots, and the log's summary (tiles stored by level, the coverage map's counts) is
written beside each. The first frame of a world is jump 0. The launcher's own teleports are
the jumps, so a tour needs nothing more; where it lowers the player in steps each step is a
jump of its own, and the log says where each jump went. The runner copies those frames beside
the tour's.

**When a place is whole.** One more frame a jump is taken off the clock, the first in which
the place is whole, as `travel-<jump>-whole-<ms>ms.png`, the number being the time since the
jump. Whole (`Travel.whole`) is three things at once:

- The cube source calls its view settled, `ICubeSource.settled(20)`. By Cubature's source that
  is: `quietTicks()` is 20 or more, meaning that for the last 20 client ticks no cube arrived,
  left or changed (blocks, light or biomes, a neighbor's included), the held box did not
  change, and no client light work was left queued at a tick's end; and, where the server
  states a held box, `heldBoxSent()`, meaning the server has said it sent every cube of that
  box. It says nothing of light the server computes after sending a cube, of entities, or of
  anything a renderer has built.
- The held box is this place's: its center within a cube of the viewer's on each axis. The
  center is where the server last moved the player, so in the first ticks after a jump the
  old place's box can still read as settled.
- Every tile the selection wants is stored and none is being built, which the cube source
  cannot know.

Near terrain's meshing is not asked: a place can be whole here with near columns still to
mesh, and the coverage map's counts in the summary beside the frame say how many.

The fixed delays stay, and the last of them is the ceiling: a tour is written to wait that
long at a view, and where a place was not whole by then the log says so. The whole frame is
still taken later if the viewer stays. The lab's own settle before its still captures is the
launcher's, a count of ticks fixed when an instance is prepared, and is not changed by this;
the time in a whole frame's name is what that count can be judged against.

**The tour**, `tools/tours/distant-travel-2485331.json`, on an instance prepared with the
launcher's least settle, 400 ticks, so that all four delays fall before the settled capture:

1. `arrive_ground`: the join, at the place of `ground_west`. Nothing is stored yet.
2. `arrive_above`: 2 km east and 160 high, looking west and down. Near terrain and every
   ring begin again: tiles arriving coarsest first, near columns handed over by the map.
3. `step_1` to `step_6`: 32 blocks west each time from there, same height and view. Ring 0's
   square moves by 128 blocks at a time, so in 192 blocks it moves at least once: tiles enter
   at one edge and fade in, and the band between levels 0 and 1 moves across fixed ground.

**To look for.** At 0.5 s: sky where nothing is stored, or coarse levels only, and no hole
inside near terrain's columns as they are meshed. At 2 s and 5 s: finer levels filling in from
the middle outward; a tile newly stored showing as a grain of the pattern and not popping.
After a step: no line where the band between two levels moved, and no tile kept past its ring
left over a finer one. The same tour in the level view shows which level each pixel is.

**Not covered still:** continuous motion, which needs a flight and a video or a run of frames
a tick apart.

**The arrival tour,** `tools/tours/distant-arrival-2485331.json`, made after the seventh run
(17.1) for an instance that settles 3,000 ticks, two and a half minutes, at each view, with
delays of 0.5, 2, 5, 12, 30 and 60 seconds: a cold join seen from 160 blocks up, so the whole
fill of the rings is caught from nothing; then, with everything stored, a jump of 2 km at the
same height, which is the jump the first tour made too early; then two steps of 32 blocks.
All four views keep one height, so the launcher makes one teleport a view.

### 17.1 The seventh run

Two runs under one lease on that build, neither with an error: the travel tour, and
the sixth run's still tour on a twin instance with the long settle, for comparison.

**The still tour against the sixth run.** Every row that should not change is identical in
`ground_west`, `ground_join` and `above_west`; in `coast_join` only near water differs, by
about 1 of 255, as between earlier runs. What changed is what the light under a branch was
meant to change: in `above_west` 2,637 pixels of distant terrain, every one darker than 30
before and none darker after; pixels darker than 22 in distant rows fell from 2,120 to 110,
and grass at a fifth of its color from 476 to 2. So the entry's third word, the published far
distance and the split of the fragment stage's last step left the forward look as it was.
788 tiles of 788, arena 42.4 MiB, GPU 2.63 ms mean.

**The travel tour.** Seconds after distant terrain's first frame in the world:

| When | Stored of 764 | Levels | Columns meshed of 625 | The frame |
|---|---|---|---|---|
| 0.5 to 24 | 0 | none | 474 to 529; 0 to 529 after the far jump | Near terrain and sky |
| 31 | 4 | 6 | 529 | A strip of far land on a dark slab |
| 92 | 92 | 6 whole, 5 half | 552 | A tall dark wall across the view |
| 100 | 284 | 6 to 4 whole, 3 in part | 507 | Land at the horizon, a dark wall under it down to near terrain |
| 112 | 557 | 6 to 2 whole, 1 half | 552 | Whole but for a dark gap past near terrain and a pit at one side |
| 121 | 709 | 1 whole, 0 in part | 506 | Whole from this view |
| 125 | 764 | all | 552 | Whole |

- **A view is whole about 125 seconds after a join.** The first tile takes 30 seconds and
  level 6 alone 90; levels 5 to 0 then come in 35. Level 0, nearest the viewer, is last.
- **After a step of 32 blocks** with everything stored, the frame half a second later is
  whole. Near terrain's columns are handed over within 2 seconds: 506 meshed at half a
  second, 552 at 2.
- **The tour's fault.** Its far jump came 9 seconds after the join, before any tile was
  stored, so the time to a whole view after a jump was not measured apart from the join's.
  A travel tour must stand until all is stored before it jumps.
- **Not seen because not captured:** a tile's fade over 24 frames, and whatever near
  terrain's map interval of 20 frames leaves at the trailing edge; the delays are seconds.

**A defect: skirts show while finer levels are missing.** A tile's skirt faces have no material
and no light and are meant to be hidden by the tile beside them. Inside a ring's hole the
tiles beside them are the finer level's, and until those are stored the skirts on the hole's
sides are in plain view: a dark wall from the surface to the world's floor, from about 30 to
120 seconds after a join. Open: how to close it. A skirt in the ground's color would only
make the wall less strange. What is wanted is no open hole: a coarser tile drawn over ground
whose finer tiles are not stored yet, giving way to them as they arrive, which the crossfade's
partner flags already describe for the band.

### 17.2 The eighth run

Two runs under one lease on that build, on one Cubature build on both sides, which
joined and ran: the arrival tour, and the same in the level view on a twin instance. No error
in the first; in the second one line from Netty's leak detector on the client's network
thread at the join, not from this mod.

**Cold join**, seconds after distant terrain's first frame, from the log's lines 5 seconds
apart, beside the seventh run and the measurement without a game (section 19):

| | Eighth run | Seventh run | Without a game |
|---|---|---|---|
| First tile | about 35 | about 31 | 19 |
| Coarse cover: the coarsest level's 12 fill tiles | 55 | none | 34 |
| Level 0 whole | 65 | 121 to 125 | 46 |
| Levels 1 to 4 whole | 80, 85, 90, 90 | | 56 to 68 |
| All | 130 | 125 | 107 |

Cubature's pool gave 2 threads at once for the first 50 seconds and 4 after, which with the
game's own loading is the difference from the measurement.

**After a jump of 2 km** with everything stored: 316 tiles of the old place still applied half
a second later; level 0 whole within 12 seconds, all within 30. After a step of 32 blocks:
whole within 2 seconds.

**No wall and no hole** in any frame. At 60 seconds after the join: near terrain, level 0
about it, coarse ground to the horizon. Half a second after the jump, with none of near
terrain's columns meshed, coarse ground under the whole view.

**Cost.** GPU 2.3 to 2.6 ms mean at rest, as before the cover's lookup; 4.3 for a moment 12
seconds after the jump, with 408 tiles of the old place kept and 647 drawn. 764 tiles at
rest, arena 40 MiB. Fill tiles let go: 12 after the join, 56 by the end, most of them tiles
of the old place that lay inside a hole at the new one.

**Still drawn twice:** tiles kept past their ring. Five seconds after the jump the level view
shows several levels' colors mixed on far ground, kept tiles over what replaces them, for up
to 30 seconds. Not seen as a fault in the normal look.

### 17.3 The ninth run: the targets for shading

Three tours on that build and the same Cubature build, with near terrain's targets on
(`quadrature.faces`, `quadrature.gbuffer`): the near join from the ground and from above with
the shaded pass on and the targets written as images, crowns `plain`, then a far jump; the
join views again with crowns `far`; and the same with the shaded pass off, as a control. No
error in any.

**The targets hold distant terrain.** They were not refused, the pass drew into them from the
first stored tile, class alpha is 0.376 on every written pixel near and distant, and depth is
above 0 wherever something was written and 0 elsewhere.

**Just inside and just outside the join**, from above, 120 seconds after arriving (albedo is
C squared):

| Surface | Side | Albedo | Normal | Roughness | Sky | Occlusion |
|---|---|---|---|---|---|---|
| Grass, tops | near | 0.156, 0.143, 0.031 | up | 0.851 | 0.995 | 0.992 |
| Grass, tops | distant | 0.158, 0.143, 0.032 | up | 0.851 | 0.995 | 0.990 |
| Crowns, tops | near | 0.039, 0.052, 0.020 | up | 0.851 | 0.995 | 0.936 |
| Crowns, tops, `far` | distant | 0.040, 0.053, 0.021 | up | 0.851 | 1.000 | 0.999 |
| Crowns, tops, `plain` | distant | 0.116, 0.155, 0.061 | up | 0.851 | 1.000 | 0.802 |

What followed from it is in 16.8: `far` is the default, and a crown's occlusion takes near
crowns' mean. This view has no sand or stone by the join.

**The player's picture is the same with the pass on.** With it on and with it off, all else
equal, every row of terrain in both views is identical pixel for pixel; the sky's clouds
differ, and 21 pixels where an animal stood.

**Cost.** The pass adds 1.9 ms of GPU time: the frame's stage that holds both passes reads
3.98 ms with it and 2.05 without. Distant terrain's own timer ends before it.

**After the far jump** the forward pass peaked at 2.7 ms mean and 3.3 at most with 380 tiles
kept, where the eighth run reached 4.3 and 4.9: kept tiles now give way place by place. The
level view of that moment was not taken.

**The lease.** Between the first two tours another project's run took the lease in the gap;
the second and third ran as a turn of their own.

### 17.4 The tenth run: kept tiles, and the targets again

Two tours on that build and the same Cubature build, neither with an error: the arrival
tour in the level view, and the join views with the targets written.

**Kept tiles give way.** Half a second, 2, 5, 12 and 30 seconds after the far jump every place
shows one level's color. Where the eighth run showed several mixed on far ground there is the
coarsest level's alone until finer tiles are stored, and a tile kept from the old place shows
only where nothing wanted is shown yet. No hole. The forward pass after the jump read 2.0 to
2.7 ms mean and 3.0 at most but for one reading of 5.1.

**That run arrived slowly,** and not through this code: the cold join was not done when the
jump came at 150 seconds, and all tiles after the jump took 66 seconds where the eighth run
took 30. In both runs Cubature's pool gave one thread at once through the cold phase; in this
one each cold tile took 31 seconds on it where the eighth run's took 17. Near terrain was not
meshing and the frame was not slow. Other work on the machine is the likely cause and is not
shown.

**The targets, with the pass on the drawn-frame gate and near terrain's own table.** From the
first stored tile on, every one of the log's summaries says the pass drew. Grass and crowns
read as in the ninth run on both sides of the join, and a crown's occlusion now 0.937 beside
near terrain's 0.936. Against the ninth run's images of the same view the normal and albedo
targets differ on 0.5 % and 1.7 % of pixels, the size of the bands, where the pattern now
moves with the frame; that it moves from one frame to the next was not captured. The player's
picture is identical to the control's on every row of terrain.

## 18. Arrival: no hole and no wall

Built and tested without a game; not run in one. What the seventh run showed is in 17.1: for
two minutes after a join the ground between near terrain and the coarse levels was sky or the
dark side of a skirt.

### 18.1 The rule

A level's ring has a hole, which is the square of the level below. Until now nothing of that
level was wanted inside the hole, so the ground there was empty until every finer level had
arrived, the finest last.

**Fill tiles.** With `quadrature.distant.fill` on, a level takes its whole square: its ring,
its band, and the tiles inside its hole past the band, 16 a level at a reach of 384
(`Rings.fill`, `Rings.filling`). A fill tile lies over ground the finer levels draw and is
drawn only until they do.

**By place, not by tile.** The finest shown tile over a place draws it (shown: stored, wanted,
meeting the ground beside it (28.3) and past its fading in). A coarser tile draws a place only
where no finer level has a shown tile; the one exception is a band, where a level's band tile
and the shown tile of the next finer level under it are both drawn and fade into each other. A
finer tile is seen as soon as it is shown, and the coarser tile under it goes on drawing the
ground beside it. So tiles may arrive in any order.

The draw decides it for each fragment. Each level has one bit for each tile of its square,
set when the tile is shown (`Cover.masks`: 144 bits a level, 40 words for eight levels, sent
as uniforms with where each square begins). A fragment of level k asks levels k - 1 down to 0
whether a shown tile lies over its place and is discarded at the first that does, unless it is
in its band and the pattern keeps it. The crossfade's finer side asks the same of level k + 1.
The partner flags in a tile's record, which said the same for whole tiles, are no longer used.

The first version of this section gave ground up by quarters of a fill tile and made finer
tiles wait under a quarter not yet given up. That held the invariant but hid a stored level 0
under a level 6 quarter, two kilometers across, until levels 1 to 4 were whole.

`Cover` states the rule for a place and `CoverTest` checks it by enumeration: of the shown
tiles over any place exactly one draws it whole, the finest, and besides it at most the band
tile over it; the bits the draw reads agree with the tiles shown. Four levels from four
cameras with tiles stored one at a time, in both orders; thirty random subsets in bounded and
unbounded worlds; seven levels in the lab's world.

**Letting go, and not building.** A fill tile all of whose ground finer shown tiles draw is of
no use (`Cover.spare`): if stored, its storage is freed (`TileSchedule.retire`); if not yet
built, it is not built (`TileSchedule.next`). Either way it stays wanted and is marked spared,
which holds no other tile back and is asked about again at the next selection. Letting spare
tiles go leaves the same places drawn, which the tests check. In steady travel, where the
finer levels are already stored when a hole moves, fill tiles are neither sampled nor stored.

**Order** (`quadrature.distant.order`, section 19). `meet`, the default: every level together,
nearest first, a tile counted nearer by its side less a level 0 tile's, the coarser first where
two are as near (`Rings.meetFirst`), so the coarser ground a finer tile must meet comes before
it (28.3). Fill tiles are built in their turn where finer tiles do not yet draw their ground. `near`:
the coarsest level's fill tiles, which cover the ground about the viewer out to 8 km, then every
level from the finest, each nearest first, and last the rest of the coarsest; the finer levels'
own fill tiles come after the levels that cover them and are spared. `coarse`: the coarsest
level first.

### 18.2 What it costs

On a cold join in the order `near`, the coarsest level's fill tiles and no others: 16 more
tiles beside 764 (12 in the lab's world from the tour's place). In the arena, those tiles
until the levels under them are whole. In the order `coarse` every level's fill tiles are
built: 96 more, about 5 MiB at the worst moment. In the order `meet`, the default, every
level's fill tiles where finer ones do not yet draw their ground: in the lab's world from the
kept tour's place 1,009 tiles sampled against 929 (28.3).

In the fragment stage: no texture is read. A fragment of level k reads up to k words of the
uniform bits, one for each finer level, and stops at the first that is set; level 0, which
fills most of the near screen, reads one word, for the crossfade's test against level 1. That
replaces two tests of a flag. The GPU time is expected to stay near the 2.6 ms measured, and
is to be read from the next run and not taken from this.

### 18.3 Skirts

A skirt face closes the gap beside a tile of another level. It had no material and no light,
which was the dark wall. It cannot count on being hidden, so it now has the material at its
top and the light the column beside it lets in above it, as the side face over it has
(`RunMesher.skirt`). With fill tiles a hole's sides are covered as soon as that level's fill
tiles are stored, which is before its ring's.

### 18.4 Open

- A place changes hands when the finer tile's fading in ends: while it fades in, the coarser
  tile is still whole under it, so the pattern shows the finer through gaps only where it
  lies nearer the eye.
- Tiles kept past their ring were drawn whole over whatever replaced them, which the eighth
  run's level view showed for up to 30 seconds after a far jump. They now follow the rule too,
  last in line: a kept tile draws a place only where no wanted tile of any level is shown, and
  of two kept tiles over one place, where a band was, the coarser draws (`Cover.keptDraws`,
  `keptHidden`; the fragment stage asks every level's bits for a kept tile). `CoverTest` has
  the jump: the old place's tiles kept, the new place's stored one at a time in both orders,
  every place under any stored tile drawn once and no hole at any step. Run in a game in the
  level view and the normal look (28.3): one level a place and no hole at every delay after a
  jump of 2 km.
- A tile is shown only once the ground beside it is drawn within a level of its own, kept tiles
  included, so that its closed sides do not stand over much coarser ground; a kept tile is let go
  only once what replaces it is shown (28.3, `Meet`). Run in a game after the jump of 2 km: sides of
  drawn tiles two levels apart, 25 to 86 from 5 to 12 s without the rule, are 0 but 1 to 10 at 8 to
  12 s, nearly all of tiles nothing else could stand in for.
- A coarse tile not yet shown waits while kept ground finer than it under it awaits the finer tiles wanted there, so
  that kept ground does not turn coarser and back (28.3, `Meet`): after the jump of 2 km, 256 places of 64 blocks
  popped so before, none since, and level 0 is whole as soon.
- Near terrain holds what lies under a waiting surface band only from an eye under the ground of its own column
  (28.3, `CoverageMap.underground`): the sky that showed through a hill above the eye at the near join, 10,350 pixels
  4 s after the jump, is gone at every delay.
- How long the first tile takes is not changed by any of this: section 19.

## 19. Arrival: how long, and in what order

Measured without a game, through Riven's own preview with nothing built: a fresh JVM a run,
seed 2485331, the 32 km layout, the travel tour's place, 4 threads, levels 0 to 6 with bands
and fill tiles. Seconds from the first request; constructing the preview takes 5 to 8 before
it, 1.7 with a regional store.

| Order | First tile | Coarse cover to 8 km | Level 0 whole | All |
|---|---|---|---|---|
| Coarsest level first (as run so far) | 22 | 40 | 113 | 113 |
| Finest first, outward | 19 | level 5 at 89 | 30 | 117 |
| Coarsest fill, level 0, outward | 19 | 34 | 46 | 107 |
| Coarsest fill, every level's fill, level 0, outward | 19 | 34 | 47 | 102 |
| Coarsest level first, reading a regional store | 12 | 23 | 98 | 98 |
| Coarsest fill, level 0, outward, reading a store | 13 | 25 | 36 | 89 |

**The first 19 to 22 seconds** are the same whatever is asked first; one level 0 tile alone
takes 19. Stacks sampled in a cold start: over half of the worker threads' samples wait in
Riven's `SharedBuild.get`, three threads on a build the fourth is doing; the work is coast
forms for the cells about the viewer, the continental outline, coast sediment, drainage and
the province map. It is Riven's, and one thread's.

**Why the coarsest level is slow.** Not its cells: warm, a level 6 tile costs 1.3 to 1.75
seconds of CPU against 0.12 for level 5. Level 6 covers the whole world and so builds Riven's
regional data everywhere; it is half of all the sampling. After it everything finer is warm:
levels 5 to 0, 792 tiles, take 40 seconds.

**The regional store** takes the first tile from 19 to 22 seconds down to 12 or 13 and the
coarse cover from 34 to 40 down to 23 to 25 here; it does not hold coast forms or the outline.
A client in single player borrows the server's generator, whose builds it shares; that was
not measured.

**Chosen:** every level together, a tile counted nearer by its side (`order=meet`), since a tile
is shown only beside ground within a level of its own (28.3) and this order builds that ground
first; in the lab's world cold, all of level 0 is shown at 28 s against 21 with `near`, whose
level 0 would otherwise wait for every ring round it (28.3); the tiles it adds are the coarser ground each finer
tile must meet, and were left as they are (28.3, Arrival time). `near` measured as above: a first
picture at 19 seconds, coarse ground to 8 km at 34, full detail about the viewer at 46, all at
about 107; finest first shows detail 16 seconds sooner and the horizon 55 later.

### 19.1 The cold start inside Riven: what was found, and a proposal

Looked into in Riven's sources and with the same harness; nothing of Riven's was changed.

**What happens.** Every column asks for the coast forms of the nine coast cells about it. Cold,
the first of those cells is built once, by whichever thread asks first; the others wait for
it, since a build is single-flight by key, and they all need the same key. In 41 of 64 stack
samples of a cold start exactly one of four tile threads was working. What it works on: the
coast cell's forms need the ground before them, which needs drainage, whose build samples the
continental outline's kernels over a wide area. So it is one build that everything near needs,
and reordering which thread asks for which cell cannot help: there is one cell to wait for.

**Why it runs on one thread.** Drainage and hydrology split their builds over Riven's build
pool, but the preview's sampler marks its thread alone (`BuildPool.alone`), on purpose: a
distant preview tile would otherwise hold pool helpers that the server's own generation waits
for. On a client there is no generation to protect, and no pool either.

**Measured,** with the mark lifted by a switch in a scratch build that was not kept, the
coarsest fill tiles and then level 0, cold:

| Tile threads, build pool | First tile | Coarse cover | Level 0 whole |
|---|---|---|---|
| 4, alone (as now) | 18.7 | 34 | 44 |
| 4, pool of 4 | 15.7 | 26 | 43 |
| 2, alone (as now) | 19.6 | 40 | 58 |
| 2, pool of 2 | 15.7 | 30 | 51 |
| 1, pool of 3 | 15.3 | 39 | 75 |

So pooled builds are worth about 3 seconds on the first tile and 8 to 10 on the coarse cover,
with the same total of threads in the last two rows as in the first. Most of the first 15
seconds does not get shorter in proportion. Profiles with pooled builds, read by method, show
why, and it is not a stage left on one thread. In a little over half of the stack samples
only one or two of the four tile threads were at work, and in most of those the one was not
working either: it stood in `BuildPool.forEach` under `Hydro.prepare`, having handed the
missing hydrology plans to the pool and waiting for them. The pool's threads were all at work
then, in the continental outline's kernels (`ContinentalKernels.Kernel.sample`, `tube`,
`shapeScore`), reached through coast and river shape cells. So with pooled builds the cold
start is already spread over the pool, as wide as the pool is, and what it spends its time on
is sampling the outline. An earlier reading of the same stacks by class took the waiting
thread for a working one and named a stage of the drainage build; there is none.

**Proposal, for Riven's author; not built.** Each needs a decision about the generator and
none changes terrain, the builds being pure:

1. (Built in Riven's branch since, and without effect until Cubature hands a client's preview
   a pool.) On a client, let the preview's builds use a pool: the client's preview is built with
   `inputs.buildPool()`, which could be Cubature's client preview pool or a small pool of its
   own, and the sampler would not mark itself alone there. Gain as measured above. The
   server is not touched: its sampler keeps the mark.
2. Nothing in the drainage build is left to split: with pooled builds its plans already run
   on every pool thread. What would shorten the cold start further is a pool wider than
   four, which is the host's to give, or cheaper sampling of the continental outline, which
   is most of the work and is Riven's generator proper: a matter for its author, with no gain
   measured here. On a server these builds already use the pool, so nothing here adds to its
   load.
3. Hold coast forms, or what they need of drainage, in the regional store, and offer the
   store at a join: 7 to 9 seconds on the first tile with the store as it stands.

A change that only reorders which thread asks for which cell was considered and dropped: the
threads wait on one cell's build, not on each other's cells.

### 19.2 The governor's frames, measured

Cubature's client preview governor (`ClientPreviewGovernor.update`, fed by
`ClientCubeSource.onRenderTick` and `governWork`) keeps the last 120 intervals from one
frame's start to the next and, once a second while a job ran, halves the jobs it lets run at
once, never below one, when the 95th percentile of them is at or over 25 ms: seven frames in
120. It adds one back at most every two seconds, only while a job waits and the percentile
is under 20 ms. Server ticks count only from an integrated server; a dedicated server's
never reach it.

In the eighth and tenth runs the pool went from 2 to 1 at once 5 to 20 seconds after near
terrain had finished meshing, and stayed there 40 to 75 seconds, while every stage of the
world pass summed to 3 to 11 ms at the 95th. So the long frames were outside the world
pass's stages; the frame log does not hold whole frame intervals and cannot say where.

`-Dquadrature.distant.frameTail=true` (`FrameTailLog`, `FrameTail`) logs once a second, by
the governor's rule over the same 120 intervals: the percentile, how many are at or over 20
and 25 ms, the worst, how many of those over 25 held a client tick and the longest such
tick, how many frames held a tick at all, the time the collectors report for the second,
and how many jobs the pool lets run. A frame costs three readings of the clock and two
array cells; nothing is allocated but the line.

**The eleventh run's cold join, by that log.** Outside bursts the percentile was 9.2 to
9.6 ms at a cap of 120 frames a second, with client ticks of about 1 ms. The cuts came from
bursts of 7 to 10 frames of 57 to 104 ms each: at 23 s (the pool from 3 to 1), 45 s (3 to
1) and 74 s (4 to 2), and one at 55 s while the pool was already at 1. In those seconds no
tile was being placed (none was stored until after the first burst), near terrain had no
mesh waiting, the world pass's stages summed to under 2 ms at the median, the collectors
reported 0 to 20 ms, and the longest client tick in a long frame was 1.2 ms, 3.9 once. Six
of the cold phase's 111 seconds had the percentile at or over 25 ms. So the long frames were
not ticks, not collector pauses as the beans report them, not near terrain's meshing and not
distant terrain's pass, and they came also with one job at once; what they were is not
shown. That nearly every long frame held a client tick says nothing: a frame over 50 ms
always spans one. The pool came back by one every two seconds each time and stayed at 4
from 78 s.

## 20. The near join's fade, distant terrain's side

Built behind `quadrature.distant.joinFade`, off by default, with near terrain's side behind
`quadrature.terrain.fade`; run with both on 2026-11-17 (the end of this section).

**The agreement.** A fragment's distance d is from the view's position along the farther of x
and z, in blocks: a square, as near terrain's columns are. The fade is (d - start) / (end -
start), held to 0 to 1. Near terrain keeps a pixel where the shared pattern's complement keeps
it at that fade; distant terrain where the pattern itself does. Unset, near terrain's band runs
from 32 to 16 blocks inside the view distance, 160 to 176 at 12 chunks, and ends at its last
meshed column.

**What distant terrain does.** Until now a fragment over a column near terrain has meshed was
discarded, and a tile wholly over such columns not drawn at all. With the fade, a fragment over
a meshed column is kept where d is past the band's start and the pattern keeps it at the fade
(`NearCover.joinFade`, and the same in the fragment stage); a covered tile is skipped only if
all of it lies nearer than the start (`NearCover.beforeJoin`). Outside the band the coverage
rule stands as it was.

**The switch follows near terrain's, by what it publishes.** Each frame distant terrain reads
`TerrainHook.fadeBandInUse()`, the band near terrain drew its own fade with, null where its
fade is off, and `TerrainHook.fadeOrigin()`, the place it measured from, which is the camera
and not, in a view from behind, the player. Distant terrain fades only while there is a band
and its own switch is on, over that band and from that place. One side alone is wrong both
ways: distant terrain alone draws its pattern over near terrain's whole ground; near terrain
alone leaves its given-up pixels open. `quadrature.distant.joinFadeBand` forces a band for
looking at this half by itself, measured from the viewer, and is a debug view.

**Where both draw the same surface.** Level 0's cells are blocks, so on plain ground the two
surfaces lie in one plane at one depth, and each pixel is kept by exactly one side: no depth
fight and no gap. Their d is the same because the place is the same.

**Where they do not.**

- *Leaves.* Near leaves and level 0's distant leaves are both cut out against their images (section 30), so in
  the band a crown keeps its look whichever side draws a pixel. Past level 0's images distant leaves are solid in
  the far color, where a texel is smaller than a pixel.
- *Small things.* Near terrain draws plants, slabs and other blocks distant terrain leaves
  out. In the band they thin out by the pattern, and through the pixels they lose the ground
  under them shows, which distant terrain draws.
- *Edges at different depths.* Where the two sides' fragments in one pixel lie at different
  distances, at a silhouette or a step, their fades differ by the difference in d over the
  band's width. A pixel can then be kept by both, which depth settles, or by neither, which
  shows what lies behind: a block's difference over a 16-block band is one pixel in sixteen
  along such an edge.

**Water.** Distant water takes no part in the fade: over a column near terrain has meshed it
is discarded as before, band or no band. Near water is still drawn by the game's own renderer
and does not fade, so a faded distant water would lie under or over it and a pixel would have
two water surfaces. The sea bed under it does fade, being opaque ground like any other. When
near terrain draws and fades its own translucent layer, distant water can join the rule.

**Columns that wait.** A column near terrain has loaded and not meshed is not covered, so
distant terrain draws it whole, band or no band; near terrain draws nothing there to trade
pixels with. The same holds for the columns of its outermost ring that it never drew,
since it builds no cube first there (one already drawn is kept and rebuilt): the band's end
is its last meshed column, and past it distant terrain is whole.

**The run.** Instance `quadrature-join-02`: Riven frozen from main of the time, Cubature
at its build of the time, this branch, view distance 12, both fades on with the shaded path, the
coverage map and face records; `tools/tours/distant-join-fade-2485331.json` with both fades,
then its views again in the join view. No error. Distant terrain read near terrain's band, 160
to 176 blocks, in every pass, from an origin at most 0.05 blocks from its own.

- *From above* (three views, 32 blocks apart): the join view's orange follows near terrain's
  square, 16 blocks deep. In the faded frame of each view the ground passes from near
  terrain's textured surface to distant terrain's flat color across the band with no line at
  either edge, no gap and no step in brightness; no sky shows inside the band. A frame 2
  seconds after each 32-block move equals the settled one.
- *At the ground* (three views at y 104; the tour's first height, 80, is under the ground of
  the current world): the band lies near the horizon and shows only on crowns, which go from
  cut-out to solid by the pattern as described above. No seam.
- Outside the band the faded frame and the join view of a view differ on 0.002 to 0.003 % of
  pixels, so the join view marks the faded frame's band exactly.

**Water, a shore and a cliff** (`quadrature-join-03`, the same build; views found on a terrain
atlas of the world where the band crosses each, from above and at the ground):

- *Open water*, the band all sea: the faded frame shows nothing at the band. The join view
  shows the sea bed's fade through the water as a violet band; the water surface does not
  take part, as described above.
- *A shore*, the band half land and half water, along a cliff above the sea: no hole and no
  line where the band runs down the cliff face or meets the water.
- *A cliff wall facing the viewer* lies at the band's distance as a whole, and all of it shows
  the pattern: near terrain's textured blocks among distant terrain's flat colors, a mottled
  wall and not a seam. How much it shows depends on how near a material's flat color is to
  its image's mean. No pixel open to the sky or to farther ground on the wall or along its
  top.

**In motion** (`quadrature-join-04`, a client-side glide of 16 blocks sideways with an 18-degree
turn over 4 seconds above the band, a frame each tick): the band moves with the ground, with no
line, popping or crawl in consecutive frames. Per pixel and frame, the band changes by 24.7
while moving, against 35.7 for textured ground just nearer, and by 0.16 while holding still,
against 0.25: the pattern fixed to the screen adds no flicker. The first frame equals the
settled still of the same pose.

## 21. Distant water as inputs for shading

Section 14.4 and 16.4 say what the shader wants of water and that distant water has it; this
is how it is to be handed over. The proposal comes first as it was put; 21.1 is what near
terrain, the shader thread and distant terrain agreed on it, and 21.2 the one step built.

**Today.** Distant water is the third draw layer of the forward pass: flat top faces a ninth
of a block under the block's top, no side faces, the biome's water tint times a flat color,
sky light of 4 bits a face, lit and fogged by this mod's own sums, blended over what is drawn
by the mean alpha of the game's water image. It writes depth as the opaque layers do. Over a
column near terrain has meshed it is discarded whole, and it takes no part in the join's fade
(section 20). On the shaded path it is not drawn into the targets, rightly: a target holds
one surface a pixel and water needs two, itself and the bed under it. Near water is still the
game's own draw.

**What a water surface has to give,** from 14.4: that it is water (kind 100), a flat upward
normal, the tint apart from any image, sky light at the surface, cover, and its depth, kept
out of the opaque depth so that the opaque color and depth under it can be read.

**Three ways.**

1. *A water target.* After the opaque pass and before shading, the water layer is drawn into
   a small set of its own that near terrain makes and publishes beside A to D: one color
   target (tint in color, sky light and cover packed in alpha, the kind implied by the
   target) and a depth of its own, the size of the window. The normal is up and is not
   stored. The shader reads opaque depth and water depth side by side. Near water, when near
   terrain draws it, writes the same set, and nearer-or-equal depth settles near against far.
   Cost: one more pass over the water layer's draws, which are few (tops only, coarse beyond
   ring 0); 8 bytes a pixel of targets; a new published set and its drawn-frame gate, as for
   A to D. Limit: one water surface a pixel, the nearest, so water seen through water (a lake
   behind a waterfall's edge) loses the farther. Translucents other than water do not fit.
2. *A published list.* Distant terrain publishes what it would draw: the water layer's
   indirect commands and pages, the buffers' names, the vertex stage's source and uniforms.
   The shader thread's stage binds them and draws water with a fragment stage of its own,
   after shading. Cost here: none in the frame, since nothing is drawn twice. Cost overall:
   the vertex stage's layout (face records, origins, masks, the cover rule's uniforms)
   becomes a contract another project compiles against, and every change to a record or to
   the cover rule is then a change for two projects. Nothing is limited to one surface.
3. *Forward, as now, until near terrain owns translucents.* Distant water stays this mod's
   forward draw, moved after shading on the shaded path, reading the lit opaque color and the
   opaque depth near terrain is to publish (ARCHITECTURE 6.6), with depth writes off. Its
   look is this mod's and not the shader's: no waves, no reflection, its own absorption or
   none. When near terrain draws its translucent layer, with whatever inputs or hooks that
   takes, distant water follows the same route. Cost: nothing new now but the depth mask and
   the place in the frame; near and far water do not shade alike until then.

**Recommended:** the third now and the first as what it turns into. Shading does not exist
yet and near water is still the game's, so anything built today for the first or second way
would be built against nothing that can check it; the ninth and tenth runs showed how much
the opaque pass needed near terrain's real targets to be got right. The one thing worth doing
at once is small and wanted by every way: stop distant water writing depth on the shaded
path and draw it after the opaque pass, so the opaque depth is the bed's. Of the two real
deliveries the first is preferred: it keeps the record layout private, costs one cheap pass,
and gives near and far water one shape, which is what makes them shade alike. The second is
kept only if the shader must have more than one water surface a pixel.

### 21.1 Agreed, 2026-11-16

**Who draws what.** Near terrain will in time draw translucent terrain itself, and water as
stored inputs: a small water set written by near and distant water alike and shaded by a
water pass of the shader's, inside the stage and before its display pass, reading the lit
opaque radiance and the opaque depth. Other translucents stay forward. Distant terrain gets
no second lighting path for water.

**The water set, as drafted.** Near terrain makes and publishes it beside A to D, with the
same drawn-frame gate, when it takes over near water.

| Part | Holds |
|---|---|
| Color, 8 bits a channel | The tint in red, green and blue. Alpha: sky light in the high 4 bits, cover in the low 4 |
| Normal, two channels | Written by near water only; cleared means up, which is all distant water has |
| Depth | Water's own, reversed as the others, cleared to 0 for no water |

- One water surface a pixel, the nearest. The depth of water is the water depth against the
  opaque depth.
- Cover is the share of the pixel's cell that is water, for shores at coarse levels, and not
  the water image's alpha: the stage works out transparency itself.
- 4 bits of sky light are enough.
- A flag for flowing or still water may be added by the shader thread.

**Cover on this side.** Today a water material's cover is the mean alpha of the game's water
image, one value for all water. A tile does not hold the share of a cell that is water: a
column at any level is one column of runs from the sampler, taken as the whole cell, so a
cell is water or it is not, and a shore at level 5 moves in steps of 32 blocks. To give the
share, a coarse tile's build would sample each cell more than once, 2 by 2 or 4 by 4 columns
(four or sixteen times the sampling of a coarse tile, which is most of its cost), or Riven's
preview would answer it for a cell from what it already knows of the water's outline; and
the face record would carry 4 more bits on water faces. Until then every distant water face
writes full cover. Which of the two, and from which level, is open.

**Far water.** Past the distance where the bed no longer reads through the water, about 512
blocks, switched at one of the levels' boundaries so that the fade between levels covers it,
water is written as an opaque surface into A to D: kind 100, albedo the tint undarkened,
normal up, sky light as usual. Two conditions: the bed under it is not written there, and
the distance is one number shared by all three, published by distant terrain beside
`DistantHook.farthest()` for the shader to read. Not to be switched on until the stage
shades water.

**Side faces.** A waterfall's wall or a river's step missing at a distance is an accepted
difference. Later, perhaps: side faces at level 0 where the step is more than a block.

**The frame today.** Opaque and cutout terrain, the shading stage (lighting, then display
into the game's picture), entities, the game's translucents. After the stage the picture is
in display space: nothing of distant terrain's can refract or sample lit color against it.
So for now distant water stays forward, after the opaque layers, writing no depth (21.2).

**What waits on whom.**

| What | Waits on |
|---|---|
| The water set made and published | Near terrain, when it draws near water |
| Distant water written into the set | That, then distant terrain: one pass over the water layer |
| The water pass | The shader thread, once the set exists |
| The share of a cell that is water | Distant terrain, with Riven's preview if it is to answer it |
| Far water into A to D, and the published distance | The stage shading water; then distant terrain |
| Near water fading at the join by the band and pattern | Near terrain, when it draws near water |

**Water at the join, until then.** Near water is the game's and runs whole to the view
distance; distant water must not show where the game's water does. The rule here: a distant
water fragment is dropped over a column near terrain's map calls meshed, band or no band,
and drawn whole elsewhere. What that gives, by the state of a column:

- *Meshed by near terrain, the game's water drawn:* one surface, the game's, in the band as
  out of it. This is nearly all of the near field once it has settled.
- *Meshed by near terrain, the game's water not yet built:* neither draws, and the bed shows
  dry until the game builds its translucent layer there. The game builds that layer on its
  own schedule, which near terrain's map does not see.
- *Loaded and not meshed by near terrain:* distant water draws whole. If the game has built
  its water there, both draw, one blended over the other at the same level. Such columns
  are those that wait while a place arrives, and the columns of the outermost loaded
  ring that near terrain never drew, since it builds no cube first there. Whether the game draws water in that outermost ring was
  not looked at in a run. The lighter patches of water at near terrain's outer edge in the
  fourth and fifth runs lie where this would show; they were put down to near terrain's
  drawing of water then, and which it is has not been shown.
- *Not loaded:* distant water alone.

So the rule gives one water surface over every meshed column the game has built, and has a
case for both and a case for neither around it. Both follow from one thing: the game's water
goes by what the game has built, and the map by what near terrain has meshed. A test by
column loaded, and not meshed, would move the outermost ring from both to one, and turn
waiting columns from both into neither wherever the game is the slower. Neither test is
right until something says where the game's water is drawn, or near terrain draws it. Not
changed; to be looked at in the join run, which shows that ring.

### 21.2 Built: water after the targets, out of the opaque depth

On both paths the forward draw holds the opaque and leaf layers alone, and the targets are
written from the same layers. Water is written into the water set at near terrain's translucent
pass (21.5), which on the shaded path comes after the stage, so everything the stage reads is
opaque: the targets' depth under water is the bed's. The set shares the picture's depth and
writes water's into it, so what the game draws after the translucent pass meets water as it
did. The pass's own timer counts the opaque and leaf layers only. Where near terrain writes no
set, water is drawn alone after the opaque layers, blended, with depth writes off and the mask
put back as found.

### 21.3 Water at the join, measured, 2026-11-26

A tour of open sea and two river drops, the places picked from Riven's terrain atlas of seed
8675309 at scale 1 (open sea with no dry column within 416 blocks; drops of 34 and 24 blocks
viewed from 400 blocks off), at 1280 by 720, textures held still. Water tours made before the
generator's changes of November stand underground in today's world.

**Side faces.** Distant water now has side faces where it stands over lower ground (section 2's
table). Over the tour they change at most 0.03% of a view's pixels against the build without
them; no step lay in view where a wall would show at size.

**A gray line across water, a pixel tall.** In the river view, 352 pixels of one row read
neutral gray (73, 73, 73) in the water some 220 blocks out, with near terrain's water above and
below it. Found by measuring each step in turn:

- Near terrain's opaque layers leave the pixel as sky; distant terrain leaves it as the dark
  bed, as it leaves the rows beside it, its water discarded inside near terrain's box. The gray
  comes in the translucent layer.
- The cubes holding translucent faces there hold only water tops, with the 27 cubes around
  them loaded and quads identical to a build made afresh: the geometry is right. Each cube drawn
  in one color shows the row written by one cube's water, mid-cube, no seam.
- Split into factors, the row differs in the texture's sample alone (93, 93, 93 with alpha 194
  against 45, 66, 244 and 178), at a level of detail near 3.6 there as around it. The atlas cell
  read is 54, 55 on that row and the water's 53, 55 on every other, and the place in the cell is
  exactly its edge.

The game's fluid renderer gives a quad its sprite's exact edges as texture coordinates. The view
looks due west, so a row of pixels is a line of constant x, and one row's centers fall on the
boundary between two columns of water blocks: every sample on it is at the sprite's edge, which
the atlas counts as the next sprite's. Elsewhere the same thing shows as single stray pixels of
gray, black or purple in water (7 to 19 a view in the sea views). It is the game's own behavior,
seen because the shared fog no longer hides near terrain past 192 blocks.

The fix (PROVENANCE, translucent terrain kept to its own sprite): each translucent quad's
texture coordinates are pulled toward its center by 1/1024 of their span at each edge as it is
built, and past the second-to-last level of detail the texture is read at texel centers.
Reading at texel centers alone changed no pixel, as the cell mode had foretold.
`-Dquadrature.terrain.translucent.sampling=plain` gives the game's coordinates and reading.

| Over the tour, the fix against `plain` on one build and world | |
|---|---|
| The gray row (river view) | 352 pixels, gone; the pixel reads water, 35, 50, 171 |
| Stray pixels in the sea views | 7 to 19 a view, each now its neighbors' water color |
| Other changes | 7 pixels on thin flowing water in the second river view, a texel's difference |
| Translucent layer, GPU, median of the summaries' medians | 0.092 ms against 0.090 (runs taken one after the other: no cost shows at this size) |

**Two faults met on the way.** The coverage map left columns waiting for good once near terrain
had settled (it was worked out again only when what was held changed, so the answers it had
asked for and the columns past its time cap were never taken in): 575 of 625 columns waited
where 96, the outer ring, should. Fixed; it is still not the default join, since the line above
showed under it as under the box once it settled. And the line was first put at near terrain's
edge from the camera's height and field of view; the probe's geometry put it 26 blocks nearer.

**The join's last pixels, 2026-11-27.** With the fix in, the tour repeats with no pixel changed
between settled runs, the box view's magenta lies only in foliage (distant crowns behind near
leaves' clear texels), and three single pixels in the sea views still showed the dark bed
through the surface (25, 25, 25), the same under either sampling. Each lies on the join's line,
distant water on one side of it and near water on the other. The probe puts distant terrain's
bed in the pixel and no near water after the translucent layer, while the rows beside it take
near water from the cube in the rectangle. Near water's edge is where the rasterizer puts it,
from corners snapped to its sub-pixel grid; distant water tested the exact place at the pixel's
center against near terrain's columns. A center on the edge between them went to neither.

Distant water now gives a place up only inside near terrain's columns by more than a sixteenth of
a pixel's step across the ground (`DistantProgram.JOIN_WATER_MARGIN`), and in the strip left both
draw. Near water comes after distant water, which writes depth, and at one height it passed the
tie at some pixels and was blended over distant water: two specks of (43, 62, 221) in the sea-west
view, and, found by the difference, two whole rows of them in that view's water (about 800 pixels
each, rows the stray count does not see since they are not neutral) that predate the strip.
Distant water's top now stands a 256th of a block above the game's surface
(`NearCover.WATER_TIE_LIFT`), ahead of near water in depth wherever it is drawn.

| Over the tour, against the run before, same instance and world | |
|---|---|
| Bed through the surface at the join | 3 pixels, gone; each reads distant water, 40, 55, 178 |
| Bright double water (sea-west) | 2 rows and 2 specks, gone; distant water's color |
| The strip along the join | single pixels from near water's color to distant water's, 2 to 4 levels |
| The far shores, in the horizon's band above row 400 | 4 to 17 pixels a view where water meets land in one pixel, in both directions; one of them a stray of gray in sea-east |
| A second run of the same JAR | no pixel changed in any of the six views |

### 21.4 The water set: design, 2026-11-27

A draft for agreement. 21.1 agreed the water set and held it until near terrain drew near water;
near terrain has drawn the translucent layer since PLAN item 12e, so nothing it waited on is left.
This record sets out what the shaded path showed of water today, what the set must answer, and
the order it is built in. It is P4-B3's second half.

**The shaded path, measured.** The water tour of 21.3 with the targets, the version 5 stage shown
and `quadrature.distant.shaded=on`, on the build of 21.3's last table:

- Near water does not show. The near field is gray streaks over a near-black bed; distant water
  begins at the join. The probe at a near pixel: sky after the opaque layers (they go to the
  targets), 1, 1, 1 after the stage and distant terrain, 50, 49, 50 after the translucent layer,
  whose rectangle holds near water's tops 138 blocks out with quads identical to a fresh build.
- The translucent diagnostic's cell mode reads cells 0, 230 and 0, 58 where the forward path reads
  water's 53, 55, from a texture of 5 levels on both paths: the atlas is bound, the texture
  coordinates are not the quads'. The program keeps one vertex stride and one vertex array for
  every layer. With the targets on it widens both to 36 bytes, so that kept opaque vertices carry
  their quad's header, and the translucent layer's quads, still in the game's 28 bytes, are read
  through them: every vertex after a draw's first from the wrong place. Not repaired; the set
  removes the draw it breaks.
- The target writers take 4.8 to 6.0 ms of GPU a frame over the tour, and a dark seam runs down
  the near field at the middle of the sea-east view. Neither is looked into here.

**What the forward path showed.** At the join near and distant water are two blended surfaces
told apart by two tests of one edge (21.3). Where neither draws, the bed shows; where both draw,
water is blended over water. Two fixes settle it on the forward path: the margin that keeps
distant water inside near terrain's columns, and the lift that hands distant water the tie in
depth. On the shaded path distant water writes no depth, so the lift cannot settle the tie there
(not seen yet: near water does not show on that path).

**What the set answers.** One water surface a pixel, decided by depth alone, written by near
and distant water alike, and composited once. Then:

- No pixel is drawn by two waters and none is left by both, whatever the two tests decide at the
  edge: in the strip both write, and the nearer stays.
- Water needs no back-to-front order: it is written without blending. The other translucents
  keep theirs.
- The forward and shaded paths draw water the same way; only where the composite sits differs.

**The set.** Made by near terrain, the size of the window, beside A to D and with the same
drawn-frame gate, on both paths:

| Part | Holds |
|---|---|
| Color, 8 bits a channel | Step 1: the water's color as the forward path makes it, lit and fogged, alpha its cover. Step 2: 21.1's inputs, the tint, and sky light and cover in alpha |
| Depth, 32-bit float, reversed | Opaque depth copied in before water is written; written by water nearer than it. Water's depth where the color's alpha is above 0 |
| Normal, two channels | 21.1's; left out until a pass reads it |

About 7.4 MB at 1280 by 720 without the normal. The depth copy is one blit of the opaque depth,
which the forward path has in the game's framebuffer and the shaded path in the targets.

**Writers.**

- *Near water.* The mesher puts water's quads in a layer of their own beside the translucent
  layer; the other translucents stay where they are. The water layer is drawn by a program with
  vertex input of its own, into the set, with depth test and writes and no blending, unsorted.
  It never passes through the opaque layers' stride.
- *Distant water.* Into the same set by the same rule. Inside near terrain's columns it is still
  discarded by the margin of 21.3: within near terrain's field a drained basin must not show
  distant water standing over it. The lift turns into a drop: in the strip, near water, with its
  image, is to win the tie, so distant water stands a 256th under the game's surface.

**The composite.** One full-screen pass blends the set's color over the picture by its alpha
and writes water's depth into the frame, so that what comes after meets water as it meets it
now. On the forward path it follows the opaque layers and distant terrain; on the shaded path it
follows the stage's display, as distant water does today. The other translucents are drawn
after it, sorted, as now. Step 2 hands the set to the shader thread's water pass inside the
stage, before its display pass; the composite then goes.

**Taken out when the set lands.** The lift; distant water's forward draws (`WATER_WITH`'s water,
`WATER_LEFT`, `WATER_ALONE`); water in the translucent layer's sorted draw. The margin and the
side faces stay.

**Order of building.**

| Step | Built | Done when |
|---|---|---|
| 1 | Water's own layer in the mesher, drawn forward as now | The water tour and the forest tour unchanged, frame for frame, on the forward path |
| 2 | The set and the composite on the forward path; near water written into it | The water tour against step 1 within the `near` profile, the strip and the join apart |
| 3 | Distant water into the set; the lift turned into the drop | The water tour at the join: no hole, no water over water (21.3's checks, the bright count added) |
| 4 | The shaded path: the set after the targets, the composite after the stage | The water tour on the shaded path with near water showing and step 3's checks |
| 5 | The set in 21.1's form for the shader thread | Waits on the shader thread's water pass |

**Step 1, built and measured.** The mesher marks, by place in mesh order, the translucent quads
of each state the game's fluid renderer draws of the water material (`CubeMesher.isWater`), and
a cube's translucent terrain holds the marks beside its quads; order and draw are unchanged.
Against the build before it, in one instance and world: the water tour, no pixel changed in
six views; the forest tour, none in seven of eight views and one pixel in the eighth, a speck
of water over water (47, 66, 226) in the earlier build's capture where this one has distant
water's color: the tie at the join, settled differently by two runs. Translucent quads held:
on the water tour 5 thousand, on the forest tour 133 thousand, all water's on both; neither
tour shows a translucent other than water, so a scene that does is needed from step 2 on.

**Step 2, built and measured.** Water's quads are held apart, unsorted, and written at the
translucent pass into a color target of 16 bits a channel that shares the picture's depth, then
blended over the picture once (ARCHITECTURE 6.5); the translucent and added layers are read
through a vertex array of the game's 28-byte format. The color is 16 bits a channel, not the 8
of the table above, so that the composite repeats the sorted draw's blend from the same values.
Against step 1, in one instance and world, scored by `frames.compare` under `near`:

| Over the tour | |
|---|---|
| Water tour | all six views within the profile: some 650 pixels a sea view one level apart, the storage's rounding, in the nearest water; one speck of water over water (43, 60, 219) at a seam between two near quads, gone |
| Forest tour | seven of eight views within it. The first view is over, by 985 pixels on the river's steps, where flowing water's faces were blended one over another in step 1 (a mean of 46, 66, 222) and the set keeps the nearest (65, 78, 190): water seen through water, which the set gives up (21.1). Its sky and light are a level apart as well, as between any two runs whose first view lands a tick either side of the time the tour sets |
| Translucent pass, GPU | 0.009 ms to about 0.033 on the water tour, 0.031 to 0.056 on the forest tour: the composite over the screen |

The shaded path is step 4's.

**Open.**

- Whether step 1's color is to hold the shaded color at all, or the set goes to 21.1's inputs at
  once with a composite that lights them. The first keeps today's look while the set is proved;
  the second writes one format.
- Block light: 21.1 stores sky light only. Water lit by a torch needs block light or the stage's
  emitters.
- Translucents behind water, glass under the surface: drawn after the composite they meet water's
  depth and are hidden where today they show through. Closed by 21.8.
- The view from under the surface, and water seen through water, which the set gives up (21.1).
- The cost: the depth copy, the two writers and the composite against today's draws, measured in
  P4-V3.

### 21.5 Step 3, built and measured: distant water in the set, 2026-11-28

Distant water is no longer a forward draw. Near terrain calls the water set's writers at its
translucent pass, before near water is written (`TerrainHook.addWaterWriter`); distant terrain's
writer draws the frame's water layer into the set there by near water's rule: unblended, depth
tested and written, its color lit and fogged as before and its cover in alpha. The lift is turned
into the drop: distant water's top stands a 256th under the game's surface
(`NearCover.WATER_TIE_DROP`), so that in the strip both write near water is the nearer and is
kept. The margin of 21.3 and the side faces stay. The forward draw holds the opaque and leaf
layers alone on both paths; the three forward modes of the water layer are gone. Where near
terrain writes no set (`quadrature.terrain.water=sorted`, `quadrature.terrain.translucent=game`,
or a set that could not be made) distant water is drawn alone after the opaque layers, blended,
without writing depth; near water drawn later is then blended over it in the strip, as before the
lift.

Measured on an instance of its own, with the world and tour of 21.3. The step 2 build was played
there first: every pixel of its six views equal to step 2's own run on the shared instance, so a
run repeats across instances and the comparison is with like. Step 3 against it, scored by
`frames.compare` under `near`, with 21.3's checks; bright water is water whose blue is 200 or
more, which no single surface over the sea reaches:

| Over the tour, against step 2, same instance and world | |
|---|---|
| `frames.compare`, `near` | all six views within the profile |
| Holes at the join (the bed through the surface), sea views | none, as in step 2 |
| Bright water and stray pixels in water, sea views below row 400 | none, as in step 2 |
| Sea views below row 400 | no pixel changed by more than 8 levels |
| The join | near water reaches its own edge: in sea-west 9 rows farther (rows 403 to 411, some 11 blocks), in sea-south a wedge of 40 to 50 pixels a row, where distant water, lifted and drawn first, stood over it in step 2. Near water's color, 39, 54, 175, replaces distant water's, 41, 56, 179: one surface either way, the step at the join 2 to 4 levels as before |
| River views | 49 and 56 pixels of bright water gone (water over water: 45, 64, 223 now 39, 54, 175; 59, 78, 234 now 88, 101, 211 in a pool), none new. The bright pixels left lie in near water lit full on snow, one surface |
| Shores at a distance | 2 to 77 pixels a view where water meets land in one pixel, in both directions: in the horizon's band, and on river banks some 290 blocks out, which the probe puts in distant terrain alone. The drop moves distant water's surface by a 128th of a block against the land beside it |
| Translucent pass, GPU, median of the summaries' medians | 0.158 ms to 0.267, and distant terrain's stage (counted under entities) 6.06 to 5.70 ms: distant water moved from one to the other. Its cost is P4-V3's |

A first run of the same build on the shared instance gave the same views but for the sky, a level
apart, and 3 pixels of one view.

### 21.6 Step 4, measured: the shaded path, 2026-11-28

Nothing more is built for it. On the shaded path near terrain's translucent pass comes after the
stage's display, so the set is written after the targets and laid over the stage's picture there,
near and distant water alike (21.2). The 36-byte stride read of 21.4 went with step 2: the
translucent and added layers are read through a vertex array of the game's 28-byte format, whatever
stride the opaque pages have.

The water tour with the targets, the version 5 stage shown and `quadrature.distant.shaded=on`, on
step 3's build, instance and world:

| Over the tour, shaded path | |
|---|---|
| Near water | shows, textured: down the middle of sea-west from row 403, 31 to 41, 44 to 61, 165 to 183, where 21.4 read gray (50, 49, 50) over a near-black bed |
| Holes, bright water and stray pixels in water, sea views below row 400 | none |
| The join | one surface a pixel; a step of some 10 levels in red and green from distant water (41, 55, 171) to near water (31, 46, 167), against 2 to 4 on the forward path. Both are still lit forward, over a bed the stage has lit; step 5 hands them to the stage |
| Translucent pass, GPU, median of the summaries' medians | 0.168 ms |

With steps 3 and 4 the water tour passes at the join on both paths: no hole, no water over water.
Step 5 waits on the shader thread's water pass.

### 21.7 See-through parts at water, built and measured, 2026-12-25

The game's second entity pass (Forge's render pass 1: the see-through parts of block entities and
entities) comes after the set, with water's depth in the frame, so what it draws behind water
failed the depth test and did not show. Drawn at an earlier point it would leave the game's order
against sorted glass; drawn into a target of its own it would lose the blend its mod chose.

Every blend of the fixed pipeline is of the first degree in the color under it, and water is laid
over a pixel by one such blend with cover a and color w. The right pixel is therefore a mix:
(1 - a) times the whole pass over the scene without water, against depth without water, plus a
times the pass over w, against depth with water. `WaterParts` does this in five steps:

1. The first entity pass notes whether anything in the view draws in the second one. If so, and if
   water may be on screen, the picture and its depth are copied before the set is written.
2. The sorted translucents are drawn over that copy as well as over the picture, against the same
   depth.
3. Before the second pass a compute pass takes the picture apart by the set's cover: the scene
   without water, and water's side, which keeps what was laid over water since. The first is held in
   the picture's own format, water's side in 16-bit floats.
4. The pass is drawn over each. The game's framebuffer stays the one bound and is given other
   attachments, so that a renderer that binds it again draws in the right place. Between the two
   the state the game sets before the pass is set again, through the game's cache where it keeps
   one (program, texture, depth, culling, alpha test, blending, shading, fog, lighting), and with it the
   viewport, no scissor, the blend equation, and the color mask in force before the pass. The
   matrices, the stencil test and the polygon offset are left as the first draw leaves them, and so is
   what a renderer changes past the cache.
5. A compute pass mixes the two into the picture. Where water covers nothing it takes the first draw
   alone, whose every blend was cut off at white and black as the picture's is. The depth left is the
   second draw's, water in it, as before; clouds, the scaler and mods' last drawing read what they
   read before.

The pass is reached by a wrap of its one call in `EntityRenderer.renderWorldPass`: Forge has no
event around it that could draw it twice.

Water on screen is known by an occlusion query over the set's writers, read without waiting: the
first frame after water comes into view draws the parts as before. A frame
without parts in the view, or without water on it, draws the pass once. Where a target cannot be
made, the reason is logged once and the pass is drawn once for the rest of the run;
`-Dquadrature.terrain.waterParts=off` does the same from the start. A renderer that must not be
called twice in a frame can be named in `quadrature.terrain.waterParts.once`.

Checked with block entities of 14 kinds (blended, additive, multiplied, premultiplied, subtractive,
additive ones stacked past white, with a shader of their own, with a shader that writes past white,
batched, global, one that binds the game's framebuffer again, two that leave their state behind, one
drawn once) and an entity, at 1280 by 720, the switch off against on:

| | |
|---|---|
| Parts behind, before and half inside water, from above, from the side and from under water | show, tinted by water where they are behind it |
| A part behind water against the value the blends give, 6,705 pixels over white, 5,253 over black | median 0.4 and 0.5 levels off, 99th percentile 0.9 in both |
| Blended parts before water only | within one level of the picture with the switch off |
| A glow before water over a floor of (234, 231, 225), its strength rising smoothly from a quarter to three quarters | up to 44 levels darker than off, and no edge in it |
| The same glow with a dark part behind the water | no edge in it |
| No part in the view | the same picture but for 23 pixels of drifting particles |
| Water in the view but not behind or before the parts: additive parts and one past white over a bright wall, a blended part over them | the same picture, 0 pixels differ |
| Subtractive parts stacked past black before water | up to 90 levels darker than off |
| `quadrature.taa` with `quadrature.scale=0.67` | the same result at the smaller size |
| The shaded path, with bloom at night | parts show behind water; blended parts before water only, within one level |
| Rain, clouds above and below, the block outline, the damage overlay, the game's bloom at night | as with the switch off, and the parts behind water show |
| The window resized to another size and back, with and without a part in the view; the framebuffer remade at the same size; its stencil turned on | the same picture as before it, the parts included |
| A generated sea to the horizon, distant terrain drawing it | blended parts before distant water as with the switch off; with no part 0 pixels differ |
| Portals of another mod behind water, drawn in the second pass | show, tinted; their opening takes the same time as with the switch off |
| A target refused by force | the reason logged once, 0 pixels differ from the switch off |

Frame time on an RTX 3060, medians of 1,300 frames each way in each of two turns, off and on
interleaved. The turns' means are given; the processor's times are those at 1280 by 720, where the
computer was least busy. The last two rows at the two larger sizes were measured while the mix read
one more copy of the picture than it does now, so with the switch on they are no lower than the
present cost:

| | CPU ms, off | on | GPU ms, 1280 by 720, off | on | 2560 by 1440, off | on | 3840 by 2160, off | on |
|---|---|---|---|---|---|---|---|---|
| Nothing in the view | 0.150 | 0.150 | 0.086 | 0.086 | 0.222 | 0.222 | 0.439 | 0.439 |
| 200 parts, no water | 0.345 | 0.344 | 0.345 | 0.344 | 0.412 | 0.412 | 0.488 | 0.487 |
| 200 parts, water hidden by a floor | 0.344 | 0.346 | 0.378 | 0.384 | 0.532 | 0.539 | 1.155 | 1.160 |
| Water, no part | 0.145 | 0.145 | 0.193 | 0.193 | 0.306 | 0.306 | 0.509 | 0.509 |
| Water, 1 part | 0.216 | 0.248 | 0.190 | 0.339 | 0.306 | 0.913 | 0.507 | 1.635 |
| Water, 200 parts | 0.382 | 0.595 | 0.408 | 0.630 | 0.351 | 1.077 | 0.718 | 1.839 |

With 200 parts and the switch off the time at 1280 by 720 has two levels: an earlier run gave 0.253
off and 0.632 on, so what the second draw adds there lies between 0.22 and 0.38 ms.

The copies take 20 MiB of graphics memory at 1280 by 720, 77 MiB at 2560 by 1440 and 160 MiB at
3840 by 2160, as the driver counts what is free before and after they are made.

Limits. Glass and ice behind water are the sorted layer's, which 21.8 draws on both sides. With
several water surfaces in a pixel the nearest alone counts, as in 21.4. With
`quadrature.terrain.water=sorted` nothing is kept, and parts behind water show over it, untinted.
With `quadrature.terrain.gameChunks=keep` the set is not used and nothing changes.

Where water covers nothing, what the pass blends into the game's framebuffer comes out as with the
switch off, to the bit. The rest can differ there too: a renderer that samples the framebuffer's
texture itself sees the picture without this pass, since the pass is drawn elsewhere until the mix;
the classes named in `quadrature.terrain.waterParts.once` are drawn after all others, so the order of
blending changes; and a renderer that fills a buffer of its own, and code injected into the pass,
run twice.

At a pixel with water the mix is right to within about a level as long as no blend passes white or black.
The picture is cut off there at every blend, the scene without water is cut off at other points,
since it is brighter or darker than the finished picture, and water's side is not cut off until the
mix. The largest errors, in levels of 255, from a search with a model of the two draws and the mix over
floors, water colors, covers and strengths of the parts:

| At a pixel with water | Too dark, up to | Too bright, up to |
|---|---|---|
| One blended part before water | 1 | 1 |
| A glow (an additive part) before water, over a bright floor | 64 | 1 |
| The same with any part behind the water | 64 | 1 |
| A blended part before water, then a glow over it | 57 | 1 |
| A glow before water, then a blended part over it | 57 | 121 |
| Two glows, then a blended part over them | 57 | 146 |
| Three glows, then a blended part over them | 57 | 178 |
| One subtractive part, or two, over a dark floor | 1 | 64 |
| Two subtractive parts, then a blended part over them | 146 | 58 |
| Three subtractive parts, then a blended part over them | 179 | 57 |
| A multiplying part that brightens (twice the color under it) | 127 | 1 |

The case most likely to be met is the second: a plain glow before water over a bright floor. Over
floors up to 247 it loses up to 62 levels, over white 64, most where water covers half the pixel; over
a dark floor it is right. The error grows smoothly with the glow's strength.

The mix cannot give back what white cut off. A glow over a scene that a dark part has darkened and one
pale blended part leave the same values in both draws and need different answers: a rule that
brightens the first brightens the second by up to 62 levels, or has a hard edge between them. A third
draw of the pass, over the finished picture, would tell them apart, and cost as much again as the
second draw does.

In a frame that draws the pass twice, whatever another mod has injected into
`RenderGlobal.renderEntities` runs twice too, and so does a renderer that fills a buffer of its own
to draw later. The copies of the picture are made when parts and water first meet in the view and
stay until the game closes.

### 21.8 Glass and ice on both sides of water, built and measured, 2026-12-26

The sorted layer (stained glass, ice, other mods' translucent blocks and fluids) was drawn after the set was laid down,
against depth with water, so what lay behind or under water failed the depth test and did not show. The rule of 21.7
holds here without its copies, since the order of the passes is the renderer's own:

1. The sorted layer is drawn over the picture before water, against depth without water.
2. Water is written into the set as before.
3. The sorted layer is drawn again over the set's own color, against the depth that now holds water. The set's alpha is
   masked: it stays water's cover.
4. The set is laid over the picture once, as before. That is the mix: (1 - a) of the first draw, a of the second.

What is behind water shows through it, what is before it covers it, and where the set covers nothing the picture has the
first draw alone, the same one as before. The depth left is water's, as before. Cubes drawn are the same, in the same
order; only the draws are doubled.

The second draw is asked for only in a frame with both in the view: a cube the view sees has sorted translucents, and
either a water writer is registered (distant terrain's) or a cube the view sees has water. In such a frame an occlusion
query over the composite asks whether it covered a pixel, read in a later frame without waiting (`LateAnswer`). Until
the first answer arrives the layer is drawn on both sides; after it, only while the newest answer is that a pixel was
covered. Water that comes out from behind something is therefore drawn in the old order until the answer arrives, one to
three frames; one was measured. A frame without both forgets every answer and asks nothing, so water that comes into the
view while glass is in it is right from its first frame, unless other water was in the view, hidden, before it. Drawn
once, the layer comes after the composite; the two orders give the same picture where no water is seen. If the set
cannot be made, water is in the sorted draw as before; `-Dquadrature.terrain.waterGlass=off` keeps the single draw.

Where this meets 21.7: the picture that `WaterParts` copies before water already holds the sorted layer, so step 2 of
21.7 falls away in such a frame. Taking the picture apart by the set's cover needs no change.

The errors 21.7 lists at a pixel with water do not arise for the sorted layer itself. They come from blends that pass
white or black, and this layer has one blend, whose result always lies between the two colors it mixes. What a
see-through part before or behind the same water loses is as in 21.7, with or without glass.

Checked against the old order from the same views:

| Case | Result |
|---|---|
| Glass and ice behind a wall of water, white and black behind | Within half a level of 255 of the value the blends give at the median, 1.1 at the 99th percentile, over 46,882 pixels; without the second draw, off by 15 and 23 at the median |
| Water in view, no glass or ice | The same picture, but for particles that moved between the two |
| Glass before water | The same as before |
| Camera under water; ice at the surface; glass touching water; a long tank into the distance; night; clouds | What is on the other side of the surface shows |
| Shaded path; temporal pass at a scale of 0.67 | As without them |
| Picture made again under the same names; stencil turned on | As before them |
| Water covers nothing, glass over dry ground | 0 pixels differ, of 92,870 under glass |
| Glass in the view, turned until water appears, with distant terrain and without | Right from the first frame, 12 times of 12 |
| Water coming out from behind a wall, glass in the view, at 60 and at 260 frames a second | The first frame has the old order, the second the new one, 12 times of 12 |
| The window resized to 900 by 600, 1600 by 900 and back | As before it |
| The set refused by force | The reason logged once; 0 pixels differ from the switch off in what stands still |
| See-through parts, glass and water in one view, in each order, on the shaded path and without it | Both show on both sides of water, parts over glass on the same side |
| Rain and snow, on the shaded path and without it | As without them |
| Lit lamps that glow, before and behind water, by day and at night, on the shaded path and without it | The glow is as before; glass, ice and parts behind the same water show |
| A generated sea to the horizon with glass, ice, parts and glowing lamps in it and in the air before it, by day | Only the faces of glass and ice under the surface differ from the old order |
| Another mod's glass and fluids (GregTech CEu: tempered glass, two oils, natural gas) | Show behind water |
| Cubes that near and distant terrain both draw | No flicker or doubled face; glass and ice behind water show |

Frame time at 1280 by 720 on an RTX 3060, medians of 5,200 frames each way, turns of 60 frames interleaved. The first
five are in a closed room. The last five are of an earlier build, which also asked the driver for the picture's depth
attachments in every frame:

| View | CPU ms, off | on | GPU ms, off | on |
|---|---|---|---|---|
| Nothing | 0.239 | 0.239 | 0.156 | 0.156 |
| Glass, no water | 0.182 | 0.182 | 0.150 | 0.152 |
| Water, no glass | 0.203 | 0.203 | 0.150 | 0.150 |
| Water behind a wall, glass in view | 0.183 | 0.184 | 0.161 | 0.164 |
| Water and glass | 0.177 | 0.189 | 0.154 | 0.160 |
| An ocean with ice, from above | 0.389 | 0.410 | 0.416 | 0.438 |
| The same, low over the water | 0.313 | 0.334 | 0.312 | 0.337 |
| A glass base under water, from inside | 0.709 | 0.718 | 0.729 | 0.736 |
| The same, from above the water | 0.379 | 0.394 | 0.364 | 0.387 |
| The same, from the water beside it | 0.661 | 0.672 | 0.679 | 0.689 |

At larger sizes the cost is the pixels that the second draw fills, and it is the graphics card's. Means over 15,600
frames each way at 2560 by 1440 and 10,400 at 3840 by 2160, off, on, off and on in separate runs of the game that agree
within 0.01 ms; an ocean with floes, and a base of clear and colored glass under it:

| View | GPU ms, 2560 by 1440, off | on | 3840 by 2160, off | on |
|---|---|---|---|---|
| The ocean, from above | 0.488 | 0.554 | 0.777 | 0.961 |
| The base, from the water beside it | 0.446 | 0.539 | 0.883 | 0.989 |
| The base, from inside, looking through its walls | 0.630 | 0.867 | 1.171 | 1.726 |

The processor's time is 0.10 to 0.19 ms. Off and on differ in it by at most 0.015 ms, up in some views and down in
others, and two runs with the same setting by as much. There is no target or copy of its own, and no more graphics
memory was in use with it on.

Limits:

- Where glass stands before water, the alpha left in the picture is water's cover, not the glass's own alpha, which the
  single draw left there: the set's alpha is masked in step 3, and the composite writes it. The colors do not depend on
  it.
- See-through parts are drawn after the sorted layer, as the game does, so a part shows over glass that stands before
  it. Water does not change that: on each side of it parts come over glass.
- With several water surfaces in a pixel the nearest alone counts, as in 21.4: glass between two shows as if the second
  were not there, and glass behind both is tinted once.
- Distant ice and glass are opaque in distant tiles and stand in the scene before the pass. A cube drawn by both near
  and distant terrain (28.9) is so with or without this.
- With `quadrature.terrain.water=sorted` nothing changes: water and glass are sorted together, by quads.

## 22. Edits from afar: design

Work order P4-R1, for services S2 and S3 ([PLAN.md](PLAN.md)). Distant tiles are sampled from the terrain
preview, which is a pure function of the seed and the world's definitions; terrain that differs from it is not seen
from afar. This section says what counts as different, where it is recorded, how it reaches a client, how a tile
takes it in, and what it costs. It is built as section 25 describes; where the build differs, this section says so.

### 22.1 What exists, 2026-11-25

Read in the main checkouts of Cubature, Riven and Quadrature; nothing was changed.

- **No record of difference from generation.** A cube's `isModified` (Cubature's `Cube.java`) means changed since
  it was read from disk; saving clears it and it is not written. The cube's record holds `populated`,
  `isSurfaceTracked`, `fullyPopulated` and `initLightDone` (`IONbtWriter`), none of which says whether blocks changed
  after generation. `ICubeClassification` and `regeneratesUnchanged` only let untouched empty cubes go unsaved, so a
  cube's presence in `region3d` means generated or touched, not edited.
- **What a client receives is the held box.** Whole cubes, block changes, light and heightmap updates are sent for
  cubes in the held box only. Outside it a client has the preview and `surfaceHeights` with the preview allowed.
  Cubature lists server tiles for far terrain as not built (its `CUBE-SOURCE.md`, `CLIENT-PREVIEW-DRAFT.md`).
- **Change hooks.** The client has the cube source's listener (loaded, unloaded, changed, with kinds and bounds).
  The server has Forge's cube load and save events and the watcher's block changes, which cover watched cubes only.
- **Riven** has no notion of edits and builds no structures; the preview differs from generated cubes only where it
  shows rock for what is buried (lava, air under water, deep realms). Other mods' generation the client cannot
  evaluate is the second source of difference.
- **Quadrature** is a client mod (`clientSideOnly`). A tile is filled by `DistantWorkers` through a column consumer
  into `RunTile`, which takes runs from any source in column order; it is not kept after meshing. `TileSchedule`
  builds a wanted tile once; its generation is the whole world's. `RunMesher`'s exposure rule is built and unused.
  No reducer from cubes to runs exists.

So the server side is Cubature's, which already serves the preview's vocabulary of runs, and the client side is
Quadrature's.

### 22.2 What counts as edited

A cube is **edited** when a block in it changes after the cube is fully populated, by any cause: a player, a
machine, an explosion, a command, another mod. Generation, population and light do not count, nor do entities or
block entities' own data. Built, the mark is the edit version Cubature's change bus keeps with each cube
(`editVersion`, saved with it), and the changes come from the bus's `edits()` filter, which also leaves out a cube's
settling window after population. A cube does not leave the index when it equals generation again (a later
refinement; not needed for S2).

Beside the mark, the server keeps an **index of edited cubes** with a version for each, so it can answer "what is
edited here, and since when" without reading cubes. Built, it is one file for each dimension, not a part of each
region file, and the version is the change bus's counter, which only grows, not the world time. Edits outside a
fully populated cube, which generation will overwrite, are not marked.

### 22.3 Runs of an edited cube

The server reduces an edited cube to the preview's vocabulary: for each of its 16 by 16 columns, the runs of its
16-block span (a top and a block state; the client gives the kind), the same calls a preview sampler makes. The
reduction is made when the cube is written and kept in the index, so a join or a far request reads no cube.

A reduction applies the exposure rule before it is sent (`RunMesher`'s rule, run on the server): space counts only
where it is reachable from the open sky. Built, the open sky is read from the opacity height map of the cube's
column and of the columns beside it (25.1), in place of a tile's top and sides. A sealed room is sent as rock. So a buried base is not
shown to every client of the server, which is also the multiplayer answer to who may see what (22.7).

### 22.4 How it reaches a client

One path for single player and a dedicated server: the integrated server answers through the same messages, which
stay in the process.

1. **Index at join and on approach.** The client asks for the edited index of the area its rings reach, by level 0
   tile (64 by 64 blocks): for each tile with edits, the highest version in it. The answer for an untouched world is
   empty, and for a built-up one a few kilobytes.
2. **Patches on demand.** For each wanted tile whose index version is newer than what it holds, the client asks for
   that tile's patch at the tile's level: the server reduces the edited cubes' runs to the level's cells (22.5) and
   sends only cells that hold an edit. A patch is bounded by the tile's 64 by 64 cells whatever the number of edits
   under it.
3. **Changes while playing.** When a block changes in a fully populated cube, the server marks it and bumps the
   index, and once a second sends the changed tile keys and versions to clients whose rings reach them. Clients ask
   for the patches as in 2. Inside the held box nothing changes: near terrain already has the cubes.

Requests are queued like tile builds: the nearest wanted tile first, a budget of messages a second, and a patch is
dropped when its tile stops being wanted.

### 22.5 Merging into a tile

A patch replaces vertical spans: for each patched cell, the runs between the bottom and the top of the edited cubes
under it replace the preview's runs there, and above and below the preview stands. At level 0 a span is a cube's 16
blocks; at a coarser level the cell's span is the union of the edited cubes' spans in its footprint.

Reducing a cell wider than a block needs a rule for which block stands for the cell. The preview's footprint rule is
Riven's own; the overlay's is Cubature's server code and must give the same answer where an edited cell meets an
unedited one, or the seam shows. **Answered (P4-B1, 25.2):** one rule of Cubature's, which asks nothing of the
generator: in each cube layer of a cell, the written column nearest the cell's middle, which is the column the preview
is sampled at, stands for the cell.

Tiles are kept, not sampled again: a collapsed `RunTile` is small (2.7 to 4.6 runs a column, section 1) and is kept
in memory beside each resident tile, and on disk with the store of S4. A patch splits runs at the span's ends,
replaces, collapses again and meshes: about a millisecond, against 340 ms to sample a tile. An edit invalidates one
tile at each level whose tile covers it, eight at most, through a version kept per tile key in `TileSchedule` in
place of the whole world's generation. A tile on disk is valid while its preview version and its overlay version
match the index's.

### 22.6 Cost

- **Server tick.** Marking is a version and an index entry per changed cube, done at the change. Reduction runs off
  the tick on a cube copy: 4,096 cells and the exposure walk, estimated at tens of microseconds a cube (near terrain
  meshes a cube in about 1 ms with block models). Patches at coarse levels reduce cached runs, not cubes. Measured on
  Quadrature's own runs: the tick phase `FAR_VIEW` against the rest of the same server's tick, and the overlay on
  against off on one instance and world (25.5).
- **Bandwidth.** An untouched world sends nothing but empty index answers. A patch is at most 64 by 64 cells of a few
  runs each, a few kilobytes compressed; a client's ring of about 900 tiles over a large build is bounded by the tiles
  that hold edits, not by the number of edited cubes.
- **Client.** Kept run tiles cost memory where they buy rebuilds without sampling (the memory priority of Phase 4);
  a patch costs a re-mesh.

### 22.7 Who may see what

The server is the only source of edits; a client sends none. The exposure rule (22.3) keeps sealed space out of
patches. A server may also limit the reach of the index it answers or leave the overlay off; a client then shows
generation, as today.

### 22.8 What Cubature must add

Written as a requisition to Cubature: the edited mark and its index (22.2), the cached reduction with the exposure
rule (22.3), the index and patch messages and the change notices (22.4), and a client call through which Quadrature
receives patches in the preview's run vocabulary. Built in Cubature as the far-view stream, milestone 3 of its change
bus (its `CHANGE-BUS.md`). Quadrature adds per-tile versions, kept run tiles, the merge and the request queue (22.5,
25.3).

## 23. Fill spikes, measured

Work order P4-V1. The eleventh run found bursts of 7 to 10 frames of 57 to 104 ms while tiles filled, outside every
stage of the world pass, not ticks and not collector pauses (19.2). Measured again, 2026-11-25: the arrival
tour on a fresh copy of the instance (seed 2485331, scale 4, 1280 by 720, the targets made, the shaded path on), with
the frame tail (`quadrature.distant.frameTail`), the driver's messages (`quadrature.glDebug`) and a flight recording
of the client thread (`-XX:+DebugNonSafepoints`). The recording's first 100 s hold the join and the fill; the
second chunk was cut by the client's exit and is not read.

**When.** Spike seconds came in two stretches, 12:17:03 to 12:17:23 and 12:17:36 to 12:18:01 (the join at 12:16:53),
bursts of up to 18 frames at or over 25 ms in a window of 120, the worst 113.6 and 121.1 ms. Between them, 12:17:24 to
12:17:35, no frame reached 20 ms although tiles were stored at the fastest rate of the fill (54 to 183 stored).

**What runs with them: new materials.** The materials met (the summary's count) rose from 70 to 245 in the first
stretch, stood at 246 through the quiet one, and rose from 268 to 308 in the second; after 12:18:03 they stood and the
spikes stopped. Tiles stored do not follow the spikes; materials do.

**Where the client thread is.** Client samples were sorted by the first frame outside the GL binding and the JDK, and
spike seconds compared with quiet ones (the recording read through the JDK's `jdk.jfr.consumer`, a second counted
as a spike second when its frame tail shows new frames at or over 33 ms):

| Where | Spike seconds | Quiet seconds |
|---|---|---|
| The swap (`Display.update`, `SDL_GL_SwapWindow`), waiting in the driver | 24% | 14% |
| `DistantMaterials.refresh`, in `glGenerateTextureMipmap` | 12 native samples, about 240 ms | none |
| Near terrain's frame (search, commands, translucent, the entity passes) | 20% | 25% |
| Cubature's loaded-cube lookups, called from the entity passes | 18% | 19% |

The swap waits for work the GPU was given outside the timed stages. `refresh` runs in `Distant.prepare` whenever a
tile brings states not met before: it colors them, writes their two image layers, sends the whole table again with
`glNamedBufferData` and then calls `glGenerateTextureMipmap` on the whole image array, 2,048 layers of five levels,
whatever number of layers changed. Arriving tiles bring new states frame after frame while the fill reaches new
ground, which is a burst.

**Ruled out.** No collector pause reached 5 ms (ZGC's cycles ran every 3 s through the fill, concurrently). No
driver message of moved memory or of performance came in the spike seconds. No slow placement of near terrain was
logged then. Client ticks were 0.1 ms.

**Fixes, ranked by what they should save** (1, 3 and 4 built since, below):

1. Write each new layer's five levels from the CPU at upload (16 by 16 texels and its halvings) and drop
   `glGenerateTextureMipmap`. Removes the whole-array regeneration that runs with every burst.
2. Fill the table before tiles arrive: the preview's states are known at a join (Riven's material kinds list them),
   so `refresh` meets them once, in the frame of the join, and none during the fill.
3. Keep the table's buffer at its capacity and write only the new entries (`glNamedBufferSubData`), so a refresh
   does not reallocate it.
4. Bound `refresh` to a number of new states a frame, the rest the next frame, should states still arrive late.

P4-V1 is done when the 99th percentile on arrival is under S8's bar, set from Quadrature's own runs with distant terrain
off (section 27). The entity passes' walk over loaded cubes is a steady cost, not a spike, and is left to near terrain.

**Built (P4-B4, 2026-11-25): fixes 1, 3 and 4.** Each new material's two images are written with all five levels,
the smaller ones box means made on the CPU (`MaterialTable.halve`); `glGenerateTextureMipmap` is gone. The table's
buffer is written in place and made again, zeroed, only when it outgrows its capacity. A frame colors at most 32 new
materials (`quadrature.distant.materialsAFrame`); the rest draw black for the frames their turn takes. Fix 2 needs the
preview to list the states it can emit, which Cubature's interface does not: asked of Cubature and the world
generator, not built.

**The run again,** with the same switches, the recording included, on a fresh copy of the same instance:

| Over the first 75 frame-tail lines after the join | Before | After |
|---|---|---|
| Lines whose window holds a frame at or over 25 ms | 33 | 2 |
| Most such frames in one window of 120 | 18 | 2 |
| Worst frame | 121.1 ms | 65.6 ms |
| Highest 95th percentile | 58.8 ms | 20.3 ms |
| The first view settled, after the join | 107 s | 94 s |

The two left are the join's first frames. Later single frames of 180 to 320 ms fall at each view's capture, which
collects the heap and writes the image, in both runs alike. All four views are identical to the run before on every
pixel.

## 24. Tiles kept on disk

Work order P4-B2, service S4 ([PLAN.md](PLAN.md)). A tile's runs are written to disk once sampled and read back at a
later join, so the first picture after a join comes from disk while the preview is still cold (section 19: 19 to 22
seconds to the first sampled tile, about 107 to all of them).

### 24.1 Versions in the schedule

`TileSchedule` has no world generation any more. Each build it hands out has a **ticket**, a number never handed
out before (`ticket`); a result is accepted only with the ticket of the build the schedule waits for, so a result of
a cancelled build, or of one made before a `reset`, is refused whatever came since. Each tile key has a **version**,
0 until `changed(key, version)` moves it forward; a build is made for the version its tile had when it was handed
out, and a stored tile keeps the version it was built for (`storedVersion`). When the version moves past a stored
tile's, the tile is built again while it stays stored and drawn, and the new result takes the old one's place; a
result built for an older version than the tile's is refused and the tile handed out again; a failed tile is tried
again. A key need not be wanted: its version is kept for when it is. `rebuild(key)` builds a stored tile again for
the version it has. `reset` forgets tiles and versions. `TileKey.containing(level, x, z)` gives the tile of a level
that holds a block column, the eight keys an edit invalidates.

This is the interface the overlay of edited terrain (P4-B1, section 22.5) is to use: it passes its index's version
for a tile key to `changed`, and reads the stored tile's runs to merge its patch into.

### 24.2 Runs kept beside each stored tile

A task keeps the tile it sampled, buried strata joined, as `TileRuns`: a copy that does not change, a run in one int
(its top above the floor in 12 bits, its kind in 3, its material in 13), each column's first run, and the tints as
chars. It travels with the mesh (`BuiltTile.runs`) and stays beside the stored tile (`Resident.runs`), so the tile
can be written to disk, compared, merged and meshed again without sampling (`TileRuns.into` fills a `RunTile` for
the mesher, and the mesh is the same record for record, `TileRunsTest`). The frame log gives what the kept runs
take.

### 24.3 The store

- **Where.** Under the game's own folder, `quadrature-distant/`, never in a save: a folder for each world, named for
  the save in single player and for the server's address otherwise, and in it one for each dimension. A tile is a
  file of its own, `L<level>/<x>_<z>.tile` (`TileStore`). `-Dquadrature.distant.store.name` names the world's
  folder in place of either, for a server whose address changes between sessions of the same world (the lab's
  server takes a free port each session); `-Dquadrature.distant.store.dir` moves the root;
  `-Dquadrature.distant.store=off` turns the store off.
- **The file** (`TileFile`). A header (a mark, the format, the tile's key, the preview's version, the overlay's
  version, the body's lengths and the CRC-32 of the compressed body) and a deflated body: the tile's level, origin,
  floor and ceiling, the names of the materials and tints its runs use, each column's count of runs, the runs, and
  each column's tint. Materials are written as their block states' names and tints as their biomes' names, so a file
  is read in any session and each name takes that session's number; a name the session does not know makes the file
  unusable. The mesh is not kept: meshing a tile's runs again costs milliseconds and its records hold a session's
  material numbers.
- **When.** A task that is to build a tile first reads its file, if one holds it for the present preview version and
  the overlay version the schedule gives the tile; otherwise it samples the preview, hands the tile over, and then
  writes the file. Both happen on Cubature's client preview pool, in the schedule's order, never on the client
  thread; the client thread opens a world's store from what the game holds in memory and touches no file. A file is
  written whole beside its place and moved there, so it is the old file, the new one or none.
- **Robust.** A file that is cut short, fails its checksum, does not inflate or does not add up to a tile is deleted
  and its tile sampled; so is one for other versions or naming what the session does not know. A test flips every
  bit of a file's body and the header's bytes one at a time and reads noise: nothing else escapes (`TileFileTest`).
- **Bounded.** The root, every world's folder together, holds at most `-Dquadrature.distant.store.mib` (2,048 by
  default). A write that takes it over deletes the files used longest ago, in any world, until it holds nine tenths;
  reading a file counts as using it (`TileStoreTest`).

### 24.4 What the preview's version is

Cubature's preview interface says nothing of what fixes its output. The offer a server makes at a join carries the
generator's own identity of the preview, a hash of everything the preview depends on (`ClientPreviewOffer.identity`),
but Cubature hands it to the factory and keeps it from the cube source; in single player the preview is the server's
generator, with no offer at all. So the version is a hash of what the client knows: the format, the world type, the
dimension, the tile's heights, the seed and generator options where the client has them (single player only: a
server sends its clients neither), every mod loaded and its version, and the world folder's salt, a random number
kept in the folder. On a server the hash cannot see a world made again with another seed under the same address, nor
a generator changed under the same version. Hence the check:

**The store checked against the preview.** The first finest tile read from disk in a world is built again by
sampling (`TileSchedule.rebuild`) while the copy from disk is drawn, and the two are compared column by column
(`TileRuns.columnsDiffering`). Equal, the store agrees for the rest of the session. Different, a new salt is written,
which makes every file of the world stale at once, and every tile is let go and built again from the preview. The
tile the check samples is level 0 beside the viewer, which a cold join samples early anyway.

**Asked of Cubature:** the preview's identity through the cube source (the offer's identity on a server; on a
single-player client the generator's), with which the version would be exact and the check's sample unneeded; and
work on its client preview pool before the preview is built, which would let a join read its tiles while a server's
client still builds the preview (24.6).

### 24.5 The log

At a join two lines say when the first picture was drawn and when every tile the selection wants was stored, from
the world's first frame and from its preview's arrival, and how many tiles came from disk; the check's outcome is
logged. With `-Dquadrature.frameLog=true` the summary adds tiles read and sampled with each one's time, the kept
runs' memory, and the store's reads, absences, stale and unreadable files, writes, bytes on disk and evictions.

### 24.6 Measured, 2026-11-28

Two sessions of the arrival tour on one instance and world (seed 2485331, scale 4, 1280 by 720, the targets made and
the shaded path on, textures still, the frame tail logged), on that build, each on a fresh copy of the instance with the
store's folder named for the world: first with the folder empty, then with it as the first session left it. Workbench
ledger runs 472 and 473, finding `tile-store-first-picture`.

| From the preview's arrival | Cold start | Warm store |
|---|---|---|
| The first distant picture | 2.5 s | 0.05 s |
| Every wanted tile stored (912) | 107.1 s | 4.7 s |
| The first view settled | 108 s | 16 s |
| Tiles sampled, read from disk by then | 928, 0 | 22, 943 |
| After the far jump, every wanted tile stored | about 30 s | about 5 s |

- **The picture.** The four settled views of the warm session are identical to the cold session's on every pixel
  (`frames.compare`, profile exact). The check sampled the level 0 tile beside the viewer again and found it equal to
  its copy on disk, a second after the first picture and before the last tile was stored.
- **What a join waits for still.** The preview on the lab's server is built by the client after the join: 2.9 and 3.2
  seconds from the world's first frame in the two sessions. Tiles are read on Cubature's preview pool, which takes
  work only once the preview exists, so the first picture came 3.3 seconds after the world's first frame where it
  could come with it (24.4).
- **Frames on arrival.** From the preview's arrival to the last tile stored, no one-second window of the frame tail
  held more than one frame at or over 25 ms in either session: the worst was 34.6 ms cold and 46.0 ms warm, the
  highest 95th percentile 9.8 and 10.9 ms. After the far jump the warm session stored its tiles in five seconds and
  had windows of 4 and 6 such frames (worst 37.5 ms) where the cold session, storing them over thirty, had 3 and 1
  (worst 30.2 ms); the capture's own frame, 250 to 311 ms, falls in both.
- **Cost.** Writing a tile took 1.95 ms on a pool thread and reading one 1.09 ms, meshing 1 ms either way. The 1,444
  tiles of the cold session took 12.6 MiB on disk, about 9 KiB a tile. The kept runs took 78.4 MiB of heap beside 912
  stored tiles.

## 25. The overlay, built

Work order P4-B1, services S2 and S3 ([PLAN.md](PLAN.md)), built from the design of section 22: the server's side
in Cubature, as the far-view stream of its change bus (milestone 3 of its `CHANGE-BUS.md`), and the client's side
in distant terrain.

### 25.1 The server

- **What is edited.** Cubature's change bus journals every block change in a fully populated cube outside
  generation, population and the settling window after population, one change per cube per tick, each with the
  next version of a counter saved with the world. The far view subscribes to it with the `edits()` filter.
- **At the change, on the server thread,** it copies the cube's blocks and the surfaces of the cube's 18 by 18
  block columns: one above the highest block of any opacity, read from the loaded columns' opacity height maps. The
  copy goes to the far view's one worker thread, which does everything else.
- **The runs.** The worker reduces the copy to the preview's vocabulary: for each of the 256 columns, the runs of
  its 16 blocks, each a top and a block state.
- **The exposure rule.** Space is a block whose material is not opaque (air, plants, leaves, glass, liquids). A
  stretch of space counts when part of it lies above its column's surface, when it lies on a side of the cube and
  part of it lies above the surface of the column beyond, or when it overlaps in height a stretch beside it that
  counts. Space that does not count takes the opaque state under it, or over it, or stone. So a sealed room or a
  mine is sent as the rock around it, and a window or an open door lets the sky into a house. It is `RunMesher`'s
  exposure rule with the open sky read from the height map in place of a tile's top and sides.
- **The index.** Each edited cube keeps its latest version, the block columns its edits wrote (each written 4x4x4
  sub-block of the change's mask marks its 4 by 4 columns, joined over every change) and its runs, by level-0 tile
  (64 by 64 blocks) with the highest version in each. A cube joins at its first edit unless its runs are all opaque
  and every surface over it and around it lies above its top, where generation shows the same; once in, it stays.
  The index is written with the world to one file for each dimension.

### 25.2 The footprint rule

The open question of 22.5 is answered with one rule, Cubature's, which asks nothing of the generator. A patch holds,
for each cell of the tile and its apron and each cube layer where an edited cube's written columns fall in the cell's
footprint, that cube's 16 blocks as runs; elsewhere the preview stands. In such a layer one block column stands for
the cell: of the written columns in the footprint, the one nearest the cell's middle, ties to the lower z and then
the lower x.

- The middle is the column distant terrain samples the preview at for the cell (`cell / 2` from its corner on each
  axis, `DistantWorkers`). Where an edit covers it, the cell takes that very column's blocks, so it meets the
  preview's cells beside it as generation meets them, and no seam is made by the rule.
- Where an edit misses the middle it still shows, standing for the whole cell, as a preview cell stands for features
  smaller than it. A structure therefore grows by up to a cell at its edges, at the coarse levels only where it is
  smaller than a cell.
- At one block a cell is its column. The preview's own rule for features smaller than a cell (Riven's stand canopy)
  stays the generator's; a patched cell shows its column's real blocks instead, which is a difference of a few blocks
  where the edited cube holds trees.

### 25.3 The client

- **Versions.** `OverlayTiles` keeps, for each wanted tile, the index's version (the highest of the level-0 tiles
  under it, as Cubature's client keeps them for every level), the version of the patch held and the version the
  stored tile holds; the schedule's version of the tile (24.1) is the one its builds are made for. A tile not stored
  yet takes the index's version in the schedule at once, so its first build reads a file of the store written for
  that version (24.3) and needs no patch. A stored tile's version moves only once a patch at least that new is held,
  and the schedule then builds it again while it stays drawn, with the patch.
- **The queue.** A wanted tile whose index version is newer than the patch held and any request on its way is asked
  for, nearest the camera first, at most 32 a second and 16 on their way at once
  (`quadrature.distant.overlayPerSecond`, `overlayAtOnce`). A request unanswered for 10 s is asked again; after
  three, the tile is given up on until its index moves. A patch that arrives for a tile no longer wanted, or older
  than the one held, is dropped.
- **The merge** (`RunPatch`). A patch's spans replace the tile's runs over their heights, clipped to the tile's,
  and the tile's runs stand above, below and between them; the strata are joined again after. A build with a patch
  lays it over the stored tile's kept runs (24.2) when it has them, with no sampling, or over the tile it samples;
  a later patch may go over runs that hold an earlier one, since it holds every span the earlier one did (25.1:
  cubes never leave the index, and written columns only gather). A stored tile that holds an older patch than the
  one held is built again so, four a pass.
- **On disk.** A tile is written to the store for its schedule version only when the runs hold a patch at least
  that new, so a file for an overlay version always holds that version's edits. The store's check (24.4) compares
  only a tile that holds no patch with the preview sampled again.
- **The settled picture** waits for the overlay too: a tour's capture counts patches still to come for wanted tiles
  and stored tiles that hold an older patch than the one held, so a view of a build is captured once its patch is
  drawn.
- `-Dquadrature.distant.overlay=off` draws the preview alone; `-Dquadrature.overlayLog=true` logs each patch as it
  arrives and as it is drawn, with the epoch milliseconds, and Cubature's `-Dcubature.farViewLog=true` the
  server's reductions, patches and index messages the same way.

### 25.4 One path for single player and a dedicated server

The client states the square its rings draw over (its center and `drawnTo`); the server answers with every edited
level-0 tile in it, clipped to its own reach (`farViewRadius`, 32,768 blocks), and once a second sends each player
whose square holds tiles whose versions moved a notice of them. Requests and patches follow, all as Cubature's
messages; the integrated server's stay in the process, so single player takes the same path. The server sends runs
only: the rest of the picture is sampled from the seed on the client, as before.

### 25.5 Measured, 2026-11-29

Two sessions of the tour `overlay-build-2485331` on one instance and world (seed 2485331, scale 4, 1280 by 720,
textures still, the overlay's and the far view's logs on), Riven's launch on Cubature's standalone world: a dedicated
server and its client on one machine. Cubature's far-view branch and this one stand in, Quadrature built against
that Cubature. The tour looks east from 2 km (-5000.5, 180, 12000.5), flies to the site, fills a 32 by 32 by 160 gold
tower from Y 40 to 199 at x -3016 to -2985, z 11984 to 12015 with five `fill` commands, and looks from 2 km again.
Workbench ledger runs 476 and 478, finding `p4-b1-overlay-from-afar`.

| | First session, fresh world | Second session, the same world |
|---|---|---|
| The fill's 66 cubes reduced, off the tick | 0.19 to 2.7 ms a cube; 19 buried cubes left out as sealed rock | none (the fills change nothing) |
| From the fill to the notice at the client | 0.56 s | |
| To the patches received (8 tiles, levels 0 to 6) | 0.66 s | 0.15 s after the answer at the join |
| To the stored level-0 tiles drawn with their patches | 0.67 s | |
| The tile drawn at 2 km (level 3), built with the held patch once wanted | 2.2 s after the player left the site | 52 s after the join, as the first view's tiles arrived |
| The view from 2 km against the view before the fill (`frames.compare`, profile near) | 0.02% of pixels changed, all on the tower | equal to the first session's after view (0% over the threshold) |
| `FAR_VIEW` in the server's tick, mean and 95th percentile | 0.012 and 0.008 ms over the minute of the fill; 0.002 and 0.006 ms idle | 0.003 to 0.004 ms |

- **Within a stated time.** A stored tile takes a build within the notice's second and a round trip: 0.67 s here,
  at most about 1.1 s while the client is near the server. A tile that is wanted only later, as one at 2 km is once
  the player has left, is drawn with its first build, the patch held already. The second session's first view showed
  the tower from the index read at the server's start (47 cubes over 2 tiles in 6 ms) and answered at the join.
- **The tick.** Over the minute of the fill the far view took 14 ms of the server thread in all, about 0.2 ms for
  each cube copied with its surfaces, almost all in the fill's tick; outside it a few microseconds a tick, the
  sending of messages. Everything else ran on the far view's worker.
- **Not run:** single player, whose integrated server answers through the same messages (Workbench's launches are a
  dedicated server and its client); a large paste; a server under many players. The tile store's folder is named for
  the server's address, which takes a new port each session, so the second session sampled its tiles again (24.3).

### 25.6 Left

- A tile's version is that of its own footprint, so an edit in a cell beside a tile does not bring the tile's apron
  up to date until the tile's next patch; the tile's skirts close the side meanwhile.
- A cube's runs are made again only when it is written: a neighbor that opens it to the sky does not.
- A cube does not leave the index when it equals generation again.

## 26. Far shadows from distant tiles: the data form

Work order P4-R2 ([PLAN.md](PLAN.md)), under D30 and D31. Near shadows come from the light's depth and the rays
through the occupancy bricks (ARCHITECTURE 4.7, 5.2), which reach only the held box, 320 blocks from the player at
radius 20. A shadow cast by distant terrain, onto distant or near ground, needs distant terrain's own data. This
section chooses that data's form, says how a frame reads it, what it costs and what P4-V3 reserves for it, what the
tile store must keep for it, and what the preview must add for distant emitters. Nothing here is built; Phase 5 builds
it. Figures called estimates are worked from measured rates, not measured.

### 26.1 What the data must answer

From a point, toward the sun or the moon: blocked, filtered, or lit. Opaque runs block. Leaves filter, by the
sky-light rule of section 2 (one fifteenth a block). Water, detail runs and air pass; light under water is the water
set's (21.4). The rays are long and cross tiles and levels: at a sun 5 degrees up, a ridge 200 blocks above a valley
shades 2.3 km of it, and 1,000 blocks of relief 11.4 km. At reach 384 the ring set is 900 tiles of 64 by 64 columns at
levels 0 to 7 (sections 1 and 3), cells of 1 to 128 blocks.

### 26.2 Three forms weighed

Memory is given for the 900 tiles of the rings and for the 1,152 tiles of full squares a walk needs (26.3). Frame
costs are estimates at 2560 by 1440 on the RTX 3060.

| Form | A column | Memory, 900 / 1,152 tiles | Frame | Against the runs |
|---|---|---|---|---|
| Height field per tile, the form of 26.3 | 32 bits; a column that is not plain also has its intervals, 32 bits each, in a list of 2,048 words a tile | 21.1 / 27.0 MiB (16 KiB of words and 8 KiB of list a tile) | A ray from each pixel at half resolution on each axis: 1.2 ms | The same answer, while the list holds every column that is not plain |
| A coarse light layer: one more layer of the light's depth for each level, drawn from the tiles | 2,048² texels a level, 3/8 of a cell at reach 384 | 128 MiB, 256 with the scratch that drawing over frames needs, whatever the tiles; four times as much at reach 768 for the same texel | Redrawn for every 0.1 degree the light turns, every 0.33 s of a 20-minute day: 5 to 16 million faces (1.4 to 4.3 a column, section 5), 5 to 15 ms at the distant line's 0.93 ms a million, 0.2 to 0.5 ms a frame over 32 frames, every frame | Exact to what is drawn, but the shadow moves in steps: at a sun 5 degrees up a step moves the end of a 200-block ridge's shadow by 46 blocks |
| A march over run columns: the runs on the GPU | A 16-bit offset and 32 bits for each interval that blocks or filters, 1 to 4.6 of them (the collapsed runs, section 5, bound it) | 24 to 82 KiB a tile: 21 to 72 / 27 to 92 MiB | Two dependent loads a node: 2.4 ms | Exact |

The ray's estimate: 921,600 rays (1280 by 720) at about 20 nodes a ray, at the 15.6 billion nodes a second the brick
walk reaches for rays toward the sun (research R4, 7.8); 518,400 rays and 0.7 ms at 1920 by 1080. A node of the height
field is one 32-bit load and a comparison, which is what a brick walk's cell costs. Twenty nodes is a ray at a
middling sun over local relief of a few tens of blocks; a ray passes a tile whole once it is above the tile's highest
top (26.4), so cells are walked only near its start. At a sun 5 degrees up in mountains it may be three times that,
and then a quarter of those pixels is traced each frame and the rest taken from the frame before by the temporal
pass's reprojection (ARCHITECTURE 4.8).

**Recommended: the height field per tile, confirmed,** in the form below. It takes a fifth of the light layer's memory
or less and grows with the tiles, not with a light box; it reads each frame's light, so it never steps; and it is
exact wherever the run columns are, in a third to all of their memory and half their loads. The light layer stays the
fallback (26.4).

### 26.3 The form: a word a column, leaves as a band, and exact columns

Each column of a tile has one 32-bit word. Heights are blocks above the tile's floor; a tile is at most 4,096 blocks
tall and a top is exclusive, so a height takes 13 bits.

| Bits | Field |
|---|---|
| 0 to 12 | The top: the top of the highest run that blocks or filters, opaque or leaves; 0 where none does |
| 13 to 25 | The opaque top: the top of the highest opaque run |
| 26 to 29 | Leaves: the blocks of leaves in a band directly under the top, 0 to 15, saturating; 15 filter all light, as in the sky-light rule |
| 30 | Exact: the column is not plain. Bits 13 to 29 then hold the index of its first interval in the tile's list (11 bits) and their number (6 bits) |
| 31 | Spare |

A column is **plain** when, above its lowest space, it is opaque up to the opaque top, then space, then at most one
band of leaves ending at the top. That covers open ground, a cliff, a water bed and the common crown over open ground,
whose gap under the leaves passes a low sun. A column is not plain where an opaque run stands over space (an overhang,
an arch, the lip of a cave mouth), where leaves lie in two bands, or where leaves stand under an opaque run.

**The list** holds, for each column that is not plain, one 32-bit word for each interval that blocks or filters, from
the top down: its bottom (13 bits), its top (13 bits), its kind, opaque or leaves (2 bits), 4 bits spare. A tile has
2,048 words, 8 KiB. A column that does not fit is written as opaque from its top down, which makes its shadow longer
and never lets light through, and is counted.

Beside the words each tile keeps its highest top (16 bits) and each level the highest top in its square.

- **Derived on the build thread.** The words and the list are taken from the collapsed `RunTile` after meshing, beside
  the tints, and travel with the built tile. `collapseBuried` joins only opaque runs at or below the lowest space of
  the column and its four neighbors, so every interval the words need survives it. One pass over 2.7 to 4.6 runs a
  column is estimated at tens of microseconds, against 1.5 to 4.1 ms (the medians of section 5) to mesh the tile.
  Nothing runs on a thread of Quadrature's own.
- **On the GPU, a square for each level.** A level's tiles lie at the ring's even tile positions, 12 by 12 at reach
  384 (8, 16 and 24 a side at 256, 512 and 768). Each level is a layer of a two-dimensional array texture of unsigned
  32-bit words, 768 by 768 at reach 384, a tile's slot found by its position wrapped by the square's side, so that
  moving the square moves nothing, as the scene's lookup is addressed (ARCHITECTURE 5.1). The lists are one buffer
  texture, 2,048 words a slot. Both are written through the driver, never mapped and never read back.
- **Full squares.** A ring is its level's square less the square of the level below, but a walk at one level crosses
  the whole square. Each tile of the hole is derived from its four children, each cell taking the highest top, opaque
  top and leaves of its four and never exact: 36 tiles at each level above 0 at reach 384, 252 in all, 1,152 slots
  with the rings' 900. A tile that has not arrived is filled from its parent, each of its cells the word of the
  parent's cell under it, so a walk never meets a tile it knows nothing of. Both are a small compute pass when a tile
  is placed.

### 26.4 How a frame reads it

**The shadow ray (proposed).**

1. **Which pixels.** Every pixel of the targets whose path toward the light leaves what the light's depth and the
   bricks cover: distant pixels, and near pixels from where their ray leaves the held box. A pixel that near data
   already finds in shadow takes no far ray.
2. **Start.** The position from the depth target, lifted along the normal from the target by a quarter of the cell of
   its level; the level is the finest whose square holds the column, which is the level drawn there outside the
   crossfade. A near pixel's ray starts where it leaves the box, in level 0.
3. **The walk.** Across the level's cells in two dimensions along the light's horizontal direction, each step crossing
   the nearer of the next cell boundaries in x and z (Amanatides and Woo, as the brick walk does, ARCHITECTURE 5.2),
   the ray's height where it enters a cell worked out afresh from its origin, never accumulated. The ray climbs toward
   the light, so it is lowest where it enters a cell, and a column is a box of the cell's width: under the opaque top
   the ray ends blocked; in the band of leaves it counts the leaves it crosses; under the top of an exact column it
   tests the column's intervals.
4. **Nodes.** A tile whose highest top lies below the ray where it enters the tile is passed whole, and a ray above
   its level's highest top ends lit. Leaving its level's square, the walk goes on in the next coarser level from the
   same origin; past the outermost square the ray is lit. Like the brick walk, it reads one level of cells and one
   number for a larger node, not a hierarchy of heights.
5. **Result.** A light factor (1 lit, 0 blocked, one less a fifteenth for each block of leaves between) and the
   distance to what ended the ray, into a target at half the resolution on each axis, brought up to the picture by
   depth. Shading multiplies the light's term by the smaller of the near and far factors. Each frame's rays take that
   frame's light, so the shadow does not step as the light turns.

**The shadow-map pass (the fallback).** The coarse light layer can be drawn from the same words instead of from the
tiles' meshes: each column a box from its opaque top down, instanced from its level's words, with an exact column's
intervals as boxes of their own, into one layer for each level, by tiles over frames as the light's depth is drawn.
The words serve it unchanged. It is built only if the rays' measured cost exceeds their reserve, at the memory and
redraw cost of 26.2.

**Not proposed:** a sweep of the field along the light's direction that carries a shadow height from line to line, and
horizon angles kept for each column, including the two that would serve the single plane the sun and the moon travel
in (ARCHITECTURE 4.7). Either would read each column once a light step and almost nothing a pixel, and either lies
near claims in force (26.9). Whether either may be used is the user's decision.

### 26.5 Error against the run columns

- **Plain and exact columns:** none. The words with the list answer as a walk over the runs does.
- **A column the list cannot hold** is filled from its top down: under an overhang its shadow is too long; light never
  passes where the runs block it.
- **Cells wider than a block:** the words describe the preview's column for the cell (its footprint rule, section 1),
  so the shadow is the shadow of the terrain the picture shows, not of the world's blocks.
- **Derived tiles:** a cell of the hole is as high as the highest of its four children, so a shadow cast from inside
  the hole onto the ring around it can reach farther by the relief inside one child cell. A tile not yet arrived casts
  its parent's shadow until it does.
- **The crossfade:** a pixel drawn by the other level of the band reads its own level's word, which can stand off its
  surface by that level's relief inside a cell; the start's lift and a bias by level, tuned against frames in Phase 5,
  keep it from shadowing itself.
- **Edits:** inside the held box the bricks answer. Outside it, an overlay patch changes a tile's runs (22.5) and its
  words are taken again.
- **Not measured:** how many columns are not plain, by level. Phase 5's first step counts them on Riven's sampler at
  the two windows of section 5, sizes the list from the count, and checks the walk against a walk over the runs in
  `core`, to the bit, as the brick walk is checked against `BrickTrace`.

### 26.6 The reserve for P4-V3

Counted in distant terrain's line, since it grows with the reach and exists only with distant terrain, and added to
what P4-V3 measures for distant terrain on against off when S8's and S9's bars are set:

| Reach | Tiles of the full squares | Words | Lists | Ray targets at 2560 by 1440 | Video memory |
|---|---|---|---|---|---|
| 256 | 512 | 8 MiB | 4 MiB | 7 MiB | 19 MiB |
| 384 | 1,152 | 18 MiB | 9 MiB | 7 MiB | 34 MiB |
| 512 | 2,048 | 32 MiB | 16 MiB | 7 MiB | 55 MiB |
| 768 | 4,608 | 72 MiB | 36 MiB | 7 MiB | 115 MiB |

- **Ray targets:** two at half resolution on each axis, the frame's and the history, of two 16-bit numbers a pixel:
  7.0 MiB at 2560 by 1440, 4.0 MiB at 1920 by 1080, 15.8 MiB at 3840 by 2160.
- **GPU a frame:** 1.2 ms at 2560 by 1440 and 0.7 ms at 1920 by 1080 for the rays (26.2), and under 0.05 ms for the
  derived tiles.
- **Client thread:** a tile placed uploads its 16 KiB of words and its list, under 0.05 ms a frame at the fill's rate.
  **Build threads:** tens of microseconds a tile.
- **Heap:** none kept; the words are taken from the run tiles that 22.5 keeps.

### 26.7 What the tile store keeps for it

The store of P4-B2 serves far shadows from the runs it keeps (22.5): the collapsed runs of every column hold every
interval the words and the list need, so the words are taken again when a stored tile is loaded and meshed, and
nothing for shadows is stored. Beside the runs it must keep:

- **The tile's emitters** (26.8), from the preview and from overlay patches, under the same preview and overlay
  versions as the runs.
- **The runs whole, as collapsed,** never reduced further to tops or to meshes. A store that keeps meshes to skip
  meshing after a join keeps the runs beside them, or the tile's words and list beside the mesh (16 KiB and up to 8
  KiB a tile) under a version of the words' format.

Derived tiles (26.3) are not stored; they are taken from the stored tiles of the level beside them.

### 26.8 Distant emitters: the requisition

D31 asks for an emitter kind in the preview's runs and in the overlay's patches. Today Cubature's preview interface
(`ICubicTerrainPreview.ColumnConsumer.addRun`) takes non-emitting solid, transparent and light-filtering states and
still source water, and documents that other fluids and emitters fail; Riven's preview shows buried lava as rock
(22.1). A lava lake at night is dark from afar, and a town's torches, smaller than any cell, never reach a tile.
Written for the user to take to Riven, with the interface addition it needs taken to Cubature, each approved in its
own repository:

*Requisition.* (1) **Emitting runs.** `addRun` accepts a state that emits light wherever the preview's exposure rule
shows it, the sky or a tile's side reaching it: emitting full cubes as they stand (glowstone, magma, sea lanterns,
jack o'lanterns, any mod's emitting full cube), and lava as a fluid run of still source lava, under the same terms as
water. No field codes the strength: the state is named and its strength is its own light value, 1 to 15, the value the
game's light reads for that state (`getLightValue`); Quadrature reads the value and the color from its material table.
(2) **Emitters smaller than the cell.** A new `ColumnConsumer.addEmitter(int y, IBlockState state, int count)`, by
default doing nothing, called after a column's runs and before the next `begin`, once for each emitting state in the
column's footprint that no run shows: `y` the absolute Y of the highest such block, `state` the emitting state, whose
light value is the strength, and `count` the number of such blocks in the footprint, 1 to 65,535, saturating, which
codes how much of the cell emits. Torches, fire, end rods, lit redstone ore and other emitters that are not full cubes
come only this way, and only where the exposure rule would show them; at a footprint of 1 a run's emitter is never
reported again. A preview that places no emitters calls nothing. (3) **The overlay.** Cubature's reduction of an
edited cube (22.3) passes emitting runs as runs and the rest as the same emitter records, keyed by cell, in each
patch, so that a town's torches reach a client as counts.

Quadrature keeps a tile's emitters as a list of 64-bit records (the column, 12 bits; the height above the floor, 13;
the material, 13; the count, 16), stored with the tile (26.7). How they light the picture, as an emissive term on a
coarse cell and as lights near the camera, is Phase 5's; distant tiles have sky light and no block light until then.

### 26.9 Searched before recommending, 2026-11-28

A record, not a legal conclusion. Searched through general web searches for candidates, then each patent's Google
Patents page with its claims as text; statuses are that page's on that day.

- US 10,424,108 B2, "Shadow casting for an elevation data grid", Intergraph; priority 2017-03-03; active, anticipated
  expiry 2038-04-10; EP 3590096 B1, JP 6899915 B2 and AU 2018227551 B2 active. Claim 1: a direction to the light, a
  quadrant of the azimuth circle and a propagation mode chosen by it, "propagating a shadow horizon along the array of
  elevation data by projection onto successive lines of elevation data", "recursively updating the shadow horizon
  stored in a frontline buffer", and a binary shadow mask by whether a point lies above or below it. The sweep of 26.4
  lies near it.
- US 8,379,021 B1, "System and methods for rendering height-field images with hard and soft shadows", Adobe; priority
  2008-01-30; active, anticipated expiry 2031-08-23. Claim 1: "determining a point of maximum elevation from a given
  position of a surface", the point whose line from the position makes the greatest angle with the horizon, computing
  the light from a source, and rendering a height field with shadowing that depends on both; dependent claims add
  sweeps across cross-sections away from the light (5) and a convex hull of earlier points in a scan line (12).
  Horizon angles per column lie near it.
- US 7,170,527 B2, "Interactive horizon mapping", Microsoft; priority 2001-06-26; expired, fees unpaid (2021). US
  9,530,244 B2, "Method and apparatus for shadow estimation and spreading", priority 2014-11-11; expired, fees unpaid.
  Its claim 1 builds plumb-line walls between elevation points and a shadow map from the light's position, which is
  near the fallback light layer drawn from the words.
- No patent was found claiming a ray walked across a height field's cells, with or without a maximum per larger node
  (searches for ray and height-field intersection with maximum mipmaps, ray marching over height maps for terrain
  shadows, and quadtrees of minimum and maximum heights). The work is published: Musgrave, "Grid tracing: fast ray
  tracing for height fields", Yale, 1988; Cohen and Shaked, "Photo-realistic imaging of digital terrains",
  Eurographics 1993, with a quadtree of maximum heights; Tevs, Ihrke and Seidel, "Maximum mipmaps for fast, accurate,
  and scalable dynamic height field rendering", I3D 2008 (http://www.tevs.eu/files/i3d08.pdf); Dick, Krüger and
  Westermann, "GPU ray-casting for scalable terrain rendering", Eurographics 2009 areas papers. The occupancy family
  of research R4, 7.8a (Movidius, now Intel) claims bits of voxel occupancy at several levels; the walk of 26.4 reads
  heights at one level of cells and one number a tile.
- Practice: CRYENGINE V's manual, "Ray Traced Shadows", casts sun shadows from the whole heightmap up to 8 km at a low
  screen resolution, brought up by depth, from the terrain's own height textures
  (https://docs.cryengine.com/display/CEMANUAL/Ray+Traced+Shadows). Horizon methods: Timonen and Westerholm, "Scalable
  height field self-shadowing", Eurographics 2010 (horizons for a set of azimuths in time linear in the field);
  Stewart, "Fast horizon computation at all points of a terrain with visibility and shading applications", IEEE TVCG
  4(1), 1998; "High-quality shadows for streaming terrain rendering", a Eurographics 2015 short paper keeping
  precomputed far shadows for a whole day at about 3 bits a sample.

No PROVENANCE record is added: nothing is built. The walk's record, citing Amanatides and Woo and the height-field
sources above, is added with its code in Phase 5.

## 27. Cost runs: distant terrain on against off

Work order P4-V3, services S8 and S9 ([PLAN.md](PLAN.md)). Distant terrain is measured against the same instance, world
and workload with it off, on the RTX 3060 in Workbench sessions, 2026-11-28 and 29.

### 27.1 How it was run

- **The workload** is the baseline flight of [BASELINE.md](BASELINE.md) (`cube-flight-lifecycle-v3`, the lab's
  capture driver in its lifecycle mode): a full view loaded at seed 8675309, scale 1, then 60 s of creative flight at
  16 blocks a second, 30 s held still, a save and a purge. View distance 12, a window of 1280 by 720, the forward path
  (no targets, the shaded path off), distant terrain at its default reach (ring 0 to 384 blocks, seven levels, 912
  tiles wanted), the tile store on. Every session runs on a fresh copy of one instance with a fresh world, so the
  store starts empty and every run is a first join.
- **On and off.** The launch member sets `-Dquadrature.distant=own`; an off run adds `-Dquadrature.distant=off` after
  it. The driver passes a session's own JVM options to the JVMs it measures since a later Riven commit.
- **What is read.** Frame intervals and the client thread's render work per frame from the lab's observer, every frame;
  distant terrain's own GPU timer and tile counts from its log (on runs only: with it off nothing of it is made); the
  card's power state, clocks, utilization and memory in use from `nvidia-smi` twice a second beside each session; in
  the uncapped runs the live heap from ZGC's marking (`-Xlog:gc*`, a major collection every 5 s with
  `-XX:ZCollectionInterval=5`, the live young and old figures summed).
- **Two forms.** At the baseline's cap of 120 frames a second, which is what a player at the cap sees; and uncapped
  (`maxFps` 260), where the card stays at its top state in both conditions and the frame time shows the cost the cap
  hides.
- **Builds.** The first build, then the second (the tile store of section 24 and distant water in the water set). The
  overlay of edits (section 25) is not measured: it builds against a Cubature that is not yet in the Set.
- **Arrival** is the join and the fill: the full-view scenario and the flight. Tiles stored reach 704 of 914 by the end
  of the flight and 836 of 912 by the end of the hold.

**The card was shared and its readings moved.** Desktop programs held the card throughout (`nvidia-smi` lists a
browser, a chat client, a game launcher and others in the process list logged once a minute from the second build's uncapped
runs on; the power state, clocks and memory in use were sampled for every session). Its memory in use before a launch
fell from 3,968 MiB to 1,614 MiB over the night as programs closed, and with it distant terrain's GPU timer at the
held view, 1.75 to 1.83 million faces, from 3.50 to 2.30 ms uncapped at the same clock. Two runs of one condition are
taken to agree when their flight median, flight 99th percentile and held median are within 15% of each other or 0.4
ms. The second build's uncapped runs agree (on: 1.46 and 1.62 ms, 3.64 and 3.78, 2.80 and 2.80; off: 1.08 and 1.07, 2.45 and
2.61, 0.73 and 0.73) and S8's bar rests on them. The first build's uncapped pair ran on the busy desktop, does not agree
with them and is recorded only. Three sessions were refused by the driver's guard against Java processes of other work
on the machine and are not evidence.

### 27.2 Frame time

At the cap (Workbench ledger runs 486 to 488, 491 and 492):

| Baseline flight, 120 frames a second | On, first build | On, second build | Off, first build | Off, first build | Off, second build |
|---|---|---|---|---|---|
| Flight, median | 8.34 ms | 8.33 ms | 8.33 ms | 8.33 ms | 8.33 ms |
| Flight, 99th percentile | 18.99 ms | 19.33 ms | 20.41 ms | 19.79 ms | 18.71 ms |
| Arrival, 99th percentile | 18.57 ms | 19.30 ms | 19.76 ms | 19.50 ms | 18.71 ms |
| Arrival, frames at or over 25 ms; over 50 | 42; 1 | 59; 2 | 43; 1 | 57; 0 | 52; 0 |
| Flight, windows of 120 frames holding one at or over 25 ms | 32 of 60 | 52 of 59 | 34 of 59 | 45 of 59 | 49 of 59 |
| Held view, 99th percentile | 9.75 ms | 10.04 ms | 9.77 ms | 9.78 ms | 9.71 ms |
| Render work on the client thread, flight median | 2.34 ms | 2.33 ms | 1.60 ms | 1.47 ms | 1.51 ms |
| GPU utilization, flight mean | 80% | 76% | 64% | 63% | 29% |
| Graphics clock, flight median | 937 MHz | 1,050 MHz | 780 MHz | 780 MHz | 585 MHz |
| Distant terrain's GPU timer at the held view | 5.74 ms | 5.24 ms | | | |

- **At the cap distant terrain adds nothing a player sees.** The median is the cap in every run. The 99th percentiles of
  the flight and of the arrival with it on lie inside the off runs' own spread (18.71 to 20.41 ms), and so do the frames
  at or over 25 ms.
- **Not at equal power states.** Off, the card idles down (P3 and P5, 585 to 780 MHz) for much of the flight; on, it
  stays at P0 but below its top clock, which is why the same work reads 5.2 to 5.7 ms on distant terrain's timer here
  and 2.3 ms uncapped. These runs say what a capped player sees, not what distant terrain costs.

Uncapped, second build (ledger runs 495, 496, 500 and 501), the card at P0 in both conditions:

| Baseline flight, uncapped | On | On | Off | Off | Added, means |
|---|---|---|---|---|---|
| Flight, median | 1.46 ms | 1.62 ms | 1.08 ms | 1.07 ms | +0.47 ms |
| Flight, mean | 1.74 ms | 1.81 ms | 1.19 ms | 1.18 ms | +0.59 ms |
| Flight, 99th percentile | 3.64 ms | 3.78 ms | 2.45 ms | 2.61 ms | +1.18 ms |
| Arrival, 99th percentile | 3.46 ms | 3.55 ms | 2.54 ms | 3.09 ms | +0.69 ms |
| Arrival, frames at or over 25 ms; worst | 24; 38.8 ms | 32; 41.5 ms | 8; 33.1 ms | 18; 33.2 ms | +15 |
| Held view, median | 2.80 ms | 2.80 ms | 0.73 ms | 0.73 ms | +2.07 ms |
| Held view, 99th percentile | 3.77 ms | 3.30 ms | 1.15 ms | 1.49 ms | +2.22 ms |
| Render work, flight median | 1.24 ms | 1.26 ms | 0.93 ms | 0.93 ms | +0.32 ms |
| Distant terrain's GPU timer at the held view | 2.35 ms | 2.30 ms | | | |

- **The held view is where the cost is.** With every tile it wants stored and 1.75 million faces drawn, distant terrain
  takes 2.3 ms of GPU, which is the frame's added time: the card is busy all the time on and two thirds of it off.
- **In flight** the added median is half a millisecond: tiles arrive behind the player and fewer are drawn.
- **The first build's pair** (ledger runs 489 and 490, on the busy desktop) read +0.79 ms on the flight's median, +3.82 on
  its 99th percentile and +3.75 ms on the held view's median, distant terrain's timer at 3.50 ms.

### 27.3 Spikes while tiles fill

- **The long frames of the flight are the flight's.** At the cap, windows holding a frame at or over 25 ms are as many
  off as on; uncapped, distant terrain adds about fifteen such frames to an arrival of 50,000 to 68,000 frames, none
  at or over 50 ms, the worst 41.5 ms against 33.2 off.
- **They do not follow new materials** (section 23). On the second build's runs the largest bursts of new materials, 168
  and 173 in the first five seconds of tiles, came with no frame at or over 25 ms. Uncapped, 20 of the long frames
  fell in the 8 five-second spans that met new materials and 10 in the 4 that met none; at the cap, 27 in 8 and 29 in
  7. The bound of 32 materials a frame (P4-B4) holds them. Materials met reach 281.
- **Fix 2** of section 23, filling the material table at the join, is not needed for S8's bar on this flight. It still
  needs the preview to list the states it can emit.
- **The store.** Tiles are written to disk on the build threads (`DistantWorkers`), 1.78 to 2.23 ms a tile, 1,131 to
  1,154 tiles a run; storing on the client thread takes at most 0.07 ms a frame.

### 27.4 Memory

| | Distant terrain adds | Against |
|---|---|---|
| Video memory it allocates | 67 MiB: one arena page of 64 MiB (48.9 to 49.1 MiB used by about 840 tiles), the material images (2,048 layers of 16 by 16 with every level, 2.7 MiB), the material and tint buffers and the frame's command lists (under 1 MiB) | Distant terrain's line of 512 MiB on an 8 GiB card (ARCHITECTURE 12), with room for 8 pages |
| The card's memory in use, peak less the level before launch | +73 MiB: 345 to 347 MiB on in five runs, 235 to 297 off in five (median 273) | A cross-check only: the desktop's use moved between sessions, by 270 MiB within one off run, which is left out |
| Far shadows' reserve (section 26.6), at reach 384 | 34 MiB | |
| Live heap, held view (second build, uncapped) | +232 MiB: 920 and 916 MiB on, 686 and 687 off | Quadrature's provisional heap line of 256 MiB (ARCHITECTURE 12) |
| Live heap, flight | +177 MiB: 949 and 932 on, 764 and 762 off | |
| Of it, the runs kept beside stored tiles (section 24.2) | 72.8 and 73.1 MiB beside 838 and 840 tiles, about 89 KiB a tile | |

- **Video memory fits with room.** With far shadows' reserve distant terrain holds about 101 MiB at reach 384, a fifth
  of its line; the card's whole use with it on stayed under 4.4 GiB.
- **The heap is the tight figure.** Distant terrain alone takes 232 MiB of the 256 the provisional line gives all of
  Quadrature, at reach 384 and about 840 tiles. Kept runs and stored tiles grow with the tiles: at reach 512's
  1,400 tiles the same rate gives about 390 MiB. The line is provisional and is to be revised against the 8 GiB heap
  floor; the first build, without kept runs, added 155 MiB at the held view.
- **Allocation.** On, the collector ran 26 cycles in the 60 s of flight against 4 off (7.4 s of concurrent work
  against 0.4 s), while the preview pool sampled tiles; no pause reached the frame tail.

### 27.5 S8's bar

Set from these runs, 2026-11-29, for this configuration only: the baseline flight at 1280 by 720 on the RTX 3060, the
forward path, reach 384, Quadrature's second build of this section. Each bar is the larger of the two pairs' added figures, rounded up:

| Against the same run with distant terrain off | Bar | Measured |
|---|---|---|
| At the cap: the median frame time | Nothing added | Nothing |
| At the cap: the flight's and the arrival's 99th percentile | Within the off runs' own spread, at most +1.0 ms | -1.4 to +0.6 ms |
| Uncapped: the flight's median | +0.6 ms | +0.38 and +0.55 ms |
| Uncapped: the flight's 99th percentile | +1.5 ms | +1.19 and +1.17 ms |
| Uncapped: the arrival's 99th percentile | +1.0 ms | +0.92 and +0.46 ms |
| Uncapped: the held view's median | +2.5 ms | +2.07 and +2.07 ms |
| Frames at or over 50 ms on arrival | None that the off run lacks | None |

Far shadows' rays (section 26.6, an estimate of 1.2 ms at 2560 by 1440) are not in it: at this output they come to
about 0.3 ms, added to the held view's bar when they are built and measured. The bar rests on two runs of each
condition, uncapped, on a card the desktop shared; it is to be measured again on a quiet desktop and at the outputs of
the tier benchmark (S10) before a tier is held to it.

**P4-V1 and P4-B4 against it.** The 99th percentile on arrival is under the bar: +0.69 ms uncapped (+0.92 and +0.46 by
pair) against 1.0, and no worse than off at the cap. Section 23's fixes 1, 3 and 4 meet it; fix 2 is not needed for it.
## 28. Robustness, run in a game

Service S11 and the parts of 18.4 and 21.2 not yet run in a game, on the RTX 3060 at 1280 by 720, seed 8675309 at
scale 1, textures held still, on an instance of its own restored from the shared world. A tour is a list of
teleports, so three diagnostics let it do the rest (VERIFICATION, Diagnostics): `quadrature.test.rejoin` joins
the server again some seconds after it closed the connection, so a kick at a view leaves and rejoins the world in
one client; `quadrature.test.flight` flies the player straight ahead on a chat order a view sends, one step a
client tick, and saves the screen every few ticks; `quadrature.test.screenShots` saves the whole screen, the hand
and the interface included, at delays after each jump, where a tour's own capture comes before the hand. The tours
are `tools/tours/distant-trip-8675309.json`, `-kept-`, `-robust-`, `-flight-` and `-short-`:
the trip and the kept tour from one place over woodland and snow at 180 and 200 blocks; the robust tour over the
sea, the same land, two caves, a flight of 320 blocks south at 16 blocks a second from 200 blocks up, and the hand
on a headland. Results are Workbench's ledger runs named below.

### 28.1 What a pass is

| Item | Run | A pass |
|---|---|---|
| Leaving the world | the trip tour, a kick at its fourth view | the client's pools stopped with no thread alive a second later, by Cubature's count and a thread dump; distant terrain's tiles let go and its arena's pages deleted, by its own line; the heap after a collection back where it was after rejoining |
| Rejoining | the same, 15 s later | the view after rejoining within the `repeat` profile of the same place's first capture |
| A change of dimension | the Nether and back | no distant tile drawn in the Nether; the place on return within `repeat` of its first capture |
| Teleports, kept tiles | the kept tour in the level view: a cold join, a jump of 2 km, a step of 32 blocks | at every delay after the jump each place one level's color outside a band, and no hole; of two kept tiles over one place, the coarser alone |
| A teleport in the normal look | the kept tour without the level view | no hole and no wall at any delay after the jump |
| Underground | two caves, distant terrain on and off | nothing of distant terrain in front of near terrain; what changes lies past near terrain's box, or is near terrain under the other fog |
| The hand | creative mode, a pickaxe held, the whole screen 12 s after the view's jump, on and off | no pixel of the hand or the hotbar changed |
| Motion | the flight, a frame every 4 ticks | no pit, hole or wall in any frame; the view at the flight's end repeats across runs |
| A short view distance | 4 chunks, the sea, the land and the flight | as for motion, with near terrain's box 64 blocks across |
| The shaded path's water after the targets | the robust tour with the targets written (`quadrature.gbuffer`, `quadrature.distant.shaded=on`) and images of them | the player's picture as the run without targets' (water within a few levels); the targets under distant water hold the bed's albedo and depth, not water's |

### 28.2 Leaving, rejoining and a change of dimension

The trip tour, four runs (ledger runs 471, 502, 508 and, on the current system, 512), the last three with thread
dumps taken by `jcmd` 11 s after each change:

| | First run | Current system (run 512) |
|---|---|---|
| Distant terrain on leaving | 912 tiles let go, 58.0 MiB, 1 arena page deleted, 0 held | the same |
| Cubature's preview pool, its build pool and near terrain's build pool, 1 s after the kick | 0 threads alive each | 0 each |
| Threads in the client after the kick | | 65, none of Cubature's or Quadrature's |
| Entering the Nether | tiles let go only on return; the page kept | 912 tiles let go and the page deleted at once |
| Back from the Nether, every wanted tile stored | as at a cold join (no tile store on that build) | 9.1 s after, 927 tiles from disk |
| Back in the world after the kick, every wanted tile stored | | 10.3 s after, 934 tiles from disk (cold: 136.8 s) |
| a_return against a_join, `repeat` | passes, 0.0%; the sky up to 8 levels apart | passes, 0.0% |
| a_after against a_join, `repeat` | passes, 0.064%, near terrain's plants in its farthest rows | passes, 0.23%, the same rows |
| Heap after a collection: a_join, Nether, a_return, b_rejoin, a_after | 850, 740, 850, 866, 862 MiB | 940, 706, 812, 832, 834 MiB |

- **Leaving lets everything go at once.** With no world open no world pass runs, so the tiles of a world left for the
  menu or closed by the server stayed in the arena until the next world's first pass. A client tick now lets every
  tile go and deletes the arena's pages as soon as no world is open (`LeaveWatch`, `Distant.left`).
- **A change of dimension leaves only the new world's threads.** On each change Cubature's build pool reports 4
  threads alive 1 to 10 s after its stop; the dump names them: `Cubature client build` 1 to 4, 11 to 12 s old, the
  Nether world's own pool, started at the change. No thread of the overworld's pools is left.
- **The Nether offers no terrain preview**, and nothing of distant terrain is drawn there. The overworld's tiles and
  the arena's page were first kept through the stay: the frame let tiles go only where the cube source gave a world
  identity, which it does not in the Nether. The same client tick now lets them go whenever the open world offers no
  preview (`Distant.withoutPreview`), whether or not a world pass runs.
- **The tile store comes back with the world.** After the Nether, and after a rejoin with the server's entry, the
  store gave back the place's tiles and its check against the preview agreed. Rejoining by address alone, as the
  diagnostic first did, leaves the game no server entry, and the store, kept per entry, was named for no server and
  read nothing (run 508); a player rejoining from the server list has the entry.
- **A capture in a world with no preview** waits for nothing of distant terrain's and for ever: its settled passes
  stay 0 there, and Cubature cannot say that no preview will come. The trip tour therefore captures after a hold of
  3,600 ticks (`riven.settlePasses=0`), checked against the summaries.

### 28.3 Teleports: kept tiles after a far jump

The kept tour (ledger runs 477, in the level view, and 505, in the normal look): a cold join 200 blocks up, a jump of
2 km east at the same height with everything stored, a step of 32 blocks. 400 tiles of the old place were kept past
their rings at the jump and none once the new place was whole, 30.6 and 30.5 s after it; the step was whole in 2.2
and 1.9 s; the cold join in 134 and 131 s.

- **One level a place.** In the level view, counting 8 by 8 blocks of pixels that hold two levels' colors each over
  a sixth of the block: 1,840 in the settled view before the jump, where the bands are drawn with their pattern;
  288 at 0.5 and 2 s after it, 815 at 5 s, 593 at 12 s, 626 when whole. Pairs of neighboring pixels of two levels
  at 0.5 s lie on lines between levels (levels 2 and 3, 2,425 pairs; in the settled view 36,811, the band's
  pattern), so kept tiles over one place do not both draw: the coarser draws (`Cover.keptHidden`). No hole at any
  delay in either look: at 0.5 s the old place's coarse tiles cover the ground under the whole view.
- **Walls while the new place arrives.** In the runs above, from 2 to 5 s after the jump, before near terrain has
  meshed the place, the first level 0 tiles stood beside ground still drawn by kept level 3 tiles, whose cells of 8
  blocks lie lower, and the finer tiles' column sides showed as walls in strata colors (in the level view, red skirts
  down to the coarse ground). A closed tile is covered on its four sides from its floor to the top of the column
  beside it (section 2), and against ground of the next level that step is at most one of its cells, as at every
  ring's edge; against kept level 3 or the coarsest fill tiles it is the whole height between the finer tile's edge
  and a cell of 8 or 64 blocks, and so is the skirt that shows. Coarse tiles arriving beside kept tiles much finer
  leave the same wall on the kept side.

**Meeting the ground beside** (`Meet`, `quadrature.distant.meet`, on by default). A stored, wanted tile of level k
is shown only once, along each of its four sides, the ground just beside it is drawn by a tile of level k - 1 to
k + 1, kept tiles included, or by none: the bound of one level between neighbors of a restricted quadtree, applied to
which tiles are shown. Whether a tile meets depends on which others do, so the tiles shown are the largest set of
which every member meets with only the others drawing; a tile is held back only while its place is drawn without
it, by a coarser tile over it that is shown or kept, or all of it by finer ones under it, so no hole opens. A tile
once shown is not taken out again, which would pop it back to coarser ground; where a coarser tile that has just
met would stand beside it two levels apart, that tile gives way instead. A tile whose place nothing else draws is
shown whatever lies beside it. A side whose strip finer tiles draw is not asked of the tile over them, so a band
tile is not held back; a failed tile's ground counts as its own level. A tile fades in from the frame it meets its
ground, and a kept tile is let go only once what replaces it is shown, not merely stored. The rule is settled when a
tile is stored or let go or the rings move. `MeetTest` plays the schedule, cover and rule without a game: after five
far jumps and a cold join in the lab's world no shown tile stands beside ground two levels apart but tiles nothing
else could stand in for (none on the kept tour's jump), no place drawn turns empty, nothing is held back once whole,
steps of 32 and 128 blocks build no fill tile, and a failed tile holds nothing back.

**The order that meets it** (`order=meet`, the default since). Under `near`, level 0 comes first and would wait for
every ring round it: played without a game, the first level 0 tile met after 480 of 520 tiles after the jump and
715 of 856 cold. Counted nearer by its side less a level 0 tile's, every level's tiles about the camera come with
the ring of the next coarser level that meets them: the first level 0 tile met after 40 and 50 tiles, all of
level 0 after 260 and 295.

**Measured, 2026-11-29**, on one instance and one build, the rule off (`meet=off`, `order=near`)
against on, the tile store off so that both arrive cold (ledger runs 531 and 532): the log counts sides of drawn
tiles beside ground two or more levels coarser, or kept and two finer.

| After the jump | 0.5 s | 2 s | 3 to 4 s | 5 s | 6 s | 7 s | 8 s | 10 s | 12 s | whole |
|---|---|---|---|---|---|---|---|---|---|---|
| Rule off | 0 | 0 | 0 | 25 | 39 | 64 | 70 | 80 | 86 | 0 |
| Rule on | 0 | 0 | 0 | 0 | 0 | 0 | 1 | 10 | 1 | 0 |
| Every default, the store on (run 534) | 0 | 0 | 0 to 1 | 10 | 8 | 4 | 2 | 0 | 8 | 0 |

- **What is left** is of tiles nothing else could stand in for (8 of the 10 sides at 10 s; every one with every
  default): such a tile is shown rather than leave its place empty. No wall shows in the normal look's frames at any
  delay. Earlier builds of the rule read the same in the edges view (`quadrature.distant.debug=edges`, which colors
  every face on a tile's outer side; runs 526 to 529): its pixels also count real steps at tiles' edges, 1,509 to
  1,825 in the settled view, and, from 0.5 to 3 s, 4,711 to 19,244 of kept level 3 faces that the near join reveals
  while near terrain arrives, the same with the rule off and on, so not walls of arriving tiles.
- **Holes.** Pixels sky-like at a delay and not in the place's settled frame read the same with the rule off and on
  to 4 s; at 4 and 5 s 5,877 to 6,260 in both, on the hill to the right where near terrain arrives, a finding that
  predates the rule, its cause found below; from 6 to 12 s 2,418 to 97 with the rule on against 2,677 to 24 off, on the
  same hill's near terrain as it meshes (the masks at 7 and 10 s lie there). No hole shows in distant ground.
- **Cost.** After the jump the first level 0 tile is shown at 7.1 s against 4.8, all 144 at 17.5 s against 12.7, the
  place whole at 30.9 s against 28.6 to 31.4 in the runs before. Cold, all of level 0 at 27.8 to 28.6 s against 20.3
  to 21.2 and everything stored at 132 to 137 s against 130 to 134. The order builds every level's fill tiles where
  finer ones do not yet draw: 1,009 tiles sampled cold against 929. After the jump at most 1,267 tiles resident and
  424 kept against 1,289 and 400, 77 against 79 MiB of 2 arena pages. The frame tail over the 30 s after the jump
  (`quadrature.distant.frameTail`): the 95th percentile 9.1 ms at the median second on both, 26.0 against 23.7 at
  most, 18 against 17 frames at or over 25 ms, the worst 243.7 against 191.8 ms, in the jump's own second on both;
  the frames over 25 ms are one a second on both, the captures'.
- **Nothing else changed in distant ground:** the forest tour against main and against the rule's first
  build: views within `near` but 01 (0.12 to 0.27%), 02 (2.9%, in this run only) and 08 (0.07 to 0.13%), every
  differing pixel on near terrain, snow cover, plants and shore water, which the world kept between sessions changes;
  distant ground is the same (runs 530 and 533).

**The hole on the hill, found and closed, 2026-11-29.** On one instance and world, the store on, the kept world, the
kept tour as above. The output split by quadrant puts every such pixel in the upper right, where the hill rises above
the eye; in the box view (`quadrature.distant.debug=box`, which now draws what near terrain's coverage map holds in
magenta for a meshed column and in cyan under a surface band) those pixels are cyan: 13,715 at 2 s, 9,666 at 4 s,
5,116 at 5 s, 1,334 at 6 s and 460 at 12 s, none when whole (ledger run 535). The screen probe at hole pixels 4 s
after the jump (`quadrature.terrain.probeAfterJump`, with the coverage map read along each point's ray): after near
terrain's opaque layers the pixel is sky; after distant terrain it is cyan; the ray crosses columns of the hill whose
surface bands begin 240 to 320 blocks up and wait, at 236 to 281 blocks, below those bands; the eye is 200 blocks up
over a meshed column whose band begins at 112. So near terrain neither had a mesh there nor was culled: the coverage
map held the hill under its waiting bands, by the rule meant for caves (28.4), which asked only whether the eye was
below the band of the column looked at. Near terrain draws nothing under a band but caves, so from the open air the
hill under its bands is distant terrain's.

The rule now asks as well whether the eye lies under the ground of its own column, below that column's band
(`CoverageMap.underground`, sent to the draw with the eye's height). From the open air distant terrain draws the hill
until near terrain meshes it; from a cave near terrain holds what lies under a waiting band as before. An eye whose
column has no band known yet is not under the ground. From a cave mouth, a waiting hill whose band lies above the eye
is near terrain's until it is meshed.

| Pixels sky-like and not within 2 of the whole frame's sky | 0.5 s | 2 s | 3 s | 4 s | 5 s | 6 to 12 s |
|---|---|---|---|---|---|---|
| Before (run 536) | 0 | 0 | 297 | 10,350 | 3,483 | 0 |
| After (run 537) | 0 | 0 | 0 | 0 | 0 | 0 |
| Every change of this section (run 542) | 0 | 0 | 0 | 0 | 0 | 0 |

The sky-like pixels left at a delay, 24 to 171, all lie within 2 pixels of the whole frame's sky: silhouettes a pixel
apart, the same before and after. No wall shows in the frames at any delay; the sides counted in the log are as
before, at most 8 at 4 to 12 s, nearly all of tiles nothing else stands in for. Under the ground nothing changed: the
robust tour's chasm and caves views against the build before, one instance, are identical in the chasm and the clear
view and within 8 levels on every pixel of the caves view; the first view, 180 blocks up over the land, differs on
9.7% of its pixels, in near terrain's snow and river, which the kept world changes (runs 538 and 539). The kept
tour's own settled views on every change against the build before: the join and the step identical, the far view
1.4% apart in near terrain, as two runs of one drawing apart (runs 536, 537, 541 and 542).

**Kept ground popping coarser and back** (`quadrature.distant.popLog`, `Pops`): of the places of 64 blocks within 48
level 0 tiles of the viewer, those drawn coarser after the jump than they had already been since it, and of those
the ones drawn finer again. Before (runs 540 and 541): 256 popped coarser and back, all by the time the place
was whole, between 12 and 26 s; the same 256 in `MeetTest`'s play of the jump: kept level 1 and 2 ground 2.2 to 2.7
km west of the new place, under a level 4 band tile shown two tiles before the level 3 tiles over it. The other 866
and 1,250 places drawn coarser stay so: the old place's kept ground, whose level is now coarser. They lie
outside the tour's view: in the level view, 369 of its 921,600 pixels turned coarser and back, single pixels along
bands and silhouettes. A coarse tile not yet shown now waits while a kept tile finer than it, which no coarser kept tile hides,
lies under it and a tile wanted over that kept ground, from the kept tile's level to just finer than the waiting
tile, is still to come (`Meet`, `TileSchedule.coming`); where the tile is the level its place is to have, nothing
finer comes and it is shown. It waits only while its place is drawn without it. After (runs 542 and 548):
none popped coarser and back in either look; 2 to 5 tiles waited at a time; level 0 was whole 13.9 and 14.3 s after
the jump against 13.9 and 14.0 s, and the place 25.9 and 26.9 s against 26.1 to 26.4, on the same instance; the level
view's pixels turned coarser and back, 512, are again single pixels along bands and silhouettes. `MeetTest` plays
five far jumps with none popped, and the kept tour's 256 without the wait; level 0 is whole after 1,251 of 1,502
tiles either way.

**Arrival time.** Not changed. On this instance level 0 was whole 13.9 to 14.3 s after the jump (runs 537, 540 to 542
and 548; the 17.5 s above is another instance's). The tiles the order `meet` adds are each level's fill tiles about the
camera: the ground one level coarser that every finer tile must stand beside before it is shown. Without them the
finer tiles wait instead, as `near` showed above (the first level 0 tile after 480 of 520 tiles).

### 28.4 Motion and a tile arriving in view

The flight of the robust tour: from a settled view 200 blocks up, 320 blocks south at 16 blocks a second, a frame of
the whole screen every 4 ticks, 100 frames; the tour's capture follows at the far end.

- **The box rule opened a pit in motion.** With near terrain's box as the join, the default before these runs,
  distant terrain gave a place up as soon as the server had sent its cubes, before near terrain had meshed them.
  Every frame of the flight held such ground: in the box view, which marks it magenta, a band ahead of near terrain
  in all 100 frames, 729 pixels at the median and 17,064 at most; in the normal look a pit walled by distant columns
  in strata colors ahead of near terrain, where the flight with distant terrain off shows near terrain ending in fog
  (ledger runs 475 and 482).
- **The coverage map closes it.** With near terrain's coverage map, distant terrain gives a column up only once near
  terrain has meshed its surface; the same flight shows no pit in any frame (run 494). The map is now the default
  join while distant terrain is drawn (`CoverageMap.wanted`; `-Dquadrature.coverage=false` gives the box rule).
  Its cost, worked out when what is held changes and no oftener than every twenty frames (VERIFICATION, Coverage
  brought up to date: 0.18 to 0.46 ms a pass at the mean), now comes with distant terrain; section 27's runs were
  made under the box rule.
- **The water join under the map** (run 513, the water tour of 21.3, the map against the box on one build): no hole
  and no bright water in the sea views under either; five views within `near`; in sea-east 90,203 pixels at most 9
  levels apart, a band of near terrain's outer columns where the map gives the water to distant terrain and the box
  gave it to near terrain: one surface, the step between near and distant water.
- **It opened distant columns into caves**, which the box had kept out: from a cave, the surface band above is not
  meshed, the column read as waiting, and distant terrain drew every height of it, the whole view a column's side
  (run 498). Near terrain now also holds what lies under a known surface band where the band waits or lies outside
  its box, from an eye under the ground (`CoverageMap.held`, `eyeLimit`; read by the draw from a second channel of
  the map's texture; the eye's part since 28.3, its present rule in 28.9); ground near terrain has not meshed is
  still distant terrain's.
- **The view at the flight's end repeats.** Two runs of the flight under the box rule ended on views 15 pixels
  apart, and the settled view before it 1 pixel apart (run 475).
- **Tiles arriving in view.** As the rings moved with the flight, up to 146 wanted tiles were not yet stored at once
  (the summaries' 1,008 wanted against 862 stored), and all were stored within 5 s of its end; no frame shows a
  hole where they were missing. A tile's fade over 24 frames is shorter than the 4 ticks between frames and is not
  resolved.

### 28.5 Underground and the hand

The robust tour with distant terrain on and off (run 475 on the first run's build, and run 509 on the current system against a run
with it off on an earlier build):

- **A chasm** (inside, 40 blocks up, looking along it): on and off identical on every pixel, in every pair.
- **A large cave** (44 blocks up, the cave running past near terrain's box): near terrain is unchanged where it
  draws. Of the pixels that change, about 141,500 (141,646 and 141,423) lie where the run with distant terrain off
  shows the sky or the void past the box, which distant columns close with it on; of the rest, 96% and 94% are nearer
  the fog's color in the run with it off: near terrain past 144 blocks, which the game fogs from three quarters of the view distance and the
  shared fog from 384 blocks.
- **The hand** (creative mode, a pickaxe held, standing over the sea with distant land beyond; the whole screen 12 s
  after the view's jump): no pixel of the hand or of the hotbar's items changes between distant terrain on and off,
  on both builds compared. The hand is drawn after the depth is cleared and over everything distant terrain draws.

### 28.6 A short view distance

The short tour at 4 chunks across, with Cubature's vertical distance at 12: the sea, the land and the flight (runs
511 and, after the fix, 514).

- **The game's fog hid all of distant terrain.** Distant terrain drew 396 tiles, 2.96 ms of its GPU timer, and none
  showed: the game's fog stayed at 48 to 64 blocks. The shared fog replaced the game's only where its end was the
  view distance times sixteen, but Cubature makes the far plane, and so the fog's end, the larger of the view
  distance and its vertical one, 192 blocks here. The game's world fog is now known by its shape, linear from three
  quarters of its end (`WorldFog`); blindness, a dimension's ground fog, water, lava and clouds stay the game's.
- **After it**, distant terrain begins where near terrain's 64 blocks end, under the one fog, with no band of sky,
  and the flight's 100 frames show no pit or wall: the coverage map hands the ground over as near terrain meshes it.

### 28.7 The shaded path's water after the targets

The robust tour with the targets written (`quadrature.gbuffer`, `quadrature.distant.shaded=on`, images of the
targets beside a frame 60 s after each jump), the stage not shown, on the current system, against the forward run
of the same build (runs 509 and 510). Water is laid in the water set at near terrain's translucent pass, after the
targets (21.2, 21.5).

- **The targets under distant water hold the bed.** Over the sea view's 409,600 pixels of water below the horizon
  the albedo target reads gray, 118, 115, 113 at the mean, and none is bluish; the normal target shows the bed's
  shelf edges under the flat surface; depth follows the bed.
- **The player's picture is the forward one but at the join.** The land, the chasm and the hand are identical on
  every pixel, and the sea view's water differs by at most 6 levels over 330,534 pixels. The view at the flight's end
  differs by 10,469 pixels in a band along near terrain's far edge, where the coverage map's outer columns hand
  ground over, and the cave by 979 single pixels. Whether that band is a run's variance at the join was not shown:
  the shaded path ran once on this build.
- **A dark strip on the way.** With the coverage map read under a band's floor (28.4), the floor was first compared
  in world heights with fragment heights measured from the view's origin, and over the sea near terrain held distant
  water in its outer ring where near water was not meshed: a dark strip of 4,710 pixels along one edge of the box,
  on both paths (run 507). With the origin's height added back, and a place held under a waiting band only while the
  eye is under it too, the strip is gone (0 pixels) and the sea view stands 828 pixels from the box rule's, single
  pixels along the join (run 509).

### 28.8 What changed, and what is open

Changed in Quadrature by these runs, each with tests where its rule is in `core`:

- Distant terrain lets every tile go and deletes its arena's pages from the client tick when no world is open or the
  open world offers no terrain preview.
- Near terrain's coverage map is the join while distant terrain is drawn, in place of the box of held cubes
  (`CoverageMap.wanted`); it holds what lies under a known surface band from below the band, for an eye under the
  ground (`CoverageMap.held`, `eyeLimit`), read by the draw in world heights.
- The shared fog knows the game's world fog by its shape (`WorldFog`), so it replaces it whatever the far plane.
- Deep under the ground no distant terrain is drawn: near terrain holds a column with no surface among its cubes, and
  a pass in which no tile can show draws none (28.9).
- Three diagnostics for tours: `quadrature.test.rejoin` (with the server's entry), `quadrature.test.screenShots`
  and `quadrature.test.flight`.

Open:

- After a far jump, up to 10 sides, nearly all of tiles nothing else could stand in for, stand beside ground two
  levels apart for a few seconds (28.3).
- A capture in a world with no preview cannot wait on distant terrain (28.2); it asks the cube source to say that no
  preview will come.
- The flight's frames are 4 ticks apart and do not resolve a tile's fade over 24 frames.
- Whether images near the join show, and the rest of section 14, were not looked at here.
- Workbench: the tour runner refuses a tour whose `viewDistance` is a number (the format allows it), so the short
  tour sets the distance by `--view`; `drive.tour-lint`'s built-in rules refuse `kick`, which the trip tour uses on
  purpose.

### 28.9 Deep caves and the enclosed view

Seven views in halls and shafts between 500 and 1,700 blocks under zero, and fourteen from the surface to 60 blocks under
zero: land, sea, mountains, a cave's mouth from both sides, a chasm and two caves. 1280 by 720, half side 12 cubes.

- **Tiles' own sides crossed the halls.** A tile is a closed column of what the preview knows, solid from its lowest
  ground to its floor, and its outer sides close it at its border. The coverage map gives a column to near terrain
  from its surface band down; with near terrain's box wholly under the surface the columns had no band, so near terrain
  held none of their height, and the sides of the tiles over the box stood across caves the preview does not have. In
  the edges view (`quadrature.distant.debug=edges`) every sheet is a tile's outer side; with
  `quadrature.coverage=false`, the box rule, the settled halls hold none.
- **It cost most of the frame.** Nothing asked whether a distant tile could show. In the halls 370 to 419 tiles were
  drawn, 1.7 to 2.2 million faces, 2.8 to 5.3 ms of GPU, over nine tenths of the frame's GPU time.
- **A column with no surface in the box is near terrain's.** Where the game's height map puts the top of the ground
  above the box, near terrain holds the column up to the box's topmost row (`CoverageMap.top`, `roofed`).
- **The box's outermost cubes are held only where they are settled.** A cube is first meshed once all its neighbors are
  held, so in the topmost and the lowest row and the rim of columns a cube never meshed waits for as long as the viewer
  stays; one already meshed is kept and rebuilt when it changes, and is settled where the column's ground reaches over
  the box. Under a band over the box near terrain leaves those that wait to distant terrain: held, they would be drawn
  by neither. This shows at the rim of columns. The draw asks the map only over the heights near terrain meshes, those
  of the box the server keeps sent less its outer shell, so the topmost and the lowest row are distant terrain's by that
  alone while the server's box and the client's agree; the rule covers them while the two differ, as in travel or with
  other distances.
- **A settled cube is near terrain's under a shaft too.** One place open to the sky keeps a whole column from being
  roofed, so a shaft or a chasm left its column with distant terrain: from the shaft, and from a closed tunnel in the
  same column, tiles' sides stood across the rock and the caves. Where any place of a column has its ground over the box
  or in its topmost row (`CoverageMap.over`), or its band reaches there, near terrain holds each of the column's cubes
  that is meshed or known to be empty (`settled`), whatever the column's state. The topmost row counts because no cube is
  built first there, for want of a neighbor above (one already drawn is kept and rebuilt): a column with its hilltop there waits for as long as the viewer stays
  at that height, and at a chasm's foot distant ground stood half a block from the eye. A cube that waits stays with
  distant terrain, and so does all outside the box. Where no ground reaches over the box, the column's state decides,
  as before, except for the meshed cubes of the columns below: there the tiles' coarser ground may stand in the empty
  cubes over near terrain's, and is seen from the open air.
- **Under the box's floor, meshed cubes are near terrain's.** No cube of the box's lowest row is meshed for the first
  time either, so a column whose band reaches that row, or lies under it, can wait for as long as the viewer stays at
  that height, though near terrain may have meshed something higher in it: a wall or a tower seen from far above.
  Distant terrain drew it too, in the same planes, and the two traded depth. In such a column the meshed cubes are
  settled. Cubes known to be empty are not: the tiles' coarser ground may stand in them.
- **A band grows downward as ground arrives.** A wall first seen from so high that its ground is not loaded has a band
  of the wall alone, and kept it when the ground loaded far below, so the column read as meshed while that ground still
  waited. Where some block column of a chunk column had no answer from loaded cubes, a cube that arrives under the band
  has the heights asked for again. A cube meshed anew does not, nor one under a band every block column answered.
- **The eye is judged by the ground over its own place**, not by the lowest of its column (`CoverageMap.eyeLimit`): in
  the tunnel it is under the ground, in the shaft beside it it is not. An eye under the ground has the waiting cubes
  of the roofed columns held as well; an eye in the open has their settled cubes only.
- **A pass in which nothing distant can show draws no tile** (`Distant.enclosure`), by either of two rules. Near terrain
  draws all the view can see: its search came to no edge of the box, passed no cube that is not loaded, and found
  only cubes meshed or known to be empty (`SearchEdge.enclosed`). Or the eye is buried: it stands in the box, tiles
  cover all of the box, and the lowest ground of each of them lies at or above the box's top (`GroundOver`,
  `TileMesh.lowestGround`), so all they could show it is their own sides. The second is needed where a shaft leaves the
  box. It does not ask the height map, which knows only the cubes the server has made: under a surface nobody has
  visited, a shaft reads as open to the sky.
- **After it** no tile is drawn in any of the seven views and no sheet is left. The GPU's stages sum to 0.2 to
  0.4 ms, from 3.0 to 5.5, and the mean frame takes 0.4 to 0.7 ms, from 3.2 to 3.9; distant terrain's client time is 0.2
  to 0.3 ms, from 0.4 to 0.5. The two sets were made in two worlds of one seed.
- **The surface stays.** Twelve of the fourteen views have no pixel more than 8 levels from the build before, but for
  19 in one cave, as between two runs of that build; a thirteenth differs by 721 pixels where two runs of that build
  differ by 719. The fourteenth, up a chasm from 60 blocks under zero, changes as it should: against a run with
  distant terrain off, distant terrain covered 12,091 pixels of near terrain's rock before and 322, along edges,
  after; the rest of what it draws there lies where that run shows sky.
- **The coverage map missed builds that came back.** A cube was noted for the map when it was handed out to be built,
  not when the build returned, so a pass between the two left it held and not meshed until the map was next filled anew.
  With `quadrature.coverage.check=true`, 695 of 1,277 maps differed from one filled anew, by one or two columns of 625;
  with the note made at the return as well, none of 2,163.

What the rules leave:

- At the bottom of a pit the tiles do not know, open to the sky and deeper than the box reaches, nothing distant is
  drawn, though a little of it might show through the pit's mouth.
- While a tile over the box is not stored, the buried rule says nothing, and the first rule alone holds.
- Neither rule is asked while near terrain fades out over a band, nor in the box view.
- By the buried rule, a tunnel that opens to daylight beyond the box ends in the background's color, not in distant land.
- After a jump into a deep cave the picture is dark until near terrain has meshed it, about 4 s, with the rock appearing
  in it; before the rules, tiles' flat sides stood there.
- The heights of the ground are read when the coverage map is brought up to date, which a changed mesh or a moved viewer
  asks for. A roof opened or closed over the box asks for nothing, so its column keeps its old answer until then.
- Anything that reaches over the box above the eye's place counts as ground, land that floats there and an overhang
  alike: on open ground below it the eye is under the ground, and hills whose own ground reaches over the box are held
  while they still wait to be meshed, but for the box's outermost cubes.
- The outermost cubes are those of the client's box. Where a server sends fewer columns than the client's view distance,
  the last ones sent lie inside that box, and under a band over the box they can be held though none is built first there.
- In a column with a shaft, a cube that is not meshed yet is distant terrain's, and tiles' sides may stand in it.
- A cube counts as meshed only for its solid and cutout layers. One that draws translucent blocks, or layers added or
  declared, and nothing else counts as empty, so in a column whose ground lies in or under the box's lowest row it is
  not settled: ice or stained glass over such ground is still drawn by both.
- The lowest row is that of the client's own box. Where a server sends fewer rows, a column whose ground lies in or
  under the lowest row sent, but over the client's, does not count as under the box, and is drawn by both as before.

## 29. Settings and tiers

Work order P4-B5, service S10. The tier benchmark (ARCHITECTURE 12.1.1) sets distant terrain's reach and its quality
from the tier it chooses for the group, as it sets every other built group's settings, on the first-launch path. The
group holds memory, so it takes the lower of the speed and memory tiers (D22).

### 29.1 What a tier sets

| Tier | Ring 0's reach, blocks | The view it gives | Tops meshed with occlusion | Faces drawn, the two forest places | Arena held |
|---|---|---|---|---|---|
| LOW | 256 | 16.4 km | Level 0 | 0.92 and 1.38 million | 1 page, 64 MiB (28 MiB used) |
| MEDIUM | 384 | 24.6 km | Level 0 | 1.25 and 2.37 million | 2 pages, 128 MiB (53 MiB used) |
| HIGH | 512 | 32.8 km | Every level | 1.86 and 3.78 million | 3 pages, 192 MiB (89 MiB used) |
| MAX | 768 | 49.2 km | Every level | 2.19 and 6.41 million | 4 pages, 256 MiB (160 MiB used) |

- **The reach** is `quadrature.distant.reach`, as before. **The tops** are `quadrature.distant.occludedTops`, the
  number of levels from level 0 whose top faces carry occlusion (1 on LOW and MEDIUM, 7 on HIGH and MAX). A coarser
  level's tops then carry none and join along both axes (`RunMesher.topOcclusion`), which takes faces off where a cell
  is wider than the effect (section 6). Side faces keep their occlusion on every tier. Level 0, which meets near
  terrain, keeps it on every tier.
- **The same on every tier**, and why:
  - *Level 0's images near the join.* Timed by alternate frames within one session (`quadrature.distant.detail=alternate`,
    about 15,500 frames of each kind a place), they cost 0.01 to 0.02 ms: 6.180 against 6.194 ms at the woodland and
    7.425 against 7.415 ms at the highland. Nothing is saved by leaving them off.
  - *The crossfade, fill tiles and arrival* (sections 14, 18 and 19). They are S5, no popping, hole or wall, which
    every tier keeps.
  - *Water* (section 21). Its own timer reads 0.01 to 0.06 ms a frame, into the water set, inside the line's error.
  - *The budgets on the client thread*: new materials a frame (`materialsAFrame`, 32, section 23), storing at most
    1 ms a frame, and the build threads, which are Cubature's preview pool. They bound CPU time on the client thread or
    on the pool, which the benchmark does not measure; a slower GPU gains nothing from smaller ones.
- The settings come from `core.tier.TierSettings`; the player's tier for the group is `quadrature.tier.distantTerrain`
  or an `override distantTerrain` line, and a stored `override distantReach` line, the group's key while it set the
  reach alone, still names it.

### 29.2 Measured, 2026-11-28 and 29

The branch (main of section 27 merged; sessions N1 to N5) and, for the images, a later build of it (session A): the
32 km world (seed 2485331, scale four), own terrain, reversed depth, 1280 by 720, view distance 12, each session
`--measure` on a fresh copy of one instance, two forest places held about four minutes each (a woodland and a
highland, 14 views each, the views 9 blocks apart in height), with `-Dquadrature.tierBench=once` so that each session
also measured the card. Figures are medians of 52 or 53 report windows a place, taken with every wanted tile stored and
none building, and with the benchmark's own run left out.

| Session | Reach, tops occluded | Faces, woodland and highland | Arena used, MiB | Workbench ledger run |
|---|---|---|---|---|
| N3 | 256, level 0 | 920,023 and 1,383,762 | 27.6 and 27.8 | 493 |
| N4 | 384, level 0 | 1,250,500 and 2,372,010 | 46.2 and 53.3 | 497 |
| N2 | 512, level 0 | 1,814,445 and 3,319,774 | 72.9 and 81.0 | 481 |
| N1 | 512, every level | 1,856,519 and 3,782,074 | 76.2 and 88.7 | 480 |
| N5 | 768, every level | 2,188,473 and 6,412,232 | 128.5 and 159.7 | 499 |

- **The faces repeat.** At the same settings the sessions on the earlier base (A to D, Workbench ledger runs 479,
  483, 484 and 485) drew the same faces as N1 to N4 at the woodland, to the face, and within 0.05% at the highland; N1 drew 1.857 and 3.782 million where the run of 2026-11-20 drew 1.871 and 3.764, and
  N5 2.188 and 6.412 where it drew 2.205 and 6.388. A tier's faces are a property of its settings and the place.
- **Tops without occlusion past level 0** take 0.04 and 0.46 million faces off at reach 512 (2 and 12%), 4 and 10% at
  256 and 384 against the 2026-11-20 runs with every level occluded; 3.3 and 7.7 MiB of the arena's use, no page. On
  the line below that is 0.04 and 0.43 ms. The picture hardly shows it: N2's 28 views against N1's score 61.75 dB, an
  SSIM of 1.0000, 0.006% of pixels changed (`frames.quality`). No repeat of N1's settings was played, so there is no
  noise floor beside that figure. HIGH and MAX keep every level's occlusion all the same: their budget is not short of
  the faces, and the picture is held at its best where it costs nothing a player can see.
- **What each tier's picture is,** against HIGH's (N1), 28 views: MEDIUM 32.15 dB and SSIM 0.952, LOW 26.29 dB and SSIM
  0.897 with 8.6% of pixels changed, and MAX 33.34 dB and SSIM 0.967. The differences are the reach's: the shared
  fog begins at ring 0's reach and ends at the outermost ring, so a shorter reach brings the fog in and hides the
  farthest ground.

**The times were not repeatable on 2026-11-28 and 29, and the line is kept.** The same build at the same views read distant
terrain's opaque layers at 6.21 and 7.29 ms in N1 and at 2.97 and 4.74 ms in N2, the next session, with faces equal but
for the tops; sessions A to D and N1 read the slow figures, N2 to N4 the 2026-11-20 line's (0.00 to 0.15 ms over it at
the woodland, 0.13 to 0.52 ms at the highland). Within the sessions the benchmark's opaque terrain repeats spread 121 to
201%, against 0.03 to 0.07% when it was calibrated, and its terrain ratio read 0.95 to 0.97 in most and 0.78 in N2;
desktop programs held the card beside the game. The slow figures are not distant terrain's: its faces, arena and
pictures repeat exactly, and the line fitted on 2026-11-20 on a quiet card came within 0.08 ms over and 0.36 ms under
each held place. So the line stands, 0.973 ms, 0.928 ms a million faces and 0.181 ms a million render pixels, and the
tiers are priced at their measured faces (Workbench ledger finding `distant-gpu-times-noisy-20261129`). Session
A's images were timed by alternate frames inside one session, which the noise between sessions does not reach.

### 29.3 What the benchmark counts

Benchmark version 7. Each tier's distant terrain is the line at the faces its own settings draw, the mean of the two
places: 1.152, 1.811, 2.819 and 4.300 million (version 6 took 1.25, 1.98, 2.82 and 4.30, every level's tops
occluded). On the reference card at 2560 by 1440 that is 2.34, 3.05, 4.26 and 5.63 ms. The memory each tier holds
counts the arena's pages, not its use, since the memory tier compares with memory free: 64, 128, 192 and 256 MiB at
the busier place, with the material images, 3 MiB, 67, 131, 195 and 259 MiB (version 6 took 40, 80, 141 and 250 MiB
from the size survey). Each tier then holds 334, 711, 1,083 and 1,450 MiB at 2560 by 1440.

On the run the unit test holds, this card takes the tiers it took at version 6: HIGH at 1280 by 720 (6.56 ms of the 7,
a fit of 1.07), MEDIUM at 1920 by 1080 (1.32) and 2560 by 1440 (6.29 ms, 1.11; 6.42 and 1.09 at version 6), LOW at
3840 by 2160 (6.48 ms, 1.08), memory MAX at all four. The quality settings take 0.08 to 0.13 ms off MEDIUM's and LOW's
predicted cost there; their larger gain is memory.

A result stored by version 6 or earlier is measured again when the first screen opens, as any result under another key
is, and is no longer applied at startup meanwhile: its tiers were priced by another calibration and set other values
(`StoredTiers.appliesAtStartup`).

### 29.4 Verified on the first-launch path

The branch (main of the time merged, with a Cubature build standing in), on one instance kept between three
launches, `-Dquadrature.tierBench.firstLaunch=true` and no distant setting on the command line, six views of the
woodland place (Workbench ledger runs 503, 504 and 506):

1. Nothing stored. Startup said so and applied nothing; the benchmark ran at the first still view (its repeats within
   0.8 to 4.2%, a score of 0.961), chose speed MEDIUM and memory MAX at 1280 by 720 (HIGH's fit 0.97 at this place, with the light's
   depth off and its box not measured; the unit test's run, another place at radius 16, takes HIGH), stored version 7 and logged what the tiers set from the next
   launch: `quadrature.distant.reach=384` and `quadrature.distant.occludedTops=1` beside the other groups'. Distant
   terrain ran on its own settings, every level's tops occluded.
2. The stored file replaced by a version 6 result under version 6's key, its speed tier LOW. Startup: "the stored
   result is of benchmark version 6, this is version 7; nothing applied"; distant terrain again on its own settings.
   The benchmark ran again, the stored result being under another key, the same GPU and another benchmark version; the
   band from LOW gave way to MEDIUM, which fitted by more than the band (1.36), and version 7 was stored.
3. Startup set `quadrature.taa=true`, `quadrature.scale=0.77`, `quadrature.distant.reach=384`,
   `quadrature.distant.occludedTops=1` and `quadrature.shadow.near=false` before the game's classes loaded, and kept
   nothing given on the command line; distant terrain's report named level 0's tops alone as occluded, and its settled
   windows drew 1,250,500 faces, N4's at the same place, against 1,293,653 in the second launch with every level's
   tops; the benchmark did not run again but took the stored tiers. MEDIUM's reach, 384, is also distant terrain's
   own default, so at this tier the tops alone tell the tier's settings from the defaults in the picture; the reach
   reaches distant terrain by the same property path.

### 29.5 Open

- Refit the line, its fixed part and pixels, on a quiet card: the times of 2026-11-28 and 29 could not separate the per-face and
  per-pixel parts, and a 2560 by 1440 session was not played for the same reason.
- Occlusion computed in the fragment stage from a tile's heights (section 6) would keep the shading at no faces; with
  the picture as measured above it is not needed for the tiers.
- A second card (capability item 8).

## 30. Leaves as cutout

Service S6's last part. Level 0's leaf faces are cut out against their images near the join, as near terrain's cutout
layer cuts its leaves; every other leaf face is drawn solid in its color from afar (section 8). Built on
`feat/distant-leaves-cutout`, measured 2026-11-29.

### 30.1 What near terrain's leaves show at the join

Near terrain draws leaves through the game's cutout layer: the block texture's smaller copies, sampled nearest within a
level and linear between levels, and a fragment dropped where alpha is not over 0.1. The game makes a smaller copy of
an image with clear texels as the mean in light (a stored value to the power 2.2) of the four texels under it, a clear
one counting as none, and makes a mean alpha under 96 clear. Over Riven's 56 leaf images (28 trees, two each), as 16 by 16 texels:

| Copy | Texels dropped at 0.1 |
|---|---|
| 16 by 16 | the clear share, 33 to 73% |
| 8 by 8 | 0 to 50%; over 20% mostly for the sparse leaves (acacia, mesquite, juniper, kapok, the palms, olive, tree fern) |
| 4 by 4 | 0 for most; 6 to 25% for the sparse leaves |
| 2 by 2 and 1 by 1 | none |

A plain box mean of alpha drops the same texels at that reference, since a mean of four is under 0.1 only where all
four are clear: the reference, not the rule, keeps the smaller copies' alpha meaningful. The game's rule is matched all
the same, so a distant leaf drops exactly what a near one drops.

At a vertical field of 70 degrees a block d blocks away spans 514 / d pixels of a 720-pixel-tall frame, so its image is
read at copy log2(16 d / 514) and at one copy finer at 1440 pixels. At the join of view distance 12 (176 blocks) that is
copy 2.5 at 1280 by 720 and 1.5 at 2560 by 1440; where level 1's band begins (320 blocks), 3.4 and 2.4. A texel is
dropped only where both copies the sample mixes are clear or nearly.

### 30.2 The cut-out

- **Images.** A leaf material's two layers (`MaterialTable.cutoutImage`) keep the source's alpha; a clear texel holds
  the fill it holds in a solid image (section 8). The smaller copies (`halveCutout`) take the game's alpha rule and
  keep the solid image's colors, box means of stored values, so a leaf drawn solid looks as before and the flat color is
  still the one-texel copy's. Unit tests hold both. Other materials' layers stay opaque, so glass and ice, which the
  mesher puts in the leaf layer, are never cut; in a frame that cuts leaves they do take the leaf layer's sampler and
  show their image down a whole side face, as a leaf does.
- **The test.** In the fragment stage, on the leaf layer while leaves are cut out, a level 0 face within
  `detailEnd` reads its image through a sampler of its own, nearest within a copy and linear between copies, and is
  dropped where the alpha, eased toward 1 as the image fades into the flat color, is not over 0.1
  (`DistantProgram.CUTOUT_REFERENCE`). The image's derivatives are taken before any fragment is discarded. A leaf side
  face shows its image down its whole height, since a leaf run is one material. A dropped fragment writes nothing, on the
  forward path and into the targets alike; the fades between levels and at the join discard as before, so in the join's
  band each pixel is near terrain's cut-out or distant terrain's.
- **Where.** `quadrature.distant.leaves`: `cutout` (the default) where the game cuts its own leaves out (fancy
  graphics; on fast graphics leaves stay solid), `solid`, or `alternate`, which interleaves the two by a mix of the
  frame's number and times each in the report. The light's view holds no distant terrain, so nothing changes there.
- **Far sides.** The mesher makes no face between leaves, so through a dropped texel there is what lies behind the
  crown, where near terrain shows the leaves behind. `quadrature.distant.leaves.farSides=on` also draws the
  away-facing leaf groups of level 0's tiles within the images' reach. Off: measured below, they cost more than they
  show.
- **The targets.** Crowns write as before (section 16.8); `shaded.leaves=plain` divides by the image's cover, which
  assumes a solid face, and stays as it was, not the default.

### 30.3 Coarser levels: solid

This rests on the images' smaller copies (30.1) and the pixel sizes above, not on a session drawing a coarse level cut
out. Level 1's nearest leaf faces, at 320 blocks, read copy 3.4 at 1280 by 720 and 2.4 at 2560 by 1440, where no Riven leaf
image drops a texel (30.1); farther levels read smaller copies still. A cut-out there drops nothing and shows the
one-texel copy's color, which is the solid face's flat color (`seenFromAfar`), and near terrain's leaves at that
distance would read the same copies. So coarser levels keep no images and draw leaves solid: the two are the same
picture, and solid needs no look-up. At 3840 by 2160 level 1's nearest faces read copy 1.8, where the sparse leaves can
drop a texel; that is not measured.

### 30.4 Measured, 2026-11-29

The 32 km world (seed 2485331, scale four, `quadrature.distant.world=16384`), view distance 12, reach 384, every
level's tops occluded, the forest tour's views from above (Riven's `forests-2485331`, 26 degrees down from about 30
blocks over the canopy), `--measure` on fresh copies of one instance, textures still.

| Session | Build | Window | Leaves | Workbench ledger run |
|---|---|---|---|---|
| X1 | first build | 1280 by 720 | cut out, far sides drawn | 515 |
| B | first build | 1280 by 720 | solid | 516 |
| A2 | first build | 1280 by 720 | cut out, far sides drawn, X1 again | 517 |
| D | first build | 1280 by 720 | `alternate`, far sides drawn | 518 |
| C | first build | 1280 by 720 | cut out, view distance 24: the reference | 519 |
| D2 | second build | 2560 by 1440 | `alternate` | 520 |
| F1 | third build | 2560 by 1440 | cut out | 521 |
| F2 | third build | 2560 by 1440 | solid | 522 |
| F3 | third build | 2560 by 1440 | cut out, F1 again | 523 |
| F4 | third build | 2560 by 1440 | cut out, view distance 24: the reference | 524 |
| G | fourth build | 1280 by 720 | cut out, the shaded path and the join's fade | 525 |

The first and second builds stand on one main; the third and fourth have a later main merged, with the coverage map as the join. C and
F4 ended unsettled at a view near terrain at view distance 24 did not settle for (the 13th of 17 and the 7th of 9);
their first 12 and 6 views were taken from the instance's screenshots, so the references stand on those views. The
whole tour's level views stood inside crowns or in the ground in this world, so the 1280 by 720 scores of single pixels
use the nine views from above alone and the 2560 by 1440 sessions play only those.

- **Against solid.** At 1280 by 720, A2 against B over the whole tour: PSNR 59.10 dB, SSIM 0.9995, against 71.48 dB
  and 0.9999 between the two cut-out runs. In the distant half of the views from above, 973 of 4.1 million pixels differ
  from solid in both cut-out runs and agree between them, against 270 that differ between the runs: 0.02%. At 2560 by
  1440, F3 against F2: 52.47 dB, SSIM 0.9985, against 57.37 dB and 0.9993 between F1 and F3; 53,522 pixels (0.16%) differ
  reproducibly, 14,292 (0.06%) in seven views; the other two (a near tree, and a view standing in the ground) are
  noisy between the runs as well. The changed pixels are texels of distant crowns from the join out to the images'
  fade: nearest texels where solid leaves blur them, and single dropped texels at crowns' edges and in the sparse
  leaves. Across the join no line shows in either mode.
- **Closer to near terrain.** In C and F4 near terrain reaches 368 blocks and draws the crowns that distant terrain
  draws at view distance 12. Over every pixel of the rows in which the cut-out changes the picture (between the 5th and
  95th percentile of those pixels' rows, each view), at 2560 by 1440: texel detail (the mean absolute Laplacian of
  brightness) 35.2 cut out, 34.4 solid, 38.3 near; brightness 65.0, 65.0 and 61.9. At 1280 by 720: detail 33.8, 33.4
  and 39.5; brightness 61.2, 61.2 and 56.2. The cut-out moves distant crowns a little toward near terrain's texel detail
  and leaves their brightness as it was. On the changed pixels alone, which favor a difference from solid by their
  choice, detail is 47.8 cut out, 16.0 solid and 42.2 near at 2560 by 1440.
- **Cost.** D2, cut-out and solid frames interleaved over 125 report windows and 72,886 timed frames at 2560 by 1440:
  distant terrain's GPU time differs by 0.000 ms in the median window and -0.001 ms in the mean, with the same faces.
  With the far sides drawn (D, 1280 by 720) cut-out frames drew 285,195 more faces (9.5%) and took 0.505 ms more in the
  median window (0.413 ms in the mean), for a picture that changed on 0.02% of its pixels; they are off by default.
  Nothing is added to the tiers and the benchmark's version stands.
- **The shaded path and the join's fade** (session G, fourth build, 1280 by 720, the version 5 stage shown,
  `shaded=on`, the join's fade on both sides, Workbench ledger run 525): distant terrain drew into near terrain's
  targets in 108 report windows, the writer audit found none of 94 items left changed in its three passes, the leaf
  layer's sampler included, the driver logged no move to host memory, and the fade's band was read at 160 to 176
  blocks. A dropped texel's discard comes before every write, as the fades' does; the targets were not imaged.
- **Solid against the build before.** Not compared in a game: a solid leaf's colors are the unit tests', and the
  opaque and leaf layers now read images with derivatives taken before any discard.
- **A difference that is not the cut-out's.** In one view at 1280 by 720 B's near ground under a tree is lighter than in
  both cut-out runs and in C, which agree with each other: B's own near terrain, not distant terrain.

### 30.5 Left

- Faces between leaves at level 0, for a crown as dense as near terrain's through the cut-out, would add faces and a
  tile store version; not needed at the resolutions measured.
- 3840 by 2160, where level 1 could drop texels of the sparse leaves (30.3).

## 31. Mesh shaders on distant terrain

The carried Phase 4 item "mesh shaders as a second technique, measured on distant terrain" and REQUIREMENTS 5's
measurement: the same terrain drawn with mesh shaders and with the current technique, frame time, memory and build cost.
Measured on the RTX 3060 only, 2026-11-29.

### 31.1 What is built

Behind `quadrature.distant.technique`: `vertex` (the default) is the technique of section 16.8, each face record
expanded in the vertex stage, one indirect draw a layer and page; `mesh` draws the opaque and leaf layers with a task
and a mesh stage (`GL_NV_mesh_shader`, asked of `CapabilitySet` as mesh shaders; where they are absent or the stages
do not build, the vertex technique draws and the log says why); `alternate` chooses one or the other a frame by a third
bit of the frame's mix and times the two apart. Water, the debug views and the box view stay with the vertex technique.

- **Clusters.** Each group of a tile's mesh is cut, in the order its records lie, into clusters of 32 faces, and each
  cluster gets a box of 8 bytes in the tile's own units (`ClusterBounds`): x and z in cells, 7 bits each, y in blocks,
  16 bits each, holding every corner exactly as the vertex stage places it. The boxes are made on the build threads, on
  Cubature's preview pool, and follow the tints in the tile's block of the arena, only when the technique is not
  `vertex`. They are not stored on disk.
- **Task entries.** The frame's list cuts each drawn group into entries of up to 32 clusters (16 bytes: the tile's
  record and the group's direction, the first face, the faces, the word of the first box), laid out by layer and page as
  the commands are. A layer and page is one `glDrawMeshTasksNV` of as many work groups as entries.
- **Task stage.** An invocation a cluster: the box is skipped when all eight corners lie beyond one of the view's four
  side planes in clip space (which holds for reversed depth), or, with `quadrature.distant.mesh.facing=on` (the
  default), when the eye lies on the back of every face's plane. The kept clusters' pieces are sent on in their order.
- **Mesh stage.** A work group a piece of 16 faces (`quadrature.distant.mesh.faces=8`, 8): 64 vertices and 32
  triangles, inside NVIDIA's guidance of 64 and 126. Each corner is built by the vertex stage's own text, now one function
  (`DistantProgram.FACE`) that both stages call, and joined into the same two triangles, corners 0 1 2 and 2 1 3,
  for the same fragment stage.
- `quadrature technique <vertex|mesh|alternate> [facing|all]` sent by a tour's `tellraw` changes the technique from
  then on, so one session captures the same views drawn each way.

### 31.2 How it was measured

The 32 km world (seed 2485331, scale four, `quadrature.distant.world=16384`), view distance 12, own terrain, reversed
depth, the forward path, textures still, `--measure` on fresh copies of one instance, Quadrature with a Cubature
build standing in. The places are section 29's: the woodland and the highland, 14 views each, alternating 9 blocks in
height, about 20 s a view. The flight is three segments of 18 s at 16 blocks a second at height 230 northward from the
highland, joined by 9-block jumps, not the baseline's 60 s. MEDIUM is reach 384 with level 0's tops occluded, MAX reach
768 with every level's. GPU time is distant terrain's own timer around the forward opaque and leaf draw, the two
techniques interleaved frame by frame and paired by the 5 s report window; held windows count only with every wanted
tile stored and none building. Frames were capped at 120 a second (about 600 samples a window), so the times are those
of the card's state at the cap, the same for both techniques; at MAX and 2560 by 1440 on the highland the frame fell
under the cap.

### 31.3 Frame time

Median window, vertex and mesh, and the median of the windows' differences; 52 to 54 windows at each held place, 8 or 9
on the flight:

| Output, reach | Place | Faces | Vertex | Mesh | Mesh less vertex | Workbench ledger run |
|---|---|---|---|---|---|---|
| 1280 by 720, 384 | woodland | 1.25 million | 2.635 ms | 2.014 ms | -0.618 ms (-23%) | 544 |
| | highland | 2.37 million | 3.450 ms | 2.752 ms | -0.710 ms (-20%) | |
| | flight | 1.34 million | 2.748 ms | 2.276 ms | -0.477 ms (-17%) | |
| 1280 by 720, 768 | woodland | 2.19 million | 3.287 ms | 2.458 ms | -0.780 ms (-24%) | 545 |
| | highland | 6.40 million | 7.716 ms | 6.826 ms | -0.890 ms (-12%) | |
| | flight | 3.87 million | 4.010 ms | 3.797 ms | -0.188 ms (-5%) | |
| 2560 by 1440, 384 | woodland | 1.25 million | 3.454 ms | 2.706 ms | -0.709 ms (-21%) | 546 |
| | highland | 2.37 million | 5.982 ms | 4.758 ms | -1.193 ms (-20%) | |
| | flight | 1.34 million | 3.417 ms | 2.922 ms | -0.514 ms (-16%) | |
| 2560 by 1440, 768 | woodland | 2.19 million | 5.006 ms | 4.032 ms | -0.971 ms (-20%) | 547 |
| | highland | 6.40 million | 14.201 ms | 12.152 ms | -2.044 ms (-14%) | |
| | flight | 3.87 million | 7.760 ms | 6.977 ms | -0.789 ms (-10%) | |

- **The mesh technique is faster in every row**, by 0.6 to 2.0 ms held and 0.2 to 0.8 ms in flight. The faces drawn are
  the same, and equal to section 29's to the face (1,250,518 against N4's 1,250,500; 2,188,473 against N5's).
- **Alternation charges neither technique.** A session at MAX and 1280 by 720 switched by chat in blocks of four views,
  vertex, alternate, mesh, alternate, vertex, mesh, vertex, at both places (Workbench ledger run 549). Vertex alone read
  3.27, 3.26 and 3.20 ms at the woodland and 3.20 and 3.18 within the alternating blocks; 7.68, 7.63 and 7.74 at the
  highland against 7.64 and 7.53. Mesh alone read 2.54 and 2.43 against 2.43 and 2.41, and 6.64 and 6.64 against 6.75
  and 6.67. The saving is about 0.8 ms (25%) at the woodland and 1.0 ms (13%) at the highland either way.
- **The client thread** issues the draw in 0.020 to 0.071 ms by vertices and 0.024 to 0.091 ms by meshes, the task
  entries' upload; the frame's list holds 2,214 to 12,054 task entries beside 1,367 to 7,766 commands.
- **Facing.** Every timed session skipped clusters that face away. In the picture session (31.5), not interleaved, the
  mesh technique read 2.04 to 2.07 ms culling by the view alone and 1.99 to 2.14 ms with facing: the tile's own test by
  direction groups (`TileCulling.facing`) already skips most of what it could.

### 31.4 Memory and build cost

| | MEDIUM, woodland and highland | MAX, woodland and highland |
|---|---|---|
| Cluster boxes | 1.37 and 1.56 MiB, beside 43.0 and 48.9 MiB of face records | 3.78 and 4.65 MiB, beside 118.9 and 146.0 MiB |
| Arena used, mesh technique built (ledger 544, 545) | 47.6 and 54.8 MiB | 132.3 and 164.3 MiB |
| Arena used without boxes, section 29 (ledger 497, 499) | 46.2 and 53.3 MiB | 128.5 and 159.7 MiB |
| Pages | 1 and 2, as before | 3 and 4, as before |

- **The boxes are the only memory added:** 3.2% of the face records, 1.4 to 4.6 MiB of the arena once its 4 KiB
  granules are counted, no page more. On the heap a resident tile holds 24 more integers.
- **Build cost.** Making a tile's boxes took 27 to 45 us on the preview pool, the mean over the session's tiles, against
  1.22 to 1.62 ms to mesh it: 2 to 3% of meshing, measured by wall time as meshing is.

### 31.5 The picture

- **The woodland, reach 384 with every level's tops occluded, 1280 by 720** (Workbench ledger run 543): the same two views captured by
  vertices, by meshes culling by the view alone, by meshes with facing and by vertices again are identical to the byte
  (`frames.compare exact`).
- **Both places at MAX, 1280 by 720** (ledger run 549, the blocks drawn by one technique): the woodland's four views are
  identical to the byte across the techniques. At the highland the vertex blocks repeat exactly, the mesh blocks repeat
  exactly, and the two differ in 10 and 11 single pixels of 921,600 in each view, all in the top 90 rows at the horizon,
  where the mesh technique shows ground the vertex technique leaves to the sky: far faces smaller than a pixel rasterized
  from corners worked out by another stage. Within `near`; not traced further.

### 31.6 Decided, and what is open

**Two techniques.** The mesh technique is kept behind its switch as the measured second technique for distant terrain: on
the RTX 3060 it draws the same faces into the same picture 5 to 24% faster, for 3% more arena and 2 to 3% more build
time. The vertex technique stays the default, and the technique another vendor would need, water's and the debug views'.

Making `mesh` distant terrain's default waits on:

- the floor card. Published throughput puts the two near parity on Turing (research R2, 5.6); a rented RTX 2060 Super or
  2070 running the four timing sessions and the block session would take about two hours;
- the tier benchmark's line, fitted to the vertex draw (section 29.3), and S8's bar, set on it (section 27.5);
- the shaded path: the mesh technique's program into the targets is built and has not run in a game.

Not measured: 3840 by 2160, pieces of 8 faces, facing against none interleaved, the mesh technique on the shaded path.
## 32. Phase 4 as one system

The integration run of the merged system, on Quadrature with a Cubature build standing in, 2026-11-29. Its
checks pass (Workbench job j_01M8M4BH5WPS30QCD82SMJ: build, mixins and shaders). The JAR it builds is byte for byte
the JAR of the last commit that changed code (SHA-256 573467df...), since every commit after it changes docs alone: the kept tour runs 542
and 548 of section 28.3 are runs of this JAR.

The run was stopped before any session captured a view. The first session, the forest tour on an instance of its own,
held the GPU for about two minutes and was cancelled with the wait for the lease; nothing of it is evidence.

| Check | State |
|---|---|
| The forest and water tours of 21.3 against main's earlier builds | Not run; both tours lint clean |
| The overlay tour of 25.5 (the tower from 2 km, build to drawn) | Not run; measured on its own branch (25.5) and not touched since |
| The kept tour of 28.3 after the far jump, normal look | Not run on this instance; runs 542 and 548 are of the same JAR |
| A warm against a cold join (24.6) under the order `meet` | Not run; measured on its own branch (24.6) and not touched since |
| S8 and S9 again (27's method) | Not run; the figures of 27 stand |

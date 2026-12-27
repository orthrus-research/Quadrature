# Connected textures: the `quadrature:connected` format, version 1

How a resource pack or mod declares that a block's texture connects to its neighbors, and what Quadrature draws of
it. **The format may still change while Quadrature is at 0.1.0-dev versions.**

## Where it goes

In the texture's own mcmeta, `<texture>.png.mcmeta`, under `quadrature:connected`. The section is one object, or a
list of objects. Each object is an *entry*. The file is parsed as the game parses an mcmeta, so what the game
tolerates, such as comments, is tolerated here.

The game pairs a PNG with the mcmeta of the highest pack that has one, and only if that pack is the PNG's own or
above it. So a pack that replaces only the PNG gives the plain texture: the old frame art may not fit the new
picture. A pack that adds only an mcmeta connects the PNG below it, but replaces the whole mcmeta, so it must copy
any `animation` section.

## Keys

| Key | Values | Default |
|---|---|---|
| `version` | `1` | Required |
| `join` | `"all"`, `"horizontal"`, `"vertical"` or `"none"`: which neighbors in the face's plane are read | `"all"` |
| `border` | The frame's width in pixels, at least 1 and at most a third of the texture's | Exactly one of `border`, `frame` |
| `frame` | A texture 4 tiles wide and 1 high, with alpha | |
| `fill` | What is shown inside the joins: a texture of 1 tile, only with `frame`; or an object with `random` or `repeat`, with `frame` or with `join` `"none"` | The plain texture |
| `with` | `"state"`, `"block"`, `{"same": [...], "blocks": [...]}`, or `{"rule": "mod:name"}` alone | `"state"` |
| `covered` | `"break"`, `"join"` or `"fold"` | `"break"` |
| `on` | The blocks the entry applies to | Every block showing the texture |

With `join` `"none"` there is no `border`, `frame`, `with` or `covered`, and `fill` must be an object.

A texture is named like `mymod:blocks/panel_frame`, for `assets/mymod/textures/blocks/panel_frame.png`. A tile is
the size of the plain texture, the one the mcmeta belongs to.

### `border`: no new art

The frame is the outer pixels of the plain texture. On a side that joins, those rows or columns are replaced by the
mirror image of the ones inside them. Where two sides join and the corner between them does not, the corner square
keeps its own pixels, which mark the inner corner. A wider border than a third would mirror pixels of the opposite
side's frame, so it is refused like any bad value.

### `frame`: a frame over a fill

The frame texture is a strip of four cells, left to right:

1. the whole frame, as on a lone block;
2. the left and right edges;
3. the top and bottom edges;
4. the four marks of the inner corners.

Each quarter of a face is the fill with the matching quarter of one cell drawn over it, by the cell's alpha:

| Neighbors beside this quarter that join | Cell |
|---|---|
| neither side | 1 |
| only the one above or below | 2 |
| only the one to the left or right | 3 |
| both sides, not the diagonal | 4 |
| all three | none: the fill alone |

One frame can serve many fills. The plain texture's width must be even.

The older compact sheet of 2 x 2 tiles is the same art with each cell already painted over the fill: the fill top
left, cells 2 to 4 top right, bottom left and bottom right, with the plain texture as cell 1.

### `join`: which neighbors are read

Right, down and the rest are the texture's own: they turn and mirror with the picture on the face. On an unturned
cube they are:

| Face | The picture's right | The picture's down |
|---|---|---|
| top | east (+X) | south (+Z) |
| bottom | east (+X) | north (-Z) |
| north | west (-X) | down (-Y) |
| south | east (+X) | down (-Y) |
| west | south (+Z) | down (-Y) |
| east | north (-Z) | down (-Y) |

- `"all"`: the eight neighbors.
- `"horizontal"`: only those left and right of the picture. A side that is not read does not join, so the top and
  bottom edges are always drawn. Of a `frame` strip only cells 1 and 3 are used.
- `"vertical"`: only those above and below. Of a `frame` strip only cells 1 and 2 are used.
- `"none"`: no neighbor. The face shows the picture that `fill` picks, alone.

The strip stays four cells wide whatever the join; an unused cell may be empty. `border`, `with`, `covered` and `on`
work under `"horizontal"` and `"vertical"` as under `"all"`. A pillar lying on its side joins along its axis, and on
the top face of an unturned cube `"horizontal"` joins east and west.

### `fill` as an object: many pictures

The object has exactly one of `random` and `repeat`. Under a join it needs a `frame`, which is drawn over each
picture; joining is decided by the blocks, never by which picture they show.

| Key | Values | Default |
|---|---|---|
| `random` | A list of 1 to 16 textures of 1 tile each | |
| `weights` | With `random`: one whole number from 1 to 1000 for each texture | All 1 |
| `seed` | With `random`: a whole number from 0 to 2147483647 | `0` |
| `per` | With `random`: `"block"`, every side of a block shows the same pick, or `"face"`, each side picks its own | `"block"` |
| `repeat` | One texture `size[0]` tiles wide and `size[1]` high | |
| `size` | With `repeat`, required: `[width, height]` in tiles, each 1 to 16, at most 64 tiles | |

**`random`** follows from the block's position, the face and the entry alone, so it is the same in every world, on
every machine and after every reload. No picture is turned or mirrored at random. The number is computed in 32-bit
integers that wrap:

```
mix(h): h ^= h >>> 16; h *= 0x85EBCA6B; h ^= h >>> 13; h *= 0xC2B2AE35; h ^= h >>> 16
h = mix(seed + 0x9E3779B9); h = mix(h + x); h = mix(h + y); h = mix(h + z)
with per "face": h = mix(h + side + 1)        side: down 0, up 1, north 2, south 3, west 4, east 5
r = (h as unsigned * the sum of the weights) >>> 32
the pick is the first i with r < weights[0] + ... + weights[i]
```

`side` is the side of the block the face looks out of, however its picture is turned.

**`repeat`** lays the sheet over the world, one tile to a block. With `u` and `v` the picture's one-block steps right
and down, a block at `p` shows column `floorMod(p·u, width)` and row `floorMod(p·v, height)`. So the sheet reads
unmirrored on every side, runs on across cube borders and negative positions, and turns with the picture. Block 0, 0,
0 shows the top left tile, and on the sides of a cube the sheet's top row lies where `y` is a multiple of the height.

### `with`: which neighbors join

`same` lists the properties that must be equal on the same block. Left out, everything is compared: every
property, and Cubature's block word, which tells apart the kinds that one block state can stand for. A list
compares only what it names, so it ignores the word; `[]` asks only for the same block. A block without a named property does not join by
it.

`blocks` adds other blocks, each `"ns:id"` or `"ns:id[prop=value,...]"`. A value is read as the game reads it, so
`level=07` is `level=7`.

`"state"` is short for `{}`, and `"block"` for `{"same": []}`.

`{"rule": "mod:name"}` hands the question to a rule a mod declares through OrthLib's render interface, 1.2 or
newer. The rule is given both blocks' places and shown states and the face, the block being drawn always first. A mod
may declare it at any time on the client thread, after the textures are stitched too, and may close it again: loaded
terrain is then meshed again, with no resource reload. While it is not declared, the entry is not usable, and the face
uses the next one. A rule that throws joins nothing; OrthLib reports it once.

The states compared are the shown ones, never the ones computed from the neighbors. A block that implements OrthLib's
`BlockAppearance`, such as a facade or a cover, shows what it answers for that face; every other block shows its stored
state. A shown state that is not the stored one has no block word, so it equals only a block that has none. `on` judges
what the drawn block shows, and `with` compares that with what the neighbor shows. Joining is one-sided: it describes
this texture's faces only, so a seamless pair needs each texture to list the other.

A block that changes what it shows without changing its stored state must say so with
`World.markBlockRangeForRenderUpdate(pos, pos)` on the client thread; the faces around it are then drawn anew.

### `covered`

A neighbor is covered when its own face on this side would not be drawn, which the real blocks decide, not what they
show. With `"break"` a covered neighbor does
not join; with `"join"` it does. With `"fold"` it does not join where the block covering it is one this face joins
with, by the same `with` test as its neighbors, asked of what the covering block shows, and it does behind any other block. So where a second block of a
wall's own kind is set against the wall, lines are drawn on the wall, around the covered spot; another block against
it draws none.

## Examples

```json
{"quadrature:connected": {"version": 1, "border": 1}}
```

```json
{"quadrature:connected": {"version": 1, "frame": "mymod:blocks/panel_frame"}}
```

```json
{"quadrature:connected": {"version": 1,
  "frame": "mymod:blocks/casing_frame", "fill": "mymod:blocks/casing_fill",
  "with": {"same": ["variant"], "blocks": ["mymod:casing_glass[variant=steel]"]},
  "covered": "join"}}
```

```json
{"quadrature:connected": [
  {"version": 1, "border": 1, "with": {"rule": "mymod:pipes"}},
  {"version": 1, "border": 1, "on": ["minecraft:planks"], "with": "block"}]}
```

A shelf that joins sideways, and a column that joins up and down:

```json
{"quadrature:connected": {"version": 1, "join": "horizontal", "frame": "mymod:blocks/shelf_frame"}}
```

```json
{"quadrature:connected": {"version": 1, "join": "vertical", "border": 2}}
```

Stone in three variants, one of them rare, and a mural of 3 x 2 blocks:

```json
{"quadrature:connected": {"version": 1, "join": "none",
  "fill": {"random": ["mymod:blocks/stone", "mymod:blocks/stone_b", "mymod:blocks/stone_cracked"],
    "weights": [8, 8, 1]}}}
```

```json
{"quadrature:connected": {"version": 1, "join": "none",
  "fill": {"repeat": "mymod:blocks/mural", "size": [3, 2]}}}
```

Variants under a joined frame. A reader that does not know the object `fill` uses the second entry:

```json
{"quadrature:connected": [
  {"version": 1, "frame": "mymod:blocks/casing_frame",
    "fill": {"random": ["mymod:blocks/casing_a", "mymod:blocks/casing_b"], "seed": 4, "per": "face"}},
  {"version": 1, "border": 1}]}
```

## What is refused, and what happens then

- A face uses the first usable entry whose `on` admits its block, and the plain texture if there is none. So a
  later, simpler entry serves readers that cannot use an earlier one.
- An entry with an unknown key or value, a higher `version`, a texture of the wrong size, a plain texture that is
  not square, or unequal frame counts is skipped whole, with one log line naming the file.
- So is an entry whose rule name is not a valid key (`namespace:path` in lower case), and, without OrthLib 0.7.1 or
  newer, every entry that names a rule. A valid name that no mod has declared is not refused: the face passes over the
  entry until one is.
- So is `"join": "none"` with `border`, `frame`, `with` or `covered`, or without an object `fill`; an object `fill`
  under another join without `frame`; one with both or neither of `random` and `repeat`, with an unknown key, or with
  a key that belongs to the other of the two; a list, weight, seed or size outside the values above; and a picture
  that cannot be read, or whose size or number of frames is wrong. A sheet of `repeat` is exactly `width` x `height`
  tiles in each frame.
- A block that is not registered is ignored without a word, since packs list optional mods. A property or value a
  registered block does not have makes that one item of the list match nothing, and is logged once; the entry stays,
  and an `on` list left with no item admits no block.
- Keys starting with `_` are comments.

## The older `ctm` section

A texture that has a `ctm` section and no `quadrature:connected` section is read from the older one, so art made for
it connects without a change. With both, `quadrature:connected` alone counts, even where all its entries are
unusable. Only this much of it is read:

| Key | Read as |
|---|---|
| `ctm_version` | `1`. Required |
| `type` | `"CTM"`. Required |
| `textures` | A list of one sheet of 2 x 2 tiles, named as above. Required |
| `extra.connect_inside` | `true` is `"covered": "join"`; otherwise `"fold"` |
| `extra.ignore_states` | `true` is `"with": "block"`; otherwise `"state"` |
| `extra.connect_to` | A list of `{"block": "ns:id"}`: added to `with`'s `blocks`, in any state |
| `extra.light`, `layer`, `gregtech` | Ignored: they say how and in which layer the texture is drawn, not what joins |

The sheet holds the fill top left, the left and right edges top right, the top and bottom edges bottom left and the
four marks of the inner corners bottom right; the plain texture is the lone block. Its cells are finished pictures, so
each replaces a quarter of the plain texture and is not drawn over it.

Which layer a texture is drawn in, and whether it glows, stays with the mod that draws it: Quadrature joins it in
whichever layer it comes. GTCEu: Reloaded reads `layer`, `extra.light` and `gregtech` itself where CTM is not installed.

Any other type, key or value, a missing sheet or one of the wrong size leaves the texture plain. One log line counts
such sections and names the first. A `connect_to` block that is not registered is ignored without a word.

With the CTM mod installed, `ctm` sections are left to it, and one log line counts them; `quadrature:connected`
sections are still read and joined. CTM then joins the textures of `ctm` sections itself, in Quadrature's terrain too.

## Animation

Frames are stacked downward. The plain texture sets both the number of frames and their timing, by its own height and
`animation`, even where `frame` and `fill` hide all its pixels: an animated fill needs an animated plain texture. Each
frame and fill texture, each texture of `random` and the sheet of `repeat` among them, has the plain texture's number
of frames, or one, which is held; their own mcmeta is not
read. A sheet of the older `ctm` section follows the same rule.

A joined texture moves as the plain one does. Every tile is composed for every frame, and the game animates it from
the plain texture's `animation`: its `frames` order, the time of each, and `interpolate`. A joined face and an
unjoined one of the same texture show the same frame, also where the game itself is odd: it keeps only the frames a
`frames` list names, and a list that skips a number can leave a frame unshown, in the tiles as in the plain texture.
A list naming a frame the picture does not have leaves the texture plain. A glow moves by its own texture's section.

An animated plain texture that a mod loads or draws with a sprite class of its own stays plain: what such a sprite
shows at a given time cannot be told. So does a still one that a mod's own code loads. One log line counts both, as
textures with "a sprite class of their own". `-Dquadrature.textures.still=true`
holds the tiles at their first frame with every other animated texture.

## Glow

A glow drawn over a face has a texture of its own, and that texture carries its own section. Give it the same `join`,
`with` (the same rule, where it names one), `covered` and `on` as the face's texture: the glow then always shows the same tile as the face under it, also
where the neighbors lie in other cubes. It also shows the same pick of `random` or `repeat` where its `fill` has the
same `seed`, `per`, `weights` and number of textures, or the same `size`: the pick reads no texture's name. So two
textures of one block with the default `seed` and `per`, and as many textures with the same weights, pick the same
index. With a different section it joins by its own, and the two can differ. A glow
without a section stays plain over a joined face. Since a glow is a texture of its own, the limits below count it on its
own too: they can join a face and leave its glow plain, or the other way round.

## What Quadrature draws joined

Joined faces are drawn in near terrain, in the solid, cutout and translucent layers, in layers other mods add to the
game's, and in layers mods declare through OrthLib, where glows are drawn. These stay plain:

- A quad that does not show its whole texture on a whole face of its block, in any of the eight ways a texture can
  be turned or mirrored: a slab's side, a pane, a stair, a model with an inset or scaled texture.
- A face whose model writes its own vertices, or whose texture is loaded by a mod's own code.
- The blocks drawn outside terrain: items, falling blocks, blocks moved by pistons. So does what a machine draws by its
  own renderer, such as a controller's front.
- Distant terrain, which has no neighbors to ask: it takes one color for each face, as below.
- Everything while Forge's lighting pipeline is off (`forgeLightPipelineEnabled`), and under Quadrature's switches
  that draw terrain by the game's own path.

Distant terrain colors such a face by what a wall of the block shows open, so the frames around the tiles do not tint
a far wall. The entry is the first usable one for the block state, as near terrain takes it, and its picture is the one
joined on every side: all eight under `"all"`, both along the axis under `"horizontal"` and `"vertical"`. A `random`
fill counts its textures by their weights, a `repeat` sheet all its cells alike, and an animated texture its first
frame, as distant terrain takes any animated texture. A far block's image near the join is that picture too, its
textures mixed. Leaves, which are solid and in one color from afar, take that color from each of an entry's textures
alone, a clear pixel counting as black, and then the mean of those colors' light: were the textures mixed first, a
pixel clear in one and not in another would count as no black at all, and the leaves would be too bright. The face keeps
its plain texture where no entry is usable, where that entry's `join` is `"none"`, and where near terrain would not draw
the quad joined, which includes every quad while it joins nothing (above); an entry whose rule is not declared is passed
over until it is. No neighbor is asked, so a lone block takes the same color as a wall, and a block that shows another's
appearance is colored by its own state. The colors follow a resource reload, a rule declared or closed later, and
Forge's lighting pipeline switched off or on: every material is then colored again ([DISTANT.md](DISTANT.md), section 8).

With OrthLib 0.7.1 or newer (render interface 1.2), an entry that names a rule has its tiles in the atlas whether or not the rule is ever
declared, and counts against the limits below. OrthLib holds at most 256 rules.

An entry has a tile in the block atlas for each picture and each way it can be joined, each with mipmaps of its own:
47 to a picture under `"all"`, 4 under `"horizontal"` and `"vertical"`, 1 under `"none"`. The pictures are one, or the
textures of `random`, or the tiles of a `repeat` sheet. So the largest entry, 16 textures under `"all"`, has 752
tiles. At most 256 textures, 16,384 tiles and 64 MiB of tiles, mipmaps and every frame included, are taken; the rest stay plain, and one log line counts them. Whether a texture's tiles
fit is judged by its entries as written, before any is read, so entries that would be skipped count too. Textures and
mcmeta files are read again at each resource reload, after which near terrain is meshed again whole.

The tiles of a texture that does not move are sprites of their own. Those of one picture of an animated one lie side
by side in one sprite, seven to a row of 47, two to a row of 4, so a change of frame is one upload for each mipmap level
and picture, and no sprite is larger however many pictures there are. Such a sprite keeps its frames in memory:
for 47 tiles of 16 x 16 pixels with four mipmaps that is 65 KiB a frame and picture, and the log line of the atlas gives the
sum. The atlas holds one frame of each.

Animated joined textures have a limit of their own, on what they would upload if all of them moved in the same tick:
14 MiB. Each picture of an entry counts for one frame of its tiles with mipmaps, 3.5 times that where `interpolate` is set, since the
game then blends every pixel at every tick, and 128 KiB more for the upload itself. With one entry of one picture under `"all"` each and four
mipmaps, the limit holds:

| Texture | 16 x 16 | 32 x 32 | 64 x 64 | 128 x 128 | 256 x 256 |
|---|---|---|---|---|---|
| Animated | 74 | 36 | 12 | 3 | none |
| With `interpolate` | 40 | 13 | 3 | none | none |

These numbers come from measurement: on the reference machine a MiB so counted takes about 0.23 ms, so the limit stands
for a little over 3 ms of a tick's 50, and the game's own animated textures bring that to about 4.7 ms
([VERIFICATION.md](VERIFICATION.md), Connected textures). How long a frame is shown does not count, since textures
that change seldom can still change in the same tick. The textures are taken in the order of their names. One that the
limit does not hold is drawn plain and still animated, and one log line at each resource load says how many there are
and names the first; a smaller one after it can still fit. The entries of a texture beyond this limit or the one of
64 MiB, and the files they name, are not read, so what is wrong with such a texture is logged only once there is room
for it. `-Dquadrature.textures.measure=true` logs the time the atlas's animated textures take in a tick.

While the atlas holds joined textures, Quadrature draws the blocks of the translucent layer, of added layers and of
declared ones itself, as it draws those of the solid and cutout layers. What another mod has hooked into the game's
own block drawing (`BlockRendererDispatcher.renderBlock`, `BlockModelRenderer.renderModel`) is then skipped for blocks
drawn by a model in these layers too. If a mod's blocks look wrong there, start with
`-Dquadrature.terrain.connected=off`: those three kinds of layers go through the game's drawing again.

`-Dquadrature.terrain.connected=off` leaves every texture plain and adds nothing to the atlas.

The tiles make the atlas larger, and the limits above do not look at the largest texture the graphics card takes. If
the atlas no longer fits it and the game fails to load, start with `-Dquadrature.terrain.connected=off`.

## Reserved

These are refused for now, so that they can get a meaning later: the `join` value `"above"`; an object `fill` with
`border`; a `random` sheet written as one texture, and `repeat` written as a list; `random` and `repeat` together; random
turning or mirroring; `with` and `covered` under `"none"`; the keys `tiles`, `faces`, `maps` and `like`;
`"with": "texture"`, and `rule` beside other keys; and the section `quadrature:overlay`.

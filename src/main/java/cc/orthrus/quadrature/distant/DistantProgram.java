package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.core.fade.FadePattern;
import cc.orthrus.quadrature.core.material.KindEmission;
import cc.orthrus.quadrature.core.lod.MaterialTable;
import cc.orthrus.quadrature.core.lod.NearCover;
import cc.orthrus.quadrature.core.lod.ClusterBounds;
import cc.orthrus.quadrature.core.lod.TileDraws;
import cc.orthrus.quadrature.core.platform.Capability;
import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.platform.PlatformGateHandler;
import cc.orthrus.quadrature.frame.StateEnvelopeAccess;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL45;
import org.lwjgl.opengl.NVMeshShader;

/**
 * The shader that draws distant tiles, and the draws. A face is not stored as vertices: its 64-bit
 * record lies in the tile's page, bound as a storage buffer, and the vertex stage builds each of
 * the face's six vertices from it. The vertex number names the face (six to a face) and the corner;
 * the draw's base instance names the tile's record, as near terrain names a cube's.
 *
 * <p>Reading records from a storage buffer was chosen over integer vertex attributes with one
 * instance a face because it leaves the base instance free for the tile, needs no vertex layout, and
 * draws a page's layer with one indirect call whose commands are plain ranges of the page.
 *
 * <p>A second technique draws the opaque and leaf layers where mesh shaders are present and
 * {@code quadrature.distant.technique} asks for it (docs/DISTANT.md, section 31): a task stage takes a
 * task entry of up to 32 clusters of 32 faces, skips each cluster whose box lies outside the view, or
 * every face of which turns its back on the eye, and sends the rest on in pieces of 16 faces (8 by a
 * setting); a mesh stage builds each face's four corners from the same text as the vertex stage
 * ({@link #FACE}) and joins them into the same two triangles, for the same fragment stage. Water, the
 * debug views and the box view stay with the vertex technique.
 *
 * <p>The projection and model-view are the view's, read from the driver, so depth is whatever the
 * frame uses, reversed or not, and matches near terrain's exactly. Color is the material's flat
 * color, its biome's tint, the face's sky light and corner occlusion, the day's light and a fixed
 * shade for each direction, then the world's fog as the fixed-function state holds it when the draw
 * is made, by distance from the eye, exactly as near terrain's program applies it: with the shared
 * fog on (see {@code DistantHook.fog}) both fade by one rule.
 *
 * <p>Water's top faces, and the upper edges of its side faces, are lowered to the level the game
 * draws a water surface at ({@link NearCover#WATER_SURFACE_DROP}), and a 256th more, which leaves
 * near water ahead in depth ({@link NearCover#WATER_TIE_DROP}), so near and distant water meet
 * without a step. Water is drawn apart from the opaque layers, at near terrain's translucent pass,
 * into the water set near water is written into ({@link #WATER_INTO_SET}): unblended, by depth, so
 * that each pixel keeps one water surface, the nearest, and the set is laid over the picture once by
 * its alpha. That alpha is the alpha of the game's water image, which the material carries as its
 * cover: the game draws near water so, over its bed, and distant water drawn opaque stood out far
 * brighter (47, 68, 244 against 36, 51, 173 in the fourth run). Color, cover and fog are worked out
 * apart, so a later stage can light the surface itself.
 *
 * <p>Near the join a face of level 0 shows its material's image, not a flat color, so that near
 * terrain's images do not end on a line. The images are layers of one array texture, sixteen texels
 * a side with smaller copies, two a material as the colors are; a face finds its texel from its
 * place in its tile, whose corner is a block's corner. From {@code quadrature.distant.detailStart}
 * to {@code detailEnd} blocks the image fades into the flat color, which is its mean, so nothing
 * changes at the end and farther levels need no images. Water has none. The fragment stage works out
 * the surface (image or flat color, with the biome's tint), then its light, then the fog, each apart,
 * so that a later stage can take the surface and light it by other means.
 *
 * <p>Where two levels meet both are drawn over a band, one tile of the coarser wide, and each pixel
 * keeps one of them by {@link FadePattern}, the coarser showing more toward the edge of its hole. A
 * tile gives pixels up only to a partner that is stored: the coarser to its four children, the finer
 * to the tile over it, so a level that is still arriving leaves no hole. Which level draws a place
 * is decided for each fragment: the finest level with a shown tile there, read from one bit a tile
 * ({@code Cover}), so a level's fill tiles inside its hole are drawn exactly where finer tiles are
 * not yet. A tile that has just been
 * stored comes in by the same pattern over a few frames. A tile kept past
 * its ring takes no part. See {@code Rings.overlap} and docs/DISTANT.md, section 14.
 *
 * <p>Leaves are cut out where they have images, as near terrain's cutout layer cuts its own: a leaf
 * face of level 0 within {@code detailEnd} drops the texels whose alpha is at or under the game's
 * reference for its cutout layers ({@link #CUTOUT_REFERENCE}), read from a leaf image whose smaller
 * copies take the game's alpha ({@code MaterialTable.halveCutout}), nearest texel within a level and
 * linear between levels as the game samples its block texture. So at a given distance a distant
 * leaf face drops what a near one drops: little past some tens of blocks, where the smaller copies
 * close the gaps, and at the join the texels of the sparsest leaves and of crowns' edges. The test
 * eases off with the image across the fade to the flat color, so no line marks its end. A leaf side
 * face shows its image down its whole height, since a leaf run is one material. The mesher makes no
 * face between leaves, so through a dropped texel there is what lies behind the crown, where near
 * terrain shows the leaves behind; {@code quadrature.distant.leaves.farSides=on} draws the crowns' far
 * sides for that, at a cost the picture does not repay (DISTANT 30). Coarser levels and the rest of level 0 draw leaves solid, in the color the game's smaller copies
 * give them from afar ({@code MaterialTable.seenFromAfar}), which is what a cut-out comes to there
 * (DISTANT 30). {@code quadrature.distant.leaves=solid} draws every leaf face solid.
 *
 * <p>Two debug views ({@code quadrature.distant.debug}). {@code level} gives every face a color for
 * its tile's level. {@code box} shows where the near box stands open: after the ordinary draw, the
 * faces the box holds are drawn again in magenta, each moved straight away from the eye by
 * {@link #BOX_VIEW_PUSH} of its distance. A face moved so keeps its place on the screen and loses
 * to anything drawn at its own depth or nearer, so a pixel is magenta only where distant terrain
 * has ground in the box and near terrain drew nothing in front of it. Near terrain's cut-out
 * leaves let it through between their texels, where distant terrain's solid crowns stand behind
 * them. Distant water is left out of that second draw, and the game draws its translucent layer
 * afterwards, so near water with no near sea bed behind it shows as magenta seen through water.
 *
 * <p>The first box view drew those faces at their own depth and counted on near terrain to hide
 * them. Distant ground lies in the plane of near ground, so depth tied and magenta covered near
 * terrain almost everywhere (the third run): it showed where the two coincide, not where near
 * terrain is missing.
 */
final class DistantProgram {

    /**
     * How much darker a corner is for each of the up to three cells that close it in. The game's own
     * smooth lighting darkens by about a fifth a cell, which suits a block seen from near by; drawn
     * at every one-block step of ground seen from hundreds of blocks away it outlined every contour
     * in the first frame. 0.08 keeps a fully closed corner at three quarters of its light: enough
     * to read a step, not enough to draw a line.
     */
    static final float OCCLUSION_STEP = 0.08f;

    /**
     * How far the box view moves its faces from the eye, as a share of their distance: a hundredth,
     * 2 blocks at the box's edge and a tenth of a block at 10. Any amount settles a tie of depth;
     * this much also clears the lowered water surface and near terrain's own offsets.
     */
    static final float BOX_VIEW_PUSH = 0.01f;

    /**
     * How far inside near terrain's columns distant water must lie to give a place up, as a share of
     * a pixel's step across the ground: a sixteenth. The rasterizer places near water's edge from
     * corners snapped to its sub-pixel grid, while distant water tests the exact place at a pixel's
     * center; a center within that grid's step of the edge was decided differently by the two and
     * went to neither (DISTANT 21.3).
     */
    static final float JOIN_WATER_MARGIN = 1f / 16;

    /** Room in the fragment stage for every level's bits: 8 levels of up to 16 tiles a side. */
    private static final int MASK_UINTS = 64;

    private static final int TILES_BINDING = 0;
    private static final int PAGE_BINDING = 1;
    private static final int MATERIALS_BINDING = 2;
    private static final int BIOMES_BINDING = 3;
    /**
     * The mean of the game's occlusion over the tops of near crowns, measured in the targets (the
     * ninth run): 57 % of their pixels open and the rest spread from 0.5 up, where leaves stand
     * over leaves. Distant crowns wrote 0.999 beside it.
     */
    static final float LEAF_OCCLUSION = 0.936f;

    /**
     * The alpha at or under which a cut-out leaf texel is dropped: the game's reference for its
     * cutout layers, which near terrain tests its own leaves against.
     */
    static final float CUTOUT_REFERENCE = 0.1f;

    /** Near terrain's material table, bound here for the shaded path. */
    private static final int SHADED_BINDING = 4;

    /**
     * What a face's vertices hand the fragment stage, each as its interpolation, type and name, written by the
     * vertex stage and by the mesh stage alike from one text ({@link #FACE}):
     *
     * <ul>
     * <li>{@code fromOrigin}, {@code fromEye}: where the vertex lies from the view's origin and from the eye;
     * <li>what the surface is, apart from how it is lit: {@code faceAlbedo}, its flat color with the biome's tint;
     * {@code faceTint}, the tint alone for its image; {@code faceTexel} and {@code faceLayer}, where its image lies;
     * <li>{@code faceBelow}: how far below its top a side face's fragment lies, in blocks; 0 on a top or bottom face;
     * <li>how it is lit: {@code faceLight}, sky light, the day, corner occlusion and the shade of its direction;
     * {@code faceCover}, its material's cover;
     * <li>{@code faceInto}: a hair's breadth into the block a side face belongs to, so that the face is counted to
     * that block's chunk column and not to the one it looks at;
     * <li>{@code faceLevel} and {@code faceShows}: the tile's level, and how much of it shows: 0 to 1 while it
     * arrives, below 0 for a tile kept past its ring, which takes no part in any fade; {@code facePartners}, which
     * of the tile's partners in a crossfade are stored: 1 its children, 2 the tile over it;
     * <li>for the targets: {@code faceDirection}, which way the face looks; {@code faceState}, its state's number in
     * near terrain's table; {@code faceSky}, its sky light as stored, 0 to 1; {@code faceOcclusion}, its corner
     * occlusion as a factor.
     * </ul>
     */
    private static final String[][] VARYINGS = {
        {"", "vec3", "fromOrigin"},
        {"", "vec3", "fromEye"},
        {"", "vec3", "faceAlbedo"},
        {"", "vec3", "faceTint"},
        {"", "vec2", "faceTexel"},
        {"flat", "float", "faceLayer"},
        {"", "float", "faceBelow"},
        {"", "float", "faceLight"},
        {"", "float", "faceCover"},
        {"flat", "vec2", "faceInto"},
        {"flat", "int", "faceLevel"},
        {"flat", "float", "faceShows"},
        {"flat", "int", "facePartners"},
        {"flat", "int", "faceDirection"},
        {"flat", "uint", "faceState"},
        {"flat", "float", "faceSky"},
        {"", "float", "faceOcclusion"},
    };

    /** The varyings declared with a direction ({@code out} or {@code in}), as arrays for the mesh stage. */
    private static String varyings(String direction, boolean arrays) {
        StringBuilder text = new StringBuilder();
        for (String[] varying : VARYINGS) {
            text.append(varying[0].isEmpty() ? "" : varying[0] + " ").append(direction).append(' ').append(varying[1])
                .append(' ').append(varying[2]).append(arrays ? "[]" : "").append(";\n");
        }
        return text.toString();
    }

    /** What {@code build} fills: one {@code v_} value for each varying, and the vertex's place on the screen. */
    private static String built() {
        StringBuilder text = new StringBuilder("vec4 v_position;\n");
        for (String[] varying : VARYINGS) {
            text.append(varying[1]).append(" v_").append(varying[2]).append(";\n");
        }
        return text.toString();
    }

    /** Copies what {@code build} filled to the varyings, at an index of the mesh stage's arrays or none. */
    private static String handOn(String index) {
        StringBuilder text = new StringBuilder();
        for (String[] varying : VARYINGS) {
            text.append("    ").append(varying[2]).append(index).append(" = v_").append(varying[2]).append(";\n");
        }
        return text.toString();
    }

    /**
     * A face's vertex, as both techniques build it: {@code build(face, corner, tile)} reads the face's record at
     * that index of the page and the tile's record, and fills {@code v_position} and the {@code v_} values the
     * varyings take. With no version line: the vertex and the mesh stage each put theirs before it.
     */
    private static final String FACE = String.join("\n",
        "struct Tile { vec3 origin; float cell; uint tintWord; uint level; float shows; uint partners; };",
        "layout(std430, binding = 0) readonly buffer Tiles { Tile tiles[]; };",
        "layout(std430, binding = 1) readonly buffer Page { uint words[]; };",
        "layout(std430, binding = 2) readonly buffer Materials { uint materials[]; };",
        "layout(std430, binding = 3) readonly buffer Biomes { uint biomes[]; };",
        "uniform mat4 viewProjection;",
        "uniform mat4 modelView;",
        "uniform float daylight;",
        "uniform float topDrop;",
        "uniform int debugMode;",
        "uniform int overlay;",
        "uniform mat4 projection;",
        "uniform int imageLayers;",
        "uniform int imaged;",
        built(),
        "const vec3 LEVEL[8] = vec3[8](vec3(1.0, 0.2, 0.2), vec3(1.0, 0.6, 0.1), vec3(1.0, 1.0, 0.2),",
        "    vec3(0.2, 0.9, 0.2), vec3(0.2, 0.9, 0.9), vec3(0.3, 0.4, 1.0), vec3(0.8, 0.3, 1.0), vec3(1.0));",
        "const int CORNER[6] = int[6](0, 1, 2, 2, 1, 3);",
        "const float SHADE[6] = float[6](1.0, 0.5, 0.8, 0.8, 0.6, 0.6);",
        "vec3 rgb(uint value) {",
        "    return vec3(float((value >> 16) & 255u), float((value >> 8) & 255u), float(value & 255u)) / 255.0;",
        "}",
        "void build(int face, int corner, uint tileIndex) {",
        "    uint low = words[2 * face];",
        "    uint high = words[2 * face + 1];",
        "    uint x = low & 63u;",
        "    uint z = (low >> 6) & 63u;",
        "    uint y = (low >> 12) & 4095u;",
        "    uint extent = (low >> 24) | ((high & 15u) << 8);",
        "    uint direction = (high >> 4) & 7u;",
        "    uint material = (high >> 7) & 8191u;",
        "    uint light = (high >> 20) & 15u;",
        "    uint occlusion = high >> 24;",
        "    Tile tile = tiles[tileIndex];",
        "    float across = float(corner & 1);",
        "    float along = float(corner >> 1);",
        "    vec3 place;",
        "    if (direction < 2u) {",
        "        float width = float((extent & 63u) + 1u);",
        "        float depth = float((extent >> 6) + 1u);",
        "        place = vec3((float(x) + across * width) * tile.cell,",
        "            float(y) - (direction == 0u ? topDrop : 0.0),",
        "            (float(z) + along * depth) * tile.cell);",
        "        // A tile's corner is a block's corner, so a block's image repeats a block apart.",
        "        v_faceTexel = place.xz;",
        "        v_faceBelow = 0.0;",
        "        v_faceInto = vec2(0.0);",
        "    } else {",
        "        // A side face's corners run lower left, lower right, upper left, upper right as seen",
        "        // from outside it: north and east faces have their left at the higher coordinate.",
        "        float px = float(x);",
        "        float pz = float(z);",
        "        if (direction == 2u) { px += 1.0 - across; }",
        "        else if (direction == 3u) { px += across; pz += 1.0; }",
        "        else if (direction == 4u) { pz += across; }",
        "        else { px += 1.0; pz += 1.0 - across; }",
        "        place = vec3(px * tile.cell, float(y) + along * float(extent + 1u), pz * tile.cell);",
        "        // Along the face and down it; a mirrored image is not told from one that is not.",
        "        v_faceTexel = vec2(direction < 4u ? place.x : place.z, -place.y);",
        "        v_faceBelow = float(y) + float(extent + 1u) - place.y;",
        "        v_faceInto = direction == 2u ? vec2(0.0, 0.01) : direction == 3u ? vec2(0.0, -0.01)",
        "            : direction == 4u ? vec2(0.01, 0.0) : vec2(-0.01, 0.0);",
        "        // A water side's upper edge meets its lowered surface; topDrop is 0 for every other layer.",
        "        place.y -= along * topDrop;",
        "    }",
        "    v_faceLevel = int(tile.level);",
        "    v_faceShows = tile.shows;",
        "    v_facePartners = int(tile.partners);",
        "    v_fromOrigin = tile.origin + place;",
        "    v_fromEye = (modelView * vec4(v_fromOrigin, 1.0)).xyz;",
        "    v_position = viewProjection * vec4(v_fromOrigin, 1.0);",
        "    if (overlay == 1) {",
        "        // Straight away from the eye: the same place on the screen, a little deeper.",
        "        v_position = projection * vec4(v_fromEye * " + (1f + BOX_VIEW_PUSH) + ", 1.0);",
        "    }",
        "    // Three words a material: its top, its sides, and its state's number, which nothing reads",
        "    // yet. Its images are two layers a material.",
        "    uint side = direction < 2u ? 0u : 1u;",
        "    uint entry = materials[" + MaterialTable.ENTRY_WORDS + "u * material + side];",
        "    uint slot = 2u * material + side;",
        "    uint tint = (entry >> 24) & 3u;",
        "    v_faceCover = float(entry >> 26) / 63.0;",
        "    v_faceTint = vec3(1.0);",
        "    if (tint != 0u) {",
        "        uint column = z * 64u + x;",
        "        uint biome = (words[tile.tintWord + (column >> 2)] >> (8u * (column & 3u))) & 255u;",
        "        v_faceTint = rgb(biomes[3u * biome + tint - 1u]);",
        "    }",
        "    v_faceAlbedo = rgb(entry) * v_faceTint;",
        "    // Images are for level 0, whose cells are blocks, and not for water; -1 is none.",
        "    v_faceLayer = imaged == 1 && tile.level == 0u && int(slot) < imageLayers ? float(slot) : -1.0;",
        "    float closed = float((occlusion >> (2 * corner)) & 3u);",
        "    float lit = 0.2 + 0.8 * (float(light) / 15.0) * daylight;",
        "    v_faceLight = lit * (1.0 - " + OCCLUSION_STEP + " * closed) * SHADE[direction];",
        "    v_faceDirection = int(direction);",
        "    v_faceState = materials[" + MaterialTable.ENTRY_WORDS + "u * material + " + MaterialTable.STATE_WORD + "u];",
        "    v_faceSky = float(light) / 15.0;",
        "    // For the targets, occlusion on the game's scale, which near terrain writes: 1 open, 0.2",
        "    // less for each closed neighbor of the corner, 0.4 where both edge neighbors are closed.",
        "    // A coarse cell stands for many blocks of which only those along the edge are closed in:",
        "    // its value is the mean over the cell, the fine value's darkening over the cell's size.",
        "    float game = closed >= 3.0 ? 0.4 : 1.0 - 0.2 * closed;",
        "    v_faceOcclusion = 1.0 - (1.0 - game) / tile.cell;",
        "    if (debugMode == 2 || debugMode == 4) {",
        "        v_faceAlbedo = LEVEL[min(tile.level, 7u)];",
        "        v_faceLight = (0.55 + 0.45 * SHADE[direction]) * (1.0 - 0.1 * closed);",
        "        v_faceLayer = -1.0;",
        "        // The edges view: a face on the tile's outer side, a skirt or a side face over one, in magenta.",
        "        bool outer = direction == 2u && z == 0u || direction == 3u && z == 63u || direction == 4u && x == 0u",
        "            || direction == 5u && x == 63u;",
        "        if (debugMode == 4 && outer) {",
        "            v_faceAlbedo = vec3(1.0, 0.0, 1.0);",
        "            v_faceLight = 1.0;",
        "        }",
        "    }",
        "}");

    private static final String VERTEX = String.join("\n",
        "#version 460 compatibility",
        FACE,
        varyings("out", false),
        "void main() {",
        "    int face = gl_VertexID / 6;",
        "    build(face, CORNER[gl_VertexID - face * 6], uint(gl_BaseInstance));",
        "    gl_Position = v_position;",
        handOn(""),
        "}");

    /** The mesh technique's storage buffer of task entries ({@code TileDraws.tasks}). */
    private static final int TASKS_BINDING = 5;

    /** The words of the task stage's output that hold the pieces it sends on, a byte each. */
    private static int pieceWords(int faces) {
        return TileDraws.TASK_CLUSTERS * (ClusterBounds.FACES / faces) / 4;
    }

    /** The block the task stage hands each mesh work group: its entry, and the pieces of it to expand. */
    private static String taskBlock(String direction, int faces) {
        return "taskNV " + direction + " Task { uint entry; uint pieces[" + pieceWords(faces) + "]; } "
            + (direction.equals("out") ? "OUT" : "IN") + ";";
    }

    /**
     * How far the eye may be behind a face's plane, in blocks, and the face still be counted as turned away: none.
     * A cluster is skipped only when the eye is at least this far on the back of every face's plane.
     */
    static final float FACING_MARGIN = 1f / 256;

    /**
     * The task stage, a work group an entry of up to 32 clusters, an invocation a cluster: it tests the
     * cluster's box against the view's four side planes, by its eight corners in clip space, and, where asked,
     * against the eye for the direction its faces look; it then sends on, in their order, the pieces of
     * {@code faces} faces of the clusters left, one mesh work group each.
     */
    static String task(int faces) {
        int pieces = ClusterBounds.FACES / faces;
        return String.join("\n",
            "#version 460 compatibility",
            "#extension GL_NV_mesh_shader : require",
            "layout(local_size_x = " + TileDraws.TASK_CLUSTERS + ") in;",
            "struct Tile { vec3 origin; float cell; uint tintWord; uint level; float shows; uint partners; };",
            "layout(std430, binding = " + TILES_BINDING + ") readonly buffer Tiles { Tile tiles[]; };",
            "layout(std430, binding = " + PAGE_BINDING + ") readonly buffer Page { uint words[]; };",
            "layout(std430, binding = " + TASKS_BINDING + ") readonly buffer Tasks { uvec4 tasks[]; };",
            "uniform mat4 viewProjection;",
            "// The eye from the view's origin, and whether clusters that face away are skipped.",
            "uniform vec3 eye;",
            "uniform int facing;",
            taskBlock("out", faces),
            "shared uint shownPieces[" + TileDraws.TASK_CLUSTERS + "];",
            "shared uint slots[" + TileDraws.TASK_CLUSTERS * pieces + "];",
            "// Whether every corner of a box lies beyond one of the view's side planes. Those four hold for any depth,",
            "// reversed or not; the box is kept by a margin of float error.",
            "bool outside(vec3 low, vec3 high) {",
            "    vec4 most = vec4(-3.0e38);",
            "    float far = 0.0;",
            "    for (int i = 0; i < 8; i++) {",
            "        vec3 corner = vec3((i & 1) != 0 ? high.x : low.x, (i & 2) != 0 ? high.y : low.y,",
            "            (i & 4) != 0 ? high.z : low.z);",
            "        vec4 clip = viewProjection * vec4(corner, 1.0);",
            "        most = max(most, vec4(clip.w + clip.x, clip.w - clip.x, clip.w + clip.y, clip.w - clip.y));",
            "        far = max(far, abs(clip.w));",
            "    }",
            "    return any(lessThan(most, vec4(-1.0e-4 * (far + 1.0))));",
            "}",
            "// Whether every face of a cluster looking one way turns its back on the eye: the eye on the back of the",
            "// plane of the face nearest it. Direction 7 is a group drawn whatever way it looks.",
            "bool away(uint direction, vec3 low, vec3 high) {",
            "    float margin = " + FACING_MARGIN + ";",
            "    if (direction == 0u) { return eye.y < low.y - margin; }",
            "    if (direction == 1u) { return eye.y > high.y + margin; }",
            "    if (direction == 2u) { return eye.z > high.z + margin; }",
            "    if (direction == 3u) { return eye.z < low.z - margin; }",
            "    if (direction == 4u) { return eye.x > high.x + margin; }",
            "    if (direction == 5u) { return eye.x < low.x - margin; }",
            "    return false;",
            "}",
            "void main() {",
            "    uint t = gl_LocalInvocationID.x;",
            "    uvec4 task = tasks[gl_WorkGroupID.x];",
            "    uint first = t * " + ClusterBounds.FACES + "u;",
            "    uint mine = 0u;",
            "    if (first < task.z) {",
            "        uint lowWord = words[task.w + 2u * t];",
            "        uint highWord = words[task.w + 2u * t + 1u];",
            "        Tile tile = tiles[task.x & 16777215u];",
            "        vec3 low = tile.origin + vec3(float(lowWord & 127u) * tile.cell, float(highWord & 65535u),",
            "            float((lowWord >> 7) & 127u) * tile.cell);",
            "        vec3 high = tile.origin + vec3(float((lowWord >> 14) & 127u) * tile.cell, float(highWord >> 16),",
            "            float((lowWord >> 21) & 127u) * tile.cell);",
            "        if (!outside(low, high) && (facing == 0 || !away(task.x >> 24, low, high))) {",
            "            mine = (min(" + ClusterBounds.FACES + "u, task.z - first) + " + (faces - 1) + "u) / " + faces + "u;",
            "        }",
            "    }",
            "    shownPieces[t] = mine;",
            "    memoryBarrierShared();",
            "    barrier();",
            "    uint before = 0u;",
            "    for (uint i = 0u; i < t; i++) {",
            "        before += shownPieces[i];",
            "    }",
            "    for (uint p = 0u; p < mine; p++) {",
            "        slots[before + p] = t * " + pieces + "u + p;",
            "    }",
            "    memoryBarrierShared();",
            "    barrier();",
            "    if (t == " + (TileDraws.TASK_CLUSTERS - 1) + "u) {",
            "        gl_TaskCountNV = before + mine;",
            "        OUT.entry = gl_WorkGroupID.x;",
            "    }",
            "    for (uint w = t; w < " + pieceWords(faces) + "u; w += " + TileDraws.TASK_CLUSTERS + "u) {",
            "        OUT.pieces[w] = (slots[4u * w] & 255u) | (slots[4u * w + 1u] & 255u) << 8",
            "            | (slots[4u * w + 2u] & 255u) << 16 | (slots[4u * w + 3u] & 255u) << 24;",
            "    }",
            "}");
    }

    /**
     * The mesh stage, a work group a piece of {@code faces} faces: each face's four corners are built as the vertex
     * stage builds them, from the same text, and joined into the same two triangles, corners 0 1 2 and 2 1 3.
     */
    static String mesh(int faces) {
        return String.join("\n",
            "#version 460 compatibility",
            "#extension GL_NV_mesh_shader : require",
            "layout(local_size_x = " + TileDraws.TASK_CLUSTERS + ") in;",
            "layout(max_vertices = " + 4 * faces + ", max_primitives = " + 2 * faces + ") out;",
            "layout(triangles) out;",
            taskBlock("in", faces),
            "layout(std430, binding = " + TASKS_BINDING + ") readonly buffer Tasks { uvec4 tasks[]; };",
            FACE,
            varyings("out", true),
            "void main() {",
            "    uvec4 task = tasks[IN.entry];",
            "    uint piece = (IN.pieces[gl_WorkGroupID.x >> 2] >> (8u * (gl_WorkGroupID.x & 3u))) & 255u;",
            "    uint from = piece * " + faces + "u;",
            "    uint count = min(" + faces + "u, task.z - from);",
            "    uint t = gl_LocalInvocationID.x;",
            "    for (uint v = t; v < 4u * count; v += " + TileDraws.TASK_CLUSTERS + "u) {",
            "        build(int(task.y + from + (v >> 2)), int(v & 3u), task.x & 16777215u);",
            "        gl_MeshVerticesNV[v].gl_Position = v_position;",
            handOn("[v]"),
            "    }",
            "    for (uint f = t; f < count; f += " + TileDraws.TASK_CLUSTERS + "u) {",
            "        uint at = 6u * f;",
            "        uint corner = 4u * f;",
            "        gl_PrimitiveIndicesNV[at] = corner;",
            "        gl_PrimitiveIndicesNV[at + 1u] = corner + 1u;",
            "        gl_PrimitiveIndicesNV[at + 2u] = corner + 2u;",
            "        gl_PrimitiveIndicesNV[at + 3u] = corner + 2u;",
            "        gl_PrimitiveIndicesNV[at + 4u] = corner + 1u;",
            "        gl_PrimitiveIndicesNV[at + 5u] = corner + 3u;",
            "    }",
            "    if (t == 0u) {",
            "        gl_PrimitiveCountNV = 2u * count;",
            "    }",
            "}");
    }

    /** The task and mesh stages for the setting's piece size, for the shader check to compile. */
    static final String TASK = task(DistantSettings.MESH_FACES);
    static final String MESH = mesh(DistantSettings.MESH_FACES);
    /** The other piece size's, so the check compiles both. */
    static final String TASK_OTHER = task(DistantSettings.MESH_FACES == 16 ? 8 : 16);
    static final String MESH_OTHER = mesh(DistantSettings.MESH_FACES == 16 ? 8 : 16);
    /**
     * The fragment stage's last step on the forward path, and its output: the surface times the
     * face's own light, then the world's fog. Everything before it (what near terrain covers, the
     * fades, the surface) is the same whatever comes last, so a path that hands the surface to a
     * later stage instead of lighting it replaces this text and nothing else: two functions,
     * {@code finish} for a surface and {@code finishFlat} for a debug color.
     */
    private static final String FORWARD_OUTPUT = String.join("\n",
        "layout(location = 0) out vec4 result;",
        "void finish(vec3 albedo, float fogDistance) {",
        "    // Its light, kept apart from the surface so that a later stage can light it instead.",
        "    vec3 lit = albedo * faceLight;",
        "    // The world's fog, as near terrain's program applies it.",
        "    float clear = 1.0;",
        "    if (fogMode == 1) {",
        "        clear = (gl_Fog.end - fogDistance) * gl_Fog.scale;",
        "    } else if (fogMode == 2) {",
        "        clear = exp(-gl_Fog.density * fogDistance);",
        "    } else if (fogMode == 3) {",
        "        float d = gl_Fog.density * fogDistance;",
        "        clear = exp(-d * d);",
        "    }",
        "    // Cover matters only to the water layer, which is blended over what was drawn before it.",
        "    // Leaves carry theirs too and are drawn solid: see the class comment.",
        "    result = vec4(mix(gl_Fog.color.rgb, lit, clamp(clear, 0.0, 1.0)), faceCover);",
        "}",
        "void finishFlat(vec3 color) {",
        "    result = vec4(color, 1.0);",
        "}");

    /**
     * The fragment stage's last step on the shaded path: the surface is not lit and not fogged but
     * written to near terrain's four targets, by its contract (docs/ARCHITECTURE.md, 6.6): A the
     * world normal and roughness; B sky light, emission, no block light, and the class of terrain;
     * C the square root of linear albedo and whether it is a conductor; D reflectance and subsurface,
     * or a metal's colored reflectance, and occlusion. Roughness and the rest come from near
     * terrain's material table by the state's number.
     */
    private static final String TARGETS_OUTPUT = String.join("\n",
        "layout(std430, binding = " + SHADED_BINDING + ") readonly buffer Shaded { uvec2 shaded[]; };",
        "layout(location = 0) out vec4 targetA;",
        "layout(location = 1) out vec4 targetB;",
        "layout(location = 2) out vec4 targetC;",
        "layout(location = 3) out vec4 targetD;",
        "const vec3 NORMAL[6] = vec3[6](vec3(0.0, 1.0, 0.0), vec3(0.0, -1.0, 0.0), vec3(0.0, 0.0, -1.0),",
        "    vec3(0.0, 0.0, 1.0), vec3(-1.0, 0.0, 0.0), vec3(1.0, 0.0, 0.0));",
        "vec3 linear(vec3 stored) {",
        "    return mix(stored / 12.92, pow((stored + 0.055) / 1.055, vec3(2.4)), step(vec3(0.04045), stored));",
        "}",
        KindEmission.GLSL,
        "void finish(vec3 albedo, float fogDistance) {",
        "    uvec2 material = shaded[faceState];",
        "    float roughness = float(material.x & 255u) / 255.0;",
        "    float reflectance = float((material.x >> 8) & 255u) / 255.0;",
        "    float subsurface = float((material.x >> 16) & 255u) / 255.0;",
        "    bool conductor = (material.y & 1u) != 0u;",
        "    vec3 light = linear(albedo);",
        "    float occlusion = faceOcclusion;",
        "    // A crown is drawn solid in the far color, which is its leaves' color darkened by their",
        "    // gaps. For shading the leaves' own color is wanted and the gaps as occlusion: the far",
        "    // color in light over the share of the image that is leaf, and occlusion from 0.8.",
        "    if (" + (DistantSettings.SHADED_LEAVES_PLAIN ? "true" : "false") + " && (material.y & 2u) != 0u && imaged == 1) {",
        "        light = min(light / max(faceCover, 0.25), vec3(1.0));",
        "        occlusion *= 0.8;",
        "    } else if ((material.y & 2u) != 0u && imaged == 1) {",
        "        // In the far color: leaves close each other in, which the game's occlusion shows on",
        "        // near crowns and this mesher's does not, since it counts opaque cells only. Their",
        "        // mean over near crowns' tops is written, so a crown is as bright inside the join as",
        "        // outside it.",
        "        occlusion *= " + LEAF_OCCLUSION + ";",
        "    }",
        "    targetA = vec4(NORMAL[faceDirection] * 0.5 + 0.5, roughness);",
        "    // Emission by near terrain's rule, in its own text: from the surface's kind, byte 5 of its",
        "    // row, and the linear albedo written to C. The row's byte 3 is not read.",
        "    float emission = rivenKindEmission((material.y >> 8) & 255u, light);",
        "    targetB = vec4(faceSky, emission, 0.0, 0.375);",
        "    targetC = vec4(sqrt(light), conductor ? 1.0 : 0.0);",
        "    targetD = conductor ? vec4(light, occlusion) : vec4(reflectance, subsurface, 0.0, occlusion);",
        "}",
        "void finishFlat(vec3 color) {",
        "    // The box view's second draw has no place in the targets.",
        "    discard;",
        "}");

    private static final String FRAGMENT = String.join("\n",
        "#version 460 compatibility",
        "uniform vec3 nearMinimum;",
        "uniform vec3 nearMaximum;",
        "uniform int fogMode;",
        "uniform int overlay;",
        "uniform sampler2DArray images;",
        "uniform isampler2D cover;",
        "// Level k's hole, from the view's origin: its lowest x and z, its highest x and z.",
        "uniform vec4 holes[8];",
        "// The band inside level k's hole over which it fades into the level below: one of its tiles.",
        "uniform float bandWidth[8];",
        "uniform int levelCount;",
        "uniform int crossfade;",
        "uniform int coverSide;",
        "uniform vec2 coverMinimum;",
        "// The view's origin, in blocks of height: the draw's heights are from it; the height a surface",
        "// band has to lie above for what is under it to be held (CoverageMap.eyeLimit); and the coverage",
        "// map's lowest block and the first over its box, from the view's origin.",
        "uniform vec4 coverHeights;",
        "uniform float detailStart;",
        "uniform float detailEnd;",
        "in vec3 fromOrigin;",
        "in vec3 fromEye;",
        "in vec3 faceAlbedo;",
        "in vec3 faceTint;",
        "in vec2 faceTexel;",
        "flat in float faceLayer;",
        "in float faceBelow;",
        "in float faceLight;",
        "in float faceCover;",
        "flat in vec2 faceInto;",
        "flat in int faceLevel;",
        "flat in float faceShows;",
        "flat in int facePartners;",
        "flat in int faceDirection;",
        "flat in uint faceState;",
        "flat in float faceSky;",
        "in float faceOcclusion;",
        "// One bit for each tile of each level's square: whether it is shown. A level's bits start at",
        "// level * maskWords; a tile's bit is its place in the square, x fastest.",
        "uniform uint shownMask[" + MASK_UINTS + "];",
        "uniform int maskWords;",
        "uniform int acrossTiles;",
        "// Where each level's square begins, from the view's origin.",
        "uniform vec2 squareOrigin[8];",
        "// The join's fade: where it starts and ends, in blocks from the view along the farther of x",
        "// and z. End not past start: none.",
        "uniform vec2 joinBand;",
        "// Where that distance is measured from, x and z from the view's origin: near terrain's camera.",
        "uniform vec2 joinOrigin;",
        "// The frame the fades between levels and of arriving tiles take their pattern from.",
        "uniform int fadeFrame;",
        "// 0 while the water layer is drawn.",
        "uniform int imaged;",
        "// 1 while the leaf layer is drawn with its leaves cut out against their images.",
        "uniform int cutout;",
        "// The debug view, as the vertex stage's: 3 shows the pixels distant terrain keeps in the join.",
        "uniform int debugMode;",
        FadePattern.glsl(),
        "// How far inside a hole a place is, in blocks: 0 on its edge, below 0 outside it.",
        "float within(vec4 hole, vec2 place) {",
        "    return min(min(place.x - hole.x, hole.z - place.x), min(place.y - hole.y, hole.w - place.y));",
        "}",
        FORWARD_OUTPUT,
        "// Whether a level has a shown tile over a place.",
        "bool shownAt(int level, vec2 place) {",
        "    ivec2 tile = ivec2(floor((place - squareOrigin[level]) / float(64 << level)));",
        "    if (any(lessThan(tile, ivec2(0))) || any(greaterThanEqual(tile, ivec2(acrossTiles)))) {",
        "        return false;",
        "    }",
        "    int bit = tile.y * acrossTiles + tile.x;",
        "    return ((shownMask[level * maskWords + (bit >> 5)] >> uint(bit & 31)) & 1u) != 0u;",
        "}",
        "// Whether near terrain draws a place, and why: 0 not, 1 a column whose surface it has meshed or",
        "// the box, 2 under a known surface band from an eye under the ground (CoverageMap.held), 3 a settled",
        "// cube (CoverageMap.settled): meshed or known empty where the column's ground reaches over the box,",
        "// meshed only where it lies in or under the lowest row. With its coverage map, over the heights its",
        "// cubes span; without it, the box of cubes it meshes.",
        "int nearHeld(vec3 place) {",
        "    if (coverSide > 0) {",
        "        if (place.y < nearMinimum.y || place.y >= nearMaximum.y) {",
        "            return 0;",
        "        }",
        "        ivec2 column = ivec2(floor((place.xz + faceInto - coverMinimum) / 16.0));",
        "        if (any(lessThan(column, ivec2(0))) || any(greaterThanEqual(column, ivec2(coverSide)))) {",
        "            return 0;",
        "        }",
        "        ivec2 known = texelFetch(cover, column, 0).rg;",
        "        if (known.x == 3) {",
        "            return 1;",
        "        }",
        "        // The cube the face belongs to: the one under a face that looks up, over one that looks down.",
        "        float into = faceDirection == 0 ? -0.01 : faceDirection == 1 ? 0.01 : 0.0;",
        "        int cube = int(floor((place.y + into - coverHeights.z) / 16.0));",
        "        float floorAt = float(known.y) * 16.0;",
        "        if ((known.x == 2 || known.x == 1) && known.y != -32768",
        "            && place.y + coverHeights.x < floorAt && coverHeights.y < floorAt) {",
        "            // Under a band over the box, not the box's outermost cubes, none of which is built first where",
        "            // they lie: those only where they are settled (one already drawn is kept), below.",
        "            int top = int(round((coverHeights.w - coverHeights.z) / 16.0)) - 1;",
        "            if (floorAt < coverHeights.w + coverHeights.x - 0.5 || cube > 0 && cube < top",
        "                && all(greaterThan(column, ivec2(0))) && all(lessThan(column, ivec2(coverSide - 1)))) {",
        "                return 2;",
        "            }",
        "        }",
        "        ivec2 at = ivec2(column.x, column.y + coverSide * (1 + (cube >> 5)));",
        "        if (cube < 0 || at.y >= textureSize(cover, 0).y) {",
        "            return 0;",
        "        }",
        "        ivec2 halves = texelFetch(cover, at, 0).rg;",
        "        return ((((cube & 16) == 0 ? halves.x : halves.y) >> (cube & 15)) & 1) != 0 ? 3 : 0;",
        "    }",
        "    return all(greaterThanEqual(place, nearMinimum)) && all(lessThan(place, nearMaximum)) ? 1 : 0;",
        "}",
        "bool nearHolds(vec3 place) {",
        "    return nearHeld(place) != 0;",
        "}",
        "void main() {",
        "    // A pixel's step across the ground, taken before any fragment is discarded, and the image's",
        "    // too, which picks its smaller copy, so that a discard cannot leave the look-up without them.",
        "    vec2 footprint = fwidth(fromOrigin.xz);",
        "    vec2 texelX = dFdx(faceTexel);",
        "    vec2 texelY = dFdy(faceTexel);",
        "    // What near terrain draws is left to it.",
        "    bool inside = nearHolds(fromOrigin);",
        "    if (inside && imaged == 0) {",
        "        // Water gives a place up only inside near terrain's columns by more than a fraction of",
        "        // a pixel. Near water's edge is where the rasterizer puts it, from corners snapped to its",
        "        // grid; this test is exact at the pixel's center. A center on the edge between the two",
        "        // would otherwise go to neither, and show the sea bed through the surface. In the strip",
        "        // left both draw water.",
        "        vec2 margin = footprint * " + JOIN_WATER_MARGIN + ";",
        "        inside = nearHolds(fromOrigin + vec3(margin.x, 0.0, 0.0))",
        "            && nearHolds(fromOrigin - vec3(margin.x, 0.0, 0.0))",
        "            && nearHolds(fromOrigin + vec3(0.0, 0.0, margin.y))",
        "            && nearHolds(fromOrigin - vec3(0.0, 0.0, margin.y))",
        "            && nearHolds(fromOrigin + vec3(margin.x, 0.0, margin.y))",
        "            && nearHolds(fromOrigin + vec3(margin.x, 0.0, -margin.y))",
        "            && nearHolds(fromOrigin + vec3(-margin.x, 0.0, margin.y))",
        "            && nearHolds(fromOrigin - vec3(margin.x, 0.0, margin.y));",
        "    }",
        "    if (overlay == 1) {",
        "        // The box view's second draw: only what near terrain holds; near terrain hides it by depth.",
        "        // Magenta where its column is meshed or the box holds it, cyan under a surface band, yellow",
        "        // in a settled cube.",
        "        if (!inside) {",
        "            discard;",
        "        }",
        "        int why = nearHeld(fromOrigin);",
        "        finishFlat(why == 3 ? vec3(1.0, 1.0, 0.0) : why == 2 ? vec3(0.0, 1.0, 1.0) : vec3(1.0, 0.0, 1.0));",
        "        return;",
        "    }",
        "    if (inside) {",
        "        // With the join's fade, near terrain gives pixels up across its last blocks and distant",
        "        // terrain takes exactly those: the same distance, the same band, the pattern where",
        "        // near terrain keeps its complement.",
        "        // Not water: near water does not fade, so distant water ends where near terrain's",
        "        // columns begin, and the water set keeps one water surface a pixel.",
        "        float square = max(abs(fromOrigin.x - joinOrigin.x), abs(fromOrigin.z - joinOrigin.y));",
        "        if (imaged == 0 || joinBand.y <= joinBand.x || square <= joinBand.x || !" + FadePattern.GLSL_FUNCTION
            + "(gl_FragCoord.xy, clamp((square - joinBand.x) / (joinBand.y - joinBand.x), 0.0, 1.0), false, 0)) {",
        "            discard;",
        "        }",
        "        if (debugMode == 3) {",
        "            // The join view: a pixel distant terrain keeps over near terrain's columns, in orange.",
        "            finishFlat(vec3(1.0, 0.45, 0.0));",
        "            return;",
        "        }",
        "    }",
        "    if (faceShows >= 0.0) {",
        "        // A tile that has just arrived comes in over a few frames.",
        "        if (faceShows < 1.0 && !" + FadePattern.GLSL_FUNCTION + "(gl_FragCoord.xy, faceShows, false, fadeFrame)) {",
        "            discard;",
        "        }",
        "        // The finest shown tile over a place draws it. So a coarser tile, which may be a fill",
        "        // tile standing in for levels that have not arrived, gives a place up as soon as any",
        "        // finer level shows a tile there, and only there.",
        "        vec2 here = fromOrigin.xz + faceInto;",
        "        for (int finer = faceLevel - 1; finer >= 0; finer--) {",
        "            if (shownAt(finer, here)) {",
        "                // But for a band: just inside its own hole a level fades into the next finer",
        "                // one, showing more toward the hole's edge.",
        "                if (crossfade == 1 && finer == faceLevel - 1) {",
        "                    float depth = within(holes[faceLevel], here);",
        "                    if (depth > 0.0 && " + FadePattern.GLSL_FUNCTION
            + "(gl_FragCoord.xy, 1.0 - depth / bandWidth[faceLevel], false, fadeFrame)) {",
        "                        break;",
        "                    }",
        "                }",
        "                discard;",
        "            }",
        "        }",
        "        // As the finer of a band: within the band inside the next level's hole, which is its own",
        "        // ring's edge, and only where the coarser level shows a tile to take the pixels.",
        "        if (crossfade == 1 && faceLevel + 1 < levelCount && shownAt(faceLevel + 1, here)) {",
        "            float depth = within(holes[faceLevel + 1], here);",
        "            if (depth < bandWidth[faceLevel + 1] && !" + FadePattern.GLSL_FUNCTION
            + "(gl_FragCoord.xy, 1.0 - depth / bandWidth[faceLevel + 1], true, fadeFrame)) {",
        "                discard;",
        "            }",
        "        }",
        "    } else {",
        "        // A tile kept past its ring, after the camera has moved: it draws a place only where no",
        "        // wanted tile of any level is shown, and so gives way as what replaces it is stored.",
        "        vec2 here = fromOrigin.xz + faceInto;",
        "        for (int level = 0; level < levelCount; level++) {",
        "            if (shownAt(level, here)) {",
        "                discard;",
        "            }",
        "        }",
        "    }",
        "    float fogDistance = length(fromEye);",
        "    // The surface: its image near the join, fading to its flat color, which is the image's mean.",
        "    vec3 albedo = faceAlbedo;",
        "    // A side face carries the material at its top, whatever it crosses below: only its top",
        "    // block shows that image, or a cliff would repeat its turf all the way down. A leaf run is one",
        "    // material, so a cut-out leaf face shows its image down its whole height.",
        "    if (faceLayer >= 0.0 && fogDistance < detailEnd && (faceBelow <= 1.0 || cutout == 1)) {",
        "        float shown = 1.0 - smoothstep(detailStart, detailEnd, fogDistance);",
        "        vec4 sampled = textureGrad(images, vec3(faceTexel, faceLayer), texelX, texelY);",
        "        // The cut-out: a leaf's clear texels dropped as near terrain's alpha test drops them,",
        "        // easing off with the image toward the flat color. A dropped texel writes nothing, on",
        "        // either path.",
        "        if (cutout == 1 && mix(1.0, sampled.a, shown) <= " + CUTOUT_REFERENCE + ") {",
        "            discard;",
        "        }",
        "        albedo = mix(faceAlbedo, sampled.rgb * faceTint, shown);",
        "    }",
        "    // The last step, which is the forward path's or another's: see FORWARD_OUTPUT.",
        "    finish(albedo, fogDistance);",
        "}");

    /** The fragment stage that writes the targets: the forward one with its last step exchanged. */
    private static final String FRAGMENT_TARGETS = FRAGMENT.replace(FORWARD_OUTPUT, TARGETS_OUTPUT);

    /** The texture unit the materials' images are bound to: above any the game or near terrain uses. */
    static final int IMAGES_UNIT = 7;
    /** The unit for near terrain's coverage map. */
    static final int COVER_UNIT = 6;

    private int program;
    private int viewProjectionLocation;
    private int daylightLocation;
    private int nearMinimumLocation;
    private int nearMaximumLocation;
    private int modelViewLocation;
    private int topDropLocation;
    private int fogModeLocation;
    private int debugModeLocation;
    private int overlayLocation;
    private int projectionLocation;
    private int imageLayersLocation;
    private int imagedLocation;
    private int imagesLocation;
    private int detailStartLocation;
    private int detailEndLocation;
    private int coverLocation;
    private int coverSideLocation;
    private int coverMinimumLocation;
    private int coverHeightsLocation;
    private int holesLocation;
    private int bandWidthLocation;
    private int levelCountLocation;
    private int crossfadeLocation;
    private int shownMaskLocation;
    private int maskWordsLocation;
    private int acrossTilesLocation;
    private int squareOriginLocation;
    private int joinBandLocation;
    private int joinOriginLocation;
    private int targetsProgram;
    /**
     * The frame the fades between levels and of arriving tiles take their pattern from: 0 on the
     * forward path, near terrain's count of world passes on the shaded path, where a later stage
     * accumulates over frames. The near join's band takes 0 on both, as near terrain's half does.
     */
    private int fadeFrame;
    private int fadeFrameLocation;
    private int cutoutLocation;
    /** Whether the draw under way writes the targets for shading and not the frame. */
    private boolean targets;
    /**
     * The mesh technique's programs, forward and into the targets, and their uniforms' places; 0 where the
     * technique is not asked for, mesh shaders are not present, or its stages did not build.
     */
    private int meshProgram;
    private int meshTargetsProgram;
    private int[] meshLocations;
    private int[] meshTargetsLocations;
    private final int[] eyeLocations = new int[2];
    private final int[] facingLocations = new int[2];
    private int taskBuffer;
    /** Whether the next draws of the opaque layers are to be the mesh technique's, and whether the last forward one was. */
    private boolean meshNext;
    private boolean meshDrawn;
    private final float[] eye = new float[3];
    private int vertexArray;
    private int commandBuffer;
    private int recordBuffer;
    private final float[] viewProjection = new float[16];

    /** What a forward draw holds: the opaque and leaf layers. */
    static final int OPAQUE = 0;
    /**
     * The water layer alone, into the water set bound: unblended, with depth tested and written as
     * found, so that the nearest water fragment of a pixel is kept, near terrain's or this one's.
     */
    static final int WATER_INTO_SET = 1;
    /**
     * The water layer alone, blended over what is drawn and out of the depth: only where near
     * terrain writes no water set ({@code -Dquadrature.terrain.water=sorted},
     * {@code -Dquadrature.terrain.translucent=game}, or a set that could not be made).
     */
    static final int WATER_FORWARD = 2;

    private int layers = OPAQUE;

    /** Which layers the next forward draws hold: {@link #OPAQUE}, {@link #WATER_INTO_SET} or {@link #WATER_FORWARD}. */
    void layers(int which) {
        layers = which;
    }

    private boolean leavesCut;

    /** Whether the next draws cut level 0's leaves out against their images near the join. */
    void leaves(boolean cut) {
        leavesCut = cut;
    }

    /**
     * Nearest texel within a level and linear between levels, as the game samples its block
     * texture: the leaf layer reads the images through it while its leaves are cut out.
     */
    private int leafSampler;

    private boolean imaged = DistantSettings.DETAIL;

    /** Whether the next draws give level 0's faces their images near the join, or flat colors. */
    void images(boolean on) {
        imaged = on;
    }

    /**
     * Draws the opaque layers again into near terrain's targets for shading, which must be bound
     * with their viewport: the same faces by the same rules, with the last step writing the targets.
     * Not the water, and not a debug view's second draw.
     *
     * @param table near terrain's material table: the name of its storage buffer, eight bytes a state
     * @param pass  near terrain's count of world passes, which moves the fades' pattern from frame to frame
     */
    int drawTargets(TileDraws list, DistantArena arena, DistantMaterials materials, float[] modelView,
        float[] projection, float[] nearBox, float daylight, DistantCover cover, float coverX, float coverZ,
        float[] fade, float[] holes, float[] bandWidths, int levels, int[] shownMasks, float[] squareOrigins,
        int across, float[] joinBand, int table, int pass) {
        if (program == 0) {
            create();
        }
        int[] forward = locations();
        int forwardProgram = program;
        locate(targetsProgram);
        program = targetsProgram;
        targets = true;
        fadeFrame = pass;
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, SHADED_BINDING, table);
        try {
            return draw(list, arena, materials, modelView, projection, nearBox, daylight, cover, coverX, coverZ, fade,
                holes, bandWidths, levels, shownMasks, squareOrigins, across, joinBand);
        } finally {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, SHADED_BINDING, 0);
            targets = false;
            fadeFrame = 0;
            program = forwardProgram;
            locations(forward);
        }
    }

    /** Whether the next draws of the opaque and leaf layers are to be drawn by the mesh technique, where it is built. */
    void technique(boolean mesh) {
        meshNext = mesh;
    }

    /** Whether the last forward draw of the opaque and leaf layers was the mesh technique's. */
    boolean drewMesh() {
        return meshDrawn;
    }

    /** Whether the mesh technique's programs were built: false before the first draw too. */
    boolean meshBuilt() {
        return meshProgram != 0;
    }

    /**
     * Draws a frame's list: the layers asked for, each with one indirect draw for each page that has
     * commands in it, or, for the opaque and leaf layers by the mesh technique, one launch of task work
     * groups for each page that has task entries in it.
     *
     * @param modelView  the view's matrices, column-major, as the driver holds them
     * @param nearBox    the box of loaded cubes, less the view's origin: minimum then maximum
     * @param daylight   how bright the sky is, 0 to 1
     * @param cover      near terrain's coverage map, whose side is 0 when the box is to be used
     * @param coverX     the map's lowest x and z, less the view's origin
     * @param fade       where level 0's images begin to fade and where they are gone, from the eye
     * @param holes      for each level, its hole from the view's origin, four floats; null for no crossfade
     * @param bandWidths for each level, the width of the band inside its hole
     * @return how many draws were issued
     */
    int draw(TileDraws list, DistantArena arena, DistantMaterials materials, float[] modelView, float[] projection,
        float[] nearBox, float daylight, DistantCover cover, float coverX, float coverZ, float[] fade,
        float[] holes, float[] bandWidths, int levels, int[] shownMasks, float[] squareOrigins, int across, float[] joinBand) {
        if (program == 0) {
            create();
        }
        // The mesh technique draws the opaque and leaf layers, forward and into the targets; water, the debug views
        // and the box view's second draw stay the vertex technique's.
        boolean mesh = meshNext && meshProgram != 0 && (targets || layers == OPAQUE)
            && DistantSettings.DEBUG == DistantSettings.DEBUG_NONE;
        if (!targets && layers == OPAQUE) {
            meshDrawn = mesh;
        }
        if (!mesh) {
            return drawWith(list, arena, materials, modelView, projection, nearBox, daylight, cover, coverX, coverZ,
                fade, holes, bandWidths, levels, shownMasks, squareOrigins, across, joinBand, false);
        }
        int kept = program;
        int[] keptLocations = locations();
        program = targets ? meshTargetsProgram : meshProgram;
        locations(targets ? meshTargetsLocations : meshLocations);
        try {
            return drawWith(list, arena, materials, modelView, projection, nearBox, daylight, cover, coverX, coverZ,
                fade, holes, bandWidths, levels, shownMasks, squareOrigins, across, joinBand, true);
        } finally {
            program = kept;
            locations(keptLocations);
        }
    }

    private int drawWith(TileDraws list, DistantArena arena, DistantMaterials materials, float[] modelView,
        float[] projection, float[] nearBox, float daylight, DistantCover cover, float coverX, float coverZ,
        float[] fade, float[] holes, float[] bandWidths, int levels, int[] shownMasks, float[] squareOrigins,
        int across, float[] joinBand, boolean mesh) {
        GL45.glNamedBufferData(commandBuffer, list.commands(), GL15.GL_STREAM_DRAW);
        GL45.glNamedBufferData(recordBuffer, list.records(), GL15.GL_STREAM_DRAW);
        multiply(projection, modelView, viewProjection);
        // Faces are not culled by winding: the groups that turn away from the eye are not drawn at
        // all, and the rest of a group mostly faces it.
        boolean culling = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        if (culling) {
            GL11.glDisable(GL11.GL_CULL_FACE);
        }
        GL20.glUseProgram(program);
        GL20.glUniformMatrix4fv(viewProjectionLocation, false, viewProjection);
        GL20.glUniform1f(daylightLocation, daylight);
        GL20.glUniform3f(nearMinimumLocation, nearBox[0], nearBox[1], nearBox[2]);
        GL20.glUniform3f(nearMaximumLocation, nearBox[3], nearBox[4], nearBox[5]);
        GL20.glUniformMatrix4fv(modelViewLocation, false, modelView);
        GL20.glUniform1i(debugModeLocation, DistantSettings.DEBUG);
        GL20.glUniform1i(fogModeLocation, fogMode());
        GL20.glUniform1i(imageLayersLocation, imaged ? materials.imageLayers() : 0);
        GL20.glUniform1i(imagesLocation, IMAGES_UNIT);
        GL20.glUniform1f(detailStartLocation, fade[0]);
        GL20.glUniform1f(detailEndLocation, fade[1]);
        GL20.glUniform1i(coverLocation, COVER_UNIT);
        GL20.glUniform1i(coverSideLocation, cover.side());
        GL20.glUniform2f(coverMinimumLocation, coverX, coverZ);
        GL20.glUniform4f(coverHeightsLocation, cover.originY(), cover.eyeLimit(), cover.lowestY(),
            cover.highestY());
        GL20.glUniform1i(crossfadeLocation, holes == null ? 0 : 1);
        GL20.glUniform1i(levelCountLocation, levels);
        GL20.glUniform1i(fadeFrameLocation, fadeFrame);
        GL30.glUniform1uiv(shownMaskLocation, shownMasks);
        GL20.glUniform1i(maskWordsLocation, cc.orthrus.quadrature.core.lod.Cover.maskWords(across));
        GL20.glUniform1i(acrossTilesLocation, across);
        GL20.glUniform2fv(squareOriginLocation, squareOrigins);
        GL20.glUniform2f(joinBandLocation, joinBand == null ? 0f : joinBand[0], joinBand == null ? 0f : joinBand[1]);
        GL20.glUniform2f(joinOriginLocation, joinBand == null ? 0f : joinBand[2], joinBand == null ? 0f : joinBand[3]);
        if (holes != null) {
            GL20.glUniform4fv(holesLocation, holes);
            GL20.glUniform1fv(bandWidthLocation, bandWidths);
        }
        if (cover.side() > 0) {
            GL45.glBindTextureUnit(COVER_UNIT, cover.texture());
        }
        // Bound to a unit of its own and left there: no texture unit the game draws with is touched.
        GL45.glBindTextureUnit(IMAGES_UNIT, materials.images());
        GL30.glBindVertexArray(vertexArray);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, TILES_BINDING, recordBuffer);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, MATERIALS_BINDING, materials.materialBuffer());
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, BIOMES_BINDING, materials.biomeBuffer());
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, commandBuffer);
        GL20.glUniform1i(overlayLocation, 0);
        boolean opaque = targets || layers == OPAQUE;
        if (mesh) {
            int which = targets ? 1 : 0;
            eye(modelView, eye);
            GL20.glUniform3f(eyeLocations[which], eye[0], eye[1], eye[2]);
            GL20.glUniform1i(facingLocations[which], DistantSettings.facing ? 1 : 0);
            GL45.glNamedBufferData(taskBuffer, list.tasks(), GL15.GL_STREAM_DRAW);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, TASKS_BINDING, taskBuffer);
        }
        int draws;
        if (opaque) {
            draws = layers(list, arena, true, false, false, mesh);
        } else if (layers == WATER_INTO_SET) {
            draws = layers(list, arena, false, true, false, false);
        } else {
            // Over the opaque layers already drawn, and out of the depth: what is under water
            // stays the bed for whatever reads the depth afterwards.
            boolean wrote = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
            GL11.glDepthMask(false);
            draws = layers(list, arena, false, true, true, false);
            GL11.glDepthMask(wrote);
        }
        if (DistantSettings.DEBUG == DistantSettings.DEBUG_BOX && !targets && opaque) {
            // The box view: the faces the box holds, in magenta, a little deeper than they lie.
            GL20.glUniform1i(overlayLocation, 1);
            GL20.glUniformMatrix4fv(projectionLocation, false, projection);
            // Not the water: its faces lie over the sea bed, and near water, which writes no depth,
            // cannot hide them. Without them, magenta seen through near water is a missing sea bed.
            draws += layers(list, arena, true, false, false, false);
        }
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, 0);
        for (int binding = TILES_BINDING; binding <= BIOMES_BINDING; binding++) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, binding, 0);
        }
        if (mesh) {
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, TASKS_BINDING, 0);
        }
        if (culling) {
            GL11.glEnable(GL11.GL_CULL_FACE);
        }
        StateEnvelopeAccess.leave();
        return draws;
    }

    /**
     * The frame's layers asked for, one indirect draw for each page that has commands in it.
     *
     * @param blendWater whether water is blended over what is drawn; else it is written unblended, into the water set
     * @param mesh       whether the mesh technique draws: one launch of task work groups a layer and page, each a
     *                   task entry ({@link TileDraws#taskStart}), in place of the indirect draw
     */
    private int layers(TileDraws list, DistantArena arena, boolean opaque, boolean water, boolean blendWater,
        boolean mesh) {
        // Every layer is drawn unblended whatever the game left set, but water drawn forward, which is
        // blended by its image's alpha as the game blends near water over its bed. Into the water set
        // its color and that alpha are written as they are, and the set is blended once. The blend
        // state is put back as it was found.
        boolean wasBlending = GL11.glIsEnabled(GL11.GL_BLEND);
        if (wasBlending) {
            GL11.glDisable(GL11.GL_BLEND);
        }
        int draws = 0;
        for (int layer = 0; layer < TileDraws.LAYERS; layer++) {
            if (layer == TileDraws.WATER ? !water : !opaque) {
                continue;
            }
            boolean blended = layer == TileDraws.WATER && blendWater;
            boolean cut = layer == TileDraws.CUTOUT && leavesCut;
            GL20.glUniform1i(cutoutLocation, cut ? 1 : 0);
            if (cut) {
                GL33.glBindSampler(IMAGES_UNIT, leafSampler);
            }
            int sourceColor = 0;
            int targetColor = 0;
            int sourceAlpha = 0;
            int targetAlpha = 0;
            if (blended) {
                sourceColor = GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB);
                targetColor = GL11.glGetInteger(GL14.GL_BLEND_DST_RGB);
                sourceAlpha = GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA);
                targetAlpha = GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA);
                GL11.glEnable(GL11.GL_BLEND);
                GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE,
                    GL11.GL_ONE_MINUS_SRC_ALPHA);
            }
            for (int page = 0; page < list.pages(); page++) {
                int count = mesh ? list.taskCount(layer, page) : list.runCount(layer, page);
                if (count == 0) {
                    continue;
                }
                GL20.glUniform1f(topDropLocation, NearCover.topDrop(layer));
                GL20.glUniform1i(imagedLocation, layer == TileDraws.WATER ? 0 : 1);
                GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, PAGE_BINDING, arena.buffer(page));
                if (mesh) {
                    NVMeshShader.glDrawMeshTasksNV(list.taskStart(layer, page), count);
                } else {
                    GL43.glMultiDrawArraysIndirect(GL11.GL_TRIANGLES, list.runOffset(layer, page), count,
                        TileDraws.COMMAND_BYTES);
                }
                draws++;
            }
            if (blended) {
                GL14.glBlendFuncSeparate(sourceColor, targetColor, sourceAlpha, targetAlpha);
                GL11.glDisable(GL11.GL_BLEND);
            }
            if (cut) {
                GL33.glBindSampler(IMAGES_UNIT, 0);
            }
        }
        if (wasBlending) {
            GL11.glEnable(GL11.GL_BLEND);
        }
        return draws;
    }

    /**
     * Which fog the fragment stage applies: none, linear, exponential or squared exponential. Fog
     * is fixed-function state a shader cannot read as on or off, or by mode, so it is asked of the
     * driver, as near terrain does. With the shared fog off, or in the level view, distant terrain
     * takes none: the game's own would hide all of it.
     */
    private static int fogMode() {
        if (!DistantSettings.FOG || DistantSettings.levelColors()
            || !GL11.glIsEnabled(GL11.GL_FOG)) {
            return 0;
        }
        int mode = GL11.glGetInteger(GL11.GL_FOG_MODE);
        return mode == GL11.GL_LINEAR ? 1 : mode == GL11.GL_EXP ? 2 : 3;
    }

    /** {@code left * right} for column-major matrices. */
    static void multiply(float[] left, float[] right, float[] into) {
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += left[k * 4 + row] * right[column * 4 + k];
                }
                into[column * 4 + row] = sum;
            }
        }
    }

    private void create() {
        program = GL20.glCreateProgram();
        int vertex = compile(GL20.GL_VERTEX_SHADER, VERTEX);
        int fragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
        GL20.glAttachShader(program, vertex);
        GL20.glAttachShader(program, fragment);
        GL20.glLinkProgram(program);
        if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Distant terrain program: " + GL20.glGetProgramInfoLog(program));
        }
        GL20.glDeleteShader(fragment);
        int targetsFragment = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT_TARGETS);
        targetsProgram = GL20.glCreateProgram();
        GL20.glAttachShader(targetsProgram, vertex);
        GL20.glAttachShader(targetsProgram, targetsFragment);
        GL20.glLinkProgram(targetsProgram);
        if (GL20.glGetProgrami(targetsProgram, GL20.GL_LINK_STATUS) == 0) {
            throw new IllegalStateException("Distant terrain targets program: " + GL20.glGetProgramInfoLog(targetsProgram));
        }
        GL20.glDeleteShader(targetsFragment);
        GL20.glDeleteShader(vertex);
        if (DistantSettings.CLUSTERS) {
            buildMesh();
        }
        locate(program);
        // No vertex attributes: every vertex comes from the page.
        vertexArray = GL45.glCreateVertexArrays();
        leafSampler = GL45.glCreateSamplers();
        GL33.glSamplerParameteri(leafSampler, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST_MIPMAP_LINEAR);
        GL33.glSamplerParameteri(leafSampler, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
        GL33.glSamplerParameteri(leafSampler, GL11.GL_TEXTURE_WRAP_S, GL11.GL_REPEAT);
        GL33.glSamplerParameteri(leafSampler, GL11.GL_TEXTURE_WRAP_T, GL11.GL_REPEAT);
        commandBuffer = GL45.glCreateBuffers();
        recordBuffer = GL45.glCreateBuffers();
    }

    /** Every uniform's place in a program: the two programs name the same uniforms. */
    private void locate(int program) {
        viewProjectionLocation = GL20.glGetUniformLocation(program, "viewProjection");
        daylightLocation = GL20.glGetUniformLocation(program, "daylight");
        nearMinimumLocation = GL20.glGetUniformLocation(program, "nearMinimum");
        nearMaximumLocation = GL20.glGetUniformLocation(program, "nearMaximum");
        modelViewLocation = GL20.glGetUniformLocation(program, "modelView");
        topDropLocation = GL20.glGetUniformLocation(program, "topDrop");
        fogModeLocation = GL20.glGetUniformLocation(program, "fogMode");
        debugModeLocation = GL20.glGetUniformLocation(program, "debugMode");
        overlayLocation = GL20.glGetUniformLocation(program, "overlay");
        projectionLocation = GL20.glGetUniformLocation(program, "projection");
        imageLayersLocation = GL20.glGetUniformLocation(program, "imageLayers");
        imagedLocation = GL20.glGetUniformLocation(program, "imaged");
        imagesLocation = GL20.glGetUniformLocation(program, "images");
        detailStartLocation = GL20.glGetUniformLocation(program, "detailStart");
        detailEndLocation = GL20.glGetUniformLocation(program, "detailEnd");
        coverLocation = GL20.glGetUniformLocation(program, "cover");
        coverSideLocation = GL20.glGetUniformLocation(program, "coverSide");
        coverMinimumLocation = GL20.glGetUniformLocation(program, "coverMinimum");
        coverHeightsLocation = GL20.glGetUniformLocation(program, "coverHeights");
        holesLocation = GL20.glGetUniformLocation(program, "holes");
        bandWidthLocation = GL20.glGetUniformLocation(program, "bandWidth");
        levelCountLocation = GL20.glGetUniformLocation(program, "levelCount");
        crossfadeLocation = GL20.glGetUniformLocation(program, "crossfade");
        shownMaskLocation = GL20.glGetUniformLocation(program, "shownMask");
        maskWordsLocation = GL20.glGetUniformLocation(program, "maskWords");
        acrossTilesLocation = GL20.glGetUniformLocation(program, "acrossTiles");
        squareOriginLocation = GL20.glGetUniformLocation(program, "squareOrigin");
        joinBandLocation = GL20.glGetUniformLocation(program, "joinBand");
        joinOriginLocation = GL20.glGetUniformLocation(program, "joinOrigin");
        fadeFrameLocation = GL20.glGetUniformLocation(program, "fadeFrame");
        cutoutLocation = GL20.glGetUniformLocation(program, "cutout");
    }

    /** The uniforms' places as they stand, to put back after the other program has drawn. */
    private int[] locations() {
        return new int[] {viewProjectionLocation, daylightLocation, nearMinimumLocation, nearMaximumLocation,
            modelViewLocation, topDropLocation, fogModeLocation, debugModeLocation, overlayLocation, projectionLocation,
            imageLayersLocation, imagedLocation, imagesLocation, detailStartLocation, detailEndLocation, coverLocation,
            coverSideLocation, coverMinimumLocation, holesLocation, bandWidthLocation, levelCountLocation,
            crossfadeLocation, shownMaskLocation, maskWordsLocation, acrossTilesLocation, squareOriginLocation,
            joinBandLocation, joinOriginLocation, fadeFrameLocation, coverHeightsLocation, cutoutLocation};
    }

    private void locations(int[] kept) {
        int i = 0;
        viewProjectionLocation = kept[i++];
        daylightLocation = kept[i++];
        nearMinimumLocation = kept[i++];
        nearMaximumLocation = kept[i++];
        modelViewLocation = kept[i++];
        topDropLocation = kept[i++];
        fogModeLocation = kept[i++];
        debugModeLocation = kept[i++];
        overlayLocation = kept[i++];
        projectionLocation = kept[i++];
        imageLayersLocation = kept[i++];
        imagedLocation = kept[i++];
        imagesLocation = kept[i++];
        detailStartLocation = kept[i++];
        detailEndLocation = kept[i++];
        coverLocation = kept[i++];
        coverSideLocation = kept[i++];
        coverMinimumLocation = kept[i++];
        holesLocation = kept[i++];
        bandWidthLocation = kept[i++];
        levelCountLocation = kept[i++];
        crossfadeLocation = kept[i++];
        shownMaskLocation = kept[i++];
        maskWordsLocation = kept[i++];
        acrossTilesLocation = kept[i++];
        squareOriginLocation = kept[i++];
        joinBandLocation = kept[i++];
        joinOriginLocation = kept[i++];
        fadeFrameLocation = kept[i++];
        coverHeightsLocation = kept[i++];
        cutoutLocation = kept[i];
    }

    /**
     * Builds the mesh technique's two programs, where mesh shaders are present: the task and mesh stages with the
     * forward fragment stage and with the targets'. A platform without them, or stages that do not build, leave the
     * vertex technique drawing, with a line in the log.
     */
    private void buildMesh() {
        if (!PlatformGateHandler.capabilities().has(Capability.MESH_SHADERS)) {
            Quadrature.LOGGER.warn("Distant terrain: the mesh technique was asked for and mesh shaders are not present; "
                + "the vertex technique draws.");
            return;
        }
        int task = 0;
        int meshStage = 0;
        int forward = 0;
        int written = 0;
        try {
            task = compile(NVMeshShader.GL_TASK_SHADER_NV, TASK);
            meshStage = compile(NVMeshShader.GL_MESH_SHADER_NV, MESH);
            forward = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT);
            written = compile(GL20.GL_FRAGMENT_SHADER, FRAGMENT_TARGETS);
            meshProgram = link(task, meshStage, forward, "Distant terrain mesh program");
            meshTargetsProgram = link(task, meshStage, written, "Distant terrain mesh targets program");
        } catch (IllegalStateException failure) {
            Quadrature.LOGGER.error("Distant terrain: the mesh technique did not build; the vertex technique draws.",
                failure);
            if (meshProgram != 0) {
                GL20.glDeleteProgram(meshProgram);
            }
            meshProgram = 0;
            meshTargetsProgram = 0;
        } finally {
            for (int shader : new int[] {task, meshStage, forward, written}) {
                if (shader != 0) {
                    GL20.glDeleteShader(shader);
                }
            }
        }
        if (meshProgram == 0) {
            return;
        }
        locate(meshProgram);
        meshLocations = locations();
        eyeLocations[0] = GL20.glGetUniformLocation(meshProgram, "eye");
        facingLocations[0] = GL20.glGetUniformLocation(meshProgram, "facing");
        locate(meshTargetsProgram);
        meshTargetsLocations = locations();
        eyeLocations[1] = GL20.glGetUniformLocation(meshTargetsProgram, "eye");
        facingLocations[1] = GL20.glGetUniformLocation(meshTargetsProgram, "facing");
        taskBuffer = GL45.glCreateBuffers();
        Quadrature.LOGGER.info("Distant terrain: the mesh technique is built, {} faces a mesh work group ({} vertices, "
            + "{} triangles), clusters of {} faces culled in the task stage", DistantSettings.MESH_FACES,
            4 * DistantSettings.MESH_FACES, 2 * DistantSettings.MESH_FACES, ClusterBounds.FACES);
    }

    private static int link(int task, int mesh, int fragment, String name) {
        int linked = GL20.glCreateProgram();
        GL20.glAttachShader(linked, task);
        GL20.glAttachShader(linked, mesh);
        GL20.glAttachShader(linked, fragment);
        GL20.glLinkProgram(linked);
        if (GL20.glGetProgrami(linked, GL20.GL_LINK_STATUS) == 0) {
            String log = GL20.glGetProgramInfoLog(linked);
            GL20.glDeleteProgram(linked);
            throw new IllegalStateException(name + ": " + log);
        }
        return linked;
    }

    /**
     * The eye from the view's origin, out of the model-view, column-major: a turn and a move, so the eye is the move
     * turned back, {@code -R^T t}.
     */
    static void eye(float[] modelView, float[] into) {
        for (int axis = 0; axis < 3; axis++) {
            into[axis] = -(modelView[axis * 4] * modelView[12] + modelView[axis * 4 + 1] * modelView[13]
                + modelView[axis * 4 + 2] * modelView[14]);
        }
    }

    private static int compile(int type, String source) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == 0) {
            throw new IllegalStateException("Distant terrain shader: " + GL20.glGetShaderInfoLog(shader));
        }
        return shader;
    }
}

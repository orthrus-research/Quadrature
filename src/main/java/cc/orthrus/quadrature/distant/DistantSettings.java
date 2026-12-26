package cc.orthrus.quadrature.distant;

/**
 * Distant terrain's settings, read once from system properties. It names nothing of the game's or
 * Cubature's, so the hook and the Mixins can read it before distant terrain's own classes load.
 */
final class DistantSettings {

    /** {@code quadrature.distant.reach}: how far ring 0 reaches, in blocks; a multiple of 128. */
    static final int REACH = Integer.getInteger("quadrature.distant.reach", 384);

    /** {@code quadrature.distant.levels}: how many levels; 7 reach 24.5 km with a reach of 384. */
    static final int LEVELS = Integer.getInteger("quadrature.distant.levels", 7);

    /**
     * {@code quadrature.distant.fog}: {@code own} (the default) gives near and distant terrain one
     * distance fog; {@code game} leaves the game's fog on near terrain and none on distant terrain,
     * as the first two runs drew.
     */
    static final boolean FOG = !"game".equals(System.getProperty("quadrature.distant.fog", "own"));

    /**
     * {@code quadrature.distant.fogStart}: where the shared fog begins, in blocks from the eye. By
     * default ring 0's reach: everything at full detail, near terrain included at any usual view
     * distance, is clear.
     */
    static final float FOG_START = number("quadrature.distant.fogStart", REACH);

    /**
     * {@code quadrature.distant.fogEnd}: where the shared fog is complete. By default the reach of
     * the outermost ring less one of its tiles, which is as near as a side of its square can be to
     * the viewer, so the last tiles fade into the horizon instead of ending on an edge.
     */
    static final float FOG_END = Math.max(FOG_START + 1f,
        number("quadrature.distant.fogEnd", (float) cc.orthrus.quadrature.core.lod.FarEdge.least(REACH, LEVELS)));

    /**
     * {@code quadrature.distant.occludedTops}: how many levels, from level 0, mesh their top faces
     * with occlusion; coarser levels' tops carry none and join along both axes, which takes faces
     * off where a cell is wider than the effect (DISTANT 29). By default every level. A tier sets it.
     */
    static final int OCCLUDED_TOPS = Math.max(0, Integer.getInteger("quadrature.distant.occludedTops", LEVELS));

    /**
     * {@code quadrature.distant.detail}: {@code images} (the default) draws level 0's faces with
     * their materials' images near the join; {@code flat} draws flat colors everywhere, as the
     * first four runs did; {@code alternate}, a measurement, draws images on the frames a mix of
     * the frame's number chooses and flat colors on the rest, and times the two apart.
     */
    static final boolean DETAIL = !"flat".equals(System.getProperty("quadrature.distant.detail", "images"));

    /** Whether {@code quadrature.distant.detail} is {@code alternate}. */
    static final boolean DETAIL_ALTERNATE = "alternate".equals(System.getProperty("quadrature.distant.detail"));

    /** Whether a frame draws level 0's images: always, never, or under {@code alternate} as a mix of its number chooses. */
    static boolean imaged(long frame) {
        return DETAIL && (!DETAIL_ALTERNATE || (mix(frame) & 1L) == 0);
    }

    /**
     * {@code quadrature.distant.leaves}: {@code cutout} (the default) cuts level 0's leaf faces out
     * against their images near the join, as near terrain's cutout layer cuts its leaves, where the
     * game draws its own leaves cut out (fancy graphics); {@code solid} draws every leaf face whole in its color from afar,
     * as before; {@code alternate}, a measurement, cuts them out on the frames a mix of the frame's
     * number chooses and draws them solid on the rest, and times the two apart (DISTANT 30).
     */
    static final String LEAVES = System.getProperty("quadrature.distant.leaves", "cutout");

    /**
     * {@code quadrature.distant.leaves.farSides}: {@code on} also draws, while leaves are cut out, the
     * away-facing leaf faces of level 0's tiles within the images' reach, so that a dropped texel
     * shows a crown's far side and not what lies behind the crown. Off by default: on the forest
     * tour they added a tenth of the faces and half a millisecond, for a picture changed on 0.02% of
     * its pixels at 1280 by 720 (DISTANT 30).
     */
    static final boolean LEAVES_FAR_SIDES = "on".equals(System.getProperty("quadrature.distant.leaves.farSides", "off"));

    /** Whether {@code quadrature.distant.leaves} is {@code alternate}. */
    static final boolean LEAVES_ALTERNATE = "alternate".equals(LEAVES);

    /**
     * Whether a frame cuts level 0's leaves out, as far as this setting goes: always, never, or under
     * {@code alternate} as a mix of its number chooses, by another bit of the mix than the images'.
     */
    static boolean leavesCut(long frame) {
        return !"solid".equals(LEAVES) && (!LEAVES_ALTERNATE || (mix(frame) & 2L) == 0);
    }

    /** The vertex technique: faces expanded in the vertex stage, one indirect draw a layer and page. */
    static final int VERTEX = 0;
    /** The mesh technique: clusters culled in a task stage, faces expanded in a mesh stage (DISTANT 31). */
    static final int MESH = 1;
    /** Both, chosen frame by frame by a mix of the frame's number, and timed apart: a measurement. */
    static final int ALTERNATE = 2;

    /**
     * {@code quadrature.distant.technique}: how the opaque and leaf layers are drawn. {@code vertex} (the default)
     * expands each face record in the vertex stage; {@code mesh} culls clusters of 32 faces against the view in a
     * task stage and expands the faces of those left in a mesh stage, where mesh shaders are present;
     * {@code alternate}, a measurement, draws a frame one way or the other as a mix of its number chooses, by a
     * third bit of the mix, and times the two apart (DISTANT 31). Any value but {@code vertex} makes each tile's
     * cluster boxes on the build threads, a 32nd of its face records more.
     */
    static final int TECHNIQUE = technique(System.getProperty("quadrature.distant.technique", "vertex"));

    /** Whether tiles carry their clusters' boxes: any technique but the vertex one may draw them by clusters. */
    static final boolean CLUSTERS = TECHNIQUE != VERTEX;

    /**
     * {@code quadrature.distant.mesh.faces}: faces a mesh work group expands, 16 (the default: 64 vertices and 32
     * triangles, NVIDIA's guidance of at most 64 and 126) or 8. A cluster of 32 faces is two or four such pieces.
     */
    static final int MESH_FACES = "8".equals(System.getProperty("quadrature.distant.mesh.faces")) ? 8 : 16;

    /**
     * {@code quadrature.distant.mesh.facing}: {@code on} (the default) also skips a cluster every face of which
     * turns its back on the eye; {@code off} culls by the view alone. The vertex technique draws a group's faces
     * that turn away too, with no culling by winding, so only {@code off} draws exactly its faces.
     */
    static final boolean MESH_FACING = !"off".equals(System.getProperty("quadrature.distant.mesh.facing", "on"));

    /** The technique chosen now: the setting, or what a tour's chat line set since ({@link TechniqueOrder}). */
    static volatile int chosen = TECHNIQUE;
    /** Whether the mesh technique skips clusters that face away, now. */
    static volatile boolean facing = MESH_FACING;

    /** Whether a frame is drawn by the mesh technique, as far as the setting goes. */
    static boolean mesh(long frame) {
        int now = chosen;
        return now == MESH || now == ALTERNATE && (mix(frame) & 4L) == 0;
    }

    static int technique(String value) {
        return "mesh".equals(value) ? MESH : "alternate".equals(value) ? ALTERNATE : VERTEX;
    }

    /** A frame's number mixed (splitmix64's finalizer, as near terrain's alternating runs mix theirs). */
    private static long mix(long x) {
        x += 0x9E3779B97F4A7C15L;
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        return x ^ (x >>> 31);
    }

    /**
     * {@code quadrature.distant.detailStart}: up to this distance from the eye, in blocks, a level 0
     * face shows its image whole. By default 224: past the near box at the usual view distances, so
     * the change from near terrain's images is not a change to flat color.
     */
    static final float DETAIL_START = number("quadrature.distant.detailStart", 224f);

    /**
     * {@code quadrature.distant.detailEnd}: from this distance on, a face shows its flat color only.
     * By default 352, inside ring 0's reach, so level 1 never needs images and no image ends on a
     * level's edge.
     */
    static final float DETAIL_END = Math.max(DETAIL_START + 1f, number("quadrature.distant.detailEnd", 352f));

    /**
     * {@code quadrature.distant.crossfade}: {@code on} (the default) draws two levels over a band
     * where they meet and fades from one to the other, and fades a tile in when it arrives;
     * {@code off} lets each level end on a line, as the first five runs drew.
     */
    static final boolean CROSSFADE = !"off".equals(System.getProperty("quadrature.distant.crossfade", "on"));

    /**
     * {@code quadrature.distant.fill}: {@code on} (the default) has every level also take the tiles
     * inside its own hole and draw them until finer tiles are stored, so that no hole is open
     * while distant terrain arrives; {@code off} leaves each level its ring, as the first seven runs
     * drew.
     */
    static final boolean FILL = !"off".equals(System.getProperty("quadrature.distant.fill", "on"));

    /**
     * {@code quadrature.distant.enclosed}: {@code on} (the default) draws no tile in a pass in which
     * none can show: the ground of every tile over near terrain's box lying above that box, or near
     * terrain drawing everything the view can see. {@code off} draws them all the same, for comparing.
     */
    static final boolean ENCLOSED = !"off".equals(System.getProperty("quadrature.distant.enclosed", "on"));

    /**
     * {@code quadrature.distant.shaded}: {@code on} also draws distant terrain's opaque layers into
     * near terrain's targets for shading, where near terrain makes them
     * ({@code -Dquadrature.gbuffer=true}). Off by default. The forward picture is drawn either way and
     * is not changed by it.
     */
    static final boolean SHADED = "on".equals(System.getProperty("quadrature.distant.shaded", "off"));

    /**
     * {@code quadrature.distant.shaded.leaves}: what a distant crown writes to the targets.
     * {@code far} (the default): the far color the forward path draws, which holds the gaps between
     * leaves as darkness, and occlusion as for any block. That is what near terrain's own leaves
     * write at a distance, where their images are read from smaller copies, so the two agree across
     * the join. {@code plain}: the leaves' own albedo and the gaps as occlusion, from 0.8, which is
     * what both sides are to write once near terrain's images keep a leaf's color in their smaller
     * copies; until then it is three times brighter than near terrain's. The forward path draws the
     * far color either way.
     */
    static final boolean SHADED_LEAVES_PLAIN = "plain".equals(System.getProperty("quadrature.distant.shaded.leaves", "far"));

    /**
     * {@code quadrature.distant.shaded.image}: {@code true} writes the four targets and their depth
     * as images beside each travel capture ({@code quadrature.distant.travelCapture}), after distant
     * terrain has drawn into them. A diagnostic.
     */
    static final boolean SHADED_IMAGES = SHADED && Boolean.getBoolean("quadrature.distant.shaded.image");

    /**
     * {@code quadrature.distant.joinFade}: {@code on} lets distant terrain fade in across near
     * terrain's last blocks, where near terrain fades out, in place of ending where near terrain's
     * columns begin. Off by default, and with no effect unless near terrain says that it fades and
     * over what band ({@code DistantHook.nearFades}): one side alone would draw the band twice or
     * not at all.
     */
    static final boolean JOIN_FADE = "on".equals(System.getProperty("quadrature.distant.joinFade", "off"));

    /**
     * {@code quadrature.distant.joinFadeBand}: {@code start,end} in blocks, for looking at distant
     * terrain's half of the join's fade alone. It takes the band as given whatever near terrain
     * does, so with near terrain not fading it draws distant terrain's pattern over near terrain's
     * whole ground. A debug view, not a look.
     */
    static final float[] JOIN_FADE_DEBUG = band(System.getProperty("quadrature.distant.joinFadeBand"));

    private static float[] band(String setting) {
        if (setting == null) {
            return null;
        }
        try {
            String[] parts = setting.split(",");
            float start = Float.parseFloat(parts[0].trim());
            float end = Float.parseFloat(parts[1].trim());
            return parts.length == 2 && start >= 0 && end > start ? new float[] {start, end} : null;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /**
     * {@code quadrature.distant.meet}: {@code on} (the default) shows a stored tile only once the
     * ground beside each of its sides is drawn no more than a level coarser, so that its closed
     * sides never stand as walls over much coarser ground (DISTANT 28.3); {@code off} shows every
     * stored tile once it is stored, as before.
     */
    static final boolean MEET = !"off".equals(System.getProperty("quadrature.distant.meet", "on"));

    /**
     * {@code quadrature.distant.order}, with fill tiles: {@code meet} (the default) builds every
     * level together, a tile counted as nearer by its side, so the coarser ground a finer tile must
     * meet comes first, from the coarsest fill tiles at the camera outward; {@code near} builds the
     * coarsest level's fill tiles, then every level from the finest outward; {@code coarse} builds
     * the coarsest level first, as the first seven runs did. Without fill tiles, {@code coarse}.
     */
    private static final String ORDER = System.getProperty("quadrature.distant.order", "meet");

    /** Whether the order is {@code near}. */
    static final boolean NEAR_FIRST = FILL && "near".equals(ORDER);

    /** Whether the order is {@code meet}. */
    static final boolean MEET_FIRST = FILL && !"near".equals(ORDER) && !"coarse".equals(ORDER);

    /**
     * {@code quadrature.distant.overlay}: {@code on} (the default) lays the server's overlay of edits over the
     * terrain preview where the server offers it (DISTANT 25); {@code off} draws the preview alone.
     */
    static final boolean OVERLAY = !"off".equals(System.getProperty("quadrature.distant.overlay", "on"));

    /** {@code quadrature.distant.overlayPerSecond}: patches asked for a second at most; 32 by default. */
    static final int OVERLAY_PER_SECOND = Math.max(1, Integer.getInteger("quadrature.distant.overlayPerSecond", 32));

    /** {@code quadrature.distant.overlayAtOnce}: patch requests on their way at once at most; 16 by default. */
    static final int OVERLAY_AT_ONCE = Math.max(1, Integer.getInteger("quadrature.distant.overlayAtOnce", 16));

    /** {@code quadrature.overlayLog}: a line for each patch as it arrives and as it is drawn, with the epoch time. */
    static final boolean OVERLAY_LOG = Boolean.getBoolean("quadrature.overlayLog");

    /**
     * {@code quadrature.distant.popLog}: {@code true} counts, over the places within 48 level 0 tiles of the
     * viewer, those drawn coarser after a jump than they had already been drawn since it, and of them those
     * drawn finer again ({@code Pops}), and logs the counts beside each travel capture. A diagnostic.
     */
    static final boolean POP_LOG = Boolean.getBoolean("quadrature.distant.popLog");

    /** Frames over which a newly stored tile fades in. */
    static final int ARRIVAL_FRAMES = 24;

    static final int DEBUG_NONE = 0;
    /**
     * Where near terrain holds distant ground and drew nothing in front of it: magenta where its column is meshed,
     * or the box holds it without the coverage map; cyan where it lies under a surface band (CoverageMap.held);
     * yellow where its cube is settled (CoverageMap.settled).
     */
    static final int DEBUG_BOX = 1;
    /** Every face takes a color for its tile's level, and no fog. */
    static final int DEBUG_LEVEL = 2;

    /** Orange where distant terrain keeps a pixel over a column near terrain has meshed: the join's band. */
    static final int DEBUG_JOIN = 3;

    /**
     * As the level view, and every face on a tile's outer side, its skirt and the side faces over
     * it, in magenta: what shows of them is where a tile's closed side stands over lower ground.
     */
    static final int DEBUG_EDGES = 4;

    /** Whether the debug view gives every face its level's color and takes no fog: the level view and the edges view. */
    static boolean levelColors() {
        return DEBUG == DEBUG_LEVEL || DEBUG == DEBUG_EDGES;
    }

    /** {@code quadrature.distant.debug}: {@code box}, {@code level}, {@code join}, {@code edges} or unset. */
    static final int DEBUG = debug(System.getProperty("quadrature.distant.debug", ""));

    private DistantSettings() {
    }

    private static float number(String property, float otherwise) {
        String value = System.getProperty(property);
        if (value == null) {
            return otherwise;
        }
        try {
            return Float.parseFloat(value);
        } catch (NumberFormatException malformed) {
            return otherwise;
        }
    }

    private static int debug(String value) {
        return "box".equals(value) ? DEBUG_BOX : "level".equals(value) ? DEBUG_LEVEL
            : "join".equals(value) ? DEBUG_JOIN : "edges".equals(value) ? DEBUG_EDGES : DEBUG_NONE;
    }
}

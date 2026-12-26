package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.lod.BuiltTile;
import cc.orthrus.quadrature.core.lod.ClusterBounds;
import cc.orthrus.quadrature.core.lod.Cover;
import cc.orthrus.quadrature.core.view.ShadedGate;
import cc.orthrus.quadrature.core.view.StateGuard;
import cc.orthrus.quadrature.core.view.ShadingTargets;
import cc.orthrus.quadrature.core.lod.FaceRecord;
import cc.orthrus.quadrature.core.lod.FarEdge;
import cc.orthrus.quadrature.core.lod.GroundOver;
import cc.orthrus.quadrature.core.lod.Meet;
import cc.orthrus.quadrature.core.lod.NearCover;
import cc.orthrus.quadrature.core.lod.OverlayTiles;
import cc.orthrus.quadrature.core.lod.Pops;
import cc.orthrus.quadrature.core.lod.Travel;
import cc.orthrus.quadrature.core.lod.Rings;
import cc.orthrus.quadrature.core.lod.RunTile;
import cc.orthrus.quadrature.core.lod.TileCulling;
import cc.orthrus.quadrature.core.lod.TileDraws;
import cc.orthrus.quadrature.core.lod.TileKey;
import cc.orthrus.quadrature.core.lod.TileMesh;
import cc.orthrus.quadrature.core.lod.TileRuns;
import cc.orthrus.quadrature.core.lod.TileSchedule;
import cc.orthrus.quadrature.core.terrain.CoverageMap;
import cc.orthrus.quadrature.core.terrain.SearchEdge;
import cc.orthrus.quadrature.core.view.View;
import cc.orthrus.quadrature.depth.DepthCalls;
import cc.orthrus.quadrature.terrain.DriverMessageAccess;
import cc.orthrus.quadrature.terrain.TerrainHook;

import io.github.opencubicchunks.cubicchunks.api.client.CubeSource;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSource;
import io.github.opencubicchunks.cubicchunks.api.farview.FarPatch;
import io.github.opencubicchunks.cubicchunks.api.farview.IFarView;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubicTerrainPreview;
import io.github.opencubicchunks.cubicchunks.core.CubicChunksConfig;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL33;

import java.util.ArrayList;
import java.util.Arrays;

/**
 * Distant terrain, first frames: the generator's terrain preview is sampled into run tiles in rings
 * round the camera, meshed, stored in an arena of its own and drawn after near terrain's opaque
 * layers, with flat colors. What the box of loaded cubes holds is left to near terrain.
 *
 * <p>Tiles are built on a small pool of threads (a stand-in, see {@link DistantWorkers}), coarsest
 * level first and nearest first; everything else here runs on the client thread, once a world pass.
 *
 * <p>Off unless {@code -Dquadrature.distant=own}. Settings: {@code quadrature.distant.reach}, how far
 * ring 0 reaches in blocks (384); {@code quadrature.distant.levels}, how many levels (7, which
 * reaches 24.5 km); {@code quadrature.distant.world}, half the side of the world's square in blocks,
 * outside which no tile is built (unset: no bound; the preview does not say where its world ends).
 */
final class Distant {

    private static final int REACH = DistantSettings.REACH;
    private static final int LEVELS = DistantSettings.LEVELS;
    private static final long WORLD_HALF = Long.getLong("quadrature.distant.world", 0L);
    private static final boolean LOG = Boolean.getBoolean("quadrature.frameLog");
    private static final long LOG_INTERVAL_NANOS = 5_000_000_000L;
    /** The client thread's time for storing tiles in a frame, as near terrain's for placing meshes. */
    private static final long PLACE_BUDGET_NANOS = 1_000_000L;
    /** The camera must move this far along an axis before the rings are selected again. */
    private static final int RESELECT_BLOCKS = 32;
    private static final int TIMERS = 8;
    /** A stored tile's {@code metFrame} while it does not meet the ground beside it. */
    private static final long NOT_MET = Long.MIN_VALUE;

    /** A stored tile: where it lies in the arena and what a draw needs of it. */
    private static final class Resident {
        long block;
        int bytes;
        int page;
        int firstFace;
        int tintWord;
        int faces;
        int minimumY;
        int maximumY;
        /** The lowest ground of its columns: under it the tile is solid. */
        int lowestGround;
        /** The frame it was stored in. */
        long placedFrame;
        /** The frame from which it fades in: the first in which it met the ground beside it ({@link Meet}), or {@link #NOT_MET}. */
        long metFrame = NOT_MET;
        final int[] groupOffset = new int[TileMesh.GROUPS];
        final int[] groupCount = new int[TileMesh.GROUPS];
        /** For the mesh technique: where its clusters' boxes start in its page, in words, and each group's first cluster. */
        int boundsWord;
        int clusters;
        final int[] firstCluster = new int[TileMesh.GROUPS];
        /** Its runs, buried strata joined: for meshing it again without sampling, and for the store. */
        TileRuns runs;
        /** Whether its runs were read from the tile store. */
        boolean fromStore;
    }

    /** Where the check of the tile store against the preview stands in this world. */
    private static final int STORE_UNCHECKED = 0, STORE_CHECKING = 1, STORE_AGREES = 2, STORE_DIFFERS = 3;

    private final ICubeSource source;
    private final Rings rings = new Rings(REACH, LEVELS);
    private final TileSchedule schedule = new TileSchedule();
    private final DistantMaterials materials = new DistantMaterials();
    private final DistantArena arena = new DistantArena();
    private final DistantProgram program = new DistantProgram();
    private final TileDraws draws = new TileDraws();
    private final View view = new View();
    private final Long2ObjectOpenHashMap<Resident> residents = new Long2ObjectOpenHashMap<>();
    /** Tiles handed to the workers, by the ticket of their build. */
    private final Long2LongOpenHashMap inFlight = new Long2LongOpenHashMap();
    /** The overlay of edits (DISTANT 25): what the server's index gives each tile, the patches held and drawn. */
    private final OverlayTiles<FarPatch> overlay = new OverlayTiles<>(DistantSettings.OVERLAY_PER_SECOND,
        DistantSettings.OVERLAY_AT_ONCE, 10_000_000_000L);
    /** Stored tiles the overlay has had built again, until the new build is stored or the tile goes. */
    private final LongOpenHashSet overlayRebuilding = new LongOpenHashSet();
    private final long[] overlayAsk = new long[64];
    private long farStamp = Long.MIN_VALUE;
    private boolean farScan = true;
    private int overlayRoom;
    private int overlayWaiting;
    private long overlayDrawn;
    private long overlayRebuilt;
    private boolean overlayOffered;
    private final float[] modelView = new float[16];
    private final float[] projection = new float[16];
    private final float[] nearBox = new float[6];
    /** The pass into near terrain's targets, as one piece, and what it leaves as found. */
    private final Runnable targetWriter = this::writeTargets;
    /** The water layer into near terrain's water set, at its translucent pass; due where the Mixin's place found the set in use. */
    private final Runnable waterWriter = this::writeWater;
    private boolean waterRegistered;
    private boolean waterDue;
    private final StateGuard writerGuard = new StateGuard(WriterState.all());
    private final WriterState writerState = new WriterState(DistantProgram.COVER_UNIT, DistantProgram.IMAGES_UNIT);
    private final WriterAudit writerAudit = WriterAudit.ENABLED ? new WriterAudit() : null;
    private boolean writerRegistered;
    /** Whether this pass's forward layers are drawn, where, and the game's fog there and at the Mixin's place. */
    private boolean forwardDrawn;
    private boolean forwardInWriter;
    private String fogAtForward = "not read";
    private String fogHere = "not read";
    /** What a pass's preparation leaves for its two places: whether it is done, and what it found. */
    private boolean prepared;
    private boolean passReady;
    private boolean passCaptured;
    private boolean passFading;
    private float passDaylight;
    /** Passes that listed, those in which near terrain's band was read and its origin, and the most the origin was apart. */
    private long joinPasses;
    private long joinRead;
    private long joinOrigins;
    private double joinApart;
    private boolean wrote;
    private final long[] boxBlocks = new long[6];
    private final GroundOver groundOver = new GroundOver();
    private final DistantCover cover = new DistantCover();
    private final TravelCapture travel = new TravelCapture();
    /** Which stored tile draws what while tiles arrive: see {@link Cover}. */
    private final Cover arrival = new Cover(rings, new Cover.Tiles() {
        @Override
        public boolean wanted(long key) {
            return schedule.wanted(key);
        }

        @Override
        public boolean shown(long key) {
            return Distant.this.shown(key);
        }

        @Override
        public boolean kept(long key) {
            return schedule.kept(key) && residents.containsKey(key);
        }
    });
    /** Which stored, wanted tiles meet the ground beside them, so that no wall stands beside much coarser ground: see {@link Meet}. */
    private final Meet meet = new Meet(LEVELS);
    private final Meet.Tiles meetTiles = new Meet.Tiles() {
        @Override
        public boolean kept(long key) {
            return schedule.kept(key) && residents.containsKey(key);
        }

        @Override
        public boolean lost(long key) {
            return schedule.lost(key);
        }

        @Override
        public boolean shown(long key) {
            Resident tile = residents.get(key);
            return tile != null && tile.metFrame != NOT_MET;
        }

        @Override
        public boolean coming(long key) {
            return schedule.coming(key);
        }
    };
    /** Whether what {@link #meet} settled may be out of date: a tile stored, let go, or the selection changed. */
    private boolean meetStale = true;
    private long[] meetKeys = new long[1024];
    private long[] keptKeys = new long[1024];
    /** At the last settling: the stored, wanted tiles held back, and the sides of drawn tiles beside ground two or more levels coarser. */
    private int heldBack;
    private int waitedTiles;
    private int exposedSides;
    /** At the last settling: shown tiles that stay though the ground beside them has grown coarser since. */
    private int stayedTiles;
    /** Of the exposed sides, those of tiles no other tile could stand in for, shown whatever lies beside them. */
    private int aloneSides;
    /** Since the last jump the travel capture saw: whether the first level 0 tile and every wanted one were shown, as told. */
    private int fineJump = -1;
    /** With {@code quadrature.distant.popLog}: what draws each place near the viewer since the last jump. */
    private final Pops pops = DistantSettings.POP_LOG ? new Pops(97) : null;
    private int popsJump = -1;
    private boolean fineFirstTold;
    private boolean fineWholeTold;
    private final LongArrayList spared = new LongArrayList();
    private int lastShadedDraws;
    /** The band the join fades over this frame, start then end, then where it is measured from, or null. */
    private float[] joinBand;
    private final float[] joinValues = new float[4];
    private double joinX;
    private double joinZ;
    /** For the draw: a bit for each tile of each level's square that is shown, and where the squares lie. */
    private final int[] shownMasks = new int[8 * Cover.maskWords(2 * REACH / 64)];
    private final float[] squareOrigins = new float[8 * 2];
    private long tilesSpared;
    /** Near terrain's coverage map this frame, or null when the box is used in its place. */
    private CoverageMap covered;
    private float[] imageFade = {DistantSettings.DETAIL_START, DistantSettings.DETAIL_END};
    /** The camera the rings were last selected for: the holes lie where that selection put them. */
    private long ringsCameraX;
    private long ringsCameraZ;
    /** How far along an axis the rings last selected are drawn to: published through the hook. */
    private long drawnTo;
    private final float[] holes = new float[8 * 4];
    private final float[] bandWidths = new float[8];
    private final int[] levelCount = new int[2];
    private DistantWorkers workers;
    /** Tiles of the present world kept on disk, or null. */
    private DistantStore store;
    /** The stored tile being sampled again to check the store against the preview, or -1. */
    private long checkKey = -1;
    private int storeCheck = STORE_UNCHECKED;
    /** Tiles read from the store and sampled in this world, and the time spent reading those read. */
    private long tilesFromStore;
    private long storeReadNanos;
    private long tilesSampled;
    // Arrival, for the log: when the world and its preview were found, and whether the first
    // picture and the whole selection have been told since.
    private long worldNanos;
    private long previewNanos;
    private boolean firstPictureTold;
    private boolean wholeTold;
    private ICubicTerrainPreview preview;
    private long worldIdentity = -1;
    private int floorY;
    private int ceilingY;
    private long selectedX = Long.MIN_VALUE;
    private long selectedZ = Long.MIN_VALUE;
    private boolean failed;
    private boolean depthWarned;
    private long frame;
    /** The frame the last tile was stored in. */
    private long lastPlacedFrame = Long.MIN_VALUE / 2;
    /** The frame the last tile met the ground beside it, from which it fades in. */
    private long lastMetFrame = Long.MIN_VALUE / 2;

    // What was still on its way to the picture in the last pass ({@link #settle}).
    private long settledPasses;
    private int waitingTiles;
    private int buildingTiles;
    private int keptTiles;
    private boolean fadingTiles;
    private int nearWaiting;
    private boolean cubesSettled;
    private boolean boxHere;

    // GPU time, from pairs of timestamps read a few frames later.
    private final int[] timerStart = new int[TIMERS];
    private final int[] timerEnd = new int[TIMERS];
    /** The faces each timer's frame drew, and their sum over the samples read, so a report's mean faces is that of the frames timed. */
    private final long[] timerFaces = new long[TIMERS];
    private long gpuFaces;
    /** Whether each timer's frame drew images, and under {@code detail=alternate} the GPU time of each kind of frame. */
    private final boolean[] timerImaged = new boolean[TIMERS];
    /** The water layer's own pair of timestamps a frame, wherever it is drawn, and whether the frame drew it. */
    private final int[] waterStart = new int[TIMERS];
    private final int[] waterEnd = new int[TIMERS];
    private final boolean[] waterTimed = new boolean[TIMERS];
    private long waterNanos;
    private long waterSamples;
    private long imagedNanos;
    private long imagedSamples;
    private long imagedFaces;
    private long flatNanos;
    private long flatSamples;
    private long flatFaces;
    /**
     * Whether this pass cuts level 0's leaves out: the setting and, under {@code leaves=alternate}, the
     * frame's turn; images drawn this pass; and the game's own leaves cut out, as they are with fancy
     * graphics.
     */
    private boolean passCut;
    /** Whether each timer's frame cut leaves out, and under {@code leaves=alternate} the GPU time of each kind of frame. */
    private final boolean[] timerCut = new boolean[TIMERS];
    private long cutNanos;
    private long cutSamples;
    private long cutFaces;
    private long solidNanos;
    private long solidSamples;
    private long solidFaces;
    private boolean timersMade;
    /**
     * Whether this pass draws the opaque and leaf layers by the mesh technique, as asked; whether each timer's frame
     * did; and, for the vertex technique then the mesh one, GPU time, frames and faces, and the client thread's
     * time to issue the draw.
     */
    private boolean passMesh;
    private final boolean[] timerMesh = new boolean[TIMERS];
    private final long[] techniqueNanos = new long[2];
    private final long[] techniqueSamples = new long[2];
    private final long[] techniqueFaces = new long[2];
    private final long[] issueNanos = new long[2];
    private final long[] issueSamples = new long[2];
    /** The clusters' boxes made on the build threads, for the tiles that carry them: time and tiles. */
    private long boundsNanos;
    private long tilesBounded;

    // Counters for the timing log.
    private long lastLogNanos = System.nanoTime();
    private long tilesBuilt;
    private long tilesPlaced;
    private long tilesRefused;
    private long tilesFailed;
    private long tilesAbandoned;
    private long tilesEvicted;
    private long sampleNanos;
    private long meshNanos;
    private long placeNanos;
    private long mostPlaceNanos;
    private long lastFaces;
    private int lastDraws;
    private int lastTilesDrawn;
    /** Why the last pass drew no tile, or null where it might. */
    private String enclosure;
    /** Tiles the near box holds whole, drawn only for the box view. */
    private int lastTilesInBox;
    private long gpuNanos;
    private long gpuSamples;
    private long mostGpuNanos;
    private long cpuNanos;
    private long cpuSamples;

    private Distant(ICubeSource source) {
        this.source = source;
        rings.overlap(DistantSettings.CROSSFADE);
        rings.fill(DistantSettings.FILL);
        rings.nearFirst(DistantSettings.NEAR_FIRST);
        rings.meetFirst(DistantSettings.MEET_FIRST);
        if (FrameTailLog.ENABLED) {
            MinecraftForge.EVENT_BUS.register(new FrameTailLog(() -> workers == null ? 0 : workers.running()));
        }
        MinecraftForge.EVENT_BUS.register(new LeaveWatch(this));
    }

    /** Starts distant terrain if a cube source exists. */
    static Distant start() {
        ICubeSource source = CubeSource.get();
        if (source == null) {
            Quadrature.LOGGER.error("Distant terrain was requested, but no cube source is installed.");
            return null;
        }
        Quadrature.LOGGER.info("Distant terrain is on: {} levels, ring 0 reaches {} blocks, world bound {}.", LEVELS,
            REACH, WORLD_HALF > 0 ? WORLD_HALF + " blocks from the origin" : "none");
        Quadrature.LOGGER.info("Distant terrain: fog {}; debug view {}.",
            DistantSettings.FOG ? "shared with near terrain, " + DistantSettings.FOG_START + " to "
                + DistantSettings.FOG_END + " blocks" : "the game's on near terrain, none on distant terrain",
            DistantSettings.DEBUG == DistantSettings.DEBUG_BOX ? "box (where near terrain holds ground and drew "
                + "nothing in front: magenta for a meshed column or the box, cyan under a surface band)"
                : DistantSettings.DEBUG == DistantSettings.DEBUG_LEVEL ? "level (a color a level, no fog)"
                : DistantSettings.DEBUG == DistantSettings.DEBUG_EDGES ? "edges (a color a level, faces on a tile's outer side "
                    + "in magenta, no fog)" : "off");
        return new Distant(source);
    }

    /**
     * A world pass's work before anything is drawn, done once a pass by whichever of distant
     * terrain's two places the pass reaches first: near terrain's call of the target writer, after
     * its cutout layer, or the Mixin's place in front of entities. Takes the view, the tiles that
     * finished, the selection and the frame's list.
     *
     * @return whether there is a terrain preview and a viewer to draw for
     */
    private boolean prepare(float partialTicks) {
        if (prepared) {
            return passReady;
        }
        prepared = true;
        passReady = false;
        wrote = false;
        forwardDrawn = false;
        waterDue = false;
        frame++;
        DriverMessageAccess.install();
        boolean following = follow();
        DistantHook.sampling(following);
        registerWriter(following);
        if (!following) {
            unsettle();
            return false;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        Entity viewer = minecraft.getRenderViewEntity();
        if (viewer == null || minecraft.world == null) {
            unsettle();
            return false;
        }
        fillView(viewer, partialTicks, minecraft);
        passCaptured = travel.frame(viewer);
        arena.beginFrame();
        workers.drain();
        takeEnded();
        takeBuilt();
        select();
        overlayFrame();
        if (travel.awaitsWhole() && whole(viewer)) {
            travel.whole();
            passCaptured = true;
        }
        DistantHook.drawnTo(drawnTo);
        DistantHook.nearestEdge(nearestEdge());
        release();
        while (true) {
            // A fill tile whose ground finer tiles draw already is not built.
            long key = DistantSettings.FILL ? schedule.next(workers.threads() * 2, arrival::spare)
                : schedule.next(workers.threads() * 2);
            if (key == -1) {
                break;
            }
            long ticket = schedule.ticket(key);
            inFlight.put(key, ticket);
            boolean fresh = key == checkKey;
            // The store's check samples the preview alone; any other build takes the overlay's patch held.
            FarPatch patch = fresh ? null : overlay.patch(key);
            Resident had = residents.get(key);
            workers.submit(preview, new DistantWorkers.Build(key, ticket, schedule.version(key), fresh, store, patch,
                patch == null || had == null ? null : had.runs, overlay.shown(key)));
        }
        materials.refresh();
        passCut = DistantSettings.leavesCut(frame) && DistantSettings.imaged(frame) && minecraft.gameSettings.fancyGraphics;
        program.leaves(passCut);
        passMesh = DistantSettings.CLUSTERS && DistantSettings.mesh(frame);
        program.technique(passMesh);
        settleMeet();
        list();
        arrival();
        tellFine();
        countPops(viewer);
        passFading = DistantSettings.CROSSFADE && DistantSettings.DEBUG != DistantSettings.DEBUG_BOX;
        if (draws.commandCount() > 0) {
            if (passFading) {
                bands();
            }
            squares();
        }
        passDaylight = minecraft.world.getSunBrightness(partialTicks);
        passReady = true;
        return true;
    }

    /**
     * Keeps the pass into the targets registered with near terrain as a writer of them while the
     * shaded path is on and there is a preview to draw from, and takes it off when there is none.
     * A change made from inside near terrain's call holds from the next pass.
     */
    private void registerWriter(boolean following) {
        if (following != waterRegistered) {
            waterRegistered = following;
            if (following) {
                TerrainHook.addWaterWriter(waterWriter);
            } else {
                TerrainHook.removeWaterWriter(waterWriter);
            }
        }
        boolean wanted = DistantSettings.SHADED && following;
        if (wanted != writerRegistered) {
            writerRegistered = wanted;
            if (wanted) {
                TerrainHook.addTargetWriter(targetWriter);
            } else {
                TerrainHook.removeTargetWriter(targetWriter);
            }
        }
    }

    /**
     * The forward draw of the opaque and leaf layers: once a pass, into the framebuffer bound, with the state as found but for what the draw
     * sets itself. In a pass near terrain calls the writer in, it is drawn there, in front of the
     * shading stage: the stage writes its result over the game's picture as near terrain's own
     * forward color is written over, and the depth these layers leave stays for what the game
     * draws after. Drawn at the Mixin's place it would come after the stage and cover its result.
     */
    private void drawForward(boolean inWriter) {
        int timer = (int) (frame % TIMERS);
        readTimer(timer);
        GL33.glQueryCounter(timerStart[timer], GL33.GL_TIMESTAMP);
        timerFaces[timer] = draws.faces();
        timerImaged[timer] = DistantSettings.imaged(frame);
        program.images(timerImaged[timer]);
        timerCut[timer] = passCut;
        long issued = System.nanoTime();
        // Water is drawn apart: into near terrain's water set at its translucent pass, or after this.
        program.layers(DistantProgram.OPAQUE);
        lastDraws = program.draw(draws, arena, materials, modelView, projection, nearBox,
            passDaylight, cover,
            (float) (cover.firstBlockX() - view.originX()), (float) (cover.firstBlockZ() - view.originZ()),
            imageFade, passFading ? holes : null, bandWidths, LEVELS, shownMasks, squareOrigins, rings.across(), joinBand);
        GL33.glQueryCounter(timerEnd[timer], GL33.GL_TIMESTAMP);
        timerMesh[timer] = program.drewMesh();
        issueNanos[timerMesh[timer] ? 1 : 0] += System.nanoTime() - issued;
        issueSamples[timerMesh[timer] ? 1 : 0]++;
        forwardDrawn = true;
        forwardInWriter = inWriter;
        if (WriterAudit.ENABLED) {
            fogAtForward = fogState();
        }
    }

    /**
     * Near terrain's call at its translucent pass, with its water set bound (see
     * {@link TerrainHook#addWaterWriter}): this pass's water layer, written into the set unblended and by depth,
     * a 256th under the game's surface. Only in a pass whose Mixin's place found the set in use and had
     * something to draw.
     */
    private void writeWater() {
        if (!waterDue || failed) {
            return;
        }
        waterDue = false;
        DriverMessageAccess.enter("distant water");
        try {
            program.layers(DistantProgram.WATER_INTO_SET);
            int timer = waterTimer();
            lastDraws += program.draw(draws, arena, materials, modelView, projection, nearBox,
                passDaylight, cover,
                (float) (cover.firstBlockX() - view.originX()), (float) (cover.firstBlockZ() - view.originZ()),
                imageFade, passFading ? holes : null, bandWidths, LEVELS, shownMasks, squareOrigins, rings.across(),
                joinBand);
            GL33.glQueryCounter(waterEnd[timer], GL33.GL_TIMESTAMP);
        } catch (RuntimeException failure) {
            DistantHook.sampling(false);
            unsettle();
            failed = true;
            Quadrature.LOGGER.error("Distant terrain failed and is off for the rest of this run.", failure);
        } finally {
            program.layers(DistantProgram.OPAQUE);
            DriverMessageAccess.leave();
        }
    }

    /** The game's fog as the driver holds it, for the log: the forward step takes its mode from here. */
    private static String fogState() {
        return String.format("%s, mode 0x%x, %.1f to %.1f", GL11.glIsEnabled(GL11.GL_FOG) ? "on" : "off",
            GL11.glGetInteger(GL11.GL_FOG_MODE), GL11.glGetFloat(GL11.GL_FOG_START), GL11.glGetFloat(GL11.GL_FOG_END));
    }

    /** One world pass: takes finished tiles, asks for more, and draws. */
    void frame(float partialTicks) {
        if (failed) {
            return;
        }
        try {
            long started = System.nanoTime();
            run(partialTicks);
            cpuNanos += System.nanoTime() - started;
            cpuSamples++;
        } catch (RuntimeException failure) {
            DistantHook.sampling(false);
            unsettle();
            // A shader that does not compile, a driver refusal: distant terrain stops, the game goes on.
            failed = true;
            Quadrature.LOGGER.error("Distant terrain failed and is off for the rest of this run.", failure);
        }
    }

    private void run(float partialTicks) {
        boolean ready = prepare(partialTicks);
        // The next pass prepares anew, whichever place it reaches first.
        prepared = false;
        if (!ready) {
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        Entity viewer = minecraft.getRenderViewEntity();
        boolean captured = passCaptured;
        boolean fading = passFading;
        if (WriterAudit.ENABLED) {
            fogHere = fogState();
        }
        if (draws.commandCount() > 0) {
            DriverMessageAccess.enter("distant terrain");
            if (!forwardDrawn) {
                // No writer's call in this pass: the shaded path is off, or near terrain made no targets.
                drawForward(false);
            }
            cc.orthrus.quadrature.terrain.TerrainHook.probeAfter("distant terrain");
            // The targets, where there are any, were written before this place, in the writer's call.
            DistantHook.shaded(DistantSettings.SHADED && wrote);
            if (TerrainHook.writesWaterSet()) {
                // Water waits for near terrain's translucent pass, which comes after the shading stage on
                // the shaded path, and is written into the water set there with near water.
                waterDue = true;
            } else {
                // No water set: water is blended over what is drawn here, out of the depth, so that what is
                // under it stays the bed for whatever reads the depth afterwards.
                program.layers(DistantProgram.WATER_FORWARD);
                int timer = waterTimer();
                lastDraws += program.draw(draws, arena, materials, modelView, projection, nearBox,
                    passDaylight, cover,
                    (float) (cover.firstBlockX() - view.originX()), (float) (cover.firstBlockZ() - view.originZ()),
                    imageFade, fading ? holes : null, bandWidths, LEVELS, shownMasks, squareOrigins, rings.across(),
                    joinBand);
                GL33.glQueryCounter(waterEnd[timer], GL33.GL_TIMESTAMP);
                program.layers(DistantProgram.OPAQUE);
            }
            if (captured && DistantSettings.SHADED_IMAGES && DistantHook.shaded()) {
                TargetImages.write(TerrainHook.shadingTargets(), travel.lastName());
            }
            DriverMessageAccess.leave();
        } else if (!forwardDrawn) {
            lastDraws = 0;
        }
        lastFaces = draws.faces();
        arena.endFrame(frame);
        settle(viewer);
        if (captured) {
            // Beside a travel capture: what was stored and covered when its frame was drawn.
            Quadrature.LOGGER.info(summary());
        }
        if (LOG && System.nanoTime() - lastLogNanos > LOG_INTERVAL_NANOS) {
            lastLogNanos = System.nanoTime();
            Quadrature.LOGGER.info(summary());
        }
    }

    /**
     * Keeps to the attached world and its terrain preview. A new world, or a preview that came or
     * went, lets every tile go and refuses whatever is still being built.
     *
     * @return whether there is a preview to sample
     */
    private boolean follow() {
        ICubicTerrainPreview now = source.attached() ? source.terrainPreview() : null;
        long identity = source.attached() ? source.worldIdentity() : -1;
        if (now == preview && identity == worldIdentity) {
            return preview != null;
        }
        forget();
        if (identity != worldIdentity) {
            worldNanos = System.nanoTime();
        }
        worldIdentity = identity;
        preview = now;
        previewNanos = System.nanoTime();
        if (now == null) {
            return false;
        }
        int floor = source.minCubeY() * 16;
        int ceiling = source.maxCubeY() * 16;
        if (ceiling - floor > FaceRecord.MAXIMUM_HEIGHT) {
            Quadrature.LOGGER.error("Distant terrain: the world is {} blocks tall and a tile holds {}; it stays off "
                + "in this world.", ceiling - floor, FaceRecord.MAXIMUM_HEIGHT);
            preview = null;
            return false;
        }
        if (workers == null || floor != floorY || ceiling != ceilingY) {
            floorY = floor;
            ceilingY = ceiling;
            // Tasks of an earlier set finish what they hold; their results are refused.
            workers = new DistantWorkers(materials, floor, ceiling, source.previewWork());
            if (workers.governed()) {
                Quadrature.LOGGER.info("Distant terrain: tiles are built on Cubature's client preview pool, {} threads, "
                    + "{} at once to start.", workers.threads(), workers.running());
            } else {
                Quadrature.LOGGER.warn("Distant terrain: the cube source has no client preview pool; tiles are built on "
                    + "{} threads of distant terrain's own (-Dquadrature.distant.threads).", workers.threads());
            }
        }
        store = DistantStore.open(Minecraft.getMinecraft().world, floor, ceiling, materials);
        Quadrature.LOGGER.info("Distant terrain: sampling the terrain preview of world {}, levels {} to {}, {} ms after "
            + "the world's first frame.", identity, floor, ceiling, (previewNanos - worldNanos) / 1_000_000);
        return true;
    }

    private void forget() {
        for (LongIterator it = inFlight.keySet().iterator(); it.hasNext();) {
            if (workers != null) {
                workers.abandon(it.nextLong());
            } else {
                it.nextLong();
            }
        }
        inFlight.clear();
        store = null;
        checkKey = -1;
        storeCheck = STORE_UNCHECKED;
        tilesFromStore = 0;
        storeReadNanos = 0;
        tilesSampled = 0;
        firstPictureTold = false;
        wholeTold = false;
        travel.forget();
        registerWriter(false);
        joinPasses = 0;
        joinRead = 0;
        joinOrigins = 0;
        joinApart = 0;
        schedule.reset();
        release();
        meetStale = true;
        overlay.reset();
        overlayRebuilding.clear();
        farStamp = Long.MIN_VALUE;
        farScan = true;
        selectedX = Long.MIN_VALUE;
        selectedZ = Long.MIN_VALUE;
    }

    /**
     * The world was left with none in its place: the menu, or a connection the server closed. Every
     * tile is let go and the arena's pages are deleted now. A world replaced by another, as a change
     * of dimension does, is followed at that world's first pass instead ({@link #follow}), which lets
     * the tiles go and keeps the pages for the new world's tiles (one with no preview is {@link
     * #withoutPreview}'s); with no world there is no pass to do it, so the client tick asks for this. Does nothing while no world is followed and nothing is held.
     */
    void left() {
        if (worldIdentity == -1 && preview == null && arena.pages() == 0) {
            return;
        }
        letGo("the world was left");
    }

    /**
     * A world is open and the cube source offers no terrain preview for it: another dimension, a
     * server that withholds its seed, or a preview not built yet. Nothing is stored until one comes,
     * so every tile goes and the arena's pages with them, from the client tick, whether or not a world
     * pass runs. Does nothing while a preview is offered or nothing is held.
     */
    void withoutPreview() {
        if (source.attached() && source.terrainPreview() != null || arena.pages() == 0 && residents.isEmpty()) {
            return;
        }
        letGo("no terrain preview is offered for this world");
        worldIdentity = source.attached() ? source.worldIdentity() : -1;
    }

    private void letGo(String why) {
        int held = residents.size();
        int building = inFlight.size();
        int pages = arena.pages();
        long used = arena.usedBytes();
        forget();
        worldIdentity = -1;
        preview = null;
        arena.dispose();
        DistantHook.sampling(false);
        unsettle();
        Quadrature.LOGGER.info(String.format("Distant terrain: %s: %d tiles let go (%.1f MiB), %d on their way "
            + "withdrawn, %d arena pages deleted; %d tiles held now, arena %.1f MiB.", why, held, used / 1048576.0,
            building, pages, residents.size(), arena.capacityBytes() / 1048576.0));
    }

    private void fillView(Entity viewer, float partialTicks, Minecraft minecraft) {
        // As near terrain takes it: the world is drawn from the viewer's interpolated position, and
        // the matrices are the ones the driver holds for the world.
        double x = viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks;
        double y = viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks;
        double z = viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks;
        View main = TerrainHook.active() ? TerrainHook.mainView() : null;
        if (main != null) {
            // Near terrain's view of this frame, read when its first opaque layer began: the same
            // matrices and origin by construction, and the only ones promised where near terrain
            // calls the writer.
            System.arraycopy(main.modelView(), 0, modelView, 0, 16);
            System.arraycopy(main.projection(), 0, projection, 0, 16);
            x = main.originX();
            y = main.originY();
            z = main.originZ();
        } else {
            GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, modelView);
            GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, projection);
        }
        boolean reversed = DepthCalls.active();
        if (!reversed && !depthWarned) {
            depthWarned = true;
            Quadrature.LOGGER.warn("Distant terrain is drawn without reversed depth: an integer depth buffer cannot "
                + "tell distant faces apart, and they will flicker. Set -Dquadrature.reversedDepth=true.");
        }
        view.set(View.Purpose.MAIN, reversed ? View.Depth.REVERSED : View.Depth.CONVENTIONAL, x, y, z, x,
            y + viewer.getEyeHeight(), z, modelView, projection, minecraft.gameSettings.renderDistanceChunks,
            CubicChunksConfig.verticalCubeLoadDistance, true);
    }

    /**
     * Whether the viewer's place is whole, for the travel capture. Of the cube source this asks
     * {@code settled(20)}: no cube arrived, left or changed, the held box did not change and no
     * client light work was left queued for 20 client ticks, and the server has said it sent
     * every cube of the held box, where it states one. That speaks of cubes only, so the tiles
     * are counted here.
     */
    private boolean whole(Entity viewer) {
        int wanted = 0;
        int stored = 0;
        for (int level = 0; level < LEVELS; level++) {
            schedule.count(level, levelCount);
            wanted += levelCount[0];
            stored += levelCount[1];
        }
        return Travel.whole(source.settled(20), source.heldBox(), (int) Math.floor(viewer.posX / 16),
            (int) Math.floor(viewer.posY / 16), (int) Math.floor(viewer.posZ / 16), wanted, stored - heldBack,
            schedule.building());
    }

    /**
     * Whether the picture of this pass is the place's own and stays so while the viewer does: every
     * tile the selection wants that can arrive is stored (a failed or spared tile will not), none is
     * being built, none kept past the rings still waits for its replacement, the last tile stored
     * has faded in, near terrain has meshed every cube it holds, and the cube source calls its view
     * settled ({@code settled(20)}) for a held box around the viewer, so the box near terrain fills
     * and distant terrain leaves out is whole. Counted in passes in a row and published through the
     * hook, for a capture that is to repeat.
     */
    private void settle(Entity viewer) {
        waitingTiles = schedule.waiting();
        buildingTiles = schedule.building();
        keptTiles = schedule.leaving();
        fadingTiles = frame - lastMetFrame + 1 < DistantSettings.ARRIVAL_FRAMES;
        TerrainHook.Probes near = TerrainHook.probes();
        nearWaiting = near == null ? 0 : near.waiting();
        cubesSettled = source.settled(20);
        boxHere = Travel.around(source.heldBox(), (int) Math.floor(viewer.posX / 16),
            (int) Math.floor(viewer.posY / 16), (int) Math.floor(viewer.posZ / 16));
        overlayWaiting = overlay.pending(schedule::wanted, key -> residents.containsKey(key) && schedule.drawn(key));
        boolean settled = waitingTiles == 0 && buildingTiles == 0 && keptTiles == 0 && heldBack == 0 && !fadingTiles
            && nearWaiting == 0 && cubesSettled && boxHere && overlayWaiting == 0;
        settledPasses = settled ? settledPasses + 1 : 0;
        DistantHook.settledPasses(settledPasses);
    }

    /** A pass that draws nothing is not settled. */
    private void unsettle() {
        settledPasses = 0;
        DistantHook.settledPasses(0);
    }

    /** What was still on its way to the picture in the last pass, as one line's part. */
    String unsettled() {
        if (failed) {
            return "distant terrain failed";
        }
        if (preview == null) {
            return "distant terrain has no terrain preview to draw from";
        }
        return String.format("tiles still to come %d, being built %d, kept past the rings %d, held back %d, fading in %s, overlay "
                + "patches to come %d; near terrain cubes waiting %d; cube source %s, held box %s; settled for %d passes",
            waitingTiles, buildingTiles, keptTiles, heldBack, fadingTiles ? "yes" : "no", overlayWaiting, nearWaiting, cubesSettled ? "settled" : "not settled",
            boxHere ? "around the viewer" : "elsewhere", settledPasses);
    }

    /** Tasks that ended without a tile: abandoned, withdrawn or failed. */
    private void takeEnded() {
        for (DistantWorkers.Ended end = workers.takeEnded(); end != null; end = workers.takeEnded()) {
            if (inFlight.get(end.key) == end.ticket) {
                inFlight.remove(end.key);
            }
            workers.settled(end.key, end.ticket);
            overlayRebuilding.remove(end.key);
            if (end.key == checkKey && schedule.ticket(end.key) == end.ticket) {
                // The check's tile did not come: another is checked.
                checkKey = -1;
                storeCheck = STORE_UNCHECKED;
            }
            // An abandoned tile that is wanted again by now goes back in the queue; a failed one does not.
            schedule.failed(end.key, end.ticket, end.withdrawn);
            if (end.withdrawn) {
                tilesAbandoned++;
            } else {
                tilesFailed++;
            }
        }
    }

    /** Stores finished tiles, until the frame's time for it is spent. */
    private void takeBuilt() {
        long started = System.nanoTime();
        long spent = 0;
        while (spent < PLACE_BUDGET_NANOS) {
            BuiltTile tile = workers.takeBuilt();
            if (tile == null) {
                break;
            }
            long key = tile.key();
            long ticket = tile.ticket();
            if (inFlight.get(key) == ticket) {
                inFlight.remove(key);
            }
            workers.settled(key, ticket);
            tilesBuilt++;
            if (tile.fromStore()) {
                tilesFromStore++;
                storeReadNanos += tile.sampleNanos();
            } else {
                tilesSampled++;
                sampleNanos += tile.sampleNanos();
            }
            meshNanos += tile.meshNanos();
            if (tile.clusters() > 0) {
                boundsNanos += tile.boundsNanos();
                tilesBounded++;
            }
            if (schedule.built(key, ticket)) {
                Resident old = residents.get(key);
                if (key == checkKey && !tile.fromStore()) {
                    checkKey = -1;
                    if (!checkStore(key, old, tile)) {
                        workers.recycle(tile);
                        break;
                    }
                }
                long block = arena.place(tile);
                if (block < 0) {
                    // The arena is full: the tile is left out until it leaves the rings and returns.
                    // One stored already stays as it was.
                    schedule.failed(key, ticket, false);
                    tilesRefused++;
                } else {
                    Resident resident = new Resident();
                    resident.block = block;
                    resident.bytes = tile.bytes();
                    resident.page = DistantArena.page(block);
                    resident.firstFace = (int) (arena.offset(block) / FaceRecord.BYTES);
                    resident.tintWord = (int) ((arena.offset(block) + (long) tile.faces() * FaceRecord.BYTES) / 4);
                    resident.faces = tile.faces();
                    resident.clusters = tile.clusters();
                    resident.boundsWord = (int) ((arena.offset(block) + (long) tile.faces() * FaceRecord.BYTES
                        + BuiltTile.TINT_BYTES) / 4);
                    resident.minimumY = tile.minimumY();
                    resident.maximumY = tile.maximumY();
                    resident.lowestGround = tile.lowestGround();
                    resident.runs = tile.runs();
                    resident.fromStore = tile.fromStore();
                    for (int group = 0; group < TileMesh.GROUPS; group++) {
                        resident.groupOffset[group] = tile.groupOffset(group);
                        resident.groupCount[group] = tile.groupCount(group);
                        resident.firstCluster[group] = tile.firstCluster(group);
                    }
                    if (old != null) {
                        // Built again: the new mesh takes the old one's place, which has faded in already.
                        resident.placedFrame = old.placedFrame;
                        resident.metFrame = old.metFrame;
                        arena.free(old.block, old.bytes, frame);
                    } else {
                        resident.placedFrame = frame;
                        lastPlacedFrame = frame;
                    }
                    residents.put(key, resident);
                    schedule.placed(key);
                    meetStale = true;
                    tilesPlaced++;
                    overlayShown(key, tile, old != null);
                    // The check compares a tile without edits with the preview sampled again.
                    if (tile.fromStore() && storeCheck == STORE_UNCHECKED && TileKey.level(key) == 0
                        && tile.overlayVersion() == 0 && schedule.rebuild(key)) {
                        // The first finest tile read from disk is sampled again, to check the store.
                        checkKey = key;
                        storeCheck = STORE_CHECKING;
                    }
                }
            } else {
                tilesAbandoned++;
            }
            workers.recycle(tile);
            spent = System.nanoTime() - started;
        }
        placeNanos += spent;
        mostPlaceNanos = Math.max(mostPlaceNanos, spent);
    }

    /**
     * Compares a tile sampled again with the copy the store gave. Where they differ the store does
     * not hold this preview's tiles: every file of the world is made stale, and every tile is let go
     * and built again from the preview.
     *
     * @return whether the tile may be stored; false once everything was let go
     */
    private boolean checkStore(long key, Resident stored, BuiltTile fresh) {
        if (stored == null || stored.runs == null || fresh.runs() == null) {
            storeCheck = STORE_UNCHECKED;
            return true;
        }
        int differing = stored.runs.columnsDiffering(fresh.runs());
        if (differing == 0) {
            storeCheck = STORE_AGREES;
            Quadrature.LOGGER.info("Distant terrain: the tile store agrees with the preview: tile level 0 at {}, {} "
                + "sampled again holds the runs read from disk.", TileKey.x(key), TileKey.z(key));
            return true;
        }
        Quadrature.LOGGER.warn("Distant terrain: the tile store does not hold this preview's tiles: tile level 0 at {}, "
            + "{} sampled again differs from its copy on disk in {} of {} columns. Every file of {} is stale; every tile "
            + "is built again from the preview.", TileKey.x(key), TileKey.z(key), differing, RunTile.COLUMNS,
            store.label());
        DistantStore distrusted = store;
        workers.submit(distrusted.distrust());
        forget();
        store = distrusted;
        storeCheck = STORE_DIFFERS;
        release();
        return false;
    }

    /** A tile is stored with the patch its runs hold; a stored tile built again for a patch is counted. */
    private void overlayShown(long key, BuiltTile tile, boolean again) {
        long version = tile.overlayVersion();
        overlay.shown(key, version);
        if (overlayRebuilding.remove(key)) {
            overlayRebuilt++;
        }
        if (version > 0) {
            overlayDrawn++;
            if (DistantSettings.OVERLAY_LOG) {
                Quadrature.LOGGER.info("Distant overlay: tile level {} at {} {} drawn with patch v{} ({}{}, {} ms to {}, "
                        + "meshed {} ms) at {} (epoch ms)", TileKey.level(key), TileKey.x(key), TileKey.z(key), version,
                    again ? "built again" : "built", tile.fromStore() ? ", from the store" : "",
                    String.format("%.1f", tile.sampleNanos() / 1e6), tile.fromStore() ? "read" : "sample or merge",
                    String.format("%.1f", tile.meshNanos() / 1e6), System.currentTimeMillis());
            }
        }
    }

    /**
     * Once a pass, the overlay of edits (DISTANT 25): states the square the rings draw to the server's far view; reads
     * the index's versions for the selection when they or the selection moved; takes the patches that arrived (one for
     * a tile no longer wanted is dropped); asks for the next ones, nearest first within the budget; and has a stored
     * tile drawn with an older patch than the one held built again, four a pass, the schedule's version moved to the
     * patch's. A tile not stored yet takes the index's version at once, so that its first build reads a file of the
     * store written for it.
     */
    private void overlayFrame() {
        IFarView far = DistantSettings.OVERLAY ? source.farView() : null;
        if (far == null || !far.offered()) {
            if (overlayOffered) {
                overlayOffered = false;
                overlay.reset();
                overlayRebuilding.clear();
                farStamp = Long.MIN_VALUE;
            }
            return;
        }
        if (!overlayOffered) {
            overlayOffered = true;
            farScan = true;
            Quadrature.LOGGER.info("Distant terrain: the server offers the overlay of edits; patches are asked for "
                + "{} a second at most, {} at once.", DistantSettings.OVERLAY_PER_SECOND, DistantSettings.OVERLAY_AT_ONCE);
        }
        far.interest((int) ringsCameraX, (int) ringsCameraZ, (int) Math.min(Integer.MAX_VALUE, Math.max(0, drawnTo)));
        if (far.stamp() != farStamp || farScan) {
            farStamp = far.stamp();
            farScan = false;
            for (int i = 0; i < rings.count(); i++) {
                long key = rings.tile(i);
                long version = far.editVersion(TileKey.level(key), TileKey.x(key), TileKey.z(key));
                overlay.indexed(key, version);
                if (version > schedule.version(key) && !schedule.drawn(key) && !inFlight.containsKey(key)) {
                    schedule.changed(key, version);
                }
            }
        }
        for (FarPatch patch = far.poll(); patch != null; patch = far.poll()) {
            if (patch.level() >= LEVELS) {
                continue;
            }
            long key = TileKey.of(patch.level(), patch.tileX(), patch.tileZ());
            boolean kept = overlay.arrived(key, patch.version(), patch, schedule.wanted(key));
            if (DistantSettings.OVERLAY_LOG) {
                Quadrature.LOGGER.info("Distant overlay: patch of tile level {} at {} {} v{}, {} cells, {} at {} (epoch ms)",
                    patch.level(), patch.tileX(), patch.tileZ(), patch.version(), patch.cells(),
                    kept ? "kept" : "dropped", System.currentTimeMillis());
            }
        }
        int asked = overlay.ask(schedule::wanted, view.originX(), view.originZ(), System.nanoTime(), overlayAsk);
        for (int i = 0; i < asked; i++) {
            long key = overlayAsk[i];
            far.request(TileKey.level(key), TileKey.x(key), TileKey.z(key));
        }
        overlayRoom = 4;
        overlay.stale(key -> {
            if (overlayRoom <= 0 || !residents.containsKey(key) || !schedule.drawn(key) || inFlight.containsKey(key)
                || overlayRebuilding.contains(key)) {
                return;
            }
            long held = overlay.held(key);
            boolean queued = held > schedule.version(key) ? schedule.changed(key, held) : schedule.rebuild(key);
            if (queued) {
                overlayRebuilding.add(key);
                overlayRoom--;
            }
        });
    }

    /** Selects the rings again once the camera has moved far enough, and abandons what left them. */
    private void select() {
        long x = Math.floorDiv((long) Math.floor(view.originX()), RESELECT_BLOCKS);
        long z = Math.floorDiv((long) Math.floor(view.originZ()), RESELECT_BLOCKS);
        if (x == selectedX && z == selectedZ) {
            return;
        }
        selectedX = x;
        selectedZ = z;
        long cameraX = (long) Math.floor(view.originX());
        long cameraZ = (long) Math.floor(view.originZ());
        ringsCameraX = cameraX;
        ringsCameraZ = cameraZ;
        if (WORLD_HALF > 0) {
            rings.select(cameraX, cameraZ, -WORLD_HALF, -WORLD_HALF, WORLD_HALF, WORLD_HALF);
            drawnTo = rings.drawnTo(cameraX, cameraZ, -WORLD_HALF, -WORLD_HALF, WORLD_HALF, WORLD_HALF);
        } else {
            rings.select(cameraX, cameraZ);
            drawnTo = rings.drawnTo();
        }
        schedule.want(rings);
        meetStale = true;
        farScan = true;
        for (LongIterator it = inFlight.keySet().iterator(); it.hasNext();) {
            long key = it.nextLong();
            if (!schedule.wanted(key)) {
                workers.abandon(key);
            }
        }
        if (checkKey != -1 && !schedule.wanted(checkKey)) {
            checkKey = -1;
            storeCheck = STORE_UNCHECKED;
        }
    }

    /** How far the nearest side of the outermost selected level's square is from the viewer ({@link FarEdge}). */
    private float nearestEdge() {
        int level = LEVELS - 1;
        if (WORLD_HALF > 0) {
            level = rings.coarsestNeeded(ringsCameraX, ringsCameraZ, -WORLD_HALF, -WORLD_HALF, WORLD_HALF, WORLD_HALF);
        }
        long side = TileKey.side(level);
        long minX = rings.squareX(level) * side;
        long minZ = rings.squareZ(level) * side;
        long maxX = minX + rings.across() * side;
        long maxZ = minZ + rings.across() * side;
        return WORLD_HALF > 0
            ? FarEdge.distance(view.originX(), view.originZ(), minX, minZ, maxX, maxZ, -WORLD_HALF, -WORLD_HALF,
                WORLD_HALF, WORLD_HALF)
            : FarEdge.distance(view.originX(), view.originZ(), minX, minZ, maxX, maxZ);
    }

    /** Gives back the arena blocks of tiles that left every ring and whose ground is covered again. */
    private void release() {
        // A kept tile goes only once the tiles over its ground are shown, not merely stored: one
        // held back for the ground beside it leaves the kept tile to draw its place.
        ArrayList<Long> released = schedule.takeReleased(this::shown);
        if (!released.isEmpty()) {
            meetStale = true;
        }
        for (int i = 0; i < released.size(); i++) {
            long key = released.get(i).longValue();
            Resident resident = residents.remove(key);
            if (resident != null) {
                arena.free(resident.block, resident.bytes, frame);
                tilesEvicted++;
            }
            overlay.forget(key);
            overlayRebuilding.remove(key);
        }
        released.clear();
    }

    /**
     * Tells the log, once a world, when its first distant picture was drawn and when every tile the
     * selection wants was stored, from the world's attaching and from its preview's arrival, and how
     * many of those tiles came from disk.
     */
    private void arrival() {
        long now = System.nanoTime();
        if (!firstPictureTold && lastTilesDrawn > 0) {
            firstPictureTold = true;
            Quadrature.LOGGER.info("Distant terrain: arrival: the first picture, {} tiles drawn, {} ms after the world's "
                    + "first frame and {} ms after its preview was found; {} tiles read from disk, {} sampled so far.",
                lastTilesDrawn, (now - worldNanos) / 1_000_000, (now - previewNanos) / 1_000_000, tilesFromStore,
                tilesSampled);
        }
        if (!wholeTold) {
            int wanted = 0;
            int stored = 0;
            for (int level = 0; level < LEVELS; level++) {
                schedule.count(level, levelCount);
                wanted += levelCount[0];
                stored += levelCount[1];
            }
            if (wanted > 0 && wanted == stored) {
                wholeTold = true;
                Quadrature.LOGGER.info("Distant terrain: arrival: all {} tiles the selection wants are stored, {} ms after "
                        + "the world's first frame and {} ms after its preview was found; {} tiles read from disk, {} "
                        + "sampled.", wanted, (now - worldNanos) / 1_000_000, (now - previewNanos) / 1_000_000,
                    tilesFromStore, tilesSampled);
            }
        }
    }

    /**
     * Why no distant terrain can show in this pass, or null where it may: the eye is buried, with the
     * ground of every tile over the box above it ({@link GroundOver}), or near terrain draws everything
     * the view can see ({@link SearchEdge#enclosed}). Not asked while near terrain fades out over a
     * band, where it gives up pixels to distant terrain, nor in the box view, which shows what the box
     * holds.
     */
    private String enclosure(float[] band, double eyeX, double eyeY, double eyeZ) {
        if (!DistantSettings.ENCLOSED || band != null || DistantSettings.DEBUG == DistantSettings.DEBUG_BOX) {
            return null;
        }
        SearchEdge edge = TerrainHook.searchEdge();
        if (edge != null && edge.enclosed()) {
            return "near terrain draws all the view can see";
        }
        groundOver.begin(boxBlocks);
        for (Long2ObjectOpenHashMap.Entry<Resident> entry : residents.long2ObjectEntrySet()) {
            if (schedule.drawn(entry.getLongKey())
                && !groundOver.tile(entry.getLongKey(), entry.getValue().lowestGround)) {
                return null;
            }
        }
        return groundOver.buries(eyeX, eyeY, eyeZ) ? "the ground of every tile over the box lies above it" : null;
    }

    /** Writes the frame's records and commands: the stored tiles the view can see, less what is near. */
    private void list() {
        // What near terrain covers. With its coverage map (-Dquadrature.coverage=true): the chunk
        // columns whose surface it has meshed, so ground it has not reached yet stays distant
        // terrain's and gives way column by column. Without: the box of cubes it meshes, which is
        // the cubes the server keeps sent less their outer shell, by the cube source's held box
        // or, from a server that states none, by the view distances. Either way only over the
        // heights its cubes span.
        CoverageMap map = TerrainHook.coverage();
        covered = cover.update(map) ? map : null;
        int firstCubeX = covered == null ? 0 : (int) (cover.firstBlockX() >> 4);
        int firstCubeZ = covered == null ? 0 : (int) (cover.firstBlockZ() >> 4);
        // Images fade outside what near terrain reaches, whatever the view distance.
        int loaded = NearCover.box(source.heldBox(), view.originCubeX(), view.originCubeY(), view.originCubeZ(),
            view.across(), view.upward(), boxBlocks);
        imageFade = NearCover.imageFade(DistantSettings.DETAIL_START, DistantSettings.DETAIL_END,
            (NearCover.meshedReach(loaded) + 1) * 16f, REACH);
        long boxMinX = boxBlocks[0];
        long boxMinY = boxBlocks[1];
        long boxMinZ = boxBlocks[2];
        long boxMaxX = boxBlocks[3];
        long boxMaxY = boxBlocks[4];
        long boxMaxZ = boxBlocks[5];
        nearBox[0] = (float) (boxMinX - view.originX());
        nearBox[1] = (float) (boxMinY - view.originY());
        nearBox[2] = (float) (boxMinZ - view.originZ());
        nearBox[3] = (float) (boxMaxX - view.originX());
        nearBox[4] = (float) (boxMaxY - view.originY());
        nearBox[5] = (float) (boxMaxZ - view.originZ());
        double eyeX = view.originX();
        double eyeY = view.originY() + Minecraft.getMinecraft().getRenderViewEntity().getEyeHeight();
        double eyeZ = view.originZ();
        cover.heights(view.originY(), covered == null ? Double.POSITIVE_INFINITY : TerrainHook.eyeLimit(eyeX, eyeY, eyeZ));
        float[] band = DistantHook.joinBand();
        joinPasses++;
        if (band == null) {
            joinBand = null;
        } else {
            joinRead++;
            // The band, and where its distance is measured from, from the view's origin.
            double[] origin = DistantHook.joinOrigin();
            joinX = origin == null ? view.originX() : origin[0];
            joinZ = origin == null ? view.originZ() : origin[2];
            joinValues[0] = band[0];
            joinValues[1] = band[1];
            joinValues[2] = (float) (joinX - view.originX());
            joinValues[3] = (float) (joinZ - view.originZ());
            if (origin != null) {
                joinOrigins++;
                joinApart = Math.max(joinApart, Math.max(Math.abs(joinX - view.originX()), Math.abs(joinZ - view.originZ())));
            }
            joinBand = joinValues;
        }
        // Where near terrain draws everything the view can see, or the eye is buried, no tile is drawn:
        // the loop only sees to the fill tiles that are of no use any more.
        enclosure = enclosure(band, eyeX, eyeY, eyeZ);
        draws.begin(arena.pages());
        int drawn = 0;
        int inBox = 0;
        for (Long2ObjectOpenHashMap.Entry<Resident> entry : residents.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            Resident tile = entry.getValue();
            if (tile.faces == 0 || !schedule.drawn(key)) {
                continue;
            }
            // A tile that does not meet the ground beside it is not drawn: the tile under it draws its place.
            if (!schedule.kept(key) && tile.metFrame == NOT_MET) {
                continue;
            }
            // Of two tiles kept past their ring over one place, the coarser draws.
            if (DistantSettings.FILL && schedule.kept(key) && arrival.keptHidden(key)) {
                continue;
            }
            // A fill tile all of whose ground finer tiles draw is of no use: it is let go below.
            if (DistantSettings.FILL && !schedule.kept(key) && arrival.spare(key)) {
                spared.add(key);
                continue;
            }
            if (enclosure != null) {
                continue;
            }
            long tileSide = TileKey.side(TileKey.level(key));
            boolean hidden = covered == null
                ? TileCulling.inside(key, tile.minimumY, tile.maximumY, boxMinX, boxMinY, boxMinZ, boxMaxX, boxMaxY,
                    boxMaxZ)
                : tile.minimumY >= boxMinY && tile.maximumY <= boxMaxY && NearCover.covered(covered.states(),
                    covered.side(), firstCubeX, firstCubeZ, TileKey.originX(key), TileKey.originZ(key),
                    TileKey.originX(key) + tileSide, TileKey.originZ(key) + tileSide);
            // With the join's fade, a tile near terrain covers is still drawn where it reaches the
            // band: there it shows in the pixels near terrain gives up.
            if (hidden && joinBand != null && !NearCover.beforeJoin(TileKey.originX(key), TileKey.originZ(key),
                    TileKey.originX(key) + tileSide, TileKey.originZ(key) + tileSide, joinX, joinZ,
                    joinBand[0])) {
                hidden = false;
            }
            if (hidden) {
                // The box view draws the tiles the box holds too: their faces are what it shows.
                if (DistantSettings.DEBUG != DistantSettings.DEBUG_BOX) {
                    continue;
                }
                inBox++;
            }
            long side = TileKey.side(TileKey.level(key));
            long originX = TileKey.originX(key);
            long originZ = TileKey.originZ(key);
            if (!view.boxVisible(originX, tile.minimumY, originZ, originX + side, tile.maximumY, originZ + side)) {
                continue;
            }
            int facing = TileCulling.facing(key, tile.minimumY, tile.maximumY, eyeX, eyeY, eyeZ);
            // A tile kept past its ring is drawn whole; one that has just met its ground comes in over a few frames.
            float shows = schedule.kept(key) ? -1f : !DistantSettings.CROSSFADE ? 1f
                : Math.min(1f, (frame - tile.metFrame + 1) / (float) DistantSettings.ARRIVAL_FRAMES);
            int record = draws.record(originX - view.originX(), floorY - view.originY(), originZ - view.originZ(),
                TileKey.level(key), tile.tintWord, shows, 0);
            for (int layer = 0; layer < TileMesh.LAYERS; layer++) {
                for (int direction = 0; direction < FaceRecord.DIRECTIONS; direction++) {
                    if ((facing & 1 << direction) != 0) {
                        int group = TileMesh.group(layer, direction);
                        if (tile.clusters > 0) {
                            draws.add(TileDraws.drawLayer(layer), tile.page, tile.firstFace + tile.groupOffset[group],
                                tile.groupCount[group], record, direction,
                                tile.boundsWord + tile.firstCluster[group] * (ClusterBounds.BYTES / 4));
                        } else {
                            draws.add(TileDraws.drawLayer(layer), tile.page, tile.firstFace + tile.groupOffset[group],
                                tile.groupCount[group], record);
                        }
                    }
                }
            }
            // With leaves cut out and their far sides asked for, a crown's far side shows through the
            // texels its near side drops, as near terrain's leaves behind do: the mesher makes no face
            // between leaves. Only for level 0's tiles that reach where images are drawn; after the
            // near sides, which hide most of it by depth.
            if (passCut && DistantSettings.LEAVES_FAR_SIDES && TileKey.level(key) == 0
                && reachesImages(originX, originZ, side, eyeX, eyeZ, imageFade[1])) {
                for (int direction = 0; direction < FaceRecord.DIRECTIONS; direction++) {
                    if ((facing & 1 << direction) == 0) {
                        int group = TileMesh.group(TileMesh.CUTOUT, direction);
                        // Faces that turn away, drawn on purpose: the task stage is told no direction to test.
                        if (tile.clusters > 0) {
                            draws.add(TileDraws.drawLayer(TileMesh.CUTOUT), tile.page,
                                tile.firstFace + tile.groupOffset[group], tile.groupCount[group], record, 7,
                                tile.boundsWord + tile.firstCluster[group] * (ClusterBounds.BYTES / 4));
                        } else {
                            draws.add(TileDraws.drawLayer(TileMesh.CUTOUT), tile.page,
                                tile.firstFace + tile.groupOffset[group], tile.groupCount[group], record);
                        }
                    }
                }
            }
            drawn++;
        }
        draws.finish();
        // Fill tiles that have given all their ground up are let go: their storage is free again.
        for (int i = 0; i < spared.size(); i++) {
            long key = spared.getLong(i);
            Resident resident = residents.remove(key);
            if (resident != null) {
                schedule.retire(key);
                meetStale = true;
                arena.free(resident.block, resident.bytes, frame);
                tilesSpared++;
                // Built again, with the patch held, if its cover goes.
                overlay.shown(key, 0);
                overlayRebuilding.remove(key);
            }
        }
        spared.clear();
        lastTilesDrawn = drawn;
        lastTilesInBox = inBox;
    }

    /**
     * Draws the opaque layers into near terrain's targets for shading, where it made them in this
     * world pass: after its last cutout layer and before anything reads them. One piece, to be
     * handed to near terrain as a writer of its targets: it takes nothing but what the frame's
     * list already holds, binds the targets itself, sets every switch it depends on (the depth
     * test nearer-or-equal with depth written, no alpha test, no blending; the draw turns
     * culling off), and leaves every binding and switch it touched as it found them
     * ({@link WriterState}). Nothing is cleared. {@link #wrote} says afterwards whether it drew.
     */
    private void writeTargets() {
        // Near terrain calls this in front of the Mixin's place: a pass begins here.
        prepared = false;
        Minecraft minecraft = Minecraft.getMinecraft();
        if (!prepare(minecraft.getRenderPartialTicks())) {
            return;
        }
        if (minecraft.world == null || draws.commandCount() == 0) {
            return;
        }
        ShadingTargets targets = TerrainHook.shadingTargets();
        long pass = TerrainHook.frame();
        // Near terrain's material table, brought up to date with the rows distant terrain's
        // materials asked for; 0 where own terrain is off or the targets are not drawn.
        int table = ShadedGate.draws(targets, pass) ? TerrainHook.materialsBuffer() : 0;
        boolean audited = writerAudit != null && writerAudit.due();
        if (audited) {
            writerAudit.before();
        }
        writerGuard.save(writerState);
        try {
            DriverMessageAccess.enter("distant terrain");
            // The forward layers, into the game's framebuffer as it is bound on entry.
            drawForward(true);
            if (table != 0) {
                // The same layers into the targets, which are this world pass's.
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, targets.framebuffer());
                GL11.glViewport(0, 0, targets.width(), targets.height());
                GL11.glEnable(GL11.GL_DEPTH_TEST);
                GL11.glDepthFunc(DepthCalls.active() ? GL11.GL_GEQUAL : GL11.GL_LEQUAL);
                GL11.glDepthMask(true);
                GL11.glDisable(GL11.GL_ALPHA_TEST);
                GL11.glDisable(GL11.GL_BLEND);
                lastShadedDraws = program.drawTargets(draws, arena, materials, modelView, projection, nearBox,
                    passDaylight, cover,
                    (float) (cover.firstBlockX() - view.originX()), (float) (cover.firstBlockZ() - view.originZ()),
                    imageFade, passFading ? holes : null, bandWidths, LEVELS, shownMasks, squareOrigins, rings.across(),
                    joinBand, table, (int) (pass & 0x7FFFFFFF));
                wrote = true;
            }
        } finally {
            DriverMessageAccess.leave();
            writerGuard.restore(writerState);
        }
        if (audited) {
            writerAudit.after();
        }
        if (!wrote) {
            return;
        }
        // How far the targets now hold terrain without an edge, for the stage's fade into the sky.
        TerrainHook.targetsEdge(DistantHook.nearestEdge());
    }

    /** Which tiles of each level's square are shown this frame, and where each square begins. */
    private void squares() {
        arrival.masks(shownMasks);
        for (int level = 0; level < LEVELS && level < 8; level++) {
            long side = TileKey.side(level);
            squareOrigins[level * 2] = (float) (rings.squareX(level) * side - view.originX());
            squareOrigins[level * 2 + 1] = (float) (rings.squareZ(level) * side - view.originZ());
        }
    }

    /** Where each level's hole lies this frame, as the last selection put it, and its band's width. */
    private void bands() {
        for (int level = 1; level < LEVELS && level < 8; level++) {
            long startX = rings.holeStart(level, ringsCameraX);
            long startZ = rings.holeStart(level, ringsCameraZ);
            long side = rings.holeSide(level);
            holes[level * 4] = (float) (startX - view.originX());
            holes[level * 4 + 1] = (float) (startZ - view.originZ());
            holes[level * 4 + 2] = (float) (startX + side - view.originX());
            holes[level * 4 + 3] = (float) (startZ + side - view.originZ());
            bandWidths[level] = TileKey.side(level);
        }
    }

    /** Whether a tile is stored, wanted by the present rings, meets the ground beside it, and is past its fading in. */
    private boolean shown(long key) {
        Resident tile = residents.get(key);
        return tile != null && schedule.drawn(key) && !schedule.kept(key) && tile.metFrame != NOT_MET
            && frame - tile.metFrame + 1 >= DistantSettings.ARRIVAL_FRAMES;
    }

    /**
     * Settles which stored, wanted tiles meet the ground beside them ({@link Meet}) when anything
     * it depends on has changed, and starts the fading in of each tile that has just met it. With
     * {@code quadrature.distant.meet=off} every such tile meets, as before the rule. Once a pass,
     * before the list.
     */
    private void settleMeet() {
        if (frame - lastMetFrame <= DistantSettings.ARRIVAL_FRAMES) {
            // A tile still fading in: what the release asks of shown tiles changes as it ends.
            schedule.shownChanged();
        }
        if (!meetStale) {
            return;
        }
        meetStale = false;
        schedule.shownChanged();
        int count = 0;
        int keptCount = 0;
        for (Long2ObjectOpenHashMap.Entry<Resident> entry : residents.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            if (!schedule.drawn(key)) {
                continue;
            }
            if (schedule.kept(key)) {
                if (keptCount == keptKeys.length) {
                    keptKeys = Arrays.copyOf(keptKeys, keptCount * 2);
                }
                keptKeys[keptCount++] = key;
            } else {
                if (count == meetKeys.length) {
                    meetKeys = Arrays.copyOf(meetKeys, count * 2);
                }
                meetKeys[count++] = key;
            }
        }
        meet.settle(meetKeys, count, keptKeys, keptCount, meetTiles, DistantSettings.MEET);
        heldBack = meet.heldBack();
        waitedTiles = meet.waited();
        stayedTiles = meet.stayedCount();
        int drawn = 0;
        for (int i = 0; i < count; i++) {
            long key = meetKeys[i];
            Resident tile = residents.get(key);
            if (meet.met(key)) {
                if (tile.metFrame == NOT_MET) {
                    tile.metFrame = frame;
                    lastMetFrame = frame;
                }
                meetKeys[drawn++] = key;
            } else {
                tile.metFrame = NOT_MET;
            }
        }
        exposedSides = meet.exposedSides(meetKeys, drawn, meetTiles);
        aloneSides = meet.aloneSides();
    }

    /**
     * With {@code quadrature.distant.popLog}: follows which level draws each place within 48 level 0 tiles of
     * the viewer since the last jump ({@link Cover#drawnLevel}), and on a pass that saves a travel capture logs
     * how many places were drawn coarser than they had already been since it, and of them how many finer again.
     */
    private void countPops(Entity viewer) {
        if (pops == null || TravelCapture.DELAYS.length == 0 || travel.jump() < 0) {
            return;
        }
        long cellX = Math.floorDiv((long) Math.floor(viewer.posX), 64L);
        long cellZ = Math.floorDiv((long) Math.floor(viewer.posZ), 64L);
        if (travel.jump() != popsJump) {
            popsJump = travel.jump();
            pops.reset(cellX, cellZ);
        }
        for (int z = 0; z < pops.side(); z++) {
            for (int x = 0; x < pops.side(); x++) {
                long placeX = pops.firstX() + x;
                long placeZ = pops.firstZ() + z;
                pops.observe(placeX, placeZ, arrival.drawnLevel(placeX, placeZ));
            }
        }
        if (passCaptured) {
            StringBuilder from = new StringBuilder();
            for (int level = 0; level < LEVELS; level++) {
                if (pops.coarsenedFrom(level) > 0) {
                    from.append(from.length() == 0 ? "" : ", ").append("level ").append(level).append(' ')
                        .append(pops.coarsenedFrom(level));
                }
            }
            Quadrature.LOGGER.info("Distant terrain: pops after jump {} at {} ms: {} places drawn, {} drawn coarser than "
                    + "they had been since the jump{}, {} of them finer again", popsJump, travel.sinceJumpMillis(),
                pops.sampled(), pops.coarsened(), from.length() == 0 ? "" : " (finest before: " + from + ")",
                pops.restored());
        }
    }

    /** Tells the log when the first level 0 tile was shown after a jump, and when every wanted one was. */
    private void tellFine() {
        if (TravelCapture.DELAYS.length == 0 || travel.jump() < 0) {
            return;
        }
        if (travel.jump() != fineJump) {
            fineJump = travel.jump();
            fineFirstTold = false;
            fineWholeTold = false;
        }
        if (fineWholeTold) {
            return;
        }
        schedule.count(0, levelCount);
        int shownFine = 0;
        for (Long2ObjectOpenHashMap.Entry<Resident> entry : residents.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            if (TileKey.level(key) == 0 && shown(key)) {
                shownFine++;
            }
        }
        long after = travel.sinceJumpMillis();
        if (!fineFirstTold && shownFine > 0) {
            fineFirstTold = true;
            Quadrature.LOGGER.info("Distant terrain: arrival: the first level 0 tile shown {} ms after jump {}", after,
                fineJump);
        }
        if (levelCount[0] > 0 && shownFine == levelCount[0]) {
            fineWholeTold = true;
            Quadrature.LOGGER.info("Distant terrain: arrival: all {} wanted level 0 tiles shown {} ms after jump {}",
                shownFine, after, fineJump);
        }
    }

    /** The level whose tile draws the viewer's place, and whether it is kept, for the log. */
    private String viewerDrawn() {
        Entity viewer = Minecraft.getMinecraft().getRenderViewEntity();
        if (viewer == null) {
            return "no viewer";
        }
        long x = (long) Math.floor(viewer.posX);
        long z = (long) Math.floor(viewer.posZ);
        for (int level = 0; level < LEVELS; level++) {
            if (shown(TileKey.containing(level, x, z))) {
                return "level " + level;
            }
        }
        for (int level = LEVELS - 1; level >= 0; level--) {
            long key = TileKey.containing(level, x, z);
            if (schedule.kept(key) && residents.containsKey(key)) {
                return "level " + level + ", kept";
            }
        }
        return "none";
    }

    private void readTimer(int timer) {
        if (!timersMade) {
            timersMade = true;
            for (int i = 0; i < TIMERS; i++) {
                timerStart[i] = GL15.glGenQueries();
                timerEnd[i] = GL15.glGenQueries();
                waterStart[i] = GL15.glGenQueries();
                waterEnd[i] = GL15.glGenQueries();
                // A query must be issued once before its result can be asked for.
                GL33.glQueryCounter(timerStart[i], GL33.GL_TIMESTAMP);
                GL33.glQueryCounter(timerEnd[i], GL33.GL_TIMESTAMP);
                GL33.glQueryCounter(waterStart[i], GL33.GL_TIMESTAMP);
                GL33.glQueryCounter(waterEnd[i], GL33.GL_TIMESTAMP);
            }
            return;
        }
        if (waterTimed[timer] && GL15.glGetQueryObjecti(waterEnd[timer], GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            long nanos = GL33.glGetQueryObjecti64(waterEnd[timer], GL15.GL_QUERY_RESULT)
                - GL33.glGetQueryObjecti64(waterStart[timer], GL15.GL_QUERY_RESULT);
            if (nanos >= 0) {
                waterNanos += nanos;
                waterSamples++;
            }
        }
        waterTimed[timer] = false;
        // The pair about to be reused was issued eight frames ago; its result is ready or is dropped.
        if (GL15.glGetQueryObjecti(timerEnd[timer], GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            long nanos = GL33.glGetQueryObjecti64(timerEnd[timer], GL15.GL_QUERY_RESULT)
                - GL33.glGetQueryObjecti64(timerStart[timer], GL15.GL_QUERY_RESULT);
            if (nanos >= 0) {
                gpuNanos += nanos;
                gpuSamples++;
                gpuFaces += timerFaces[timer];
                mostGpuNanos = Math.max(mostGpuNanos, nanos);
                if (timerCut[timer]) {
                    cutNanos += nanos;
                    cutSamples++;
                    cutFaces += timerFaces[timer];
                } else {
                    solidNanos += nanos;
                    solidSamples++;
                    solidFaces += timerFaces[timer];
                }
                int technique = timerMesh[timer] ? 1 : 0;
                techniqueNanos[technique] += nanos;
                techniqueSamples[technique]++;
                techniqueFaces[technique] += timerFaces[timer];
                if (timerImaged[timer]) {
                    imagedNanos += nanos;
                    imagedSamples++;
                    imagedFaces += timerFaces[timer];
                } else {
                    flatNanos += nanos;
                    flatSamples++;
                    flatFaces += timerFaces[timer];
                }
            }
        }
    }

    /** Whether any of a tile's square lies within {@code reach} blocks of the eye, across the ground. */
    static boolean reachesImages(long originX, long originZ, long side, double eyeX, double eyeZ, float reach) {
        double dx = Math.max(0, Math.max(originX - eyeX, eyeX - (originX + side)));
        double dz = Math.max(0, Math.max(originZ - eyeZ, eyeZ - (originZ + side)));
        return dx * dx + dz * dz < (double) reach * reach;
    }

    /**
     * Starts this frame's water timer, once the frame's opaque draw has read the pair it reuses; the caller
     * issues the end. A frame whose opaque draw never ran times no water.
     */
    private int waterTimer() {
        int timer = (int) (frame % TIMERS);
        if (timersMade) {
            GL33.glQueryCounter(waterStart[timer], GL33.GL_TIMESTAMP);
            waterTimed[timer] = true;
        }
        return timer;
    }

    /** The timing log's lines for distant terrain. */
    private String summary() {
        StringBuilder line = new StringBuilder("Distant terrain: tiles wanted/stored by level");
        int wanted = 0;
        int stored = 0;
        for (int level = 0; level < LEVELS; level++) {
            schedule.count(level, levelCount);
            wanted += levelCount[0];
            stored += levelCount[1];
            line.append(String.format(" L%d %d/%d", level, levelCount[0], levelCount[1]));
        }
        line.append(String.format("; all %d/%d, being built %d, kept past the rings %d, resident %d", wanted, stored,
            schedule.building(), schedule.leaving(), residents.size()));
        line.append(String.format("%n  drawn: %d tiles, %d faces, %d draws; GPU %.3f ms mean, %.3f most (%d samples, "
                + "its own timer; the stage times count it under entities; %d faces mean over the frames timed); client "
                + "thread %.3f ms mean",
            lastTilesDrawn, lastFaces, lastDraws,
            gpuSamples == 0 ? 0.0 : gpuNanos / 1e6 / gpuSamples, mostGpuNanos / 1e6, gpuSamples,
            gpuSamples == 0 ? 0 : gpuFaces / gpuSamples,
            cpuSamples == 0 ? 0.0 : cpuNanos / 1e6 / cpuSamples));
        line.append(enclosure == null ? "" : String.format("%n  enclosed: nothing drawn, %s", enclosure));
        line.append(String.format("%n  water: GPU %.3f ms mean (%d samples, its own timer, %s)",
            waterSamples == 0 ? 0.0 : waterNanos / 1e6 / waterSamples, waterSamples,
            TerrainHook.writesWaterSet() ? "into near terrain's water set" : "drawn forward"));
        line.append(String.format("%n  tops with occlusion: %s; level 0's images: %s", DistantSettings.OCCLUDED_TOPS >= LEVELS
                ? "every level" : DistantSettings.OCCLUDED_TOPS == 0 ? "none" : "levels 0 to " + (DistantSettings.OCCLUDED_TOPS - 1),
            !DistantSettings.DETAIL ? "off" : !DistantSettings.DETAIL_ALTERNATE ? "on"
                : String.format("alternate, GPU %.3f ms mean with them (%d samples, %d faces mean), %.3f ms without "
                    + "(%d samples, %d faces mean)", imagedSamples == 0 ? 0.0 : imagedNanos / 1e6 / imagedSamples,
                    imagedSamples, imagedSamples == 0 ? 0 : imagedFaces / imagedSamples,
                    flatSamples == 0 ? 0.0 : flatNanos / 1e6 / flatSamples, flatSamples,
                    flatSamples == 0 ? 0 : flatFaces / flatSamples)));
        line.append(String.format("%n  leaves: %s", "solid".equals(DistantSettings.LEAVES) ? "solid"
            : !Minecraft.getMinecraft().gameSettings.fancyGraphics ? "solid (the game's leaves are, on fast graphics)"
            : !DistantSettings.LEAVES_ALTERNATE ? "cut out near the join" + (DistantSettings.LEAVES_FAR_SIDES ? ", crowns' far sides drawn" : "")
            : String.format("alternate, GPU %.3f ms mean cut out (%d samples, %d faces mean), %.3f ms solid "
                    + "(%d samples, %d faces mean)", cutSamples == 0 ? 0.0 : cutNanos / 1e6 / cutSamples,
                cutSamples, cutSamples == 0 ? 0 : cutFaces / cutSamples,
                solidSamples == 0 ? 0.0 : solidNanos / 1e6 / solidSamples, solidSamples,
                solidSamples == 0 ? 0 : solidFaces / solidSamples)));
        if (DistantSettings.CLUSTERS) {
            long clusters = 0;
            long faces = 0;
            for (Resident resident : residents.values()) {
                clusters += resident.clusters;
                faces += resident.faces;
            }
            line.append(String.format("%n  technique: %s, the mesh technique %s (%s; %d faces a mesh work group, %s); "
                    + "GPU %.3f ms mean by vertices (%d samples, %d faces mean), %.3f ms by meshes (%d samples, %d faces "
                    + "mean); the client thread issues the draw in %.3f and %.3f ms mean; %d task entries for %d commands; "
                    + "cluster boxes %d, %.2f MiB beside %.1f MiB of face records, made in %.1f us a tile over %d tiles",
                DistantSettings.chosen == DistantSettings.MESH ? "mesh" : DistantSettings.chosen == DistantSettings.ALTERNATE
                    ? "alternate" : "vertex",
                program.meshBuilt() ? "built" : "not built",
                DistantSettings.facing ? "clusters facing away skipped" : "culled by the view alone",
                DistantSettings.MESH_FACES, DistantSettings.DEBUG == DistantSettings.DEBUG_NONE ? "no debug view"
                    : "a debug view, drawn by vertices",
                techniqueSamples[0] == 0 ? 0.0 : techniqueNanos[0] / 1e6 / techniqueSamples[0], techniqueSamples[0],
                techniqueSamples[0] == 0 ? 0 : techniqueFaces[0] / techniqueSamples[0],
                techniqueSamples[1] == 0 ? 0.0 : techniqueNanos[1] / 1e6 / techniqueSamples[1], techniqueSamples[1],
                techniqueSamples[1] == 0 ? 0 : techniqueFaces[1] / techniqueSamples[1],
                issueSamples[0] == 0 ? 0.0 : issueNanos[0] / 1e6 / issueSamples[0],
                issueSamples[1] == 0 ? 0.0 : issueNanos[1] / 1e6 / issueSamples[1],
                draws.taskEntries(), draws.commandCount(), clusters, clusters * ClusterBounds.BYTES / 1048576.0,
                faces * FaceRecord.BYTES / 1048576.0, tilesBounded == 0 ? 0.0 : boundsNanos / 1e3 / tilesBounded,
                tilesBounded));
        }
        line.append(String.format("%n  forward layers: drawn %s", forwardInWriter ? "in the writer's call, in front of the shading stage"
            : "at the place in front of entities"));
        if (WriterAudit.ENABLED) {
            line.append(String.format("; the game's fog where they were drawn: %s; in front of entities: %s", fogAtForward, fogHere));
        }
        line.append(!DistantSettings.SHADED ? String.format("%n  shaded path: off")
            : String.format("%n  shaded path: on; opaque layers %s near terrain's targets, %d draws",
                DistantHook.shaded() ? "drawn into" : "not drawn into (none made this frame)", lastShadedDraws));
        line.append(joinBand == null ? String.format("%n  join fade: off")
            : String.format("%n  join fade: distant terrain fades in from %.3f to %.3f blocks over near terrain's columns%s; "
                    + "measured from %.4f %.4f, which is %+.4f %+.4f from this view's origin %.4f %.4f%s",
                joinBand[0], joinBand[1], DistantSettings.JOIN_FADE_DEBUG != null ? " (debug band, whatever near terrain does)" : "",
                joinX, joinZ, joinX - view.originX(), joinZ - view.originZ(), view.originX(), view.originZ(),
                DistantHook.joinOrigin() == null ? " (near terrain gave no origin: this view's is used)" : ""));
        if (DistantSettings.JOIN_FADE) {
            line.append(String.format("%n  join fade: near terrain's band was read in %d of %d passes since the world was "
                    + "joined and its origin in %d; the origin was at most %.4f blocks from this view's along x or z",
                joinRead, joinPasses, joinOrigins, joinApart));
        }
        line.append(DistantSettings.FILL
            ? String.format("%n  fill tiles: on, each level's hole is drawn from that level until finer tiles are stored; "
                + "%d let go once covered; order %s", tilesSpared,
                DistantSettings.MEET_FIRST ? "meet first (every level together, a tile counted nearer by its side)"
                    : DistantSettings.NEAR_FIRST ? "near first (the coarsest fill tiles, then from the finest level)"
                    : "coarsest level first")
            : String.format("%n  fill tiles: off"));
        line.append(String.format("%n  meeting the ground beside: %s; %d stored tiles held back (%d of them waiting so as not to turn kept finer ground coarser), %d shown that stay beside "
                + "ground grown coarser; %d sides of drawn tiles beside ground two or more levels coarser, or kept and two "
                + "finer, %d of them of tiles nothing else stands in for; the viewer's place drawn by %s",
            DistantSettings.MEET ? "on" : "off", heldBack, waitedTiles, stayedTiles, exposedSides, aloneSides, viewerDrawn()));
        line.append(DistantSettings.CROSSFADE
            ? String.format("%n  crossfade between levels: on, a band one coarser tile wide; tiles fade in over %d frames",
                DistantSettings.ARRIVAL_FRAMES)
            : String.format("%n  crossfade between levels: off"));
        line.append(covered == null
            ? String.format("%n  near terrain's cover: the box of cubes it meshes (no coverage map)")
            : String.format("%n  near terrain's cover: its coverage map, %d of %d columns meshed, %d waiting, %d with no "
                + "surface, %d not loaded; images fade from %.0f to %.0f blocks", covered.count(CoverageMap.SURFACE_MESHED),
                covered.side() * covered.side(), covered.count(CoverageMap.SURFACE_WAITING),
                covered.count(CoverageMap.NO_SURFACE), covered.count(CoverageMap.NOT_LOADED), imageFade[0],
                imageFade[1]));
        if (DistantSettings.DEBUG == DistantSettings.DEBUG_BOX) {
            line.append(String.format("%n  box view: %d of the tiles drawn lie wholly in the near box and are drawn "
                + "for this view only; every layer is drawn twice", lastTilesInBox));
        }
        line.append(String.format("%n  %s: %d threads, %d at once", workers.governed() ? "Cubature's preview pool"
            : "own threads", workers.threads(), workers.running()));
        line.append(String.format("%n  built %d (sampled %d, %.1f ms a tile; read from disk %d, %.2f ms a tile; mesh "
                + "%.2f ms a tile), stored %d, abandoned %d, failed %d, refused for room %d, let go %d; storing %.3f ms a "
                + "frame at most", tilesBuilt, tilesSampled, tilesSampled == 0 ? 0.0 : sampleNanos / 1e6 / tilesSampled,
            tilesFromStore, tilesFromStore == 0 ? 0.0 : storeReadNanos / 1e6 / tilesFromStore,
            tilesBuilt == 0 ? 0.0 : meshNanos / 1e6 / tilesBuilt, tilesPlaced, tilesAbandoned, tilesFailed, tilesRefused,
            tilesEvicted, mostPlaceNanos / 1e6));
        long keptBytes = 0;
        for (Resident resident : residents.values()) {
            keptBytes += resident.runs == null ? 0 : resident.runs.bytes();
        }
        line.append(String.format("%n  kept runs: %.1f MiB beside %d stored tiles", keptBytes / 1048576.0, residents.size()));
        line.append(String.format("%n  materials: %s", materials.coloring()));
        if (store == null) {
            line.append(String.format("%n  tile store: off"));
        } else {
            line.append(String.format("%n  tile store: %s; read %d, absent %d, stale %d, dropped as unreadable %d; written "
                    + "%d (%.1f MiB, %.2f ms a tile), failed %d; %.1f MiB of %d on disk, %d evicted; check against the "
                    + "preview: %s", store.label(), store.hits.get(), store.misses.get(), store.stale.get(),
                store.dropped.get(), store.written.get(), store.writtenBytes.get() / 1048576.0,
                store.written.get() == 0 ? 0.0 : store.writeNanos.get() / 1e6 / store.written.get(),
                store.writeFailures.get(), store.bytes() / 1048576.0, DistantStore.BUDGET_BYTES >> 20, store.evicted(),
                storeCheck == STORE_AGREES ? "agrees" : storeCheck == STORE_DIFFERS ? "differed, files made stale"
                    : storeCheck == STORE_CHECKING ? "a tile is being sampled again" : "not made"));
        }
        line.append(!overlayOffered ? String.format("%n  overlay of edits: %s", DistantSettings.OVERLAY
                ? "not offered by the server" : "off")
            : String.format("%n  overlay of edits: %d tiles known, %d patches asked, %d kept, %d dropped, %d lost, %d on "
                    + "their way; %d tiles stored with a patch, %d of them built again for one; %d to come",
                overlay.size(), overlay.requested(), overlay.arrived(), overlay.dropped(), overlay.lost(),
                overlay.onTheirWay(), overlayDrawn, overlayRebuilt, overlayWaiting));
        line.append(String.format("%n  arena: %d pages, %.1f MiB used of %.0f, %.1f MiB waiting on a fence; "
                + "materials %d", arena.pages(), arena.usedBytes() / 1048576.0, arena.capacityBytes() / 1048576.0,
            arena.pendingBytes() / 1048576.0, materials.size()));
        gpuNanos = 0;
        gpuSamples = 0;
        gpuFaces = 0;
        waterNanos = 0;
        waterSamples = 0;
        imagedNanos = 0;
        imagedSamples = 0;
        imagedFaces = 0;
        flatNanos = 0;
        flatSamples = 0;
        flatFaces = 0;
        cutNanos = 0;
        cutSamples = 0;
        cutFaces = 0;
        solidNanos = 0;
        solidSamples = 0;
        solidFaces = 0;
        for (int technique = 0; technique < 2; technique++) {
            techniqueNanos[technique] = 0;
            techniqueSamples[technique] = 0;
            techniqueFaces[technique] = 0;
            issueNanos[technique] = 0;
            issueSamples[technique] = 0;
        }
        mostGpuNanos = 0;
        cpuNanos = 0;
        cpuSamples = 0;
        mostPlaceNanos = 0;
        return line.toString();
    }
}

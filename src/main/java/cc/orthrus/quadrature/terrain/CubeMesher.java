package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.scene.LightScene;
import cc.orthrus.quadrature.core.terrain.CubeConnectivity;
import cc.orthrus.quadrature.core.terrain.FaceRecord;
import cc.orthrus.quadrature.core.terrain.Overhang;
import cc.orthrus.quadrature.core.terrain.StateNumber;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import io.github.opencubicchunks.cubicchunks.api.client.IClientBuildWork;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSnapshot;

import java.util.BitSet;
import java.util.concurrent.atomic.AtomicBoolean;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.ForgeHooksClient;

/**
 * Turns a snapshot into a mesh by running the game's block models against it, the way the game's
 * own chunk builder does: each block is offered to each layer it draws in.
 *
 * <p>A mesher belongs to one thread at a time: builds run on Cubature's build threads, each taking a
 * mesher from those idle. What a build makes is copied into a {@link BuiltCube}, so the mesher's
 * buffers are free again when it returns. What meshers share is numbered under locks: the atlas's
 * rectangles, and the material table's rows. The light scene's states are not written here; each
 * build hands back the states this mesher had not met, for the client thread to define.
 */
final class CubeMesher {

    private static final BlockRenderLayer[] LAYERS = {BlockRenderLayer.SOLID, BlockRenderLayer.CUTOUT_MIPPED,
        BlockRenderLayer.CUTOUT};
    private static final int QUADS = 7;

    private final BufferBuilder[] builders = new BufferBuilder[LAYERS.length];
    private final boolean[] started = new boolean[LAYERS.length];
    /** Whether a layer's buffer was begun and not yet finished: a build that threw leaves one so. */
    private final boolean[] drawing = new boolean[LAYERS.length];
    private final int[] counts = new int[LAYERS.length];
    /**
     * The translucent layer, where own terrain draws it ({@link TranslucentCube#OWN}): drawn by {@link #drawUnnoted},
     * block by block in the order the game's chunk rebuild takes them, so its quads are the game's.
     */
    private final BufferBuilder translucent = TranslucentCube.OWN ? new BufferBuilder(1 << 16) : null;
    private boolean translucentStarted;
    private boolean translucentDrawing;
    private int translucentCount;
    /**
     * Which of the translucent layer's quads are water's, by their place in mesh order: the water set's writer is to
     * take them (DISTANT 21.4). Marked as each block is meshed; the layer's order is not changed.
     */
    private final BitSet waterQuads = new BitSet();
    /**
     * Layers other mods add to the game's list after the translucent one, such as GTCEu: Reloaded's bloom layer, meshed
     * where Quadrature takes over the game's chunk system ({@link GameChunks}, PLAN item 12g): drawn by
     * {@link #drawUnnoted}, block by block, as the game's chunk rebuild draws them. At most three, the bits a kept layer
     * answer has left; more are reported once and left out.
     */
    static final net.minecraft.util.BlockRenderLayer[] ADDED = addedLayers();
    private static final int ADDED_SHIFT = 4;
    private final BufferBuilder[] added = new BufferBuilder[ADDED.length];
    private final boolean[] addedStarted = new boolean[ADDED.length];
    private final boolean[] addedDrawing = new boolean[ADDED.length];
    private final int[] addedCounts = new int[ADDED.length];
    /**
     * Layers mods declare through the render interface (D25, PLAN item P3-B2), meshed where Quadrature draws them: by
     * {@link #drawUnnoted}, block by block, each with the declared layer current for the mod's own code (the interface's
     * meshing scope) and Forge's current layer none. The snapshot is the one this build began with; which states
     * draw in each layer is asked once a state and kept until the snapshot's layer generation moves.
     */
    static final int MAX_DECLARED = 31;
    private cc.orthrus.quadrature.modinterface.ModInterface.Declarations declarations =
        cc.orthrus.quadrature.modinterface.ModInterface.Declarations.EMPTY;
    private final BufferBuilder[] declared = new BufferBuilder[MAX_DECLARED];
    private final boolean[] declaredStarted = new boolean[MAX_DECLARED];
    private final boolean[] declaredDrawing = new boolean[MAX_DECLARED];
    private final int[] declaredCounts = new int[MAX_DECLARED];
    private final it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap<IBlockState> declaredMasks =
        new it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap<>();
    private long declaredMasksGeneration = Long.MIN_VALUE;
    private static boolean declaredOverflowReported;

    /** Which declared layers a state draws in, a bit each, asked of the mods' predicates once a state. */
    private int declaredMask(IBlockState state) {
        int count = Math.min(declarations.layers().size(), MAX_DECLARED);
        if (count == 0) {
            return 0;
        }
        if (declaredMasksGeneration != declarations.layerGeneration()) {
            declaredMasksGeneration = declarations.layerGeneration();
            declaredMasks.clear();
        }
        int kept = declaredMasks.getOrDefault(state, -1);
        if (kept >= 0) {
            return kept;
        }
        int mask = 0;
        for (int d = 0; d < count; d++) {
            try {
                if (declarations.layers().get(d).membership().test(state)) {
                    mask |= 1 << d;
                }
            } catch (RuntimeException e) {
                if (failures++ < 5) {
                    Quadrature.LOGGER.error("A declared layer's membership failed for {}", state, e);
                }
            }
        }
        declaredMasks.put(state, mask);
        return mask;
    }

    private static net.minecraft.util.BlockRenderLayer[] addedLayers() {
        net.minecraft.util.BlockRenderLayer[] all = net.minecraft.util.BlockRenderLayer.values();
        int from = net.minecraft.util.BlockRenderLayer.TRANSLUCENT.ordinal() + 1;
        if (!GameChunks.takesOverCubicWorlds() || all.length <= from) {
            return new net.minecraft.util.BlockRenderLayer[0];
        }
        int count = Math.min(3, all.length - from);
        if (all.length - from > count) {
            Quadrature.LOGGER.error("Other mods add {} layers to the game's; own terrain draws the first {}: {}",
                all.length - from, count, java.util.Arrays.toString(java.util.Arrays.copyOfRange(all, from, all.length)));
        }
        Quadrature.LOGGER.info("Own terrain draws the layers other mods add: {}",
            java.util.Arrays.toString(java.util.Arrays.copyOfRange(all, from, from + count)));
        return java.util.Arrays.copyOfRange(all, from, from + count);
    }
    /**
     * Each state's layers as its block answers {@code canRenderInLayer}, asked once a state and kept: bit {@code i} for
     * {@code LAYERS[i]}, bit 3 for the translucent layer, bits 4 to 6 for the added ones, each the layer's ordinal, and
     * {@link #BY_POSITION}. Another mod's handler of that call may be dear (GTCEu
     * Reloaded's looks up the block's model every call), and the mesher would ask it four times a block. Dropped when
     * resources reload, since models, and so a mod's answer, may change then.
     * {@code -Dquadrature.terrain.layerCache=off} asks every time; {@code =alternate} keeps answers for every other build,
     * timing both kinds apart; {@code -Dquadrature.terrain.layerCache.check=true} asks every time as well and counts the
     * answers that differ from those kept, and draws what a block removes at a position, counting what it finds there.
     */
    private final Reference2IntOpenHashMap<IBlockState> layerMasks = new Reference2IntOpenHashMap<>();
    private int layerGeneration = -1;
    /** The declared layers' generation the kept layers were asked under. */
    private long layersDeclaredWith = Long.MIN_VALUE;
    private boolean keepLayers = LAYER_CACHE != LAYERS_ASKED;
    private long buildsBegun;
    static final int LAYERS_KEPT = 0, LAYERS_ASKED = 1, LAYERS_ALTERNATE = 2;
    static final int LAYER_CACHE = layerCacheMode(System.getProperty("quadrature.terrain.layerCache"));
    static final boolean LAYER_CHECK = Boolean.getBoolean("quadrature.terrain.layerCache.check");
    /** Bumped when resources reload: every mesher drops the layers it kept. */
    static volatile int layerGenerationNow;
    static final java.util.concurrent.atomic.LongAdder LAYER_CHECKS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder LAYER_DIFFERENCES = new java.util.concurrent.atomic.LongAdder();
    /**
     * Under the layer check: the layers blocks removed at a position and it drew, those of them a block draws in after
     * all, and the vertices found in these.
     */
    static final java.util.concurrent.atomic.LongAdder REMOVED_DRAWN = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder REMOVED_WRONG = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder REMOVED_VERTICES = new java.util.concurrent.atomic.LongAdder();
    /** Under {@code alternate}: the build threads' own CPU and builds with layers kept, and with layers asked. */
    static final java.util.concurrent.atomic.LongAdder[] ALTERNATE_CPU = {new java.util.concurrent.atomic.LongAdder(),
        new java.util.concurrent.atomic.LongAdder()};
    static final java.util.concurrent.atomic.LongAdder[] ALTERNATE_BUILDS = {new java.util.concurrent.atomic.LongAdder(),
        new java.util.concurrent.atomic.LongAdder()};

    private static int layerCacheMode(String value) {
        return "off".equals(value) ? LAYERS_ASKED : "alternate".equals(value) ? LAYERS_ALTERNATE : LAYERS_KEPT;
    }

    private static final int TRANSLUCENT_BIT = 1 << 3;
    /** The bits of the game's layers, and of those other mods add. */
    private static final int GAME_LAYERS = 0x7F;
    /** The state's block narrows its layers at each position ({@code LayersByPosition}). */
    static final int BY_POSITION = 1 << 7;

    /** Asks blocks which layers they draw in where they are; made again when the declared layers change. */
    private cc.orthrus.quadrature.modinterface.PositionLayers.Asker byPosition;
    private long byPositionGeneration;
    /** {@link #LAYER_CHECK}; a field so that a test can set it. */
    boolean checkRemoved = LAYER_CHECK;
    private BufferBuilder removedScratch;

    /** The layers a state draws in: kept, or asked of its block. */
    private int layers(Block block, IBlockState state) {
        if (!keepLayers) {
            return askLayers(block, state);
        }
        int kept = layerMasks.getOrDefault(state, -1);
        if (kept < 0) {
            kept = askLayers(block, state);
            layerMasks.put(state, kept);
        } else if (LAYER_CHECK) {
            LAYER_CHECKS.increment();
            int asked = askLayers(block, state);
            if (asked != kept) {
                LAYER_DIFFERENCES.increment();
                if (LAYER_DIFFERENCES.sum() <= 5) {
                    Quadrature.LOGGER.warn("A block's layers changed since they were kept: {} kept {} asked {}", state,
                        kept, asked);
                }
            }
        }
        return kept;
    }

    private int askLayers(Block block, IBlockState state) {
        int mask = 0;
        for (int layer = 0; layer < LAYERS.length; layer++) {
            if (block.canRenderInLayer(state, LAYERS[layer])) {
                mask |= 1 << layer;
            }
        }
        if (translucent != null && block.canRenderInLayer(state, BlockRenderLayer.TRANSLUCENT)) {
            mask |= TRANSLUCENT_BIT;
        }
        for (int a = 0; a < ADDED.length; a++) {
            if (block.canRenderInLayer(state, ADDED[a])) {
                mask |= 1 << ADDED_SHIFT + a;
            }
        }
        if (cc.orthrus.quadrature.modinterface.ModInterfaces.current().positionLayers().narrows(block)) {
            mask |= BY_POSITION;
        }
        return mask;
    }

    private final long[] opaque = new long[64];
    /** Whether each cube's cells are noted for the light scene. */
    private final boolean keepCells;
    private final int[] cells = new int[LightScene.CELLS];
    /** The number of each block state this mesher has seen, so the registry is asked once for each. */
    private final Reference2IntOpenHashMap<IBlockState> stateNumbers = new Reference2IntOpenHashMap<>();
    /** The states first met in the cube being built, as {@link BuiltCube#packState} packs them. */
    private final IntArrayList newStates = new IntArrayList();
    private int unnumbered;

    /**
     * A diagnostic, off unless {@code -Dquadrature.faces.check=true} with {@code -Dquadrature.faces=false}
     * (it meshes the game's way and sets the walk beside it): every cube is also drawn by the
     * mesher's own walk over each model's quads, into buffers that are not drawn from; what the walk
     * wrote is set beside what the game's dispatcher wrote, byte for byte, and sorted into face records.
     */
    static final boolean FACE_CHECK = Boolean.getBoolean("quadrature.faces.check") && "false".equals(System.getProperty("quadrature.faces"));
    /**
     * On unless {@code -Dquadrature.faces=false}: a block drawn by its model is drawn through the
     * mesher's own walk, and the cube's quads are sorted into face records and kept vertices.
     */
    static final boolean FACES = !"false".equals(System.getProperty("quadrature.faces"));
    /**
     * Whether a block drawn by its model is drawn through the mesher's own walk in plain vertex meshes as well,
     * which writes the same vertices as the game's dispatcher with one kept position for its face tests and none
     * copied for the consumer's offset (PLAN item 12). On unless {@code -Dquadrature.terrain.mesh=dispatcher};
     * the face check keeps the dispatcher, since it sets the walk beside it.
     */
    static final boolean WALK = !"dispatcher".equals(System.getProperty("quadrature.terrain.mesh")) && !FACE_CHECK && !FACES;
    /**
     * Whether these switches leave connected textures joined: there is a walk to join them, and the face check does
     * not set it beside the dispatcher, which draws plain textures.
     */
    static final boolean JOINING = !FACE_CHECK && (FACES || WALK);

    private final QuadWalk walk = FACE_CHECK || FACES ? new QuadWalk(true) : WALK ? new QuadWalk(false) : null;
    /** What the build at hand reads of the cubes around it, made anew for each: the world its models are handed. */
    private SideReads sideReads;
    /**
     * A diagnostic, off unless {@code -Dquadrature.faces.count=true}: counts in every cube meshed the
     * quads that a record for a whole face could hold.
     */
    static final boolean CENSUS = Boolean.getBoolean("quadrature.faces.count");
    /**
     * Off unless {@code -Dquadrature.gbuffer=true}, which needs the face stream: kept vertices carry
     * their quad's header, and each block state's surface values are set the first time it is met.
     */
    static final boolean TARGETS = FACES && Boolean.getBoolean("quadrature.gbuffer");
    private final FaceBuilder faces;
    private AtlasGeneration atlas;
    /** What draws connected textures joined, or null where the atlas holds none. */
    private ConnectedSwap connected;
    /**
     * Whether the atlas holds connected textures this mesher joins. Unlike {@link #connected}, which the measurement
     * takes away for its plain builds, this stays, so both of its builds draw every layer through the walk.
     */
    private boolean joins;
    /** The material table every mesher fills, or null when it is not kept. */
    private final Materials materials;
    /** The states this mesher has asked the table to fill, so it takes the table's lock once for each. */
    private final java.util.BitSet materialsAsked = new java.util.BitSet();
    private final java.nio.ByteBuffer[] builtData = new java.nio.ByteBuffer[LAYERS.length];
    private final BufferBuilder[] walked = new BufferBuilder[LAYERS.length];
    private final boolean[] walkedStarted = new boolean[LAYERS.length];
    private final java.nio.ByteBuffer[] walkedData = new java.nio.ByteBuffer[LAYERS.length];
    private final int[] walkedVertices = new int[LAYERS.length];
    /** The face check's counts over the cube being built, by the indices below. */
    static final int CUBES_WALKED = 0, CUBES_DIFFERING = 1, LAYERS_DIFFERING = 2, BLOCKS_WALKED = 3,
        BLOCKS_LEFT_TO_THE_DISPATCHER = 4, CHECK_COUNTS = 5;
    private final long[] checkCounts = new long[CHECK_COUNTS];
    private int differencesLogged;
    private final CubeConnectivity connectivity = new CubeConnectivity();
    private int failures;
    /** The six cubes that share a face with a cube, as offsets. */
    private static final int[][] FACE_NEIGHBORS = {{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};

    /**
     * @param keepCells  whether each cube's cells are noted for the light scene
     * @param materials  the material table every mesher fills, or null when it is not kept
     * @param atlas      the block atlas as last stitched: the numbering of its rectangles every mesher shares, and its
     *                   connected textures
     */
    CubeMesher(boolean keepCells, Materials materials, AtlasGeneration atlas) {
        this(keepCells, materials, atlas, TARGETS);
    }

    /** @param targets {@link #TARGETS}, which a test sets for itself */
    CubeMesher(boolean keepCells, Materials materials, AtlasGeneration atlas, boolean targets) {
        this.keepCells = keepCells;
        this.materials = materials;
        this.faces = FACE_CHECK || FACES ? new FaceBuilder(targets, atlas.rectangles) : null;
        this.atlas = atlas;
        connect();
        stateNumbers.defaultReturnValue(NOT_MET);
        for (int i = 0; i < builders.length; i++) {
            builders[i] = new BufferBuilder(i == 0 ? 1 << 18 : 1 << 16);
        }
    }

    /** Takes up the block atlas as stitched anew: everything kept of the one before is let go. */
    void follow(AtlasGeneration atlas) {
        if (atlas == this.atlas) {
            return;
        }
        this.atlas = atlas;
        if (faces != null) {
            faces.follow(atlas.rectangles);
        }
        connect();
    }

    /** The face check sets the walk beside the dispatcher, which draws plain textures: the walk then does too. */
    private void connect() {
        joins = atlas.connected != null && JOINING;
        connected = joins ? new ConnectedSwap(atlas.connected) : null;
        if (walk != null) {
            walk.connect(connected);
        }
    }

    /**
     * What a cube's shape follows: the block versions of the cube and of the six that share a face
     * with it, which decide every face drawn and every face left out against a neighbor; and those of the cubes whose
     * blocks chose the tiles of its see-through connected faces, which can share only an edge or a corner with it.
     *
     * @param tiles the latter cubes, as {@link cc.orthrus.quadrature.core.terrain.TouchingSides}' bits
     */
    static long geometry(ICubeSnapshot snapshot, int tiles) {
        long hash = snapshot.blockVersion(0, 0, 0);
        for (int[] d : FACE_NEIGHBORS) {
            hash = mix(hash, snapshot, d[0], d[1], d[2]);
        }
        for (int left = tiles; left != 0; left &= left - 1) {
            int side = Integer.numberOfTrailingZeros(left);
            int dx = side / 9 - 1;
            int dy = side / 3 % 3 - 1;
            int dz = side % 3 - 1;
            if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > 1) {
                hash = mix(hash, snapshot, dx, dy, dz);
            }
        }
        return hash;
    }

    private static long mix(long hash, ICubeSnapshot snapshot, int dx, int dy, int dz) {
        return hash * 0x9E3779B97F4A7C15L + (snapshot.present(dx, dy, dz) ? snapshot.blockVersion(dx, dy, dz) : -1);
    }

    /**
     * Meshes a cube and copies what it made out of this mesher's buffers.
     *
     * @param sequence the order the build was handed in, carried to the result
     * @param task     the pool's task, asked now and then whether to stop; null for a build on the client thread
     * @return the cube built, or null when the task stopped it
     */
    /**
     * The build threads' own CPU time over every build, and the builds counted: unlike a build's time on the clock it
     * leaves out waits for a core, so it compares runs whose other threads take more or less of the machine.
     */
    static final java.util.concurrent.atomic.LongAdder CPU_NANOS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder CPU_BUILDS = new java.util.concurrent.atomic.LongAdder();
    /**
     * Under the face check, the time spent drawing blocks through the game's dispatcher and through the walk (with its
     * notes for face records, and the light matrix from the cube's table unless that is off): the same blocks, one
     * after the other on one thread, so the two compare with every other load on the machine the same for both.
     */
    static final java.util.concurrent.atomic.LongAdder CHECK_DISPATCHER_NANOS = new java.util.concurrent.atomic.LongAdder();
    static final java.util.concurrent.atomic.LongAdder CHECK_WALK_NANOS = new java.util.concurrent.atomic.LongAdder();
    private static final java.lang.management.ThreadMXBean THREADS = java.lang.management.ManagementFactory.getThreadMXBean();

    BuiltCube build(ICubeSnapshot snapshot, int cubeX, int cubeY, int cubeZ, long sequence, IClientBuildWork.Task<?> task)
        throws InterruptedException {
        long cpuBegan = THREADS.getCurrentThreadCpuTime();
        if (LAYER_CACHE == LAYERS_ALTERNATE) {
            keepLayers = (buildsBegun++ & 1) == 0;
        }
        if (layerGeneration != layerGenerationNow) {
            layerGeneration = layerGenerationNow;
            layerMasks.clear();
            // A declared layer's membership may follow the models too.
            declaredMasks.clear();
        }
        // Declared layers are meshed apart only where own terrain draws them, inside the interface's providing scope for
        // the whole build; elsewhere no scope is open, and the mods' own code puts their geometry in the fallback layers,
        // which are meshed as the game's.
        boolean providing = TerrainHook.drawsDeclaredLayers();
        declarations = providing ? cc.orthrus.quadrature.modinterface.ModInterfaces.current().declarations()
            : cc.orthrus.quadrature.modinterface.ModInterface.Declarations.EMPTY;
        if (declarations.layers().size() > MAX_DECLARED && !declaredOverflowReported) {
            declaredOverflowReported = true;
            Quadrature.LOGGER.error("Mods declare {} layers; own terrain draws the first {}.", declarations.layers().size(), MAX_DECLARED);
        }
        if (layersDeclaredWith != declarations.layerGeneration()) {
            // A block's answer to which game layers it draws in may follow the layers declared beside it.
            layersDeclaredWith = declarations.layerGeneration();
            layerMasks.clear();
        }
        if (byPosition == null || byPositionGeneration != declarations.layerGeneration()) {
            byPositionGeneration = declarations.layerGeneration();
            byPosition = cc.orthrus.quadrature.modinterface.ModInterfaces.current().positionLayers()
                .asker(declarations.layers().subList(0, Math.min(declarations.layers().size(), MAX_DECLARED)));
        }
        AutoCloseable scope = providing ? cc.orthrus.quadrature.modinterface.ModInterfaces.current().providing() : null;
        try {
            BuiltCube built = timedBuild(snapshot, cubeX, cubeY, cubeZ, sequence, task);
            if (ConnectedAtlas.MEASURE && connected != null && built != null && !built.empty) {
                measureConnected(snapshot, cubeX, cubeY, cubeZ, sequence);
            }
            return built;
        } finally {
            if (scope != null) {
                try {
                    scope.close();
                } catch (Exception e) {
                    Quadrature.LOGGER.error("The render interface's providing scope failed to close.", e);
                }
            }
            long cpu = THREADS.getCurrentThreadCpuTime() - cpuBegan;
            CPU_NANOS.add(cpu);
            CPU_BUILDS.increment();
            if (LAYER_CACHE == LAYERS_ALTERNATE) {
                ALTERNATE_CPU[keepLayers ? 0 : 1].add(cpu);
                ALTERNATE_BUILDS[keepLayers ? 0 : 1].increment();
            }
        }
    }

    /**
     * Under {@link ConnectedAtlas#MEASURE}, for cubes with no joined face, with up to 256 and with more: the CPU
     * nanoseconds of meshing them with connected textures left plain and with them joined, the cubes, and the faces.
     */
    static final java.util.concurrent.atomic.LongAdder[][] CONNECTED_COST =
        new java.util.concurrent.atomic.LongAdder[3][4];

    static {
        for (java.util.concurrent.atomic.LongAdder[] row : CONNECTED_COST) {
            java.util.Arrays.setAll(row, i -> new java.util.concurrent.atomic.LongAdder());
        }
    }

    private int measured;

    /**
     * Meshes a cube three times each way, in turns on this one thread, so both meet the same load. The first of each
     * is not counted, and which way goes first changes from cube to cube.
     */
    private void measureConnected(ICubeSnapshot snapshot, int cubeX, int cubeY, int cubeZ, long sequence)
        throws InterruptedException {
        ConnectedSwap swap = connected;
        long[] spent = new long[2];
        int first = measured++ & 1;
        swap.swapped = 0;
        try {
            for (int run = 0; run < 6; run++) {
                int joined = run + first & 1;
                connected = joined == 1 ? swap : null;
                walk.connect(connected);
                long began = THREADS.getCurrentThreadCpuTime();
                timedBuild(snapshot, cubeX, cubeY, cubeZ, sequence, null);
                if (run > 1) {
                    spent[joined] += THREADS.getCurrentThreadCpuTime() - began;
                }
            }
        } finally {
            connected = swap;
            walk.connect(swap);
        }
        int faces = swap.swapped / 3;
        java.util.concurrent.atomic.LongAdder[] row = CONNECTED_COST[faces == 0 ? 0 : faces <= 256 ? 1 : 2];
        row[0].add(spent[0] / 2);
        row[1].add(spent[1] / 2);
        row[2].increment();
        row[3].add(faces);
    }

    private BuiltCube timedBuild(ICubeSnapshot snapshot, int cubeX, int cubeY, int cubeZ, long sequence,
        IClientBuildWork.Task<?> task) throws InterruptedException {
        long began = System.nanoTime();
        if (snapshot.centerEmpty()) {
            // Nothing in it is drawn, whatever lies around it: it read nothing of its neighbors.
            return new BuiltCube(cubeX, cubeY, cubeZ, sequence, true, false, CubeConnectivity.ALL, geometry(snapshot, 0), null, null,
                null, NO_VERTICES, NO_COUNTS, null, null, null, null, null, System.nanoTime() - began, 0,
                BuiltCube.NO_RULES);
        }
        sideReads = new SideReads(snapshot, cubeX << 4, cubeY << 4, cubeZ << 4);
        try {
            boolean any = mesh(snapshot, cubeX, cubeY, cubeZ, task);
            if (task != null && task.cancelled()) {
                return null;
            }
            // A rule declared or closed can move a see-through tile, and so the shadow, with no block changed.
            long rules = connected == null ? 0 : connected.rulesGeneration() * 0x9E3779B97F4A7C15L;
            return copy(cubeX, cubeY, cubeZ, sequence, any, geometry(snapshot, sideReads.shape()) + rules,
                System.nanoTime() - began);
        } finally {
            sideReads.end();
            done();
        }
    }

    private static final byte[][] NO_VERTICES = {new byte[0], new byte[0], new byte[0]};
    private static final int[] NO_COUNTS = new int[3];

    /** Set once a cube's geometry has been found farther out than is counted, so that it is said once. */
    private static final AtomicBoolean PAST_SAID = new AtomicBoolean();

    /**
     * How far past its border any layer of a built cube draws, in {@link Overhang} steps. Only vertices can: a face
     * record is a whole face of one of the cube's own cells.
     *
     * @param keptStride the bytes of a vertex of the opaque layers; every other layer is in the game's vertices
     */
    static int overhang(BuiltCube built, int keptStride) {
        float reach = 0;
        for (int layer = 0; layer < LAYERS.length; layer++) {
            reach = Math.max(reach, Overhang.reach(built.vertices(layer), keptStride));
        }
        reach = Math.max(reach, Overhang.reach(built.translucentVertices(), CubeMesh.STRIDE));
        for (int a = 0; a < ADDED.length; a++) {
            reach = Math.max(reach, Overhang.reach(built.addedVertices(a), CubeMesh.STRIDE));
        }
        for (int d = 0; d < MAX_DECLARED; d++) {
            reach = Math.max(reach, Overhang.reach(built.declaredVertices(d), CubeMesh.STRIDE));
        }
        if (Overhang.past(reach) && PAST_SAID.compareAndSet(false, true)) {
            Quadrature.LOGGER.warn("Terrain: the geometry of cube {} {} {} stands {} blocks out past the cube's border. "
                + "Only {} is counted, so what stands farther may vanish at the edge of the view; said once.", built.x, built.y,
                built.z, String.format(java.util.Locale.ROOT, "%.3f", reach), Overhang.blocks(Overhang.MOST));
        }
        return Overhang.steps(reach);
    }

    /** Copies what {@link #mesh} left in the buffers. */
    private BuiltCube copy(int cubeX, int cubeY, int cubeZ, long sequence, boolean any, long geometry, long nanos) {
        short links = connectivity.of(opaque);
        byte[][] vertices = new byte[LAYERS.length][];
        int[] vertexCounts = new int[LAYERS.length];
        int[][] records = null;
        int[] recordCounts = null;
        long[] faceCounts = null;
        if (FACES) {
            records = new int[LAYERS.length][];
            recordCounts = new int[LAYERS.length];
            for (int layer = 0; layer < LAYERS.length; layer++) {
                vertexCounts[layer] = faces.vertexCount(layer);
                java.nio.ByteBuffer kept = faces.vertices(layer).duplicate();
                kept.flip();
                vertices[layer] = new byte[kept.remaining()];
                kept.get(vertices[layer]);
                recordCounts[layer] = faces.recordCount(layer);
                records[layer] = java.util.Arrays.copyOf(faces.records(layer), recordCounts[layer] * FaceRecord.WORDS);
            }
            faceCounts = faces.counts().clone();
        } else {
            for (int layer = 0; layer < LAYERS.length; layer++) {
                vertexCounts[layer] = counts[layer];
                vertices[layer] = new byte[counts[layer] * CubeMesh.STRIDE];
                if (counts[layer] > 0) {
                    java.nio.ByteBuffer data = builders[layer].getByteBuffer().duplicate();
                    data.get(vertices[layer]);
                }
            }
            if (FACE_CHECK) {
                faceCounts = faces.counts().clone();
            }
        }
        long[] census = null;
        if (CENSUS) {
            census = new long[3];
            census(census);
        }
        BuiltCube built = new BuiltCube(cubeX, cubeY, cubeZ, sequence, false, any, links, geometry,
            keepCells ? cells.clone() : null, keepCells ? opaque.clone() : null, keepCells ? newStates.toIntArray() : null,
            vertices, vertexCounts, records, recordCounts, faceCounts, FACE_CHECK ? checkCounts.clone() : null, census, nanos,
            (long) sideReads.light() << 32 | sideReads.blocks() & 0xFFFF_FFFFL,
            connected == null ? BuiltCube.NO_RULES : connected.rulesGeneration());
        if (translucentCount > 0) {
            byte[] bytes = new byte[translucentCount * CubeMesh.STRIDE];
            translucent.getByteBuffer().duplicate().get(bytes);
            if (TranslucentCube.CENTERED) {
                // No texture coordinate on its sprite's edge, where the atlas gives the sprite beside it.
                cc.orthrus.quadrature.core.terrain.TextureInset.apply(bytes, translucentCount);
            }
            built.translucent(bytes, translucentCount, (BitSet) waterQuads.clone());
        }
        for (int a = 0; a < ADDED.length; a++) {
            if (addedCounts[a] > 0) {
                byte[] bytes = new byte[addedCounts[a] * CubeMesh.STRIDE];
                added[a].getByteBuffer().duplicate().get(bytes);
                built.added(a, ADDED.length, bytes, addedCounts[a]);
            }
        }
        built.declaredGeneration(declarations.layerGeneration());
        for (int d = 0; d < MAX_DECLARED; d++) {
            if (declaredCounts[d] > 0) {
                byte[] bytes = new byte[declaredCounts[d] * CubeMesh.STRIDE];
                declared[d].getByteBuffer().duplicate().get(bytes);
                built.declared(d, Math.min(declarations.layers().size(), MAX_DECLARED), bytes, declaredCounts[d]);
            }
        }
        built.overhang(overhang(built, FACES ? faces.keptStride() : CubeMesh.STRIDE));
        return built;
    }

    /**
     * Draws a block in a layer kept in the game's own vertices, no face records made of it: the translucent layer, those
     * other mods add and those declared. The game's dispatcher draws it, or, where the atlas holds connected textures,
     * the walk, which writes the same vertices and joins them. Should this throw, the caller sets the buffer's
     * translation again, which the walk changes for the block.
     */
    private void drawUnnoted(BlockRendererDispatcher dispatcher, SideReads world, IBlockState state, BlockPos pos,
        BufferBuilder buffer, int cell) {
        if (joins && walk.usable() && state.getRenderType() == EnumBlockRenderType.MODEL) {
            drawModel(dispatcher, world, state, pos, buffer, cell, -1, 0);
        } else {
            dispatcher.renderBlock(state, pos, world, buffer);
        }
    }

    /**
     * Draws a block's model through the walk, failing as the game's dispatcher does: a block that cannot give its
     * actual state is drawn with the state it has, and whatever else is thrown, an error included, comes out as a
     * runtime exception, so that the caller loses this block and not the cube. Only a lack of memory passes as it is.
     */
    private void drawModel(BlockRendererDispatcher dispatcher, SideReads world, IBlockState state, BlockPos pos,
        BufferBuilder buffer, int cell, int layer, int stateNumber) {
        try {
            // The dispatcher takes a block's actual state before it asks for the model.
            IBlockState actual = state;
            try {
                actual = state.getActualState(world, pos);
            } catch (Exception e) {
                // The game says nothing of it either.
            }
            walk.render(dispatcher, world, actual, pos, buffer, cell, layer, stateNumber);
        } catch (OutOfMemoryError e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException("Drawing " + state + " at " + pos, e);
        }
    }

    /**
     * Draws each layer a block removed at a position, to nowhere, and counts the vertices of those a second ask still
     * removes: an answer that changed between the two is a block's change in progress, which it marks, not a wrong one.
     */
    private void drawRemoved(BlockRendererDispatcher dispatcher, ICubeSnapshot snapshot, IBlockState state, BlockPos pos,
        long allowed, long removed) {
        if (removedScratch == null) {
            removedScratch = new BufferBuilder(1 << 12);
        }
        for (long left = removed; left != 0; left &= left - 1) {
            int bit = Long.numberOfTrailingZeros(left);
            int vertices = 0;
            removedScratch.begin(QUADS, DefaultVertexFormats.BLOCK);
            try {
                if (bit < 32) {
                    ForgeHooksClient.setRenderLayer(BlockRenderLayer.values()[bit]);
                    dispatcher.renderBlock(state, pos, snapshot, removedScratch);
                } else {
                    ForgeHooksClient.setRenderLayer(null);
                    try (AutoCloseable scope = cc.orthrus.quadrature.modinterface.ModInterfaces.current()
                        .meshing(declarations.layers().get(bit - 32))) {
                        dispatcher.renderBlock(state, pos, snapshot, removedScratch);
                    }
                }
                vertices = removedScratch.getVertexCount();
            } catch (Exception e) {
                if (failures++ < 5) {
                    Quadrature.LOGGER.error("A block model failed for {} at {} in a layer it removed", state, pos, e);
                }
            } finally {
                removedScratch.finishDrawing();
                removedScratch.reset();
            }
            REMOVED_DRAWN.increment();
            if (vertices > 0 && (byPosition.narrowed(snapshot, pos, state, allowed) & 1L << bit) == 0) {
                REMOVED_WRONG.increment();
                REMOVED_VERTICES.add(vertices);
                if (REMOVED_WRONG.sum() <= 5) {
                    Quadrature.LOGGER.warn("A block removed a layer it draws in: {} at {}, {} {}, {} vertices", state, pos,
                        bit < 32 ? "layer" : "declared layer",
                        bit < 32 ? BlockRenderLayer.values()[bit] : declarations.layers().get(bit - 32).key(), vertices);
                }
            }
        }
    }

    /**
     * Meshes a cube into this mesher's buffers.
     *
     * @return whether the cube draws anything in the opaque layers
     */
    private boolean mesh(ICubeSnapshot snapshot, int cubeX, int cubeY, int cubeZ, IClientBuildWork.Task<?> task)
        throws InterruptedException {
        BlockRendererDispatcher dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
        int minX = cubeX << 4;
        int minY = cubeY << 4;
        int minZ = cubeZ << 4;
        // The models and lighters read the world through this, so what they read of the cubes around is known.
        SideReads world = sideReads;
        if (walk != null) {
            walk.beginCube(world, minX, minY, minZ);
        }
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        java.util.Arrays.fill(opaque, 0);
        java.util.Arrays.fill(checkCounts, 0);
        newStates.clear();
        try {
            for (int y = 0; y < 16; y++) {
                if (task != null && (y & 3) == 0) {
                    // A quarter of the cube at a time: a stale build stops, finishing its buffers as any
                    // build does, and a build waits here if the pool's permits were lowered.
                    if (task.cancelled()) {
                        break;
                    }
                    task.checkpoint();
                }
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        pos.setPos(minX + x, minY + y, minZ + z);
                        IBlockState state = snapshot.getBlockState(pos);
                        Block block = state.getBlock();
                        if (state.isOpaqueCube()) {
                            int cell = CubeConnectivity.cell(x, y, z);
                            opaque[cell >> 6] |= 1L << cell;
                        }
                        if (keepCells) {
                            cells[LightScene.index(x, y, z)] = cell(state, world, pos);
                        }
                        if (state.getRenderType() == EnumBlockRenderType.INVISIBLE) {
                            continue;
                        }
                        int layers = layers(block, state);
                        int declaredLayers = declaredMask(state);
                        if ((layers & BY_POSITION) != 0) {
                            long allowed = layers & GAME_LAYERS | (long) declaredLayers << 32;
                            long here = byPosition.narrowed(world, pos, state, allowed);
                            if (checkRemoved && (allowed & ~here) != 0) {
                                drawRemoved(dispatcher, world, state, pos, allowed, allowed & ~here);
                            }
                            layers = (int) here;
                            declaredLayers = (int) (here >>> 32);
                        }
                        for (int layer = 0; layer < LAYERS.length; layer++) {
                            if ((layers & 1 << layer) == 0) {
                                continue;
                            }
                            ForgeHooksClient.setRenderLayer(LAYERS[layer]);
                            if (!started[layer]) {
                                started[layer] = true;
                                drawing[layer] = true;
                                builders[layer].begin(QUADS, DefaultVertexFormats.BLOCK);
                                builders[layer].setTranslation(-minX, -minY, -minZ);
                            }
                            try {
                                if (materials != null) {
                                    material(state);
                                }
                                if (FACES && walk.usable() && state.getRenderType() == EnumBlockRenderType.MODEL) {
                                    drawModel(dispatcher, world, state, pos, builders[layer],
                                        LightScene.index(x, y, z), layer, faceNumber(state));
                                } else if (FACES) {
                                    // Not a model: what is drawn is still noted, with the block's state.
                                    int from = builders[layer].getVertexCount();
                                    dispatcher.renderBlock(state, pos, world, builders[layer]);
                                    walk.foreign(builders[layer], from, LightScene.index(x, y, z), layer, faceNumber(state));
                                } else if (WALK && walk.usable() && state.getRenderType() == EnumBlockRenderType.MODEL) {
                                    // The state number is noted only for face records, which this walk does not keep.
                                    drawModel(dispatcher, world, state, pos, builders[layer],
                                        LightScene.index(x, y, z), layer, 0);
                                } else if (FACE_CHECK) {
                                    long began = System.nanoTime();
                                    dispatcher.renderBlock(state, pos, world, builders[layer]);
                                    CHECK_DISPATCHER_NANOS.add(System.nanoTime() - began);
                                } else {
                                    dispatcher.renderBlock(state, pos, world, builders[layer]);
                                }
                            } catch (RuntimeException e) {
                                builders[layer].setTranslation(-minX, -minY, -minZ);
                                if (failures++ < 5) {
                                    Quadrature.LOGGER.error("A block model failed for {} at {}", state, pos, e);
                                }
                            }
                            if (FACE_CHECK) {
                                long began = System.nanoTime();
                                walk(dispatcher, world, state, pos, layer, LightScene.index(x, y, z), minX, minY, minZ);
                                CHECK_WALK_NANOS.add(System.nanoTime() - began);
                            }
                        }
                        if ((layers & TRANSLUCENT_BIT) != 0) {
                            ForgeHooksClient.setRenderLayer(BlockRenderLayer.TRANSLUCENT);
                            if (!translucentStarted) {
                                translucentStarted = true;
                                translucentDrawing = true;
                                translucent.begin(QUADS, DefaultVertexFormats.BLOCK);
                                translucent.setTranslation(-minX, -minY, -minZ);
                            }
                            int before = translucent.getVertexCount();
                            try {
                                drawUnnoted(dispatcher, world, state, pos, translucent, LightScene.index(x, y, z));
                            } catch (RuntimeException e) {
                                translucent.setTranslation(-minX, -minY, -minZ);
                                if (failures++ < 5) {
                                    Quadrature.LOGGER.error("A block model failed for {} at {}", state, pos, e);
                                }
                            }
                            if (isWater(state)) {
                                waterQuads.set(before / 4, translucent.getVertexCount() / 4);
                            }
                        }
                        for (int a = 0; a < ADDED.length; a++) {
                            if ((layers & 1 << ADDED_SHIFT + a) == 0) {
                                continue;
                            }
                            ForgeHooksClient.setRenderLayer(ADDED[a]);
                            if (added[a] == null) {
                                added[a] = new BufferBuilder(1 << 14);
                            }
                            if (!addedStarted[a]) {
                                addedStarted[a] = true;
                                addedDrawing[a] = true;
                                added[a].begin(QUADS, DefaultVertexFormats.BLOCK);
                                added[a].setTranslation(-minX, -minY, -minZ);
                            }
                            try {
                                drawUnnoted(dispatcher, world, state, pos, added[a], LightScene.index(x, y, z));
                            } catch (RuntimeException e) {
                                added[a].setTranslation(-minX, -minY, -minZ);
                                if (failures++ < 5) {
                                    Quadrature.LOGGER.error("A block model failed for {} at {}", state, pos, e);
                                }
                            }
                        }
                        for (int d = 0; declaredLayers != 0; d++, declaredLayers >>>= 1) {
                            if ((declaredLayers & 1) == 0) {
                                continue;
                            }
                            if (declared[d] == null) {
                                declared[d] = new BufferBuilder(1 << 14);
                            }
                            if (!declaredStarted[d]) {
                                declaredStarted[d] = true;
                                declaredDrawing[d] = true;
                                declared[d].begin(QUADS, DefaultVertexFormats.BLOCK);
                                declared[d].setTranslation(-minX, -minY, -minZ);
                            }
                            ForgeHooksClient.setRenderLayer(null);
                            try (AutoCloseable scope = cc.orthrus.quadrature.modinterface.ModInterfaces.current()
                                .meshing(declarations.layers().get(d))) {
                                drawUnnoted(dispatcher, world, state, pos, declared[d], LightScene.index(x, y, z));
                            } catch (Exception e) {
                                declared[d].setTranslation(-minX, -minY, -minZ);
                                if (failures++ < 5) {
                                    Quadrature.LOGGER.error("A block model failed for {} at {} in a declared layer", state, pos, e);
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            ForgeHooksClient.setRenderLayer(null);
            if (walk != null) {
                walk.endCube();
            }
        }
        if (FACE_CHECK) {
            compare(cubeX, cubeY, cubeZ);
        }
        boolean any = false;
        for (int layer = 0; layer < LAYERS.length; layer++) {
            counts[layer] = 0;
            if (!started[layer]) {
                continue;
            }
            builders[layer].finishDrawing();
            drawing[layer] = false;
            counts[layer] = builders[layer].getVertexCount();
            any |= counts[layer] > 0;
        }
        translucentCount = 0;
        if (translucentStarted) {
            translucent.finishDrawing();
            translucentDrawing = false;
            translucentCount = translucent.getVertexCount();
        }
        for (int a = 0; a < ADDED.length; a++) {
            addedCounts[a] = 0;
            if (addedStarted[a]) {
                added[a].finishDrawing();
                addedDrawing[a] = false;
                addedCounts[a] = added[a].getVertexCount();
            }
        }
        for (int d = 0; d < MAX_DECLARED; d++) {
            declaredCounts[d] = 0;
            if (declaredStarted[d]) {
                declared[d].finishDrawing();
                declaredDrawing[d] = false;
                declaredCounts[d] = declared[d].getVertexCount();
            }
        }
        if (FACES) {
            for (int layer = 0; layer < LAYERS.length; layer++) {
                builtData[layer] = counts[layer] == 0 ? null : builders[layer].getByteBuffer();
            }
            faces.build(builtData, counts, walk);
            walk.begin();
        }
        return any;
    }

    /** Draws a block's layer a second time, by the walk where the game would light a model through its pipeline. */
    private void walk(BlockRendererDispatcher dispatcher, ICubeSnapshot snapshot, IBlockState state, BlockPos pos,
        int layer, int cell, int minX, int minY, int minZ) {
        if (walked[layer] == null) {
            walked[layer] = new BufferBuilder(1 << 16);
        }
        if (!walkedStarted[layer]) {
            walkedStarted[layer] = true;
            walked[layer].begin(QUADS, DefaultVertexFormats.BLOCK);
            walked[layer].setTranslation(-minX, -minY, -minZ);
        }
        try {
            if (walk.usable() && state.getRenderType() == EnumBlockRenderType.MODEL) {
                // The dispatcher takes a block's actual state before it asks for the model.
                IBlockState actual = state.getActualState(snapshot, pos);
                walk.render(dispatcher, snapshot, actual, pos, walked[layer], cell, layer, faceNumber(state));
                checkCounts[BLOCKS_WALKED]++;
            } else {
                int from = walked[layer].getVertexCount();
                dispatcher.renderBlock(state, pos, snapshot, walked[layer]);
                walk.foreign(walked[layer], from, cell, layer, faceNumber(state));
                checkCounts[BLOCKS_LEFT_TO_THE_DISPATCHER]++;
            }
        } catch (RuntimeException e) {
            if (failures++ < 5) {
                Quadrature.LOGGER.error("The walk failed for {} at {}", state, pos, e);
            }
        }
    }

    /** Sets what the walk wrote for the cube beside what the dispatcher wrote, and sorts the walk's quads. */
    private void compare(int cubeX, int cubeY, int cubeZ) {
        checkCounts[CUBES_WALKED]++;
        boolean differs = false;
        for (int layer = 0; layer < LAYERS.length; layer++) {
            walkedVertices[layer] = 0;
            walkedData[layer] = null;
            int game = 0;
            java.nio.ByteBuffer gameData = null;
            if (started[layer]) {
                // Finishing is left to build(); the bytes written so far are what is compared.
                game = builders[layer].getVertexCount();
                gameData = builders[layer].getByteBuffer();
            }
            if (walkedStarted[layer]) {
                walkedVertices[layer] = walked[layer].getVertexCount();
                walkedData[layer] = walked[layer].getByteBuffer();
            }
            boolean same = game == walkedVertices[layer];
            for (int i = 0, bytes = game * CubeMesh.STRIDE; same && i < bytes; i++) {
                same = gameData.get(i) == walkedData[layer].get(i);
            }
            if (!same) {
                differs = true;
                checkCounts[LAYERS_DIFFERING]++;
                if (differencesLogged++ < 10) {
                    Quadrature.LOGGER.warn("Face check: cube {} {} {} layer {}: the walk wrote {} vertices and the "
                        + "dispatcher {}, or their bytes differ", cubeX, cubeY, cubeZ, LAYERS[layer], walkedVertices[layer], game);
                }
            }
        }
        if (differs) {
            checkCounts[CUBES_DIFFERING]++;
        }
        faces.build(walkedData, walkedVertices, walk);
        walk.begin();
        for (int layer = 0; layer < LAYERS.length; layer++) {
            if (walkedStarted[layer]) {
                walkedStarted[layer] = false;
                walked[layer].finishDrawing();
                walked[layer].setTranslation(0, 0, 0);
                walked[layer].reset();
            }
        }
    }

    /**
     * Whether a state is water as the water set takes it: drawn by the game's fluid renderer, of the water material.
     * A fluid drawn by a model of its own is not, and stays with the other translucents.
     */
    static boolean isWater(IBlockState state) {
        return state.getRenderType() == EnumBlockRenderType.LIQUID && state.getMaterial() == Material.WATER;
    }

    /**
     * The number a state's row of the material table has, the row filled if no mesher has met the
     * state before. Without a table, only the number.
     */
    int material(IBlockState state) {
        int number = faceNumber(state);
        if (materials != null && !materialsAsked.get(number)) {
            materialsAsked.set(number);
            materials.defineOnce(state, number);
        }
        return number;
    }

    /** A state's number for its faces and its row of the material table: 0, the first row, for a state the registry has none for. */
    static int faceNumber(IBlockState state) {
        return Math.max(0, StateNumbers.of(state));
    }

    /** What the face check's counts say, summed over every build. */
    static String checkSummary(long[] totals, long[] faceTotals, int rectangles) {
        return String.format("face check: %d cubes drawn both ways, %d differ in %d layers; %d blocks walked, %d left to "
                + "the dispatcher; %s", totals[CUBES_WALKED], totals[CUBES_DIFFERING], totals[LAYERS_DIFFERING],
            totals[BLOCKS_WALKED], totals[BLOCKS_LEFT_TO_THE_DISPATCHER], FaceBuilder.summary(faceTotals, rectangles));
    }

    /**
     * Kept for a state in {@link #stateNumbers} beside its number, where its block gives light by where it stands:
     * the sign, which a state not yet met has as well, so that one test finds both; the state's own light is in
     * the four bits above the number.
     */
    private static final int LIGHT_BY_PLACE = Integer.MIN_VALUE;
    private static final int NOT_MET = -1;

    /**
     * Whether a class of block says itself what light the block gives at a position, and so may give another
     * there than its state's: a carrier of many kinds, which reads the position's word, or a block that asks its
     * block entity. The call is Forge's addition to the game's block and state, so it has one name wherever the
     * game runs. A class that leaves it to the game gives its state's light everywhere.
     */
    private static final ClassValue<Boolean> BLOCK_LIGHTS_BY_PLACE = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return !QuadWalk.declaredBy(type, Block.class, "getLightValue", IBlockState.class,
                net.minecraft.world.IBlockAccess.class, BlockPos.class);
        }
    };
    /** Likewise a class of block state that does not hand the question to its block, as the game's own states do. */
    private static final ClassValue<Boolean> STATE_LIGHTS_BY_PLACE = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return !QuadWalk.declaredBy(type, net.minecraft.block.state.BlockStateContainer.StateImplementation.class,
                "getLightValue", net.minecraft.world.IBlockAccess.class, BlockPos.class);
        }
    };

    /** Whether a state's block may give another light at a position than the state's own. */
    static boolean lightsByPlace(IBlockState state) {
        return BLOCK_LIGHTS_BY_PLACE.get(state.getBlock().getClass()) || STATE_LIGHTS_BY_PLACE.get(state.getClass());
    }

    /**
     * A cell as the scene takes it: the number its block state goes by, the game's registry number for it, 20
     * bits ({@link StateNumbers}), and beside it the light the block gives where it stands if that is another
     * than its state's ({@link LightScene#withLight}).
     *
     * <p>The first time a state is seen the scene is told what it does to light, by the state's values alone,
     * and whether its block answers for light by position is found from its class. A state whose block does not,
     * which is nearly every one, costs what it did before there was such a thing: one lookup and the test of its
     * sign. Only a block that does is asked at each of its cells, through the access the build reads the world by,
     * so that what it reads of the cubes around is noted.
     */
    private int cell(IBlockState state, SideReads world, BlockPos pos) {
        int kept = stateNumbers.getInt(state);
        if (kept >= 0) {
            return kept;
        }
        if (kept == NOT_MET) {
            kept = meet(state);
            if (kept >= 0) {
                return kept;
            }
        }
        int number = kept & StateNumber.MASK;
        int own = kept >>> StateNumber.BITS & 15;
        int here = own;
        try {
            here = Math.min(15, Math.max(0, state.getLightValue(world, pos)));
        } catch (RuntimeException e) {
            if (failures++ < 5) {
                Quadrature.LOGGER.error("A block's light by position failed for {} at {}; the light scene takes its "
                    + "state's", state, pos, e);
            }
        }
        return here == own ? number : LightScene.withLight(number, here);
    }

    /**
     * Numbers a state seen for the first time and notes it for the scene.
     *
     * @return what is kept for it: its number, with {@link #LIGHT_BY_PLACE} and its own light where its block
     *         gives light by position
     */
    private int meet(IBlockState state) {
        int number = StateNumbers.of(state);
        IBlockState taken = state;
        if (number < 0) {
            // A state the registry has no number for: kept as bedrock, something solid and dark.
            if (unnumbered++ == 0) {
                Quadrature.LOGGER.warn("A block state has no number in the registry; the light scene takes it as "
                    + "bedrock: {}", state);
            }
            taken = net.minecraft.init.Blocks.BEDROCK.getDefaultState();
            number = StateNumbers.of(taken);
        }
        int light = Math.min(15, Math.max(0, taken.getLightValue()));
        // The client thread tells the scene, before it puts the cube's cells there.
        newStates.add(BuiltCube.packState(number, light, Math.min(15, Math.max(0, taken.getLightOpacity())),
            taken.isOpaqueCube()));
        int kept = taken == state && lightsByPlace(state) ? LIGHT_BY_PLACE | light << StateNumber.BITS | number : number;
        stateNumbers.put(state, kept);
        return kept;
    }

    /**
     * A diagnostic: counts, in the cube last built, the quads that are an axis-aligned square of one
     * cell on a cell boundary, and of those the ones whose texture coordinates take two values each way,
     * which a record for a whole face could hold.
     *
     * @param totals added to: quads, unit faces, unit faces with rectangular texture coordinates
     */
    private void census(long[] totals) {
        float[] p = new float[12];
        float[] t = new float[8];
        for (int layer = 0; layer < LAYERS.length; layer++) {
            java.nio.ByteBuffer data = builders[layer].getByteBuffer();
            int start = data.position();
            for (int quad = 0; quad < counts[layer] / 4; quad++) {
                for (int vertex = 0; vertex < 4; vertex++) {
                    int at = start + (quad * 4 + vertex) * CubeMesh.STRIDE;
                    p[vertex * 3] = data.getFloat(at);
                    p[vertex * 3 + 1] = data.getFloat(at + 4);
                    p[vertex * 3 + 2] = data.getFloat(at + 8);
                    t[vertex * 2] = data.getFloat(at + 16);
                    t[vertex * 2 + 1] = data.getFloat(at + 20);
                }
                totals[0]++;
                boolean unit = false;
                for (int axis = 0; axis < 3 && !unit; axis++) {
                    int a = (axis + 1) % 3;
                    int b = (axis + 2) % 3;
                    boolean flat = true;
                    boolean whole = p[axis] == Math.rint(p[axis]);
                    float minA = p[a];
                    float maxA = p[a];
                    float minB = p[b];
                    float maxB = p[b];
                    for (int vertex = 1; vertex < 4; vertex++) {
                        flat &= p[vertex * 3 + axis] == p[axis];
                        minA = Math.min(minA, p[vertex * 3 + a]);
                        maxA = Math.max(maxA, p[vertex * 3 + a]);
                        minB = Math.min(minB, p[vertex * 3 + b]);
                        maxB = Math.max(maxB, p[vertex * 3 + b]);
                    }
                    boolean corners = true;
                    for (int vertex = 0; vertex < 4 && corners; vertex++) {
                        float va = p[vertex * 3 + a];
                        float vb = p[vertex * 3 + b];
                        corners = (va == minA || va == maxA) && (vb == minB || vb == maxB);
                    }
                    unit = flat && whole && corners && maxA - minA == 1 && maxB - minB == 1 && minA == Math.rint(minA)
                        && minB == Math.rint(minB);
                }
                if (!unit) {
                    continue;
                }
                totals[1]++;
                float minU = Math.min(Math.min(t[0], t[2]), Math.min(t[4], t[6]));
                float maxU = Math.max(Math.max(t[0], t[2]), Math.max(t[4], t[6]));
                float minV = Math.min(Math.min(t[1], t[3]), Math.min(t[5], t[7]));
                float maxV = Math.max(Math.max(t[1], t[3]), Math.max(t[5], t[7]));
                boolean rectangular = minU != maxU && minV != maxV;
                for (int vertex = 0; vertex < 4 && rectangular; vertex++) {
                    rectangular = (t[vertex * 2] == minU || t[vertex * 2] == maxU)
                        && (t[vertex * 2 + 1] == minV || t[vertex * 2 + 1] == maxV);
                }
                if (rectangular) {
                    totals[2]++;
                }
            }
        }
    }

    /**
     * Makes the buffers ready for the next cube, however the last build ended: one that stopped early
     * or threw leaves buffers begun and notes of quads taken.
     */
    private void done() {
        for (int layer = 0; layer < LAYERS.length; layer++) {
            if (started[layer]) {
                if (drawing[layer]) {
                    builders[layer].finishDrawing();
                    drawing[layer] = false;
                }
                started[layer] = false;
                builders[layer].setTranslation(0, 0, 0);
                builders[layer].reset();
            }
            counts[layer] = 0;
            if (walkedStarted[layer]) {
                walkedStarted[layer] = false;
                walked[layer].finishDrawing();
                walked[layer].setTranslation(0, 0, 0);
                walked[layer].reset();
            }
        }
        if (translucentStarted) {
            if (translucentDrawing) {
                translucent.finishDrawing();
                translucentDrawing = false;
            }
            translucentStarted = false;
            translucent.setTranslation(0, 0, 0);
            translucent.reset();
        }
        translucentCount = 0;
        waterQuads.clear();
        for (int a = 0; a < ADDED.length; a++) {
            if (addedStarted[a]) {
                if (addedDrawing[a]) {
                    added[a].finishDrawing();
                    addedDrawing[a] = false;
                }
                addedStarted[a] = false;
                added[a].setTranslation(0, 0, 0);
                added[a].reset();
            }
            addedCounts[a] = 0;
        }
        for (int d = 0; d < MAX_DECLARED; d++) {
            if (declaredStarted[d]) {
                if (declaredDrawing[d]) {
                    declared[d].finishDrawing();
                    declaredDrawing[d] = false;
                }
                declaredStarted[d] = false;
                declared[d].setTranslation(0, 0, 0);
                declared[d].reset();
            }
            declaredCounts[d] = 0;
        }
        if (walk != null) {
            walk.begin();
        }
    }
}
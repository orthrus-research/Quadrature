package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cc.orthrus.quadrature.core.terrain.CubeKey;
import io.github.opencubicchunks.cubicchunks.api.client.IClientBuildWork;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSnapshot;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSource;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSourceListener;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubicTerrainPreview;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import sun.misc.Unsafe;

/**
 * Which cubes the near terrain builds, and what they then show, where a face neighbor of a cube is not held: the cube
 * at the origin is meshed by the mesher itself from a small world, over a cube source and a build pool that keep lists.
 * No player is there, so every cube counts as far from one.
 */
class TerrainEdgeTest {

    private static final TextureAtlasSprite FACE = new ConnectedQuads.Sprite("face", 0, 0);
    private static Block lamp;
    private static Object clientBefore;

    /** The lamp shows one face, to the south, so a cube's face records count its lamps that are not covered. */
    private static final class Lamp implements IBakedModel {
        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long random) {
            return state.getBlock() == lamp && side == EnumFacing.SOUTH
                ? List.of(ConnectedQuads.quad(FACE, EnumFacing.SOUTH, ConnectedQuads.SOUTH)) : List.of();
        }

        @Override
        public boolean isAmbientOcclusion() {
            return false;
        }

        @Override
        public boolean isGui3d() {
            return true;
        }

        @Override
        public boolean isBuiltInRenderer() {
            return false;
        }

        @Override
        public TextureAtlasSprite getParticleTexture() {
            return FACE;
        }

        @Override
        public ItemOverrideList getOverrides() {
            return ItemOverrideList.NONE;
        }
    }

    /** Answers with the lamp's model and draws by the game's own renderer; never constructed. */
    private static class Models extends BlockRendererDispatcher {
        private IBakedModel lampModel;
        private BlockModelRenderer renderer;

        Models() {
            super(null, null);
        }

        @Override
        public BlockModelRenderer getBlockModelRenderer() {
            return renderer;
        }

        @Override
        public IBakedModel getModelForState(IBlockState state) {
            return lampModel;
        }

        @Override
        public boolean renderBlock(IBlockState state, BlockPos pos, IBlockAccess world, BufferBuilder buffer) {
            return renderer.renderModel(world, lampModel, state, pos, buffer, true);
        }
    }

    private static void set(Class<?> owner, Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Field client() throws NoSuchFieldException {
        Field field = Minecraft.class.getDeclaredField("instance");
        field.setAccessible(true);
        return field;
    }

    @BeforeAll
    static void aClientThatWasNeverStarted() throws Exception {
        Bootstrap.register();
        lamp = new Block(Material.GLASS) {
            @Override
            public boolean isOpaqueCube(IBlockState state) {
                return false;
            }
        };
        lamp.setRegistryName("test", "edge_lamp");
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Unsafe unsafe = (Unsafe) unsafeField.get(null);
        BlockColors colors = new BlockColors();
        Models models = (Models) unsafe.allocateInstance(Models.class);
        models.lampModel = new Lamp();
        models.renderer = new ForgeBlockModelRenderer(colors);
        Minecraft minecraft = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        set(Minecraft.class, minecraft, "blockRenderDispatcher", models);
        set(Minecraft.class, minecraft, "blockColors", colors);
        set(Minecraft.class, minecraft, "gameSettings", unsafe.allocateInstance(GameSettings.class));
        clientBefore = client().get(null);
        client().set(null, minecraft);
        // The mesher asks a drawer only whether it is there.
        TerrainHook.install((TerrainHook.Drawer) Proxy.newProxyInstance(TerrainHook.class.getClassLoader(),
            new Class<?>[] {TerrainHook.Drawer.class}, (proxy, method, arguments) -> {
                assertEquals("active", method.getName());
                return true;
            }));
    }

    @AfterAll
    static void noClient() throws Exception {
        TerrainHook.install(null);
        client().set(null, clientBefore);
    }

    private static final class Source implements ICubeSource {
        final Set<Long> loaded = new HashSet<>();
        final Set<Long> empty = new HashSet<>();
        public void setListener(ICubeSourceListener listener) { }
        public boolean attached() { return true; }
        public long worldIdentity() { return 1; }
        public int minCubeY() { return -64; }
        public int maxCubeY() { return 64; }
        public boolean hasSkyLight() { return true; }
        public boolean isLoaded(int x, int y, int z) { return loaded.contains(CubeKey.of(x, y, z)); }
        public long version(int x, int y, int z) { return 0; }
        public void forEachLoaded(CubeVisitor visitor) {
            for (long key : loaded) {
                visitor.visit(CubeKey.x(key), CubeKey.y(key), CubeKey.z(key));
            }
        }
        public ICubeSnapshot snapshot(int x, int y, int z) { throw new UnsupportedOperationException(); }
        public ICubicTerrainPreview terrainPreview() { return null; }
        public int cubeContent(int x, int y, int z) {
            return !isLoaded(x, y, z) ? NOT_LOADED : empty.contains(CubeKey.of(x, y, z)) ? EMPTY : HAS_BLOCKS;
        }
    }

    /**
     * Runs each job at once, on the world as it then is. A build comes back at once, or is held until released, or
     * fails; keeps how often the cube at the origin was built and the faces each of its builds had.
     */
    private final class Pool implements IClientBuildWork {
        final ArrayDeque<Task<?>> done = new ArrayDeque<>();
        int builds;
        final Map<Long, Integer> faces = new HashMap<>();
        /** Builds submitted while this is set are running until {@link #release} gives them back. */
        boolean hold;
        /** Builds submitted while this is set fail. */
        boolean fail;
        final List<Runnable> held = new ArrayList<>();
        /** Gives back the held build that is {@code index}th in the order they were submitted. */
        void release(int index) {
            held.remove(index).run();
        }
        public int threads() { return 1; }
        public int running() { return 0; }
        public int queued() { return 0; }
        public int admitted() { return 0; }
        public int finished() { return done.size(); }
        public void reprioritize(Task<?> task, long priority) { }
        public void reprioritizeAll(java.util.function.ToLongFunction<Task<?>> priority) { }
        public Task<?> poll() { return done.poll(); }
        public <R> Task<R> submit(long priority, int x, int y, int z, boolean columns, int staleOn, Job<R> job) {
            long order;
            try {
                Field sequence = Terrain.class.getDeclaredField("sequence");
                sequence.setAccessible(true);
                order = sequence.getLong(terrain);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
            long reads = 0;
            if (x == 0 && y == 0 && z == 0) {
                BuiltCube made;
                try {
                    made = new CubeMesher(false, null, new AtlasGeneration(null)).build(world, 0, 0, 0, order, null);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                builds++;
                if (!fail) {
                    faces.put(order, made.recordCount(0));
                }
                reads = made.reads;
            }
            // Put in place without its faces, which would need a GL context; what was read is the mesher's own.
            BuiltCube bare = new BuiltCube(x, y, z, order, false, false, (short) -1, 0, null, null, null, null, null,
                null, null, null, null, null, 0, reads, BuiltCube.NO_RULES);
            boolean holding = hold;
            boolean failing = fail;
            Task<R> task = new Task<R>() {
                private int state = holding ? ADMITTED : failing ? FAILED : DONE;
                private boolean cancelled;
                public int cubeX() { return x; }
                public int cubeY() { return y; }
                public int cubeZ() { return z; }
                public long priority() { return priority; }
                public int state() { return state; }
                public void cancel() { cancelled = true; }
                public boolean cancelled() { return cancelled; }
                public long snapshotVersion() { return 0; }
                @SuppressWarnings("unchecked") public R result() { return (R) bare; }
                public Throwable failure() { return failing ? new IllegalStateException("made to fail") : null; }
                public void checkpoint() { }
            };
            if (holding) {
                held.add(() -> {
                    try {
                        Field field = task.getClass().getDeclaredField("state");
                        field.setAccessible(true);
                        field.setInt(task, failing ? FAILED : DONE);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                    if (!task.cancelled()) {
                        done.add(task);
                    }
                });
            } else {
                done.add(task);
            }
            return task;
        }
    }

    private final ConnectedWorldTest.World world = new ConnectedWorldTest.World();
    private final Source source = new Source();
    private final Pool pool = new Pool();
    private Terrain terrain;

    /** The cube at the origin and all 26 around it, less the one given, if any. */
    private void hold(int[] missing) {
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    source.loaded.add(CubeKey.of(x, y, z));
                }
            }
        }
        if (missing != null) {
            source.loaded.remove(CubeKey.of(missing[0], missing[1], missing[2]));
        }
    }

    private void start() throws Exception {
        Constructor<Terrain> constructor = Terrain.class.getDeclaredConstructor(ICubeSource.class, IClientBuildWork.class);
        constructor.setAccessible(true);
        terrain = constructor.newInstance(source, pool);
        terrain.worldAttached(1);
        frame();
    }

    private void frame() throws Exception {
        for (int i = 0; i < 3; i++) {
            for (String name : new String[] {"submit", "collect"}) {
                Method method = Terrain.class.getDeclaredMethod(name);
                method.setAccessible(true);
                set(Terrain.class, terrain, "placeNanosThisFrame", 0L);
                method.invoke(terrain);
            }
        }
    }

    private void load(int[] cube) throws Exception {
        source.loaded.add(CubeKey.of(cube[0], cube[1], cube[2]));
        terrain.cubeLoaded(cube[0], cube[1], cube[2]);
        frame();
    }

    private void leave(int[] cube) throws Exception {
        source.loaded.remove(CubeKey.of(cube[0], cube[1], cube[2]));
        terrain.cubeUnloaded(cube[0], cube[1], cube[2]);
        frame();
    }

    /** Puts or takes a lamp in the cube at the origin and tells of it, without running a frame. */
    private void change(int x, int y, int z, boolean placed) {
        world.put(x, y, z, placed ? lamp.getDefaultState() : Blocks.AIR.getDefaultState(), 0);
        source.empty.remove(CubeKey.of(0, 0, 0));
        terrain.cubeChanged(0, 0, 0, ICubeSourceListener.BLOCKS | ICubeSourceListener.LIGHT, x, y, z, x, y, z);
    }

    private int kept() throws ReflectiveOperationException {
        Field field = Terrain.class.getDeclaredField("ownChanged");
        field.setAccessible(true);
        return ((LongOpenHashSet) field.get(terrain)).size();
    }

    private void lamp(int x, int y, int z) {
        world.put(x, y, z, lamp.getDefaultState(), 0);
    }

    /** The faces of the build the cube at the origin shows, -1 while it shows none. */
    private int shown() throws ReflectiveOperationException {
        Field field = Terrain.class.getDeclaredField("decided");
        field.setAccessible(true);
        return pool.faces.getOrDefault(((Long2LongMap) field.get(terrain)).get(CubeKey.of(0, 0, 0)), -1);
    }

    private void expect(int shown, int builds) throws ReflectiveOperationException {
        assertEquals(shown, shown(), "faces shown");
        assertEquals(builds, pool.builds, "builds");
    }

    /** A block broken in the middle of a cube or against its border, with a neighbor beside, above or below gone. */
    @ParameterizedTest
    @CsvSource({"5, 1,0,0", "15, 1,0,0", "5, 0,1,0", "5, 0,-1,0"})
    void aBlockBrokenAtTheEdge(int x, int dx, int dy, int dz) throws Exception {
        int[] neighbor = {dx, dy, dz};
        lamp(x, 5, 5);
        lamp(3, 8, 8);
        hold(null);
        start();
        expect(2, 1);
        leave(neighbor);
        expect(2, 1);
        change(x, 5, 5, false);
        frame();
        expect(1, 2);
        load(neighbor);
        expect(1, 2);
        assertEquals(0, kept());
    }

    @ParameterizedTest
    @CsvSource({"1,0,0", "0,1,0"})
    void aCubeSentAgainAtTheEdge(int dx, int dy, int dz) throws Exception {
        int[] neighbor = {dx, dy, dz};
        lamp(5, 5, 5);
        lamp(3, 8, 8);
        hold(null);
        start();
        leave(neighbor);
        world.put(5, 5, 5, Blocks.AIR.getDefaultState(), 0);
        load(new int[] {0, 0, 0});
        expect(1, 2);
        load(neighbor);
        expect(1, 2);
    }

    @ParameterizedTest
    @CsvSource({"1,0,0", "0,1,0"})
    void aBlockPlacedInAnEmptyCubeAtTheEdge(int dx, int dy, int dz) throws Exception {
        int[] neighbor = {dx, dy, dz};
        source.empty.add(CubeKey.of(0, 0, 0));
        hold(null);
        start();
        leave(neighbor);
        expect(-1, 0);
        change(5, 5, 5, true);
        frame();
        expect(1, 1);
        load(neighbor);
        expect(1, 1);
    }

    /**
     * A change in a neighbor reaches a cube that another missing neighbor holds back: the mesh stays, and the arrival
     * builds it although the old mesh read nothing on that side.
     */
    @Test
    void aCubeRefusedIsBuiltByTheNextArrival() throws Exception {
        int[] above = {0, 1, 0};
        lamp(5, 5, 15);
        hold(null);
        start();
        expect(1, 1);
        leave(above);
        world.put(5, 5, 16, Blocks.STONE.getDefaultState(), 0);
        terrain.cubeChanged(0, 0, 1, ICubeSourceListener.BLOCKS, 5, 5, 0, 5, 5, 0);
        frame();
        expect(1, 1);
        load(above);
        expect(0, 2);
    }

    /**
     * A build already running when its cube is refused read the cubes around it as they were: placed afterwards, it
     * says nothing of what must build the cube again.
     */
    @Test
    void aBuildRunningWhenItsCubeIsRefusedLeavesTheNextArrivalToBuildIt() throws Exception {
        int[] east = {1, 0, 0};
        lamp(5, 5, 15);
        hold(null);
        start();
        leave(east);
        pool.hold = true;
        change(7, 7, 7, true);
        frame();
        pool.hold = false;
        world.put(5, 5, 16, Blocks.STONE.getDefaultState(), 0);
        terrain.cubeChanged(0, 0, 1, ICubeSourceListener.BLOCKS, 5, 5, 0, 5, 5, 0);
        frame();
        pool.release(0);
        frame();
        expect(2, 2);
        load(east);
        expect(1, 3);
    }

    @Test
    void anOlderBuildThatComesBackLastIsDropped() throws Exception {
        lamp(5, 5, 5);
        hold(null);
        start();
        pool.hold = true;
        change(6, 5, 5, true);
        frame();
        change(7, 5, 5, true);
        frame();
        pool.release(1);
        frame();
        expect(3, 3);
        pool.release(0);
        frame();
        expect(3, 3);
    }

    /** The mesh from before the change read nothing to the south; the one built without that neighbor does. */
    @Test
    void aCubeBuiltWithoutANeighborItNowReadsIsBuiltAgainWhenItArrives() throws Exception {
        int[] south = {0, 0, 1};
        lamp(3, 8, 8);
        hold(null);
        start();
        leave(south);
        change(5, 5, 15, true);
        frame();
        expect(2, 2);
        world.put(5, 5, 16, Blocks.STONE.getDefaultState(), 0);
        load(south);
        expect(1, 3);
    }

    @Test
    void aChangeOfLightAloneAtTheEdgeBuildsTheCube() throws Exception {
        lamp(5, 5, 5);
        hold(null);
        start();
        leave(new int[] {1, 0, 0});
        terrain.cubeChanged(0, 0, 0, ICubeSourceListener.LIGHT, 5, 5, 5, 5, 5, 5);
        frame();
        expect(1, 2);
    }

    @Test
    void aFailedBuildIsNotRetriedAndTheNextArrivalBuildsTheCube() throws Exception {
        int[] east = {1, 0, 0};
        lamp(3, 8, 8);
        hold(null);
        start();
        leave(east);
        pool.fail = true;
        change(5, 5, 5, true);
        frame();
        pool.fail = false;
        frame();
        expect(1, 2);
        load(east);
        expect(2, 3);
    }

    @Test
    void aFreshJoinLeavesTheOutermostCubeUntilItsNeighborArrives() throws Exception {
        int[] neighbor = {1, 0, 0};
        lamp(5, 5, 5);
        hold(neighbor);
        start();
        expect(-1, 0);
        load(neighbor);
        expect(1, 1);
    }

    @Test
    void anEdgeThatOnlyMovesBuildsNothing() throws Exception {
        lamp(15, 5, 5);
        hold(null);
        start();
        expect(1, 1);
        for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
                leave(new int[] {1, y, z});
            }
        }
        expect(1, 1);
    }

    @Test
    void nothingIsKeptForACubeThatLeft() throws Exception {
        int[] origin = {0, 0, 0};
        int[] neighbor = {1, 0, 0};
        lamp(5, 5, 5);
        hold(null);
        start();
        leave(neighbor);
        change(6, 5, 5, true);
        assertEquals(1, kept());
        leave(origin);
        assertEquals(0, kept());
        load(origin);
        // Back as a cube never meshed: it waits for its neighbor like any other.
        expect(-1, 1);
    }

    @Test
    void nothingIsKeptFromAWorldThatWent() throws Exception {
        lamp(5, 5, 5);
        hold(null);
        start();
        leave(new int[] {1, 0, 0});
        change(6, 5, 5, true);
        assertEquals(1, kept());
        terrain.worldDetached(1);
        assertEquals(0, kept());
        terrain.worldAttached(2);
        frame();
        expect(-1, 1);
    }
}

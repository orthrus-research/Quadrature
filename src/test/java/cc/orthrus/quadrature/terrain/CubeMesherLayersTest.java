package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.Variation;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.TileCases;
import cc.orthrus.quadrature.core.terrain.FaceRecord;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import cc.orthrus.quadrature.modinterface.PositionLayers;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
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
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.model.pipeline.ForgeBlockModelRenderer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import sun.misc.Unsafe;

/**
 * A cube through the mesher itself, with a lamp's block: a face in the solid layer and a glowing one over it, in the
 * translucent layer, in one another mod adds and in one declared through the render interface. The client the mesher
 * asks for its models is one that was never started, holding only what the mesher reads of it.
 */
class CubeMesherLayersTest {

    private static final TextureAtlasSprite FACE = new ConnectedQuads.Sprite("face", 0, 0);
    private static final TextureAtlasSprite GLOW = new ConnectedQuads.Sprite("glow", 16, 0);
    private static final ConnectedTexture FACE_TILES = texture(32);
    private static final ConnectedTexture GLOW_TILES = texture(64);
    private static final int STRIDE = 28;
    /** The generation of the connection rules mods have declared, none of which an entry here names. */
    private static long generation;
    private static final Connections RULED = (Connections) Proxy.newProxyInstance(Connections.class.getClassLoader(),
        new Class<?>[] {Connections.class}, (proxy, method, arguments) -> switch (method.getName()) {
            case "appears" -> false;
            case "rules" -> rules(generation);
            default -> throw new UnsupportedOperationException(method.getName());
        });

    private static Connections.Rules rules(long at) {
        return new Connections.Rules() {
            @Override
            public long generation() {
                return at;
            }

            @Override
            public Connections.Rule get(String name) {
                return null;
            }
        };
    }

    /** Set while the declared layer's scope is open, as a mod's own code would ask. */
    private static final ThreadLocal<Boolean> MESHING = ThreadLocal.withInitial(() -> false);
    private static Block lamp;
    /** A lamp whose model throws {@link #failure} in the solid layer or, as {@link #failsSolid} says, in every other. */
    private static Block broken;
    /** A lamp that cannot give its actual state. */
    private static Block stateless;
    /** A lamp of another render type, as a fluid is, which the walk leaves to the game's dispatcher. */
    private static Block unwalked;
    /** A lamp that says which layers it draws in by where it is, and one like it whose model has nothing anywhere. */
    private static Block placed;
    private static Block blank;
    private static Object clientBefore;
    /** The light Forge's own full brightness gives a quad. */
    private static final float FULL_LIGHT = 15f * 0x20 / 0xFFFF;

    private static Throwable failure;
    private static boolean failsSolid;
    /** How brightly the glow is lit, and whether the lamp's model takes ambient occlusion. */
    private static float light;
    private static boolean occluded;
    /** The layer whose face stands past its block, and how far; {@code ""} for the declared layer. */
    private static String bulging;
    private static float bulge;

    /** Each world a lamp's block was asked for its actual state with. */
    private static final List<IBlockAccess> ASKED = new ArrayList<>();

    private final ConnectedWorldTest.World world = new ConnectedWorldTest.World();
    private AtlasGeneration atlas;

    /** Joins the lamp with itself; its tiles lie in a row of the atlas. */
    private static ConnectedTexture texture(int y) {
        TextureAtlasSprite[][] tiles = new TextureAtlasSprite[1][TileCases.COUNT];
        for (int tile = 0; tile < TileCases.COUNT; tile++) {
            tiles[0][tile] = new ConnectedQuads.Sprite("tile" + y + "/" + tile, 16 * tile, y);
        }
        return new ConnectedTexture(List.of(new ConnectedEntry(new Pixels[0], Join.ALL, Variation.ONE, Match.same(null, List.of()),
            ConnectedEntry.Covered.BREAK, null)), tiles);
    }

    /** The lamp: its face in the solid layer, the glow, made anew each time, in every other. */
    private static final class Lamp implements IBakedModel {
        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long random) {
            if (side != EnumFacing.SOUTH || state.getBlock() == Blocks.STONE || state.getBlock() == blank) {
                return List.of();
            }
            boolean solid = MinecraftForgeClient.getRenderLayer() == BlockRenderLayer.SOLID;
            if (state.getBlock() == broken && solid == failsSolid) {
                CubeMesherLayersTest.<RuntimeException>fail(failure);
            }
            if (solid) {
                BakedQuad face = ConnectedQuads.quad(FACE, EnumFacing.SOUTH, ConnectedQuads.SOUTH);
                standOut(face.getVertexData(), "solid");
                return List.of(face);
            }
            if (MinecraftForgeClient.getRenderLayer() == null && !MESHING.get()) {
                return List.of();
            }
            // Unshaded, as glows are: the test quads have no normal, so shading would make them black.
            int[] glow = ConnectedQuads.vertices(GLOW, ConnectedQuads.SOUTH);
            BlockRenderLayer layer = MinecraftForgeClient.getRenderLayer();
            standOut(glow, layer == BlockRenderLayer.TRANSLUCENT ? "translucent" : layer == AddedLayer.LAYER ? "added" : "");
            return List.of(RemadeQuadsTest.unpacked(new BakedQuad(glow, 3,
                EnumFacing.SOUTH, GLOW, false, DefaultVertexFormats.ITEM), RemadeQuadsTest.lit(), light));
        }

        @Override
        public boolean isAmbientOcclusion() {
            return occluded;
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

    /** Whether the declared layer takes the lamp, as a mod's answer that follows its models may change. */
    private static boolean glows;

    /** Where {@link #placed} and {@link #blank} lose the layers in {@link #lost}, how often each was asked. */
    private static final BlockPos NARROWED = new BlockPos(3, 4, 5);
    private static final List<BlockPos> NARROWS = new ArrayList<>();
    private static long lost;
    /** Whether the second ask at a position gives the layers back, as a block whose data changed between them does. */
    private static boolean changes;
    private static boolean narrowing;
    private static int askers;
    /** The declared layers' generation {@link Glows} states. */
    private static long declaredGeneration;
    /** Whether own terrain draws the declared layers, so the interface provides. */
    private static boolean drawing;
    /** Whether {@link Glows}'s providing scope is open, and whether it was at each ask for a position's layers. */
    private static boolean provided;
    private static final List<Boolean> PROVIDED = new ArrayList<>();

    private static final PositionLayers POSITIONS = new PositionLayers() {
        @Override
        public boolean narrows(Block block) {
            return block == placed || block == blank;
        }

        @Override
        public Asker asker(List<ModInterface.DeclaredLayer> declared) {
            assertEquals(drawing ? 1 : 0, declared.size(), "the declared layers drawn");
            askers++;
            return (world, pos, state, allowed) -> {
                boolean again = NARROWS.contains(pos);
                NARROWS.add(pos.toImmutable());
                PROVIDED.add(provided);
                return pos.equals(NARROWED) && !(changes && again) ? allowed & ~lost : allowed;
            };
        }
    };

    private static final class Glows implements ModInterface {
        @Override
        public Connections connections() {
            return RULED;
        }

        @Override
        public PositionLayers positionLayers() {
            return narrowing ? POSITIONS : PositionLayers.NONE;
        }

        private final List<DeclaredLayer> layers = List.of(new DeclaredLayer(this, "test:glow", true,
            BlockRenderLayer.CUTOUT, -1, state -> glows && state.getBlock() != Blocks.AIR));

        @Override
        public Declarations declarations() {
            return new Declarations(declaredGeneration, declaredGeneration, layers, List.of(), List.of());
        }

        @Override
        public AutoCloseable providing() {
            provided = true;
            return () -> provided = false;
        }

        @Override
        public AutoCloseable meshing(DeclaredLayer layer) {
            MESHING.set(true);
            return () -> MESHING.set(false);
        }

        @Override
        public boolean write(Contribution contribution, BufferBuilder buffer, Frame frame) {
            return false;
        }

        @Override
        public void drawingContributions() {
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void fail(Throwable thrown) throws T {
        throw (T) thrown;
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

    private static Block lampBlock(String name, EnumBlockRenderType type) {
        Block block = new Block(Material.GLASS) {
            @Override
            public boolean canRenderInLayer(IBlockState state, BlockRenderLayer layer) {
                return layer == BlockRenderLayer.SOLID || layer == BlockRenderLayer.TRANSLUCENT || layer == AddedLayer.LAYER;
            }

            @Override
            public boolean isOpaqueCube(IBlockState state) {
                return false;
            }

            @Override
            public EnumBlockRenderType getRenderType(IBlockState state) {
                return type;
            }

            @Override
            public IBlockState getActualState(IBlockState state, IBlockAccess world, BlockPos pos) {
                if (this == stateless) {
                    throw new IllegalStateException("a block without an actual state");
                }
                ASKED.add(world);
                return state;
            }
        };
        block.setRegistryName("test", name);
        return block;
    }

    @BeforeAll
    static void aClientThatWasNeverStarted() throws Exception {
        Bootstrap.register();
        lamp = lampBlock("lamp", EnumBlockRenderType.MODEL);
        broken = lampBlock("broken", EnumBlockRenderType.MODEL);
        stateless = lampBlock("stateless", EnumBlockRenderType.MODEL);
        unwalked = lampBlock("unwalked", EnumBlockRenderType.LIQUID);
        placed = lampBlock("placed", EnumBlockRenderType.MODEL);
        blank = lampBlock("blank", EnumBlockRenderType.MODEL);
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
        GameSettings settings = (GameSettings) unsafe.allocateInstance(GameSettings.class);
        settings.ambientOcclusion = 2;
        set(Minecraft.class, minecraft, "gameSettings", settings);
        clientBefore = client().get(null);
        client().set(null, minecraft);
        set(ModInterfaces.class, null, "current", new Glows());
        // The mesher asks a drawer only whether it is there.
        TerrainHook.install((TerrainHook.Drawer) Proxy.newProxyInstance(TerrainHook.class.getClassLoader(),
            new Class<?>[] {TerrainHook.Drawer.class}, (proxy, method, arguments) -> {
                assertEquals("active", method.getName());
                return drawing;
            }));
    }

    @AfterAll
    static void noClient() throws Exception {
        TerrainHook.install(null);
        set(ModInterfaces.class, null, "current", ModInterface.NONE);
        client().set(null, clientBefore);
    }

    @BeforeEach
    void aLampAsMostAre() {
        failure = new IllegalStateException("a model that fails");
        failsSolid = false;
        light = 0.007f;
        occluded = false;
        bulging = "none";
        bulge = 0;
        ASKED.clear();
        generation = 0;
        glows = true;
        NARROWS.clear();
        lost = 0;
        changes = false;
        narrowing = true;
        askers = 0;
        declaredGeneration = 1;
        drawing = true;
        PROVIDED.clear();
    }

    /** The set's bit of a kind of layer: a game layer's by its ordinal, the declared layer's after the game's. */
    private static long bit(String layer) {
        return switch (layer) {
            case "solid" -> 1L << BlockRenderLayer.SOLID.ordinal();
            case "translucent" -> 1L << BlockRenderLayer.TRANSLUCENT.ordinal();
            case "added" -> 1L << AddedLayer.LAYER.ordinal();
            default -> 1L << 32;
        };
    }

    /** A cube's geometry in each kind of layer. */
    private static Object[] layersOf(BuiltCube built) {
        return new Object[] {built.vertices(0), built.records(0), built.translucentVertices(), built.addedVertices(0),
            built.declaredVertices(0)};
    }

    private static void assertSameGeometry(Object expected, Object actual, int kind) {
        assertTrue(Arrays.deepEquals(new Object[] {expected}, new Object[] {actual}), "geometry " + kind);
    }

    private BuiltCube twoLamps(Block block) throws InterruptedException {
        world.put(NARROWED.getX(), NARROWED.getY(), NARROWED.getZ(), block.getDefaultState(), 0);
        world.put(5, 4, 5, block.getDefaultState(), 0);
        return build(false);
    }

    /** One state, asked once a block, loses a layer where its block says so and keeps it beside. */
    @ParameterizedTest
    @ValueSource(strings = {"solid", "translucent", "added", "declared"})
    void aBlockDrawsInTheLayersItKeepsWhereItIs(String layer) throws Exception {
        Object[] all = layersOf(twoLamps(lamp));
        world.put(NARROWED.getX(), NARROWED.getY(), NARROWED.getZ(), Blocks.AIR.getDefaultState(), 0);
        Object[] other = layersOf(build(false));
        assertEquals(List.of(), NARROWS, "a block that does not say is not asked");
        lost = bit(layer);
        Object[] narrowed = layersOf(twoLamps(placed));
        assertEquals(List.of(NARROWED, new BlockPos(5, 4, 5)), NARROWS);
        int kind = List.of("solid", "", "translucent", "added", "declared").indexOf(layer);
        for (int at = 0; at < all.length; at++) {
            // Solid geometry is in vertices or in face records, so both lose it.
            boolean gone = at == kind || layer.equals("solid") && at == 1;
            assertSameGeometry(gone ? other[at] : all[at], narrowed[at], at);
        }
    }

    /** Where the block's own data and the mods' code are read as they are while it is meshed. */
    @Test
    void aBlockIsAskedInsideTheProvidingScope() throws InterruptedException {
        twoLamps(placed);
        assertEquals(List.of(true, true), PROVIDED);
        assertFalse(provided, "closed after the build");
    }

    /** No declared layer is drawn then, and the game's layers are narrowed all the same. */
    @Test
    void aBlockIsAskedWhereTheInterfaceIsNotProviding() throws InterruptedException {
        drawing = false;
        Object[] all = layersOf(twoLamps(lamp));
        world.put(NARROWED.getX(), NARROWED.getY(), NARROWED.getZ(), Blocks.AIR.getDefaultState(), 0);
        Object[] other = layersOf(build(false));
        lost = bit("translucent");
        Object[] narrowed = layersOf(twoLamps(placed));
        assertEquals(List.of(NARROWED, new BlockPos(5, 4, 5)), NARROWS);
        assertEquals(List.of(false, false), PROVIDED);
        for (int at = 0; at < all.length; at++) {
            assertSameGeometry(at == 2 ? other[at] : all[at], narrowed[at], at);
        }
        assertFalse(Arrays.equals((byte[]) all[2], (byte[]) narrowed[2]), "the translucent layer lost a face");
        assertNull(narrowed[4]);
    }

    /** An asker holds what it reuses for the declared layers it was made for. */
    @Test
    void theAskerIsMadeAgainOnlyWhenTheDeclaredLayersChange() throws Exception {
        CubeMesher mesher = mesher(false);
        mesher.build(world, 0, 0, 0, 0, null);
        mesher.build(world, 0, 0, 0, 0, null);
        assertEquals(1, askers);
        declaredGeneration = 2;
        mesher.build(world, 0, 0, 0, 0, null);
        assertEquals(2, askers);
    }

    @Test
    void narrowingIsTheSameWithLayersKeptOrAsked() throws Exception {
        lost = bit("translucent") | bit("declared");
        Object[] kept = layersOf(twoLamps(placed));
        CubeMesher asking = mesher(false);
        set(CubeMesher.class, asking, "keepLayers", false);
        Object[] asked = layersOf(asking.build(world, 0, 0, 0, 0, null));
        for (int at = 0; at < kept.length; at++) {
            assertSameGeometry(kept[at], asked[at], at);
        }
    }

    @Test
    void whereNoBlockCanSayTheCubeIsAsBefore() throws Exception {
        Object[] before = layersOf(twoLamps(lamp));
        narrowing = false;
        lost = -1;
        Object[] without = layersOf(twoLamps(placed));
        assertEquals(List.of(), NARROWS);
        for (int at = 0; at < before.length; at++) {
            assertSameGeometry(before[at], without[at], at);
        }
    }

    /** What the layer check finds of a removed layer: nothing where the model has nothing, else the face lost. */
    @ParameterizedTest
    @ValueSource(strings = {"solid", "translucent", "added", "declared"})
    void theLayerCheckFindsALayerRemovedWrongly(String layer) throws Exception {
        lost = bit(layer);
        CubeMesher mesher = mesher(false);
        mesher.checkRemoved = true;
        long drawn = CubeMesher.REMOVED_DRAWN.sum();
        long wrong = CubeMesher.REMOVED_WRONG.sum();
        long vertices = CubeMesher.REMOVED_VERTICES.sum();
        world.put(NARROWED.getX(), NARROWED.getY(), NARROWED.getZ(), blank.getDefaultState(), 0);
        mesher.build(world, 0, 0, 0, 0, null);
        assertEquals(drawn + 1, CubeMesher.REMOVED_DRAWN.sum());
        assertEquals(wrong, CubeMesher.REMOVED_WRONG.sum(), "a layer with nothing in it was rightly removed");
        world.put(NARROWED.getX(), NARROWED.getY(), NARROWED.getZ(), placed.getDefaultState(), 0);
        NARROWS.clear();
        mesher.build(world, 0, 0, 0, 0, null);
        assertEquals(wrong + 1, CubeMesher.REMOVED_WRONG.sum());
        assertEquals(vertices + 4, CubeMesher.REMOVED_VERTICES.sum());
        changes = true;
        NARROWS.clear();
        mesher.build(world, 0, 0, 0, 0, null);
        assertEquals(drawn + 3, CubeMesher.REMOVED_DRAWN.sum());
        assertEquals(wrong + 1, CubeMesher.REMOVED_WRONG.sum(), "a layer the second ask keeps was not wrongly removed");
    }

    /** What a mod answers may change with the models, which a resource reload swaps. */
    @Test
    void aResourceReloadAsksTheDeclaredLayersAgain() throws InterruptedException {
        world.put(1, 1, 1, lamp.getDefaultState(), 0);
        CubeMesher mesher = mesher(false);
        glows = false;
        assertNull(mesher.build(world, 0, 0, 0, 0, null).declaredVertices(0));
        glows = true;
        CubeMesher.layerGenerationNow++;
        assertEquals(4 * STRIDE, mesher.build(world, 0, 0, 0, 0, null).declaredVertices(0).length);
    }

    /** Moves a south face's vertices {@link #bulge} farther south, where {@code layer} is the one that stands out. */
    private static void standOut(int[] vertices, String layer) {
        if (layer.equals(bulging)) {
            for (int at = 2; at < vertices.length; at += vertices.length / 4) {
                vertices[at] = Float.floatToRawIntBits(Float.intBitsToFloat(vertices[at]) + bulge);
            }
        }
    }

    /** What stands out of the cube in any layer is found, and nothing is where all lies inside it. */
    @ParameterizedTest
    @ValueSource(strings = {"solid", "translucent", "added", ""})
    void aCubeKnowsHowFarAnyLayerStandsPastItsBorder(String layer) throws InterruptedException {
        world.put(1, 1, 15, lamp.getDefaultState(), 0);
        assertEquals(0, build(false).overhang());
        bulging = layer;
        bulge = 0.5f;
        assertEquals(8, build(false).overhang());
        bulge = 2;
        assertEquals(16, build(false).overhang());
    }

    /**
     * With targets on, the faces kept as vertices carry their quad's header and are longer; the other layers' are as
     * before. One kept quad read at the shorter stride runs past the end, and more read headers and colors as positions.
     */
    @ParameterizedTest
    @CsvSource({"solid,1", "solid,7", "translucent,1", "added,1", "'',1"})
    void theOverhangIsReadAsEachLayerIsKeptWithTargetsOn(String layer, int blocks) throws InterruptedException {
        for (int x = 0; x < blocks; x++) {
            world.put(2 * x + 1, 1, 15, lamp.getDefaultState(), 0);
        }
        bulging = "none";
        assertEquals(0, buildWithTargets().overhang());
        bulging = layer;
        bulge = 0.5f;
        BuiltCube built = buildWithTargets();
        assertEquals(8, built.overhang());
    }

    private BuiltCube buildWithTargets() throws InterruptedException {
        atlas = new AtlasGeneration(null);
        return new CubeMesher(false, null, atlas, true).build(world, 0, 0, 0, 0, null);
    }

    /**
     * A declared layer drawn by position counts toward the overhang where its block keeps it there, and not where its
     * block removes it, with targets on and off.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aDeclaredLayerDrawnByPositionCountsWhereItIsDrawn(boolean targets) throws InterruptedException {
        world.put(NARROWED.getX(), NARROWED.getY(), NARROWED.getZ(), placed.getDefaultState(), 0);
        bulging = "";
        // Its south face stands at z = 6: this puts it half a block past the cube's border.
        bulge = 10.5f;
        atlas = new AtlasGeneration(null);
        CubeMesher mesher = new CubeMesher(false, null, atlas, targets);
        BuiltCube kept = mesher.build(world, 0, 0, 0, 0, null);
        assertEquals(4 * STRIDE, kept.declaredVertices(0).length);
        assertEquals(8, kept.overhang());
        lost = bit("declared");
        BuiltCube removed = mesher.build(world, 0, 0, 0, 0, null);
        assertNull(removed.declaredVertices(0));
        assertEquals(0, removed.overhang());
    }

    /** A rule declared or closed can move a see-through tile with no block changed: the shape counts it too. */
    @Test
    void aCubeCarriesTheRulesItWasBuiltByAndItsShapeFollowsThem() throws InterruptedException {
        world.put(1, 1, 1, lamp.getDefaultState(), 0);
        BuiltCube before = build(true);
        generation = 1;
        BuiltCube after = build(true);
        assertEquals(0, before.rules);
        assertEquals(1, after.rules);
        assertNotEquals(before.geometry, after.geometry);
        assertEquals(BuiltCube.NO_RULES, build(false).rules);
    }

    /** A mod may keep what it read of a world while it is handed the same one, so a later build must be another. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void eachBuildHandsTheModelsAWorldOfItsOwn(boolean joined) throws InterruptedException {
        world.put(1, 1, 1, lamp.getDefaultState(), 0);
        CubeMesher mesher = mesher(joined);
        mesher.build(world, 0, 0, 0, 0, null);
        List<IBlockAccess> first = List.copyOf(ASKED);
        ASKED.clear();
        mesher.build(world, 0, 0, 0, 0, null);
        assertFalse(first.isEmpty());
        assertEquals(first.size(), ASKED.size());
        first.forEach(asked -> assertSame(first.get(0), asked, "one world for the whole build"));
        ASKED.forEach(asked -> assertSame(ASKED.get(0), asked, "one world for the whole build"));
        assertNotSame(first.get(0), ASKED.get(0));
    }

    private CubeMesher mesher(boolean joined) {
        atlas = new AtlasGeneration(joined
            ? new ConnectedTable(Map.of(FACE, FACE_TILES, GLOW, GLOW_TILES)) : null);
        return new CubeMesher(false, null, atlas);
    }

    private BuiltCube build(boolean joined) throws InterruptedException {
        return mesher(joined).build(world, 0, 0, 0, 0, null);
    }

    /** Which tile of a row the first quad of these vertices shows. */
    private static int tile(byte[] vertices, int row) {
        ByteBuffer data = ByteBuffer.wrap(vertices).order(ByteOrder.nativeOrder());
        float u = 0;
        float v = 0;
        for (int vertex = 0; vertex < 4; vertex++) {
            u += data.getFloat(vertex * STRIDE + 16) * 1024 / 4;
            v += data.getFloat(vertex * STRIDE + 20) * 1024 / 4;
        }
        assertEquals(row + 8, v, 0.5f, "the row of the atlas its picture lies in");
        return (int) (u / 16);
    }

    /** Which tile the only face of the solid layer shows. */
    private int faceTile(BuiltCube built) {
        assertEquals(1, built.recordCount(0));
        int rectangle = FaceRecord.sprite(built.records(0), 0);
        float[] values = atlas.rectangles.values();
        assertEquals(32 + 8, (values[rectangle * 4 + 1] + values[rectangle * 4 + 3]) * 512, 0.5f);
        return (int) ((values[rectangle * 4] + values[rectangle * 4 + 2]) * 512 / 16);
    }

    private byte[] glow(BuiltCube built, String layer) {
        return switch (layer) {
            case "translucent" -> built.translucentVertices();
            case "added" -> built.addedVertices(0);
            default -> built.declaredVertices(0);
        };
    }

    /** Lamps on both sides of a corner of the cube: the one inside shows what the ones in the next cubes make of it. */
    private void lamps(int[]... places) {
        for (int[] place : places) {
            world.put(place[0], place[1], place[2], lamp.getDefaultState(), 0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"translucent", "added", "declared"})
    void aGlowShowsTheTileOfTheFaceUnderIt(String layer) throws Exception {
        lamps(new int[] {15, 15, 5});
        BuiltCube alone = build(true);
        assertEquals(TileCases.of(0), faceTile(alone));
        assertEquals(TileCases.of(0), tile(glow(alone, layer), 64));
        // The other three lie in the cubes beside this one.
        lamps(new int[] {16, 15, 5}, new int[] {15, 16, 5}, new int[] {16, 16, 5});
        BuiltCube joined = build(true);
        assertEquals(TileCases.of(TileCases.RIGHT | TileCases.TOP | TileCases.TOP_RIGHT), faceTile(joined));
        assertEquals(faceTile(joined), tile(glow(joined, layer), 64));
    }

    /** The other end of the cube, and a lamp with one neighbor, in the cube beside its own. */
    @ParameterizedTest
    @ValueSource(strings = {"translucent", "added", "declared"})
    void aGlowJoinsAcrossTheLeastCornerAndAcrossOneSide(String layer) throws Exception {
        lamps(new int[] {0, 0, 5}, new int[] {-1, 0, 5});
        BuiltCube beside = build(true);
        assertEquals(TileCases.of(TileCases.LEFT), faceTile(beside));
        assertEquals(faceTile(beside), tile(glow(beside, layer), 64));
        lamps(new int[] {0, -1, 5}, new int[] {-1, -1, 5});
        BuiltCube corner = build(true);
        assertEquals(TileCases.of(TileCases.LEFT | TileCases.BOTTOM | TileCases.BOTTOM_LEFT), faceTile(corner));
        assertEquals(faceTile(corner), tile(glow(corner, layer), 64));
    }

    @ParameterizedTest
    @CsvSource({"translucent, false, 0.007", "added, false, 0.007", "declared, false, 0.007",
        "translucent, true, 0.007", "added, true, 0.007", "declared, true, 0.007",
        "translucent, false, 1", "added, false, 1", "declared, false, 1",
        "translucent, true, 1", "added, true, 1", "declared, true, 1"})
    void joiningChangesOnlyThePictureOfAGlow(String layer, boolean occlusion, float brightness) throws Exception {
        light = brightness == 1 ? FULL_LIGHT : brightness;
        lamps(new int[] {15, 15, 5}, new int[] {14, 15, 5}, new int[] {3, 4, 5});
        // Darkens a corner of the last one's face where the model takes ambient occlusion.
        world.put(4, 5, 6, Blocks.STONE.getDefaultState(), 0);
        byte[] flat = glow(build(false), layer);
        occluded = occlusion;
        byte[] plain = glow(build(false), layer);
        assertEquals(occlusion, !Arrays.equals(flat, plain), "whether the stone darkens the glow");
        byte[] joined = glow(build(true), layer);
        if (brightness == 1) {
            ByteBuffer data = ByteBuffer.wrap(joined).order(ByteOrder.nativeOrder());
            assertEquals(240, data.getShort(24));
            assertEquals(240, data.getShort(26));
        }
        assertEquals(3 * 4 * STRIDE, plain.length);
        assertEquals(plain.length, joined.length);
        int pictures = 0;
        for (int at = 0; at < plain.length; at++) {
            int field = at % STRIDE;
            if (field >= 16 && field < 24) {
                pictures += plain[at] == joined[at] ? 0 : 1;
            } else {
                assertEquals(plain[at], joined[at], "byte " + field + " of vertex " + at / STRIDE);
            }
        }
        assertNotEquals(0, pictures);
    }

    /** A model that fails in a layer, with an exception or an error, loses its own block there and moves no other. */
    @ParameterizedTest
    @CsvSource({"translucent, false", "added, false", "declared, false",
        "translucent, true", "added, true", "declared, true"})
    void aFailingModelMovesNoOther(String layer, boolean error) throws Exception {
        if (error) {
            failure = new NoSuchMethodError("a model made for another version");
        }
        world.put(9, 9, 9, unwalked.getDefaultState(), 0);
        byte[] without = glow(build(true), layer);
        world.put(3, 3, 3, broken.getDefaultState(), 0);
        assertEquals(4 * STRIDE, without.length);
        assertArrayEquals(without, glow(build(true), layer));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aModelThatFailsInTheSolidLayerMovesNoOther(boolean error) throws Exception {
        if (error) {
            failure = new NoSuchMethodError("a model made for another version");
        }
        failsSolid = true;
        world.put(9, 9, 9, unwalked.getDefaultState(), 0);
        BuiltCube without = build(true);
        world.put(3, 3, 3, broken.getDefaultState(), 0);
        BuiltCube with = build(true);
        assertNotEquals(0, without.recordCount(0) + without.vertexCount(0));
        assertArrayEquals(without.records(0), with.records(0));
        assertArrayEquals(without.vertices(0), with.vertices(0));
    }

    /** What is wrong then is not the block. */
    @Test
    void aLackOfMemoryPassesAsItIs() {
        failure = new OutOfMemoryError("a test's");
        world.put(3, 3, 3, broken.getDefaultState(), 0);
        assertSame(failure, assertThrows(OutOfMemoryError.class, () -> build(true)));
        failsSolid = true;
        assertSame(failure, assertThrows(OutOfMemoryError.class, () -> build(true)));
    }

    /** As the game does it, in the solid layer and in those of its glow. */
    @ParameterizedTest
    @ValueSource(strings = {"translucent", "added", "declared"})
    void aBlockWithoutAnActualStateIsDrawnWithTheStateItHas(String layer) throws Exception {
        lamps(new int[] {3, 4, 5});
        BuiltCube expected = build(true);
        world.put(3, 4, 5, stateless.getDefaultState(), 0);
        BuiltCube drawn = build(true);
        assertEquals(faceTile(expected), faceTile(drawn));
        assertArrayEquals(glow(expected, layer), glow(drawn, layer));
    }
}

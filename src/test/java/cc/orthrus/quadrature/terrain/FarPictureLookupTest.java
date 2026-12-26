package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import cc.orthrus.quadrature.core.connected.BlockEntry;
import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.FarPicture;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.Variation;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.ForgeModContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Which picture something that draws from afar is answered with for a block's face. */
class FarPictureLookupTest {

    private static Field current;
    private Object before;
    private boolean declared;
    private long generation;

    private final TextureAtlasSprite plain = new ConnectedQuads.Sprite("plain", 0, 0);
    private final BakedQuad south = ConnectedQuads.quad(plain, EnumFacing.SOUTH, ConnectedQuads.SOUTH);
    private final IBlockState stone = Blocks.STONE.getDefaultState();
    private final FarPicture first = picture(1);
    private final FarPicture second = picture(2);

    @BeforeAll
    static void registerTheGamesBlocks() throws ReflectiveOperationException {
        Bootstrap.register();
        current = ModInterfaces.class.getDeclaredField("current");
        current.setAccessible(true);
    }

    @BeforeEach
    void modsThatDeclareOneRule() throws ReflectiveOperationException {
        before = current.get(null);
        Connections connections = new Connections() {
            @Override
            public Rules rules() {
                return new Rules() {
                    @Override
                    public long generation() {
                        return generation;
                    }

                    @Override
                    public Rule get(String name) {
                        return declared && name.equals("mymod:wires")
                            ? (world, pos, state, other, otherState, face) -> false : null;
                    }
                };
            }
        };
        current.set(null, Proxy.newProxyInstance(ModInterface.class.getClassLoader(),
            new Class<?>[] {ModInterface.class}, (proxy, method, arguments) -> connections));
    }

    @AfterEach
    void leaveNothing() throws ReflectiveOperationException {
        current.set(null, before);
        AtlasGeneration.publish(new AtlasGeneration(null));
    }

    private static FarPicture picture(int color) {
        Pixels pixels = new Pixels(1, 1, new int[] {color});
        return new FarPicture(pixels, color);
    }

    private static ConnectedEntry entry(Join join, Match with, List<BlockEntry> on) {
        return new ConnectedEntry(new Pixels[0], join, Variation.ONE, with, ConnectedEntry.Covered.BREAK, on);
    }

    private static ConnectedEntry entry(List<BlockEntry> on) {
        return entry(Join.ALL, Match.same(null, List.of()), on);
    }

    private void publish(List<ConnectedEntry> entries, FarPicture... far) {
        TextureAtlasSprite[][] tiles = new TextureAtlasSprite[entries.size()][0];
        AtlasGeneration.publish(new AtlasGeneration(
            new ConnectedTable(Map.of(plain, new ConnectedTexture(entries, tiles, far)))));
    }

    private static List<BlockEntry> only(String block) {
        return List.of(new BlockEntry(block, Map.of()));
    }

    @Test
    void theFirstEntryThatAppliesToTheState() {
        publish(List.of(entry(only("minecraft:dirt")), entry(only("minecraft:stone")), entry(null)),
            picture(3), first, second);
        assertSame(first, TerrainHook.farPicture(stone, south));
        assertSame(second, TerrainHook.farPicture(Blocks.GRAVEL.getDefaultState(), south));
    }

    @Test
    void noEntryForTheStateKeepsThePlainTexture() {
        publish(List.of(entry(only("minecraft:dirt"))), first);
        assertNull(TerrainHook.farPicture(stone, south));
    }

    @Test
    void anEntryThatNeverJoinsKeepsThePlainTextureAndNoLaterOneIsAsked() {
        publish(List.of(entry(Join.NONE, Match.same(null, List.of()), null), entry(null)), null, second);
        assertNull(TerrainHook.farPicture(stone, south));
    }

    @Test
    void aRuleEntryCountsOnlyWhileItsRuleIsDeclared() {
        publish(List.of(entry(Join.ALL, new Match.Rule("mymod:wires"), null), entry(only("minecraft:dirt"))),
            first, second);
        long was = TerrainHook.farPictureGeneration();
        assertNull(TerrainHook.farPicture(stone, south));
        declared = true;
        generation++;
        assertNotEquals(was, TerrainHook.farPictureGeneration());
        assertSame(first, TerrainHook.farPicture(stone, south));
        declared = false;
        generation++;
        assertNotEquals(was, TerrainHook.farPictureGeneration());
        assertNull(TerrainHook.farPicture(stone, south));
        // While it is not declared, the next usable entry is, as in near terrain.
        assertSame(second, TerrainHook.farPicture(Blocks.DIRT.getDefaultState(), south));
    }

    @Test
    void aQuadNearTerrainWouldNotDrawJoinedKeepsThePlainTexture() {
        publish(List.of(entry(null)), first);
        float[][] half = {{0, 0.5f, 1, 0, 0.5f}, {0, 0, 1, 0, 1}, {1, 0, 1, 1, 1}, {1, 0.5f, 1, 1, 0.5f}};
        assertNull(TerrainHook.farPicture(stone, ConnectedQuads.quad(plain, EnumFacing.SOUTH, half)));
        assertNull(TerrainHook.farPicture(stone, ConnectedQuads.quad(
            new ConnectedQuads.Sprite("other", 16, 0), EnumFacing.SOUTH, ConnectedQuads.SOUTH)));
        AtlasGeneration.publish(new AtlasGeneration(null));
        assertNull(TerrainHook.farPicture(stone, south));
    }

    @Test
    void nothingIsJoinedWhileNearTerrainJoinsNothing() {
        publish(List.of(entry(null)), first);
        long joined = TerrainHook.farPictureGeneration();
        boolean pipeline = ForgeModContainer.forgeLightPipelineEnabled;
        try {
            ForgeModContainer.forgeLightPipelineEnabled = false;
            assertNull(TerrainHook.farPicture(stone, south));
            assertNotEquals(joined, TerrainHook.farPictureGeneration());
        } finally {
            ForgeModContainer.forgeLightPipelineEnabled = pipeline;
        }
        assertSame(first, TerrainHook.farPicture(stone, south));
        assertEquals(joined, TerrainHook.farPictureGeneration());
    }

    @Test
    void aReloadAnswersFromTheNewAtlas() {
        publish(List.of(entry(null)), first);
        Object was = TerrainHook.stitching();
        assertSame(first, TerrainHook.farPicture(stone, south));
        publish(List.of(entry(null)), second);
        assertNotSame(was, TerrainHook.stitching());
        assertSame(second, TerrainHook.farPicture(stone, south));
    }
}

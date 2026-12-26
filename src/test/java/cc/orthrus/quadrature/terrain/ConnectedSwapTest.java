package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import cc.orthrus.quadrature.core.connected.BlockEntry;
import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.FaceFrame;
import cc.orthrus.quadrature.core.connected.Variation;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.TileCases;
import cc.orthrus.quadrature.core.terrain.TouchingSides;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The tile a quad is given among its neighbors, and that what was read of the cubes around is noted. */
class ConnectedSwapTest {

    private final TextureAtlasSprite plain = new ConnectedQuads.Sprite("plain", 0, 0);
    private final BakedQuad south = ConnectedQuads.quad(plain, EnumFacing.SOUTH, ConnectedQuads.SOUTH);
    private final ConnectedWorldTest.World world = new ConnectedWorldTest.World();
    private final SideReads reads = new SideReads(world, 0, 0, 0);

    @BeforeAll
    static void registerTheGamesBlocks() {
        Bootstrap.register();
    }

    private ConnectedSwap swap(ConnectedTexture texture) {
        return new ConnectedSwap(new ConnectedTable(Map.of(plain, texture)), reads);
    }

    @Test
    void theNeighborsChooseTheTileAndACubeAcrossTheCornerIsNoted() {
        ConnectedTexture texture = ConnectedQuads.texture(ConnectedQuads.entry());
        ConnectedSwap swap = swap(texture);
        BlockPos pos = new BlockPos(15, 15, 5);
        world.put(15, 15, 5, Blocks.STONE.getDefaultState(), 0);
        assertSame(texture.tiles()[0][TileCases.of(0)], swap.swap(south, pos).getSprite());
        assertEquals(0, reads.blocks() & TouchingSides.bit(1, 1, 0));
        world.put(16, 15, 5, Blocks.STONE.getDefaultState(), 0);
        world.put(15, 16, 5, Blocks.STONE.getDefaultState(), 0);
        int sides = TileCases.RIGHT | TileCases.TOP;
        assertSame(texture.tiles()[0][TileCases.of(sides)], swap.swap(south, pos).getSprite());
        // With both sides joined the corner is asked for, in the cube that shares only an edge.
        assertEquals(TouchingSides.bit(1, 1, 0), reads.blocks() & TouchingSides.bit(1, 1, 0));
        world.put(16, 16, 5, Blocks.STONE.getDefaultState(), 0);
        assertSame(texture.tiles()[0][TileCases.of(sides | TileCases.TOP_RIGHT)], swap.swap(south, pos).getSprite());
        assertEquals(3, swap.swapped);
    }

    @Test
    void theFirstEntryThatAdmitsTheBlockIsUsedAndNoneLeavesThePlainQuad() {
        ConnectedEntry glass = new ConnectedEntry(new Pixels[0], Join.ALL, Variation.ONE, Match.same(null, List.of()), ConnectedEntry.Covered.BREAK,
            List.of(new BlockEntry("minecraft:glass", Map.of())));
        ConnectedEntry stone = new ConnectedEntry(new Pixels[0], Join.ALL, Variation.ONE, Match.same(null, List.of()), ConnectedEntry.Covered.BREAK,
            List.of(new BlockEntry("minecraft:stone", Map.of())));
        ConnectedTexture texture = ConnectedQuads.texture(glass, stone);
        ConnectedSwap swap = swap(texture);
        world.put(1, 1, 1, Blocks.STONE.getDefaultState(), 0);
        world.put(3, 1, 1, Blocks.DIRT.getDefaultState(), 0);
        assertSame(texture.tiles()[1][TileCases.of(0)], swap.swap(south, new BlockPos(1, 1, 1)).getSprite());
        assertSame(south, swap.swap(south, new BlockPos(3, 1, 1)));
    }

    @Test
    void anotherTexturesQuadIsLeftAloneAndReadsNothing() {
        BakedQuad other = ConnectedQuads.quad(new ConnectedQuads.Sprite("other", 32, 0), EnumFacing.SOUTH, ConnectedQuads.SOUTH);
        assertSame(other, swap(ConnectedQuads.texture(ConnectedQuads.entry())).swap(other, new BlockPos(15, 15, 5)));
        assertEquals(0, reads.blocks());
    }

    /** Counts how often its place in the atlas is asked for: to make a tile's quad, and to look a face over. */
    private static final class CountingSprite extends TextureAtlasSprite {
        private int asked;

        CountingSprite() {
            super("counting");
            setIconWidth(16);
            setIconHeight(16);
            initSprite(1024, 1024, 0, 0, false);
        }

        @Override
        public float getMinU() {
            asked++;
            return super.getMinU();
        }
    }

    /** Once the shared store is full it looks each quad over again, which a quad met before must be spared. */
    @Test
    void aQuadMadeAnewIsNotLookedOverAgain() {
        CountingSprite sprite = new CountingSprite();
        ConnectedTexture texture = ConnectedQuads.texture(ConnectedQuads.entry());
        ConnectedTable table = new ConnectedTable(Map.of(sprite, texture));
        int[] vertices = ConnectedQuads.vertices(sprite, ConnectedQuads.SOUTH);
        for (int tint = 0; tint < JoinedQuads.MOST_FACES; tint++) {
            table.quads.face(new BakedQuad(vertices, tint, EnumFacing.SOUTH, sprite, true, DefaultVertexFormats.ITEM),
                texture);
        }
        assertEquals(JoinedQuads.MOST_FACES, table.quads.facesKept());
        BakedQuad model = new BakedQuad(vertices, -1, EnumFacing.SOUTH, sprite, true, DefaultVertexFormats.ITEM);
        BakedQuad first = RemadeQuadsTest.unpacked(model, RemadeQuadsTest.lit(), 0.007f);
        BakedQuad anew = RemadeQuadsTest.unpacked(model, RemadeQuadsTest.lit(), 0.007f);
        ConnectedSwap swap = new ConnectedSwap(table, reads);
        BlockPos pos = new BlockPos(1, 1, 1);
        world.put(1, 1, 1, Blocks.STONE.getDefaultState(), 0);
        swap.swap(first, pos);
        sprite.asked = 0;
        swap.swap(first, pos);
        int forTheTileAlone = sprite.asked;
        sprite.asked = 0;
        assertSame(texture.tiles()[0][TileCases.of(0)], swap.swap(anew, pos).getSprite());
        assertEquals(forTheTileAlone, sprite.asked);
    }

    @Test
    void theNextCubesBuildReadsItsNeighborsAnew() {
        ConnectedTexture texture = ConnectedQuads.texture(ConnectedQuads.entry());
        ConnectedSwap swap = swap(texture);
        BlockPos pos = new BlockPos(1, 1, 1);
        world.put(1, 1, 1, Blocks.STONE.getDefaultState(), 0);
        swap.beginCube(reads, 0, 0, 0);
        assertSame(texture.tiles()[0][TileCases.of(0)], swap.swap(south, pos).getSprite());
        world.put(2, 1, 1, Blocks.STONE.getDefaultState(), 0);
        swap.beginCube(reads, 0, 0, 0);
        assertSame(texture.tiles()[0][TileCases.of(TileCases.RIGHT)], swap.swap(south, pos).getSprite());
    }

    /** A see-through tile can be chosen by any of the cubes around, and by each of them alone. */
    @Test
    void theShapeFollowsEveryCubeAroundThatWasReadForIt() {
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0 && dz == 0) {
                        continue;
                    }
                    world.changed = null;
                    long before = CubeMesher.geometry(world, TouchingSides.bit(dx, dy, dz));
                    world.changed = new BlockPos(dx, dy, dz);
                    assertNotEquals(before, CubeMesher.geometry(world, TouchingSides.bit(dx, dy, dz)),
                        world.changed.toString());
                }
            }
        }
    }

    /** A corner across an edge of the cube opens or closes a see-through face there, and so its shadow. */
    @Test
    void aSeeThroughFacesShapeFollowsTheCubesItsTileWasChosenBy() {
        world.put(15, 15, 5, Blocks.GLASS.getDefaultState(), 0);
        world.put(16, 15, 5, Blocks.GLASS.getDefaultState(), 0);
        world.put(15, 16, 5, Blocks.GLASS.getDefaultState(), 0);
        ConnectedSwap swap = swap(ConnectedQuads.texture(ConnectedQuads.entry()));
        BlockPos pos = new BlockPos(15, 15, 5);
        swap.beginCube(reads, 0, 0, 0);
        swap.layer(0);
        swap.swap(south, pos);
        assertEquals(0, reads.shape(), "a solid face casts the same shadow whatever its tile");
        // The same build: what the solid face asked must be read again, or it decides no shape.
        reads.getBlockState(new BlockPos(-1, -1, 5));
        swap.layer(1);
        swap.swap(south, pos);
        int corner = TouchingSides.bit(1, 1, 0);
        assertEquals(corner, reads.shape() & corner);
        assertEquals(0, reads.shape() & TouchingSides.bit(-1, -1, 0), "read for something else");
        assertEquals(TouchingSides.bit(-1, -1, 0) | corner, reads.blocks() & (TouchingSides.bit(-1, -1, 0) | corner));

        long before = CubeMesher.geometry(world, reads.shape());
        long without = CubeMesher.geometry(world, 0);
        world.changed = new BlockPos(1, 1, 0);
        assertNotEquals(before, CubeMesher.geometry(world, reads.shape()));
        assertEquals(without, CubeMesher.geometry(world, 0));
        world.changed = new BlockPos(-1, -1, 0);
        assertEquals(before, CubeMesher.geometry(world, reads.shape()));
        world.changed = new BlockPos(1, 0, 0);
        assertNotEquals(without, CubeMesher.geometry(world, 0));
    }

    private static ConnectedEntry styled(Join join, Variation variation) {
        return new ConnectedEntry(new Pixels[0], join, variation, Match.same(null, List.of()),
            ConnectedEntry.Covered.BREAK, null);
    }

    /** The place a join by two sides gives a face, among a block's neighbors along the three axes. */
    private int placed(BakedQuad quad, ConnectedTexture texture, int x, int y, int z) {
        world.put(8, 8, 8, Blocks.STONE.getDefaultState(), 0);
        world.put(8 + x, 8 + y, 8 + z, Blocks.STONE.getDefaultState(), 0);
        TextureAtlasSprite shown = swap(texture).swap(quad, new BlockPos(8, 8, 8)).getSprite();
        world.put(8 + x, 8 + y, 8 + z, Blocks.AIR.getDefaultState(), 0);
        return Arrays.asList(texture.tiles()[0]).indexOf(shown);
    }

    @Test
    void aPillarOnItsSideJoinsAlongItsAxisAndATopFaceEastAndWest() {
        // The south face of a pillar lying east to west: the picture's down is the world's west.
        float[][] turned = {{0, 1, 1, 0, 1}, {0, 0, 1, 1, 1}, {1, 0, 1, 1, 0}, {1, 1, 1, 0, 0}};
        BakedQuad side = ConnectedQuads.quad(plain, EnumFacing.SOUTH, turned);
        ConnectedTexture pillar = ConnectedQuads.texture(styled(Join.VERTICAL, Variation.ONE));
        // Places: neither, below or right, above or left, both.
        assertEquals(1, placed(side, pillar, -1, 0, 0));
        assertEquals(2, placed(side, pillar, 1, 0, 0));
        assertEquals(0, placed(side, pillar, 0, 1, 0));
        float[][] up = {{0, 1, 0, 0, 0}, {0, 1, 1, 0, 1}, {1, 1, 1, 1, 1}, {1, 1, 0, 1, 0}};
        BakedQuad top = ConnectedQuads.quad(plain, EnumFacing.UP, up);
        ConnectedTexture shelf = ConnectedQuads.texture(styled(Join.HORIZONTAL, Variation.ONE));
        assertEquals(1, placed(top, shelf, 1, 0, 0));
        assertEquals(2, placed(top, shelf, -1, 0, 0));
        assertEquals(0, placed(top, shelf, 0, 0, 1));
    }

    @Test
    void thePictureFollowsTheBlockAndItsTilesTheNeighbors() {
        Variation four = Variation.random(new int[] {1, 1, 1, 1}, 7, true);
        ConnectedTexture texture = ConnectedQuads.texture(styled(Join.HORIZONTAL, four));
        world.put(-17, 15, 23, Blocks.STONE.getDefaultState(), 0);
        world.put(-16, 15, 23, Blocks.STONE.getDefaultState(), 0);
        int picture = four.pick(-17, 15, 23, new FaceFrame(1, 0, 0, 0, -1, 0), 3);
        assertSame(texture.tiles()[0][picture * 4 + 1],
            swap(texture).swap(south, new BlockPos(-17, 15, 23)).getSprite());
        ConnectedTexture mural = ConnectedQuads.texture(styled(Join.NONE, Variation.repeat(3, 2)));
        // Block (-17, 15) on a south face: column of -17 in 3, row of -15 in 2.
        assertSame(mural.tiles()[0][1 * 3 + 1], swap(mural).swap(south, new BlockPos(-17, 15, 23)).getSprite());
    }

    /** The entries of a texture need not have as many tiles as each other. */
    @Test
    void anEntryAfterOneWithFewTilesShowsItsOwn() {
        ConnectedTexture texture = ConnectedQuads.texture(
            new ConnectedEntry(new Pixels[0], Join.HORIZONTAL, Variation.ONE, Match.same(null, List.of()),
                ConnectedEntry.Covered.BREAK, List.of(new BlockEntry("minecraft:glass", Map.of()))),
            styled(Join.VERTICAL, Variation.ONE));
        world.put(1, 1, 1, Blocks.STONE.getDefaultState(), 0);
        assertSame(texture.tiles()[1][0], swap(texture).swap(south, new BlockPos(1, 1, 1)).getSprite());
    }
}

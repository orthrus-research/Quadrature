package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.BlockEntry;
import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.TileCases;
import cc.orthrus.quadrature.core.connected.Variation;
import cc.orthrus.quadrature.modinterface.Connections;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.annotation.Nullable;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.common.property.IExtendedBlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Entries that name a mod's rule, and blocks that show another state than the stored one. */
class ConnectedRulesTest {

    /** What mods say: rules by name, and one block that shows another state. */
    private static final class Mods implements Connections {
        final Map<String, Rule> rules = new HashMap<>();
        long generation;
        /** The block that shows {@link #showing}, to its own face and to others. */
        Block facade;
        IBlockState showing;
        final List<String> asked = new ArrayList<>();
        /** The face each of those was asked for. */
        final List<EnumFacing> faces = new ArrayList<>();

        void declare(String name, Rule rule) {
            rules.put(name, rule);
            generation++;
        }

        void retire(String name) {
            rules.remove(name);
            generation++;
        }

        @Override
        public boolean appears(Block block) {
            return block == facade;
        }

        @Override
        public IBlockState shown(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
            @Nullable BlockPos asker, @Nullable IBlockState askerShows) {
            assertSame(facade, state.getBlock(), "only a block that appears is asked");
            faces.add(face);
            asked.add(pos.getX() + " by " + (asker == null ? "itself" : asker.getX() + " as " + askerShows.getBlock()
                .getRegistryName().getPath()));
            return showing;
        }

        @Override
        public Rules rules() {
            Map<String, Rule> now = Map.copyOf(rules);
            long at = generation;
            return new Rules() {
                @Override
                public long generation() {
                    return at;
                }

                @Override
                public Rule get(String name) {
                    return now.get(name);
                }
            };
        }
    }

    private final TextureAtlasSprite plain = new ConnectedQuads.Sprite("plain", 0, 0);
    private final BakedQuad south = ConnectedQuads.quad(plain, EnumFacing.SOUTH, ConnectedQuads.SOUTH);
    private final ConnectedWorldTest.World world = new ConnectedWorldTest.World();
    private final SideReads reads = new SideReads(world, 0, 0, 0);
    private final Mods mods = new Mods();

    @BeforeAll
    static void registerTheGamesBlocks() {
        Bootstrap.register();
    }

    private static ConnectedEntry entry(Match with, ConnectedEntry.Covered covered, List<BlockEntry> on) {
        return new ConnectedEntry(new Pixels[0], Join.ALL, Variation.ONE, with, covered, on);
    }

    private static final Match STATE = Match.same(null, List.of());

    private void put(int x, int y, int z, Block block) {
        world.put(x, y, z, block.getDefaultState(), 0);
    }

    /** The tile the south face at a position is given by a new build, or -1 for the plain quad. */
    private int tile(ConnectedTexture texture, ConnectedSwap swap, int x, int y, int z) {
        swap.beginCube(reads, 0, 0, 0);
        BakedQuad swapped = swap.swap(south, new BlockPos(x, y, z));
        return swapped == south ? -1 : List.of(texture.tiles()[0]).indexOf(swapped.getSprite());
    }

    private ConnectedSwap swap(ConnectedTexture texture) {
        return new ConnectedSwap(new ConnectedTable(Map.of(plain, texture)), reads, mods);
    }

    @Test
    void aRuleDeclaredAfterTheTilesWereMadeJoinsAndClosingItReverts() {
        ConnectedTexture texture = ConnectedQuads.texture(entry(new Match.Rule("mymod:wires"),
            ConnectedEntry.Covered.BREAK, null));
        ConnectedSwap swap = swap(texture);
        put(1, 1, 1, Blocks.STONE);
        put(2, 1, 1, Blocks.DIRT);
        assertEquals(-1, tile(texture, swap, 1, 1, 1));
        assertEquals(0, swap.rulesGeneration());
        mods.declare("mymod:wires", (w, pos, state, other, otherState, face) -> otherState.getBlock() == Blocks.DIRT);
        assertEquals(TileCases.of(TileCases.RIGHT), tile(texture, swap, 1, 1, 1));
        assertEquals(1, swap.rulesGeneration());
        mods.retire("mymod:wires");
        assertEquals(-1, tile(texture, swap, 1, 1, 1));
        assertEquals(2, swap.rulesGeneration());
    }

    @Test
    void anEntryWhoseRuleIsNotDeclaredLeavesTheFaceToTheNext() {
        ConnectedTexture texture = ConnectedQuads.texture(
            entry(new Match.Rule("mymod:absent"), ConnectedEntry.Covered.BREAK, null),
            entry(STATE, ConnectedEntry.Covered.BREAK, null));
        put(1, 1, 1, Blocks.STONE);
        ConnectedSwap swap = swap(texture);
        swap.beginCube(reads, 0, 0, 0);
        assertSame(texture.tiles()[1][TileCases.of(0)], swap.swap(south, new BlockPos(1, 1, 1)).getSprite());
    }

    /** Stone joins dirt; dirt is framed. The rule's first block is always the drawn one. */
    @Test
    void anAsymmetricRuleIsAskedOfTheDrawnBlockAndNeverSwapped() {
        List<String> asked = new ArrayList<>();
        mods.declare("mymod:over", (w, pos, state, other, otherState, face) -> {
            asked.add(pos.getX() + "," + state.getBlock().getRegistryName().getPath() + " " + other.getX() + ","
                + otherState.getBlock().getRegistryName().getPath() + " " + face);
            return state.getBlock() == Blocks.STONE && otherState.getBlock() == Blocks.DIRT;
        });
        ConnectedTexture texture = ConnectedQuads.texture(entry(new Match.Rule("mymod:over"),
            ConnectedEntry.Covered.BREAK, null));
        put(1, 1, 1, Blocks.STONE);
        put(2, 1, 1, Blocks.DIRT);
        ConnectedSwap swap = swap(texture);
        assertEquals(TileCases.of(TileCases.RIGHT), tile(texture, swap, 1, 1, 1));
        assertTrue(asked.contains("1,stone 2,dirt south"), asked.toString());
        assertTrue(asked.stream().allMatch(line -> line.startsWith("1,stone ")), asked.toString());
        asked.clear();
        assertEquals(TileCases.of(0), tile(texture, swap, 2, 1, 1));
        assertTrue(asked.stream().allMatch(line -> line.startsWith("2,dirt ")), asked.toString());
    }

    /** A facade, stored as glass, showing stone: both sides join, though the stored blocks differ. */
    @Test
    void aBlockShowingStoneJoinsStoneFromBothSidesAndItsWordReadsNothing() {
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        ConnectedTexture texture = ConnectedQuads.texture(entry(STATE, ConnectedEntry.Covered.BREAK,
            List.of(new BlockEntry("minecraft:stone", Map.of()))));
        put(1, 1, 1, Blocks.STONE);
        world.put(2, 1, 1, Blocks.GLASS.getDefaultState(), 5);
        put(3, 1, 1, Blocks.STONE);
        ConnectedSwap swap = swap(texture);
        assertEquals(TileCases.of(TileCases.RIGHT), tile(texture, swap, 1, 1, 1));
        assertEquals(TileCases.of(TileCases.LEFT), tile(texture, swap, 3, 1, 1));
        // The facade's own face: "on" admits what it shows, and it joins to each side.
        assertEquals(TileCases.of(TileCases.LEFT | TileCases.RIGHT), tile(texture, swap, 2, 1, 1));
        assertEquals(0, new ConnectedWorld(world, mods).shown(2, 1, 1, 0, 0, 1).word());
        assertEquals(5, new ConnectedWorld(world, mods).at(2, 1, 1).word());
    }

    @Test
    void theNeighborIsToldWhatTheAskingBlockShows() {
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        ConnectedTexture texture = ConnectedQuads.texture(entry(STATE, ConnectedEntry.Covered.JOIN, null));
        put(1, 1, 1, Blocks.GLASS);
        put(2, 1, 1, Blocks.GLASS);
        assertEquals(TileCases.of(TileCases.RIGHT), tile(texture, swap(texture), 1, 1, 1));
        assertTrue(mods.asked.contains("1 by itself"), mods.asked.toString());
        assertTrue(mods.asked.contains("2 by 1 as stone"), mods.asked.toString());
    }

    /** Whether a face is covered is the real block's doing; what a cover looks like, for a fold, is what it shows. */
    @Test
    void coveredAsksTheRealBlockAndAFoldWhatTheCoverShows() {
        ConnectedTexture breaking = ConnectedQuads.texture(entry(STATE, ConnectedEntry.Covered.BREAK, null));
        ConnectedTexture folding = ConnectedQuads.texture(entry(STATE, ConnectedEntry.Covered.FOLD, null));
        put(1, 1, 1, Blocks.STONE);
        put(2, 1, 1, Blocks.STONE);
        // Glass covers nothing, whatever it shows.
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        put(2, 1, 2, Blocks.GLASS);
        assertEquals(TileCases.of(TileCases.RIGHT), tile(breaking, swap(breaking), 1, 1, 1));
        // Dirt covers, though it shows glass.
        mods.facade = Blocks.DIRT;
        mods.showing = Blocks.GLASS.getDefaultState();
        put(2, 1, 2, Blocks.DIRT);
        assertEquals(TileCases.of(0), tile(breaking, swap(breaking), 1, 1, 1));
        assertEquals(TileCases.of(TileCases.RIGHT), tile(folding, swap(folding), 1, 1, 1), "a cover showing glass");
        // A cover showing stone matches, and there the face does not fold into it.
        mods.showing = Blocks.STONE.getDefaultState();
        assertEquals(TileCases.of(0), tile(folding, swap(folding), 1, 1, 1));
    }

    /** Where eight cubes meet, what a face shows depends on every block it asked, and each cube around is noted. */
    @Test
    void aFacadeChangedAtACornerIsAnsweredAnewByTheNextBuild() {
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        ConnectedTexture texture = ConnectedQuads.texture(entry(STATE, ConnectedEntry.Covered.JOIN, null));
        put(15, 15, 15, Blocks.STONE);
        put(16, 15, 15, Blocks.STONE);
        put(15, 16, 15, Blocks.STONE);
        put(16, 16, 15, Blocks.GLASS);
        ConnectedSwap swap = swap(texture);
        int sides = TileCases.RIGHT | TileCases.TOP;
        assertEquals(TileCases.of(sides | TileCases.TOP_RIGHT), tile(texture, swap, 15, 15, 15));
        assertFalse((reads.blocks() & cc.orthrus.quadrature.core.terrain.TouchingSides.bit(1, 1, 0)) == 0);
        for (int change = 0; change < 3; change++) {
            mods.showing = Blocks.DIRT.getDefaultState();
            assertEquals(TileCases.of(sides), tile(texture, swap, 15, 15, 15));
            mods.showing = Blocks.STONE.getDefaultState();
            assertEquals(TileCases.of(sides | TileCases.TOP_RIGHT), tile(texture, swap, 15, 15, 15));
        }
    }

    @Test
    void aBlockIsAskedWhatItShowsOnTheSideThatPointsAtTheFace() {
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        put(1, 1, 1, Blocks.STONE);
        put(2, 1, 1, Blocks.GLASS);
        ConnectedWorld view = new ConnectedWorld(world, mods);
        view.shown(2, 1, 1, 0, 1, 0);
        view.shownTo(2, 1, 1, -1, 0, 0, view.at(1, 1, 1), 1, 1, 1);
        assertEquals(List.of(EnumFacing.UP, EnumFacing.WEST), mods.faces);
    }

    @Test
    void anExtendedStateShownCountsAsItsCleanState() {
        IBlockState stone = Blocks.STONE.getDefaultState();
        mods.facade = Blocks.GLASS;
        mods.showing = (IBlockState) Proxy.newProxyInstance(IExtendedBlockState.class.getClassLoader(),
            new Class<?>[] {IExtendedBlockState.class}, (proxy, method, arguments) ->
                method.getName().equals("getClean") ? stone : method.invoke(stone, arguments));
        put(2, 1, 1, Blocks.GLASS);
        assertSame(stone, new ConnectedWorld(world, mods).shown(2, 1, 1, 0, 0, 1).state());
    }

    /** The rule's other block is what the neighbor shows the drawn one, which it is told of. */
    @Test
    void aRuleIsGivenWhatTheOtherBlockShowsTheDrawnOne() {
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        mods.declare("mymod:stone", (w, pos, state, other, otherState, face) -> otherState.getBlock() == Blocks.STONE);
        ConnectedTexture texture = ConnectedQuads.texture(entry(new Match.Rule("mymod:stone"),
            ConnectedEntry.Covered.BREAK, null));
        put(1, 1, 1, Blocks.STONE);
        put(2, 1, 1, Blocks.GLASS);
        assertEquals(TileCases.of(TileCases.RIGHT), tile(texture, swap(texture), 1, 1, 1));
        assertFalse(mods.asked.isEmpty());
        assertTrue(mods.asked.stream().allMatch("2 by 1 as stone"::equals), mods.asked.toString());
    }

    /** A facade's face is covered as its real block's is: glass against glass, whatever it shows. */
    @Test
    void aFacadesOwnFaceIsCoveredAsItsRealBlocksIs() {
        mods.facade = Blocks.GLASS;
        mods.showing = Blocks.STONE.getDefaultState();
        put(2, 1, 1, Blocks.GLASS);
        put(2, 1, 2, Blocks.GLASS);
        assertTrue(new ConnectedWorld(world, mods).covered(2, 1, 1, 0, 0, 1));
    }
}

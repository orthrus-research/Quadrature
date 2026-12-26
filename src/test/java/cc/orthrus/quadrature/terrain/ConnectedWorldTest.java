package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.Cell;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSnapshot;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.block.BlockStoneSlab;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The game's answers over its own registered blocks, in a small world that carries block words. */
class ConnectedWorldTest {

    /** Blocks and words by position; air elsewhere. It is a cube snapshot, which is how a word is read. */
    static final class World implements ICubeSnapshot {
        private final Map<BlockPos, IBlockState> states = new HashMap<>();
        private final Map<BlockPos, Integer> words = new HashMap<>();
        /** The cube, by its offset, whose blocks have changed once. */
        BlockPos changed;
        /** How often a block was read. */
        int read;

        void put(int x, int y, int z, IBlockState state, int word) {
            states.put(new BlockPos(x, y, z), state);
            words.put(new BlockPos(x, y, z), word);
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            read++;
            return states.getOrDefault(pos.toImmutable(), Blocks.AIR.getDefaultState());
        }

        @Override
        public int getWord(BlockPos pos) {
            return words.getOrDefault(pos.toImmutable(), 0);
        }

        @Override
        public TileEntity getTileEntity(BlockPos pos) {
            return null;
        }

        @Override
        public int getCombinedLight(BlockPos pos, int minimum) {
            return 0;
        }

        @Override
        public boolean isAirBlock(BlockPos pos) {
            return getBlockState(pos).getBlock() == Blocks.AIR;
        }

        @Override
        public Biome getBiome(BlockPos pos) {
            return null;
        }

        @Override
        public int getStrongPower(BlockPos pos, EnumFacing side) {
            return 0;
        }

        @Override
        public WorldType getWorldType() {
            return WorldType.DEFAULT;
        }

        @Override
        public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean otherwise) {
            return getBlockState(pos).isSideSolid(this, pos, side);
        }

        @Override
        public int centerX() {
            return 0;
        }

        @Override
        public int centerY() {
            return 0;
        }

        @Override
        public int centerZ() {
            return 0;
        }

        @Override
        public long worldIdentity() {
            return 0;
        }

        @Override
        public boolean present(int x, int y, int z) {
            return true;
        }

        @Override
        public long version(int x, int y, int z) {
            return 0;
        }

        @Override
        public long blockVersion(int x, int y, int z) {
            return new BlockPos(x, y, z).equals(changed) ? 1 : 0;
        }

        @Override
        public boolean centerEmpty() {
            return false;
        }

        @Override
        public void release() {
        }
    }

    @BeforeAll
    static void registerTheGamesBlocks() {
        Bootstrap.register();
    }

    @Test
    void aSectionsBlocksAreTheRegistrys() {
        assertTrue(ConnectedWorld.BLOCKS.registered("minecraft:stone_slab"));
        assertFalse(ConnectedWorld.BLOCKS.registered("mymod:absent"));
        assertEquals("top", ConnectedWorld.BLOCKS.written("minecraft:stone_slab", "half", "top"));
        assertNull(ConnectedWorld.BLOCKS.written("minecraft:stone_slab", "half", "middle"));
        assertNull(ConnectedWorld.BLOCKS.written("minecraft:stone_slab", "colour", "top"));
        assertEquals("7", ConnectedWorld.BLOCKS.written("minecraft:wheat", "age", "07"));
        assertNull(ConnectedWorld.BLOCKS.written("minecraft:wheat", "age", "8"));
    }

    @Test
    void aCellNamesTheStoredBlockItsPropertiesAndItsWord() {
        World world = new World();
        IBlockState slab = Blocks.STONE_SLAB.getDefaultState()
            .withProperty(BlockStoneSlab.HALF, BlockStoneSlab.EnumBlockHalf.TOP);
        world.put(0, 0, 0, slab, 5);
        world.put(1, 0, 0, slab, 5);
        world.put(2, 0, 0, slab, 6);
        ConnectedWorld connected = new ConnectedWorld(world);
        Cell cell = connected.at(0, 0, 0);
        assertEquals("minecraft:stone_slab", cell.block());
        assertEquals("top", cell.property("half"));
        assertNull(cell.property("absent"));
        assertSame(slab, cell.state());
        assertEquals(5, cell.word());
        // The same state and word make no second cell; another word is another cell.
        assertSame(cell, connected.at(1, 0, 0));
        assertEquals(6, connected.at(2, 0, 0).word());
        assertEquals(5, cell.word());
        assertEquals("minecraft:air", connected.at(9, 9, 9).block());
    }

    @Test
    void aFaceIsCoveredWhereTheGameWouldNotDrawIt() {
        World world = new World();
        world.put(0, 0, 0, Blocks.STONE.getDefaultState(), 0);
        world.put(1, 0, 0, Blocks.STONE.getDefaultState(), 0);
        world.put(0, 1, 0, Blocks.GLASS.getDefaultState(), 0);
        ConnectedWorld connected = new ConnectedWorld(world);
        assertTrue(connected.covered(0, 0, 0, 1, 0, 0));
        assertTrue(connected.covered(1, 0, 0, -1, 0, 0));
        assertFalse(connected.covered(0, 0, 0, -1, 0, 0));
        // Glass covers nothing under it, and the game draws glass against anything but its own kind.
        assertFalse(connected.covered(0, 0, 0, 0, 1, 0));
        assertFalse(connected.covered(0, 1, 0, 0, -1, 0));
        world.put(0, 2, 0, Blocks.GLASS.getDefaultState(), 0);
        assertTrue(connected.covered(0, 1, 0, 0, 1, 0));
    }

    /** A wall's faces ask about the same neighbors: one build reads each once, and the next reads anew. */
    @Test
    void anAnswerIsKeptForItsBuildAndTheLayersItMayServe() {
        World world = new World();
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBlockState air = Blocks.AIR.getDefaultState();
        world.put(16, 3, 4, stone, 0);
        world.put(15, 3, 4, stone, 0);
        ConnectedWorld connected = new ConnectedWorld(world);
        connected.beginCube(world, 0, 0, 0);
        Cell cell = connected.at(16, 3, 4);
        assertTrue(connected.covered(16, 3, 4, -1, 0, 0));
        assertFalse(connected.covered(16, 3, 4, 1, 0, 0));
        int read = world.read;
        assertSame(cell, connected.at(16, 3, 4));
        assertTrue(connected.covered(16, 3, 4, -1, 0, 0));
        assertFalse(connected.covered(16, 3, 4, 1, 0, 0));
        assertEquals(read, world.read);
        assertFalse(connected.covered(16, 3, 4, 0, 1, 0), "another side is another question");
        // Two away from the cube nothing is kept, and the answer is right all the same.
        world.put(17, 3, 4, stone, 0);
        assertSame(stone, connected.at(17, 3, 4).state());
        assertTrue(connected.covered(17, 3, 4, -1, 0, 0));

        world.put(16, 3, 4, air, 0);
        world.put(15, 3, 4, air, 0);
        connected.seeThrough(true);
        assertSame(air, connected.at(16, 3, 4).state(), "what a see-through layer asks is noted, so it is read again");
        assertFalse(connected.covered(16, 3, 4, -1, 0, 0));
        connected.seeThrough(false);
        assertSame(cell, connected.at(16, 3, 4));
        assertTrue(connected.covered(16, 3, 4, -1, 0, 0));
        connected.beginCube(world, 0, 0, 0);
        assertSame(air, connected.at(16, 3, 4).state());
        assertFalse(connected.covered(16, 3, 4, -1, 0, 0));
    }

    /** A glow's layer lies over a cutout face: what was read for the face serves the glow, whatever the answer. */
    @Test
    void whatASeeThroughLayerReadServesTheOthers() {
        World world = new World();
        world.put(3, 3, 3, Blocks.STONE.getDefaultState(), 0);
        world.put(4, 3, 3, Blocks.STONE.getDefaultState(), 0);
        ConnectedWorld connected = new ConnectedWorld(world);
        connected.beginCube(world, 0, 0, 0);
        connected.seeThrough(true);
        Cell cell = connected.at(3, 3, 3);
        assertTrue(connected.covered(3, 3, 3, 1, 0, 0));
        assertFalse(connected.covered(3, 3, 3, -1, 0, 0));
        int read = world.read;
        connected.seeThrough(false);
        for (int again = 0; again < 2; again++) {
            assertSame(cell, connected.at(3, 3, 3));
            assertTrue(connected.covered(3, 3, 3, 1, 0, 0));
            assertFalse(connected.covered(3, 3, 3, -1, 0, 0));
        }
        assertEquals(read, world.read);
        assertFalse(connected.covered(3, 3, 3, 0, 1, 0), "a side the see-through layer did not ask about");
        assertTrue(world.read > read);
    }

    @Test
    void aBuildWhoseNumberComesRoundAgainTrustsNothingOld() {
        World world = new World();
        world.put(0, 0, 0, Blocks.STONE.getDefaultState(), 0);
        ConnectedWorld connected = new ConnectedWorld(world);
        connected.beginCube(world, 0, 0, 0);
        connected.at(0, 0, 0);
        world.put(0, 0, 0, Blocks.DIRT.getDefaultState(), 0);
        // The numbers have 19 bits and 0 is no build's: after this many the first one's is given again.
        for (int build = 0; build < (1 << 19) - 1; build++) {
            connected.beginCube(world, 0, 0, 0);
        }
        assertEquals("minecraft:dirt", connected.at(0, 0, 0).block());
    }

    /** A block that draws its sides only where the state it was asked for is not switched on by its actual state. */
    private static final class Switching extends Block {
        static final PropertyBool ON = PropertyBool.create("on");

        Switching() {
            super(Material.ROCK);
            setDefaultState(blockState.getBaseState().withProperty(ON, false));
        }

        @Override
        protected BlockStateContainer createBlockState() {
            return new BlockStateContainer(this, ON);
        }

        @Override
        public int getMetaFromState(IBlockState state) {
            return state.getValue(ON) ? 1 : 0;
        }

        @Override
        public IBlockState getActualState(IBlockState state, IBlockAccess access, BlockPos pos) {
            return state.withProperty(ON, true);
        }

        @Override
        public boolean shouldSideBeRendered(IBlockState state, IBlockAccess access, BlockPos pos, EnumFacing side) {
            return !state.getValue(ON);
        }
    }

    @Test
    void theFaceTestIsAskedOfTheStateTheMesherCullsBy() {
        World world = new World();
        world.put(0, 0, 0, new Switching().getDefaultState(), 0);
        assertTrue(new ConnectedWorld(world).covered(0, 0, 0, 1, 0, 0));
    }

    @Test
    void aFaceTestThatThrowsCoversNothing() {
        World world = new World();
        Block broken = new Block(Material.ROCK) {
            @Override
            public boolean shouldSideBeRendered(IBlockState state, IBlockAccess access, BlockPos pos, EnumFacing side) {
                throw new IllegalStateException("broken");
            }
        };
        world.put(0, 0, 0, broken.getDefaultState(), 0);
        world.put(1, 0, 0, Blocks.STONE.getDefaultState(), 0);
        world.put(2, 0, 0, Blocks.STONE.getDefaultState(), 0);
        ConnectedWorld connected = new ConnectedWorld(world);
        connected.beginCube(world, 0, 0, 0);
        assertFalse(connected.covered(0, 0, 0, 1, 0, 0));
        assertFalse(connected.covered(0, 0, 0, 0, 1, 0));
        assertTrue(connected.covered(1, 0, 0, 1, 0, 0), "other blocks are asked as before");
    }

    @Test
    void theCellsKeptAreBounded() {
        World world = new World();
        IBlockState stone = Blocks.STONE.getDefaultState();
        for (int word = 0; word <= ConnectedWorld.MOST_CELLS; word++) {
            world.put(word, 0, 0, stone, word);
        }
        ConnectedWorld connected = new ConnectedWorld(world);
        Cell first = connected.at(0, 0, 0);
        for (int word = 1; word < ConnectedWorld.MOST_CELLS; word++) {
            connected.at(word, 0, 0);
        }
        assertSame(first, connected.at(0, 0, 0));
        assertEquals(ConnectedWorld.MOST_CELLS, connected.at(ConnectedWorld.MOST_CELLS, 0, 0).word());
        Cell again = connected.at(0, 0, 0);
        assertNotSame(first, again);
        assertEquals(0, again.word());
    }

    @Test
    void aUnitStepNamesItsSide() {
        for (EnumFacing side : EnumFacing.values()) {
            assertEquals(side, ConnectedWorld.toward(side.getXOffset(), side.getYOffset(), side.getZOffset()));
        }
    }
}

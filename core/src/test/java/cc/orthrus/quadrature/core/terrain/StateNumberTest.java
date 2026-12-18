package cc.orthrus.quadrature.core.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.material.MaterialKinds;
import cc.orthrus.quadrature.core.material.MaterialTable;
import cc.orthrus.quadrature.core.scene.BrickTrace;
import cc.orthrus.quadrature.core.scene.LightScene;
import cc.orthrus.quadrature.core.scene.SceneBricks;
import cc.orthrus.quadrature.core.scene.ScenePalette;
import cc.orthrus.quadrature.core.scene.TraceFormat;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Numbers past 16 bits, as the registry gives them once block identities pass 4,095: each pairs with a
 * number whose low 16 bits are the same, so a table or field that kept only 16 bits would take one for
 * the other.
 */
class StateNumberTest {

    /** Registry numbers are the block identity times 16 plus the variant: block 4,096 variant 5 and block 0 variant 5. */
    private static final int HIGH = 4096 << 4 | 5;
    private static final int LOW = 5;
    /** The highest number 20 bits name, and the number sharing its low 16 bits. */
    private static final int TOP = StateNumber.MASK;
    private static final int TOP_LOW = 0xFFFF;
    private static final int[] NUMBERS = {HIGH, LOW, TOP, TOP_LOW, 70_000, 0};

    @Test
    void aNumberSplitForA16BitFieldComesBackWhole() {
        for (int number : NUMBERS) {
            assertEquals(number, StateNumber.join(StateNumber.low(number), StateNumber.high(number)));
        }
        assertEquals(0x10005, HIGH);
        assertEquals(StateNumber.low(HIGH), StateNumber.low(LOW));
    }

    @Test
    void aFaceRecordKeepsAll20BitsAndItsFlagsApart() {
        int[] colors = {0, 0, 0, 0};
        int[] lights = {0, 0, 0, 0};
        int flags = FaceRecord.TINTED | FaceRecord.OCCLUDED | FaceRecord.SHADED | FaceRecord.FOLIAGE;
        for (int number : NUMBERS) {
            int[] words = new int[FaceRecord.WORDS];
            FaceRecord.pack(words, 0, 1, 2, 3, CubeConnectivity.UP, 0, 0, 0xFFFF, number, 0xABCDEF, flags, colors, lights);
            assertEquals(number, FaceRecord.state(words, 0));
            assertEquals(flags, FaceRecord.flags(words, 0));
            assertEquals(0xFFFF, FaceRecord.sprite(words, 0));
            assertEquals(0xABCDEF, FaceRecord.tint(words, 0));
            // As the vertex stage reads it: low 16 from word 1, high 4 from the top of word 2, flags below them.
            int shaderState = words[1] >>> 16 | (words[2] >>> 28) << 16;
            assertEquals(number, shaderState);
            assertEquals(flags, words[2] >>> 24 & 15);
        }
    }

    @Test
    void theLightSceneTellsNumbersApartThatShareTheirLow16Bits() {
        LightScene scene = new LightScene(64, 4096);
        assertEquals(4096, scene.stateCapacity());
        scene.defineState(LOW, 0, 15, true);
        scene.defineState(HIGH, 12, 3, false);
        // Defining a number past the table lengthens it.
        assertTrue(scene.stateCapacity() > HIGH);
        scene.defineState(TOP, 7, 0, false);
        assertEquals(LightScene.STATES, scene.stateCapacity());
        assertTrue(scene.blocksLight(LOW));
        assertFalse(scene.blocksLight(HIGH));
        assertEquals(12, scene.emission(HIGH));
        assertEquals(3, scene.transmission(HIGH));
        assertEquals(0, scene.emission(LOW));
        assertEquals(7, scene.emission(TOP));
        assertFalse(scene.stateDefined(TOP_LOW));
        assertThrows(IllegalArgumentException.class, () -> scene.defineState(LightScene.STATES, 0, 0, false));

        // Cells of both, and of the top number, in one cube.
        int[] cells = new int[LightScene.CELLS];
        long[] blocking = new long[LightScene.CELLS / 64];
        for (int i = 0; i < LightScene.CELLS; i++) {
            cells[i] = i % 3 == 0 ? HIGH : i % 3 == 1 ? LOW : TOP;
            if (scene.blocksLight(cells[i])) {
                blocking[i >> 6] |= 1L << i;
            }
        }
        scene.put(0, 0, 0, cells, blocking);
        assertEquals(HIGH, scene.state(0, 0, 0));
        assertEquals(LOW, scene.state(1, 0, 0));
        assertEquals(TOP, scene.state(2, 0, 0));
        int[] back = new int[LightScene.CELLS];
        assertTrue(scene.cells(0, 0, 0, back));
        assertArrayEquals(cells, back);
        scene.putUniform(1, 0, 0, HIGH);
        assertEquals(HIGH, scene.uniformState(1, 0, 0));
        assertEquals(HIGH, scene.state(16, 0, 0));

        // The trace's bits: one for each state the table holds, set for the one that blocks.
        int[] bits = TraceFormat.blockingStates(scene);
        assertEquals(scene.stateCapacity() / 32, bits.length);
        assertEquals(1, bits[LOW >> 5] >>> (LOW & 31) & 1);
        assertEquals(0, bits[HIGH >> 5] >>> (HIGH & 31) & 1);
    }

    @Test
    void aCubeOfMoreThan256StatesKeepsEveryNumber() {
        LightScene scene = new LightScene(64, 4096);
        int[] cells = new int[LightScene.CELLS];
        for (int i = 0; i < LightScene.CELLS; i++) {
            cells[i] = 0x10000 + i % 300 * 16;
        }
        scene.put(0, 0, 0, cells, new long[LightScene.CELLS / 64]);
        int[] back = new int[LightScene.CELLS];
        assertTrue(scene.cells(0, 0, 0, back));
        assertArrayEquals(cells, back);
        // 300 numbers listed and two bytes a cell for its place.
        assertEquals(300 * 4 + LightScene.CELLS * 2 + LightScene.CELLS / 8, scene.cellBytes());
    }

    @Test
    void theMaterialTableHasARowForEachNumber() {
        MaterialTable table = new MaterialTable(4096);
        assertEquals(4096, table.states());
        table.set(LOW, MaterialKinds.METAL, 0);
        table.set(HIGH, MaterialKinds.LEAVES, 0);
        assertTrue(table.states() > HIGH);
        assertTrue(table.conductor(LOW));
        assertFalse(table.foliage(LOW));
        assertFalse(table.conductor(HIGH));
        assertTrue(table.foliage(HIGH));
        assertEquals(MaterialKinds.LEAVES, table.kind(HIGH));
        // A row never set, inside the table and past it, reads as an ordinary block.
        assertEquals(0.85f, table.roughness(TOP_LOW), 0.002f);
        assertEquals(0.85f, table.roughness(TOP), 0.002f);
        // The bytes the vertex stage indexes by number: the row for HIGH is at HIGH.
        byte[] bytes = table.bytes();
        assertEquals(MaterialKinds.LEAVES, bytes[HIGH * MaterialTable.BYTES_A_STATE + 5] & 0xFF);
        assertEquals(MaterialKinds.METAL, bytes[LOW * MaterialTable.BYTES_A_STATE + 5] & 0xFF);
    }

    @Test
    void aCubesListForTheShaderHoldsWholeNumbers() {
        int[] cells = new int[LightScene.CELLS];
        for (int i = 0; i < LightScene.CELLS; i++) {
            cells[i] = i % 2 == 0 ? HIGH : LOW;
        }
        byte[] indices = new byte[LightScene.CELLS];
        int[] states = new int[ScenePalette.STATES];
        assertEquals(2, new ScenePalette().build(cells, indices, states));
        for (int i = 0; i < LightScene.CELLS; i++) {
            assertEquals(cells[i], states[indices[i] & 0xFF]);
        }
    }

    @Test
    void theDistantTableKeepsWholeNumbers() {
        ByteBuffer entries = ByteBuffer.allocate(2 * cc.orthrus.quadrature.core.lod.MaterialTable.ENTRY_WORDS * 4)
            .order(ByteOrder.nativeOrder());
        cc.orthrus.quadrature.core.lod.MaterialTable.put(entries, 0, 1, 2, HIGH);
        cc.orthrus.quadrature.core.lod.MaterialTable.put(entries, 1, 1, 2, TOP);
        assertEquals(HIGH, entries.getInt(cc.orthrus.quadrature.core.lod.MaterialTable.STATE_WORD * 4));
        assertEquals(TOP, entries.getInt((cc.orthrus.quadrature.core.lod.MaterialTable.ENTRY_WORDS
            + cc.orthrus.quadrature.core.lod.MaterialTable.STATE_WORD) * 4));
    }

    @Test
    void aBuildsStatesAndAKeptVertexsHeaderKeepAll20Bits() {
        for (int number : NUMBERS) {
            int packed = StateNumber.packLight(number, 15, 9, true);
            assertEquals(number, StateNumber.lightState(packed));
            assertEquals(15, StateNumber.lightEmission(packed));
            assertEquals(9, StateNumber.lightTransmission(packed));
            assertTrue(StateNumber.lightBlocks(packed));
            int other = StateNumber.packLight(number, 0, 0, false);
            assertEquals(number, StateNumber.lightState(other));
            assertFalse(StateNumber.lightBlocks(other));

            int flags = FaceRecord.TINTED | FaceRecord.FOLIAGE;
            int first = StateNumber.headerFirst(0xFFFF, number);
            int second = StateNumber.headerSecond(0x123456, flags, number);
            assertEquals(number, StateNumber.headerState(first, second));
            // As the vertex stage for kept vertices reads them.
            assertEquals(number, first >>> 16 | (second >>> 28) << 16);
            assertEquals(flags, second >>> 24 & 15);
            assertEquals(0xFFFF, first & 0xFFFF);
            assertEquals(0x123456, second & 0xFFFFFF);
        }
    }

    @Test
    void theTraceTellsAUniformCubeOfAHighNumberFromOneOfItsLow16Bits() {
        LightScene scene = new LightScene(1024, 4096);
        scene.defineState(LOW, 0, 15, true);
        scene.defineState(HIGH, 0, 0, false);
        for (int x = -2; x <= 2; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -2; z <= 2; z++) {
                    scene.putUniform(x, y, z, LightScene.AIR);
                }
            }
        }
        // A cube of HIGH, which lets light through, then one of LOW, which stops it.
        scene.putUniform(1, 0, 0, HIGH);
        scene.putUniform(2, 0, 0, LOW);
        SceneBricks bricks = new SceneBricks(scene, 2, 1);
        bricks.update(0, 0, 0);
        BrickTrace trace = new BrickTrace();
        trace.scene(2, 1, 0, 0, 0, bricks.lookup().clone(), TraceFormat.brickInts(bricks.bricks(), bricks.slots()),
            TraceFormat.blockingStates(scene));
        float[] ray = new float[TraceFormat.RAY_FLOATS];
        TraceFormat.ray(ray, 0, 8.5f, 8.5f, 8.5f, 64, 1, 0, 0);
        int[] result = new int[TraceFormat.RESULT_INTS];
        trace.trace(ray, 0, result, 0);
        assertEquals(TraceFormat.HIT, TraceFormat.outcome(result[2]));
        // Through the cube of HIGH, from x 8.5 to the face of the cube of LOW at 32; 16 bits would stop at 16.
        assertEquals(23.5f, Float.intBitsToFloat(result[0]), 1e-4f);
    }
}

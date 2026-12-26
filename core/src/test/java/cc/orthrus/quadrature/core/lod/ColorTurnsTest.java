package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

class ColorTurnsTest {

    /** Takes one frame's turns, writing {@code color}, and answers how many materials took one. */
    private static int frame(ColorTurns turns, int known, int most, int[] colors, int color) {
        int[] taken = {0};
        turns.take(known, most, (from, to) -> {
            assertTrue(from < to, "a turn is of one material at least");
            Arrays.fill(colors, from, to, color);
            taken[0] += to - from;
        });
        assertTrue(taken[0] <= Math.max(1, most), "no more than the bound at once");
        return taken[0];
    }

    /** Takes turns until none is left, and answers how many frames that took. */
    private static int takeAll(ColorTurns turns, int known, int most, int[] colors, int color) {
        int frames = 0;
        while (frame(turns, known, most, colors, color) > 0) {
            frames++;
        }
        return frames;
    }

    @Test
    void newResourcesColorEveryMaterialAgainAFewAtATime() {
        ColorTurns turns = new ColorTurns();
        int[] colors = new int[101];
        assertTrue(turns.follow("first pack", 0));
        assertEquals(4, takeAll(turns, 101, 32, colors, 1));
        assertFalse(turns.follow("first pack", 0), "the same resources ask for nothing");
        assertEquals(0, takeAll(turns, 101, 32, colors, 2));

        assertTrue(turns.follow("second pack", 0));
        assertEquals(4, takeAll(turns, 101, 32, colors, 2));
        for (int i = 1; i < colors.length; i++) {
            assertEquals(2, colors[i], "material " + i);
        }
        assertEquals(0, colors[0], "index 0 is no material");
    }

    @Test
    void aRuleDeclaredOrClosedColorsEveryMaterialAgain() {
        ColorTurns turns = new ColorTurns();
        Object atlas = new Object();
        int[] colors = new int[40];
        turns.follow(atlas, 3);
        takeAll(turns, 40, 32, colors, 1);
        assertFalse(turns.follow(atlas, 3));
        assertTrue(turns.follow(atlas, 4));
        assertEquals(2, takeAll(turns, 40, 32, colors, 2));
        assertEquals(2, colors[39]);
    }

    @Test
    void aMaterialNeverColoredGoesBeforeThoseColoredAgain() {
        ColorTurns turns = new ColorTurns();
        int[] colors = new int[645];
        turns.follow("first pack", 0);
        takeAll(turns, 641, 32, colors, 1);
        turns.follow("second pack", 0);
        assertEquals(32, frame(turns, 641, 32, colors, 2));

        // Four new ones arrive during the round: colored at once, and the rest of the bound goes on with the round.
        assertEquals(32, frame(turns, 645, 32, colors, 3));
        assertArrayEquals(new int[] {3, 3, 3, 3}, Arrays.copyOfRange(colors, 641, 645));
        assertEquals(3, colors[33]);
        assertEquals(3, colors[60]);
        assertEquals(1, colors[61], "not yet its turn");

        // The round ends with the last material of the old resources; the new ones do not take a second turn.
        assertEquals(19, takeAll(turns, 645, 32, colors, 4));
        assertEquals(4, colors[640]);
        assertEquals(3, colors[641]);
    }

    @Test
    void aFrameFullOfNewMaterialsLeavesTheRoundWhereItWas() {
        ColorTurns turns = new ColorTurns();
        int[] colors = new int[141];
        turns.follow("first pack", 0);
        takeAll(turns, 101, 32, colors, 1);
        turns.follow("second pack", 0);
        assertEquals(32, frame(turns, 141, 32, colors, 2));
        assertEquals(1, colors[1]);
        assertEquals(2, colors[132]);
        assertEquals(0, colors[133], "beyond the bound");
        takeAll(turns, 141, 32, colors, 2);
        for (int i = 1; i < colors.length; i++) {
            assertEquals(2, colors[i], "material " + i);
        }
    }

    @Test
    void resourcesThatChangeWhileTurnsAreTakenBeginThemAgain() {
        ColorTurns turns = new ColorTurns();
        int[] colors = new int[101];
        turns.follow("first pack", 0);
        takeAll(turns, 81, 32, colors, 1);
        turns.follow("second pack", 0);
        frame(turns, 101, 32, colors, 2);
        assertTrue(turns.follow("third pack", 0));
        takeAll(turns, 101, 32, colors, 3);
        for (int i = 1; i < colors.length; i++) {
            assertEquals(3, colors[i], "material " + i);
        }
    }

    @Test
    void changesEveryFewFramesLeaveNoMaterialWaiting() {
        ColorTurns turns = new ColorTurns();
        int[] colors = new int[201];
        turns.follow("pack", 0);
        takeAll(turns, 201, 32, colors, 0);
        // A change every third frame: 96 turns between two, of 200 materials.
        for (int frame = 0; frame < 9; frame++) {
            if (frame % 3 == 0) {
                assertTrue(turns.follow("pack", frame + 1));
            }
            assertEquals(32, frame(turns, 201, 32, colors, 1));
        }
        for (int i = 1; i < colors.length; i++) {
            assertEquals(1, colors[i], "material " + i);
        }
        // After the latest change, one whole round from where the turns are, and no more.
        assertTrue(turns.follow("pack", 100));
        assertEquals(7, takeAll(turns, 201, 32, colors, 2));
        for (int i = 1; i < colors.length; i++) {
            assertEquals(2, colors[i], "material " + i);
        }
    }

    @Test
    void aBufferMadeLargerDuringARoundKeepsTheEntriesStillWaiting() {
        ColorTurns turns = new ColorTurns();
        ByteBuffer[] entries = {ByteBuffer.allocateDirect(101 * 4).order(ByteOrder.nativeOrder())};
        turns.follow("first pack", 0);
        turns.take(101, 100, (from, to) -> put(entries[0], from, to, 1));
        turns.follow("second pack", 0);
        turns.take(101, 32, (from, to) -> put(entries[0], from, to, 2));

        turns.take(105, 4, (from, to) -> {
            assertEquals(101, from);
            entries[0] = turns.larger(entries[0], 202 * 4, 4);
            put(entries[0], from, to, 3);
        });
        assertEquals(202 * 4, entries[0].capacity());
        assertEquals(2, entries[0].getInt(32 * 4), "colored again");
        assertEquals(1, entries[0].getInt(33 * 4), "the first still waiting");
        assertEquals(1, entries[0].getInt(100 * 4), "the last still waiting");
        assertEquals(3, entries[0].getInt(104 * 4), "new");
        assertEquals(0, entries[0].getInt(105 * 4), "zero where nothing is written");
    }

    private static void put(ByteBuffer entries, int from, int to, int value) {
        for (int i = from; i < to; i++) {
            entries.putInt(i * 4, value);
        }
    }

    @Test
    void aBoundOfNoneStillTakesOneTurn() {
        assertEquals(1, frame(new ColorTurns(), 10, 0, new int[10], 1));
    }
}

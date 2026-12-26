package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class TileCasesTest {

    /**
     * The 47 masks worked out by hand, in rising order. Right is 1, bottom right 2, bottom 4, bottom left 8, left
     * 16, top left 32, top 64, top right 128; a corner appears only with both of its sides.
     */
    static final int[] EXPECTED = {
        0, 1, 4, 5, 7,
        16, 17, 20, 21, 23, 28, 29, 31,
        64, 65, 68, 69, 71,
        80, 81, 84, 85, 87, 92, 93, 95,
        112, 113, 116, 117, 119, 124, 125, 127,
        193, 197, 199,
        209, 213, 215, 221, 223,
        241, 245, 247, 253, 255,
    };

    @Test
    void theFortySevenCasesAreTheHandWorkedMasksInRisingOrder() {
        assertEquals(47, TileCases.COUNT);
        assertEquals(47, EXPECTED.length);
        for (int i = 0; i < EXPECTED.length; i++) {
            assertEquals(EXPECTED[i], TileCases.mask(i), "case " + i);
            assertEquals(i, TileCases.of(EXPECTED[i]), "mask " + EXPECTED[i]);
        }
    }

    @Test
    void everyMaskShowsItsSidesAndOnlyTheCornersBetweenTwoOfThem() {
        for (int mask = 0; mask < 256; mask++) {
            boolean right = (mask & 1) != 0;
            boolean bottom = (mask & 4) != 0;
            boolean left = (mask & 16) != 0;
            boolean top = (mask & 64) != 0;
            int shown = (right ? 1 : 0) + (bottom ? 4 : 0) + (left ? 16 : 0) + (top ? 64 : 0);
            shown += right && bottom ? mask & 2 : 0;
            shown += bottom && left ? mask & 8 : 0;
            shown += left && top ? mask & 32 : 0;
            shown += top && right ? mask & 128 : 0;
            assertEquals(shown, TileCases.shown(mask), "mask " + mask);
            assertEquals(Arrays.binarySearch(EXPECTED, shown), TileCases.of(mask), "mask " + mask);
        }
    }

    @Test
    void theDirectionConstantsGoClockwiseFromTheRight() {
        assertArrayEquals(new int[] {1, 2, 4, 8, 16, 32, 64, 128}, new int[] {
            TileCases.RIGHT, TileCases.BOTTOM_RIGHT, TileCases.BOTTOM, TileCases.BOTTOM_LEFT,
            TileCases.LEFT, TileCases.TOP_LEFT, TileCases.TOP, TileCases.TOP_RIGHT});
    }
}

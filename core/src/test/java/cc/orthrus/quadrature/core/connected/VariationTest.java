package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The pick of a picture, whose numbers are part of the format: a change moves every block of a saved world. */
class VariationTest {

    /** How the picture lies on each side of an unturned cube, by side: down, up, north, south, west, east. */
    private static final FaceFrame[] UNTURNED = {
        new FaceFrame(1, 0, 0, 0, 0, -1), new FaceFrame(1, 0, 0, 0, 0, 1), new FaceFrame(-1, 0, 0, 0, -1, 0),
        new FaceFrame(1, 0, 0, 0, -1, 0), new FaceFrame(0, 0, 1, 0, -1, 0), new FaceFrame(0, 0, -1, 0, -1, 0)};
    private static final int SOUTH = 3;
    private static final int NORTH = 2;

    private static final Variation FOUR = Variation.random(new int[] {1, 1, 1, 1}, 0, false);

    private static void gives(int hash, int picture, int x, int y, int z) {
        assertEquals(hash, Variation.hash(0, x, y, z));
        assertEquals(picture, FOUR.pick(x, y, z, UNTURNED[SOUTH], SOUTH));
    }

    @Test
    void theNumbersOfTheFormat() {
        gives(937260802, 0, 0, 0, 0);
        gives(-232234301, 3, 1, 0, 0);
        gives(912993097, 0, -1, 0, 0);
        gives(-1063493624, 3, 0, -1, 0);
        gives(985026827, 0, 0, 1000000, 0);
        gives(-1038180473, 3, -17, -100000, 23);
        assertEquals(1818008175, Variation.hash(7, -17, -100000, 23));
        assertEquals(1, Variation.random(new int[] {1, 1, 1, 1}, 7, false).pick(-17, -100000, 23, UNTURNED[0], 0));
        int hash = Variation.hash(0, -17, -100000, 23);
        assertEquals(716527880, Variation.mix(hash + 0 + 1));
        assertEquals(1431644170, Variation.mix(hash + 2 + 1));
        assertEquals(432819817, Variation.mix(hash + 5 + 1));
    }

    @Test
    void aPickPerFaceFollowsTheSideAndOnePerBlockDoesNot() {
        Variation faces = Variation.random(new int[] {1, 1, 1, 1}, 0, true);
        for (int side = 0; side < 6; side++) {
            int expected = (int) ((Variation.mix(Variation.hash(0, -17, -100000, 23) + side + 1) & 0xFFFFFFFFL) * 4 >>> 32);
            assertEquals(expected, faces.pick(-17, -100000, 23, UNTURNED[side], side));
            assertEquals(3, FOUR.pick(-17, -100000, 23, UNTURNED[side], side));
        }
    }

    @Test
    void weightsShareTheRangeAndEqualOnesComeOutEven() {
        Variation weighted = Variation.random(new int[] {1, 1, 2}, 0, false);
        int[] even = new int[4];
        for (int x = -20; x < 20; x++) {
            for (int y = -20; y < 20; y++) {
                for (int z = -20; z < 20; z++) {
                    int r = (int) ((Variation.hash(0, x, y, z) & 0xFFFFFFFFL) * 4 >>> 32);
                    int picture = weighted.pick(x, y, z, UNTURNED[0], 0);
                    assertEquals(new int[] {0, 1, 2, 2}[r], picture);
                    even[FOUR.pick(x, y, z, UNTURNED[0], 0)]++;
                }
            }
        }
        for (int count : even) {
            assertTrue(Math.abs(count - 16_000) < 16_000 * 0.02, "of 64000 one of four came " + count + " times");
        }
    }

    private static List<Integer> columns(FaceFrame frame, int side, int y) {
        List<Integer> columns = new ArrayList<>();
        for (int x = -4; x <= 4; x++) {
            columns.add(Variation.repeat(3, 2).pick(x, y, 5, frame, side) % 3);
        }
        return columns;
    }

    @Test
    void aSheetRunsAcrossNegativeBlocksAsItsPictureReads() {
        assertEquals(List.of(2, 0, 1, 2, 0, 1, 2, 0, 1), columns(UNTURNED[SOUTH], SOUTH, 0));
        assertEquals(List.of(1, 0, 2, 1, 0, 2, 1, 0, 2), columns(UNTURNED[NORTH], NORTH, 0));
        for (int y = -1; y <= 1; y++) {
            assertEquals(y == 0 ? 0 : 1, Variation.repeat(3, 2).pick(0, y, 0, UNTURNED[SOUTH], SOUTH) / 3);
        }
        // Rows of two read the same both ways, so the direction is held by rows of three: the block below shows the
        // next row.
        List<Integer> rows = new ArrayList<>();
        for (int y = -1; y <= 1; y++) {
            rows.add(Variation.repeat(3, 3).pick(0, y, 0, UNTURNED[SOUTH], SOUTH) / 3);
        }
        assertEquals(List.of(1, 0, 2), rows);
    }

    /**
     * On every side, turned or mirrored in all eight ways, the block to the picture's right shows the next column and
     * the block below it the next row, also over the border of two cubes.
     */
    @Test
    void theNextBlockShowsTheNextCellOnEverySideAndTurn() {
        Variation sheet = Variation.repeat(3, 2);
        for (FaceFrame unturned : UNTURNED) {
            int[] right = {unturned.ux(), unturned.uy(), unturned.uz()};
            int[] down = {unturned.vx(), unturned.vy(), unturned.vz()};
            for (int turn = 0; turn < 8; turn++) {
                int[] u = turned(right, down, turn);
                int[] v = turned(down, right, turn);
                if (turn >= 4) {
                    v = new int[] {-v[0], -v[1], -v[2]};
                }
                FaceFrame frame = new FaceFrame(u[0], u[1], u[2], v[0], v[1], v[2]);
                for (int at : new int[] {-1, 0, 15, 16, -17}) {
                    int here = sheet.pick(at, at, at, frame, 0);
                    int beside = sheet.pick(at + u[0], at + u[1], at + u[2], frame, 0);
                    int below = sheet.pick(at + v[0], at + v[1], at + v[2], frame, 0);
                    assertEquals((here % 3 + 1) % 3, beside % 3);
                    assertEquals(here / 3, beside / 3);
                    assertEquals(here % 3, below % 3);
                    assertEquals(1 - here / 3, below / 3);
                }
            }
        }
    }

    private static int[] turned(int[] right, int[] down, int turn) {
        int[] axis = (turn & 1) == 0 ? right : down;
        int sign = (turn & 2) == 0 ? 1 : -1;
        return new int[] {sign * axis[0], sign * axis[1], sign * axis[2]};
    }
}

package cc.orthrus.quadrature.core.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CoverageMapTest {

    private static final int MAX = 100;
    /** The limit of an eye that is not under the ground. */
    private static final double NOT_UNDER = Double.POSITIVE_INFINITY;

    /** A box of five columns a side and five cubes high about cube (10, 4, 20). */
    private static CoverageMap begun() {
        CoverageMap map = new CoverageMap();
        map.begin(10, 4, 20, 2, 2);
        return map;
    }

    private static void column(CoverageMap map, int x, int z, int topY, byte... fromTheTopDown) {
        for (int i = 0; i < fromTheTopDown.length; i++) {
            if (fromTheTopDown[i] != 0) {
                map.cube(x, topY - i, z, fromTheTopDown[i]);
            }
        }
    }

    @Test
    void aColumnWithNothingHeldIsNotLoaded() {
        CoverageMap map = begun();
        map.finish(MAX);
        assertEquals(CoverageMap.NOT_LOADED, map.state(10, 20));
        assertEquals(25, map.count(CoverageMap.NOT_LOADED));
        assertEquals(CoverageMap.NONE, map.surfaceCubeY(10, 20));
        assertEquals(5, map.side());
    }

    @Test
    void theSurfaceIsTheFirstCubeUnderKnownAir() {
        CoverageMap map = begun();
        // Air, air, ground meshed, cube beneath meshed and drawing nothing.
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED,
            CoverageMap.CUBE_EMPTY);
        // The same with the ground cube still waiting to be meshed.
        column(map, 11, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD, CoverageMap.CUBE_MESHED);
        // The ground meshed and the cube beneath it waiting.
        column(map, 12, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_HELD);
        map.finish(MAX);
        assertEquals(CoverageMap.SURFACE_MESHED, map.state(10, 20));
        assertEquals(4, map.surfaceCubeY(10, 20));
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(11, 20));
        assertEquals(5, map.surfaceCubeY(11, 20));
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(12, 20));
        assertEquals(1, map.count(CoverageMap.SURFACE_MESHED));
        assertEquals(2, map.count(CoverageMap.SURFACE_WAITING));
        assertEquals(22, map.count(CoverageMap.NOT_LOADED));
    }

    @Test
    void noSurfaceIsKnownWhereAllIsAirOrNothingIsKnownAbove() {
        CoverageMap map = begun();
        // Air all the way down: the ground is below the box.
        column(map, 8, 18, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY,
            CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY);
        // The highest cube held draws something: the ground may be above it.
        column(map, 9, 18, 6, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_MESHED);
        // Air, then a cube that is not held.
        column(map, 10, 18, 6, CoverageMap.CUBE_EMPTY, (byte) 0, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertEquals(CoverageMap.NO_SURFACE, map.state(8, 18));
        assertEquals(CoverageMap.NO_SURFACE, map.state(9, 18));
        assertEquals(CoverageMap.NO_SURFACE, map.state(10, 18));
        assertEquals(CoverageMap.NONE, map.surfaceCubeY(9, 18));
        // At the world's top there is nothing above to know.
        CoverageMap top = new CoverageMap();
        top.begin(10, 4, 20, 2, 2);
        top.cube(9, 6, 18, CoverageMap.CUBE_MESHED);
        top.finish(6);
        assertEquals(CoverageMap.SURFACE_MESHED, top.state(9, 18));
    }

    @Test
    void theGenerationMovesOnlyWhenAColumnChangesOrTheBoxMoves() {
        CoverageMap map = begun();
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD);
        map.finish(MAX);
        long first = map.generation();
        map.begin(10, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD);
        map.finish(MAX);
        assertEquals(first, map.generation());
        map.begin(10, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertNotEquals(first, map.generation());
        long second = map.generation();
        map.begin(11, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertNotEquals(second, map.generation());
        assertEquals(CoverageMap.SURFACE_MESHED, map.state(10, 20));
        // A cube outside the box is passed over, and a column outside it reads as not loaded.
        map.cube(100, 4, 20, CoverageMap.CUBE_MESHED);
        assertEquals(CoverageMap.NOT_LOADED, map.state(100, 20));
    }

    @Test
    void aColumnWhoseBandIsKnownIsJudgedByTheBandsCubes() {
        CoverageMap map = begun();
        // A tree's crown over the ground: the scan would take the crown for the surface.
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_EMPTY,
            CoverageMap.CUBE_MESHED, CoverageMap.CUBE_HELD);
        map.finish(MAX);
        assertEquals(5, map.surfaceCubeY(10, 20));

        // Told that the surface spans cubes 2 to 3, the column waits on cube 2, which is not meshed.
        map.begin(10, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_EMPTY,
            CoverageMap.CUBE_MESHED, CoverageMap.CUBE_HELD);
        map.band(10, 20, 2, 3);
        map.finish(MAX);
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(10, 20));
        assertEquals(3, map.surfaceCubeY(10, 20));

        // Once both are meshed the column is.
        map.begin(10, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_EMPTY,
            CoverageMap.CUBE_MESHED, CoverageMap.CUBE_MESHED);
        map.band(10, 20, 2, 3);
        map.finish(MAX);
        assertEquals(CoverageMap.SURFACE_MESHED, map.state(10, 20));

        // A band that lies outside what is held: cubes are held, the surface is not among them.
        map.begin(10, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY);
        map.band(10, 20, -9, -8);
        map.finish(MAX);
        assertEquals(CoverageMap.NO_SURFACE, map.state(10, 20));
        // The band is forgotten at the next filling.
        map.begin(10, 4, 20, 2, 2);
        column(map, 10, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertEquals(CoverageMap.SURFACE_MESHED, map.state(10, 20));
        assertEquals(5, map.surfaceCubeY(10, 20));
    }

    @Test
    void broughtUpToDateItIsTheSameAsFilledAnew() {
        java.util.Random random = new java.util.Random(7);
        int across = 3;
        int upward = 4;
        int side = 2 * across + 1;
        int tall = 2 * upward + 1;
        byte[] world = new byte[side * side * tall];
        int[] low = new int[side * side];
        int[] high = new int[side * side];
        java.util.Arrays.fill(low, CoverageMap.NONE);
        int[] tops = new int[side * side];
        java.util.Arrays.fill(tops, CoverageMap.NONE);
        boolean[] over = new boolean[side * side];
        CoverageMap kept = new CoverageMap();
        kept.begin(10, 20, -30, across, upward);
        kept.finish(1000);
        long generation = kept.generation();
        for (int round = 0; round < 400; round++) {
            assertTrue(kept.holds(10, 20, -30, across, upward));
            kept.update();
            // A few cubes change state, a column gains or loses its band.
            for (int change = 0; change < 1 + random.nextInt(4); change++) {
                int x = random.nextInt(side);
                int y = random.nextInt(tall);
                int z = random.nextInt(side);
                byte state = (byte) random.nextInt(4);
                world[(y * side + z) * side + x] = state;
                kept.cube(10 - across + x, 20 - upward + y, -30 - across + z, state);
            }
            if (random.nextInt(3) == 0) {
                int column = random.nextInt(side * side);
                if (random.nextBoolean()) {
                    low[column] = 20 - upward + random.nextInt(tall - 1);
                    high[column] = low[column] + 1;
                    kept.band(10 - across + column % side, -30 - across + column / side, low[column], high[column]);
                } else {
                    low[column] = CoverageMap.NONE;
                    kept.noBand(10 - across + column % side, -30 - across + column / side);
                }
            }
            // Heights of ground in and over the box, which ends at block 400.
            int raised = random.nextInt(side * side);
            tops[raised] = random.nextInt(8) == 0 ? CoverageMap.NONE : 380 + random.nextInt(60);
            kept.top(10 - across + raised % side, -30 - across + raised / side, tops[raised]);
            over[raised] = random.nextBoolean();
            for (int column = 0; column < low.length; column++) {
                tellOver(kept, 10 - across + column % side, -30 - across + column / side, over[column]);
            }
            kept.finish(1000);
            CoverageMap anew = new CoverageMap();
            anew.begin(10, 20, -30, across, upward);
            for (int i = 0; i < world.length; i++) {
                if (world[i] != 0) {
                    anew.cube(10 - across + i % side, 20 - upward + i / (side * side), -30 - across + i / side % side, world[i]);
                }
            }
            for (int column = 0; column < low.length; column++) {
                anew.top(10 - across + column % side, -30 - across + column / side, tops[column]);
                if (low[column] != CoverageMap.NONE) {
                    anew.band(10 - across + column % side, -30 - across + column / side, low[column], high[column]);
                }
                tellOver(anew, 10 - across + column % side, -30 - across + column / side, over[column]);
            }
            anew.finish(1000);
            assertArrayEquals(anew.states(), kept.states(), "round " + round);
            assertArrayEquals(anew.floors(), kept.floors(), "round " + round);
            assertArrayEquals(anew.settledCubes(), kept.settledCubes(), "round " + round);
            for (byte state = 0; state < 4; state++) {
                assertEquals(anew.count(state), kept.count(state));
            }
            assertEquals(anew.meshedWithoutBand(), kept.meshedWithoutBand());
            for (int column = 0; column < low.length; column++) {
                assertEquals(anew.surfaceCubeY(10 - across + column % side, -30 - across + column / side),
                    kept.surfaceCubeY(10 - across + column % side, -30 - across + column / side));
            }
        }
        // The generation moved, and it does not move when nothing changes.
        assertTrue(kept.generation() > generation);
        long before = kept.generation();
        kept.update();
        kept.finish(1000);
        assertEquals(before, kept.generation());
        // Another box is not held: it must be filled anew.
        assertFalse(kept.holds(11, 20, -30, across, upward));
    }

    /** Tells of a column's other places as near terrain does: only where the map asks. */
    private static void tellOver(CoverageMap map, int cubeX, int cubeZ, boolean over) {
        if (map.asksOver(cubeX, cubeZ)) {
            map.over(cubeX, cubeZ, over);
        }
    }

    @Test
    void theMapFollowsDistantTerrainUnlessSetEitherWay() {
        assertTrue(CoverageMap.wanted(null, "own"));
        assertFalse(CoverageMap.wanted(null, null));
        assertFalse(CoverageMap.wanted(null, "off"));
        assertTrue(CoverageMap.wanted("true", null));
        assertTrue(CoverageMap.wanted(" TRUE ", "off"));
        assertFalse(CoverageMap.wanted("false", "own"));
        assertFalse(CoverageMap.wanted("no", "own"));
    }

    @Test
    void nearTerrainHoldsWhatLiesUnderAKnownSurfaceFromBelowIt() {
        assertTrue(CoverageMap.held(CoverageMap.SURFACE_MESHED, CoverageMap.NONE, 500, NOT_UNDER));
        assertTrue(CoverageMap.held(CoverageMap.SURFACE_MESHED, CoverageMap.NONE, 500, 0));
        // From a cave under a band that waits: under the band near terrain holds the column, from the band up it does not.
        assertTrue(CoverageMap.held(CoverageMap.SURFACE_WAITING, 6, 95.9, 45));
        assertFalse(CoverageMap.held(CoverageMap.SURFACE_WAITING, 6, 96, 45));
        // From above the band, as over the sea: the bed under a waiting surface is distant terrain's.
        assertFalse(CoverageMap.held(CoverageMap.SURFACE_WAITING, 2, 20, NOT_UNDER));
        assertFalse(CoverageMap.held(CoverageMap.SURFACE_WAITING, 2, 20, 111.6));
        assertFalse(CoverageMap.held(CoverageMap.SURFACE_WAITING, CoverageMap.NONE, -1000, -2000));
        // A surface outside the box, above it from a cave.
        assertTrue(CoverageMap.held(CoverageMap.NO_SURFACE, 9, 44, 45.6));
        assertFalse(CoverageMap.held(CoverageMap.NO_SURFACE, CoverageMap.NONE, 44, 45.6));
        assertFalse(CoverageMap.held(CoverageMap.NOT_LOADED, 6, 0, 0));
    }

    /**
     * The kept tour's hill after its far jump (DISTANT 28.3): an eye 200 blocks up in the open air, over a column
     * whose band starts at cube 7, beside a hill whose bands start at cubes 15 to 20 and wait. Distant terrain is
     * to draw the hill under those bands, which nothing else draws; from a cave it is not.
     */
    @Test
    void underAWaitingBandOnlyFromUnderTheGround() {
        CoverageMap map = new CoverageMap();
        map.begin(105, 12, -23, 2, 12);
        // The eye's column, meshed, its band at cubes 7 and 8; a hill column beside it, waiting, its band at 17 and 18.
        map.cube(105, 8, -23, CoverageMap.CUBE_MESHED);
        map.cube(105, 7, -23, CoverageMap.CUBE_MESHED);
        map.band(105, -23, 7, 8);
        map.cube(104, 17, -23, CoverageMap.CUBE_HELD);
        map.cube(104, 18, -23, CoverageMap.CUBE_EMPTY);
        map.band(104, -23, 17, 18);
        map.finish(MAX);
        assertEquals(CoverageMap.SURFACE_MESHED, map.state(105, -23));
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(104, -23));
        assertEquals(17, map.floorCubeY(104, -23));

        // In the open air below the hill's band: the eye is not under the ground, and the hill is distant terrain's.
        double open = map.eyeLimit(1680.5, 201.62, -362.5, 130);
        assertEquals(NOT_UNDER, open);
        assertFalse(CoverageMap.held(map.state(104, -23), map.floorCubeY(104, -23), 240, open));
        // Under the ground of its own column, as in a cave: what lies under the hill's band is near terrain's.
        double cave = map.eyeLimit(1680.5, 100, -362.5, 130);
        assertEquals(100, cave);
        assertTrue(CoverageMap.held(map.state(104, -23), map.floorCubeY(104, -23), 240, cave));
        // From that cave, the hill above the band is not, and the cave's own meshed column is, at any height.
        assertFalse(CoverageMap.held(map.state(104, -23), map.floorCubeY(104, -23), 272, cave));
        assertTrue(CoverageMap.held(map.state(105, -23), map.floorCubeY(105, -23), 300, cave));
        // An eye whose column has no band known, or lies outside the map, is not under the ground.
        assertEquals(NOT_UNDER, map.eyeLimit(1660.5, 100, -362.5, 130));
        assertEquals(NOT_UNDER, map.eyeLimit(5000, 100, 5000, CoverageMap.NONE));
        assertEquals(CoverageMap.NONE, map.floorCubeY(5000 >> 4, 5000 >> 4));
    }

    @Test
    void theBandsFloorIsKeptAndMovesTheGeneration() {
        CoverageMap map = new CoverageMap();
        map.begin(0, 4, 0, 1, 2);
        map.cube(0, 4, 0, CoverageMap.CUBE_HELD);
        map.band(0, 0, 5, 6);
        map.finish(100);
        int middle = map.side() + 1;
        assertEquals(5, map.floors()[middle]);
        long generation = map.generation();
        map.update();
        map.band(0, 0, 3, 4);
        map.finish(100);
        assertEquals(3, map.floors()[middle]);
        assertNotEquals(generation, map.generation());
    }

    /** A box of five columns a side, cubes -70 to -66 (blocks -1120 to -1041), deep under ground up to block 90. */
    private static CoverageMap deep() {
        CoverageMap map = new CoverageMap();
        map.begin(0, -68, 0, 2, 2);
        for (int z = -2; z <= 2; z++) {
            for (int x = -2; x <= 2; x++) {
                map.top(x, z, 90);
            }
        }
        return map;
    }

    /**
     * A great hall far below the surface: no surface cube is held, some columns read as having none and some
     * take the hall's floor for one. Near terrain holds them all, so nothing is drawn across the hall.
     */
    @Test
    void deepUnderTheGroundNearTerrainHoldsAHallsColumns() {
        CoverageMap map = deep();
        // Rock over the hall: nothing is known above the highest cube.
        column(map, 0, 0, -66, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY,
            CoverageMap.CUBE_MESHED, CoverageMap.CUBE_EMPTY);
        // The hall's air up to the box's top, its floor not meshed yet.
        column(map, 1, 0, -66, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_EMPTY,
            CoverageMap.CUBE_HELD, CoverageMap.CUBE_HELD);
        // Cubes that have only arrived, as at the box's rim: nothing says near terrain will draw them.
        column(map, -1, 0, -66, CoverageMap.CUBE_HELD, CoverageMap.CUBE_HELD);
        map.finish(MAX);
        assertEquals(CoverageMap.NO_SURFACE, map.state(0, 0));
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(1, 0));

        double eyeY = -1078;
        assertEquals(eyeY, map.eyeLimit(8, eyeY, 8, 90));
        for (int x = 0; x <= 1; x++) {
            for (double y : new double[] {-1119, -1080, -1041}) {
                assertTrue(CoverageMap.held(map.state(x, 0), map.floorCubeY(x, 0), y, eyeY), x + " at " + y);
            }
            // Over the box nothing of near terrain is: the column there is not its to hold.
            assertFalse(CoverageMap.held(map.state(x, 0), map.floorCubeY(x, 0), -1040, eyeY));
        }
        assertFalse(CoverageMap.held(map.state(-1, 0), map.floorCubeY(-1, 0), -1080, eyeY));
    }

    /**
     * A cliff that rises past the box, seen from under an overhang: the cubes of the box's topmost and lowest
     * row and of its rim are not first meshed where they lie, so near terrain holds them only where they are settled.
     */
    @Test
    void underABandOverTheBoxTheOutermostCubesAreHeldOnlyWhereSettled() {
        for (boolean told : new boolean[] {false, true}) {
            CoverageMap map = deep();
            byte waits = CoverageMap.CUBE_HELD;
            for (int[] at : new int[][] {{0, 0}, {1, 1}, {2, 0}, {-2, 0}, {0, 2}, {0, -2}}) {
                column(map, at[0], at[1], -66, waits, waits, CoverageMap.CUBE_MESHED, waits, waits);
                if (told) {
                    map.band(at[0], at[1], 5, 6);
                }
            }
            // Meshed before the box moved here.
            column(map, 1, 0, -66, CoverageMap.CUBE_MESHED, waits, waits, waits, CoverageMap.CUBE_EMPTY);
            map.finish(MAX);
            double limit = map.eyeLimit(8, -1078, 8, 90);
            for (int[] at : new int[][] {{8, 8}, {24, 24}}) {
                assertFalse(map.held(at[0], -1041, at[1], limit), "the topmost row waits");
                assertFalse(map.held(at[0], -1056, at[1], limit), "the topmost row waits");
                assertTrue(map.held(at[0], -1057, at[1], limit), "a waiting cube that can be meshed");
                assertTrue(map.held(at[0], -1104, at[1], limit), "a waiting cube that can be meshed");
                assertFalse(map.held(at[0], -1105, at[1], limit), "the lowest row waits");
            }
            for (int[] at : new int[][] {{40, 8}, {-24, 8}, {8, 40}, {8, -24}}) {
                assertFalse(map.held(at[0], -1060, at[1], limit), "the rim waits");
                assertTrue(map.held(at[0], -1080, at[1], limit), "the rim's settled cube");
            }
            assertTrue(map.held(24, -1041, 8, limit));
            assertTrue(map.held(24, -1110, 8, limit));
        }
        // Under a band within the box the whole of the column is held, as from a cave in a hill.
        CoverageMap map = deep();
        for (int x : new int[] {0, 2}) {
            column(map, x, 0, -66, CoverageMap.CUBE_HELD, CoverageMap.CUBE_HELD, CoverageMap.CUBE_HELD,
                CoverageMap.CUBE_HELD, CoverageMap.CUBE_HELD);
            map.band(x, 0, -67, -66);
        }
        map.finish(MAX);
        assertTrue(map.held(8, -1110, 8, -1100));
        assertTrue(map.held(40, -1090, 8, -1100));
    }

    /** The heights near terrain compares a column's places with: ground in the topmost row counts as over the box. */
    @Test
    void theHeightsOfTheBoxsTop() {
        CoverageMap map = deep();
        assertEquals(-1040, map.aboveBlockY());
        assertEquals(-1056, map.topRowBlockY());
    }

    @Test
    void groundWithinTheBoxOrUnknownChangesNothing() {
        // The box ends at block 112: ground that reaches to its last block is within it.
        for (int top : new int[] {CoverageMap.NONE, -2000, 60, 111}) {
            CoverageMap map = begun();
            column(map, 10, 20, 6, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_MESHED);
            column(map, 11, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD);
            map.top(10, 20, top);
            map.top(11, 20, top);
            map.finish(MAX);
            assertEquals(CoverageMap.NONE, map.floorCubeY(10, 20));
            assertEquals(4, map.floorCubeY(11, 20));
        }
        // A band told for the column is what counts, whatever its top.
        CoverageMap map = begun();
        column(map, 10, 20, 6, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_MESHED);
        map.band(10, 20, 9, 9);
        map.top(10, 20, 150);
        map.finish(MAX);
        assertEquals(9, map.floorCubeY(10, 20));
    }

    /**
     * A shaft open to the sky in the eye's column, from the surface to far below the box: the column's lowest
     * ground is the shaft's floor, so it is not roofed and its band is not known. Near terrain holds every cube
     * of it that is settled, for an eye in the shaft and for one in a closed tunnel beside it.
     */
    @Test
    void aShaftInAColumnLeavesItsSettledCubesWithNearTerrain() {
        CoverageMap map = deep();
        map.top(0, 0, -2000);
        assertTrue(map.asksOver(0, 0));
        assertFalse(map.asksOver(1, 0));
        map.over(0, 0, true);
        column(map, 0, 0, -66, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD,
            CoverageMap.CUBE_MESHED);
        column(map, 1, 0, -66, CoverageMap.CUBE_MESHED, CoverageMap.CUBE_HELD, CoverageMap.CUBE_EMPTY);
        map.finish(MAX);
        assertEquals(CoverageMap.NO_SURFACE, map.state(0, 0));
        assertEquals(CoverageMap.NONE, map.floorCubeY(0, 0));

        // In the tunnel the eye's own place has its ground over the box: under the ground. In the shaft it has not.
        double tunnel = map.eyeLimit(12, -1078, 8, 90);
        double shaft = map.eyeLimit(4, -1078, 8, -2000);
        assertEquals(-1041, tunnel);
        assertEquals(NOT_UNDER, shaft);
        for (double limit : new double[] {tunnel, shaft}) {
            assertTrue(map.held(4, -1041, 8, limit));
            assertTrue(map.held(4, -1057, 8, limit));
            // A cube that waits, one never told of, and the places above and below the box: distant terrain's.
            assertFalse(map.held(4, -1080, 8, limit));
            assertTrue(map.held(4, -1089, 8, limit));
            assertFalse(map.held(4, -1106, 8, limit));
            assertFalse(map.held(4, -1040, 8, limit));
            assertFalse(map.held(4, -1121, 8, limit));
        }
        // The roofed column beside it: whole from the tunnel, by its settled cubes from the shaft.
        assertTrue(map.held(20, -1060, 8, tunnel));
        assertFalse(map.held(20, -1060, 8, shaft));
        assertTrue(map.held(20, -1080, 8, shaft));
    }

    /** A place's ground over the box counts only for an eye within the box's heights and in ground told of. */
    @Test
    void aRoofOpenedOverAShaftIsToldByOverAlone() {
        CoverageMap map = deep();
        map.top(0, 0, -2000);
        map.over(0, 0, true);
        column(map, 0, 0, -66, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertTrue(map.held(4, -1041, 8, NOT_UNDER));

        // The lowest top stays; the rest of the column's ground no longer reaches over the box.
        map.update();
        map.top(0, 0, -2000);
        map.over(0, 0, false);
        map.finish(MAX);
        assertFalse(map.held(4, -1041, 8, NOT_UNDER));
    }

    @Test
    void anEyeOverOrUnderTheBoxOrWithoutGroundIsNotUnderIt() {
        CoverageMap map = deep();
        map.top(0, 0, -2000);
        map.finish(MAX);
        assertEquals(-1041, map.eyeLimit(8, -1040.5, 8, 90));
        assertEquals(NOT_UNDER, map.eyeLimit(8, -1040, 8, 90));
        assertEquals(-1041, map.eyeLimit(8, -1120, 8, 90));
        assertEquals(NOT_UNDER, map.eyeLimit(8, -1120.5, 8, 90));
        assertEquals(NOT_UNDER, map.eyeLimit(8, -1078, 8, -1041));
        assertEquals(-1041, map.eyeLimit(8, -1078, 8, -1040));
        assertEquals(NOT_UNDER, map.eyeLimit(8, -1078, 8, CoverageMap.NONE));
    }

    /**
     * At the surface a cube of air says nothing for the ground beside it: distant terrain's coarser hill may
     * stand in it. Only ground over the box, or a band that ends over it or in its topmost row, whose cubes
     * are not first meshed there, makes a column's settled cubes count.
     */
    @Test
    void settledCubesCountOnlyWhereGroundReachesOverTheBox() {
        CoverageMap map = begun();
        for (int x = 8; x <= 12; x++) {
            column(map, x, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD);
        }
        map.top(8, 20, 70);
        map.over(8, 20, false);
        map.top(9, 20, 70);
        map.over(9, 20, true);
        map.band(10, 20, 4, 5);
        map.top(10, 20, 70);
        map.over(10, 20, true);
        map.band(11, 20, 5, 7);
        map.over(12, 20, true);
        column(map, 10, 21, 6, CoverageMap.CUBE_HELD, CoverageMap.CUBE_EMPTY);
        map.band(10, 21, 5, 6);
        map.finish(MAX);
        assertFalse(map.settled(8, 6, 20));
        assertTrue(map.settled(9, 6, 20));
        assertFalse(map.settled(9, 5, 20));
        assertFalse(map.settled(10, 6, 20), "a band within the box is what counts");
        assertTrue(map.settled(11, 6, 20));
        assertFalse(map.settled(12, 6, 20), "a column whose heights are not known");
        assertFalse(map.settled(9, 7, 20));
        assertFalse(map.settled(9, 1, 20));
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(10, 21));
        assertFalse(map.settled(10, 6, 21));
        assertTrue(map.settled(10, 5, 21), "a band whose top is in the box's topmost row");
        assertFalse(map.settled(13, 6, 20));
    }

    /** A box higher than a word's 32 cubes: each cube keeps its own bit, and a change to one moves the generation. */
    @Test
    void settledCubesOfATallBox() {
        CoverageMap map = new CoverageMap();
        map.begin(0, 0, 0, 1, 33);
        map.top(0, 0, 5000);
        assertEquals(3, map.settledWords());
        assertEquals(-33, map.lowestCubeY());
        for (int y : new int[] {-33, -2, -1, 30, 31, 33}) {
            map.cube(0, y, 0, CoverageMap.CUBE_EMPTY);
        }
        map.finish(1000);
        int side = 9;
        assertEquals(1 | 1 << 31, map.settledCubes()[4]);
        assertEquals(1 | 1 << 31, map.settledCubes()[side + 4]);
        assertEquals(1 | 1 << 2, map.settledCubes()[2 * side + 4]);
        for (int y = -34; y <= 34; y++) {
            assertEquals(y == -33 || y == -2 || y == -1 || y == 30 || y == 31 || y == 33, map.settled(0, y, 0), "cube " + y);
        }
        long generation = map.generation();
        map.update();
        map.cube(0, 10, 0, CoverageMap.CUBE_HELD);
        map.finish(1000);
        assertEquals(generation, map.generation());
        map.update();
        map.cube(0, 10, 0, CoverageMap.CUBE_MESHED);
        map.finish(1000);
        assertNotEquals(generation, map.generation());
    }

    /** A box that moves starts with no heights: what was told of the old box's columns is not the new one's. */
    @Test
    void aNewFillingForgetsTheHeights() {
        CoverageMap map = deep();
        map.top(0, 0, -2000);
        map.over(0, 0, true);
        column(map, 0, 0, -66, CoverageMap.CUBE_MESHED);
        column(map, 1, 0, -66, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertEquals(-65, map.floorCubeY(1, 0));
        assertTrue(map.settled(0, -66, 0));

        map.begin(1, -68, 0, 2, 2);
        column(map, 1, 0, -66, CoverageMap.CUBE_MESHED);
        column(map, 2, 0, -66, CoverageMap.CUBE_MESHED);
        map.finish(MAX);
        assertEquals(CoverageMap.NONE, map.floorCubeY(1, 0));
        assertEquals(CoverageMap.NONE, map.floorCubeY(2, 0));
        assertFalse(map.settled(1, -66, 0));

        // The heights told, the column that has the old shaft's place in the map is not taken to reach over the box.
        map.top(1, 0, -2000);
        map.finish(MAX);
        assertFalse(map.settled(1, -66, 0));
    }

    /**
     * What the map cannot tell apart: land that floats over the box, with open ground under it, and rock over a
     * cave. The eye on that open ground counts as under the ground, and near terrain is taken to hold a hill
     * there that it has not meshed.
     */
    @Test
    void openGroundUnderFloatingLandCountsAsUnderTheGround() {
        CoverageMap map = begun();
        // The box ends at block 112. Every place's highest block is the floating land's, at 200.
        for (int x = 10; x <= 11; x++) {
            map.top(x, 20, 200);
            column(map, x, 20, 6, CoverageMap.CUBE_EMPTY, CoverageMap.CUBE_HELD, CoverageMap.CUBE_HELD);
        }
        map.finish(MAX);
        double limit = map.eyeLimit(168, 100, 328, 200);
        assertEquals(100, limit);
        assertTrue(map.held(180, 90, 328, limit));
    }

    /** A viewer in cube row 15 at vertical distance 12: the box holds rows 3 to 27, and rows 4 to 26 can be meshed. */
    private static CoverageMap wall(int bandLow) {
        CoverageMap map = new CoverageMap();
        map.begin(-3, 15, 6, 12, 12);
        wallCubes(map);
        map.band(0, 0, bandLow, 13);
        map.top(0, 0, bandLow * 16 + 8);
        map.finish(MAX);
        return map;
    }

    private static void wallCubes(CoverageMap map) {
        for (int y = 4; y <= 27; y++) {
            map.cube(0, y, 0, y == 27 ? CoverageMap.CUBE_HELD : y == 12 || y == 13 || y == 4 ? CoverageMap.CUBE_MESHED
                : CoverageMap.CUBE_EMPTY);
        }
        map.cube(0, 3, 0, CoverageMap.CUBE_HELD);
    }

    @Test
    void aWallOverGroundInTheMeshedRowsIsNearTerrains() {
        assertTrue(wall(4).held(8, 200, 0.99, NOT_UNDER));
    }

    @Test
    void aWallOverGroundInTheLowestRowIsNearTerrains() {
        CoverageMap map = wall(3);
        for (int pass = 0; pass < 200; pass++) {
            map.begin(-3, 15, 6, 12, 12);
            wallCubes(map);
            map.band(0, 0, 3, 13);
            map.top(0, 0, 56);
            map.finish(MAX);
        }
        assertTrue(map.held(8, 200, 0.99, NOT_UNDER), "state " + map.state(0, 0) + " after 200 refills");
    }

    @Test
    void aWallOverGroundUnderTheBoxIsNearTerrains() {
        CoverageMap map = wall(1);
        assertTrue(map.held(8, 200, 0.99, NOT_UNDER), "state " + map.state(0, 0));
    }

    @Test
    void aViewerACubeLowerLeavesTheWallToNearTerrain() {
        CoverageMap map = new CoverageMap();
        map.begin(-3, 14, 6, 12, 12);
        wallCubes(map);
        map.cube(0, 3, 0, CoverageMap.CUBE_MESHED);
        map.band(0, 0, 3, 13);
        map.finish(MAX);
        assertTrue(map.held(8, 200, 0.99, NOT_UNDER));
    }

    @Test
    void groundOnlyInTheLowestRowStaysDistantTerrains() {
        CoverageMap map = new CoverageMap();
        map.begin(-3, 15, 6, 12, 12);
        map.cube(0, 3, 0, CoverageMap.CUBE_HELD);
        map.cube(0, 4, 0, CoverageMap.CUBE_EMPTY);
        map.band(0, 0, 3, 3);
        map.finish(MAX);
        assertEquals(CoverageMap.SURFACE_WAITING, map.state(0, 0));
    }

    @Test
    void aWallCubeStillWaitingKeepsDistantTerrain() {
        CoverageMap map = new CoverageMap();
        map.begin(-3, 15, 6, 12, 12);
        wallCubes(map);
        map.cube(0, 13, 0, CoverageMap.CUBE_HELD);
        map.band(0, 0, 3, 13);
        map.finish(MAX);
        assertFalse(map.held(8, 210, 0.99, NOT_UNDER));
    }

    /** Cubes known to be empty stay open to distant terrain's coarser ground. */
    @Test
    void airOverGroundInTheLowestRowStaysDistantTerrains() {
        CoverageMap map = wall(3);
        assertFalse(map.held(8, 80, 0.99, NOT_UNDER));
        assertFalse(map.held(8, 100, 0.99, NOT_UNDER));
    }
}

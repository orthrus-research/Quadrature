package cc.orthrus.quadrature.core.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.view.View;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

class VisibilityTest {

    private static final int WEST_EAST = pairOnly(CubeConnectivity.WEST, CubeConnectivity.EAST);

    private final Visibility visibility = new Visibility();

    /** The links that join one pair of faces and no other. */
    private static int pairOnly(int a, int b) {
        for (int links = 1; links < 1 << 15; links <<= 1) {
            if (CubeConnectivity.connected(links, a, b)) {
                return links;
            }
        }
        throw new AssertionError();
    }

    /** A view from the middle of cube 0 0 0 whose volume excludes nothing, reaching two cubes. */
    private static View everywhere(boolean occlusion) {
        float[] identity = new float[16];
        identity[0] = identity[5] = identity[10] = identity[15] = 1;
        return new View().set(View.Purpose.MAIN, View.Depth.CONVENTIONAL, 8, 8, 8, 8, 8, 8, identity,
            new float[16], 2, 2, occlusion);
    }

    /** A world in which every cube has {@code fallback} links except those given. */
    private static Visibility.Cubes world(int fallback, Map<Long, Integer> special) {
        return (x, y, z) -> special.getOrDefault(CubeKey.of(x, y, z), fallback);
    }

    private Set<Long> seen() {
        Set<Long> keys = new HashSet<>();
        for (int i = 0; i < visibility.count(); i++) {
            keys.add(visibility.key(i));
        }
        assertEquals(visibility.count(), keys.size(), "a cube was listed twice");
        return keys;
    }

    @Test
    void openCubesAreAllSeenOutToTheReach() {
        assertEquals(125, visibility.search(world(CubeConnectivity.ALL, Map.of()), everywhere(true)));
        assertEquals(CubeKey.of(0, 0, 0), visibility.key(0));
    }

    @Test
    void aSealedRoomShowsItsWallsAndNothingBeyond() {
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(0, 0, 0), (int) CubeConnectivity.ALL);
        assertEquals(7, visibility.search(world(CubeConnectivity.NONE, special), everywhere(true)));
        Set<Long> seen = seen();
        assertTrue(seen.contains(CubeKey.of(1, 0, 0)));
        assertFalse(seen.contains(CubeKey.of(2, 0, 0)));
        assertFalse(seen.contains(CubeKey.of(1, 1, 0)));
    }

    @Test
    void aTunnelIsFollowedAndItsWallsAreNot() {
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(0, 0, 0), (int) CubeConnectivity.ALL);
        special.put(CubeKey.of(1, 0, 0), WEST_EAST);
        assertEquals(8, visibility.search(world(CubeConnectivity.NONE, special), everywhere(true)));
        Set<Long> seen = seen();
        assertTrue(seen.contains(CubeKey.of(2, 0, 0)));
        assertFalse(seen.contains(CubeKey.of(-2, 0, 0)));
        assertFalse(seen.contains(CubeKey.of(1, 1, 1)));
    }

    @Test
    void theSearchPassesThroughCubesThatHoldNothing() {
        // Only the far cube is solid; everything between is open and is passed through.
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(2, 0, 0), (int) CubeConnectivity.NONE);
        visibility.search(world(CubeConnectivity.ALL, special), everywhere(true));
        assertTrue(seen().contains(CubeKey.of(2, 0, 0)));
    }

    @Test
    void anUnloadedCubeIsPassedThroughAndNotListed() {
        // Everything is solid but the eye's cube, so the far cube is reached only through the gap.
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(0, 0, 0), (int) CubeConnectivity.ALL);
        special.put(CubeKey.of(1, 0, 0), -1);
        visibility.search(world(CubeConnectivity.NONE, special), everywhere(true));
        Set<Long> seen = seen();
        assertFalse(seen.contains(CubeKey.of(1, 0, 0)));
        assertTrue(seen.contains(CubeKey.of(2, 0, 0)));
        assertTrue(seen.contains(CubeKey.of(1, 1, 0)));
        assertFalse(seen.contains(CubeKey.of(2, 2, 0)));
    }

    @Test
    void aSearchThroughUnloadedCubesIsBoundedByTheReach() {
        // Nothing is loaded but two cubes: one at the edge of the reach, one just beyond it.
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(2, 2, -2), (int) CubeConnectivity.NONE);
        special.put(CubeKey.of(3, 0, 0), (int) CubeConnectivity.NONE);
        assertEquals(1, visibility.search(world(-1, special), everywhere(true)));
        assertEquals(CubeKey.of(2, 2, -2), visibility.key(0));
    }

    @Test
    void aSearchStartsFromAnEyeCubeThatIsNotLoaded() {
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(0, 0, 0), -1);
        assertEquals(124, visibility.search(world(CubeConnectivity.ALL, special), everywhere(true)));
        assertFalse(seen().contains(CubeKey.of(0, 0, 0)));
    }

    @Test
    void anEyeOutsideTheReachIsReportedAndNothingIsListed() {
        float[] identity = new float[16];
        identity[0] = identity[5] = identity[10] = identity[15] = 1;
        View view = new View().set(View.Purpose.MAIN, View.Depth.CONVENTIONAL, 8, 8, 8, 8, 8 + 16 * 5, 8, identity,
            new float[16], 2, 2, true);
        assertEquals(-1, visibility.search(world(CubeConnectivity.ALL, Map.of()), view));
        assertEquals(0, visibility.count());
    }

    @Test
    void aCubeEnteredTwoWaysIsLeftByWhatEitherAllows() {
        // Cube 1 1 0 joins west and east only. It is entered from below, which leads nowhere, and from
        // the west, which leads east.
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(0, 0, 0), (int) CubeConnectivity.ALL);
        special.put(CubeKey.of(1, 0, 0), (int) CubeConnectivity.ALL);
        special.put(CubeKey.of(0, 1, 0), (int) CubeConnectivity.ALL);
        special.put(CubeKey.of(1, 1, 0), WEST_EAST);
        visibility.search(world(CubeConnectivity.NONE, special), everywhere(true));
        Set<Long> seen = seen();
        assertTrue(seen.contains(CubeKey.of(2, 1, 0)));
        assertFalse(seen.contains(CubeKey.of(1, 2, 0)) && !seen.contains(CubeKey.of(0, 2, 0)));
    }

    @Test
    void withoutOcclusionSolidCubesHideNothing() {
        assertEquals(125, visibility.search(world(CubeConnectivity.NONE, Map.of()), everywhere(false)));
    }

    @Test
    void theSearchNeverDoublesBack() {
        // Only a passage that leaves east, climbs, and returns west above the eye could reach 0 2 0.
        Map<Long, Integer> special = new HashMap<>();
        for (int[] cube : new int[][] {{0, 0, 0}, {1, 0, 0}, {1, 1, 0}, {1, 2, 0}}) {
            special.put(CubeKey.of(cube[0], cube[1], cube[2]), (int) CubeConnectivity.ALL);
        }
        visibility.search(world(CubeConnectivity.NONE, special), everywhere(true));
        Set<Long> seen = seen();
        assertTrue(seen.contains(CubeKey.of(1, 2, 0)));
        assertTrue(seen.contains(CubeKey.of(2, 2, 0)));
        assertFalse(seen.contains(CubeKey.of(0, 2, 0)));
    }

    @Test
    void aSweepKeepsWhatIsWithinReach() {
        Visibility.CubeSet cubes = visitor -> {
            visitor.cube(0, 0, 0);
            visitor.cube(2, -2, 2);
            visitor.cube(3, 0, 0);
            visitor.cube(0, -3, 0);
        };
        assertEquals(2, visibility.sweep(cubes, everywhere(true)));
        assertEquals(CubeKey.of(2, -2, 2), visibility.key(1));
    }

    @Test
    void aSearchCanFollowASweepOnTheSameInstance() {
        visibility.sweep(visitor -> visitor.cube(0, 0, 0), everywhere(true));
        assertEquals(125, visibility.search(world(CubeConnectivity.ALL, Map.of()), everywhere(true)));
    }

    @Test
    void aSearchSaysWhetherItCameToTheEdgeOfTheBox() {
        // Open cubes everywhere: the search comes to every face of the box.
        visibility.search(world(CubeConnectivity.ALL, Map.of()), everywhere(true));
        assertEquals(0b111111, visibility.edgeFaces());
        assertTrue(visibility.edgeSteps() >= 6 * 25);
        assertEquals(0, visibility.unloadedEntered());

        // A sealed room: the search stops at its walls and never comes to the edge.
        Map<Long, Integer> special = new HashMap<>();
        special.put(CubeKey.of(0, 0, 0), (int) CubeConnectivity.ALL);
        visibility.search(world(CubeConnectivity.NONE, special), everywhere(true));
        assertEquals(0, visibility.edgeFaces());
        assertEquals(0, visibility.edgeSteps());

        // A tunnel running east and west: only those two faces of the box are come to.
        visibility.search(world(WEST_EAST, Map.of()), everywhere(true));
        assertEquals(1 << CubeConnectivity.WEST | 1 << CubeConnectivity.EAST, visibility.edgeFaces());
        assertEquals(2, visibility.edgeSteps());

        // Cubes that are not loaded are passed through and counted.
        Map<Long, Integer> missing = new HashMap<>();
        missing.put(CubeKey.of(1, 0, 0), -1);
        missing.put(CubeKey.of(2, 0, 0), -1);
        visibility.search(world(WEST_EAST, missing), everywhere(true));
        assertEquals(2, visibility.unloadedEntered());
        assertEquals(1 << CubeConnectivity.WEST | 1 << CubeConnectivity.EAST, visibility.edgeFaces());
    }

    @Test
    void cubesPastTheBoxAreNeverCountedAndCubesInsideItThatNeverLoadAre() {
        // The view reaches two cubes each way. Loaded within that box and nothing past it: the search comes to every
        // face of the box and counts nothing, so a view at the edge of what is loaded can be caught up.
        Visibility.Cubes box = (x, y, z) -> Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) <= 2
            ? CubeConnectivity.ALL : -1;
        visibility.search(box, everywhere(true));
        assertEquals(0b111111, visibility.edgeFaces());
        assertEquals(0, visibility.unloadedEntered());
        // A server that loads one cube less than the client's distances: the box's outer shell never arrives and is
        // counted, which is why a count that stands still also means caught up (TerrainSettle).
        Visibility.Cubes nearer = (x, y, z) -> Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) <= 1
            ? CubeConnectivity.ALL : -1;
        visibility.search(nearer, everywhere(true));
        assertEquals(125 - 27, visibility.unloadedEntered());
    }

    /** A view from the middle of cube 0 0 0 holding only what lies between two heights of x. */
    private static View between(double west, double east) {
        float[] identity = new float[16];
        identity[0] = identity[5] = identity[10] = identity[15] = 1;
        float[] projection = new float[16];
        double half = (east - west) / 2;
        projection[0] = (float) (1 / half);
        projection[5] = projection[10] = 0.01f;
        projection[12] = (float) (-((west + east) / 2 - 8) / half);
        projection[15] = 1;
        return new View().set(View.Purpose.MAIN, View.Depth.CONVENTIONAL, 8, 8, 8, 8, 8, 8, identity,
            projection, 2, 2, true);
    }

    /** A world in which the eye's cube is open, one cube stands out by {@code steps} and all else has {@code fallback}. */
    private static Visibility.Cubes standingOut(int fallback, long standing, int steps) {
        return new Visibility.Cubes() {
            @Override
            public int links(int x, int y, int z) {
                long key = CubeKey.of(x, y, z);
                return key == CubeKey.of(0, 0, 0) || key == standing ? CubeConnectivity.ALL : fallback;
            }

            @Override
            public int overhang(int x, int y, int z) {
                return CubeKey.of(x, y, z) == standing ? steps : 0;
            }
        };
    }

    @Test
    void aCubeWhoseGeometryAloneIsInTheViewIsListed() {
        long east = CubeKey.of(1, 0, 0);
        View view = between(1, 15);
        visibility.search(standingOut(CubeConnectivity.NONE, east, 0), view);
        assertFalse(seen().contains(east));
        visibility.search(standingOut(CubeConnectivity.NONE, east, 8), view);
        assertFalse(seen().contains(east), "half a block does not reach a view a block away");
        visibility.search(standingOut(CubeConnectivity.NONE, east, 16), view);
        assertTrue(seen().contains(east));
    }

    @Test
    void theSearchDoesNotGoOnThroughACubeListedForWhatStandsOutOfIt() {
        long between = CubeKey.of(1, 0, 0);
        long beyond = CubeKey.of(2, 0, 0);
        // Only the cube two along is in the view by its own box, and the only way to it is through the one between.
        visibility.search(standingOut(CubeConnectivity.NONE, between, 16), between(33, 47));
        Set<Long> seen = seen();
        assertTrue(seen.contains(between));
        assertFalse(seen.contains(beyond));
    }

    @Test
    void anUnloadedCubeIsNotListedForAnyReach() {
        long east = CubeKey.of(1, 0, 0);
        Visibility.Cubes cubes = new Visibility.Cubes() {
            @Override
            public int links(int x, int y, int z) {
                return CubeKey.of(x, y, z) == east ? -1 : CubeConnectivity.NONE;
            }

            @Override
            public int overhang(int x, int y, int z) {
                return 16;
            }
        };
        visibility.search(cubes, between(1, 15));
        assertFalse(seen().contains(east));
    }

    @Test
    void aSweepListsACubeByWhatStandsOutOfIt() {
        long east = CubeKey.of(1, 0, 0);
        long farther = CubeKey.of(2, 0, 0);
        int[] steps = new int[1];
        Visibility.CubeSet set = new Visibility.CubeSet() {
            @Override
            public void each(CubeVisitor visitor) {
                visitor.cube(0, 0, 0);
                visitor.cube(1, 0, 0);
                visitor.cube(2, 0, 0);
            }

            @Override
            public int overhang(int x, int y, int z) {
                return x == 0 ? 0 : steps[0];
            }
        };
        View view = between(1, 15);
        visibility.sweep(set, view);
        assertEquals(Set.of(CubeKey.of(0, 0, 0)), seen());
        steps[0] = 16;
        visibility.sweep(set, view);
        assertEquals(Set.of(CubeKey.of(0, 0, 0), east), seen());
        assertFalse(seen().contains(farther));
    }
}

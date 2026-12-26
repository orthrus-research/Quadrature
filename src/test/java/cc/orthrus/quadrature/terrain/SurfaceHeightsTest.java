package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cc.orthrus.quadrature.core.terrain.SurfaceBand;

import io.github.opencubicchunks.cubicchunks.api.client.ICubeSource;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;

/**
 * When a kept surface band is asked for again, over one chunk column: a wall along one row of its block
 * columns, its top in cube 13, and ground elsewhere in cube 3, or none at all in one block column.
 */
class SurfaceHeightsTest {

    /** The cubes loaded, and how often the column's heights were asked for. */
    private static final class Column {
        final Set<Integer> loaded = new HashSet<>();
        final SurfaceHeights heights;
        boolean hole;
        long version;
        int asked;

        Column() {
            heights = new SurfaceHeights((ICubeSource) Proxy.newProxyInstance(ICubeSource.class.getClassLoader(),
                new Class<?>[] {ICubeSource.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "surfaceHeights" -> fill((int[]) args[2], (int[]) args[3], (boolean[]) args[4]);
                    case "surfaceVersion" -> version;
                    default -> throw new UnsupportedOperationException(method.getName());
                }));
        }

        private int fill(int[] ground, int[] liquid, boolean[] fromLoaded) {
            asked++;
            int answered = 0;
            for (int i = 0; i < 256; i++) {
                int cube = i < 16 ? 13 : 3;
                fromLoaded[i] = loaded.contains(cube) && !(hole && i == 255);
                ground[i] = fromLoaded[i] ? cube * 16 + 16 : Integer.MIN_VALUE;
                liquid[i] = Integer.MIN_VALUE;
                answered += fromLoaded[i] ? 1 : 0;
            }
            return answered;
        }

        /** A cube arrives, and the column is looked at as the coverage pass does. */
        void arrive(int cubeY) {
            loaded.add(cubeY);
            version++;
            heights.touched(0, cubeY, 0);
            heights.arrived(0, cubeY, 0);
            look();
        }

        void leave(int cubeY) {
            loaded.remove(cubeY);
            version++;
            heights.touched(0, cubeY, 0);
            look();
        }

        void look() {
            if (!heights.known(0, 0)) {
                heights.ask(0, 0);
            }
        }

        int lowest() {
            return SurfaceBand.lowest(heights.band(0, 0));
        }
    }

    private static Column wallSeenFromHigh() {
        Column column = new Column();
        column.arrive(13);
        assertEquals(13, column.lowest());
        return column;
    }

    @Test
    void groundThatLoadsLaterUnderAWallJoinsItsBand() {
        Column column = wallSeenFromHigh();
        column.arrive(3);
        assertEquals(3, column.lowest());
        assertEquals(13, SurfaceBand.highest(column.heights.band(0, 0)));
    }

    @Test
    void aCubeUnderTheBandMeshedAnewAsksNothing() {
        Column column = wallSeenFromHigh();
        column.version++;
        column.heights.touched(0, 5, 0);
        column.look();
        assertEquals(1, column.asked);
    }

    @Test
    void aBandThatEveryBlockColumnAnsweredIsNotAskedForCubesUnderIt() {
        Column column = wallSeenFromHigh();
        column.arrive(3);
        int asked = column.asked;
        for (int y = 1; y >= -20; y--) {
            column.arrive(y);
        }
        assertEquals(asked, column.asked);
    }

    /** Down to the ground, up again until it is gone, and down again: once a cube that arrives, none that leaves. */
    @Test
    void flyingDownAndUpAsksOncePerCubeArrivingUnderAPartialBand() {
        Column column = wallSeenFromHigh();
        column.hole = true;
        for (int y = 11; y >= 3; y--) {
            column.arrive(y);
        }
        assertEquals(10, column.asked);
        assertEquals(3, column.lowest());
        for (int y = 2; y >= 0; y--) {
            column.arrive(y);
        }
        assertEquals(13, column.asked);
        column.leave(0);
        column.leave(1);
        assertEquals(13, column.asked, "cubes leaving under the band");
        // Cube 2 lies beside the band and cube 3 in it: each is asked for, as before.
        column.leave(2);
        column.leave(3);
        assertEquals(13, column.lowest());
        int asked = column.asked;
        for (int y = 4; y <= 11; y++) {
            column.leave(y);
        }
        assertEquals(asked, column.asked, "cubes leaving under the band");
        for (int y = 11; y >= 3; y--) {
            column.arrive(y);
        }
        assertEquals(asked + 9, column.asked);
        assertEquals(3, column.lowest());
    }
}

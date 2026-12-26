package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TileChoiceTest {

    /** Every frame: each axis direction to the right, with each direction at right angles to it down. */
    static List<FaceFrame> frames() {
        int[][] axes = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        List<FaceFrame> frames = new ArrayList<>();
        for (int[] u : axes) {
            for (int[] v : axes) {
                if (u[0] * v[0] + u[1] * v[1] + u[2] * v[2] == 0) {
                    frames.add(new FaceFrame(u[0], u[1], u[2], v[0], v[1], v[2]));
                }
            }
        }
        return frames;
    }

    /** Right, bottom right, bottom, bottom left, left, top left, top, top right: steps along u and v. */
    private static final int[][] STEPS = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};

    @Test
    void everyMaskOnEveryFrameGivesItsTileAndSaysWhatItAsked() {
        assertEquals(24, frames().size());
        for (FaceFrame frame : frames()) {
            for (int mask = 0; mask < 256; mask++) {
                Set<List<Integer>> joined = new HashSet<>();
                for (int i = 0; i < 8; i++) {
                    if ((mask & 1 << i) != 0) {
                        joined.add(at(frame, i));
                    }
                }
                Set<List<Integer>> asked = new HashSet<>();
                TileChoice choice = TileChoice.of(frame, 5, -7, 11, (x, y, z, ox, oy, oz) -> {
                    assertEquals(List.of(5, -7, 11), List.of(x, y, z));
                    asked.add(List.of(ox, oy, oz));
                    return joined.contains(List.of(ox, oy, oz));
                });
                assertEquals(TileCases.of(mask), choice.tileCase(), frame + " mask " + mask);
                Set<List<Integer>> reported = new HashSet<>();
                for (int i = 0; i < 8; i++) {
                    if ((choice.asked() & 1 << i) != 0) {
                        reported.add(at(frame, i));
                    }
                }
                assertEquals(asked, reported, frame + " mask " + mask);
                for (int corner = 1; corner < 8; corner += 2) {
                    boolean bothSides = (mask & 1 << corner - 1) != 0 && (mask & 1 << (corner + 1) % 8) != 0;
                    assertEquals(bothSides, asked.contains(at(frame, corner)), "corner " + corner + " mask " + mask);
                }
                assertEquals(TileCases.RIGHT | TileCases.BOTTOM | TileCases.LEFT | TileCases.TOP,
                    choice.asked() & 0b01010101, "sides are always asked");
            }
        }
    }

    private static List<Integer> at(FaceFrame frame, int direction) {
        int u = STEPS[direction][0];
        int v = STEPS[direction][1];
        return List.of(5 + u * frame.ux() + v * frame.vx(), -7 + u * frame.uy() + v * frame.vy(),
            11 + u * frame.uz() + v * frame.vz());
    }

    @Test
    void aFrameNeedsTwoAxesAtRightAngles() {
        assertThrows(IllegalArgumentException.class, () -> new FaceFrame(1, 0, 0, 1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FaceFrame(1, 0, 0, -1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new FaceFrame(1, 1, 0, 0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new FaceFrame(2, 0, 0, 0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new FaceFrame(0, 0, 0, 0, 1, 0));
    }

    /** A join by two sides asks those two alone, however its picture lies, so no other neighbor changes its tile. */
    @Test
    void aJoinOfOneAxisAsksItsTwoSidesAlone() {
        for (int[][] turn : new int[][][] {{{1, 0, 0}, {0, -1, 0}}, {{0, -1, 0}, {-1, 0, 0}}, {{-1, 0, 0}, {0, 1, 0}},
            {{0, 1, 0}, {1, 0, 0}}, {{-1, 0, 0}, {0, -1, 0}}, {{0, -1, 0}, {1, 0, 0}}, {{1, 0, 0}, {0, 1, 0}},
            {{0, 1, 0}, {-1, 0, 0}}}) {
            int[] u = turn[0];
            int[] v = turn[1];
            FaceFrame frame = new FaceFrame(u[0], u[1], u[2], v[0], v[1], v[2]);
            for (Join join : new Join[] {Join.HORIZONTAL, Join.VERTICAL}) {
                int[] axis = join == Join.HORIZONTAL ? u : v;
                for (int joined = 0; joined < 4; joined++) {
                    java.util.Set<java.util.List<Integer>> asked = new java.util.HashSet<>();
                    int ahead = joined & 1;
                    int behind = joined >> 1;
                    TileChoice choice = TileChoice.of(frame, join, 0, 0, 0, (ownX, ownY, ownZ, x, y, z) -> {
                        asked.add(java.util.List.of(x, y, z));
                        return (x == axis[0] && y == axis[1] && z == axis[2] ? ahead : behind) != 0;
                    });
                    assertEquals(java.util.Set.of(java.util.List.of(axis[0], axis[1], axis[2]),
                        java.util.List.of(-axis[0], -axis[1], -axis[2])), asked);
                    assertEquals(joined, join.place(choice.tileCase()));
                }
            }
        }
    }
}

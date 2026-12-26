package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.terrain.TouchingSides;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Tiles stay right across cube borders under Quadrature's rebuild rule: a build records which touching cubes it
 * read, and a change in a touching cube rebuilds a cube only if its last build read that one. Eight cubes meet at
 * the origin. A face is drawn where its block is solid and the block in front is not, and joins a solid neighbor
 * whose own face is not covered, which is the default rule for a neighbor. Run again with {@code fold}, where a covered
 * neighbor does not join only when the block covering it is of the face's own kind.
 */
class ConnectedRebuildTest {

    private static final int AIR = 0;

    /** The six faces: the step out of the face, and its frame as seen from there. */
    private static final int[][] NORMALS = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
    private static final FaceFrame[] FRAMES = {
        new FaceFrame(1, 0, 0, 0, 0, -1), new FaceFrame(1, 0, 0, 0, 0, 1),
        new FaceFrame(-1, 0, 0, 0, -1, 0), new FaceFrame(1, 0, 0, 0, -1, 0),
        new FaceFrame(0, 0, 1, 0, -1, 0), new FaceFrame(0, 0, -1, 0, -1, 0),
    };

    /** The same stored state, with {@code covered} as the run has it: the default, or fold. */
    private ConnectedEntry entry;

    private record Kind(int kind) implements Cell {
        @Override
        public String block() {
            return "test:" + kind;
        }

        @Override
        public Object state() {
            return kind;
        }

        @Override
        public String property(String name) {
            return null;
        }

        @Override
        public int word() {
            return 0;
        }
    }

    /** A block's place, or a cube's. */
    private record At(int x, int y, int z) {
    }

    /** What the last build of a cube left: its faces' tiles, and the touching cubes it read. */
    private record Built(Map<Integer, Integer> tiles, int reads) {
    }

    /** Every block ever set, in loaded and unloaded cubes. An unloaded cube reads as air. */
    private final Map<At, Integer> blocks = new HashMap<>();
    private final Map<At, Boolean> loaded = new HashMap<>();
    private final Map<At, Built> built = new HashMap<>();

    private static At cubeOf(int x, int y, int z) {
        return new At(x >> 4, y >> 4, z >> 4);
    }

    private final class Build {
        private final At cube;
        private int reads;

        Build(At cube) {
            this.cube = cube;
        }

        int read(int x, int y, int z) {
            reads |= TouchingSides.bit(TouchingSides.offset(x, cube.x() * 16),
                TouchingSides.offset(y, cube.y() * 16), TouchingSides.offset(z, cube.z() * 16)) & TouchingSides.ALL;
            return loaded.getOrDefault(cubeOf(x, y, z), false) ? blocks.getOrDefault(new At(x, y, z), AIR) : AIR;
        }

        /** The model through the core's own join rule: a cell is its kind, and a solid block covers a face. */
        private Joining.View view() {
            return new Joining.View() {
                @Override
                public Cell at(int x, int y, int z) {
                    return new Kind(read(x, y, z));
                }

                @Override
                public boolean covered(int x, int y, int z, int nx, int ny, int nz) {
                    return read(x + nx, y + ny, z + nz) != AIR;
                }
            };
        }

        Built run() {
            Map<Integer, Integer> tiles = new HashMap<>();
            for (At at : blocks.keySet()) {
                if (!cubeOf(at.x(), at.y(), at.z()).equals(cube) || read(at.x(), at.y(), at.z()) == AIR) {
                    continue;
                }
                for (int face = 0; face < 6; face++) {
                    int[] n = NORMALS[face];
                    if (read(at.x() + n[0], at.y() + n[1], at.z() + n[2]) != AIR) {
                        continue;
                    }
                    TileChoice choice = TileChoice.of(FRAMES[face], at.x(), at.y(), at.z(),
                        Joining.of(FRAMES[face], entry, view()));
                    int key = ((at.x() & 15) << 8 | (at.y() & 15) << 4 | at.z() & 15) * 6 + face;
                    tiles.put(key, choice.tileCase());
                }
            }
            return new Built(tiles, reads);
        }
    }

    private void rebuild(At cube) {
        built.put(cube, new Build(cube).run());
    }

    /** A change of a cube's blocks within the bounds: it, and each touching cube that reads say it must. */
    private void changed(At cube, int reached) {
        if (loaded.getOrDefault(cube, false)) {
            rebuild(cube);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if ((dx | dy | dz) == 0 || (reached & TouchingSides.bit(dx, dy, dz)) == 0) {
                        continue;
                    }
                    At other = new At(cube.x() + dx, cube.y() + dy, cube.z() + dz);
                    Built last = built.get(other);
                    if (last != null && (last.reads() & TouchingSides.bit(-dx, -dy, -dz)) != 0) {
                        rebuild(other);
                    }
                }
            }
        }
    }

    /** The masks a face can show, a corner only beside both its sides; a case's number is its place in this list. */
    private static final List<Integer> SHOWN = IntStream.range(0, 256)
        .filter(mask -> IntStream.of(1, 3, 5, 7)
            .allMatch(c -> (mask >> c & 1) == 0 || (mask >> c - 1 & 1) != 0 && (mask >> (c + 1) % 8 & 1) != 0))
        .boxed().toList();

    /** Right, bottom right, bottom, bottom left, left, top left, top, top right: steps along u and v. */
    private static final int[][] STEPS = {{1, 0}, {1, 1}, {0, 1}, {-1, 1}, {-1, 0}, {-1, -1}, {0, -1}, {1, -1}};

    private int truth(int x, int y, int z) {
        return loaded.getOrDefault(cubeOf(x, y, z), false) ? blocks.getOrDefault(new At(x, y, z), AIR) : AIR;
    }

    /** A cube's tiles worked out from the blocks as they are, with none of the core's decisions. */
    private Map<Integer, Integer> expected(At cube) {
        Map<Integer, Integer> tiles = new HashMap<>();
        for (At at : blocks.keySet()) {
            int own = truth(at.x(), at.y(), at.z());
            if (!cubeOf(at.x(), at.y(), at.z()).equals(cube) || own == AIR) {
                continue;
            }
            for (int face = 0; face < 6; face++) {
                int[] n = NORMALS[face];
                if (truth(at.x() + n[0], at.y() + n[1], at.z() + n[2]) != AIR) {
                    continue;
                }
                FaceFrame frame = FRAMES[face];
                int mask = 0;
                for (int direction = 0; direction < 8; direction++) {
                    int u = STEPS[direction][0];
                    int v = STEPS[direction][1];
                    int x = at.x() + u * frame.ux() + v * frame.vx();
                    int y = at.y() + u * frame.uy() + v * frame.vy();
                    int z = at.z() + u * frame.uz() + v * frame.vz();
                    int front = truth(x + n[0], y + n[1], z + n[2]);
                    boolean cover = entry.covered() == ConnectedEntry.Covered.FOLD ? front == own : front != AIR;
                    if (truth(x, y, z) == own && !cover) {
                        mask |= 1 << direction;
                    }
                }
                for (int corner = 1; corner < 8; corner += 2) {
                    if ((mask >> corner - 1 & 1) == 0 || (mask >> (corner + 1) % 8 & 1) == 0) {
                        mask &= ~(1 << corner);
                    }
                }
                int key = ((at.x() & 15) << 8 | (at.y() & 15) << 4 | at.z() & 15) * 6 + face;
                tiles.put(key, SHOWN.indexOf(mask));
            }
        }
        return tiles;
    }

    private void assertEveryBuiltCubeIsRight(String step) {
        for (Map.Entry<At, Built> entry : built.entrySet()) {
            assertEquals(expected(entry.getKey()), entry.getValue().tiles(), step + ", cube " + entry.getKey());
        }
    }

    /** A block within 3 of the point where the eight cubes meet. */
    private static int near(Random random) {
        return random.nextInt(6) - 3;
    }

    @Test
    void randomEditsLoadsAndUnloadsAcrossEightCubesKeepEveryTileRight() {
        randomRuns(ConnectedEntry.Covered.BREAK);
    }

    /** The blocks are of two kinds and air, so covering blocks both match and do not. */
    @Test
    void theSameHoldsWhereTheCoveringBlockDecides() {
        randomRuns(ConnectedEntry.Covered.FOLD);
    }

    private void randomRuns(ConnectedEntry.Covered covered) {
        entry = new ConnectedEntry(null, Join.ALL, Variation.ONE, Match.same(null, List.of()), covered, null);
        for (long seed = 1; seed <= 8; seed++) {
            Random random = new Random(seed);
            blocks.clear();
            loaded.clear();
            built.clear();
            for (int x = -3; x < 3; x++) {
                for (int y = -3; y < 3; y++) {
                    for (int z = -3; z < 3; z++) {
                        blocks.put(new At(x, y, z), random.nextInt(3));
                    }
                }
            }
            for (int x = -1; x <= 0; x++) {
                for (int y = -1; y <= 0; y++) {
                    for (int z = -1; z <= 0; z++) {
                        loaded.put(new At(x, y, z), false);
                    }
                }
            }
            for (int x = -1; x <= 0; x++) {
                for (int y = -1; y <= 0; y++) {
                    for (int z = -1; z <= 0; z++) {
                        loaded.put(new At(x, y, z), true);
                        changed(new At(x, y, z), TouchingSides.ALL);
                    }
                }
            }
            int faces = 0;
            for (int step = 0; step < 400; step++) {
                if (random.nextInt(8) == 0) {
                    At cube = new At(random.nextInt(2) - 1, random.nextInt(2) - 1, random.nextInt(2) - 1);
                    boolean load = !loaded.get(cube);
                    loaded.put(cube, load);
                    if (!load) {
                        built.remove(cube);
                    }
                    changed(cube, TouchingSides.ALL);
                } else {
                    int x = near(random);
                    int y = near(random);
                    int z = near(random);
                    At cube = cubeOf(x, y, z);
                    if (!loaded.get(cube)) {
                        continue;
                    }
                    // Mostly air or one kind, so faces are open often enough to join.
                    blocks.put(new At(x, y, z), random.nextInt(5) < 2 ? AIR : random.nextInt(5) == 0 ? 2 : 1);
                    changed(cube, TouchingSides.reached(x & 15, y & 15, z & 15, x & 15, y & 15, z & 15));
                }
                assertEveryBuiltCubeIsRight("seed " + seed + " step " + step);
                faces += built.values().stream().mapToInt(b -> b.tiles().size()).sum();
            }
            assertTrue(faces > 1000, "the model draws faces: " + faces);
        }
    }
}

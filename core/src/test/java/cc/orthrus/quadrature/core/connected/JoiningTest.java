package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.ConnectedEntry.Covered;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JoiningTest {

    /** A block with its properties and its word. */
    private record Placed(String block, Map<String, String> properties, int word) implements Cell {
        @Override
        public Object state() {
            return List.of(block, properties);
        }

        @Override
        public String property(String name) {
            return properties.get(name);
        }
    }

    private static final Placed AIR = new Placed("minecraft:air", Map.of(), 0);

    private static Placed casing(String variant, String lit) {
        return new Placed("mymod:casing", Map.of("variant", variant, "lit", lit), 0);
    }

    /**
     * Glass as the game culls it: a face is not drawn against the same block, and no face of anything is drawn
     * against a solid block.
     */
    private static class World implements Joining.View {
        private final Map<List<Integer>, Placed> blocks = new HashMap<>();

        void put(int x, int y, int z, Placed block) {
            blocks.put(List.of(x, y, z), block);
        }

        @Override
        public Cell at(int x, int y, int z) {
            return blocks.getOrDefault(List.of(x, y, z), AIR);
        }

        @Override
        public boolean covered(int x, int y, int z, int nx, int ny, int nz) {
            Cell in = at(x + nx, y + ny, z + nz);
            return !in.block().equals(AIR.block())
                && (in.block().equals(at(x, y, z).block()) || in.block().endsWith("stone"));
        }
    }

    /** The north face: seen from the north, right is west. */
    private static final FaceFrame NORTH = new FaceFrame(-1, 0, 0, 0, -1, 0);

    private static ConnectedEntry entry(Match with, boolean coveredJoins) {
        return entry(with, coveredJoins ? Covered.JOIN : Covered.BREAK);
    }

    private static ConnectedEntry entry(Match with, Covered covered) {
        return new ConnectedEntry(null, Join.ALL, Variation.ONE, with, covered, null);
    }

    @Test
    void theNormalLeavesEveryFaceHoweverItsPictureIsTurned() {
        // For each face: the step out of it, and its picture's right and down as usually laid.
        int[][][] faces = {
            {{0, -1, 0}, {1, 0, 0}, {0, 0, -1}}, {{0, 1, 0}, {1, 0, 0}, {0, 0, 1}},
            {{0, 0, -1}, {-1, 0, 0}, {0, -1, 0}}, {{0, 0, 1}, {1, 0, 0}, {0, -1, 0}},
            {{-1, 0, 0}, {0, 0, 1}, {0, -1, 0}}, {{1, 0, 0}, {0, 0, -1}, {0, -1, 0}},
        };
        for (int[][] face : faces) {
            int[] u = face[1];
            int[] v = face[2];
            for (int turn = 0; turn < 4; turn++) {
                FaceFrame frame = new FaceFrame(u[0], u[1], u[2], v[0], v[1], v[2]);
                assertEquals(List.of(face[0][0], face[0][1], face[0][2]),
                    List.of(frame.normalX(), frame.normalY(), frame.normalZ()), frame.toString());
                // A quarter turn: down becomes right, and left becomes down.
                int[] left = {-u[0], -u[1], -u[2]};
                u = v;
                v = left;
            }
        }
    }

    @Test
    void aFacesOwnCellIsReadOnce() {
        List<List<Integer>> read = new java.util.ArrayList<>();
        Joining.View view = new Joining.View() {
            @Override
            public Cell at(int x, int y, int z) {
                read.add(List.of(x, y, z));
                return AIR;
            }

            @Override
            public boolean covered(int x, int y, int z, int nx, int ny, int nz) {
                return false;
            }
        };
        TileChoice.of(NORTH, 0, 0, 0, Joining.of(NORTH, entry(Match.same(null, List.of()), false), view));
        assertEquals(9, read.size(), read.toString());
        assertEquals(1, read.stream().filter(List.of(0, 0, 0)::equals).count(), read.toString());
    }

    @Test
    void anLOfGlassBreaksAtTheCoveredArmUnlessCoveredJoins() {
        Placed glass = new Placed("mymod:glass", Map.of(), 0);
        World world = new World();
        world.put(0, 0, 0, glass);
        world.put(1, 0, 0, glass);
        // The foot of the L, in front of the second block: its north face is against this one.
        world.put(1, 0, -1, glass);
        Match same = Match.same(null, List.of());
        // East of this block is on the left of its north face.
        assertEquals(TileCases.of(0),
            TileChoice.of(NORTH, 0, 0, 0, Joining.of(NORTH, entry(same, false), world)).tileCase());
        assertEquals(TileCases.of(TileCases.LEFT),
            TileChoice.of(NORTH, 0, 0, 0, Joining.of(NORTH, entry(same, true), world)).tileCase());
    }

    /** A world where every face with a block against it is covered, whatever the block. */
    private static World everythingCovers() {
        return new World() {
            @Override
            public boolean covered(int x, int y, int z, int nx, int ny, int nz) {
                return !at(x + nx, y + ny, z + nz).block().equals(AIR.block());
            }
        };
    }

    /** Whether the lamp east of a lamp joins it, with this block set against the eastern one's north face. */
    private static boolean joinsBehind(Placed front, Match with, Covered covered) {
        Placed lamp = new Placed("mymod:lamp", Map.of("color", "white"), 0);
        World world = everythingCovers();
        world.put(0, 0, 0, lamp);
        world.put(1, 0, 0, lamp);
        world.put(1, 0, -1, front);
        return Joining.of(NORTH, entry(with, covered), world).join(0, 0, 0, 1, 0, 0);
    }

    @Test
    void foldBreaksOnlyWhereTheCoveringBlockJoins() {
        Placed lamp = new Placed("mymod:lamp", Map.of("color", "white"), 0);
        Placed lime = new Placed("mymod:lamp", Map.of("color", "lime"), 0);
        Placed stone = new Placed("minecraft:stone", Map.of(), 0);
        Placed coil = new Placed("mymod:coil", Map.of(), 0);
        Match state = Match.same(null, List.of());
        Match listed = Match.same(null, List.of(new BlockEntry("mymod:coil", Map.of())));

        assertFalse(joinsBehind(lamp, state, Covered.FOLD), "the same block");
        assertTrue(joinsBehind(stone, state, Covered.FOLD), "a foreign block");
        assertTrue(joinsBehind(coil, state, Covered.FOLD), "another connected block");
        assertTrue(joinsBehind(lime, state, Covered.FOLD), "another state of the block");
        assertFalse(joinsBehind(lime, Match.same(List.of(), List.of()), Covered.FOLD), "any state joins");
        assertFalse(joinsBehind(coil, listed, Covered.FOLD), "a block listed in with");
        assertTrue(joinsBehind(AIR, state, Covered.FOLD), "nothing covering");

        assertFalse(joinsBehind(stone, state, Covered.BREAK));
        assertTrue(joinsBehind(lamp, state, Covered.JOIN));
    }

    @Test
    void theCoveringBlockIsJudgedByTheFacesOwnBlockNotTheNeighbor() {
        Placed lamp = new Placed("mymod:lamp", Map.of(), 0);
        Placed coil = new Placed("mymod:coil", Map.of(), 0);
        // The lamp's faces list the coil: a lamp in front joins with the lamp, and is not one the coil is listed with.
        ConnectedEntry listed = entry(Match.same(null, List.of(new BlockEntry("mymod:coil", Map.of()))), Covered.FOLD);
        World world = everythingCovers();
        world.put(0, 0, 0, lamp);
        world.put(1, 0, 0, coil);
        assertTrue(Joining.of(NORTH, listed, world).join(0, 0, 0, 1, 0, 0));
        world.put(1, 0, -1, lamp);
        assertFalse(Joining.of(NORTH, listed, world).join(0, 0, 0, 1, 0, 0));

        // A corner neighbor on the top face, covered from above.
        world.put(1, 0, 1, coil);
        assertTrue(Joining.of(0, 1, 0, listed, world).join(0, 0, 0, 1, 0, 1));
        world.put(1, 1, 1, lamp);
        assertFalse(Joining.of(0, 1, 0, listed, world).join(0, 0, 0, 1, 0, 1));
    }

    @Test
    void stateComparesEveryPropertyAndTheWord() {
        Match state = Match.same(null, List.of());
        assertTrue(state.matches(casing("steel", "false"), casing("steel", "false")));
        assertFalse(state.matches(casing("steel", "false"), casing("steel", "true")));
        Placed one = new Placed("mymod:carrier", Map.of(), 1);
        assertFalse(state.matches(one, new Placed("mymod:carrier", Map.of(), 2)));
        assertTrue(state.matches(one, new Placed("mymod:carrier", Map.of(), 1)));
    }

    @Test
    void sameComparesOnlyWhatItNames() {
        Match variant = Match.same(List.of("variant"), List.of());
        assertTrue(variant.matches(casing("steel", "false"), casing("steel", "true")));
        assertFalse(variant.matches(casing("steel", "false"), casing("bronze", "false")));
        Match block = Match.same(List.of(), List.of());
        assertTrue(block.matches(casing("steel", "false"), casing("bronze", "true")));
        assertTrue(block.matches(new Placed("mymod:carrier", Map.of(), 1), new Placed("mymod:carrier", Map.of(), 2)));
        assertFalse(block.matches(casing("steel", "false"), AIR));
        assertFalse(Match.same(List.of("absent"), List.of()).matches(casing("a", "b"), casing("a", "b")));
    }

    @Test
    void namedBlocksJoinOneWay() {
        Match casing = Match.same(null, List.of(new BlockEntry("mymod:glass", Map.of("variant", "steel"))));
        Placed steel = new Placed("mymod:glass", Map.of("variant", "steel"), 3);
        assertTrue(casing.matches(casing("steel", "false"), steel));
        assertFalse(casing.matches(casing("steel", "false"), new Placed("mymod:glass", Map.of("variant", "iron"), 0)));
        assertFalse(Match.same(null, List.of()).matches(steel, casing("steel", "false")));
    }

    @Test
    void theFirstEntryThatAdmitsTheBlockWins() {
        ConnectedEntry pipes = new ConnectedEntry(null, Join.ALL, Variation.ONE, Match.same(null, List.of()), Covered.BREAK,
            List.of(new BlockEntry("mymod:pipe", Map.of())));
        ConnectedEntry rest = entry(Match.same(List.of(), List.of()), false);
        Placed pipe = new Placed("mymod:pipe", Map.of(), 0);
        assertEquals(pipes, ConnectedEntry.first(List.of(pipes, rest), pipe));
        assertEquals(rest, ConnectedEntry.first(List.of(pipes, rest), casing("a", "b")));
        assertEquals(null, ConnectedEntry.first(List.of(pipes), casing("a", "b")));
        ConnectedEntry none = new ConnectedEntry(null, Join.ALL, Variation.ONE, Match.same(null, List.of()), Covered.BREAK, List.of());
        assertFalse(none.admits(pipe));
    }
}

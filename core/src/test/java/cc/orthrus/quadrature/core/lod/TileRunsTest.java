package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TileRunsTest {

    /** A tile of the test terrain with its strata joined, as distant terrain keeps it, tinted 0 to 7. */
    static RunTile kept(long seed) {
        RunTile tile = Tiles.fill(Tiles.terrain(seed), (x, z) -> Tiles.hash(seed, x >> 4, z >> 4) % 8);
        tile.collapseBuried();
        return tile;
    }

    static void assertSameMesh(TileMesh expected, TileMesh actual) {
        assertEquals(expected.faces(), actual.faces());
        for (int group = 0; group < TileMesh.GROUPS; group++) {
            assertEquals(expected.count(group), actual.count(group));
            for (int i = 0; i < expected.count(group); i++) {
                assertEquals(expected.record(group, i), actual.record(group, i));
            }
        }
        for (int z = 0; z < RunTile.CELLS; z++) {
            for (int x = 0; x < RunTile.CELLS; x++) {
                assertEquals(expected.tint(x, z), actual.tint(x, z));
            }
        }
    }

    @Test
    void aCopyMeshesAsTheTileItWasTakenFrom() {
        RunMesher mesher = new RunMesher();
        for (long seed = 1; seed <= 4; seed++) {
            RunTile tile = kept(seed);
            TileRuns runs = TileRuns.of(tile);
            assertEquals(tile.runs(), runs.runs());
            TileMesh original = new TileMesh();
            mesher.mesh(tile, original);
            RunTile again = new RunTile(Tiles.FLOOR, Tiles.CEILING);
            runs.into(again);
            TileMesh copied = new TileMesh();
            mesher.mesh(again, copied);
            assertSameMesh(original, copied);
            assertEquals(runs, TileRuns.of(again));
            assertEquals(0, runs.columnsDiffering(TileRuns.of(again)));
        }
        assertNotEquals(TileRuns.of(kept(1)), TileRuns.of(kept(2)));
        assertThrows(IllegalArgumentException.class, () -> TileRuns.of(kept(1)).into(new RunTile(0, 64)));
    }

    @Test
    void aRunPacksIntoOneIntAndOutOfRangeIsRefused() {
        int run = TileRuns.pack(4096, RunTile.WATER, 8191);
        assertEquals(4096, TileRuns.top(run));
        assertEquals(RunTile.WATER, TileRuns.kind(run));
        assertEquals(8191, TileRuns.material(run));
        assertEquals(0, run >>> 28);
        assertThrows(IllegalArgumentException.class, () -> TileRuns.pack(0, RunTile.AIR, 0));
        assertThrows(IllegalArgumentException.class, () -> TileRuns.pack(4097, RunTile.AIR, 0));
        assertThrows(IllegalArgumentException.class, () -> TileRuns.pack(1, RunTile.AIR, 8192));
        // A tint must fit a char.
        RunTile negative = Tiles.fill(Tiles.terrain(1), (x, z) -> x);
        assertThrows(IllegalArgumentException.class, () -> TileRuns.of(negative));
    }

    @Test
    void partsThatDoNotMakeATileAreRefused() {
        int height = Tiles.CEILING - Tiles.FLOOR;
        int[] counts = new int[RunTile.COLUMNS];
        int[] runs = new int[RunTile.COLUMNS];
        char[] tints = new char[RunTile.COLUMNS];
        java.util.Arrays.fill(counts, 1);
        java.util.Arrays.fill(runs, TileRuns.pack(height, RunTile.AIR, 0));
        TileRuns empty = TileRuns.of(0, 0, 0, Tiles.FLOOR, Tiles.CEILING, counts, runs, tints);
        assertEquals(RunTile.COLUMNS, empty.runs());
        // A column short of the ceiling.
        int[] shortRuns = runs.clone();
        shortRuns[7] = TileRuns.pack(height - 1, RunTile.AIR, 0);
        assertThrows(IllegalArgumentException.class,
            () -> TileRuns.of(0, 0, 0, Tiles.FLOOR, Tiles.CEILING, counts, shortRuns, tints));
        // Runs left over after the last column, and a column with none.
        int[] extra = java.util.Arrays.copyOf(runs, runs.length + 1);
        assertThrows(IllegalArgumentException.class,
            () -> TileRuns.of(0, 0, 0, Tiles.FLOOR, Tiles.CEILING, counts, extra, tints));
        int[] none = counts.clone();
        none[3] = 0;
        assertThrows(IllegalArgumentException.class,
            () -> TileRuns.of(0, 0, 0, Tiles.FLOOR, Tiles.CEILING, none, runs, tints));
        // A run that does not rise, and a kind no tile has.
        int[] two = counts.clone();
        two[0] = 2;
        int[] flat = new int[RunTile.COLUMNS + 1];
        java.util.Arrays.fill(flat, TileRuns.pack(height, RunTile.AIR, 0));
        assertThrows(IllegalArgumentException.class,
            () -> TileRuns.of(0, 0, 0, Tiles.FLOOR, Tiles.CEILING, two, flat, tints));
        int[] odd = runs.clone();
        odd[0] = TileRuns.pack(height, 7, 0);
        assertThrows(IllegalArgumentException.class,
            () -> TileRuns.of(0, 0, 0, Tiles.FLOOR, Tiles.CEILING, counts, odd, tints));
    }
}

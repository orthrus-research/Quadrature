package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RunPatchTest {

    private static final int STONE = Tiles.code(1, RunTile.OPAQUE);
    private static final int GOLD = Tiles.code(7, RunTile.OPAQUE);

    /** What stands at each block of a column of a finished tile, {@code material << 3 | kind}, floor up. */
    private static int[] blocks(RunTile tile, int x, int z) {
        int c = RunTile.column(x, z);
        int[] out = new int[Tiles.HEIGHT];
        for (int r = tile.start[c]; r < tile.start[c + 1]; r++) {
            for (int y = tile.bottom(c, r); y < tile.top[r]; y++) {
                out[y - Tiles.FLOOR] = Tiles.code(tile.material[r], tile.kind[r]);
            }
        }
        return out;
    }

    private static int[] expected(Tiles.Blocks blocks, int x, int z) {
        int[] out = new int[Tiles.HEIGHT];
        for (int y = Tiles.FLOOR; y < Tiles.CEILING; y++) {
            out[y - Tiles.FLOOR] = blocks.at(x, z, y);
        }
        return out;
    }

    @Test
    void spansReplaceTheirHeightsAndTheRestStands() {
        Tiles.Blocks ground = (x, z, y) -> y < 10 ? STONE : Tiles.AIR;
        RunTile base = Tiles.fill(ground);
        RunPatch patch = new RunPatch();
        patch.reset(TileKey.of(0, 0, 0), 9);
        // Column (3, 4): a gold tower from 10 to 26, in the cube from 0 to 16 and the one from 16 to 32.
        patch.beginSpan(RunTile.column(3, 4), 0, 16);
        patch.addRun(10, 1, RunTile.OPAQUE);
        patch.addRun(16, 7, RunTile.OPAQUE);
        patch.beginSpan(RunTile.column(3, 4), 16, 32);
        patch.addRun(26, 7, RunTile.OPAQUE);
        patch.addRun(32, 0, RunTile.AIR);
        // The apron's column (-1, 64): a pit, the cube from -16 to 0 clipped by the floor at -8.
        patch.beginSpan(RunTile.column(-1, 64), -16, 0);
        patch.addRun(-12, 1, RunTile.OPAQUE);
        patch.addRun(0, 0, RunTile.AIR);
        patch.finish();
        assertEquals(3, patch.spans());
        assertEquals(2, patch.columns());
        RunTile merged = new RunTile(Tiles.FLOOR, Tiles.CEILING);
        patch.apply(base, merged);
        Tiles.Blocks tower = (x, z, y) -> y < 10 ? STONE : y < 26 ? GOLD : Tiles.AIR;
        assertArrayEquals(expected(tower, 3, 4), blocks(merged, 3, 4));
        Tiles.Blocks pit = (x, z, y) -> y < 0 ? Tiles.AIR : y < 10 ? STONE : Tiles.AIR;
        assertArrayEquals(expected(pit, -1, 64), blocks(merged, -1, 64));
        assertArrayEquals(expected(ground, 9, 9), blocks(merged, 9, 9));
        // Runs of one material still join: the untouched column is two runs, the tower three.
        assertEquals(2, merged.runs(RunTile.column(9, 9)));
        assertEquals(3, merged.runs(RunTile.column(3, 4)));
        assertEquals(level(base), level(merged));
    }

    private static int level(RunTile tile) {
        return tile.level() * 1_000_000 + tile.originX() + tile.originZ();
    }

    @Test
    void aPatchOverAMergedTileGivesWhatItGivesOverThePreview() {
        Tiles.Blocks terrain = Tiles.terrain(5);
        RunTile preview = Tiles.fill(terrain);
        RunPatch first = new RunPatch();
        first.reset(1, 3);
        first.beginSpan(RunTile.column(10, 10), 0, 16);
        first.addRun(16, 7, RunTile.OPAQUE);
        first.finish();
        RunPatch later = new RunPatch();
        later.reset(1, 5);
        later.beginSpan(RunTile.column(10, 10), 0, 16);
        later.addRun(8, 7, RunTile.OPAQUE);
        later.addRun(16, 0, RunTile.AIR);
        later.beginSpan(RunTile.column(11, 10), 16, 32);
        later.addRun(32, 7, RunTile.OPAQUE);
        later.finish();
        RunTile once = new RunTile(Tiles.FLOOR, Tiles.CEILING);
        first.apply(preview, once);
        once.collapseBuried();
        RunTile twice = new RunTile(Tiles.FLOOR, Tiles.CEILING);
        later.apply(once, twice);
        RunTile direct = new RunTile(Tiles.FLOOR, Tiles.CEILING);
        later.apply(preview, direct);
        for (int z = -1; z <= RunTile.CELLS; z++) {
            for (int x = -1; x <= RunTile.CELLS; x++) {
                if (Math.abs(x - 10) > 2 || Math.abs(z - 10) > 2) {
                    continue;
                }
                int[] a = blocks(twice, x, z);
                int[] b = blocks(direct, x, z);
                // The buried strata joined in the merged tile keep one material, so the two agree in kind.
                for (int y = 0; y < Tiles.HEIGHT; y++) {
                    assertEquals(b[y] & 7, a[y] & 7, "kind at " + x + " " + z + " " + (y + Tiles.FLOOR));
                }
            }
        }
    }

    @Test
    void aCopyIsTheTile() {
        RunTile tile = Tiles.fill(Tiles.terrain(9));
        RunTile copy = new RunTile(Tiles.FLOOR, Tiles.CEILING);
        copy.copyFrom(tile);
        assertEquals(tile.runs(), copy.runs());
        for (int z = -1; z <= RunTile.CELLS; z += 7) {
            for (int x = -1; x <= RunTile.CELLS; x += 5) {
                assertArrayEquals(blocks(tile, x, z), blocks(copy, x, z));
            }
        }
        assertThrows(IllegalArgumentException.class, () -> new RunTile(0, 16).copyFrom(tile));
    }

    @Test
    void aSpanMustBeFilledAndSpansRiseWithoutOverlap() {
        RunPatch patch = new RunPatch();
        patch.reset(1, 1);
        patch.beginSpan(5, 0, 16);
        patch.addRun(8, 1, RunTile.OPAQUE);
        assertThrows(IllegalStateException.class, () -> patch.beginSpan(6, 0, 16));
        patch.addRun(16, 0, RunTile.AIR);
        assertThrows(IllegalStateException.class, () -> patch.beginSpan(5, 8, 24));
        assertThrows(IllegalStateException.class, () -> patch.beginSpan(4, 32, 48));
        patch.beginSpan(5, 16, 32);
        assertThrows(IllegalStateException.class, () -> patch.addRun(40, 1, RunTile.OPAQUE));
        patch.addRun(32, 0, RunTile.AIR);
        patch.finish();
        assertThrows(IllegalStateException.class, () -> patch.beginSpan(9, 0, 16));
    }
}

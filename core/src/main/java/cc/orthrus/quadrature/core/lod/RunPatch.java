package cc.orthrus.quadrature.core.lod;

import java.util.Arrays;

/**
 * The overlay of edits for one distant tile, as spans of runs to lay over its columns (DISTANT 25): for each patched
 * column, apron included, one or more spans, each replacing the tile's runs from its bottom up to its top with runs of
 * its own. Above, below and between the spans the tile's runs stand, so the terrain preview shows where nothing was
 * edited.
 *
 * <p>Built column by column in index order ({@link RunTile#column}), each column's spans from the bottom, each span's
 * runs from its bottom up to its top. Not safe for use from more than one thread. Allocates only when it grows.
 */
public final class RunPatch {

    private long key;
    private long version;
    private int column = -1;
    private int spans;
    private int runs;
    private final int[] columnStart = new int[RunTile.COLUMNS + 1];
    private int[] spanBottom = new int[64];
    private int[] spanTop = new int[64];
    private int[] spanRuns = new int[65];
    private int[] runTop = new int[256];
    private int[] runMaterial = new int[256];
    private byte[] runKind = new byte[256];
    private int cursorY;
    private boolean finished;

    /** Empties the patch for a tile and the version of the edits it holds. */
    public void reset(long key, long version) {
        this.key = key;
        this.version = version;
        column = -1;
        spans = 0;
        runs = 0;
        finished = false;
        spanRuns[0] = 0;
    }

    public long key() {
        return key;
    }

    public long version() {
        return version;
    }

    /** Starts a span of a column, from {@code bottom} up to {@code top}, exclusive: above the column's last span. */
    public void beginSpan(int columnIndex, int bottom, int top) {
        if (finished || columnIndex < column || columnIndex >= RunTile.COLUMNS || top <= bottom) {
            throw new IllegalStateException("Span " + bottom + " to " + top + " of column " + columnIndex);
        }
        endSpan();
        if (columnIndex == column && spans > 0 && bottom < spanTop[spans - 1]) {
            throw new IllegalStateException("Span " + bottom + " to " + top + " overlaps the one below it");
        }
        while (column < columnIndex) {
            columnStart[++column] = spans;
        }
        if (spans == spanBottom.length) {
            spanBottom = Arrays.copyOf(spanBottom, spans * 2);
            spanTop = Arrays.copyOf(spanTop, spans * 2);
            spanRuns = Arrays.copyOf(spanRuns, spans * 2 + 1);
        }
        spanBottom[spans] = bottom;
        spanTop[spans] = top;
        spans++;
        spanRuns[spans] = runs;
        cursorY = bottom;
    }

    /** Adds the span's next run, up to {@code topExclusive}. */
    public void addRun(int topExclusive, int material, byte kind) {
        if (spans == 0 || topExclusive <= cursorY || topExclusive > spanTop[spans - 1]) {
            throw new IllegalStateException("Run to " + topExclusive + " after " + cursorY);
        }
        if (runs == runTop.length) {
            runTop = Arrays.copyOf(runTop, runs * 2);
            runMaterial = Arrays.copyOf(runMaterial, runs * 2);
            runKind = Arrays.copyOf(runKind, runs * 2);
        }
        runTop[runs] = topExclusive;
        runMaterial[runs] = material;
        runKind[runs] = kind;
        runs++;
        spanRuns[spans] = runs;
        cursorY = topExclusive;
    }

    private void endSpan() {
        if (spans > 0 && cursorY != spanTop[spans - 1]) {
            throw new IllegalStateException("A span ends at " + cursorY + ", not " + spanTop[spans - 1]);
        }
    }

    /** Closes the patch. */
    public void finish() {
        endSpan();
        while (column < RunTile.COLUMNS) {
            columnStart[++column] = spans;
        }
        finished = true;
    }

    /** Spans held. */
    public int spans() {
        return spans;
    }

    /** Columns with at least one span. */
    public int columns() {
        requireFinished();
        int count = 0;
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            count += columnStart[c + 1] > columnStart[c] ? 1 : 0;
        }
        return count;
    }

    /**
     * Lays the patch over a finished tile into another, which it empties first: the tile's runs, but within each span
     * the span's own, clipped to the tile's height. Both tiles span the same heights; they may not be one tile.
     */
    public void apply(RunTile base, RunTile into) {
        requireFinished();
        base.requireFinished();
        if (base == into || base.floorY() != into.floorY() || base.ceilingY() != into.ceilingY()) {
            throw new IllegalArgumentException("A patch is laid from one tile into another of the same height");
        }
        int floor = base.floorY();
        int ceiling = base.ceilingY();
        into.reset(base.level(), base.originX(), base.originZ());
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            into.beginColumn(base.tint[c]);
            int y = floor;
            for (int s = columnStart[c]; s < columnStart[c + 1]; s++) {
                int bottom = Math.max(spanBottom[s], floor);
                int top = Math.min(spanTop[s], ceiling);
                if (bottom >= top) {
                    continue;
                }
                copy(base, c, y, bottom, into);
                int below = spanBottom[s];
                for (int r = spanRuns[s]; r < spanRuns[s + 1]; r++) {
                    int from = Math.max(below, bottom);
                    int to = Math.min(runTop[r], top);
                    if (from < to) {
                        into.addRun(from, to, runMaterial[r], runKind[r]);
                    }
                    below = runTop[r];
                }
                y = top;
            }
            copy(base, c, y, ceiling, into);
        }
        into.finish();
    }

    /** The tile's runs of a column from {@code from} up to {@code to}. */
    private static void copy(RunTile base, int c, int from, int to, RunTile into) {
        if (from >= to) {
            return;
        }
        for (int r = base.start[c]; r < base.start[c + 1]; r++) {
            int bottom = base.bottom(c, r);
            int top = base.top[r];
            if (top <= from) {
                continue;
            }
            if (bottom >= to) {
                break;
            }
            into.addRun(Math.max(bottom, from), Math.min(top, to), base.material[r], base.kind[r]);
        }
    }

    private void requireFinished() {
        if (!finished) {
            throw new IllegalStateException("The patch is not finished");
        }
    }
}

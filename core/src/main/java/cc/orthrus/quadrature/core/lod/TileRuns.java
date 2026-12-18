package cc.orthrus.quadrature.core.lod;

import java.util.Arrays;

/**
 * A finished {@link RunTile} as a compact copy that does not change: its columns' runs, apron
 * included, and their tints. Kept beside each stored tile once its buried strata are joined
 * ({@link RunTile#collapseBuried}), so that the tile can be meshed again, merged with an overlay's
 * runs or written to disk without sampling it again.
 *
 * <p>A run is one int: its top less the tile's floor less one in bits 16 to 27, its kind in bits 13
 * to 15 and its material in bits 0 to 12. A column's runs follow one another from the floor up and
 * the last reaches the ceiling, as in the tile. A tint is a char: 0 to 65,535.
 */
public final class TileRuns {

    private static final int MATERIAL_BITS = 13;
    private static final int KIND_SHIFT = MATERIAL_BITS;
    private static final int TOP_SHIFT = 16;

    private final int level;
    private final int originX;
    private final int originZ;
    private final int floorY;
    private final int ceilingY;
    /** Each column's first run; the last entry is the number of runs. */
    private final int[] start;
    private final int[] runs;
    private final char[] tints;

    private TileRuns(int level, int originX, int originZ, int floorY, int ceilingY, int[] start, int[] runs,
        char[] tints) {
        this.level = level;
        this.originX = originX;
        this.originZ = originZ;
        this.floorY = floorY;
        this.ceilingY = ceilingY;
        this.start = start;
        this.runs = runs;
        this.tints = tints;
    }

    /** A copy of a finished tile. */
    public static TileRuns of(RunTile tile) {
        tile.requireFinished();
        int count = tile.start[RunTile.COLUMNS];
        int[] start = Arrays.copyOf(tile.start, RunTile.COLUMNS + 1);
        int[] runs = new int[count];
        int floor = tile.floorY();
        for (int i = 0; i < count; i++) {
            runs[i] = pack(tile.top[i] - floor, tile.kind[i], tile.material[i]);
        }
        char[] tints = new char[RunTile.COLUMNS];
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            int tint = tile.tint[c];
            if (tint < 0 || tint > Character.MAX_VALUE) {
                throw new IllegalArgumentException("Tint " + tint + " of column " + c);
            }
            tints[c] = (char) tint;
        }
        return new TileRuns(tile.level(), tile.originX(), tile.originZ(), floor, tile.ceilingY(), start, runs, tints);
    }

    /**
     * A tile from its parts, as a reader of a stored copy has them, each checked: every column's
     * runs rise from the floor, each above the last, and the last ends at the ceiling.
     *
     * @param counts each column's number of runs
     * @param runs   every run, in {@link #run} form, column after column
     * @throws IllegalArgumentException where the parts do not make a tile
     */
    public static TileRuns of(int level, int originX, int originZ, int floorY, int ceilingY, int[] counts, int[] runs,
        char[] tints) {
        if (ceilingY <= floorY || ceilingY - floorY > FaceRecord.MAXIMUM_HEIGHT || level < 0 || level >= TileKey.LEVELS) {
            throw new IllegalArgumentException("A tile of level " + level + " from " + floorY + " to " + ceilingY);
        }
        if (counts.length != RunTile.COLUMNS || tints.length != RunTile.COLUMNS) {
            throw new IllegalArgumentException("A tile has " + RunTile.COLUMNS + " columns");
        }
        int[] start = new int[RunTile.COLUMNS + 1];
        int at = 0;
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            start[c] = at;
            if (counts[c] < 1 || counts[c] > runs.length - at) {
                throw new IllegalArgumentException("Column " + c + " has " + counts[c] + " runs");
            }
            int below = 0;
            for (int r = at; r < at + counts[c]; r++) {
                int top = top(runs[r]);
                if (top <= below || kind(runs[r]) > RunTile.DETAIL) {
                    throw new IllegalArgumentException("Run " + r + " of column " + c);
                }
                below = top;
            }
            if (below != ceilingY - floorY) {
                throw new IllegalArgumentException("Column " + c + " ends at " + (floorY + below));
            }
            at += counts[c];
        }
        if (at != runs.length) {
            throw new IllegalArgumentException(runs.length - at + " runs past the last column");
        }
        start[RunTile.COLUMNS] = at;
        return new TileRuns(level, originX, originZ, floorY, ceilingY, start, runs.clone(), tints.clone());
    }

    /** A run as one int: its top above the floor (1 to 4,096), its kind and its material. */
    public static int pack(int topAboveFloor, int kind, int material) {
        if (topAboveFloor < 1 || topAboveFloor > FaceRecord.MAXIMUM_HEIGHT || kind < 0 || kind > 7 || material < 0
            || material >= FaceRecord.MATERIALS) {
            throw new IllegalArgumentException("Run " + topAboveFloor + " " + kind + " " + material);
        }
        return (topAboveFloor - 1) << TOP_SHIFT | kind << KIND_SHIFT | material;
    }

    /** A packed run's top above the tile's floor, 1 to 4,096. */
    public static int top(int run) {
        return (run >>> TOP_SHIFT) + 1;
    }

    public static byte kind(int run) {
        return (byte) (run >>> KIND_SHIFT & 7);
    }

    public static int material(int run) {
        return run & (1 << MATERIAL_BITS) - 1;
    }

    /** Fills a tile with these runs, ready to mesh. The tile must span the same heights. */
    public void into(RunTile tile) {
        if (tile.floorY() != floorY || tile.ceilingY() != ceilingY) {
            throw new IllegalArgumentException("A tile from " + tile.floorY() + " to " + tile.ceilingY()
                + " cannot take runs from " + floorY + " to " + ceilingY);
        }
        tile.reset(level, originX, originZ);
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            tile.beginColumn(tints[c]);
            int bottom = floorY;
            for (int r = start[c]; r < start[c + 1]; r++) {
                int top = floorY + top(runs[r]);
                tile.addRun(bottom, top, material(runs[r]), kind(runs[r]));
                bottom = top;
            }
        }
        tile.finish();
    }

    public int level() {
        return level;
    }

    public int originX() {
        return originX;
    }

    public int originZ() {
        return originZ;
    }

    public int floorY() {
        return floorY;
    }

    public int ceilingY() {
        return ceilingY;
    }

    /** Runs held, apron included. */
    public int runs() {
        return runs.length;
    }

    /** The first run of a column ({@link RunTile#column}); a column's runs end where the next's begin. */
    public int start(int column) {
        return start[column];
    }

    /** A run in packed form: {@link #top}, {@link #kind}, {@link #material}. */
    public int run(int index) {
        return runs[index];
    }

    public int tint(int column) {
        return tints[column];
    }

    /** About what it takes on the heap. */
    public long bytes() {
        return 64L + 4L * start.length + 4L * runs.length + 2L * tints.length;
    }

    /** Whether two tiles hold the same runs and tints at the same place. */
    @Override
    public boolean equals(Object other) {
        if (!(other instanceof TileRuns)) {
            return false;
        }
        TileRuns that = (TileRuns) other;
        return level == that.level && originX == that.originX && originZ == that.originZ && floorY == that.floorY
            && ceilingY == that.ceilingY && Arrays.equals(start, that.start) && Arrays.equals(runs, that.runs)
            && Arrays.equals(tints, that.tints);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(runs) * 31 + Arrays.hashCode(tints);
    }

    /** Columns, apron included, whose runs or tint differ from another tile's of the same place. */
    public int columnsDiffering(TileRuns that) {
        int count = 0;
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            if (tints[c] != that.tints[c] || !Arrays.equals(runs, start[c], start[c + 1], that.runs, that.start[c],
                that.start[c + 1])) {
                count++;
            }
        }
        return count;
    }
}

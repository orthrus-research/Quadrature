package cc.orthrus.quadrature.core.lod;

/**
 * A diagnostic count of popping while distant terrain arrives: over a square of places, each a level 0
 * tile's ground, the level that draws each place frame after frame since a moment (a jump), and how
 * often a place turns coarser than it has already been drawn since, and then finer again. A place that
 * goes from level 1 to level 3 and back to level 1 popped twice where it need not have: it is counted
 * once as {@link #coarsened} and once as {@link #restored}. A place that turns coarser and stays so, as
 * kept fine ground does when the coarse tile that is its level now arrives, is counted as coarsened only.
 * A place drawn by nothing is passed over.
 *
 * <p>Holds its square only; the caller says what draws each place ({@link Cover#drawnLevel}).
 */
public final class Pops {

    private final int side;
    private final byte[] finest;
    private final byte[] last;
    private final byte[] state;
    private long firstX;
    private long firstZ;
    private int coarsened;
    private int restored;
    private int sampled;
    private final int[] coarsenedFrom = new int[TileKey.LEVELS];

    private static final byte NONE = -1;
    private static final byte COARSENED = 1;
    private static final byte RESTORED = 2;

    /** A square of {@code side} places a side. */
    public Pops(int side) {
        this.side = side;
        finest = new byte[side * side];
        last = new byte[side * side];
        state = new byte[side * side];
        reset(0, 0);
    }

    /** Forgets every place and centers the square on a place, as level 0 tile positions. */
    public void reset(long centerX, long centerZ) {
        firstX = centerX - side / 2;
        firstZ = centerZ - side / 2;
        java.util.Arrays.fill(finest, NONE);
        java.util.Arrays.fill(last, NONE);
        java.util.Arrays.fill(state, (byte) 0);
        java.util.Arrays.fill(coarsenedFrom, 0);
        coarsened = 0;
        restored = 0;
        sampled = 0;
    }

    /** The first place of the square on x, then on z, as level 0 tile positions. */
    public long firstX() {
        return firstX;
    }

    public long firstZ() {
        return firstZ;
    }

    public int side() {
        return side;
    }

    /**
     * Says which level draws a place now: a level, or a negative number where nothing draws it. A place
     * outside the square is passed over.
     */
    public void observe(long cellX, long cellZ, int level) {
        long x = cellX - firstX;
        long z = cellZ - firstZ;
        if (level < 0 || x < 0 || z < 0 || x >= side || z >= side) {
            return;
        }
        int at = (int) (z * side + x);
        if (finest[at] == NONE) {
            sampled++;
        }
        if (finest[at] != NONE && level > finest[at] && state[at] == 0) {
            state[at] = COARSENED;
            coarsened++;
            coarsenedFrom[finest[at]]++;
        } else if (state[at] == COARSENED && level < last[at]) {
            state[at] = RESTORED;
            restored++;
        }
        if (finest[at] == NONE || level < finest[at]) {
            finest[at] = (byte) level;
        }
        last[at] = (byte) level;
    }

    /** Places drawn at least once since the reset. */
    public int sampled() {
        return sampled;
    }

    /** Places drawn coarser than they had already been drawn since the reset. */
    public int coarsened() {
        return coarsened;
    }

    /** Of those, places drawn finer again afterward: ground that popped coarser and back. */
    public int restored() {
        return restored;
    }

    /** Of the places coarsened, those whose finest level before was this one. */
    public int coarsenedFrom(int level) {
        return coarsenedFrom[level];
    }
}

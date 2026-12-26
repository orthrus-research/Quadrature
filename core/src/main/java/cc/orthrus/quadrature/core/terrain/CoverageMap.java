package cc.orthrus.quadrature.core.terrain;

/**
 * For every chunk column of the box near terrain holds cubes in, whether the column's surface is
 * loaded and meshed: what something that draws terrain beyond the box, or in place of what has not
 * arrived, needs to know.
 *
 * <p>Where nothing tells near terrain where a column's surface is, it is found from what is known of
 * the column's cubes, from the top of the box down. A cube that has been meshed and draws nothing is taken
 * as air above the ground; the first cube under such air that is not one is the surface cube. The
 * surface band is that cube and the one beneath it.
 *
 * <ul>
 * <li>{@link #NOT_LOADED}: no cube of the column is held.</li>
 * <li>{@link #NO_SURFACE}: cubes are held and no surface is known among them: all that is known is
 * air, so the ground lies below the box; or nothing is known above the highest cube that holds
 * something, so the ground may lie above it.</li>
 * <li>{@link #SURFACE_WAITING}: the surface cube is known and it, or the cube beneath it, is held and
 * not meshed: it waits its turn, or it lacks a neighbor and cannot be meshed.</li>
 * <li>{@link #SURFACE_MESHED}: the surface cube holds a mesh and the cube beneath it does not wait.</li>
 * </ul>
 *
 * <p>Filled anew: {@link #begin}, {@link #cube} for every cube held, {@link #finish}. Or, while the box
 * stays where it is, brought up to date: {@link #update}, {@link #cube} for each cube whose state has
 * changed, with {@link #CUBE_GONE} for one no longer held, then {@link #finish}, which works out again
 * only the columns that were touched.
 *
 * <p>Deep under the ground no cube of any column's surface is held, and the scan finds nothing or takes
 * a cave's floor for the surface. {@link #top} says how high a column's ground reaches whether or not
 * the cubes there are held. A column whose ground reaches over the box at every place is <i>roofed</i>:
 * its surface band lies above the box, so everything of it within the box is under the ground.
 *
 * <p>One open place, as a shaft, a chasm or a cave's mouth, keeps a column from being roofed. So in every
 * column whose ground <i>reaches over the box</i> at any place, or into its topmost row, where no cube is meshed for
 * the first time, the map also keeps, cube by cube, which are meshed or known to draw nothing ({@link #settled}): near
 * terrain holds those whatever the column's state. In any other column whose surface band reaches the
 * box's lowest row, or lies under it, the map keeps the meshed cubes alone.
 *
 * <p>The box's outermost cubes, its lowest and topmost row and its rim of columns, are not meshed for the first time
 * where they lie, for want of a neighbor; one already meshed, as when the box moved, is kept and meshed again when it
 * changes. Where a column's ground lies over the box they are near terrain's only if settled ({@link #held(double,
 * double, double, double)}). The box is the client's: where a server sends fewer columns than that, the last ones it
 * sends lie inside the box and count as if they could be meshed.
 */
public final class CoverageMap {

    /**
     * Whether near terrain works the map out, from its two settings: {@code quadrature.coverage}, and
     * {@code quadrature.distant}, distant terrain's. On while distant terrain is drawn ({@code own}),
     * which then gives a place up only where the map says near terrain has meshed its column: with the
     * box of held cubes in its place, ground the server has sent and near terrain has not meshed yet
     * is drawn by neither, and a viewer in motion sees a pit walled by distant columns ahead of near
     * terrain (DISTANT 28). Elsewhere off unless {@code true}; {@code false} turns it off either way.
     *
     * @param coverage the value of {@code quadrature.coverage}, or null where it is unset
     * @param distant the value of {@code quadrature.distant}, or null where it is unset
     */
    public static boolean wanted(String coverage, String distant) {
        if (coverage != null) {
            return "true".equalsIgnoreCase(coverage.trim());
        }
        return "own".equals(distant);
    }

    /** A column's state. */
    public static final byte NOT_LOADED = 0;
    public static final byte NO_SURFACE = 1;
    public static final byte SURFACE_WAITING = 2;
    public static final byte SURFACE_MESHED = 3;

    /** What is known of a cube, as {@link #cube} is told it. A cube not told of is not held. */
    public static final byte CUBE_GONE = 0;
    public static final byte CUBE_HELD = 1;
    /** Meshed, and it draws nothing: air, or solid wholly enclosed. */
    public static final byte CUBE_EMPTY = 2;
    /** Meshed, and it draws something. */
    public static final byte CUBE_MESHED = 3;

    /** The cube height given for a column that has no surface cube. */
    public static final int NONE = Integer.MIN_VALUE;

    private int originX;
    private int originY;
    private int originZ;
    private int across = -1;
    private int upward = -1;
    private int sizeX;
    private int sizeY;
    private byte[] cubes = new byte[0];
    private byte[] columns = new byte[0];
    private boolean[] touched = new boolean[0];
    private boolean all = true;
    private int unanswered;
    private int[] surface = new int[0];
    /** The lowest cube of each column's surface band, or {@link #NONE}: what lies below it is under the ground. */
    private int[] floor = new int[0];
    private int[] bandLow = new int[0];
    private int[] bandHigh = new int[0];
    /** The lowest of the heights of each column's highest solid blocks, or {@link #NONE} where nothing tells. */
    private int[] tops = new int[0];
    /** Whether some of a column's ground lies over the box, as {@link #over} was told. */
    private boolean[] over = new boolean[0];
    /** The settled cubes of the columns that have them: 32 cubes a word, the lowest first, a word of every column after another. */
    private int[] settled = new int[0];
    private final int[] counts = new int[4];
    private long generation;
    private boolean moved;

    /** Starts a filling for the box that reaches {@code across} cubes to each side of an origin cube and {@code upward} up and down. */
    public void begin(int originCubeX, int originCubeY, int originCubeZ, int across, int upward) {
        moved = originCubeX != originX || originCubeZ != originZ || originCubeY != originY || across != this.across
            || upward != this.upward;
        originX = originCubeX;
        originY = originCubeY;
        originZ = originCubeZ;
        if (across != this.across || upward != this.upward) {
            this.across = across;
            this.upward = upward;
            sizeX = 2 * across + 1;
            sizeY = 2 * upward + 1;
            cubes = new byte[sizeX * sizeX * sizeY];
            columns = new byte[sizeX * sizeX];
            bandLow = new int[sizeX * sizeX];
            bandHigh = new int[sizeX * sizeX];
            tops = new int[sizeX * sizeX];
            over = new boolean[sizeX * sizeX];
            settled = new int[sizeX * sizeX * ((sizeY + 31) >> 5)];
            touched = new boolean[sizeX * sizeX];
            surface = new int[sizeX * sizeX];
            floor = new int[sizeX * sizeX];
        }
        java.util.Arrays.fill(cubes, (byte) 0);
        java.util.Arrays.fill(bandLow, NONE);
        java.util.Arrays.fill(tops, NONE);
        java.util.Arrays.fill(over, false);
        all = true;
    }

    /** Whether the map holds the box that reaches so far about that origin: only then may it be brought up to date. */
    public boolean holds(int originCubeX, int originCubeY, int originCubeZ, int across, int upward) {
        return originCubeX == originX && originCubeY == originY && originCubeZ == originZ && across == this.across
            && upward == this.upward;
    }

    /**
     * Starts bringing the map up to date for the same box: what it knows of every cube and band stays,
     * and only what {@link #cube}, {@link #band} and {@link #noBand} change before {@link #finish} is
     * worked out again.
     */
    public void update() {
        moved = false;
        all = false;
    }

    /**
     * Says where a column's surface band lies, where something knows: the cubes from the lowest to the
     * highest that hold any of the column's surface. A column told of this way is judged by those
     * cubes; one not told of is judged by scanning from the top of the box. Only what is known from
     * loaded cubes should be given: a guess must not make a column read as meshed.
     */
    public void band(int cubeX, int cubeZ, int lowestCubeY, int highestCubeY) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        if (x >= 0 && x < sizeX && z >= 0 && z < sizeX) {
            int column = z * sizeX + x;
            if (bandLow[column] != lowestCubeY || bandHigh[column] != highestCubeY) {
                bandLow[column] = lowestCubeY;
                bandHigh[column] = highestCubeY;
                touched[column] = true;
            }
        }
    }

    /** Says that nothing tells where a column's surface band lies any more: it is judged by scanning again. */
    public void noBand(int cubeX, int cubeZ) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        if (x >= 0 && x < sizeX && z >= 0 && z < sizeX && bandLow[z * sizeX + x] != NONE) {
            bandLow[z * sizeX + x] = NONE;
            touched[z * sizeX + x] = true;
        }
    }

    /**
     * Says how high a column's ground reaches: over the column's 256 places, the lowest of the heights
     * of their highest solid blocks, or {@link #NONE} where it is not known. It may be told of a column
     * whose surface cubes are not held. The lowest is asked for so that a shaft or a ravine open to the
     * sky anywhere in the column keeps it from being taken as roofed; {@link #asksOver} says when the
     * column's other places count.
     */
    public void top(int cubeX, int cubeZ, int lowestTopBlockY) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        if (x >= 0 && x < sizeX && z >= 0 && z < sizeX && tops[z * sizeX + x] != lowestTopBlockY) {
            tops[z * sizeX + x] = lowestTopBlockY;
            touched[z * sizeX + x] = true;
        }
    }

    /**
     * Whether {@link #over} is to be told of a column: its lowest top is known and lies within the box or
     * under it, and no band is told for it. Asked once {@link #band} and {@link #top} have been told.
     */
    public boolean asksOver(int cubeX, int cubeZ) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        if (x < 0 || x >= sizeX || z < 0 || z >= sizeX) {
            return false;
        }
        int column = z * sizeX + x;
        return bandLow[column] == NONE && tops[column] != NONE && !roofed(column);
    }

    /** Says whether the ground of any of a column's places reaches over the box or into its topmost row: up to {@link #topRowBlockY} or higher. */
    public void over(int cubeX, int cubeZ, boolean any) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        if (x >= 0 && x < sizeX && z >= 0 && z < sizeX && over[z * sizeX + x] != any) {
            over[z * sizeX + x] = any;
            touched[z * sizeX + x] = true;
        }
    }

    /** The first cube height above the box. */
    private int aboveBox() {
        return originY + upward + 1;
    }

    /** The first block height above the box. */
    public int aboveBlockY() {
        return aboveBox() * 16;
    }

    /** The first block height of the box's topmost row of cubes. */
    public int topRowBlockY() {
        return (aboveBox() - 1) * 16;
    }

    private boolean roofed(int column) {
        return tops[column] != NONE && tops[column] >= aboveBox() * 16;
    }

    /**
     * Whether a column's ground lies over the box at some place, by its band where one is told. Ground that ends in the
     * box's topmost row counts as well: a cube is first meshed only once its neighbors are held, so one there that was
     * never meshed keeps the column waiting for as long as the viewer stays at this height.
     */
    private boolean reachesOver(int column) {
        return bandLow[column] != NONE ? bandHigh[column] >= aboveBox() - 1
            : tops[column] != NONE && (over[column] || roofed(column));
    }

    /**
     * Whether a column's surface band reaches the box's lowest row or lies under it. No cube of that row is meshed for
     * the first time either, so such a column can wait for as long as the viewer stays at this height.
     */
    private boolean reachesUnder(int column) {
        return bandLow[column] != NONE && bandLow[column] <= originY - upward;
    }

    /** Says what is known of a cube that is held. One outside the box is passed over. */
    public void cube(int cubeX, int cubeY, int cubeZ, byte state) {
        int x = cubeX - originX + across;
        int y = cubeY - originY + upward;
        int z = cubeZ - originZ + across;
        if (x >= 0 && x < sizeX && y >= 0 && y < sizeY && z >= 0 && z < sizeX && cubes[(y * sizeX + z) * sizeX + x] != state) {
            cubes[(y * sizeX + z) * sizeX + x] = state;
            touched[z * sizeX + x] = true;
        }
    }

    /**
     * Works out every column's state from the cubes told of.
     *
     * @param maxCubeY the highest cube the world has: nothing lies above it
     */
    public void finish(int maxCubeY) {
        java.util.Arrays.fill(counts, 0);
        unanswered = 0;
        boolean changed = moved;
        for (int z = 0; z < sizeX; z++) {
            for (int x = 0; x < sizeX; x++) {
                int column = z * sizeX + x;
                if (!all && !touched[column]) {
                    // Nothing of this column changed: it is as it was.
                    counts[columns[column]]++;
                    if (columns[column] == SURFACE_MESHED && bandLow[column] == NONE) {
                        unanswered++;
                    }
                    continue;
                }
                touched[column] = false;
                int top = sizeY - 1;
                while (top >= 0 && cubes[(top * sizeX + z) * sizeX + x] == 0) {
                    top--;
                }
                byte state;
                int at = NONE;
                int bottom = NONE;
                if (top < 0) {
                    state = NOT_LOADED;
                } else if (bandLow[column] != NONE) {
                    // The band is known: the column is as far along as the least of the band's cubes.
                    at = bandHigh[column];
                    bottom = bandLow[column];
                    boolean any = false;
                    boolean waits = false;
                    boolean missing = false;
                    for (int cubeY = bandLow[column]; cubeY <= bandHigh[column]; cubeY++) {
                        int y = cubeY - originY + upward;
                        byte cube = y < 0 || y >= sizeY ? 0 : cubes[(y * sizeX + z) * sizeX + x];
                        missing |= cube == 0;
                        waits |= cube == CUBE_HELD;
                        any |= cube != 0;
                    }
                    state = !any ? NO_SURFACE : waits || missing ? SURFACE_WAITING : SURFACE_MESHED;
                } else {
                    int y = top;
                    while (y >= 0 && cubes[(y * sizeX + z) * sizeX + x] == CUBE_EMPTY) {
                        y--;
                    }
                    byte found = y < 0 ? 0 : cubes[(y * sizeX + z) * sizeX + x];
                    // Air is known above the cube found, or it is the world's top cube.
                    boolean open = y < top || y - upward + originY >= maxCubeY;
                    if (found == 0 || !open) {
                        state = NO_SURFACE;
                    } else {
                        at = y - upward + originY;
                        bottom = at - 1;
                        byte beneath = y == 0 ? 0 : cubes[((y - 1) * sizeX + z) * sizeX + x];
                        state = found == CUBE_MESHED && beneath != CUBE_HELD ? SURFACE_MESHED : SURFACE_WAITING;
                    }
                }
                if (state != NOT_LOADED && roofed(column) && bandLow[column] == NONE && anySettled(x, z, top)) {
                    // What the scan took for the surface is a cave's floor, or it found none: the ground
                    // reaches over the box, and the surface band is up there. One cube meshed or known empty
                    // claims the column's waiting cubes too, for an eye under the ground: under a roof they
                    // are a cave's, which distant terrain, whose ground is far above, has nothing to show
                    // for. Not the outermost ones never meshed: held says which. A column with no such cube,
                    // as at the box's rim, stays distant terrain's.
                    bottom = aboveBox();
                }
                changed |= settle(column, state == NOT_LOADED ? Byte.MAX_VALUE
                    : reachesOver(column) ? CUBE_EMPTY : reachesUnder(column) ? CUBE_MESHED : Byte.MAX_VALUE);
                changed |= state != columns[column] || bottom != floor[column];
                columns[column] = state;
                surface[column] = at;
                floor[column] = bottom;
                counts[state]++;
                if (state == SURFACE_MESHED && bandLow[column] == NONE) {
                    unanswered++;
                }
            }
        }
        if (changed) {
            generation++;
        }
    }

    /** Writes a column's settled cubes: those at least as far along as {@code least}. Returns whether they changed. */
    private boolean settle(int column, byte least) {
        boolean changed = false;
        for (int low = 0, at = column; low < sizeY; low += 32, at += sizeX * sizeX) {
            int word = 0;
            for (int y = low; y < Math.min(low + 32, sizeY); y++) {
                if (cubes[y * sizeX * sizeX + column] >= least) {
                    word |= 1 << (y - low);
                }
            }
            changed |= settled[at] != word;
            settled[at] = word;
        }
        return changed;
    }

    private boolean anySettled(int x, int z, int top) {
        for (int y = top; y >= 0; y--) {
            if (cubes[(y * sizeX + z) * sizeX + x] >= CUBE_EMPTY) {
                return true;
            }
        }
        return false;
    }

    /** The state of the column of a cube position, or {@link #NOT_LOADED} outside the box. */
    public byte state(int cubeX, int cubeZ) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        return x < 0 || x >= sizeX || z < 0 || z >= sizeX ? NOT_LOADED : columns[z * sizeX + x];
    }

    /** The height of a column's surface cube, in cubes, or {@link #NONE}. */
    public int surfaceCubeY(int cubeX, int cubeZ) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        return x < 0 || x >= sizeX || z < 0 || z >= sizeX ? NONE : surface[z * sizeX + x];
    }

    /**
     * The lowest cube of a column's surface band, the first above the box for a roofed column with no
     * band told, or {@link #NONE} where it is not known or outside the box.
     */
    public int floorCubeY(int cubeX, int cubeZ) {
        int x = cubeX - originX + across;
        int z = cubeZ - originZ + across;
        return x < 0 || x >= sizeX || z < 0 || z >= sizeX ? NONE : floor[z * sizeX + x];
    }

    /** Every column's state, {@link #side} to a row, x fastest, the first at the box's lowest x and z. */
    public byte[] states() {
        return columns;
    }

    /**
     * Every column's lowest surface band cube, or {@link #NONE} where the band is not known, laid out as
     * {@link #states}.
     */
    public int[] floors() {
        return floor;
    }

    /**
     * Whether near terrain holds a cube whatever is known of the rest of its column: one meshed or known
     * to draw nothing in a column whose ground reaches over the box, or else one meshed in a column whose
     * surface band reaches the box's lowest row or lies under it. Otherwise the answer is false, and the
     * column's state decides: distant terrain's coarser ground can stand in a cube of air beside a hill
     * that waits, and is all that shows of the hill until it is meshed.
     */
    public boolean settled(int cubeX, int cubeY, int cubeZ) {
        int x = cubeX - originX + across;
        int y = cubeY - originY + upward;
        int z = cubeZ - originZ + across;
        return x >= 0 && x < sizeX && y >= 0 && y < sizeY && z >= 0 && z < sizeX
            && (settled[(y >> 5) * sizeX * sizeX + z * sizeX + x] >>> (y & 31) & 1) != 0;
    }

    /**
     * The cubes {@link #settled} answers for: {@link #settledWords} words for each column, laid out as
     * {@link #states} a word at a time. A word holds 32 cubes, the lowest in its lowest bit; the first
     * word starts at {@link #lowestCubeY}.
     */
    public int[] settledCubes() {
        return settled;
    }

    /** How many words of {@link #settledCubes} a column has. */
    public int settledWords() {
        return (sizeY + 31) >> 5;
    }

    /** The lowest cube height of the box. */
    public int lowestCubeY() {
        return originY - upward;
    }

    /**
     * Whether near terrain draws a place in a column of its box, by the column's state and the lowest
     * cube of its surface band, for an eye: everywhere over the box's heights where the surface is
     * meshed; where the surface is known and waits, or lies outside the box, below the band when the
     * band lies above {@code eyeLimit} ({@link #eyeLimit}), as from a cave, where near terrain draws the
     * cave as it is meshed and the ground above hides the rest. So ground near terrain has not meshed yet
     * is distant terrain's: from above, through water, the bed under a surface still waiting, and from
     * the open air below a hill, the hill under its waiting band, which an eye in the air sees and near
     * terrain does not draw. This is the column's part of the answer; the cube's is in
     * {@link #held(double, double, double, double)}.
     *
     * @param eyeLimit the height a band's floor is to lie above for near terrain to hold what is under it
     */
    public static boolean held(byte state, int floorCubeY, double blockY, double eyeLimit) {
        if (state == SURFACE_MESHED) {
            return true;
        }
        if ((state == SURFACE_WAITING || state == NO_SURFACE) && floorCubeY != NONE) {
            double floor = floorCubeY * 16.0;
            return blockY < floor && eyeLimit < floor;
        }
        return false;
    }

    /**
     * Whether near terrain draws a place, as the distant draw asks it of each fragment: by its column
     * ({@link #held(byte, int, double, double)}) or its cube ({@link #settled}).
     *
     * <p>Under a band that lies over the box, the column holds only the cubes that have all their neighbors in the box.
     * Of the outermost ones, those never meshed wait for as long as the viewer stays: held, they would be drawn by
     * neither, so the outermost are near terrain's only where they are settled. On the screen this matters at the rim
     * of columns. The draw asks only over the heights near terrain meshes, those of the box the server keeps sent less
     * its outer shell, and leaves all above and below them to distant terrain: the lowest and the topmost row are among
     * them only while that box and this one differ, as in travel.
     *
     * <p>This answer has no such limit of heights. It counts a settled cube, or a column whose surface is
     * meshed, as held in those two rows too, where the draw does not.
     */
    public boolean held(double blockX, double blockY, double blockZ, double eyeLimit) {
        int cubeX = (int) Math.floor(blockX) >> 4;
        int cubeY = (int) Math.floor(blockY) >> 4;
        int cubeZ = (int) Math.floor(blockZ) >> 4;
        byte state = state(cubeX, cubeZ);
        int floorCubeY = floorCubeY(cubeX, cubeZ);
        return held(state, floorCubeY, blockY, eyeLimit)
            && (state == SURFACE_MESHED || floorCubeY < aboveBox() || inner(cubeX, cubeY, cubeZ))
            || settled(cubeX, cubeY, cubeZ);
    }

    /** Whether all of a cube's neighbors lie in the box: only then can it be meshed. */
    private boolean inner(int cubeX, int cubeY, int cubeZ) {
        return Math.abs(cubeX - originX) < across && Math.abs(cubeY - originY) < upward
            && Math.abs(cubeZ - originZ) < across;
    }

    /**
     * The height above which another column's surface band has to lie for near terrain to hold what is
     * under it ({@link #held}), for an eye:
     *
     * <ul>
     * <li>Below its own column's band, which for a roofed column lies above the box, the eye is under the
     * ground, and the limit is the eye's height.</li>
     * <li>Within the box's heights, with the ground of its own place reaching over the box, the eye is
     * under the ground too, though a shaft beside it keeps its column from being roofed. The limit is then
     * the box's top: only columns whose band lies over the box, as a roofed one's does, are held under
     * it.</li>
     * <li>Else the limit is infinite. An eye in the open air below a taller column's band, as beside a
     * hill or in a shaft open to the sky, is not under the ground; nor is one whose column the map does
     * not know, so distant terrain draws there until it is known.</li>
     * </ul>
     *
     * @param topBlockY the highest solid block of the eye's own place, or {@link #NONE} where not known
     */
    public double eyeLimit(double eyeX, double eyeY, double eyeZ, int topBlockY) {
        int floorCubeY = floorCubeY((int) Math.floor(eyeX) >> 4, (int) Math.floor(eyeZ) >> 4);
        if (floorCubeY != NONE && eyeY < floorCubeY * 16.0) {
            return eyeY;
        }
        int above = aboveBlockY();
        if (topBlockY != NONE && topBlockY >= above && eyeY < above && eyeY >= lowestCubeY() * 16.0) {
            return above - 1;
        }
        return Double.POSITIVE_INFINITY;
    }

    /** Columns along a side of the box. */
    public int side() {
        return sizeX;
    }

    public int originCubeX() {
        return originX;
    }

    public int originCubeZ() {
        return originZ;
    }

    /** How many columns are in a state. */
    public int count(byte state) {
        return counts[state];
    }

    /** How many columns have their surface meshed and no band told for them: judged by the scan alone. */
    public int meshedWithoutBand() {
        return unanswered;
    }

    /** Changes whenever a column's state does, or the box moves. */
    public long generation() {
        return generation;
    }
}

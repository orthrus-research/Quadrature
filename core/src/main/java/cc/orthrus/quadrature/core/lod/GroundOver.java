package cc.orthrus.quadrature.core.lod;

/**
 * Whether distant terrain takes the whole of near terrain's box for solid ground, so that it has
 * nothing to show to an eye in it.
 *
 * <p>A tile is a closed column of what a preview of the world says, and under its lowest ground
 * ({@link TileMesh#lowestGround}) it is solid down to its floor. Where the lowest ground of every tile
 * over the box lies at or above the box's top, an eye in the box stands inside those tiles: a cave
 * there is one the preview does not know, and all that distant terrain could draw in it is the flat
 * sides of its own tiles. One tile with ground within the box or below it, as before a cave's mouth, in
 * a valley or over a ravine, or a place with no tile stored, is enough for the answer to be no.
 *
 * <p>It asks nothing of near terrain or of what has been generated: a client's height map knows only
 * the cubes the server has made, so deep under a surface nobody has visited it tells open from closed
 * ground wrongly.
 */
public final class GroundOver {

    private long minX;
    private long minY;
    private long minZ;
    private long maxX;
    private long maxY;
    private long maxZ;
    private int across;
    private int along;
    private boolean[] under = new boolean[0];
    private int missing;
    private boolean low;

    /**
     * Starts asking about a box.
     *
     * @param box its lowest block on x, y and z, then the block after its highest on each, all of them
     *            cube borders, as {@link NearCover#box} gives it
     */
    public void begin(long[] box) {
        minX = box[0];
        minY = box[1];
        minZ = box[2];
        maxX = box[3];
        maxY = box[4];
        maxZ = box[5];
        across = (int) Math.max(0, maxX - minX >> 4);
        along = (int) Math.max(0, maxZ - minZ >> 4);
        missing = across * along;
        if (under.length < missing) {
            under = new boolean[missing];
        }
        java.util.Arrays.fill(under, 0, missing, false);
        low = false;
    }

    /**
     * Tells of a tile that may be drawn; one that does not reach over the box is passed over.
     *
     * @return whether more tiles can still matter: false once one has its ground within the box or below it
     */
    public boolean tile(long key, int lowestGround) {
        long side = TileKey.side(TileKey.level(key));
        long x = TileKey.originX(key);
        long z = TileKey.originZ(key);
        if (low || x >= maxX || z >= maxZ || x + side <= minX || z + side <= minZ) {
            return !low;
        }
        if (lowestGround < maxY) {
            low = true;
            return false;
        }
        int toX = (int) (Math.min(maxX, x + side) - minX >> 4);
        int toZ = (int) (Math.min(maxZ, z + side) - minZ >> 4);
        for (int row = (int) (Math.max(minZ, z) - minZ >> 4); row < toZ; row++) {
            for (int column = (int) (Math.max(minX, x) - minX >> 4); column < toX; column++) {
                int at = row * across + column;
                if (!under[at]) {
                    under[at] = true;
                    missing--;
                }
            }
        }
        return true;
    }

    /** Whether the eye is in the box and every tile told of, over all of the box, has its ground above it. */
    public boolean buries(double eyeX, double eyeY, double eyeZ) {
        return !low && missing == 0 && eyeX >= minX && eyeX < maxX && eyeY >= minY && eyeY < maxY && eyeZ >= minZ
                && eyeZ < maxZ;
    }
}

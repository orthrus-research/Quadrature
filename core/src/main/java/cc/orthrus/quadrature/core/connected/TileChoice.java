package cc.orthrus.quadrature.core.connected;

/**
 * The tile a face shows, and the neighbors that were asked about to decide it.
 *
 * @param tileCase the case, 0 to 46, as numbered by {@link TileCases}
 * @param asked    the directions of the neighbors asked about, as bits of {@link TileCases}: the sides the entry's
 *                 {@link Join} reads, and under {@link Join#ALL} each corner whose two sides join. The position asked about in a direction is the face's block
 *                 stepped by {@link FaceFrame#x}, {@link FaceFrame#y} and {@link FaceFrame#z}. A change at any other
 *                 neighbor cannot change the tile without one at an asked position.
 */
public record TileChoice(int tileCase, int asked) {

    private static final int SIDES = TileCases.RIGHT | TileCases.BOTTOM | TileCases.LEFT | TileCases.TOP;

    /** Whether two positions join, on the face being decided. */
    @FunctionalInterface
    public interface Joins {
        boolean join(int x, int y, int z, int otherX, int otherY, int otherZ);
    }

    /**
     * The tile of the face of the block at a position. {@code joins} is asked about that block and one neighbor at
     * a time, the sides first: a corner is asked about only when both sides beside it join. What {@code joins} reads
     * beyond the two positions, such as a block covering the neighbor, is for it to record.
     */
    public static TileChoice of(FaceFrame frame, int x, int y, int z, Joins joins) {
        return of(frame, Join.ALL, x, y, z, joins);
    }

    /** As above, reading only the neighbors a {@code join} reads: a side that is not read does not join. */
    public static TileChoice of(FaceFrame frame, Join join, int x, int y, int z, Joins joins) {
        int asked = switch (join) {
            case ALL -> SIDES;
            case HORIZONTAL -> TileCases.RIGHT | TileCases.LEFT;
            case VERTICAL -> TileCases.BOTTOM | TileCases.TOP;
            case NONE -> 0;
        };
        int mask = 0;
        for (int side = 0; side < 8; side += 2) {
            if ((asked & 1 << side) != 0 && ask(frame, side, x, y, z, joins)) {
                mask |= 1 << side;
            }
        }
        for (int corner = 1; corner < 8; corner += 2) {
            int sides = 1 << corner - 1 | 1 << (corner + 1 & 7);
            // Only a join of all four sides can have both sides of a corner.
            if ((mask & sides) == sides) {
                asked |= 1 << corner;
                if (ask(frame, corner, x, y, z, joins)) {
                    mask |= 1 << corner;
                }
            }
        }
        return new TileChoice(TileCases.of(mask), asked);
    }

    private static boolean ask(FaceFrame frame, int direction, int x, int y, int z, Joins joins) {
        return joins.join(x, y, z, x + frame.x(direction), y + frame.y(direction), z + frame.z(direction));
    }
}

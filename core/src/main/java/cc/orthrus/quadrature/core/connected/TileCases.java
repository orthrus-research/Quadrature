package cc.orthrus.quadrature.core.connected;

/**
 * The 47 cases a face can show. Which of the 8 neighbors of a face join it is a mask of the direction bits below,
 * named as seen in the face's own picture. A corner counts only when both sides beside it join, so the 256 masks
 * show 47 different tiles. A case's number is the place of its mask among those 47 in rising order: case 0 joins
 * nothing and case 46 joins all 8.
 *
 * <p>The bits go clockwise from the right, so direction {@code i} is bit {@code i}, the sides are the even ones and
 * corner {@code i} lies between directions {@code i - 1} and {@code i + 1}.
 */
public final class TileCases {

    public static final int RIGHT = 1;
    public static final int BOTTOM_RIGHT = 1 << 1;
    public static final int BOTTOM = 1 << 2;
    public static final int BOTTOM_LEFT = 1 << 3;
    public static final int LEFT = 1 << 4;
    public static final int TOP_LEFT = 1 << 5;
    public static final int TOP = 1 << 6;
    public static final int TOP_RIGHT = 1 << 7;

    /** The number of cases. */
    public static final int COUNT = 47;

    /** Each mask's case. */
    private static final byte[] CASE = new byte[256];
    /** Each case's mask. */
    private static final int[] SHOWN = new int[COUNT];

    static {
        int count = 0;
        for (int mask = 0; mask < 256; mask++) {
            int shown = shown(mask);
            if (shown == mask) {
                SHOWN[count] = mask;
                CASE[mask] = (byte) count++;
            } else {
                // A shown mask only loses bits, so it is below this one and already numbered.
                CASE[mask] = CASE[shown];
            }
        }
    }

    private TileCases() {
    }

    /** The mask without the corners that do not have both of their sides. */
    public static int shown(int mask) {
        int shown = mask;
        for (int corner = 1; corner < 8; corner += 2) {
            int sides = 1 << corner - 1 | 1 << (corner + 1 & 7);
            if ((mask & sides) != sides) {
                shown &= ~(1 << corner);
            }
        }
        return shown;
    }

    /** The case of a mask of joining neighbors, 0 to 255. */
    public static int of(int mask) {
        return CASE[mask];
    }

    /** The mask a case shows: {@link #of} of it is the case. */
    public static int mask(int tileCase) {
        return SHOWN[tileCase];
    }
}

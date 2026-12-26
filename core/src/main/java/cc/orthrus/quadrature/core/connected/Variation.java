package cc.orthrus.quadrature.core.connected;

/**
 * Which of an entry's pictures a face shows: the one there is, one picked at random for its block, or its block's
 * cell of a sheet that repeats over the world. The pick follows from the block's position, the face and the entry
 * alone, so it is the same in every build, on every machine and for two textures whose entries agree. It reads no
 * texture's name and no world random, allocates nothing and locks nothing.
 */
public final class Variation {

    /** The one picture of an entry without variants. */
    public static final Variation ONE = new Variation(1, null, 0, false, 1, 1);

    private final int pictures;
    /** For a random pick, each picture's weight added to those before it; null for one picture and for a sheet. */
    private final int[] upTo;
    private final int seed;
    private final boolean perFace;
    private final int width;
    private final int height;

    private Variation(int pictures, int[] upTo, int seed, boolean perFace, int width, int height) {
        this.pictures = pictures;
        this.upTo = upTo;
        this.seed = seed;
        this.perFace = perFace;
        this.width = width;
        this.height = height;
    }

    /**
     * A pick by weight among as many pictures as there are weights.
     *
     * @param perFace whether each side of a block picks its own picture, and not all sides the same
     */
    public static Variation random(int[] weights, int seed, boolean perFace) {
        int[] upTo = new int[weights.length];
        int total = 0;
        for (int i = 0; i < weights.length; i++) {
            total += weights[i];
            upTo[i] = total;
        }
        return new Variation(weights.length, upTo, seed, perFace, 1, 1);
    }

    /** A sheet of {@code width} x {@code height} pictures, numbered in reading order. */
    public static Variation repeat(int width, int height) {
        return new Variation(width * height, null, 0, false, width, height);
    }

    public int pictures() {
        return pictures;
    }

    /** How often a picture shows beside the others: its weight in a random pick, and 1 otherwise. */
    public int weight(int picture) {
        return upTo == null ? 1 : upTo[picture] - (picture == 0 ? 0 : upTo[picture - 1]);
    }

    /**
     * The picture of a face of the block at a position.
     *
     * @param frame how the face's picture lies
     * @param side  the side of the block the face looks out of: down 0, up 1, north 2, south 3, west 4, east 5
     */
    public int pick(int x, int y, int z, FaceFrame frame, int side) {
        if (pictures == 1) {
            return 0;
        }
        if (upTo == null) {
            // The block's place counted along the picture's own right and down, so a sheet turns with the picture.
            int column = Math.floorMod(x * frame.ux() + y * frame.uy() + z * frame.uz(), width);
            int row = Math.floorMod(x * frame.vx() + y * frame.vy() + z * frame.vz(), height);
            return row * width + column;
        }
        int hash = hash(seed, x, y, z);
        if (perFace) {
            hash = mix(hash + side + 1);
        }
        int at = (int) ((hash & 0xFFFFFFFFL) * upTo[upTo.length - 1] >>> 32);
        int picture = 0;
        while (at >= upTo[picture]) {
            picture++;
        }
        return picture;
    }

    /** The number a block's pick follows from, in 32-bit wrapping integers. */
    static int hash(int seed, int x, int y, int z) {
        return mix(mix(mix(mix(seed + 0x9E3779B9) + x) + y) + z);
    }

    static int mix(int hash) {
        hash ^= hash >>> 16;
        hash *= 0x85EBCA6B;
        hash ^= hash >>> 13;
        hash *= 0xC2B2AE35;
        return hash ^ hash >>> 16;
    }
}

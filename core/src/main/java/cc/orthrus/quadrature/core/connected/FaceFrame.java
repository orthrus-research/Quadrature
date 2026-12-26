package cc.orthrus.quadrature.core.connected;

/**
 * The plane of a block face as its picture lies on it: the step one block to the right of the picture,
 * {@code (ux, uy, uz)}, and one block down it, {@code (vx, vy, vz)}. Both run along an axis and at right angles to
 * each other, so a face turned or mirrored any way has a frame.
 */
public record FaceFrame(int ux, int uy, int uz, int vx, int vy, int vz) {

    /** Each direction's steps along {@code u} and {@code v}, in the order of the bits of {@link TileCases}. */
    private static final int[] U = {1, 1, 0, -1, -1, -1, 0, 1};
    private static final int[] V = {0, 1, 1, 1, 0, -1, -1, -1};

    public FaceFrame {
        if (Math.abs(ux) + Math.abs(uy) + Math.abs(uz) != 1 || Math.abs(vx) + Math.abs(vy) + Math.abs(vz) != 1
            || ux * vx + uy * vy + uz * vz != 0) {
            throw new IllegalArgumentException("A face frame needs two unit steps along different axes, not ("
                + ux + ", " + uy + ", " + uz + ") and (" + vx + ", " + vy + ", " + vz + ")");
        }
    }

    /** The x step out of the face, toward whoever sees its picture. */
    public int normalX() {
        return vy * uz - vz * uy;
    }

    /** The y step out of the face. */
    public int normalY() {
        return vz * ux - vx * uz;
    }

    /** The z step out of the face. */
    public int normalZ() {
        return vx * uy - vy * ux;
    }

    /** The x step to the neighbor in a direction, 0 to 7. */
    public int x(int direction) {
        return U[direction] * ux + V[direction] * vx;
    }

    /** The y step to the neighbor in a direction, 0 to 7. */
    public int y(int direction) {
        return U[direction] * uy + V[direction] * vy;
    }

    /** The z step to the neighbor in a direction, 0 to 7. */
    public int z(int direction) {
        return U[direction] * uz + V[direction] * vz;
    }
}

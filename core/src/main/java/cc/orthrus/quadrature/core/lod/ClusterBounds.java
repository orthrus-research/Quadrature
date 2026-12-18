package cc.orthrus.quadrature.core.lod;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Bounds of clusters of a tile's faces, for the mesh technique (docs/DISTANT.md, section 31): each group of a
 * mesh is cut, in the order its records are written, into clusters of {@link #FACES} faces, the last one shorter,
 * and each cluster is given the box that holds every corner of its faces. A task stage tests that box against the
 * view and skips a cluster that cannot reach the screen, or every face of which turns its back on the eye.
 *
 * <p>A box is 8 bytes, two 32-bit words, in the tile's own units: x and z in cells from the tile's corner, 0 to
 * 64, seven bits each, low then high, in the first word; y in blocks from the tile's floor, low then high, sixteen
 * bits each, in the second. A box holds a face's corners exactly as the vertex stage places them: a top or bottom
 * face over its width and depth at its level, a side face over its column's edge and its height. Water's lowered
 * surface is not in it; the mesh technique draws no water.
 *
 * <p>The boxes are the only memory the technique adds: 8 bytes for each 32 faces, a 32nd of the records, and at
 * most one cluster more for each group a tile has.
 */
public final class ClusterBounds {

    /** Faces of a cluster. */
    public static final int FACES = 32;

    /** Bytes of one cluster's box. */
    public static final int BYTES = 8;

    private ClusterBounds() {
    }

    /** Clusters of a group of so many faces. */
    public static int clusters(int faces) {
        return (faces + FACES - 1) / FACES;
    }

    /** Clusters of every group of a mesh. */
    public static int clusters(TileMesh mesh) {
        int total = 0;
        for (int group = 0; group < TileMesh.GROUPS; group++) {
            total += clusters(mesh.count(group));
        }
        return total;
    }

    /**
     * Writes the boxes of every group's clusters, group after group, to the buffer's position and advances it by
     * {@link #BYTES} a cluster.
     *
     * @param firstCluster filled with the index of each group's first cluster among those written
     * @return the clusters written
     */
    public static int write(TileMesh mesh, ByteBuffer target, int[] firstCluster) {
        if (target.order() != ByteOrder.nativeOrder()) {
            throw new IllegalArgumentException("The buffer must be in the machine's byte order");
        }
        int written = 0;
        for (int group = 0; group < TileMesh.GROUPS; group++) {
            firstCluster[group] = written;
            int count = mesh.count(group);
            for (int from = 0; from < count; from += FACES) {
                int to = Math.min(count, from + FACES);
                int minX = Integer.MAX_VALUE;
                int minZ = Integer.MAX_VALUE;
                int minY = Integer.MAX_VALUE;
                int maxX = Integer.MIN_VALUE;
                int maxZ = Integer.MIN_VALUE;
                int maxY = Integer.MIN_VALUE;
                for (int i = from; i < to; i++) {
                    long record = mesh.record(group, i);
                    int x = FaceRecord.x(record);
                    int z = FaceRecord.z(record);
                    int y = FaceRecord.y(record);
                    int direction = FaceRecord.direction(record);
                    int lowX = x;
                    int highX = x;
                    int lowZ = z;
                    int highZ = z;
                    int highY = y;
                    switch (direction) {
                        case FaceRecord.UP, FaceRecord.DOWN -> {
                            highX = x + FaceRecord.width(record);
                            highZ = z + FaceRecord.depth(record);
                        }
                        case FaceRecord.NORTH -> {
                            highX = x + 1;
                            highY = y + FaceRecord.height(record);
                        }
                        case FaceRecord.SOUTH -> {
                            highX = x + 1;
                            lowZ = z + 1;
                            highZ = z + 1;
                            highY = y + FaceRecord.height(record);
                        }
                        case FaceRecord.WEST -> {
                            highZ = z + 1;
                            highY = y + FaceRecord.height(record);
                        }
                        default -> {
                            lowX = x + 1;
                            highX = x + 1;
                            highZ = z + 1;
                            highY = y + FaceRecord.height(record);
                        }
                    }
                    minX = Math.min(minX, lowX);
                    maxX = Math.max(maxX, highX);
                    minZ = Math.min(minZ, lowZ);
                    maxZ = Math.max(maxZ, highZ);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, highY);
                }
                target.putInt(minX | minZ << 7 | maxX << 14 | maxZ << 21);
                target.putInt(minY | maxY << 16);
                written++;
            }
        }
        return written;
    }

    /** A box's lowest x, in cells; so for the others below. */
    public static int minimumX(long box) {
        return (int) box & 127;
    }

    public static int minimumZ(long box) {
        return (int) (box >>> 7) & 127;
    }

    public static int maximumX(long box) {
        return (int) (box >>> 14) & 127;
    }

    public static int maximumZ(long box) {
        return (int) (box >>> 21) & 127;
    }

    /** A box's lowest level, in blocks from the tile's floor. */
    public static int minimumY(long box) {
        return (int) (box >>> 32) & 0xFFFF;
    }

    public static int maximumY(long box) {
        return (int) (box >>> 48) & 0xFFFF;
    }

    /** The box at a buffer's index, as its two words read low then high. */
    public static long box(ByteBuffer from, int index) {
        int at = index * BYTES;
        return from.getInt(at) & 0xFFFFFFFFL | (long) from.getInt(at + 4) << 32;
    }
}

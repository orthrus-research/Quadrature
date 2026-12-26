package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

class ClusterBoundsTest {

    /**
     * A face's four corners as the vertex stage places them: x and z in cells, y in blocks, lower left, lower right,
     * upper left, upper right.
     */
    private static int[][] corners(long record) {
        int x = FaceRecord.x(record);
        int z = FaceRecord.z(record);
        int y = FaceRecord.y(record);
        int direction = FaceRecord.direction(record);
        int[][] corners = new int[4][];
        for (int corner = 0; corner < 4; corner++) {
            int across = corner & 1;
            int along = corner >> 1;
            if (direction < 2) {
                corners[corner] = new int[] {x + across * FaceRecord.width(record), y,
                    z + along * FaceRecord.depth(record)};
            } else {
                int px = x;
                int pz = z;
                if (direction == FaceRecord.NORTH) {
                    px += 1 - across;
                } else if (direction == FaceRecord.SOUTH) {
                    px += across;
                    pz += 1;
                } else if (direction == FaceRecord.WEST) {
                    pz += across;
                } else {
                    px += 1;
                    pz += 1 - across;
                }
                corners[corner] = new int[] {px, y + along * FaceRecord.height(record), pz};
            }
        }
        return corners;
    }

    private static long face(Random random, int direction) {
        int x = random.nextInt(64);
        int z = random.nextInt(64);
        int y = random.nextInt(3000);
        if (direction < 2) {
            return FaceRecord.flat(x, z, y, 1 + random.nextInt(64 - x), 1 + random.nextInt(64 - z), direction, 7, 15,
                0);
        }
        return FaceRecord.side(x, z, y, 1 + random.nextInt(1000), direction, 7, 15, 0);
    }

    @Test
    void eachClusterHoldsEveryCornerOfItsFacesAndNoMore() {
        Random random = new Random(31);
        TileMesh mesh = new TileMesh();
        mesh.clear();
        int[] sizes = {40, 1, 0, 32, 33, 97};
        for (int direction = 0; direction < FaceRecord.DIRECTIONS; direction++) {
            for (int i = 0; i < sizes[direction]; i++) {
                mesh.add(TileMesh.group(TileMesh.OPAQUE, direction), face(random, direction));
            }
        }
        for (int i = 0; i < 5; i++) {
            mesh.add(TileMesh.group(TileMesh.CUTOUT, FaceRecord.EAST), face(random, FaceRecord.EAST));
        }
        int expected = 2 + 1 + 0 + 1 + 2 + 4 + 1;
        assertEquals(expected, ClusterBounds.clusters(mesh));
        ByteBuffer boxes = ByteBuffer.allocateDirect(expected * ClusterBounds.BYTES).order(ByteOrder.nativeOrder());
        int[] first = new int[TileMesh.GROUPS];
        assertEquals(expected, ClusterBounds.write(mesh, boxes, first));
        assertEquals(expected * ClusterBounds.BYTES, boxes.position());
        assertEquals(2, first[TileMesh.group(TileMesh.OPAQUE, FaceRecord.DOWN)]);
        assertEquals(3, first[TileMesh.group(TileMesh.OPAQUE, FaceRecord.NORTH)]);
        assertEquals(3, first[TileMesh.group(TileMesh.OPAQUE, FaceRecord.SOUTH)]);
        assertEquals(expected - 1, first[TileMesh.group(TileMesh.CUTOUT, FaceRecord.EAST)]);
        for (int group = 0; group < TileMesh.GROUPS; group++) {
            int count = mesh.count(group);
            for (int cluster = 0; cluster * ClusterBounds.FACES < count; cluster++) {
                int[] low = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
                int[] high = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};
                for (int i = cluster * ClusterBounds.FACES; i < Math.min(count, (cluster + 1) * ClusterBounds.FACES); i++) {
                    for (int[] corner : corners(mesh.record(group, i))) {
                        for (int axis = 0; axis < 3; axis++) {
                            low[axis] = Math.min(low[axis], corner[axis]);
                            high[axis] = Math.max(high[axis], corner[axis]);
                        }
                    }
                }
                long box = ClusterBounds.box(boxes, first[group] + cluster);
                assertEquals(low[0], ClusterBounds.minimumX(box));
                assertEquals(low[1], ClusterBounds.minimumY(box));
                assertEquals(low[2], ClusterBounds.minimumZ(box));
                assertEquals(high[0], ClusterBounds.maximumX(box));
                assertEquals(high[1], ClusterBounds.maximumY(box));
                assertEquals(high[2], ClusterBounds.maximumZ(box));
            }
        }
    }

    @Test
    void theBoxesAreTheOnlyBytesAddedToABuiltTile() {
        Random random = new Random(5);
        TileMesh mesh = new TileMesh();
        mesh.clear();
        for (int i = 0; i < 70; i++) {
            mesh.add(TileMesh.group(TileMesh.OPAQUE, FaceRecord.UP), face(random, FaceRecord.UP));
        }
        mesh.add(TileMesh.group(TileMesh.WATER, FaceRecord.UP), face(random, FaceRecord.UP));
        BuiltTile plain = new BuiltTile();
        plain.set(1L, 1L, mesh, 0, 0, null, false);
        BuiltTile bounded = new BuiltTile();
        bounded.set(1L, 1L, mesh, 0, 0, null, false, true);
        assertEquals(0, plain.clusters());
        assertEquals(4, bounded.clusters());
        assertEquals(plain.bytes() + 4 * ClusterBounds.BYTES, bounded.bytes());
        assertEquals(bounded.bytes(), bounded.data().limit());
        for (int i = 0; i < plain.bytes(); i++) {
            assertEquals(plain.data().get(i), bounded.data().get(i));
        }
        assertEquals(3, bounded.firstCluster(TileMesh.group(TileMesh.WATER, FaceRecord.UP)));
        // The boxes start on a whole word, after the faces and tints.
        assertEquals(0, plain.bytes() % 4);
    }
}

package cc.orthrus.quadrature.core.lod;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * A meshed tile on its way from the thread that built it to the thread that stores it: its face
 * records, then one byte for each of its 64 by 64 columns' tints, in one buffer in the machine's
 * byte order, with where each group lies and how high the faces reach.
 *
 * <p>The tints are kept to a byte each, which is what a biome's number needs; four lie in a 32-bit
 * word, the first in its low byte.
 *
 * <p>For the mesh technique the boxes of its clusters ({@link ClusterBounds}) follow the tints, group after
 * group; they are made here, on the thread that built the tile, and timed.
 *
 * <p>Beside the mesh it carries the tile's runs, kept with the stored tile ({@link TileRuns}), and
 * whether they were read from the tile store rather than sampled.
 */
public final class BuiltTile {

    /** Bytes of tints after the faces. */
    public static final int TINT_BYTES = RunTile.CELLS * RunTile.CELLS;

    private ByteBuffer data = ByteBuffer.allocateDirect(64 << 10).order(ByteOrder.nativeOrder());
    private final int[] groupOffset = new int[TileMesh.GROUPS];
    private final int[] groupCount = new int[TileMesh.GROUPS];
    private final int[] firstCluster = new int[TileMesh.GROUPS];
    private int clusters;
    private long boundsNanos;
    private long key;
    private long ticket;
    private TileRuns runs;
    private boolean fromStore;
    private int faces;
    private int minimumY;
    private int maximumY;
    private int lowestGround;
    private long sampleNanos;
    private long meshNanos;
    private long overlayVersion;

    /** Takes a mesh's faces and tints, replacing what this held, with no runs. */
    public void set(long key, long ticket, TileMesh mesh, long sampleNanos, long meshNanos) {
        set(key, ticket, mesh, sampleNanos, meshNanos, null, false);
    }

    /**
     * Takes a mesh's faces and tints and the runs it was meshed from, replacing what this held.
     *
     * @param ticket    the schedule's ticket of the build ({@link TileSchedule#ticket})
     * @param fromStore whether the runs were read from the tile store
     */
    public void set(long key, long ticket, TileMesh mesh, long sampleNanos, long meshNanos, TileRuns runs,
        boolean fromStore) {
        set(key, ticket, mesh, sampleNanos, meshNanos, runs, fromStore, false);
    }

    /**
     * As {@link #set(long, long, TileMesh, long, long, TileRuns, boolean)}, and with {@code bounds} the boxes of the
     * mesh's clusters after the tints.
     */
    public void set(long key, long ticket, TileMesh mesh, long sampleNanos, long meshNanos, TileRuns runs,
        boolean fromStore, boolean bounds) {
        this.key = key;
        this.ticket = ticket;
        this.runs = runs;
        this.fromStore = fromStore;
        this.sampleNanos = sampleNanos;
        this.meshNanos = meshNanos;
        overlayVersion = 0;
        faces = mesh.faces();
        minimumY = mesh.minimumY();
        maximumY = mesh.maximumY();
        lowestGround = mesh.lowestGround();
        clusters = bounds ? ClusterBounds.clusters(mesh) : 0;
        int bytes = mesh.bytes() + TINT_BYTES + clusters * ClusterBounds.BYTES;
        if (data.capacity() < bytes) {
            data = ByteBuffer.allocateDirect(Math.max(bytes, data.capacity() * 2)).order(ByteOrder.nativeOrder());
        }
        data.clear();
        mesh.write(data);
        for (int z = 0; z < RunTile.CELLS; z++) {
            for (int x = 0; x < RunTile.CELLS; x++) {
                data.put((byte) mesh.tint(x, z));
            }
        }
        boundsNanos = 0;
        if (bounds) {
            long started = System.nanoTime();
            ClusterBounds.write(mesh, data, firstCluster);
            boundsNanos = System.nanoTime() - started;
        }
        data.flip();
        for (int group = 0; group < TileMesh.GROUPS; group++) {
            groupOffset[group] = mesh.offset(group);
            groupCount[group] = mesh.count(group);
        }
    }

    /** Which patch of the overlay of edits the mesh holds, 0 for none. Set after {@link #set}, which clears it. */
    public void overlay(long version) {
        overlayVersion = version;
    }

    public long overlayVersion() {
        return overlayVersion;
    }

    public long key() {
        return key;
    }

    /** The schedule's ticket of the build that made it. */
    public long ticket() {
        return ticket;
    }

    /** The runs it was meshed from, or null. */
    public TileRuns runs() {
        return runs;
    }

    /** Whether its runs were read from the tile store rather than sampled. */
    public boolean fromStore() {
        return fromStore;
    }

    /** The faces and tints, from position 0 to the limit. */
    public ByteBuffer data() {
        return data;
    }

    /** Bytes of {@link #data}. */
    public int bytes() {
        return faces * FaceRecord.BYTES + TINT_BYTES + clusters * ClusterBounds.BYTES;
    }

    /** Clusters whose boxes follow the tints; 0 when none were asked for. */
    public int clusters() {
        return clusters;
    }

    /** Where a group's first cluster's box lies among the boxes, in clusters. */
    public int firstCluster(int group) {
        return firstCluster[group];
    }

    /** How long the boxes took to make. */
    public long boundsNanos() {
        return boundsNanos;
    }

    public int faces() {
        return faces;
    }

    /** Where a group's first face lies, in faces from the start of the data. */
    public int groupOffset(int group) {
        return groupOffset[group];
    }

    public int groupCount(int group) {
        return groupCount[group];
    }

    public int minimumY() {
        return minimumY;
    }

    public int maximumY() {
        return maximumY;
    }

    /** The lowest ground of its columns ({@link TileMesh#lowestGround}). */
    public int lowestGround() {
        return lowestGround;
    }

    public long sampleNanos() {
        return sampleNanos;
    }

    public long meshNanos() {
        return meshNanos;
    }
}

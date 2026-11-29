package cc.orthrus.quadrature.core.lod;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * A frame's draws of distant tiles for one view: a record for each tile and indirect commands, one
 * for each group of a tile's faces the view can see, gathered so that all the commands of one draw
 * layer and one page lie together and are issued with one call.
 *
 * <p>A face is six vertices, two triangles, that the vertex stage builds from the face's record: a
 * command's first vertex is six times its first face's index in the page, so the stage finds the
 * face from the vertex number, and its base instance names the tile's record.
 *
 * <p>A tile's record is 32 bytes: where its column (0, 0) and floor lie from the view's origin, as
 * three floats worked out in doubles; the width of a cell; the index, in 32-bit words of its page,
 * of its tints; its level; how much of it shows, 0 to 1; and four bytes unused.
 *
 * <p>For the mesh technique (docs/DISTANT.md, section 31) a group added with its clusters' boxes
 * ({@link ClusterBounds}) is also cut into task entries, one for each {@link #TASK_CLUSTERS} clusters: 16 bytes,
 * the tile's record with the group's direction in its top byte, the entry's first face in the page, its faces, and
 * the word of the page where its first cluster's box lies. A layer and page's entries lie together as its commands
 * do, and the task stage finds its entry by its work group's number.
 *
 * <p>Not safe for use from more than one thread. Allocates only when it grows.
 */
public final class TileDraws {

    /** Draw layers: opaque faces and the skirt; leaves; water. */
    public static final int OPAQUE = 0, CUTOUT = 1, WATER = 2, LAYERS = 3;

    /** Bytes of an indirect command for a draw without indices. */
    public static final int COMMAND_BYTES = 16;
    public static final int RECORD_BYTES = 32;
    public static final int VERTICES_A_FACE = 6;
    /** Clusters of one task entry: one for each invocation of a task work group. */
    public static final int TASK_CLUSTERS = 32;
    /** Bytes of a task entry. */
    public static final int TASK_BYTES = 16;

    private int pages;
    private int count;
    private int[] run = new int[256];
    private int[] first = new int[256];
    private int[] vertices = new int[256];
    private int[] record = new int[256];
    private int[] taskWord = new int[256];
    private int[] taskRun = new int[256];
    private int[] taskFirst = new int[256];
    private int[] taskFaces = new int[256];
    private int[] taskBounds = new int[256];
    private int tasks;
    private int[] taskStart = new int[1];
    private int[] taskCount = new int[1];
    private ByteBuffer taskBuffer = ByteBuffer.allocateDirect(256 * TASK_BYTES).order(ByteOrder.nativeOrder());
    private int[] runStart = new int[1];
    private int[] runCount = new int[1];
    private ByteBuffer commands = ByteBuffer.allocateDirect(256 * COMMAND_BYTES).order(ByteOrder.nativeOrder());
    private ByteBuffer records = ByteBuffer.allocateDirect(64 * RECORD_BYTES).order(ByteOrder.nativeOrder());
    private int recordCount;
    private long faces;

    /** The draw layer a mesh layer is drawn in: the skirt goes with the opaque faces. */
    public static int drawLayer(int meshLayer) {
        return meshLayer == TileMesh.SKIRT ? OPAQUE : meshLayer;
    }

    /** Starts a frame's list for an arena of so many pages. */
    public void begin(int pages) {
        this.pages = pages;
        count = 0;
        tasks = 0;
        recordCount = 0;
        faces = 0;
        records.clear();
        if (runStart.length < LAYERS * pages) {
            runStart = new int[LAYERS * pages];
            runCount = new int[LAYERS * pages];
            taskStart = new int[LAYERS * pages];
            taskCount = new int[LAYERS * pages];
        }
    }

    /**
     * Adds a tile's record.
     *
     * @param originX where the tile's column (0, 0) lies, less the view's origin; so for y, the
     *                tile's floor, and z
     * @return the record's index, for {@link #add}
     */
    public int record(double originX, double originY, double originZ, int level, int tintWord, float shows) {
        return record(originX, originY, originZ, level, tintWord, shows, 0);
    }

    /** Over the band inside its own hole, this tile's four children are all stored. */
    public static final int FINER_STORED = 1;
    /** Over the band at its ring's edge, the coarser tile over this one is stored. */
    public static final int COARSER_STORED = 2;
    /**
     * Adds a tile's record, with which of its partners in a crossfade are stored:
     * {@link #FINER_STORED}, {@link #COARSER_STORED}. A tile fades against a partner only when the
     * partner is there to show in its place.
     */
    public int record(double originX, double originY, double originZ, int level, int tintWord, float shows,
            int partners) {
        if (records.remaining() < RECORD_BYTES) {
            ByteBuffer larger = ByteBuffer.allocateDirect(records.capacity() * 2).order(ByteOrder.nativeOrder());
            records.flip();
            larger.put(records);
            records = larger;
        }
        records.putFloat((float) originX).putFloat((float) originY).putFloat((float) originZ);
        records.putFloat(1 << level).putInt(tintWord).putInt(level).putFloat(shows).putInt(partners);
        return recordCount++;
    }

    /** Adds one group of a tile's faces: {@code faces} of them from {@code firstFace} of the page. */
    public void add(int drawLayer, int page, int firstFace, int faces, int record) {
        if (faces == 0) {
            return;
        }
        if (count == run.length) {
            int size = count * 2;
            run = Arrays.copyOf(run, size);
            first = Arrays.copyOf(first, size);
            vertices = Arrays.copyOf(vertices, size);
            this.record = Arrays.copyOf(this.record, size);
        }
        run[count] = drawLayer * pages + page;
        first[count] = Math.multiplyExact(firstFace, VERTICES_A_FACE);
        vertices[count] = Math.multiplyExact(faces, VERTICES_A_FACE);
        this.record[count] = record;
        count++;
        this.faces += faces;
    }

    /**
     * Adds one group of a tile's faces, as {@link #add(int, int, int, int, int)} does, and its task entries for the
     * mesh technique.
     *
     * @param direction  the direction all the group's faces look
     * @param boundsWord where the group's first cluster's box lies in the page, in 32-bit words
     */
    public void add(int drawLayer, int page, int firstFace, int faces, int record, int direction, int boundsWord) {
        add(drawLayer, page, firstFace, faces, record);
        if (faces == 0) {
            return;
        }
        int perTask = TASK_CLUSTERS * ClusterBounds.FACES;
        for (int from = 0; from < faces; from += perTask) {
            if (tasks == taskRun.length) {
                int size = tasks * 2;
                taskRun = Arrays.copyOf(taskRun, size);
                taskWord = Arrays.copyOf(taskWord, size);
                taskFirst = Arrays.copyOf(taskFirst, size);
                taskFaces = Arrays.copyOf(taskFaces, size);
                taskBounds = Arrays.copyOf(taskBounds, size);
            }
            taskRun[tasks] = drawLayer * pages + page;
            taskWord[tasks] = record | direction << 24;
            taskFirst[tasks] = firstFace + from;
            taskFaces[tasks] = Math.min(perTask, faces - from);
            taskBounds[tasks] = boundsWord + from / ClusterBounds.FACES * (ClusterBounds.BYTES / 4);
            tasks++;
        }
    }

    /** Orders the commands by draw layer and page. Call once, after the last {@link #add}. */
    public void finish() {
        int runs = LAYERS * pages;
        Arrays.fill(runCount, 0, runs, 0);
        for (int i = 0; i < count; i++) {
            runCount[run[i]]++;
        }
        int at = 0;
        for (int r = 0; r < runs; r++) {
            runStart[r] = at;
            at += runCount[r];
            runCount[r] = 0;
        }
        if (commands.capacity() < count * COMMAND_BYTES) {
            commands = ByteBuffer.allocateDirect(Math.max(commands.capacity() * 2, count * COMMAND_BYTES))
                .order(ByteOrder.nativeOrder());
        }
        commands.clear();
        for (int i = 0; i < count; i++) {
            int r = run[i];
            int offset = (runStart[r] + runCount[r]++) * COMMAND_BYTES;
            commands.putInt(offset, vertices[i]);
            commands.putInt(offset + 4, 1);
            commands.putInt(offset + 8, first[i]);
            commands.putInt(offset + 12, record[i]);
        }
        commands.limit(count * COMMAND_BYTES);
        records.flip();
        Arrays.fill(taskCount, 0, runs, 0);
        for (int i = 0; i < tasks; i++) {
            taskCount[taskRun[i]]++;
        }
        at = 0;
        for (int r = 0; r < runs; r++) {
            taskStart[r] = at;
            at += taskCount[r];
            taskCount[r] = 0;
        }
        if (taskBuffer.capacity() < tasks * TASK_BYTES) {
            taskBuffer = ByteBuffer.allocateDirect(Math.max(taskBuffer.capacity() * 2, tasks * TASK_BYTES))
                .order(ByteOrder.nativeOrder());
        }
        taskBuffer.clear();
        for (int i = 0; i < tasks; i++) {
            int r = taskRun[i];
            int offset = (taskStart[r] + taskCount[r]++) * TASK_BYTES;
            taskBuffer.putInt(offset, taskWord[i]);
            taskBuffer.putInt(offset + 4, taskFirst[i]);
            taskBuffer.putInt(offset + 8, taskFaces[i]);
            taskBuffer.putInt(offset + 12, taskBounds[i]);
        }
        taskBuffer.limit(tasks * TASK_BYTES);
    }

    /** The mesh technique's task entries, ready to hand to the driver. */
    public ByteBuffer tasks() {
        return taskBuffer;
    }

    /** Where a draw layer's task entries for a page start, in entries: the first work group's number. */
    public int taskStart(int drawLayer, int page) {
        return taskStart[drawLayer * pages + page];
    }

    /** How many task entries a draw layer has for a page: the work groups its draw launches. */
    public int taskCount(int drawLayer, int page) {
        return taskCount[drawLayer * pages + page];
    }

    /** Task entries in all. */
    public int taskEntries() {
        return tasks;
    }

    /** The commands, ready to hand to the driver. */
    public ByteBuffer commands() {
        return commands;
    }

    /** The tiles' records, ready to hand to the driver. */
    public ByteBuffer records() {
        return records;
    }

    /** Where a draw layer's commands for a page start in the command buffer, in bytes. */
    public long runOffset(int drawLayer, int page) {
        return (long) runStart[drawLayer * pages + page] * COMMAND_BYTES;
    }

    /** How many commands a draw layer has for a page. */
    public int runCount(int drawLayer, int page) {
        return runCount[drawLayer * pages + page];
    }

    public int commandCount() {
        return count;
    }

    public int recordCount() {
        return recordCount;
    }

    /** Faces the commands draw. */
    public long faces() {
        return faces;
    }

    public int pages() {
        return pages;
    }
}

package cc.orthrus.quadrature.terrain;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import cc.orthrus.quadrature.core.terrain.QuadOrder;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL45;

/**
 * One cube's translucent terrain (PLAN item 12e): its quads as the mesher wrote them, in the game's block vertex format
 * in the cube's own coordinates, and a buffer of its own holding them in the order last sorted, farthest from the eye
 * first, so that blending draws each over what lies behind it.
 *
 * <p>A cube's quads are ordered as the game orders a render chunk's: by the squared distance from the eye to the mean of
 * each quad's four corners, the farthest first, quads at the same distance in the order they were meshed. They are
 * sorted again once the eye has moved more than a block from where they were last sorted. Client thread.
 */
final class TranslucentCube {

    /**
     * Whether Quadrature meshes and draws translucent terrain under own terrain, and the game's chunk rebuild leaves it
     * out: so unless {@code -Dquadrature.terrain.translucent=game}, which leaves the layer to the game.
     */
    static final boolean OWN = !"game".equals(System.getProperty("quadrature.terrain.translucent"));

    /**
     * A diagnostic, off unless {@code -Dquadrature.terrain.translucent.debug} is set: each cube's translucent draw writes
     * opaque fragments showing one factor of what it would have written. {@code cubes}: one color a cube,
     * {@link #DEBUG_COLORS} at {@link #debugColor}, so a capture says which cube's draw wrote a pixel, and a pixel no
     * cube's draw wrote keeps what was there before the layer; {@code texture}: the block texture's color;
     * {@code alpha}: its alpha as gray; {@code light}: the vertex color times the light map; {@code lod}: the level of
     * detail the texture is read at, a quarter of white a level; {@code cell}: the 16-texel cell of the atlas the
     * texture coordinate lies in, x in red and y in green as byte values, and the texture's levels times 16 in blue;
     * {@code within}: where in that cell, red across and green down.
     */
    static final int DEBUG_MODE = OWN ? debugMode(System.getProperty("quadrature.terrain.translucent.debug")) : -1;

    /**
     * Whether the translucent layer keeps to each quad's own sprite: its quads' texture coordinates pulled off the
     * sprite's edge as they are built ({@code TextureInset}), and the texture read past the second-to-last level of
     * detail at texel centers (TerrainProgram), so far water mixes in no sprite beside its own. Unless
     * {@code -Dquadrature.terrain.translucent.sampling=plain}, which keeps the game's coordinates and reads the texture
     * as the opaque layers do.
     */
    static final boolean CENTERED = !"plain".equals(System.getProperty("quadrature.terrain.translucent.sampling"));

    /** Whether the diagnostic is on, in any mode. */
    static final boolean DEBUG_CUBES = DEBUG_MODE >= 0;

    private static int debugMode(String value) {
        return value == null ? -1
            : java.util.Arrays.asList("cubes", "texture", "alpha", "light", "lod", "cell", "within").indexOf(value);
    }

    /**
     * The diagnostic's colors, as red, green, blue: red, green, blue, yellow, magenta, cyan, orange, white. Cubes that
     * share a face always differ, since the index is the cube's x, z and y each taken modulo 2.
     */
    static final float[][] DEBUG_COLORS = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 0}, {1, 0, 1}, {0, 1, 1},
        {1, 0.5f, 0}, {1, 1, 1}};

    /** The diagnostic's color index for a cube: x, then z, then y, each modulo 2, as bits. */
    static int debugColor(int x, int y, int z) {
        return (x & 1) | (z & 1) << 1 | (y & 1) << 2;
    }

    /**
     * Whether water's quads are held apart from the others, for the water set ({@link WaterSet}): uploaded once in mesh
     * order and never sorted, while the others are sorted as before. Not under the diagnostic, which draws every quad
     * of a cube alike.
     */
    static final boolean WATER_APART = WaterSet.ON && !DEBUG_CUBES;

    private static final int INTS = CubeMesh.STRIDE / 4;
    private static final int QUAD_INTS = 4 * INTS;

    final int x;
    final int y;
    final int z;
    /** The quads as meshed, a quad's four vertices at a time. */
    private final int[] meshed;
    private final int quads;
    /** The quads the sorted draw takes, in mesh order: all of them, or with water's apart those that are not water's. */
    private final int[] sortedInts;
    private final int sortedQuads;
    /** Each of those quads' corners' mean, in the cube's coordinates. */
    private final float[] centers;
    /** With water's apart, water's quads in mesh order; otherwise none. */
    private final int[] waterInts;
    private final int waterQuads;
    private int waterBuffer;
    private boolean prepared;
    /** The mesh the water set's writer takes: water's buffer as its first layer. */
    final CubeMesh waterMesh;
    /** Shared by every cube, as the upload is. */
    private static final QuadOrder ORDER = new QuadOrder();
    private static int[] order = new int[0];
    /** What a sort writes and hands the driver, shared by every cube: the client thread sorts one at a time. */
    private static ByteBuffer upload = ByteBuffer.allocateDirect(1 << 16).order(ByteOrder.nativeOrder());
    private int buffer;
    /** Where the eye stood, in the cube's coordinates, when the quads were last sorted; NaN before the first sort. */
    private double sortedX = Double.NaN;
    private double sortedY;
    private double sortedZ;
    /** The mesh a draw takes: this cube's buffer as its first layer. */
    final CubeMesh mesh;
    /**
     * Which quads, by their place in mesh order, are water's (DISTANT 21.4). Held for the water set's writer; the draw
     * here takes every quad in one order as before.
     */
    private final java.util.BitSet water;

    TranslucentCube(int x, int y, int z, byte[] vertices, int vertexCount, java.util.BitSet water) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.water = water;
        this.quads = vertexCount / 4;
        IntBuffer ints = ByteBuffer.wrap(vertices, 0, vertexCount * CubeMesh.STRIDE).order(ByteOrder.nativeOrder()).asIntBuffer();
        this.meshed = new int[quads * QUAD_INTS];
        ints.get(meshed);
        int apart = WATER_APART ? water.cardinality() : 0;
        this.waterQuads = apart;
        this.sortedQuads = quads - apart;
        this.waterInts = new int[apart * QUAD_INTS];
        this.sortedInts = apart == 0 ? meshed : new int[sortedQuads * QUAD_INTS];
        if (apart > 0) {
            int toWater = 0;
            int toSorted = 0;
            for (int q = 0; q < quads; q++) {
                if (water.get(q)) {
                    System.arraycopy(meshed, q * QUAD_INTS, waterInts, toWater++ * QUAD_INTS, QUAD_INTS);
                } else {
                    System.arraycopy(meshed, q * QUAD_INTS, sortedInts, toSorted++ * QUAD_INTS, QUAD_INTS);
                }
            }
        }
        this.centers = new float[sortedQuads * 3];
        for (int q = 0; q < sortedQuads; q++) {
            float cx = 0;
            float cy = 0;
            float cz = 0;
            for (int v = 0; v < 4; v++) {
                int at = q * QUAD_INTS + v * INTS;
                cx += Float.intBitsToFloat(sortedInts[at]);
                cy += Float.intBitsToFloat(sortedInts[at + 1]);
                cz += Float.intBitsToFloat(sortedInts[at + 2]);
            }
            centers[q * 3] = cx * 0.25f;
            centers[q * 3 + 1] = cy * 0.25f;
            centers[q * 3 + 2] = cz * 0.25f;
        }
        this.mesh = new CubeMesh(x, y, z);
        this.waterMesh = new CubeMesh(x, y, z);
    }

    /** Whether the sorted draw has quads of this cube to draw. */
    boolean hasSorted() {
        return sortedQuads > 0;
    }

    /** Whether the water set's writer has quads of this cube to draw: with water's apart only. */
    boolean hasWater() {
        return waterQuads > 0;
    }

    int vertexCount() {
        return quads * 4;
    }

    /** How many of the quads are water's. */
    int waterQuadCount() {
        return water.cardinality();
    }

    /** Whether the quad at a place in mesh order is water's. */
    boolean isWater(int quad) {
        return water.get(quad);
    }

    /**
     * The quads as they were built, before any sort, in the game's block vertex format as ints: for the screen
     * probe, which reads them here rather than from the buffer the GPU draws, so the buffer is never read back.
     * Not to be changed.
     */
    int[] built() {
        return meshed;
    }

    /** Whether the eye, in world coordinates, has moved more than a block from where the quads were last sorted. */
    boolean stale(double eyeX, double eyeY, double eyeZ) {
        if (Double.isNaN(sortedX)) {
            return true;
        }
        double dx = eyeX - (x << 4) - sortedX;
        double dy = eyeY - (y << 4) - sortedY;
        double dz = eyeZ - (z << 4) - sortedZ;
        return dx * dx + dy * dy + dz * dz > 1.0;
    }

    /**
     * Sorts the quads the sorted draw takes for an eye, in world coordinates, and writes them to the cube's buffer in
     * that order; the first time, also writes water's quads, if held apart, to a buffer of their own.
     */
    void sort(double eyeX, double eyeY, double eyeZ) {
        if (!prepared) {
            prepared = true;
            if (waterQuads > 0) {
                waterBuffer = GL45.glCreateBuffers();
                GL45.glNamedBufferStorage(waterBuffer, fill(waterInts), 0);
                waterMesh.place(0, waterBuffer, 0, waterQuads * 4);
            }
        }
        float ex = (float) (eyeX - (x << 4));
        float ey = (float) (eyeY - (y << 4));
        float ez = (float) (eyeZ - (z << 4));
        sortedX = ex;
        sortedY = ey;
        sortedZ = ez;
        if (sortedQuads == 0) {
            return;
        }
        if (order.length < sortedQuads) {
            order = new int[sortedQuads];
        }
        ORDER.sort(centers, sortedQuads, ex, ey, ez, order);
        int bytes = sortedQuads * QUAD_INTS * 4;
        room(bytes);
        IntBuffer into = upload.asIntBuffer();
        for (int i = 0; i < sortedQuads; i++) {
            into.put(sortedInts, order[i] * QUAD_INTS, QUAD_INTS);
        }
        upload.limit(bytes);
        if (buffer == 0) {
            buffer = GL45.glCreateBuffers();
            GL45.glNamedBufferStorage(buffer, upload, GL45.GL_DYNAMIC_STORAGE_BIT);
            mesh.place(0, buffer, 0, sortedQuads * 4);
        } else {
            GL45.glNamedBufferSubData(buffer, 0, upload);
        }
    }

    /** The shared upload, cleared, with room for so many bytes. */
    private static void room(int bytes) {
        if (upload.capacity() < bytes) {
            upload = ByteBuffer.allocateDirect(Math.max(bytes, upload.capacity() * 2)).order(ByteOrder.nativeOrder());
        }
        upload.clear();
    }

    /** The shared upload holding these ints, as written. */
    private static ByteBuffer fill(int[] ints) {
        room(ints.length * 4);
        upload.asIntBuffer().put(ints);
        upload.limit(ints.length * 4);
        return upload;
    }

    /** Whether the cube has been sorted once, and so has its buffers to draw. */
    boolean drawable() {
        return prepared;
    }

    /** Lets go of the cube's buffers. */
    void delete() {
        if (buffer != 0) {
            GL15.glDeleteBuffers(buffer);
            buffer = 0;
        }
        if (waterBuffer != 0) {
            GL15.glDeleteBuffers(waterBuffer);
            waterBuffer = 0;
        }
    }
}

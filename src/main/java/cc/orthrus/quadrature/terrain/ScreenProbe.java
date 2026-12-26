package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.lod.Travel;
import cc.orthrus.quadrature.core.terrain.CoverageMap;
import cc.orthrus.quadrature.core.terrain.CubeKey;

import io.github.opencubicchunks.cubicchunks.api.client.ICubeSnapshot;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSource;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL45;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * A diagnostic, off unless {@code -Dquadrature.terrain.probeRect=x0,y0,x1,y1[,width,height]}: names
 * the cubes whose held geometry lies in a rectangle of the screen, nearest first, with the light each
 * face carries, and sets each held mesh beside one made afresh from the cube source. The rectangle is
 * in pixels of a captured frame, y down; width and height are the capture's size when it differs from
 * the viewport's.
 *
 * <p>It reads the opaque layers' held vertex buffers back from the driver, so it is slow, and runs on one
 * settled frame in 240; with {@code -Dquadrature.terrain.probeAfterJump=4000,5000} instead on the first frame
 * past each delay, in milliseconds, after the viewer jumps more than 8 blocks, settled or not, which is for
 * ground that is still arriving. Such a run moves the read buffers to host memory: it is not for timing. The
 * translucent layer it reads from the quads as built, kept in the client's memory.
 *
 * <p>For each probe point it also walks the pixel's ray across near terrain's coverage map and names every
 * column the ray crosses with the column's state, the lowest cube of its surface band, the heights at which
 * the ray enters and leaves it, and whether near terrain holds the place there ({@link CoverageMap#held}):
 * what distant terrain is told to give up under that pixel.
 */
final class ScreenProbe {

    static final ScreenProbe INSTANCE = parse(System.getProperty("quadrature.terrain.probeRect"));

    private static final int EVERY_FRAMES = 240;
    private static final int CUBES = 12;
    private static final int QUADS = 6;
    private static final String[] AXES = {"x", "y", "z"};

    /** With {@code quadrature.terrain.probeAfterJump}: the delays after a jump at which the probe runs. */
    private static final long[] AFTER_JUMP = Travel.delays(System.getProperty("quadrature.terrain.probeAfterJump"));

    /** Columns of the coverage map named for one probe point at most. */
    private static final int COLUMNS = 48;

    /** With {@code -Dquadrature.terrain.probePoints=x,y;x,y;...}: pixels, as the rectangle's, to read back. */
    private static final float[] POINTS = points(System.getProperty("quadrature.terrain.probePoints"));

    private final float[] rectangle;
    private final float[] modelView = new float[16];
    private final float[] projection = new float[16];
    private final int[] viewport = new int[4];
    private final float[] eye = new float[4];
    private final float[] clip = new float[4];
    private float left;
    private float top;
    private float right;
    private float bottom;
    private int frames;
    private boolean sampling;
    private double lastX = Double.NaN;
    private double lastY;
    private double lastZ;
    private long jumpedAt;
    private int jump = -1;
    private int nextDelay;

    private ScreenProbe(float[] rectangle) {
        this.rectangle = rectangle;
    }

    private static ScreenProbe parse(String text) {
        if (text == null) {
            return null;
        }
        String[] parts = text.split(",");
        if (parts.length != 4 && parts.length != 6) {
            Quadrature.LOGGER.error("quadrature.terrain.probeRect takes x0,y0,x1,y1[,width,height]: {}", text);
            return null;
        }
        float[] values = new float[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = Float.parseFloat(parts[i].trim());
        }
        return new ScreenProbe(values);
    }

    /** One face of a mesh that lies in the rectangle. */
    private static final class Face {
        float x;
        float y;
        float z;
        float distance;
        int layer;
        String normal;
        float blockLight;
        float skyLight;
        float shade;
        /** Translucent faces only: the mean vertex color and texture coordinate, else -1. */
        int red = -1;
        int green;
        int blue;
        int alpha;
        float u;
        float v;
    }

    /** What one mesh has in the rectangle. */
    private static final class Found {
        CubeMesh mesh;
        int faces;
        float nearest = Float.MAX_VALUE;
        final float[] low = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        final float[] high = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        final List<Face> near = new ArrayList<>();
        /** Every face in the rectangle counted by its facing, the nearest few listed or not. */
        final java.util.Map<String, Integer> facings = new java.util.TreeMap<>();
    }

    private static float[] points(String text) {
        if (text == null) {
            return new float[0];
        }
        String[] parts = text.split("[,;]");
        float[] values = new float[parts.length / 2 * 2];
        for (int i = 0; i < values.length; i++) {
            values[i] = Float.parseFloat(parts[i].trim());
        }
        return values;
    }

    /**
     * On a frame the probe ran, reads the color and depth the frame holds at each of the probe points
     * once a layer has been drawn, so that what a layer leaves there can be set beside the capture: the
     * opaque layers, distant terrain's forward draw, and last the translucent layer.
     */
    void sample(String after, boolean last) {
        if (!sampling) {
            return;
        }
        sampling = !last;
        float captureWidth = rectangle.length == 6 ? rectangle[4] : viewport[2];
        float captureHeight = rectangle.length == 6 ? rectangle[5] : viewport[3];
        ByteBuffer color = BufferUtils.createByteBuffer(4);
        float[] depth = new float[1];
        StringBuilder out = new StringBuilder("Screen probe, after " + after + ":");
        for (int i = 0; i < POINTS.length; i += 2) {
            int x = (int) (POINTS[i] * viewport[2] / captureWidth);
            int y = viewport[3] - 1 - (int) (POINTS[i + 1] * viewport[3] / captureHeight);
            GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, color);
            GL11.glReadPixels(x, y, 1, 1, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
            float along = -projection[14] / (depth[0] * 2 - 1 + projection[10]);
            out.append(String.format(Locale.ROOT, "%n  point %.0f,%.0f: color %d %d %d, depth %.7f, %.2f blocks "
                    + "along the view axis", POINTS[i], POINTS[i + 1], color.get(0) & 255, color.get(1) & 255,
                color.get(2) & 255, depth[0], -along));
        }
        Quadrature.LOGGER.info(out.toString());
    }

    /** Whether the probe runs at delays after a jump, settled or not, rather than on settled frames. */
    boolean afterJump() {
        return AFTER_JUMP.length > 0;
    }

    /** Whether this frame is one the probe runs on, by its clock after the last jump; the clock follows the camera. */
    private boolean due(double cameraX, double cameraY, double cameraZ) {
        long now = System.nanoTime();
        if (Double.isNaN(lastX) || Travel.jumped(lastX, lastY, lastZ, cameraX, cameraY, cameraZ)) {
            jump++;
            jumpedAt = now;
            nextDelay = 0;
        }
        lastX = cameraX;
        lastY = cameraY;
        lastZ = cameraZ;
        if (nextDelay < AFTER_JUMP.length && (now - jumpedAt) / 1_000_000L >= AFTER_JUMP[nextDelay]) {
            Quadrature.LOGGER.info("Screen probe: jump {}, {} ms after it (asked at {} ms)", jump,
                (now - jumpedAt) / 1_000_000L, AFTER_JUMP[nextDelay]);
            nextDelay++;
            return true;
        }
        return false;
    }

    /**
     * Lists the cubes in the rectangle, opaque layers and then, where {@code translucents} is given, the translucent
     * one, and walks each probe point's ray across the coverage map, where {@code coverage} is given.
     */
    void probe(Long2ObjectOpenHashMap<CubeMesh> meshes, Long2ObjectOpenHashMap<TranslucentCube> translucents,
        LongOpenHashSet selected, ICubeSource source, CubeMesher mesher, CoverageMap coverage, double eyeLimit,
        double cameraX, double cameraY, double cameraZ) {
        if (afterJump() ? !due(cameraX, cameraY, cameraZ) : ++frames % EVERY_FRAMES != 0) {
            return;
        }
        sampling = POINTS.length > 0;
        GL11.glGetFloatv(GL11.GL_MODELVIEW_MATRIX, modelView);
        GL11.glGetFloatv(GL11.GL_PROJECTION_MATRIX, projection);
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        float captureWidth = rectangle.length == 6 ? rectangle[4] : viewport[2];
        float captureHeight = rectangle.length == 6 ? rectangle[5] : viewport[3];
        left = rectangle[0] / captureWidth;
        top = rectangle[1] / captureHeight;
        right = (rectangle[2] + 1) / captureWidth;
        bottom = (rectangle[3] + 1) / captureHeight;

        List<Found> all = new ArrayList<>();
        int unselected = 0;
        for (CubeMesh mesh : meshes.values()) {
            if (!boxTouches(mesh, cameraX, cameraY, cameraZ)) {
                continue;
            }
            Found found = scan(mesh, cameraX, cameraY, cameraZ);
            if (found.faces > 0) {
                all.add(found);
                if (!selected.contains(CubeKey.of(mesh.x, mesh.y, mesh.z))) {
                    unselected++;
                }
            }
        }
        all.sort(Comparator.comparingDouble(found -> found.nearest));
        int cameraCubeX = (int) Math.floor(cameraX) >> 4;
        int cameraCubeY = (int) Math.floor(cameraY) >> 4;
        int cameraCubeZ = (int) Math.floor(cameraZ) >> 4;
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "Screen probe: rectangle %.0f,%.0f to "
                + "%.0f,%.0f of a %.0f by %.0f capture, viewport %d by %d, camera %.2f %.2f %.2f in cube %d %d %d; "
                + "%d cubes hold faces in it, %d of them not selected by the game; the nearest %d:", rectangle[0],
            rectangle[1], rectangle[2], rectangle[3], captureWidth, captureHeight, viewport[2], viewport[3],
            cameraX, cameraY, cameraZ, cameraCubeX, cameraCubeY, cameraCubeZ, all.size(), unselected,
            Math.min(CUBES, all.size())));
        for (int i = 0; i < all.size() && i < CUBES; i++) {
            Found found = all.get(i);
            CubeMesh mesh = found.mesh;
            out.append(String.format(Locale.ROOT, "%n  cube %d %d %d (%d %d %d from the camera), %s, vertices "
                    + "%d/%d/%d, %d faces in the rectangle from %.1f blocks away, mesh spans x %.2f..%.2f y "
                    + "%.2f..%.2f z %.2f..%.2f", mesh.x, mesh.y, mesh.z, mesh.x - cameraCubeX, mesh.y - cameraCubeY,
                mesh.z - cameraCubeZ, selected.contains(CubeKey.of(mesh.x, mesh.y, mesh.z)) ? "selected"
                    : "NOT selected", mesh.count(0), mesh.count(1), mesh.count(2), found.faces, found.nearest,
                found.low[0], found.high[0], found.low[1], found.high[1], found.low[2], found.high[2]));
            faces(out, found);
            afresh(out, found, source, mesher, cameraX, cameraY, cameraZ);
        }
        Quadrature.LOGGER.info(out.toString());
        if (coverage != null && POINTS.length > 0) {
            columns(coverage, eyeLimit, captureWidth, captureHeight, cameraX, cameraY, cameraZ);
        }
        if (translucents != null) {
            translucent(translucents, source, mesher, cameraX, cameraY, cameraZ);
        }
    }

    private static final String[] STATES = {"not loaded", "no surface", "waiting", "meshed"};

    /**
     * For each probe point, the coverage map's columns its ray crosses, nearest first, from the camera to the
     * map's edge: state, the lowest cube of the surface band, the ray's heights entering and leaving, and whether
     * near terrain holds the place at those heights for this eye.
     */
    private void columns(CoverageMap coverage, double eyeLimit, float captureWidth, float captureHeight,
        double cameraX, double cameraY, double cameraZ) {
        float[] inverse = inverse(multiply(projection, modelView));
        if (inverse == null || coverage.side() <= 0) {
            return;
        }
        int side = coverage.side();
        long firstX = (coverage.originCubeX() - (side - 1) / 2) * 16L;
        long firstZ = (coverage.originCubeZ() - (side - 1) / 2) * 16L;
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "Screen probe, coverage map under the "
                + "points: %d columns a side from block %d %d, generation %d, eye at %.2f %.2f %.2f, the eye's column "
                + "%s with its band from cube %s, %s", side, firstX, firstZ, coverage.generation(), cameraX, cameraY,
            cameraZ, STATES[coverage.state((int) Math.floor(cameraX) >> 4, (int) Math.floor(cameraZ) >> 4)],
            band(coverage.floorCubeY((int) Math.floor(cameraX) >> 4, (int) Math.floor(cameraZ) >> 4)),
            eyeLimit == Double.POSITIVE_INFINITY ? "the eye not under the ground"
                : String.format(Locale.ROOT, "the eye under the ground, bands held from above y %.1f", eyeLimit)));
        for (int i = 0; i < POINTS.length; i += 2) {
            float ndcX = POINTS[i] / captureWidth * 2 - 1;
            float ndcY = 1 - POINTS[i + 1] / captureHeight * 2;
            float[] a = unproject(inverse, ndcX, ndcY, 0.5f);
            float[] b = unproject(inverse, ndcX, ndcY, 0.9f);
            double[] direction = new double[3];
            // From the nearer of the two points toward the farther, whichever way depth runs.
            boolean aFarther = a[0] * a[0] + a[1] * a[1] + a[2] * a[2] > b[0] * b[0] + b[1] * b[1] + b[2] * b[2];
            double length = 0;
            for (int axis = 0; axis < 3; axis++) {
                direction[axis] = aFarther ? a[axis] - b[axis] : b[axis] - a[axis];
                length += direction[axis] * direction[axis];
            }
            length = Math.sqrt(length);
            for (int axis = 0; axis < 3; axis++) {
                direction[axis] /= length;
            }
            out.append(String.format(Locale.ROOT, "%n  point %.0f,%.0f: ray %.3f %.3f %.3f", POINTS[i],
                POINTS[i + 1], direction[0], direction[1], direction[2]));
            double t = 0;
            int named = 0;
            int heldCount = 0;
            while (named < COLUMNS) {
                double x = cameraX + direction[0] * t;
                double z = cameraZ + direction[2] * t;
                int columnX = (int) Math.floor(x) >> 4;
                int columnZ = (int) Math.floor(z) >> 4;
                if (columnX * 16L < firstX || columnZ * 16L < firstZ || columnX * 16L >= firstX + side * 16L
                    || columnZ * 16L >= firstZ + side * 16L) {
                    break;
                }
                // Where the ray leaves this column over the ground.
                double leave = Double.MAX_VALUE;
                if (direction[0] > 1e-9) {
                    leave = Math.min(leave, ((columnX + 1) * 16.0 - cameraX) / direction[0]);
                } else if (direction[0] < -1e-9) {
                    leave = Math.min(leave, (columnX * 16.0 - cameraX) / direction[0]);
                }
                if (direction[2] > 1e-9) {
                    leave = Math.min(leave, ((columnZ + 1) * 16.0 - cameraZ) / direction[2]);
                } else if (direction[2] < -1e-9) {
                    leave = Math.min(leave, (columnZ * 16.0 - cameraZ) / direction[2]);
                }
                if (leave == Double.MAX_VALUE) {
                    leave = t + 512;
                }
                double enterY = cameraY + direction[1] * t;
                double leaveY = cameraY + direction[1] * leave;
                byte state = coverage.state(columnX, columnZ);
                int floor = coverage.floorCubeY(columnX, columnZ);
                boolean heldIn = coverage.held(x, enterY, z, eyeLimit);
                boolean heldOut = coverage.held(x, leaveY, z, eyeLimit);
                heldCount += heldIn || heldOut ? 1 : 0;
                out.append(String.format(Locale.ROOT, "%n    column %d %d, %.0f blocks: %s, band from cube %s, ray at "
                        + "y %.1f to %.1f, held %s", columnX, columnZ, t, STATES[state], band(floor), enterY, leaveY,
                    heldIn == heldOut ? (heldIn ? "yes" : "no") : heldIn ? "entering" : "leaving"));
                named++;
                t = leave + 1e-4;
            }
            out.append(String.format(Locale.ROOT, "%n    %d columns named, %d of them held at the ray", named,
                heldCount));
        }
        Quadrature.LOGGER.info(out.toString());
    }

    private static String band(int floorCubeY) {
        return floorCubeY == CoverageMap.NONE ? "none" : floorCubeY + " (y " + floorCubeY * 16 + ")";
    }

    /** The product of two column-major 4 by 4 matrices, {@code a} applied last. */
    private static float[] multiply(float[] a, float[] b) {
        float[] product = new float[16];
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0;
                for (int k = 0; k < 4; k++) {
                    sum += a[k * 4 + row] * b[column * 4 + k];
                }
                product[column * 4 + row] = sum;
            }
        }
        return product;
    }

    /** The inverse of a column-major 4 by 4 matrix by elimination, or null for a singular one. */
    private static float[] inverse(float[] matrix) {
        double[][] m = new double[4][8];
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                m[row][column] = matrix[column * 4 + row];
            }
            m[row][4 + row] = 1;
        }
        for (int pivot = 0; pivot < 4; pivot++) {
            int best = pivot;
            for (int row = pivot + 1; row < 4; row++) {
                if (Math.abs(m[row][pivot]) > Math.abs(m[best][pivot])) {
                    best = row;
                }
            }
            if (Math.abs(m[best][pivot]) < 1e-12) {
                return null;
            }
            double[] swap = m[pivot];
            m[pivot] = m[best];
            m[best] = swap;
            double scale = m[pivot][pivot];
            for (int column = 0; column < 8; column++) {
                m[pivot][column] /= scale;
            }
            for (int row = 0; row < 4; row++) {
                if (row != pivot && m[row][pivot] != 0) {
                    double factor = m[row][pivot];
                    for (int column = 0; column < 8; column++) {
                        m[row][column] -= factor * m[pivot][column];
                    }
                }
            }
        }
        float[] result = new float[16];
        for (int row = 0; row < 4; row++) {
            for (int column = 0; column < 4; column++) {
                result[column * 4 + row] = (float) m[row][4 + column];
            }
        }
        return result;
    }

    /** A point of normalized device coordinates taken back through an inverse projection, relative to the camera. */
    private static float[] unproject(float[] inverse, float x, float y, float z) {
        float[] point = new float[4];
        for (int row = 0; row < 4; row++) {
            point[row] = inverse[row] * x + inverse[4 + row] * y + inverse[8 + row] * z + inverse[12 + row];
        }
        return new float[] {point[0] / point[3], point[1] / point[3], point[2] / point[3]};
    }

    private void faces(StringBuilder out, Found found) {
        for (Face face : found.near) {
            out.append(String.format(Locale.ROOT, "%n      face at %.2f %.2f %.2f facing %s, layer %d, %.1f blocks, "
                    + "sky light %.1f, block light %.1f, shade %.0f", face.x, face.y, face.z, face.normal, face.layer,
                face.distance, face.skyLight, face.blockLight, face.shade));
            if (face.red >= 0) {
                out.append(String.format(Locale.ROOT, ", color %d %d %d %d, texture %.4f %.4f", face.red, face.green,
                    face.blue, face.alpha, face.u, face.v));
            }
        }
    }

    /**
     * The translucent layer's cubes in the rectangle, nearest first: each face with its vertex color and texture
     * coordinate, which of the 26 cubes around it the cube source holds, and whether a build made afresh from the
     * source gives the same quads. Read from the quads as built, never from the buffer the GPU draws.
     */
    private void translucent(Long2ObjectOpenHashMap<TranslucentCube> cubes, ICubeSource source, CubeMesher mesher,
        double cameraX, double cameraY, double cameraZ) {
        List<Found> all = new ArrayList<>();
        java.util.Map<Found, TranslucentCube> of = new java.util.IdentityHashMap<>();
        for (TranslucentCube cube : cubes.values()) {
            if (!boxTouches(cube.x, cube.y, cube.z, cameraX, cameraY, cameraZ)) {
                continue;
            }
            Found found = scanBuilt(cube.built(), cube.vertexCount() / 4, cube.x, cube.y, cube.z, cameraX, cameraY,
                cameraZ);
            if (found.faces > 0) {
                all.add(found);
                of.put(found, cube);
            }
        }
        all.sort(Comparator.comparingDouble(found -> found.nearest));
        StringBuilder out = new StringBuilder(String.format(Locale.ROOT, "Screen probe, translucent layer: %d cubes "
            + "hold faces in the rectangle; the nearest %d:", all.size(), Math.min(CUBES, all.size())));
        for (int i = 0; i < all.size() && i < CUBES; i++) {
            Found found = all.get(i);
            TranslucentCube cube = of.get(found);
            out.append(String.format(Locale.ROOT, "%n  cube %d %d %d, %d quads, %d faces in the rectangle from %.1f "
                    + "blocks away, spanning x %.2f..%.2f y %.2f..%.2f z %.2f..%.2f", cube.x, cube.y, cube.z,
                cube.vertexCount() / 4, found.faces, found.nearest, found.low[0], found.high[0], found.low[1],
                found.high[1], found.low[2], found.high[2]));
            out.append(String.format("%n      faces in the rectangle by facing: %s", found.facings));
            faces(out, found);
            if (!source.isLoaded(cube.x, cube.y, cube.z)) {
                out.append(String.format("%n      the cube source no longer has this cube loaded"));
                continue;
            }
            ICubeSnapshot snapshot = source.snapshot(cube.x, cube.y, cube.z);
            out.append(String.format("%n      %s", neighborhood(snapshot)));
            try {
                BuiltCube built = mesher.build(snapshot, cube.x, cube.y, cube.z, 0, null);
                int count = built == null ? 0 : built.translucentCount();
                if (count != cube.vertexCount()) {
                    out.append(String.format("; built afresh it has %d translucent quads", count / 4));
                } else {
                    ByteBuffer held = ByteBuffer.allocate(count * CubeMesh.STRIDE).order(java.nio.ByteOrder.nativeOrder());
                    held.asIntBuffer().put(cube.built(), 0, count * CubeMesh.STRIDE / 4);
                    boolean same = java.util.Arrays.equals(held.array(), 0, count * CubeMesh.STRIDE,
                        built.translucentVertices(), 0, count * CubeMesh.STRIDE);
                    out.append(same ? "; built afresh its translucent quads are identical"
                        : "; built afresh it has as many translucent quads, and they differ");
                }
            } catch (InterruptedException never) {
                // Without a task nothing waits.
                Thread.currentThread().interrupt();
            }
            snapshot.release();
        }
        Quadrature.LOGGER.info(out.toString());
    }

    /** Which of the 27 cubes of a snapshot's neighborhood it holds. */
    private static String neighborhood(ICubeSnapshot snapshot) {
        int present = 0;
        StringBuilder missing = new StringBuilder();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (snapshot.present(dx, dy, dz)) {
                        present++;
                    } else {
                        missing.append(' ').append(dx).append(',').append(dy).append(',').append(dz);
                    }
                }
            }
        }
        return String.format("%d of 27 cubes of its neighborhood loaded%s", present,
            missing.length() == 0 ? "" : "; missing at offsets" + missing);
    }

    /** Meshes the cube again from the source as it is now and says how the held mesh differs from that. */
    private void afresh(StringBuilder out, Found found, ICubeSource source, CubeMesher mesher, double cameraX,
        double cameraY, double cameraZ) {
        CubeMesh held = found.mesh;
        if (!source.isLoaded(held.x, held.y, held.z)) {
            out.append(String.format("%n      the cube source no longer has this cube loaded"));
            return;
        }
        ICubeSnapshot snapshot = source.snapshot(held.x, held.y, held.z);
        String around = neighborhood(snapshot);
        CubeMesh fresh = null;
        try {
            BuiltCube built = mesher.build(snapshot, held.x, held.y, held.z, 0, null);
            if (built != null && built.any) {
                fresh = CubeMesh.owned(held.x, held.y, held.z, built);
            }
        } catch (InterruptedException never) {
            // Without a task nothing waits.
            Thread.currentThread().interrupt();
        }
        snapshot.release();
        out.append(String.format("%n      %s", around));
        if (fresh == null) {
            out.append("; meshed afresh it is empty");
            return;
        }
        boolean sameCounts = true;
        for (int layer = 0; layer < CubeMesh.LAYERS; layer++) {
            sameCounts &= fresh.count(layer) == held.count(layer);
        }
        if (!sameCounts) {
            out.append(String.format("; meshed afresh it has vertices %d/%d/%d", fresh.count(0), fresh.count(1),
                fresh.count(2)));
        } else {
            int position = 0;
            int color = 0;
            int light = 0;
            for (int layer = 0; layer < CubeMesh.LAYERS; layer++) {
                if (held.count(layer) == 0) {
                    continue;
                }
                ByteBuffer a = read(held, layer);
                ByteBuffer b = read(fresh, layer);
                for (int at = 0; at < a.capacity(); at += CubeMesh.STRIDE) {
                    if (a.getFloat(at) != b.getFloat(at) || a.getFloat(at + 4) != b.getFloat(at + 4)
                        || a.getFloat(at + 8) != b.getFloat(at + 8)) {
                        position++;
                    }
                    if (a.getInt(at + 12) != b.getInt(at + 12)) {
                        color++;
                    }
                    if (a.getInt(at + 24) != b.getInt(at + 24)) {
                        light++;
                    }
                }
            }
            if (position + color + light == 0) {
                out.append("; meshed afresh it is identical");
                fresh.delete();
                return;
            }
            out.append(String.format("; meshed afresh the vertex counts are the same, and %d vertices differ in "
                + "position, %d in color, %d in light", position, color, light));
        }
        Found again = scan(fresh, cameraX, cameraY, cameraZ);
        out.append(String.format("%n      afresh it has %d faces in the rectangle:", again.faces));
        faces(out, again);
        fresh.delete();
    }

    /** Whether the cube's box, projected, touches the rectangle. A box partly behind the camera counts. */
    private boolean boxTouches(CubeMesh mesh, double cameraX, double cameraY, double cameraZ) {
        return boxTouches(mesh.x, mesh.y, mesh.z, cameraX, cameraY, cameraZ);
    }

    private boolean boxTouches(int cubeX, int cubeY, int cubeZ, double cameraX, double cameraY, double cameraZ) {
        float minX = 1;
        float minY = 1;
        float maxX = 0;
        float maxY = 0;
        int behind = 0;
        for (int corner = 0; corner < 8; corner++) {
            if (!project((float) ((cubeX << 4) + (corner & 1) * 16 - cameraX),
                (float) ((cubeY << 4) + (corner >> 1 & 1) * 16 - cameraY),
                (float) ((cubeZ << 4) + (corner >> 2) * 16 - cameraZ))) {
                behind++;
                continue;
            }
            minX = Math.min(minX, clip[0]);
            maxX = Math.max(maxX, clip[0]);
            minY = Math.min(minY, clip[1]);
            maxY = Math.max(maxY, clip[1]);
        }
        if (behind == 8) {
            return false;
        }
        return behind > 0 || minX <= right && maxX >= left && minY <= bottom && maxY >= top;
    }

    private Found scan(CubeMesh mesh, double cameraX, double cameraY, double cameraZ) {
        Found found = new Found();
        found.mesh = mesh;
        float baseX = (float) ((mesh.x << 4) - cameraX);
        float baseY = (float) ((mesh.y << 4) - cameraY);
        float baseZ = (float) ((mesh.z << 4) - cameraZ);
        float[] px = new float[4];
        float[] py = new float[4];
        float[] pz = new float[4];
        for (int layer = 0; layer < CubeMesh.LAYERS; layer++) {
            if (mesh.count(layer) == 0) {
                continue;
            }
            ByteBuffer data = read(mesh, layer);
            for (int at = 0; at + 4 * CubeMesh.STRIDE <= data.capacity(); at += 4 * CubeMesh.STRIDE) {
                float x = 0;
                float y = 0;
                float z = 0;
                float block = 0;
                float sky = 0;
                float shade = 0;
                for (int vertex = 0; vertex < 4; vertex++) {
                    int v = at + vertex * CubeMesh.STRIDE;
                    px[vertex] = data.getFloat(v);
                    py[vertex] = data.getFloat(v + 4);
                    pz[vertex] = data.getFloat(v + 8);
                    x += px[vertex] / 4;
                    y += py[vertex] / 4;
                    z += pz[vertex] / 4;
                    shade += ((data.get(v + 12) & 255) + (data.get(v + 13) & 255) + (data.get(v + 14) & 255)) / 12f;
                    block += data.getShort(v + 24) / 64f;
                    sky += data.getShort(v + 26) / 64f;
                    found.low[0] = Math.min(found.low[0], px[vertex]);
                    found.low[1] = Math.min(found.low[1], py[vertex]);
                    found.low[2] = Math.min(found.low[2], pz[vertex]);
                    found.high[0] = Math.max(found.high[0], px[vertex]);
                    found.high[1] = Math.max(found.high[1], py[vertex]);
                    found.high[2] = Math.max(found.high[2], pz[vertex]);
                }
                if (!project(baseX + x, baseY + y, baseZ + z) || clip[0] < left || clip[0] > right || clip[1] < top
                    || clip[1] > bottom) {
                    continue;
                }
                float distance = (float) Math.sqrt(eye[0] * eye[0] + eye[1] * eye[1] + eye[2] * eye[2]);
                found.faces++;
                found.nearest = Math.min(found.nearest, distance);
                int slot = found.near.size();
                if (slot == QUADS && found.near.get(slot - 1).distance <= distance) {
                    continue;
                }
                Face face = slot == QUADS ? found.near.remove(slot - 1) : new Face();
                face.x = (mesh.x << 4) + x;
                face.y = (mesh.y << 4) + y;
                face.z = (mesh.z << 4) + z;
                face.distance = distance;
                face.layer = layer;
                face.normal = normal(px, py, pz);
                face.blockLight = block;
                face.skyLight = sky;
                face.shade = shade;
                int into = found.near.size();
                while (into > 0 && found.near.get(into - 1).distance > distance) {
                    into--;
                }
                found.near.add(into, face);
            }
        }
        return found;
    }

    /**
     * As {@link #scan}, over quads held in the client's memory as ints in the game's block vertex format (position,
     * color, texture coordinate, light map coordinate), with each face's mean color and texture coordinate.
     */
    private Found scanBuilt(int[] data, int quads, int cubeX, int cubeY, int cubeZ, double cameraX, double cameraY,
        double cameraZ) {
        Found found = new Found();
        int ints = CubeMesh.STRIDE / 4;
        float baseX = (float) ((cubeX << 4) - cameraX);
        float baseY = (float) ((cubeY << 4) - cameraY);
        float baseZ = (float) ((cubeZ << 4) - cameraZ);
        float[] px = new float[4];
        float[] py = new float[4];
        float[] pz = new float[4];
        for (int q = 0; q < quads; q++) {
            float x = 0;
            float y = 0;
            float z = 0;
            float block = 0;
            float sky = 0;
            float u = 0;
            float v = 0;
            int[] rgba = new int[4];
            for (int vertex = 0; vertex < 4; vertex++) {
                int at = (q * 4 + vertex) * ints;
                px[vertex] = Float.intBitsToFloat(data[at]);
                py[vertex] = Float.intBitsToFloat(data[at + 1]);
                pz[vertex] = Float.intBitsToFloat(data[at + 2]);
                x += px[vertex] / 4;
                y += py[vertex] / 4;
                z += pz[vertex] / 4;
                for (int c = 0; c < 4; c++) {
                    rgba[c] += data[at + 3] >>> (8 * c) & 255;
                }
                u += Float.intBitsToFloat(data[at + 4]) / 4;
                v += Float.intBitsToFloat(data[at + 5]) / 4;
                block += (short) data[at + 6] / 64f;
                sky += (short) (data[at + 6] >>> 16) / 64f;
                for (int axis = 0; axis < 3; axis++) {
                    float p = axis == 0 ? px[vertex] : axis == 1 ? py[vertex] : pz[vertex];
                    found.low[axis] = Math.min(found.low[axis], p);
                    found.high[axis] = Math.max(found.high[axis], p);
                }
            }
            if (!project(baseX + x, baseY + y, baseZ + z) || clip[0] < left || clip[0] > right || clip[1] < top
                || clip[1] > bottom) {
                continue;
            }
            float distance = (float) Math.sqrt(eye[0] * eye[0] + eye[1] * eye[1] + eye[2] * eye[2]);
            found.faces++;
            found.nearest = Math.min(found.nearest, distance);
            found.facings.merge(normal(px, py, pz), 1, Integer::sum);
            int slot = found.near.size();
            if (slot == QUADS && found.near.get(slot - 1).distance <= distance) {
                continue;
            }
            Face face = slot == QUADS ? found.near.remove(slot - 1) : new Face();
            face.x = (cubeX << 4) + x;
            face.y = (cubeY << 4) + y;
            face.z = (cubeZ << 4) + z;
            face.distance = distance;
            face.layer = 3;
            face.normal = normal(px, py, pz);
            face.blockLight = block / 4;
            face.skyLight = sky / 4;
            face.red = rgba[0] / 4;
            face.green = rgba[1] / 4;
            face.blue = rgba[2] / 4;
            face.alpha = rgba[3] / 4;
            face.shade = (face.red + face.green + face.blue) / 3f;
            face.u = u;
            face.v = v;
            int into = found.near.size();
            while (into > 0 && found.near.get(into - 1).distance > distance) {
                into--;
            }
            found.near.add(into, face);
        }
        return found;
    }

    /** The axis the face looks along, from its first three corners. */
    private static String normal(float[] x, float[] y, float[] z) {
        float ax = x[1] - x[0];
        float ay = y[1] - y[0];
        float az = z[1] - z[0];
        float bx = x[2] - x[0];
        float by = y[2] - y[0];
        float bz = z[2] - z[0];
        float[] n = {ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx};
        int axis = Math.abs(n[0]) >= Math.abs(n[1]) && Math.abs(n[0]) >= Math.abs(n[2]) ? 0
            : Math.abs(n[1]) >= Math.abs(n[2]) ? 1 : 2;
        float length = (float) Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
        boolean square = length > 0 && Math.abs(n[axis]) > 0.99f * length;
        return (n[axis] < 0 ? "-" : "+") + AXES[axis] + (square ? "" : " (slanted)");
    }

    /**
     * Projects a point given relative to the camera. Leaves the eye-space point in {@link #eye} and the
     * screen position, each axis 0 to 1 with y down, in {@link #clip}.
     *
     * @return false when the point is behind the camera
     */
    private boolean project(float x, float y, float z) {
        for (int row = 0; row < 4; row++) {
            eye[row] = modelView[row] * x + modelView[4 + row] * y + modelView[8 + row] * z + modelView[12 + row];
        }
        for (int row = 0; row < 4; row++) {
            clip[row] = projection[row] * eye[0] + projection[4 + row] * eye[1] + projection[8 + row] * eye[2]
                + projection[12 + row] * eye[3];
        }
        if (clip[3] <= 0) {
            return false;
        }
        clip[0] = clip[0] / clip[3] * 0.5f + 0.5f;
        clip[1] = 0.5f - clip[1] / clip[3] * 0.5f;
        return true;
    }

    private static ByteBuffer read(CubeMesh mesh, int layer) {
        ByteBuffer data = BufferUtils.createByteBuffer(mesh.count(layer) * CubeMesh.STRIDE);
        GL45.glGetNamedBufferSubData(mesh.buffer(layer), (long) mesh.first(layer) * CubeMesh.STRIDE, data);
        return data;
    }
}

package cc.orthrus.quadrature.core.terrain;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Pulls each quad's texture coordinates toward the quad's own center by a small share of their span, so that no
 * coordinate lies on the edge of the quad's sprite. A coordinate on the edge belongs, in the atlas, to the sprite
 * beside it: where a row of pixel centers falls on the boundary between two quads, every sample on it reads that
 * other sprite. Water seen from afar showed such a row, gray across the water (DISTANT, 21.3).
 *
 * <p>Works on quads in the game's block vertex format: per vertex three floats of position, four bytes of color, two
 * floats of texture coordinate at bytes 16 and 20, and the light map coordinate, {@value #STRIDE} bytes, in the
 * platform's byte order.
 */
public final class TextureInset {

    /** Bytes a vertex takes. */
    public static final int STRIDE = 28;

    /** The share of a quad's texture span each edge is moved in by. */
    public static final float SHARE = 1f / 1024;

    private TextureInset() {
    }

    /** Moves the texture coordinates of the first {@code vertexCount} vertices in, quad by quad, in place. */
    public static void apply(byte[] vertices, int vertexCount) {
        ByteBuffer buffer = ByteBuffer.wrap(vertices).order(ByteOrder.nativeOrder());
        for (int quad = 0; quad + 4 <= vertexCount; quad += 4) {
            float lowU = Float.MAX_VALUE;
            float highU = -Float.MAX_VALUE;
            float lowV = Float.MAX_VALUE;
            float highV = -Float.MAX_VALUE;
            for (int v = 0; v < 4; v++) {
                int at = (quad + v) * STRIDE;
                float u = buffer.getFloat(at + 16);
                float w = buffer.getFloat(at + 20);
                lowU = Math.min(lowU, u);
                highU = Math.max(highU, u);
                lowV = Math.min(lowV, w);
                highV = Math.max(highV, w);
            }
            float centerU = (lowU + highU) / 2;
            float centerV = (lowV + highV) / 2;
            float keep = 1 - 2 * SHARE;
            for (int v = 0; v < 4; v++) {
                int at = (quad + v) * STRIDE;
                buffer.putFloat(at + 16, centerU + (buffer.getFloat(at + 16) - centerU) * keep);
                buffer.putFloat(at + 20, centerV + (buffer.getFloat(at + 20) - centerV) * keep);
            }
        }
    }
}

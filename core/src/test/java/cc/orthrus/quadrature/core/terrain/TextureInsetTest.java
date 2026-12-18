package cc.orthrus.quadrature.core.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

class TextureInsetTest {

    /** The water sprite's cell of a 2048 by 1024 atlas, as the diagnostic read it: cell 53, 55 of 16 texels. */
    private static final float LOW_U = 53 * 16 / 2048f;
    private static final float HIGH_U = 54 * 16 / 2048f;
    private static final float LOW_V = 55 * 16 / 1024f;
    private static final float HIGH_V = 56 * 16 / 1024f;

    private static byte[] quad(float[][] corners) {
        ByteBuffer buffer = ByteBuffer.allocate(4 * TextureInset.STRIDE).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            int at = v * TextureInset.STRIDE;
            buffer.putFloat(at, v);
            buffer.putInt(at + 12, 0xFFFFFFFF);
            buffer.putFloat(at + 16, corners[v][0]);
            buffer.putFloat(at + 20, corners[v][1]);
            buffer.putInt(at + 24, 0x00F000F0);
        }
        return buffer.array();
    }

    private static float at(byte[] vertices, int vertex, int offset) {
        return ByteBuffer.wrap(vertices).order(ByteOrder.nativeOrder()).getFloat(vertex * TextureInset.STRIDE + offset);
    }

    @Test
    void aSpriteWideQuadNoLongerReachesTheCellBeside() {
        byte[] vertices = quad(new float[][] {{LOW_U, LOW_V}, {LOW_U, HIGH_V}, {HIGH_U, HIGH_V}, {HIGH_U, LOW_V}});
        TextureInset.apply(vertices, 4);
        for (int v = 0; v < 4; v++) {
            float u = at(vertices, v, 16);
            float w = at(vertices, v, 20);
            // In the water's cell and nowhere else, as the atlas counts cells: never on the edge with the next.
            assertEquals(53, (int) Math.floor(u * 2048 / 16), "u of vertex " + v);
            assertEquals(55, (int) Math.floor(w * 1024 / 16), "v of vertex " + v);
            assertTrue(u > LOW_U && u < HIGH_U && w > LOW_V && w < HIGH_V);
        }
        // Each edge moves in by the share of the span, well under a texel (a 16th of the span).
        float moved = at(vertices, 2, 16) - HIGH_U;
        assertEquals(-(HIGH_U - LOW_U) * TextureInset.SHARE, moved, 1e-7f);
    }

    @Test
    void positionsColorAndLightAreLeftAsTheyWere() {
        byte[] vertices = quad(new float[][] {{0, 0}, {0, 1}, {1, 1}, {1, 0}});
        byte[] before = vertices.clone();
        TextureInset.apply(vertices, 4);
        ByteBuffer a = ByteBuffer.wrap(before).order(ByteOrder.nativeOrder());
        ByteBuffer b = ByteBuffer.wrap(vertices).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            int at = v * TextureInset.STRIDE;
            for (int offset : new int[] {0, 4, 8, 12, 24}) {
                assertEquals(a.getInt(at + offset), b.getInt(at + offset), "vertex " + v + " byte " + offset);
            }
        }
        // The center stays where it was.
        float center = (at(vertices, 0, 16) + at(vertices, 2, 16)) / 2;
        assertEquals(0.5f, center, 1e-7f);
    }
}

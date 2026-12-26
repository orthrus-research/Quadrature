package cc.orthrus.quadrature.core.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.view.LightBox;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Test;

class OverhangTest {

    private static final int STRIDE = 28;

    /** Vertices of the given positions, their other bytes holding numbers far outside a cube. */
    private static byte[] vertices(float... positions) {
        ByteBuffer data = ByteBuffer.allocate(positions.length / 3 * STRIDE).order(ByteOrder.nativeOrder());
        for (int i = 0; i < positions.length / 3; i++) {
            data.putFloat(i * STRIDE, positions[i * 3]).putFloat(i * STRIDE + 4, positions[i * 3 + 1])
                .putFloat(i * STRIDE + 8, positions[i * 3 + 2]);
            for (int at = 12; at < STRIDE; at += 4) {
                data.putFloat(i * STRIDE + at, 1000);
            }
        }
        return data.array();
    }

    @Test
    void geometryInsideItsCubeReachesNowhere() {
        assertEquals(0, Overhang.reach(vertices(0, 0, 0, 16, 16, 16, 8, 1, 15), STRIDE));
        assertEquals(0, Overhang.reach(null, STRIDE));
        assertEquals(0, Overhang.reach(new byte[0], STRIDE));
    }

    @Test
    void theFarthestReachPastEitherBorderOnAnyAxisIsFound() {
        for (int axis = 0; axis < 3; axis++) {
            float[] low = {8, 8, 8, 4, 4, 4};
            float[] high = low.clone();
            low[3 + axis] = -0.25f;
            high[3 + axis] = 16.5f;
            assertEquals(0.25f, Overhang.reach(vertices(low), STRIDE));
            assertEquals(0.5f, Overhang.reach(vertices(high), STRIDE));
        }
        assertEquals(0.75f, Overhang.reach(vertices(16.25f, 8, 8, 8, -0.75f, 8), STRIDE));
    }

    @Test
    void aReachIsCountedInSixteenthsRoundedUpAndNoFartherThanTheLightAllows() {
        assertEquals(0, Overhang.steps(0));
        assertEquals(0, Overhang.steps(1f / 512));
        assertEquals(1, Overhang.steps(1f / 100));
        assertEquals(8, Overhang.steps(0.5f));
        assertEquals(9, Overhang.steps(0.51f));
        assertEquals(16, Overhang.steps(1));
        assertEquals(16, Overhang.steps(3));
        assertEquals(LightBox.OVERHANG, Overhang.blocks(Overhang.MOST));
        assertFalse(Overhang.past(1));
        assertTrue(Overhang.past(1.5f));
    }
}

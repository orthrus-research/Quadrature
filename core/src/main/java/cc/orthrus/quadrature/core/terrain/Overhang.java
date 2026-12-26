package cc.orthrus.quadrature.core.terrain;

import cc.orthrus.quadrature.core.view.LightBox;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * How far the geometry a cube holds stands out past the cube's 16-block border. A block's model may reach
 * out of its own cell, and in a cell at the border that is out of the cube; whatever asks whether a view
 * holds such a cube asks of its box widened by this much on every side.
 *
 * <p>The amount is kept in steps of a sixteenth of a block, rounded up, one number for all six sides, and is
 * no more than {@link #MOST}: {@link LightBox#OVERHANG}, the reach the light's tiles allow for.
 */
public final class Overhang {

    /** Steps to a block. */
    public static final int STEPS = 16;
    /** The most steps counted. */
    public static final int MOST = (int) (LightBox.OVERHANG * STEPS);
    /** A reach of this much or less, in blocks, is no reach: rounding, and faces laid a hair off their cell. */
    public static final float SLIGHT = 1f / 256;

    private Overhang() {
    }

    /**
     * How far any vertex reaches past 0 or 16 on any axis, in blocks; 0 where none does.
     *
     * @param vertices vertices relative to the cube's lowest corner, each beginning with three floats in the
     *                 machine's byte order; null or empty for none
     * @param stride   the bytes of a vertex
     */
    public static float reach(byte[] vertices, int stride) {
        if (vertices == null || vertices.length == 0) {
            return 0;
        }
        ByteBuffer data = ByteBuffer.wrap(vertices).order(ByteOrder.nativeOrder());
        float low = 0;
        float high = 16;
        for (int at = 0; at < vertices.length; at += stride) {
            for (int part = at; part < at + 12; part += 4) {
                float value = data.getFloat(part);
                if (value < low) {
                    low = value;
                } else if (value > high) {
                    high = value;
                }
            }
        }
        return Math.max(-low, high - 16);
    }

    /** A reach in blocks as the steps kept for it, at most {@link #MOST}. */
    public static int steps(float reach) {
        return reach <= SLIGHT ? 0 : Math.min(MOST, (int) Math.ceil(reach * STEPS));
    }

    /** Whether a reach is farther than is counted, so that part of what stands out may still be culled. */
    public static boolean past(float reach) {
        return reach > LightBox.OVERHANG + SLIGHT;
    }

    /** Steps as blocks. */
    public static float blocks(int steps) {
        return (float) steps / STEPS;
    }
}

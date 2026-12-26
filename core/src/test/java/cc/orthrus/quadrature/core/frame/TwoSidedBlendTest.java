package cc.orthrus.quadrature.core.frame;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * The arithmetic behind drawing glass on both sides of water (DISTANT 21.8), one pixel at a time in floats: the passes'
 * blends, made in the order the passes make them, against the same surfaces blended farthest first. The blends
 * themselves are the driver's, so what is held here is the rule, not the code that sets them.
 */
class TwoSidedBlendTest {

    private static final int RED = 0;
    private static final int ALPHA = 3;

    /** The translucent pass's blend: colors by the source's alpha, the source's alpha kept. */
    private static float[] over(float[] under, float[] source) {
        float a = source[ALPHA];
        float[] result = new float[4];
        for (int i = RED; i < ALPHA; i++) {
            result[i] = source[i] * a + under[i] * (1 - a);
        }
        result[ALPHA] = a;
        return result;
    }

    /** The same with the target's alpha masked. */
    private static float[] overMasked(float[] under, float[] source) {
        float[] result = over(under, source);
        result[ALPHA] = under[ALPHA];
        return result;
    }

    /** The four steps of 21.8. Without water the set stays clear, and its composite leaves the pixel out. */
    private static float[] twoSided(float[] scene, float[][] behind, float[] water, float[][] front) {
        float[] picture = scene;
        for (float[] glass : behind) {
            picture = over(picture, glass);
        }
        for (float[] glass : front) {
            picture = over(picture, glass);
        }
        float[] set = water == null ? new float[4] : water;
        for (float[] glass : front) {
            set = overMasked(set, glass);
        }
        return set[ALPHA] <= 0 ? picture : over(picture, set);
    }

    private static float[] inOrder(float[] scene, float[][] behind, float[] water, float[][] front) {
        float[] picture = scene;
        for (float[] glass : behind) {
            picture = over(picture, glass);
        }
        if (water != null) {
            picture = over(picture, water);
        }
        for (float[] glass : front) {
            picture = over(picture, glass);
        }
        return picture;
    }

    private static float[] color(Random random) {
        return new float[] {random.nextFloat(), random.nextFloat(), random.nextFloat(), random.nextFloat()};
    }

    private static float[][] colors(Random random) {
        float[][] colors = new float[random.nextInt(4)][];
        for (int i = 0; i < colors.length; i++) {
            colors[i] = color(random);
        }
        return colors;
    }

    @Test
    void theMixIsWhatBlendingInOrderGives() {
        Random random = new Random(21);
        for (int i = 0; i < 10_000; i++) {
            float[] scene = color(random);
            float[][] behind = colors(random);
            float[] water = color(random);
            float[][] front = colors(random);
            float[] expected = inOrder(scene, behind, water, front);
            float[] mixed = twoSided(scene, behind, water, front);
            for (int channel = RED; channel < ALPHA; channel++) {
                assertEquals(expected[channel], mixed[channel], 1e-5f);
            }
        }
    }

    @Test
    void aPixelWithoutWaterIsTheFirstDrawAlone() {
        Random random = new Random(8);
        for (int i = 0; i < 1_000; i++) {
            float[] scene = color(random);
            float[][] glass = colors(random);
            assertArrayEquals(inOrder(scene, new float[0][], null, glass),
                twoSided(scene, new float[0][], null, glass), 0f);
        }
    }

    @Test
    void theAlphaLeftWhereGlassStandsBeforeWaterIsWatersCover() {
        float[] scene = {0.2f, 0.3f, 0.4f, 1f};
        float[] water = {0.1f, 0.2f, 0.8f, 0.7f};
        float[][] front = {{0.9f, 0.1f, 0.1f, 0.4f}};
        assertEquals(0.7f, twoSided(scene, new float[0][], water, front)[ALPHA], 0f);
        assertNotEquals(0.7f, inOrder(scene, new float[0][], water, front)[ALPHA]);
    }
}

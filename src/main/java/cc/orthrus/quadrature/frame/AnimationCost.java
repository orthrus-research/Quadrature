package cc.orthrus.quadrature.frame;

import cc.orthrus.quadrature.Quadrature;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureMap;

/**
 * A diagnostic: {@code -Dquadrature.textures.measure=true} times each tick of the block atlas's animated textures on
 * the render thread, the uploads it asks of the driver included, and logs the mean, median and longest of each 200.
 */
public final class AnimationCost {

    public static final boolean ON = Boolean.getBoolean("quadrature.textures.measure");

    private static final long[] TICKS = new long[200];
    private static int count;
    private static long began;

    private AnimationCost() {
    }

    public static void begin() {
        began = System.nanoTime();
    }

    public static void end(TextureMap atlas) {
        if (atlas != Minecraft.getMinecraft().getTextureMapBlocks()) {
            return;
        }
        TICKS[count++] = System.nanoTime() - began;
        if (count < TICKS.length) {
            return;
        }
        count = 0;
        long sum = 0;
        for (long tick : TICKS) {
            sum += tick;
        }
        Arrays.sort(TICKS);
        Quadrature.LOGGER.info("Animated textures, ms a tick over {} ticks: mean {}, median {}, longest {}", TICKS.length,
            sum / TICKS.length / 1e6, TICKS[TICKS.length / 2] / 1e6, TICKS[TICKS.length - 1] / 1e6);
    }
}

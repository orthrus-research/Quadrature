package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.core.terrain.CoverageMap;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;

import java.nio.ShortBuffer;

/**
 * Near terrain's coverage map as the distant draw reads it: two shorts a chunk column, the column's
 * state and the lowest cube of its surface band, in a small texture written again whenever the map's
 * generation moves. After those rows come the map's settled cubes ({@link CoverageMap#settledCubes}), as
 * many rows again for each word of 32 cubes, a word's low half in the first short. A fragment looks its
 * column and its cube up and gives way where near terrain holds the place ({@link CoverageMap#held}): over
 * a column whose surface is meshed, under a known surface band from an eye under the ground, except in the
 * box's outermost cubes where that band lies over the box, and in a settled cube.
 *
 * <p>Client thread only.
 */
final class DistantCover {

    private int texture;
    private int side;
    private int words;
    private long generation = Long.MIN_VALUE;
    private long firstBlockX;
    private long firstBlockZ;
    private long lowestBlockY;
    private ShortBuffer texels;
    private float originY;
    private float eyeLimit;
    private float lowestY;
    private float highestY;
    private long highestBlockY;

    /**
     * What the draw needs to read heights: the view's origin, from which the draw's heights are measured,
     * in blocks, and the height a band has to lie above for what is under it to be held
     * ({@link CoverageMap#eyeLimit}). Once a pass, after {@link #update} and before the draw.
     */
    void heights(double originY, double eyeLimit) {
        this.originY = (float) originY;
        // Past any world's height where it is infinite: a shader need not take an infinite uniform.
        this.eyeLimit = (float) Math.min(eyeLimit, 1e9);
        lowestY = (float) (lowestBlockY - originY);
        highestY = (float) (highestBlockY - originY);
    }

    float originY() {
        return originY;
    }

    float eyeLimit() {
        return eyeLimit;
    }

    /** The map's lowest block, from the view's origin. */
    float lowestY() {
        return lowestY;
    }

    /** The first block over the map's box, from the view's origin. */
    float highestY() {
        return highestY;
    }

    /**
     * Follows the map: makes the texture for its size and writes it if it has changed.
     *
     * @return whether there is a map to read; false leaves the box rule in force
     */
    boolean update(CoverageMap map) {
        if (map == null || map.side() <= 0) {
            side = 0;
            return false;
        }
        if (map.side() != side || map.settledWords() != words || texture == 0) {
            if (texture != 0) {
                GL11.glDeleteTextures(texture);
            }
            side = map.side();
            words = map.settledWords();
            texture = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
            GL45.glTextureStorage2D(texture, 1, GL30.GL_RG16I, side, side * (1 + words));
            GL45.glTextureParameteri(texture, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL45.glTextureParameteri(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            texels = java.nio.ByteBuffer.allocateDirect(side * side * (1 + words) * 4)
                .order(java.nio.ByteOrder.nativeOrder()).asShortBuffer();
            generation = Long.MIN_VALUE;
        }
        // The map's first column is its box's lowest x and z: the origin cube less its reach.
        firstBlockX = (map.originCubeX() - (side - 1) / 2) * 16L;
        firstBlockZ = (map.originCubeZ() - (side - 1) / 2) * 16L;
        lowestBlockY = map.lowestCubeY() * 16L;
        highestBlockY = map.aboveBlockY();
        if (map.generation() != generation) {
            generation = map.generation();
            texels.clear();
            byte[] states = map.states();
            int[] floors = map.floors();
            for (int i = 0; i < side * side; i++) {
                int floor = floors[i];
                texels.put(states[i]);
                // A band beyond a short's reach is past any world's height: none.
                texels.put(floor == CoverageMap.NONE || floor < Short.MIN_VALUE + 1 || floor > Short.MAX_VALUE
                    ? Short.MIN_VALUE : (short) floor);
            }
            int[] settled = map.settledCubes();
            for (int i = 0; i < side * side * words; i++) {
                texels.put((short) settled[i]);
                texels.put((short) (settled[i] >>> 16));
            }
            texels.flip();
            // Rows of four bytes a texel: no padding between them at the default alignment.
            GL45.glTextureSubImage2D(texture, 0, 0, 0, side, side * (1 + words), GL30.GL_RG_INTEGER, GL11.GL_SHORT, texels);
        }
        return true;
    }

    int texture() {
        return texture;
    }

    /** Columns along a side of the map, or 0 when there is none. */
    int side() {
        return side;
    }

    /** The block at the map's lowest x. */
    long firstBlockX() {
        return firstBlockX;
    }

    long firstBlockZ() {
        return firstBlockZ;
    }
}

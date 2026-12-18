package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.core.terrain.CoverageMap;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;

import java.nio.ShortBuffer;

/**
 * Near terrain's coverage map as the distant draw reads it: two shorts a chunk column, the column's
 * state and the lowest cube of its surface band, in a small texture written again whenever the map's
 * generation moves. A fragment looks its column up and gives way where near terrain holds the place
 * ({@link CoverageMap#held}): over a column whose surface is meshed, and under a known surface band from
 * an eye under the ground.
 *
 * <p>Client thread only.
 */
final class DistantCover {

    private int texture;
    private int side;
    private long generation = Long.MIN_VALUE;
    private long firstBlockX;
    private long firstBlockZ;
    private ShortBuffer texels;
    private float originY;
    private float eyeY;
    private boolean underground;

    /**
     * What the draw needs to read a band's floor: the view's origin, from which the draw's heights are
     * measured, and the eye, in blocks, and whether the eye lies under the ground of its own column
     * ({@link CoverageMap#underground}), without which nothing under a band is held. Once a pass, before
     * the draw.
     */
    void heights(double originY, double eyeY, boolean underground) {
        this.originY = (float) originY;
        this.eyeY = (float) eyeY;
        this.underground = underground;
    }

    float originY() {
        return originY;
    }

    float eyeY() {
        return eyeY;
    }

    boolean underground() {
        return underground;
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
        if (map.side() != side || texture == 0) {
            if (texture != 0) {
                GL11.glDeleteTextures(texture);
            }
            side = map.side();
            texture = GL45.glCreateTextures(GL11.GL_TEXTURE_2D);
            GL45.glTextureStorage2D(texture, 1, GL30.GL_RG16I, side, side);
            GL45.glTextureParameteri(texture, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL45.glTextureParameteri(texture, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            texels = java.nio.ByteBuffer.allocateDirect(side * side * 4).order(java.nio.ByteOrder.nativeOrder()).asShortBuffer();
            generation = Long.MIN_VALUE;
        }
        // The map's first column is its box's lowest x and z: the origin cube less its reach.
        firstBlockX = (map.originCubeX() - (side - 1) / 2) * 16L;
        firstBlockZ = (map.originCubeZ() - (side - 1) / 2) * 16L;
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
            texels.flip();
            // Rows of four bytes a texel: no padding between them at the default alignment.
            GL45.glTextureSubImage2D(texture, 0, 0, 0, side, side, GL30.GL_RG_INTEGER, GL11.GL_SHORT, texels);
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

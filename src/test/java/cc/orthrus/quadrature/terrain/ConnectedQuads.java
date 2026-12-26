package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.Variation;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;

/** Sprites and quads for the tests of connected terrain, in an atlas of 1024 by 1024. */
final class ConnectedQuads {

    /** The corners of a cell's south face as its picture lies: top left, bottom left, bottom right, top right. */
    static final float[][] SOUTH = {{0, 1, 1, 0, 0}, {0, 0, 1, 0, 1}, {1, 0, 1, 1, 1}, {1, 1, 1, 1, 0}};

    private ConnectedQuads() {
    }

    static final class Sprite extends TextureAtlasSprite {
        Sprite(String name, int x, int y) {
            super(name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(1024, 1024, x, y, false);
        }
    }

    /** A connected texture whose tiles lie in a row of the atlas for each entry. */
    static ConnectedTexture texture(ConnectedEntry... entries) {
        TextureAtlasSprite[][] tiles = new TextureAtlasSprite[entries.length][];
        for (int entry = 0; entry < entries.length; entry++) {
            tiles[entry] = new TextureAtlasSprite[entries[entry].tileCount()];
            for (int tile = 0; tile < tiles[entry].length; tile++) {
                tiles[entry][tile] = new Sprite("tile" + entry + "/" + tile, 16 * tile, 16 + 16 * entry);
            }
        }
        return new ConnectedTexture(List.of(entries), tiles);
    }

    static ConnectedEntry entry() {
        return new ConnectedEntry(new Pixels[0], Join.ALL, Variation.ONE, Match.same(null, List.of()), ConnectedEntry.Covered.BREAK, null);
    }

    /** Each corner is x, y, z and then u and v as fractions of the sprite. */
    static BakedQuad quad(TextureAtlasSprite sprite, EnumFacing side, float[]... corners) {
        return new BakedQuad(vertices(sprite, corners), 3, side, sprite, true, DefaultVertexFormats.ITEM);
    }

    static int[] vertices(TextureAtlasSprite sprite, float[]... corners) {
        int[] data = new int[28];
        for (int i = 0; i < 4; i++) {
            float[] corner = corners[i];
            for (int axis = 0; axis < 3; axis++) {
                data[i * 7 + axis] = Float.floatToRawIntBits(corner[axis]);
            }
            data[i * 7 + 3] = -1;
            // The game draws a model's coordinates a thousandth of the picture in.
            data[i * 7 + 4] = Float.floatToRawIntBits(sprite.getInterpolatedU(16 * (corner[3] * 0.998 + 0.001)));
            data[i * 7 + 5] = Float.floatToRawIntBits(sprite.getInterpolatedV(16 * (corner[4] * 0.998 + 0.001)));
        }
        return data;
    }
}

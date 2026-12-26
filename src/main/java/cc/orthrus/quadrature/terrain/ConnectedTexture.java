package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.Cell;
import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.FarPicture;
import cc.orthrus.quadrature.core.connected.Joining;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * A connected texture in the atlas.
 *
 * @param entries its section's usable entries, without their pixels
 * @param tiles   for each entry, the sprites of its tiles, in the order of {@link ConnectedEntry#tiles}
 * @param offsets for each entry, how many tiles the entries before it have, and after the last how many all have
 * @param far     for each entry, the picture distant terrain colors by, or null where it keeps the plain texture
 */
record ConnectedTexture(List<ConnectedEntry> entries, TextureAtlasSprite[][] tiles, int[] offsets, FarPicture[] far) {

    ConnectedTexture(List<ConnectedEntry> entries, TextureAtlasSprite[][] tiles) {
        this(entries, tiles, new FarPicture[tiles.length]);
    }

    ConnectedTexture(List<ConnectedEntry> entries, TextureAtlasSprite[][] tiles, FarPicture[] far) {
        this(entries, tiles, offsets(tiles), far);
    }

    /** The picture of the first entry usable for a block of no particular place, or null for the plain texture. */
    FarPicture far(Cell own, Predicate<String> declared) {
        for (int entry = 0; entry < far.length; entry++) {
            if (Joining.usable(entries.get(entry), own, declared)) {
                return far[entry];
            }
        }
        return null;
    }

    private static int[] offsets(TextureAtlasSprite[][] tiles) {
        int[] offsets = new int[tiles.length + 1];
        for (int entry = 0; entry < tiles.length; entry++) {
            offsets[entry + 1] = offsets[entry] + tiles[entry].length;
        }
        return offsets;
    }

    /** Where an entry's tile lies among all the texture's. */
    int place(int entry, int tile) {
        return offsets[entry] + tile;
    }

    /** How many tiles the texture's entries have together. */
    int tileCount() {
        return offsets[tiles.length];
    }
}

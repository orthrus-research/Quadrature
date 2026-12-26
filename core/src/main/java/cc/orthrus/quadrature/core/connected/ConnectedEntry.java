package cc.orthrus.quadrature.core.connected;

import java.util.List;

/**
 * One usable entry of a texture's {@code quadrature:connected} section, its tiles composed.
 *
 * @param tiles        for each picture in turn the tiles of {@code join}, in the order of {@link Join#tileCase}, or none
 *                     once they are handed on
 * @param join         which neighbors are read
 * @param variation    which picture a face shows
 * @param with         which neighbors join
 * @param covered      whether a neighbor whose own face is covered joins all the same
 * @param on           the blocks the entry applies to, or null for every block showing the texture
 */
public record ConnectedEntry(Pixels[] tiles, Join join, Variation variation, Match with, Covered covered, List<BlockEntry> on) {

    /** A section's {@code covered}. */
    public enum Covered {
        /** A covered neighbor does not join. */
        BREAK,
        /** A covered neighbor joins. */
        JOIN,
        /** A covered neighbor does not join when the block covering it is one {@code with} matches. */
        FOLD
    }

    /** Whether a tile holds more than one frame. */
    public boolean animated() {
        return tiles[0].height() > tiles[0].width();
    }

    /** The same entry without its pixels, to be kept once the tiles are in the atlas. */
    public ConnectedEntry withoutTiles() {
        return new ConnectedEntry(new Pixels[0], join, variation, with, covered, on);
    }

    /** How many tiles the entry has, composed or not. */
    public int tileCount() {
        return variation.pictures() * join.tiles();
    }

    public boolean admits(Cell cell) {
        if (on == null) {
            return true;
        }
        for (BlockEntry entry : on) {
            if (entry.admits(cell)) {
                return true;
            }
        }
        return false;
    }

    /** The entry a face of this block uses: the first that admits it, or null for the plain texture. */
    public static ConnectedEntry first(List<ConnectedEntry> entries, Cell cell) {
        for (ConnectedEntry entry : entries) {
            if (entry.admits(cell)) {
                return entry;
            }
        }
        return null;
    }
}

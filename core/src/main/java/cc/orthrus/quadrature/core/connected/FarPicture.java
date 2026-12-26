package cc.orthrus.quadrature.core.connected;

import cc.orthrus.quadrature.core.lod.MaterialTable;

/**
 * The picture a connected texture's entry shows from where its frames are too small to see: that of a face joined on
 * every side its join reads, and, of an entry with several pictures, their mean as often as each shows. Square, of the
 * entry's tile size.
 *
 * @param stored the pictures mixed by their stored values, as a flat color is the mean of one
 * @param afar   {@code 0xRRGGBB}, the color of what has clear parts, seen from afar: that of each picture alone, a
 *               clear texel counting as black, and of several the mean of their light
 */
public record FarPicture(Pixels stored, int afar) {

    /**
     * The picture of composed tiles, or null for an entry that never joins.
     *
     * @param tiles the entry's tiles, as {@link ConnectedEntry#tiles} holds them
     * @param frame the frame to take from a tile that holds several, one below another
     */
    public static FarPicture of(Pixels[] tiles, Join join, Variation variation, int frame) {
        if (join == Join.NONE) {
            return null;
        }
        int place = join.place(TileCases.of(255));
        int side = tiles[0].width();
        int[][] pictures = new int[variation.pictures()][side * side];
        int[] weights = new int[pictures.length];
        int[] afar = new int[pictures.length];
        for (int picture = 0; picture < pictures.length; picture++) {
            System.arraycopy(tiles[picture * join.tiles() + place].data(), frame * side * side, pictures[picture], 0,
                side * side);
            weights[picture] = variation.weight(picture);
            // Before any mixing: a texel clear in one picture and not in another is black as often as it shows clear.
            afar[picture] = MaterialTable.seenFromAfar(pictures[picture]);
        }
        return new FarPicture(new Pixels(side, side, MaterialTable.mix(pictures, weights)),
            MaterialTable.meanInLight(afar, weights));
    }
}

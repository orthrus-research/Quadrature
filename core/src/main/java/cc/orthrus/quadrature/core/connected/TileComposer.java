package cc.orthrus.quadrature.core.connected;

import java.util.List;

/**
 * Composes the tiles of a connected texture, all 47 in the order of {@link TileCases} or those a {@link Join} has. A tile of an animated texture
 * holds its frames one below another, as the images do. One call takes one set of images; a texture with companion
 * images calls it once for each set, and gets the same case in the same place every time.
 */
public final class TileComposer {

    private TileComposer() {
    }

    /**
     * The tiles of a layout's art, one image for each of its sources in their order. Every source holds its grid of
     * square tiles {@code size} pixels wide, either once, held for every frame, or once for each frame.
     *
     * @param size   the tile size, even, since tiles are cut in halves
     * @param frames the number of frames of each tile composed
     * @throws IllegalArgumentException naming the source whose image does not fit
     */
    public static Pixels[] compose(ArtLayout layout, int size, int frames, List<Pixels> images) {
        return compose(layout, size, frames, images, Join.ALL);
    }

    /** As above, composing only the tiles a {@code join} has, in the order of {@link Join#tileCase}. */
    public static Pixels[] compose(ArtLayout layout, int size, int frames, List<Pixels> images, Join join) {
        List<ArtLayout.Source> sources = layout.sources();
        if (images.size() != sources.size()) {
            throw new IllegalArgumentException(
                "The layout takes " + sources.size() + " images, not " + images.size());
        }
        if (size < 2 || size % 2 != 0 || frames < 1) {
            throw new IllegalArgumentException(
                "A tile of " + size + " pixels and " + frames + " frames: the size must be even and at least 2");
        }
        for (int i = 0; i < sources.size(); i++) {
            ArtLayout.Source source = sources.get(i);
            Pixels image = images.get(i);
            long held = (long) source.rows() * size;
            if (image.width() != (long) source.columns() * size
                || image.height() != held && image.height() != held * frames) {
                throw new IllegalArgumentException("Source " + source.name() + " is " + image.width() + " x "
                    + image.height() + ", and must be " + source.columns() + " x " + source.rows() + " tiles of "
                    + size + " pixels, for 1 frame or " + frames);
            }
        }
        int half = size / 2;
        Pixels[] tiles = new Pixels[join.tiles()];
        for (int place = 0; place < tiles.length; place++) {
            int tileCase = join.tileCase(place);
            int[] tile = new int[size * size * frames];
            for (int frame = 0; frame < frames; frame++) {
                for (int quarter = 0; quarter < 4; quarter++) {
                    ArtLayout.Quarter from = layout.quarter(tileCase, quarter);
                    int to = frame * size * size + (quarter >> 1) * half * size + (quarter & 1) * half;
                    draw(tile, to, size, from.base(), images, sources, frame, false);
                    if (from.over() != null) {
                        draw(tile, to, size, from.over(), images, sources, frame, true);
                    }
                }
            }
            tiles[place] = new Pixels(size, size * frames, tile);
        }
        return tiles;
    }

    private static void draw(int[] tile, int to, int size, ArtLayout.Piece piece, List<Pixels> images,
        List<ArtLayout.Source> sources, int frame, boolean over) {
        Pixels image = images.get(piece.source());
        int sheet = sources.get(piece.source()).rows() * size;
        int half = size / 2;
        int top = (image.height() == sheet ? 0 : frame * sheet) + piece.row() * half;
        for (int y = 0; y < half; y++) {
            int from = (top + y) * image.width() + piece.column() * half;
            if (!over) {
                System.arraycopy(image.data(), from, tile, to + y * size, half);
                continue;
            }
            for (int x = 0; x < half; x++) {
                tile[to + y * size + x] = over(image.data()[from + x], tile[to + y * size + x]);
            }
        }
    }

    /** One pixel drawn source-over another, both ARGB with straight alpha, each channel rounded to nearest. */
    static int over(int source, int under) {
        int alpha = source >>> 24;
        if (alpha == 255) {
            return source;
        }
        if (alpha == 0) {
            return under;
        }
        // Weights in 255ths of 255ths: what shows of each pixel.
        int top = alpha * 255;
        int bottom = (under >>> 24) * (255 - alpha);
        int total = top + bottom;
        int result = (total + 127) / 255 << 24;
        for (int shift = 0; shift < 24; shift += 8) {
            result |= ((source >>> shift & 255) * top + (under >>> shift & 255) * bottom + total / 2) / total << shift;
        }
        return result;
    }

    /**
     * The tiles of a texture whose outer {@code width} pixels are its frame: where a side joins, its frame is
     * replaced by the mirror image of the {@code width} rows or columns inside it. Where two sides join and the
     * corner between them does not, the corner square keeps the texture's own pixels, which mark the inner corner.
     * Each frame of an animation is treated alone.
     *
     * @param plain the texture, its frames one below another
     * @throws IllegalArgumentException if a frame is not square, or the width is not at least 1 and at most a third of
     *                                  the texture's
     */
    public static Pixels[] border(Pixels plain, int width) {
        return border(plain, width, Join.ALL);
    }

    /** As above, composing only the tiles a {@code join} has, in the order of {@link Join#tileCase}. */
    public static Pixels[] border(Pixels plain, int width, Join join) {
        int size = plain.width();
        if (plain.height() % size != 0) {
            throw new IllegalArgumentException(
                "A bordered texture's frames must be square, not " + plain.width() + " x " + plain.height());
        }
        if (width < 1 || width > size / 3) {
            throw new IllegalArgumentException("A border of " + width + " pixels does not fit a texture of " + size
                + ": it must be at least 1 and at most a third of it");
        }
        Pixels[] tiles = new Pixels[join.tiles()];
        for (int place = 0; place < tiles.length; place++) {
            int mask = TileCases.mask(join.tileCase(place));
            int[] tile = new int[plain.data().length];
            for (int row = 0; row < plain.height(); row++) {
                int y = row % size;
                for (int x = 0; x < size; x++) {
                    // Each direction: -1 or 1 inside the frame on that side, 0 between the frames.
                    int dx = x < width ? -1 : x >= size - width ? 1 : 0;
                    int dy = y < width ? -1 : y >= size - width ? 1 : 0;
                    boolean across = dx != 0 && (mask & (dx < 0 ? TileCases.LEFT : TileCases.RIGHT)) != 0;
                    boolean down = dy != 0 && (mask & (dy < 0 ? TileCases.TOP : TileCases.BOTTOM)) != 0;
                    int fromX = across ? mirrored(x, dx, width, size) : x;
                    int fromY = down ? mirrored(y, dy, width, size) : y;
                    if (across && down) {
                        int corner = dy < 0
                            ? (dx < 0 ? TileCases.TOP_LEFT : TileCases.TOP_RIGHT)
                            : (dx < 0 ? TileCases.BOTTOM_LEFT : TileCases.BOTTOM_RIGHT);
                        if ((mask & corner) == 0) {
                            fromX = x;
                            fromY = y;
                        }
                    }
                    tile[row * size + x] = plain.at(fromX, row - y + fromY);
                }
            }
            tiles[place] = new Pixels(size, plain.height(), tile);
        }
        return tiles;
    }

    /** The column or row mirrored about the inner edge of the frame on a side. */
    private static int mirrored(int at, int direction, int width, int size) {
        return direction < 0 ? 2 * width - 1 - at : 2 * (size - width) - 1 - at;
    }
}

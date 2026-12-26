package cc.orthrus.quadrature.core.connected;

/**
 * How the tiles of one picture of an entry lie in one square picture, in their order: as few to a row as keep it
 * square, so 47 lie seven to a row with two cells unused. Square, because
 * the game's atlas turns the place of a sprite that is not and still writes it unturned, over its neighbors.
 *
 * <p>A cell is the tile's size rounded up to a whole pixel of the last mipmap, as the atlas places a sprite of its
 * own, so on every level a tile begins on a whole pixel and shares none with the tile beside it.
 *
 * @param tile   a tile's width and height
 * @param levels how many mipmaps there are below the picture itself
 * @param count  how many tiles it holds
 */
public record TileSheet(int tile, int levels, int count) {

    /** How many tiles lie in a row, and how many rows there are. */
    int columns() {
        int columns = 1;
        while (columns * columns < count) {
            columns++;
        }
        return columns;
    }

    public int cell() {
        int step = 1 << levels;
        return tile + step - 1 & -step;
    }

    /** The picture's width and height. */
    public int width() {
        return columns() * cell();
    }

    public int x(int place) {
        return place % columns() * cell();
    }

    public int y(int place) {
        return place / columns() * cell();
    }

    /** An empty picture of a level. */
    public int[] picture(int level) {
        return new int[(width() >> level) * (width() >> level)];
    }

    /** Puts a tile's pixels of a level, from {@code from} on, in its place in the level's picture. */
    public void put(int place, int level, int[] pixels, int from, int[] picture) {
        int size = tile >> level;
        for (int row = 0; row < size; row++) {
            System.arraycopy(pixels, from + row * size, picture, at(place, level, row), size);
        }
    }

    /** A tile's pixels out of a level's picture. */
    public int[] take(int place, int level, int[] picture) {
        int size = tile >> level;
        int[] pixels = new int[size * size];
        for (int row = 0; row < size; row++) {
            System.arraycopy(picture, at(place, level, row), pixels, row * size, size);
        }
        return pixels;
    }

    private int at(int place, int level, int row) {
        return ((y(place) >> level) + row) * (width() >> level) + (x(place) >> level);
    }
}

package cc.orthrus.quadrature.core.connected;

import java.util.List;

/**
 * Where the art of a connected texture lies: which source image, and which part of it, supplies each quarter of
 * each case's tile, and what is drawn over it. A layout names its sources and holds no image, so one layout serves
 * every set of images drawn the same way.
 *
 * <p>Quarters are numbered 0 top left, 1 top right, 2 bottom left and 3 bottom right. A source is a grid of tiles,
 * and a place in it is given in half tiles, so it does not depend on the textures' size.
 */
public final class ArtLayout {

    /** A source image and its size in tiles. */
    public record Source(String name, int columns, int rows) {
        public Source {
            if (columns < 1 || rows < 1) {
                throw new IllegalArgumentException(
                    "Source " + name + " must be at least 1 x 1 tiles, not " + columns + " x " + rows);
            }
        }
    }

    /** A quarter of a tile's size in a source: {@code column} and {@code row} count half tiles from its top left. */
    public record Piece(int source, int column, int row) {

        /** The quarter of a whole tile that stays in its own place: how a layout takes a whole tile. */
        public static Piece ofTile(int source, int tileColumn, int tileRow, int quarter) {
            return new Piece(source, 2 * tileColumn + (quarter & 1), 2 * tileRow + (quarter >> 1));
        }
    }

    /** A quarter of a tile: a piece, and a second drawn source-over it, or null where there is none. */
    public record Quarter(Piece base, Piece over) {
        public Quarter(Piece base) {
            this(base, null);
        }
    }

    /** What a layout puts in each quarter of each case. */
    @FunctionalInterface
    public interface Rule {
        Quarter quarter(int tileCase, int quarter);
    }

    private static final ArtLayout COMPACT_SHEET = compact();
    private static final ArtLayout FRAME_STRIP = strip();

    private final List<Source> sources;
    private final Quarter[] quarters = new Quarter[TileCases.COUNT * 4];

    /** A layout over the sources, asking the rule once for every quarter; a piece outside its source is refused. */
    public ArtLayout(List<Source> sources, Rule rule) {
        this.sources = List.copyOf(sources);
        for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
            for (int quarter = 0; quarter < 4; quarter++) {
                Quarter from = rule.quarter(tileCase, quarter);
                check(tileCase, from.base());
                if (from.over() != null) {
                    check(tileCase, from.over());
                }
                quarters[tileCase * 4 + quarter] = from;
            }
        }
    }

    private void check(int tileCase, Piece piece) {
        if (piece.source() < 0 || piece.source() >= sources.size()) {
            throw new IllegalArgumentException("Case " + tileCase + " takes from source " + piece.source()
                + ", and the layout has " + sources.size());
        }
        Source source = sources.get(piece.source());
        if (piece.column() < 0 || piece.column() >= 2 * source.columns()
            || piece.row() < 0 || piece.row() >= 2 * source.rows()) {
            throw new IllegalArgumentException("Case " + tileCase + " takes half tile (" + piece.column() + ", "
                + piece.row() + "), outside source " + source.name());
        }
    }

    public List<Source> sources() {
        return sources;
    }

    public Quarter quarter(int tileCase, int quarter) {
        return quarters[tileCase * 4 + quarter];
    }

    /**
     * Frame over fill, the layout of {@code quadrature:connected}: a fill of one tile, source 0, and a strip of
     * four frame cells, source 1: the whole frame of a lone block, the left and right edges, the top and bottom
     * edges, and the marks of the four inner corners. Each quarter is the fill with one cell's quarter drawn over
     * it: the first where neither side beside it joins, the second where only the side above or below does, the
     * third where only the side to the left or right does, and the fourth where both do and the corner between them
     * does not. Where all three join it is the fill alone.
     */
    public static ArtLayout frameStrip() {
        return FRAME_STRIP;
    }

    /**
     * The compact sheet of the older {@code ctm} textures: the plain texture, source 0, and a sheet of 2 x 2 tiles,
     * source 1. It holds what {@link #frameStrip} does, with the fill top left and the last three cells top right,
     * bottom left and bottom right, and the plain texture standing for the first cell. Its cells are finished
     * pictures, fill and frame together, so a quarter is replaced, never drawn over: for opaque art the two are
     * the same, and for art with holes only replacing keeps them.
     */
    public static ArtLayout compactSheet() {
        return COMPACT_SHEET;
    }

    /** The frame cell a quarter of a case takes, 0 to 3, or -1 where it shows the fill alone. */
    private static int cell(int tileCase, int quarter) {
        int mask = TileCases.mask(tileCase);
        boolean right = (quarter & 1) != 0;
        boolean lower = quarter >> 1 != 0;
        boolean beside = (mask & (right ? TileCases.RIGHT : TileCases.LEFT)) != 0;
        boolean along = (mask & (lower ? TileCases.BOTTOM : TileCases.TOP)) != 0;
        if (!beside) {
            return along ? 1 : 0;
        }
        if (!along) {
            return 2;
        }
        int corner = right
            ? (lower ? TileCases.BOTTOM_RIGHT : TileCases.TOP_RIGHT)
            : (lower ? TileCases.BOTTOM_LEFT : TileCases.TOP_LEFT);
        return (mask & corner) != 0 ? -1 : 3;
    }

    private static ArtLayout strip() {
        return new ArtLayout(List.of(new Source("fill", 1, 1), new Source("frame", 4, 1)), (tileCase, quarter) -> {
            int cell = cell(tileCase, quarter);
            return new Quarter(Piece.ofTile(0, 0, 0, quarter), cell < 0 ? null : Piece.ofTile(1, cell, 0, quarter));
        });
    }

    private static ArtLayout compact() {
        return new ArtLayout(List.of(new Source("plain", 1, 1), new Source("sheet", 2, 2)), (tileCase, quarter) -> {
            int cell = cell(tileCase, quarter);
            if (cell == 0) {
                return new Quarter(Piece.ofTile(0, 0, 0, quarter));
            }
            // The fill, then cells two to four, in reading order.
            int place = Math.max(cell, 0);
            return new Quarter(Piece.ofTile(1, place & 1, place >> 1, quarter));
        });
    }
}

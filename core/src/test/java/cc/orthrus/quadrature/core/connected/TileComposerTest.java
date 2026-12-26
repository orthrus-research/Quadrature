package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class TileComposerTest {

    /** An image drawn as rows of characters, a pixel each. */
    private static Pixels image(String... rows) {
        int width = rows[0].length();
        int[] data = new int[width * rows.length];
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < width; x++) {
                data[y * width + x] = rows[y].charAt(x);
            }
        }
        return new Pixels(width, rows.length, data);
    }

    private static void assertImage(Pixels actual, String... rows) {
        assertArrayEquals(image(rows).data(), actual.data(), () -> draw(actual));
    }

    private static String draw(Pixels image) {
        StringBuilder drawn = new StringBuilder("got");
        for (int y = 0; y < image.height(); y++) {
            drawn.append('\n');
            for (int x = 0; x < image.width(); x++) {
                drawn.append((char) image.at(x, y));
            }
        }
        return drawn.toString();
    }

    private static final Pixels PLAIN = image(
        "abcd",
        "efgh",
        "ijkl",
        "mnop");
    /** Digits: the open tile. Capitals: left and right edges, then top and bottom edges. Signs: corner marks. */
    private static final Pixels SHEET = image(
        "0123ABCD",
        "4567EFGH",
        "8901IJKL",
        "2345MNOP",
        "QRST!\"#$",
        "UVWX%&'(",
        "YZqr)*+,",
        "stuv-./:");

    private static Pixels compact(int mask) {
        return TileComposer.compose(ArtLayout.compactSheet(), 4, 1, List.of(PLAIN, SHEET))[TileCases.of(mask)];
    }

    @Test
    void aLoneFaceIsThePlainTextureAndAFullyJoinedOneTheOpenTile() {
        assertImage(compact(0), "abcd", "efgh", "ijkl", "mnop");
        assertImage(compact(255), "0123", "4567", "8901", "2345");
    }

    @Test
    void joinsUpAndDownTakeTheLeftAndRightEdges() {
        assertImage(compact(TileCases.TOP | TileCases.BOTTOM), "ABCD", "EFGH", "IJKL", "MNOP");
    }

    @Test
    void joinsLeftAndRightTakeTheTopAndBottomEdges() {
        assertImage(compact(TileCases.LEFT | TileCases.RIGHT), "QRST", "UVWX", "YZqr", "stuv");
    }

    @Test
    void allFourSidesWithoutCornersTakeTheCornerMarks() {
        assertImage(compact(TileCases.LEFT | TileCases.RIGHT | TileCases.TOP | TileCases.BOTTOM),
            "!\"#$", "%&'(", ")*+,", "-./:");
    }

    @Test
    void eachQuarterIsChosenByItsOwnTwoSidesAndCorner() {
        // Right and bottom join, with the corner between them: each quarter is a different case.
        assertImage(compact(TileCases.RIGHT | TileCases.BOTTOM | TileCases.BOTTOM_RIGHT),
            "abST",
            "efWX",
            "IJ01",
            "MN45");
    }

    @Test
    void aLayoutCanTakeWholeTilesFromOneSheet() {
        ArtLayout strip = new ArtLayout(List.of(new ArtLayout.Source("tiles", 47, 1)),
            (tileCase, quarter) -> new ArtLayout.Quarter(ArtLayout.Piece.ofTile(0, tileCase, 0, quarter)));
        int[] data = new int[47 * 2 * 2];
        for (int y = 0; y < 2; y++) {
            for (int x = 0; x < 94; x++) {
                data[y * 94 + x] = y * 1000 + x;
            }
        }
        Pixels[] tiles = TileComposer.compose(strip, 2, 1, List.of(new Pixels(94, 2, data)));
        for (int i = 0; i < 47; i++) {
            assertArrayEquals(new int[] {2 * i, 2 * i + 1, 1000 + 2 * i, 1001 + 2 * i}, tiles[i].data(), "case " + i);
        }
    }

    @Test
    void aPieceMayComeFromAnotherPlaceInATile() {
        ArtLayout corner = new ArtLayout(List.of(new ArtLayout.Source("art", 1, 1)),
            (tileCase, quarter) -> new ArtLayout.Quarter(new ArtLayout.Piece(0, 1, 1)));
        assertImage(TileComposer.compose(corner, 4, 1, List.of(PLAIN))[0], "klkl", "opop", "klkl", "opop");
    }

    private static void assertRefused(String expected, Runnable action) {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, action::run);
        assertTrue(refused.getMessage().contains(expected), refused.getMessage());
    }

    private static Pixels blank(int width, int height) {
        return new Pixels(width, height, new int[width * height]);
    }

    @Test
    void imagesOfTheWrongSizeAreRefusedByName() {
        ArtLayout compact = ArtLayout.compactSheet();
        assertRefused("Source sheet", () -> TileComposer.compose(compact, 4, 1, List.of(PLAIN, blank(8, 4))));
        assertRefused("Source sheet", () -> TileComposer.compose(compact, 4, 1, List.of(PLAIN, blank(16, 16))));
        assertRefused("Source plain", () -> TileComposer.compose(compact, 4, 1, List.of(blank(4, 8), SHEET)));
        assertRefused("even", () -> TileComposer.compose(compact, 3, 1, List.of(blank(3, 3), blank(6, 6))));
        assertRefused("even", () -> TileComposer.compose(compact, 1, 1, List.of(blank(1, 1), blank(2, 2))));
        assertRefused("takes 2 images", () -> TileComposer.compose(compact, 4, 1, List.of(PLAIN)));
        assertRefused("cannot hold", () -> new Pixels(4, 4, new int[15]));
    }

    @Test
    void layoutsThatReachOutsideTheirSourcesAreRefused() {
        List<ArtLayout.Source> one = List.of(new ArtLayout.Source("art", 1, 1));
        assertRefused("source 1", () -> new ArtLayout(one, (c, q) -> new ArtLayout.Quarter(new ArtLayout.Piece(1, 0, 0))));
        assertRefused("outside source art", () -> new ArtLayout(one, (c, q) -> new ArtLayout.Quarter(new ArtLayout.Piece(0, 2, 0))));
        assertRefused("outside source art", () -> new ArtLayout(one, (c, q) -> new ArtLayout.Quarter(new ArtLayout.Piece(0, 0, -1))));
        assertRefused("at least 1 x 1", () -> new ArtLayout.Source("none", 0, 1));
    }

    @Test
    void everyLegalSizeComposes() {
        for (int size = 2; size <= 128; size += 2) {
            Pixels[] tiles = TileComposer.compose(ArtLayout.compactSheet(), size, 1,
                List.of(blank(size, size), blank(2 * size, 2 * size)));
            for (Pixels tile : tiles) {
                assertTrue(tile.width() == size && tile.height() == size);
            }
        }
    }

    private static final Pixels FRAMED = image(
        "ABCDE",
        "FGHIJ",
        "KLMNO",
        "PQRST",
        "UVWXY");

    private static Pixels bordered(int width, int mask) {
        return TileComposer.border(FRAMED, width)[TileCases.of(mask)];
    }

    @Test
    void aBorderIsKeptWhereNothingJoins() {
        assertImage(bordered(1, 0), "ABCDE", "FGHIJ", "KLMNO", "PQRST", "UVWXY");
    }

    @Test
    void aJoinedSideTakesThePixelsInsideIt() {
        // The top and bottom frames run on to the left edge.
        assertImage(bordered(1, TileCases.LEFT), "BBCDE", "GGHIJ", "LLMNO", "QQRST", "VVWXY");
        assertImage(bordered(1, TileCases.TOP), "FGHIJ", "FGHIJ", "KLMNO", "PQRST", "UVWXY");
        assertImage(bordered(1, TileCases.RIGHT | TileCases.BOTTOM),
            "ABCDD", "FGHII", "KLMNN", "PQRSS", "PQRSY");
    }

    /** Six pixels, so that a border of two is still a third of it. */
    private static final Pixels WIDE = image(
        "ABCDEF",
        "GHIJKL",
        "MNOPQR",
        "STUVWX",
        "YZabcd",
        "efghij");

    private static Pixels wide(int mask) {
        return TileComposer.border(WIDE, 2)[TileCases.of(mask)];
    }

    @Test
    void aWideBorderMirrorsThePixelsInsideIt() {
        assertImage(wide(TileCases.LEFT), "DCCDEF", "JIIJKL", "POOPQR", "VUUVWX", "baabcd", "hgghij");
        assertImage(wide(TileCases.RIGHT), "ABCDDC", "GHIJJI", "MNOPPO", "STUVVU", "YZabba", "efghhg");
        assertImage(wide(TileCases.TOP), "STUVWX", "MNOPQR", "MNOPQR", "STUVWX", "YZabcd", "efghij");
        assertImage(wide(TileCases.BOTTOM), "ABCDEF", "GHIJKL", "MNOPQR", "STUVWX", "STUVWX", "MNOPQR");
    }

    @Test
    void anOpenCornerKeepsItsSquareAndAJoinedOneIsPaintedOver() {
        int sides = TileCases.LEFT | TileCases.TOP;
        assertImage(bordered(1, sides), "AGHIJ", "GGHIJ", "LLMNO", "QQRST", "VVWXY");
        assertImage(bordered(1, sides | TileCases.TOP_LEFT), "GGHIJ", "GGHIJ", "LLMNO", "QQRST", "VVWXY");
        assertImage(wide(sides), "ABUVWX", "GHOPQR", "POOPQR", "VUUVWX", "baabcd", "hgghij");
        assertImage(bordered(1, 255), "GGHII", "GGHII", "LLMNN", "QQRSS", "QQRSS");
        assertImage(bordered(1, TileCases.LEFT | TileCases.RIGHT | TileCases.TOP | TileCases.BOTTOM),
            "AGHIE", "GGHII", "LLMNN", "QQRSS", "UQRSY");
    }

    @Test
    void eachFrameOfAnAnimationIsBorderedAlone() {
        Pixels two = image("abc", "def", "ghi", "jkl", "mno", "pqr");
        assertImage(TileComposer.border(two, 1)[TileCases.of(TileCases.TOP)], "def", "def", "ghi", "mno", "mno", "pqr");
    }

    @Test
    void aPixelIsDrawnSourceOverWithStraightAlpha() {
        assertEquals(0xff102030, TileComposer.over(0xff102030, 0xffffffff));
        assertEquals(0x80123456, TileComposer.over(0x00ffffff, 0x80123456));
        // Half of white over opaque black, and over nothing.
        assertEquals(0xff808080, TileComposer.over(0x80ffffff, 0xff000000));
        assertEquals(0x80ffffff, TileComposer.over(0x80ffffff, 0x00000000));
        // Alpha 64 over alpha 128: 64 + 128 * 191 / 255 = 160; red is 64 / 159.9 of 255 = 102.
        assertEquals(0xa0660099, TileComposer.over(0x40ff0000, 0x800000ff));
    }

    @Test
    void badBordersAreRefused() {
        assertRefused("does not fit", () -> TileComposer.border(FRAMED, 0));
        assertRefused("does not fit", () -> TileComposer.border(FRAMED, -1));
        assertRefused("does not fit", () -> TileComposer.border(FRAMED, 2));
        assertRefused("does not fit", () -> TileComposer.border(blank(16, 16), 6));
        assertRefused("does not fit", () -> TileComposer.border(blank(16, 16), Integer.MAX_VALUE));
        assertRefused("does not fit", () -> TileComposer.border(blank(2, 2), 1));
        assertRefused("square", () -> TileComposer.border(blank(4, 6), 1));
        TileComposer.border(blank(16, 16), 5);
        TileComposer.border(blank(6, 6), 2);
        TileComposer.border(blank(3, 3), 1);
    }
}

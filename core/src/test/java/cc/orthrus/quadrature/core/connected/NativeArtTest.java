package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Three small textures of the frame-and-fill kind, drawn in code, tile size 4. */
class NativeArtTest {

    private static final int CLEAR = 0;
    private static final int RED = 0xffff0000;
    private static final int BLUE = 0xff0000ff;
    private static final int GREEN = 0xff00ff00;
    private static final int WHITE = 0xffffffff;
    /** Half-clear white. */
    private static final int PANE = 0x80ffffff;

    /** One character a pixel: {@code .} clear, else the color of the letter. */
    private static Pixels draw(String... rows) {
        int[] data = new int[rows[0].length() * rows.length];
        for (int y = 0; y < rows.length; y++) {
            for (int x = 0; x < rows[y].length(); x++) {
                data[y * rows[y].length() + x] = switch (rows[y].charAt(x)) {
                    case 'r' -> RED;
                    case 'b' -> BLUE;
                    case 'g' -> GREEN;
                    case 'w' -> WHITE;
                    case 'p' -> PANE;
                    default -> CLEAR;
                };
            }
        }
        return new Pixels(rows[0].length(), rows.length, data);
    }

    /** The whole frame, the sides, the ends, and the inner corners' marks, in white. */
    private static final Pixels FRAME = draw(
        "wwwww..wwwwww..w",
        "w..ww..w........",
        "w..ww..w........",
        "wwwww..wwwwww..w");

    private static Pixels tile(Pixels fill, Pixels frame, int frames, int mask) {
        return TileComposer.compose(ArtLayout.frameStrip(), 4, frames, List.of(fill, frame))[TileCases.of(mask)];
    }

    private static void assertImage(Pixels expected, Pixels actual) {
        assertEquals(expected.width(), actual.width());
        assertArrayEquals(expected.data(), actual.data());
    }

    @Test
    void oneFrameServesTwoFills() {
        Pixels red = draw("rrrr", "rrrr", "rrrr", "rrrr");
        Pixels blue = draw("bbbb", "bbbb", "bbbb", "bbbb");
        assertImage(draw("wwww", "wrrw", "wrrw", "wwww"), tile(red, FRAME, 1, 0));
        assertImage(draw("wwww", "wbbw", "wbbw", "wwww"), tile(blue, FRAME, 1, 0));
        // Joined to the right: the top and bottom edges run on there, from the third cell.
        assertImage(draw("wwww", "wrrr", "wrrr", "wwww"), tile(red, FRAME, 1, TileCases.RIGHT));
        // Joined below: the sides run on, from the second cell.
        assertImage(draw("wwww", "wrrw", "wrrw", "wrrw"), tile(red, FRAME, 1, TileCases.BOTTOM));
        // Joined right and below with the corner open: that quarter takes the fourth cell's mark.
        int open = TileCases.RIGHT | TileCases.BOTTOM;
        assertImage(draw("wwww", "wrrr", "wrrr", "wrrw"), tile(red, FRAME, 1, open));
        assertImage(draw("wwww", "wrrr", "wrrr", "wrrr"), tile(red, FRAME, 1, open | TileCases.BOTTOM_RIGHT));
        assertImage(red, tile(red, FRAME, 1, 255));
    }

    @Test
    void aTranslucentFrameOverACutoutFill() {
        Pixels fill = draw("g...", ".g..", "..g.", "...g");
        Pixels frame = draw(
            "pppp............",
            "p..p............",
            "p..p............",
            "pppp............");
        Pixels lone = tile(fill, frame, 1, 0);
        // Over an opaque pixel the pane lightens it and stays opaque; over a hole it is the pane itself.
        assertEquals(0xff80ff80, lone.at(0, 0));
        assertEquals(PANE, lone.at(1, 0));
        assertEquals(GREEN, lone.at(1, 1));
        assertEquals(CLEAR, lone.at(2, 1));
        // Where nothing is drawn over it, the fill's holes stay.
        assertImage(fill, tile(fill, frame, 1, 255));
    }

    @Test
    void anAnimatedFillUnderAHeldFrame() {
        Pixels fill = draw("rrrr", "rrrr", "rrrr", "rrrr", "bbbb", "bbbb", "bbbb", "bbbb");
        assertImage(draw("wwww", "wrrw", "wrrw", "wwww", "wwww", "wbbw", "wbbw", "wwww"), tile(fill, FRAME, 2, 0));
        assertImage(fill, tile(fill, FRAME, 2, 255));
    }
}

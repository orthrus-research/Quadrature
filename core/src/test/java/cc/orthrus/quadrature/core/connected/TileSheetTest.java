package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TileSheetTest {

    @Test
    void aCellIsAWholePixelOfTheLastMipmap() {
        assertEquals(16, new TileSheet(16, 4, TileCases.COUNT).cell());
        assertEquals(16, new TileSheet(8, 4, TileCases.COUNT).cell());
        assertEquals(32, new TileSheet(24, 4, TileCases.COUNT).cell());
        assertEquals(24, new TileSheet(24, 3, TileCases.COUNT).cell());
        assertEquals(5, new TileSheet(5, 0, TileCases.COUNT).cell());
        assertEquals(112, new TileSheet(16, 4, TileCases.COUNT).width());
    }

    @Test
    void everyTileHasPixelsOfItsOwnOnEveryLevelAndComesBackWhole() {
        for (int size : new int[] {8, 16, 24, 32, 64}) {
            TileSheet sheet = new TileSheet(size, 4, TileCases.COUNT);
            for (int level = 0; level <= 4; level++) {
                int pixels = (size >> level) * (size >> level);
                int[] picture = sheet.picture(level);
                for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
                    int[] tile = new int[pixels + 3];
                    for (int i = 0; i < pixels; i++) {
                        tile[3 + i] = 1 + tileCase * pixels + i;
                    }
                    sheet.put(tileCase, level, tile, 3, picture);
                }
                int written = 0;
                for (int pixel : picture) {
                    written += pixel != 0 ? 1 : 0;
                }
                assertEquals(TileCases.COUNT * pixels, written, size + " pixels, level " + level);
                for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
                    int[] expected = new int[pixels];
                    for (int i = 0; i < pixels; i++) {
                        expected[i] = 1 + tileCase * pixels + i;
                    }
                    assertArrayEquals(expected, sheet.take(tileCase, level, picture));
                }
            }
        }
    }

    @Test
    void aSheetOfFewTilesIsSquareAndNoWiderThanItNeeds() {
        assertEquals(32, new TileSheet(16, 4, 4).width());
        assertEquals(16, new TileSheet(16, 4, 1).width());
        TileSheet sheet = new TileSheet(8, 0, 4);
        int[] picture = sheet.picture(0);
        for (int tile = 0; tile < 4; tile++) {
            int[] pixels = new int[64];
            java.util.Arrays.fill(pixels, tile + 1);
            sheet.put(tile, 0, pixels, 0, picture);
        }
        for (int tile = 0; tile < 4; tile++) {
            assertEquals(tile + 1, sheet.take(tile, 0, picture)[63]);
        }
    }
}

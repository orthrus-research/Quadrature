package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import cc.orthrus.quadrature.core.lod.MaterialTable;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** The picture distant terrain colors a connected texture by. */
class FarPictureTest {

    private static final int SIDE = 2;

    /** A tile of one color in each of its frames. */
    private static Pixels tile(int... frames) {
        int[] data = new int[SIDE * SIDE * frames.length];
        for (int frame = 0; frame < frames.length; frame++) {
            Arrays.fill(data, frame * SIDE * SIDE, (frame + 1) * SIDE * SIDE, frames[frame]);
        }
        return new Pixels(SIDE, SIDE * frames.length, data);
    }

    /** Each picture's tiles in turn, every tile with a color that says its picture and place. */
    private static Pixels[] tiles(Join join, int pictures) {
        Pixels[] tiles = new Pixels[pictures * join.tiles()];
        for (int i = 0; i < tiles.length; i++) {
            tiles[i] = tile(0xFF000000 | i / join.tiles() << 16 | i % join.tiles());
        }
        return tiles;
    }

    private static int color(FarPicture far) {
        return MaterialTable.average(far.stored().data());
    }

    @Test
    void theTileJoinedOnEverySideItsJoinReads() {
        assertEquals(46, color(FarPicture.of(tiles(Join.ALL, 1), Join.ALL, Variation.ONE, 0)));
        // Of the four tiles of one axis, the last is joined on both sides.
        assertEquals(3, color(FarPicture.of(tiles(Join.HORIZONTAL, 1), Join.HORIZONTAL, Variation.ONE, 0)));
        assertEquals(3, color(FarPicture.of(tiles(Join.VERTICAL, 1), Join.VERTICAL, Variation.ONE, 0)));
    }

    @Test
    void anEntryThatNeverJoinsHasNone() {
        assertNull(FarPicture.of(tiles(Join.NONE, 1), Join.NONE, Variation.ONE, 0));
    }

    @Test
    void aRandomFillIsTheWeightedMeanOfItsPictures() {
        Pixels[] pictures = {tile(0xFF000000), tile(0xFF646464)};
        Pixels[] tiles = new Pixels[2 * Join.HORIZONTAL.tiles()];
        for (int i = 0; i < tiles.length; i++) {
            tiles[i] = pictures[i / Join.HORIZONTAL.tiles()];
        }
        FarPicture far = FarPicture.of(tiles, Join.HORIZONTAL, Variation.random(new int[] {3, 1}, 0, false), 0);
        assertEquals(0x191919, color(far));
    }

    @Test
    void aRepeatingSheetIsTheMeanOfItsCells() {
        Pixels[] tiles = new Pixels[4 * Join.VERTICAL.tiles()];
        for (int i = 0; i < tiles.length; i++) {
            int cell = i / Join.VERTICAL.tiles();
            tiles[i] = tile(0xFF000000 | cell * 40);
        }
        assertEquals(60, color(FarPicture.of(tiles, Join.VERTICAL, Variation.repeat(2, 2), 0)));
    }

    @Test
    void anAnimatedTileGivesTheFrameAskedFor() {
        Pixels[] tiles = new Pixels[Join.HORIZONTAL.tiles()];
        Arrays.fill(tiles, tile(0xFF000010, 0xFF000020));
        assertEquals(0x10, color(FarPicture.of(tiles, Join.HORIZONTAL, Variation.ONE, 0)));
        assertEquals(0x20, color(FarPicture.of(tiles, Join.HORIZONTAL, Variation.ONE, 1)));
    }

    @Test
    void oneImageForSeveralKeepsTheirMeansByAlpha() {
        int[][] pictures = {{0xFF200000, 0x00FFFFFF}, {0x55800000, 0xFF004000}};
        int[] mixed = MaterialTable.mix(pictures, new int[] {1, 1});
        // Color by alpha, so the clear texel adds no white; alpha the mean.
        assertArrayEquals(new int[] {0xAA380000, 0x80004000}, mixed);
        int[] all = {0xFF200000, 0x00FFFFFF, 0x55800000, 0xFF004000};
        assertEquals(MaterialTable.cover(all), MaterialTable.cover(mixed));
    }

    @Test
    void lightIsAveragedAsFarLeavesAre() {
        assertEquals(MaterialTable.seenFromAfar(new int[] {0xFF000000, 0xFFFF0000}),
            MaterialTable.meanInLight(new int[] {0x000000, 0xFF0000}, new int[] {1, 1}));
        assertEquals(0x800000, MaterialTable.mix(new int[][] {{0xFF000000}, {0xFFFF0000}}, new int[] {1, 1})[0]
            & 0xFFFFFF);
    }

    /** A texel clear in one picture and not in the other shows clear half the time, and counts as black that often. */
    @Test
    void picturesClearInDifferentPlacesAreAsBrightAsEachOne() {
        int[] greenThenClear = {0xFF00C000, 0x00000000, 0xFF00C000, 0x00000000};
        int[] clearThenGreen = {0x00000000, 0xFF00C000, 0x00000000, 0xFF00C000};
        Pixels[] tiles = new Pixels[2 * Join.HORIZONTAL.tiles()];
        for (int i = 0; i < tiles.length; i++) {
            tiles[i] = new Pixels(SIDE, SIDE, (i < Join.HORIZONTAL.tiles() ? greenThenClear : clearThenGreen).clone());
        }
        for (Variation variation : new Variation[] {Variation.random(new int[] {1, 1}, 0, false), Variation.repeat(2, 1)}) {
            int afar = FarPicture.of(tiles, Join.HORIZONTAL, variation, 0).afar();
            assertEquals(MaterialTable.seenFromAfar(greenThenClear), afar);
            assertEquals(MaterialTable.seenFromAfar(clearThenGreen), afar);
        }
    }

    /** Three picks of the green picture to one of the clear one: green's light three quarters of the time. */
    @Test
    void theColorFromAfarCountsEachPictureByItsWeight() {
        Pixels[] tiles = new Pixels[2 * Join.HORIZONTAL.tiles()];
        for (int i = 0; i < tiles.length; i++) {
            tiles[i] = tile(i < Join.HORIZONTAL.tiles() ? 0xFF00C000 : 0x00000000);
        }
        // 192 * 0.75^(1 / 2.2), where equal weights would give 140.
        assertEquals(0x00A800,
            FarPicture.of(tiles, Join.HORIZONTAL, Variation.random(new int[] {3, 1}, 0, false), 0).afar());
    }
}

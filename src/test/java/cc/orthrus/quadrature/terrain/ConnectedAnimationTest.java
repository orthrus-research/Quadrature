package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.ArtLayout;
import cc.orthrus.quadrature.core.connected.FarPicture;
import cc.orthrus.quadrature.core.connected.Variation;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.SectionReader;
import cc.orthrus.quadrature.core.connected.TileCases;
import cc.orthrus.quadrature.core.connected.TileComposer;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.FallbackResourceManager;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.AnimationMetadataSectionSerializer;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Animated connected textures: every tile holds every frame and is animated as the game animates the plain texture.
 * What the game would read from the same file is written out here: loading it through the game asks for a GL context.
 */
class ConnectedAnimationTest {

    private static final int SIZE = 16;
    private static final int LEVELS = 4;
    private static final String OURS = "\"quadrature:connected\": {\"version\": 1, \"border\": 1}";

    private static final SectionReader.Blocks BLOCKS = new SectionReader.Blocks() {
        @Override
        public boolean registered(String block) {
            return false;
        }

        @Override
        public String written(String block, String property, String value) {
            return null;
        }
    };

    @TempDir
    Path pack;
    private FallbackResourceManager resources;
    private final List<String> log = new ArrayList<>();

    @BeforeEach
    void addPack() {
        MetadataSerializer sections = new MetadataSerializer();
        sections.registerMetadataSectionType(new AnimationMetadataSectionSerializer(), AnimationMetadataSection.class);
        resources = new FallbackResourceManager(sections);
        resources.addResourcePack(new FolderResourcePack(pack.toFile()));
    }

    /** A picture whose every pixel is its own, so no frame or quarter can be taken for another. */
    private static Pixels numbered(int width, int height, int seed) {
        int[] data = new int[width * height];
        for (int i = 0; i < data.length; i++) {
            data[i] = 0xff000000 | seed << 16 | i;
        }
        return new Pixels(width, height, data);
    }

    private String texture(String name, Pixels pixels, String mcmeta) throws IOException {
        Path textures = Files.createDirectories(pack.resolve("assets/mymod/textures/blocks"));
        BufferedImage image = new BufferedImage(pixels.width(), pixels.height(), BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, pixels.width(), pixels.height(), pixels.data(), 0, pixels.width());
        Files.createDirectories(textures.resolve(name).getParent());
        ImageIO.write(image, "png", textures.resolve(name + ".png").toFile());
        if (mcmeta != null) {
            Files.writeString(textures.resolve(name + ".png.mcmeta"), mcmeta);
        }
        return "mymod:blocks/" + name;
    }

    private static String animated(String animation, String section) {
        return "{\"animation\": " + animation + ", " + section + "}";
    }

    private Map<String, ConnectedAtlas.Tiles> find(long mostBytes, String... names) {
        return find(mostBytes, 16 << 20, names);
    }

    private Map<String, ConnectedAtlas.Tiles> find(long mostBytes, long mostTickBytes, String... names) {
        return ConnectedAtlas.find(resources, "textures", List.of(names), Map.of(), LEVELS, 256, ConnectedAtlas.MOST_TILES, mostBytes, mostTickBytes,
            false, BLOCKS, log::add);
    }

    private static AnimationMetadataSection metadata(TextureAtlasSprite sprite) {
        try {
            Field field = TextureAtlasSprite.class.getDeclaredField("animationMetadata");
            field.setAccessible(true);
            return (AnimationMetadataSection) field.get(sprite);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** What a tick reads of a sprite's animation: each step's frame and time, and whether it interpolates. */
    private static String timing(TextureAtlasSprite sprite) {
        AnimationMetadataSection animation = metadata(sprite);
        StringBuilder steps = new StringBuilder(animation.isInterpolate() + ":");
        for (int step = 0; step < animation.getFrameCount(); step++) {
            steps.append(' ').append(animation.getFrameIndex(step)).append('x').append(animation.getFrameTimeSingle(step));
        }
        return steps.toString();
    }

    /** A tile's pixels in a frame of its sheet. */
    private static int[] shown(ConnectedSheet sheet, int tileCase, int frame) {
        return sheet.layout.take(tileCase, 0, sheet.getFrameTextureData(frame)[0]);
    }

    /**
     * Each tile holds, at the number of every frame the game keeps of the plain texture, the tile composed of that
     * frame alone, and nothing at any other number. This is the layout the game makes mipmaps from, which needs
     * OpenGL and so is not done here: the plain sprite's frames and the tile's go through it alike.
     *
     * @param kept the numbers of the frames the game keeps: all of them, or those the section names
     */
    private static void assertInStep(ConnectedAtlas.Tiles made, Pixels pixels, int... kept) {
        int most = Arrays.stream(kept).max().orElseThrow();
        ConnectedSheet sheet = made.sheets()[0];
        assertTrue(sheet.hasAnimationMetadata());
        assertEquals(most + 1, sheet.getFrameCount());
        assertArrayEquals(sheet.tiles, made.tiles()[0]);
        for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
            assertEquals(SIZE, made.tiles()[0][tileCase].getIconHeight());
            for (int k = 0; k <= most; k++) {
                int number = k;
                if (Arrays.stream(kept).noneMatch(named -> named == number)) {
                    assertNull(sheet.getFrameTextureData(k), "tile " + tileCase + ", frame " + k);
                    continue;
                }
                Pixels frame = new Pixels(SIZE, SIZE, Arrays.copyOfRange(pixels.data(), k * SIZE * SIZE,
                    (k + 1) * SIZE * SIZE));
                assertArrayEquals(TileComposer.border(frame, 1)[tileCase].data(), shown(sheet, tileCase, k),
                    "tile " + tileCase + ", frame " + k);
                assertEquals(LEVELS + 1, sheet.getFrameTextureData(k).length);
            }
        }
    }

    @Test
    void everyTileHoldsEveryFrameAndThePlainTexturesTiming() throws IOException {
        Pixels pixels = numbered(SIZE, 3 * SIZE, 1);
        String name = texture("a", pixels, animated("{\"frametime\": 7}", OURS));
        ConnectedAtlas.Tiles made = find(64 << 20, name).get(name);
        assertInStep(made, pixels, 0, 1, 2);
        assertEquals("false: 0x7 1x7 2x7", timing(made.sheets()[0]));
        assertEquals(List.of(), log);
    }

    @Test
    void aCustomOrderTimesAndInterpolationAreTheGames() throws IOException {
        Pixels pixels = numbered(SIZE, 4 * SIZE, 1);
        String name = texture("a", pixels, animated(
            "{\"interpolate\": true, \"frametime\": 3, \"frames\": [3, {\"index\": 0, \"time\": 9}, 1, 3, 2]}", OURS));
        ConnectedAtlas.Tiles made = find(64 << 20, name).get(name);
        assertInStep(made, pixels, 0, 1, 2, 3);
        assertEquals("true: 3x3 0x9 1x3 3x3 2x3", timing(made.sheets()[0]));
    }

    @Test
    void framesTheSectionDoesNotNameAreLaidOutAsTheGameLaysThemOut() throws IOException {
        // The game packs the frames it keeps together and then asks for them by their numbers in the file.
        Pixels pixels = numbered(SIZE, 4 * SIZE, 1);
        String name = texture("a", pixels, animated("{\"frames\": [2, 0]}", OURS));
        assertInStep(find(64 << 20, name).get(name), pixels, 0, 2);
    }

    /**
     * Distant terrain's picture of each entry is that entry's own join and fill, in the earliest frame the game keeps:
     * here the section names frames 2 and 1 of three, so frame 1.
     */
    @Test
    void theFarPictureIsEachEntrysOwnInTheEarliestFrame() throws IOException {
        Pixels pixels = numbered(SIZE, 3 * SIZE, 1);
        texture("frame", numbered(4 * SIZE, SIZE, 2), null);
        texture("one", numbered(SIZE, 3 * SIZE, 3), null);
        texture("two", numbered(SIZE, 3 * SIZE, 203), null);
        String name = texture("a", pixels, animated("{\"frames\": [2, 1]}", "\"quadrature:connected\": ["
            + "{\"version\": 1, \"join\": \"horizontal\", \"border\": 1}, "
            + "{\"version\": 1, \"frame\": \"mymod:blocks/frame\", \"fill\": {\"random\": "
            + "[\"mymod:blocks/one\", \"mymod:blocks/two\"], \"weights\": [3, 1]}}]"));
        ConnectedAtlas.Tiles made = find(64 << 20, name).get(name);
        assertEquals(List.of(), log);
        Join[] joins = {Join.HORIZONTAL, Join.ALL};
        Variation[] variations = {Variation.ONE, Variation.random(new int[] {3, 1}, 0, false)};
        for (int entry = 0; entry < joins.length; entry++) {
            Pixels[] shown = new Pixels[made.tiles()[entry].length];
            int each = joins[entry].tiles();
            assertEquals(variations[entry].pictures() * each, shown.length);
            for (int tile = 0; tile < shown.length; tile++) {
                ConnectedSheet sheet = made.sheets()[entry + tile / each];
                shown[tile] = new Pixels(SIZE, SIZE, shown(sheet, tile % each, 1));
            }
            FarPicture expected = FarPicture.of(shown, joins[entry], variations[entry], 0);
            assertArrayEquals(expected.stored().data(), made.far()[entry].stored().data(), "entry " + entry);
            assertEquals(expected.afar(), made.far()[entry].afar(), "entry " + entry);
        }
    }

    @Test
    void aFrameNumberThePictureDoesNotHaveLeavesTheTexturePlain() throws IOException {
        String name = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{\"frames\": [0, 2]}", OURS));
        assertEquals(Map.of(), find(64 << 20, name));
    }

    @Test
    void sheetsOfOneFrameAreHeldAndOfAsManyFramesMove() throws IOException {
        Pixels pixels = numbered(SIZE, 2 * SIZE, 1);
        Pixels held = numbered(4 * SIZE, SIZE, 2);
        Pixels moving = numbered(SIZE, 2 * SIZE, 3);
        texture("frame", held, "{\"animation\": {\"frametime\": 99}}");
        texture("fill", moving, null);
        String name = texture("a", pixels, animated("{}", "\"quadrature:connected\": {\"version\": 1, "
            + "\"frame\": \"mymod:blocks/frame\", \"fill\": \"mymod:blocks/fill\"}"));
        ConnectedSheet sheet = find(64 << 20, name).get(name).sheets()[0];
        Pixels[] expected = TileComposer.compose(ArtLayout.frameStrip(), SIZE, 2, List.of(moving, held));
        for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
            for (int k = 0; k < 2; k++) {
                assertArrayEquals(Arrays.copyOfRange(expected[tileCase].data(), k * SIZE * SIZE, (k + 1) * SIZE * SIZE),
                    shown(sheet, tileCase, k));
            }
        }
        // The sheet's own section is not read: the plain texture's timing is the only one.
        assertEquals("false: 0x1 1x1", timing(sheet));
    }

    @Test
    void unequalFrameCountsSkipTheEntryWithOneLine() throws IOException {
        texture("frame", numbered(4 * SIZE, 3 * SIZE, 2), null);
        String name = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{}",
            "\"quadrature:connected\": {\"version\": 1, \"frame\": \"mymod:blocks/frame\"}"));
        assertEquals(Map.of(), find(64 << 20, name));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("Source frame"), log.get(0));
    }

    private static String ctm(String sheet) {
        return "\"ctm\": {\"ctm_version\": 1, \"type\": \"CTM\", \"textures\": [\"mymod:blocks/" + sheet + "\"]}";
    }

    @Test
    void anOlderSectionAnimatesWithAHeldOrMovingSheet() throws IOException {
        Pixels pixels = numbered(SIZE, 2 * SIZE, 1);
        Pixels held = numbered(2 * SIZE, 2 * SIZE, 2);
        Pixels moving = numbered(2 * SIZE, 4 * SIZE, 3);
        texture("held", held, null);
        texture("moving", moving, null);
        texture("three", numbered(2 * SIZE, 6 * SIZE, 4), null);
        String a = texture("a", pixels, animated("{}", ctm("held")));
        String b = texture("b", pixels, animated("{}", ctm("moving")));
        String c = texture("c", pixels, animated("{}", ctm("three")));
        Map<String, ConnectedAtlas.Tiles> found = find(64 << 20, a, b, c);
        assertEquals(List.of(a, b), List.copyOf(found.keySet()));
        for (Map.Entry<String, Pixels> each : Map.of(a, held, b, moving).entrySet()) {
            Pixels[] expected = TileComposer.compose(ArtLayout.compactSheet(), SIZE, 2, List.of(pixels, each.getValue()));
            ConnectedSheet sheet = found.get(each.getKey()).sheets()[0];
            assertEquals(2, sheet.getFrameCount());
            for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
                assertArrayEquals(Arrays.copyOfRange(expected[tileCase].data(), SIZE * SIZE, 2 * SIZE * SIZE),
                    shown(sheet, tileCase, 1));
            }
        }
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("1 ctm sections are not read"), log.get(0));
    }

    @Test
    void aSquareTextureWithASectionIsAStillOne() throws IOException {
        String name = texture("a", numbered(SIZE, SIZE, 1), animated("{}", OURS));
        ConnectedAtlas.Tiles made = find(64 << 20, name).get(name);
        assertNull(made.sheets());
        ConnectedTile tile = made.tiles()[0][0];
        assertFalse(tile.hasAnimationMetadata());
        assertEquals(1, tile.getFrameCount());
    }

    @Test
    void theBytesAreCountedForEveryFrame() throws IOException {
        String name = texture("a", numbered(SIZE, 4 * SIZE, 1), animated("{}", OURS));
        long all = 4 * ConnectedAtlas.sheetBytes(SIZE, LEVELS, 47);
        assertEquals(4 * 49 * 4 * (256 + 64 + 16 + 4 + 1), all);
        ConnectedAtlas.Tiles made = find(all, name).get(name);
        assertEquals(all, made.sheets()[0].bytesHeld());
        assertEquals(List.of(), log);
        assertEquals(Map.of(), find(all - 1, name));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("1 stay plain"), log.get(0));
    }

    @Test
    void anAnimationBeyondTheTicksLimitStaysPlainWithOneLineAndTheOthersAreJoined() throws IOException {
        List<String> names = new ArrayList<>();
        for (String name : List.of("e", "d", "c", "b")) {
            names.add(texture(name, numbered(SIZE, 2 * SIZE, 1), animated("{}", OURS)));
        }
        // Large, and first by name: a smaller one after it still fits.
        names.add(texture("a", numbered(64, 128, 1), animated("{}", OURS)));
        // What does not move uploads nothing, and leaves the room to those after it.
        names.add(texture("aa", numbered(SIZE, SIZE, 1), "{" + OURS + "}"));
        String[] all = names.toArray(String[]::new);
        long two = 2 * ConnectedAtlas.tickBytes(SIZE, LEVELS, 47, false);
        assertEquals(List.of("mymod:blocks/aa", "mymod:blocks/b", "mymod:blocks/c"),
            List.copyOf(find(64 << 20, two, all).keySet()));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("3 animated textures move but are not joined"), log.get(0));
        assertTrue(log.get(0).endsWith("the first is mymod:blocks/a"), log.get(0));
        log.clear();
        assertEquals(List.of("mymod:blocks/aa", "mymod:blocks/b"), List.copyOf(find(64 << 20, two - 1, all).keySet()));
        assertEquals(1, log.size(), log.toString());
        log.clear();
        assertEquals(6, find(64 << 20, all).size());
        assertEquals(List.of(), log);
    }

    @Test
    void everyEntryOfAnAnimationCountsForTheTicksLimit() throws IOException {
        String entry = "{\"version\": 1, \"border\": 1}";
        String name = texture("a", numbered(SIZE, 2 * SIZE, 1),
            animated("{}", "\"quadrature:connected\": [" + entry + ", " + entry + "]"));
        String next = texture("b", numbered(SIZE, 2 * SIZE, 1), animated("{}", OURS));
        long one = ConnectedAtlas.tickBytes(SIZE, LEVELS, 47, false);
        assertEquals(2, find(64 << 20, 3 * one, name, next).size());
        assertEquals(List.of(name), List.copyOf(find(64 << 20, 3 * one - 1, name, next).keySet()));
        assertEquals(List.of(next), List.copyOf(find(64 << 20, 2 * one - 1, name, next).keySet()));
    }

    @Test
    void aBlendedAnimationCountsForMoreAsItIsMadeAnewEveryTick() throws IOException {
        long sheet = 49 * 4 * (256 + 64 + 16 + 4 + 1);
        assertEquals((128 << 10) + sheet, ConnectedAtlas.tickBytes(SIZE, LEVELS, 47, false));
        long blended = ConnectedAtlas.tickBytes(SIZE, LEVELS, 47, true);
        assertEquals((128 << 10) + sheet * 7 / 2, blended);
        String name = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{\"interpolate\": true}", OURS));
        assertEquals(1, find(64 << 20, blended, name).size());
        assertEquals(0, find(64 << 20, blended - 1, name).size());
        // How many the limit holds at each size, as the documents say.
        long most = ConnectedAtlas.MOST_TICK_BYTES;
        assertEquals(74, most / ConnectedAtlas.tickBytes(16, 4, 47, false));
        assertEquals(40, most / blended);
        assertEquals(36, most / ConnectedAtlas.tickBytes(32, 4, 47, false));
        assertEquals(13, most / ConnectedAtlas.tickBytes(32, 4, 47, true));
        assertEquals(12, most / ConnectedAtlas.tickBytes(64, 4, 47, false));
        assertEquals(3, most / ConnectedAtlas.tickBytes(64, 4, 47, true));
        assertEquals(3, most / ConnectedAtlas.tickBytes(128, 4, 47, false));
        assertEquals(0, most / ConnectedAtlas.tickBytes(128, 4, 47, true));
        assertEquals(0, most / ConnectedAtlas.tickBytes(256, 4, 47, false));
    }

    @Test
    void aSpriteOfItsOwnClassIsNotAnimatedByGuessAndOneLineSaysSo() throws IOException {
        String moving = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{}", OURS));
        String still = texture("b", numbered(SIZE, SIZE, 1), "{" + OURS + "}");
        String loads = texture("c", numbered(SIZE, SIZE, 1), "{" + OURS + "}");
        TextureAtlasSprite finder = new ConnectedQuads.Sprite("finder", 0, 0);
        TextureAtlasSprite loader = new TextureAtlasSprite(loads) {
            @Override
            public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
                return true;
            }
        };
        Map<String, TextureAtlasSprite> registered = new HashMap<>();
        registered.put("finder", finder);
        registered.put(moving, new ConnectedQuads.Sprite(moving, 0, 0));
        registered.put(still, new ConnectedQuads.Sprite(still, 0, 0));
        registered.put(loads, loader);
        Map<String, Boolean> custom = ConnectedAtlas.custom(registered, finder, resources);
        assertEquals(Map.of(moving, false, still, false, loads, true), custom);
        Map<String, ConnectedAtlas.Tiles> found = ConnectedAtlas.find(resources, "textures",
            List.of(moving, still, loads), custom, LEVELS, 256, ConnectedAtlas.MOST_TILES, 64 << 20, 16 << 20, false, BLOCKS, log::add);
        // A still picture is joined as before, whatever its sprite.
        assertEquals(List.of(still), List.copyOf(found.keySet()));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("2 textures have a sprite class of their own"), log.get(0));
    }

    @Test
    void anAnimatedTileKeepsItsFramesAndAStillOneLetsThemGoAtEveryStitching() throws IOException {
        String moving = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{}", OURS));
        String still = texture("b", numbered(SIZE, SIZE, 1), "{" + OURS + "}");
        for (int reload = 0; reload < 3; reload++) {
            Map<String, ConnectedAtlas.Tiles> found = find(64 << 20, moving, still);
            Map<String, TextureAtlasSprite> atlas = new HashMap<>();
            found.forEach((name, made) -> {
                atlas.put(name, new ConnectedQuads.Sprite(name, 0, 0));
                made.sprites().forEach(sprite -> atlas.put(sprite.getIconName(), sprite));
            });
            assertEquals(2, ConnectedAtlas.stitched(found, atlas::get).size());
            assertEquals(2, found.get(moving).sheets()[0].getFrameCount());
            assertEquals(0, found.get(still).tiles()[0][5].getFrameCount());
        }
        // A pack that takes the animation away leaves nothing of it.
        texture("a", numbered(SIZE, SIZE, 1), "{" + OURS + "}");
        assertNull(find(64 << 20, moving).get(moving).sheets());
    }

    @Test
    void aSheetIsNotNamedLikeATileOfAStillTexture() throws IOException {
        // The first tile of the still one's entry is x/0/0, and so is the first entry of the texture x/0.
        String still = texture("x", numbered(SIZE, SIZE, 1), "{" + OURS + "}");
        String moving = texture("x/0", numbered(SIZE, 2 * SIZE, 1), animated("{}", OURS));
        Map<String, ConnectedAtlas.Tiles> found = find(64 << 20, still, moving);
        Map<String, TextureAtlasSprite> atlas = new HashMap<>();
        found.forEach((name, made) -> {
            atlas.put(name, new ConnectedQuads.Sprite(name, 0, 0));
            // The game's atlas keeps the first sprite of a name.
            made.sprites().forEach(sprite -> assertNull(atlas.putIfAbsent(sprite.getIconName(), sprite),
                sprite.getIconName()));
        });
        assertEquals(2, ConnectedAtlas.stitched(found, atlas::get).size());
    }

    /** The mean of each four pixels, which the game's own mipmaps are too but for how they weigh light and clearness. */
    private static int[][] mean(int levels, int width, int[][] picture) {
        int[][] made = new int[levels + 1][];
        made[0] = picture[0];
        for (int level = 1; level <= levels; level++) {
            int size = width >> level;
            made[level] = new int[size * size];
            for (int i = 0; i < size * size; i++) {
                int at = 2 * (i / size * 2 * size + i % size);
                int[] of = made[level - 1];
                for (int shift = 0; shift < 32; shift += 8) {
                    int sum = 0;
                    for (int each : new int[] {of[at], of[at + 1], of[at + 2 * size], of[at + 2 * size + 1]}) {
                        sum += each >>> shift & 255;
                    }
                    made[level][i] |= sum / 4 << shift;
                }
            }
        }
        return made;
    }

    /** A sheet whose every tile is one color of its own, a different one in each frame. */
    private static ConnectedSheet colored(int size, int frames, String animation) {
        Pixels[] tiles = new Pixels[TileCases.COUNT];
        for (int tileCase = 0; tileCase < tiles.length; tileCase++) {
            int[] data = new int[size * size * frames];
            for (int i = 0; i < data.length; i++) {
                data[i] = color(tileCase, i / (size * size));
            }
            tiles[tileCase] = new Pixels(size, size * frames, data);
        }
        return new ConnectedSheet("sheet", tiles, LEVELS, new AnimationMetadataSectionSerializer().deserialize(
            new JsonParser().parse(animation), null, null));
    }

    private static int color(int tileCase, int frame) {
        return 0xff000000 | (tileCase + 1) * 5 << 8 | frame + 1;
    }

    @Test
    void noLevelOfATileTakesFromTheTileBesideIt() {
        // 8 and 24 are no multiple of the last mipmap's 16: such a tile keeps to a wider cell.
        for (int size : new int[] {8, 16, 24, 32}) {
            ConnectedSheet sheet = colored(size, 2, "{}");
            sheet.generateMipmaps(ConnectedAnimationTest::mean);
            for (int frame = 0; frame < 2; frame++) {
                int[][] picture = sheet.getFrameTextureData(frame);
                assertEquals(LEVELS + 1, picture.length);
                for (int level = 0; level <= LEVELS; level++) {
                    int width = sheet.getIconWidth() >> level;
                    assertEquals(width * width, picture[level].length);
                    int[] expected = new int[width * width];
                    for (int tileCase = 0; tileCase < TileCases.COUNT; tileCase++) {
                        // Where terrain looks: the tile's own place on the level.
                        ConnectedTile tile = sheet.tiles[tileCase];
                        sheet.initSprite(1024, 1024, 0, 0, false);
                        for (int y = 0; y < size >> level; y++) {
                            for (int x = 0; x < size >> level; x++) {
                                expected[((tile.getOriginY() >> level) + y) * width + (tile.getOriginX() >> level) + x] =
                                    color(tileCase, frame);
                            }
                        }
                    }
                    assertArrayEquals(expected, picture[level], size + " pixels, frame " + frame + ", level " + level);
                }
            }
        }
    }

    @Test
    void mipmapsAreMadeOfEachTileAloneAndPackTheFramesAsTheGameDoes() {
        ConnectedSheet sheet = colored(SIZE, 4, "{\"frames\": [2, 0]}");
        int[] asked = new int[1];
        sheet.generateMipmaps((levels, width, picture) -> {
            asked[0]++;
            assertEquals(LEVELS, levels);
            assertEquals(SIZE, width);
            assertEquals(SIZE * SIZE, picture[0].length);
            assertEquals(1, Arrays.stream(picture[0]).distinct().count());
            return mean(levels, width, picture);
        });
        assertEquals(2 * TileCases.COUNT, asked[0]);
        assertEquals(2, sheet.getFrameCount());
        assertEquals(color(0, 0), sheet.getFrameTextureData(0)[LEVELS][0]);
        assertEquals(color(0, 2), sheet.getFrameTextureData(1)[LEVELS][0]);
    }

    @Test
    void theTilesArePlacedWithTheirSheetInTheAtlas() {
        ConnectedSheet sheet = colored(SIZE, 2, "{}");
        // Square, or the atlas could turn its place and the game would write it over its neighbors.
        assertEquals(7 * SIZE, sheet.getIconWidth());
        assertEquals(7 * SIZE, sheet.getIconHeight());
        sheet.initSprite(2048, 1024, 160, 320, false);
        ConnectedTile last = sheet.tiles[46];
        assertEquals(160 + 4 * SIZE, last.getOriginX());
        assertEquals(320 + 6 * SIZE, last.getOriginY());
        assertEquals((160 + 4 * SIZE) / 2048f, last.getMinU());
        assertEquals((160 + 5 * SIZE) / 2048f, last.getMaxU());
        assertEquals((320 + 6 * SIZE) / 1024f, last.getMinV());
        assertEquals((320 + 7 * SIZE) / 1024f, last.getMaxV());
    }

    /** A sprite for each picture, so no sprite is larger than that of a plain animated entry. */
    @Test
    void eachPictureOfAnAnimatedEntryHasASpriteOfItsOwn() throws IOException {
        String stone = texture("stone", numbered(SIZE, SIZE, 1), null);
        String name = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{}", "\"quadrature:connected\": "
            + "{\"version\": 1, \"join\": \"none\", \"fill\": {\"random\": [\"" + stone + "\", \"" + stone
            + "\"]}}"));
        ConnectedAtlas.Tiles made = find(64 << 20, name).get(name);
        assertEquals(2, made.sheets().length);
        assertEquals(SIZE, made.sheets()[0].getIconWidth());
        assertNotEquals(made.sheets()[0].getIconName(), made.sheets()[1].getIconName());
        assertEquals(2, made.tiles()[0].length);
        assertEquals(2 * 2 * ConnectedAtlas.sheetBytes(SIZE, LEVELS, 1),
            made.sheets()[0].bytesHeld() + made.sheets()[1].bytesHeld());
    }

    @Test
    void eachPictureOfAnAnimatedEntryCountsForBothLimits() throws IOException {
        String stone = texture("stone", numbered(SIZE, SIZE, 1), null);
        String name = texture("a", numbered(SIZE, 2 * SIZE, 1), animated("{}", "\"quadrature:connected\": "
            + "{\"version\": 1, \"join\": \"none\", \"fill\": {\"random\": [\"" + stone + "\", \"" + stone
            + "\"]}}"));
        long ticked = 2 * ConnectedAtlas.tickBytes(SIZE, LEVELS, 1, false);
        assertEquals(1, find(64 << 20, ticked, name).size());
        assertEquals(0, find(64 << 20, ticked - 1, name).size());
        long held = 2 * 2 * ConnectedAtlas.sheetBytes(SIZE, LEVELS, 1);
        assertEquals(1, find(held, name).size());
        assertEquals(0, find(held - 1, name).size());
    }
}

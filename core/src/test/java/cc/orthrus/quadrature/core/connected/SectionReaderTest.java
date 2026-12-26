package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.stage.Json;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The reader against the format's keys, its refusals, and a file for each of its examples. */
class SectionReaderTest {

    private static final int SIZE = 8;
    private static final Pixels PLAIN = solid(SIZE, SIZE, 0xff101010);

    private final List<String> log = new ArrayList<>();
    private Pixels plain = PLAIN;

    private static Pixels solid(int width, int height, int color) {
        int[] data = new int[width * height];
        Arrays.fill(data, color);
        return new Pixels(width, height, data);
    }

    private static Pixels texture(String name) {
        return switch (name) {
            case "mymod:blocks/panel_frame", "mymod:blocks/casing_frame" -> solid(4 * SIZE, SIZE, 0);
            case "mymod:blocks/casing_fill" -> solid(SIZE, SIZE, 0xff202020);
            case "mymod:blocks/held_frame" -> solid(4 * SIZE, SIZE, 0);
            case "mymod:blocks/two_frames" -> solid(4 * SIZE, 2 * SIZE, 0);
            case "mymod:blocks/three_frames" -> solid(4 * SIZE, 3 * SIZE, 0);
            case "mymod:blocks/two_fills" -> solid(SIZE, 2 * SIZE, 0xff303030);
            case "mymod:blocks/shelf_frame" -> solid(4 * SIZE, SIZE, 0);
            case "mymod:blocks/stone" -> solid(SIZE, SIZE, 0xff000001);
            case "mymod:blocks/stone_b" -> solid(SIZE, SIZE, 0xff000002);
            case "mymod:blocks/stone_cracked" -> solid(SIZE, SIZE, 0xff000003);
            case "mymod:blocks/casing_a" -> solid(SIZE, SIZE, 0xff00000a);
            case "mymod:blocks/casing_b" -> solid(SIZE, SIZE, 0xff00000b);
            case "mymod:blocks/mural" -> mural(1);
            case "mymod:blocks/mural_moving" -> mural(2);
            case "mymod:blocks/mural_three" -> mural(3);
            case "mymod:blocks/mural_most" -> solid(8 * SIZE, 8 * SIZE, 0);
            case "mymod:blocks/wide" -> solid(2 * SIZE, SIZE, 0);
            default -> null;
        };
    }

    /** A sheet of 3 x 2 tiles, each pixel holding its frame, its tile in reading order and its place in the tile. */
    private static Pixels mural(int frames) {
        int[] data = new int[3 * SIZE * 2 * SIZE * frames];
        for (int i = 0; i < data.length; i++) {
            int x = i % (3 * SIZE);
            int y = i / (3 * SIZE);
            int cell = y % (2 * SIZE) / SIZE * 3 + x / SIZE;
            data[i] = muralPixel(y / (2 * SIZE), cell, x % SIZE, y % SIZE);
        }
        return new Pixels(3 * SIZE, 2 * SIZE * frames, data);
    }

    private static int muralPixel(int frame, int cell, int x, int y) {
        return 0xff000000 | frame << 16 | cell << 8 | y * SIZE + x;
    }

    private static final SectionReader.Blocks BLOCKS = new SectionReader.Blocks() {
        private final Set<String> known =
            Set.of("mymod:casing_glass", "minecraft:planks", "minecraft:glass", "mymod:pipe");

        @Override
        public boolean registered(String block) {
            return known.contains(block);
        }

        @Override
        public String written(String block, String property, String value) {
            if (block.equals("mymod:pipe") && property.equals("level")) {
                return String.valueOf(Integer.parseInt(value));
            }
            return block.equals("mymod:casing_glass") && property.equals("variant")
                && (value.equals("steel") || value.equals("bronze")) ? value : null;
        }
    };

    private static final Match PIPES = (own, other) -> true;

    private List<ConnectedEntry> read(String mcmeta) {
        return SectionReader.read("test.png.mcmeta", (Map<?, ?>) Json.parse(mcmeta), plain,
            SectionReaderTest::texture, BLOCKS, name -> name.equals("mymod:pipes") ? PIPES : null, log::add);
    }

    private List<ConnectedEntry> section(String section) {
        return read("{\"quadrature:connected\": " + section + "}");
    }

    private List<ConnectedEntry> entry(String keys) {
        return section("{\"version\": 1, " + keys + "}");
    }

    private void refused(String section, String why) {
        log.clear();
        assertEquals(List.of(), section(section), section);
        assertEquals(1, log.size(), () -> section + " logged " + log);
        assertTrue(log.get(0).startsWith("test.png.mcmeta: entry 1 "), log.get(0));
        assertTrue(log.get(0).contains(why), () -> "expected \"" + why + "\" in " + log.get(0));
    }

    private void refusedEntry(String keys, String why) {
        refused("{\"version\": 1, " + keys + "}", why);
    }

    private List<ConnectedEntry> example(String name) throws IOException {
        try (InputStream stream = getClass().getResourceAsStream(name + ".png.mcmeta")) {
            return read(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void theBorderExample() throws IOException {
        ConnectedEntry entry = example("border").get(0);
        assertEquals(47, entry.tiles().length);
        assertEquals(ConnectedEntry.Covered.BREAK, entry.covered());
        assertEquals(null, entry.on());
        assertEquals(List.of(), log);
    }

    @Test
    void theFrameExample() throws IOException {
        ConnectedEntry entry = example("frame").get(0);
        // A transparent frame leaves the plain texture, which is the default fill.
        assertArrayEquals(PLAIN.data(), entry.tiles()[0].data());
        assertEquals(List.of(), log);
    }

    @Test
    void theCasingExample() throws IOException {
        ConnectedEntry entry = example("casing").get(0);
        assertEquals(ConnectedEntry.Covered.JOIN, entry.covered());
        assertEquals(0xff202020, entry.tiles()[0].at(0, 0));
        assertEquals(List.of(), log);
    }

    @Test
    void theListExample() throws IOException {
        List<ConnectedEntry> entries = example("list");
        assertEquals(2, entries.size());
        assertEquals(PIPES, entries.get(0).with());
        assertEquals(List.of(new BlockEntry("minecraft:planks", Map.of())), entries.get(1).on());
        assertEquals(List.of(), log);
    }

    @Test
    void everyKeyInItsGoodForms() {
        for (String keys : List.of(
            "\"border\": 1", "\"border\": 2", "\"border\": 1.0, \"join\": \"all\", \"covered\": \"break\"",
            "\"border\": 1, \"covered\": \"join\"", "\"border\": 1, \"with\": \"state\"",
            "\"border\": 1, \"with\": \"block\"", "\"border\": 1, \"with\": {}",
            "\"border\": 1, \"with\": {\"same\": []}", "\"border\": 1, \"with\": {\"blocks\": [\"minecraft:glass\"]}",
            "\"border\": 1, \"with\": {\"rule\": \"mymod:pipes\", \"_why\": \"x\"}", "\"border\": 1, \"_note\": {\"a\": 2}",
            "\"border\": 1, \"on\": []", "\"frame\": \"mymod:blocks/panel_frame\"",
            "\"frame\": \"mymod:blocks/panel_frame\", \"fill\": \"mymod:blocks/casing_fill\"")) {
            assertEquals(1, entry(keys).size(), keys + " " + log);
        }
        assertEquals(List.of(), log);
    }

    @Test
    void noSectionIsSilent() {
        assertEquals(List.of(), read("{\"animation\": {}}"));
        assertEquals(List.of(), section("[]"));
        assertEquals(List.of(), log);
    }

    private record Placed(String block, Map<String, String> properties, int word) implements Cell {
        @Override
        public Object state() {
            return List.of(block, properties);
        }

        @Override
        public String property(String name) {
            return properties.get(name);
        }
    }

    private static Placed casing(String variant, String lit, int word) {
        return new Placed("mymod:casing_glass", Map.of("variant", variant, "lit", lit), word);
    }

    private static final Placed OWN = casing("steel", "no", 1);
    private static final Placed LIT = casing("steel", "yes", 1);
    private static final Placed WORD = casing("steel", "no", 2);
    private static final Placed BRONZE = casing("bronze", "no", 1);
    private static final Placed GLASS = new Placed("minecraft:glass", Map.of(), 0);
    private static final Placed PLANKS = new Placed("minecraft:planks", Map.of(), 0);

    /** Which of the neighbors above a block like {@code OWN} joins under a {@code with}, or under none written. */
    private List<Cell> joined(String with) {
        Match match = entry("\"border\": 1" + (with == null ? "" : ", \"with\": " + with)).get(0).with();
        return java.util.stream.Stream.of(OWN, LIT, WORD, BRONZE, GLASS, PLANKS)
            .<Cell>map(other -> other)
            .filter(other -> match.matches(OWN, other))
            .toList();
    }

    @Test
    void whatEachWithJoins() {
        for (String state : new String[] {null, "\"state\"", "{}"}) {
            assertEquals(List.of(OWN), joined(state), state);
        }
        assertEquals(List.of(OWN, LIT, WORD, BRONZE), joined("\"block\""));
        assertEquals(List.of(OWN, LIT, WORD, BRONZE), joined("{\"same\": []}"));
        assertEquals(List.of(OWN, LIT, WORD), joined("{\"same\": [\"variant\"]}"));
        assertEquals(List.of(OWN, GLASS), joined("{\"blocks\": [\"minecraft:glass\"]}"));
        assertEquals(List.of(OWN, BRONZE), joined("{\"blocks\": [\"mymod:casing_glass[variant=bronze]\"]}"));
        assertEquals(List.of(), log);
    }

    @Test
    void whatOnAdmits() {
        ConnectedEntry entry =
            entry("\"border\": 1, \"on\": [\"minecraft:glass\", \"mymod:casing_glass[variant=bronze]\"]").get(0);
        assertEquals(List.of(false, true, true, false),
            List.of(entry.admits(OWN), entry.admits(BRONZE), entry.admits(GLASS), entry.admits(PLANKS)));
    }

    @Test
    void aValueIsKeptAsTheGameWritesIt() {
        ConnectedEntry entry = entry("\"border\": 1, \"on\": [\"mymod:pipe[level=07]\"]").get(0);
        assertTrue(entry.admits(new Placed("mymod:pipe", Map.of("level", "7"), 0)));
        assertEquals(List.of(), log);
    }

    @Test
    void everyRefusal() {
        refused("{\"border\": 1}", "no version");
        refused("{\"version\": 2, \"border\": 1}", "version");
        refused("{\"version\": \"1\", \"border\": 1}", "version");
        refused("1", "not an object");
        refused("null", "not an object");
        refused("[[]]", "not an object");
        refusedEntry("\"border\": 1, \"colour\": 1", "unknown key \"colour\"");
        for (String reserved : List.of("faces", "maps", "like", "tiles")) {
            refusedEntry("\"border\": 1, \"" + reserved + "\": 1", "unknown key");
        }
        refusedEntry("\"border\": 1, \"join\": \"above\"", "of \"join\"");
        refusedEntry("\"border\": 1, \"join\": \"diagonal\"", "of \"join\"");
        refusedEntry("\"border\": 1, \"covered\": \"Fold\"", "of \"covered\"");
        refusedEntry("\"border\": 1, \"with\": \"texture\"", "of \"with\"");
        refusedEntry("\"border\": 1, \"with\": 1", "of \"with\"");
        refusedEntry("\"border\": 1, \"with\": {\"texture\": true}", "unknown key");
        refusedEntry("\"border\": 1, \"with\": {\"rule\": \"mymod:pipes\", \"same\": []}", "stands alone");
        refusedEntry("\"border\": 1, \"with\": {\"rule\": 1}", "not a name");
        refusedEntry("\"border\": 1, \"with\": {\"rule\": \"mymod:wires\"}", "no rule mymod:wires can be declared");
        refusedEntry("\"border\": 1, \"with\": {\"same\": \"variant\"}", "not a list");
        refusedEntry("\"border\": 1, \"with\": {\"same\": [1]}", "not a string");
        refusedEntry("\"border\": 1, \"on\": \"minecraft:glass\"", "not a list");
        for (String block : List.of("glass", "minecraft:glass[]", "minecraft:glass[a]", "minecraft:glass[a=1,a=2]",
            "minecraft:glass[a=1,]", "Minecraft:Glass", "")) {
            refusedEntry("\"border\": 1, \"on\": [\"" + block + "\"]", "not a block");
        }
        refusedEntry("\"with\": \"block\"", "exactly one");
        refusedEntry("\"border\": 1, \"frame\": \"mymod:blocks/panel_frame\"", "exactly one");
        refusedEntry("\"border\": 1, \"fill\": \"mymod:blocks/casing_fill\"", "only with \"frame\"");
        refusedEntry("\"border\": 1.5", "whole number");
        refusedEntry("\"border\": \"1\"", "whole number");
        refusedEntry("\"border\": 0", "does not fit");
        refusedEntry("\"border\": 3", "does not fit");
        refusedEntry("\"frame\": 1", "not a texture's name");
        refusedEntry("\"frame\": \"mymod:blocks/missing\"", "cannot be read");
        refusedEntry("\"frame\": \"mymod:blocks/panel_frame\", \"fill\": {}", "exactly one of \"random\"");
        refusedEntry("\"frame\": \"mymod:blocks/casing_fill\"", "Source frame");
        refusedEntry("\"frame\": \"mymod:blocks/panel_frame\", \"fill\": \"mymod:blocks/casing_frame\"", "Source fill");
        refusedEntry("\"frame\": \"mymod:blocks/two_frames\"", "Source frame");
    }

    @Test
    void aTextureThatIsNotSquareOrNotEvenIsRefused() {
        plain = solid(8, 16, 0);
        refusedEntry("\"border\": 1", "not square");
        plain = solid(5, 5, 0);
        refusedEntry("\"frame\": \"mymod:blocks/panel_frame\"", "must be even");
    }

    @Test
    void anAnimationHoldsOrMatchesThePlainTexturesFrames() {
        plain = solid(SIZE, 2 * SIZE, 0xff101010);
        String animation = "{\"animation\": {}, \"quadrature:connected\": {\"version\": 1, ";
        for (String keys : List.of("\"border\": 1", "\"frame\": \"mymod:blocks/two_frames\"",
            "\"frame\": \"mymod:blocks/held_frame\"",
            "\"frame\": \"mymod:blocks/held_frame\", \"fill\": \"mymod:blocks/two_fills\"")) {
            List<ConnectedEntry> entries = read(animation + keys + "}}");
            assertEquals(1, entries.size(), keys + " " + log);
            assertTrue(entries.get(0).animated());
        }
        assertEquals(List.of(), read(animation + "\"frame\": \"mymod:blocks/three_frames\"}}"));
        assertTrue(log.get(0).contains("Source frame"), log.get(0));
    }

    @Test
    void coveredIsReadAsWritten() {
        assertEquals(ConnectedEntry.Covered.FOLD, entry("\"border\": 1, \"covered\": \"fold\"").get(0).covered());
        assertEquals(List.of(), log);
    }

    @Test
    void anUnusableEntryLeavesTheOthers() {
        List<ConnectedEntry> entries = section(
            "[{\"version\": 9}, {\"version\": 1, \"border\": 1}, {\"version\": 1, \"border\": 1, \"covered\": \"join\"}]");
        assertEquals(2, entries.size());
        assertEquals(ConnectedEntry.Covered.BREAK, entries.get(0).covered());
        assertEquals(1, log.size());
    }

    @Test
    void unregisteredBlocksAreIgnoredAndBadPropertiesAreLoggedOnce() {
        ConnectedEntry absent = entry("\"border\": 1, \"on\": [\"other:block\", \"other:block[a=b]\"]").get(0);
        assertEquals(List.of(), absent.on());
        assertEquals(List.of(), log);
        List<ConnectedEntry> entries = section("""
            [{"version": 1, "border": 1, "on": ["mymod:casing_glass[variant=iron]", "mymod:casing_glass[variant=steel]"]},
             {"version": 1, "border": 1, "on": ["mymod:casing_glass[variant=iron]"]}]""");
        assertEquals(List.of(new BlockEntry("mymod:casing_glass", Map.of("variant", "steel"))), entries.get(0).on());
        assertEquals(List.of(), entries.get(1).on());
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("never matches"), log.get(0));
    }

    private static final String STONES = "\"random\": [\"mymod:blocks/stone\", \"mymod:blocks/stone_b\"]";
    private static final String MURAL = "\"repeat\": \"mymod:blocks/mural\", \"size\": [3, 2]";

    private static String none(String fill) {
        return "\"join\": \"none\", \"fill\": {" + fill + "}";
    }

    @Test
    void theExamplesOfTheNewStyles() throws IOException {
        assertEquals(List.of(Join.HORIZONTAL), example("horizontal").stream().map(ConnectedEntry::join).toList());
        assertEquals(4, example("vertical").get(0).tiles().length);
        ConnectedEntry random = example("random").get(0);
        assertEquals(List.of(0xff000001, 0xff000002, 0xff000003),
            Arrays.stream(random.tiles()).map(tile -> tile.at(0, 0)).toList());
        assertEquals(6, example("repeat").get(0).tiles().length);
        List<ConnectedEntry> casing = example("fallback");
        assertEquals(List.of(2 * 47, 47), casing.stream().map(entry -> entry.tiles().length).toList());
        assertEquals(List.of(), log);
    }

    @Test
    void everyRefusalOfTheNewKeys() {
        for (String key : List.of("\"border\": 1", "\"frame\": \"mymod:blocks/panel_frame\"", "\"with\": \"block\"",
            "\"covered\": \"break\"")) {
            refusedEntry(none(STONES) + ", " + key, "does not go with");
        }
        refusedEntry("\"join\": \"none\"", "needs an object \"fill\"");
        refusedEntry("\"join\": \"none\", \"fill\": \"mymod:blocks/stone\"", "needs an object \"fill\"");
        refusedEntry("\"fill\": {" + STONES + "}", "exactly one of \"border\"");
        refusedEntry("\"border\": 1, \"fill\": {" + STONES + "}", "only with \"frame\"");
        refusedEntry("\"join\": \"horizontal\", \"border\": 1, \"fill\": {" + STONES + "}", "only with \"frame\"");
        refusedEntry(none(""), "exactly one of \"random\"");
        refusedEntry(none(STONES + ", " + MURAL), "exactly one of \"random\"");
        refusedEntry(none(STONES + ", \"turn\": true"), "unknown key");
        for (String random : List.of("[]", "\"mymod:blocks/stone\"",
            "[" + "\"mymod:blocks/stone\",".repeat(16) + "\"mymod:blocks/stone\"]")) {
            refusedEntry(none("\"random\": " + random), "list of 1 to 16");
        }
        refusedEntry(none("\"random\": [1]"), "not a texture's name");
        refusedEntry(none("\"random\": [\"mymod:blocks/missing\"]"), "cannot be read");
        refusedEntry(none("\"random\": [\"mymod:blocks/wide\"]"), "must be 1 x 1 tiles");
        refusedEntry(none("\"random\": [\"mymod:blocks/two_fills\"]"), "must be 1 x 1 tiles");
        for (String weights : List.of("[1]", "[1, 2, 3]", "1")) {
            refusedEntry(none(STONES + ", \"weights\": " + weights), "one number for each");
        }
        for (String weights : List.of("[0, 1]", "[1, 1001]", "[1.5, 1]", "[\"1\", 1]")) {
            refusedEntry(none(STONES + ", \"weights\": " + weights), "a weight is not a whole number");
        }
        for (String seed : List.of("-1", "2147483648", "0.5", "\"4\"")) {
            refusedEntry(none(STONES + ", \"seed\": " + seed), "\"seed\" is not a whole number");
        }
        refusedEntry(none(STONES + ", \"per\": \"side\""), "of \"per\"");
        for (String key : List.of("\"weights\": [1]", "\"seed\": 1", "\"per\": \"face\"")) {
            refusedEntry(none(MURAL + ", " + key), "only with \"random\"");
        }
        refusedEntry(none(STONES + ", \"size\": [1, 1]"), "only with \"repeat\"");
        refusedEntry(none("\"repeat\": [\"mymod:blocks/mural\"], \"size\": [3, 2]"), "not a texture's name");
        for (String size : List.of("", ", \"size\": [3]", ", \"size\": 3")) {
            refusedEntry(none("\"repeat\": \"mymod:blocks/mural\"" + size), "needs \"size\"");
        }
        for (String size : List.of("[0, 2]", "[17, 1]", "[1.5, 2]")) {
            refusedEntry(none("\"repeat\": \"mymod:blocks/mural\", \"size\": " + size), "a number of \"size\"");
        }
        refusedEntry(none("\"repeat\": \"mymod:blocks/mural\", \"size\": [9, 8]"), "at most 64");
        refusedEntry(none("\"repeat\": \"mymod:blocks/mural\", \"size\": [2, 3]"), "must be 2 x 3 tiles");
        plain = solid(SIZE, 2 * SIZE, 0);
        log.clear();
        assertEquals(List.of(), read("{\"animation\": {}, \"quadrature:connected\": {\"version\": 1, "
            + none("\"repeat\": \"mymod:blocks/mural_three\", \"size\": [3, 2]") + "}}"));
        assertTrue(log.get(0).contains("for 1 frame or 2"), log::toString);
    }

    /** Each cell of a sheet is one picture, in reading order, with the plain texture's frames or one held. */
    @Test
    void theCellsOfASheetAreCutFrameByFrame() {
        for (String sheet : List.of("mural", "mural_moving")) {
            plain = solid(SIZE, 2 * SIZE, 0);
            List<ConnectedEntry> entries = read("{\"animation\": {}, \"quadrature:connected\": {\"version\": 1, "
                + none("\"repeat\": \"mymod:blocks/" + sheet + "\", \"size\": [3, 2]") + "}}");
            Pixels[] tiles = entries.get(0).tiles();
            assertEquals(6, tiles.length, log.toString());
            for (int cell = 0; cell < 6; cell++) {
                assertEquals(2 * SIZE, tiles[cell].height());
                for (int frame = 0; frame < 2; frame++) {
                    int drawn = sheet.equals("mural") ? 0 : frame;
                    assertEquals(muralPixel(drawn, cell, 3, 2), tiles[cell].at(3, frame * SIZE + 2));
                }
            }
        }
    }

    /** The limits count an entry from its keys alone, as many tiles as it composes. */
    @Test
    void theSizeAsWrittenIsTheSizeRead() {
        for (String keys : List.of("\"border\": 1", "\"join\": \"horizontal\", \"border\": 1",
            "\"join\": \"vertical\", \"frame\": \"mymod:blocks/panel_frame\", \"fill\": {" + STONES + "}",
            "\"frame\": \"mymod:blocks/panel_frame\", \"fill\": {" + MURAL + "}", none(STONES), none(MURAL))) {
            SectionReader.Size size = SectionReader.size(Json.parse("{" + keys + "}"));
            assertEquals(entry(keys).get(0).tiles().length, size.pictures() * size.tiles(), keys + " " + log);
        }
        String sixteen = "\"random\": [" + "\"mymod:blocks/stone\",".repeat(15) + "\"mymod:blocks/stone\"]";
        assertEquals(new SectionReader.Size(16, 47),
            SectionReader.size(Json.parse("{\"frame\": \"x\", \"fill\": {" + sixteen + "}}")));
        assertEquals(new SectionReader.Size(16, 1), SectionReader.size(Json.parse("{" + none(sixteen) + "}")));
        // A product below one, even one that wraps to a large int, counts as one picture.
        assertEquals(new SectionReader.Size(1, 47), SectionReader.size(
            Json.parse("{\"fill\": {\"repeat\": \"x\", \"size\": [-65536, 65535]}}")));
    }

    @Test
    void aSheetOfTheMostTilesIsTaken() {
        ConnectedEntry entry = entry(none("\"repeat\": \"mymod:blocks/mural_most\", \"size\": [8, 8]")).get(0);
        assertEquals(64, entry.tiles().length);
        assertEquals(List.of(), log);
    }

    @Test
    void theSeedPerAndWeightsWrittenAreThosePickedWith() {
        picksAs(Variation.random(new int[] {1, 1}, 0, false), STONES);
        picksAs(Variation.random(new int[] {3, 1}, 9, true), STONES + ", \"weights\": [3, 1], \"seed\": 9, \"per\": \"face\"");
    }

    private void picksAs(Variation expected, String fill) {
        Variation read = entry(none(fill)).get(0).variation();
        FaceFrame frame = new FaceFrame(1, 0, 0, 0, -1, 0);
        for (int x = -8; x < 8; x++) {
            for (int y = -8; y < 8; y++) {
                for (int side = 0; side < 6; side++) {
                    assertEquals(expected.pick(x, y, 3, frame, side), read.pick(x, y, 3, frame, side), fill);
                }
            }
        }
    }

    /** The tiles of a join by two sides are those of the join by all for the same neighbors, pixel for pixel. */
    @Test
    void theTilesOfOneAxisAreThoseOfAll() {
        for (String art : List.of("\"border\": 2", "\"frame\": \"mymod:blocks/casing_frame\"")) {
            Pixels[] all = entry(art).get(0).tiles();
            for (Join join : List.of(Join.HORIZONTAL, Join.VERTICAL)) {
                Pixels[] two = entry(art + ", \"join\": \"" + join.name().toLowerCase(java.util.Locale.ROOT) + "\"")
                    .get(0).tiles();
                int first = join == Join.HORIZONTAL ? TileCases.RIGHT : TileCases.BOTTOM;
                int second = join == Join.HORIZONTAL ? TileCases.LEFT : TileCases.TOP;
                int[] masks = {0, first, second, first | second};
                assertEquals(4, two.length);
                for (int place = 0; place < 4; place++) {
                    assertArrayEquals(all[TileCases.of(masks[place])].data(), two[place].data(), art + " " + place);
                    assertEquals(place, join.place(TileCases.of(masks[place])));
                }
            }
        }
        assertEquals(List.of(), log);
    }

    /** Textures of different names picked with the same numbers pick the same picture, so a glow follows its face. */
    @Test
    void aGlowPicksItsFacesPicture() {
        String fill = "\"weights\": [5, 1], \"seed\": 9, \"per\": \"face\", \"random\": ";
        Variation face = entry(none(fill + "[\"mymod:blocks/stone\", \"mymod:blocks/stone_b\"]")).get(0).variation();
        Variation glow = entry(none(fill + "[\"mymod:blocks/casing_a\", \"mymod:blocks/casing_b\"]")).get(0).variation();
        FaceFrame frame = new FaceFrame(1, 0, 0, 0, -1, 0);
        java.util.Random random = new java.util.Random(1);
        for (int i = 0; i < 10_000; i++) {
            int x = random.nextInt(2000) - 1000;
            int y = random.nextInt(2000) - 1000;
            int z = random.nextInt(2000) - 1000;
            int side = random.nextInt(6);
            assertEquals(face.pick(x, y, z, frame, side), glow.pick(x, y, z, frame, side));
        }
    }
}

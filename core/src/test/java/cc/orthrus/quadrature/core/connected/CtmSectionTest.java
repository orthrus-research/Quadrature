package cc.orthrus.quadrature.core.connected;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.stage.Json;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The older {@code ctm} sections that are read, each kind of file met, and the ones that are not. */
class CtmSectionTest {

    private static final int SIZE = 8;
    private static final Pixels PLAIN = numbered(SIZE, SIZE, 0x100);
    private static final Pixels SHEET = numbered(2 * SIZE, 2 * SIZE, 0x1000);

    private static final SectionReader.Blocks BLOCKS = new SectionReader.Blocks() {
        @Override
        public boolean registered(String block) {
            return block.equals("mymod:lamp");
        }

        @Override
        public String written(String block, String property, String value) {
            return null;
        }
    };

    private static Pixels numbered(int width, int height, int from) {
        int[] data = new int[width * height];
        for (int i = 0; i < data.length; i++) {
            data[i] = 0xff000000 | from + i;
        }
        return new Pixels(width, height, data);
    }

    private static Map<?, ?> file(String name) throws IOException {
        try (InputStream stream = CtmSectionTest.class.getResourceAsStream(name + ".png.mcmeta")) {
            return (Map<?, ?>) Json.parse(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    private static Map<?, ?> section(String keys) {
        return (Map<?, ?>) Json.parse("{\"ctm\": " + keys + "}");
    }

    private static Map<?, ?> sheet(String more) {
        return section("{\"ctm_version\": 1, \"type\": \"CTM\", \"textures\": [\"mymod:blocks/sheet\"]" + more + "}");
    }

    private static ConnectedEntry entry(CtmSection section) {
        return section.entry(PLAIN, 1, name -> name.equals("mymod:blocks/sheet") ? SHEET : null, BLOCKS);
    }

    @Test
    void theKindsThatConnectAreRead() throws IOException {
        for (String name : List.of("ctm-lamp", "ctm-lamp-cutout")) {
            assertEquals(new CtmSection("mymod:blocks/sheet", ConnectedEntry.Covered.FOLD, false, List.of("mymod:lamp")),
                CtmSection.parse(file(name)), name);
        }
        for (String name : List.of("ctm-casing", "ctm-glow", "ctm-glass")) {
            assertEquals(new CtmSection("mymod:blocks/sheet", ConnectedEntry.Covered.JOIN, false, List.of()), CtmSection.parse(file(name)), name);
        }
        assertEquals("mymod:blocks/screen", CtmSection.parse(file("ctm-animated")).sheet());
    }

    @Test
    void theKindsThatJoinNothingAreNot() throws IOException {
        for (String name : List.of("ctm-light-only", "ctm-normal")) {
            Map<?, ?> mcmeta = file(name);
            assertThrows(IllegalArgumentException.class, () -> CtmSection.parse(mcmeta), name);
        }
    }

    @Test
    void whatIsNotUnderstoodIsRefused() {
        List<Map<?, ?>> refused = List.of(
            section("[]"),
            section("{\"type\": \"CTM\", \"textures\": [\"a:b\"]}"),
            section("{\"ctm_version\": 2, \"type\": \"CTM\", \"textures\": [\"a:b\"]}"),
            section("{\"ctm_version\": 1, \"type\": \"CTMH\", \"textures\": [\"a:b\"]}"),
            section("{\"ctm_version\": 1, \"type\": \"CTM\"}"),
            section("{\"ctm_version\": 1, \"type\": \"CTM\", \"textures\": []}"),
            section("{\"ctm_version\": 1, \"type\": \"CTM\", \"textures\": [\"a:b\", \"a:c\"]}"),
            section("{\"ctm_version\": 1, \"type\": \"CTM\", \"textures\": [3]}"),
            sheet(", \"proxy\": \"a:b\""),
            sheet(", \"extra\": []"),
            sheet(", \"extra\": {\"random\": 2}"),
            sheet(", \"extra\": {\"connect_inside\": \"yes\"}"),
            sheet(", \"extra\": {\"ignore_states\": 1}"),
            sheet(", \"extra\": {\"connect_to\": {\"block\": \"mymod:lamp\"}}"),
            sheet(", \"extra\": {\"connect_to\": [\"mymod:lamp\"]}"),
            sheet(", \"extra\": {\"connect_to\": [{\"block\": \"mymod:lamp\", \"meta\": 1}]}"),
            sheet(", \"extra\": {\"connect_to\": [{\"block\": \"lamp\"}]}"));
        for (Map<?, ?> mcmeta : refused) {
            assertThrows(IllegalArgumentException.class, () -> CtmSection.parse(mcmeta), mcmeta.toString());
        }
    }

    @Test
    void theEntryIsTheCompactSheets() throws IOException {
        ConnectedEntry entry = entry(CtmSection.parse(file("ctm-casing")));
        Pixels[] expected = TileComposer.compose(ArtLayout.compactSheet(), SIZE, 1, List.of(PLAIN, SHEET));
        for (int i = 0; i < TileCases.COUNT; i++) {
            assertArrayEquals(expected[i].data(), entry.tiles()[i].data());
        }
        assertEquals(ConnectedEntry.Covered.JOIN, entry.covered());
        assertNull(entry.on());
        assertFalse(entry.animated());
    }

    @Test
    void joiningFollowsTheStatesAndTheBlocksNamed() {
        Cell lamp = cell("mymod:lamp", "off", 0);
        Cell lit = cell("mymod:lamp", "on", 0);
        Cell casing = cell("mymod:casing", "a", 0);
        Cell other = cell("mymod:casing", "b", 0);
        Cell kind = cell("mymod:casing", "a", 1);

        ConnectedEntry plain = entry(CtmSection.parse(sheet("")));
        assertEquals(ConnectedEntry.Covered.FOLD, plain.covered());
        assertTrue(plain.with().matches(casing, casing));
        assertFalse(plain.with().matches(casing, other));
        assertFalse(plain.with().matches(casing, kind));
        assertFalse(plain.with().matches(casing, lamp));

        ConnectedEntry ignoring = entry(CtmSection.parse(sheet(", \"extra\": {\"ignore_states\": true}")));
        assertTrue(ignoring.with().matches(casing, other));
        assertTrue(ignoring.with().matches(casing, kind));
        assertFalse(ignoring.with().matches(casing, lamp));

        ConnectedEntry named = entry(CtmSection.parse(sheet(
            ", \"extra\": {\"connect_to\": [{\"block\": \"mymod:lamp\"}, {\"block\": \"other:absent\"}]}")));
        assertTrue(named.with().matches(lamp, lit));
        assertTrue(named.with().matches(casing, lamp));
        assertFalse(named.with().matches(casing, other));
    }

    @Test
    void artThatDoesNotFitIsRefused() {
        CtmSection section = CtmSection.parse(sheet(""));
        assertThrows(IllegalArgumentException.class, () -> section.entry(PLAIN, 1, name -> null, BLOCKS));
        assertThrows(IllegalArgumentException.class, () -> section.entry(PLAIN, 1, name -> PLAIN, BLOCKS));
        assertThrows(IllegalArgumentException.class,
            () -> section.entry(numbered(SIZE, SIZE + 2, 0), 1, name -> SHEET, BLOCKS));
    }

    @Test
    void anAnimatedPlainTextureTakesASheetOfAsManyFramesOrOne() {
        CtmSection section = CtmSection.parse(sheet(""));
        Pixels plain = numbered(SIZE, 2 * SIZE, 0);
        for (Pixels art : List.of(SHEET, numbered(2 * SIZE, 4 * SIZE, 1))) {
            ConnectedEntry entry = section.entry(plain, 2, name -> art, BLOCKS);
            Pixels[] expected = TileComposer.compose(ArtLayout.compactSheet(), SIZE, 2, List.of(plain, art));
            for (int i = 0; i < TileCases.COUNT; i++) {
                assertArrayEquals(expected[i].data(), entry.tiles()[i].data());
            }
            assertTrue(entry.animated());
        }
        assertThrows(IllegalArgumentException.class,
            () -> section.entry(plain, 2, name -> numbered(2 * SIZE, 6 * SIZE, 1), BLOCKS));
    }

    private static Cell cell(String block, String state, int word) {
        return new Cell() {
            @Override
            public String block() {
                return block;
            }

            @Override
            public Object state() {
                return state;
            }

            @Override
            public String property(String name) {
                return null;
            }

            @Override
            public int word() {
                return word;
            }
        };
    }
}

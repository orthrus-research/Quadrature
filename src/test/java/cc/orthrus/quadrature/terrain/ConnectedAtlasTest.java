package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import cc.orthrus.quadrature.core.connected.SectionReader;
import cc.orthrus.quadrature.core.connected.TileCases;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.imageio.ImageIO;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.FallbackResourceManager;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a stitching finds and keeps within the limits, and that each stitching replaces the last one whole. */
class ConnectedAtlasTest {

    private static final String BORDER = "{\"quadrature:connected\": {\"version\": 1, \"border\": 1}}";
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
    private final FallbackResourceManager resources = new FallbackResourceManager(new MetadataSerializer());
    private final List<String> log = new ArrayList<>();

    @BeforeEach
    void addPack() {
        resources.addResourcePack(new FolderResourcePack(pack.toFile()));
    }

    @AfterEach
    void leaveNoTable() {
        AtlasGeneration.publish(new AtlasGeneration(null));
    }

    private String texture(String name, int width, int height, String mcmeta) throws IOException {
        Path textures = Files.createDirectories(pack.resolve("assets/mymod/textures/blocks"));
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB), "png",
            textures.resolve(name + ".png").toFile());
        if (mcmeta != null) {
            Files.writeString(textures.resolve(name + ".png.mcmeta"), mcmeta);
        }
        return "mymod:blocks/" + name;
    }

    private Map<String, ConnectedAtlas.Tiles> find(List<String> names, int mostTextures, long mostBytes) {
        return ConnectedAtlas.find(resources, "textures", names, Map.of(), 4, mostTextures, ConnectedAtlas.MOST_TILES, mostBytes, 0, false, BLOCKS, log::add);
    }

    private static String ctm(String sheet) {
        return "{\"ctm\": {\"ctm_version\": 1, \"type\": \"CTM\", \"textures\": [\"mymod:blocks/" + sheet
            + "\"]}}";
    }

    @Test
    void anOlderSectionIsReadFromItsSheet() throws IOException {
        texture("sheet", 32, 32, null);
        List<String> names = List.of(texture("a", 16, 16, ctm("sheet")));
        ConnectedAtlas.Tiles made = find(names, 256, 64 << 20).get("mymod:blocks/a");
        assertEquals(1, made.entries().size());
        assertEquals(TileCases.COUNT, made.tiles()[0].length);
        assertEquals(List.of(), log);
    }

    @Test
    void ourOwnSectionWinsOverAnOlderOne() throws IOException {
        texture("sheet", 32, 32, null);
        String both = "{\"quadrature:connected\": {\"version\": 1, \"border\": 1, \"covered\": \"join\"}, "
            + ctm("sheet").substring(1);
        String ourBad = "{\"quadrature:connected\": {\"version\": 2}, " + ctm("sheet").substring(1);
        List<String> names = List.of(texture("a", 16, 16, both), texture("b", 16, 16, ourBad));
        for (boolean installed : new boolean[] {false, true}) {
            log.clear();
            Map<String, ConnectedAtlas.Tiles> found =
                ConnectedAtlas.find(resources, "textures", names, Map.of(), 4, 256, ConnectedAtlas.MOST_TILES, 64 << 20, 0, installed, BLOCKS, log::add);
            assertEquals(List.of("mymod:blocks/a"), List.copyOf(found.keySet()));
            assertEquals(ConnectedEntry.Covered.JOIN, found.get("mymod:blocks/a").entries().get(0).covered());
            assertEquals(1, log.size(), log.toString());
            assertTrue(log.get(0).contains("its version is not 1"), log.get(0));
        }
    }

    @Test
    void theOlderSectionsAreLeftToTheCtmModWithOneLine() throws IOException {
        texture("sheet", 32, 32, null);
        List<String> names = List.of(texture("a", 16, 16, ctm("sheet")), texture("b", 16, 16, ctm("sheet")),
            texture("c", 16, 16, BORDER));
        Map<String, ConnectedAtlas.Tiles> found =
            ConnectedAtlas.find(resources, "textures", names, Map.of(), 4, 256, ConnectedAtlas.MOST_TILES, 64 << 20, 0, true, BLOCKS, log::add);
        assertEquals(List.of("mymod:blocks/c"), List.copyOf(found.keySet()));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("2 ctm sections are left"), log.get(0));
    }

    @Test
    void theOlderSectionsThatAreNotReadShareOneLine() throws IOException {
        texture("sheet", 32, 32, null);
        texture("small", 16, 16, null);
        List<String> names = List.of(texture("a", 16, 16, ctm("absent")), texture("b", 16, 16, ctm("small")),
            texture("c", 16, 16, "{\"ctm\": {\"ctm_version\": 1, \"extra\": {\"light\": 15}}}"),
            texture("d", 16, 18, ctm("sheet")), texture("e", 16, 16, ctm("sheet")));
        assertEquals(List.of("mymod:blocks/e"), List.copyOf(find(names, 256, 64 << 20).keySet()));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("4 ctm sections are not read"), log.get(0));
        assertTrue(log.get(0).contains("a.png.mcmeta"), log.get(0));
    }

    /** An atlas holding a plain sprite for each name and the tiles, as the game stitches them. */
    private static Map<String, TextureAtlasSprite> stitch(Map<String, ConnectedAtlas.Tiles> found) {
        Map<String, TextureAtlasSprite> atlas = new HashMap<>();
        found.forEach((name, made) -> {
            atlas.put(name, new ConnectedQuads.Sprite(name, 0, 0));
            for (TextureAtlasSprite sprite : made.sprites()) {
                atlas.put(sprite.getIconName(), sprite);
            }
        });
        return atlas;
    }

    @Test
    void onlyTexturesWithASectionGetTiles() throws IOException {
        List<String> names = List.of(texture("a", 16, 16, BORDER), texture("b", 16, 16, null), "mymod:blocks/absent");
        Map<String, ConnectedAtlas.Tiles> found = find(names, 256, 64 << 20);
        assertEquals(List.of("mymod:blocks/a"), List.copyOf(found.keySet()));
        ConnectedTile tile = found.get("mymod:blocks/a").tiles()[0][TileCases.COUNT - 1];
        assertEquals("quadrature:connected/mymod/blocks/a/0/46", tile.getIconName());
        assertEquals(5, tile.getFrameTextureData(0).length);
        assertEquals(256, tile.getFrameTextureData(0)[0].length);
        assertEquals(0, found.get("mymod:blocks/a").entries().get(0).tiles().length);
        assertEquals(List.of(), log);
    }

    /** A rule entry is read where the mod interface takes its name. */
    @Test
    void anEntryNamingARuleIsTakenWhereModsCanDeclareIt() throws Exception {
        Field current = ModInterfaces.class.getDeclaredField("current");
        current.setAccessible(true);
        Object before = current.get(null);
        Connections connections = (Connections) Proxy.newProxyInstance(Connections.class.getClassLoader(),
            new Class<?>[] {Connections.class}, (proxy, method, arguments) -> {
                assertEquals("takes", method.getName());
                return arguments[0].equals("mymod:wires");
            });
        current.set(null, Proxy.newProxyInstance(ModInterface.class.getClassLoader(),
            new Class<?>[] {ModInterface.class}, (proxy, method, arguments) -> connections));
        try {
            List<String> names = List.of(texture("a", 16, 16,
                "{\"quadrature:connected\": {\"version\": 1, \"border\": 1, \"with\": {\"rule\": \"mymod:wires\"}}}"));
            assertEquals(new Match.Rule("mymod:wires"),
                find(names, 256, 64 << 20).get("mymod:blocks/a").entries().get(0).with());
        } finally {
            current.set(null, before);
        }
    }

    @Test
    void texturesBeyondTheCountStayPlainWithOneLine() throws IOException {
        List<String> names = new ArrayList<>();
        for (String name : List.of("e", "d", "c", "b", "a")) {
            names.add(texture(name, 16, 16, BORDER));
        }
        assertEquals(List.of("mymod:blocks/a", "mymod:blocks/b"), List.copyOf(find(names, 2, 64 << 20).keySet()));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("3 stay plain"), log.get(0));
    }

    @Test
    void aTextureBeyondTheBytesStaysPlainAndASmallerOneStillFits() throws IOException {
        List<String> names = List.of(texture("a", 16, 16, BORDER), texture("b", 64, 64, BORDER), texture("c", 16, 16, BORDER));
        long small = TileCases.COUNT * ConnectedAtlas.bytes(16, 16, 4);
        assertEquals(47 * 4 * (256 + 64 + 16 + 4 + 1), small);
        assertEquals(List.of("mymod:blocks/a", "mymod:blocks/c"), List.copyOf(find(names, 256, 2 * small).keySet()));
        assertEquals(1, log.size(), log.toString());
        log.clear();
        assertEquals(1, find(names, 256, 2 * small - 1).size());
        assertTrue(log.get(0).contains("2 stay plain"), log.get(0));
    }

    @Test
    void theEntriesAsWrittenAreHeldToTheBytesBeforeAnyIsComposed() throws IOException {
        String entry = "{\"version\": 1, \"border\": 1}";
        String three = "{\"quadrature:connected\": [" + entry + ", " + entry + ", " + entry + ", {\"version\": 2}]}";
        List<String> names = List.of(texture("a", 16, 16, three));
        long one = TileCases.COUNT * ConnectedAtlas.bytes(16, 16, 4);
        assertEquals(3, find(names, 256, 4 * one).get("mymod:blocks/a").entries().size());
        log.clear();
        assertEquals(Map.of(), find(names, 256, 4 * one - 1));
        // Nothing of the section was read, so nothing was said of its entry that cannot be used.
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("1 stay plain"), log.get(0));
    }

    @Test
    void onlyATextureThatWouldBeDrawnJoinedCountsAsBeyondTheCount() throws IOException {
        List<String> names = List.of(texture("a", 16, 16, BORDER), texture("b", 16, 18, BORDER),
            texture("c", 16, 16, "{\"quadrature:connected\": {\"version\": 2}}"), texture("d", 16, 16, BORDER));
        assertEquals(List.of("mymod:blocks/a"), List.copyOf(find(names, 1, 64 << 20).keySet()));
        assertEquals(3, log.size(), log.toString());
        assertTrue(log.stream().anyMatch(line -> line.contains("not square")), log.toString());
        assertTrue(log.stream().anyMatch(line -> line.contains("1 stay plain")), log.toString());
    }

    @Test
    void theTableHoldsWhatWasStitchedWholeAndLetsThePixelsGo() throws IOException {
        Map<String, ConnectedAtlas.Tiles> found = find(List.of(texture("a", 16, 16, BORDER), texture("b", 16, 16, BORDER),
            texture("c", 16, 16, BORDER)), 256, 64 << 20);
        Map<String, TextureAtlasSprite> atlas = stitch(found);
        TextureAtlasSprite missing = new ConnectedQuads.Sprite("missingno", 0, 0);
        atlas.remove("mymod:blocks/b");
        atlas.remove("quadrature:connected/mymod/blocks/c/0/7");
        Map<TextureAtlasSprite, ConnectedTexture> textures =
            ConnectedAtlas.stitched(found, name -> atlas.getOrDefault(name, missing));
        assertEquals(1, textures.size());
        ConnectedTexture texture = textures.get(atlas.get("mymod:blocks/a"));
        assertSame(atlas.get("quadrature:connected/mymod/blocks/a/0/3"), texture.tiles()[0][3]);
        for (ConnectedAtlas.Tiles made : found.values()) {
            for (ConnectedTile tile : made.tiles()[0]) {
                assertEquals(0, tile.getFrameCount());
            }
        }
        // What distant terrain colors by was taken before the pixels went.
        assertEquals(16, texture.far()[0].stored().width());
    }

    @Test
    void everyStitchingHandsTerrainWhatItMade() throws IOException {
        Map<String, ConnectedAtlas.Tiles> found = find(List.of(texture("a", 16, 16, BORDER)), 256, 64 << 20);
        Map<String, TextureAtlasSprite> atlas = stitch(found);
        ConnectedAtlas.publish(found, atlas::get);
        AtlasGeneration joined = AtlasGeneration.current();
        assertEquals(1, joined.connected.size());
        ConnectedAtlas.publish(Map.of(), atlas::get);
        assertNotSame(joined, AtlasGeneration.current());
        assertNull(AtlasGeneration.current().connected);
    }

    @Test
    void aSpriteWithALoaderOfItsOwnIsNotLookedAt() {
        TextureAtlasSprite finder = new ConnectedQuads.Sprite("finder", 0, 0);
        TextureAtlasSprite loaded = new TextureAtlasSprite("mymod:blocks/loaded") {
            @Override
            public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
                return true;
            }
        };
        Map<String, TextureAtlasSprite> registered = Map.of("mymod:blocks/a", new ConnectedQuads.Sprite("mymod:blocks/a", 0, 0),
            "mymod:blocks/loaded", loaded, "quadrature:connected", finder);
        assertEquals(List.of("mymod:blocks/a"), ConnectedAtlas.pictured(registered, finder, resources));
    }

    @Test
    void eachStitchingStartsAnew() throws IOException {
        List<String> names = List.of(texture("a", 16, 16, BORDER));
        AtlasGeneration last = AtlasGeneration.current();
        for (int reload = 0; reload < 5; reload++) {
            Map<String, ConnectedAtlas.Tiles> found = find(names, 256, 64 << 20);
            Map<String, TextureAtlasSprite> atlas = stitch(found);
            AtlasGeneration.publish(new AtlasGeneration(new ConnectedTable(ConnectedAtlas.stitched(found, atlas::get))));
            AtlasGeneration now = AtlasGeneration.current();
            assertNotSame(last, now);
            // Neither a rectangle's number, a texture, a face nor a quad of the atlas before is left.
            assertEquals(0, now.rectangles.count());
            assertEquals(1, now.connected.size());
            assertEquals(0, now.connected.quads.facesKept());
            TextureAtlasSprite plain = atlas.get("mymod:blocks/a");
            if (last.connected != null) {
                assertNull(last.connected.of(plain));
            }
            now.rectangles.cache().number(0, 0, reload + 1, 1);
            now.connected.quads.face(ConnectedQuads.quad(plain, net.minecraft.util.EnumFacing.SOUTH, ConnectedQuads.SOUTH),
                now.connected.of(plain)).tile(0, 0);
            last = now;
        }
    }

    @Test
    void aReaderSeesARectangleNumberingAndItsTableTogether() throws Exception {
        ConnectedTable[] tables = {new ConnectedTable(Map.of()), new ConnectedTable(Map.of())};
        AtlasGeneration[] made = {new AtlasGeneration(tables[0]), new AtlasGeneration(tables[1])};
        AtlasGeneration.publish(made[0]);
        AtomicBoolean done = new AtomicBoolean();
        AtomicReference<String> wrong = new AtomicReference<>();
        Thread reader = new Thread(() -> {
            while (!done.get()) {
                AtlasGeneration seen = AtlasGeneration.current();
                int which = seen.connected == tables[0] ? 0 : 1;
                if (seen.rectangles != made[which].rectangles) {
                    wrong.set("a mixture of two atlases");
                }
            }
        });
        reader.start();
        for (int i = 0; i < 100_000; i++) {
            AtlasGeneration.publish(made[i & 1]);
        }
        done.set(true);
        reader.join();
        assertNull(wrong.get());
    }

    private static String section(String keys) {
        return "{\"quadrature:connected\": {\"version\": 1, " + keys + "}}";
    }

    private static String sixteen(String name) {
        return "\"random\": [" + ("\"" + name + "\",").repeat(15) + "\"" + name + "\"]";
    }

    /** Each entry counts its pictures times the tiles its join has, and one beyond the limit stays plain. */
    @Test
    void theTilesAreCountedAsWritten() throws IOException {
        texture("frame", 64, 16, null);
        String stone = texture("stone", 16, 16, null);
        String all = texture("a", 16, 16,
            section("\"frame\": \"mymod:blocks/frame\", \"fill\": {" + sixteen(stone) + "}"));
        String none = texture("b", 16, 16, section("\"join\": \"none\", \"fill\": {" + sixteen(stone) + "}"));
        List<String> names = List.of(all, none);
        Map<String, ConnectedAtlas.Tiles> found = ConnectedAtlas.find(resources, "textures", names, Map.of(), 4, 256,
            752 + 16, 64 << 20, 0, false, BLOCKS, log::add);
        assertEquals(752, found.get(all).tiles()[0].length);
        assertEquals(16, found.get(none).tiles()[0].length);
        assertEquals(List.of(), log);
        found = ConnectedAtlas.find(resources, "textures", names, Map.of(), 4, 256, 751, 64 << 20, 0, false, BLOCKS,
            log::add);
        assertEquals(List.of(none), List.copyOf(found.keySet()));
        assertEquals(1, log.size(), log.toString());
        assertTrue(log.get(0).contains("1 stay plain") && log.get(0).contains("751 tiles"), log.get(0));
        // What the second took once read is what is counted against the third: 16 tiles, not 16 times 47.
        String third = texture("c", 16, 16, section("\"join\": \"none\", \"fill\": {" + sixteen(stone) + "}"));
        log.clear();
        found = ConnectedAtlas.find(resources, "textures", List.of(all, none, third), Map.of(), 4, 256,
            752 + 16 + 16, 64 << 20, 0, false, BLOCKS, log::add);
        assertEquals(List.of(all, none, third), found.keySet().stream().sorted().toList());
        assertEquals(List.of(), log);
    }
}

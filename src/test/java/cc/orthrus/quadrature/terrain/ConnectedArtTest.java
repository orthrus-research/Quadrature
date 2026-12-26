package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.SectionReader;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.client.resources.FallbackResourceManager;
import net.minecraft.client.resources.FolderResourcePack;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The reader over the game's own stack of resource packs, the lowest first. */
class ConnectedArtTest {

    private static final ResourceLocation PNG = new ResourceLocation("mymod", "textures/blocks/panel.png");

    private static final String BREAK = "{\"quadrature:connected\": {\"version\": 1, \"border\": 1}}";
    private static final String JOIN =
        "{\"quadrature:connected\": {\"version\": 1, \"border\": 1, \"covered\": \"join\"}}";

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
    Path directory;

    private final FallbackResourceManager resources = new FallbackResourceManager(new MetadataSerializer());
    private final List<String> log = new ArrayList<>();
    private int packs;

    /** Adds a pack above those added before, holding the PNG in a color, the mcmeta, or both (null for neither). */
    private Path pack(Integer color, String mcmeta) throws IOException {
        Path pack = directory.resolve("pack" + packs++);
        Path textures = Files.createDirectories(pack.resolve("assets/mymod/textures/blocks"));
        if (color != null) {
            write(textures.resolve("panel.png"), 8, 8, color);
        }
        if (mcmeta != null) {
            Files.writeString(textures.resolve("panel.png.mcmeta"), mcmeta);
        }
        resources.addResourcePack(new FolderResourcePack(pack.toFile()));
        return pack;
    }

    private static void write(Path file, int width, int height, int color) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, color);
            }
        }
        ImageIO.write(image, "png", file.toFile());
    }

    private List<ConnectedEntry> read() throws IOException {
        return ConnectedArt.read(resources, PNG, BLOCKS, name -> null, log::add);
    }

    @Test
    void aPngAndItsMcmetaInOnePack() throws IOException {
        pack(0xff112233, BREAK);
        List<ConnectedEntry> entries = read();
        assertEquals(1, entries.size(), log.toString());
        assertEquals(0xff112233, entries.get(0).tiles()[0].at(0, 0));
    }

    @Test
    void aPackThatReplacesOnlyThePngGivesThePlainTexture() throws IOException {
        pack(0xff112233, BREAK);
        pack(0xff445566, null);
        assertEquals(List.of(), read());
        assertEquals(List.of(), log);
    }

    @Test
    void aMcmetaAloneInAHigherPackConnectsThePngBelow() throws IOException {
        pack(0xff112233, null);
        pack(null, BREAK);
        assertEquals(0xff112233, read().get(0).tiles()[0].at(0, 0));
    }

    @Test
    void theHigherMcmetaWins() throws IOException {
        pack(0xff112233, BREAK);
        pack(null, JOIN);
        List<ConnectedEntry> entries = read();
        assertEquals(ConnectedEntry.Covered.JOIN, entries.get(0).covered());
        assertEquals(0xff112233, entries.get(0).tiles()[0].at(0, 0));
    }

    @Test
    void aSheetOfATranslucentFrameIsReadFromAnyPack() throws IOException {
        Path low = pack(0xff000000, null);
        write(low.resolve("assets/mymod/textures/blocks/frame.png"), 32, 8, 0x80ffffff);
        pack(null, "\uFEFF{\"quadrature:connected\": {\"version\": 1, \"frame\": \"mymod:blocks/frame\"}}");
        assertEquals(0xff808080, read().get(0).tiles()[0].at(0, 0));
    }

    @Test
    void whatTheGameToleratesInAMcmetaIsTolerated() throws IOException {
        pack(0xff112233, """
            // The panel's frame.
            {/* one pixel */ "quadrature:connected": {'version': 1, border: 1}}
            """);
        assertEquals(1, read().size(), log.toString());
        assertEquals(List.of(), log);
    }

    @Test
    void aMcmetaThatIsNotJsonAndAMissingSheetAreLogged() throws IOException {
        pack(0xff112233, "{");
        assertEquals(List.of(), read());
        assertTrue(log.get(0).contains("panel.png.mcmeta: not read"), log.toString());
        log.clear();
        pack(null, "{\"quadrature:connected\": {\"version\": 1, \"frame\": \"mymod:blocks/absent\"}}");
        assertEquals(List.of(), read());
        assertTrue(log.get(0).contains("cannot be read"), log.toString());
    }
}

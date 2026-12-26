package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Random;

class TileFileTest {

    /** Names a session gives its numbers: material n is "block n" and tint n "biome n", each moved by an offset. */
    static TileFile.Names names(int offset) {
        return new TileFile.Names() {
            @Override
            public String material(int material) {
                return "block " + (material - offset);
            }

            @Override
            public int material(String name) {
                return name.startsWith("block ") ? Integer.parseInt(name.substring(6)) + offset : -1;
            }

            @Override
            public String tint(int tint) {
                return "biome " + (tint - offset);
            }

            @Override
            public int tint(String name) {
                return name.startsWith("biome ") ? Integer.parseInt(name.substring(6)) + offset : -1;
            }
        };
    }

    private static final long KEY = TileKey.of(0, 0, 0);

    @Test
    void aTileComesBackAsItWasWritten() throws IOException {
        TileRuns runs = TileRuns.of(TileRunsTest.kept(5));
        byte[] file = TileFile.write(runs, KEY, 0x1234_5678_9ABCL, 7, names(0));
        TileFile.Header header = TileFile.header(file);
        assertEquals(KEY, header.key);
        assertEquals(0x1234_5678_9ABCL, header.previewVersion);
        assertEquals(7, header.overlayVersion);
        assertEquals(runs, TileFile.read(file, names(0)));
        // Compressed, a tile of the test terrain is small beside the runs it holds.
        assertTrue(file.length < runs.runs() * 4, file.length + " bytes for " + runs.runs() + " runs");
    }

    @Test
    void materialsAndTintsGoByNameSoAnotherSessionsNumbersAreUsed() throws IOException {
        TileRuns runs = TileRuns.of(TileRunsTest.kept(6));
        byte[] file = TileFile.write(runs, KEY, 1, 0, names(0));
        TileRuns other = TileFile.read(file, names(100));
        assertEquals(runs.runs(), other.runs());
        for (int r = 0; r < runs.runs(); r++) {
            int was = runs.run(r);
            int now = other.run(r);
            assertEquals(TileRuns.top(was), TileRuns.top(now));
            assertEquals(TileRuns.kind(was), TileRuns.kind(now));
            // Material 0, none, stays 0.
            assertEquals(TileRuns.material(was) == 0 ? 0 : TileRuns.material(was) + 100, TileRuns.material(now));
        }
        for (int c = 0; c < RunTile.COLUMNS; c++) {
            assertEquals(runs.tint(c) + 100, other.tint(c));
        }
        // A name this session does not know makes the file unusable, not corrupt.
        TileFile.Names forgetting = new TileFile.Names() {
            @Override
            public String material(int material) {
                return names(0).material(material);
            }

            @Override
            public int material(String name) {
                return name.equals("block 3") ? -1 : names(0).material(name);
            }

            @Override
            public String tint(int tint) {
                return names(0).tint(tint);
            }

            @Override
            public int tint(String name) {
                return names(0).tint(name);
            }
        };
        assertThrows(TileFile.Unknown.class, () -> TileFile.read(file, forgetting));
    }

    @Test
    void aTileIsWrittenOnlyUnderItsOwnKey() {
        TileRuns runs = TileRuns.of(TileRunsTest.kept(1));
        assertThrows(IllegalArgumentException.class, () -> TileFile.write(runs, TileKey.of(0, 1, 0), 0, 0, names(0)));
        assertThrows(IllegalArgumentException.class, () -> TileFile.write(runs, TileKey.of(1, 0, 0), 0, 0, names(0)));
    }

    @Test
    void aDamagedFileIsCorruptAndNothingElse() throws IOException {
        TileRuns runs = TileRuns.of(TileRunsTest.kept(2));
        byte[] file = TileFile.write(runs, KEY, 9, 0, names(0));
        // Cut short anywhere.
        for (int length : new int[] {0, 3, TileFile.HEADER_BYTES - 1, TileFile.HEADER_BYTES, TileFile.HEADER_BYTES + 10,
            file.length - 1}) {
            assertThrows(TileFile.Corrupt.class, () -> TileFile.read(java.util.Arrays.copyOf(file, length), names(0)));
        }
        // Not a tile file, or another format.
        byte[] magic = file.clone();
        magic[0] ^= 1;
        assertThrows(TileFile.Corrupt.class, () -> TileFile.header(magic));
        byte[] format = file.clone();
        format[7] = 2;
        assertThrows(TileFile.Corrupt.class, () -> TileFile.read(format, names(0)));
        // A key in the header that is not the body's tile.
        byte[] key = file.clone();
        key[15] ^= 1;
        assertThrows(TileFile.Corrupt.class, () -> TileFile.read(key, names(0)));
        // Every bit of the body is under its checksum.
        Random random = new Random(11);
        for (int i = 0; i < 300; i++) {
            byte[] flipped = file.clone();
            int at = TileFile.HEADER_BYTES + random.nextInt(file.length - TileFile.HEADER_BYTES);
            flipped[at] ^= (byte) (1 << random.nextInt(8));
            assertThrows(TileFile.Corrupt.class, () -> TileFile.read(flipped, names(0)));
        }
        // Anywhere in the header: refused as corrupt, or read for what the header now says.
        for (int at = 0; at < TileFile.HEADER_BYTES; at++) {
            byte[] flipped = file.clone();
            flipped[at] ^= (byte) 0x40;
            try {
                TileFile.read(flipped, names(0));
            } catch (TileFile.Corrupt expected) {
                continue;
            } catch (RuntimeException escaped) {
                fail("A damaged header at byte " + at + " threw " + escaped);
            }
            TileFile.Header header = TileFile.header(flipped);
            assertTrue(header.previewVersion != 9 || header.overlayVersion != 0, "byte " + at);
        }
        // Noise.
        for (int i = 0; i < 100; i++) {
            byte[] noise = new byte[random.nextInt(4096)];
            random.nextBytes(noise);
            try {
                TileFile.read(noise, names(0));
                fail("Noise read as a tile");
            } catch (TileFile.Corrupt expected) {
                // As it should.
            }
        }
    }
}

package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.UUID;
import java.util.stream.Stream;

class TileStoreTest {

    /** A folder of its own under the build's, which JUnit's temporary folders cannot clean up here. */
    private static Path folder() throws IOException {
        Path folder = Path.of("build", "tmp", "tile-store-test", UUID.randomUUID().toString());
        Files.createDirectories(folder);
        return folder;
    }

    private static byte[] bytes(int length, int seed) {
        byte[] data = new byte[length];
        new java.util.Random(seed).nextBytes(data);
        return data;
    }

    private static long count(Path folder, String suffix) throws IOException {
        try (Stream<Path> files = Files.walk(folder)) {
            return files.filter(file -> file.getFileName().toString().endsWith(suffix)).count();
        }
    }

    @Test
    void aTileIsReadAsWrittenReplacedWholeAndDeleted() throws IOException {
        Path root = folder();
        TileStore store = new TileStore(root, root.resolve("world").resolve("dim0"), 1 << 20);
        long key = TileKey.of(3, -5, 12);
        assertNull(store.read(key));
        store.write(key, bytes(1000, 1));
        assertArrayEquals(bytes(1000, 1), store.read(key));
        assertTrue(store.path(key).toString().contains("L3"));
        store.write(key, bytes(300, 2));
        assertArrayEquals(bytes(300, 2), store.read(key));
        assertEquals(300, store.bytes());
        assertEquals(0, count(root, ".part"), "no file is left half written");
        store.delete(key);
        assertNull(store.read(key));
        assertEquals(0, store.bytes());
        assertThrows(IllegalArgumentException.class, () -> new TileStore(root.resolve("a"), root.resolve("b"), 1));
    }

    @Test
    void theRootIsHeldToItsBudgetByDeletingWhatWasUsedLongestAgoInAnyWorld() throws IOException {
        Path root = folder();
        TileStore first = new TileStore(root, root.resolve("first").resolve("dim0"), 10_000);
        TileStore second = new TileStore(root, root.resolve("second").resolve("dim0"), 10_000);
        long now = System.currentTimeMillis();
        // Three tiles of the first world, the oldest first.
        for (int i = 0; i < 3; i++) {
            long key = TileKey.of(0, i, 0);
            first.write(key, bytes(2_000, i));
            Files.setLastModifiedTime(first.path(key), FileTime.fromMillis(now - 100_000 + i * 1_000));
        }
        // Reading the oldest counts as using it.
        assertNotNull(first.read(TileKey.of(0, 0, 0)));
        // The second world's tiles take the root over its budget: the first world's least used go.
        for (int i = 0; i < 3; i++) {
            second.write(TileKey.of(0, i, 0), bytes(2_000, 10 + i));
        }
        assertTrue(second.bytes() <= 10_000, second.bytes() + " bytes");
        assertNotNull(first.read(TileKey.of(0, 0, 0)), "the tile read last is kept");
        assertNull(first.read(TileKey.of(0, 1, 0)), "the tile used longest ago goes first");
        for (int i = 0; i < 3; i++) {
            assertNotNull(second.read(TileKey.of(0, i, 0)));
        }
        assertTrue(second.evicted() > 0);
        // A store made later counts what the root holds before it writes.
        TileStore later = new TileStore(root, root.resolve("third").resolve("dim0"), 10_000);
        later.scan();
        assertEquals(count(root, ".tile") * 2_000, later.bytes());
    }

    @Test
    void aWorldsSaltLastsAndANewOneReplacesIt() throws IOException {
        Path root = folder();
        Path world = root.resolve("world").resolve("dim0");
        long salt = new TileStore(root, world, 1 << 20).salt();
        assertEquals(salt, new TileStore(root, world, 1 << 20).salt());
        TileStore store = new TileStore(root, world, 1 << 20);
        store.salt(salt + 1);
        assertEquals(salt + 1, store.salt());
        assertEquals(salt + 1, new TileStore(root, world, 1 << 20).salt());
        // A salt that cannot be read is replaced.
        Files.write(world.resolve("salt"), "not a number".getBytes());
        long made = new TileStore(root, world, 1 << 20).salt();
        assertNotEquals(salt + 1, made);
        assertEquals(made, new TileStore(root, world, 1 << 20).salt());
    }
}

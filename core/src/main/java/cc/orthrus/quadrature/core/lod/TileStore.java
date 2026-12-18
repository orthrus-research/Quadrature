package cc.orthrus.quadrature.core.lod;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Distant tiles kept on disk: a folder of {@link TileFile}s for one world and dimension, under a
 * root shared by every world, which is held to a budget of bytes. Each tile is a file of its own,
 * {@code L<level>/<x>_<z>.tile}, written whole to a file beside it and moved into place, so a file
 * is either the old one, the new one or absent, never half written; a file that cannot be read is
 * deleted. When the root holds more than its budget the files used longest ago, in any world, are
 * deleted until it holds nine tenths of it. Reading a tile counts as using it.
 *
 * <p>A world's folder also holds its salt, a number mixed into the preview version its files carry
 * ({@link #salt}): a new salt makes every file in the folder stale at once.
 *
 * <p>Every method may be called from any thread and does its work on the calling one; none is for
 * the frame's thread. Two calls for one tile at once are the caller's to avoid.
 */
public final class TileStore {

    private static final String SUFFIX = ".tile";
    private static final String SALT = "salt";

    private final Path root;
    private final Path world;
    private final long budget;
    private final AtomicLong bytes = new AtomicLong();
    private final AtomicBoolean evicting = new AtomicBoolean();
    private final AtomicLong evicted = new AtomicLong();
    private volatile boolean scanned;
    private volatile long salt;
    private volatile boolean salted;

    /**
     * @param root   the folder every world's store lies under
     * @param world  this world's folder, under {@code root}
     * @param budget the most bytes of tiles the root may hold
     */
    public TileStore(Path root, Path world, long budget) {
        if (!world.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize())) {
            throw new IllegalArgumentException(world + " does not lie under " + root);
        }
        this.root = root;
        this.world = world;
        this.budget = budget;
    }

    /** The file a tile is kept in. */
    public Path path(long key) {
        return world.resolve("L" + TileKey.level(key)).resolve(TileKey.x(key) + "_" + TileKey.z(key) + SUFFIX);
    }

    /** This world's folder. */
    public Path world() {
        return world;
    }

    /** The bytes a tile's file holds, or null if there is none. Counts as a use of it. */
    public byte[] read(long key) throws IOException {
        Path file = path(key);
        byte[] data;
        try {
            data = Files.readAllBytes(file);
        } catch (NoSuchFileException absent) {
            return null;
        }
        try {
            Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
        } catch (IOException ignored) {
            // A use not recorded only makes the file older for eviction.
        }
        return data;
    }

    /** Writes a tile's file whole, in place of any before it, then holds the root to its budget. */
    public void write(long key, byte[] data) throws IOException {
        scan();
        Path file = path(key);
        Files.createDirectories(file.getParent());
        Path temporary = file.resolveSibling(file.getFileName() + "." + Long.toHexString(ThreadLocalRandom.current().nextLong())
            + ".part");
        long before = size(file);
        try {
            Files.write(temporary, data);
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException notHere) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        bytes.addAndGet(data.length - before);
        if (bytes.get() > budget) {
            evict();
        }
    }

    /** Deletes a tile's file, if there is one. */
    public void delete(long key) {
        Path file = path(key);
        long had = size(file);
        try {
            if (Files.deleteIfExists(file)) {
                bytes.addAndGet(-had);
            }
        } catch (IOException ignored) {
            // Left for eviction.
        }
    }

    /**
     * This world's salt: read from its folder, or made and written there if it has none or it
     * cannot be read.
     */
    public long salt() {
        if (!salted) {
            synchronized (this) {
                if (!salted) {
                    Long read = null;
                    try {
                        read = Long.parseUnsignedLong(new String(Files.readAllBytes(world.resolve(SALT)),
                            java.nio.charset.StandardCharsets.US_ASCII).trim(), 16);
                    } catch (IOException | NumberFormatException none) {
                        // A new one below.
                    }
                    if (read == null) {
                        salt(ThreadLocalRandom.current().nextLong());
                    } else {
                        salt = read;
                        salted = true;
                    }
                }
            }
        }
        return salt;
    }

    /** Gives this world a salt and writes it to its folder: a new one makes every file there stale. */
    public synchronized void salt(long value) {
        try {
            Files.createDirectories(world);
            Path temporary = world.resolve(SALT + ".part");
            Files.write(temporary, Long.toHexString(value).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            Files.move(temporary, world.resolve(SALT), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException failed) {
            // Kept in memory only: this session refuses the old files; a later one may read them again.
        }
        salt = value;
        salted = true;
    }

    /** Bytes of tile files under the root, as far as this store has counted them. */
    public long bytes() {
        return bytes.get();
    }

    /** Files deleted to hold the budget since this store was made. */
    public long evicted() {
        return evicted.get();
    }

    /** Counts the bytes of every tile file under the root, once. */
    public void scan() throws IOException {
        if (scanned) {
            return;
        }
        synchronized (this) {
            if (scanned) {
                return;
            }
            long[] total = new long[1];
            if (Files.isDirectory(root)) {
                Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                        if (file.getFileName().toString().endsWith(SUFFIX)) {
                            total[0] += attributes.size();
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException failure) {
                        return FileVisitResult.CONTINUE;
                    }
                });
            }
            bytes.addAndGet(total[0]);
            scanned = true;
        }
    }

    /**
     * Deletes the tile files used longest ago, in every world under the root, until the root holds
     * nine tenths of its budget; one thread at a time, and none while another is at it.
     *
     * @return the files deleted
     */
    public int evict() throws IOException {
        if (!evicting.compareAndSet(false, true)) {
            return 0;
        }
        try {
            ArrayList<Object[]> files = new ArrayList<>();
            long[] total = new long[1];
            Files.walkFileTree(root, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    if (file.getFileName().toString().endsWith(SUFFIX)) {
                        files.add(new Object[] {file, attributes.lastModifiedTime().toMillis(), attributes.size()});
                        total[0] += attributes.size();
                    } else if (file.getFileName().toString().endsWith(".part")
                        && attributes.lastModifiedTime().toMillis() < System.currentTimeMillis() - 3_600_000L) {
                        // Left by a write that never finished.
                        try {
                            Files.deleteIfExists(file);
                        } catch (IOException ignored) {
                            // Tried again next time.
                        }
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException failure) {
                    return FileVisitResult.CONTINUE;
                }
            });
            files.sort((a, b) -> Long.compare((Long) a[1], (Long) b[1]));
            long target = budget / 10 * 9;
            int deleted = 0;
            for (int i = 0; i < files.size() && total[0] > target; i++) {
                try {
                    if (Files.deleteIfExists((Path) files.get(i)[0])) {
                        total[0] -= (Long) files.get(i)[2];
                        deleted++;
                    }
                } catch (IOException ignored) {
                    // In use elsewhere: the next file goes instead.
                }
            }
            bytes.set(total[0]);
            evicted.addAndGet(deleted);
            return deleted;
        } finally {
            evicting.set(false);
        }
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException absent) {
            return 0;
        }
    }
}

package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.lod.TileFile;
import cc.orthrus.quadrature.core.lod.TileRuns;
import cc.orthrus.quadrature.core.lod.TileStore;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Distant tiles kept on disk for one world and dimension ({@link TileStore}, {@link TileFile}), so
 * that the first picture after a join comes from disk while the terrain preview is still to be
 * sampled.
 *
 * <p><b>Where.</b> Under the game's own folder, {@code quadrature-distant/}, never in a save: a
 * folder for each world, named for the save in single player and for the server's address
 * otherwise, and in it one for each dimension. {@code -Dquadrature.distant.store.name} names the
 * world's folder in place of either, for a server whose address changes between sessions of the
 * same world.
 *
 * <p><b>Versions.</b> A file carries the preview version and the overlay version it was written
 * for, and is read only for both. The preview version is a hash of what the client knows fixes the
 * preview's output: the world type and dimension, the tile's heights, the seed and generator
 * options where the client has them (in single player), the mods loaded and their versions, and the
 * world folder's salt. A server's seed is not known to its clients, nor the preview's own identity
 * (Cubature keeps the generator's identity of the preview to itself), so on a server the hash
 * cannot see a world made again with another seed under the same address: {@link Distant} checks
 * the store against the preview by sampling one stored tile again, and a new salt makes the world's
 * files stale when they differ. The overlay version is 0 until the overlay of edited terrain exists.
 *
 * <p>Reads and writes run on the threads that build tiles (Cubature's client preview pool), never
 * on the client thread. A file that cannot be read is deleted and its tile sampled.
 */
final class DistantStore implements TileFile.Names {

    static final boolean ENABLED = !"off".equals(System.getProperty("quadrature.distant.store", "on"));
    /** The most the folder of every world's tiles may hold. */
    static final long BUDGET_BYTES = Math.max(16, Long.getLong("quadrature.distant.store.mib", 2048L)) << 20;

    private final TileStore store;
    private final DistantMaterials materials;
    private final String identity;
    private final String label;
    private volatile long previewVersion;
    private volatile boolean versioned;
    private final ConcurrentHashMap<IBlockState, String> stateNames = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> materialsByName = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> tintsByName = new ConcurrentHashMap<>();

    final AtomicLong hits = new AtomicLong();
    final AtomicLong misses = new AtomicLong();
    final AtomicLong stale = new AtomicLong();
    final AtomicLong dropped = new AtomicLong();
    final AtomicLong written = new AtomicLong();
    final AtomicLong writtenBytes = new AtomicLong();
    final AtomicLong writeFailures = new AtomicLong();
    final AtomicLong readNanos = new AtomicLong();
    final AtomicLong writeNanos = new AtomicLong();
    private volatile boolean failureLogged;

    private DistantStore(TileStore store, DistantMaterials materials, String identity, String label) {
        this.store = store;
        this.materials = materials;
        this.identity = identity;
        this.label = label;
    }

    /**
     * The store of the client's present world and dimension, or null when it is off or the game
     * has no world. Client thread: it reads only what the game holds in memory.
     */
    static DistantStore open(World world, int floorY, int ceilingY, DistantMaterials materials) {
        if (!ENABLED || world == null) {
            return null;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        int dimension = world.provider.getDimension();
        StringBuilder identity = new StringBuilder();
        identity.append("format ").append(TileFile.FORMAT).append("; world type ")
            .append(world.getWorldType().getName()).append("; dimension ").append(dimension).append("; heights ")
            .append(floorY).append(" to ").append(ceilingY);
        String worldName;
        IntegratedServer integrated = minecraft.getIntegratedServer();
        if (minecraft.isIntegratedServerRunning() && integrated != null) {
            worldName = "local-" + integrated.getFolderName();
            WorldServer server = integrated.getWorld(dimension);
            if (server != null) {
                identity.append("; seed ").append(server.getSeed()).append("; generator options ")
                    .append(server.getWorldInfo().getGeneratorOptions());
            }
        } else {
            ServerData data = minecraft.getCurrentServerData();
            worldName = "server-" + (data == null ? "unknown" : data.serverIP);
        }
        String named = System.getProperty("quadrature.distant.store.name");
        if (named != null && !named.isEmpty()) {
            worldName = named;
        }
        List<String> mods = new ArrayList<>();
        for (ModContainer mod : Loader.instance().getActiveModList()) {
            mods.add(mod.getModId() + "@" + mod.getVersion());
        }
        Collections.sort(mods);
        identity.append("; mods ").append(String.join(",", mods));
        Path root = Path.of(System.getProperty("quadrature.distant.store.dir",
            minecraft.gameDir.toPath().resolve("quadrature-distant").toString()));
        Path folder = root.resolve(folderName(worldName)).resolve("dim" + dimension);
        String label = worldName + ", dimension " + dimension;
        Quadrature.LOGGER.info("Distant terrain: tiles are kept on disk for {} ({} MiB for every world at most).",
            label, BUDGET_BYTES >> 20);
        return new DistantStore(new TileStore(root, folder, BUDGET_BYTES), materials, identity.toString(), label);
    }

    /** A folder name for a world's name: its safe characters, and a hash so that two names never share one. */
    private static String folderName(String name) {
        StringBuilder safe = new StringBuilder();
        for (int i = 0; i < name.length() && safe.length() < 48; i++) {
            char c = name.charAt(i);
            safe.append(c < 128 && (Character.isLetterOrDigit(c) || c == '-' || c == '.') ? c : '_');
        }
        return safe + "-" + Long.toHexString(hash(name)).substring(0, 8);
    }

    private static long hash(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = value << 8 | digest[i] & 0xFF;
            }
            // Keeps the hex form eight digits long or more.
            return value | 1L << 63;
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException(absent);
        }
    }

    /** The world and dimension, for the log. */
    String label() {
        return label;
    }

    /** The version of the preview files are valid for. Reads the world's salt the first time: not on the client thread. */
    long previewVersion() {
        if (!versioned) {
            synchronized (this) {
                if (!versioned) {
                    previewVersion = hash(identity + "; salt " + Long.toHexString(store.salt()));
                    versioned = true;
                }
            }
        }
        return previewVersion;
    }

    /**
     * Makes every file of this world stale: the store disagreed with the preview. The new version
     * holds at once; the work returned writes the salt that gives it, and is for a building thread.
     */
    Runnable distrust() {
        long salt = java.util.concurrent.ThreadLocalRandom.current().nextLong();
        synchronized (this) {
            previewVersion = hash(identity + "; salt " + Long.toHexString(salt));
            versioned = true;
        }
        return () -> store.salt(salt);
    }

    /**
     * A tile's runs from disk, if a file holds them for the present preview version and the overlay
     * version given; null otherwise. A file for other versions, or that cannot be read, is deleted.
     */
    TileRuns read(long key, long overlayVersion) {
        long started = System.nanoTime();
        try {
            byte[] data = store.read(key);
            if (data == null) {
                misses.incrementAndGet();
                return null;
            }
            TileFile.Header header = TileFile.header(data);
            if (header.key != key || header.previewVersion != previewVersion() || header.overlayVersion != overlayVersion) {
                stale.incrementAndGet();
                store.delete(key);
                return null;
            }
            TileRuns runs = TileFile.read(data, this);
            hits.incrementAndGet();
            return runs;
        } catch (TileFile.Unknown unknown) {
            stale.incrementAndGet();
            store.delete(key);
            return null;
        } catch (IOException | RuntimeException bad) {
            dropped.incrementAndGet();
            store.delete(key);
            return null;
        } finally {
            readNanos.addAndGet(System.nanoTime() - started);
        }
    }

    /** Writes a tile's runs for the present preview version and the overlay version given. */
    void write(long key, TileRuns runs, long overlayVersion) {
        long started = System.nanoTime();
        try {
            byte[] data = TileFile.write(runs, key, previewVersion(), overlayVersion, this);
            store.write(key, data);
            written.incrementAndGet();
            writtenBytes.addAndGet(data.length);
        } catch (IOException | RuntimeException failure) {
            writeFailures.incrementAndGet();
            if (!failureLogged) {
                failureLogged = true;
                Quadrature.LOGGER.warn("Distant terrain: a tile could not be written to disk; later failures are "
                    + "counted, not logged.", failure);
            }
        } finally {
            writeNanos.addAndGet(System.nanoTime() - started);
        }
    }

    /** Bytes the folder of every world holds, as far as counted, and files deleted to hold the budget. */
    long bytes() {
        return store.bytes();
    }

    long evicted() {
        return store.evicted();
    }

    @Override
    public String material(int material) {
        IBlockState state = materials.state(material);
        if (state == null) {
            throw new IllegalArgumentException("Material " + material + " has no state");
        }
        return stateNames.computeIfAbsent(state, IBlockState::toString);
    }

    @Override
    public int material(String name) {
        Integer known = materialsByName.get(name);
        if (known != null) {
            return known;
        }
        IBlockState state = state(name);
        int index = state == null ? -1 : materials.index(state);
        materialsByName.put(name, index);
        return index;
    }

    /** The state a name written by {@link IBlockState#toString} names, or null. */
    private static IBlockState state(String name) {
        int bracket = name.indexOf('[');
        ResourceLocation id = new ResourceLocation(bracket < 0 ? name : name.substring(0, bracket));
        if (!ForgeRegistries.BLOCKS.containsKey(id)) {
            return null;
        }
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        for (IBlockState state : block.getBlockState().getValidStates()) {
            if (state.toString().equals(name)) {
                return state;
            }
        }
        return null;
    }

    @Override
    public String tint(int tint) {
        Biome biome = Biome.getBiome(tint);
        return biome == null || biome.getRegistryName() == null ? "#" + tint : biome.getRegistryName().toString();
    }

    @Override
    public int tint(String name) {
        Integer known = tintsByName.get(name);
        if (known != null) {
            return known;
        }
        int tint;
        if (name.startsWith("#")) {
            try {
                tint = Integer.parseInt(name.substring(1));
            } catch (NumberFormatException bad) {
                tint = -1;
            }
        } else {
            ResourceLocation id = new ResourceLocation(name);
            Biome biome = ForgeRegistries.BIOMES.containsKey(id) ? ForgeRegistries.BIOMES.getValue(id) : null;
            tint = biome == null ? -1 : Biome.getIdForBiome(biome);
        }
        tintsByName.put(name, tint);
        return tint;
    }
}

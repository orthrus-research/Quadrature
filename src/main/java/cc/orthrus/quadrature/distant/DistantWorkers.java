package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.lod.BuiltTile;
import cc.orthrus.quadrature.core.lod.RunMesher;
import cc.orthrus.quadrature.core.lod.RunPatch;
import cc.orthrus.quadrature.core.lod.RunTile;
import cc.orthrus.quadrature.core.lod.TileKey;
import cc.orthrus.quadrature.core.lod.TileMesh;
import cc.orthrus.quadrature.core.lod.TileRuns;

import io.github.opencubicchunks.cubicchunks.api.client.IClientPreviewWork;
import io.github.opencubicchunks.cubicchunks.api.farview.FarPatch;
import io.github.opencubicchunks.cubicchunks.api.worldgen.ICubicTerrainPreview;
import io.github.opencubicchunks.cubicchunks.api.worldgen.TerrainPreviewWithdrawnException;

import net.minecraft.block.state.IBlockState;
import net.minecraft.world.biome.Biome;

import java.util.HashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The work that samples and meshes distant tiles, and where it runs. Quadrature starts no threads
 * of its own for terrain work: tiles are built on Cubature's client preview pool
 * ({@code ICubeSource.previewWork()}), which keeps the threads, a sampler for each, and a governor
 * that lets fewer run while frames or the integrated server's ticks run long.
 *
 * <p>The fallback, for a cube source that has no such pool: a small pool of distant terrain's own,
 * two threads unless {@code -Dquadrature.distant.threads} says otherwise, at the lowest priority.
 * That setting has no effect while Cubature's pool is used.
 *
 * <p>A task reads one tile from the tile store ({@link DistantStore}) if a file there holds it for
 * the versions asked, or else samples it with its apron from the terrain preview, joins its buried
 * strata and writes it to the store; either way it meshes it and leaves the result, with its runs,
 * in a queue the client thread empties. Each thread keeps one tile, mesher and mesh for all its
 * tasks.
 *
 * <p>A build given a patch of the overlay of edits (DISTANT 25) lays it over the tile before meshing:
 * over the stored tile's kept runs when it has them, which a later patch may be laid over since it
 * holds every span an earlier one did, or over the tile sampled. A tile is written to the store for
 * its overlay version only when it holds a patch at least that new.
 */
final class DistantWorkers {

    /** The fallback pool's size. */
    static final int THREADS = Math.max(1, Math.min(8, Integer.getInteger("quadrature.distant.threads", 2)));

    /** A task's outcome when it has no tile to hand over. */
    static final class Ended {
        final long key;
        /** The schedule's ticket of the build. */
        final long ticket;
        /** Whether the preview was withdrawn or the tile abandoned, which is no fault of the tile's. */
        final boolean withdrawn;

        Ended(long key, long ticket, boolean withdrawn) {
            this.key = key;
            this.ticket = ticket;
            this.withdrawn = withdrawn;
        }
    }

    private static final class Scratch implements ICubicTerrainPreview.ColumnConsumer, FarPatch.Reader {
        final RunTile tile;
        final RunTile merged;
        final RunPatch patch = new RunPatch();
        final RunMesher mesher = new RunMesher();
        final TileMesh mesh = new TileMesh();
        final DistantMaterials materials;
        IBlockState lastState;
        int lastMaterial;
        byte lastKind;

        Scratch(int floorY, int ceilingY, DistantMaterials materials) {
            tile = new RunTile(floorY, ceilingY);
            merged = new RunTile(floorY, ceilingY);
            this.materials = materials;
        }

        @Override
        public void span(int cellX, int cellZ, int bottomY, int topYExclusive) {
            patch.beginSpan(RunTile.column(cellX, cellZ), bottomY, topYExclusive);
        }

        @Override
        public void run(int bottomY, int topYExclusive, IBlockState state) {
            if (state != lastState) {
                lastState = state;
                lastKind = DistantMaterials.kind(state);
                lastMaterial = lastKind == RunTile.AIR ? 0 : materials.index(state);
            }
            patch.addRun(topYExclusive, lastMaterial, lastKind);
        }

        @Override
        public void begin(Biome biome) {
            tile.beginColumn(Biome.getIdForBiome(biome));
        }

        @Override
        public void addRun(int minimumY, int maximumYExclusive, IBlockState state) {
            if (state != lastState) {
                lastState = state;
                lastKind = DistantMaterials.kind(state);
                lastMaterial = lastKind == RunTile.AIR ? 0 : materials.index(state);
            }
            tile.addRun(minimumY, maximumYExclusive, lastMaterial, lastKind);
        }
    }

    /**
     * A tile handed to Cubature's pool. Whatever ends it, the tile's end is told once: by its job,
     * or by the client thread when the task was cancelled or withdrawn before its job could.
     */
    private final class Request implements IClientPreviewWork.Job {
        final Build build;
        final AtomicBoolean told = new AtomicBoolean();
        IClientPreviewWork.Task task;

        Request(Build build) {
            this.build = build;
        }

        @Override
        public void run(ICubicTerrainPreview.Sampler sampler, IClientPreviewWork.Task running) {
            DistantWorkers.this.run(sampler, null, build, this, running);
        }
    }

    /** What a task is to build. */
    static final class Build {
        final long key;
        final long ticket;
        /** The overlay version the tile is built for: a stored file must carry it. */
        final long overlayVersion;
        /** Whether to sample the preview whatever the store holds, and leave the store as it is. */
        final boolean fresh;
        /** The store to read and write, or null. */
        final DistantStore store;
        /** The overlay's patch to lay over the tile, or null. */
        final FarPatch patch;
        /** The stored tile's kept runs, to lay the patch over without sampling, or null. */
        final TileRuns base;
        /** The patch version the kept runs hold. */
        final long baseVersion;

        Build(long key, long ticket, long overlayVersion, boolean fresh, DistantStore store) {
            this(key, ticket, overlayVersion, fresh, store, null, null, 0);
        }

        Build(long key, long ticket, long overlayVersion, boolean fresh, DistantStore store, FarPatch patch,
            TileRuns base, long baseVersion) {
            this.key = key;
            this.ticket = ticket;
            this.overlayVersion = overlayVersion;
            this.fresh = fresh;
            this.store = store;
            this.patch = patch;
            this.base = base;
            this.baseVersion = baseVersion;
        }
    }

    /** Cubature's pool, or null when the cube source has none and the fallback is used. */
    private final IClientPreviewWork work;
    private ExecutorService pool;
    /** Client thread only: the tiles on Cubature's pool whose end has not been taken yet. */
    private final HashMap<Long, Request> requests = new HashMap<>();
    private long order;
    private final ConcurrentLinkedQueue<BuiltTile> built = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<BuiltTile> spare = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<Ended> ended = new ConcurrentLinkedQueue<>();
    private final java.util.Set<Long> abandoned = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final DistantMaterials materials;
    private final int floorY;
    private final int ceilingY;
    private final ThreadLocal<Scratch> scratch;
    private volatile boolean failureLogged;

    /**
     * @param work Cubature's client preview pool, or null to use the fallback pool
     */
    DistantWorkers(DistantMaterials materials, int floorY, int ceilingY, IClientPreviewWork work) {
        this.materials = materials;
        this.floorY = floorY;
        this.ceilingY = ceilingY;
        this.work = work;
        scratch = ThreadLocal.withInitial(() -> new Scratch(this.floorY, this.ceilingY, this.materials));
    }

    /** Whether tiles are built on Cubature's pool. */
    boolean governed() {
        return work != null;
    }

    /** The threads tiles are built on. */
    int threads() {
        return work != null ? work.threads() : THREADS;
    }

    /** How many tiles Cubature's governor lets run at once now; the fallback runs all its threads. */
    int running() {
        return work != null ? work.running() : THREADS;
    }

    /**
     * Builds one tile, from the store or the preview; its result, or its end, is found later in the
     * queues. Tiles are handed in in the schedule's order, which is the order they run in.
     */
    void submit(ICubicTerrainPreview preview, Build build) {
        if (work != null) {
            Request request = new Request(build);
            requests.put(build.key, request);
            request.task = work.submit(order++, request);
            return;
        }
        fallback().execute(() -> run(null, preview, build, null, null));
    }

    /**
     * Runs other work of distant terrain's on the threads tiles are built on, after every tile
     * handed in before it: on Cubature's pool, only while a preview is attached.
     */
    void submit(Runnable job) {
        if (work != null) {
            work.submit(Long.MAX_VALUE, (sampler, task) -> job.run());
        } else {
            fallback().execute(job);
        }
    }

    private ExecutorService fallback() {
        if (pool == null) {
            AtomicInteger made = new AtomicInteger();
            pool = Executors.newFixedThreadPool(THREADS, task -> {
                Thread thread = new Thread(task, "Quadrature distant terrain #" + made.incrementAndGet());
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });
        }
        return pool;
    }

    /**
     * Once a frame, on the client thread: takes what Cubature's pool has ended and tells the end of
     * tiles whose tasks will never run. A task is withdrawn without running when the preview it was
     * handed in under has gone; the tile is told as abandoned, and is asked for again if still wanted.
     */
    void drain() {
        if (work == null) {
            return;
        }
        for (IClientPreviewWork.Task task = work.poll(); task != null; task = work.poll()) {
            if (task.state() == IClientPreviewWork.FAILED && task.job() instanceof Request) {
                // A job tells its own failures; this is one that escaped it.
                Request request = (Request) task.job();
                if (request.told.compareAndSet(false, true)) {
                    ended.add(new Ended(request.build.key, request.build.ticket, false));
                }
            }
        }
        if (requests.isEmpty()) {
            return;
        }
        for (Request request : requests.values()) {
            if (request.task != null && request.task.state() == IClientPreviewWork.WITHDRAWN
                && request.told.compareAndSet(false, true)) {
                ended.add(new Ended(request.build.key, request.build.ticket, true));
            }
        }
    }

    private void run(ICubicTerrainPreview.Sampler sampler, ICubicTerrainPreview preview, Build build, Request request,
        IClientPreviewWork.Task task) {
        long key = build.key;
        long ticket = build.ticket;
        try {
            Scratch own = scratch.get();
            int level = TileKey.level(key);
            int cell = 1 << level;
            int originX = Math.toIntExact(TileKey.originX(key));
            int originZ = Math.toIntExact(TileKey.originZ(key));
            long started = System.nanoTime();
            TileRuns runs = build.store == null || build.fresh ? null : build.store.read(key, build.overlayVersion);
            boolean fromStore = runs != null;
            // The patch version the tile holds: what a file for the overlay version holds, or what was laid over it.
            long holds = fromStore ? build.overlayVersion : 0;
            RunTile meshed = own.tile;
            if (fromStore) {
                runs.into(own.tile);
            } else if (build.patch != null && build.base != null) {
                // A stored tile the overlay reached again: the new patch goes over its kept runs, with no sampling.
                build.base.into(own.tile);
                holds = build.baseVersion;
            } else {
                if (sampler == null) {
                    sampler = preview.createTerrainPreviewSampler();
                }
                own.tile.reset(level, originX, originZ);
                own.lastState = null;
                // Each cell is sampled at its middle, with the cell's width as its footprint.
                for (int z = -1; z <= RunTile.CELLS; z++) {
                    if (task != null) {
                        if (task.cancelled()) {
                            // Cancelled, or its preview gone: the client thread tells its end if this cannot.
                            tell(request, new Ended(key, ticket, true));
                            return;
                        }
                        // Where the governor has lowered how many tiles may run, this one waits its turn.
                        task.checkpoint();
                    } else if (abandoned.contains(key)) {
                        // The tile left every ring while it was being sampled: stop here.
                        abandoned.remove(key);
                        ended.add(new Ended(key, ticket, true));
                        return;
                    }
                    for (int x = -1; x <= RunTile.CELLS; x++) {
                        sampler.sampleColumn(originX + x * cell + cell / 2, originZ + z * cell + cell / 2, cell, own);
                    }
                }
                own.tile.finish();
                own.tile.collapseBuried();
                runs = TileRuns.of(own.tile);
            }
            if (!fromStore && build.patch != null) {
                own.lastState = null;
                own.patch.reset(key, build.patch.version());
                build.patch.read(own);
                own.patch.finish();
                own.patch.apply(own.tile, own.merged);
                own.merged.collapseBuried();
                meshed = own.merged;
                runs = TileRuns.of(meshed);
                holds = Math.max(holds, build.patch.version());
            }
            long sampled = System.nanoTime();
            own.mesher.topOcclusion(level < DistantSettings.OCCLUDED_TOPS).mesh(meshed, own.mesh);
            BuiltTile result = spare.poll();
            if (result == null) {
                result = new BuiltTile();
            }
            result.set(key, ticket, own.mesh, sampled - started, System.nanoTime() - sampled, runs, fromStore,
                DistantSettings.CLUSTERS);
            result.overlay(holds);
            if (request == null || request.told.compareAndSet(false, true)) {
                built.add(result);
            } else {
                spare.add(result);
            }
            if (!fromStore && build.store != null && !build.fresh && holds >= build.overlayVersion) {
                // After the tile is handed over, so that writing it does not hold the picture back.
                build.store.write(key, runs, build.overlayVersion);
            }
        } catch (TerrainPreviewWithdrawnException | InterruptedException withdrawn) {
            // The world is closing or was replaced: the tile is dropped and nothing is wrong.
            tell(request, new Ended(key, ticket, true));
        } catch (RuntimeException | Error failure) {
            if (!failureLogged) {
                failureLogged = true;
                Quadrature.LOGGER.error("Distant terrain: tile level " + TileKey.level(key) + " at "
                    + TileKey.x(key) + ", " + TileKey.z(key) + " failed; later failures are counted, not logged.",
                    failure);
            }
            tell(request, new Ended(key, ticket, false));
        }
    }

    /** Tells a tile's end, once: a tile on Cubature's pool may already have been told by the client thread. */
    private void tell(Request request, Ended end) {
        if (request == null || request.told.compareAndSet(false, true)) {
            ended.add(end);
        }
    }

    /**
     * Stops a tile that is no longer wanted; its end is reported like any other. On Cubature's pool
     * its task is cancelled, so one still waiting never runs and one that is running stops at its
     * next row. On the fallback pool the task is told to stop at its next row.
     */
    void abandon(long key) {
        if (work == null) {
            abandoned.add(key);
            return;
        }
        Request request = requests.get(key);
        if (request != null && request.task != null) {
            request.task.cancel();
            if (request.told.compareAndSet(false, true)) {
                ended.add(new Ended(key, request.build.ticket, true));
            }
        }
    }

    /** Forgets a tile's task, once the end of the build with this ticket has been taken. */
    void settled(long key, long ticket) {
        abandoned.remove(key);
        Request request = requests.get(key);
        if (request != null && request.build.ticket == ticket) {
            requests.remove(key);
        }
    }

    /** The next finished tile, or null. Give it back with {@link #recycle} once it is stored. */
    BuiltTile takeBuilt() {
        return built.poll();
    }

    /** The next task that ended without a tile, or null. */
    Ended takeEnded() {
        return ended.poll();
    }

    void recycle(BuiltTile tile) {
        if (spare.size() < 2 * threads() + 2) {
            spare.add(tile);
        }
    }
}

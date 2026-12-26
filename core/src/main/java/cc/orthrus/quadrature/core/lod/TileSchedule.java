package cc.orthrus.quadrature.core.lod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.LongPredicate;

/**
 * What becomes of each distant tile: which to build next, which results to keep, which tiles to
 * draw and which to let go. It holds no tile's data; whoever samples, meshes and stores tiles asks
 * it and tells it what happened.
 *
 * <p>A tile is wanted while a selection holds it. A wanted tile is built once: handed out by
 * {@link #next} in the selection's order (coarsest level first, then nearest), then reported
 * {@link #built} and {@link #placed}, or {@link #failed}. A tile that leaves the selection while it
 * is being built is cancelled: its result is refused when it arrives.
 *
 * <p>A placed tile that leaves the selection is not let go at once. Until every wanted tile over
 * the same ground is placed it stays, and is drawn, so that ground does not turn empty while its
 * replacement is built; it is listed by {@link #takeReleased} only after that.
 *
 * <p><b>Tickets.</b> Each build {@link #next} hands out has a ticket ({@link #ticket}), a number
 * never handed out before. A result is accepted only with the ticket of the build the schedule is
 * waiting for, so a result of a build that was cancelled, refused or made before a {@link #reset}
 * is refused whatever came since.
 *
 * <p><b>Versions.</b> Each tile key has a version, 0 until something says the tile's ground has
 * changed ({@link #changed(long, long)}): the overlay of edited terrain, which numbers what it
 * knows of a tile, or anything else that makes a tile's content out of date. A build is made for
 * the version its tile had when it was handed out ({@link #version}); a stored tile keeps the
 * version it was built for ({@link #storedVersion}). When the version moves past a stored tile's,
 * the tile is built again while it stays stored and drawn, and the new result takes its place; a
 * result built for an older version than the tile's is refused and the tile is built again. A
 * tile kept on disk is valid for a version only if it was written for that version. Versions
 * belong to one world: {@link #reset} forgets them.
 *
 * <p>A change of world: {@link #reset} forgets every tile and refuses every result still on its
 * way.
 *
 * <p>Not safe for use from more than one thread: results are reported on the thread that owns it.
 */
public final class TileSchedule {

    /** What is being done for a tile, apart from whether it is stored. */
    private static final int NONE = 0, QUEUED = 1, BUILDING = 2, BUILT = 3, FAILED = 4;
    /** Wanted, and not built because its ground is drawn by finer tiles: it holds nothing back. */
    private static final int SPARED = 5;

    private static final class Tile {
        boolean wanted;
        /** Placed and not let go: drawn, whatever is being done for it besides. */
        boolean stored;
        int work = QUEUED;
        /** The build being waited for, or of the last build accepted; 0 before any. */
        long ticket;
        /** The version the build being waited for, or accepted, was handed out for. */
        long buildVersion;
        /** The version the stored result was built for. */
        long storedVersion;
    }

    private final Map<Long, Tile> tiles = new HashMap<>();
    private final HashMap<Long, Long> versions = new HashMap<>();
    private long[] wanted = new long[1024];
    private int wantedCount;
    private int cursor;
    private int building;
    private long tickets;
    private final ArrayList<Long> released = new ArrayList<>();
    private boolean leavingStale;

    /**
     * The ticket of a tile's build: of the build being waited for, or, once it is built, of the
     * result being stored. -1 when the tile has neither. Ask for it as {@link #next} hands the tile
     * out and carry it with the build.
     */
    public long ticket(long key) {
        Tile tile = tiles.get(key);
        return tile == null || (tile.work != BUILDING && tile.work != BUILT) ? -1 : tile.ticket;
    }

    /** Forgets every tile and every version. Placed tiles are listed by {@link #takeReleased}; work on its way is refused. */
    public void reset() {
        for (Map.Entry<Long, Tile> entry : tiles.entrySet()) {
            if (entry.getValue().stored) {
                released.add(entry.getKey());
            }
        }
        tiles.clear();
        versions.clear();
        wantedCount = 0;
        cursor = 0;
        building = 0;
    }

    /** Takes a selection as what is wanted now. */
    public void want(Rings rings) {
        int count = rings.count();
        if (wanted.length < count) {
            wanted = new long[count * 2];
        }
        // Mark every tile unwanted, then mark the selection's again.
        for (Tile tile : tiles.values()) {
            tile.wanted = false;
        }
        for (int i = 0; i < count; i++) {
            long key = rings.tile(i);
            wanted[i] = key;
            Tile tile = tiles.get(key);
            if (tile == null) {
                tile = new Tile();
                tile.wanted = true;
                tiles.put(key, tile);
                continue;
            }
            tile.wanted = true;
            if (tile.work == SPARED) {
                // A new selection may have taken its cover away: it is asked about again.
                tile.work = QUEUED;
            } else if (tile.stored && tile.work == NONE && tile.storedVersion != version(key)) {
                // Its ground changed while it was kept past the rings.
                tile.work = QUEUED;
            }
        }
        wantedCount = count;
        cursor = 0;
        for (Iterator<Tile> it = tiles.values().iterator(); it.hasNext();) {
            Tile tile = it.next();
            if (tile.wanted) {
                continue;
            }
            if (tile.work == BUILDING) {
                // Stays until its result arrives and is refused.
                continue;
            }
            if (tile.stored) {
                // Kept, and drawn, until the tiles over its ground are placed; nothing more is built for it.
                tile.work = NONE;
            } else {
                it.remove();
            }
        }
        leavingStale = true;
    }

    /**
     * The next tile to build, or -1 when none is waiting or {@code limit} are being built already.
     * The tile counts as being built until {@link #built} or {@link #failed} is told of it.
     */
    public long next(int limit) {
        return next(limit, null);
    }

    /**
     * As {@link #next(int)}, but a waiting tile that {@code spare} accepts is not built: it stays
     * wanted, holds no other tile back, and is asked about again only after the next selection.
     * That is for a tile that stands in for finer ones which are stored already. A stored tile
     * being built again is not asked.
     */
    public long next(int limit, LongPredicate spare) {
        if (building >= limit) {
            return -1;
        }
        while (cursor < wantedCount) {
            long key = wanted[cursor++];
            Tile tile = tiles.get(key);
            if (tile != null && tile.work == QUEUED) {
                if (!tile.stored && spare != null && spare.test(key)) {
                    tile.work = SPARED;
                    leavingStale = true;
                    continue;
                }
                tile.work = BUILDING;
                tile.ticket = ++tickets;
                tile.buildVersion = version(key);
                building++;
                return key;
            }
        }
        return -1;
    }

    /**
     * A tile's build has finished.
     *
     * @param ticket the build's {@link #ticket}
     * @return whether its result is still wanted; if not, discard it
     */
    public boolean built(long key, long ticket) {
        Tile tile = tiles.get(key);
        if (tile == null || tile.work != BUILDING || tile.ticket != ticket) {
            return false;
        }
        building--;
        if (!tile.wanted) {
            settleUnwanted(key, tile);
            return false;
        }
        if (tile.buildVersion != version(key)) {
            // Its ground changed while it was built: built again for the version it has now.
            tile.work = QUEUED;
            cursor = 0;
            return false;
        }
        tile.work = BUILT;
        return true;
    }

    /** A tile that left the selection and has no build on its way any more. */
    private void settleUnwanted(long key, Tile tile) {
        if (tile.stored) {
            tile.work = NONE;
        } else {
            tiles.remove(key);
        }
        leavingStale = true;
    }

    /** Whether the selection holds a tile. A tile being built that it does not hold may be abandoned. */
    public boolean wanted(long key) {
        Tile tile = tiles.get(key);
        return tile != null && tile.wanted;
    }

    /** Whether a built tile is still waiting to be stored; if not, discard it. */
    public boolean awaited(long key) {
        Tile tile = tiles.get(key);
        return tile != null && tile.work == BUILT;
    }

    /**
     * A built tile is stored and can be drawn. Where the tile was stored already (it was built
     * again), the new result takes the old one's place: the caller lets the old one's storage go.
     */
    public void placed(long key) {
        Tile tile = tiles.get(key);
        if (tile == null || tile.work != BUILT) {
            throw new IllegalStateException("Tile " + key + " was not built");
        }
        tile.stored = true;
        tile.work = NONE;
        tile.storedVersion = tile.buildVersion;
        leavingStale = true;
    }

    /**
     * A tile's build failed, or its result could not be stored. It is not tried again until it has
     * left the selection and come back, or its version moves, unless {@code again} is set. A stored
     * tile whose build again failed stays stored as it was.
     *
     * @param ticket the build's {@link #ticket}
     */
    public void failed(long key, long ticket, boolean again) {
        Tile tile = tiles.get(key);
        if (tile == null || (tile.work != BUILDING && tile.work != BUILT) || tile.ticket != ticket) {
            return;
        }
        if (tile.work == BUILDING) {
            building--;
        }
        if (!tile.wanted) {
            settleUnwanted(key, tile);
        } else if (again) {
            tile.work = QUEUED;
            cursor = 0;
        } else {
            tile.work = FAILED;
            leavingStale = true;
        }
    }

    /**
     * A stored tile is no longer needed though the selection holds it: finer tiles draw all its
     * ground. The caller lets its storage go. It is not built again before the next selection.
     */
    public void retire(long key) {
        Tile tile = tiles.get(key);
        if (tile == null || !tile.stored || !tile.wanted) {
            throw new IllegalStateException("Tile " + key + " is not stored and wanted");
        }
        tile.stored = false;
        if (tile.work != BUILDING && tile.work != BUILT) {
            tile.work = SPARED;
        }
        leavingStale = true;
    }

    /**
     * Whether the selection holds a tile that is not stored and is still to arrive: waiting to be built, being
     * built, or built and not yet stored. Not a tile spared or let go because finer tiles draw its ground, nor one
     * whose build failed.
     */
    public boolean coming(long key) {
        Tile tile = tiles.get(key);
        return tile != null && tile.wanted && !tile.stored && (tile.work == QUEUED || tile.work == BUILDING
            || tile.work == BUILT);
    }

    /** Whether the selection holds a tile whose build failed: it will not arrive while it stays wanted. */
    public boolean lost(long key) {
        Tile tile = tiles.get(key);
        return tile != null && tile.wanted && !tile.stored && tile.work == FAILED;
    }

    /** Whether a stored tile has left the selection and is kept only until its replacement is stored. */
    public boolean kept(long key) {
        Tile tile = tiles.get(key);
        return tile != null && tile.stored && !tile.wanted;
    }

    /** Whether a tile is stored and should be drawn: wanted, or kept until its replacement is. */
    public boolean drawn(long key) {
        Tile tile = tiles.get(key);
        return tile != null && tile.stored;
    }

    /**
     * A tile key's version: 0 until {@link #changed} moves it. A build is handed out for this
     * version, and a tile read from disk is valid only if it was written for it.
     */
    public long version(long key) {
        Long version = versions.get(key);
        return version == null ? 0 : version;
    }

    /** The version a stored tile was built for, or -1 for a tile that is not stored. */
    public long storedVersion(long key) {
        Tile tile = tiles.get(key);
        return tile == null || !tile.stored ? -1 : tile.storedVersion;
    }

    /**
     * Says that what a tile shows has changed, and to which version: for the overlay of edited
     * terrain, whose index numbers what it holds for each tile (an edit invalidates the tile of
     * every level that covers it, {@link TileKey#containing}). A version only moves forward: one
     * not above the key's present version changes nothing. A key need not be wanted; its version
     * is kept for when it is.
     *
     * <p>If the tile is wanted: stored, it is built again while it stays stored and drawn, and the
     * result takes its place; being built, its result is refused when it arrives and it is built
     * again; failed, it is tried again. A tile kept past the rings is built again only if it is
     * wanted again.
     *
     * @return whether the version moved
     */
    public boolean changed(long key, long version) {
        if (version <= version(key)) {
            return false;
        }
        versions.put(key, version);
        Tile tile = tiles.get(key);
        if (tile != null && tile.wanted && (tile.work == NONE || tile.work == FAILED)) {
            tile.work = QUEUED;
            cursor = 0;
        }
        return true;
    }

    /** {@link #changed(long, long)} to the next version. Returns the new version. */
    public long changed(long key) {
        long next = version(key) + 1;
        changed(key, next);
        return next;
    }

    /**
     * Builds a stored, wanted tile again for the version it has, while it stays stored and drawn:
     * the result takes its place. For a check of a stored result against a fresh one.
     *
     * @return whether the build was queued; not for a tile that is not stored and wanted, or already
     *         being built
     */
    public boolean rebuild(long key) {
        Tile tile = tiles.get(key);
        if (tile == null || !tile.stored || !tile.wanted || (tile.work != NONE && tile.work != FAILED)) {
            return false;
        }
        tile.work = QUEUED;
        cursor = 0;
        return true;
    }

    /**
     * The stored tiles that may be let go now, each listed once: those no longer wanted whose ground
     * is covered by placed tiles of the selection, and everything after a {@link #reset}. The
     * caller empties the list once it has let them go.
     */
    public ArrayList<Long> takeReleased() {
        return takeReleased(null);
    }

    /**
     * As {@link #takeReleased()}, but a placed tile of the selection counts as in place only if
     * {@code shown} accepts it too: for tiles that are stored and not yet drawn, as {@link Meet}
     * holds back, over whose ground a kept tile must go on drawing. Tell {@link #shownChanged} when
     * what it accepts may have changed.
     */
    public ArrayList<Long> takeReleased(LongPredicate shown) {
        if (leavingStale) {
            leavingStale = false;
            for (Iterator<Map.Entry<Long, Tile>> it = tiles.entrySet().iterator(); it.hasNext();) {
                Map.Entry<Long, Tile> entry = it.next();
                Tile tile = entry.getValue();
                if (tile.stored && !tile.wanted && !needed(entry.getKey(), shown)) {
                    released.add(entry.getKey());
                    if (tile.work == BUILDING) {
                        // Its result is refused when it arrives, which removes it.
                        tile.stored = false;
                    } else {
                        it.remove();
                    }
                }
            }
        }
        return released;
    }

    /** What the predicate given to {@link #takeReleased(LongPredicate)} accepts may have changed. */
    public void shownChanged() {
        leavingStale = true;
    }

    /** Whether a wanted tile over the same ground as {@code leaving} is not placed yet, or not shown. */
    private boolean needed(long leaving, LongPredicate shown) {
        for (int i = 0; i < wantedCount; i++) {
            long key = wanted[i];
            if (TileKey.covers(leaving, key) || TileKey.covers(key, leaving)) {
                Tile tile = tiles.get(key);
                // A tile that failed will not arrive, and one that is spared is not coming: neither
                // holds anything back. A stored one being built again is drawn already.
                if (tile != null && (!tile.stored || shown != null && !shown.test(key)) && tile.work != FAILED
                        && tile.work != SPARED) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Tiles being built now. */
    public int building() {
        return building;
    }

    /**
     * Tiles of the selection still to come: waiting to be built, being built, or built and not yet
     * stored, stored tiles being built again included. A tile that failed or is spared will not come
     * and is not counted, nor is one being built that the selection let go. 0 once everything the
     * selection asks for that can arrive has.
     */
    public int waiting() {
        int count = 0;
        for (int i = 0; i < wantedCount; i++) {
            Tile tile = tiles.get(wanted[i]);
            if (tile != null && (tile.work == QUEUED || tile.work == BUILDING || tile.work == BUILT)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Tiles of the selection, and of them those placed, of one level: {@code [wanted, placed]}. A
     * spared tile is counted as neither.
     */
    public void count(int level, int[] into) {
        into[0] = 0;
        into[1] = 0;
        for (int i = 0; i < wantedCount; i++) {
            if (TileKey.level(wanted[i]) == level) {
                Tile tile = tiles.get(wanted[i]);
                if (tile != null && tile.work == SPARED && !tile.stored) {
                    continue;
                }
                into[0]++;
                if (tile != null && tile.stored) {
                    into[1]++;
                }
            }
        }
    }

    /** Stored tiles kept past their time in the selection. */
    public int leaving() {
        int count = 0;
        for (Tile tile : tiles.values()) {
            if (tile.stored && !tile.wanted) {
                count++;
            }
        }
        return count;
    }
}

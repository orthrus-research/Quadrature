package cc.orthrus.quadrature.core.lod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;

/**
 * What distant terrain knows of the overlay of edits for each tile, and which patches to ask the server for next
 * (DISTANT 25). For each tile key: the version the server's index gives it, the version of the patch held and the
 * patch, the version drawn, and a request on its way.
 *
 * <p>A tile's patch is asked for while the tile is wanted and its index version is newer than both the patch held and
 * any request on its way. The nearest such tile goes first, within a budget of requests a second and of requests on
 * their way at once; a request unanswered for a while is counted lost and asked again. A patch that arrives for a tile
 * no longer wanted, or older than the one held, is dropped. A tile drawn with an older patch than the one held is
 * stale, and is merged and meshed again.
 *
 * <p>The version a tile's builds are made for is the schedule's ({@link TileSchedule#changed}); this keeps what the
 * overlay knows beside it: the index's, the patch's and the one the stored tile holds.
 *
 * <p>Not safe for use from more than one thread.
 *
 * @param <P> what a patch is: the overlay's message, which core does not know
 */
public final class OverlayTiles<P> {

    private static final class Tile<P> {
        long indexed;
        long held;
        P patch;
        long shown;
        long asked;
        long askedAt;
        /** The index version last asked for, and how many requests for it went unanswered. */
        long lastAsked;
        int lost;
        /** The index version given up on: asked {@link #TRIES} times without an answer. */
        long givenUp;
    }

    /** Requests a version is asked before the tile is given up on until its index moves on. */
    public static final int TRIES = 3;

    private final HashMap<Long, Tile<P>> tiles = new HashMap<>();
    private final int perSecond;
    private final int atOnce;
    private final long lostNanos;
    private double tokens;
    private long refilled = Long.MIN_VALUE;
    private int onTheirWay;
    private long requested;
    private long arrived;
    private long dropped;
    private long lost;
    private final ArrayList<Long> candidates = new ArrayList<>();

    /**
     * @param perSecond requests a second, and the most asked at once after a quiet while
     * @param atOnce    requests on their way at most
     * @param lostNanos how long a request waits before it is counted lost
     */
    public OverlayTiles(int perSecond, int atOnce, long lostNanos) {
        if (perSecond < 1 || atOnce < 1 || lostNanos < 1) {
            throw new IllegalArgumentException("A budget of " + perSecond + " a second, " + atOnce + " at once");
        }
        this.perSecond = perSecond;
        this.atOnce = atOnce;
        this.lostNanos = lostNanos;
    }

    /** Forgets every tile: a new world, or none. */
    public void reset() {
        tiles.clear();
        onTheirWay = 0;
    }

    /** The server's index version for a tile; 0, which is none, is not kept for a tile not known. */
    public void indexed(long key, long version) {
        Tile<P> tile = tiles.get(key);
        if (tile == null) {
            if (version <= 0) {
                return;
            }
            tile = new Tile<>();
            tiles.put(key, tile);
        }
        tile.indexed = Math.max(tile.indexed, version);
    }

    public long indexed(long key) {
        Tile<P> tile = tiles.get(key);
        return tile == null ? 0 : tile.indexed;
    }

    /**
     * Chooses the tiles to ask for now and counts them as asked: of the wanted tiles whose index is newer than what is
     * held and asked, the nearest to (x, z) first, within the budget.
     *
     * @return how many keys were written to {@code into}, at most its length
     */
    public int ask(LongPredicate wanted, double x, double z, long now, long[] into) {
        if (refilled == Long.MIN_VALUE) {
            refilled = now;
            tokens = perSecond;
        } else {
            tokens = Math.min(perSecond, tokens + (now - refilled) * 1e-9 * perSecond);
            refilled = now;
        }
        candidates.clear();
        for (Map.Entry<Long, Tile<P>> entry : tiles.entrySet()) {
            Tile<P> tile = entry.getValue();
            if (tile.asked > 0 && now - tile.askedAt > lostNanos) {
                if (++tile.lost >= TRIES) {
                    tile.givenUp = tile.lastAsked;
                }
                tile.asked = 0;
                onTheirWay--;
                lost++;
            }
            if (tile.indexed > tile.held && tile.indexed > tile.givenUp && tile.asked == 0
                    && wanted.test(entry.getKey())) {
                candidates.add(entry.getKey());
            }
        }
        int room = (int) Math.min(Math.min(into.length, Math.floor(tokens)), atOnce - onTheirWay);
        if (room <= 0 || candidates.isEmpty()) {
            return 0;
        }
        candidates.sort((a, b) -> Double.compare(distance(a, x, z), distance(b, x, z)));
        int count = Math.min(room, candidates.size());
        for (int i = 0; i < count; i++) {
            long key = candidates.get(i);
            Tile<P> tile = tiles.get(key);
            if (tile.indexed != tile.lastAsked) {
                tile.lost = 0;
                tile.lastAsked = tile.indexed;
            }
            tile.asked = tile.indexed;
            tile.askedAt = now;
            into[i] = key;
        }
        onTheirWay += count;
        tokens -= count;
        requested += count;
        return count;
    }

    /** How far a tile's middle lies from (x, z), squared. */
    static double distance(long key, double x, double z) {
        double half = TileKey.side(TileKey.level(key)) / 2.0;
        double dx = TileKey.originX(key) + half - x;
        double dz = TileKey.originZ(key) + half - z;
        return dx * dx + dz * dz;
    }

    /**
     * A patch arrived.
     *
     * @return whether it is kept: the tile is wanted and the patch is newer than the one held
     */
    public boolean arrived(long key, long version, P patch, boolean wanted) {
        Tile<P> tile = tiles.get(key);
        if (tile != null && tile.asked > 0) {
            tile.asked = 0;
            onTheirWay--;
        }
        if (!wanted || tile != null && version <= tile.held) {
            dropped++;
            return false;
        }
        if (tile == null) {
            tile = new Tile<>();
            tiles.put(key, tile);
        }
        tile.held = version;
        tile.indexed = Math.max(tile.indexed, version);
        tile.patch = patch;
        arrived++;
        return true;
    }

    /** The patch held for a tile, or null. */
    public P patch(long key) {
        Tile<P> tile = tiles.get(key);
        return tile == null ? null : tile.patch;
    }

    /** The version of the patch held, 0 for none. */
    public long held(long key) {
        Tile<P> tile = tiles.get(key);
        return tile == null ? 0 : tile.held;
    }

    /** The tile is drawn with the patch of this version, 0 for none. */
    public void shown(long key, long version) {
        Tile<P> tile = tiles.get(key);
        if (tile != null) {
            tile.shown = version;
        }
    }

    public long shown(long key) {
        Tile<P> tile = tiles.get(key);
        return tile == null ? 0 : tile.shown;
    }

    /**
     * Tiles still to come into the picture: wanted ones whose index is newer than the patch held and not given up on,
     * and stored ones drawn with an older patch than the one held.
     */
    public int pending(LongPredicate wanted, LongPredicate stored) {
        int count = 0;
        for (Map.Entry<Long, Tile<P>> entry : tiles.entrySet()) {
            Tile<P> tile = entry.getValue();
            long key = entry.getKey();
            if (tile.indexed > tile.held && tile.indexed > tile.givenUp && wanted.test(key)
                    || tile.patch != null && tile.held > tile.shown && stored.test(key)) {
                count++;
            }
        }
        return count;
    }

    /** Hands over each tile drawn with an older patch than the one held. */
    public void stale(LongConsumer into) {
        for (Map.Entry<Long, Tile<P>> entry : tiles.entrySet()) {
            Tile<P> tile = entry.getValue();
            if (tile.patch != null && tile.held > tile.shown) {
                into.accept(entry.getKey());
            }
        }
    }

    /** The tile was let go: what it held and drew is forgotten, and asked for again if it comes back. */
    public void forget(long key) {
        Tile<P> tile = tiles.remove(key);
        if (tile != null && tile.asked > 0) {
            onTheirWay--;
        }
    }

    /** Forgets the tiles the predicate accepts, as {@link #forget} does. */
    public void forgetIf(LongPredicate gone) {
        for (Iterator<Map.Entry<Long, Tile<P>>> it = tiles.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Long, Tile<P>> entry = it.next();
            if (gone.test(entry.getKey())) {
                if (entry.getValue().asked > 0) {
                    onTheirWay--;
                }
                it.remove();
            }
        }
    }

    /** Tiles known. */
    public int size() {
        return tiles.size();
    }

    /** Requests on their way. */
    public int onTheirWay() {
        return onTheirWay;
    }

    public long requested() {
        return requested;
    }

    public long arrived() {
        return arrived;
    }

    public long dropped() {
        return dropped;
    }

    public long lost() {
        return lost;
    }
}

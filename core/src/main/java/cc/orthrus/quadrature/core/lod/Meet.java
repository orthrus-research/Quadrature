package cc.orthrus.quadrature.core.lod;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;

/**
 * Which stored tiles may be shown so that no tile stands beside ground drawn two or more levels
 * coarser than it.
 *
 * <p>A tile is closed on its four sides from its floor to its surface ({@link RunMesher}), which
 * leaves no gap beside a tile of any level. Beside ground of the next coarser level the step
 * between the two surfaces is a cell of that level at most, as at every ring's edge. Beside ground
 * much coarser, as after a far jump, where kept tiles and the coarsest fill tiles still draw the
 * place, a cell of 8 or 64 blocks may lie well below the finer tile's edge, and the closed side
 * shows over it as a wall.
 *
 * <p><b>The rule.</b> A stored, wanted tile of level k meets its ground when, along each of its
 * four sides, the ground just beside it is drawn by a tile of level k + 1 or finer, or by no tile
 * at all. A tile that does not meet its ground is not shown, and the coarser tile under it goes on
 * drawing its place. Whether a tile meets depends on which others do, so the tiles that meet are
 * the largest set of which every member meets with only the others drawing: all stored, wanted
 * tiles are taken as meeting, and those that do not are taken out one at a time until none is
 * left to take.
 *
 * <p><b>No hole.</b> A tile is taken out only while a coarser tile over it is shown or kept, which
 * then draws its place. That stays true as others are taken out: the coarsest such tile is taken
 * out only if one coarser still lies over it, and a kept tile never is. A tile with nothing over it
 * is shown whatever lies beside it.
 *
 * <p>A tile kept past its ring is not held back, being there only to stand in; ground beside it
 * that is coarser by more than a level is what replaces it arriving, and lasts until the kept
 * tile is let go.
 *
 * <p>Not safe for use from more than one thread. Holds the last settled set.
 */
public final class Meet {

    /** What the caller knows of its tiles besides the candidates. */
    public interface Tiles {
        /** Whether the tile is stored and has left the selection: kept until what replaces it is shown. */
        boolean kept(long key);

        /**
         * Whether the selection holds the tile and it will not arrive: its build failed. Its ground
         * counts as of its own level, so that one failed tile holds no finer tile beside it back for
         * good.
         */
        default boolean lost(long key) {
            return false;
        }

        /**
         * Whether the tile is shown already. Such a tile is not taken out again, even beside ground
         * that has grown coarser since, as when a coarse tile arriving gives a kept tile's place
         * to it: taking it out would pop it back to the coarser tile under it.
         */
        default boolean shown(long key) {
            return false;
        }
    }

    private static final int[] DX = {0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0};

    private final int levels;
    private final HashSet<Long> met = new HashSet<>();
    /** For each tile key, how many of the tiles that meet lie under it, the key itself left out. */
    private final HashMap<Long, Integer> under = new HashMap<>();
    private final ArrayDeque<Long> asked = new ArrayDeque<>();
    private final HashSet<Long> queued = new HashSet<>();
    /** Tiles that do not meet their ground and stay only because they were shown already. */
    private final HashSet<Long> stayed = new HashSet<>();
    private Tiles tiles;
    private int heldBack;

    /** @param levels how many levels there are; no tile at or above this level is asked about */
    public Meet(int levels) {
        if (levels < 1 || levels > TileKey.LEVELS) {
            throw new IllegalArgumentException("Levels " + levels);
        }
        this.levels = levels;
    }

    /**
     * Settles which candidates meet their ground. The candidates are the stored, wanted tiles; any
     * other key never meets.
     */
    public void settle(long[] candidates, int count, Tiles tiles) {
        settle(candidates, count, tiles, true);
    }

    /**
     * As {@link #settle(long[], int, Tiles)}; with {@code hold} off every candidate meets, as
     * without the rule, and {@link #exposedSides} counts what that leaves standing.
     */
    public void settle(long[] candidates, int count, Tiles tiles, boolean hold) {
        this.tiles = tiles;
        met.clear();
        under.clear();
        asked.clear();
        queued.clear();
        stayed.clear();
        for (int i = 0; i < count; i++) {
            long key = candidates[i];
            if (TileKey.level(key) < levels && met.add(key)) {
                for (long over = key; TileKey.level(over) + 1 < levels;) {
                    over = TileKey.parent(over);
                    under.merge(over, 1, Integer::sum);
                }
            }
        }
        if (hold) {
            for (long key : met) {
                ask(key);
            }
        }
        while (!asked.isEmpty()) {
            long key = asked.poll();
            queued.remove(key);
            if (met.contains(key) && !meets(key) && backed(key)) {
                if (tiles.shown(key)) {
                    stayed.add(key);
                } else {
                    takeOut(key);
                }
            }
        }
        heldBack = count - met.size();
        this.tiles = null;
    }

    /** Whether a tile met its ground at the last {@link #settle}. */
    public boolean met(long key) {
        return met.contains(key);
    }

    /**
     * Whether a tile that meets at the last {@link #settle} does so only because it was shown
     * already: the ground beside it has grown coarser since.
     */
    public boolean stayed(long key) {
        return stayed.contains(key) && met.contains(key);
    }

    /** Tiles that stay at the last {@link #settle} though the ground beside them has grown coarser. */
    public int stayedCount() {
        int count = 0;
        for (long key : stayed) {
            count += met.contains(key) ? 1 : 0;
        }
        return count;
    }

    /** Candidates of the last {@link #settle} that did not meet their ground. */
    public int heldBack() {
        return heldBack;
    }

    /**
     * How many sides of the given tiles stand beside ground drawn two or more levels coarser, with
     * the tiles that met at the last {@link #settle} drawing and the kept tiles {@code tiles} names:
     * for the log, where with the rule on it counts only tiles with nothing over them.
     */
    public int exposedSides(long[] keys, int count, Tiles tiles) {
        this.tiles = tiles;
        int sides = 0;
        for (int i = 0; i < count; i++) {
            for (int d = 0; d < 4; d++) {
                if (!beside(keys[i], d)) {
                    sides++;
                }
            }
        }
        this.tiles = null;
        return sides;
    }

    private void ask(long key) {
        if (queued.add(key)) {
            asked.add(key);
        }
    }

    private void takeOut(long key) {
        met.remove(key);
        for (long over = key; TileKey.level(over) + 1 < levels;) {
            over = TileKey.parent(over);
            under.merge(over, -1, Integer::sum);
        }
        // Its place is drawn coarser now: ask again of every tile whose side lies along it, the
        // tiles beside it of its level, those over them and those under them along that side.
        for (int d = 0; d < 4; d++) {
            long beside = TileKey.of(TileKey.level(key), TileKey.x(key) + DX[d], TileKey.z(key) + DZ[d]);
            for (long over = beside;;) {
                if (met.contains(over)) {
                    ask(over);
                }
                if (TileKey.level(over) + 1 >= levels) {
                    break;
                }
                over = TileKey.parent(over);
            }
            askAlong(beside, d ^ 1);
        }
    }

    /** Asks again of the tiles under {@code key} that lie along its side {@code side}. */
    private void askAlong(long key, int side) {
        if (TileKey.level(key) == 0 || under.getOrDefault(key, 0) <= 0) {
            return;
        }
        for (int quarter = 0; quarter < 4; quarter++) {
            if (!onSide(quarter, side)) {
                continue;
            }
            long child = TileKey.child(key, quarter);
            if (met.contains(child)) {
                ask(child);
            }
            askAlong(child, side);
        }
    }

    /** Whether a tile meets its ground: along each side, ground of its level + 1 or finer, or none. */
    private boolean meets(long key) {
        for (int d = 0; d < 4; d++) {
            if (!beside(key, d)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the ground along one side of a tile, just beside it, is drawn by tiles of its level
     * + 1 or finer, or by none. Directions are north, south, west, east, as {@link #DX} and
     * {@link #DZ} step.
     */
    private boolean beside(long key, int direction) {
        int level = TileKey.level(key);
        long next = TileKey.of(level, TileKey.x(key) + DX[direction], TileKey.z(key) + DZ[direction]);
        if (level + 1 < levels && met.contains(TileKey.parent(next))) {
            return true;
        }
        return along(next, direction ^ 1, level + 1);
    }

    /**
     * Whether the strip of a tile's ground along its side {@code side} is drawn by tiles no
     * coarser than {@code limit}, or by none, given that no tile from its level up to
     * {@code limit} over it meets.
     */
    private boolean along(long key, int side, int limit) {
        if (met.contains(key) || tiles.lost(key)) {
            return true;
        }
        if (TileKey.level(key) > 0 && under.getOrDefault(key, 0) > 0) {
            for (int quarter = 0; quarter < 4; quarter++) {
                if (onSide(quarter, side) && !along(TileKey.child(key, quarter), side, limit)) {
                    return false;
                }
            }
            return true;
        }
        // Nothing that meets lies here or under it: a coarser tile that meets draws it, or else the
        // coarsest kept tile over it, or nothing.
        int kept = tiles.kept(key) ? TileKey.level(key) : -1;
        for (long over = key; TileKey.level(over) + 1 < levels;) {
            over = TileKey.parent(over);
            if (TileKey.level(over) > limit && met.contains(over)) {
                return false;
            }
            if (tiles.kept(over)) {
                kept = TileKey.level(over);
            }
        }
        return kept <= limit;
    }

    /** Whether a tile shown or kept lies over this one, to draw its place in its stead. */
    private boolean backed(long key) {
        for (long over = key; TileKey.level(over) + 1 < levels;) {
            over = TileKey.parent(over);
            if (met.contains(over) || tiles.kept(over)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a quarter of a tile (0 to 3, x then z) lies along its side: north, south, west, east. */
    private static boolean onSide(int quarter, int side) {
        switch (side) {
            case 0:
                return (quarter >> 1) == 0;
            case 1:
                return (quarter >> 1) == 1;
            case 2:
                return (quarter & 1) == 0;
            default:
                return (quarter & 1) == 1;
        }
    }
}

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
 * four sides, the ground just beside it is drawn by a tile of level k - 1 to k + 1, or by no tile
 * at all. Finer wanted tiles beside it answer for themselves; the bound below is for kept tiles,
 * which are never held back: a coarse tile arriving beside a kept tile much finer would leave the
 * kept tile's closed side standing over it. A tile that does not meet its ground is not shown, and the coarser tile under it goes on
 * drawing its place. Whether a tile meets depends on which others do, so the tiles that meet are
 * the largest set of which every member meets with only the others drawing: all stored, wanted
 * tiles are taken as meeting, and those that do not are taken out one at a time until none is
 * left to take.
 *
 * <p><b>No pop.</b> A kept tile draws a place only where no wanted tile is shown ({@link Cover}), so a coarse
 * tile shown over kept ground finer than it turns that ground coarser, and if a finer tile wanted there arrives
 * after it, the ground pops coarser and back. So a stored tile not shown yet also waits while a kept tile finer
 * than it, which no coarser kept tile hides, lies under it and a tile wanted over that kept tile's ground, from
 * the kept tile's level to just finer than this one, is still to come ({@link Tiles#coming}). Where the tile is
 * itself the level that place is to have, nothing finer comes and it is shown. It waits, as for a side, only
 * while its place is drawn without it.
 *
 * <p><b>No hole.</b> A tile is taken out only while its place is drawn without it: by a coarser
 * tile over it that is shown or kept, or, all of it, by finer tiles under it that are shown or
 * kept. Each taking out asks that of the tiles as they are then, and a kept tile is never taken
 * out, so every place drawn stays drawn. A tile whose place nothing else draws is shown whatever
 * lies beside it.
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

        /**
         * Whether the selection holds the tile, it is not stored, and it is still to arrive: not spared, let go
         * or failed. A coarser tile over kept ground that such a tile is to draw waits for it.
         */
        default boolean coming(long key) {
            return false;
        }
    }

    private static final int[] DX = {0, 0, -1, 1};
    private static final int[] DZ = {-1, 1, 0, 0};

    private final int levels;
    private final HashSet<Long> met = new HashSet<>();
    /** For each tile key, how many of the tiles that meet lie under it, the key itself left out. */
    private final HashMap<Long, Integer> under = new HashMap<>();
    /** For each tile key, how many kept tiles lie under it, the key itself left out. */
    private final HashMap<Long, Integer> keptUnder = new HashMap<>();
    private final ArrayDeque<Long> asked = new ArrayDeque<>();
    private final HashSet<Long> queued = new HashSet<>();
    /** Tiles that do not meet their ground and stay only because they were shown already. */
    private final HashSet<Long> stayed = new HashSet<>();
    private Tiles tiles;
    /** The coarser tile that met and drew the ground a side failed against, or -1. */
    private long offender = -1;
    private int heldBack;
    private int waited;
    private int aloneSides;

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
    public void settle(long[] candidates, int count, long[] kept, int keptCount, Tiles tiles) {
        settle(candidates, count, kept, keptCount, tiles, true);
    }

    /**
     * As {@link #settle(long[], int, long[], int, Tiles)}; with {@code hold} off every candidate
     * meets, as without the rule, and {@link #exposedSides} counts what that leaves standing.
     *
     * @param kept the tiles kept past their ring, which {@link Tiles#kept} accepts
     */
    public void settle(long[] candidates, int count, long[] kept, int keptCount, Tiles tiles, boolean hold) {
        this.tiles = tiles;
        met.clear();
        under.clear();
        keptUnder.clear();
        for (int i = 0; i < keptCount; i++) {
            for (long over = kept[i]; TileKey.level(over) + 1 < levels;) {
                over = TileKey.parent(over);
                keptUnder.merge(over, 1, Integer::sum);
            }
        }
        asked.clear();
        queued.clear();
        stayed.clear();
        waited = 0;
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
            if (!met.contains(key)) {
                continue;
            }
            offender = -1;
            if (meets(key)) {
                if (!tiles.shown(key) && wouldPop(key) && (backed(key) || drawnUnder(key))) {
                    // Shown now it would turn kept finer ground coarser before the finer tiles come.
                    takeOut(key);
                    waited++;
                }
                continue;
            }
            if (tiles.shown(key)) {
                // A shown tile stays; a coarser tile beside it that has just met gives way instead, if
                // its place is drawn without it.
                long coarse = offender;
                if (coarse != -1 && met.contains(coarse) && !tiles.shown(coarse)
                        && (backed(coarse) || drawnUnder(coarse))) {
                    takeOut(coarse);
                    ask(key);
                } else {
                    stayed.add(key);
                }
            } else if (backed(key) || drawnUnder(key)) {
                takeOut(key);
            }
        }
        // A tile that failed while others still met may meet once they are taken out.
        stayed.removeIf(key -> !met.contains(key) || meets(key));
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

    /**
     * Whether nothing but this tile draws some of its place, so that it is shown whatever lies
     * beside it: no coarser tile over it is shown or kept, and finer tiles under it do not draw all
     * of it. Asked of the tiles as last settled; for tests and the log.
     */
    public boolean alone(long key, Tiles tiles) {
        this.tiles = tiles;
        boolean alone = !backed(key) && !drawnUnder(key);
        this.tiles = null;
        return alone;
    }

    /** Candidates of the last {@link #settle} that did not meet their ground, or wait so as not to pop kept ground. */
    public int heldBack() {
        return heldBack;
    }

    /** Of those, the tiles that met their ground and wait so as not to turn kept finer ground coarser. */
    public int waited() {
        return waited;
    }

    /**
     * Whether showing a tile would turn kept ground finer than it coarser before the finer tiles wanted over that
     * ground arrive: a kept tile under it that no coarser kept tile under it hides, over whose ground a tile from
     * the kept tile's level to just finer than this one is still to come.
     */
    private boolean wouldPop(long key) {
        int level = TileKey.level(key);
        return level > 0 && keptUnder.getOrDefault(key, 0) > 0 && keptAwaitingFiner(key, level);
    }

    private boolean keptAwaitingFiner(long key, int below) {
        for (int quarter = 0; quarter < 4; quarter++) {
            long child = TileKey.child(key, quarter);
            if (tiles.kept(child)) {
                for (long over = child; TileKey.level(over) < below; over = TileKey.parent(over)) {
                    if (tiles.coming(over)) {
                        return true;
                    }
                }
            } else if (TileKey.level(child) > 0 && keptUnder.getOrDefault(child, 0) > 0
                    && keptAwaitingFiner(child, below)) {
                return true;
            }
        }
        return false;
    }

    /**
     * How many sides of the given tiles stand beside ground drawn two or more levels coarser, with
     * the tiles that met at the last {@link #settle} drawing and the kept tiles {@code tiles} names:
     * for the log, where with the rule on it counts only tiles with nothing over them.
     */
    public int exposedSides(long[] keys, int count, Tiles tiles) {
        this.tiles = tiles;
        int sides = 0;
        aloneSides = 0;
        for (int i = 0; i < count; i++) {
            boolean alone = !backed(keys[i]) && !drawnUnder(keys[i]);
            for (int d = 0; d < 4; d++) {
                if (!beside(keys[i], d)) {
                    sides++;
                    aloneSides += alone ? 1 : 0;
                }
            }
        }
        this.tiles = null;
        return sides;
    }

    /** Of the sides {@link #exposedSides} last counted, those of tiles nothing else could stand in for. */
    public int aloneSides() {
        return aloneSides;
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
        // And of the tiles under it, beside which it drew.
        askUnder(key);
    }

    /** Asks again of every tile that meets under {@code key}. */
    private void askUnder(long key) {
        if (TileKey.level(key) == 0 || under.getOrDefault(key, 0) <= 0) {
            return;
        }
        for (int quarter = 0; quarter < 4; quarter++) {
            long child = TileKey.child(key, quarter);
            if (met.contains(child)) {
                ask(child);
            }
            askUnder(child);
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

    /** Whether a tile meets its ground: along each side, ground within a level of its own, or none. */
    private boolean meets(long key) {
        for (int d = 0; d < 4; d++) {
            if (!beside(key, d)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the ground along one side of a tile, just beside it, is drawn by tiles within a level
     * of its own, or by none: finer wanted tiles are not asked, they ask for themselves. Directions
     * are north, south, west, east, as {@link #DX} and {@link #DZ} step.
     */
    private boolean beside(long key, int direction) {
        if (finerAlong(key, direction)) {
            // Finer tiles that meet draw all of this side; this tile, a band's or a stand-in, does not.
            return true;
        }
        int level = TileKey.level(key);
        long next = TileKey.of(level, TileKey.x(key) + DX[direction], TileKey.z(key) + DZ[direction]);
        if (level + 1 < levels && met.contains(TileKey.parent(next))) {
            return true;
        }
        return along(next, direction ^ 1, level - 1, level + 1, false);
    }

    /**
     * Whether the strip of a tile's ground along its side {@code side} is drawn by tiles that meet
     * no coarser than {@code limit}, and no finer than {@code floor} where they are shown already
     * and so stay, or by kept tiles from {@code floor} to {@code limit}, or by none, given that no
     * tile from its level up to {@code limit} over it meets but where {@code covered} says one
     * between does.
     */
    private boolean along(long key, int side, int floor, int limit, boolean covered) {
        if (tiles.lost(key)) {
            return true;
        }
        boolean meets = met.contains(key);
        if (meets && TileKey.level(key) < floor && tiles.shown(key)) {
            // A finer tile shown already stays: this one would stand beside it two levels coarser.
            return false;
        }
        covered |= meets;
        if (TileKey.level(key) > 0 && under.getOrDefault(key, 0) > 0) {
            for (int quarter = 0; quarter < 4; quarter++) {
                if (onSide(quarter, side) && !along(TileKey.child(key, quarter), side, floor, limit, covered)) {
                    return false;
                }
            }
            return true;
        }
        if (covered) {
            return true;
        }
        // Nothing that meets lies here or under it: a coarser tile that meets draws it, or else the
        // coarsest kept tile over it, or kept tiles under it, or nothing.
        int kept = tiles.kept(key) ? TileKey.level(key) : -1;
        for (long over = key; TileKey.level(over) + 1 < levels;) {
            over = TileKey.parent(over);
            if (TileKey.level(over) > limit && met.contains(over)) {
                offender = over;
                return false;
            }
            if (tiles.kept(over)) {
                kept = TileKey.level(over);
            }
        }
        if (kept >= 0) {
            return kept >= floor && kept <= limit;
        }
        return keptAlong(key, side, floor);
    }

    /** Whether tiles under this one that meet draw all of its strip along its side {@code side}. */
    private boolean finerAlong(long key, int side) {
        if (TileKey.level(key) == 0 || under.getOrDefault(key, 0) <= 0) {
            return false;
        }
        for (int quarter = 0; quarter < 4; quarter++) {
            if (!onSide(quarter, side)) {
                continue;
            }
            long child = TileKey.child(key, quarter);
            if (!met.contains(child) && !finerAlong(child, side)) {
                return false;
            }
        }
        return true;
    }

    /** Whether the kept tiles under a tile along its side, where nothing meets, are no finer than {@code floor}. */
    private boolean keptAlong(long key, int side, int floor) {
        if (TileKey.level(key) == 0 || keptUnder.getOrDefault(key, 0) <= 0) {
            return true;
        }
        for (int quarter = 0; quarter < 4; quarter++) {
            if (!onSide(quarter, side)) {
                continue;
            }
            long child = TileKey.child(key, quarter);
            if (tiles.kept(child) ? TileKey.level(child) < floor : !keptAlong(child, side, floor)) {
                return false;
            }
        }
        return true;
    }

    /** Whether all of a tile's place is drawn by finer tiles under it that meet or are kept. */
    private boolean drawnUnder(long key) {
        if (TileKey.level(key) == 0 || under.getOrDefault(key, 0) <= 0 && keptUnder.getOrDefault(key, 0) <= 0) {
            return false;
        }
        for (int quarter = 0; quarter < 4; quarter++) {
            long child = TileKey.child(key, quarter);
            if (!met.contains(child) && !tiles.kept(child) && !drawnUnder(child)) {
                return false;
            }
        }
        return true;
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

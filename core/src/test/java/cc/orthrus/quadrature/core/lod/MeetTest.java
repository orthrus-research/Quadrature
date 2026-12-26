package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

class MeetTest {

    /**
     * Distant terrain's schedule, cover and rule played out without a game: tiles built one at a
     * time in the selection's order, fill tiles not built or let go once spare, kept tiles let go
     * once what replaces them is shown. A tile is shown as soon as it meets its ground; the fade is
     * left out.
     */
    private static final class Play {
        final int levels;
        final long half;
        final Rings rings;
        final TileSchedule schedule = new TileSchedule();
        final Meet meet;
        final Set<Long> stored = new HashSet<>();
        final Cover cover;
        final boolean hold;
        final Set<Long> everMet = new HashSet<>();
        int built;
        int fillBuilt;
        /** Edges beside much coarser or much finer kept ground left by tiles the rule shows whatever lies beside. */
        int exempted;
        long cameraX;
        long cameraZ;

        Play(int levels, long half, boolean meetFirst, boolean hold) {
            this.levels = levels;
            this.half = half;
            this.hold = hold;
            rings = new Rings(384, levels);
            rings.overlap(true);
            rings.fill(true);
            rings.nearFirst(!meetFirst);
            rings.meetFirst(meetFirst);
            meet = new Meet(levels);
            cover = new Cover(rings, new Cover.Tiles() {
                @Override
                public boolean wanted(long key) {
                    return schedule.wanted(key);
                }

                @Override
                public boolean shown(long key) {
                    return Play.this.shown(key);
                }

                @Override
                public boolean kept(long key) {
                    return schedule.kept(key);
                }
            });
        }

        boolean shown(long key) {
            return stored.contains(key) && schedule.wanted(key) && meet.met(key);
        }

        final Meet.Tiles tiles = new Meet.Tiles() {
            @Override
            public boolean kept(long key) {
                return schedule.kept(key);
            }

            @Override
            public boolean lost(long key) {
                return schedule.lost(key);
            }

            @Override
            public boolean shown(long key) {
                return shownLast.contains(key);
            }

            @Override
            public boolean coming(long key) {
                return waitForFiner && schedule.coming(key);
            }
        };
        /** Whether a coarse tile over kept finer ground waits for the finer tiles to come (Meet's no-pop rule). */
        boolean waitForFiner = true;
        /** Tiles shown at the last settling, which stay shown. */
        final Set<Long> shownLast = new HashSet<>();
        /** Tiles first shown with nothing over them, which the rule shows whatever lies beside. */
        final Set<Long> shownBare = new HashSet<>();

        void moveTo(long x, long z) {
            cameraX = x;
            cameraZ = z;
            if (half > 0) {
                rings.select(x, z, -half, -half, half, half);
            } else {
                rings.select(x, z);
            }
            schedule.want(rings);
            settle();
        }

        void settle() {
            long[] keys = new long[stored.size()];
            long[] keptKeys = new long[stored.size()];
            int count = 0;
            int keptCount = 0;
            for (long key : stored) {
                if (schedule.wanted(key)) {
                    keys[count++] = key;
                } else if (schedule.kept(key)) {
                    keptKeys[keptCount++] = key;
                }
            }
            meet.settle(keys, count, keptKeys, keptCount, tiles, hold);
            schedule.shownChanged();
            shownLast.clear();
            // A tile let go and stored again comes as a new one.
            everMet.removeIf(key -> !stored.contains(key) || !schedule.wanted(key));
            for (int i = 0; i < count; i++) {
                if (meet.met(keys[i])) {
                    if (!everMet.contains(keys[i]) && meet.alone(keys[i], tiles)) {
                        shownBare.add(keys[i]);
                    }
                    shownLast.add(keys[i]);
                    everMet.add(keys[i]);
                }
            }
        }

        /** Lets spare fill tiles and replaced kept tiles go. */
        void letGo() {
            for (long key : new ArrayList<>(stored)) {
                if (schedule.wanted(key) && cover.spare(key)) {
                    schedule.retire(key);
                    stored.remove(key);
                }
            }
            settle();
            for (long key : schedule.takeReleased(this::shown)) {
                stored.remove(key);
            }
            schedule.takeReleased().clear();
            settle();
        }

        /** Builds the next tile; false when none is left to build. */
        boolean step() {
            letGo();
            long key = schedule.next(1, cover::spare);
            if (key == -1) {
                return false;
            }
            long ticket = schedule.ticket(key);
            assertTrue(schedule.built(key, ticket));
            schedule.placed(key);
            stored.add(key);
            built++;
            fillBuilt += rings.filling(key) ? 1 : 0;
            settle();
            return true;
        }

        void arrive(String when, Runnable check) {
            int guard = 0;
            while (step()) {
                if (check != null) {
                    check.run();
                }
                if (++guard > 100_000) {
                    fail(when + ": never done");
                }
            }
            letGo();
            if (check != null) {
                check.run();
            }
        }

        /** The tile that draws a place of 64 blocks: the finest shown, else the coarsest kept, else -1. */
        long drawer(long x, long z) {
            for (int level = 0; level < levels; level++) {
                long key = TileKey.of(level, (int) (x >> level), (int) (z >> level));
                if (shown(key)) {
                    return key;
                }
            }
            for (int level = levels - 1; level >= 0; level--) {
                long key = TileKey.of(level, (int) (x >> level), (int) (z >> level));
                if (schedule.kept(key) && stored.contains(key)) {
                    return key;
                }
            }
            return -1;
        }

        boolean backed(long key) {
            for (long over = key; TileKey.level(over) + 1 < levels;) {
                over = TileKey.parent(over);
                if (shown(over) || schedule.kept(over) && stored.contains(over)) {
                    return true;
                }
            }
            return false;
        }

        /** The places of 64 blocks the rings and the kept tiles span. */
        long[] span() {
            long[] box = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
            for (long key : stored) {
                long side = TileKey.side(TileKey.level(key)) / 64;
                box[0] = Math.min(box[0], TileKey.originX(key) / 64);
                box[1] = Math.min(box[1], TileKey.originZ(key) / 64);
                box[2] = Math.max(box[2], TileKey.originX(key) / 64 + side);
                box[3] = Math.max(box[3], TileKey.originZ(key) / 64 + side);
            }
            return box;
        }

        /** Places drawn now that a tile of the selection lies over, at a stride: ground that is to stay drawn. */
        Set<Long> drawn(long[] box, int stride) {
            Set<Long> places = new HashSet<>();
            for (long z = box[1]; z < box[3]; z += stride) {
                for (long x = box[0]; x < box[2]; x += stride) {
                    boolean selected = false;
                    for (int level = 0; level < levels && !selected; level++) {
                        selected = schedule.wanted(TileKey.of(level, (int) (x >> level), (int) (z >> level)));
                    }
                    if (selected && drawer(x, z) != -1) {
                        places.add(x << 32 ^ (z & 0xFFFFFFFFL));
                    }
                }
            }
            return places;
        }

        /**
         * Across every edge between two places of 64 blocks in the box: the drawer of one, if shown
         * and with a tile over it, stands beside ground at most a level coarser. Every place in
         * {@code before} is still drawn, and so is every place under a stored tile. A tile once
         * shown stays shown while it is stored and wanted.
         *
         * @return edges standing beside ground two or more levels coarser
         */
        int check(String when, long[] box, int stride, Set<Long> before, boolean strict) {
            int walls = 0;
            for (long key : everMet) {
                if (stored.contains(key) && schedule.wanted(key) && !meet.met(key)) {
                    fail(when + ": tile " + TileKey.level(key) + " " + TileKey.x(key) + " " + TileKey.z(key)
                        + " was shown and is held back again");
                }
            }
            long[][] steps = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
            for (long z = box[1]; z < box[3]; z += stride) {
                for (long x = box[0]; x < box[2]; x += stride) {
                    long here = drawer(x, z);
                    if (here == -1) {
                        if (before != null && before.contains(x << 32 ^ (z & 0xFFFFFFFFL))) {
                            fail(when + ": place " + x + " " + z + " was drawn and is not");
                        }
                        for (int level = 0; level < levels; level++) {
                            if (stored.contains(TileKey.of(level, (int) (x >> level), (int) (z >> level)))) {
                                fail(when + ": place " + x + " " + z + " under a stored tile is drawn by none");
                            }
                        }
                        continue;
                    }
                    if (schedule.kept(here)) {
                        continue;
                    }
                    boolean exempt = meet.alone(here, tiles) || meet.stayed(here) || shownBare.contains(here);
                    for (long[] step : steps) {
                        long there = drawer(x + step[0], z + step[1]);
                        // Coarser by two levels or more, or a kept tile finer by two or more.
                        if (there != -1 && (TileKey.level(there) >= TileKey.level(here) + 2
                                || schedule.kept(there) && TileKey.level(there) <= TileKey.level(here) - 2)) {
                            if (exempt) {
                                exempted++;
                                continue;
                            }
                            walls++;
                            if (strict) {
                                fail(when + ": place " + x + " " + z + " drawn by level " + TileKey.level(here)
                                    + " stands beside level " + TileKey.level(there)
                                    + (schedule.kept(there) ? ", kept" : ""));
                            }
                        }
                    }
                }
            }
            return walls;
        }

        int heldBack() {
            return meet.heldBack();
        }

        /** Tiles of a level that are shown. */
        int shownOf(int level) {
            int count = 0;
            for (long key : stored) {
                count += TileKey.level(key) == level && shown(key) ? 1 : 0;
            }
            return count;
        }
    }

    @Test
    void afterAFarJumpNoShownTileStandsBesideGroundTwoLevelsCoarserAndNoHoleOpens() {
        long[][] jumps = {{-320, -362, 1680, -362}, {0, 0, 2000, -72}, {1000, -3000, 1000 + 96, -3000},
            {-4991, 12072, -3000, 12000}, {0, 0, 40000, 40000}};
        for (long[] j : jumps) {
            Play play = new Play(5, 0, true, true);
            play.moveTo(j[0], j[1]);
            play.arrive("settling", null);
            assertEquals(0, play.heldBack(), "the old place settled holds nothing back");
            play.moveTo(j[2], j[3]);
            long[] box = play.span();
            Set<Long> before = play.drawn(box, 1);
            String name = "jump " + j[0] + " " + j[1] + " to " + j[2] + " " + j[3];
            play.check(name + ", nothing new stored", box, 1, before, true);
            int[] steps = {0};
            play.arrive(name, () -> {
                if (++steps[0] % 3 == 0) {
                    play.check(name + ", " + play.built + " new tiles built", box, 1, before, true);
                }
            });
            play.check(name + ", all stored", box, 1, before, true);
            if (j == jumps[0]) {
                // The kept tour's jump: no tile is shown there for want of any other to draw its place.
                assertEquals(0, play.exempted, name + ": edges left by tiles shown alone");
            }
            assertEquals(0, play.heldBack(), name + ": once all have arrived, nothing is held back");
            assertEquals(0, play.schedule.leaving(), name + ": every kept tile let go");
        }
    }

    @Test
    void withoutTheRuleTheSameJumpLeavesWallsWhichTheRuleTakesAway() {
        Play off = new Play(5, 0, false, false);
        off.moveTo(-320, -362);
        off.arrive("settling", null);
        off.moveTo(1680, -362);
        long[] box = off.span();
        int[] walls = {0};
        off.arrive("off", () -> walls[0] = Math.max(walls[0], off.check("off", box, 1, null, false)));
        assertTrue(walls[0] > 0, "the near order without the rule stands level 0 beside coarse ground");
    }

    @Test
    void aColdJoinInTheLabsWorldArrivesWithoutAWallOrAHoleAndHoldsNothingBackOnceWhole() {
        // A world whose edge lies inside tiles, so that rings end partway through the coarsest ones.
        for (long half : new long[] {16384, 10000}) {
            Play play = new Play(7, half, true, true);
            play.moveTo(-3000, 12000 % half);
            int[] steps = {0};
            int[] firstFine = {-1};
            play.arrive("cold, half " + half, () -> {
                if (firstFine[0] < 0 && play.shownOf(0) > 0) {
                    firstFine[0] = play.built;
                }
                if (++steps[0] % 40 == 0) {
                    play.check("cold, half " + half + ", " + play.built + " built", play.span(), 4, null, true);
                }
            });
            play.check("cold, half " + half + ", whole", play.span(), 2, null, true);
            assertEquals(0, play.heldBack(), "half " + half + ": once whole, nothing is held back");
            // Level 0 begins to show within the first tenth of the tiles.
            assertTrue(firstFine[0] > 0 && firstFine[0] < play.built / 10, "half " + half + ": level 0 first shown after "
                + firstFine[0] + " of " + play.built);
        }
    }

    @Test
    void stepsInTravelBuildNoFillTileAndHoldNothingBack() {
        for (long step : new long[] {32, 128}) {
            Play play = new Play(6, 0, true, true);
            play.moveTo(1000, -3000);
            play.arrive("settling", null);
            int fillBefore = play.fillBuilt;
            for (int i = 1; i <= 8; i++) {
                play.moveTo(1000 + i * step, -3000);
                long[] box = play.span();
                Set<Long> before = play.drawn(box, 2);
                String name = "step " + step + " number " + i;
                play.arrive(name, () -> play.check(name, box, 2, before, true));
                assertEquals(0, play.heldBack(), name + ": nothing held back");
            }
            assertEquals(fillBefore, play.fillBuilt, "steps of " + step + " build no fill tile");
        }
    }

    @Test
    void aFailedTileHoldsNoFinerTileBesideItBackForGood() {
        Play play = new Play(5, 0, true, true);
        play.moveTo(0, 0);
        // Every tile built but one of level 2 in its ring, whose build fails.
        long lost = -1;
        while (true) {
            play.letGo();
            long key = play.schedule.next(1, play.cover::spare);
            if (key == -1) {
                break;
            }
            long ticket = play.schedule.ticket(key);
            if (lost == -1 && TileKey.level(key) == 2 && !play.rings.filling(key)) {
                lost = key;
                play.schedule.failed(key, ticket, false);
                continue;
            }
            assertTrue(play.schedule.built(key, ticket));
            play.schedule.placed(key);
            play.stored.add(key);
            play.settle();
        }
        play.letGo();
        assertTrue(play.schedule.lost(lost));
        assertEquals(0, play.heldBack(), "a failed tile holds nothing back");
    }

    /**
     * The kept tour's jump and four others: after the jump, over the places within 48 level 0 tiles of the new place,
     * none is drawn coarser than it has been since the jump and then finer again (DISTANT 28.3); without the wait
     * the kept tour's jump pops 256 places, kept level 1 and 2 ground under a level 4 band tile shown two tiles
     * before the level 3 tiles over it. Places that turn coarser and stay so are kept ground whose level is now
     * coarser.
     */
    @Test
    void afterAFarJumpNoKeptGroundTurnsCoarserAndBack() {
        long[][] jumps = {{-320, -362, 1680, -362}, {0, 0, 2000, -72}, {1000, -3000, 1000 + 96, -3000},
            {-4991, 12072, -3000, 12000}, {0, 0, 40000, 40000}};
        StringBuilder popped = new StringBuilder();
        for (long[] j : jumps) {
            int[] counts = pops(j, true);
            if (counts[1] != 0) {
                popped.append(" jump ").append(j[0]).append(' ').append(j[1]).append(" to ").append(j[2]).append(' ')
                    .append(j[3]).append(": ").append(counts[1]).append(" of ").append(counts[0]).append(';');
            }
        }
        assertEquals("", popped.toString(), "places drawn coarser and then finer again");
        int[] without = pops(jumps[0], false);
        assertEquals(256, without[1], "the kept tour's jump without the wait");
        assertEquals(pops(jumps[0], true)[2], without[2], "level 0 is whole after as many tiles either way");
    }

    /** Places drawn coarser since the jump, those of them finer again, and the tiles built when level 0 was whole. */
    private static int[] pops(long[] jump, boolean wait) {
        Play play = new Play(7, 0, true, true);
        play.waitForFiner = wait;
        play.moveTo(jump[0], jump[1]);
        play.arrive("settling", null);
        play.moveTo(jump[2], jump[3]);
        Pops pops = new Pops(97);
        pops.reset(Math.floorDiv(jump[2], 64L), Math.floorDiv(jump[3], 64L));
        int[] fineWhole = {-1};
        Runnable look = () -> {
            for (int z = 0; z < pops.side(); z++) {
                for (int x = 0; x < pops.side(); x++) {
                    long at = play.drawer(pops.firstX() + x, pops.firstZ() + z);
                    pops.observe(pops.firstX() + x, pops.firstZ() + z, at == -1 ? -1 : TileKey.level(at));
                }
            }
            if (fineWhole[0] < 0 && play.shownOf(0) == 144) {
                fineWhole[0] = play.built;
            }
        };
        look.run();
        play.arrive("pops", look);
        return new int[] {pops.coarsened(), pops.restored(), fineWhole[0]};
    }
}

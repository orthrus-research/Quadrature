package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

class TileScheduleVersionTest {

    private static TileSchedule storedAll(Rings rings) {
        TileSchedule schedule = new TileSchedule();
        schedule.want(rings);
        for (long key = schedule.next(10_000); key != -1; key = schedule.next(10_000)) {
            assertTrue(schedule.built(key, schedule.ticket(key)));
            schedule.placed(key);
        }
        return schedule;
    }

    private static Rings rings(long x, long z) {
        Rings rings = new Rings(384, 3);
        rings.select(x, z);
        return rings;
    }

    @Test
    void versionsStartAtZeroAndOnlyMoveForward() {
        TileSchedule schedule = new TileSchedule();
        long key = TileKey.of(2, 3, -4);
        assertEquals(0, schedule.version(key));
        assertTrue(schedule.changed(key, 5));
        assertFalse(schedule.changed(key, 5));
        assertFalse(schedule.changed(key, 2));
        assertEquals(5, schedule.version(key));
        assertEquals(6, schedule.changed(key));
        assertEquals(6, schedule.version(key));
        assertEquals(-1, schedule.storedVersion(key));
        // A new world forgets them.
        schedule.reset();
        assertEquals(0, schedule.version(key));
    }

    @Test
    void aStoredTileWhoseVersionMovesIsBuiltAgainWhileItStaysDrawn() {
        Rings rings = rings(0, 0);
        TileSchedule schedule = storedAll(rings);
        long key = rings.tile(rings.count() - 1);
        assertEquals(0, schedule.storedVersion(key));
        assertEquals(0, schedule.waiting());
        schedule.changed(key, 3);
        assertEquals(1, schedule.waiting(), "a tile to be built again is still to come");
        assertEquals(key, schedule.next(8));
        assertEquals(-1, schedule.next(8), "only the changed tile is built");
        assertTrue(schedule.drawn(key), "the old result is drawn while the new one is built");
        int[] count = new int[2];
        schedule.count(TileKey.level(key), count);
        assertEquals(count[0], count[1], "and still counts as stored");
        assertTrue(schedule.built(key, schedule.ticket(key)));
        schedule.placed(key);
        assertEquals(3, schedule.storedVersion(key));
        assertEquals(0, schedule.waiting());
        assertTrue(schedule.takeReleased().isEmpty(), "nothing is let go: the new result takes the old one's place");
    }

    @Test
    void aTileChangedWhileBeingBuiltIsRefusedAndBuiltAgainUnderANewTicket() {
        Rings rings = rings(0, 0);
        TileSchedule schedule = new TileSchedule();
        schedule.want(rings);
        long key = schedule.next(1);
        long first = schedule.ticket(key);
        schedule.changed(key);
        assertEquals(1, schedule.building());
        assertFalse(schedule.built(key, first));
        assertEquals(0, schedule.building());
        assertFalse(schedule.drawn(key));
        assertEquals(key, schedule.next(1), "it is handed out again before the rest");
        long second = schedule.ticket(key);
        assertNotEquals(first, second);
        assertFalse(schedule.built(key, first), "the old ticket stays refused");
        assertTrue(schedule.built(key, second));
        schedule.placed(key);
        assertEquals(1, schedule.storedVersion(key));
    }

    @Test
    void aVersionGivenBeforeATileIsWantedHoldsWhenItIs() {
        Rings rings = rings(0, 0);
        long key = rings.tile(0);
        TileSchedule schedule = new TileSchedule();
        schedule.changed(key, 9);
        schedule.want(rings);
        assertEquals(key, schedule.next(1));
        assertTrue(schedule.built(key, schedule.ticket(key)));
        schedule.placed(key);
        assertEquals(9, schedule.storedVersion(key));
    }

    @Test
    void aFailedTileIsTriedAgainWhenItsVersionMoves() {
        Rings rings = rings(0, 0);
        TileSchedule schedule = new TileSchedule();
        schedule.want(rings);
        long key = schedule.next(1);
        schedule.failed(key, schedule.ticket(key), false);
        Set<Long> rest = new HashSet<>();
        for (long next = schedule.next(10_000); next != -1; next = schedule.next(10_000)) {
            rest.add(next);
        }
        assertFalse(rest.contains(key));
        schedule.changed(key);
        assertEquals(key, schedule.next(10_000));
    }

    @Test
    void aKeptTileChangedWhileOutOfTheRingsIsBuiltAgainOnlyOnceWantedAgain() {
        Rings home = rings(0, 0);
        TileSchedule schedule = storedAll(home);
        long key = home.tile(0);
        Rings away = rings(100_000, 0);
        schedule.want(away);
        assertTrue(schedule.kept(key));
        schedule.changed(key, 4);
        boolean handedOut = false;
        for (long next = schedule.next(10_000); next != -1; next = schedule.next(10_000)) {
            handedOut |= next == key;
        }
        assertFalse(handedOut, "a kept tile is not built again");
        schedule.want(home);
        assertTrue(schedule.drawn(key));
        handedOut = false;
        for (long next = schedule.next(10_000); next != -1; next = schedule.next(10_000)) {
            handedOut |= next == key;
        }
        assertTrue(handedOut, "wanted again, it is built for its new version");
    }

    @Test
    void aRebuildChecksAStoredTileWithoutMovingItsVersion() {
        Rings rings = rings(0, 0);
        TileSchedule schedule = storedAll(rings);
        long key = rings.tile(5);
        assertFalse(schedule.rebuild(TileKey.of(0, 1_000, 1_000)), "not stored");
        assertTrue(schedule.rebuild(key));
        assertFalse(schedule.rebuild(key), "already to be built");
        assertEquals(key, schedule.next(8));
        assertFalse(schedule.rebuild(key), "being built");
        assertTrue(schedule.built(key, schedule.ticket(key)));
        schedule.placed(key);
        assertEquals(0, schedule.storedVersion(key));
        assertEquals(0, schedule.version(key));
    }

    @Test
    void aTileBeingBuiltAgainDoesNotHoldBackTheTilesItsGroundReplaces() {
        TileSchedule schedule = storedAll(rings(0, 0));
        Rings moved = rings(512, 0);
        schedule.want(moved);
        int leaving = schedule.leaving();
        assertTrue(leaving > 0);
        // Build everything new; then change every wanted stored tile, so each is being built again.
        for (long key = schedule.next(10_000); key != -1; key = schedule.next(10_000)) {
            assertTrue(schedule.built(key, schedule.ticket(key)));
            schedule.placed(key);
        }
        schedule.takeReleased().clear();
        assertEquals(0, schedule.leaving());
        schedule.want(rings(0, 0));
        for (int i = 0; i < moved.count(); i++) {
            schedule.changed(moved.tile(i));
        }
        // What the move back left behind is kept only until tiles over its ground are stored: the
        // ones being built again, whose builds are left unfinished here, do not count as missing.
        Rings back = rings(0, 0);
        int rebuilding = 0;
        for (long key = schedule.next(10_000); key != -1; key = schedule.next(10_000)) {
            if (schedule.drawn(key)) {
                rebuilding++;
                continue;
            }
            assertTrue(schedule.built(key, schedule.ticket(key)));
            schedule.placed(key);
        }
        assertTrue(rebuilding > 0);
        assertEquals(rebuilding, schedule.building());
        schedule.takeReleased().clear();
        assertEquals(0, schedule.leaving());
        for (int i = 0; i < back.count(); i++) {
            assertTrue(schedule.drawn(back.tile(i)));
        }
    }

    @Test
    void ticketsAreNeverHandedOutTwiceAcrossWorlds() {
        Rings rings = rings(0, 0);
        TileSchedule schedule = new TileSchedule();
        Set<Long> tickets = new HashSet<>();
        for (int world = 0; world < 3; world++) {
            schedule.want(rings);
            for (long key = schedule.next(10_000); key != -1; key = schedule.next(10_000)) {
                assertTrue(tickets.add(schedule.ticket(key)));
            }
            schedule.reset();
        }
    }

    @Test
    void theTileOfALevelHoldingABlockColumnCoversIt() {
        for (int level = 0; level < 7; level++) {
            for (long[] block : new long[][] {{0, 0}, {-1, -1}, {63, 64}, {-12_345, 98_765}}) {
                long key = TileKey.containing(level, block[0], block[1]);
                assertEquals(level, TileKey.level(key));
                assertTrue(TileKey.originX(key) <= block[0] && block[0] < TileKey.originX(key) + TileKey.side(level));
                assertTrue(TileKey.originZ(key) <= block[1] && block[1] < TileKey.originZ(key) + TileKey.side(level));
                if (level > 0) {
                    assertTrue(TileKey.covers(key, TileKey.containing(level - 1, block[0], block[1])));
                }
            }
        }
    }
}

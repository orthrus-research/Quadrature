package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

class OverlayTilesTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void theNearestWantedTileIsAskedFirstWithinTheBudget() {
        OverlayTiles<String> overlay = new OverlayTiles<>(3, 8, 5 * SECOND);
        long near = TileKey.of(0, 0, 0);
        long middle = TileKey.of(0, 3, 0);
        long far = TileKey.of(2, 5, 5);
        long unwanted = TileKey.of(0, 1, 0);
        overlay.indexed(far, 4);
        overlay.indexed(middle, 4);
        overlay.indexed(near, 4);
        overlay.indexed(unwanted, 4);
        overlay.indexed(TileKey.of(0, 9, 9), 0);
        assertEquals(4, overlay.size());
        long[] into = new long[16];
        int count = overlay.ask(key -> key != unwanted, 10, 10, 0, into);
        assertEquals(3, count);
        assertEquals(near, into[0]);
        assertEquals(middle, into[1]);
        assertEquals(far, into[2]);
        // The budget is spent: nothing more until time passes, and what is asked is not asked again.
        assertEquals(0, overlay.ask(key -> true, 10, 10, 0, into));
        assertEquals(1, overlay.ask(key -> true, 10, 10, SECOND / 2, into));
        assertEquals(unwanted, into[0]);
        assertEquals(4, overlay.onTheirWay());
    }

    @Test
    void aPatchIsKeptOnlyForAWantedTileAndOnlyIfNewer() {
        OverlayTiles<String> overlay = new OverlayTiles<>(10, 10, 5 * SECOND);
        long key = TileKey.of(1, 2, 3);
        overlay.indexed(key, 7);
        long[] into = new long[4];
        assertEquals(1, overlay.ask(k -> true, 0, 0, 0, into));
        assertFalse(overlay.arrived(key, 7, "unwanted", false));
        assertEquals(0, overlay.onTheirWay());
        assertNull(overlay.patch(key));
        assertTrue(overlay.arrived(key, 7, "seven", true));
        assertFalse(overlay.arrived(key, 6, "six", true));
        assertEquals("seven", overlay.patch(key));
        assertEquals(7, overlay.held(key));
        // Held as new as the index: not asked again.
        assertEquals(0, overlay.ask(k -> true, 0, 0, SECOND, into));
        overlay.indexed(key, 9);
        assertEquals(1, overlay.ask(k -> true, 0, 0, 2 * SECOND, into));
    }

    @Test
    void aTileDrawnWithAnOlderPatchIsStale() {
        OverlayTiles<String> overlay = new OverlayTiles<>(10, 10, 5 * SECOND);
        long a = TileKey.of(0, 0, 0);
        long b = TileKey.of(0, 1, 0);
        overlay.arrived(a, 3, "a", true);
        overlay.arrived(b, 3, "b", true);
        overlay.shown(a, 3);
        List<Long> stale = new ArrayList<>();
        overlay.stale(stale::add);
        assertEquals(List.of(b), stale);
        overlay.forget(b);
        stale.clear();
        overlay.stale(stale::add);
        assertTrue(stale.isEmpty());
        assertEquals(0, overlay.held(b));
    }

    @Test
    void anUnansweredRequestIsAskedAgain() {
        OverlayTiles<String> overlay = new OverlayTiles<>(10, 1, 5 * SECOND);
        long key = TileKey.of(0, 0, 0);
        long other = TileKey.of(0, 4, 0);
        overlay.indexed(key, 2);
        overlay.indexed(other, 2);
        long[] into = new long[4];
        assertEquals(1, overlay.ask(k -> true, 0, 0, 0, into));
        assertEquals(key, into[0]);
        // One at once: the other waits while the first is on its way.
        assertEquals(0, overlay.ask(k -> true, 0, 0, SECOND, into));
        assertEquals(1, overlay.ask(k -> true, 0, 0, 6 * SECOND, into));
        assertEquals(1, overlay.lost());
        assertEquals(key, into[0]);
        // Unanswered three times, the tile is given up on, and is no longer pending, until its index moves.
        assertEquals(1, overlay.pending(k -> true, k -> true) - 1);
        assertEquals(1, overlay.ask(k -> true, 0, 0, 12 * SECOND, into));
        assertEquals(key, into[0]);
        assertEquals(1, overlay.ask(k -> true, 0, 0, 18 * SECOND, into));
        assertEquals(other, into[0]);
        assertEquals(3, overlay.lost());
        assertEquals(1, overlay.pending(k -> true, k -> true));
        overlay.indexed(key, 3);
        assertEquals(2, overlay.pending(k -> true, k -> true));
    }
}

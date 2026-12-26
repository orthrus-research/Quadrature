package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PopsTest {

    @Test
    void aPlaceThatTurnsCoarserAndBackIsCountedOnceEach() {
        Pops pops = new Pops(5);
        pops.reset(10, 20);
        assertEquals(8, pops.firstX());
        // Kept level 1, then a level 3 tile over it, then level 0: coarsened and finer again.
        pops.observe(10, 20, 1);
        pops.observe(10, 20, 3);
        pops.observe(10, 20, 3);
        pops.observe(10, 20, 0);
        pops.observe(10, 20, 4);
        // Coarser and staying so: the coarse tile is that place's level now.
        pops.observe(11, 20, 0);
        pops.observe(11, 20, 3);
        // Only ever finer: no pop. Nothing drawn, and a place outside the square: passed over.
        pops.observe(12, 20, 5);
        pops.observe(12, 20, -1);
        pops.observe(12, 20, 2);
        pops.observe(40, 40, 1);
        pops.observe(40, 40, 6);
        assertEquals(3, pops.sampled());
        assertEquals(2, pops.coarsened());
        assertEquals(1, pops.restored());
        assertEquals(1, pops.coarsenedFrom(1));
        assertEquals(1, pops.coarsenedFrom(0));
        pops.reset(0, 0);
        assertEquals(0, pops.sampled());
        assertEquals(0, pops.coarsened());
    }
}

package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WorldFogTest {

    @Test
    void theOrdinaryFogIsKnownByItsShapeAtAnyEnd() {
        // Twelve chunks; and four across with twelve up, where the far plane, and so the fog's end, is the larger.
        assertTrue(WorldFog.ordinary(true, 144f, 192f));
        // Four chunks with no larger vertical distance.
        assertTrue(WorldFog.ordinary(true, 48f, 64f));
    }

    @Test
    void otherFogsAreLeftAlone() {
        assertFalse(WorldFog.ordinary(false, 144f, 192f));
        // Blindness, a quarter of its end.
        assertFalse(WorldFog.ordinary(true, 1.25f, 5f));
        // A dimension that shows fog over its ground, a twentieth.
        assertFalse(WorldFog.ordinary(true, 9.6f, 96f));
        assertFalse(WorldFog.ordinary(true, 0f, 0f));
    }
}

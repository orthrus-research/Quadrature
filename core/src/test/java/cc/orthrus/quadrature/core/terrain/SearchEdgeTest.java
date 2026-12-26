package cc.orthrus.quadrature.core.terrain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SearchEdgeTest {

    private static SearchEdge edge(boolean searched, int faces, int unloaded, boolean waiting) {
        SearchEdge edge = new SearchEdge();
        edge.set(searched, faces, faces == 0 ? 0 : 5, unloaded, waiting);
        return edge;
    }

    @Test
    void aViewIsEnclosedWhereItsSearchStaysAmongMeshedCubes() {
        assertTrue(edge(true, 0, 0, false).enclosed());
    }

    @Test
    void aViewThatMaySeeMoreThanNearTerrainDrawsIsNot() {
        // Out through a side of the box, as from a cave's mouth.
        assertFalse(edge(true, 4, 0, false).enclosed());
        // Past a cube that is not loaded, or one still to be meshed.
        assertFalse(edge(true, 0, 1, false).enclosed());
        assertFalse(edge(true, 0, 0, true).enclosed());
        // No search was made: nothing is known.
        assertFalse(edge(false, 0, 0, false).enclosed());
        assertFalse(new SearchEdge().enclosed());
    }
}

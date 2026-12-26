package cc.orthrus.quadrature.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GroundOverTest {

    /** Blocks -64 to 128 on x and z, deep under the ground: -1120 to -1040. */
    private static final long[] BOX = {-64, -1120, -64, 128, -1040, 128};

    /** The box under finest tiles whose lowest ground is {@code ground}, but for the one at (0, 0). */
    private static GroundOver over(int ground, int middle) {
        GroundOver over = new GroundOver();
        over.begin(BOX);
        for (int z = -1; z <= 1; z++) {
            for (int x = -1; x <= 1; x++) {
                over.tile(TileKey.of(0, x, z), x == 0 && z == 0 ? middle : ground);
            }
        }
        return over;
    }

    @Test
    void anEyeFarBelowTheGroundOfEveryTileIsBuried() {
        assertTrue(over(60, 60).buries(8, -1078, 8));
        // Ground that begins with the box's last block shows nothing below it either.
        assertTrue(over(-1040, -1040).buries(8, -1078, 8));
    }

    @Test
    void oneTileWithGroundInTheBoxOrBelowItIsEnoughToLookOut() {
        for (int ground : new int[] {-1041, -1100, -3000, Integer.MIN_VALUE}) {
            assertFalse(over(60, ground).buries(8, -1078, 8), "ground at " + ground);
            assertFalse(over(ground, 60).buries(8, -1078, 8), "ground at " + ground);
        }
    }

    @Test
    void aTileAwayFromTheBoxHasNoSay() {
        GroundOver over = over(60, 60);
        assertTrue(over.tile(TileKey.of(0, 2, 0), -3000));
        assertTrue(over.tile(TileKey.of(0, 0, -2), -3000));
        assertTrue(over.buries(8, -1078, 8));
        // A coarse tile that reaches over it does, and once it has, no other tile matters.
        assertFalse(over.tile(TileKey.of(3, 0, 0), -3000));
        assertFalse(over.tile(TileKey.of(0, 0, 0), 60));
        assertFalse(over.tile(TileKey.of(0, 2, 0), 60));
        assertFalse(over.buries(8, -1078, 8));
    }

    @Test
    void aPlaceWithNoTileIsNotKnownToBeSolid() {
        GroundOver over = new GroundOver();
        over.begin(BOX);
        assertFalse(over.buries(8, -1078, 8));
        for (int z = -1; z <= 1; z++) {
            for (int x = -1; x <= 0; x++) {
                over.tile(TileKey.of(0, x, z), 60);
                // The same place told of twice counts once.
                over.tile(TileKey.of(0, x, z), 60);
            }
        }
        assertFalse(over.buries(8, -1078, 8));
        over.tile(TileKey.of(2, 0, -1), 60);
        over.tile(TileKey.of(2, 0, 0), 60);
        assertTrue(over.buries(8, -1078, 8));
        over.begin(BOX);
        assertFalse(over.buries(8, -1078, 8));
    }

    @Test
    void anEyeOutsideTheBoxIsNotBuried() {
        GroundOver over = over(60, 60);
        assertFalse(over.buries(8, -1040, 8));
        assertFalse(over.buries(8, -1121, 8));
        assertFalse(over.buries(500, -1078, 8));
        assertFalse(over.buries(8, -1078, -65));
    }

    private static int lowest(Tiles.Blocks blocks) {
        TileMesh mesh = new TileMesh();
        new RunMesher().mesh(Tiles.fill(blocks), mesh);
        BuiltTile built = new BuiltTile();
        built.set(0, 0, mesh, 0, 0);
        assertEquals(mesh.lowestGround(), built.lowestGround());
        return built.lowestGround();
    }

    /** What a mesh says of its lowest ground is what the rule stands on. */
    @Test
    void aMeshKnowsItsLowestGround() {
        int stone = Tiles.code(1, RunTile.OPAQUE);
        int water = Tiles.code(2, RunTile.WATER);
        int leaves = Tiles.code(3, RunTile.LEAVES);
        // The side faces go down to the tile's floor; the ground does not.
        assertEquals(10, lowest((x, z, y) -> y < 10 ? stone : Tiles.AIR));
        // One column of a shaft, and a cave under a roof.
        assertEquals(-3, lowest((x, z, y) -> y < (x == 40 && z == 7 ? -3 : 10) ? stone : Tiles.AIR));
        assertEquals(2, lowest((x, z, y) -> y < 2 || y >= 6 && y < 10 ? stone : Tiles.AIR));
        // The bed under water; leaves are no ground.
        assertEquals(4, lowest((x, z, y) -> y < 4 ? stone : y < 9 ? water : Tiles.AIR));
        assertEquals(10, lowest((x, z, y) -> y < 10 ? stone : y == 12 ? leaves : Tiles.AIR));
        // Nothing to stand on in one column, though rock hangs over it: open to below the tile.
        assertEquals(Integer.MIN_VALUE, lowest((x, z, y) -> y < 10 && (x != 5 || z != 5 || y > 0) ? stone : Tiles.AIR));
        assertEquals(Integer.MIN_VALUE, lowest((x, z, y) -> Tiles.AIR));
    }
}

package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.terrain.AtlasRectangles;

/**
 * What terrain keeps of one stitching of the block atlas: the numbers of its rectangles and its connected textures.
 * Each stitching makes one anew and puts it in place whole, so nothing of an earlier atlas is added to or read by
 * number again, and what it held goes once the last mesher and build let it go.
 */
final class AtlasGeneration {

    private static volatile AtlasGeneration current = new AtlasGeneration(null);

    /** Every rectangle of this atlas a quad has shown, as every mesher numbers them. */
    final AtlasRectangles rectangles = new AtlasRectangles();
    /** The connected textures in this atlas, or null where there are none. */
    final ConnectedTable connected;

    AtlasGeneration(ConnectedTable connected) {
        this.connected = connected;
    }

    /** The atlas as last stitched. Any thread; a build keeps the one it was handed in with. */
    static AtlasGeneration current() {
        return current;
    }

    static void publish(AtlasGeneration stitched) {
        current = stitched;
    }
}

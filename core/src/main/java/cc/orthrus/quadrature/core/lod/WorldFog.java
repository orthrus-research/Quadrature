package cc.orthrus.quadrature.core.lod;

/**
 * Which fog is the game's ordinary fog for the world, the one distant terrain replaces: linear, from three
 * quarters of its end to its end. The end is the renderer's far plane, which is the view distance and, with
 * Cubature's vertical view distance, the larger of the two; so the fog is known by its shape and not by an end
 * read from the settings. Blindness (from a quarter of its end), the fog of a dimension that shows fog over its
 * ground (from a twentieth), water, lava and clouds are other fogs and are left alone.
 */
public final class WorldFog {

    private WorldFog() {
    }

    /** Whether a fog is the world's ordinary fog. */
    public static boolean ordinary(boolean linear, float start, float end) {
        return linear && end > 0 && Math.abs(start - 0.75f * end) <= 0.001f * end;
    }
}

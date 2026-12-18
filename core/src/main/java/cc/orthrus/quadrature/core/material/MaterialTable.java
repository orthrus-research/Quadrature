package cc.orthrus.quadrature.core.material;

/**
 * What every block state's surface is like where no texture says: eight bytes a state, at the same
 * number the scene for lighting knows the state by ({@link cc.orthrus.quadrature.core.terrain.StateNumber}).
 *
 * <p>The table has a row for each number below its length, made for the numbers registered and
 * lengthened when a state past them is set. A row never set reads as an ordinary block.
 *
 * <ol start="0">
 * <li>perceptual roughness, 0 to 255 for 0 to 1</li>
 * <li>reflectance where the surface is not a metal, likewise</li>
 * <li>subsurface, likewise</li>
 * <li>emission strength by the light the state gives, likewise; kept for readers of the table, while
 * the targets for shading take emission from the kind and the texel by {@link KindEmission}</li>
 * <li>flags: bit 0 a conductor, bit 1 foliage</li>
 * <li>the kind the state was given, or 0</li>
 * <li>and 7: kept</li>
 * </ol>
 *
 * <p>The values follow from the state's kind and the light it gives, by the rule in {@link #set}. The
 * kinds come from a list, or for a block the list does not name from what the game says of it.
 */
public final class MaterialTable {

    public static final int BYTES_A_STATE = 8;
    public static final int CONDUCTOR = 1;
    public static final int FOLIAGE = 2;

    private static final int ROUGHNESS = 217;
    private static final int REFLECTANCE = 10;
    private static final int SMOOTH = 31;
    private static final int METAL_ROUGHNESS = 82;
    private static final int SUBSURFACE = 140;
    /** Low, since lava is also lit by the block light it gives: more washes it out. */
    private static final int LAVA_EMISSION = 26;

    private byte[] bytes;
    private long version;

    /** A table of 4,096 rows to begin with. */
    public MaterialTable() {
        this(4096);
    }

    /** @param states rows to begin with: the numbers registered */
    public MaterialTable(int states) {
        bytes = new byte[cc.orthrus.quadrature.core.terrain.StateNumber.roundUp(states) * BYTES_A_STATE];
        defaults(0);
    }

    private void defaults(int from) {
        for (int state = from; state < bytes.length / BYTES_A_STATE; state++) {
            bytes[state * BYTES_A_STATE] = (byte) ROUGHNESS;
            bytes[state * BYTES_A_STATE + 1] = (byte) REFLECTANCE;
        }
    }

    /** Rows the table has: a state's number below this has its own. */
    public int states() {
        return bytes.length / BYTES_A_STATE;
    }

    /** Lengthens the table to hold a state's row, by doubling, up to every number 20 bits name. */
    private void hold(int state) {
        if (state < 0 || state >= cc.orthrus.quadrature.core.terrain.StateNumber.LIMIT) {
            throw new IllegalArgumentException("A state's number runs from 0 to 2^20 - 1: " + state);
        }
        int rows = states();
        if (state < rows) {
            return;
        }
        int grown = rows;
        while (grown <= state) {
            grown *= 2;
        }
        bytes = java.util.Arrays.copyOf(bytes, Math.min(grown, cc.orthrus.quadrature.core.terrain.StateNumber.LIMIT)
            * BYTES_A_STATE);
        defaults(rows);
    }

    /**
     * Sets a state's values from its kind and the light it gives.
     *
     * <p>Roughness 0.85 and reflectance 0.04, but roughness 0.12 for glass and ice and 0.32 for a metal,
     * which is a conductor. Subsurface 0.55 and the foliage flag for every kind of foliage. Emission
     * 0.10 for lava, none for a plain state, and for any other state the light it gives over 15. Ground
     * cover and plain states have the defaults.
     *
     * @param lightValue the light the state gives, 0 to 15
     */
    public void set(int state, int kind, int lightValue) {
        hold(state);
        int at = state * BYTES_A_STATE;
        boolean glassy = kind == MaterialKinds.GLASS || kind == MaterialKinds.ICE;
        boolean metal = kind == MaterialKinds.METAL;
        boolean foliage = MaterialKinds.foliage(kind);
        bytes[at] = (byte) (glassy ? SMOOTH : metal ? METAL_ROUGHNESS : ROUGHNESS);
        bytes[at + 1] = (byte) REFLECTANCE;
        bytes[at + 2] = (byte) (foliage ? SUBSURFACE : 0);
        bytes[at + 3] = (byte) (kind == MaterialKinds.LAVA ? LAVA_EMISSION : kind == MaterialKinds.PLAIN ? 0 : Math.round(Math.max(0, Math.min(15, lightValue)) * 255f / 15f));
        bytes[at + 4] = (byte) ((metal ? CONDUCTOR : 0) | (foliage ? FOLIAGE : 0));
        bytes[at + 5] = (byte) kind;
        version++;
    }

    /** The state's perceptual roughness, 0 to 1. */
    public float roughness(int state) {
        return row(state, 0, ROUGHNESS) / 255f;
    }

    /** The state's reflectance at normal incidence, 0 to 1. */
    public float reflectance(int state) {
        return row(state, 1, REFLECTANCE) / 255f;
    }

    /** How much light the state passes beneath its surface, 0 to 1; foliage only. */
    public float subsurface(int state) {
        return row(state, 2, 0) / 255f;
    }

    /** The state's emission strength, 0 to 1: its light value over 15, or lava's own. */
    public float emission(int state) {
        return row(state, 3, 0) / 255f;
    }

    /** Whether the state is a metal, its reflectance colored by its albedo. */
    public boolean conductor(int state) {
        return (row(state, 4, 0) & CONDUCTOR) != 0;
    }

    /** Whether the state is foliage. */
    public boolean foliage(int state) {
        return (row(state, 4, 0) & FOLIAGE) != 0;
    }

    /** The kind a state was given, or 0. */
    public int kind(int state) {
        return row(state, 5, 0);
    }

    /** A byte of a state's row, or what a row never set holds there for a state past the table. */
    private int row(int state, int offset, int unset) {
        return state < states() ? bytes[state * BYTES_A_STATE + offset] & 0xFF : unset;
    }

    /** The whole table, {@link #BYTES_A_STATE} bytes a state; a new array once the table is lengthened. */
    public byte[] bytes() {
        return bytes;
    }

    /** Moves on whenever a state is set. */
    public long version() {
        return version;
    }
}

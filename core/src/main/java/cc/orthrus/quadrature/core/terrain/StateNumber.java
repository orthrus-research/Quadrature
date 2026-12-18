package cc.orthrus.quadrature.core.terrain;

/**
 * The number a block state goes by everywhere a state is numbered: the game's registry number for it
 * ({@code Block.BLOCK_STATE_IDS}), 20 bits, the width a cube's save holds. The loader gives a state
 * the block's identity times 16 plus its variant, so the numbers registered run to 16 times the
 * highest block identity; lifting block identities past 4,095 raises them without changing any
 * format that holds one.
 *
 * <p>Where a format has a 16-bit field for a state, the low 16 bits go there and the high 4 in the
 * top nibble of a flag byte beside it, whose flags take the low nibble ({@link #high}, {@link #join}).
 */
public final class StateNumber {

    /** Bits in a state's number. */
    public static final int BITS = 20;
    /** How many numbers 20 bits name. */
    public static final int LIMIT = 1 << BITS;
    public static final int MASK = LIMIT - 1;
    /** The flags a flag byte beside a split number keeps: the low nibble. */
    public static final int FLAG_MASK = 15;

    private StateNumber() {
    }

    /** The low 16 bits, for a 16-bit field. */
    public static int low(int state) {
        return state & 0xFFFF;
    }

    /** The high 4 bits, for the top nibble of a flag byte. */
    public static int high(int state) {
        return state >>> 16 & 15;
    }

    /** The number again from its two parts. */
    public static int join(int low, int high) {
        return low & 0xFFFF | (high & 15) << 16;
    }

    /**
     * A state as it travels from a build to the light scene, in one int: its number in bits 0 to 19, the
     * light it gives in 20 to 23, the light it holds back in 24 to 27, whether it blocks in bit 28.
     */
    public static int packLight(int state, int emission, int transmission, boolean blocks) {
        return state & MASK | (emission & 15) << 20 | (transmission & 15) << 24 | (blocks ? 1 : 0) << 28;
    }

    public static int lightState(int packed) {
        return packed & MASK;
    }

    public static int lightEmission(int packed) {
        return packed >>> 20 & 15;
    }

    public static int lightTransmission(int packed) {
        return packed >>> 24 & 15;
    }

    public static boolean lightBlocks(int packed) {
        return (packed >>> 28 & 1) != 0;
    }

    /**
     * The first word of a kept vertex's header: the sprite in the low half, the low 16 bits of the
     * state's number in the high half, as a face record's word 1.
     */
    public static int headerFirst(int sprite, int state) {
        return sprite & 0xFFFF | low(state) << 16;
    }

    /**
     * The second word of a kept vertex's header: the tint in bits 0 to 23, flags in 24 to 27, the high 4
     * bits of the state's number in 28 to 31, as a face record's word 2.
     */
    public static int headerSecond(int tint, int flags, int state) {
        return tint & 0xFFFFFF | (flags & FLAG_MASK) << 24 | high(state) << 28;
    }

    /** The state's number from a header's two words, as the vertex stage reads it. */
    public static int headerState(int first, int second) {
        return join(first >>> 16, second >>> 28);
    }

    /** A table's length for numbers below {@code count}: whole 32-bit words of bits, at least 32. */
    public static int roundUp(int count) {
        return Math.max(32, count + 31 & ~31);
    }
}

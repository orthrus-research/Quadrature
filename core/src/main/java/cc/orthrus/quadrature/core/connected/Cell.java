package cc.orthrus.quadrature.core.connected;

/** A block as joining compares it: what is stored at a position, or what the block there shows on a face. */
public interface Cell {

    /** The block's registry name, {@code namespace:id}. */
    String block();

    /**
     * The state, never the one the game computes from the neighbors: equal for two cells of one block exactly when all
     * their properties are.
     */
    Object state();

    /** A property's value as the game writes it, or null if the block has no such property. */
    String property(String name);

    /**
     * Cubature's block word beside the state: which of a carrier state's many kinds stands here; 0 for none, and for a
     * shown state that is not the stored one.
     */
    int word();
}

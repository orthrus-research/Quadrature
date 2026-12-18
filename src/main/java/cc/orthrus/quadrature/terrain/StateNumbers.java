package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.terrain.StateNumber;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;

/**
 * Where every number a block state goes by in this mod comes from: the game's registry,
 * {@link Block#BLOCK_STATE_IDS}, the numbering a cube's save and Cubature's packets hold, 20 bits wide
 * ({@link StateNumber}). Not {@link Block#getStateId}, which puts the variant above a 12-bit block
 * identity and so names at most 65,536 states.
 */
public final class StateNumbers {

    private StateNumbers() {
    }

    /**
     * A state's number, or -1 when the registry has none for it nor for the state its block's variant
     * stands for. Any thread, once blocks are registered.
     */
    public static int of(IBlockState state) {
        int number = Block.BLOCK_STATE_IDS.get(state);
        if (number < 0) {
            // A state the loader did not list: the one its variant stands for.
            Block block = state.getBlock();
            number = Block.BLOCK_STATE_IDS.get(block.getStateFromMeta(block.getMetaFromState(state)));
        }
        return number >= StateNumber.LIMIT ? -1 : number;
    }

    /** One past the highest number registered: the length a table indexed by number needs now. */
    public static int registered() {
        int highest = 0;
        for (IBlockState state : Block.BLOCK_STATE_IDS) {
            highest = Math.max(highest, Block.BLOCK_STATE_IDS.get(state));
        }
        return Math.min(StateNumber.LIMIT, highest + 1);
    }
}

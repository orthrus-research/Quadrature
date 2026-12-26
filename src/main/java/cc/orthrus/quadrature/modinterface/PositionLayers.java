package cc.orthrus.quadrature.modinterface;

import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * The blocks that say which layers they draw in at one position, where their state cannot (OrthLib's
 * {@code LayersByPosition}), in Quadrature's own terms. An answer only removes layers from those the state allows.
 * {@link #NONE} is the answer where OrthLib, or an OrthLib with the type, is absent: no block says so.
 */
public interface PositionLayers {

    /** No block narrows its layers. */
    PositionLayers NONE = new PositionLayers() {
    };

    /** Whether the block narrows its layers by position; any thread. */
    default boolean narrows(Block block) {
        return false;
    }

    /**
     * An object that asks blocks, for the use of one thread at a time, holding what it reuses between calls.
     *
     * @param declared the declared layers drawn, at most 32; layer {@code i} is bit {@code 32 + i}
     */
    default Asker asker(List<ModInterface.DeclaredLayer> declared) {
        return (world, pos, state, allowed) -> allowed;
    }

    /** Asks a block which of the allowed layers it draws in at a position. */
    interface Asker {

        /**
         * The layers of {@code allowed} the block draws in: bit {@code i} is the game layer of ordinal {@code i}, bit
         * {@code 32 + i} declared layer {@code i}. All of them where the block does not say, or fails. Inside the
         * providing scope the block is meshed in; {@code pos} may be mutable.
         */
        long narrowed(IBlockAccess world, BlockPos pos, IBlockState state, long allowed);
    }
}

package cc.orthrus.quadrature.modinterface;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * What mods say about connected textures through the mod interface: the states their blocks show, and the rules they
 * declare. Any thread.
 */
public interface Connections {

    /** Where no mod can say anything. */
    Connections NONE = new Connections() {
    };

    /** Whether a mod could declare a rule of this name, now or later. */
    default boolean takes(String rule) {
        return false;
    }

    /** Whether a block may show another state than the stored one. */
    default boolean appears(Block block) {
        return false;
    }

    /**
     * What a block that {@link #appears} shows on a face: to itself, with no asking position and state, or to the block
     * at one. A block that fails to answer shows the state given.
     */
    default IBlockState shown(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
        @Nullable BlockPos asker, @Nullable IBlockState askerShows) {
        return state;
    }

    /** The rules declared now, as one snapshot. */
    default Rules rules() {
        return Rules.NONE;
    }

    /** The rules declared at one generation; the generation changes with every declaration and retirement. */
    interface Rules {

        Rules NONE = new Rules() {
            @Override
            public long generation() {
                return 0;
            }

            @Override
            @Nullable
            public Rule get(String name) {
                return null;
            }
        };

        long generation();

        /** The rule of this name, or null if none is declared. */
        @Nullable
        Rule get(String name);
    }

    /** A declared rule. One that fails answers false. */
    @FunctionalInterface
    interface Rule {
        boolean joins(IBlockAccess world, BlockPos pos, IBlockState state, BlockPos other, IBlockState otherState,
            EnumFacing face);
    }
}

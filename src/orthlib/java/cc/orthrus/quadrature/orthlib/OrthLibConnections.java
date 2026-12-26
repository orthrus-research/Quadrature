package cc.orthrus.quadrature.orthlib;

import cc.orthrus.quadrature.modinterface.Connections;

import dev.orthlib.api.render.DeclaredRule;
import dev.orthlib.api.render.InterfaceVersion;
import dev.orthlib.api.render.ProviderInfo;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RuleSnapshot;
import dev.orthlib.client.render.ConnectionRule;
import dev.orthlib.minecraft.appearance.BlockAppearance;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * OrthLib's connection rules and block appearance, added in interface version 1.2, in Quadrature's terms. Every name of
 * them is kept to this class, which {@link OrthLibBridge} loads only where the OrthLib installed has them: an older one
 * lacks even the capability's name.
 */
final class OrthLibConnections implements Connections {

    private final Supplier<RuleSnapshot<ConnectionRule>> snapshots;
    /** The last snapshot's rules, replaced when the generation moves. */
    private volatile Declared declared = new Declared(-1, Map.of());

    OrthLibConnections(Supplier<RuleSnapshot<ConnectionRule>> snapshots) {
        this.snapshots = snapshots;
    }

    /** What Quadrature states where this class can be used, as literals as {@link OrthLibBridge}'s. */
    static ProviderInfo info() {
        return new ProviderInfo("Quadrature", new InterfaceVersion(1, 2),
            Set.of(RenderCapability.DECLARED_LAYERS, RenderCapability.EMISSIVE_CONTRIBUTIONS, RenderCapability.BLOOM,
                RenderCapability.CONNECTED_TEXTURES));
    }

    @Override
    public boolean takes(String rule) {
        try {
            new RenderKey(rule);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    @Override
    public boolean appears(Block block) {
        return block instanceof BlockAppearance;
    }

    @Override
    public IBlockState shown(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
        @Nullable BlockPos asker, @Nullable IBlockState askerShows) {
        return BlockAppearance.shown(world, pos, state, face, asker, askerShows);
    }

    @Override
    public Rules rules() {
        RuleSnapshot<ConnectionRule> snapshot = snapshots.get();
        Declared last = declared;
        if (last.generation() != snapshot.generation()) {
            Map<String, Rule> rules = new HashMap<>();
            for (DeclaredRule<ConnectionRule> rule : snapshot.rules()) {
                if (rule.isLive()) {
                    rules.put(rule.key().key(), rule.rule()::joins);
                }
            }
            last = new Declared(snapshot.generation(), Map.copyOf(rules));
            declared = last;
        }
        return last;
    }

    private record Declared(long generation, Map<String, Rule> byName) implements Rules {
        @Override
        @Nullable
        public Rule get(String name) {
            return byName.get(name);
        }
    }
}

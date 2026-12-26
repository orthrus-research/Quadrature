package cc.orthrus.quadrature.orthlib;

import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.PositionLayers;

import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.minecraft.appearance.LayerSet;
import dev.orthlib.minecraft.appearance.LayersByPosition;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;

/**
 * {@link PositionLayers} over OrthLib's {@code LayersByPosition}. It alone names that type and {@code LayerSet}, so it
 * is loaded only where OrthLib has them; {@link OrthLibBridge} looks first.
 */
final class OrthLibPositionLayers implements PositionLayers {

    @Override
    public boolean narrows(Block block) {
        return block instanceof LayersByPosition;
    }

    @Override
    public Asker asker(List<ModInterface.DeclaredLayer> declared) {
        List<DeclaredLayer<?>> handles = new ArrayList<>(declared.size());
        for (ModInterface.DeclaredLayer layer : declared) {
            handles.add((DeclaredLayer<?>) layer.handle());
        }
        LayerSet scratch = new LayerSet(handles);
        return (world, pos, state, allowed) -> LayersByPosition.narrowed(world, pos, state, allowed, scratch);
    }
}

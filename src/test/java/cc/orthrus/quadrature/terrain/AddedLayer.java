package cc.orthrus.quadrature.terrain;

import net.minecraft.util.BlockRenderLayer;
import net.minecraftforge.common.util.EnumHelper;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Adds a layer to the game's list before the first test, as a mod does before the terrain starts. The mesher reads the
 * list once, when its class is loaded, and which test class loads it first is not fixed; so this is an extension
 * JUnit finds by itself.
 */
public final class AddedLayer implements BeforeAllCallback {

    static final BlockRenderLayer LAYER = EnumHelper.addEnum(BlockRenderLayer.class, "TEST_GLOW",
        new Class<?>[] {String.class}, "Test Glow");

    @Override
    public void beforeAll(ExtensionContext context) {
        // Being loaded has added it.
    }
}

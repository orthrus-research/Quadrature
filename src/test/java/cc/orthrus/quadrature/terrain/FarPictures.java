package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.FarPicture;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.Variation;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;

/** An atlas holding one connected texture, for what asks for its picture from outside this package. */
public final class FarPictures {

    private FarPictures() {
    }

    /** Publishes a stitching whose one texture answers with {@code far}, and gives a whole face's quad of it. */
    public static BakedQuad publish(FarPicture far) {
        TextureAtlasSprite plain = new ConnectedQuads.Sprite("plain", 0, 0);
        ConnectedEntry entry = new ConnectedEntry(new Pixels[0], Join.ALL, Variation.ONE, Match.same(null, List.of()),
            ConnectedEntry.Covered.BREAK, null);
        AtlasGeneration.publish(new AtlasGeneration(new ConnectedTable(
            Map.of(plain, new ConnectedTexture(List.of(entry), new TextureAtlasSprite[1][0], new FarPicture[] {far})))));
        return ConnectedQuads.quad(plain, EnumFacing.SOUTH, ConnectedQuads.SOUTH);
    }

    /** Publishes a stitching with no connected texture. */
    public static void clear() {
        AtlasGeneration.publish(new AtlasGeneration(null));
    }
}

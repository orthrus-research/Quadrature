package cc.orthrus.quadrature.terrain;

import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * The connected textures of one stitched atlas, by the sprite of their plain texture, with the finished quads that
 * show their tiles. The textures never change once it is made; the quads are kept by every build thread together.
 */
final class ConnectedTable {

    private final Map<TextureAtlasSprite, ConnectedTexture> textures;
    final JoinedQuads quads = new JoinedQuads(JoinedQuads.MOST_FACES, JoinedQuads.MOST_QUADS);

    ConnectedTable(Map<TextureAtlasSprite, ConnectedTexture> textures) {
        this.textures = new IdentityHashMap<>(textures);
    }

    /** The connected texture whose plain texture a sprite is, or null. */
    ConnectedTexture of(TextureAtlasSprite plain) {
        return textures.get(plain);
    }

    int size() {
        return textures.size();
    }
}

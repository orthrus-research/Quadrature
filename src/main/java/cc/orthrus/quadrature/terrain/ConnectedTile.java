package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.Pixels;
import java.util.function.Function;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

/**
 * One composed tile of a connected texture. A tile that does not move is a sprite of the block atlas: it has no file,
 * its pixels are given, and the game makes its mipmaps from them, so no tile's mipmap takes from the tile beside it. A
 * tile of an animated texture is a place in its {@link ConnectedSheet}, which holds the pixels.
 */
final class ConnectedTile extends TextureAtlasSprite {

    /** @param mipmapLevels how many mipmaps the game is to make below the tile itself */
    ConnectedTile(String name, Pixels pixels, int mipmapLevels) {
        this(name, pixels.width());
        int[][] levels = new int[mipmapLevels + 1][];
        levels[0] = pixels.data();
        framesTextureData.add(levels);
    }

    /** A place in a sheet, which the sheet sets. */
    ConnectedTile(String name, int size) {
        super(name);
        setIconWidth(size);
        setIconHeight(size);
    }

    @Override
    public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
        return true;
    }

    @Override
    public boolean load(IResourceManager manager, ResourceLocation location,
        Function<ResourceLocation, TextureAtlasSprite> textures) {
        // False: loaded, and to be stitched.
        return false;
    }
}

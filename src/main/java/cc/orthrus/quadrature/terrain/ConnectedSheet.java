package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.TileSheet;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;

/**
 * The tiles of one picture of an entry of an animated connected texture, at most 47, side by side in one sprite of the block atlas. A change
 * of frame costs the game a driver call for each level of each sprite, and with small tiles the calls take longer than
 * the pixels, so one sprite of all the tiles costs a fraction of what 47 sprites do.
 *
 * <p>The game animates it from the plain texture's {@code animation} section, so it counts, times, interpolates and
 * drops frames as the plain sprite does, and shows the same frame. Each tile has the mipmaps it would have as a sprite
 * of its own: made over the whole sheet they would differ, since the game blends a picture with a clear pixel anywhere
 * in it in another way.
 */
final class ConnectedSheet extends TextureAtlasSprite {

    /**
     * The sprite's section, under the name the game runs with or the development one. Not through Forge's helper,
     * which needs the game's launcher, and sheets are made in tests without it.
     */
    private static final Field ANIMATION = field("field_110982_k", "animationMetadata");

    /** Makes a picture's mipmaps: {@link TextureUtil#generateMipmapData}, which needs a GL context. */
    interface Mipmaps {
        int[][] make(int levels, int width, int[][] picture);
    }

    final TileSheet layout;
    /** The tiles, which terrain draws with. They are placed with the sheet and are not in the atlas by name. */
    final ConnectedTile[] tiles;

    /**
     * @param composed     the tiles, each with its frames one below another
     * @param mipmapLevels how many mipmaps there are to be below the tiles themselves
     * @param animation    the plain texture's {@code animation} section
     */
    ConnectedSheet(String name, Pixels[] composed, int mipmapLevels, AnimationMetadataSection animation) {
        super(name);
        int size = composed[0].width();
        layout = new TileSheet(size, mipmapLevels, composed.length);
        tiles = new ConnectedTile[composed.length];
        setIconWidth(layout.width());
        setIconHeight(layout.width());
        for (int tileCase = 0; tileCase < tiles.length; tileCase++) {
            tiles[tileCase] = new ConnectedTile(name + "/" + tileCase, size);
        }
        int frames = composed[0].height() / size;
        animate(animation, size, frames);
        // The frames the section names, at their own numbers, and nothing between them: the layout the game reads an
        // animated file into.
        boolean all = animation.getFrameCount() == 0;
        List<int[][]> data = new ArrayList<>();
        for (int frame = 0; frame < frames; frame++) {
            if (all || animation.getFrameIndexSet().contains(frame)) {
                while (data.size() < frame) {
                    data.add(null);
                }
                int[][] levels = new int[mipmapLevels + 1][];
                levels[0] = layout.picture(0);
                for (int tileCase = 0; tileCase < tiles.length; tileCase++) {
                    layout.put(tileCase, 0, composed[tileCase].data(), frame * size * size, levels[0]);
                }
                data.add(levels);
            }
        }
        setFramesTextureData(data);
    }

    private static Field field(String... names) {
        for (String name : names) {
            try {
                Field field = TextureAtlasSprite.class.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException e) {
                // The next name.
            }
        }
        throw new IllegalStateException("No field " + String.join(" or ", names) + " in TextureAtlasSprite");
    }

    /**
     * Gives the sprite the section as loading a file gives it: with every frame in order where the section names
     * none. The game keeps it in a field that only loading a file sets, and loading one asks for a GL context.
     */
    private void animate(AnimationMetadataSection section, int size, int frames) {
        AnimationMetadataSection taken = section;
        if (section.getFrameCount() == 0) {
            List<AnimationFrame> order = new ArrayList<>();
            for (int frame = 0; frame < frames; frame++) {
                order.add(new AnimationFrame(frame, -1));
            }
            taken = new AnimationMetadataSection(order, size, size, section.getFrameTime(), section.isInterpolate());
        }
        try {
            ANIMATION.set(this, taken);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public void generateMipmaps(int levels) {
        generateMipmaps(TextureUtil::generateMipmapData);
    }

    /** Fills in every frame's mipmaps, tile by tile. */
    void generateMipmaps(Mipmaps mipmaps) {
        List<int[][]> made = new ArrayList<>();
        for (int frame = 0; frame < getFrameCount(); frame++) {
            int[][] picture = getFrameTextureData(frame);
            // The game packs the frames it has together here, and asks for them by their old numbers later.
            if (picture == null) {
                continue;
            }
            for (int level = 1; level < picture.length; level++) {
                picture[level] = layout.picture(level);
            }
            for (int tileCase = 0; tileCase < tiles.length; tileCase++) {
                int[][] tile = new int[picture.length][];
                tile[0] = layout.take(tileCase, 0, picture[0]);
                tile = mipmaps.make(layout.levels(), layout.tile(), tile);
                for (int level = 1; level < picture.length; level++) {
                    layout.put(tileCase, level, tile[level], 0, picture[level]);
                }
            }
            made.add(picture);
        }
        setFramesTextureData(made);
    }

    @Override
    public void initSprite(int atlasWidth, int atlasHeight, int x, int y, boolean rotated) {
        super.initSprite(atlasWidth, atlasHeight, x, y, rotated);
        for (int tileCase = 0; tileCase < tiles.length; tileCase++) {
            tiles[tileCase].initSprite(atlasWidth, atlasHeight, x + layout.x(tileCase), y + layout.y(tileCase), false);
        }
    }

    /** The bytes of the frames kept in memory to be uploaded, with their mipmaps. */
    long bytesHeld() {
        long frames = 0;
        for (int frame = 0; frame < getFrameCount(); frame++) {
            frames += getFrameTextureData(frame) != null ? 1 : 0;
        }
        return frames * ConnectedAtlas.bytes(getIconWidth(), getIconHeight(), layout.levels());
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

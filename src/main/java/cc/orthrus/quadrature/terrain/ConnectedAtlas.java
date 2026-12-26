package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.CtmSection;
import cc.orthrus.quadrature.core.connected.FarPicture;
import cc.orthrus.quadrature.core.connected.Match;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.connected.SectionReader;
import cc.orthrus.quadrature.core.connected.TileSheet;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * Puts the tiles of connected textures in the block atlas each time it is stitched, and hands terrain what each
 * stitching made ({@link AtlasGeneration}).
 *
 * <p>Which textures the atlas will hold is known only after the models are read, and no event falls between that and
 * the stitching. So one sprite with nothing to show is registered beforehand: the game asks each sprite what it
 * depends on as it loads it, with every texture registered by then, and this one answers with the tiles.
 */
public final class ConnectedAtlas {

    /**
     * {@code -Dquadrature.terrain.connected=off}: every texture is plain, and nothing is added to the atlas.
     * {@code =measure} is a diagnostic: every cube is also meshed with connected textures left plain, and the build
     * threads' CPU of both is set side by side in the log.
     */
    static final String SWITCH = System.getProperty("quadrature.terrain.connected", "on");
    static final boolean ON = !"off".equals(SWITCH);
    static final boolean MEASURE = "measure".equals(SWITCH);

    /**
     * The entries that name a rule have their tiles composed wherever a mod could declare one: the atlas is stitched
     * before mods declare theirs, and whether a rule is declared is judged as each face is meshed.
     */
    static final SectionReader.Rules RULES =
        name -> ModInterfaces.current().connections().takes(name) ? new Match.Rule(name) : null;

    /** The most connected textures the atlas holds, and the most bytes of their tiles with mipmaps. */
    static final int MOST_TEXTURES = 256;
    static final long MOST_BYTES = 64L << 20;

    /** The most tiles of all entries: each shows rectangles of the atlas, which face records number in 16 bits. */
    static final int MOST_TILES = 16_384;

    /**
     * The most that animated joined textures may upload in a tick in which every one of them moves, in the bytes of
     * {@link #tickBytes}. Measured at about 0.23 ms a MiB, so a little over 3 ms (docs/VERIFICATION.md).
     */
    static final long MOST_TICK_BYTES = 14L << 20;

    /** What an upload costs whatever its size, in bytes that take as long. */
    private static final long UPLOAD_OVERHEAD = 128L << 10;

    /** The textures found in the stitching under way, by the name of their plain texture. */
    private Map<String, Tiles> found = Map.of();

    /**
     * A connected texture's entries, without their pixels, and its tiles, not stitched yet.
     *
     * @param sheets the sprites that hold the tiles, one for each picture of each entry, or null where nothing moves
     *               and each tile is a sprite
     * @param far    for each entry, the picture distant terrain colors by, taken before the tiles' pixels go
     */
    record Tiles(List<ConnectedEntry> entries, ConnectedTile[][] tiles, ConnectedSheet[] sheets, FarPicture[] far) {

        /** What the atlas is to hold. */
        List<TextureAtlasSprite> sprites() {
            return sheets != null ? List.of(sheets) : Arrays.stream(tiles).<TextureAtlasSprite>flatMap(Arrays::stream).toList();
        }
    }

    @SubscribeEvent
    public void beforeStitch(TextureStitchEvent.Pre event) {
        TextureMap atlas = event.getMap();
        if (atlas != Minecraft.getMinecraft().getTextureMapBlocks()) {
            return;
        }
        found = Map.of();
        if (ON) {
            atlas.setTextureEntry(new Finder(atlas));
        }
    }

    @SubscribeEvent
    public void afterStitch(TextureStitchEvent.Post event) {
        TextureMap atlas = event.getMap();
        if (atlas != Minecraft.getMinecraft().getTextureMapBlocks()) {
            return;
        }
        publish(found, atlas::getAtlasSprite);
        found = Map.of();
    }

    /** Hands terrain what a stitching made, also where it made nothing: what the last one made is in no atlas now. */
    static void publish(Map<String, Tiles> found, Function<String, TextureAtlasSprite> atlas) {
        Map<TextureAtlasSprite, ConnectedTexture> textures = stitched(found, atlas);
        AtlasGeneration.publish(new AtlasGeneration(textures.isEmpty() ? null : new ConnectedTable(textures)));
    }

    /** The textures whose plain sprite and tiles are in the atlas. Still tiles' pixels are let go: the driver has them. */
    static Map<TextureAtlasSprite, ConnectedTexture> stitched(Map<String, Tiles> found,
        Function<String, TextureAtlasSprite> atlas) {
        Map<TextureAtlasSprite, ConnectedTexture> textures = new IdentityHashMap<>();
        found.forEach((name, made) -> {
            boolean whole = true;
            for (TextureAtlasSprite sprite : made.sprites()) {
                whole &= atlas.apply(sprite.getIconName()) == sprite;
                // A sheet's frames are uploaded as the game goes; the others are in the atlas for good.
                if (made.sheets() == null) {
                    sprite.clearFramesTextureData();
                }
            }
            TextureAtlasSprite plain = atlas.apply(name);
            // A texture the game could not load is answered with the sprite of missing ones, which many share.
            if (whole && plain != null && plain.getIconName().equals(name)) {
                textures.put(plain, new ConnectedTexture(made.entries(), made.tiles(), made.far()));
            }
        });
        return textures;
    }

    /** The sprite asked for the tiles. It is never stitched. */
    private final class Finder extends TextureAtlasSprite {
        private final TextureMap atlas;

        Finder(TextureMap atlas) {
            super(Quadrature.MOD_ID + ":connected");
            this.atlas = atlas;
        }

        @Override
        public Collection<ResourceLocation> getDependencies() {
            List<ResourceLocation> sprites = new ArrayList<>();
            try {
                long began = System.nanoTime();
                IResourceManager resources = Minecraft.getMinecraft().getResourceManager();
                Map<String, TextureAtlasSprite> registered = registered(atlas);
                List<String> names = new ArrayList<>(pictured(registered, this, resources));
                Map<String, Boolean> custom = custom(registered, this, resources);
                custom.keySet().stream().filter(name -> !names.contains(name)).forEach(names::add);
                found = find(resources, atlas.getBasePath(), names, custom, atlas.getMipmapLevels(), MOST_TEXTURES,
                    MOST_TILES, MOST_BYTES, MOST_TICK_BYTES, Loader.isModLoaded("ctm"), ConnectedWorld.BLOCKS, Quadrature.LOGGER::warn);
                int entries = 0;
                int animated = 0;
                long tiles = 0;
                long held = 0;
                for (Tiles made : found.values()) {
                    entries += made.tiles().length;
                    tiles += Arrays.stream(made.tiles()).mapToInt(entry -> entry.length).sum();
                    for (TextureAtlasSprite sprite : made.sprites()) {
                        atlas.setTextureEntry(sprite);
                        sprites.add(new ResourceLocation(sprite.getIconName()));
                    }
                    if (made.sheets() != null) {
                        animated++;
                        held += Arrays.stream(made.sheets()).mapToLong(ConnectedSheet::bytesHeld).sum();
                    }
                }
                Quadrature.LOGGER.info("Connected textures: {} of {} textures, {} entries, {} tiles, read in {} ms;"
                    + " {} of them animated, whose frames take {} KiB of memory",
                    found.size(), names.size(), entries, tiles, (System.nanoTime() - began) / 1_000_000,
                    animated, held >> 10);
            } catch (RuntimeException e) {
                found = Map.of();
                Quadrature.LOGGER.error("Connected textures could not be read; every texture stays plain", e);
                return List.of();
            }
            return sprites;
        }

        @Override
        public boolean hasCustomLoader(IResourceManager manager, ResourceLocation location) {
            return true;
        }

        @Override
        public boolean load(IResourceManager manager, ResourceLocation location,
            Function<ResourceLocation, TextureAtlasSprite> textures) {
            // True: not to be stitched.
            return true;
        }
    }

    /** The names of the sprites that show their file's picture: one with a loader of its own need not. */
    static List<String> pictured(Map<String, TextureAtlasSprite> registered, TextureAtlasSprite finder,
        IResourceManager resources) {
        List<String> names = new ArrayList<>();
        registered.forEach((name, sprite) -> {
            if (sprite != finder && !sprite.hasCustomLoader(resources, new ResourceLocation(name))) {
                names.add(name);
            }
        });
        return names;
    }

    /**
     * The sprites of a class of the game's or a mod's own, which may show and move as their class says and not as
     * their file does: by name, whether it loads itself.
     */
    static Map<String, Boolean> custom(Map<String, TextureAtlasSprite> registered, TextureAtlasSprite finder,
        IResourceManager resources) {
        Map<String, Boolean> custom = new TreeMap<>();
        registered.forEach((name, sprite) -> {
            if (sprite != finder && sprite.getClass() != TextureAtlasSprite.class) {
                custom.put(name, sprite.hasCustomLoader(resources, new ResourceLocation(name)));
            }
        });
        return custom;
    }

    private static Map<String, TextureAtlasSprite> registered(TextureMap atlas) {
        return ObfuscationReflectionHelper.getPrivateValue(TextureMap.class, atlas, "field_110574_e");
    }

    /**
     * Reads the sections of an atlas's textures and composes their tiles. The textures are taken in the order of their
     * names, so the same ones are left out each time where the limits do not hold them all.
     *
     * @param base         the folder the textures' names are under
     * @param custom       the names among them whose sprite is of a class of its own, and whether it loads itself:
     *                     an animated one is not joined, nor is one that loads itself
     * @param mipmapLevels how many mipmaps each tile will have
     * @param mostTiles    the most tiles of all entries together
     * @param mostTickBytes the most {@link #tickBytes} of the animated ones together; those beyond it stay plain and
     *                     are animated by the game
     * @param ctmInstalled whether the CTM mod is there to read {@code ctm} sections, which are then left to it
     */
    static Map<String, Tiles> find(IResourceManager resources, String base, Collection<String> names,
        Map<String, Boolean> custom, int mipmapLevels, int mostTextures, int mostTiles, long mostBytes, long mostTickBytes,
        boolean ctmInstalled, SectionReader.Blocks blocks, Consumer<String> log) {
        Map<String, Tiles> found = new TreeMap<>();
        List<String> ownClass = new ArrayList<>();
        int left = 0;
        List<String> tooBusy = new ArrayList<>();
        int theirs = 0;
        List<String> unread = new ArrayList<>();
        long bytes = 0;
        long tickBytes = 0;
        long tiles = 0;
        for (String name : names.stream().sorted().toList()) {
            ResourceLocation texture = new ResourceLocation(name);
            ResourceLocation png = new ResourceLocation(texture.getNamespace(), base + "/" + texture.getPath() + ".png");
            try {
                ConnectedArt.Section section = ConnectedArt.find(resources, png, log);
                if (section == null) {
                    continue;
                }
                CtmSection ctm = null;
                if (section.ctm()) {
                    if (ctmInstalled) {
                        theirs++;
                        continue;
                    }
                    try {
                        ctm = CtmSection.parse(section.mcmeta());
                    } catch (IllegalArgumentException why) {
                        unread.add(section.file() + ": " + why.getMessage());
                        continue;
                    }
                }
                Boolean loadsItself = custom.get(name);
                if (Boolean.TRUE.equals(loadsItself)) {
                    ownClass.add(name);
                    continue;
                }
                Pixels plain = ConnectedArt.plain(resources, png);
                AnimationMetadataSection animation = section.mcmeta().containsKey("animation")
                    ? ConnectedArt.animation(resources, png) : null;
                int frames = animation == null ? 1 : plain.height() / plain.width();
                // A section on a square picture is one frame, which nothing moves.
                if (frames <= 1) {
                    animation = null;
                }
                if (loadsItself != null && animation != null) {
                    ownClass.add(name);
                    continue;
                }
                // The game refuses a frame number the picture does not have, and shows no such texture.
                if (animation != null && animation.getFrameIndexSet().stream().anyMatch(at -> at < 0 || at >= frames)) {
                    continue;
                }
                // By the entries as written, before any is composed: a section can hold thousands.
                List<?> written = section.mcmeta().get(SectionReader.SECTION) instanceof List<?> list ? list
                    : Collections.singletonList(section.mcmeta().get(SectionReader.SECTION));
                Cost cost = new Cost(0, 0, 0);
                for (Object entry : written) {
                    cost = cost.plus(cost(SectionReader.size(entry), plain.width(), plain.height(), frames,
                        mipmapLevels, animation));
                }
                if (tiles + cost.tiles() > mostTiles || bytes + cost.bytes() > mostBytes) {
                    left++;
                    continue;
                }
                if (animation != null && tickBytes + cost.tickBytes() > mostTickBytes) {
                    tooBusy.add(name);
                    continue;
                }
                List<ConnectedEntry> entries;
                if (ctm == null) {
                    entries = ConnectedArt.read(resources, section, plain, blocks, RULES, log);
                } else {
                    try {
                        entries = List.of(ConnectedArt.read(resources, ctm, plain, animation == null ? 1 : frames, blocks));
                    } catch (IllegalArgumentException why) {
                        unread.add(section.file() + ": " + why.getMessage());
                        continue;
                    }
                }
                if (entries.isEmpty()) {
                    continue;
                }
                if (found.size() == mostTextures) {
                    left++;
                    continue;
                }
                for (ConnectedEntry entry : entries) {
                    Cost taken = cost(new SectionReader.Size(entry.variation().pictures(), entry.join().tiles()),
                        plain.width(), plain.height(), frames, mipmapLevels, animation);
                    tiles += taken.tiles();
                    bytes += taken.bytes();
                    tickBytes += taken.tickBytes();
                }
                found.put(name, tiles(texture, entries, mipmapLevels, animation));
            } catch (FileNotFoundException e) {
                // The game says so itself.
            } catch (IOException | RuntimeException e) {
                log.accept(png + ": its connected section is not read: " + e);
            }
        }
        if (!ownClass.isEmpty()) {
            log.accept("Connected textures: " + ownClass.size() + " textures have a sprite class of their own, and stay"
                + " plain; the first is " + ownClass.get(0));
        }
        if (theirs > 0) {
            log.accept("Connected textures: " + theirs + " ctm sections are left to the CTM mod, which is installed");
        }
        if (!unread.isEmpty()) {
            log.accept("Connected textures: " + unread.size() + " ctm sections are not read, and their textures stay"
                + " plain; the first is " + unread.get(0));
        }
        if (left > 0) {
            log.accept("Connected textures: " + left + " stay plain, beyond the limit of " + mostTextures + " textures, "
                + mostTiles + " tiles and " + (mostBytes >> 20) + " MiB of tiles");
        }
        if (!tooBusy.isEmpty()) {
            log.accept("Connected textures: " + tooBusy.size() + " animated textures move but are not joined, beyond the"
                + " limit of " + (mostTickBytes >> 20) + " MiB of tiles uploaded in a tick; the first is " + tooBusy.get(0));
        }
        return found;
    }

    private static Tiles tiles(ResourceLocation texture, List<ConnectedEntry> entries, int mipmapLevels,
        AnimationMetadataSection animation) {
        ConnectedTile[][] tiles = new ConnectedTile[entries.size()][];
        List<ConnectedSheet> sheets = animation == null ? null : new ArrayList<>();
        List<ConnectedEntry> kept = new ArrayList<>();
        FarPicture[] far = new FarPicture[tiles.length];
        // Distant terrain takes an animated texture's first frame: the earliest the game holds of the plain sprite.
        int first = animation == null || animation.getFrameCount() == 0 ? 0
            : Collections.min(animation.getFrameIndexSet());
        for (int entry = 0; entry < tiles.length; entry++) {
            String name = Quadrature.MOD_ID + ":connected/" + texture.getNamespace() + "/" + texture.getPath() + "/" + entry;
            Pixels[] composed = entries.get(entry).tiles();
            tiles[entry] = new ConnectedTile[composed.length];
            if (sheets != null) {
                int each = entries.get(entry).join().tiles();
                int pictures = composed.length / each;
                for (int picture = 0; picture < pictures; picture++) {
                    // Not the entry's name alone: a still texture named like this one's folder has a tile called that.
                    ConnectedSheet sheet = new ConnectedSheet(name + (pictures == 1 ? "" : "/" + picture) + "/sheet",
                        Arrays.copyOfRange(composed, picture * each, (picture + 1) * each), mipmapLevels, animation);
                    sheets.add(sheet);
                    System.arraycopy(sheet.tiles, 0, tiles[entry], picture * each, each);
                }
            } else {
                for (int tile = 0; tile < composed.length; tile++) {
                    tiles[entry][tile] = new ConnectedTile(name + "/" + tile, composed[tile], mipmapLevels);
                }
            }
            far[entry] = FarPicture.of(composed, entries.get(entry).join(), entries.get(entry).variation(), first);
            kept.add(entries.get(entry).withoutTiles());
        }
        return new Tiles(List.copyOf(kept), tiles, sheets == null ? null : sheets.toArray(ConnectedSheet[]::new), far);
    }

    /** What an entry, or a texture's entries, take of each limit. */
    private record Cost(long tiles, long bytes, long tickBytes) {
        Cost plus(Cost other) {
            return new Cost(tiles + other.tiles, bytes + other.bytes, tickBytes + other.tickBytes);
        }
    }

    private static Cost cost(SectionReader.Size size, int width, int height, int frames, int mipmapLevels,
        AnimationMetadataSection animation) {
        long tiles = (long) size.pictures() * size.tiles();
        if (animation == null) {
            return new Cost(tiles, tiles * bytes(width, height, mipmapLevels), 0);
        }
        // Each picture of an animated entry is a sprite of its own, uploaded by itself.
        return new Cost(tiles, size.pictures() * frames * sheetBytes(width, mipmapLevels, size.tiles()),
            size.pictures() * tickBytes(width, mipmapLevels, size.tiles(), animation.isInterpolate()));
    }

    /** The bytes of one frame of the sprite of so many animated tiles, with its mipmaps. */
    static long sheetBytes(int tile, int mipmapLevels, int count) {
        int width = new TileSheet(tile, mipmapLevels, count).width();
        return bytes(width, width, mipmapLevels);
    }

    /**
     * What an animated sprite costs in a tick that moves it, as the bytes of a plain upload that takes as long. With
     * {@code interpolate} the game blends every pixel before it uploads them, which takes 3.5 times as long in all.
     */
    static long tickBytes(int tile, int mipmapLevels, int count, boolean interpolate) {
        long bytes = sheetBytes(tile, mipmapLevels, count);
        return UPLOAD_OVERHEAD + (interpolate ? bytes * 7 / 2 : bytes);
    }

    /** The bytes of a picture with its mipmaps. */
    static long bytes(int width, int height, int mipmapLevels) {
        long bytes = 0;
        for (int level = 0; level <= mipmapLevels; level++) {
            bytes += 4L * (width >> level) * (height >> level);
        }
        return bytes;
    }
}

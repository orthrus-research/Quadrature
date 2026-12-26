package cc.orthrus.quadrature.core.connected;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the {@code quadrature:connected} section of a texture's mcmeta, format version 1, which
 * {@code docs/CONNECTED_TEXTURES.md} describes. An entry that cannot be used is left out whole, with one line saying
 * why and naming the file; nothing of it is applied. Keys starting with {@code _} are comments.
 */
public final class SectionReader {

    public static final String SECTION = "quadrature:connected";

    private static final Set<String> KEYS = Set.of("version", "join", "border", "frame", "fill", "with", "covered", "on");
    private static final Set<String> WITH_KEYS = Set.of("same", "blocks", "rule");
    private static final Set<String> FILL_KEYS = Set.of("random", "weights", "seed", "per", "repeat", "size");
    /** A {@code fill}'s {@code per} where none is written. */
    static final String DEFAULT_PER = "block";
    static final int MOST_RANDOM = 16;
    static final int MOST_WEIGHT = 1000;
    /** The most tiles a repeating sheet has in a direction, and altogether. */
    static final int MOST_ACROSS = 16;
    static final int MOST_CELLS = 64;
    private static final Pattern BLOCK = Pattern.compile("([a-z0-9_.-]+:[a-z0-9_./-]+)(?:\\[([^\\[\\]]+)])?");
    private static final Pattern PROPERTY = Pattern.compile("([a-z0-9_]+)=([A-Za-z0-9_]+)");

    /** The other textures a section names. */
    @FunctionalInterface
    public interface Textures {
        /** A texture's pixels by its name, such as {@code "mymod:blocks/panel_frame"}, or null if there is none. */
        Pixels load(String name);
    }

    /** The blocks the game knows. */
    public interface Blocks {
        boolean registered(String block);

        /**
         * A value of a registered block's property as the game writes it ({@code 07} of a number gives {@code 7}), or
         * null if the block has no property of this name or the property cannot take the value.
         */
        String written(String block, String property, String value);
    }

    /** The join rules mods declare. */
    @FunctionalInterface
    public interface Rules {
        /**
         * The match an entry naming this rule gets, or null where no rule of this name can ever be had. Whether the
         * rule is declared is judged later, for each face drawn: a mod may declare it after the section is read.
         */
        Match find(String name);
    }

    private final Pixels plain;
    private final boolean animated;
    private final Textures textures;
    private final Blocks blocks;
    private final Rules rules;
    /** Block entries already reported as never matching. */
    private final Set<String> reported = new LinkedHashSet<>();
    private final String file;
    private final Consumer<String> log;

    private SectionReader(String file, boolean animated, Pixels plain, Textures textures, Blocks blocks, Rules rules,
        Consumer<String> log) {
        this.file = file;
        this.animated = animated;
        this.plain = plain;
        this.textures = textures;
        this.blocks = blocks;
        this.rules = rules;
        this.log = log;
    }

    /** Why an entry is left out. */
    private static final class Unusable extends RuntimeException {
        Unusable(String why) {
            super(why, null, false, false);
        }
    }

    /**
     * The usable entries of a texture's section, in the order written; none if the mcmeta has no section.
     *
     * @param file   the mcmeta's name, for the log
     * @param mcmeta the whole mcmeta as plain values: maps, lists, strings, numbers and booleans
     * @param plain  the texture the mcmeta belongs to, its frames one below another if it is animated
     */
    public static List<ConnectedEntry> read(String file, Map<?, ?> mcmeta, Pixels plain, Textures textures,
        Blocks blocks, Rules rules, Consumer<String> log) {
        if (!mcmeta.containsKey(SECTION)) {
            return List.of();
        }
        SectionReader reader = new SectionReader(file, mcmeta.containsKey("animation"), plain, textures, blocks, rules,
            log);
        Object section = mcmeta.get(SECTION);
        List<?> written = section instanceof List<?> list ? list : java.util.Collections.singletonList(section);
        List<ConnectedEntry> entries = new ArrayList<>();
        for (int i = 0; i < written.size(); i++) {
            try {
                entries.add(reader.entry(written.get(i)));
            } catch (Unusable | IllegalArgumentException why) {
                log.accept(file + ": entry " + (i + 1) + " of " + SECTION + " is skipped: " + why.getMessage());
            }
        }
        return List.copyOf(entries);
    }

    /**
     * How many tiles an entry will have as it is written, {@code pictures} times {@code tiles}: read from the keys
     * alone, for the limits, which are judged before any entry is read. An entry that will be refused counts too, with
     * no more pictures than one may have.
     */
    public record Size(int pictures, int tiles) {
    }

    /** The size of an entry as written. */
    public static Size size(Object written) {
        if (!(written instanceof Map<?, ?> entry)) {
            return new Size(1, Join.ALL.tiles());
        }
        Join join = "horizontal".equals(entry.get("join")) ? Join.HORIZONTAL
            : "vertical".equals(entry.get("join")) ? Join.VERTICAL
            : "none".equals(entry.get("join")) ? Join.NONE : Join.ALL;
        int pictures = 1;
        if (entry.get("fill") instanceof Map<?, ?> fill) {
            if (fill.get("random") instanceof List<?> random) {
                pictures = Math.min(random.size(), MOST_RANDOM);
            } else if (fill.get("size") instanceof List<?> size && size.size() == 2
                && size.get(0) instanceof Number width && size.get(1) instanceof Number height) {
                pictures = Math.clamp((long) width.intValue() * height.intValue(), 1, MOST_CELLS);
            }
        }
        return new Size(Math.max(pictures, 1), join.tiles());
    }

    private ConnectedEntry entry(Object written) {
        Map<String, Object> keys = object(written, "an entry", KEYS);
        if (!keys.containsKey("version")) {
            throw new Unusable("it has no version");
        }
        if (!(keys.get("version") instanceof Number version) || version.doubleValue() != 1) {
            throw new Unusable("its version is not 1");
        }
        Join join = Join.valueOf(only(keys, "join", "all", "horizontal", "vertical", "none").toUpperCase(Locale.ROOT));
        if (join == Join.NONE) {
            // Refused and not ignored, so that they can get a meaning later.
            for (String key : List.of("border", "frame", "with", "covered")) {
                if (keys.containsKey(key)) {
                    throw new Unusable("\"" + key + "\" does not go with \"join\": \"none\"");
                }
            }
            if (!(keys.get("fill") instanceof Map<?, ?>)) {
                throw new Unusable("\"join\": \"none\" needs an object \"fill\"");
            }
        }
        ConnectedEntry.Covered covered = ConnectedEntry.Covered.valueOf(
            only(keys, "covered", "break", "join", "fold").toUpperCase(Locale.ROOT));
        Match with = with(keys.containsKey("with") ? keys.get("with") : "state");
        List<BlockEntry> on = keys.containsKey("on") ? blockEntries(keys.get("on"), "on") : null;
        Art art = art(keys, join);
        return new ConnectedEntry(art.tiles(), join, art.variation(), with, covered, on);
    }

    private static Map<String, Object> object(Object written, String what, Set<String> known) {
        if (!(written instanceof Map<?, ?> map)) {
            throw new Unusable(what + " is not an object");
        }
        Map<String, Object> keys = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = String.valueOf(entry.getKey());
            if (key.startsWith("_")) {
                continue;
            }
            if (!known.contains(key)) {
                throw new Unusable("unknown key \"" + key + "\"");
            }
            keys.put(key, entry.getValue());
        }
        return keys;
    }

    /** A key that takes one of a few words; the first is the default. */
    private static String only(Map<String, Object> keys, String key, String first, String... others) {
        Object value = keys.containsKey(key) ? keys.get(key) : first;
        if (!first.equals(value) && !Arrays.asList(others).contains(value)) {
            throw new Unusable("unknown value " + value + " of \"" + key + "\"");
        }
        return (String) value;
    }

    private Match with(Object written) {
        if ("state".equals(written)) {
            return Match.same(null, List.of());
        }
        if ("block".equals(written)) {
            return Match.same(List.of(), List.of());
        }
        if (!(written instanceof Map<?, ?>)) {
            throw new Unusable("unknown value " + written + " of \"with\"");
        }
        Map<String, Object> keys = object(written, "\"with\"", WITH_KEYS);
        if (keys.containsKey("rule")) {
            if (keys.size() > 1) {
                throw new Unusable("\"rule\" stands alone in \"with\"");
            }
            if (!(keys.get("rule") instanceof String name)) {
                throw new Unusable("\"rule\" is not a name");
            }
            Match rule = rules.find(name);
            if (rule == null) {
                throw new Unusable("no rule " + name + " can be declared");
            }
            return rule;
        }
        List<String> same = keys.containsKey("same") ? strings(keys.get("same"), "same") : null;
        List<BlockEntry> others = keys.containsKey("blocks") ? blockEntries(keys.get("blocks"), "blocks") : List.of();
        return Match.same(same, others);
    }

    private static List<String> strings(Object written, String key) {
        if (!(written instanceof List<?> list)) {
            throw new Unusable("\"" + key + "\" is not a list");
        }
        List<String> strings = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String string)) {
                throw new Unusable("\"" + key + "\" holds " + item + ", which is not a string");
            }
            strings.add(string);
        }
        return strings;
    }

    /**
     * The blocks of a list. One that is not registered is left out silently, since a pack lists optional mods; one
     * with a property or value its block does not have can never match, and is left out with a line of its own.
     */
    private List<BlockEntry> blockEntries(Object written, String key) {
        List<BlockEntry> entries = new ArrayList<>();
        for (String text : strings(written, key)) {
            Matcher block = BLOCK.matcher(text);
            if (!block.matches()) {
                throw new Unusable("\"" + text + "\" in \"" + key + "\" is not a block");
            }
            Map<String, String> properties = new LinkedHashMap<>();
            if (block.group(2) != null) {
                for (String pair : block.group(2).split(",", -1)) {
                    Matcher property = PROPERTY.matcher(pair);
                    if (!property.matches() || properties.put(property.group(1), property.group(2)) != null) {
                        throw new Unusable("\"" + text + "\" in \"" + key + "\" is not a block");
                    }
                }
            }
            String name = block.group(1);
            if (!blocks.registered(name)) {
                continue;
            }
            // Cells are compared by the game's own writing of a value, so keep that and not the pack's.
            properties.replaceAll((property, value) -> blocks.written(name, property, value));
            if (!properties.containsValue(null)) {
                entries.add(new BlockEntry(name, properties));
            } else if (reported.add(text)) {
                log.accept(file + ": " + text + " never matches: " + name + " has no such property or value");
            }
        }
        return List.copyOf(entries);
    }

    /** An entry's tiles, and which of its pictures a face shows. */
    private record Art(Pixels[] tiles, Variation variation) {
    }

    /** The pictures of an object {@code fill}, each a tile's size and of one frame or all, and how they are picked. */
    private record Fills(List<Pixels> pictures, Variation variation) {
    }

    private Art art(Map<String, Object> keys, Join join) {
        int size = plain.width();
        if (animated ? plain.height() % size != 0 : plain.height() != size) {
            throw new Unusable("the texture is not square");
        }
        int frames = plain.height() / size;
        if (join == Join.NONE) {
            Fills fills = fills(keys.get("fill"), size, frames);
            return new Art(fills.pictures().stream().map(picture -> frames(picture, size, frames))
                .toArray(Pixels[]::new), fills.variation());
        }
        boolean border = keys.containsKey("border");
        if (border == keys.containsKey("frame")) {
            throw new Unusable("it needs exactly one of \"border\" and \"frame\"");
        }
        if (border) {
            if (keys.containsKey("fill")) {
                throw new Unusable("\"fill\" goes only with \"frame\"");
            }
            if (!(keys.get("border") instanceof Number width) || width.doubleValue() != width.intValue()) {
                throw new Unusable("\"border\" is not a whole number of pixels");
            }
            return new Art(TileComposer.border(plain, width.intValue(), join), Variation.ONE);
        }
        Pixels frame = texture(keys.get("frame"), "frame");
        Object fill = keys.get("fill");
        Fills fills = fill instanceof Map<?, ?> ? fills(fill, size, frames)
            : new Fills(List.of(keys.containsKey("fill") ? texture(fill, "fill") : plain), Variation.ONE);
        List<Pixels> tiles = new ArrayList<>();
        for (Pixels picture : fills.pictures()) {
            tiles.addAll(Arrays.asList(
                TileComposer.compose(ArtLayout.frameStrip(), size, frames, List.of(picture, frame), join)));
        }
        return new Art(tiles.toArray(Pixels[]::new), fills.variation());
    }

    private Fills fills(Object written, int size, int frames) {
        Map<String, Object> keys = object(written, "\"fill\"", FILL_KEYS);
        boolean random = keys.containsKey("random");
        if (random == keys.containsKey("repeat")) {
            throw new Unusable("\"fill\" needs exactly one of \"random\" and \"repeat\"");
        }
        if (!random) {
            for (String key : List.of("weights", "seed", "per")) {
                if (keys.containsKey(key)) {
                    throw new Unusable("\"" + key + "\" goes only with \"random\"");
                }
            }
            return sheet(keys, size, frames);
        }
        if (keys.containsKey("size")) {
            throw new Unusable("\"size\" goes only with \"repeat\"");
        }
        if (!(keys.get("random") instanceof List<?> names) || names.isEmpty() || names.size() > MOST_RANDOM) {
            throw new Unusable("\"random\" is not a list of 1 to " + MOST_RANDOM + " textures");
        }
        int[] weights = new int[names.size()];
        Arrays.fill(weights, 1);
        if (keys.containsKey("weights")) {
            if (!(keys.get("weights") instanceof List<?> list) || list.size() != weights.length) {
                throw new Unusable("\"weights\" is not one number for each texture of \"random\"");
            }
            for (int i = 0; i < weights.length; i++) {
                weights[i] = whole(list.get(i), 1, MOST_WEIGHT, "a weight");
            }
        }
        int seed = keys.containsKey("seed") ? whole(keys.get("seed"), 0, Integer.MAX_VALUE, "\"seed\"") : 0;
        boolean perFace = only(keys, "per", DEFAULT_PER, "block", "face").equals("face");
        List<Pixels> pictures = new ArrayList<>();
        for (Object name : names) {
            pictures.add(picture(name, "random", 1, 1, size, frames));
        }
        return new Fills(pictures, Variation.random(weights, seed, perFace));
    }

    /** The cells of a repeating sheet, in reading order. */
    private Fills sheet(Map<String, Object> keys, int size, int frames) {
        if (!(keys.get("size") instanceof List<?> written) || written.size() != 2) {
            throw new Unusable("\"repeat\" needs \"size\", [width, height] in tiles");
        }
        int width = whole(written.get(0), 1, MOST_ACROSS, "a number of \"size\"");
        int height = whole(written.get(1), 1, MOST_ACROSS, "a number of \"size\"");
        if (width * height > MOST_CELLS) {
            throw new Unusable("\"size\" is " + width * height + " tiles, and at most " + MOST_CELLS + " are taken");
        }
        Pixels sheet = picture(keys.get("repeat"), "repeat", width, height, size, frames);
        int held = sheet.height() / (height * size);
        List<Pixels> cells = new ArrayList<>();
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                int[] cell = new int[size * size * held];
                for (int y = 0; y < size * held; y++) {
                    // Each frame of the sheet is all its rows of tiles.
                    int from = y / size * height * size + row * size + y % size;
                    System.arraycopy(sheet.data(), from * sheet.width() + column * size, cell, y * size, size);
                }
                cells.add(new Pixels(size, size * held, cell));
            }
        }
        return new Fills(cells, Variation.repeat(width, height));
    }

    /** A texture of so many tiles, with the plain texture's frames or one. */
    private Pixels picture(Object name, String key, int columns, int rows, int size, int frames) {
        Pixels pixels = texture(name, key);
        int held = rows * size;
        if (pixels.width() != columns * size || pixels.height() != held && pixels.height() != held * frames) {
            throw new Unusable("the texture " + name + " of \"" + key + "\" is " + pixels.width() + " x "
                + pixels.height() + ", and must be " + columns + " x " + rows + " tiles of " + size + " pixels, for 1"
                + " frame or " + frames);
        }
        return pixels;
    }

    /** A picture with every frame of the plain texture: one frame is held. */
    private static Pixels frames(Pixels picture, int size, int frames) {
        if (picture.height() == size * frames) {
            return picture;
        }
        int[] data = new int[size * size * frames];
        for (int frame = 0; frame < frames; frame++) {
            System.arraycopy(picture.data(), 0, data, frame * size * size, size * size);
        }
        return new Pixels(size, size * frames, data);
    }

    private static int whole(Object written, int least, int most, String what) {
        if (!(written instanceof Number number) || number.doubleValue() != Math.rint(number.doubleValue())
            || number.doubleValue() < least || number.doubleValue() > most) {
            throw new Unusable(what + " is not a whole number from " + least + " to " + most);
        }
        return number.intValue();
    }

    private Pixels texture(Object name, String key) {
        if (!(name instanceof String text) || text.isEmpty()) {
            throw new Unusable("\"" + key + "\" is not a texture's name");
        }
        Pixels pixels = textures.load(text);
        if (pixels == null) {
            throw new Unusable("the texture " + text + " of \"" + key + "\" cannot be read");
        }
        return pixels;
    }
}

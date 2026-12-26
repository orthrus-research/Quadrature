package cc.orthrus.quadrature.core.connected;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The part of the older {@code ctm} section of a texture's mcmeta that is read: version 1, type {@code CTM}, one
 * sheet of 2 x 2 tiles, and in {@code extra} {@code connect_inside}, {@code ignore_states} and {@code connect_to}
 * by block. It gives the same entry the {@code quadrature:connected} reader makes. Anything else in the section,
 * apart from what does not bear on joining, makes it one that is not read at all.
 *
 * @param sheet         the sheet's name, such as {@code "mymod:blocks/casing_ctm"}
 * @param covered       {@code connect_inside}: joining behind cover if true, folding if not
 * @param ignoresStates whether any state of the block joins
 * @param connectTo     other blocks that join in any state, as named
 */
public record CtmSection(String sheet, ConnectedEntry.Covered covered, boolean ignoresStates, List<String> connectTo) {

    public static final String SECTION = "ctm";

    /** The last three say how a face is lit and drawn, not what it joins. */
    private static final Set<String> KEYS = Set.of("ctm_version", "type", "textures", "extra", "layer", "gregtech");
    private static final Set<String> EXTRA_KEYS = Set.of("connect_inside", "ignore_states", "connect_to", "light");
    private static final Pattern BLOCK = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    /**
     * The section of a mcmeta that has one.
     *
     * @throws IllegalArgumentException saying what in it is not read
     */
    public static CtmSection parse(Map<?, ?> mcmeta) {
        Map<?, ?> section = object(mcmeta.get(SECTION), "it", KEYS);
        if (!(section.get("ctm_version") instanceof Number version) || version.doubleValue() != 1) {
            throw new IllegalArgumentException("its ctm_version is not 1");
        }
        if (!"CTM".equals(section.get("type"))) {
            throw new IllegalArgumentException("its type is " + section.get("type") + ", not CTM");
        }
        if (!(section.get("textures") instanceof List<?> textures) || textures.size() != 1
            || !(textures.get(0) instanceof String sheet) || sheet.isEmpty()) {
            throw new IllegalArgumentException("\"textures\" is not one sheet");
        }
        Map<?, ?> extra = section.containsKey("extra") ? object(section.get("extra"), "\"extra\"", EXTRA_KEYS)
            : Map.of();
        return new CtmSection(sheet,
            flag(extra, "connect_inside") ? ConnectedEntry.Covered.JOIN : ConnectedEntry.Covered.FOLD,
            flag(extra, "ignore_states"), connectTo(extra));
    }

    private static Map<?, ?> object(Object written, String what, Set<String> known) {
        if (!(written instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(what + " is not an object");
        }
        for (Object key : map.keySet()) {
            if (!known.contains(key)) {
                throw new IllegalArgumentException("unknown key \"" + key + "\"");
            }
        }
        return map;
    }

    private static boolean flag(Map<?, ?> extra, String key) {
        Object value = extra.containsKey(key) ? extra.get(key) : Boolean.FALSE;
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException("\"" + key + "\" is not true or false");
        }
        return flag;
    }

    private static List<String> connectTo(Map<?, ?> extra) {
        if (!extra.containsKey("connect_to")) {
            return List.of();
        }
        if (!(extra.get("connect_to") instanceof List<?> written)) {
            throw new IllegalArgumentException("\"connect_to\" is not a list");
        }
        List<String> blocks = new ArrayList<>();
        for (Object item : written) {
            if (!(item instanceof Map<?, ?> map) || map.size() != 1 || !(map.get("block") instanceof String block)
                || !BLOCK.matcher(block).matches()) {
                throw new IllegalArgumentException("\"connect_to\" holds " + item + ", which is not a block alone");
            }
            blocks.add(block);
        }
        return List.copyOf(blocks);
    }

    /**
     * The entry this section stands for, its tiles composed from the plain texture and the sheet. A block of
     * {@code connect_to} that is not registered is left out, since a mod lists optional ones.
     *
     * @param plain  the texture the mcmeta belongs to, its frames one below another
     * @param frames the frames it holds; the sheet holds as many, or one, which is held
     * @throws IllegalArgumentException if the sheet cannot be read or the two textures' sizes do not fit
     */
    public ConnectedEntry entry(Pixels plain, int frames, SectionReader.Textures textures,
        SectionReader.Blocks blocks) {
        Pixels art = textures.load(sheet);
        if (art == null) {
            throw new IllegalArgumentException("the sheet " + sheet + " cannot be read");
        }
        Pixels[] tiles = TileComposer.compose(ArtLayout.compactSheet(), plain.width(), frames, List.of(plain, art));
        List<BlockEntry> others = connectTo.stream().filter(blocks::registered)
            .map(block -> new BlockEntry(block, Map.of())).toList();
        return new ConnectedEntry(tiles, Join.ALL, Variation.ONE, Match.same(ignoresStates ? List.of() : null, others), covered, null);
    }
}

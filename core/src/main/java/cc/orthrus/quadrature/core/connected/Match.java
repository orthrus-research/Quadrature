package cc.orthrus.quadrature.core.connected;

import java.util.List;
import java.util.Objects;

/**
 * Whether a neighbor is one a face's block joins: a section's {@code with}. It is one-sided: it speaks only for the
 * texture that holds it, and {@code own} is always the block showing that texture. The cells compared are what the
 * two blocks show on the face.
 */
@FunctionalInterface
public interface Match {

    boolean matches(Cell own, Cell other);

    /**
     * The match of {@code {"rule": name}}: a rule a mod declares decides it, from the two places, which the two cells
     * alone do not tell. {@link Joining} asks the view for it, and takes an entry holding one as usable only while
     * the view has the rule.
     */
    record Rule(String name) implements Match {
        @Override
        public boolean matches(Cell own, Cell other) {
            throw new UnsupportedOperationException("A rule is asked through the view");
        }
    }

    /**
     * The match of {@code {"same": ..., "blocks": ...}}: a neighbor of the same block whose named properties are
     * equal, or any neighbor one of {@code blocks} admits.
     *
     * @param same the properties that must be equal, or null for the whole state: every property, and the block
     *             word, which tells a carrier state's kinds apart. A named list compares only what it names, so it
     *             ignores the word, and an empty one asks only for the same block. A block without a named property
     *             does not join by it.
     */
    static Match same(List<String> same, List<BlockEntry> blocks) {
        List<String> names = same == null ? null : List.copyOf(same);
        List<BlockEntry> others = List.copyOf(blocks);
        return (own, other) -> {
            if (own.block().equals(other.block()) && sameState(names, own, other)) {
                return true;
            }
            for (BlockEntry entry : others) {
                if (entry.admits(other)) {
                    return true;
                }
            }
            return false;
        };
    }

    private static boolean sameState(List<String> names, Cell own, Cell other) {
        if (names == null) {
            return own.word() == other.word() && Objects.equals(own.state(), other.state());
        }
        for (String name : names) {
            String value = own.property(name);
            if (value == null || !value.equals(other.property(name))) {
                return false;
            }
        }
        return true;
    }
}

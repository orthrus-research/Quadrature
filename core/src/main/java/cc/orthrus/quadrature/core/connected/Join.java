package cc.orthrus.quadrature.core.connected;

import java.util.stream.IntStream;

/**
 * A section's {@code join}: which of a face's neighbors are read, as seen in the face's own picture, and so which of
 * the cases of {@link TileCases} an entry has tiles for. An entry composes only those, in the order of
 * {@link #tileCase}.
 */
public enum Join {
    /** The eight neighbors in the face's plane. */
    ALL(IntStream.range(0, TileCases.COUNT).toArray()),
    /** Those left and right of the picture. */
    HORIZONTAL(cases(TileCases.RIGHT, TileCases.LEFT)),
    /** Those above and below it. */
    VERTICAL(cases(TileCases.BOTTOM, TileCases.TOP)),
    /** None. */
    NONE(new int[] {0});

    private final int[] cases;

    Join(int[] cases) {
        this.cases = cases;
    }

    /** The cases of a join by two sides: neither, the first, the second and both. */
    private static int[] cases(int first, int second) {
        return new int[] {TileCases.of(0), TileCases.of(first), TileCases.of(second), TileCases.of(first | second)};
    }

    /** How many tiles each picture of an entry has. */
    public int tiles() {
        return cases.length;
    }

    /** The case the tile at a place shows. */
    public int tileCase(int place) {
        return cases[place];
    }

    /** The place of the tile that shows a case. A case of neighbors this join does not read has none. */
    public int place(int tileCase) {
        if (this == ALL) {
            return tileCase;
        }
        if (this == NONE) {
            return 0;
        }
        int mask = TileCases.mask(tileCase);
        int first = this == HORIZONTAL ? TileCases.RIGHT : TileCases.BOTTOM;
        int second = this == HORIZONTAL ? TileCases.LEFT : TileCases.TOP;
        return ((mask & first) != 0 ? 1 : 0) | ((mask & second) != 0 ? 2 : 0);
    }
}

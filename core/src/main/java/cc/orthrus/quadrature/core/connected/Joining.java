package cc.orthrus.quadrature.core.connected;

import java.util.function.Predicate;

/** The decision core's question, "do these two positions join", answered for one face by a section's entry. */
public final class Joining {

    /**
     * The blocks around a face, the game's own say on which of their faces it draws, and what mods say of them. A face
     * is named by the way it looks, {@code (nx, ny, nz)}, the same for every question about it.
     */
    public interface View {
        /** The block as stored. */
        Cell at(int x, int y, int z);

        /** What the block whose face is drawn shows on that face. */
        default Cell shown(int x, int y, int z, int nx, int ny, int nz) {
            return at(x, y, z);
        }

        /** What a block shows on the face to another, at {@code (askX, askY, askZ)}, which shows {@code asking}. */
        default Cell shownTo(int x, int y, int z, int nx, int ny, int nz, Cell asking, int askX, int askY, int askZ) {
            return at(x, y, z);
        }

        /** Whether the rule of this name is declared, so that an entry holding it can be used. */
        default boolean declared(String rule) {
            return false;
        }

        /** Whether a declared rule joins the face of the first position, which shows {@code own}, to the other. */
        default boolean joins(String rule, int x, int y, int z, Cell own, int otherX, int otherY, int otherZ,
            int nx, int ny, int nz) {
            return false;
        }

        /**
         * Whether the face of the block at a position turned toward {@code (nx, ny, nz)} would not be drawn, by the
         * same test the mesher draws by.
         */
        boolean covered(int x, int y, int z, int nx, int ny, int nz);
    }

    private Joining() {
    }

    /** Whether an entry can be used for a face of the block showing {@code own}: it admits it, and its rule is declared. */
    public static boolean usable(ConnectedEntry entry, Cell own, View view) {
        return usable(entry, own, view::declared);
    }

    /** As above, where there are no blocks around the face to ask about. */
    public static boolean usable(ConnectedEntry entry, Cell own, Predicate<String> declared) {
        return (!(entry.with() instanceof Match.Rule rule) || declared.test(rule.name())) && entry.admits(own);
    }

    /**
     * A neighbor joins when the entry's {@code with} matches it and its {@code covered} allows it: see
     * {@link ConnectedEntry.Covered}. The answer is for one decision of one face: it reads the face's own cell once
     * and keeps it. The covering block's cell is read only for a matching neighbor that is covered, and only to fold.
     */
    public static TileChoice.Joins of(FaceFrame frame, ConnectedEntry entry, View view) {
        return of(frame.normalX(), frame.normalY(), frame.normalZ(), entry, view);
    }

    /** As above, for a face whose way out is known: a mirrored picture's frame gives the way in. */
    public static TileChoice.Joins of(int nx, int ny, int nz, ConnectedEntry entry, View view) {
        return new TileChoice.Joins() {
            private Cell own;
            private int ownX;
            private int ownY;
            private int ownZ;

            @Override
            public boolean join(int x, int y, int z, int otherX, int otherY, int otherZ) {
                if (own == null || x != ownX || y != ownY || z != ownZ) {
                    own = view.shown(x, y, z, nx, ny, nz);
                    ownX = x;
                    ownY = y;
                    ownZ = z;
                }
                if (!matches(otherX, otherY, otherZ)) {
                    return false;
                }
                return entry.covered() == ConnectedEntry.Covered.JOIN
                    || !view.covered(otherX, otherY, otherZ, nx, ny, nz)
                    || entry.covered() == ConnectedEntry.Covered.FOLD
                        && !matches(otherX + nx, otherY + ny, otherZ + nz);
            }

            /** Whether the entry's {@code with} matches the block at a position, for the face last asked about. */
            private boolean matches(int x, int y, int z) {
                if (entry.with() instanceof Match.Rule rule) {
                    return view.joins(rule.name(), ownX, ownY, ownZ, own, x, y, z, nx, ny, nz);
                }
                return entry.with().matches(own, view.shownTo(x, y, z, nx, ny, nz, own, ownX, ownY, ownZ));
            }
        };
    }
}

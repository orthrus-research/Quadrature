package cc.orthrus.quadrature.core.lod;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Which materials are colored next, a bounded number at a time. Those with no entry yet come first, since they
 * draw black until they have one. New resources give every material that has an entry another turn, after those, in
 * the order of their indices; until then its entry stays as it was. The order goes round: a change that comes while
 * turns are being taken carries on from where they are, for one whole round from it, so that changes that keep coming
 * leave no material waiting. Index 0, no material, never takes a turn. Not
 * for several threads.
 */
public final class ColorTurns {

    /** Colors the materials {@code from} to {@code to}, the last not included. */
    @FunctionalInterface
    public interface Turn {
        void color(int from, int to);
    }

    private Object resources;
    private long rules;
    /** One past the last index with an entry. */
    private int written = 1;
    /** The next index to be colored again, how many are still to be, and one past the last of the round. */
    private int again = 1;
    private int waiting;
    private int end = 1;

    /**
     * Told which resources the game has now, compared by identity, and which connection rules are declared, by the
     * number that changes with every declaration and retirement: true where either is not that of the last call, and
     * every material takes its turn again. The first call is always true.
     */
    public boolean follow(Object now, long declared) {
        if (now == resources && declared == rules) {
            return false;
        }
        resources = now;
        rules = declared;
        end = written;
        waiting = end - 1;
        return true;
    }

    /**
     * Takes the turns of one frame, of {@code known} indices and at most {@code most} of them, at least one: first the
     * materials with no entry, then, with what is left of the bound, those to be colored again. {@code turn} is
     * called for each run of indices, two of the latter where the round starts over.
     */
    public void take(int known, int most, Turn turn) {
        int left = Math.max(1, most);
        if (written < known) {
            int to = Math.min(known, written + left);
            turn.color(written, to);
            left -= to - written;
            written = to;
        }
        while (left > 0 && waiting > 0) {
            if (again >= end) {
                again = 1;
            }
            int to = Math.min(end, again + Math.min(left, waiting));
            turn.color(again, to);
            left -= to - again;
            waiting -= to - again;
            again = to;
        }
    }

    /**
     * A buffer of {@code bytes} in the native order holding every entry written so far, of these resources or of
     * those before, and zero after them. {@code entries} holds them now, {@code entryBytes} each, by absolute position.
     */
    public ByteBuffer larger(ByteBuffer entries, int bytes, int entryBytes) {
        ByteBuffer larger = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        larger.put(0, entries, 0, written * entryBytes);
        return larger;
    }
}

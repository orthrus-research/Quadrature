package cc.orthrus.quadrature.core.frame;

import java.util.Arrays;

/**
 * A yes or no about what a frame drew, asked of the driver in one frame and heard in a later one, without waiting: when
 * to ask, which answer counts, and when an old one no longer does.
 *
 * <p>Each frame calls {@link #begin} once. In a frame that wants the answer it then calls {@link #ask} at the draw in
 * question, and puts the question in the place it is given. A frame that does not want the answer forgets all that was
 * asked and asks nothing, so the first frame that wants one again has none to go by and takes it to be yes.
 */
public final class LateAnswer {

    /** What the driver has to say about the places questions were put in. */
    public interface Driver {

        /** Whether the answer to the question in a place is there to be read. */
        boolean arrived(int place);

        /** The answer in a place, once it has arrived. */
        boolean yes(int place);
    }

    private final boolean[] asked;
    /** The place the next question goes in; the places after it, in turn, hold the oldest questions first. */
    private int next;
    private boolean wanted;
    private boolean latest = true;

    /** @param places how many questions may be waiting at once */
    public LateAnswer(int places) {
        asked = new boolean[places];
    }

    /**
     * A new frame: the newest answer that has arrived, or yes where there is none since the answer was last not
     * wanted.
     *
     * @param wanted whether this frame has a use for the answer, and is to ask again
     */
    public boolean begin(boolean wanted, Driver driver) {
        this.wanted = wanted;
        if (!wanted) {
            Arrays.fill(asked, false);
            latest = true;
            return true;
        }
        for (int i = 0; i < asked.length; i++) {
            int place = (next + i) % asked.length;
            if (!asked[place]) {
                continue;
            }
            if (!driver.arrived(place)) {
                // Answers come in the order of the questions.
                break;
            }
            latest = driver.yes(place);
            asked[place] = false;
        }
        return latest;
    }

    /** The place this frame's question goes in, or -1 where it is not to ask: not wanted, or every place is waiting. */
    public int ask() {
        if (!wanted || asked[next]) {
            return -1;
        }
        int place = next;
        asked[place] = true;
        next = (next + 1) % asked.length;
        return place;
    }
}

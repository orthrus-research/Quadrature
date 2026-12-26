package cc.orthrus.quadrature.core.frame;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The water set's use of it: a frame with glass in the view draws the set over the picture and may ask whether it
 * covered a pixel; it wants the answer where water is in the view too.
 */
class LateAnswerTest {

    private static final int PLACES = 4;

    /** A driver that answers a set number of frames after it was asked. */
    private static final class Frames implements LateAnswer.Driver {

        private final LateAnswer answer = new LateAnswer(PLACES);
        private final int[] askedIn = new int[PLACES];
        private final boolean[] covered = new boolean[PLACES];
        private final int late;
        private int frame;
        private int questions;

        Frames(int late) {
            this.late = late;
        }

        /** One frame: whether the layer is drawn on both sides, the set having covered a pixel in it or not. */
        boolean draw(boolean glass, boolean water, boolean covers) {
            frame++;
            boolean both = answer.begin(glass && water, this) && glass && water;
            int place = answer.ask();
            if (place >= 0) {
                askedIn[place] = frame;
                covered[place] = covers;
                questions++;
            }
            return both;
        }

        @Override
        public boolean arrived(int place) {
            return frame - askedIn[place] >= late;
        }

        @Override
        public boolean yes(int place) {
            return covered[place];
        }
    }

    @Test
    void waterComingIntoViewBehindGlassIsDrawnOnBothSidesFromTheFirstFrame() {
        Frames frames = new Frames(1);
        for (int i = 0; i < 10; i++) {
            assertFalse(frames.draw(true, false, false));
        }
        assertTrue(frames.draw(true, true, true));
        assertTrue(frames.draw(true, true, true));
    }

    @Test
    void aFrameWithoutWaterAsksNothing() {
        Frames frames = new Frames(1);
        for (int i = 0; i < 10; i++) {
            frames.draw(true, false, false);
        }
        assertEquals(0, frames.questions);
    }

    @Test
    void waterInTheViewThatCoversNothingEndsTheSecondDrawOnceHeardOf() {
        Frames frames = new Frames(2);
        assertTrue(frames.draw(true, true, false));
        assertTrue(frames.draw(true, true, false));
        assertFalse(frames.draw(true, true, false));
        assertFalse(frames.draw(true, true, false));
    }

    @Test
    void waterThatComesOutFromBehindAWallIsHeardOfAsLateAsTheDriverAnswers() {
        for (int late = 1; late <= 3; late++) {
            Frames frames = new Frames(late);
            for (int i = 0; i < 10; i++) {
                frames.draw(true, true, false);
            }
            for (int i = 0; i < late; i++) {
                assertFalse(frames.draw(true, true, true), "late by " + late + ", frame " + i);
            }
            assertTrue(frames.draw(true, true, true), "late by " + late);
        }
    }

    @Test
    void waterLeavingTheViewEndsItAtOnceAndForgetsWhatWasAsked() {
        Frames frames = new Frames(2);
        for (int i = 0; i < 5; i++) {
            assertTrue(frames.draw(true, true, true));
        }
        // Behind a wall for a frame, then out of the view: the "no" still on its way is not heard.
        assertTrue(frames.draw(true, true, false));
        assertFalse(frames.draw(true, false, false));
        assertTrue(frames.draw(true, true, true));
        assertTrue(frames.draw(true, true, true));
        assertTrue(frames.draw(true, true, true));
    }

    @Test
    void glassLeavingTheViewForgetsAnOldNo() {
        Frames frames = new Frames(1);
        for (int i = 0; i < 5; i++) {
            frames.draw(true, true, false);
        }
        assertFalse(frames.draw(true, true, false));
        int asked = frames.questions;
        assertFalse(frames.draw(false, true, true));
        assertEquals(asked, frames.questions);
        assertTrue(frames.draw(true, true, true));
    }

    @Test
    void anAnswerLaterThanThereArePlacesIsWaitedForWithoutAskingOver() {
        Frames frames = new Frames(PLACES + 3);
        for (int i = 0; i < PLACES + 3; i++) {
            assertTrue(frames.draw(true, true, false));
        }
        assertEquals(PLACES, frames.questions);
        assertFalse(frames.draw(true, true, false));
        assertEquals(PLACES + 1, frames.questions);
    }

    @Test
    void theNewestOfSeveralAnswersCounts() {
        LateAnswer answer = new LateAnswer(PLACES);
        boolean[] arrived = new boolean[PLACES];
        boolean[] yes = {false, true, false, false};
        LateAnswer.Driver driver = new LateAnswer.Driver() {
            @Override
            public boolean arrived(int place) {
                return arrived[place];
            }

            @Override
            public boolean yes(int place) {
                return yes[place];
            }
        };
        for (int i = 0; i < 3; i++) {
            answer.begin(true, driver);
            assertEquals(i, answer.ask());
        }
        arrived[0] = true;
        arrived[1] = true;
        assertTrue(answer.begin(true, driver));
        arrived[2] = true;
        assertFalse(answer.begin(true, driver));
    }
}

package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** The gain the glow's stage really uses, as its class sets it: loading the class needs no graphics context. */
class BloomStageTest {

    @Test
    void theStageUsesTheCalibratedGainWithoutTheSwitch() {
        assertNull(System.getProperty("quadrature.bloom.gain"));
        assertNull(System.getProperty("quadrature.bloom.levels"));
        assertEquals(6, BloomStage.LEVELS);
        assertEquals(9f / 7f, BloomStage.GAIN, 1e-6f);
    }

    @Test
    void aSwitchThatIsNoNumberGivesTheCalibratedGain() {
        assertEquals(9f / 7f, BloomStage.gain("calibrated"), 1e-6f);
    }
}

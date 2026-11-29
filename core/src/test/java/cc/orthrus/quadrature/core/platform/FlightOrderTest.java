package cc.orthrus.quadrature.core.platform;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class FlightOrderTest {

    @Test
    void anOrderReadsInTicks() {
        FlightOrder order = FlightOrder.parse("quadrature flight 90 20 16");
        assertNotNull(order);
        assertEquals(1800, order.waitTicks);
        assertEquals(400, order.flightTicks);
        assertEquals(0.8, order.step, 1e-12);
    }

    @Test
    void spacesAroundAndBetweenAreAllowed() {
        FlightOrder order = FlightOrder.parse("  quadrature flight   0  0.5\t4 ");
        assertNotNull(order);
        assertEquals(0, order.waitTicks);
        assertEquals(10, order.flightTicks);
        assertEquals(0.2, order.step, 1e-12);
    }

    @Test
    void otherLinesAndBadNumbersAreNoOrder() {
        assertNull(FlightOrder.parse(null));
        assertNull(FlightOrder.parse("hello"));
        assertNull(FlightOrder.parse("quadrature flight"));
        assertNull(FlightOrder.parse("quadrature flight 1 2"));
        assertNull(FlightOrder.parse("quadrature flight 1 2 3 4"));
        assertNull(FlightOrder.parse("quadrature flight a 2 3"));
        assertNull(FlightOrder.parse("quadrature flight -1 2 3"));
        assertNull(FlightOrder.parse("quadrature flight 1 0 3"));
        assertNull(FlightOrder.parse("quadrature flight 1 2 0"));
        assertNull(FlightOrder.parse("quadrature flight 1 2 101"));
        assertNull(FlightOrder.parse("quadrature flight NaN 2 3"));
        assertNull(FlightOrder.parse("<player> quadrature flight 1 2 3"));
    }

    @Test
    void stepsFollowTheGamesYaw() {
        FlightOrder order = FlightOrder.parse("quadrature flight 0 1 20");
        assertArrayEquals(new double[] {0, 1}, order.stepAlong(0), 1e-12);
        assertArrayEquals(new double[] {-1, 0}, order.stepAlong(90), 1e-12);
        assertArrayEquals(new double[] {0, -1}, order.stepAlong(180), 1e-12);
        assertArrayEquals(new double[] {1, 0}, order.stepAlong(-90), 1e-12);
        assertArrayEquals(new double[] {1, 0}, order.stepAlong(270), 1e-12);
    }
}

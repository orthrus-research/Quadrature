package cc.orthrus.quadrature.core.platform;

/**
 * A flight a tour asks of the client by a chat line: {@code quadrature flight <wait> <seconds> <speed>}
 * waits that many seconds, then flies straight ahead along the viewer's heading at a fixed height for
 * that many seconds at that many blocks a second, one step a client tick. The line is sent to the
 * player before the tour's teleport to its view, so the wait covers the teleport and the view's
 * arrival.
 */
public final class FlightOrder {

    /** What a chat line must start with to be read as an order. */
    public static final String MARK = "quadrature flight";
    /** Client ticks a second. */
    public static final int TICKS_A_SECOND = 20;

    /** Ticks before the flight starts. */
    public final int waitTicks;
    /** Ticks the flight lasts. */
    public final int flightTicks;
    /** Blocks a tick. */
    public final double step;

    private FlightOrder(int waitTicks, int flightTicks, double step) {
        this.waitTicks = waitTicks;
        this.flightTicks = flightTicks;
        this.step = step;
    }

    /**
     * The order a chat line gives, or null for a line that is not one or does not read as one: three
     * numbers after the mark, a wait of 0 or more, a flight longer than 0 and a speed above 0 and at
     * most 100 blocks a second, which the server takes as one move a tick.
     */
    public static FlightOrder parse(String line) {
        if (line == null) {
            return null;
        }
        String text = line.trim();
        if (!text.startsWith(MARK)) {
            return null;
        }
        String[] parts = text.substring(MARK.length()).trim().split("\\s+");
        if (parts.length != 3) {
            return null;
        }
        try {
            double wait = Double.parseDouble(parts[0]);
            double seconds = Double.parseDouble(parts[1]);
            double speed = Double.parseDouble(parts[2]);
            if (!(wait >= 0) || !(seconds > 0) || !(speed > 0) || speed > 100 || wait > 3600 || seconds > 3600) {
                return null;
            }
            return new FlightOrder((int) Math.round(wait * TICKS_A_SECOND),
                Math.max(1, (int) Math.round(seconds * TICKS_A_SECOND)), speed / TICKS_A_SECOND);
        } catch (NumberFormatException unreadable) {
            return null;
        }
    }

    /**
     * One tick's step along a heading, x then z, in blocks: yaw 0 faces south (+z) and 90 west (-x), as
     * the game's yaw does.
     */
    public double[] stepAlong(float yawDegrees) {
        double yaw = Math.toRadians(yawDegrees);
        return new double[] {-Math.sin(yaw) * step, Math.cos(yaw) * step};
    }
}

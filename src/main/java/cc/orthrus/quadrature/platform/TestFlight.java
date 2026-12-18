package cc.orthrus.quadrature.platform;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.platform.FlightOrder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * A diagnostic for robustness tours, off unless {@code -Dquadrature.test.flight=<ticks>}: a chat line
 * {@code quadrature flight <wait> <seconds> <speed>} ({@link FlightOrder}), which a tour's view sends
 * to the player with {@code tellraw}, flies the client's player straight ahead at a fixed height and
 * heading, one step a client tick, which the client draws between ticks as any motion. Every that many
 * ticks of the flight a frame of the whole screen is saved ({@link ScreenShots}) as
 * {@code screen-flight-<flight>-<tick>.png}. The player is a spectator in a tour, whom the server lets
 * move so; at the flight's end it stands still at the far end, where the tour's capture follows.
 */
public final class TestFlight {

    /** Ticks between the frames a flight saves; 0, the default, is off. */
    static final int EVERY = Integer.getInteger("quadrature.test.flight", 0);
    static final boolean ON = EVERY > 0;

    /** Whether flights are listened for. */
    public static boolean isOn() {
        return ON;
    }

    private FlightOrder order;
    private int tick;
    private int flights;
    private double x;
    private double y;
    private double z;
    private double[] step;

    @SubscribeEvent
    public void chat(ClientChatReceivedEvent event) {
        FlightOrder read = FlightOrder.parse(event.getMessage().getUnformattedText());
        if (read != null) {
            order = read;
            tick = -read.waitTicks;
            step = null;
            Quadrature.LOGGER.info("Test flight {}: {} ticks from now, {} ticks at {} blocks a tick.", flights,
                read.waitTicks, read.flightTicks, read.step);
        }
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        // At the tick's end, after the world's update has set where the player was: the frames until the
        // next tick are drawn between there and the step, as for any motion.
        if (event.phase != TickEvent.Phase.END || order == null) {
            return;
        }
        EntityPlayerSP player = Minecraft.getMinecraft().player;
        if (player == null) {
            order = null;
            return;
        }
        if (tick < 0) {
            tick++;
            return;
        }
        if (step == null) {
            x = player.posX;
            y = player.posY;
            z = player.posZ;
            step = order.stepAlong(player.rotationYaw);
            Quadrature.LOGGER.info(String.format("Test flight %d: from %.1f %.1f %.1f, yaw %.1f", flights, x, y, z,
                player.rotationYaw));
        }
        if (tick >= order.flightTicks) {
            Quadrature.LOGGER.info(String.format("Test flight %d: ended at %.1f %.1f %.1f after %d ticks", flights,
                player.posX, player.posY, player.posZ, tick));
            order = null;
            flights++;
            return;
        }
        tick++;
        x += step[0];
        z += step[1];
        player.motionX = 0;
        player.motionY = 0;
        player.motionZ = 0;
        player.setPosition(x, y, z);
        if (tick % EVERY == 0) {
            ScreenShots.save(String.format("screen-flight-%02d-%04d.png", flights, tick));
        }
    }
}

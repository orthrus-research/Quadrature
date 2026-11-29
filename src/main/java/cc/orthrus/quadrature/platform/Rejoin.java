package cc.orthrus.quadrature.platform;

import cc.orthrus.quadrature.Quadrature;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.net.InetSocketAddress;
import java.net.SocketAddress;

/**
 * A diagnostic for robustness tours, off unless {@code -Dquadrature.test.rejoin=<seconds>}: when the
 * server closes the connection, as a kick does, the client joins the same server again that many
 * seconds after its disconnection screen opens, at most {@code quadrature.test.rejoinTimes} times (1)
 * in a run. A tour leaves and rejoins a world in one client by kicking the player at a view; what the
 * client held of the world is let go in between, and the seconds give that time to show.
 */
public final class Rejoin {

    /** Seconds on the disconnection screen before joining again; 0, the default, is off. */
    public static final int SECONDS = Integer.getInteger("quadrature.test.rejoin", 0);
    private static final int TIMES = Math.max(1, Integer.getInteger("quadrature.test.rejoinTimes", 1));

    private String host;
    private int port;
    private ServerData entry;
    private long shownAt = -1;
    private int joined;

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        NetHandlerPlayClient connection = minecraft.getConnection();
        if (connection != null) {
            // The server joined last, kept while connected, for when it closes the connection.
            SocketAddress address = connection.getNetworkManager().getRemoteAddress();
            if (address instanceof InetSocketAddress) {
                host = ((InetSocketAddress) address).getHostString();
                port = ((InetSocketAddress) address).getPort();
            }
            // The server's entry where the game has one: joined again with it, as from the server list, what
            // is kept per server (distant terrain's tile store) is found again.
            if (minecraft.getCurrentServerData() != null) {
                entry = minecraft.getCurrentServerData();
            }
        }
        if (!(minecraft.currentScreen instanceof GuiDisconnected) || minecraft.world != null) {
            shownAt = -1;
            return;
        }
        if (joined >= TIMES || host == null) {
            return;
        }
        long now = System.nanoTime();
        if (shownAt < 0) {
            shownAt = now;
            Quadrature.LOGGER.info("Rejoin: the server closed the connection; joining {}:{} again in {} s ({} of {}).",
                host, port, SECONDS, joined + 1, TIMES);
            return;
        }
        if (now - shownAt < SECONDS * 1_000_000_000L) {
            return;
        }
        joined++;
        shownAt = -1;
        Quadrature.LOGGER.info("Rejoin: joining {}:{} again.", host, port);
        minecraft.displayGuiScreen(entry != null ? new GuiConnecting(new GuiMainMenu(), minecraft, entry)
            : new GuiConnecting(new GuiMainMenu(), minecraft, host, port));
    }
}

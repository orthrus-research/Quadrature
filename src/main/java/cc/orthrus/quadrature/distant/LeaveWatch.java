package cc.orthrus.quadrature.distant;

import net.minecraft.client.Minecraft;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Tells distant terrain, once a client tick, when no world is open (the world was left for the menu
 * or the server closed the connection) or the open world offers no terrain preview (another
 * dimension). Nothing is drawn then, so nothing else would let its tiles and their memory go before
 * a world with a preview is followed again.
 */
final class LeaveWatch {

    private final Distant distant;

    LeaveWatch(Distant distant) {
        this.distant = distant;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (Minecraft.getMinecraft().world == null) {
            distant.left();
        } else {
            distant.withoutPreview();
        }
    }
}

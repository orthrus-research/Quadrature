package cc.orthrus.quadrature.platform;

import cc.orthrus.quadrature.Quadrature;
import cc.orthrus.quadrature.core.lod.Travel;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Frames of the whole screen as the player sees it, the hand and the interface included, for a tour:
 * off unless {@code -Dquadrature.test.screenShots} lists delays in milliseconds ({@code 12000}). A
 * tour's own captures are taken at the end of the world pass, before the hand; these are taken once
 * the frame is whole, at the end of the render tick. Each time the viewer jumps more than 8 blocks, as
 * a teleport does, a frame is saved at every delay after the jump into the game's screenshots as
 * {@code screen-<jump>-<delay>ms.png}, a name that sorts after the lab's own captures. The first frame
 * of a world counts as jump 0. A flight ({@link TestFlight}) saves its own frames the same way.
 * Nothing is drawn differently.
 */
public final class ScreenShots {

    static final long[] DELAYS = Travel.delays(System.getProperty("quadrature.test.screenShots"));

    /** Whether either kind of frame is asked for. */
    public static boolean on() {
        return DELAYS.length > 0 || TestFlight.ON;
    }

    private double lastX = Double.NaN;
    private double lastY;
    private double lastZ;
    private long jumpedAt;
    private int jump = -1;
    private int next;
    private static String due;

    /** Asks for the frame now being drawn to be saved under that name, once it is whole. Client thread. */
    static void save(String name) {
        due = name;
    }

    @SubscribeEvent
    public void rendered(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        Entity viewer = minecraft.getRenderViewEntity();
        if (viewer == null || minecraft.world == null) {
            lastX = Double.NaN;
            return;
        }
        if (DELAYS.length > 0) {
            long now = System.nanoTime();
            if (Double.isNaN(lastX) || Travel.jumped(lastX, lastY, lastZ, viewer.posX, viewer.posY, viewer.posZ)) {
                jump++;
                jumpedAt = now;
                next = 0;
            }
            lastX = viewer.posX;
            lastY = viewer.posY;
            lastZ = viewer.posZ;
            if (next < DELAYS.length && (now - jumpedAt) / 1_000_000L >= DELAYS[next]) {
                due = String.format("screen-%02d-%05dms.png", jump, DELAYS[next]);
                next++;
            }
        }
        if (due != null) {
            String name = due;
            due = null;
            // At the end of the render tick the game's framebuffer holds the whole frame, interface included.
            ScreenShotHelper.saveScreenshot(minecraft.gameDir, name, minecraft.displayWidth, minecraft.displayHeight,
                minecraft.getFramebuffer());
            Quadrature.LOGGER.info(String.format("Screen frame: %s at %.1f %.1f %.1f", name, viewer.posX, viewer.posY,
                viewer.posZ));
        }
    }
}

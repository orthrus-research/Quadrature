package cc.orthrus.quadrature.distant;

import cc.orthrus.quadrature.Quadrature;

import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * A measurement's switch, listened for only when tiles carry their clusters' boxes
 * ({@code quadrature.distant.technique} other than {@code vertex}): a chat line
 * {@code quadrature technique <vertex|mesh|alternate> [facing|all]}, which a tour's view sends with {@code tellraw},
 * sets how the next frames draw the opaque and leaf layers, and whether the mesh technique skips clusters that face
 * away ({@code facing}) or culls by the view alone ({@code all}). So one session can capture the same views drawn
 * each way (DISTANT 31).
 */
public final class TechniqueOrder {

    private static final String PREFIX = "quadrature technique ";

    /** Whether the switch is listened for. */
    public static boolean wanted() {
        return DistantSettings.CLUSTERS;
    }

    @SubscribeEvent
    public void chat(ClientChatReceivedEvent event) {
        String text = event.getMessage().getUnformattedText().trim();
        if (!text.startsWith(PREFIX)) {
            return;
        }
        String[] words = text.substring(PREFIX.length()).trim().split("\\s+");
        if (words.length == 0 || !(words[0].equals("vertex") || words[0].equals("mesh") || words[0].equals("alternate"))) {
            Quadrature.LOGGER.warn("Distant terrain: technique line not understood: {}", text);
            return;
        }
        DistantSettings.chosen = DistantSettings.technique(words[0]);
        if (words.length > 1) {
            DistantSettings.facing = !"all".equals(words[1]);
        }
        Quadrature.LOGGER.info("Distant terrain: technique {} from now, the mesh technique {}", words[0],
            DistantSettings.facing ? "skipping clusters that face away" : "culling by the view alone");
    }
}

package cc.orthrus.quadrature;

import cc.orthrus.quadrature.core.platform.Capability;
import cc.orthrus.quadrature.core.platform.GateFailure;
import cc.orthrus.quadrature.core.platform.PlatformGate;
import cc.orthrus.quadrature.core.platform.DriverFloor;
import cc.orthrus.quadrature.core.platform.PlatformRequirements;
import cc.orthrus.quadrature.dev.DevSession;
import cc.orthrus.quadrature.platform.ForeignRenderers;
import cc.orthrus.quadrature.platform.LoadingStopException;
import cc.orthrus.quadrature.platform.PlatformGateHandler;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.EnumSet;
import java.util.List;

/** Mod entry point. Client only: a dedicated server never loads it. */
@Mod(modid = Quadrature.MOD_ID, name = "Quadrature", version = QuadratureBuild.VERSION,
    acceptedMinecraftVersions = "[1.12.2]",
    dependencies = "required-after:cleanroom@[" + QuadratureBuild.CLEANROOM + "];after:orthlib",
    clientSideOnly = true, acceptableRemoteVersions = "*")
public final class Quadrature {
    public static final String MOD_ID = "quadrature";
    public static final Logger LOGGER = LogManager.getLogger("Quadrature");

    /**
     * Raises the GPU memory floor for a test run, so the stop screen can be exercised on a supported
     * card. A value below the built-in floor is ignored: the property can only make the gate stricter.
     */
    private static final String TEST_MEMORY_FLOOR = "quadrature.test.minimumGpuMemoryMiB";

    /**
     * A class only Cubature's integration with the game's chunk system ships, the region cache its render chunks read a
     * cubic world through; looked for as a resource, so nothing is loaded.
     */
    private static final String CUBATURE_GAME_CHUNKS = "io/github/opencubicchunks/cubicchunks/core/client/RenderCubeCache.class";

    /**
     * Raise the driver floor and the branch below which the gate warns, for a test run, so the stop screen and
     * the warning can be exercised on a current driver. Like the memory floor, they can only make the gate stricter.
     */
    private static final String TEST_DRIVER_FLOOR = "quadrature.test.driverFloorBranch";
    private static final String TEST_DRIVER_WARNING = "quadrature.test.driverWarnBelowBranch";

    /** The supported platform, from graphics.json through the generated build constants. */
    static final PlatformRequirements REQUIREMENTS = new PlatformRequirements(
        EnumSet.allOf(Capability.class), List.of(QuadratureBuild.GRAPHICS_VENDOR),
        Math.max(QuadratureBuild.MINIMUM_GPU_MEMORY_MIB, Long.getLong(TEST_MEMORY_FLOOR, 0L)),
        List.of(new DriverFloor(QuadratureBuild.GRAPHICS_VENDOR,
            Math.max(QuadratureBuild.DRIVER_FLOOR_BRANCH, Integer.getInteger(TEST_DRIVER_FLOOR, 0)),
            Math.max(QuadratureBuild.DRIVER_WARN_BELOW_BRANCH, Integer.getInteger(TEST_DRIVER_WARNING, 0)),
            List.of(QuadratureBuild.DRIVER_KNOWN_BAD))));

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        // Cubature installs its cube source while it initializes, which is over by now.
        if (cc.orthrus.quadrature.terrain.TerrainHook.requested()) {
            // Loading stopped in preInit where Cubature is missing.
            cc.orthrus.quadrature.terrain.TerrainHook.start();
        }
    }

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        // Other renderers are known before any graphics call: stop here, while Forge can still show why.
        ClassLoader loader = Quadrature.class.getClassLoader();
        List<GateFailure> foreign = PlatformGate.foreignRenderers(ForeignRenderers.KNOWN,
            Loader::isModLoaded, resource -> loader.getResource(resource) != null);
        GateFailure kirino = kirinoGraphics();
        if (kirino != null) {
            foreign = new java.util.ArrayList<>(foreign);
            foreign.add(kirino);
        }
        GateFailure distantHorizons = distantHorizons();
        if (distantHorizons != null) {
            foreign = new java.util.ArrayList<>(foreign);
            foreign.add(distantHorizons);
        }
        if (cc.orthrus.quadrature.terrain.TerrainHook.requested() && !Loader.isModLoaded("cubicchunks")) {
            // Own terrain draws cubic worlds from Cubature's cube source; without it there is nothing to draw from.
            foreign = new java.util.ArrayList<>(foreign);
            foreign.add(new GateFailure("Cubature is not installed.",
                "Quadrature draws cubic worlds, from Cubature.",
                "Install Cubature, or start the game with -Dquadrature.terrain=game to leave terrain to the game."));
        }
        boolean gameDrawsCubes = !cc.orthrus.quadrature.terrain.TerrainHook.requested()
            || cc.orthrus.quadrature.terrain.GameChunks.KEEP;
        if (gameDrawsCubes && Loader.isModLoaded("cubicchunks") && loader.getResource(CUBATURE_GAME_CHUNKS) == null) {
            // The game's chunk system draws a cubic world only through Cubature's integration with it, which builds of
            // Cubature since that system was taken over no longer carry: kept as a reference build for game-drawn runs.
            foreign = new java.util.ArrayList<>(foreign);
            foreign.add(new GateFailure("This Cubature does not let the game's chunk system draw cubic worlds.",
                "-Dquadrature.terrain=game and -Dquadrature.terrain.gameChunks=keep need a Cubature that does: its reference build.",
                "Install Cubature's reference build for a game-drawn run, or start the game without those options."));
        }
        if (!foreign.isEmpty()) {
            foreign.forEach(failure -> LOGGER.fatal("Stopping: {} {}", failure.found(), failure.required()));
            throw new LoadingStopException(foreign);
        }
        warnIfCoreProfileRequested();
        if (cc.orthrus.quadrature.terrain.TerrainHook.requested()) {
            // The block atlas is first stitched between here and postInit.
            MinecraftForge.EVENT_BUS.register(new cc.orthrus.quadrature.terrain.ConnectedAtlas());
        }
        // The graphics context belongs to the loading screen until loading ends; it is read at the first screen.
        // Quadrature provides OrthLib's render interface where OrthLib is installed (D25): registered here, after
        // OrthLib's own loading, so that another provider, another renderer, stops loading while Forge can show why.
        // Its answers hold only inside the scopes own terrain opens as it meshes; OrthLib's absence answers stand
        // everywhere else.
        cc.orthrus.quadrature.modinterface.ModInterfaces.start();
        MinecraftForge.EVENT_BUS.register(new PlatformGateHandler(REQUIREMENTS));
        LOGGER.info("No other renderer found; the graphics context is checked when the first screen opens.");
        DevSession session = DevSession.fromProperties();
        if (session != null) {
            MinecraftForge.EVENT_BUS.register(session);
        }
        if (cc.orthrus.quadrature.dev.PickingCheck.ON) {
            MinecraftForge.EVENT_BUS.register(new cc.orthrus.quadrature.dev.PickingCheck());
        }
        // Diagnostics for robustness tours, each off unless its property is set.
        if (cc.orthrus.quadrature.platform.Rejoin.SECONDS > 0) {
            MinecraftForge.EVENT_BUS.register(new cc.orthrus.quadrature.platform.Rejoin());
        }
        if (cc.orthrus.quadrature.platform.ScreenShots.on()) {
            MinecraftForge.EVENT_BUS.register(new cc.orthrus.quadrature.platform.ScreenShots());
        }
        if (cc.orthrus.quadrature.distant.TechniqueOrder.wanted()) {
            MinecraftForge.EVENT_BUS.register(new cc.orthrus.quadrature.distant.TechniqueOrder());
        }
        if (cc.orthrus.quadrature.platform.TestFlight.isOn()) {
            MinecraftForge.EVENT_BUS.register(new cc.orthrus.quadrature.platform.TestFlight());
        }
    }

    /**
     * Distant Horizons draws the distance with an OpenGL renderer of its own, which is another renderer in the frame:
     * refused, as the others are (D29). Quadrature draws distant terrain itself (D4).
     */
    private static GateFailure distantHorizons() {
        if (!Loader.isModLoaded("distanthorizons")) {
            return null;
        }
        return new GateFailure("Distant Horizons is installed.",
            "Quadrature replaces the game's renderer, distant terrain included, and does not run beside another one.",
            "Remove Distant Horizons and start the game with "
                + "-Dquadrature.distant=own for Quadrature's own distant terrain, or remove Quadrature to use "
                + "Distant Horizons.");
    }

    /**
     * Kirino, Cleanroom's rendering engine, replaces the game's world render when it is enabled with its
     * render delegate on. That is another renderer. Both settings are plain configuration, readable
     * before any graphics call; Cleanroom's API is not stable, so a missing class is not an error.
     */
    private static GateFailure kirinoGraphics() {
        try {
            if (com.cleanroommc.kirino.config.KirinoConfig.NEEDS_RESTART.enable
                    && com.cleanroommc.kirino.config.KirinoConfig.NEEDS_RESTART.enableRenderDelegate) {
                return new GateFailure(
                    "Kirino's render delegate is on (config/kirino_engine.cfg: enable and enableRenderDelegate).",
                    "Quadrature replaces the game's renderer and does not run beside another one.",
                    "Set enableRenderDelegate to false to use Quadrature, or remove Quadrature to use Kirino's "
                        + "renderer.");
            }
        } catch (LinkageError e) {
            LOGGER.debug("Kirino's configuration could not be read.", e);
        }
        return null;
    }

    /**
     * On a core profile the game itself aborts during startup, before any screen can be shown, so the
     * log is the only place to say why. Cleanroom's setting is read defensively: its API is not stable.
     */
    private static void warnIfCoreProfileRequested() {
        try {
            if (!net.minecraftforge.common.ForgeEarlyConfig.OPENGL_COMPAT_PROFILE) {
                LOGGER.fatal("Cleanroom's OpenGL compatibility profile setting is off. Minecraft cannot start on a "
                    + "core profile and Quadrature requires the compatibility profile. Set OPENGL_COMPAT_PROFILE "
                    + "to true in config/forge_early.cfg.");
            }
        } catch (LinkageError e) {
            LOGGER.debug("Cleanroom's OpenGL profile setting could not be read.", e);
        }
    }
}

package cc.orthrus.quadrature.orthlib;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.PositionLayers;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.DeclaredLayer;
import dev.orthlib.api.render.GameLayer;
import dev.orthlib.api.render.LayerDefinition;
import dev.orthlib.api.render.LayerRole;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RenderRegistry;
import dev.orthlib.minecraft.appearance.LayerSet;
import dev.orthlib.minecraft.appearance.LayersByPosition;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

/** OrthLib's blocks that narrow their layers by position, in Quadrature's terms. */
class OrthLibPositionLayersTest {

    private final RenderRegistry<IBlockState, Object> registry = new RenderRegistry<>(() -> {
    });

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Removes the translucent layer and the second declared one, and keeps what it was handed. */
    private static final class Narrowing extends Block implements LayersByPosition {
        private DeclaredLayer<?> second;
        private final List<Object> given = new ArrayList<>();
        private boolean sawFirst;

        Narrowing() {
            super(Material.ROCK);
        }

        @Override
        public void narrowLayers(IBlockAccess world, BlockPos pos, IBlockState state, LayerSet layers) {
            given.add(pos);
            given.add(state);
            sawFirst = layers.has(BlockRenderLayer.SOLID);
            layers.remove(BlockRenderLayer.TRANSLUCENT);
            layers.remove(second);
        }
    }

    private ModInterface.DeclaredLayer declare(String path) {
        LayerDefinition definition = new LayerDefinition(new RenderKey("test:" + path), LayerRole.PLAIN, GameLayer.CUTOUT, null);
        DeclaredLayer<IBlockState> handle =
            ((Admission.Admitted<DeclaredLayer<IBlockState>>) registry.declare(definition, state -> true)).handle();
        return new ModInterface.DeclaredLayer(handle, "test:" + path, false, BlockRenderLayer.CUTOUT, -1, state -> true);
    }

    @Test
    void aBlockIsAskedWithTheGamesLayersByOrdinalAndTheDeclaredOnesInTheirOrder() {
        PositionLayers layers = new OrthLibPositionLayers();
        Narrowing block = new Narrowing();
        assertTrue(layers.narrows(block));
        assertFalse(layers.narrows(Blocks.STONE));

        List<ModInterface.DeclaredLayer> declared = List.of(declare("first"), declare("second"));
        block.second = (DeclaredLayer<?>) declared.get(1).handle();
        PositionLayers.Asker asker = layers.asker(declared);
        long solid = 1L << BlockRenderLayer.SOLID.ordinal();
        long translucent = 1L << BlockRenderLayer.TRANSLUCENT.ordinal();
        long first = 1L << 32;
        long second = 1L << 33;
        BlockPos pos = new BlockPos(1, 2, 3);
        assertEquals(solid | first, asker.narrowed(null, pos, block.getDefaultState(), solid | translucent | first | second));
        assertEquals(List.of(pos, block.getDefaultState()), block.given);
        assertTrue(block.sawFirst);
        // What was removed for one is there again for the next.
        assertEquals(solid, asker.narrowed(null, pos, block.getDefaultState(), solid | translucent));
        assertEquals(translucent, asker.narrowed(null, pos, Blocks.STONE.getDefaultState(), translucent));
    }

    /** An OrthLib of interface version 1.2 as it was before it had these blocks. */
    private static final class BeforeThem extends ClassLoader {

        BeforeThem() {
            super(OrthLibPositionLayersTest.class.getClassLoader());
        }

        @Override
        public URL getResource(String name) {
            return name.endsWith("/LayersByPosition.class") ? null : super.getResource(name);
        }

        /** The bridge's own classes are defined here, so that what they ask of their loader is asked of this one. */
        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("cc.orthrus.quadrature.orthlib.")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) {
                        throw new ClassNotFoundException(name);
                    }
                    byte[] bytes = in.readAllBytes();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        }
    }

    /** Runs this with a client that was never started, whose thread is this one, as OrthLib asks of a provider. */
    private static <T> T onTheClientThread(Callable<T> work) throws Exception {
        Field instance = Minecraft.class.getDeclaredField("instance");
        instance.setAccessible(true);
        Field unsafe = Unsafe.class.getDeclaredField("theUnsafe");
        unsafe.setAccessible(true);
        Object client = ((Unsafe) unsafe.get(null)).allocateInstance(Minecraft.class);
        Field thread = Minecraft.class.getDeclaredField("thread");
        thread.setAccessible(true);
        thread.set(client, Thread.currentThread());
        Object before = instance.get(null);
        instance.set(null, client);
        try {
            return work.call();
        } finally {
            instance.set(null, before);
        }
    }

    /** The only test that registers a provider: OrthLib holds one for the run. */
    @Test
    void theBridgeStartsWithoutThemWhereOrthLibHasOnlyTheConnections() throws Exception {
        Class<?> bridge = new BeforeThem().loadClass(OrthLibBridge.class.getName());
        assertNotSame(OrthLibBridge.class, bridge);
        ModInterface started = onTheClientThread(() -> (ModInterface) bridge.getMethod("start").invoke(null));
        assertSame(PositionLayers.NONE, started.positionLayers());
        assertNotSame(Connections.NONE, started.connections());
    }

    @Test
    void theTypeIsLookedForOnItsOwn() {
        assertTrue(OrthLibBridge.narrows(OrthLibPositionLayersTest.class.getClassLoader()));
        assertFalse(OrthLibBridge.narrows(new BeforeThem()));
        assertTrue(OrthLibBridge.connects(new BeforeThem()));
    }
}

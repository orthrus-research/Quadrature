package cc.orthrus.quadrature.orthlib;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.PositionLayers;

import dev.orthlib.api.render.Admission;
import dev.orthlib.api.render.DeclaredRule;
import dev.orthlib.api.render.RenderCapability;
import dev.orthlib.api.render.RenderKey;
import dev.orthlib.api.render.RuleRegistry;
import dev.orthlib.client.render.ConnectionRule;
import dev.orthlib.minecraft.appearance.BlockAppearance;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

import org.junit.jupiter.api.Test;

/** OrthLib's rules in Quadrature's terms, and what the bridge does where the OrthLib installed is older. */
class OrthLibConnectionsTest {

    @Test
    void theRulesFollowTheRegistrysGenerationAndANameNoKeyAllowsIsNotTaken() {
        RuleRegistry<ConnectionRule> registry = new RuleRegistry<>(() -> {
        });
        Connections connections = new OrthLibConnections(registry::snapshot);
        Connections.Rules before = connections.rules();
        assertEquals(0, before.generation());
        assertNull(before.get("mymod:wires"));

        DeclaredRule<ConnectionRule> declared = ((Admission.Admitted<DeclaredRule<ConnectionRule>>) registry
            .declare(new RenderKey("mymod:wires"), (world, pos, state, other, otherState, face) -> true)).handle();
        Connections.Rules after = connections.rules();
        assertEquals(1, after.generation());
        assertNotNull(after.get("mymod:wires"));
        assertTrue(after.get("mymod:wires").joins(null, null, null, null, null, null));
        assertSame(after, connections.rules());
        assertNull(before.get("mymod:wires"), "a build keeps the rules it began with");

        declared.close();
        assertEquals(2, connections.rules().generation());
        assertNull(connections.rules().get("mymod:wires"));

        assertTrue(connections.takes("mymod:wires"));
        assertFalse(connections.takes("wires"));
        assertFalse(connections.takes("MyMod:wires"));
    }

    @Test
    void aRuleIsAskedWithWhatQuadratureGivesInTheSameOrder() {
        Bootstrap.register();
        List<Object> given = new ArrayList<>();
        RuleRegistry<ConnectionRule> registry = new RuleRegistry<>(() -> {
        });
        registry.declare(new RenderKey("mymod:wires"), (world, pos, state, other, otherState, face) ->
            Collections.addAll(given, world, pos, state, other, otherState, face));
        List<Object> asked = List.of(world(), new BlockPos(1, 2, 3), Blocks.STONE.getDefaultState(),
            new BlockPos(2, 2, 3), Blocks.DIRT.getDefaultState(), EnumFacing.UP);
        new OrthLibConnections(registry::snapshot).rules().get("mymod:wires").joins((IBlockAccess) asked.get(0),
            (BlockPos) asked.get(1), (IBlockState) asked.get(2), (BlockPos) asked.get(3), (IBlockState) asked.get(4),
            (EnumFacing) asked.get(5));
        assertEquals(asked, given);
    }

    /** Shows stone, and keeps what it was asked with. */
    private static final class Facade extends Block implements BlockAppearance {
        final List<Object> given = new ArrayList<>();

        Facade() {
            super(Material.ROCK);
        }

        @Override
        public IBlockState appearance(IBlockAccess world, BlockPos pos, IBlockState state, EnumFacing face,
            BlockPos queryPos, IBlockState queryState) {
            Collections.addAll(given, world, pos, state, face, queryPos, queryState);
            return Blocks.STONE.getDefaultState();
        }
    }

    @Test
    void aBlockWithAnAppearanceIsAskedForIt() {
        Bootstrap.register();
        Facade facade = new Facade();
        Connections connections = new OrthLibConnections(null);
        assertTrue(connections.appears(facade));
        assertFalse(connections.appears(Blocks.STONE));
        List<Object> asked = List.of(world(), new BlockPos(1, 2, 3), facade.getDefaultState(), EnumFacing.UP,
            new BlockPos(2, 2, 3), Blocks.DIRT.getDefaultState());
        assertSame(Blocks.STONE.getDefaultState(), connections.shown((IBlockAccess) asked.get(0),
            (BlockPos) asked.get(1), (IBlockState) asked.get(2), (EnumFacing) asked.get(3), (BlockPos) asked.get(4),
            (IBlockState) asked.get(5)));
        assertEquals(asked, facade.given);
    }

    /** A world of which nothing is read. */
    private static IBlockAccess world() {
        return (IBlockAccess) Proxy.newProxyInstance(IBlockAccess.class.getClassLoader(),
            new Class<?>[] {IBlockAccess.class}, (proxy, method, arguments) -> switch (method.getName()) {
                case "equals" -> proxy == arguments[0];
                case "hashCode" -> System.identityHashCode(proxy);
                default -> throw new UnsupportedOperationException(method.getName());
            });
    }

    @Test
    void theTypesOfVersionOnePointTwoAreLookedFor() {
        assertTrue(OrthLibBridge.connects(OrthLibConnectionsTest.class.getClassLoader()));
        assertFalse(OrthLibBridge.connects(new Older()));
    }

    @Test
    void theCapabilityIsStated() {
        assertTrue(OrthLibConnections.info().capabilities().contains(RenderCapability.CONNECTED_TEXTURES));
        assertEquals(2, OrthLibConnections.info().version().minor());
    }

    /** The bridge's classes, defined anew by a loader that has nothing interface version 1.2 added. */
    private static final class Older extends ClassLoader {

        Older() {
            super(OrthLibConnectionsTest.class.getClassLoader());
        }

        @Override
        public URL getResource(String name) {
            return name.startsWith("dev/orthlib/minecraft/appearance/") ? null : super.getResource(name);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("dev.orthlib.minecraft.appearance.") || name.startsWith("dev.orthlib.client.render.ConnectionRule")
                || name.startsWith("dev.orthlib.api.render.RuleSnapshot") || name.startsWith("dev.orthlib.api.render.DeclaredRule")) {
                throw new ClassNotFoundException(name);
            }
            if (!name.startsWith("cc.orthrus.quadrature.orthlib.")) {
                return super.loadClass(name, resolve);
            }
            Class<?> loaded = findLoadedClass(name);
            if (loaded != null) {
                return loaded;
            }
            try (InputStream in = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new ClassNotFoundException(name, e);
            }
        }
    }

    @Test
    void anOrthLibFromBeforeRulesIsAskedNothingItDoesNotHave() throws ReflectiveOperationException {
        Class<?> bridge = new Older().loadClass("cc.orthrus.quadrature.orthlib.OrthLibBridge");
        Method info = bridge.getDeclaredMethod("withoutConnections");
        info.setAccessible(true);
        assertNotNull(info.invoke(null));
        Constructor<?> constructor = bridge.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        Object older = constructor.newInstance(null, false, false);
        assertSame(Connections.NONE, bridge.getMethod("connections").invoke(older));
        assertSame(PositionLayers.NONE, bridge.getMethod("positionLayers").invoke(older));
    }
}

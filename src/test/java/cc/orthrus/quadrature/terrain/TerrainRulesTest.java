package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.terrain.CubeKey;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import io.github.opencubicchunks.cubicchunks.api.client.ICubeSource;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

/**
 * What terrain does when the connection rules change. The terrain here was never constructed: it holds only what these
 * two steps touch.
 */
class TerrainRulesTest {

    private static final long KEY = CubeKey.of(1, 2, 3);

    private final Long2LongOpenHashMap readsOf = new Long2LongOpenHashMap();
    private final LongLinkedOpenHashSet dirty = new LongLinkedOpenHashSet();
    private final LongOpenHashSet settled = new LongOpenHashSet();
    private Terrain terrain;
    private Object interfaceBefore;
    private long generation;

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static <T> T proxy(Class<T> type, java.lang.reflect.InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }

    @BeforeEach
    void aTerrainWithOneCubeBuilt() throws Exception {
        Field unsafe = field(Unsafe.class, "theUnsafe");
        terrain = (Terrain) ((Unsafe) unsafe.get(null)).allocateInstance(Terrain.class);
        readsOf.defaultReturnValue(-1L);
        readsOf.put(KEY, 5);
        settled.add(KEY);
        ICubeSource source = proxy(ICubeSource.class, (proxy, method, arguments) -> {
            assertEquals("forEachLoaded", method.getName());
            Object visitor = arguments[0];
            Method visit = method.getParameterTypes()[0].getMethods()[0];
            visit.setAccessible(true);
            visit.invoke(visitor, 1, 2, 3);
            return null;
        });
        for (Map.Entry<String, Object> set : Map.of("source", source, "attached", true,
            "atlas", new AtlasGeneration(new ConnectedTable(Map.of())), "readsOf", readsOf,
            "readsForgotten", new Long2LongOpenHashMap(), "dirty", dirty, "settled", settled).entrySet()) {
            field(Terrain.class, set.getKey()).set(terrain, set.getValue());
        }
        Connections connections = proxy(Connections.class, (proxy, method, arguments) -> new Connections.Rules() {
            private final long at = generation;

            @Override
            public long generation() {
                return at;
            }

            @Override
            public Connections.Rule get(String name) {
                return null;
            }
        });
        Field current = field(ModInterfaces.class, "current");
        interfaceBefore = current.get(null);
        current.set(null, proxy(ModInterface.class, (proxy, method, arguments) -> connections));
    }

    @AfterEach
    void theInterfaceAsBefore() throws Exception {
        field(ModInterfaces.class, "current").set(null, interfaceBefore);
    }

    private void followRules() throws Exception {
        Method follow = Terrain.class.getDeclaredMethod("followRules");
        follow.setAccessible(true);
        follow.invoke(terrain);
    }

    private long keptAfterBuildBy(long rules) throws Exception {
        Method keep = Terrain.class.getDeclaredMethod("keepReads", long.class, BuiltCube.class);
        keep.setAccessible(true);
        keep.invoke(terrain, KEY, new BuiltCube(1, 2, 3, 1, false, false, (short) 0, 0, null, null, null, null, null,
            null, null, null, null, null, 0, 7, rules));
        return readsOf.get(KEY);
    }

    @Test
    void loadedCubesAreBuiltAgainWhenTheRulesChangeAndNotOtherwise() throws Exception {
        followRules();
        assertTrue(dirty.isEmpty());
        assertEquals(5, readsOf.get(KEY));
        generation = 1;
        followRules();
        assertTrue(dirty.contains(KEY));
        assertFalse(settled.contains(KEY));
        assertEquals(-1, readsOf.get(KEY));
        dirty.clear();
        followRules();
        assertTrue(dirty.isEmpty());
    }

    /** A build still running when the rules changed finishes after: its reads are not to be trusted. */
    @Test
    void theReadsOfABuildByOtherRulesAreNotKept() throws Exception {
        generation = 2;
        followRules();
        assertEquals(-1, keptAfterBuildBy(1));
        assertEquals(7, keptAfterBuildBy(2));
        assertEquals(-1, keptAfterBuildBy(1), "what was known before is dropped too");
        assertEquals(7, keptAfterBuildBy(BuiltCube.NO_RULES));
    }
}

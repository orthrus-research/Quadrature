package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cc.orthrus.quadrature.core.terrain.CubeKey;
import cc.orthrus.quadrature.core.terrain.CubeList;
import cc.orthrus.quadrature.core.terrain.CubeMatrix;
import cc.orthrus.quadrature.core.terrain.CubeSlots;
import cc.orthrus.quadrature.core.terrain.DrawCommands;
import cc.orthrus.quadrature.core.view.View;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sun.misc.Unsafe;

/**
 * Both ways of writing a frame's draw records hand each cube's overhang to its record, where culling on the GPU reads
 * it. The terrain is never constructed: it holds only what the two read of it.
 */
class TerrainOverhangRecordTest {

    @ParameterizedTest
    @ValueSource(strings = {"command", "commandFaces"})
    void aRecordCarriesItsCubesOverhang(String writer) throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Terrain terrain = (Terrain) ((Unsafe) unsafeField.get(null)).allocateInstance(Terrain.class);
        long past = CubeKey.of(1, 2, 3);
        long within = CubeKey.of(2, 2, 3);
        CubeSlots slots = new CubeSlots();
        CubeList.Keys seen = new CubeList.Keys();
        for (long key : new long[] {past, within}) {
            slots.set(slots.acquire(key), 0, 0, 0, 0, 0, 0, 0, 0);
            seen.add(key);
        }
        Long2ByteOpenHashMap overhangs = new Long2ByteOpenHashMap();
        overhangs.put(past, (byte) 8);
        set(terrain, "overhangs", overhangs);
        set(terrain, "matrix", new float[CubeMatrix.LENGTH]);
        boolean faces = writer.equals("commandFaces");
        set(terrain, faces ? "faceSlots" : "slots", slots);
        set(terrain, faces ? "faceArena" : "arena", new TerrainArena());

        DrawCommands list = new DrawCommands();
        Method method = faces
            ? Terrain.class.getDeclaredMethod(writer, DrawCommands.class, CubeList.class, View.class)
            : Terrain.class.getDeclaredMethod(writer, DrawCommands.class, CubeList.class, View.class, boolean.class);
        method.setAccessible(true);
        method.invoke(terrain, faces ? new Object[] {list, seen, new View()} : new Object[] {list, seen, new View(), false});

        assertEquals(2, list.recordCount());
        assertEquals(0.5f, list.records().getFloat(DrawCommands.PAST_AT));
        assertEquals(0, list.records().getFloat(DrawCommands.RECORD_BYTES + DrawCommands.PAST_AT));
    }

    private static void set(Terrain terrain, String name, Object value) throws ReflectiveOperationException {
        Field field = Terrain.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(terrain, value);
    }
}

package cc.orthrus.quadrature.distant;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.FarPicture;
import cc.orthrus.quadrature.core.connected.Pixels;
import cc.orthrus.quadrature.core.lod.MaterialTable;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterface;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import cc.orthrus.quadrature.terrain.FarPictures;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** How distant terrain's materials take up connected textures. */
class DistantMaterialsTest {

    private static final int CLEAR = 0x00000000;

    private static Field current;
    private Object before;
    private long generation;

    @BeforeAll
    static void registerTheGamesBlocks() throws ReflectiveOperationException {
        Bootstrap.register();
        current = ModInterfaces.class.getDeclaredField("current");
        current.setAccessible(true);
    }

    @BeforeEach
    void modsWithRules() throws ReflectiveOperationException {
        before = current.get(null);
        Connections connections = new Connections() {
            @Override
            public Rules rules() {
                return new Rules() {
                    @Override
                    public long generation() {
                        return generation;
                    }

                    @Override
                    public Rule get(String name) {
                        return null;
                    }
                };
            }
        };
        current.set(null, Proxy.newProxyInstance(ModInterface.class.getClassLoader(),
            new Class<?>[] {ModInterface.class}, (proxy, method, arguments) -> connections));
    }

    @AfterEach
    void leaveNothing() throws ReflectiveOperationException {
        current.set(null, before);
        FarPictures.clear();
    }

    @Test
    void everyMaterialTakesAnotherTurnAfterARuleIsDeclaredOrClosed() {
        DistantMaterials materials = new DistantMaterials();
        assertTrue(materials.follow());
        assertFalse(materials.follow());
        generation++;
        assertTrue(materials.follow());
        assertFalse(materials.follow());
        FarPictures.clear();
        assertTrue(materials.follow(), "a new stitching");
    }

    /** A joined picture, green in half its texels, whose color from afar is one only it could give. */
    private static FarPicture joined() {
        int[] pixels = {0xFF00C000, CLEAR, 0xFF00C000, CLEAR};
        return new FarPicture(new Pixels(2, 2, pixels), 0x123456);
    }

    @Test
    void aBlockIsColoredByItsJoinedPicture() {
        FarPicture far = joined();
        DistantMaterials.Shown shown = DistantMaterials.shown(Blocks.STONE.getDefaultState(), FarPictures.publish(far));
        assertArrayEquals(far.stored().data(), shown.picture().pixels());
        assertEquals(MaterialTable.average(far.stored().data()), shown.color());
        assertEquals(MaterialTable.FULL_COVER, shown.cover());
    }

    @Test
    void leavesTakeTheirColorFromAfarAndTheirCoverFromThePicture() {
        FarPicture far = joined();
        DistantMaterials.Shown shown = DistantMaterials.shown(Blocks.LEAVES.getDefaultState(), FarPictures.publish(far));
        assertArrayEquals(far.stored().data(), shown.picture().pixels());
        assertEquals(0x123456, shown.color());
        assertEquals(MaterialTable.cover(far.stored().data()), shown.cover());
    }
}

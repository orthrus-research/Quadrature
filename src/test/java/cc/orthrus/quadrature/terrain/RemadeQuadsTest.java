package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cc.orthrus.quadrature.core.connected.TileCases;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;
import org.junit.jupiter.api.Test;

/** That a quad made anew finds the face of the equal one before it, and no quad finds another's. */
class RemadeQuadsTest {

    private final TextureAtlasSprite plain = new ConnectedQuads.Sprite("plain", 0, 0);
    private final ConnectedTexture texture = ConnectedQuads.texture(ConnectedQuads.entry());
    /** Keeps no face of its own, so a face given twice was found among the remade ones. */
    private final RemadeQuads remade = new RemadeQuads(new JoinedQuads(0, 0));

    /** An item's format with a lightmap, as full brightness is commonly given; made anew each time. */
    static VertexFormat lit() {
        return new VertexFormat(DefaultVertexFormats.ITEM).addElement(DefaultVertexFormats.TEX_2S);
    }

    /** The unpacked quad holding what a packed one does, with a value for the lightmap where the format has one. */
    static UnpackedBakedQuad unpacked(BakedQuad quad, VertexFormat format, float light) {
        UnpackedBakedQuad.Builder builder = new UnpackedBakedQuad.Builder(format);
        quad.pipe(new IVertexConsumer() {
            @Override
            public VertexFormat getVertexFormat() {
                return format;
            }

            @Override
            public void put(int element, float... data) {
                if (element >= DefaultVertexFormats.ITEM.getElementCount()) {
                    builder.put(element, light, light);
                } else {
                    builder.put(element, data);
                }
            }

            @Override
            public void setQuadTint(int tint) {
                builder.setQuadTint(tint);
            }

            @Override
            public void setQuadOrientation(EnumFacing orientation) {
                builder.setQuadOrientation(orientation);
            }

            @Override
            public void setApplyDiffuseLighting(boolean diffuse) {
                builder.setApplyDiffuseLighting(diffuse);
            }

            @Override
            public void setTexture(TextureAtlasSprite sprite) {
                builder.setTexture(sprite);
            }
        });
        return builder.build();
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, int tint, EnumFacing side, boolean shaded, float[]... corners) {
        return new BakedQuad(ConnectedQuads.vertices(sprite, corners), tint, side, sprite, shaded,
            DefaultVertexFormats.ITEM);
    }

    private BakedQuad south() {
        return quad(plain, 3, EnumFacing.SOUTH, true, ConnectedQuads.SOUTH);
    }

    @Test
    void aQuadMadeAnewFindsTheFaceOfTheOneBefore() {
        JoinedQuads.Face face = remade.face(unpacked(south(), lit(), 0.007f), texture);
        assertNotNull(face);
        assertSame(face, remade.face(unpacked(south(), lit(), 0.007f), texture));
    }

    @Test
    void itsTilesAreThoseOfTheFaceAskedForDirectly() {
        JoinedQuads quads = new JoinedQuads(8, 1000);
        for (int round = 0; round < 2; round++) {
            JoinedQuads.Face found = remade.face(unpacked(south(), lit(), 0.007f), texture);
            JoinedQuads.Face asked = quads.face(unpacked(south(), lit(), 0.007f), texture);
            assertEquals(asked.frame, found.frame);
            for (int tile = 0; tile < TileCases.COUNT; tile++) {
                BakedQuad expected = asked.tile(0, tile);
                BakedQuad joined = found.tile(0, tile);
                assertArrayEquals(expected.getVertexData(), joined.getVertexData());
                assertSame(expected.getSprite(), joined.getSprite());
                assertEquals(expected.getTintIndex(), joined.getTintIndex());
                assertEquals(expected.getFormat(), joined.getFormat());
            }
        }
    }

    /** Should Forge name the field otherwise one day, joining goes on, only slower. */
    @Test
    void withoutTheQuadsValuesEachFaceIsAskedForDirectly() {
        assertNotNull(RemadeQuads.values("unpackedData"));
        assertNull(RemadeQuads.values("noSuchField"));
        JoinedQuads quads = new JoinedQuads(8, 1000);
        RemadeQuads blind = new RemadeQuads(quads, 1, false);
        JoinedQuads.Face face = blind.face(unpacked(south(), lit(), 0.007f), texture);
        assertNotNull(face);
        assertSame(quads.face(unpacked(south(), lit(), 0.007f), texture), face);
        // Nothing is remembered: where no face is kept, each is made again.
        RemadeQuads keepsNone = new RemadeQuads(new JoinedQuads(0, 0), 1, false);
        assertNotSame(keepsNone.face(unpacked(south(), lit(), 0.007f), texture),
            keepsNone.face(unpacked(south(), lit(), 0.007f), texture));
    }

    /** Forge's pipeline unpacks a packed quad each time it draws it: a tile's quad comes unpacked, holding the same. */
    @Test
    void aTileForThePipelineIsKeptUnpacked() {
        JoinedQuads quads = new JoinedQuads(8, 1000);
        VertexFormat format = lit();
        BakedQuad tile = quads.face(unpacked(south(), format, 0.007f), texture).tile(0, 5);
        BakedQuad packed = new BakedQuad(tile.getVertexData().clone(), tile.getTintIndex(), tile.getFace(),
            tile.getSprite(), tile.shouldApplyDiffuseLighting(), format);
        assertInstanceOf(UnpackedBakedQuad.class, tile);
        assertEquals(written(packed, format), written(tile, format));
        assertSame(BakedQuad.class, quads.face(south(), texture).tile(0, 5).getClass());
    }

    /** All a quad tells a consumer of a format. */
    private static List<String> written(BakedQuad quad, VertexFormat format) {
        List<String> told = new ArrayList<>();
        quad.pipe((IVertexConsumer) Proxy.newProxyInstance(IVertexConsumer.class.getClassLoader(),
            new Class<?>[] {IVertexConsumer.class}, (proxy, method, arguments) -> {
                if (method.getName().equals("getVertexFormat")) {
                    return format;
                }
                told.add(method.getName() + Arrays.deepToString(arguments));
                return null;
            }));
        // What concerns the whole quad may come in any order.
        told.subList(0, 4).sort(null);
        return told;
    }

    /** All in one place, so that the comparison alone tells them apart and not where their values put them. */
    @Test
    void aQuadThatDiffersInAnythingHasItsOwnFace() {
        RemadeQuads single = new RemadeQuads(new JoinedQuads(0, 0), 1, true);
        TextureAtlasSprite other = new ConnectedQuads.Sprite("other", 0, 0);
        float[][] turned = {ConnectedQuads.SOUTH[1], ConnectedQuads.SOUTH[2], ConnectedQuads.SOUTH[3],
            ConnectedQuads.SOUTH[0]};
        // As many elements holding the same values, packed otherwise.
        VertexFormat unsigned = new VertexFormat(DefaultVertexFormats.ITEM).addElement(new VertexFormatElement(1,
            VertexFormatElement.EnumType.USHORT, VertexFormatElement.EnumUsage.UV, 2));
        List<UnpackedBakedQuad> all = List.of(unpacked(south(), lit(), 0.007f), unpacked(south(), lit(), 0.005f),
            unpacked(south(), unsigned, 0.007f),
            unpacked(south(), DefaultVertexFormats.ITEM, 0),
            unpacked(quad(plain, 4, EnumFacing.SOUTH, true, ConnectedQuads.SOUTH), lit(), 0.007f),
            unpacked(quad(plain, 3, EnumFacing.NORTH, true, ConnectedQuads.SOUTH), lit(), 0.007f),
            unpacked(quad(plain, 3, EnumFacing.SOUTH, false, ConnectedQuads.SOUTH), lit(), 0.007f),
            unpacked(quad(other, 3, EnumFacing.SOUTH, true, ConnectedQuads.SOUTH), lit(), 0.007f),
            unpacked(quad(plain, 3, EnumFacing.SOUTH, true, turned), lit(), 0.007f));
        for (UnpackedBakedQuad first : all) {
            for (UnpackedBakedQuad second : all) {
                if (first != second) {
                    JoinedQuads.Face face = single.face(first, texture);
                    assertSame(face, single.face(first, texture));
                    JoinedQuads.Face next = single.face(second, texture);
                    assertNotSame(face, next);
                    BakedQuad joined = next.tile(0, 0);
                    assertEquals(second.getTintIndex(), joined.getTintIndex());
                    assertEquals(second.getFace(), joined.getFace());
                    assertEquals(second.shouldApplyDiffuseLighting(), joined.shouldApplyDiffuseLighting());
                    assertEquals(second.getFormat(), joined.getFormat());
                }
            }
        }
    }

    @Test
    void whatIsNoWholeFaceOrWritesItselfStaysPlain() {
        float[][] half = {{0, 0.5f, 1, 0, 0}, {0, 0, 1, 0, 1}, {1, 0, 1, 1, 1}, {1, 0.5f, 1, 1, 0}};
        for (int round = 0; round < 2; round++) {
            assertNull(remade.face(unpacked(quad(plain, 3, EnumFacing.SOUTH, true, half), lit(), 0.007f), texture));
        }
        assertNotNull(remade.face(unpacked(south(), DefaultVertexFormats.ITEM, 0), texture));
        UnpackedBakedQuad own = new UnpackedBakedQuad(new float[4][5][4], 3, EnumFacing.SOUTH, plain, true,
            DefaultVertexFormats.ITEM) {
            @Override
            public void pipe(IVertexConsumer consumer) {
                south().pipe(consumer);
            }
        };
        assertNull(remade.face(own, texture));
    }

    /** Quads of round numbers differ in few bits, all of them high: they must still spread over the places. */
    @Test
    void theFacesOfManyBlocksAreKeptAtOnce() {
        List<BakedQuad> models = new ArrayList<>();
        for (int turn = 0; turn < 4; turn++) {
            for (int axis = 0; axis < 3; axis++) {
                for (int end = 0; end < 2; end++) {
                    for (int tint = 0; tint < 2; tint++) {
                        float[][] corners = new float[4][];
                        for (int i = 0; i < 4; i++) {
                            float[] corner = ConnectedQuads.SOUTH[(i + turn) % 4];
                            float[] at = new float[]{0, 0, 0, corner[3], corner[4]};
                            at[axis] = end;
                            at[(axis + 1) % 3] = ConnectedQuads.SOUTH[i][0];
                            at[(axis + 2) % 3] = ConnectedQuads.SOUTH[i][1];
                            corners[i] = at;
                        }
                        models.add(quad(plain, tint, EnumFacing.SOUTH, true, corners));
                    }
                }
            }
        }
        List<JoinedQuads.Face> first = new ArrayList<>();
        for (BakedQuad model : models) {
            first.add(remade.face(unpacked(model, lit(), 0.007f), texture));
        }
        int found = 0;
        for (int i = 0; i < models.size(); i++) {
            assertNotNull(first.get(i));
            if (first.get(i) == remade.face(unpacked(models.get(i), lit(), 0.007f), texture)) {
                found++;
            }
        }
        assertTrue(found >= models.size() * 2 / 3, found + " of " + models.size());
    }
}

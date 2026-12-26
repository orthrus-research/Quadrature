package cc.orthrus.quadrature.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import cc.orthrus.quadrature.core.connected.TileCases;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;
import org.junit.jupiter.api.Test;

/** Which quads are whole faces, what their tiles' quads hold, and that each is made once and no more than are kept. */
class JoinedQuadsTest {

    private final TextureAtlasSprite plain = new ConnectedQuads.Sprite("plain", 0, 0);
    private final ConnectedTexture texture = ConnectedQuads.texture(ConnectedQuads.entry());
    private final JoinedQuads quads = new JoinedQuads(8, 1000);

    private BakedQuad south() {
        return ConnectedQuads.quad(plain, EnumFacing.SOUTH, ConnectedQuads.SOUTH);
    }

    private static float[][] changed(int corner, int value, float to) {
        float[][] corners = new float[4][];
        for (int i = 0; i < 4; i++) {
            corners[i] = ConnectedQuads.SOUTH[i].clone();
        }
        corners[corner][value] = to;
        return corners;
    }

    @Test
    void aTileTakesThePlainTexturesPlaceAndNothingElseChanges() {
        BakedQuad quad = south();
        int[] before = quad.getVertexData().clone();
        TextureAtlasSprite tile = texture.tiles()[0][5];
        BakedQuad joined = quads.face(quad, texture).tile(0, 5);
        assertSame(tile, joined.getSprite());
        assertEquals(3, joined.getTintIndex());
        assertEquals(EnumFacing.SOUTH, joined.getFace());
        int[] expected = ConnectedQuads.vertices(tile, ConnectedQuads.SOUTH);
        for (int i = 0; i < 28; i++) {
            if (i % 7 == 4 || i % 7 == 5) {
                assertEquals(Float.intBitsToFloat(expected[i]), Float.intBitsToFloat(joined.getVertexData()[i]), 1e-6f);
            } else {
                assertEquals(before[i], joined.getVertexData()[i]);
            }
        }
        assertArrayEquals(before, quad.getVertexData());
    }

    @Test
    void theFrameIsThePicturesAndTheWayOutTheCells() {
        JoinedQuads.Face face = quads.face(south(), texture);
        assertEquals(List.of(1, 0, 0), List.of(face.frame.ux(), face.frame.uy(), face.frame.uz()));
        assertEquals(List.of(0, -1, 0), List.of(face.frame.vx(), face.frame.vy(), face.frame.vz()));
        assertEquals(List.of(0, 0, 1), List.of(face.outX, face.outY, face.outZ));
        // Mirrored: the picture runs the other way, and the face still looks south.
        float[][] mirrored = {{0, 1, 1, 1, 0}, {0, 0, 1, 1, 1}, {1, 0, 1, 0, 1}, {1, 1, 1, 0, 0}};
        face = quads.face(ConnectedQuads.quad(plain, EnumFacing.SOUTH, mirrored), texture);
        assertEquals(-1, face.frame.ux());
        assertEquals(List.of(0, 0, 1), List.of(face.outX, face.outY, face.outZ));
        float[][] down = {{0, 0, 1, 0, 0}, {0, 0, 0, 0, 1}, {1, 0, 0, 1, 1}, {1, 0, 1, 1, 0}};
        face = quads.face(ConnectedQuads.quad(plain, EnumFacing.DOWN, down), texture);
        assertEquals(List.of(0, -1, 0), List.of(face.outX, face.outY, face.outZ));
    }

    @Test
    void anythingButAWholeFaceShowingItsWholeTextureStaysPlain() {
        float[][] half = {{0, 0.5f, 1, 0, 0}, {0, 0, 1, 0, 1}, {1, 0, 1, 1, 1}, {1, 0.5f, 1, 1, 0}};
        float[][] inside = {{0, 1, 0.5f, 0, 0}, {0, 0, 0.5f, 0, 1}, {1, 0, 0.5f, 1, 1}, {1, 1, 0.5f, 1, 0}};
        float[][] slanted = {{0, 1, 0, 0, 0}, {0, 0, 1, 0, 1}, {1, 0, 1, 1, 1}, {1, 1, 0, 1, 0}};
        for (float[][] corners : List.of(half, inside, slanted, changed(2, 3, 0.5f), changed(1, 4, 0.5f),
            changed(2, 3, 0))) {
            assertNull(quads.face(ConnectedQuads.quad(plain, EnumFacing.SOUTH, corners), texture));
        }
        assertEquals(0, quads.facesKept());
    }

    @Test
    void aQuadThatWritesItselfStaysPlainAndForgesDoesNot() {
        BakedQuad own = new BakedQuad(south().getVertexData(), 3, EnumFacing.SOUTH, plain, true, DefaultVertexFormats.ITEM) {
            @Override
            public void pipe(IVertexConsumer consumer) {
                super.pipe(consumer);
            }
        };
        assertNull(quads.face(own, texture));
        UnpackedBakedQuad.Builder builder = new UnpackedBakedQuad.Builder(DefaultVertexFormats.ITEM);
        south().pipe(builder);
        JoinedQuads.Face face = quads.face(builder.build(), texture);
        assertNotNull(face);
        assertEquals(BakedQuad.class, face.tile(0, 0).getClass());
    }

    @Test
    void equalQuadsShareOneFace() {
        JoinedQuads.Face face = quads.face(south(), texture);
        assertSame(face, quads.face(south(), texture));
        assertSame(face.tile(0, 1), quads.face(south(), texture).tile(0, 1));
        BakedQuad other = new BakedQuad(south().getVertexData(), 4, EnumFacing.SOUTH, plain, true, DefaultVertexFormats.ITEM);
        assertNotSame(face, quads.face(other, texture));
        assertEquals(2, quads.facesKept());
        assertEquals(1, quads.quadsKept());
    }

    @Test
    void aModelWritingOverItsQuadDoesNotChangeTheFaceKept() {
        BakedQuad quad = south();
        JoinedQuads.Face face = quads.face(quad, texture);
        quad.getVertexData()[0] = Float.floatToRawIntBits(0.5f);
        assertEquals(0, Float.intBitsToFloat(face.tile(0, 0).getVertexData()[0]));
        assertSame(face, quads.face(south(), texture));
    }

    @Test
    void beyondTheBoundsFacesAndQuadsAreDrawnAndNotKept() {
        JoinedQuads few = new JoinedQuads(2, 3);
        for (int tint = 0; tint < 10; tint++) {
            BakedQuad quad = new BakedQuad(south().getVertexData(), tint, EnumFacing.SOUTH, plain, true, DefaultVertexFormats.ITEM);
            for (int tile = 0; tile < TileCases.COUNT; tile++) {
                BakedQuad joined = few.face(quad, texture).tile(0, tile);
                assertSame(texture.tiles()[0][tile], joined.getSprite());
                assertEquals(tint, joined.getTintIndex());
            }
        }
        assertEquals(2, few.facesKept());
        assertEquals(3, few.quadsKept());
    }

    @Test
    void threadsAskingAtOnceGetTheSameQuads() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int round = 0; round < 200; round++) {
                JoinedQuads shared = new JoinedQuads(8, 1000);
                CyclicBarrier start = new CyclicBarrier(threads);
                List<Future<List<BakedQuad>>> asked = new ArrayList<>();
                for (int thread = 0; thread < threads; thread++) {
                    asked.add(pool.submit(() -> {
                        BakedQuad quad = south();
                        List<BakedQuad> got = new ArrayList<>();
                        start.await();
                        for (int tile = 0; tile < TileCases.COUNT; tile++) {
                            got.add(shared.face(quad, texture).tile(0, tile));
                        }
                        return got;
                    }));
                }
                List<BakedQuad> first = asked.get(0).get();
                for (Future<List<BakedQuad>> each : asked) {
                    for (int tile = 0; tile < TileCases.COUNT; tile++) {
                        assertSame(first.get(tile), each.get().get(tile));
                    }
                }
                assertEquals(1, shared.facesKept());
                assertEquals(TileCases.COUNT, shared.quadsKept());
            }
        } finally {
            pool.shutdownNow();
        }
    }
}

package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.FaceFrame;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;

/**
 * The finished quads of an atlas's connected textures: each whole face a model draws, with one of its tiles in place
 * of the plain texture. A quad is made once and drawn by every build thread from then on. Faces are kept by what
 * they hold and not by identity, since a model may make its quads anew each time it is asked. Beyond the bounds a quad
 * is made for the face that asked and not kept.
 */
final class JoinedQuads {

    static final int MOST_FACES = 2048;
    static final int MOST_QUADS = 65_536;
    /** How far a corner may lie from the cell's or the picture's: the game draws coordinates a thousandth in. */
    private static final float NEAR = 0.01f;

    /** Whether a class of quad writes itself as the game's or Forge's does, so that a plain quad can stand in for it. */
    private static final ClassValue<Boolean> WRITES_AS_THE_GAMES = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return QuadWalk.declaredBy(type, BakedQuad.class, "pipe", IVertexConsumer.class)
                || QuadWalk.declaredBy(type, UnpackedBakedQuad.class, "pipe", IVertexConsumer.class);
        }
    };

    private final int mostFaces;
    private final int mostQuads;
    private final ConcurrentHashMap<Key, Face> faces = new ConcurrentHashMap<>();
    private final AtomicInteger facesKept = new AtomicInteger();
    private final AtomicInteger quadsKept = new AtomicInteger();

    JoinedQuads(int mostFaces, int mostQuads) {
        this.mostFaces = mostFaces;
        this.mostQuads = mostQuads;
    }

    int facesKept() {
        return facesKept.get();
    }

    int quadsKept() {
        return quadsKept.get();
    }

    /** Everything a quad is drawn by. */
    private static final class Key {
        private final int[] vertices;
        private final int tint;
        private final Enum<?> side;
        private final TextureAtlasSprite sprite;
        private final boolean shaded;
        private final VertexFormat format;
        private final int hash;

        Key(BakedQuad quad, int[] vertices) {
            this.vertices = vertices;
            tint = quad.getTintIndex();
            side = quad.getFace();
            sprite = quad.getSprite();
            shaded = quad.shouldApplyDiffuseLighting();
            format = quad.getFormat();
            hash = Arrays.hashCode(vertices) * 31 + System.identityHashCode(sprite) + tint;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && hash == key.hash && tint == key.tint && side == key.side
                && sprite == key.sprite && shaded == key.shaded && format.equals(key.format)
                && Arrays.equals(vertices, key.vertices);
        }
    }

    /** A quad that is a whole face of its cell showing its whole texture. */
    final class Face {
        /** How the picture lies. */
        final FaceFrame frame;
        /** The step out of the cell through this face, whichever way the picture is mirrored. */
        final int outX;
        final int outY;
        final int outZ;
        private final BakedQuad plain;
        private final int[] vertices;
        private final ConnectedTexture texture;
        /** The side of the block the face looks out of: down 0, up 1, north 2, south 3, west 4, east 5. */
        final int side;
        /** A quad for each tile of each entry, as it is first asked for; null where the face is not kept. */
        private final AtomicReferenceArray<BakedQuad> made;

        private Face(BakedQuad plain, int[] vertices, ConnectedTexture texture, FaceFrame frame, int out, boolean kept) {
            this.plain = plain;
            this.vertices = vertices;
            this.texture = texture;
            this.frame = frame;
            int step = (out & 1) == 0 ? -1 : 1;
            outX = out >> 1 == 0 ? step : 0;
            outY = out >> 1 == 1 ? step : 0;
            outZ = out >> 1 == 2 ? step : 0;
            side = ConnectedWorld.toward(outX, outY, outZ).getIndex();
            made = kept ? new AtomicReferenceArray<>(texture.tileCount()) : null;
        }

        /** The face's quad with a tile in place of the plain texture. */
        BakedQuad tile(int entry, int tile) {
            int place = texture.place(entry, tile);
            BakedQuad quad = made == null ? null : made.get(place);
            if (quad != null) {
                return quad;
            }
            quad = make(texture.tiles()[entry][tile]);
            if (made == null) {
                return quad;
            }
            if (quadsKept.incrementAndGet() > mostQuads) {
                quadsKept.decrementAndGet();
                return quad;
            }
            if (made.compareAndSet(place, null, quad)) {
                return quad;
            }
            // Another thread made it meanwhile: one is kept.
            quadsKept.decrementAndGet();
            return made.get(place);
        }

        private BakedQuad make(TextureAtlasSprite tile) {
            VertexFormat format = plain.getFormat();
            TextureAtlasSprite sprite = plain.getSprite();
            int[] data = vertices.clone();
            int stride = format.getIntegerSize();
            int at = format.getUvOffsetById(0) / 4;
            for (int vertex = 0; vertex < 4; vertex++, at += stride) {
                float u = fraction(Float.intBitsToFloat(data[at]), sprite.getMinU(), sprite.getMaxU());
                float v = fraction(Float.intBitsToFloat(data[at + 1]), sprite.getMinV(), sprite.getMaxV());
                data[at] = Float.floatToRawIntBits(tile.getMinU() + u * (tile.getMaxU() - tile.getMinU()));
                data[at + 1] = Float.floatToRawIntBits(tile.getMinV() + v * (tile.getMaxV() - tile.getMinV()));
            }
            BakedQuad quad = new BakedQuad(data, plain.getTintIndex(), plain.getFace(), tile,
                plain.shouldApplyDiffuseLighting(), format);
            return format == DefaultVertexFormats.ITEM ? quad : unpacked(quad);
        }
    }

    private static float fraction(float at, float least, float greatest) {
        return (at - least) / (greatest - least);
    }

    static boolean writesAsTheGames(BakedQuad quad) {
        return WRITES_AS_THE_GAMES.get(quad.getClass());
    }

    /** The whole face a quad is, or null if it is none or a plain quad cannot stand in for it. Any thread. */
    Face face(BakedQuad quad, ConnectedTexture texture) {
        if (!writesAsTheGames(quad)) {
            return null;
        }
        int[] vertices = quad instanceof UnpackedBakedQuad unpacked ? packed(unpacked) : quad.getVertexData();
        Key key = new Key(quad, vertices);
        Face face = faces.get(key);
        if (face != null) {
            return face;
        }
        boolean kept = facesKept.incrementAndGet() <= mostFaces;
        if (kept) {
            // The model may write over its own array.
            vertices = vertices.clone();
            face = whole(quad, vertices, texture, true);
            if (face != null) {
                Face first = faces.putIfAbsent(new Key(quad, vertices), face);
                if (first == null) {
                    return face;
                }
                face = first;
            }
        } else {
            face = whole(quad, vertices, texture, false);
        }
        facesKept.decrementAndGet();
        return face;
    }

    /**
     * The same quad with its values unpacked. One not of the game's item format is drawn through Forge's pipeline,
     * which would unpack a packed quad each time.
     */
    private static BakedQuad unpacked(BakedQuad quad) {
        UnpackedBakedQuad.Builder builder = new UnpackedBakedQuad.Builder(quad.getFormat());
        quad.pipe(builder);
        UnpackedBakedQuad unpacked = builder.build();
        // It packs itself when first asked, which must be over before other threads see it.
        unpacked.getVertexData();
        return unpacked;
    }

    /** An unpacked quad's vertices. It packs them itself when first asked, which two threads must not do at once. */
    private static int[] packed(UnpackedBakedQuad quad) {
        UnpackedBakedQuad.Builder builder = new UnpackedBakedQuad.Builder(quad.getFormat());
        quad.pipe(builder);
        return builder.build().getVertexData();
    }

    private Face whole(BakedQuad quad, int[] vertices, ConnectedTexture texture, boolean kept) {
        VertexFormat format = quad.getFormat();
        int stride = format.getIntegerSize();
        int position = position(format);
        if (position < 0 || !format.hasUvOffset(0) || vertices.length < 4 * stride) {
            return null;
        }
        TextureAtlasSprite sprite = quad.getSprite();
        int uv = format.getUvOffsetById(0) / 4;
        // For each corner of the picture, by u and twice v, the corner of the cell there as bits x, y and z.
        int[] corners = {-1, -1, -1, -1};
        int always = 7;
        for (int vertex = 0; vertex < 4; vertex++) {
            int at = vertex * stride;
            int corner = 0;
            for (int axis = 0; axis < 3; axis++) {
                int end = end(Float.intBitsToFloat(vertices[at + position + axis]));
                if (end < 0) {
                    return null;
                }
                corner |= end << axis;
            }
            int u = end(fraction(Float.intBitsToFloat(vertices[at + uv]), sprite.getMinU(), sprite.getMaxU()));
            int v = end(fraction(Float.intBitsToFloat(vertices[at + uv + 1]), sprite.getMinV(), sprite.getMaxV()));
            if (u < 0 || v < 0 || corners[u | v << 1] >= 0) {
                return null;
            }
            corners[u | v << 1] = corner;
            always &= corner;
        }
        int right = corners[0] ^ corners[1];
        int down = corners[0] ^ corners[2];
        // Each step of the picture must cross the cell along one axis, both together, and the third axis stand still.
        if (Integer.bitCount(right) != 1 || Integer.bitCount(down) != 1 || right == down
            || corners[3] != (corners[0] ^ right ^ down)) {
            return null;
        }
        int still = Integer.numberOfTrailingZeros(7 ^ right ^ down);
        FaceFrame frame = new FaceFrame(step(corners[0], right, 0), step(corners[0], right, 1), step(corners[0], right, 2),
            step(corners[0], down, 0), step(corners[0], down, 1), step(corners[0], down, 2));
        return new Face(quad, vertices, texture, frame, still << 1 | always >> still & 1, kept);
    }

    /** One axis of the step from a corner across one axis. */
    private static int step(int from, int across, int axis) {
        return (across >> axis & 1) == 0 ? 0 : (from >> axis & 1) == 0 ? 1 : -1;
    }

    /** 0 or 1 for a coordinate at that end of its span, or -1. */
    private static int end(float at) {
        return Math.abs(at) <= NEAR ? 0 : Math.abs(at - 1) <= NEAR ? 1 : -1;
    }

    private static int position(VertexFormat format) {
        for (int i = 0; i < format.getElementCount(); i++) {
            VertexFormatElement element = format.getElement(i);
            if (element.isPositionElement() && element.getType() == VertexFormatElement.EnumType.FLOAT) {
                return format.getOffset(i) / 4;
            }
        }
        return -1;
    }
}

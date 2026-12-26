package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.Quadrature;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.util.Arrays;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;

/**
 * The faces of the unpacked quads last met, found again by the values a quad holds. A model that draws at full
 * brightness commonly makes its quads anew each time it is asked, so no such quad is met twice, and packing each one
 * to ask {@link JoinedQuads} for its face costs more than all the rest of joining it. The values are compared
 * as the quad holds them: quads equal in these are packed alike. One per mesher, for one atlas; not thread-safe.
 */
final class RemadeQuads {

    /** How many quads are kept, a power of two. */
    private static final int MET = 512;
    private static final int VERTICES = 4;
    /** The values of one element of one vertex: those a quad gives fewer of are nothing, as in packing. */
    private static final int VALUES = 4;
    /**
     * An unpacked quad's values, by vertex and element. The quad's own way of writing them looks up how two vertex
     * formats correspond for each quad, which costs more than reading them. Null where Forge has no such field.
     */
    private static final MethodHandle UNPACKED = values("unpackedData");

    /** The reader of the field an unpacked quad holds its values in, or null, logged, where there is none. */
    static MethodHandle values(String field) {
        try {
            Field unpacked = UnpackedBakedQuad.class.getDeclaredField(field);
            unpacked.setAccessible(true);
            return MethodHandles.lookup().unreflectGetter(unpacked);
        } catch (ReflectiveOperationException | RuntimeException e) {
            Quadrature.LOGGER.warn("Connected textures: an unpacked quad's values cannot be read; the faces of quads"
                + " made anew each time are looked up the slower way", e);
            return null;
        }
    }

    /** One quad met: everything it is drawn by, and the face it was found to be, null for none. */
    private record Met(int[] values, int tint, EnumFacing side, TextureAtlasSprite sprite, boolean shaded,
        VertexFormat format, JoinedQuads.Face face) {
    }

    private final JoinedQuads quads;
    private final Met[] met;
    /** Whether quads are remembered at all: without their values each is asked of {@link JoinedQuads}. */
    private final boolean remembers;
    /** The values of the quad asked about, as {@link #read} left them. */
    private int[] values = new int[0];

    RemadeQuads(JoinedQuads quads) {
        this(quads, MET, UNPACKED != null);
    }

    /** With this many places, a power of two: with one, every quad takes the place of the one before. */
    RemadeQuads(JoinedQuads quads, int places, boolean remembers) {
        this.quads = quads;
        this.remembers = remembers;
        met = new Met[places];
    }

    /** What {@link JoinedQuads#face} says of the quad. */
    JoinedQuads.Face face(UnpackedBakedQuad quad, ConnectedTexture texture) {
        if (!JoinedQuads.writesAsTheGames(quad)) {
            return null;
        }
        if (!remembers) {
            return quads.face(quad, texture);
        }
        VertexFormat format = quad.getFormat();
        int count = read(quad, format);
        int tint = quad.getTintIndex();
        TextureAtlasSprite sprite = quad.getSprite();
        int hash = mix(mix(hash(count), System.identityHashCode(sprite)), tint);
        int place = (hash ^ hash >>> 16) & met.length - 1;
        Met last = met[place];
        if (last != null && last.sprite == sprite && last.tint == tint && last.side == quad.getFace()
            && last.shaded == quad.shouldApplyDiffuseLighting()
            && Arrays.equals(last.values, 0, last.values.length, values, 0, count) && last.format.equals(format)) {
            return last.face;
        }
        JoinedQuads.Face face = quads.face(quad, texture);
        met[place] = new Met(Arrays.copyOf(values, count), tint, quad.getFace(), sprite,
            quad.shouldApplyDiffuseLighting(), format, face);
        return face;
    }

    /**
     * The round numbers a quad mostly holds differ in their highest bits alone, which a product carries no lower: the
     * shift brings them down, so that two quads do not keep taking one place from each other.
     */
    private static int mix(int hash, int value) {
        int mixed = (hash ^ value) * 0x9E3779B1;
        return mixed ^ mixed >>> 15;
    }

    /** Takes a quad's values as they are, in the quad's own format, into the array used again for each. */
    private int read(UnpackedBakedQuad quad, VertexFormat format) {
        float[][][] unpacked;
        try {
            unpacked = (float[][][]) UNPACKED.invokeExact(quad);
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
        int elements = format.getElementCount();
        int most = VERTICES * VALUES * elements;
        if (values.length < most) {
            values = new int[most];
        }
        int at = 0;
        for (int vertex = 0; vertex < VERTICES; vertex++) {
            for (int element = 0; element < elements; element++) {
                float[] data = unpacked[vertex][element];
                for (int i = 0; i < VALUES; i++) {
                    values[at++] = i < data.length ? Float.floatToRawIntBits(data[i]) : 0;
                }
            }
        }
        return at;
    }

    private int hash(int count) {
        int hash = 1;
        for (int i = 0; i < count; i++) {
            hash = mix(hash, values[i]);
        }
        return hash;
    }
}

package cc.orthrus.quadrature.terrain;

import cc.orthrus.quadrature.core.connected.Cell;
import cc.orthrus.quadrature.core.connected.ConnectedEntry;
import cc.orthrus.quadrature.core.connected.Join;
import cc.orthrus.quadrature.core.connected.Joining;
import cc.orthrus.quadrature.core.connected.TileChoice;
import cc.orthrus.quadrature.modinterface.Connections;
import cc.orthrus.quadrature.modinterface.ModInterfaces;
import java.util.List;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.client.model.pipeline.UnpackedBakedQuad;

/**
 * Gives a quad showing a connected texture the tile its neighbors ask for. One per mesher, for one atlas; not
 * thread-safe. The neighbors are read through the build's {@link SideReads}, so a later change at one of them
 * rebuilds the cube.
 */
final class ConnectedSwap {

    /** How many of the quads last met have their face kept here, a power of two. */
    private static final int MET = 1024;

    private final ConnectedTable table;
    private final ConnectedWorld world;
    /** What the build at hand reads through. */
    private SideReads reads;
    private boolean seeThrough;
    /** The sprite last asked about: a block's quads mostly show one. */
    private TextureAtlasSprite lastSprite;
    private ConnectedTexture lastTexture;
    /**
     * The quads last met, each at its identity's place, and what {@link JoinedQuads#face} said of it. By identity
     * alone: a model that writes over the array of a quad it has handed out is answered with the face kept for it,
     * until another quad takes the place.
     */
    private final BakedQuad[] met = new BakedQuad[MET];
    private final JoinedQuads.Face[] faces = new JoinedQuads.Face[MET];
    /** For the quads a model makes anew each time it is asked. */
    private final RemadeQuads remade;
    /** The faces given a tile, for the measurement. */
    int swapped;

    /** Reads nothing before the first {@link #beginCube}. */
    ConnectedSwap(ConnectedTable table) {
        this(table, null);
    }

    /** Reads through this until the first {@link #beginCube}, keeping no answer. */
    ConnectedSwap(ConnectedTable table, SideReads reads) {
        this(table, reads, ModInterfaces.current().connections());
    }

    ConnectedSwap(ConnectedTable table, SideReads reads, Connections connections) {
        this.table = table;
        this.reads = reads;
        world = new ConnectedWorld(reads, connections);
        remade = new RemadeQuads(table.quads);
    }

    /**
     * Starts a build of the cube with this lowest corner, read through this: nothing read for the one before counts
     * any more.
     */
    void beginCube(SideReads reads, int minX, int minY, int minZ) {
        this.reads = reads;
        world.beginCube(reads, minX, minY, minZ);
    }

    /** The generation of the rules the build at hand judges by. */
    long rulesGeneration() {
        return world.rulesGeneration();
    }

    /**
     * The layer of the quads that follow, as face records count them, or -1 for the translucent layer and those mods
     * add or declare. In a cutout layer, those after the first, the tile decides which pixels cast a shadow: what is
     * read to choose it is then noted as deciding the cube's shape.
     */
    void layer(int layer) {
        seeThrough = layer > 0;
        world.seeThrough(seeThrough);
    }

    /** The quad to draw in place of a model's quad: its tile's, or the quad itself where it is not to be joined. */
    BakedQuad swap(BakedQuad quad, BlockPos pos) {
        TextureAtlasSprite sprite = quad.getSprite();
        if (sprite != lastSprite) {
            lastTexture = table.of(sprite);
            lastSprite = sprite;
        }
        ConnectedTexture texture = lastTexture;
        if (texture == null) {
            return quad;
        }
        JoinedQuads.Face face = face(quad, texture);
        if (face == null) {
            return quad;
        }
        if (!seeThrough) {
            return tile(quad, texture, face, pos);
        }
        int before = reads.beginShape();
        try {
            return tile(quad, texture, face, pos);
        } finally {
            reads.endShape(before);
        }
    }

    private BakedQuad tile(BakedQuad quad, ConnectedTexture texture, JoinedQuads.Face face, BlockPos pos) {
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        Cell own = world.shown(x, y, z, face.outX, face.outY, face.outZ);
        List<ConnectedEntry> entries = texture.entries();
        for (int i = 0; i < entries.size(); i++) {
            ConnectedEntry entry = entries.get(i);
            if (Joining.usable(entry, own, world)) {
                swapped++;
                Join join = entry.join();
                int place = join == Join.NONE ? 0 : join.place(TileChoice.of(face.frame, join, x, y, z,
                    Joining.of(face.outX, face.outY, face.outZ, entry, world)).tileCase());
                int picture = entry.variation().pick(x, y, z, face.frame, face.side);
                return face.tile(i, picture * join.tiles() + place);
            }
        }
        return quad;
    }

    private JoinedQuads.Face face(BakedQuad quad, ConnectedTexture texture) {
        int hash = System.identityHashCode(quad);
        int place = (hash ^ hash >>> 10) & MET - 1;
        if (met[place] != quad) {
            faces[place] = quad instanceof UnpackedBakedQuad unpacked ? remade.face(unpacked, texture)
                : table.quads.face(quad, texture);
            met[place] = quad;
        }
        return faces[place];
    }
}

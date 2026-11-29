package cc.orthrus.quadrature.core.lod;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * A distant tile's runs as a file of the tile store: what a later session reads back so that its
 * first picture need not wait for the terrain preview to be sampled.
 *
 * <p>A file is a header and a compressed body. The header, in big-endian order: a mark
 * ({@link #MAGIC}), the format ({@link #FORMAT}), the tile's key, the preview's version, the
 * overlay's version, the body's length compressed and whole, and the CRC-32 of the compressed
 * body. The body, deflated: the tile's level, origin, floor and ceiling; the names of the materials
 * and of the tints its runs use, each list in the order of first use; each column's number of runs
 * (an unsigned short); every run as one int, its top above the floor less one in bits 16 to 27, its
 * kind in bits 13 to 15 and its place in the material names in bits 0 to 12; each column's place in
 * the tint names (an unsigned short). Columns are in {@link RunTile#column} order, apron included.
 *
 * <p>Materials and tints are written by name, not by the numbers a session gives them, so a file
 * stays readable in any session: {@link Names} turns one into the other. A tile is valid for a
 * preview version and an overlay version only if it was written with both ({@link Header}).
 */
public final class TileFile {

    /** "QTR1". */
    public static final int MAGIC = 0x51545231;
    public static final int FORMAT = 1;
    /** Bytes of the header. */
    public static final int HEADER_BYTES = 4 + 4 + 8 + 8 + 8 + 4 + 4 + 4;
    /** The longest body a reader accepts, whole: far above any tile's. */
    private static final int MAXIMUM_BODY = 64 << 20;

    private TileFile() {
    }

    /** Turns a session's material and tint numbers into names and back. Any thread. */
    public interface Names {

        /** A material's name; material 0 (none) is named "". */
        String material(int material);

        /** The session's number for a material's name, or -1 for a name it does not know. */
        int material(String name);

        String tint(int tint);

        /** The session's number for a tint's name, or -1 for a name it does not know. */
        int tint(String name);
    }

    /** A file that is not a tile file, is cut short or does not add up: it is to be dropped. */
    public static class Corrupt extends IOException {
        public Corrupt(String message) {
            super(message);
        }
    }

    /** A file whole and sound that names a material or tint this session does not know. */
    public static final class Unknown extends IOException {
        public Unknown(String message) {
            super(message);
        }
    }

    /** What a file is for, read from its header alone. */
    public static final class Header {
        public final long key;
        public final long previewVersion;
        public final long overlayVersion;

        Header(long key, long previewVersion, long overlayVersion) {
            this.key = key;
            this.previewVersion = previewVersion;
            this.overlayVersion = overlayVersion;
        }
    }

    /** A tile's file. */
    public static byte[] write(TileRuns tile, long key, long previewVersion, long overlayVersion, Names names) {
        if (TileKey.level(key) != tile.level() || TileKey.originX(key) != tile.originX()
            || TileKey.originZ(key) != tile.originZ()) {
            throw new IllegalArgumentException("Tile " + key + " is not the tile at " + tile.originX() + ", "
                + tile.originZ() + " of level " + tile.level());
        }
        HashMap<Integer, Integer> materialAt = new HashMap<>();
        HashMap<Integer, Integer> tintAt = new HashMap<>();
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        ByteArrayOutputStream rest = new ByteArrayOutputStream(tile.runs() * 4 + RunTile.COLUMNS * 4);
        try (DataOutputStream nameOut = new DataOutputStream(head); DataOutputStream out = new DataOutputStream(rest)) {
            java.util.ArrayList<String> materialNames = new java.util.ArrayList<>();
            java.util.ArrayList<String> tintNames = new java.util.ArrayList<>();
            for (int c = 0; c < RunTile.COLUMNS; c++) {
                out.writeShort(tile.start(c + 1) - tile.start(c));
            }
            for (int r = 0; r < tile.runs(); r++) {
                int run = tile.run(r);
                int material = TileRuns.material(run);
                Integer at = materialAt.get(material);
                if (at == null) {
                    at = materialNames.size();
                    materialAt.put(material, at);
                    materialNames.add(material == 0 ? "" : names.material(material));
                }
                out.writeInt(TileRuns.pack(TileRuns.top(run), TileRuns.kind(run), at));
            }
            for (int c = 0; c < RunTile.COLUMNS; c++) {
                int tint = tile.tint(c);
                Integer at = tintAt.get(tint);
                if (at == null) {
                    at = tintNames.size();
                    tintAt.put(tint, at);
                    tintNames.add(names.tint(tint));
                }
                out.writeShort(at);
            }
            if (materialNames.size() > FaceRecord.MATERIALS || tintNames.size() > Character.MAX_VALUE + 1) {
                throw new IllegalArgumentException("Too many names for one tile");
            }
            nameOut.writeInt(tile.level());
            nameOut.writeInt(tile.originX());
            nameOut.writeInt(tile.originZ());
            nameOut.writeInt(tile.floorY());
            nameOut.writeInt(tile.ceilingY());
            nameOut.writeInt(materialNames.size());
            for (String name : materialNames) {
                nameOut.writeUTF(name);
            }
            nameOut.writeInt(tintNames.size());
            for (String name : tintNames) {
                nameOut.writeUTF(name);
            }
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
        byte[] body = new byte[head.size() + rest.size()];
        System.arraycopy(head.toByteArray(), 0, body, 0, head.size());
        System.arraycopy(rest.toByteArray(), 0, body, head.size(), rest.size());
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        byte[] packed;
        try {
            deflater.setInput(body);
            deflater.finish();
            ByteArrayOutputStream compressed = new ByteArrayOutputStream(body.length / 3 + 64);
            byte[] chunk = new byte[16 << 10];
            while (!deflater.finished()) {
                int made = deflater.deflate(chunk);
                compressed.write(chunk, 0, made);
            }
            packed = compressed.toByteArray();
        } finally {
            deflater.end();
        }
        CRC32 crc = new CRC32();
        crc.update(packed);
        ByteBuffer file = ByteBuffer.allocate(HEADER_BYTES + packed.length);
        file.putInt(MAGIC).putInt(FORMAT).putLong(key).putLong(previewVersion).putLong(overlayVersion)
            .putInt(packed.length).putInt(body.length).putInt((int) crc.getValue()).put(packed);
        return file.array();
    }

    /** What a file is for, from its header; the body is not checked. */
    public static Header header(byte[] file) throws Corrupt {
        if (file.length < HEADER_BYTES) {
            throw new Corrupt("A tile file of " + file.length + " bytes is shorter than its header");
        }
        ByteBuffer in = ByteBuffer.wrap(file);
        if (in.getInt() != MAGIC) {
            throw new Corrupt("Not a tile file");
        }
        int format = in.getInt();
        if (format != FORMAT) {
            throw new Corrupt("A tile file of format " + format);
        }
        return new Header(in.getLong(), in.getLong(), in.getLong());
    }

    /**
     * The tile a file holds, every part of it checked.
     *
     * @throws Corrupt where the file is not whole or does not add up
     * @throws Unknown where it names a material or a tint this session does not know
     */
    public static TileRuns read(byte[] file, Names names) throws IOException {
        Header header = header(file);
        ByteBuffer in = ByteBuffer.wrap(file, HEADER_BYTES - 12, 12);
        int packedLength = in.getInt();
        int bodyLength = in.getInt();
        int crcValue = in.getInt();
        if (packedLength != file.length - HEADER_BYTES || bodyLength < 0 || bodyLength > MAXIMUM_BODY) {
            throw new Corrupt("A tile file whose body is " + (file.length - HEADER_BYTES) + " bytes says " + packedLength);
        }
        CRC32 crc = new CRC32();
        crc.update(file, HEADER_BYTES, packedLength);
        if ((int) crc.getValue() != crcValue) {
            throw new Corrupt("A tile file whose body does not match its checksum");
        }
        byte[] body = new byte[bodyLength];
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(file, HEADER_BYTES, packedLength);
            int made = 0;
            while (made < bodyLength && !inflater.finished()) {
                int step = inflater.inflate(body, made, bodyLength - made);
                if (step == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    break;
                }
                made += step;
            }
            if (made != bodyLength || !inflater.finished()) {
                throw new Corrupt("A tile file's body is " + made + " bytes whole, not " + bodyLength);
            }
        } catch (DataFormatException bad) {
            throw new Corrupt("A tile file's body does not inflate: " + bad.getMessage());
        } finally {
            inflater.end();
        }
        try (DataInputStream data = new DataInputStream(new ByteArrayInputStream(body))) {
            int level = data.readInt();
            int originX = data.readInt();
            int originZ = data.readInt();
            int floorY = data.readInt();
            int ceilingY = data.readInt();
            if (level != TileKey.level(header.key) || originX != TileKey.originX(header.key)
                || originZ != TileKey.originZ(header.key)) {
                throw new Corrupt("A tile file whose tile is not its key's");
            }
            int[] materials = new int[count(data.readInt(), FaceRecord.MATERIALS)];
            for (int i = 0; i < materials.length; i++) {
                String name = data.readUTF();
                int material = name.isEmpty() ? 0 : names.material(name);
                if (material < 0) {
                    throw new Unknown("Material " + name + " is not known here");
                }
                materials[i] = material;
            }
            char[] tintNames = new char[count(data.readInt(), Character.MAX_VALUE + 1)];
            for (int i = 0; i < tintNames.length; i++) {
                String name = data.readUTF();
                int tint = names.tint(name);
                if (tint < 0 || tint > Character.MAX_VALUE) {
                    throw new Unknown("Tint " + name + " is not known here");
                }
                tintNames[i] = (char) tint;
            }
            int[] counts = new int[RunTile.COLUMNS];
            long all = 0;
            for (int c = 0; c < RunTile.COLUMNS; c++) {
                counts[c] = data.readUnsignedShort();
                all += counts[c];
            }
            if (all * 4 + RunTile.COLUMNS * 2L != data.available()) {
                throw new Corrupt("A tile file's runs and tints do not fill its body");
            }
            int[] runs = new int[(int) all];
            for (int r = 0; r < runs.length; r++) {
                int run = data.readInt();
                int at = TileRuns.material(run);
                if (at >= materials.length || run >>> 28 != 0) {
                    throw new Corrupt("A run of a tile file names no material");
                }
                runs[r] = TileRuns.pack(TileRuns.top(run), TileRuns.kind(run), materials[at]);
            }
            char[] tints = new char[RunTile.COLUMNS];
            for (int c = 0; c < RunTile.COLUMNS; c++) {
                int at = data.readUnsignedShort();
                if (at >= tintNames.length) {
                    throw new Corrupt("A column of a tile file names no tint");
                }
                tints[c] = tintNames[at];
            }
            try {
                return TileRuns.of(level, originX, originZ, floorY, ceilingY, counts, runs, tints);
            } catch (IllegalArgumentException bad) {
                throw new Corrupt("A tile file's runs do not make a tile: " + bad.getMessage());
            }
        } catch (EOFException cut) {
            throw new Corrupt("A tile file's body ends early");
        }
    }

    private static int count(int count, int most) throws Corrupt {
        if (count < 0 || count > most) {
            throw new Corrupt("A tile file lists " + count + " names");
        }
        return count;
    }
}

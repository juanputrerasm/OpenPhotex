package openphotex.model;

import java.util.Arrays;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * Writes an MRGL .BIN from what {@link BinParser#parseBin} reads back: raw vertex words, and faces grouped under the
 * texture, material and facet opcode they are drawn with. The stored normal and plane term of each face are derived
 * from the vertex words. Ports {@code src/model/bin-write.ts}, which lists the records written.
 */
public final class BinWriter {
    private BinWriter() {}

    private static final int FIXED = 65536;
    /** Names up to this many bytes fit an MRGL_TEXTURE record; longer ones get TEXTURE64. */
    private static final int SHORT_TEXTURE_BYTES = 15;

    /**
     * MRGL_MATERIAL, in the units {@link BinModel.Material} reads back. Null fields take the default of a plain lit
     * material: {@code baseAlpha} 1, {@code specPower} 32, {@code tint} 1, 1, 1, the rest 0.
     */
    public record BinWriteMaterial(
            long flags, Double reflectivity, Double fresnelBias, Double fresnelStrength, Double baseAlpha, Double specPower,
            Double emissive, double[] tint, Integer alphaRef, Integer translucency) {

        /** The defaults under {@code flags}. */
        public BinWriteMaterial(long flags) {
            this(flags, null, null, null, null, null, null, null, null, null);
        }

        /** A material as read. */
        public static BinWriteMaterial of(BinModel.Material m) {
            return new BinWriteMaterial(m.flags(), m.reflectivity(), m.fresnelBias(), m.fresnelStrength(), m.baseAlpha(),
                    m.specPower(), m.emissive(), m.tint(), m.alphaRef(), m.translucency());
        }
    }

    /**
     * MRGL_MATERIAL2.
     *
     * @param normalStrength null for 1
     * @param reserved five words; null or short for zeros
     */
    public record BinWriteMaterial2(long flags2, Double normalStrength, int[] reserved) {
        /** A material as read. */
        public static BinWriteMaterial2 of(BinModel.Material2 m) {
            return new BinWriteMaterial2(m.flags2(), m.normalStrength(), m.reserved());
        }
    }

    /**
     * One face.
     *
     * @param vertexIndices zero-based, into the model's vertices
     * @param u raw 16.16 texels as {@link BinParser#parseBin} returns them, rounded when written; null or short for zeros
     * @param v like {@code u}
     */
    public record BinWriteFace(int[] vertexIndices, double[] u, double[] v) {
        /** A face as read. */
        public static BinWriteFace of(BinModel.Face f) {
            return new BinWriteFace(f.vertexIndices(), doubles(f.u()), doubles(f.v()));
        }
    }

    /**
     * Faces drawn the same way.
     *
     * @param texture the texture in effect; a record is written only when it differs from the previous group's
     * @param opcode one of {@link BinParser#BIN_MAPPED_FACETS} or {@link BinParser#BIN_UNMAPPED_FACETS}
     * @param material null for none
     * @param material2 null for none
     */
    public record BinWriteGroup(
            String texture, int opcode, BinWriteMaterial material, BinWriteMaterial2 material2, List<BinWriteFace> faces) {}

    /**
     * A model to write.
     *
     * @param magnify the MRGL_MAGNIFY power; null for 65536
     * @param vertices raw vertex words, three per vertex; rounded when written
     */
    public record BinWriteModel(Long magnify, double[] vertices, List<BinWriteGroup> groups) {
        /** With the vertex words as {@link BinParser#parseBin} returns them. */
        public BinWriteModel(Long magnify, int[] vertices, List<BinWriteGroup> groups) {
            this(magnify, doubles(vertices), groups);
        }
    }

    /**
     * What was written.
     *
     * @param degenerateFaces faces left out because their first three corners have no area
     */
    public record BinWriteResult(byte[] bytes, int degenerateFaces) {}

    private static double[] doubles(int[] values) {
        return Arrays.stream(values).asDoubleStream().toArray();
    }

    /**
     * Write an MRGL .BIN.
     *
     * @throws OpenPhotexException (code {@code RangeError}) for a facet opcode parseBin does not read, a face with fewer
     *     than three corners, a vertex index outside the model, or a texture name windows-1252 cannot store
     */
    public static BinWriteResult writeBin(BinWriteModel model) {
        double[] vertices = model.vertices();
        int vertexCount = vertices.length / 3;
        Words out = new Words();
        out.word(Mrgl.MAGNIFY).word(model.magnify() == null ? FIXED : model.magnify()).word(Mrgl.VLIST).word(0).word(vertexCount);
        for (int i = 0; i < vertexCount * 3; i++) out.rounded(vertices[i]);

        int degenerateFaces = 0;
        String texture = null;
        for (BinWriteGroup group : model.groups()) {
            boolean mapped = BinParser.BIN_MAPPED_FACETS.contains(group.opcode());
            if (!mapped && !BinParser.BIN_UNMAPPED_FACETS.contains(group.opcode())) {
                throw OpenPhotexException.range("MRGL record " + group.opcode() + " is not a facet this writer emits.");
            }
            if (!group.texture().equals(texture)) {
                // One byte per letter, as parseBin reads them.
                int bad = Windows1252.firstUnencodable(group.texture());
                if (bad >= 0) {
                    throw OpenPhotexException.range("\"" + group.texture().charAt(bad) + "\" cannot be written in a texture name (windows-1252).");
                }
                byte[] name = Windows1252.encode(group.texture());
                boolean wide = name.length > SHORT_TEXTURE_BYTES;
                out.word(wide ? Mrgl.TEXTURE64 : Mrgl.TEXTURE).word(0).fixedString(name, wide ? 64 : 16);
                texture = group.texture();
            }
            if (group.material() != null) writeMaterial(out, group.material());
            if (group.material2() != null) writeMaterial2(out, group.material2());
            for (BinWriteFace face : group.faces()) {
                int[] indices = face.vertexIndices();
                if (indices.length < 3) {
                    throw OpenPhotexException.range("A BIN face needs at least three corners, got " + indices.length + ".");
                }
                for (int index : indices) {
                    if (index < 0 || index >= vertexCount) {
                        throw OpenPhotexException.range("Vertex index " + index + " is outside the model's " + vertexCount + " vertices.");
                    }
                }
                int[] normal = binFaceNormal(vertices, indices);
                if (normal == null) {
                    degenerateFaces++;
                    continue;
                }
                out.word(group.opcode()).word(indices.length).word(normal[0]).word(normal[1]).word(normal[2])
                        .word(binPlaneTerm(normal, vertices, indices[0]));
                for (int k = 0; k < indices.length; k++) {
                    out.word(indices[k]);
                    if (mapped) out.rounded(orZero(face.u(), k)).rounded(orZero(face.v(), k));
                }
            }
        }
        out.word(Mrgl.EOL);
        return new BinWriteResult(out.finish(), degenerateFaces);
    }

    private static double orZero(double[] values, int k) {
        return values == null || k >= values.length ? 0 : values[k];
    }

    /**
     * The stored normal, 16.16, from the face's first three corners: the plain cross product of the words as stored.
     * Null when the corners have no area.
     */
    public static int[] binFaceNormal(double[] vertices, int[] indices) {
        int a = indices[0] * 3;
        int b = indices[1] * 3;
        int c = indices[2] * 3;
        double ux = vertices[b] - vertices[a];
        double uy = vertices[b + 1] - vertices[a + 1];
        double uz = vertices[b + 2] - vertices[a + 2];
        double vx = vertices[c] - vertices[a];
        double vy = vertices[c + 1] - vertices[a + 1];
        double vz = vertices[c + 2] - vertices[a + 2];
        double nx = uy * vz - uz * vy;
        double ny = uz * vx - ux * vz;
        double nz = ux * vy - uy * vx;
        double length = Js.hypot(nx, ny, nz);
        if (length == 0 || Double.isNaN(length)) return null;
        return new int[] {
            (int) Js.round(nx / length * FIXED), (int) Js.round(ny / length * FIXED), (int) Js.round(nz / length * FIXED),
        };
    }

    /** {@link #binFaceNormal(double[], int[])} of vertex words as read. */
    public static int[] binFaceNormal(int[] vertices, int[] indices) {
        double[] corners = new double[9];
        for (int i = 0; i < 9; i++) corners[i] = vertices[indices[i / 3] * 3 + i % 3];
        return binFaceNormal(corners, new int[] {0, 1, 2});
    }

    /**
     * The fourth word of a facet header: the stored normal dotted with the face's first corner, in the file's units,
     * wrapped to 32 bits.
     */
    public static int binPlaneTerm(int[] normal, double[] vertices, int firstIndex) {
        int at = firstIndex * 3;
        return Js.toInt32(Js.round(normal[0] * vertices[at] + normal[1] * vertices[at + 1] + normal[2] * vertices[at + 2]));
    }

    /** {@link #binPlaneTerm(int[], double[], int)} of vertex words as read. */
    public static int binPlaneTerm(int[] normal, int[] vertices, int firstIndex) {
        int at = firstIndex * 3;
        return binPlaneTerm(normal, new double[] {vertices[at], vertices[at + 1], vertices[at + 2]}, 0);
    }

    private static void writeMaterial(Words out, BinWriteMaterial m) {
        double[] tint = m.tint() == null ? new double[] {1, 1, 1} : m.tint();
        out.word(Mrgl.MATERIAL).word(m.flags())
                .fixed(m.reflectivity(), 0).fixed(m.fresnelBias(), 0).fixed(m.fresnelStrength(), 0)
                .fixed(m.baseAlpha(), 1).fixed(m.specPower(), 32).fixed(m.emissive(), 0)
                .fixed(tint[0], 0).fixed(tint[1], 0).fixed(tint[2], 0)
                .word((m.translucency() == null ? 0 : m.translucency()) << 16 | (m.alphaRef() == null ? 0 : m.alphaRef()) & 0xFFFF);
    }

    private static void writeMaterial2(Words out, BinWriteMaterial2 m) {
        out.word(Mrgl.MATERIAL2).word(m.flags2()).fixed(m.normalStrength(), 1);
        for (int i = 0; i < 5; i++) out.word(m.reserved() == null || i >= m.reserved().length ? 0 : m.reserved()[i]);
    }

    /** Little-endian 32-bit words, grown as needed. */
    private static final class Words {
        private byte[] buffer = new byte[4096];
        private int length;

        /** The low 32 bits. */
        Words word(long value) {
            reserve(4);
            Bytes.putI32(buffer, length, (int) value);
            length += 4;
            return this;
        }

        /** Rounded, then wrapped to 32 bits. */
        Words rounded(double value) {
            return word(Js.toInt32(Js.round(value)));
        }

        Words fixed(Double value, double otherwise) {
            return rounded((value == null ? otherwise : value) * FIXED);
        }

        /** {@code bytes} cut to {@code width - 1} and NUL-padded to {@code width}. */
        Words fixedString(byte[] bytes, int width) {
            reserve(width);
            System.arraycopy(bytes, 0, buffer, length, Math.min(bytes.length, width - 1));
            length += width;
            return this;
        }

        byte[] finish() {
            return Arrays.copyOf(buffer, length);
        }

        private void reserve(int bytes) {
            if (length + bytes > buffer.length) buffer = Arrays.copyOf(buffer, Math.max(buffer.length * 2, length + bytes));
        }
    }
}

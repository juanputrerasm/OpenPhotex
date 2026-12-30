package openphotex.nocturne;

import java.util.ArrayList;
import java.util.List;

/** Nocturne's deformable character models ({@code .DFM}). Ports {@code src/nocturne/dfm.ts}. */
public final class NocturneDfm {
    private NocturneDfm() {}

    /** A bone's hold on a vertex, and the vertex's place in that bone's space. */
    public record DfmInfluence(double bone, double weight, double[] position) {}

    /**
     * @param vertices three vertex indices
     * @param uv {@code [u, v]} for each
     */
    public record DfmTriangle(double texture, double[] vertices, double[][] uv) {}

    /**
     * A level of detail.
     *
     * @param vertices each vertex's influences
     * @param triangles the triangles, then the cap triangles
     * @param capTriangleParts for each cap triangle, the part whose cut surface it closes
     */
    public record DfmLod(
            double vertexCount, double triangleCount, double capTriangleCount, double pixelHeight, boolean shadowOnly,
            List<List<DfmInfluence>> vertices, List<DfmTriangle> triangles, int[] capTriangleParts) {}

    public record DfmPartLod(double triangleCount, double capTriangleCount) {}

    public record DfmPart(String name, double dominantBone, int[] adjacentParts, List<DfmPartLod> lods) {}

    /**
     * @param skeleton the .SKL file
     * @param textures {@code textureCount} names for each of the {@code textureSetCount} sets
     */
    public record DfmModel(
            int version, double textureSetCount, double textureCount, double boneCount, String skeleton, List<DfmLod> lods, List<DfmPart> parts,
            List<String> textures, List<double[]> boneOrigins, double[] rootOffsetScale, double[] bias, int[] partForBone) {}

    /** @param name for the error messages */
    public static DfmModel parseDfm(byte[] bytes, String name) {
        NocturneText r = NocturneText.dataLines(bytes, name);
        long version = r.count("version");
        if (version != 7) throw r.error(": unsupported DFM version " + version + ".");
        double[] counts = r.nums("counts", 5);
        double lodCount = counts[0];
        double boneCount = counts[3];
        List<double[]> headers = NocturneText.list(lodCount, () -> r.nums("LOD", 5));
        String skeleton = r.next("skeleton file");
        List<DfmPart> parts = new ArrayList<>();
        for (int i = 0; i < counts[4]; i++) parts.add(part(r, i, lodCount));

        for (double[] h : headers) NocturneText.arrayLength(h[2]);
        List<List<List<DfmInfluence>>> vertices = new ArrayList<>();
        for (double[] h : headers) {
            List<List<DfmInfluence>> list = new ArrayList<>();
            for (long i = 0; i < h[0]; i++) list.add(influences(r));
            vertices.add(list);
        }
        List<List<DfmTriangle>> triangles = new ArrayList<>();
        for (double[] h : headers) {
            List<DfmTriangle> list = new ArrayList<>();
            for (long i = 0; i < h[1] + h[2]; i++) {
                double[] v = r.nums("triangle", 10);
                list.add(new DfmTriangle(v[0], new double[] {v[1], v[4], v[7]}, new double[][] {{v[2], v[3]}, {v[5], v[6]}, {v[8], v[9]}}));
            }
            triangles.add(list);
        }
        List<DfmLod> lods = new ArrayList<>();
        for (int i = 0; i < headers.size(); i++) {
            double[] h = headers.get(i);
            int[] capParts = r.counts("cap triangle part", NocturneText.arrayLength(h[2]));
            lods.add(new DfmLod(h[0], h[1], h[2], h[3], h[4] != 0, vertices.get(i), triangles.get(i), capParts));
        }
        List<String> textures = NocturneText.list(counts[1] * counts[2], () -> r.next("texture"));
        List<double[]> boneOrigins = NocturneText.list(boneCount, () -> r.nums("bone origin", 3));
        double[] rootOffsetScale = r.nums("root offset scale", 3);
        double[] bias = r.nums("bias", 3);
        int[] partForBone = r.counts("part for bone", boneCount);
        r.done();
        return new DfmModel((int) version, counts[1], counts[2], boneCount, skeleton, lods, parts, textures, boneOrigins, rootOffsetScale, bias,
                partForBone);
    }

    private static DfmPart part(NocturneText r, int i, double lodCount) {
        List<String> header = NocturneText.csv(r.next("part " + i));
        if (header.size() < 2) throw r.error(": invalid part " + i + ".");
        int[] adjacent = r.counts("part " + i + " adjacent part", header.size() >= 3 ? NocturneText.number(header, 2) : 0);
        List<DfmPartLod> lods = NocturneText.list(lodCount, () -> {
            double[] v = r.nums("part " + i + " LOD", 2);
            return new DfmPartLod(v[0], v[1]);
        });
        return new DfmPart(NocturneText.unquote(header.get(0)), NocturneText.number(header, 1), adjacent, lods);
    }

    private static List<DfmInfluence> influences(NocturneText r) {
        long count = r.count("vertex influence count");
        List<DfmInfluence> out = new ArrayList<>();
        for (long j = 0; j < count; j++) {
            double[] v = r.nums("vertex influence", 5);
            out.add(new DfmInfluence(v[0], v[1], new double[] {v[2], v[3], v[4]}));
        }
        return out;
    }
}

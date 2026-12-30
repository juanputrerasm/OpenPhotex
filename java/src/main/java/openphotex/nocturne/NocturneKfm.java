package openphotex.nocturne;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;

/** Nocturne's keyframed models ({@code .KFM}), text (versions 5 to 8) and binary (3 and 4). Ports {@code src/nocturne/kfm.ts}. */
public final class NocturneKfm {
    private NocturneKfm() {}

    public record KfmCorner(double vertex, double u, double v) {}

    /**
     * @param type binary only, else 0
     * @param plane binary only: four words; else null
     */
    public record KfmPolygon(int type, double texture, int[] plane, List<KfmCorner> corners) {}

    public record KfmPart(double vertexCount, double polygonCount) {}

    /**
     * @param vertices three words a vertex, frame after frame
     * @param envMapOpacity a byte a polygon; empty without {@code envMapList}
     */
    public record KfmModel(
            int version, boolean binary, double vertexCount, double polygonCount, double textureCount, double partCount, double frameCount,
            boolean useCollisionList, boolean transparentPixel, boolean disableBackfaceCulling, boolean envMapList, int[] vertices,
            List<KfmPolygon> polygons, byte[] envMapOpacity, List<String> textures, List<KfmPart> parts) {}

    private static final int MAX_COUNT = 10_000_000;
    private static final int TEXTURE_NAME_SIZE = 24;

    /** @param name for the error messages */
    public static KfmModel parseKfm(byte[] bytes, String name) {
        boolean text = bytes.length > 1 && bytes[0] == '/' && bytes[1] == '/';
        return text ? parseText(bytes, name) : new Binary(bytes, name).parse();
    }

    private static KfmModel parseText(byte[] bytes, String name) {
        NocturneText r = NocturneText.dataLines(bytes, name);
        long version = r.count("version");
        if (version < 5 || version > 8) throw r.error(": unsupported text KFM version " + version + ".");
        double[] counts = r.nums("counts", 5);
        boolean useCollisionList = r.flag("collision flag");
        boolean transparentPixel = version >= 6 && r.flag("transparent-pixel flag");
        boolean disableBackfaceCulling = version >= 8 && r.flag("backface-culling flag");
        boolean envMapList = version >= 7 && r.flag("environment-map flag");
        int[] vertices = NocturneText.ints(r.rows("vertex", counts[0] * counts[4] * 3, 3));
        List<KfmPolygon> polygons = new ArrayList<>();
        for (int i = 0; i < counts[1]; i++) {
            double[] v = r.nums("polygon");
            if (v.length < 2 || (v[1] != 3 && v[1] != 4) || v.length != 2 + v[1] * 3) throw r.error(": invalid polygon " + i + ".");
            List<KfmCorner> corners = new ArrayList<>();
            for (int at = 2; at < v.length; at += 3) corners.add(new KfmCorner(v[at], v[at + 1], v[at + 2]));
            polygons.add(new KfmPolygon(0, v[0], null, corners));
        }
        int[] opacity = r.counts("environment-map opacity", NocturneText.arrayLength(envMapList ? counts[1] : 0));
        byte[] envMapOpacity = new byte[opacity.length];
        for (int i = 0; i < opacity.length; i++) envMapOpacity[i] = (byte) opacity[i];
        List<String> textures = NocturneText.list(counts[2], () -> r.next("texture"));
        List<KfmPart> parts = NocturneText.list(counts[3], () -> {
            double[] v = r.nums("part", 2);
            return new KfmPart(v[0], v[1]);
        });
        r.done();
        return new KfmModel((int) version, false, counts[0], counts[1], counts[2], counts[3], counts[4], useCollisionList, transparentPixel,
                disableBackfaceCulling, envMapList, vertices, polygons, envMapOpacity, textures, parts);
    }

    private static final class Binary {
        private final byte[] bytes;
        private final String name;
        private int offset;

        Binary(byte[] bytes, String name) {
            this.bytes = bytes;
            this.name = name;
        }

        private OpenPhotexException error(String message) {
            return OpenPhotexException.error(name + ": " + message);
        }

        private int take(int size) {
            if (offset + size > bytes.length) throw error("truncated binary KFM.");
            offset += size;
            return offset - size;
        }

        private int i32() {
            return Bytes.i32(bytes, take(4));
        }

        KfmModel parse() {
            int version = i32();
            if (version != 3 && version != 4) throw error("unsupported binary KFM version " + version + ".");
            String[] labels = {"vertices", "polygons", "textures", "parts", "frames"};
            int[] counts = new int[labels.length];
            for (int i = 0; i < counts.length; i++) counts[i] = i32();
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] < 0 || counts[i] > MAX_COUNT) throw error("invalid " + labels[i] + " count " + counts[i] + ".");
            }
            boolean useCollisionList = version >= 4 && i32() != 0;
            long words = (long) counts[0] * counts[4] * 3;
            if (words > (bytes.length - offset) / 4) throw error("truncated binary KFM.");
            int[] vertices = new int[(int) words];
            for (int i = 0; i < vertices.length; i++) vertices[i] = i32();
            List<KfmPolygon> untextured = new ArrayList<>();
            for (int i = 0; i < counts[1]; i++) untextured.add(polygon());
            List<KfmPolygon> polygons = new ArrayList<>();
            for (KfmPolygon p : untextured) polygons.add(new KfmPolygon(p.type(), i32(), p.plane(), p.corners()));
            List<String> textures = NocturneText.list(counts[2], this::textureName);
            List<KfmPart> parts = NocturneText.list(counts[3], () -> new KfmPart(i32(), i32()));
            if (offset != bytes.length) throw error(bytes.length - offset + " trailing binary KFM bytes.");
            return new KfmModel(version, true, counts[0], counts[1], counts[2], counts[3], counts[4], useCollisionList, false, false, false, vertices,
                    polygons, new byte[0], textures, parts);
        }

        /** Always four corners, the unused ones left out. */
        private KfmPolygon polygon() {
            int type = i32();
            int n = i32();
            int[] plane = {i32(), i32(), i32(), i32()};
            List<KfmCorner> corners = new ArrayList<>();
            for (int j = 0; j < 4; j++) {
                KfmCorner corner = new KfmCorner(i32(), i32(), i32());
                if (j < n) corners.add(corner);
            }
            return new KfmPolygon(type, -1, plane, corners);
        }

        /**
         * A 24-byte name, cut at its NUL. As in the TypeScript, whose pattern does not cross line ends, only a NUL after
         * the last CR or LF of the field counts.
         */
        private String textureName() {
            int at = take(TEXTURE_NAME_SIZE);
            int end = at + TEXTURE_NAME_SIZE;
            int from = end;
            while (from > at && bytes[from - 1] != '\n' && bytes[from - 1] != '\r') from--;
            return Windows1252.decode(bytes, at, Bytes.nul(bytes, from, end));
        }
    }
}

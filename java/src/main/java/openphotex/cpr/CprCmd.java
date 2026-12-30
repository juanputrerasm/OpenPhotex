package openphotex.cpr;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;
import openphotex.truck.TruckCommon.Vec3;

/**
 * CART Precision Racing's {@code .CMD}, the text high-detail car model. Ports {@code src/cpr/cmd.ts}, which documents the
 * layout. The numbers are the file's own, fixed point; axes are x lateral, y up, z forward.
 */
public final class CprCmd {
    private CprCmd() {}

    /** Positions and part centres are in 1/256 ft. */
    public static final double CMD_POSITION_SCALE = 1.0 / 256;
    /** Normals are in 1/65536; normalize after scaling. */
    public static final double CMD_NORMAL_SCALE = 1.0 / 65536;
    /** Texture coordinates are divided by this; V runs top-down. */
    public static final int CMD_UV_SCALE = 0x1000000;
    /** The face type every stock car uses. */
    public static final int CMD_FACE_TYPE = 0x29;

    private static final int MAX_COUNT = 200000;
    private static final int MAX_CORNERS = 256;
    private static final List<String> WINGS = List.of("LFWING", "RFWING", "RWING");

    public record CmdCorner(int vertexIndex, double u, double v) {}

    /** A face; {@code plane} is its four-value plane line, as written. */
    public record CmdFace(double type, double[] plane, List<CmdCorner> corners) {}

    /** A part. {@code vertices} (relative to {@code center}) and {@code normals} are three values per vertex. */
    public record CmdPart(
            String name, int vertexCount, int faceCount, Vec3 center, Vec3 angle, double[] vertices, double[] normals, List<CmdFace> faces) {}

    /**
     * A model.
     *
     * @param lowDetailCenterZ added to z to seat the model on its low-detail counterpart
     * @param textureName the material: a .RAW file name
     * @param warnings face types other than {@link #CMD_FACE_TYPE} (once each), and parts with an angle
     */
    public record CmdModel(
            String displayName, String lowDetailName, double lowDetailCenterZ, String textureName, List<CmdPart> parts, List<String> warnings) {}

    /** The parts of each wing package; the game draws one, picked from the race setup. */
    public record CmdWingPackages(List<String> roadCourse, List<String> speedway) {}

    public static CmdModel parseCprCmd(byte[] input, String sourceName) {
        return parseCprCmd(Windows1252.decode(input), sourceName);
    }

    /**
     * Parse a .CMD.
     *
     * @param sourceName the file's name, for the messages
     * @throws OpenPhotexException (code {@code Error}) naming the line when a label, count, number or index is missing or invalid
     */
    public static CmdModel parseCprCmd(String input, String sourceName) {
        List<String> lines = Stream.of(input.replace("\0", "").replace("\u001a", "").split("\n", -1)).map(Js::trim).filter(l -> !l.isEmpty()).toList();
        Cursor in = new Cursor(lines, sourceName);
        in.expect("name");
        String displayName = in.read("model name");
        in.expect("lowDetailName");
        String lowDetailName = in.read("low-detail model name");
        in.expect("lowDetailCenterZ");
        double lowDetailCenterZ = in.number("low-detail center Z");
        in.expect("material");
        String textureName = in.read("material name");
        List<CmdPart> parts = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        while (!in.done()) parts.add(part(in, warnings));
        return new CmdModel(displayName, lowDetailName, lowDetailCenterZ, textureName, parts, warnings);
    }

    private static CmdPart part(Cursor in, List<String> warnings) {
        in.expect("partName");
        String name = in.read("part name");
        in.expect("vertexCount");
        int vertexCount = in.count("vertex count");
        in.expect("faceCount");
        int faceCount = in.count("face count");
        in.expect("center");
        Vec3 center = in.vec3("part center");
        in.expect("angle");
        Vec3 angle = in.vec3("part angle");
        in.expect("vertexList");
        double[] vertices = in.vectors(vertexCount, "vertex");
        in.expect("normalList");
        double[] normals = in.vectors(vertexCount, "normal");
        in.expect("faceList");
        List<CmdFace> faces = new ArrayList<>();
        for (int f = 1; f <= faceCount; f++) {
            double[] head = in.tuple(2, "face " + f + " header");
            double[] plane = in.tuple(4, "face " + f + " plane");
            double cornerCount = head[1];
            if (!Js.isInteger(cornerCount) || cornerCount < 3 || cornerCount > MAX_CORNERS) {
                throw in.error("Invalid corner count " + Js.string(cornerCount) + " in part " + name);
            }
            List<CmdCorner> corners = new ArrayList<>();
            for (int c = 0; c < cornerCount; c++) {
                double[] corner = in.tuple(3, "face " + f + " corner");
                if (!Js.isInteger(corner[0]) || corner[0] < 0 || corner[0] >= vertexCount) {
                    throw in.error("Invalid vertex index " + Js.string(corner[0]) + " in part " + name);
                }
                corners.add(new CmdCorner((int) corner[0], corner[1], corner[2]));
            }
            faces.add(new CmdFace(head[0], plane, corners));
            String warning = "Unsupported CMD face type " + Js.string(head[0]) + ".";
            if (head[0] != CMD_FACE_TYPE && !warnings.contains(warning)) warnings.add(warning);
        }
        if (angle.x() != 0 || angle.y() != 0 || angle.z() != 0) {
            warnings.add("Part " + name + " has a non-zero angle; its rotation convention is not yet known.");
        }
        return new CmdPart(name, vertexCount, faceCount, center, angle, vertices, normals, faces);
    }

    /**
     * The parts of each wing package, or null when the model carries no alternate one. An alternate ({@code LFWING1}) counts
     * only when its unsuffixed partner exists.
     */
    public static CmdWingPackages cmdWingPackages(Collection<String> partNames) {
        List<String> road = WINGS.stream().filter(w -> partNames.contains(w) && partNames.contains(w + "1")).toList();
        if (road.isEmpty()) return null;
        List<String> speedway = new ArrayList<>();
        for (String wing : road) speedway.add(wing + "1");
        if (partNames.contains("SPDFIN")) speedway.add("SPDFIN");
        return new CmdWingPackages(road, speedway);
    }

    /**
     * Corner-index triples for a face whose corners are at {@code points}, in the coordinates they are drawn with: a fan, but a
     * quad is split along the diagonal whose triangles face the same way, and on a tie have the larger area.
     */
    public static List<int[]> cmdFaceTriangles(List<Vec3> points) {
        if (points.size() == 4) {
            List<int[]> a = List.of(new int[] {0, 1, 2}, new int[] {0, 2, 3});
            List<int[]> b = List.of(new int[] {0, 1, 3}, new int[] {1, 2, 3});
            return splitScore(points, a) >= splitScore(points, b) ? a : b;
        }
        List<int[]> fan = new ArrayList<>();
        for (int i = 1; i + 1 < points.size(); i++) fan.add(new int[] {0, i, i + 1});
        return fan;
    }

    private static double splitScore(List<Vec3> points, List<int[]> triangles) {
        List<Vec3> normals = new ArrayList<>();
        double area = 0;
        for (int[] t : triangles) {
            Vec3 a = points.get(t[0]);
            Vec3 b = points.get(t[1]);
            Vec3 c = points.get(t[2]);
            double abx = b.x() - a.x();
            double aby = b.y() - a.y();
            double abz = b.z() - a.z();
            double acx = c.x() - a.x();
            double acy = c.y() - a.y();
            double acz = c.z() - a.z();
            double x = aby * acz - abz * acy;
            double y = abz * acx - abx * acz;
            double z = abx * acy - aby * acx;
            double length = Js.hypot(x, y, z);
            if (!Js.isFinite(length) || length < 1e-8) return Double.NEGATIVE_INFINITY;
            normals.add(new Vec3(x / length, y / length, z / length));
            area += length;
        }
        Vec3 p = normals.get(0);
        Vec3 q = normals.get(1);
        return (p.x() * q.x() + p.y() * q.y() + p.z() * q.z()) * 100000 + area;
    }

    private static final class Cursor {
        private final List<String> lines;
        private final String sourceName;
        private int index;

        Cursor(List<String> lines, String sourceName) {
            this.lines = lines;
            this.sourceName = sourceName;
        }

        boolean done() {
            return index >= lines.size();
        }

        String read(String label) {
            if (done()) throw error("Missing " + label);
            return lines.get(index++);
        }

        void expect(String label) {
            String actual = read(label);
            if (!actual.equals(label)) throw error("Expected " + label + ", found " + actual);
        }

        double number(String label) {
            double value = Js.number(read(label));
            if (!Js.isFinite(value)) throw error("Invalid " + label);
            return value;
        }

        int count(String label) {
            double value = number(label);
            if (!Js.isInteger(value) || value < 0 || value > MAX_COUNT) throw error("Invalid " + label + ": " + Js.string(value));
            return (int) value;
        }

        double[] tuple(int length, String label) {
            double[] values = Stream.of(read(label).split(",", -1)).mapToDouble(Js::number).toArray();
            boolean valid = values.length == length;
            for (double v : values) valid &= Js.isFinite(v);
            if (!valid) throw error("Invalid " + label);
            return values;
        }

        Vec3 vec3(String label) {
            double[] v = tuple(3, label);
            return new Vec3(v[0], v[1], v[2]);
        }

        double[] vectors(int count, String label) {
            double[] out = new double[count * 3];
            for (int i = 0; i < count; i++) System.arraycopy(tuple(3, label + " " + (i + 1)), 0, out, i * 3, 3);
            return out;
        }

        OpenPhotexException error(String message) {
            return OpenPhotexException.error(sourceName + ": " + message + " near line " + (index + 1));
        }
    }
}

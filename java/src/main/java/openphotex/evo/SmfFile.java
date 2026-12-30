package openphotex.evo;

import static openphotex.evo.EvoFields.integer;
import static openphotex.evo.EvoFields.real;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/**
 * The 4x4 Evolution static model format, .SMF v1 to v4 ("C3DModel"): counted text blocks of vertices and faces. The model
 * is returned as the file states it: Y up, in feet, the file's winding, v running top-down, every frame. Ports
 * {@code src/evo/smf.ts}.
 */
public final class SmfFile {
    private SmfFile() {}

    private static final String SMF_MAGIC = "C3DModel";
    private static final int MAX_OBJECTS = 4096;
    private static final int MAX_VERTICES = 1 << 20;
    private static final int MAX_FACES = 1 << 20;
    /** A reduced-detail group is named after its partner with an L added; TRANSPI and TRANSPE are full detail. */
    private static final Pattern LOD_GROUP = Pattern.compile("(opaque|transp)l", Pattern.CASE_INSENSITIVE);

    /** One animation frame of a group: x, y, z and nx, ny, nz and u, v per vertex. */
    public record SmfFrame(double[] positions, double[] normals, double[] uvs) {}

    /**
     * A group's material.
     *
     * @param fields the material line's comma-separated fields, trimmed
     * @param scalars fields 0 to 2, lighting scalars whose reading is not confirmed
     * @param textureName as written, may be empty or a NULL sentinel; see {@link #smfTextureReference}
     * @param bumpForm whether the group used Evo 2's "v1" bump-material form
     * @param bumpTextureName the bump form's texture line as written (usually quoted), null without the form
     */
    public record SmfMaterial(
            List<String> fields, double[] scalars, boolean transparent, boolean reflective, String textureName, boolean bumpForm,
            String bumpTextureName) {}

    /**
     * A group.
     *
     * @param visible always true before file version 2
     * @param objectInfo the counts line's fourth field, meaning unknown
     * @param faceCount as declared; {@code indices} holds fewer when faces were invalid
     * @param lodGroup whether the name marks a reduced-detail track group (OPAQUEL, TRANSPL)
     * @param indices valid faces, three vertex indices each
     */
    public record SmfGroup(
            String name, boolean visible, double objectVersion, String objectInfo, int vertexCount, int frameCount, int faceCount,
            boolean lodGroup, SmfMaterial material, List<SmfFrame> frames, int[] indices) {}

    public record SmfModel(int fileVersion, boolean lodEnabled, double lodSwitchHeight, List<SmfGroup> groups, List<String> warnings) {}

    /** True when these bytes begin with the C3DModel magic. */
    public static boolean isSmfModel(byte[] bytes) {
        if (bytes == null || bytes.length < SMF_MAGIC.length()) return false;
        for (int i = 0; i < SMF_MAGIC.length(); i++) if (bytes[i] != SMF_MAGIC.charAt(i)) return false;
        return true;
    }

    /**
     * Parse an .SMF model. Recoverable problems go to {@code warnings}.
     *
     * @throws OpenPhotexException when the file is not a C3DModel, has an unsupported version, implausible counts, or ends
     *     inside a vertex or face block
     */
    public static SmfModel parseSmf(byte[] bytes, String sourceName) {
        return new Reader(EvoText.splitEvoLines(bytes), sourceName).model();
    }

    private static final class Reader {
        final List<String> lines;
        final String sourceName;
        final List<String> warnings = new ArrayList<>();
        int cursor;

        Reader(List<String> lines, String sourceName) {
            this.lines = lines;
            this.sourceName = sourceName;
        }

        /** The next line, trimmed, or null at the end. */
        String next() {
            return cursor < lines.size() ? Js.trim(lines.get(cursor++)) : null;
        }

        /** The next line's comma-separated fields; one empty field at the end. */
        String[] fields() {
            String line = next();
            return (line == null ? "" : line).split(",", -1);
        }

        OpenPhotexException error(String message) {
            return OpenPhotexException.error(sourceName + ": " + message);
        }

        SmfModel model() {
            if (!SMF_MAGIC.equals(next())) throw error("not a C3DModel");
            double fileVersion = integer(next());
            if (!(fileVersion >= 1 && fileVersion <= 4)) throw error("unsupported .SMF version " + Js.string(fileVersion));
            double objectCount = integer(next());
            if (!(objectCount >= 0 && objectCount <= MAX_OBJECTS)) throw error("implausible object count " + Js.string(objectCount));
            boolean lodEnabled = false;
            double lodSwitchHeight = 0;
            if (fileVersion >= 4) {
                String[] parts = fields();
                lodEnabled = !Js.trim(parts[0]).equals("0");
                lodSwitchHeight = real(part(parts, 1));
            }
            List<SmfGroup> groups = new ArrayList<>();
            for (int o = 0; o < objectCount; o++) {
                String name = next();
                if (name == null) {
                    warnings.add("ran out of lines at group " + (o + 1) + " of " + Js.string(objectCount));
                    break;
                }
                groups.add(group(name, fileVersion));
            }
            return new SmfModel((int) fileVersion, lodEnabled, lodSwitchHeight, groups, warnings);
        }

        SmfGroup group(String name, double fileVersion) {
            boolean visible = fileVersion < 2 || !"0".equals(next());
            double objectVersion = integer(next());
            String[] counts = fields();
            double vertices = integer(part(counts, 0));
            double frameCount = Math.max(1, integer(part(counts, 1)));
            double faces = integer(part(counts, 2));
            if (!(vertices >= 0 && vertices <= MAX_VERTICES) || !(faces >= 0 && faces <= MAX_FACES)) {
                throw error("implausible counts in group \"" + name + "\" (" + Js.string(vertices) + " verts, " + Js.string(faces) + " faces)");
            }
            int vertexCount = (int) vertices;

            // The bump form announces itself with a bare "v1" line before the material.
            boolean bumpForm = EvoFields.trimmed(lines, cursor).equals("v1");
            if (bumpForm) cursor++;
            List<String> material = Arrays.stream(fields()).map(Js::trim).toList();
            String bumpTextureName = bumpForm ? next() : null;
            if (bumpForm && bumpTextureName == null) bumpTextureName = "";

            List<SmfFrame> frames = new ArrayList<>();
            for (int f = 0; f < frameCount; f++) frames.add(frame(name, vertexCount));
            int[] indices = faces(name, vertexCount, (int) faces);
            return new SmfGroup(name, visible, objectVersion, counts.length > 3 ? Js.trim(counts[3]) : "", vertexCount, frames.size(), (int) faces,
                    LOD_GROUP.matcher(name).matches(),
                    new SmfMaterial(material, new double[] {real(field(material, 0, "")), real(field(material, 1, "")), real(field(material, 2, ""))},
                            !field(material, 3, "0").equals("0"), !field(material, 4, "0").equals("0"), field(material, 5, ""), bumpForm,
                            bumpTextureName),
                    frames, indices);
        }

        SmfFrame frame(String name, int vertexCount) {
            double[] positions = new double[vertexCount * 3];
            double[] normals = new double[vertexCount * 3];
            double[] uvs = new double[vertexCount * 2];
            for (int v = 0; v < vertexCount; v++) {
                String line = next();
                if (line == null) throw error("truncated vertex block in \"" + name + "\"");
                String[] p = line.split(",", -1);
                for (int k = 0; k < 3; k++) {
                    positions[v * 3 + k] = real(part(p, k));
                    normals[v * 3 + k] = real(part(p, 3 + k));
                }
                uvs[v * 2] = real(part(p, 6));
                uvs[v * 2 + 1] = real(part(p, 7));
            }
            return new SmfFrame(positions, normals, uvs);
        }

        int[] faces(String name, int vertexCount, int faceCount) {
            int[] indices = new int[faceCount * 3];
            int kept = 0;
            for (int f = 0; f < faceCount; f++) {
                String line = next();
                if (line == null) throw error("truncated face block in \"" + name + "\"");
                String[] parts = line.split(",", -1);
                boolean valid = true;
                for (int k = 0; k < 3; k++) {
                    double index = integer(part(parts, k));
                    valid &= index >= 0 && index < vertexCount;
                    indices[kept * 3 + k] = (int) index;
                }
                if (valid) kept++;
                else warnings.add("\"" + name + "\" face " + f + " indexes outside its " + vertexCount + " vertices");
            }
            return Arrays.copyOf(indices, kept * 3);
        }
    }

    private static String part(String[] parts, int i) {
        return i < parts.length ? parts[i] : null;
    }

    private static String field(List<String> fields, int i, String otherwise) {
        return i < fields.size() ? fields.get(i) : otherwise;
    }

    /**
     * A material's texture as an upper-case archive file name, without quotes; null when there is none: null, empty, or
     * NULL, NULL.RAW or NULL.TIF.
     */
    public static String smfTextureReference(String field) {
        String name = field == null ? "" : Js.upper(Js.trim(field.replace("\"", "")));
        return switch (name) {
            case "", "NULL", "NULL.RAW", "NULL.TIF" -> null;
            default -> name;
        };
    }
}

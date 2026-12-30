package openphotex.cpr;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;
import openphotex.pod.PodPaths;

/**
 * CART Precision Racing's track layer: the .TRK road surface, a 20 point cross section extruded along the track, and
 * its .TTX texture list. Ports {@code src/cpr/track.ts}, which says where each table comes from.
 */
public final class CprTrack {
    private CprTrack() {}

    /** The cross section's points, left to right: a carriageway each side of a pit grass median. */
    public static final List<String> CPR_POINT_NAMES = List.of(
            "Left unused 1", "Left unused 2", "Left tree", "Left shoulder", "Left shoulder/Curb", "Curb/Main", "Main", "Main/Pit curb",
            "Pit curb/Pit grass", "Pit grass", "Pit grass", "Pit grass/Pit curb", "Pit curb/Main", "Main", "Main/Curb",
            "Curb/Right shoulder", "Right shoulder", "Right tree", "Right unused 1", "Right unused 2");

    /** The role of a section between two points. Not its painted surface, which the .TTX gives per texture. */
    public static final int CPR_SLOT_OFF_TRACK = 0;
    public static final int CPR_SLOT_CURB = 1;
    public static final int CPR_SLOT_ROAD = 2;
    public static final List<String> CPR_SLOT_NAMES = List.of("Off track", "Curb", "Road");

    /** The first point of the right half. A wall below it faces right, one at or above it left. */
    public static final int CPR_CROSS_SECTION_MIDPOINT = 10;

    /** Painted surface types, by {@link CprTtxEntry#flags}. */
    public static final List<String> CPR_SURFACE_TYPES = List.of("Road", "Curb", "Grass", "Dirt", "Rocks");

    public static final List<String> CPR_WALL_TYPE_NAMES = List.of(
            "None.", "Short wall", "Tall wall", "Short wall with catch fencing", "Very tall", "Wall-catch-wall", "Wall med", "Tree");

    /** A packed texture reference: bits 0 to 11 the .TTX index, bits 12 and 13 one of the four strips in that texture. */
    public static final int CPR_TEXTURE_INDEX_MASK = 0x0FFF;
    public static final int CPR_TEXTURE_SLICE_COUNT = 4;

    /** The tree wall type: a 60 ft card, never solid. */
    public static final int CPR_TREE_WALL = 7;

    /**
     * One stacked layer of a wall.
     *
     * @param part which of the point's four wall textures, or null for the catch fence
     * @param units height in wall panels
     */
    public record CprWallLayer(Integer part, boolean fence, int units) {}

    private static final CprWallLayer FENCE = new CprWallLayer(null, true, 2);

    private static CprWallLayer part(int part) {
        return new CprWallLayer(part, false, 1);
    }

    /** How each wall type is stacked, foot first. */
    public static final Map<Integer, List<CprWallLayer>> CPR_WALL_LAYERS = Map.of(
            1, List.of(part(0)),
            2, List.of(part(0), part(1), part(2)),
            3, List.of(part(0), FENCE),
            4, List.of(part(0), part(1), part(2), part(3)),
            5, List.of(part(0), FENCE, part(1)),
            6, List.of(part(0), part(1)),
            7, List.of(new CprWallLayer(0, false, 15)));

    /** The catch fence's texture, in order of preference. Both are in STARTUP.POD, never in a .TTX. */
    public static final List<String> CPR_CATCH_FENCE_NAMES = List.of("ART/CATCH3D.RAW", "ART/CATCH.RAW");

    /**
     * One track record: a cross section, and the stretch from it to the next record. Lengths are feet.
     *
     * @param segmentTypes per section, {@code CPR_SLOT_*}
     * @param points {@code [x, altitude, along]}
     * @param textureIndexes per section, the packed reference ({@link #cprTextureIndex})
     * @param textureCoordinates per section, {@code index,u1,u2,u3,u4} as written
     * @param wallTypes per point, {@link #CPR_WALL_TYPE_NAMES}
     * @param wallTextures per point, a packed reference per wall part
     * @param pointOffsets each point's lateral offset from the centreline
     */
    public record CprTrackSurface(
            double curveFlag, double[] anchor, double[] segmentTypes, double[][] points, double[] textureIndexes,
            double[][] textureCoordinates, double[] wallTypes, double[][] wallTextures, double[] normal, double[] pointOffsets,
            double altitude, double grade, double interpolatedGrade, double width, double interpolatedWidth, double[] heightOffsets) {}

    /** A texture's normalized archive path and its painted surface type ({@link #CPR_SURFACE_TYPES}). */
    public record CprTtxEntry(String name, double flags) {}

    /**
     * A parsed .TRK.
     *
     * @param trackCount the record count as stated; {@code surfaces} is shorter when a record is malformed
     * @param background the terrain heightfield .RAW as written, or null
     * @param length the lap length in feet, or null
     */
    public record CprTrk(double trackCount, String background, Double scale, Double length, List<CprTrackSurface> surfaces) {}

    /** An inclusive range of sections; empty when {@code first > last}. */
    public record CprSlotRange(int first, int last) {}

    /** What one of a track's AI courses is for; {@code lap} is whether it closes into a full lap. */
    public record CprCoursePurpose(String name, String detail, boolean lap) {}

    public static final List<CprCoursePurpose> CPR_COURSE_PURPOSES = List.of(
            new CprCoursePurpose("AI line 1", "racing line, full lap", true),
            new CprCoursePurpose("AI line 2", "racing line, full lap", true),
            new CprCoursePurpose("AI line 3", "racing line, full lap", true),
            new CprCoursePurpose("Pit road", "full lap through pit entry and exit, right of pit row", true),
            new CprCoursePurpose("Pit row", "pit stalls only, not a lap, left of pit row", false));

    public enum CprCheckpointRole {
        PIT_ENTRY("pitEntry"),
        PIT_SPEED_LIMIT("pitSpeedLimit"),
        PIT_SPEED_LIMIT_END("pitSpeedLimitEnd"),
        START_FINISH("startFinish"),
        GATE("gate");

        private final String text;

        CprCheckpointRole(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** The first checkpoints' roles in file order; the rest are gates. */
    public static final List<CprCheckpointRole> CPR_CHECKPOINT_ROLES = List.of(
            CprCheckpointRole.PIT_ENTRY, CprCheckpointRole.PIT_SPEED_LIMIT, CprCheckpointRole.PIT_SPEED_LIMIT_END, CprCheckpointRole.START_FINISH);

    /** The .TTX index of a packed reference. */
    public static int cprTextureIndex(double value) {
        return Js.toInt32(value) & CPR_TEXTURE_INDEX_MASK;
    }

    /** The strip, 0 to 3 from the top, of a packed reference. */
    public static int cprTextureSlice(double value) {
        return Js.toInt32(value) >> 12 & CPR_TEXTURE_SLICE_COUNT - 1;
    }

    /** A stored u (16.16 over 0..256) as a texture coordinate. */
    public static double cprTextureU(double fixed) {
        return fixed / 65536 / 256;
    }

    /** The layers of a wall type, or null for none. */
    static List<CprWallLayer> wallLayers(double wallType) {
        return Js.isInteger(wallType) ? CPR_WALL_LAYERS.get((int) wallType) : null;
    }

    public static CprTrk parseCprTrk(byte[] input) {
        return parseCprTrk(Windows1252.decode(input));
    }

    /**
     * Parse a .TRK: labelled text, every value on the line after its name. A record that breaks the order of labels
     * ends the list.
     *
     * @return null when the file has no track count
     */
    public static CprTrk parseCprTrk(String input) {
        List<String> lines = toLines(input);
        int countLabel = lines.indexOf("CRaceTrack.trackCount");
        if (countLabel < 0 || countLabel + 1 >= lines.size()) return null;
        double trackCount = parseIntValue(at(lines, countLabel + 1), 0);
        int cursor = countLabel + 2;
        while (cursor < lines.size() && !lines.get(cursor).equals("pointCount")) cursor++;
        String background = header(lines, "trackBackground", cursor);
        String scale = header(lines, "scale", cursor);
        String length = header(lines, "length", cursor);

        List<CprTrackSurface> surfaces = new ArrayList<>();
        SurfaceReader reader = new SurfaceReader(lines, cursor);
        for (int i = 0; i < trackCount; i++) {
            CprTrackSurface surface = reader.read();
            if (surface == null) break;
            surfaces.add(surface);
        }
        return new CprTrk(trackCount, background, scale == null ? null : (Double) parseFloatValue(scale, 0),
                length == null ? null : (Double) parseFloatValue(length, 0), surfaces);
    }

    private static String header(List<String> lines, String label, int end) {
        int at = lines.indexOf("CRaceTrack." + label);
        return at >= 0 && at + 1 < end ? lines.get(at + 1) : null;
    }

    public static List<CprTtxEntry> parseCprTtx(byte[] input) {
        return parseCprTtx(Windows1252.decode(input));
    }

    /** Parse a .TTX: a count, then {@code name,surfaceType} per texture. Entries without a name are skipped. */
    public static List<CprTtxEntry> parseCprTtx(String input) {
        List<String> lines = toLines(input);
        double count = parseIntValue(at(lines, 0), 0);
        List<CprTtxEntry> out = new ArrayList<>();
        for (int i = 0; i < count && i + 1 < lines.size(); i++) {
            String[] parts = lines.get(i + 1).split(",", -1);
            String name = PodPaths.normalizePodPath(parts[0]);
            if (!name.isEmpty()) out.add(new CprTtxEntry(name, parts.length > 1 ? parseIntValue(parts[1], 0) : 0));
        }
        return out;
    }

    /** Whether a section has no width: its points' offsets agree or, without offsets, their positions. */
    public static boolean isDegenerateSlot(CprTrackSurface surface, int lane) {
        double[] offsets = surface.pointOffsets();
        if (offsets.length > lane + 1) return offsets[lane] == offsets[lane + 1];
        double[][] points = surface.points();
        if (lane + 1 >= points.length) return true;
        double[] a = points[lane];
        double[] b = points[lane + 1];
        for (int k = 0; k < 3; k++) {
            if (k < a.length != k < b.length || (k < a.length && a[k] != b[k])) return false;
        }
        return true;
    }

    /** {@code [x, along]} halfway between the points either side of the midpoint, or null without points. */
    private static double[] sectionCentre(CprTrackSurface surface) {
        double[][] points = surface.points();
        if (points.length == 0) return null;
        double[] a = points.length >= CPR_CROSS_SECTION_MIDPOINT ? points[CPR_CROSS_SECTION_MIDPOINT - 1] : points[0];
        double[] b = points.length > CPR_CROSS_SECTION_MIDPOINT ? points[CPR_CROSS_SECTION_MIDPOINT] : a;
        return new double[] {(at(a, 0) + at(b, 0)) / 2, (at(a, 2) + at(b, 2)) / 2};
    }

    private static double at(double[] a, int i) {
        return i < a.length ? a[i] : Double.NaN;
    }

    /**
     * Whether the last record's stretch runs on into the first: the gap between them is at most 1.5 times the longest
     * stretch, and in the track's direction. The file does not say.
     */
    public static boolean cprTrackIsClosed(List<CprTrackSurface> surfaces) {
        int n = surfaces == null ? 0 : surfaces.size();
        if (n < 3) return false;
        double[][] c = new double[n][];
        for (int i = 0; i < n; i++) {
            c[i] = sectionCentre(surfaces.get(i));
            if (c[i] == null) return false;
        }
        double longest = 0;
        for (int i = 0; i + 1 < n; i++) {
            double length = Math.hypot(c[i + 1][0] - c[i][0], c[i + 1][1] - c[i][1]);
            if (length > longest) longest = length;
        }
        double[] last = c[n - 1];
        double gapX = c[0][0] - last[0];
        double gapZ = c[0][1] - last[1];
        double gap = Math.hypot(gapX, gapZ);
        if (gap < 1 || gap > longest * 1.5) return false;
        return (last[0] - c[n - 2][0]) * gapX + (last[1] - c[n - 2][1]) * gapZ > 0;
    }

    /** The {@code [from, to]} records of every stretch, in order; the last closes a closed track. */
    public static List<int[]> cprSegmentPairs(List<CprTrackSurface> surfaces) {
        int n = surfaces == null ? 0 : surfaces.size();
        List<int[]> pairs = new ArrayList<>();
        for (int i = 0; i + 1 < n; i++) pairs.add(new int[] {i, i + 1});
        if (cprTrackIsClosed(surfaces)) pairs.add(new int[] {n - 1, 0});
        return pairs;
    }

    /** The sections the game draws: those between the outermost wall of each half, or to the end without one. */
    public static CprSlotRange cprVisibleSlots(CprTrackSurface surface) {
        int pointCount = surface == null ? 0 : surface.points().length;
        int first = 0;
        int last = pointCount - 2;
        for (int point = 0; point < CPR_CROSS_SECTION_MIDPOINT && point < pointCount; point++) {
            if (hasWall(surface, point)) {
                first = point;
                break;
            }
        }
        for (int point = pointCount - 1; point >= CPR_CROSS_SECTION_MIDPOINT; point--) {
            if (hasWall(surface, point)) {
                last = point - 1;
                break;
            }
        }
        return new CprSlotRange(first, last);
    }

    private static boolean hasWall(CprTrackSurface surface, int point) {
        return point < surface.wallTypes().length && wallLayers(surface.wallTypes()[point]) != null;
    }

    /** A checkpoint's role from its place in the file. A track with fewer than four has only gates. */
    public static CprCheckpointRole cprCheckpointRole(int sequence, int count) {
        int named = CPR_CHECKPOINT_ROLES.size();
        return count < named || sequence < 0 || sequence >= named ? CprCheckpointRole.GATE : CPR_CHECKPOINT_ROLES.get(sequence);
    }

    /** Whether a checkpoint is in the pit lane, so no part of a lap. */
    public static boolean isCprPitCheckpoint(CprCheckpointRole role) {
        return role == CprCheckpointRole.PIT_ENTRY || role == CprCheckpointRole.PIT_SPEED_LIMIT || role == CprCheckpointRole.PIT_SPEED_LIMIT_END;
    }

    /** Reads one record after another. */
    private static final class SurfaceReader {
        private final List<String> lines;
        private int index;

        SurfaceReader(List<String> lines, int index) {
            this.lines = lines;
            this.index = index;
        }

        private boolean is(int i, String label) {
            return label.equals(at(lines, i));
        }

        /**
         * The {@code count} lines below {@code label}, stepping past them; null when the label is not here, or the block
         * runs past the file, after which no label can follow.
         */
        private List<String> block(String label, double count) {
            if (!is(index, label)) return null;
            if (count > 4294967295.0) throw OpenPhotexException.range("Invalid array length");
            if (index + 1 + count > lines.size()) return null;
            List<String> out = lines.subList(index + 1, index + 1 + (int) count);
            index += 1 + out.size();
            return out;
        }

        /** The next record, or null when it breaks the order. */
        CprTrackSurface read() {
            int start = index;
            if (start + 8 >= lines.size() || !is(start, "pointCount")) return null;
            double pointCount = parseIntValue(at(lines, start + 1), -1);
            double segmentCount = is(start + 2, "segmentCount") ? parseIntValue(at(lines, start + 3), -1) : -1;
            double curveFlag = is(start + 4, "curveFlag") ? parseIntValue(at(lines, start + 5), 0) : 0;
            if (pointCount <= 0 || segmentCount <= 0) return null;
            double[] anchor = floats(at(lines, start + 7), 3);
            index = start + 8;

            List<String> types = block("type", segmentCount);
            List<String> points = types == null ? null : block("plist", pointCount);
            List<String> textures = points == null ? null : block("!texture", segmentCount);
            List<String> walls = textures == null ? null : block("wallType", pointCount);
            List<String> wallTextures = walls == null ? null : block("wallTexture", pointCount);
            List<String> normal = wallTextures == null ? null : block("h", 1);
            List<String> offsets = normal == null ? null : block("pointOffset", pointCount);
            if (offsets == null || !is(index, "!altitude")) return null;
            double altitude = parseFloatValue(at(lines, index + 1), 0);
            double grade = is(index + 2, "grade") ? parseFloatValue(at(lines, index + 3), 0) : 0;
            double interpolatedGrade = is(index + 4, "%interpGrade") ? parseFloatValue(at(lines, index + 5), 0) : 0;
            double[] widths = floats(at(lines, index + 7), 2);
            index += 8;
            if (!is(index, "^heightOffset")) return null;
            // The last block may be cut short by the end of the file: what is missing reads as 0.
            double[] heightOffsets = new double[(int) pointCount];
            for (int i = 0; i < heightOffsets.length; i++) heightOffsets[i] = parseFloatValue(at(lines, index + 1 + i), 0);
            index += 1 + heightOffsets.length;

            double[][] textureCoordinates = textures.stream().map(CprTrack::ints).toArray(double[][]::new);
            double[] wallTypes = walls.stream().mapToDouble(v -> parseIntValue(v, 0)).toArray();
            // As the game's reader (CART.EXE 0x4473b0): the two tree points hold a tree or nothing.
            for (int tree : new int[] {2, wallTypes.length - 3}) {
                if (tree >= 0 && tree < wallTypes.length && wallTypes[tree] != CPR_TREE_WALL) wallTypes[tree] = 0;
            }
            return new CprTrackSurface(curveFlag, anchor, types.stream().mapToDouble(v -> parseIntValue(v, 0)).toArray(),
                    points.stream().map(v -> floats(v, 3)).toArray(double[][]::new),
                    Stream.of(textureCoordinates).mapToDouble(v -> v[0]).toArray(), textureCoordinates, wallTypes,
                    wallTextures.stream().map(CprTrack::ints).toArray(double[][]::new), floats(normal.get(0), 3),
                    offsets.stream().mapToDouble(v -> parseFloatValue(v, 0)).toArray(), altitude, grade, interpolatedGrade,
                    widths[0], widths.length > 1 ? widths[1] : widths[0], heightOffsets);
        }
    }

    // ---- text

    private static List<String> toLines(String text) {
        return Stream.of(text.replace('\r', '\n').split("\n", -1)).map(Js::trim).filter(line -> !line.isEmpty()).toList();
    }

    private static String at(List<String> lines, int i) {
        return i < lines.size() ? lines.get(i) : "";
    }

    private static double parseIntValue(String value, double fallback) {
        double n = Js.parseInt(value);
        return Js.isFinite(n) ? n : fallback;
    }

    private static double parseFloatValue(String value, double fallback) {
        double n = Js.parseFloat(value);
        return Js.isFinite(n) ? n : fallback;
    }

    private static double[] ints(String line) {
        return Stream.of(line.split(",", -1)).mapToDouble(v -> parseIntValue(v, 0)).toArray();
    }

    private static double[] floats(String line, int max) {
        return Stream.of(line.split(",", -1)).limit(max).mapToDouble(v -> parseFloatValue(v, 0)).toArray();
    }
}

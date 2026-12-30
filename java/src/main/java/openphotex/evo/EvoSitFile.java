package openphotex.evo;

import static openphotex.evo.EvoFields.at;
import static openphotex.evo.EvoFields.atOrNull;
import static openphotex.evo.EvoFields.integer;
import static openphotex.evo.EvoFields.integerOrZero;
import static openphotex.evo.EvoFields.line;
import static openphotex.evo.EvoFields.real;
import static openphotex.evo.EvoFields.trimmed;
import static openphotex.evo.EvoFields.triple;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.truck.TruckCommon;

/**
 * The 4x4 Evolution scene script (.SIT), version 6 (Evo 1) and 7 (Evo 2). It opens with a "version" line, which the
 * MTM-family .SIT ({@code openphotex.mtm.SitFile}) does not. Ports {@code src/evo/sit.ts}.
 *
 * <p>Positions are Evo world units on Evo axes, (x east, y up, z north); orientations are (pitch, roll, heading) in
 * radians. Every {@code double[]} has three values. Numbers read from text are doubles, integers included.
 */
public final class EvoSitFile {
    private EvoSitFile() {}

    // ---- records

    /**
     * One scene placement.
     *
     * @param schemaVersion 6 in a v6 file, the class's registered version in a v7 one, null when it has none
     * @param instanceId what a child's {@code parent} refers to: v6 {@code Box N}, v7 the number in the opening brace
     * @param bvel velocity of a moving box; null when absent
     * @param sourceFields v7: every labelled field of the instance, verbatim; null for v6
     */
    public record EvoSitBox(
            String sourceClass, Double schemaVersion, double instanceId, double[] bvel, String name, String modelName, double[] position,
            double[] orient, double[] size, Double boxType, Double boxFlags, double parent, double timePerFrame, boolean castShadowOnMe,
            Map<String, String> sourceFields) {}

    /** One starting-grid vehicle. */
    public record EvoSitVehicle(String name, double[] position, double[] orient, double courseToFollow) {}

    public record EvoCourseSegment(double[] start, double[] end, double speedLimit, double trackWidth) implements EvoAiLines.CourseRun {}

    public record EvoCourse(List<EvoCourseSegment> segments) {}

    /**
     * One point of an object path.
     *
     * @param vel the speed at the point, mph
     * @param time seconds the segment from this point takes, when over 0
     * @param pauseTime seconds the object stops here
     * @param segmentFlag 0 a curve (a cardinal spline through the neighbours), 1 a straight segment to the next point
     * @param orientFlag 1 turns the object from this point's orientation to the next's; 0 along its way
     * @param velFlag 1 holds this point's speed over the segment; 0 blends to the next point's
     * @param followTerrainFlag 1 sets the object on the ground and turns it with the ground
     * @param pointWavName a sound played at the point, empty for none (NULL.WAV)
     * @param continuousWavName a sound played along the segment, empty for none
     */
    public record EvoPathPoint(
            double[] position, double[] orient, double vel, double time, double pauseTime, double segmentFlag, double orientFlag,
            double velFlag, double followTerrainFlag, double animationFlag, double lightFlag, double AIFlag, String pointWavName,
            String continuousWavName) {}

    /**
     * An object path: one placement moved through its points.
     *
     * @param type 0 runs {@code cycles} times and stops; 1 loops
     * @param direction 0 forward round the points; 1 forward and back
     * @param time seconds the whole path takes, its pauses apart, when over 0
     * @param t where the object starts: the segment, and the fraction of it
     * @param tension the spline's, 0 a Catmull-Rom curve
     * @param stopFlag 1 holds the object until a script starts it
     * @param object the box it moves, counted from 1 in the box list (0 for an unused path)
     */
    public record EvoPath(
            double type, double direction, double cycles, double time, double pauseTimeElapsed, double t, double tension, double stopFlag,
            double collisionType, double object, List<EvoPathPoint> points) {}

    /**
     * A parsed Evo .SIT.
     *
     * @param game 1 for Evo 1 (v6), 2 for Evo 2 (v7 and later)
     * @param raceType see {@link #evoTrackTypeName}
     * @param ambientSound null without the line, as {@code weatherMask}
     * @param paths unused ones (object 0) included, in file order
     */
    public record EvoSit(
            String sourceName, double version, int game, String lvlName, String trackName, String author, double raceType,
            Double ambientSound, double trackLength, Double weatherMask, String logoName, List<EvoSitBox> boxes,
            List<EvoSitVehicle> vehicles, List<EvoCourse> courses, List<EvoPath> paths, List<String> warnings) {}

    // ---- the file

    private static final int HEADER_LVL_LINE = 2;
    private static final int HEADER_LINES = 40;

    /** True when the bytes are an Evo scene script rather than an MTM-family one. */
    public static boolean isEvoSit(byte[] bytes) {
        List<String> lines = EvoText.splitEvoLines(Arrays.copyOf(bytes, Math.min(64, bytes.length)));
        if (!Js.lower(trimmed(lines, 0)).equals("version")) return false;
        double version = Js.parseInt(trimmed(lines, 1));
        return version >= 1 && version <= 99;
    }

    /** The Evo generation a .SIT version belongs to: 1 below 7, 2 from there on. */
    public static int evoGameForSitVersion(double version) {
        return version >= 7 ? 2 : 1;
    }

    /**
     * Parse an Evo .SIT.
     *
     * @throws OpenPhotexException when the version line is not a number, or the vehicle count is negative
     */
    public static EvoSit parseEvoSit(byte[] bytes, String sourceName) {
        List<String> lines = EvoText.splitEvoLines(bytes);
        double version = Js.parseInt(trimmed(lines, 1));
        if (!Js.isFinite(version)) throw OpenPhotexException.error(sourceName + ": unreadable .SIT version line");

        String trackName = "";
        String author = "";
        String logoName = "";
        double raceType = 0;
        Double ambientSound = null;
        double trackLength = 0;
        Double weatherMask = null;
        for (int i = 0; i < Math.min(lines.size(), HEADER_LINES); i++) {
            String value = trimmed(lines, i + 1);
            switch (EvoText.evoLabel(lines.get(i))) {
                case "Race Track Name" -> trackName = value;
                case "authorName" -> author = value;
                case "Track Logo .BMP file" -> logoName = value;
                case "Track Race Type" -> raceType = integerOrZero(value);
                case "ambient sound,track length,weather mask" -> {
                    double[] n = EvoText.evoNumbers(value);
                    ambientSound = atOrNull(n, 0);
                    trackLength = at(n, 1, 0);
                    weatherMask = atOrNull(n, 2);
                }
                default -> { }
            }
        }

        List<String> warnings = new ArrayList<>();
        List<RawBox> boxes = List.of();
        int boxesAt = section(lines, "*** Boxes ***");
        if (boxesAt < 0) warnings.add(sourceName + ": no *** Boxes *** section");
        else boxes = version >= 7 ? boxesV7(lines, boxesAt, sourceName, warnings) : boxesV6(lines, boxesAt, sourceName, warnings);
        int vehiclesAt = section(lines, "*** Vehicles ***");
        int courseAt = section(lines, "*** Course ***");
        int pathsAt = section(lines, "#*** Paths ***");
        return new EvoSit(sourceName, version, evoGameForSitVersion(version), trimmed(lines, HEADER_LVL_LINE), trackName, author, raceType,
                ambientSound, trackLength, weatherMask, logoName, boxes.stream().map(RawBox::box).toList(),
                vehiclesAt < 0 ? List.of() : vehicles(lines, vehiclesAt), courseAt < 0 ? List.of() : courses(lines, courseAt),
                pathsAt < 0 ? List.of() : paths(lines, pathsAt), warnings);
    }

    private static int section(List<String> lines, String title) {
        for (int i = 0; i < lines.size(); i++) if (Js.trim(lines.get(i)).equals(title)) return i;
        return -1;
    }

    // ---- paths

    private static final Pattern PATH = Pattern.compile("Path [0-9]+ of [0-9]+");
    private static final Pattern POINT = Pattern.compile("Point [0-9]+ of [0-9]+");
    private static final Set<String> PATH_REALS = Set.of("time", "pauseTimeElapsed", "t", "tension");
    private static final Set<String> POINT_REALS = Set.of("vel", "time", "pauseTime");

    /** A path, or a point of one, being read: its values as written, by label. */
    private static final class PathLines {
        final Set<String> reals;
        final Map<String, String> values = new HashMap<>();
        final List<PathLines> points = new ArrayList<>();

        PathLines(Set<String> reals) {
            this.reals = reals;
        }

        double n(String label) {
            return reals.contains(label) ? real(values.get(label)) : integer(values.get(label));
        }

        String wav(String label) {
            String name = Js.trim(values.getOrDefault(label, ""));
            return name.equalsIgnoreCase("NULL.WAV") ? "" : name;
        }

        EvoPathPoint point() {
            return new EvoPathPoint(triple(values.get("wPos")), triple(values.get("wOrient")), n("vel"), n("time"), n("pauseTime"),
                    n("segmentFlag"), n("orientFlag"), n("velFlag"), n("followTerrainFlag"), n("animationFlag"), n("lightFlag"), n("AIFlag"),
                    wav("pointWavName"), wav("continuousWavName"));
        }

        EvoPath path() {
            return new EvoPath(n("type"), n("direction"), n("cycles"), n("time"), n("pauseTimeElapsed"), n("t"), n("tension"), n("stopFlag"),
                    n("collisionType"), n("object"), points.stream().map(PathLines::point).toList());
        }
    }

    private static List<EvoPath> paths(List<String> lines, int start) {
        List<PathLines> paths = new ArrayList<>();
        PathLines path = null;
        PathLines current = null;
        for (int i = start + 1; i < lines.size(); i++) {
            String label = EvoText.evoLabel(lines.get(i));
            if (label.isEmpty()) continue;
            if (label.equals("pathCount")) {
                i++;
            } else if (PATH.matcher(label).lookingAt()) {
                path = new PathLines(PATH_REALS);
                current = path;
                paths.add(path);
            } else if (path == null) {
                continue;
            } else if (POINT.matcher(label).lookingAt()) {
                current = new PathLines(POINT_REALS);
                path.points.add(current);
            } else {
                String value = line(lines, ++i);
                current.values.put(label, value == null ? "" : value);
            }
        }
        return paths.stream().map(PathLines::path).toList();
    }

    // ---- vehicles

    private static final Pattern VEHICLE = numbered("Vehicle");

    /** {@code /^<name>\s+(\d+)\s+of\s+\d+/i}. */
    private static Pattern numbered(String name) {
        return Pattern.compile(name + EvoFields.SPACE + "+([0-9]+)" + EvoFields.SPACE + "+of" + EvoFields.SPACE + "+[0-9]+", Pattern.CASE_INSENSITIVE);
    }

    private static List<EvoSitVehicle> vehicles(List<String> lines, int start) {
        List<Map<String, String>> vehicles = new ArrayList<>();
        Map<String, String> current = null;
        for (int i = start + 2; i < lines.size(); i++) {
            String text = Js.trim(lines.get(i));
            if (text.startsWith("***")) break;
            if (VEHICLE.matcher(text).lookingAt()) {
                current = new HashMap<>();
                vehicles.add(current);
                continue;
            }
            if (current == null || text.isEmpty()) continue;
            String label = EvoText.evoLabel(text);
            switch (label) {
                case "staticName", "wPos", "wOrient", "ap.courseToFollow" -> current.put(label, trimmed(lines, ++i));
                default -> { }
            }
        }
        double declared = integerOrZero(trimmed(lines, start + 1));
        // The TypeScript sets the array's length to the count.
        if (declared < 0) throw OpenPhotexException.range("Invalid array length");
        return vehicles.stream().limit(declared == 0 ? vehicles.size() : (long) declared)
                .map(v -> new EvoSitVehicle(EvoText.evoUnquote(v.get("staticName")), triple(v.get("wPos")), triple(v.get("wOrient")),
                        integerOrZero(v.get("ap.courseToFollow")))).toList();
    }

    // ---- boxes

    private static final Pattern BOX = numbered("Box");
    private static final Pattern OPENING = Pattern.compile("\\{" + EvoFields.SPACE + "*([0-9]+)" + EvoFields.SPACE + "+([A-Za-z0-9_]+)");
    private static final Pattern SPACES = Pattern.compile(EvoFields.SPACE + "+");

    /** A placement being read; {@code fields} go by their v7 names, {@code bvel} and {@code type,flags} by their v6 ones. */
    private record RawBox(String sourceClass, Double schemaVersion, double instanceId, Map<String, String> fields, Map<String, String> sourceFields) {
        EvoSitBox box() {
            double[] typeFlags = EvoText.evoNumbers(fields.get("type,flags"));
            return new EvoSitBox(sourceClass, schemaVersion, instanceId, tripleOrNull(fields.get("bvel")), fields.getOrDefault("name", ""),
                    Js.trim(fields.getOrDefault("staticName", "")), triple(fields.get("wPos")), triple(fields.get("wOrient")),
                    tripleOrNull(fields.get("size")), atOrNull(typeFlags, 0), atOrNull(typeFlags, 1), integerOrZero(fields.get("parent")),
                    Js.orZero(Js.parseFloat(fields.getOrDefault("timePerFrame", "0"))),
                    !Js.trim(fields.getOrDefault("castShadowOnMe", "0")).equals("0"), sourceFields);
        }
    }

    private static double[] tripleOrNull(String value) {
        double[] parts = EvoText.evoNumbers(value);
        return parts.length == 3 ? parts : null;
    }

    private static void checkCount(double declared, List<RawBox> boxes, String sourceName, List<String> warnings) {
        if (declared != 0 && boxes.size() != declared) {
            warnings.add(sourceName + ": .SIT declares " + Js.string(declared) + " boxes, read " + boxes.size());
        }
    }

    /** v6: a count, then {@code Box N of M} records of alternating label and value lines. */
    private static List<RawBox> boxesV6(List<String> lines, int start, String sourceName, List<String> warnings) {
        List<RawBox> boxes = new ArrayList<>();
        Map<String, String> fields = null;
        for (int i = start + 2; i < lines.size(); i++) {
            String text = Js.trim(lines.get(i));
            if (text.startsWith("***")) break;
            Matcher header = BOX.matcher(text);
            if (header.lookingAt()) {
                fields = new HashMap<>();
                boxes.add(new RawBox("Box", 6.0, Js.parseInt(header.group(1)), fields, null));
                continue;
            }
            if (fields == null) continue;
            String label = EvoText.evoLabel(text);
            switch (label) {
                case "model" -> fields.put("staticName", trimmed(lines, ++i));
                case "wPos", "wOrient", "type,flags", "parent", "timePerFrame", "castShadowOnMe", "bvel" -> fields.put(label, trimmed(lines, ++i));
                case "priority", "mass", "p,q,r" -> i++;
                case "sound effect entries" -> i += 2;
                default -> { }
            }
        }
        checkCount(integerOrZero(trimmed(lines, start + 1)), boxes, sourceName, warnings);
        return boxes;
    }

    /**
     * v7: a class registry, a name list, then {@code { N ClassName ... } ClassName} instances whose every line names its
     * field in a comment.
     */
    private static List<RawBox> boxesV7(List<String> lines, int start, String sourceName, List<String> warnings) {
        Map<String, Double> registry = new HashMap<>();
        double declared = 0;
        int dataAt = -1;
        for (int i = start + 1; i < lines.size() && dataAt < 0; i++) {
            switch (Js.trim(lines.get(i))) {
                case "// boxTypeList" -> {
                    // Clamped: a negative count would step back to this line for ever.
                    int count = (int) Math.min(lines.size(), Math.max(0, integerOrZero(trimmed(lines, i + 1))));
                    for (int t = 0; t < count; t++) {
                        String[] parts = SPACES.split(trimmed(lines, i + 2 + t), -1);
                        if (parts.length >= 2) registry.put(parts[0], integerOrZero(parts[1]));
                    }
                    i += 1 + count;
                }
                case "// boxCount" -> declared = integerOrZero(trimmed(lines, ++i));
                case "// Box data list" -> dataAt = i + 1;
                default -> { }
            }
        }
        if (dataAt < 0) {
            warnings.add(sourceName + ": v7 .SIT has no \"// Box data list\"");
            return List.of();
        }

        List<RawBox> boxes = new ArrayList<>();
        for (int i = dataAt; i < lines.size(); i++) {
            String text = Js.trim(lines.get(i));
            if (text.startsWith("***")) break;
            if (!text.startsWith("{")) continue;
            Matcher opening = OPENING.matcher(text);
            boolean named = opening.lookingAt();
            String sourceClass = named ? opening.group(2) : "unknown";
            Map<String, String> fields = new HashMap<>();
            Map<String, String> sourceFields = new LinkedHashMap<>();
            for (i++; i < lines.size() && !Js.trim(lines.get(i)).startsWith("}"); i++) {
                EvoText.EvoFieldLine line = EvoText.evoFieldLine(lines.get(i));
                String field = line.field();
                if (field == null || field.isEmpty()) continue;
                TruckCommon.setField(sourceFields, field, line.value());
                switch (field) {
                    case "staticName", "name" -> fields.put(field, EvoText.evoUnquote(line.value()));
                    case "wPos", "wOrient", "size", "parent", "timePerFrame", "castShadowOnMe" -> fields.put(field, line.value());
                    // CTrain's velocity, written in bvel's (x, height, z) order.
                    case "trainVelocity" -> fields.put("bvel", line.value());
                    default -> { }
                }
            }
            if (i >= lines.size()) {
                warnings.add(sourceName + ": unterminated " + sourceClass + " instance at line " + i);
                break;
            }
            boxes.add(new RawBox(sourceClass, registry.get(sourceClass), named ? Js.parseInt(opening.group(1)) : boxes.size() + 1, fields, sourceFields));
        }
        checkCount(declared, boxes, sourceName, warnings);
        return boxes;
    }

    // ---- courses

    private static final Pattern BANNER = Pattern.compile("\\*{5,}" + EvoFields.SPACE + "*([0-9]+)");

    /** The runs of segments: each segment has a numbered banner, and a number that does not rise starts the next course. */
    private static List<EvoCourse> courses(List<String> lines, int start) {
        List<EvoCourse> courses = new ArrayList<>();
        double previous = Double.POSITIVE_INFINITY;
        for (int i = start + 1; i < lines.size(); i++) {
            String text = Js.trim(lines.get(i));
            if (text.startsWith("*** ")) break;
            Matcher banner = BANNER.matcher(text);
            if (!banner.matches()) continue;
            double index = Js.parseInt(banner.group(1));
            if (courses.isEmpty() || index <= previous) courses.add(new EvoCourse(new ArrayList<>()));
            previous = index;
            courses.get(courses.size() - 1).segments().add(segment(lines, i));
        }
        return courses;
    }

    private static EvoCourseSegment segment(List<String> lines, int banner) {
        double[] from = new double[3];
        double[] to = new double[3];
        double[] limits = new double[0];
        for (int j = banner + 1; j < Math.min(banner + 12, lines.size()); j++) {
            String label = EvoText.evoLabel(lines.get(j));
            if (label.equals("cstart")) {
                from = triple(line(lines, ++j));
            } else if (label.equals("cend")) {
                to = triple(line(lines, ++j));
            } else if (label.equals("cSpeedLimit,cTrackWidth")) {
                limits = EvoText.evoNumbers(line(lines, j + 1));
                break;
            }
        }
        return new EvoCourseSegment(from, to, at(limits, 0, 0), at(limits, 1, 0));
    }

    /**
     * The name of a "Track Race Type" code: 2 CIRCUIT, 3 RALLY, 6 MISSION, established from the stock tracks; {@code TYPE n}
     * for any other and {@code UNKNOWN} for 0.
     */
    public static String evoTrackTypeName(double raceType) {
        if (Js.orZero(raceType) == 0) return "UNKNOWN";
        if (raceType == 2) return "CIRCUIT";
        if (raceType == 3) return "RALLY";
        return raceType == 6 ? "MISSION" : "TYPE " + Js.string(raceType);
    }
}

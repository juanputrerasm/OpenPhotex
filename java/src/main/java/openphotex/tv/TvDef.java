package openphotex.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Object definitions and placements (.DEF) of Terminal Velocity, Fury3 and Hellbender: a count, the definitions, a
 * count, then one line per placement. Ports {@code src/tv/def.ts}, which describes the definition record.
 */
public final class TvDef {
    private TvDef() {}

    /** Engine angles are 16-bit fractions of a turn. */
    public static final double TR_ANGLE_TO_RAD = Math.PI * 2 / 65536;

    /** Lines after the header in the record all three games share; Hellbender's runs on past it. */
    private static final int BODY_LINES = 13;
    private static final int DESCRIPTION_OFFSET = 8;
    private static final List<String> SEPARATORS = List.of(";NewHit", "!NewAtakRet", "#New2ndweapon", "%SFX");
    private static final int[] SEPARATOR_OFFSETS = {4, 6, 9, 11};

    /**
     * One enemy or object definition. The named header values are known only when the header has its usual six
     * leading integers; else {@code logic} is -1 and the others 0.
     *
     * @param binForHydration the model to draw, upper-cased: the complex asset when it is a .BIN, else the simple one
     * @param prefix the header's leading integers
     * @param hitRadius world units; the games recompute it from the simple model at load
     * @param logic index into {@link TvTables#TV_LOGIC_NAMES}
     * @param groundOffsetY world units added to every placement's height, except by Hellbender
     * @param weapon index into {@link TvTables#TV_WEAPON_NAMES}, or null when the body line is not of the usual shape
     * @param dropChance chance of a powerup, 0 to 100, or null likewise
     * @param dropType powerup type, -1 for random, or null likewise
     */
    public record DefDefinition(
            String complexAsset, String simpleAsset, String binForHydration, double[] prefix, double hitRadius, double logic,
            double groundOffsetY, double groundOffsetX, double groundOffsetZ, String description,
            Double weapon, Double dropChance, Double dropType) {}

    /** One placement as stored. */
    public record DefPlacement(double defIndex, double strength, double x, double y, double z, double pitch, double roll, double yaw) {}

    public record DefFile(List<DefDefinition> definitions, List<DefPlacement> placements) {}

    /** Parse a .DEF, or null when its structure cannot be followed. */
    public static DefFile parseDef(byte[] input) {
        return parseDef(Windows1252.decode(input));
    }

    public static DefFile parseDef(String input) {
        String[] lines = TvText.splitLines(input);
        int idx = skipEmpty(lines, 0);
        if (idx >= lines.length) return null;
        double definitionCount = Js.parseInt(lines[idx++]);
        if (!(definitionCount >= 0)) return null;

        List<DefDefinition> definitions = new ArrayList<>();
        for (int d = 0; d < definitionCount; d++) {
            int header = idx;
            while (header < lines.length && !isHeaderLine(lines[header])) header++;
            if (header >= lines.length) return null;
            boolean fixed = isFixedRecord(lines, header);
            definitions.add(definition(lines, header, fixed ? Js.trim(lines[header + DESCRIPTION_OFFSET]) : scanDescription(lines, header)));
            // The shared lines are jumped so none is taken for a header; the scan finds where the record really ends.
            idx = skipBody(lines, header + 1 + (fixed ? BODY_LINES : 0), d == definitionCount - 1);
        }

        idx = skipEmpty(lines, idx);
        if (idx >= lines.length) return null;
        double placementCount = Js.parseInt(lines[idx++]);
        if (!(placementCount >= 0)) return null;
        List<DefPlacement> placements = new ArrayList<>();
        for (long p = 0; p < placementCount; p++) {
            idx = skipEmpty(lines, idx);
            if (idx >= lines.length) break;
            double[] v = placementValues(lines[idx++]);
            if (v != null) placements.add(new DefPlacement(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7]));
        }
        return new DefFile(definitions, placements);
    }

    /**
     * A placement's position in editor space ({@code [x, y, altitude]}). For {@code "HB"} it is rounded to whole
     * units; for the others it is exact and lifted by the definition's Y offset.
     */
    public static double[] defPlacementToEditor(DefPlacement pl, DefDefinition def, double gridSize, String origin) {
        if ("HB".equals(origin)) {
            double gx = (pl.x() / 65536 / 8 % gridSize + gridSize) % gridSize;
            double gz = (pl.z() / 65536 / 8 % gridSize + gridSize) % gridSize;
            return new double[] {Js.round(gx * 64), Js.round(gz * 64), Js.round(pl.y() / 65536 * 2)};
        }
        double[] at = TvCoords.tvPlacementToEditor(pl.x(), pl.y(), pl.z(), gridSize);
        at[2] = Math.max(0, at[2] + def.groundOffsetY() / TvCoords.TV_UNITS_PER_HEIGHT_STEP);
        return at;
    }

    private static int skipEmpty(String[] lines, int idx) {
        while (idx < lines.length && Js.trim(lines[idx]).isEmpty()) idx++;
        return idx;
    }

    /** A line whose last two fields are the complex (.BIN or .TXT) and the simple (.BIN) asset. */
    private static boolean isHeaderLine(String line) {
        String[] p = Js.lower(line).split(",", -1);
        if (p.length < 2) return false;
        String complex = Js.trim(p[p.length - 2]);
        return Js.trim(p[p.length - 1]).endsWith(".bin") && (complex.endsWith(".bin") || complex.endsWith(".txt"));
    }

    private static DefDefinition definition(String[] lines, int header, String description) {
        String[] p = lines[header].split(",", -1);
        String complexAsset = Js.trim(p[p.length - 2]);
        String simpleAsset = Js.trim(p[p.length - 1]);
        String complex = Js.upper(complexAsset);
        String simple = Js.upper(simpleAsset);
        double[] prefix = new double[p.length - 2];
        for (int i = 0; i < prefix.length; i++) {
            double v = Js.parseInt(p[i]);
            prefix[i] = Js.isFinite(v) ? v : 0;
        }
        double[] known = prefix.length == 6 ? prefix : new double[] {-1, 0, 0, 0, 0, 0};
        double[] motion = intRow(lines, header + 1, 5);
        double[] drop = intRow(lines, header + 2, 4);
        return new DefDefinition(complexAsset, simpleAsset, complex.endsWith(".BIN") || !simple.endsWith(".BIN") ? complex : simple, prefix,
                known[2], known[0], known[4], known[3], known[5], description,
                motion == null ? null : (Double) motion[4], drop == null ? null : (Double) drop[2], drop == null ? null : (Double) drop[3]);
    }

    /** The line's values when it is exactly {@code n} integers, else null. */
    private static double[] intRow(String[] lines, int i, int n) {
        if (i >= lines.length || !isIntRow(Js.trim(lines[i]))) return null;
        double[] v = TvText.ints(lines[i]);
        return v.length == n ? v : null;
    }

    private static boolean isInt(String s) {
        int from = s.startsWith("-") ? 1 : 0;
        return s.length() > from && s.chars().skip(from).allMatch(c -> c >= '0' && c <= '9');
    }

    /** Comma-separated integers, spaces around the commas allowed. */
    private static boolean isIntRow(String trimmed) {
        return Arrays.stream(trimmed.split(",", -1)).allMatch(part -> isInt(Js.trim(part)));
    }

    /** The description of a record without separators: its first line that is neither numbers nor a file name. */
    private static String scanDescription(String[] lines, int header) {
        int limit = Math.min(lines.length, header + 1 + BODY_LINES);
        for (int i = header + 1; i < limit; i++) {
            String t = Js.trim(lines[i]);
            String lower = Js.lower(t);
            if (t.isEmpty() || lower.equals("null") || SEPARATORS.contains(t) || isIntRow(t)) continue;
            if (lower.endsWith(".bin") || lower.endsWith(".txt") || lower.endsWith(".wav") || lower.endsWith(".raw")) continue;
            return t;
        }
        return "";
    }

    /** Whether the four named separators stand at their offsets. It does not say where the record ends. */
    private static boolean isFixedRecord(String[] lines, int header) {
        if (header + BODY_LINES >= lines.length) return false;
        for (int i = 0; i < SEPARATOR_OFFSETS.length; i++) {
            if (!Js.trim(lines[header + SEPARATOR_OFFSETS[i]]).equals(SEPARATORS.get(i))) return false;
        }
        return true;
    }

    /** The next header or, after the last definition, the placement count. */
    private static int skipBody(String[] lines, int idx, boolean last) {
        while (idx < lines.length && !(last ? isPlacementCount(lines, idx) : isHeaderLine(lines[idx]))) idx++;
        return idx;
    }

    /** A lone integer with a placement below it, or a 0 with nothing. */
    private static boolean isPlacementCount(String[] lines, int idx) {
        String t = Js.trim(lines[idx]);
        if (!isInt(t)) return false;
        double n = Js.parseInt(t);
        if (n < 0 || n > 500000) return false;
        if (idx + 1 >= lines.length) return n == 0;
        return placementValues(lines[idx + 1]) != null || (n == 0 && Js.trim(lines[idx + 1]).isEmpty());
    }

    /** The first eight values of a placement line, or null when it is not one. */
    private static double[] placementValues(String line) {
        if (Js.lower(line).contains(".bin")) return null;
        double[] v = TvText.ints(line);
        if (v.length < 8) return null;
        for (int i = 0; i < 8; i++) {
            if (Double.isNaN(v[i])) return null;
        }
        return v;
    }
}

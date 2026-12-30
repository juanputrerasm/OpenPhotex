package openphotex.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import openphotex.internal.Js;

/**
 * Navigation points (.NAV) of Terminal Velocity and Fury3: a count, then per point its type, position, description
 * and what the type adds. Ports {@code src/tv/nav.ts}. Hellbender's are {@link HbNav}.
 */
public final class TvNav {
    private TvNav() {}

    public static final int NAV_TARGET_LIST = 0;
    public static final int NAV_TUNNEL_ENTRANCE = 1;
    public static final int NAV_CHECKPOINT = 2;
    public static final int NAV_JUMP_ZONE = 3;
    public static final int NAV_TUNNEL_EXIT = 4;
    public static final int NAV_BOSS = 5;
    public static final int NAV_START_POINT = 6;

    /** Names by type. */
    public static final Map<Integer, String> NAV_TYPE_NAMES =
            byIndex("Target list", "Tunnel entrance", "Checkpoint", "Jump zone", "Tunnel exit", "Boss", "Start point");

    /** What the editor writes into every new point. */
    private static final String PLACEHOLDER_DESCRIPTION = "put descr here";

    /**
     * One navigation point.
     *
     * @param position editor space, {@code [x, y, altitude]}
     * @param targets a target list's placement indices
     * @param secondaryTargets a boss's further placement indices
     * @param tunnelLevel a tunnel entrance's .LVL, else null
     * @param bossEnemy a boss's placement index, else -1
     * @param heading a start point's heading, 65536 per turn
     */
    public record NavPoint(
            int index, double type, String typeName, double[] position, String description, List<Double> targets,
            List<Double> secondaryTargets, String tunnelLevel, double bossEnemy, String musicName, double heading) {}

    static Map<Integer, String> byIndex(String... names) {
        Map<Integer, String> out = new TreeMap<>();
        for (int i = 0; i < names.length; i++) out.put(i, names[i]);
        return java.util.Collections.unmodifiableMap(out);
    }

    static String typeName(Map<Integer, String> names, double type) {
        String name = Js.isInteger(type) && Math.abs(type) < 100 ? names.get((int) type) : null;
        return name != null ? name : "Type " + Js.string(type);
    }

    /** The points read before anything malformed; empty for null. */
    public static List<NavPoint> parseNavPoints(byte[] bytes, double gridSize) {
        List<NavPoint> points = new ArrayList<>();
        if (bytes == null) return points;
        List<String> lines = TvCoords.toDataLines(bytes);
        int i = TvText.firstLine(lines);
        double count = TvText.intAt(lines, i++);
        if (!(count >= 0 && count <= 4096)) return points;

        for (int n = 0; n < count; n++) {
            double type = TvText.intAt(lines, i++);
            if (!Js.isFinite(type)) break;
            double[] raw = TvCoords.parseIntTriple(TvText.at(lines, i++));
            if (raw == null) break;
            String description = TvText.orEmpty(TvText.at(lines, i++));
            if (Js.lower(description).equals(PLACEHOLDER_DESCRIPTION)) description = "";

            List<Double> targets = new ArrayList<>();
            List<Double> secondaryTargets = new ArrayList<>();
            String tunnelLevel = null;
            double bossEnemy = -1;
            String musicName = null;
            double heading = 0;
            // The ";place1" and "!NewH" lines are the editor's placeholders.
            if (type == NAV_TARGET_LIST) {
                double listed = TvText.intOrZero(lines, i++);
                for (int k = 0; k < listed && i < lines.size(); k++) targets.add(TvText.intOrZero(lines, i++));
            } else if (type == NAV_TUNNEL_ENTRANCE) {
                tunnelLevel = TvText.upperAt(lines, i);
                i += 2;
            } else if (type == NAV_TUNNEL_EXIT) {
                i += 2;
            } else if (type == NAV_BOSS) {
                bossEnemy = TvText.intOrZero(lines, i);
                musicName = TvText.upperAt(lines, i + 1);
                double listed = TvText.intOrZero(lines, i + 4);
                i += 5;
                for (int k = 0; k < listed && i < lines.size(); k++) secondaryTargets.add(TvText.intOrZero(lines, i++));
            } else if (type == NAV_START_POINT) {
                double[] pitchBankHeading = TvCoords.parseIntTriple(TvText.at(lines, i++));
                if (pitchBankHeading != null) heading = pitchBankHeading[2];
            }
            points.add(new NavPoint(n, type, typeName(NAV_TYPE_NAMES, type), TvCoords.tvPlacementToEditor(raw[0], raw[1], raw[2], gridSize),
                    description, targets, secondaryTargets, tunnelLevel, bossEnemy, musicName, heading));
        }
        return points;
    }

    /** The first start point (multiplayer maps have several), or null. */
    public static NavPoint findStartPoint(List<NavPoint> navPoints) {
        if (navPoints == null) return null;
        return navPoints.stream().filter(p -> p.type() == NAV_START_POINT).findFirst().orElse(null);
    }
}

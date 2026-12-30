package openphotex.tv;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import openphotex.internal.Js;

/**
 * Hellbender's navigation points (.NAV): Terminal Velocity's with labelled lines for priority and sounds, each entry
 * ended by a rule of dashes. Ports {@code src/tv/hb-nav.ts}, which gives the grammar.
 */
public final class HbNav {
    private HbNav() {}

    public static final int HBNAV_TARGET_LIST = 0;
    public static final int HBNAV_TUNNEL_ENTRANCE = 1;
    public static final int HBNAV_CHECKPOINT = 2;
    public static final int HBNAV_JUMP_ZONE = 3;
    public static final int HBNAV_TUNNEL_EXIT = 4;
    public static final int HBNAV_BOSS = 5;
    public static final int HBNAV_START_POINT = 6;
    public static final int HBNAV_SYNC_POINT = 7;
    public static final int HBNAV_RESCUE_BEACON = 8;
    public static final int HBNAV_END_OF_NAVS = 9;
    public static final int HBNAV_ORIENTATION = 10;
    public static final int HBNAV_RANDOM = 11;
    public static final int HBNAV_ESCORT = 12;
    public static final int HBNAV_RETRIEVE = 13;
    public static final int HBNAV_PURSUE = 14;

    /** Names by type. 0 to 6 are Terminal Velocity's; the others are named from what the shipped levels do with them. */
    public static final Map<Integer, String> HBNAV_TYPE_NAMES = TvNav.byIndex(
            "Target list", "Tunnel entrance", "Checkpoint", "Jump zone", "Tunnel exit", "Boss", "Start point", "Sync point",
            "Rescue beacon", "End of navs", "Orientation (unused)", "Random (unused)", "Escort", "Retrieve", "Pursue");

    /**
     * One navigation point.
     *
     * @param position editor space, {@code [x, y, altitude]}
     * @param underground whether it lies below the surface datum
     * @param time null when the priority line has one value only
     * @param followsPlacement the placement an escort, retrieve or pursue objective follows, else -1
     * @param positionIsPlaceholder whether such an objective's own position is the editor's uninitialised field
     * @param autoAdded a sync point the game inserted rather than the author
     */
    public record HbNavPoint(
            int index, double type, String typeName, double[] position, boolean underground, String description, double priority,
            Double time, String completionSound, String proximitySound, List<Double> targets, List<Double> secondaryTargets,
            double followsPlacement, double bossEnemy, String musicName, double heading, boolean positionIsPlaceholder,
            boolean autoAdded) {}

    /** The upper-cased name, or null for an empty line or "null". */
    private static String optionalName(List<String> lines, int i) {
        String name = TvText.upperAt(lines, i);
        return name.isEmpty() || name.equals("NULL") ? null : name;
    }

    /** {@code listed} values from {@code from} on, fewer where the lines end. */
    private static List<Double> indices(List<String> lines, int from, double listed) {
        List<Double> out = new ArrayList<>();
        for (int k = 0; k < listed && from + k < lines.size(); k++) out.add(TvText.intOrZero(lines, from + k));
        return out;
    }

    /** The points read before anything malformed; empty for null. */
    public static List<HbNavPoint> parseHbNavPoints(byte[] bytes, double gridSize) {
        List<HbNavPoint> points = new ArrayList<>();
        if (bytes == null) return points;
        List<String> lines = TvCoords.toDataLines(bytes);
        int i = TvText.firstLine(lines);
        double count = TvText.intAt(lines, i++);
        if (!(count >= 0 && count <= 4096)) return points;

        for (int n = 0; n < count; n++) {
            double type = TvText.intAt(lines, i);
            double[] raw = TvCoords.parseIntTriple(TvText.at(lines, i + 1));
            // A file without the fixed label lines is not this format.
            if (!Js.isFinite(type) || raw == null
                    || !TvText.lowerAt(lines, i + 2).equals("!priority,time")
                    || !TvText.lowerAt(lines, i + 4).startsWith("@completion sound")
                    || !TvText.lowerAt(lines, i + 6).equals("null: line ignored")
                    || !TvText.lowerAt(lines, i + 7).startsWith("; proximity sound")) break;
            double[] priorityTime = TvText.ints(lines.get(i + 3));
            String completionSound = optionalName(lines, i + 5);
            String proximitySound = optionalName(lines, i + 8);
            String description = TvText.orEmpty(TvText.at(lines, i + 9));

            // Whatever stands before the rule of dashes is the type's payload.
            int from = Math.min(i + 10, lines.size());
            int end = from;
            while (end < lines.size() && !lines.get(end).startsWith("---")) end++;
            if (end >= lines.size()) break;
            List<String> payload = lines.subList(from, end);
            i = end + 1;

            List<Double> targets = List.of();
            List<Double> secondaryTargets = List.of();
            double followsPlacement = -1;
            double bossEnemy = -1;
            String musicName = null;
            double heading = 0;
            boolean placeholder = false;
            if (type == HBNAV_TARGET_LIST) {
                targets = indices(payload, 1, TvText.intOrZero(payload, 0));
            } else if (type == HBNAV_BOSS) {
                bossEnemy = TvText.intOrZero(payload, 0);
                musicName = optionalName(payload, 1);
                secondaryTargets = indices(payload, 5, TvText.intOrZero(payload, 4));
            } else if (type == HBNAV_START_POINT) {
                double[] pitchBankHeading = TvCoords.parseIntTriple(TvText.at(payload, 0));
                if (pitchBankHeading != null) heading = pitchBankHeading[2];
            } else if (type == HBNAV_ESCORT || type == HBNAV_RETRIEVE || type == HBNAV_PURSUE) {
                double placement = TvText.intAt(payload, 0);
                if (Js.isFinite(placement)) followsPlacement = placement;
                placeholder = Math.abs(raw[0]) > 0x40000000 || Math.abs(raw[2]) > 0x40000000;
            }
            points.add(new HbNavPoint(n, type, TvNav.typeName(HBNAV_TYPE_NAMES, type),
                    TvCoords.hbPlacementToEditor(raw[0], raw[1], raw[2], gridSize), raw[1] < 0, description,
                    Js.orZero(priorityTime[0]), priorityTime.length > 1 ? (Double) Js.orZero(priorityTime[1]) : null,
                    completionSound, proximitySound, targets, secondaryTargets, followsPlacement, bossEnemy, musicName, heading,
                    placeholder, type == HBNAV_SYNC_POINT && Js.lower(description).contains("auto added")));
        }
        return points;
    }
}

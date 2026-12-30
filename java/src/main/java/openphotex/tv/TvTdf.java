package openphotex.tv;

import java.util.ArrayList;
import java.util.List;
import openphotex.internal.Js;

/** A level's tunnels (.TDF): a count, then ten lines per tunnel. Ports {@code src/tv/tdf.ts}. */
public final class TvTdf {
    private TvTdf() {}

    /** How an entrance or exit behaves, by its logic value. */
    public static final List<String> TUNNEL_LOGIC_NAMES =
            List.of("Hidden (ground texture)", "Remain open", "Open, closed for boss", "Closes on entry");

    /**
     * One tunnel; positions are editor space, {@code [x, y, altitude]}.
     *
     * @param levelName the tunnel's own .LVL
     * @param exitsIntoChamber whether its far end is a chamber rather than the surface
     */
    public record TunnelDef(
            int index, String levelName, double[] entrancePosition, double[] exitPosition, double entranceLogic, double exitLogic,
            String entranceLogicName, String exitLogicName, String entranceTexture, String exitTexture, String entranceGroundTexture,
            String exitGroundTexture, boolean exitsIntoChamber) {}

    private static String logicName(double logic) {
        String name = TvText.entry(TUNNEL_LOGIC_NAMES, logic);
        return name != null ? name : "Logic " + Js.string(logic);
    }

    /**
     * The tunnels read before anything malformed; empty for null.
     *
     * @param origin {@code "HB"} for Hellbender's scale, else Terminal Velocity's
     */
    public static List<TunnelDef> parseTunnelDefs(byte[] bytes, double gridSize, String origin) {
        List<TunnelDef> tunnels = new ArrayList<>();
        if (bytes == null) return tunnels;
        List<String> lines = TvCoords.toDataLines(bytes);
        int i = TvText.firstLine(lines);
        double count = TvText.intAt(lines, i++);
        if (!(count >= 0 && count <= 1024)) return tunnels;
        for (int n = 0; n < count; n++, i += 10) {
            String levelName = TvText.upperAt(lines, i);
            double[] entrance = TvCoords.parseIntTriple(TvText.at(lines, i + 1));
            double[] exit = TvCoords.parseIntTriple(TvText.at(lines, i + 2));
            if (!levelName.endsWith(".LVL") || entrance == null || exit == null) break;
            double entranceLogic = TvText.intOrZero(lines, i + 3);
            double exitLogic = TvText.intOrZero(lines, i + 6);
            tunnels.add(new TunnelDef(n, levelName,
                    TvCoords.placementToEditor(entrance[0], entrance[1], entrance[2], gridSize, origin),
                    TvCoords.placementToEditor(exit[0], exit[1], exit[2], gridSize, origin),
                    entranceLogic, exitLogic, logicName(entranceLogic), logicName(exitLogic),
                    TvText.upperAt(lines, i + 5), TvText.upperAt(lines, i + 8), TvText.upperAt(lines, i + 4), TvText.upperAt(lines, i + 7),
                    TvText.intOrZero(lines, i + 9) != 0));
        }
        return tunnels;
    }
}

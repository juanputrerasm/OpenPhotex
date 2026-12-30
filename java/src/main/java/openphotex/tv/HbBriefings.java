package openphotex.tv;

import java.util.List;
import openphotex.internal.Js;

/**
 * Hellbender's mission briefing (.TXT, header line 1 of its .LVL): a globe model, its texture, two labelled lines,
 * then the text of the screen, which is not read. Ports {@code src/tv/hb-briefing.ts}.
 */
public final class HbBriefings {
    private HbBriefings() {}

    /** The two labelled lines ({@code PLANET: Snow City}, {@code MISSION: Freedom}); a line that is not one gives nulls. */
    public record HbBriefing(String headingLabel, String heading, String missionLabel, String mission) {}

    /** The label and value of {@code label: value}, or two nulls. */
    private static String[] labelledLine(String line) {
        int at = line.indexOf(':');
        String label = Js.trim(line.substring(0, Math.max(at, 0)));
        String value = Js.trim(line.substring(at + 1));
        return label.isEmpty() || value.isEmpty() ? new String[2] : new String[] {label, value};
    }

    /** Null when the file is no briefing. */
    public static HbBriefing parseHbBriefing(byte[] bytes) {
        if (bytes == null) return null;
        List<String> lines = TvCoords.toDataLines(bytes);
        if (lines.size() < 4) return null;
        String[] heading = labelledLine(lines.get(2));
        String[] mission = labelledLine(lines.get(3));
        return heading[0] == null && mission[0] == null ? null : new HbBriefing(heading[0], heading[1], mission[0], mission[1]);
    }
}

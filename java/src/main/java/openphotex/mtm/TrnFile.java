package openphotex.mtm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Monster Truck Madness tournaments ({@code TOURNEY\*.TRN}): a {@code == label ==} line, then its value. Ports
 * {@code src/mtm/trn.ts}. Not Community Patch 4's .trn: see {@link SeriesFile}.
 */
public final class TrnFile {
    private TrnFile() {}

    public static final int TRN_MAX_EVENTS = 16;
    public static final int TRN_MAX_LAPS = 20;

    /** An event: the track's SIT as written, and its laps (0 for a drag strip or a rally). */
    public record MtmTrnEvent(String file, double laps) {}

    /**
     * A tournament.
     *
     * @param descriptionFile the description's text file, beside the tournament; empty when none
     * @param warnings what does not add up; {@link #writeTrn} does not use it
     */
    public record MtmTrn(String name, String descriptionFile, boolean hasDrag, List<MtmTrnEvent> events, List<String> warnings) {}

    public static MtmTrn parseTrn(byte[] input) {
        return parseTrn(Windows1252.decode(input));
    }

    /** Read a .TRN; null when it has no tournament name label. */
    public static MtmTrn parseTrn(String input) {
        // A Ctrl+Z ends a DOS text file; what follows is not read.
        int cut = input.indexOf('\u001a');
        List<String> lines = SitFile.toLines(cut >= 0 ? input.substring(0, cut) : input);
        Map<String, String> fields = new HashMap<>();
        List<String> entries = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String label = label(lines.get(i));
            if (label == null) continue;
            String value = i + 1 < lines.size() && label(lines.get(i + 1)) == null ? Js.trim(lines.get(++i)) : "";
            if (label.startsWith("track entry")) entries.add(value);
            else fields.put(label, value);
        }
        if (!fields.containsKey("tournament name")) return null;
        List<String> warnings = new ArrayList<>();
        List<MtmTrnEvent> events = new ArrayList<>();
        for (String entry : entries) {
            int comma = entry.lastIndexOf(',');
            String file = Js.trim(comma >= 0 ? entry.substring(0, comma) : entry);
            if (file.isEmpty()) {
                warnings.add("An empty track entry was skipped");
                continue;
            }
            events.add(new MtmTrnEvent(file, comma >= 0 ? Math.max(0, Values.finiteInt(entry.substring(comma + 1), 0)) : 0));
        }
        double count = Js.parseInt(fields.getOrDefault("number of tracks", ""));
        if (Js.isFinite(count) && count != events.size()) {
            warnings.add("Number Of Tracks says " + Js.string(count) + ", the file lists " + events.size());
        }
        if (events.size() > TRN_MAX_EVENTS) warnings.add("More than " + TRN_MAX_EVENTS + " events: the game takes no more");
        return new MtmTrn(fields.get("tournament name"), fields.getOrDefault("tournament description file", ""),
                Js.parseInt(fields.getOrDefault("has drag race flag", "0")) > 0, events, warnings);
    }

    /** The label of a {@code ==...==} line in lower case, or null for any other line. */
    private static String label(String line) {
        String s = trimEnd(line);
        // The pattern's dot stops at these two.
        if (s.length() < 4 || !s.startsWith("==") || !s.endsWith("==") || s.indexOf('\u2028') >= 0 || s.indexOf('\u2029') >= 0) return null;
        return Js.lower(Js.trim(s.substring(2, s.length() - 2)));
    }

    private static String trimEnd(String s) {
        int to = s.length();
        while (to > 0 && Js.isWhitespace(s.charAt(to - 1))) to--;
        return s.substring(0, to);
    }

    /** Write a .TRN as the game does: CRLF lines, no closing Ctrl+Z. */
    public static String writeTrn(MtmTrn trn) {
        List<String> lines = new ArrayList<>(List.of("== Tournament Name ==", trn.name(), "== Tournament Description File ==",
                trn.descriptionFile(), "== Has Drag Race Flag ==", trn.hasDrag() ? "1" : "0", "== Number Of Tracks ==",
                String.valueOf(trn.events().size())));
        for (int i = 0; i < trn.events().size(); i++) {
            MtmTrnEvent event = trn.events().get(i);
            lines.add("== Track Entry #" + (i + 1) + " ==");
            lines.add(event.file() + "," + Js.string(Math.max(0, Values.trunc(event.laps()))));
        }
        return String.join("\r\n", lines) + "\r\n";
    }
}

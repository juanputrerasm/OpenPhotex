package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import openphotex.Windows1252;
import openphotex.internal.Js;

/** The TRI Message System ({@code .LOC}): replacements for the game's messages. Ports {@code src/mtm/loc.ts}. */
public final class LocFile {
    private LocFile() {}

    /** The message as the game writes it ({@code tag}) and what to show instead. Lines are joined with "\n". */
    public record LocMessage(String tag, String text) {}

    private enum Mode { TAG, STRING, COMMENT }

    public static List<LocMessage> parseLoc(byte[] input) {
        return parseLoc(Windows1252.decode(input));
    }

    /** Read a .LOC; null when its header is not the TRI Message System's. */
    public static List<LocMessage> parseLoc(String input) {
        List<String> rows = SitFile.toLines(input);
        if (rows.size() < 3 || !rows.get(0).equals("TRI Message System") || Js.parseInt(rows.get(1)) != 256 || !rows.get(2).equals("LOC")) {
            return null;
        }
        List<LocMessage> out = new ArrayList<>();
        Mode mode = null;
        String tag = "";
        String body = "";
        for (String row : rows.subList(3, rows.size())) {
            if (row.startsWith("@@TAG")) {
                if (mode != null) out.add(new LocMessage(tag, body));
                tag = "";
                body = "";
                mode = Mode.TAG;
            } else if (row.startsWith("@@STRING")) {
                mode = Mode.STRING;
            } else if (row.startsWith("@@COMMENT")) {
                mode = Mode.COMMENT;
            } else if (row.startsWith("@@END")) {
                break;
            } else if (mode == Mode.TAG) {
                tag = append(tag, row);
            } else if (mode == Mode.STRING) {
                body = append(body, row);
            }
        }
        if (mode != null) out.add(new LocMessage(tag, body));
        return out;
    }

    /** A line goes after a "\n" only once the block holds something, as the game does. */
    private static String append(String block, String row) {
        return block.isEmpty() ? row : block + "\n" + row;
    }
}

package openphotex.evo;

import java.util.Arrays;
import java.util.List;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Shared text handling for the 4x4 Evolution world files (.SIT, .LVL, .TEX, .VEG, .WAT): line-oriented text whose label
 * lines carry a decorative leading sigil. Ports {@code src/evo/text.ts}.
 */
public final class EvoText {
    private EvoText() {}

    /** A v7 instance line's value and its {@code // fieldName} comment, null without one. */
    public record EvoFieldLine(String value, String field) {}

    /** The lines, untrimmed and blank ones included; CRLF, CR and LF each end one. */
    public static List<String> splitEvoLines(byte[] bytes) {
        return List.of(Windows1252.decode(bytes).split("\r\n|\r|\n", -1));
    }

    /** Strips the per-record sigil and surrounding space from a label line; null reads as empty. */
    public static String evoLabel(String line) {
        String label = line == null ? "" : Js.trim(line);
        int at = 0;
        while (at < label.length() && "!@#$%&".indexOf(label.charAt(at)) >= 0) at++;
        return Js.trim(label.substring(at));
    }

    /** Parses {@code a,b,c}, leaving out what is not a finite number; null reads as empty. */
    public static double[] evoNumbers(String line) {
        if (line == null) return new double[0];
        return Arrays.stream(line.split(",", -1)).mapToDouble(Js::parseFloat).filter(Js::isFinite).toArray();
    }

    /** Unquotes a v7 string field: {@code "AUSTART.SMF"} with its quotes gives {@code AUSTART.SMF}. */
    public static String evoUnquote(String value) {
        String text = value == null ? "" : Js.trim(value);
        return text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"") ? text.substring(1, text.length() - 1) : text;
    }

    /** Splits a v7 instance line into its value and the field it names. */
    public static EvoFieldLine evoFieldLine(String line) {
        int marker = line.indexOf("//");
        if (marker < 0) return new EvoFieldLine(Js.trim(line), null);
        return new EvoFieldLine(Js.trim(line.substring(0, marker)), Js.trim(line.substring(marker + 2)));
    }
}

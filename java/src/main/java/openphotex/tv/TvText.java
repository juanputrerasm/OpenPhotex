package openphotex.tv;

import java.util.List;
import java.util.stream.Stream;
import openphotex.internal.Js;

/** Line access with JavaScript's rules: a line past the end is {@code undefined}, here null, and parses as NaN. */
final class TvText {
    private TvText() {}

    /** Split on CRLF, CR or LF, keeping empty lines. */
    static String[] splitLines(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
    }

    static String at(List<String> lines, int i) {
        return i < lines.size() ? lines.get(i) : null;
    }

    static String orEmpty(String line) {
        return line == null ? "" : line;
    }

    static String upperAt(List<String> lines, int i) {
        return Js.upper(orEmpty(at(lines, i)));
    }

    static String lowerAt(List<String> lines, int i) {
        return Js.lower(orEmpty(at(lines, i)));
    }

    static double intAt(List<String> lines, int i) {
        return i < lines.size() ? Js.parseInt(lines.get(i)) : Double.NaN;
    }

    /** {@code parseInt(line) || 0}. */
    static double intOrZero(List<String> lines, int i) {
        return Js.orZero(intAt(lines, i));
    }

    /** The first line that is not empty, or the size. */
    static int firstLine(List<String> lines) {
        int i = 0;
        while (i < lines.size() && lines.get(i).isEmpty()) i++;
        return i;
    }

    /** {@code line.split(",").map(parseInt)}. */
    static double[] ints(String line) {
        return Stream.of(line.split(",", -1)).mapToDouble(Js::parseInt).toArray();
    }

    static boolean allFinite(double[] values) {
        for (double v : values) {
            if (!Js.isFinite(v)) return false;
        }
        return true;
    }

    /** {@code table[index]}, or null when the index names no entry. */
    static <T> T entry(List<T> table, double index) {
        return Js.isInteger(index) && index >= 0 && index < table.size() ? table.get((int) index) : null;
    }
}

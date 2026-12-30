package openphotex.evo;

import java.util.List;
import openphotex.internal.Js;

/** Number and line access the Evo world readers share. */
final class EvoFields {
    private EvoFields() {}

    /** JavaScript's {@code \s} as a character class; Java's own takes ASCII only. */
    static final String SPACE = "[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]";

    /** The line at {@code i}, or null past the end. */
    static String line(List<String> lines, int i) {
        return i < lines.size() ? lines.get(i) : null;
    }

    /** The trimmed line at {@code i}, empty past the end. */
    static String trimmed(List<String> lines, int i) {
        return i < lines.size() ? Js.trim(lines.get(i)) : "";
    }

    static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    /** {@code parseInt}, 0 when it is not finite; null reads as empty. */
    static double integer(String value) {
        return finite(value == null ? 0 : Js.parseInt(value));
    }

    /** {@code parseFloat}, 0 when it is not finite; null reads as empty. */
    static double real(String value) {
        return finite(value == null ? 0 : Js.parseFloat(value));
    }

    private static double finite(double v) {
        return Js.isFinite(v) ? v : 0;
    }

    /** {@code parseInt(value, 10) || 0}; null reads as empty. */
    static double integerOrZero(String value) {
        return value == null ? 0 : Js.orZero(Js.parseInt(value));
    }

    /** Three numbers, or zeros when the line does not hold exactly three. */
    static double[] triple(String value) {
        double[] parts = EvoText.evoNumbers(value);
        return parts.length == 3 ? parts : new double[3];
    }

    /** {@code values[i]}, or {@code otherwise} past the end. */
    static double at(double[] values, int i, double otherwise) {
        return i < values.length ? values[i] : otherwise;
    }

    static Double atOrNull(double[] values, int i) {
        return i < values.length ? (Double) values[i] : null;
    }

    static double[] array(List<Double> values) {
        return values.stream().mapToDouble(Double::doubleValue).toArray();
    }

    /** The lines of a file, each trimmed. */
    static List<String> trimmedLines(byte[] bytes) {
        return EvoText.splitEvoLines(bytes).stream().map(Js::trim).toList();
    }

    /** {@code list.slice(from, to)}: fractions dropped, negatives counted from the end. */
    static <T> List<T> slice(List<T> list, double from, double to) {
        int f = sliceIndex(from, list.size());
        int t = sliceIndex(to, list.size());
        return f < t ? List.copyOf(list.subList(f, t)) : List.of();
    }

    private static int sliceIndex(double at, int size) {
        double whole = at < 0 ? Math.ceil(at) : Math.floor(at);
        return (int) (whole < 0 ? Math.max(0, size + whole) : Math.min(whole, size));
    }
}

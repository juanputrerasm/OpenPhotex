package openphotex.nocturne;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Supplier;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * The line-oriented text of Nocturne's files, read in order. Ports {@code src/nocturne/text.ts}. Numbers are doubles, counts
 * included: a file may hold any value, and the readers here treat odd ones as JavaScript does.
 */
final class NocturneText {
    private static final double MAX_SAFE_INTEGER = 9007199254740991.0;

    private final List<String> lines;
    private final String name;
    private int index;

    private NocturneText(List<String> lines, String name) {
        this.lines = lines;
        this.name = name;
    }

    /** Every line, trimmed, blank ones left out. */
    static NocturneText lines(byte[] bytes, String name) {
        int from = 0;
        int to = bytes.length;
        while (from < to && isPadding(bytes[from])) from++;
        while (to > from && isPadding(bytes[to - 1])) to--;
        List<String> lines = new ArrayList<>();
        for (String raw : Windows1252.decode(bytes, from, to).split("\n")) {
            String line = Js.trim(raw);
            if (!line.isEmpty()) lines.add(line);
        }
        return new NocturneText(lines, name);
    }

    /** The same without the {@code //} comments. */
    static NocturneText dataLines(byte[] bytes, String name) {
        return new NocturneText(lines(bytes, name).lines.stream().filter(line -> !line.startsWith("//")).toList(), name);
    }

    private static boolean isPadding(byte b) {
        return b == 0 || b == 0x1A;
    }

    // ---- fields

    /** The comma-separated fields, trimmed. Quotes hide commas and are dropped. */
    static List<String> csv(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (c == ',' && !quoted) {
                fields.add(Js.trim(field.toString()));
                field.setLength(0);
            } else {
                field.append(c);
            }
        }
        fields.add(Js.trim(field.toString()));
        return fields;
    }

    /** The line's numbers; an empty field is 0. */
    static double[] numbers(String line) {
        List<String> fields = csv(line);
        double[] out = new double[fields.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = Js.number(fields.get(i));
            if (!Js.isFinite(out[i])) throw OpenPhotexException.error("Expected a number, got '" + fields.get(i) + "'.");
        }
        return out;
    }

    /** Field {@code i} as a number, NaN when it is missing or not one. */
    static double number(List<String> fields, int i) {
        return i < fields.size() ? Js.number(fields.get(i)) : Double.NaN;
    }

    /** The numbers of a line separated by whitespace, NaN for what is not one. */
    static double[] spaced(String line) {
        List<String> fields = new ArrayList<>();
        int from = 0;
        for (int i = 0; i <= line.length(); i++) {
            if (i < line.length() && !Js.isWhitespace(line.charAt(i))) continue;
            if (i > from) fields.add(line.substring(from, i));
            from = i + 1;
        }
        return fields.stream().mapToDouble(Js::number).toArray();
    }

    static String unquote(String value) {
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"") ? value.substring(1, value.length() - 1) : value;
    }

    // ---- lines in order

    OpenPhotexException error(String message) {
        return OpenPhotexException.error(name + message);
    }

    String next(String what) {
        if (index >= lines.size()) throw error(": missing " + what + ".");
        return lines.get(index++);
    }

    double[] nums(String what) {
        return numbers(next(what));
    }

    double[] nums(String what, int count) {
        double[] v = nums(what);
        if (v.length != count) throw error(": " + what + " has " + v.length + " values, expected " + count + ".");
        return v;
    }

    /** The next line as a number, NaN when it is not one. */
    double number(String what) {
        return Js.number(next(what));
    }

    /** The next line as a whole number of 0 or more. */
    long count(String what) {
        String line = next(what);
        double value = Js.number(line);
        if (!Js.isInteger(value) || value < 0 || value > MAX_SAFE_INTEGER) {
            throw OpenPhotexException.error("Invalid " + what + ": '" + line + "'.");
        }
        return (long) value;
    }

    boolean flag(String what) {
        return count(what) != 0;
    }

    void done() {
        if (index != lines.size()) throw error(": " + (lines.size() - index) + " trailing data lines.");
    }

    /** The lines not read yet. */
    List<String> rest() {
        return List.copyOf(lines.subList(index, lines.size()));
    }

    // ---- lists and arrays of lines

    /** {@code Array.from({ length }, item)}. */
    static <T> List<T> list(double length, Supplier<T> item) {
        double n = Double.isNaN(length) || length < 0 ? 0 : Math.floor(length);
        if (n > 4294967295.0) throw OpenPhotexException.range("Invalid array length");
        List<T> out = new ArrayList<>();
        for (long i = 0; i < n; i++) out.add(item.get());
        return out;
    }

    /** The length {@code new Int32Array(length)} gets: truncated, NaN being 0. Refuses what JavaScript refuses. */
    static double arrayLength(double length) {
        double n = Double.isNaN(length) ? 0 : length < 0 ? Math.ceil(length) : Math.floor(length);
        if (n < 0 || n > MAX_SAFE_INTEGER) throw OpenPhotexException.range("Invalid typed array length: " + Js.string(length));
        return n;
    }

    /** Room for {@code length} values, at most {@code perLine} a line not read yet: with fewer lines, reading them fails. */
    private double[] room(double length, int perLine) {
        return new double[(int) Math.min(length, (long) (lines.size() - index) * perLine)];
    }

    /** A typed array of {@code length} values filled from lines of {@code width} numbers. */
    double[] rows(String what, double length, int width) {
        double n = arrayLength(length);
        double[] out = room(n, width);
        for (long i = 0; i < n; i += width) {
            double[] v = nums(what, width);
            if (i + width > n) throw OpenPhotexException.range("offset is out of bounds");
            System.arraycopy(v, 0, out, (int) i, width);
        }
        return out;
    }

    /**
     * A typed array of {@code length} counts, one a line, stored modulo 2^32. A fractional length reads one line more than
     * the array holds.
     */
    int[] counts(String what, double length) {
        double[] out = room(arrayLength(length), 1);
        for (long i = 0; i < length; i++) {
            long v = count(what);
            if (i < out.length) out[(int) i] = v;
        }
        return ints(out);
    }

    /** The same of any numbers. */
    float[] values(String what, double length) {
        double[] out = room(arrayLength(length), 1);
        for (long i = 0; i < length; i++) {
            double v = number(what);
            if (i < out.length) out[(int) i] = v;
        }
        return floats(out);
    }

    static int[] ints(double[] values) {
        return Arrays.stream(values).mapToInt(Js::toInt32).toArray();
    }

    static float[] floats(double[] values) {
        float[] out = new float[values.length];
        for (int i = 0; i < out.length; i++) out[i] = (float) values[i];
        return out;
    }
}

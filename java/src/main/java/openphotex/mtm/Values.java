package openphotex.mtm;

import java.util.stream.Stream;
import openphotex.internal.Js;

/** Number and text rules this package's readers and writers share. */
final class Values {
    private Values() {}

    /** {@code Math.trunc}. */
    static double trunc(double v) {
        return v < 0 ? Math.ceil(v) : Math.floor(v);
    }

    /** {@code parseInt(s, 10) || 0}. */
    static double intOrZero(String s) {
        return Js.orZero(Js.parseInt(s));
    }

    /** {@code parseInt(s, 10)}, or {@code otherwise} when it is not finite. */
    static double finiteInt(String s, double otherwise) {
        double v = Js.parseInt(s);
        return Js.isFinite(v) ? v : otherwise;
    }

    /** {@code Number} of each comma-separated value that is not blank. */
    static double[] numbers(String line) {
        return Stream.of(line.split(",", -1)).map(Js::trim).filter(v -> !v.isEmpty()).mapToDouble(Js::number).toArray();
    }

    /** {@code a[i]}, or {@code otherwise} past the end. */
    static double at(double[] a, int i, double otherwise) {
        return i < a.length ? a[i] : otherwise;
    }

    /** The first {@code count} values, {@code otherwise} where there are fewer. */
    static double[] first(double[] a, int count, double otherwise) {
        double[] out = new double[count];
        for (int i = 0; i < count; i++) out[i] = at(a, i, otherwise);
        return out;
    }

    static boolean allFinite(double[] a) {
        for (double v : a) if (!Js.isFinite(v)) return false;
        return true;
    }

    /** A whole number in {@code [min, max]}. */
    static boolean isWhole(double v, double min, double max) {
        return Js.isInteger(v) && v >= min && v <= max;
    }

    /** What a DataView's setUint16 stores of {@code v}. */
    static int u16(double v) {
        return (int) (Js.toUint32(v) & 0xFFFF);
    }

    /** One byte per code point: the low byte of its first UTF-16 unit, as {@code Uint8Array.from(text, c => c.charCodeAt(0))}. */
    static byte[] lowBytes(String text) {
        byte[] out = new byte[text.codePointCount(0, text.length())];
        for (int i = 0, k = 0; k < out.length; k++) {
            out[k] = (byte) text.charAt(i);
            i = text.offsetByCodePoints(i, 1);
        }
        return out;
    }
}

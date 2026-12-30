package openphotex.internal;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * JavaScript number and text rules, for ports that must read the same values and write the same text as the
 * TypeScript library. The Java counterpart of {@code rust/crates/openphotex/src/js.rs}.
 */
public final class Js {
    private Js() {}

    // ---- numbers

    /** {@code Math.round}: halves go toward +infinity. */
    public static double round(double x) {
        if (Double.isNaN(x) || Double.isInfinite(x)) return x;
        double f = Math.floor(x);
        return x - f >= 0.5 ? f + 1 : f;
    }

    /** ECMAScript ToInt32: what {@code x | 0}, {@code x >> n} and Int32Array stores do. */
    public static int toInt32(double x) {
        return (int) toUint32(x);
    }

    /** ECMAScript ToUint32: what {@code x >>> 0} and Uint32Array stores do. */
    public static long toUint32(double x) {
        if (Double.isNaN(x) || Double.isInfinite(x)) return 0;
        double t = x < 0 ? Math.ceil(x) : Math.floor(x);
        if (Math.abs(t) < 9.0e18) return (long) t & 0xFFFFFFFFL;
        double m = t % 4294967296.0;
        return (long) m & 0xFFFFFFFFL;
    }

    /** What a Uint8Array store does: modulo 256, not clamped. */
    public static int toUint8(double x) {
        return (int) (toUint32(x) & 0xFF);
    }

    /** What a Uint8ClampedArray store does: clamp to 0..255, round half to even. */
    public static int toUint8Clamp(double x) {
        if (Double.isNaN(x) || x <= 0) return 0;
        return x >= 255 ? 255 : (int) Math.rint(x);
    }

    /** {@code Math.fround}. */
    public static double fround(double x) {
        return (float) x;
    }

    /** {@code x || 0}: NaN and -0 become 0. */
    public static double orZero(double x) {
        return Double.isNaN(x) || x == 0 ? 0 : x;
    }

    /** {@code Number.isInteger}. */
    public static boolean isInteger(double x) {
        return !Double.isNaN(x) && !Double.isInfinite(x) && x == Math.rint(x);
    }

    /** {@code Number.isFinite}. */
    public static boolean isFinite(double x) {
        return !Double.isNaN(x) && !Double.isInfinite(x);
    }

    /** {@code Math.hypot} as V8 computes it (scaled, with Kahan summation): {@code Math.hypot} of Java can differ in the last bit. */
    public static double hypot(double... values) {
        double max = 0;
        boolean nan = false;
        for (double v : values) {
            if (Double.isNaN(v)) nan = true;
            else max = Math.max(max, Math.abs(v));
        }
        if (Double.isInfinite(max)) return max;
        if (nan) return Double.NaN;
        if (max == 0) return 0;
        double sum = 0;
        double compensation = 0;
        for (double v : values) {
            double n = Math.abs(v) / max;
            double summand = n * n - compensation;
            double next = sum + summand;
            compensation = (next - sum) - summand;
            sum = next;
        }
        return Math.sqrt(sum) * max;
    }

    // ---- text to number

    private static int digits(String s, int i) {
        int n = i;
        while (n < s.length() && s.charAt(n) >= '0' && s.charAt(n) <= '9') n++;
        return n - i;
    }

    /** End of the longest decimal literal starting at {@code from} (digits, dot, digits, exponent), or {@code from}. */
    private static int decimalEnd(String s, int from) {
        int whole = digits(s, from);
        int i = from + whole;
        int fraction = 0;
        if (i < s.length() && s.charAt(i) == '.') {
            fraction = digits(s, i + 1);
            if (whole == 0 && fraction == 0) return from;
            i += 1 + fraction;
        }
        if (whole == 0 && fraction == 0) return from;
        if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            int j = i + 1;
            if (j < s.length() && (s.charAt(j) == '+' || s.charAt(j) == '-')) j++;
            int exponent = digits(s, j);
            if (exponent > 0) i = j + exponent;
        }
        return i;
    }

    private static int skipSpace(String s) {
        int i = 0;
        while (i < s.length() && isWhitespace(s.charAt(i))) i++;
        return i;
    }

    /** {@code parseFloat(s)}: leading whitespace skipped, the longest decimal prefix read, else NaN. */
    public static double parseFloat(String s) {
        int i = skipSpace(s);
        boolean negative = i < s.length() && s.charAt(i) == '-';
        if (negative || (i < s.length() && s.charAt(i) == '+')) i++;
        double v;
        if (s.startsWith("Infinity", i)) {
            v = Double.POSITIVE_INFINITY;
        } else {
            int end = decimalEnd(s, i);
            if (end == i) return Double.NaN;
            v = Double.parseDouble(s.substring(i, end));
        }
        return negative ? -v : v;
    }

    /** {@code parseInt(s, 10)}: leading whitespace skipped, a sign, the longest run of digits, else NaN. */
    public static double parseInt(String s) {
        int i = skipSpace(s);
        boolean negative = i < s.length() && s.charAt(i) == '-';
        if (negative || (i < s.length() && s.charAt(i) == '+')) i++;
        int n = digits(s, i);
        if (n == 0) return Double.NaN;
        double v = Double.parseDouble(s.substring(i, i + n));
        return negative ? -v : v;
    }

    /** {@code Number(s)}: trimmed, empty is 0, {@code 0x}/{@code 0o}/{@code 0b} integers, a whole decimal literal, else NaN. */
    public static double number(String text) {
        String s = trim(text);
        if (s.isEmpty()) return 0;
        if (s.length() > 2 && s.charAt(0) == '0') {
            int radix = switch (s.charAt(1)) {
                case 'x', 'X' -> 16;
                case 'o', 'O' -> 8;
                case 'b', 'B' -> 2;
                default -> 0;
            };
            if (radix != 0) {
                for (int i = 2; i < s.length(); i++) {
                    char c = s.charAt(i);
                    if (c > 0x7F || Character.digit(c, radix) < 0) return Double.NaN;
                }
                return new java.math.BigInteger(s.substring(2), radix).doubleValue();
            }
        }
        boolean negative = s.charAt(0) == '-';
        int i = negative || s.charAt(0) == '+' ? 1 : 0;
        double v;
        if (s.substring(i).equals("Infinity")) {
            v = Double.POSITIVE_INFINITY;
        } else {
            int end = decimalEnd(s, i);
            if (end == i || end != s.length()) return Double.NaN;
            v = Double.parseDouble(s.substring(i));
        }
        return negative ? -v : v;
    }

    // ---- number to text

    /**
     * {@code String(x)}: the shortest digits that read back as {@code x}, in JavaScript's layout. Not
     * {@code Double.toString}, which before Java 19 can give more digits than needed.
     */
    public static String string(double x) {
        if (Double.isNaN(x)) return "NaN";
        if (x == 0) return "0";
        if (Double.isInfinite(x)) return x > 0 ? "Infinity" : "-Infinity";
        if (x == Math.rint(x) && Math.abs(x) < 9007199254740992.0) return Long.toString((long) x);
        if (x < 0) return "-" + string(-x);
        BigDecimal exact = new BigDecimal(x);
        BigDecimal shortest = exact;
        for (int precision = 1; precision <= 17; precision++) {
            shortest = exact.round(new MathContext(precision, RoundingMode.HALF_EVEN));
            if (shortest.doubleValue() == x) break;
        }
        shortest = shortest.stripTrailingZeros();
        String digits = shortest.unscaledValue().toString();
        int k = digits.length();
        int n = k - shortest.scale();
        if (k <= n && n <= 21) return digits + "0".repeat(n - k);
        if (0 < n && n <= 21) return digits.substring(0, n) + "." + digits.substring(n);
        if (-6 < n && n <= 0) return "0." + "0".repeat(-n) + digits;
        return digits.charAt(0) + (k > 1 ? "." + digits.substring(1) : "") + "e" + (n - 1 < 0 ? "-" : "+") + Math.abs(n - 1);
    }

    /** {@code x.toFixed(places)}: the exact value rounded half away from zero. */
    public static String toFixed(double x, int places) {
        if (!isFinite(x) || Math.abs(x) >= 1e21) return string(x);
        String s = new BigDecimal(Math.abs(x)).setScale(places, RoundingMode.HALF_UP).toPlainString();
        return x < 0 ? "-" + s : s;
    }

    // ---- text

    /** What JavaScript's {@code trim} and {@code \s} take: WhiteSpace and LineTerminator. */
    public static boolean isWhitespace(char c) {
        return switch (c) {
            case '\t', '\n', 0x0B, '\f', '\r', ' ', 0xA0, 0x1680, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000, 0xFEFF -> true;
            default -> c >= 0x2000 && c <= 0x200A;
        };
    }

    /** {@code s.trim()}. Not Java's {@code trim}, which also takes control characters and keeps U+00A0. */
    public static String trim(String s) {
        int from = 0;
        int to = s.length();
        while (from < to && isWhitespace(s.charAt(from))) from++;
        while (to > from && isWhitespace(s.charAt(to - 1))) to--;
        return s.substring(from, to);
    }

    /** {@code s.toUpperCase()}, whatever the default locale. */
    public static String upper(String s) {
        return s.toUpperCase(java.util.Locale.ROOT);
    }

    /** {@code s.toLowerCase()}, whatever the default locale. */
    public static String lower(String s) {
        return s.toLowerCase(java.util.Locale.ROOT);
    }
}

package openphotex.internal;

import openphotex.OpenPhotexException;

/**
 * Little-endian access to byte arrays with the bounds behaviour of a JavaScript {@code DataView}: a read or write
 * outside the array is a {@code RangeError}. Where the TypeScript indexes a {@code Uint8Array} directly, outside is
 * {@code undefined}: use {@link #at}.
 */
public final class Bytes {
    private Bytes() {}

    private static void check(byte[] b, long at, int size) {
        if (at < 0 || at > b.length - (long) size) {
            throw OpenPhotexException.range("Offset " + at + " is outside the bounds of the " + b.length + " bytes given.");
        }
    }

    /** {@code bytes[at]} as 0..255, or {@code otherwise} outside the array. */
    public static int at(byte[] b, long at, int otherwise) {
        return at < 0 || at >= b.length ? otherwise : b[(int) at] & 0xFF;
    }

    public static int u8(byte[] b, long at) {
        check(b, at, 1);
        return b[(int) at] & 0xFF;
    }

    public static int i8(byte[] b, long at) {
        check(b, at, 1);
        return b[(int) at];
    }

    public static int u16(byte[] b, long at) {
        check(b, at, 2);
        int i = (int) at;
        return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8;
    }

    public static int i16(byte[] b, long at) {
        return (short) u16(b, at);
    }

    public static int i32(byte[] b, long at) {
        check(b, at, 4);
        int i = (int) at;
        return (b[i] & 0xFF) | (b[i + 1] & 0xFF) << 8 | (b[i + 2] & 0xFF) << 16 | b[i + 3] << 24;
    }

    public static long u32(byte[] b, long at) {
        return i32(b, at) & 0xFFFFFFFFL;
    }

    public static float f32(byte[] b, long at) {
        return Float.intBitsToFloat(i32(b, at));
    }

    public static double f64(byte[] b, long at) {
        check(b, at, 8);
        return Double.longBitsToDouble(u32(b, at) | (long) i32(b, at + 4) << 32);
    }

    public static void putU8(byte[] b, long at, int v) {
        check(b, at, 1);
        b[(int) at] = (byte) v;
    }

    public static void putU16(byte[] b, long at, int v) {
        check(b, at, 2);
        b[(int) at] = (byte) v;
        b[(int) at + 1] = (byte) (v >> 8);
    }

    /** Also stores a uint32: pass {@code (int) value}. */
    public static void putI32(byte[] b, long at, int v) {
        check(b, at, 4);
        for (int k = 0; k < 4; k++) b[(int) at + k] = (byte) (v >> 8 * k);
    }

    public static void putF32(byte[] b, long at, float v) {
        putI32(b, at, Float.floatToRawIntBits(v));
    }

    /** {@code bytes.slice(from, to)} for non-negative bounds: clamped to the array, empty when crossed. */
    public static byte[] slice(byte[] b, long from, long to) {
        int f = (int) Math.min(Math.max(from, 0), b.length);
        int t = (int) Math.min(Math.max(to, f), b.length);
        return java.util.Arrays.copyOfRange(b, f, t);
    }

    /** The first index in {@code [from, to)} holding a NUL, or {@code to}. */
    public static int nul(byte[] b, int from, int to) {
        int i = from;
        while (i < to && b[i] != 0) i++;
        return i;
    }
}

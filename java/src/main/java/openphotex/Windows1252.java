package openphotex;

/**
 * 8-bit text, as every Terminal Reality format stores it: windows-1252, with the five unassigned bytes decoding to
 * themselves, so a string read from an archive always writes back to the same bytes. (Java's own windows-1252
 * charset turns those five into U+FFFD.) Ports {@code src/text.ts}.
 */
public final class Windows1252 {
    private Windows1252() {}

    /** The code points bytes 0x80..0x9F decode to. */
    private static final char[] HIGH = {
        0x20AC, 0x0081, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x008D, 0x017D, 0x008F,
        0x0090, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x009D, 0x017E, 0x0178,
    };

    public static String decode(byte[] bytes) {
        return decode(bytes, 0, bytes.length);
    }

    /** Decode {@code bytes[from, to)}. */
    public static String decode(byte[] bytes, int from, int to) {
        char[] out = new char[to - from];
        for (int i = from; i < to; i++) {
            int b = bytes[i] & 0xFF;
            out[i - from] = b >= 0x80 && b <= 0x9F ? HIGH[b - 0x80] : (char) b;
        }
        return new String(out);
    }

    /** The byte {@code c} is stored as, or -1 when windows-1252 has none. */
    public static int encode(char c) {
        if (c < 0x80 || (c > 0x9F && c <= 0xFF)) return c;
        for (int i = 0; i < HIGH.length; i++) {
            if (HIGH[i] == c) return 0x80 + i;
        }
        return -1;
    }

    /** The index of the first character that cannot be stored, or -1 when all can. */
    public static int firstUnencodable(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (encode(text.charAt(i)) < 0) return i;
        }
        return -1;
    }

    /**
     * Encode {@code text}.
     *
     * @throws OpenPhotexException (code {@code BAD_TEXT}) for a character it cannot store
     */
    public static byte[] encode(String text) {
        byte[] out = new byte[text.length()];
        for (int i = 0; i < out.length; i++) {
            int b = encode(text.charAt(i));
            if (b < 0) throw new OpenPhotexException("BAD_TEXT", "Character " + i + " of \"" + text + "\" cannot be stored as 8-bit text.");
            out[i] = (byte) b;
        }
        return out;
    }
}

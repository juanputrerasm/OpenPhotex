package openphotex.mtm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * MTM2's Hall of Fame (the file {@code MTM2 High Scores} in the game folder), text enciphered in 8-byte blocks. Ports
 * {@code src/mtm/high-scores.ts}, which describes the cipher and the text.
 */
public final class HighScores {
    private HighScores() {}

    public static final String HIGH_SCORES_FILE = "MTM2 High Scores";

    private static final int KEY0 = 0x5657cd21;
    private static final int KEY1 = 0x1e8ed81f;
    private static final int KEY2 = 0xf7041c22;
    private static final int KEY3 = 0x75055f5e;
    private static final int DELTA = 0x60cd2161;
    private static final int ROUNDS = 64;
    private static final Pattern NUMBER = Pattern.compile("[-+]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][-+]?[0-9]+)?");

    /**
     * An entry.
     *
     * @param time seconds: a race or lap time, or a Summit Rumble's length
     * @param skill 0 Rookie, 1 Intermediate, 2 Professional
     */
    public record MtmHighScore(String date, String driver, String truck, double time, double points, double skill, boolean summit) {}

    /** A track, by the catalogue's name. */
    public record MtmHighScoreTrack(String track, List<MtmHighScore> entries) {}

    /** The two words of a block deciphered: {@code p} bytes were read up to its end, {@code s} is the running total. */
    private static int[] decipherBlock(int v0, int v1, int p, int s) {
        int sum = (p + ROUNDS) * DELTA + s;
        for (int n = 0; n < ROUNDS; n++) {
            v1 -= (v0 >>> 7) + KEY3 ^ (v0 << 6) + KEY2 ^ sum + v0;
            v0 -= (v1 << 6) + KEY0 ^ (v1 >>> 7) + KEY1 ^ sum + v1;
            sum -= DELTA;
        }
        return new int[] {v0, v1};
    }

    private static int[] encipherBlock(int v0, int v1, int p, int s) {
        int sum = p * DELTA + s;
        for (int n = 0; n < ROUNDS; n++) {
            sum += DELTA;
            v0 += (v1 << 6) + KEY0 ^ (v1 >>> 7) + KEY1 ^ sum + v1;
            v1 += (v0 >>> 7) + KEY3 ^ (v0 << 6) + KEY2 ^ sum + v0;
        }
        return new int[] {v0, v1};
    }

    private static int runningTotal(int s, int v0, int v1) {
        return s + (v0 >>> 6) + (v1 >>> 6);
    }

    /** The plain bytes of an enciphered file (whole blocks only; a trailing part of a block is dropped). */
    public static byte[] decipherHighScores(byte[] bytes) {
        int blocks = bytes.length / 8;
        byte[] out = new byte[blocks * 8];
        int s = 0;
        for (int b = 0; b < blocks; b++) {
            int c0 = Bytes.i32(bytes, b * 8);
            int c1 = Bytes.i32(bytes, b * 8 + 4);
            int[] v = decipherBlock(c0, c1, (b + 1) * 8, s);
            if (b == blocks - 1) {
                // The closing block: the count it was ciphered with is 8b plus however many bytes the last read found.
                for (int k = 7; k >= 0; k--) {
                    int[] t = decipherBlock(c0, c1, b * 8 + k, s);
                    if (textLength(t) == k) {
                        v = t;
                        break;
                    }
                }
            }
            Bytes.putI32(out, b * 8, v[0]);
            Bytes.putI32(out, b * 8 + 4, v[1]);
            s = runningTotal(s, v[0], v[1]);
        }
        return out;
    }

    /** How many of a block's 8 bytes come before its zero padding. */
    private static int textLength(int[] block) {
        byte[] bytes = new byte[8];
        Bytes.putI32(bytes, 0, block[0]);
        Bytes.putI32(bytes, 4, block[1]);
        int n = 8;
        while (n > 0 && bytes[n - 1] == 0) n--;
        return n;
    }

    /** Plain bytes enciphered as the game writes them, with its closing block. */
    public static byte[] encipherHighScores(byte[] plain) {
        int blocks = plain.length / 8 + 1;
        byte[] out = Arrays.copyOf(plain, blocks * 8);
        int s = 0;
        for (int b = 0; b < blocks; b++) {
            // The bytes the game's read returned so far: 8 a block, then what the last read found (none after a full text).
            int p = Math.min(plain.length, (b + 1) * 8);
            int v0 = Bytes.i32(out, b * 8);
            int v1 = Bytes.i32(out, b * 8 + 4);
            int[] v = encipherBlock(v0, v1, p, s);
            Bytes.putI32(out, b * 8, v[0]);
            Bytes.putI32(out, b * 8 + 4, v[1]);
            s = runningTotal(s, v0, v1);
        }
        return out;
    }

    /** The Hall of Fame from the file's bytes; null when they do not read as one. */
    public static List<MtmHighScoreTrack> parseMtmHighScores(byte[] bytes) {
        byte[] plain = decipherHighScores(bytes);
        Reader in = new Reader(Windows1252.decode(plain, 0, Bytes.nul(plain, 0, plain.length)));
        double tracks = in.number();
        if (!Values.isWhole(tracks, 0, 10000)) return null;
        List<MtmHighScoreTrack> out = new ArrayList<>();
        for (int t = 0; t < tracks; t++) {
            String track = in.line();
            double count = in.number();
            if (!Values.isWhole(count, 0, 10000)) return null;
            List<MtmHighScore> entries = new ArrayList<>();
            for (int e = 0; e < count; e++) {
                String date = in.line();
                String driver = in.line();
                String truck = in.line();
                double time = in.number();
                double points = in.number();
                double skill = in.number();
                boolean summit = in.flag();
                if (!Js.isFinite(time) || !Js.isFinite(points) || !Js.isFinite(skill)) return null;
                entries.add(new MtmHighScore(date, driver, truck, time, Values.trunc(points), Values.trunc(skill), summit));
            }
            out.add(new MtmHighScoreTrack(track, entries));
        }
        return out;
    }

    /** Reads one value after another, skipping the whitespace after each. */
    private static final class Reader {
        private final String text;
        private int at;

        Reader(String text) {
            this.text = text;
            space();
        }

        private void space() {
            while (at < text.length() && Js.isWhitespace(text.charAt(at))) at++;
        }

        String line() {
            if (at >= text.length()) return "";
            int end = text.indexOf('\n', at);
            String value = text.substring(at, end < 0 ? text.length() : end);
            at = end < 0 ? text.length() : end + 1;
            space();
            return value.endsWith("\r") ? value.substring(0, value.length() - 1) : value;
        }

        double number() {
            if (at >= text.length()) return Double.NaN;
            Matcher m = NUMBER.matcher(text).region(at, Math.min(at + 64, text.length()));
            if (!m.lookingAt()) return Double.NaN;
            at = m.end();
            space();
            return Js.number(m.group());
        }

        boolean flag() {
            boolean set = at < text.length() && text.charAt(at) == '1';
            at++;
            space();
            return set;
        }
    }

    /** The file's bytes for a Hall of Fame, enciphered as the game writes it. An entry without a date gets 01/01/98. */
    public static byte[] writeMtmHighScores(List<MtmHighScoreTrack> tracks) {
        List<String> lines = new ArrayList<>();
        lines.add(String.valueOf(tracks.size()));
        for (MtmHighScoreTrack t : tracks) {
            lines.add(t.track());
            lines.add(String.valueOf(t.entries().size()));
            for (MtmHighScore e : t.entries()) {
                lines.add(e.date() == null || e.date().isEmpty() ? "01/01/98" : e.date());
                lines.add(e.driver());
                lines.add(e.truck());
                lines.add(Js.string(Js.round((Js.isFinite(e.time()) ? e.time() : 0) * 100) / 100));
                lines.add(shortText(e.points()));
                lines.add(shortText(e.skill()));
                lines.add(e.summit() ? "1" : "0");
            }
        }
        String text = String.join("\n", lines) + "\n";
        byte[] plain = new byte[text.length()];
        for (int i = 0; i < plain.length; i++) plain[i] = (byte) text.charAt(i);
        return encipherHighScores(plain);
    }

    private static String shortText(double n) {
        return Js.string(Math.max(-32768, Math.min(32767, Js.orZero(Values.trunc(n)))));
    }
}

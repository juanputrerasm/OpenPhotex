package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * MTM2 sound data: a sample's loop points ({@code .KLP}) and a level's ambient sounds ({@code DATA\SOUNDnnn.TXT}). Ports
 * {@code src/mtm/sound.ts}, which documents both layouts.
 */
public final class MtmSound {
    private MtmSound() {}

    /**
     * A loop, in samples.
     *
     * @param end the last sample, as the game keeps it; null for the end of the sample
     */
    public record KlpLoop(double start, Double end) {}

    /**
     * A .KLP.
     *
     * @param type 0..6
     * @param mode 1 or 2, or 0 without loops; not traced yet
     * @param flag set by types 4 and 6
     */
    public record MtmKlp(int type, int mode, boolean flag, List<KlpLoop> loops) {}

    /** A sound played now and then, {@code timerMin} to {@code timerMax} seconds apart. NaN marks an unreadable number. */
    public record MtmOneShotSound(String wav, double volume, double timerMin, double timerMax, double weatherMask) {}

    /** A sound that loops. NaN marks an unreadable number. */
    public record MtmLoopedSound(String wav, double volume, double weatherMask) {}

    public record MtmAmbientSounds(String checkpointWav, String finishLapWav, List<MtmOneShotSound> oneShots, List<MtmLoopedSound> loops) {}

    public static MtmKlp parseKlp(byte[] input) {
        return parseKlp(Windows1252.decode(input));
    }

    /** Read a .KLP; null when the game would ignore it. Checks against the sample's length need the WAV. */
    public static MtmKlp parseKlp(String input) {
        List<Double> tokens = new ArrayList<>();
        for (int i = 0; i < input.length(); ) {
            int from = i;
            while (i < input.length() && !Js.isWhitespace(input.charAt(i))) i++;
            if (i > from) {
                double n = Js.parseInt(input.substring(from, i));
                if (!Js.isFinite(n)) return null;
                tokens.add(n);
            } else {
                i++;
            }
        }
        if (tokens.isEmpty() || tokens.get(0) < 0 || tokens.get(0) > 6) return null;
        int type = tokens.get(0).intValue();
        if (type == 0) return new MtmKlp(0, 0, false, List.of());
        if (type < 3) {
            if (tokens.size() < 3) return null;
            return new MtmKlp(type, type, false, List.of(new KlpLoop(tokens.get(1), endOf(tokens.get(2) - 1))));
        }
        double count = tokens.size() < 2 ? 0 : tokens.get(1);
        if (count < 1 || count > 20 || tokens.size() < 2 + count * 2) return null;
        List<KlpLoop> loops = new ArrayList<>();
        for (int i = 0; i < count; i++) loops.add(new KlpLoop(tokens.get(3 + i * 2), endOf(tokens.get(2 + i * 2))));
        return new MtmKlp(type, type > 4 ? 2 : 1, (type & 1) == 0, loops);
    }

    private static Double endOf(double raw) {
        return raw <= 0 ? null : (Double) raw;
    }

    public static byte[] writeKlp(MtmKlp klp) {
        return writeKlp(klp.type(), klp.loops());
    }

    /**
     * The inverse of {@link #parseKlp}. Types 1 and 2 hold one loop as {@code start end+1}, types 3 to 6 a count and
     * {@code end start} pairs; an open end is 0.
     */
    public static byte[] writeKlp(int type, List<KlpLoop> loops) {
        List<String> tokens = new ArrayList<>();
        tokens.add(Integer.toString(type));
        if (type == 1 || type == 2) {
            KlpLoop loop = loops.isEmpty() ? new KlpLoop(0, null) : loops.get(0);
            tokens.add(Js.string(loop.start()));
            tokens.add(loop.end() == null ? "0" : Js.string(loop.end() + 1));
        } else if (type >= 3) {
            tokens.add(Integer.toString(loops.size()));
            for (KlpLoop loop : loops) {
                tokens.add(loop.end() == null ? "0" : Js.string(loop.end()));
                tokens.add(Js.string(loop.start()));
            }
        }
        return Windows1252.encode(String.join(" ", tokens) + "\r\n");
    }

    public static MtmAmbientSounds parseMtmAmbientSounds(byte[] input) {
        return parseMtmAmbientSounds(Windows1252.decode(input));
    }

    /** Read a SOUNDnnn.TXT: positional, a label line before each value and before each list. */
    public static MtmAmbientSounds parseMtmAmbientSounds(String input) {
        List<String> rows = new ArrayList<>();
        for (String line : SitFile.toLines(input)) {
            String row = Js.trim(line);
            if (!row.isEmpty()) rows.add(row);
        }
        List<MtmOneShotSound> oneShots = new ArrayList<>();
        List<MtmLoopedSound> loops = new ArrayList<>();
        double oneShotCount = Js.parseInt(row(rows, 5));
        int at = 7;
        for (int n = 0; n < oneShotCount && at < rows.size(); n++) {
            String[] f = rows.get(at++).split(",", -1);
            oneShots.add(new MtmOneShotSound(Js.trim(f[0]), number(f, 1), number(f, 2), number(f, 3), integer(f, 4)));
        }
        double loopCount = Js.parseInt(row(rows, at + 1));
        at += 3;
        for (int n = 0; n < loopCount && at < rows.size(); n++) {
            String[] f = rows.get(at++).split(",", -1);
            loops.add(new MtmLoopedSound(Js.trim(f[0]), number(f, 1), integer(f, 2)));
        }
        return new MtmAmbientSounds(row(rows, 1), row(rows, 3), oneShots, loops);
    }

    private static String row(List<String> rows, int i) {
        return i < rows.size() ? rows.get(i) : "";
    }

    private static double number(String[] fields, int i) {
        return i < fields.length ? Js.parseFloat(fields[i]) : Double.NaN;
    }

    private static double integer(String[] fields, int i) {
        return i < fields.length ? Js.parseInt(fields[i]) : Double.NaN;
    }

    /** Whether a weather-masked sound plays in a weather state (0..8). */
    public static boolean weatherMaskIncludes(double mask, double weather) {
        return (Js.toInt32(mask) >> Js.toInt32(weather) & 1) == 1;
    }
}

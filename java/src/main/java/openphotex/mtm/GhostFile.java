package openphotex.mtm;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * A Time Attack ghost ({@code Ghosts\*.gst}, Community Patch 4): one best lap as text. Ports {@code src/mtm/ghost.ts}, which
 * lists the 29 columns of a sample. Names inside are data, never a path.
 */
public final class GhostFile {
    private GhostFile() {}

    public static final String GHOST_MAGIC = "MTM2GHOST 1";
    public static final int GHOST_COLUMNS = 29;
    public static final int GHOST_RATE_HZ = 25;
    public static final int GHOST_MAX_SAMPLES = 200000;
    public static final int GHOST_MAX_SPLITS = 100;
    public static final int GHOST_MAX_LINE = 1024;

    private static final Map<String, Integer> LIMITS = Map.of("track", 63, "trackname", 95, "truck", 63, "truckname", 95, "driver", 63);

    /**
     * A ghost.
     *
     * @param splits cumulative checkpoint times of the lap, seconds
     * @param samples n x 29 numbers, row after row
     */
    public record Ghost(
            String track, String trackName, String truck, String truckName, String driver, double lapTime, double[] splits, double[] samples) {}

    public static Ghost parseGhost(byte[] input) {
        return parseGhost(Windows1252.decode(input));
    }

    /**
     * Read a ghost.
     *
     * @throws OpenPhotexException (code {@code RangeError}) naming what is wrong
     */
    public static Ghost parseGhost(String text) {
        if (!text.endsWith("\n")) throw bad("the last line is not terminated");
        String[] lines = text.substring(0, text.length() - 1).split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].endsWith("\r")) lines[i] = lines[i].substring(0, lines[i].length() - 1);
        }
        for (String line : lines) if (line.length() > GHOST_MAX_LINE) throw bad("a line is over " + GHOST_MAX_LINE + " characters");
        if (!lines[0].equals(GHOST_MAGIC)) throw bad("not an MTM2GHOST 1 file");
        String track = keyed(lines, 1, "track");
        String trackName = keyed(lines, 2, "trackname");
        String truck = keyed(lines, 3, "truck");
        String truckName = keyed(lines, 4, "truckname");
        String driver = keyed(lines, 5, "driver");
        double lapTime = finite(keyed(lines, 6, "laptime"), "laptime", 1e6);
        if (!(lapTime > 0)) throw bad("laptime must be above 0");
        List<String> parts = Stream.of(keyed(lines, 7, "splits").split(" ", -1)).filter(v -> !v.isEmpty()).toList();
        double splitCount = parts.isEmpty() ? Double.NaN : Js.number(parts.get(0));
        if (!Values.isWhole(splitCount, 0, GHOST_MAX_SPLITS) || parts.size() != splitCount + 1) throw bad("bad splits line");
        double[] splits = parts.stream().skip(1).mapToDouble(v -> finite(v, "split", 1e7)).toArray();
        double count = Js.number(keyed(lines, 8, "samples"));
        if (!Values.isWhole(count, 2, GHOST_MAX_SAMPLES)) throw bad("samples must be 2..200000");
        int at = 9;
        int n = (int) count;
        if (lines.length - at != n) throw bad(n + " samples announced, " + (lines.length - at) + " lines follow");
        double[] samples = new double[n * GHOST_COLUMNS];
        for (int i = 0; i < n; i++) {
            String[] row = lines[at + i].split(" ", -1);
            if (row.length != GHOST_COLUMNS) throw bad("sample " + (i + 1) + " has " + row.length + " values, not " + GHOST_COLUMNS);
            int from = i * GHOST_COLUMNS;
            for (int c = 0; c < GHOST_COLUMNS; c++) {
                samples[from + c] = finite(row[c], "sample " + (i + 1) + " value " + (c + 1), c >= 1 && c <= 3 ? 1e6 : 1e7);
            }
            if (i > 0 && samples[from] < samples[from - GHOST_COLUMNS]) throw bad("sample " + (i + 1) + "'s time goes back");
        }
        return new Ghost(track, trackName, truck, truckName, driver, lapTime, splits, samples);
    }

    private static OpenPhotexException bad(String what) {
        return OpenPhotexException.range("ghost: " + what);
    }

    private static String keyed(String[] lines, int at, String key) {
        String line = at < lines.length ? lines[at] : "";
        if (!line.startsWith(key + " ") && !line.equals(key)) throw bad("expected \"" + key + "\"");
        String value = line.substring(Math.min(key.length() + 1, line.length()));
        Integer limit = LIMITS.get(key);
        if (limit != null && value.length() > limit) throw bad(key + " is over " + limit + " characters");
        return value;
    }

    private static double finite(String v, String what, double max) {
        double n = Js.number(v);
        if (Js.trim(v).isEmpty() || !Js.isFinite(n) || Math.abs(n) > max) throw bad(what + " " + v + " is out of range");
        return n;
    }

    /** {@code String(Number(v.toPrecision(9)))}. */
    private static String nineDigits(double v) {
        if (!Js.isFinite(v)) return Js.string(v);
        return Js.string(new BigDecimal(v).round(new MathContext(9, RoundingMode.HALF_UP)).doubleValue());
    }

    private static String join(double[] values, int from, int to) {
        StringBuilder out = new StringBuilder();
        for (int i = from; i < to; i++) out.append(i > from ? " " : "").append(nineDigits(values[i]));
        return out.toString();
    }

    /**
     * A ghost's text ("\n" lines).
     *
     * @throws OpenPhotexException (code {@code RangeError}) for values the reader would refuse
     */
    public static String writeGhost(Ghost g) {
        int n = g.samples().length / GHOST_COLUMNS;
        if (g.samples().length % GHOST_COLUMNS != 0 || n < 2 || n > GHOST_MAX_SAMPLES) throw bad("samples must be 2..200000 rows of 29");
        if (g.splits().length > GHOST_MAX_SPLITS) throw bad("at most 100 splits");
        Map<String, String> names = new LinkedHashMap<>();
        names.put("track", g.track());
        names.put("trackname", g.trackName());
        names.put("truck", g.truck());
        names.put("truckname", g.truckName());
        names.put("driver", g.driver());
        List<String> out = new ArrayList<>(List.of(GHOST_MAGIC));
        names.forEach((key, value) -> {
            if (value.length() > LIMITS.get(key) || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) throw bad(key + " does not fit");
            out.add(key + " " + value);
        });
        out.add("laptime " + nineDigits(g.lapTime()));
        int splits = g.splits().length;
        out.add("splits " + splits + (splits > 0 ? " " + join(g.splits(), 0, splits) : ""));
        out.add("samples " + n);
        for (int i = 0; i < n; i++) out.add(join(g.samples(), i * GHOST_COLUMNS, (i + 1) * GHOST_COLUMNS));
        String text = String.join("\n", out) + "\n";
        parseGhost(text);
        return text;
    }
}

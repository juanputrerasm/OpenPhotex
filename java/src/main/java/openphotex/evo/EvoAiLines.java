package openphotex.evo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * 4x4 Evolution's recorded AI laps, {@code AI\CLASSc\AI_cnTRACK.TXT}: a text header, then samples of a position, a speed and
 * the checkpoint the driver heads for. Ports {@code src/evo/ai-line.ts}.
 */
public final class EvoAiLines {
    private EvoAiLines() {}

    private static final String NUMBER = "(-?[0-9]+(?:\\.[0-9]+)?)";
    private static final Pattern POSITION = Pattern.compile(NUMBER + "," + EvoFields.SPACE + "*" + NUMBER + "," + EvoFields.SPACE + "*" + NUMBER);
    private static final Pattern SPEED = Pattern.compile(NUMBER);
    private static final Pattern HEADER = Pattern.compile("([A-Za-z ]+):" + EvoFields.SPACE + "*([^\\n\\r\\u2028\\u2029]*)");
    private static final Pattern NAME = Pattern.compile(
            "(?:^|[\\\\/])AI[\\\\/]CLASS([0-9])[\\\\/]AI_([0-9])([0-9])([^\\n\\r\\u2028\\u2029]+)\\.TXT\\z", Pattern.CASE_INSENSITIVE);

    /** A run's distance from the recorded lines is its median over this many samples. */
    private static final int RUN_SAMPLES = 5;
    /**
     * Median distance, in world units, beyond which a run is not being driven. Lap runs on TERRAMAR sit a median of 40 or
     * less from a recorded line; the two stray runs at the end of its list are 96 and 193 away.
     */
    private static final double OFF_LINE_DISTANCE = 80;

    /**
     * A parsed AI line.
     *
     * @param lapTime as written
     * @param points the samples' (x, height, z), in .SIT axes
     * @param speeds each sample's recorded speed, ft/s; NaN where a sample has none
     */
    public record EvoAiLine(String driver, String lapTime, List<double[]> points, double[] speeds) {}

    /** What an AI line's file name says: its truck class and line number. */
    public record EvoAiLineName(int truckClass, int line) {}

    /** A straight of a course, from (x, height, z) to (x, height, z). */
    public interface CourseRun {
        double[] start();

        double[] end();
    }

    public static EvoAiLine parseEvoAiLine(byte[] bytes) {
        Map<String, String> header = new HashMap<>();
        List<double[]> points = new ArrayList<>();
        List<Double> speeds = new ArrayList<>();
        boolean afterPosition = false;
        for (String raw : Windows1252.decode(bytes).split("\r?\n", -1)) {
            String line = Js.trim(raw);
            Matcher field = HEADER.matcher(line);
            if (points.isEmpty() && field.matches()) {
                header.put(Js.trim(field.group(1)), Js.trim(field.group(2)));
                continue;
            }
            Matcher position = POSITION.matcher(line);
            if (position.matches()) {
                points.add(new double[] {Js.number(position.group(1)), Js.number(position.group(2)), Js.number(position.group(3))});
                speeds.add(Double.NaN);
                afterPosition = true;
                continue;
            }
            if (afterPosition && SPEED.matcher(line).matches()) speeds.set(speeds.size() - 1, Js.number(line));
            afterPosition = false;
        }
        return new EvoAiLine(header.getOrDefault("Driver Name", ""), header.getOrDefault("Lap Time", ""), points, EvoFields.array(speeds));
    }

    /** Reads {@code AI\CLASSc\AI_cnTRACK.TXT}; null when the name is not one of {@code trackStem}'s. */
    public static EvoAiLineName matchEvoAiLineName(String name, String trackStem) {
        Matcher m = NAME.matcher(name);
        if (!m.find() || !Js.upper(m.group(4)).equals(Js.upper(trackStem))) return null;
        return new EvoAiLineName(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(3)));
    }

    /**
     * The course runs that make up a lap, judged against the recorded lines. Only runs at the end of the list are dropped,
     * and only while each is off every line. Without recorded lines nothing is dropped.
     */
    public static <T extends CourseRun> List<T> lapRuns(List<T> runs, List<EvoAiLine> lines) {
        List<double[]> samples = lines.stream().flatMap(line -> line.points().stream()).toList();
        if (samples.isEmpty() || runs.size() < 3) return runs;
        int keep = runs.size();
        while (keep > 2 && offLine(runs.get(keep - 1), samples)) keep--;
        return runs.subList(0, keep);
    }

    private static boolean offLine(CourseRun run, List<double[]> samples) {
        double[] start = run.start();
        double[] end = run.end();
        double[] d = new double[RUN_SAMPLES];
        for (int k = 0; k < RUN_SAMPLES; k++) {
            double t = k / (double) (RUN_SAMPLES - 1);
            d[k] = nearest(samples, start[0] + (end[0] - start[0]) * t, start[2] + (end[2] - start[2]) * t);
        }
        Arrays.sort(d);
        return d[(RUN_SAMPLES - 1) / 2] > OFF_LINE_DISTANCE;
    }

    private static double nearest(List<double[]> samples, double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for (double[] p : samples) {
            double d = (p[0] - x) * (p[0] - x) + (p[2] - z) * (p[2] - z);
            if (d < best) best = d;
        }
        return Math.sqrt(best);
    }
}

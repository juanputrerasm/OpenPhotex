package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Community Patch 4's tournament files, {@code Tournaments\*.trn} (presets) and {@code *.trs} (a season in progress):
 * {@code key=value} text. Ports {@code src/mtm/series.ts}, which lists the keys. Not MTM1's .TRN: see {@link TrnFile}.
 */
public final class SeriesFile {
    private SeriesFile() {}

    public static final String SERIES_MAGIC = "MTM2 Series 1.0";
    public static final int SERIES_MAX_ROUNDS = 128;
    public static final int SERIES_MAX_ENTRANTS = 16;
    public static final int SERIES_MAX_FILES = 64;

    /** A round; weather 0 is random. */
    public record SeriesRound(String track, String pod, double laps, double weather) {}

    /** An entrant; {@code ai} is its opaque computer state, or null. */
    public record SeriesEntrant(String truck, String pod, boolean player, double points, String name, String ai) {}

    public record SeriesResult(double points, double place, boolean contested) {}

    /** A season in progress. {@code results} is per round, then per entrant. */
    public record SeriesProgress(
            double currentRound, String playerTruck, double banked, List<SeriesEntrant> entrants, List<List<SeriesResult>> results) {}

    /**
     * A tournament.
     *
     * @param format 0 standard, 1 drags only
     * @param scoring 0 classic, 1 championship
     * @param aiSpeed percent, or null to keep the player's
     * @param field opponents
     * @param progress null for a preset
     */
    public record Series(
            String name, String description, int format, int scoring, boolean sonic, Double aiSpeed, double field, List<SeriesRound> rounds,
            SeriesProgress progress) {}

    public static Series parseSeries(byte[] input) {
        return parseSeries(Windows1252.decode(input));
    }

    /** @throws OpenPhotexException (code {@code RangeError}) when the first line is not {@link #SERIES_MAGIC} */
    public static Series parseSeries(String input) {
        List<String> lines = SitFile.toLines(input);
        if (!Js.trim(lines.get(0)).equals(SERIES_MAGIC)) {
            throw OpenPhotexException.range("series: the first line must be \"" + SERIES_MAGIC + "\"");
        }
        String name = "";
        String description = "";
        int format = 0;
        int scoring = 0;
        boolean sonic = false;
        Double aiSpeed = null;
        double field = 7;
        List<SeriesRound> rounds = new ArrayList<>();
        List<SeriesEntrant> entrants = new ArrayList<>();
        List<SeriesResult> results = new ArrayList<>();
        List<String> ai = new ArrayList<>();
        boolean progress = false;
        double currentRound = 0;
        String playerTruck = "";
        double banked = 0;
        int entrantCount = 0;
        int roundCount = SERIES_MAX_ROUNDS;
        for (String raw : lines.subList(1, lines.size())) {
            int eq = raw.indexOf('=');
            if (eq < 0) continue;
            String value = Js.trim(raw.substring(eq + 1));
            double number = Values.finiteInt(value, 0);
            switch (Js.upper(Js.trim(raw.substring(0, eq)))) {
                case "NAME" -> name = value;
                case "DESCR" -> description = value;
                case "FORMAT" -> format = number == 1 ? 1 : 0;
                case "SCORING" -> scoring = number == 1 ? 1 : 0;
                case "SONIC" -> sonic = number != 0;
                case "AISPEED" -> aiSpeed = Values.finiteInt(value, 100);
                case "FIELD" -> field = Math.max(0, number);
                case "ROUNDS" -> roundCount = (int) Math.min(SERIES_MAX_ROUNDS, Math.max(0, number));
                case "R" -> {
                    if (rounds.size() < SERIES_MAX_ROUNDS) rounds.add(round(value.split(",", -1)));
                }
                case "PROGRESS" -> progress = number == 1;
                case "CURROUND" -> currentRound = Math.max(0, number);
                case "PLAYERTRUCK" -> playerTruck = value;
                case "BANKED" -> banked = number;
                case "ENTRANTS" -> entrantCount = (int) Math.min(SERIES_MAX_ENTRANTS, Math.max(0, number));
                case "E" -> {
                    if (entrants.size() < SERIES_MAX_ENTRANTS) entrants.add(entrant(value.split(",", 5)));
                }
                case "RP" -> {
                    String[] v = value.split("/", -1);
                    results.add(new SeriesResult(Values.finiteInt(part(v, 0), 0), Values.finiteInt(part(v, 1), 0), Values.finiteInt(part(v, 2), 0) != 0));
                }
                case "X" -> ai.add(value);
                default -> { }
            }
        }
        rounds = rounds.subList(0, Math.min(roundCount, rounds.size()));
        if (!progress) return new Series(name, description, format, scoring, sonic, aiSpeed, field, rounds, null);

        int size = entrantCount == 0 ? entrants.size() : Math.min(entrantCount, entrants.size());
        List<SeriesEntrant> racing = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            SeriesEntrant e = entrants.get(i);
            racing.add(new SeriesEntrant(e.truck(), e.pod(), e.player(), e.points(), e.name(), i < ai.size() ? ai.get(i) : null));
        }
        List<List<SeriesResult>> byRound = new ArrayList<>();
        for (int k = 0; size > 0 && k < results.size(); k += size) byRound.add(results.subList(k, Math.min(k + size, results.size())));
        return new Series(name, description, format, scoring, sonic, aiSpeed, field, rounds,
                new SeriesProgress(currentRound, playerTruck, banked, racing, byRound));
    }

    private static String part(String[] parts, int i) {
        return i < parts.length ? Js.trim(parts[i]) : "";
    }

    private static SeriesRound round(String[] v) {
        double weather = Values.finiteInt(part(v, 3), 0);
        return new SeriesRound(part(v, 0), part(v, 1), Math.max(1, Values.finiteInt(part(v, 2), 1)), weather == -2 ? 0 : weather);
    }

    /** The name is the last value and may hold commas. */
    private static SeriesEntrant entrant(String[] v) {
        return new SeriesEntrant(part(v, 0), part(v, 1), Values.finiteInt(part(v, 2), 0) != 0, Values.finiteInt(part(v, 3), 0), part(v, 4), null);
    }

    private static String clean(String v) {
        return v.replace('\r', ' ').replace('\n', ' ');
    }

    private static String whole(double v) {
        return Js.string(Js.round(v));
    }

    /**
     * The file's text, CR LF lines.
     *
     * @throws OpenPhotexException (code {@code RangeError}) for too many rounds or entrants
     */
    public static String writeSeries(Series s) {
        if (s.rounds().size() > SERIES_MAX_ROUNDS) throw OpenPhotexException.range("series: at most " + SERIES_MAX_ROUNDS + " rounds");
        List<String> out = new ArrayList<>(List.of(SERIES_MAGIC, "NAME=" + clean(s.name()), "DESCR=" + clean(s.description()),
                "FORMAT=" + s.format(), "SCORING=" + s.scoring(), "SONIC=" + (s.sonic() ? 1 : 0)));
        if (s.aiSpeed() != null) out.add("AISPEED=" + whole(s.aiSpeed()));
        out.add("FIELD=" + Js.string(s.field()));
        out.add("ROUNDS=" + s.rounds().size());
        for (SeriesRound r : s.rounds()) {
            out.add("R=" + String.join(",", clean(r.track()), clean(r.pod()), Js.string(r.laps()), Js.string(r.weather())));
        }
        SeriesProgress p = s.progress();
        if (p != null) {
            if (p.entrants().size() > SERIES_MAX_ENTRANTS) throw OpenPhotexException.range("series: at most " + SERIES_MAX_ENTRANTS + " entrants");
            out.addAll(List.of("PROGRESS=1", "CURROUND=" + Js.string(p.currentRound()), "PLAYERTRUCK=" + clean(p.playerTruck()),
                    "BANKED=" + Js.string(p.banked()), "ENTRANTS=" + p.entrants().size()));
            for (SeriesEntrant e : p.entrants()) {
                out.add("E=" + String.join(",", clean(e.truck()), clean(e.pod()), e.player() ? "1" : "0", whole(e.points()), clean(e.name())));
            }
            Stream<SeriesResult> results = p.results().stream().flatMap(List::stream);
            results.forEach(r -> out.add("RP=" + whole(r.points()) + "/" + whole(r.place()) + "/" + (r.contested() ? 1 : 0)));
            for (SeriesEntrant e : p.entrants()) if (e.ai() != null) out.add("X=" + e.ai());
        }
        return String.join("\r\n", out) + "\r\n";
    }
}

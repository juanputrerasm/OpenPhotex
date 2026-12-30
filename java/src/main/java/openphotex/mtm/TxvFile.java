package openphotex.mtm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * {@code DATA\<stem>.TXV}, the MTM2 track version record: {@code key=value} lines and {@code #} comments. Ports
 * {@code src/mtm/txv.ts}, which documents the keys, track format version 6 and a track's ambience. Every line is kept in
 * order, so a tool can write back the keys it does not know. The readers of keys take {@link #parseTxv}'s lines.
 */
public final class TxvFile {
    private TxvFile() {}

    /** Community Patch 4's limits: a line of at most 255 characters, a file of at most 64 KB. */
    public static final int TXV_MAX_LINE = 255;
    public static final int TXV_MAX_BYTES = 65536;

    /** The keys of track format version 6, and those only a .SI3 track may use. */
    public static final List<String> TXV_V6_KEYS =
            List.of("formatVersion", "worldCells", "terrainHeightMap", "terrainHeightStep", "terrainHeightBase", "terrainGrid");
    public static final List<String> TXV_V6_ONLY_KEYS = List.of("worldCells", "terrainHeightMap", "terrainHeightStep", "terrainHeightBase");
    public static final int TXV_FORMAT_VERSION_V6 = 6;
    public static final List<Integer> MTM2_WORLD_CELLS = List.of(256, 512);
    public static final List<Integer> MTM2_HEIGHT_STEPS = List.of(1, 2, 4, 8, 16, 32, 64, 128);
    public static final List<String> TXV_AMBIENCE_KEYS =
            List.of("skyTopColor", "skyBottomColor", "skyHorizon", "skyImage", "fogColor", "fogStartFt", "fogEndFt", "lightTint");

    private static final Pattern WHOLE = Pattern.compile("[+-]?[0-9]+");

    /** A {@code key=value} line, or any other line as written: either {@code key} and {@code value} or {@code text} is null. */
    public record TxvLine(String key, String value, String text) {
        public static TxvLine of(String key, String value) {
            return new TxvLine(key, value, null);
        }

        public static TxvLine of(String text) {
            return new TxvLine(null, null, text);
        }
    }

    public static List<TxvLine> parseTxv(byte[] input) {
        return parseTxv(Windows1252.decode(input));
    }

    /** The lines of a .TXV. Blank ones are dropped. */
    public static List<TxvLine> parseTxv(String input) {
        List<TxvLine> out = new ArrayList<>();
        for (String line : SitFile.toLines(input)) {
            String clean = line.replace("\u001a", "");
            if (Js.trim(clean).isEmpty()) continue;
            int eq = clean.indexOf('=');
            out.add(clean.startsWith("#") || eq < 0 ? TxvLine.of(clean)
                    : TxvLine.of(Js.trim(clean.substring(0, eq)), Js.trim(clean.substring(eq + 1))));
        }
        return out;
    }

    /** The value of a key, compared without case, or null. The last line of a repeated key wins. */
    public static String txvValue(List<TxvLine> lines, String key) {
        String wanted = Js.lower(key);
        String value = null;
        for (TxvLine line : lines) if (line.key() != null && Js.lower(line.key()).equals(wanted)) value = line.value();
        return value;
    }

    public static List<TxvLine> parseTxvAsEngine(byte[] input) {
        return input.length > TXV_MAX_BYTES ? List.of() : engineLines(Windows1252.decode(input));
    }

    /** A .TXV as Community Patch 4 reads it: no lines for a file over 64 KB, and a line over 255 characters is left out. */
    public static List<TxvLine> parseTxvAsEngine(String input) {
        return input.length() > TXV_MAX_BYTES ? List.of() : engineLines(input);
    }

    private static List<TxvLine> engineLines(String text) {
        return parseTxv(SitFile.toLines(text).stream().filter(line -> line.length() <= TXV_MAX_LINE).collect(Collectors.joining("\n")));
    }

    /** The bytes of a .TXV. */
    public static byte[] writeTxv(List<TxvLine> lines) {
        StringBuilder text = new StringBuilder();
        for (TxvLine line : lines) text.append(line.key() != null ? line.key() + "=" + line.value() : line.text()).append("\r\n");
        return Values.lowBytes(text.toString());
    }

    /**
     * The bytes of a .TXV, its version 6 keys checked against the track's situation file extension.
     *
     * @param situation a name or extension ending in .SIT, .SI2 or .SI3; null checks nothing
     * @throws OpenPhotexException (code {@code RangeError}) naming the offending key
     */
    public static byte[] writeTxv(List<TxvLine> lines, String situation) {
        if (situation != null) {
            String ext = Js.upper(afterDot(situation));
            if (ext.equals("SI3")) {
                readTxvV6(lines);
            } else if (ext.equals("SIT") || ext.equals("SI2")) {
                for (String key : TXV_V6_ONLY_KEYS) {
                    if (txvValue(lines, key) != null) throw bad(key + " belongs to a .SI3 track (track format version 6), not a ." + ext);
                }
            } else {
                throw bad("unknown situation file extension ." + ext);
            }
        }
        return writeTxv(lines);
    }

    /** {@code s.replace(/^.*\./, "")}: what follows the first line's last dot. */
    private static String afterDot(String s) {
        int end = 0;
        while (end < s.length() && "\n\r\u2028\u2029".indexOf(s.charAt(end)) < 0) end++;
        return s.substring(s.substring(0, end).lastIndexOf('.') + 1);
    }

    private static OpenPhotexException bad(String what) {
        return OpenPhotexException.range("TXV: " + what);
    }

    /**
     * Set keys, keeping every other line and the order: a key that is present keeps its place and spelling, a new one is
     * appended.
     *
     * @param values text or a number for each key; null removes it
     */
    public static List<TxvLine> setTxvValues(List<TxvLine> lines, Map<String, ?> values) {
        Map<String, TxvLine> pending = new LinkedHashMap<>();
        SrfFile.objectOrder(values).forEach((key, v) -> pending.put(Js.lower(key),
                TxvLine.of(key, v == null ? null : v instanceof Number n ? Js.string(n.doubleValue()) : v.toString())));
        List<TxvLine> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        for (TxvLine line : lines) {
            String lower = line.key() == null ? null : Js.lower(line.key());
            TxvLine set = lower == null ? null : pending.get(lower);
            if (set == null) out.add(line);
            else if (set.value() != null && done.add(lower)) out.add(TxvLine.of(line.key(), set.value()));
        }
        pending.forEach((lower, set) -> {
            if (set.value() != null && !done.contains(lower)) out.add(set);
        });
        return out;
    }

    // ---- the known keys

    /**
     * The keys Community Patch 4 and Traxx give a meaning to, null when absent.
     *
     * @param formatVersion the highest feature level the track uses: 1 classic, 2 lights or movers, 3 vegetation, 4 fog
     *     volumes, 5 a 16-bit terrain grid, 6 track format version 6
     * @param terrainGrid classic, spline or fine
     * @param terrainHeights a height PNG
     * @param waterfalls how many falls {@code WORLD\<stem>.WFL} holds
     * @param raceRules drag, parallel or race: the rules are in {@code WORLD\<level>.CPX}
     * @param uiSmall a declared UI bitmap, as are {@code uiLarge} and {@code logo}
     * @param worldCells this and the last three are version 6 keys as written; {@link #readTxvV6} checks them
     */
    public record TxvInfo(
            Double formatVersion, String tool, String toolVersion, String built, Boolean legacyFallback, Boolean hdTextures,
            Double fogVolumes, Boolean vegetation, Double vegTrees, Double vegClumps, String terrainGrid, String terrainHeights,
            Double waterfalls, String raceRules, String uiSmall, String uiLarge, String logo, Double worldCells, String terrainHeightMap,
            Double terrainHeightStep, Double terrainHeightBase) {}

    public static TxvInfo readTxvInfo(List<TxvLine> lines) {
        String raceRules = nonEmpty(txvValue(lines, "raceRules"));
        return new TxvInfo(integer(lines, "formatVersion"), txvValue(lines, "tool"), txvValue(lines, "toolVersion"), txvValue(lines, "built"),
                flag(lines, "legacyFallback"), flag(lines, "hdTextures"), integer(lines, "fogVolumes"), flag(lines, "vegetation"),
                integer(lines, "vegTrees"), integer(lines, "vegClumps"), txvValue(lines, "terrainGrid"), txvValue(lines, "terrainHeights"),
                integer(lines, "waterfalls"), raceRules == null ? null : Js.lower(raceRules), nonEmpty(txvValue(lines, "uiSmall")),
                nonEmpty(txvValue(lines, "uiLarge")), nonEmpty(txvValue(lines, "logo")), integer(lines, "worldCells"),
                txvValue(lines, "terrainHeightMap"), integer(lines, "terrainHeightStep"), integer(lines, "terrainHeightBase"));
    }

    private static Double integer(List<TxvLine> lines, String key) {
        String v = txvValue(lines, key);
        double n = v == null ? Double.NaN : Js.parseInt(v);
        return Js.isFinite(n) ? (Double) n : null;
    }

    private static Boolean flag(List<TxvLine> lines, String key) {
        Double n = integer(lines, key);
        return n == null ? null : (Boolean) (n != 0);
    }

    private static String nonEmpty(String v) {
        return v == null || v.isEmpty() ? null : v;
    }

    // ---- track format version 6

    /**
     * The checked version 6 keys of a .SI3 track, defaults filled in.
     *
     * @param worldCells cells a side: 256 or 512
     * @param worldFt the world's side in feet
     * @param terrainHeightMap the heights' entry as written, or null for Community Patch 4's rules
     * @param terrainHeightStep steps per foot
     * @param terrainHeightBase whole feet added to every height
     * @param terrainGrid classic, spline or fine; null when absent or unknown
     */
    public record TxvV6(
            double formatVersion, int worldCells, int worldFt, String terrainHeightMap, int terrainHeightStep, int terrainHeightBase,
            String terrainGrid, List<String> warnings) {}

    /**
     * Read and check the version 6 keys of a .SI3 track's .TXV.
     *
     * @param lines null for a track without one, which is refused
     * @throws OpenPhotexException (code {@code RangeError}) naming the key
     */
    public static TxvV6 readTxvV6(List<TxvLine> lines) {
        if (lines == null) throw bad("a .SI3 track needs DATA\\<stem>.TXV with formatVersion=6");
        List<String> warnings = new ArrayList<>();
        double version = whole(lines, "formatVersion", Double.NaN);
        if (Double.isNaN(version)) throw bad("formatVersion is missing; a .SI3 track needs formatVersion=6");
        if (version < TXV_FORMAT_VERSION_V6) throw bad("formatVersion=" + Js.string(version) + "; a .SI3 track needs formatVersion=6");
        if (version > TXV_FORMAT_VERSION_V6) warnings.add("formatVersion=" + Js.string(version) + ": this track may need a newer build");
        double cells = whole(lines, "worldCells", 256);
        if (cells != 256 && cells != 512) throw bad("worldCells=" + Js.string(cells) + "; allowed: 256 or 512");
        double step = whole(lines, "terrainHeightStep", 128);
        if (MTM2_HEIGHT_STEPS.stream().noneMatch(s -> s == step)) {
            throw bad("terrainHeightStep=" + Js.string(step) + "; allowed: 1, 2, 4, 8, 16, 32, 64 or 128");
        }
        double base = whole(lines, "terrainHeightBase", 0);
        if (base < 0 || base > 32767) throw bad("terrainHeightBase=" + Js.string(base) + "; allowed: 0 to 32767");
        String gridRaw = txvValue(lines, "terrainGrid");
        String grid = gridRaw == null ? null : Js.lower(gridRaw);
        if (grid != null && !List.of("classic", "spline", "fine").contains(grid)) {
            grid = null;
            warnings.add("terrainGrid=" + gridRaw + ": this track may need a newer build (read as classic)");
        }
        String map = txvValue(lines, "terrainHeightMap");
        // An empty name ends here too: the TypeScript's own message for it is never reached.
        if (map != null && !Js.lower(map).endsWith(".png") && !Js.lower(map).endsWith(".raw")) {
            throw bad("terrainHeightMap=" + map + "; it must name a .PNG or a .RAW");
        }
        if (cells == 512 && map == null) throw bad("terrainHeightMap is required with worldCells=512");
        return new TxvV6(version, (int) cells, (int) cells * 32, map, (int) step, (int) base, grid, warnings);
    }

    private static double whole(List<TxvLine> lines, String key, double otherwise) {
        String v = txvValue(lines, key);
        if (v == null) return otherwise;
        if (!WHOLE.matcher(v).matches()) throw bad(key + "=" + v + " is not a whole number");
        return Js.parseInt(v);
    }

    /** True when a .TXV uses a version 6 key other than formatVersion and terrainGrid: such a track must be a .SI3. */
    public static boolean txvUsesV6Keys(List<TxvLine> lines) {
        return TXV_V6_ONLY_KEYS.stream().anyMatch(k -> txvValue(lines, k) != null);
    }

    // ---- ambience

    /**
     * A track's own sky, haze and light in Clear weather. Colours are 0 to 255; what is absent is null.
     *
     * @param skyHorizon where the top colour is reached, 0.01 to 1
     * @param skyImage the picture's entry as written
     * @param lightTint multipliers with a mean of 1
     * @param sky whether the track gives a sky of its own (a colour or a picture)
     */
    public record TxvAmbience(
            double[] skyTop, double[] skyBottom, double skyHorizon, String skyImage, double[] fogColor, Double fogStartFt, Double fogEndFt,
            double[] lightTint, boolean sky) {}

    /** The ambience keys of a .TXV, or null when it has none of them (or {@code lines} is null). */
    public static TxvAmbience readTxvAmbience(List<TxvLine> lines) {
        if (lines == null) return null;
        double[] tint = triple(txvValue(lines, "lightTint"), 4);
        double mean = tint == null ? 0 : (tint[0] + tint[1] + tint[2]) / 3;
        double[] lightTint = mean > 0 ? new double[] {tint[0] / mean, tint[1] / mean, tint[2] / mean} : null;
        double[] skyTop = colour(lines, "skyTopColor");
        double[] skyBottom = colour(lines, "skyBottomColor");
        double[] fogColor = colour(lines, "fogColor");
        String image = txvValue(lines, "skyImage");
        String skyImage = image == null ? null : nonEmpty(Js.trim(image));
        boolean sky = skyTop != null || skyBottom != null || skyImage != null;
        if (!sky && fogColor == null && lightTint == null) return null;
        Double horizon = ranged(txvValue(lines, "skyHorizon"), 0.01, 1);
        return new TxvAmbience(skyTop, skyBottom, horizon == null ? 0.25 : horizon, skyImage, fogColor,
                ranged(txvValue(lines, "fogStartFt"), 0, 1e6), ranged(txvValue(lines, "fogEndFt"), 1, 1e6), lightTint, sky);
    }

    private static double[] colour(List<TxvLine> lines, String key) {
        double[] v = triple(txvValue(lines, key), 255);
        if (v != null) for (int i = 0; i < 3; i++) v[i] = Js.round(v[i]);
        return v;
    }

    /** Three finite numbers separated by whitespace or commas, clamped to {@code [0, max]}, or null. */
    private static double[] triple(String v, double max) {
        if (v == null) return null;
        StringBuilder spaced = new StringBuilder();
        for (char c : v.toCharArray()) spaced.append(Js.isWhitespace(c) ? ',' : c);
        double[] out = Values.numbers(spaced.toString());
        if (out.length != 3 || !Values.allFinite(out)) return null;
        for (int i = 0; i < 3; i++) out[i] = Math.min(max, Math.max(0, out[i]));
        return out;
    }

    private static Double ranged(String v, double lo, double hi) {
        if (v == null || Js.trim(v).isEmpty()) return null;
        double n = Js.number(v);
        return Js.isFinite(n) ? (Double) Math.min(hi, Math.max(lo, n)) : null;
    }
}

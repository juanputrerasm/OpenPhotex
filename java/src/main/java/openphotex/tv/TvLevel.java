package openphotex.tv;

import java.util.List;
import openphotex.Windows1252;
import openphotex.internal.Js;
import openphotex.pod.PodPaths;

/**
 * The level file (.LVL) of Terminal Velocity, Fury3 and Hellbender: one side file or value per line, by position.
 * Ports {@code src/tv/lvl.ts}.
 */
public final class TvLevel {
    private TvLevel() {}

    /** Which game a level is from; its text is what {@link TvCoords#placementToEditor} takes. */
    public enum TvLvlOrigin {
        TV_F3("TV/F3"),
        HB("HB");

        private final String text;

        TvLvlOrigin(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * A level header. Names are normalized archive paths, null past the end of the file and {@code NULL.xxx} where
     * the level has none ({@link #isNullAssetName}).
     *
     * @param complete whether the header runs to line 21; shorter files are not level headers
     * @param displayName line 22 when it is a real name, else null
     * @param rawOrTnlName the heightfield, or a tunnel level's .TNL
     * @param musicLine line 14 as written
     * @param sunVector three values, NaN where one is not a number
     */
    public record TvLvl(
            TvLvlOrigin origin, int lineCount, boolean complete, String displayName, String briefingName, String rawOrTnlName,
            String clrName, String actName, String texName, String pupName, String aniName, String tdfName, String skyName,
            String skyActName, String defName, String navName, String musicLine, String lteName, double[] sunVector,
            Double shadowIntensity, double[] sunPosition, Double sunIntensity, Double levelValue) {}

    /** {@code NULL.xxx} (upper-cased), empty or null: the slot names no file. */
    public static boolean isNullAssetName(String name) {
        return name == null || name.isEmpty() || name.startsWith("NULL.");
    }

    /** Hellbender's levels carry a {@code !New ground additions} line; the others never do. */
    public static TvLvlOrigin detectTvLvlOrigin(List<String> lines) {
        return lines.stream().anyMatch(line -> Js.trim(line).equals("!New ground additions")) ? TvLvlOrigin.HB : TvLvlOrigin.TV_F3;
    }

    public static TvLvl parseTvLvl(byte[] input) {
        return parseTvLvl(Windows1252.decode(input));
    }

    public static TvLvl parseTvLvl(String input) {
        List<String> lines = List.of(TvText.splitLines(input));
        return new TvLvl(detectTvLvlOrigin(lines), lines.size(), lines.size() >= 22, displayName(TvText.at(lines, 22)),
                name(lines, 1), name(lines, 2), name(lines, 3), name(lines, 4), name(lines, 5), name(lines, 7), name(lines, 8),
                name(lines, 9), name(lines, 10), name(lines, 11), name(lines, 12), name(lines, 13), TvText.at(lines, 14), name(lines, 16),
                triplet(TvText.at(lines, 17)), value(lines, 18), triplet(TvText.at(lines, 19)), value(lines, 20), value(lines, 21));
    }

    /** A level's name from its entry name: the title without .LVL. */
    public static String tvLvlFallbackName(String entryName) {
        String title = PodPaths.podPathTitle(entryName);
        return title.endsWith(".LVL") ? title.substring(0, title.length() - 4) : title;
    }

    private static String displayName(String line) {
        if (line == null) return null;
        String s = Js.trim(line);
        return s.isEmpty() || s.startsWith("!") || s.startsWith(";") || Js.lower(s).equals("null") ? null : s;
    }

    private static String name(List<String> lines, int i) {
        return i < lines.size() ? PodPaths.normalizePodPath(lines.get(i)) : null;
    }

    private static double[] triplet(String line) {
        if (line == null) return null;
        double[] v = TvText.ints(line);
        return v.length < 3 ? null : new double[] {v[0], v[1], v[2]};
    }

    private static Double value(List<String> lines, int i) {
        return i < lines.size() ? (Double) TvText.intOrZero(lines, i) : null;
    }
}

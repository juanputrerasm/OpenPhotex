package openphotex.evo;

import static openphotex.evo.EvoFields.at;
import static openphotex.evo.EvoFields.emptyToNull;
import static openphotex.evo.EvoFields.line;
import static openphotex.evo.EvoFields.real;
import static openphotex.evo.EvoFields.trimmed;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/**
 * 4x4 Evolution's level files: .LVL v1, the terrain manifest and environment record, and Evo 2's .WAT v1 water material.
 * Not the .LVL of the MTM and TV families. Ports {@code src/evo/lvl.ts}.
 */
public final class EvoLvlFile {
    private EvoLvlFile() {}

    /** The comment line, the version and an unidentified 0. */
    private static final int LVL_HEAD_LINES = 3;

    /**
     * A parsed .LVL. Names are as written; a nullable component is null where the file has no such value.
     *
     * @param heightName the 16-bit height grid (.RAW)
     * @param clrName the 16-bit terrain tile-index grid (.CLR)
     * @param texName the terrain and shadow texture table (.TEX)
     * @param trailing lines after the head that match no known label
     */
    public record EvoLvl(
            double version, String sourceName, String heightName, String clrName, String texName, String skyName, String ambientWav,
            Water water, String detailTexture, double[] lightVector, String vegTexture, List<String> trailing) {}

    /** The water; {@code height} is in half units ({@link EvoCoords#EVO_WATER_HEIGHT_DIVISOR}), {@code color} r, g, b, opacity. */
    public record Water(double height, double tideHeight, double tidePeriod, double[] color) {}

    /** A parsed .WAT animated-water material; {@code cycleSpeed} and {@code scale} are u, v. */
    public record EvoWat(String sourceName, double version, String baseName, double[] cycleSpeed, double[] scale, double specularAlpha) {}

    /**
     * Parse a .LVL.
     *
     * @throws OpenPhotexException when the version line is not a number
     */
    public static EvoLvl parseEvoLvl(byte[] bytes, String sourceName) {
        List<String> lines = EvoText.splitEvoLines(bytes);
        double version = Js.parseInt(trimmed(lines, 1));
        if (!Js.isFinite(version)) throw OpenPhotexException.error(sourceName + ": unreadable .LVL version line");

        double[] tide = new double[0];
        double[] color = {255, 255, 255, 0};
        String detailTexture = null;
        double[] lightVector = null;
        String vegTexture = null;
        List<String> trailing = new ArrayList<>();
        for (int i = LVL_HEAD_LINES + 5; i < lines.size(); i++) {
            String label = EvoText.evoLabel(lines.get(i));
            if (label.isEmpty()) continue;
            String value = line(lines, i + 1);
            switch (label) {
                case "waterHeight,waterTideHeight,waterTidePeriod" -> tide = EvoText.evoNumbers(value);
                case "waterR,waterG,waterB,waterOpacity" -> {
                    double[] rgba = EvoText.evoNumbers(value);
                    if (rgba.length == 4) color = rgba;
                }
                case "detailTexture" -> detailTexture = emptyToNull(trimmed(lines, i + 1));
                case "lightSourceVector" -> {
                    double[] vector = EvoText.evoNumbers(value);
                    if (vector.length == 3) lightVector = vector;
                }
                case "vegTexture" -> vegTexture = emptyToNull(trimmed(lines, i + 1));
                default -> {
                    trailing.add(trimmed(lines, i));
                    continue;
                }
            }
            i++;
        }
        return new EvoLvl(version, sourceName, trimmed(lines, LVL_HEAD_LINES), trimmed(lines, LVL_HEAD_LINES + 1),
                trimmed(lines, LVL_HEAD_LINES + 2), trimmed(lines, LVL_HEAD_LINES + 3), trimmed(lines, LVL_HEAD_LINES + 4),
                new Water(at(tide, 0, 0), at(tide, 1, 0), at(tide, 2, 0), color), detailTexture, lightVector, vegTexture, trailing);
    }

    /** Parse a .WAT: upper-case labels, each value on a line of its own. */
    public static EvoWat parseEvoWat(byte[] bytes, String sourceName) {
        List<String> lines = EvoFields.trimmedLines(bytes);
        double version = 1;
        String baseName = null;
        double[] cycleSpeed = {0, 0};
        double[] scale = {64, 64};
        double specularAlpha = 0;
        for (int i = 0; i < lines.size(); i++) {
            String value = line(lines, i + 1);
            String second = line(lines, i + 2);
            switch (Js.upper(lines.get(i))) {
                case "VERSION" -> version = or(EvoFields.integerOrZero(value), 1);
                case "BASE NAME" -> baseName = emptyToNull(value);
                case "CYCLE SPEED" -> cycleSpeed = new double[] {real(value), real(second)};
                case "SCALE" -> scale = new double[] {or(real(value), 64), or(real(second), 64)};
                case "SPEC ALPHA" -> specularAlpha = real(value);
                default -> { }
            }
        }
        return new EvoWat(sourceName, version, baseName, cycleSpeed, scale, specularAlpha);
    }

    private static double or(double value, double otherwise) {
        return value == 0 ? otherwise : value;
    }
}

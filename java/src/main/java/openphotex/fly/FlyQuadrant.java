package openphotex.fly;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * The terrain files of one globe tile quadrant, {@code DATA\Dxxxyyy\G<x><y>.*} in Fly!'s scenery archives. Ports
 * {@code src/fly/quadrant.ts}, which describes each file; see also {@code docs/FLY.md}.
 *
 * <p>Everything is column-major: x (west to east) is the outer index, y (south to north) the inner one, so cell i sits at
 * {@code x = i / 32, y = i % 32}. Numbers read from text are doubles: the files may hold any value.
 *
 * @param heights corner heights in feet, index {@code x * 33 + y}
 * @param textures the .TEX texture names, which .REF indexes
 * @param cellTextures each cell's index into {@code textures}
 * @param cellSubTextures a kind 2 cell's four sub-textures (x0y0, x0y1, x1y0, x1y1), -1 for none; null for other cells
 * @param cellHeights a cell's finer heights, index {@code x * (divisions + 1) + y}, whose corners repeat the .ALT ones;
 *     null for a plain cell
 */
public record FlyQuadrant(
        float[] heights, List<FlyCellType> cellTypes, List<String> textures, int[] cellTextures, double[][] cellSubTextures,
        float[][] cellHeights) {

    /** Corner heights along each side of a quadrant. */
    public static final int FLY_ALT_SIDE = FlyGlobe.FLY_QUADRANT_CELLS + 1;

    private static final int CELLS = FlyGlobe.FLY_QUADRANT_CELLS * FlyGlobe.FLY_QUADRANT_CELLS;
    private static final Pattern TYPE = Pattern.compile("type:_*([0-9]+)_*:_*([0-9]+)_*,_*([0-9]+)".replace("_", FlyTagged.SPACE),
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPACES = Pattern.compile(FlyTagged.SPACE + "+");

    /**
     * A cell's .TYP line.
     *
     * @param kind 0 plain; 1 finer heights in .AL2; 2 finer heights and a 2 x 2 block of sub-textures
     * @param divisions how many steps the cell is divided into along each side: 1, 2 or 4
     */
    public record FlyCellType(double kind, double divisions) {}

    /** What a .REF file says; see {@link FlyQuadrant}. */
    public record FlyCellTextures(int[] cellTextures, double[][] cellSubTextures) {}

    /** The 33 x 33 corner heights of a .ALT file, in feet. */
    public static float[] parseFlyAlt(byte[] bytes, String sourceName) {
        int expected = FLY_ALT_SIDE * FLY_ALT_SIDE * 4;
        if (bytes.length != expected) throw error(sourceName, bytes.length + " bytes, expected " + expected);
        float[] heights = new float[FLY_ALT_SIDE * FLY_ALT_SIDE];
        for (int i = 0; i < heights.length; i++) heights[i] = Bytes.f32(bytes, i * 4);
        return heights;
    }

    /** The texture names of a .TEX file. */
    public static List<String> parseFlyTex(byte[] bytes, String sourceName) {
        List<String> lines = lines(bytes);
        double count = lines.isEmpty() ? Double.NaN : Js.number(lines.get(0));
        if (!Js.isInteger(count) || count < 0) {
            throw error(sourceName, "unreadable texture count \"" + (lines.isEmpty() ? "" : lines.get(0)) + "\"");
        }
        int found = lines.size() - 1;
        if (found < count) throw error(sourceName, Js.string(count) + " textures promised, " + found + " found");
        return List.copyOf(lines.subList(1, 1 + (int) count));
    }

    /** The cell types of a .TYP file. */
    public static List<FlyCellType> parseFlyTyp(byte[] bytes, String sourceName) {
        List<String> lines = lines(bytes);
        if (lines.size() != CELLS) throw error(sourceName, lines.size() + " cells, expected " + CELLS);
        FlyCellType[] types = new FlyCellType[CELLS];
        for (int i = 0; i < CELLS; i++) {
            Matcher m = TYPE.matcher(lines.get(i));
            if (!m.matches() || !m.group(2).equals(m.group(3))) throw error(sourceName, "cell " + i + " reads \"" + lines.get(i) + "\"");
            types[i] = new FlyCellType(Js.number(m.group(1)), Js.number(m.group(2)));
        }
        return List.of(types);
    }

    /** The texture indices of a .REF file, which depend on the cell types. */
    public static FlyCellTextures parseFlyRef(byte[] bytes, List<FlyCellType> cellTypes, String sourceName) {
        Rows rows = new Rows(bytes, sourceName);
        int[] cellTextures = new int[CELLS];
        double[][] cellSubTextures = new double[CELLS][];
        for (int cell = 0; cell < CELLS; cell++) {
            cellTextures[cell] = Js.toInt32(rows.indexes(1, cell)[0]);
            if (cell < cellTypes.size() && cellTypes.get(cell).kind() == 2) {
                double[] first = rows.indexes(2, cell);
                double[] second = rows.indexes(2, cell);
                cellSubTextures[cell] = new double[] {first[0], first[1], second[0], second[1]};
            }
        }
        rows.done();
        return new FlyCellTextures(cellTextures, cellSubTextures);
    }

    /** The finer heights of a .AL2 file, which depend on the cell types. */
    public static float[][] parseFlyAl2(byte[] bytes, List<FlyCellType> cellTypes, String sourceName) {
        Rows rows = new Rows(bytes, sourceName);
        float[][] cellHeights = new float[CELLS][];
        for (int cell = 0; cell < Math.min(CELLS, cellTypes.size()); cell++) {
            FlyCellType type = cellTypes.get(cell);
            if (type.kind() == 0) continue;
            double side = type.divisions() + 1;
            float[] heights = null;
            for (int x = 0; x < side; x++) {
                double[] values = rows.heights(side, cell);
                // Only now is the size known to be one the file really has.
                if (heights == null) heights = new float[values.length * values.length];
                for (int y = 0; y < values.length; y++) heights[x * values.length + y] = (float) values[y];
            }
            cellHeights[cell] = heights;
        }
        rows.done();
        return cellHeights;
    }

    /** A whole quadrant from its five files. {@code al2} may be empty or null for a flat one. */
    public static FlyQuadrant parseFlyQuadrant(byte[] alt, byte[] typ, byte[] tex, byte[] ref, byte[] al2, String sourceName) {
        List<FlyCellType> cellTypes = parseFlyTyp(typ, sourceName + ".TYP");
        FlyCellTextures refs = parseFlyRef(ref, cellTypes, sourceName + ".REF");
        return new FlyQuadrant(parseFlyAlt(alt, sourceName + ".ALT"), cellTypes, parseFlyTex(tex, sourceName + ".TEX"), refs.cellTextures(),
                refs.cellSubTextures(), parseFlyAl2(al2 == null ? new byte[0] : al2, cellTypes, sourceName + ".AL2"));
    }

    /** Lines of numbers separated by spaces, taken in order. */
    private static final class Rows {
        private final List<String> lines;
        private final String sourceName;
        private int at;

        Rows(byte[] bytes, String sourceName) {
            lines = lines(bytes);
            this.sourceName = sourceName;
        }

        /** The next line's numbers, or null when there is no line. Counts a missing line too, as its error does. */
        private double[] next() {
            int i = at++;
            return i < lines.size() ? Arrays.stream(SPACES.split(lines.get(i))).mapToDouble(Js::number).toArray() : null;
        }

        double[] indexes(int width, int cell) {
            double[] v = next();
            if (v == null || v.length != width || !Arrays.stream(v).allMatch(Js::isInteger)) {
                throw error(sourceName, "cell " + cell + " expected " + width + " index(es) on line " + at);
            }
            return v;
        }

        double[] heights(double side, int cell) {
            double[] v = next();
            if (v == null || v.length != side || !Arrays.stream(v).allMatch(Js::isFinite)) {
                throw error(sourceName, "cell " + cell + " expected " + Js.string(side) + " heights on line " + at);
            }
            return v;
        }

        void done() {
            if (at != lines.size()) throw error(sourceName, lines.size() - at + " line(s) left over");
        }
    }

    private static List<String> lines(byte[] bytes) {
        return FlyTagged.textLines(Windows1252.decode(bytes));
    }

    private static OpenPhotexException error(String sourceName, String message) {
        return OpenPhotexException.error(sourceName + ": " + message);
    }
}

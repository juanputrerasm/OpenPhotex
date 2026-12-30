package openphotex.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/**
 * Ground boxes, the solid blocks standing on the terrain grid, and the .CLR texture words they share with it. Ports
 * {@code src/terrain/ground-boxes.ts}.
 *
 * <p>A layer is three grids named after the heightfield: {@code .RA0} the lower heights, {@code .RA1} the upper ones (0 for
 * no box) and {@code .CL0} six face words a cell. {@code .RA4}, {@code .RA5} and {@code .CL2} are a second layer.
 */
public final class GroundBoxes {
    private GroundBoxes() {}

    /** A texture word: bits 0-11 texture index, 12-13 mirror, 14-15 rotation in quarter turns. */
    public record ClrWord(int texture, int mirror, int rotation) {}

    /**
     * One box, in cells and legacy height steps; {@code mid*} in editor units (64 per cell). Faces have texture -1 when the
     * layer has no face grid.
     */
    public record GroundBox(
            int x, int y, int width, int height, int lower, int upper, int midX, int midY, int midZ, int[] faceTexture, int[] faceRotation,
            int[] faceMirror) {
        /** What {@link #encodeGroundBoxes} needs of this box. */
        public GroundBoxCell cell() {
            return new GroundBoxCell(x, y, lower, upper, faceTexture, faceRotation, faceMirror);
        }
    }

    /** A box to encode: its cell, heights and six faces. Heights that are not whole numbers are refused. */
    public record GroundBoxCell(double x, double y, double lower, double upper, int[] faceTexture, int[] faceRotation, int[] faceMirror) {}

    /** The {@code .RA0}, {@code .RA1} and {@code .CL0} grids of a layer. */
    public record GroundBoxGrids(byte[] ra0, byte[] ra1, byte[] cl0) {}

    public static ClrWord decodeClrWord(int word) {
        return new ClrWord(word & 0x0FFF, word >> 12 & 3, word >> 14 & 3);
    }

    /** The inverse of {@link #decodeClrWord}. A negative texture (none) is written as 0. */
    public static int encodeClrWord(int texture, int mirror, int rotation) {
        return Math.max(0, texture) & 0x0FFF | (mirror & 3) << 12 | (rotation & 3) << 14;
    }

    private static int word(byte[] b, int i) {
        return b[2 * i] & 0xFF | (b[2 * i + 1] & 0xFF) << 8;
    }

    /**
     * A .CLR grid's words, row by row: two bytes a cell, or, when the file is exactly one byte a cell, bare texture indices.
     * Null when it is shorter than the grid.
     */
    public static int[] decodeClrGrid(byte[] bytes, int gridSize) {
        int cells = gridSize * gridSize;
        boolean wide = bytes.length >= cells * 2;
        if (!wide && bytes.length != cells) return null;
        int[] words = new int[cells];
        for (int i = 0; i < cells; i++) words[i] = wide ? word(bytes, i) : bytes[i] & 0xFF;
        return words;
    }

    /** The bytes of a .CLR grid. */
    public static byte[] encodeClrGrid(int[] words) {
        byte[] bytes = new byte[words.length * 2];
        for (int i = 0; i < words.length; i++) {
            bytes[2 * i] = (byte) words[i];
            bytes[2 * i + 1] = (byte) (words[i] >> 8);
        }
        return bytes;
    }

    /** {@link #decodeGroundBoxes(byte[], byte[], byte[], int, int, int)} of 8-bit heights with no offset. */
    public static List<GroundBox> decodeGroundBoxes(byte[] ra0, byte[] ra1, byte[] cl0, int gridSize) {
        return decodeGroundBoxes(ra0, ra1, cl0, gridSize, 0, 8);
    }

    /**
     * Decode a layer; empty when a grid is shorter than the level's cell count.
     *
     * @param cl0 the face grid, or null; exactly six bytes a cell are bare texture indices
     * @param heightOffset added to every height: a Hellbender cavern's altitude is biased
     * @param depth 8, or 16 for a track format version 6 layer ({@link #mtm2GroundBoxDepth})
     */
    public static List<GroundBox> decodeGroundBoxes(byte[] ra0, byte[] ra1, byte[] cl0, int gridSize, int heightOffset, int depth) {
        int cells = gridSize * gridSize;
        boolean wide = depth == 16;
        int need = wide ? cells * 2 : cells;
        if (ra0.length < need || ra1.length < need) return List.of();
        int faceWidth = cl0 == null ? 0 : cl0.length >= cells * 12 ? 2 : cl0.length == cells * 6 ? 1 : -1;
        if (faceWidth < 0) return List.of();
        List<GroundBox> boxes = new ArrayList<>();
        for (int i = 0; i < cells; i++) {
            int upper = wide ? word(ra1, i) : ra1[i] & 0xFF;
            if (upper < 1) continue;
            int lower = wide ? word(ra0, i) : ra0[i] & 0xFF;
            int[] texture = new int[6];
            int[] rotation = new int[6];
            int[] mirror = new int[6];
            if (cl0 == null) Arrays.fill(texture, -1);
            for (int face = 0; cl0 != null && face < 6; face++) {
                ClrWord w = decodeClrWord(faceWidth == 2 ? word(cl0, i * 6 + face) : cl0[i * 6 + face] & 0xFF);
                texture[face] = w.texture();
                mirror[face] = w.mirror();
                rotation[face] = w.rotation();
            }
            int x = i % gridSize;
            int y = i / gridSize;
            boxes.add(new GroundBox(x, y, 1, 1, lower + heightOffset, upper + heightOffset, (x << 6) + 32, (y << 6) + 32,
                    (lower + upper >> 1) + heightOffset, texture, rotation, mirror));
        }
        return boxes;
    }

    /**
     * The inverse of {@link #decodeGroundBoxes}. Cells without a box are zero; a later box in the same cell replaces an
     * earlier one.
     *
     * @throws OpenPhotexException (code {@code RangeError}) for a box outside the grid, or heights the grids cannot hold
     */
    public static GroundBoxGrids encodeGroundBoxes(List<GroundBoxCell> boxes, int gridSize, int heightOffset, int depth) {
        int cells = gridSize * gridSize;
        boolean wide = depth == 16;
        int max = wide ? 65535 : 255;
        byte[] ra0 = new byte[wide ? cells * 2 : cells];
        byte[] ra1 = new byte[ra0.length];
        byte[] cl0 = new byte[cells * 12];
        for (GroundBoxCell box : boxes) {
            String where = "ground box at " + Js.string(box.x()) + "," + Js.string(box.y());
            if (box.x() < 0 || box.y() < 0 || box.x() >= gridSize || box.y() >= gridSize) {
                throw OpenPhotexException.range(where + " is outside the " + gridSize + " grid");
            }
            double lower = box.lower() - heightOffset;
            double upper = box.upper() - heightOffset;
            if (!(Js.isInteger(lower) && Js.isInteger(upper) && lower >= 0 && lower <= max && upper >= 1 && upper <= max)) {
                throw OpenPhotexException.range(where + ": heights " + Js.string(lower) + ".." + Js.string(upper) + " do not fit " + depth + "-bit grids");
            }
            double cell = box.x() + box.y() * gridSize;
            putHeight(ra0, cell, (int) lower, wide);
            putHeight(ra1, cell, (int) upper, wide);
            for (int face = 0; face < 6; face++) {
                putWord(cl0, cell * 12 + face * 2, encodeClrWord(at(box.faceTexture(), face), at(box.faceMirror(), face), at(box.faceRotation(), face)));
            }
        }
        return new GroundBoxGrids(ra0, ra1, cl0);
    }

    private static int at(int[] values, int i) {
        return i < values.length ? values[i] : 0;
    }

    private static void putHeight(byte[] grid, double cell, int v, boolean wide) {
        if (wide) putWord(grid, cell * 2, v);
        else put(grid, cell, v);
    }

    private static void putWord(byte[] grid, double at, int v) {
        put(grid, at, v);
        put(grid, at + 1, v >> 8);
    }

    /** A typed-array store: nothing happens at an index that is not a whole number inside the array. */
    private static void put(byte[] grid, double at, int v) {
        if (Js.isInteger(at) && at >= 0 && at < grid.length) grid[(int) at] = (byte) v;
    }

    /** Bytes per cell each version 6 grid file may have, by extension. */
    public static final Map<String, List<Integer>> MTM2_GRID_BYTES_PER_CELL = Map.ofEntries(
            Map.entry("CLR", List.of(2)), Map.entry("LTE", List.of(7)), Map.entry("RA0", List.of(1, 2)), Map.entry("RA1", List.of(1, 2)),
            Map.entry("RA2", List.of(1, 2)), Map.entry("RA3", List.of(1, 2)), Map.entry("RA4", List.of(1, 2)), Map.entry("RA5", List.of(1, 2)),
            Map.entry("CL0", List.of(12)), Map.entry("CL1", List.of(4)), Map.entry("CL2", List.of(12)));

    /**
     * The bytes per cell of a version 6 grid file of {@code length} bytes in a world of {@code cells} by {@code cells}.
     *
     * @throws OpenPhotexException (code {@code RangeError}), naming the file, when the size does not match
     */
    public static int checkMtm2GridSize(String name, long length, int cells) {
        List<Integer> per = MTM2_GRID_BYTES_PER_CELL.get(Js.upper(extension(name)));
        if (per == null) throw OpenPhotexException.range(name + ": not an MTM2 grid file");
        long n = (long) cells * cells;
        for (int bytes : per) if (bytes * n == length) return bytes;
        throw OpenPhotexException.range(name + " is " + length + " bytes; a " + cells + "-cell world needs "
                + per.stream().map(b -> Long.toString(b * n)).collect(Collectors.joining(" or ")));
    }

    /** {@code name.replace(/^.*\./, "")}: what follows the last dot of the first line, or the whole name without one. */
    private static String extension(String name) {
        int line = 0;
        while (line < name.length() && "\n\r\u2028\u2029".indexOf(name.charAt(line)) < 0) line++;
        return name.substring(name.lastIndexOf('.', line - 1) + 1);
    }

    /** {@link #mtm2GroundBoxDepth(byte[], byte[], int, String, String)} of the pair {@code RA0}, {@code RA1}. */
    public static int mtm2GroundBoxDepth(byte[] lower, byte[] upper, int cells) {
        return mtm2GroundBoxDepth(lower, upper, cells, "RA0", "RA1");
    }

    /**
     * The depth of a version 6 ground box pair, told by size: 8 for one byte a cell, 16 for two.
     *
     * @throws OpenPhotexException (code {@code RangeError}) when a size does not match or the two differ in depth
     */
    public static int mtm2GroundBoxDepth(byte[] lower, byte[] upper, int cells, String lowerName, String upperName) {
        int a = checkMtm2GridSize(lowerName, lower.length, cells);
        int b = checkMtm2GridSize(upperName, upper.length, cells);
        if (a != b) {
            throw OpenPhotexException.range(lowerName + " is " + a * 8 + "-bit and " + upperName + " " + b * 8
                    + "-bit; the two files of a ground box pair must have the same depth");
        }
        return a * 8;
    }

    /** {@link #mtm2GroundBoxHeightFt(double, int, double, double)} with the default step 128 and base 0. */
    public static double mtm2GroundBoxHeightFt(double value, int depth) {
        return mtm2GroundBoxHeightFt(value, depth, 128, 0);
    }

    /** A version 6 ground box height in feet: 8-bit {@code base + 2 * value}, 16-bit {@code base + value / step}. */
    public static double mtm2GroundBoxHeightFt(double value, int depth, double step, double base) {
        return depth == 16 ? base + value / step : base + 2 * value;
    }
}

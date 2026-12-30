package openphotex.fly;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/**
 * Fly!'s globe tiles: how the world is cut into the {@code DATA\Dxxxyyy} folders of the scenery archives, and how a
 * terrain texture's name says where it goes. Ports {@code src/fly/globe.ts}, which explains the grid; see also
 * {@code docs/FLY.md}.
 */
public final class FlyGlobe {
    private FlyGlobe() {}

    public static final double FLY_TILE_DEGREES = 1.40625;
    public static final int FLY_TILE_COLUMNS = 256;
    public static final int FLY_EQUATOR_ROW = 128;
    /** Cells along each side of a globe tile. */
    public static final int FLY_TILE_CELLS = 64;
    /** Cells along each side of a quadrant (G00, G01, G10, G11). */
    public static final int FLY_QUADRANT_CELLS = 32;

    /** A latitude/longitude box in signed decimal degrees (south and west negative). */
    public record FlyBounds(double south, double west, double north, double east) {}

    /**
     * A point's tile, and where in it as fractional cells from the south-west corner (0 to 64 on each axis).
     *
     * @param column whole, or NaN for a longitude that is not finite
     */
    public record FlyTilePoint(double column, int row, double x, double y) {}

    /** The two numbers of a {@code Dxxxyyy} folder name. */
    public record FlyFolder(int first, int second) {}

    /**
     * Where a terrain texture belongs.
     *
     * @param folderFirst the folder's first number: the tile column, or a detail folder's cell x
     * @param folderSecond the second: the tile row, or a detail folder's cell y
     * @param x column, counted from the west
     * @param y row, counted from the south
     */
    public record FlyTextureName(int folderFirst, int folderSecond, int x, int y) {}

    private static final Pattern FOLDER = Pattern.compile("[Dd]([0-9]{3})([0-9]{3})");
    private static final double[] ROW_STARTS = new double[FLY_TILE_COLUMNS + 1];

    static {
        for (int row = FLY_EQUATOR_ROW; row < FLY_TILE_COLUMNS; row++) {
            double lat = ROW_STARTS[row];
            ROW_STARTS[row + 1] = Math.min(90, lat + FLY_TILE_DEGREES * StrictMath.cos(lat * Math.PI / 180));
        }
        for (int row = FLY_EQUATOR_ROW - 1; row >= 0; row--) ROW_STARTS[row] = -ROW_STARTS[2 * FLY_EQUATOR_ROW - row];
    }

    /** The latitude where globe tile row {@code row} (0 to 256) starts, its southern edge, in degrees. */
    public static double flyRowLatitude(int row) {
        if (row < 0 || row > FLY_TILE_COLUMNS) throw OpenPhotexException.range("No globe tile row " + row + ".");
        return ROW_STARTS[row];
    }

    /** The longitude where globe tile column {@code column} starts, its western edge, in -180..180. */
    public static double flyColumnLongitude(int column) {
        double lon = column * FLY_TILE_DEGREES;
        return lon >= 180 ? lon - 360 : lon;
    }

    /** The box a globe tile covers. */
    public static FlyBounds flyTileBounds(int column, int row) {
        double west = flyColumnLongitude(column);
        return new FlyBounds(flyRowLatitude(row), west, flyRowLatitude(row + 1), west + FLY_TILE_DEGREES);
    }

    /** The globe tile a point lies in, and where in it. */
    public static FlyTilePoint flyTileAt(double latitude, double longitude) {
        double east = (longitude % 360 + 360) % 360;
        double column = Math.min(FLY_TILE_COLUMNS - 1, Math.floor(east / FLY_TILE_DEGREES));
        int row = FLY_EQUATOR_ROW;
        while (row < FLY_TILE_COLUMNS - 1 && ROW_STARTS[row + 1] <= latitude) row++;
        while (row > 0 && ROW_STARTS[row] > latitude) row--;
        double south = ROW_STARTS[row];
        double x = (east - column * FLY_TILE_DEGREES) / FLY_TILE_DEGREES * FLY_TILE_CELLS;
        double y = (latitude - south) / (ROW_STARTS[row + 1] - south) * FLY_TILE_CELLS;
        return new FlyTilePoint(column, row, x, y);
    }

    /** The column and row a {@code Dxxxyyy} folder name encodes, or null. */
    public static FlyFolder parseFlyFolderName(String name) {
        Matcher m = FOLDER.matcher(Js.trim(name));
        return m.matches() ? new FlyFolder(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))) : null;
    }

    /** The {@code Dxxxyyy} folder name for two numbers. */
    public static String flyFolderName(int first, int second) {
        return "D" + pad(first, 3) + pad(second, 3);
    }

    private static String pad(long value, int width) {
        String digits = Long.toString(value);
        return "0".repeat(Math.max(0, width - digits.length())) + digits;
    }

    /**
     * The place a terrain texture's name encodes: its eight hex digits, read in decimal and padded to ten, are the folder
     * (six digits) and {@code row * 64 + column}. Null for a name that does not fit, such as the generic water set.
     */
    public static FlyTextureName parseFlyTextureName(String name) {
        String stem = name.replaceFirst("\\A[^\\n\\r\\u2028\\u2029]*[\\\\/]", "").replaceFirst("\\.[^.]*\\z", "");
        if (!stem.matches("[0-9A-Fa-f]{8}")) return null;
        String digits = pad(Long.parseLong(stem, 16), 10);
        int index = Integer.parseInt(digits.substring(6));
        if (index >= FLY_TILE_CELLS * FLY_TILE_CELLS) return null;
        return new FlyTextureName(Integer.parseInt(digits.substring(0, 3)), Integer.parseInt(digits.substring(3, 6)),
                index % FLY_TILE_CELLS, index / FLY_TILE_CELLS);
    }
}

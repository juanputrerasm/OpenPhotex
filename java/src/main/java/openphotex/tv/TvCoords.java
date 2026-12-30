package openphotex.tv;

import java.util.List;
import java.util.stream.Stream;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Placement scales of Terminal Velocity, Fury3 and Hellbender, and the lines their side files share. Ports
 * {@code src/tv/coords.ts}. Editor space is {@code [x, y, altitude]}: 64 units per terrain cell, altitude in
 * heightfield steps.
 */
public final class TvCoords {
    private TvCoords() {}

    /** Horizontal units per terrain cell. */
    public static final int TV_UNITS_PER_CELL = 1 << 20;
    /** Vertical units per heightfield altitude step. */
    public static final int TV_UNITS_PER_HEIGHT_STEP = 1 << 15;

    private static final double EDITOR_CELL_SIZE = 64;
    /** Hellbender places in 16.16 fixed point world units, 8 per terrain cell and half a unit per height step. */
    private static final double HB_FIXED_POINT = 65536;
    private static final double HB_UNITS_PER_CELL = HB_FIXED_POINT * 8;

    private static double wrap(double cells, double grid) {
        return (cells % grid + grid) % grid;
    }

    /** A raw Terminal Velocity or Fury3 position in editor space, wrapped on the grid (256 when not positive). */
    public static double[] tvPlacementToEditor(double x, double y, double z, double gridSize) {
        double g = gridSize > 0 ? gridSize : 256;
        return new double[] {
            wrap(x / TV_UNITS_PER_CELL, g) * EDITOR_CELL_SIZE, wrap(z / TV_UNITS_PER_CELL, g) * EDITOR_CELL_SIZE, tvHeightToAltitude(y),
        };
    }

    /** A raw height as a fractional altitude step, never below 0. */
    public static double tvHeightToAltitude(double y) {
        return Math.max(0, y / TV_UNITS_PER_HEIGHT_STEP);
    }

    /** A comma-separated integer triple (further fields are ignored), or null when the line is not one. */
    public static double[] parseIntTriple(String line) {
        if (line == null) return null;
        String[] parts = line.split(",", -1);
        if (parts.length < 3) return null;
        double[] out = new double[3];
        for (int i = 0; i < 3; i++) {
            out[i] = Js.parseInt(parts[i]);
            if (Double.isNaN(out[i])) return null;
        }
        return out;
    }

    /** A side file's lines, trimmed and without the DOS end-of-file marks (0x1A) many end with. */
    public static List<String> toDataLines(byte[] bytes) {
        return Stream.of(TvText.splitLines(Windows1252.decode(bytes))).map(line -> Js.trim(line.replace("\u001a", ""))).toList();
    }

    /**
     * A raw Hellbender position in editor space, wrapped on the grid (128 when not positive). The altitude is not
     * clamped: below 0 is the underground.
     */
    public static double[] hbPlacementToEditor(double x, double y, double z, double gridSize) {
        double g = gridSize > 0 ? gridSize : 128;
        return new double[] {
            wrap(x / HB_UNITS_PER_CELL, g) * EDITOR_CELL_SIZE, wrap(z / HB_UNITS_PER_CELL, g) * EDITOR_CELL_SIZE, y / HB_FIXED_POINT * 2,
        };
    }

    /** A side file's position on the scale of {@code origin}: Hellbender's for {@code "HB"}, else Terminal Velocity's. */
    public static double[] placementToEditor(double x, double y, double z, double gridSize, String origin) {
        return "HB".equals(origin) ? hbPlacementToEditor(x, y, z, gridSize) : tvPlacementToEditor(x, y, z, gridSize);
    }
}

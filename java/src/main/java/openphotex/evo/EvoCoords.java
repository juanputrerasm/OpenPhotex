package openphotex.evo;

import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * 4x4 Evolution world space: Y-up, (x, height, z) everywhere, a 256-square grid of 32-unit cells indexed
 * {@code x + z * 256}. Ports {@code src/evo/coords.ts}.
 */
public final class EvoCoords {
    private EvoCoords() {}

    /** Terrain cell size, in world units. */
    public static final int EVO_CELL_SIZE = 32;
    /** Turns a raw uint16 height into world units (11.5 fixed point). CPR's grid is 10.6: never share a decoder. */
    public static final int EVO_HEIGHT_DIVISOR = 32;
    /** Turns the .LVL water height, which is in half units, into world units. */
    public static final int EVO_WATER_HEIGHT_DIVISOR = 2;
    /** Evo terrain grids are always 256 square. */
    public static final int EVO_GRID_SIZE = 256;
    /** The world is one grid of cells on a side. */
    public static final int EVO_WORLD_SIZE = EVO_GRID_SIZE * EVO_CELL_SIZE;

    /** Terrain height in world units at a grid cell, clamped to the grid; 0 without data. */
    public static double evoHeightAtCell(byte[] rawData, double gridX, double gridZ) {
        if (rawData == null) return 0;
        int x = Math.min(EVO_GRID_SIZE - 1, Math.max(0, Js.toInt32(gridX)));
        int z = Math.min(EVO_GRID_SIZE - 1, Math.max(0, Js.toInt32(gridZ)));
        int offset = (x + z * EVO_GRID_SIZE) * 2;
        return (Bytes.at(rawData, offset, 0) | Bytes.at(rawData, offset + 1, 0) << 8) / (double) EVO_HEIGHT_DIVISOR;
    }

    /** Terrain height in world units under a world (x, z), bilinearly sampled. */
    public static double evoHeightAt(byte[] rawData, double worldX, double worldZ) {
        double gx = worldX / EVO_CELL_SIZE;
        double gz = worldZ / EVO_CELL_SIZE;
        double x0 = Math.floor(gx);
        double z0 = Math.floor(gz);
        double fx = gx - x0;
        double fz = gz - z0;
        double h00 = evoHeightAtCell(rawData, x0, z0);
        double h10 = evoHeightAtCell(rawData, x0 + 1, z0);
        double h01 = evoHeightAtCell(rawData, x0, z0 + 1);
        double h11 = evoHeightAtCell(rawData, x0 + 1, z0 + 1);
        return h00 * (1 - fx) * (1 - fz) + h10 * fx * (1 - fz) + h01 * (1 - fx) * fz + h11 * fx * fz;
    }
}

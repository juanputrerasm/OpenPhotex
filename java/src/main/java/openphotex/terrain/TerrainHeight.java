package openphotex.terrain;

import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * Terrain RAW samples as legacy heights (2 ft steps), at a cell corner or inside a cell. Ports
 * {@code src/terrain/height.ts}, which documents each game's encoding.
 */
public final class TerrainHeight {
    private TerrainHeight() {}

    /** CPR terrain: uint16 / 64, giving CPR native steps. */
    public static final double CPR_HEIGHT_DIVISOR = 64;
    /** CPR SIT and TRK altitude (feet) per CPR native step. */
    public static final double CPR_ALTITUDE_DIVISOR = 4;
    /** Legacy (2 ft) steps per CPR native (4 ft) step. */
    public static final double CPR_HEIGHT_UNIT_SCALE = 2;
    /** Feet of SIT or TRK altitude per legacy step, for every SIT-family game. */
    public static final double LEGACY_ALTITUDE_DIVISOR = CPR_ALTITUDE_DIVISOR / CPR_HEIGHT_UNIT_SCALE;

    /**
     * How a heightfield encodes its samples; null takes the default.
     *
     * @param gridSize cells per side, default 256
     * @param rawBytesPerCell 1 or 2, default 1
     * @param heightDivisor the 16-bit encoding's fixed-point divisor, or null when not known
     * @param heightUnitScale legacy steps per native step, default 1
     */
    public record HeightGrid(Integer gridSize, Integer rawBytesPerCell, Double heightDivisor, Double heightUnitScale) {}

    /** Which diagonal splits each terrain cell: always (0,0)-(1,1), or the other one in every odd cell (CPR, TV, Fury3, Hellbender). */
    public enum CellSplit {
        FIXED, CHECKERBOARD;

        @Override
        public String toString() {
            return Js.lower(name());
        }
    }

    /**
     * One sample at byte offset {@code off}, as a legacy height; bytes outside {@code raw} are 0. A 16-bit sample without
     * a divisor is read by {@link #legacyWholeHeight16}.
     */
    public static double decodeHeightSample(byte[] raw, double off, int bytesPerCell, Double heightDivisor, double heightUnitScale) {
        int low = byteAt(raw, off);
        if (bytesPerCell == 1) return low;
        int raw16 = low | byteAt(raw, off + 1) << 8;
        if (heightDivisor == null || heightDivisor == 0 || heightDivisor.isNaN()) return legacyWholeHeight16(raw16);
        double scale = Js.orZero(heightUnitScale);
        return raw16 / heightDivisor * (scale == 0 ? 1 : scale);
    }

    private static int byteAt(byte[] raw, double off) {
        return Js.isInteger(off) ? Bytes.at(raw, (long) off, 0) : 0;
    }

    /** A 16-bit sample of undeclared encoding: an 8-bit height when the high byte is zero, else 10.6 fixed point floored. */
    public static int legacyWholeHeight16(int raw16) {
        return raw16 < 256 ? raw16 : raw16 >>> 6;
    }

    /** The legacy height at grid corner (cx, cz), clamped to the grid. A null grid is 256 cells of one byte; null data is flat. */
    public static double heightAtCell(HeightGrid terrain, byte[] raw, double cx, double cz) {
        if (raw == null) return 0;
        int size = terrain == null || terrain.gridSize() == null ? 256 : terrain.gridSize();
        int bytesPerCell = terrain == null || terrain.rawBytesPerCell() == null ? 1 : terrain.rawBytesPerCell();
        double x = cx < 0 ? 0 : cx > size - 1 ? size - 1 : cx;
        double z = cz < 0 ? 0 : cz > size - 1 ? size - 1 : cz;
        return decodeHeightSample(raw, (x + z * size) * bytesPerCell, bytesPerCell, terrain == null ? null : terrain.heightDivisor(),
                terrain == null || terrain.heightUnitScale() == null ? 1 : terrain.heightUnitScale());
    }

    /**
     * The height at fractions (fx, fz) of a cell with corners h00 (cx, cz), h10 (cx + 1, cz), h11 and h01 (cx, cz + 1), on
     * the plane of its triangle. {@code otherDiagonal}: the cell is split from (cx + 1, cz) to (cx, cz + 1).
     */
    public static double cellTriangleHeight(double h00, double h10, double h11, double h01, double fx, double fz, boolean otherDiagonal) {
        if (!otherDiagonal) return fx >= fz ? h00 + fx * (h10 - h00) + fz * (h11 - h10) : h00 + fz * (h01 - h00) + fx * (h11 - h01);
        return fx + fz <= 1 ? h00 + fx * (h10 - h00) + fz * (h01 - h00) : h11 + (1 - fx) * (h01 - h11) + (1 - fz) * (h10 - h11);
    }

    /** True when cell (cx, cz) is split along (cx + 1, cz) to (cx, cz + 1). */
    public static boolean cellUsesOtherDiagonal(double cx, double cz, CellSplit split) {
        return split == CellSplit.CHECKERBOARD && (Js.toInt32(cx + cz) & 1) == 1;
    }

    /** The legacy height at a point in cells, on the triangles of its cell; corners are clamped to the grid. */
    public static double heightAtPoint(HeightGrid terrain, byte[] raw, double x, double z, CellSplit split) {
        if (raw == null) return 0;
        double cx = Math.floor(x);
        double cz = Math.floor(z);
        return cellTriangleHeight(heightAtCell(terrain, raw, cx, cz), heightAtCell(terrain, raw, cx + 1, cz),
                heightAtCell(terrain, raw, cx + 1, cz + 1), heightAtCell(terrain, raw, cx, cz + 1), x - cx, z - cz,
                cellUsesOtherDiagonal(cx, cz, split));
    }
}

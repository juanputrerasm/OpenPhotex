package openphotex.terrain;

/**
 * Hellbender's underground: the cavern floor (.RA2), ceiling (.RA3) and texture words (.CL1) beside a level's
 * heightfield. Ports {@code src/terrain/hb-underground.ts}.
 */
public final class HbCavern {
    private HbCavern() {}

    /** Altitude bias of the cavern grids, in heightfield steps: byte 255 is the surface datum. */
    public static final int HB_UNDERGROUND_BIAS = -255;

    /** A gap this small is the editor writing "solid", not a cavern. */
    private static final int MINIMUM_CAVERN_HEIGHT = 2;

    /**
     * A level's cavern.
     *
     * @param mask 1 for the hollow cells and those around them, where floor and ceiling meet and close the volume
     * @param floorHeights one byte per cell, the bias not applied
     * @param floorClr the floor's texture words as a two-byte .CLR grid, zeros without a usable .CL1
     */
    public record HbUnderground(
            int gridSize, int hollowCellCount, byte[] mask, byte[] floorHeights, byte[] ceilingHeights, byte[] floorClr, byte[] ceilingClr) {}

    /**
     * Decode a cavern; any file may be null.
     *
     * @return null when the level has none, or the floor or ceiling grid is missing or too short
     */
    public static HbUnderground decodeHbUnderground(byte[] ra2, byte[] ra3, byte[] cl1, int gridSize) {
        int cells = gridSize * gridSize;
        if (ra2 == null || ra2.length < cells || ra3 == null || ra3.length < cells) return null;

        boolean[] hollow = new boolean[cells];
        int count = 0;
        for (int i = 0; i < cells; i++) {
            hollow[i] = (ra3[i] & 0xFF) - (ra2[i] & 0xFF) > MINIMUM_CAVERN_HEIGHT;
            if (hollow[i]) count++;
        }
        if (count == 0) return null;

        byte[] mask = new byte[cells];
        for (int i = 0; i < cells; i++) {
            if (!hollow[i]) continue;
            int x = i % gridSize;
            int z = i / gridSize;
            for (int nz = Math.max(0, z - 1); nz <= Math.min(gridSize - 1, z + 1); nz++) {
                for (int nx = Math.max(0, x - 1); nx <= Math.min(gridSize - 1, x + 1); nx++) mask[nx + nz * gridSize] = 1;
            }
        }

        // The floor's word, then the ceiling's: two bytes each or, in the narrow form, one.
        byte[] floorClr = new byte[cells * 2];
        byte[] ceilingClr = new byte[cells * 2];
        int width = cl1 == null || cl1.length < cells * 2 ? 0 : cl1.length < cells * 4 ? 1 : 2;
        for (int i = 0; i < cells && width > 0; i++) {
            System.arraycopy(cl1, i * 2 * width, floorClr, i * 2, width);
            System.arraycopy(cl1, i * 2 * width + width, ceilingClr, i * 2, width);
        }
        return new HbUnderground(gridSize, count, mask, ra2, ra3, floorClr, ceilingClr);
    }
}

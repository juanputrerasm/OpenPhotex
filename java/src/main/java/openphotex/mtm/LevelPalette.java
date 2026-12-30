package openphotex.mtm;

import java.util.Map;
import openphotex.texture.TextureEncoder;

/**
 * The MTM2 level palette, {@code ART\<track>.ACT}, and its RGB555 lookup, {@code FOG\<track>.MAP}, which the software and
 * DX9 renderers quantise a track's art into. Ports {@code src/mtm/level-palette.ts}.
 */
public final class LevelPalette {
    private LevelPalette() {}

    /** The Windows system colours in 0..9, as stock levels have them. */
    private static final int[] SYSTEM_LOW = {
        0x000000, 0x800000, 0x008000, 0x808000, 0x000080, 0x800080, 0x008080, 0xC0C0C0, 0xC0DCC0, 0xA6CAF0};
    /** The end of the system and UI band 230..255; the 16 colours before these are black. */
    private static final int[] SYSTEM_HIGH = {
        0xFFFBF0, 0xA0A0A4, 0x808080, 0xFF0000, 0x00FF00, 0xFFFF00, 0x0000FF, 0xFF00FF, 0x00FFFF, 0xFFFFFF};

    /** White, and not available to author: the top row of STARTUP.POD's shade table maps every index to it. */
    public static final int MTM2_PALETTE_WHITE_INDEX = 229;
    /** The first index a level authors. */
    public static final int MTM2_PALETTE_FIRST_AUTHORED = 10;
    /** How many it authors: 10..228. */
    public static final int MTM2_PALETTE_AUTHORED_COUNT = MTM2_PALETTE_WHITE_INDEX - MTM2_PALETTE_FIRST_AUTHORED;

    /**
     * An MTM2 level palette (768 bytes): the system bands, the authored band median-cut from {@code histogram}, and white
     * at 229. A null or empty histogram gives a colour cube.
     *
     * @param histogram as {@link TextureEncoder#sampleForPalette} makes it
     */
    public static byte[] mtm2LevelPalette(Map<Integer, Integer> histogram) {
        byte[] act = new byte[768];
        for (int i = 0; i < SYSTEM_LOW.length; i++) put(act, i, SYSTEM_LOW[i]);
        for (int i = 0; i < SYSTEM_HIGH.length; i++) put(act, 256 - SYSTEM_HIGH.length + i, SYSTEM_HIGH[i]);
        int[][] authored = histogram == null || histogram.isEmpty() ? TextureEncoder.colourCube()
                : TextureEncoder.medianCutPalette(histogram, MTM2_PALETTE_AUTHORED_COUNT);
        for (int i = 0; i < MTM2_PALETTE_AUTHORED_COUNT; i++) {
            int[] c = authored[Math.min(i, authored.length - 1)];
            put(act, MTM2_PALETTE_FIRST_AUTHORED + i, c[0] << 16 | c[1] << 8 | c[2]);
        }
        put(act, MTM2_PALETTE_WHITE_INDEX, 0xFCFCFC);
        return act;
    }

    private static void put(byte[] act, int index, int rgb) {
        act[index * 3] = (byte) (rgb >> 16);
        act[index * 3 + 1] = (byte) (rgb >> 8);
        act[index * 3 + 2] = (byte) rgb;
    }

    /**
     * FOG\&lt;track&gt;.MAP: 32,768 bytes indexed {@code r5 * 1024 + g5 * 32 + b5}, each the nearest colour among 10..229 to the
     * centre of its RGB555 cell, the last of equals. Byte 0 is a palette selector, not a colour, and always 0.
     */
    public static byte[] buildFogMap(byte[] palette) {
        byte[] map = new byte[32 * 32 * 32];
        int last = Math.min(MTM2_PALETTE_WHITE_INDEX, palette.length / 3 - 1);
        for (int i = 1; i < map.length; i++) {
            int r = (i >> 10) * 8 + 3;
            int g = (i >> 5 & 31) * 8 + 3;
            int b = (i & 31) * 8 + 3;
            int best = MTM2_PALETTE_FIRST_AUTHORED;
            int distance = Integer.MAX_VALUE;
            for (int index = MTM2_PALETTE_FIRST_AUTHORED; index <= last; index++) {
                int dr = (palette[index * 3] & 0xFF) - r;
                int dg = (palette[index * 3 + 1] & 0xFF) - g;
                int db = (palette[index * 3 + 2] & 0xFF) - b;
                int candidate = dr * dr + dg * dg + db * db;
                if (candidate <= distance) {
                    distance = candidate;
                    best = index;
                }
            }
            map[i] = (byte) best;
        }
        return map;
    }
}

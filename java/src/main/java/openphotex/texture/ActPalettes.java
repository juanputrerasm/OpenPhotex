package openphotex.texture;

import java.util.Arrays;
import openphotex.internal.Js;

/** {@code .ACT} palettes. Ports {@code src/texture/act.ts}; the evidence is in {@code docs/RAW_ACT.md}. */
public final class ActPalettes {
    private ActPalettes() {}

    /** Bytes in an .ACT palette: 256 RGB triples. Longer files carry extra data after it. */
    public static final int ACT_PALETTE_SIZE = 256 * 3;

    /**
     * An .ACT as 8-bit RGB: 768 bytes, {@code r0, g0, b0, r1...}, always a new array. Null when {@code actBytes} is null
     * or shorter than 768 bytes.
     */
    public static byte[] decodeActPalette(byte[] actBytes) {
        if (actBytes == null || actBytes.length < ACT_PALETTE_SIZE) return null;
        byte[] out = Arrays.copyOf(actBytes, ACT_PALETTE_SIZE);
        if (actPaletteDepth(actBytes) == 6) {
            // 0 stays 0 and 63 becomes exactly 255.
            for (int i = 0; i < ACT_PALETTE_SIZE; i++) out[i] = (byte) Js.round(((out[i] & 0xFF) * 255 + 31) / 63.0);
        }
        return out;
    }

    /**
     * The channel depth {@link #decodeActPalette} reads a palette as: 6 when its largest channel byte is exactly 63 (a
     * VGA DAC table uses its full range), otherwise 8. A palette darker than that is a dark 8-bit one. Null for fewer
     * than 768 bytes.
     */
    public static Integer actPaletteDepth(byte[] actBytes) {
        if (actBytes.length < ACT_PALETTE_SIZE) return null;
        int max = 0;
        for (int i = 0; i < ACT_PALETTE_SIZE; i++) max = Math.max(max, actBytes[i] & 0xFF);
        return max == 63 ? 6 : 8;
    }
}

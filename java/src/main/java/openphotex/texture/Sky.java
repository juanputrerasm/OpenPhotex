package openphotex.texture;

import java.util.Arrays;
import openphotex.internal.Bytes;

/**
 * The sky gradient of Terminal Velocity, Fury3, Hellbender and MTM1: at load the engine copies 16 colours of the level's
 * sky .ACT into palette slots 240-255, which recolours one shared SKY.RAW. Ports {@code src/texture/sky.ts}.
 */
public final class Sky {
    private Sky() {}

    /** The palette slot the gradient is copied into. */
    public static final int SKY_PALETTE_FIRST_SLOT = 240;
    /** The .ACT colour it is read from. */
    public static final int SKY_ACT_FIRST_COLOUR = 192;
    /** How many colours; the last is the horizon. */
    public static final int SKY_GRADIENT_COLOURS = 16;

    /** The 16 gradient colours (48 bytes) of a sky .ACT, or null when it is null or too short. */
    public static byte[] skyGradient(byte[] act) {
        int start = SKY_ACT_FIRST_COLOUR * 3;
        int end = start + SKY_GRADIENT_COLOURS * 3;
        return act != null && act.length >= end ? Arrays.copyOfRange(act, start, end) : null;
    }

    /** The horizon colour, the gradient's last entry, as r, g, b. A channel the gradient is too short for is NaN. */
    public static double[] skyHorizon(byte[] gradient) {
        double[] out = new double[3];
        for (int c = 0; c < 3; c++) out[c] = 45 + c < gradient.length ? Bytes.at(gradient, 45 + c, 0) : Double.NaN;
        return out;
    }
}

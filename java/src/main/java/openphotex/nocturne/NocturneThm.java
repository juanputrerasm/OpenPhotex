package openphotex.nocturne;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;

/** Nocturne's ten-slot, half-resolution RGBX thumbnail bank ({@code .THM}). Ports {@code src/nocturne/thm.ts}. */
public record NocturneThm(int width, int height, List<NocturneThumbnail> thumbnails) {
    public static final int NOCTURNE_THM_WIDTH = 320;
    public static final int NOCTURNE_THM_HEIGHT = 240;
    public static final int NOCTURNE_THM_SLOTS = 10;
    private static final int SLOT_BYTES = NOCTURNE_THM_WIDTH * NOCTURNE_THM_HEIGHT * 4;

    /**
     * @param rgba opaque
     * @param empty whether every pixel is black
     */
    public record NocturneThumbnail(byte[] rgba, boolean empty) {}

    /** @param name for the error messages */
    public static NocturneThm parseNocturneThm(byte[] bytes, String name) {
        int expected = SLOT_BYTES * NOCTURNE_THM_SLOTS;
        if (bytes.length != expected) throw OpenPhotexException.error(name + ": THM is " + bytes.length + " bytes, expected " + expected + ".");
        List<NocturneThumbnail> thumbnails = new ArrayList<>();
        for (int slot = 0; slot < NOCTURNE_THM_SLOTS; slot++) {
            byte[] rgba = new byte[SLOT_BYTES];
            System.arraycopy(bytes, slot * SLOT_BYTES, rgba, 0, SLOT_BYTES);
            boolean empty = true;
            for (int p = 0; p < SLOT_BYTES; p += 4) {
                if (rgba[p + 3] != 0) throw OpenPhotexException.error(name + ": THM slot " + slot + " has a nonzero RGBX padding byte.");
                rgba[p + 3] = (byte) 255;
                empty &= (rgba[p] | rgba[p + 1] | rgba[p + 2]) == 0;
            }
            thumbnails.add(new NocturneThumbnail(rgba, empty));
        }
        return new NocturneThm(NOCTURNE_THM_WIDTH, NOCTURNE_THM_HEIGHT, thumbnails);
    }
}

package openphotex.nocturne;

import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;

/**
 * Nocturne's fog ({@code .FOG}): a density grid and a tagged payload, which is not decoded. Ports
 * {@code src/nocturne/fog.ts}.
 *
 * @param density 16 x 16 x 16 bytes
 * @param encoding {@code EFD}, {@code LZW}, {@code raw} for a payload with no tag, or null without a payload
 */
public record NocturneFog(byte[] density, String encoding, byte[] payload, int imageWidth, int imageHeight) {
    public static final int NOCTURNE_FOG_GRID_SIDE = 16;
    public static final int NOCTURNE_FOG_GRID_BYTES = 4096;

    /** @param name for the error message */
    public static NocturneFog parseNocturneFog(byte[] bytes, String name) {
        int grid = NOCTURNE_FOG_GRID_BYTES;
        if (bytes.length < grid) throw OpenPhotexException.error(name + ": FOG is smaller than its 16x16x16 density grid.");
        String tag = bytes.length >= grid + 3 ? Windows1252.decode(bytes, grid, grid + 3) : "";
        boolean tagged = tag.equals("EFD") || tag.equals("LZW");
        String encoding = tagged ? tag : bytes.length > grid ? "raw" : null;
        return new NocturneFog(Bytes.slice(bytes, 0, grid), encoding, Bytes.slice(bytes, tagged ? grid + 3 : grid, bytes.length), 320, 240);
    }
}

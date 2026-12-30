package openphotex.nocturne;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.internal.Bytes;

/**
 * Nocturne's 24-bit depth thumbnails ({@code .ZTH}), in SET camera order. Ports {@code src/nocturne/zth.ts}.
 *
 * @param depthMaps 64 x 48 depths each; 0 means no sampled surface
 */
public record NocturneZth(int width, int height, List<int[]> depthMaps) {
    public static final int NOCTURNE_ZTH_WIDTH = 64;
    public static final int NOCTURNE_ZTH_HEIGHT = 48;
    public static final int NOCTURNE_ZTH_MAP_BYTES = NOCTURNE_ZTH_WIDTH * NOCTURNE_ZTH_HEIGHT * 4;

    /** @param name for the error messages */
    public static NocturneZth parseNocturneZth(byte[] bytes, String name) {
        if (bytes.length == 0 || bytes.length % NOCTURNE_ZTH_MAP_BYTES != 0) {
            throw OpenPhotexException.error(name + ": ZTH length " + bytes.length + " is not a whole 64x48 depth map.");
        }
        List<int[]> depthMaps = new ArrayList<>();
        for (int base = 0; base < bytes.length; base += NOCTURNE_ZTH_MAP_BYTES) {
            int[] depth = new int[NOCTURNE_ZTH_WIDTH * NOCTURNE_ZTH_HEIGHT];
            for (int pixel = 0; pixel < depth.length; pixel++) {
                depth[pixel] = Bytes.i32(bytes, base + pixel * 4);
                if (depth[pixel] >>> 24 != 0) {
                    throw OpenPhotexException.error(name + ": ZTH map " + depthMaps.size() + " has a value wider than 24 bits.");
                }
            }
            depthMaps.add(depth);
        }
        return new NocturneZth(NOCTURNE_ZTH_WIDTH, NOCTURNE_ZTH_HEIGHT, depthMaps);
    }
}

package openphotex.evo;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * 4x4 Evolution 1 Lite tracks ({@code customtracks\*.lte}): an LZW stream holding a scene script and terrain that borrow a
 * stock world's art. Not the light grid MTM2 keeps under the same extension. Ports {@code src/evo/lte.ts}.
 */
public final class EvoLteFile {
    private EvoLteFile() {}

    public static final int EVO_LITE_GRID = 256;
    /** The terrain block at the end of a decoded Lite track: hMin, hMax, heights, tile low bytes, tile high bytes. */
    public static final int EVO_LITE_TERRAIN_BYTES = 8 + 3 * EVO_LITE_GRID * EVO_LITE_GRID;
    /** The largest Lite track the game lists, bytes. */
    public static final int EVO_LITE_MAX_FILE = 0x18800;
    /** The most bytes {@link #decodeEvoLzw} grows its output to before it gives up on a stream. */
    public static final int EVO_LZW_MAX_OUTPUT = 1 << 26;
    /** The dictionary's size: the add that finds it full empties it. */
    public static final int EVO_LZW_ENTRIES = 0x8000;

    private static final Pattern VERSION = Pattern.compile("LTE ([0-9]+)\\r?\\n");

    /**
     * A Lite track.
     *
     * @param baseWorld the stock world it borrows from, as written ({@code ZONA})
     * @param sitBytes the Evo 1 .SIT text, for {@link EvoSitFile#parseEvoSit}
     * @param heights 256 x 256 corner heights in .RAW units (1/32 ft), rows along z
     * @param tiles 256 x 256 tile numbers into the base world's .TEX
     */
    public record EvoLite(int version, String baseWorld, byte[] sitBytes, int hMin, int hMax, int[] heights, int[] tiles) {}

    /**
     * Decode the game's LZW stream: bits least significant first, each code read against the dictionary's count.
     *
     * @throws OpenPhotexException for a code the dictionary does not hold, or too much output
     */
    public static byte[] decodeEvoLzw(byte[] data) {
        return new Lzw(data).decode();
    }

    private static final class Lzw {
        final byte[] data;
        int pos;
        int buffer;
        int bits;
        // The dictionary as prefix codes and last bytes; the 256 single bytes have no prefix.
        final int[] prefix = new int[EVO_LZW_ENTRIES];
        final byte[] last = new byte[EVO_LZW_ENTRIES];
        final int[] length = new int[EVO_LZW_ENTRIES];
        int count = 256;
        int width = 8;
        byte[] out;
        int size;

        Lzw(byte[] data) {
            this.data = data;
            out = new byte[(int) Math.min(Integer.MAX_VALUE - 8, Math.max(1024, data.length * 4L))];
            for (int i = 0; i < 256; i++) {
                prefix[i] = -1;
                last[i] = (byte) i;
                length[i] = 1;
            }
        }

        int bit() {
            if (bits == 0) {
                if (pos >= data.length) return -1;
                buffer = data[pos++] & 0xFF;
                bits = 8;
            }
            int b = buffer & 1;
            buffer >>= 1;
            bits--;
            return b;
        }

        /** One code against the dictionary's count, or -1 at the end of the data. */
        int read() {
            int top = count - 1;
            int code = 0;
            boolean free = false;
            for (int b = width - 1; b >= 0; b--) {
                int mask = 1 << b;
                if (!free && (top & mask) == 0) continue;
                int v = bit();
                if (v < 0) return -1;
                if (v != 0) code |= mask;
                else free = true;
            }
            return code;
        }

        void grow(int need) {
            if ((long) size + need <= out.length) return;
            if ((long) size + need > EVO_LZW_MAX_OUTPUT) throw OpenPhotexException.error("LZW: output too large");
            int next = out.length * 2;
            while (size + need > next) next *= 2;
            out = Arrays.copyOf(out, next);
        }

        /** Writes a code's string and gives its first byte. */
        byte write(int code) {
            int n = length[code];
            grow(n);
            int c = code;
            for (int k = n - 1; k >= 0; k--) {
                out[size + k] = last[c];
                c = prefix[c];
            }
            byte first = out[size];
            size += n;
            return first;
        }

        byte[] decode() {
            int previous = -1;
            for (int code = read(); code >= 0; code = read()) {
                byte first;
                if (code < count) {
                    first = write(code);
                } else if (code == count && previous >= 0) {
                    // The string being defined: the previous one and its own first byte.
                    first = write(previous);
                    grow(1);
                    out[size++] = first;
                } else {
                    throw OpenPhotexException.error("LZW: code " + code + " with " + count + " entries");
                }
                if (previous >= 0) {
                    if (count >= EVO_LZW_ENTRIES) {
                        count = 256;
                        width = 8;
                        previous = -1;
                        continue;
                    }
                    if ((count & (count - 1)) == 0) width++;
                    prefix[count] = previous;
                    last[count] = first;
                    length[count] = length[previous] + 1;
                    count++;
                }
                previous = code;
            }
            return Arrays.copyOf(out, size);
        }
    }

    /** The number of the decoded text's {@code LTE <n>} line, or null without one. */
    private static Double liteVersion(byte[] decoded) {
        Matcher m = VERSION.matcher(Windows1252.decode(decoded, 0, Math.min(16, decoded.length)));
        return m.lookingAt() ? (Double) Js.number(m.group(1)) : null;
    }

    /** Whether a file is a Lite track (its decoded start reads {@code LTE <n>}), not MTM2's light grid. */
    public static boolean isEvoLite(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > EVO_LITE_MAX_FILE) return false;
        try {
            return liteVersion(decodeEvoLzw(Bytes.slice(bytes, 0, 32))) != null;
        } catch (OpenPhotexException e) {
            return false;
        }
    }

    /** {@link #parseEvoLte(byte[], String)} of a file called {@code track.lte}. */
    public static EvoLite parseEvoLte(byte[] bytes) {
        return parseEvoLte(bytes, "track.lte");
    }

    /**
     * Read a Lite track.
     *
     * @throws OpenPhotexException when the file is not one
     */
    public static EvoLite parseEvoLte(byte[] bytes, String sourceName) {
        byte[] decoded = decodeEvoLzw(bytes);
        Double version = liteVersion(decoded);
        if (version == null) throw OpenPhotexException.error(sourceName + ": not a 4x4 Evolution Lite track (no \"LTE\" line)");
        if (version != 1) throw OpenPhotexException.error(sourceName + ": Lite track version " + Js.string(version) + " (only 1 is known)");
        int worldAt = lineEnd(decoded, 0) + 1;
        int end = lineEnd(decoded, worldAt);
        if (end == decoded.length) throw OpenPhotexException.error(sourceName + ": no base world line");
        String baseWorld = Js.trim(Windows1252.decode(decoded, worldAt, end));
        int terrainAt = decoded.length - EVO_LITE_TERRAIN_BYTES;
        if (terrainAt <= end + 1) {
            throw OpenPhotexException.error(sourceName + ": too short for the terrain (" + decoded.length + " bytes decoded)");
        }
        int hMin = Bytes.i32(decoded, terrainAt);
        int hMax = Bytes.i32(decoded, terrainAt + 4);
        int cells = EVO_LITE_GRID * EVO_LITE_GRID;
        int heightsAt = terrainAt + 8;
        int[] heights = new int[cells];
        int[] tiles = new int[cells];
        for (int i = 0; i < cells; i++) {
            int byteHeight = decoded[heightsAt + i] & 0xFF;
            // The game's integer sums, truncated; an even field rises from one under its height.
            long h = hMin == hMax ? hMin - 1L + byteHeight / 255 : hMin + byteHeight * ((long) hMax - hMin) / 255;
            heights[i] = (int) (h & 0xFFFF);
            tiles[i] = (decoded[heightsAt + cells + i] & 0xFF | (decoded[heightsAt + 2 * cells + i] & 0xFF) << 8) & 0xFFF;
        }
        return new EvoLite(1, baseWorld, Arrays.copyOfRange(decoded, end + 1, terrainAt), hMin, hMax, heights, tiles);
    }

    /** The first line feed from {@code from} on, or the length without one. */
    private static int lineEnd(byte[] bytes, int from) {
        int i = from;
        while (i < bytes.length && bytes[i] != '\n') i++;
        return i;
    }
}

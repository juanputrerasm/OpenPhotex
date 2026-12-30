package openphotex.texture;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import openphotex.OpenPhotexException;

/**
 * The TIFF forms 4x4 Evolution 2 ships: uncompressed, chunky, 8 bits a sample; palette colour with an optional opacity
 * sample, or RGB(A). Anything else is refused with a reason. Ports {@code src/texture/tiff.ts}.
 */
public final class Tiff {
    private Tiff() {}

    private static final int IMAGE_WIDTH = 256;
    private static final int IMAGE_LENGTH = 257;
    private static final int BITS_PER_SAMPLE = 258;
    private static final int COMPRESSION = 259;
    private static final int PHOTOMETRIC = 262;
    private static final int STRIP_OFFSETS = 273;
    private static final int SAMPLES_PER_PIXEL = 277;
    private static final int ROWS_PER_STRIP = 278;
    private static final int STRIP_BYTE_COUNTS = 279;
    private static final int PLANAR_CONFIGURATION = 284;
    private static final int COLOR_MAP = 320;

    /** Bytes per value of TIFF types 1 to 12. */
    private static final int[] TYPE_SIZE = {0, 1, 1, 2, 4, 8, 1, 1, 2, 4, 8, 4, 8};

    private static final int COMPRESSION_NONE = 1;
    private static final int PHOTOMETRIC_RGB = 2;
    private static final int PHOTOMETRIC_PALETTE = 3;
    private static final int PLANAR_CHUNKY = 1;

    /** The bytes in the file's own order, or null when there is no TIFF header. */
    private static ByteBuffer view(byte[] bytes) {
        if (bytes == null || bytes.length < 8 || bytes[0] != bytes[1] || (bytes[0] != 'I' && bytes[0] != 'M')) return null;
        ByteBuffer view = ByteBuffer.wrap(bytes).order(bytes[0] == 'I' ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        return view.getShort(2) == 42 ? view : null;
    }

    /** True when the bytes begin with a TIFF header. */
    public static boolean isTiff(byte[] bytes) {
        return view(bytes) != null;
    }

    /**
     * Decode one of the TIFF forms 4x4 Evolution 2 ships.
     *
     * @param textureName only for error messages
     * @throws OpenPhotexException ({@code Error}) naming the reason for any other form
     */
    public static TiffImage decodeTiff(byte[] bytes, String textureName) {
        ByteBuffer view = view(bytes);
        if (view == null) throw bad(textureName, "not a TIFF");
        Map<Integer, long[]> tags = readIfd(view, textureName);

        long width = scalar(tags, IMAGE_WIDTH, 0);
        long height = scalar(tags, IMAGE_LENGTH, 0);
        long compression = scalar(tags, COMPRESSION, COMPRESSION_NONE);
        long photometric = scalar(tags, PHOTOMETRIC, -1);
        long samples = scalar(tags, SAMPLES_PER_PIXEL, 1);
        long planar = scalar(tags, PLANAR_CONFIGURATION, PLANAR_CHUNKY);
        long[] bits = tags.getOrDefault(BITS_PER_SAMPLE, new long[] {8});

        if (width == 0 || height == 0) throw bad(textureName, "TIFF has no dimensions");
        if (compression != COMPRESSION_NONE) throw bad(textureName, "unsupported TIFF compression " + compression);
        if (photometric != PHOTOMETRIC_PALETTE && photometric != PHOTOMETRIC_RGB) {
            throw bad(textureName, "unsupported TIFF photometric " + photometric + " (only palette colour and RGB are handled)");
        }
        if (planar != PLANAR_CHUNKY) throw bad(textureName, "unsupported TIFF planar configuration " + planar);
        boolean paletted = photometric == PHOTOMETRIC_PALETTE;
        if (paletted && samples != 1 && samples != 2) {
            throw bad(textureName, "unsupported TIFF samples/pixel " + samples + " for a palette image");
        }
        if (!paletted && samples != 3 && samples != 4) {
            throw bad(textureName, "unsupported TIFF samples/pixel " + samples + " for an RGB image");
        }
        if (Arrays.stream(bits).anyMatch(b -> b != 8)) {
            throw bad(textureName, "unsupported TIFF bit depth " + Arrays.stream(bits).mapToObj(Long::toString).collect(Collectors.joining("/")));
        }
        long[] colorMap = tags.get(COLOR_MAP);
        if (paletted && (colorMap == null || colorMap.length < 768)) throw bad(textureName, "TIFF palette image has no usable ColorMap");
        long[] stripOffsets = tags.getOrDefault(STRIP_OFFSETS, new long[0]);
        long[] stripCounts = tags.getOrDefault(STRIP_BYTE_COUNTS, new long[0]);
        if (stripOffsets.length == 0) throw bad(textureName, "TIFF has no strip offsets");
        long rowsPerStrip = scalar(tags, ROWS_PER_STRIP, height);

        byte[] palette = paletted ? palette(colorMap) : null;
        byte[] rgba = new byte[RawTextures.rgbaLength(width, height)];
        long rowBytes = width * samples;
        long row = 0;
        for (int strip = 0; strip < stripOffsets.length && row < height; strip++) {
            long offset = stripOffsets[strip];
            long available = strip < stripCounts.length ? stripCounts[strip] : bytes.length - offset;
            if (offset < 0 || offset + available > bytes.length) {
                throw bad(textureName, "TIFF strip " + strip + " lies outside the file");
            }
            long rowsHere = Math.min(rowsPerStrip, height - row);
            for (long r = 0; r < rowsHere; r++, row++) {
                long src = offset + r * rowBytes;
                if (src + rowBytes > bytes.length) throw bad(textureName, "truncated TIFF strip " + strip);
                int in = (int) src;
                int out = (int) (row * width * 4);
                for (int x = 0; x < width; x++, in += (int) samples, out += 4) {
                    if (paletted) {
                        System.arraycopy(palette, (bytes[in] & 0xFF) * 3, rgba, out, 3);
                        rgba[out + 3] = samples == 2 ? bytes[in + 1] : (byte) 255;
                    } else {
                        System.arraycopy(bytes, in, rgba, out, 3);
                        rgba[out + 3] = samples == 4 ? bytes[in + 3] : (byte) 255;
                    }
                }
            }
        }
        return new TiffImage((int) width, (int) height, rgba, samples == 2 || samples == 4,
                paletted ? TiffImage.Kind.PALETTE : TiffImage.Kind.RGB);
    }

    /**
     * The first 256 colours of a ColorMap, which holds all reds, then all greens, then all blues, as 16-bit values. Some
     * writers store 0..255 instead: a map with nothing above 255 is taken as 8-bit.
     */
    private static byte[] palette(long[] colorMap) {
        int shift = Arrays.stream(colorMap).anyMatch(v -> v > 255) ? 8 : 0;
        // A length that is no multiple of 3 leaves only the reds readable, as in the TypeScript.
        int runs = colorMap.length % 3 == 0 ? 3 : 1;
        byte[] palette = new byte[768];
        for (int c = 0; c < runs; c++) {
            for (int i = 0; i < 256; i++) palette[i * 3 + c] = (byte) ((int) colorMap[colorMap.length / 3 * c + i] >> shift);
        }
        return palette;
    }

    private static OpenPhotexException bad(String textureName, String reason) {
        return OpenPhotexException.error(textureName + ": " + reason);
    }

    private static Map<Integer, long[]> readIfd(ByteBuffer view, String textureName) {
        long offset = view.getInt(4) & 0xFFFFFFFFL;
        int size = view.capacity();
        if (offset + 2 > size) throw bad(textureName, "TIFF IFD lies outside the file");
        int count = view.getShort((int) offset) & 0xFFFF;
        Map<Integer, long[]> tags = new HashMap<>();
        for (int i = 0; i < count; i++) {
            long at = offset + 2 + i * 12L;
            if (at + 12 > size) break;
            int record = (int) at;
            int type = view.getShort(record + 2) & 0xFFFF;
            long length = view.getInt(record + 4) & 0xFFFFFFFFL;
            if (type == 0 || type >= TYPE_SIZE.length) continue;
            long totalBytes = TYPE_SIZE[type] * length;
            long valueOffset = totalBytes <= 4 ? record + 8 : view.getInt(record + 8) & 0xFFFFFFFFL;
            if (valueOffset + totalBytes > size) continue;
            // No tag used here needs more than 4096 values.
            long[] values = new long[(int) Math.min(length, 4096)];
            for (int v = 0; v < values.length; v++) {
                int p = (int) valueOffset + v * TYPE_SIZE[type];
                values[v] = switch (type) {
                    case 1, 7 -> view.get(p) & 0xFF;
                    case 3 -> view.getShort(p) & 0xFFFF;
                    case 4 -> view.getInt(p) & 0xFFFFFFFFL;
                    case 8 -> view.getShort(p);
                    case 9 -> view.getInt(p);
                    default -> 0;
                };
            }
            tags.put(view.getShort(record) & 0xFFFF, values);
        }
        return tags;
    }

    private static long scalar(Map<Integer, long[]> tags, int tag, long fallback) {
        long[] values = tags.get(tag);
        return values == null || values.length == 0 ? fallback : values[0];
    }
}

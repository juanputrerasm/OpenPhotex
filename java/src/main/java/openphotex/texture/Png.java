package openphotex.texture;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import openphotex.OpenPhotexException;
import openphotex.internal.Bytes;

/**
 * A PNG reader for the samples themselves, at their stored bit depth: Community Patch 4 keeps track heights in 16-bit grey
 * PNGs. No interlace; ancillary chunks other than tRNS are skipped and CRCs are not checked. Ports
 * {@code src/texture/png.ts}.
 */
public final class Png {
    private Png() {}

    /**
     * PNG image samples.
     *
     * @param bitDepth 1, 2, 4, 8 or 16
     * @param colorType 0 grey, 2 RGB, 3 palette, 4 grey + alpha, 6 RGBA
     * @param channels samples per pixel: 1 for a palette image (the index)
     * @param samples channel-interleaved, row by row, unscaled
     * @param palette a palette image's PLTE: RGB triplets; null for the other types
     * @param paletteAlpha a palette image's tRNS: the alpha of the first entries, the rest being opaque; null without one
     * @param transparentKey grey or RGB tRNS: the sample value or triplet that is transparent; null without one
     */
    public record PngSamples(
            int width, int height, int bitDepth, int colorType, int channels, int[] samples, byte[] palette, byte[] paletteAlpha,
            int[] transparentKey) {}

    static final byte[] SIGNATURE = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};

    public static boolean isPng(byte[] bytes) {
        return bytes.length >= 8 && Arrays.equals(bytes, 0, 8, SIGNATURE, 0, 8);
    }

    private static OpenPhotexException bad(String reason) {
        return OpenPhotexException.range("png: " + reason);
    }

    private static long u32(byte[] b, int o) {
        long v = 0;
        for (int k = 0; k < 4; k++) v = v << 8 | Bytes.at(b, o + k, 0);
        return v;
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) << 8 | b[o + 1] & 0xFF;
    }

    static int paeth(int a, int b, int c) {
        int pa = Math.abs(b - c);
        int pb = Math.abs(a - c);
        int pc = Math.abs(a + b - 2 * c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    /**
     * Decode a PNG's samples.
     *
     * @throws OpenPhotexException ({@code RangeError}) on interlace, an invalid depth or colour type, or damage
     */
    public static PngSamples decodePngSamples(byte[] bytes) {
        if (!isPng(bytes)) throw bad("bad signature");
        long width = 0;
        long height = 0;
        int bitDepth = 0;
        int colorType = -1;
        byte[] plte = null;
        byte[] trns = null;
        ByteArrayOutputStream idat = new ByteArrayOutputStream(bytes.length);
        for (int o = 8; o + 8 <= bytes.length; ) {
            long length = u32(bytes, o);
            String type = new String(bytes, o + 4, 4, StandardCharsets.ISO_8859_1);
            int data = o + 8;
            if (data + length > bytes.length) throw bad("chunk " + type + " runs past the end");
            int len = (int) length;
            if (type.equals("IHDR")) {
                width = u32(bytes, data);
                height = u32(bytes, data + 4);
                bitDepth = Bytes.at(bytes, data + 8, 0);
                colorType = Bytes.at(bytes, data + 9, -1);
                if (Bytes.at(bytes, data + 10, -1) != 0 || Bytes.at(bytes, data + 11, -1) != 0) {
                    throw bad("unknown compression or filter method");
                }
                if (Bytes.at(bytes, data + 12, -1) != 0) throw bad("interlaced images are not supported");
            } else if (type.equals("PLTE")) {
                if (len % 3 != 0 || len == 0 || len > 768) throw bad("bad PLTE");
                plte = Arrays.copyOfRange(bytes, data, data + len);
            } else if (type.equals("tRNS")) {
                trns = Arrays.copyOfRange(bytes, data, data + len);
            } else if (type.equals("IDAT")) {
                idat.write(bytes, data, len);
            } else if (type.equals("IEND")) {
                break;
            }
            o = data + len + 4;
        }
        if (width == 0 || height == 0) throw bad("no IHDR");
        int channels = switch (colorType) {
            case 0, 3 -> 1;
            case 2 -> 3;
            case 4 -> 2;
            case 6 -> 4;
            default -> throw bad("unknown colour type " + colorType);
        };
        boolean indexed = colorType == 3;
        boolean packed = bitDepth == 1 || bitDepth == 2 || bitDepth == 4;
        if (indexed) {
            if (!packed && bitDepth != 8) throw bad("bit depth " + bitDepth + " is not valid for a palette image");
            if (plte == null) throw bad("palette image without PLTE");
        } else if (colorType == 0) {
            if (!packed && bitDepth != 8 && bitDepth != 16) throw bad("bit depth " + bitDepth + " is not valid for a grey image");
        } else if (bitDepth != 8 && bitDepth != 16) {
            throw bad("bit depth " + bitDepth + " is not supported");
        }

        // The filters work on whole bytes, so a packed row counts one byte per "pixel".
        int bpp = packed ? 1 : channels * bitDepth / 8;
        long rowBytes = packed ? (width * bitDepth + 7) / 8 : width * bpp;
        double needed = (rowBytes + 1.0) * height;
        byte[] raw = Inflate.inflateZlib(idat.toByteArray(), (long) needed);
        if (raw.length < needed) throw bad("image data too short");
        long total = width * height * channels;
        if (total > Integer.MAX_VALUE - 8) throw bad("image too large");
        int stride = (int) rowBytes;
        int[] samples = new int[(int) total];
        unfilter(raw, stride, (int) height, bpp);
        int s = 0;
        for (int y = 0; y < height; y++) {
            int row = y * (stride + 1) + 1;
            if (bitDepth == 8) {
                for (int i = 0; i < stride; i++) samples[s++] = raw[row + i] & 0xFF;
            } else if (bitDepth == 16) {
                for (int i = 0; i < stride; i += 2) samples[s++] = u16(raw, row + i);
            } else {
                // Most significant bits first; the row's spare low bits are padding.
                int mask = (1 << bitDepth) - 1;
                for (int x = 0; x < width; x++) {
                    long bit = (long) x * bitDepth;
                    samples[s++] = (raw[row + (int) (bit >> 3)] & 0xFF) >> 8 - bitDepth - (int) (bit & 7) & mask;
                }
            }
        }
        byte[] paletteAlpha = null;
        int[] transparentKey = null;
        if (trns != null) {
            if (indexed) paletteAlpha = Arrays.copyOf(trns, Math.min(trns.length, plte.length / 3));
            else if (colorType == 0 && trns.length >= 2) transparentKey = new int[] {u16(trns, 0)};
            else if (colorType == 2 && trns.length >= 6) transparentKey = new int[] {u16(trns, 0), u16(trns, 2), u16(trns, 4)};
        }
        return new PngSamples((int) width, (int) height, bitDepth, colorType, channels, samples, indexed ? plte : null, paletteAlpha, transparentKey);
    }

    /** Undo the scanline filters in place. Each row is its filter type and {@code stride} bytes. */
    private static void unfilter(byte[] raw, int stride, int height, int bpp) {
        byte[] none = new byte[stride];
        for (int y = 0; y < height; y++) {
            int row = y * (stride + 1) + 1;
            byte[] above = y == 0 ? none : raw;
            int up = y == 0 ? 0 : row - stride - 1;
            int filter = raw[row - 1] & 0xFF;
            switch (filter) {
                case 0 -> { }
                case 1 -> {
                    for (int i = bpp; i < stride; i++) raw[row + i] += raw[row + i - bpp];
                }
                case 2 -> {
                    for (int i = 0; i < stride; i++) raw[row + i] += above[up + i];
                }
                case 3 -> {
                    for (int i = 0; i < stride; i++) {
                        int a = i >= bpp ? raw[row + i - bpp] & 0xFF : 0;
                        raw[row + i] += (byte) (a + (above[up + i] & 0xFF) >> 1);
                    }
                }
                case 4 -> {
                    for (int i = 0; i < stride; i++) {
                        int a = i >= bpp ? raw[row + i - bpp] & 0xFF : 0;
                        int c = i >= bpp ? above[up + i - bpp] & 0xFF : 0;
                        raw[row + i] += (byte) paeth(a, above[up + i] & 0xFF, c);
                    }
                }
                default -> throw bad("bad filter type " + filter + " on row " + y);
            }
        }
    }
}

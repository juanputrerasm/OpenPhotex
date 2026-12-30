package openphotex.texture;

import java.util.Arrays;
import openphotex.OpenPhotexException;

/**
 * A grey PNG writer at 8 or 16 bits, for track height maps, with its own zlib compressor (LZ77 with hash chains, one
 * fixed-Huffman block). Ports {@code src/texture/png-write.ts} and writes the same bytes.
 */
public final class PngWriter {
    private PngWriter() {}

    private static final int[] CRC_TABLE = new int[256];

    static {
        for (int n = 0; n < 256; n++) {
            int c = n;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? 0xEDB88320 ^ c >>> 1 : c >>> 1;
            CRC_TABLE[n] = c;
        }
    }

    /** CRC-32 (ISO 3309, the PNG and zlib one), as an unsigned value. */
    public static long crc32(byte[] bytes) {
        return crc32(bytes, 0);
    }

    /** {@link #crc32(byte[])} continued from the {@code crc} of the bytes before. */
    public static long crc32(byte[] bytes, long crc) {
        return crc32(bytes, 0, bytes.length, crc);
    }

    private static long crc32(byte[] bytes, int from, int to, long crc) {
        int c = ~(int) crc;
        for (int i = from; i < to; i++) c = CRC_TABLE[(c ^ bytes[i]) & 0xFF] ^ c >>> 8;
        return ~c & 0xFFFFFFFFL;
    }

    private static int adler32(byte[] bytes) {
        long a = 1;
        long b = 0;
        for (int i = 0; i < bytes.length; ) {
            for (int end = Math.min(bytes.length, i + 5552); i < end; i++) {
                a += bytes[i] & 0xFF;
                b += a;
            }
            a %= 65521;
            b %= 65521;
        }
        return (int) (b << 16 | a);
    }

    private static final class BitWriter {
        private byte[] buf = new byte[1 << 16];
        private int len;
        private int bits;
        private int count;

        void put(int b) {
            if (len == buf.length) buf = Arrays.copyOf(buf, len * 2);
            buf[len++] = (byte) b;
        }

        /** {@code n} bits of {@code value}, least significant first. */
        void write(int value, int n) {
            bits |= value << count;
            count += n;
            while (count >= 8) {
                put(bits);
                bits >>>= 8;
                count -= 8;
            }
        }

        /** A Huffman code of {@code n} bits, most significant first. */
        void code(int value, int n) {
            write(Integer.reverse(value) >>> 32 - n, n);
        }

        void flush() {
            if (count > 0) write(0, 8 - count);
        }

        void literal(int sym) {
            if (sym < 144) code(0x30 + sym, 8);
            else if (sym < 256) code(0x190 + sym - 144, 9);
            else if (sym < 280) code(sym - 256, 7);
            else code(0xC0 + sym - 280, 8);
        }

        void match(int length, int distance) {
            int li = 28;
            while (Inflate.LEN_BASE[li] > length) li--;
            literal(257 + li);
            write(length - Inflate.LEN_BASE[li], Inflate.LEN_EXTRA[li]);
            int di = 29;
            while (Inflate.DIST_BASE[di] > distance) di--;
            code(di, 5);
            write(distance - Inflate.DIST_BASE[di], Inflate.DIST_EXTRA[di]);
        }
    }

    private static final int WINDOW = 32768;
    private static final int HASH = 1 << 15;
    private static final int CHAIN = 48;
    private static final int MAX_MATCH = 258;

    private static int hash(byte[] data, int i) {
        return ((data[i] & 0xFF) << 10 ^ (data[i + 1] & 0xFF) << 5 ^ data[i + 2] & 0xFF) & HASH - 1;
    }

    /** A zlib stream (RFC 1950) of {@code data}. */
    public static byte[] deflateZlib(byte[] data) {
        BitWriter w = new BitWriter();
        w.put(0x78);
        w.put(0x9C);
        w.write(1, 1); // The last block...
        w.write(1, 2); // ...with the fixed Huffman codes.
        int[] head = new int[HASH];
        Arrays.fill(head, -1);
        int[] prev = new int[WINDOW];
        for (int i = 0; i < data.length; ) {
            int bestLen = 0;
            int bestDist = 0;
            if (i + 2 < data.length) {
                int limit = Math.min(MAX_MATCH, data.length - i);
                int j = head[hash(data, i)];
                for (int n = 0; j >= 0 && i - j <= WINDOW && n < CHAIN; n++) {
                    if (data[j + bestLen] == data[i + bestLen]) {
                        int l = 0;
                        while (l < limit && data[j + l] == data[i + l]) l++;
                        if (l > bestLen) {
                            bestLen = l;
                            bestDist = i - j;
                            if (l == limit) break;
                        }
                    }
                    int p = prev[j & WINDOW - 1];
                    if (p >= j) break;
                    j = p;
                }
            }
            int step = 1;
            if (bestLen >= 3) {
                w.match(bestLen, bestDist);
                step = bestLen;
            } else {
                w.literal(data[i] & 0xFF);
            }
            for (int end = i + step; i < end; i++) {
                if (i + 2 >= data.length) continue;
                int h = hash(data, i);
                prev[i & WINDOW - 1] = head[h];
                head[h] = i;
            }
        }
        w.literal(256);
        w.flush();
        int adler = adler32(data);
        for (int shift = 24; shift >= 0; shift -= 8) w.put(adler >>> shift);
        return Arrays.copyOf(w.buf, w.len);
    }

    private static void putU32(byte[] b, int at, int v) {
        for (int k = 0; k < 4; k++) b[at + k] = (byte) (v >>> 24 - 8 * k);
    }

    private static int chunk(byte[] out, int at, String type, byte[] data) {
        putU32(out, at, data.length);
        for (int i = 0; i < 4; i++) out[at + 4 + i] = (byte) type.charAt(i);
        System.arraycopy(data, 0, out, at + 8, data.length);
        int end = at + 8 + data.length;
        putU32(out, end, (int) crc32(out, at + 4, end, 0));
        return end + 4;
    }

    /** {@link #encodeGreyPng(int[], int, int, int)} at 16 bits. */
    public static byte[] encodeGreyPng(int[] samples, int width, int height) {
        return encodeGreyPng(samples, width, height, 16);
    }

    /**
     * A grey PNG (colour type 0) of {@code width * height} samples, row by row.
     *
     * @param bitDepth 8 or 16
     * @throws OpenPhotexException ({@code RangeError}) when the sizes disagree or a sample does not fit the depth
     */
    public static byte[] encodeGreyPng(int[] samples, int width, int height, int bitDepth) {
        if (width <= 0 || height <= 0 || samples.length != (long) width * height) {
            throw OpenPhotexException.range("png: " + samples.length + " samples for " + width + " x " + height);
        }
        if (bitDepth != 8 && bitDepth != 16) throw OpenPhotexException.range("png: bit depth " + bitDepth + " is not supported");
        int bpp = bitDepth / 8;
        int stride = width * bpp;
        int max = (1 << bitDepth) - 1;
        byte[] raw = new byte[stride * height];
        for (int i = 0; i < samples.length; i++) {
            int s = samples[i];
            if (s < 0 || s > max) throw OpenPhotexException.range("png: sample " + i + " = " + s + " does not fit " + bitDepth + " bits");
            if (bitDepth == 16) {
                raw[2 * i] = (byte) (s >> 8);
                raw[2 * i + 1] = (byte) s;
            } else {
                raw[i] = (byte) s;
            }
        }
        byte[] ihdr = new byte[13];
        putU32(ihdr, 0, width);
        putU32(ihdr, 4, height);
        ihdr[8] = (byte) bitDepth;
        byte[] idat = deflateZlib(filter(raw, stride, height, bpp));
        byte[] out = new byte[8 + 12 + ihdr.length + 12 + idat.length + 12];
        System.arraycopy(Png.SIGNATURE, 0, out, 0, 8);
        int at = chunk(out, 8, "IHDR", ihdr);
        at = chunk(out, at, "IDAT", idat);
        chunk(out, at, "IEND", new byte[0]);
        return out;
    }

    /** Each row with the scanline filter that has the least sum of absolute differences; the first wins a tie. */
    private static byte[] filter(byte[] raw, int stride, int height, int bpp) {
        byte[] filtered = new byte[(stride + 1) * height];
        byte[] trial = new byte[stride];
        for (int y = 0; y < height; y++) {
            int row = y * stride;
            int to = y * (stride + 1);
            long bestCost = Long.MAX_VALUE;
            for (int type = 0; type < 5; type++) {
                long cost = 0;
                for (int x = 0; x < stride; x++) {
                    int a = x >= bpp ? raw[row + x - bpp] & 0xFF : 0;
                    int b = y > 0 ? raw[row - stride + x] & 0xFF : 0;
                    int c = y > 0 && x >= bpp ? raw[row - stride + x - bpp] & 0xFF : 0;
                    int predicted = switch (type) {
                        case 0 -> 0;
                        case 1 -> a;
                        case 2 -> b;
                        case 3 -> a + b >> 1;
                        default -> Png.paeth(a, b, c);
                    };
                    trial[x] = (byte) (raw[row + x] - predicted);
                    cost += Math.abs(trial[x]);
                }
                if (cost < bestCost) {
                    bestCost = cost;
                    filtered[to] = (byte) type;
                    System.arraycopy(trial, 0, filtered, to + 1, stride);
                }
            }
        }
        return filtered;
    }
}

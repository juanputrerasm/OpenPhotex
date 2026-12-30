package openphotex.texture;

import java.util.Arrays;
import openphotex.OpenPhotexException;

/**
 * DEFLATE (RFC 1951) and zlib (RFC 1950) decompression. Ports {@code src/texture/inflate.ts}, whose errors it keeps; codes
 * of up to 9 bits go through a table here. Every failure is a {@code RangeError}.
 */
public final class Inflate {
    private Inflate() {}

    private static final int MAXBITS = 15;
    private static final int TABLE_BITS = 9;
    static final int[] LEN_BASE = {
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258};
    static final int[] LEN_EXTRA = {0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0};
    static final int[] DIST_BASE = {
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145,
        8193, 12289, 16385, 24577};
    static final int[] DIST_EXTRA = {
        0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13};
    private static final int[] CL_ORDER = {16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15};

    private static final Huffman FIXED_LIT;
    private static final Huffman FIXED_DIST;

    static {
        byte[] lengths = new byte[288];
        Arrays.fill(lengths, 0, 144, (byte) 8);
        Arrays.fill(lengths, 144, 256, (byte) 9);
        Arrays.fill(lengths, 256, 280, (byte) 7);
        Arrays.fill(lengths, 280, 288, (byte) 8);
        FIXED_LIT = new Huffman(lengths, 0, 288);
        Arrays.fill(lengths, (byte) 5);
        FIXED_DIST = new Huffman(lengths, 0, 30);
    }

    private static OpenPhotexException bad(String reason) {
        return OpenPhotexException.range("inflate: " + reason);
    }

    /** A canonical Huffman code: the symbols in code order and how many there are of each length. */
    private static final class Huffman {
        final int[] count = new int[MAXBITS + 1];
        final int[] symbol;
        /** For the next 9 bits: {@code symbol << 4 | length}, or 0 when the code is longer or there is none. */
        final short[] table = new short[1 << TABLE_BITS];

        Huffman(byte[] lengths, int from, int n) {
            symbol = new int[n];
            for (int s = 0; s < n; s++) count[lengths[from + s]]++;
            int[] offs = new int[MAXBITS + 1];
            for (int len = 1; len < MAXBITS; len++) offs[len + 1] = offs[len] + count[len];
            for (int s = 0; s < n; s++) {
                if (lengths[from + s] != 0) symbol[offs[lengths[from + s]]++] = s;
            }
            for (int bits = 0; bits < table.length; bits++) table[bits] = (short) walk(bits);
        }

        private int walk(int bits) {
            int code = 0;
            int first = 0;
            int index = 0;
            for (int len = 1; len <= TABLE_BITS; len++, bits >>= 1) {
                code |= bits & 1;
                if (code - count[len] < first) return symbol[index + code - first] << 4 | len;
                index += count[len];
                first = first + count[len] << 1;
                code <<= 1;
            }
            return 0;
        }
    }

    private static final class Inflater {
        private final byte[] src;
        private int pos;
        private int bitBuf;
        private int bitCnt;
        private byte[] out;
        private int outLen;

        Inflater(byte[] src, int start, long sizeHint) {
            this.src = src;
            this.pos = start;
            // DEFLATE expands at most 1032 times, whatever a damaged file claims.
            out = new byte[(int) Math.min(Math.max(1024, Math.min(sizeHint, src.length * 1032L)), Integer.MAX_VALUE - 8)];
        }

        private int bits(int need) {
            while (bitCnt < need) {
                if (pos >= src.length) throw bad("unexpected end of data");
                bitBuf |= (src[pos++] & 0xFF) << bitCnt;
                bitCnt += 8;
            }
            int value = bitBuf & (1 << need) - 1;
            bitBuf >>>= need;
            bitCnt -= need;
            return value;
        }

        private void ensure(int extra) {
            long needed = (long) outLen + extra;
            if (needed <= out.length) return;
            if (needed > Integer.MAX_VALUE - 8) throw bad("too much data");
            out = Arrays.copyOf(out, (int) Math.min(Math.max(out.length * 2L, needed), Integer.MAX_VALUE - 8));
        }

        private int decode(Huffman h) {
            while (bitCnt < TABLE_BITS && pos < src.length) {
                bitBuf |= (src[pos++] & 0xFF) << bitCnt;
                bitCnt += 8;
            }
            int hit = h.table[bitBuf & (1 << TABLE_BITS) - 1];
            int length = hit & 15;
            if (length != 0 && length <= bitCnt) {
                bitBuf >>>= length;
                bitCnt -= length;
                return hit >> 4;
            }
            int code = 0;
            int first = 0;
            int index = 0;
            for (int len = 1; len <= MAXBITS; len++) {
                code |= bits(1);
                int count = h.count[len];
                if (code - count < first) return h.symbol[index + code - first];
                index += count;
                first = first + count << 1;
                code <<= 1;
            }
            throw bad("bad Huffman code");
        }

        private void stored() {
            pos -= bitCnt >> 3; // Whole bytes decode() read ahead.
            bitBuf = 0;
            bitCnt = 0;
            if (pos + 4 > src.length) throw bad("truncated stored block");
            int len = src[pos] & 0xFF | (src[pos + 1] & 0xFF) << 8;
            int nlen = src[pos + 2] & 0xFF | (src[pos + 3] & 0xFF) << 8;
            pos += 4;
            if ((len ^ 0xFFFF) != nlen) throw bad("stored block length check failed");
            if (pos + len > src.length) throw bad("truncated stored block");
            ensure(len);
            System.arraycopy(src, pos, out, outLen, len);
            outLen += len;
            pos += len;
        }

        private void codes(Huffman lit, Huffman dist) {
            while (true) {
                int sym = decode(lit);
                if (sym < 256) {
                    if (outLen == out.length) ensure(1);
                    out[outLen++] = (byte) sym;
                } else if (sym == 256) {
                    return;
                } else {
                    sym -= 257;
                    if (sym >= 29) throw bad("bad length symbol");
                    int len = LEN_BASE[sym] + bits(LEN_EXTRA[sym]);
                    int ds = decode(dist);
                    int d = DIST_BASE[ds] + bits(DIST_EXTRA[ds]);
                    if (d > outLen) throw bad("distance too far back");
                    ensure(len);
                    if (d >= len) {
                        System.arraycopy(out, outLen - d, out, outLen, len);
                    } else {
                        for (int p = outLen; p < outLen + len; p++) out[p] = out[p - d];
                    }
                    outLen += len;
                }
            }
        }

        private void dynamic() {
            int nlen = bits(5) + 257;
            int ndist = bits(5) + 1;
            int ncode = bits(4) + 4;
            if (nlen > 286 || ndist > 30) throw bad("bad dynamic block counts");
            byte[] lengths = new byte[320];
            for (int i = 0; i < ncode; i++) lengths[CL_ORDER[i]] = (byte) bits(3);
            Huffman lencode = new Huffman(lengths, 0, 19);
            Arrays.fill(lengths, (byte) 0);
            int index = 0;
            while (index < nlen + ndist) {
                int sym = decode(lencode);
                if (sym < 16) {
                    lengths[index++] = (byte) sym;
                    continue;
                }
                byte len = 0;
                int rep;
                if (sym == 16) {
                    if (index == 0) throw bad("repeat with no previous length");
                    len = lengths[index - 1];
                    rep = 3 + bits(2);
                } else {
                    rep = sym == 17 ? 3 + bits(3) : 11 + bits(7);
                }
                if (index + rep > nlen + ndist) throw bad("too many lengths");
                Arrays.fill(lengths, index, index + rep, len);
                index += rep;
            }
            if (lengths[256] == 0) throw bad("no end-of-block code");
            codes(new Huffman(lengths, 0, nlen), new Huffman(lengths, nlen, ndist));
        }

        byte[] run() {
            boolean last;
            do {
                last = bits(1) == 1;
                switch (bits(2)) {
                    case 0 -> stored();
                    case 1 -> codes(FIXED_LIT, FIXED_DIST);
                    case 2 -> dynamic();
                    default -> throw bad("bad block type 3");
                }
            } while (!last);
            return outLen == out.length ? out : Arrays.copyOf(out, outLen);
        }
    }

    /** Decompress a raw DEFLATE stream starting at {@code start}. */
    public static byte[] inflateRaw(byte[] data, int start) {
        return inflateRaw(data, start, data.length * 4L);
    }

    /** Decompress a raw DEFLATE stream starting at {@code start}. {@code sizeHint} presizes the output. */
    public static byte[] inflateRaw(byte[] data, int start, long sizeHint) {
        return new Inflater(data, start, sizeHint).run();
    }

    /** Decompress a zlib stream. The Adler-32 trailer is not checked. */
    public static byte[] inflateZlib(byte[] data) {
        return inflateZlib(data, data.length * 4L);
    }

    /** Decompress a zlib stream. The Adler-32 trailer is not checked. {@code sizeHint} presizes the output. */
    public static byte[] inflateZlib(byte[] data, long sizeHint) {
        if (data.length < 2) throw bad("zlib stream too short");
        int cmf = data[0] & 0xFF;
        int flg = data[1] & 0xFF;
        if ((cmf & 15) != 8 || (cmf << 8 | flg) % 31 != 0) throw bad("not a zlib stream");
        if ((flg & 0x20) != 0) throw bad("zlib preset dictionary not supported");
        return inflateRaw(data, 2, sizeHint);
    }
}

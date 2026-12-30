package openphotex.video;

import static openphotex.internal.Bytes.at;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.video.SmkTrees.BigTree;
import openphotex.video.SmkTrees.Bits;

/**
 * Smacker video ({@code .SMK}, RAD Game Tools), as Monster Truck Madness 1 and 2 and Hellbender ship their films. Ports
 * {@code src/video/smk.ts}, which gives the layout; see also {@code docs/SMK.md}. {@link #openSmk} reads the header and
 * trees, {@link #next} decodes the frames in order: each builds on the one before.
 */
public final class SmkDecoder {
    /**
     * @param track the track's index, 0 to 6
     * @param packed Huffman-packed DPCM, else raw PCM
     */
    public record SmkAudioTrack(int track, int rate, int channels, int bits, boolean packed) {}

    /**
     * @param version {@code SMK2} or {@code SMK4}
     * @param frames frames to show; the ring frame, when there is one, is not counted
     * @param frameMs milliseconds a frame
     * @param doubled lines are doubled (or interlaced) when shown: the picture is {@code height * 2} high
     */
    public record SmkInfo(
            String version, int width, int height, int frames, double frameMs, boolean doubled, boolean interlaced, boolean ringFrame,
            List<SmkAudioTrack> audio) {}

    /** A track's sound in one frame: interleaved samples scaled to -1..1. */
    public record SmkSound(int track, float[] samples) {}

    /**
     * @param pixels one palette index a pixel, row by row; the decoder's own buffer, valid until the next frame
     * @param palette 256 RGB triples; the decoder's own buffer too
     */
    public record SmkFrame(int index, byte[] pixels, byte[] palette, boolean paletteChanged, List<SmkSound> audio) {}

    private static final int SIG2 = 0x324B4D53; // "SMK2"
    private static final int SIG4 = 0x344B4D53; // "SMK4"
    private static final int HEADER_BYTES = 104;
    private static final int FLAG_RING = 1;
    private static final int FLAG_INTERLACE = 2;
    private static final int FLAG_DOUBLE = 4;
    private static final int AUDIO_PACKED = 0x80000000;
    private static final int AUDIO_PRESENT = 0x40000000;
    private static final int AUDIO_16 = 0x20000000;
    private static final int AUDIO_STEREO = 0x10000000;
    private static final int AUDIO_BINK = 0x08000000;
    private static final int MONO = 0;
    private static final int FULL = 1;
    private static final int SKIP = 2;

    private final byte[] bytes;
    private final SmkInfo info;
    private final int[] sizes;
    private final long[] offsets;
    private final byte[] types;
    private final BigTree mmap;
    private final BigTree mclr;
    private final BigTree full;
    private final BigTree type;
    private final byte[] pixels;
    private final byte[] palette = new byte[768];
    private int index;

    /**
     * The header and tables of a {@code .SMK}, and a decoder for its frames in order.
     *
     * @throws SmkException when it is not a readable film
     */
    public static SmkDecoder openSmk(byte[] bytes) {
        return new SmkDecoder(bytes);
    }

    /** The header of a {@code .SMK} alone. */
    public static SmkInfo smkInfo(byte[] bytes) {
        return openSmk(bytes).info;
    }

    public SmkInfo info() {
        return info;
    }

    /** Little-endian; a byte outside the file reads as 0. */
    private int word(long o) {
        return at(bytes, o, 0) | at(bytes, o + 1, 0) << 8 | at(bytes, o + 2, 0) << 16 | at(bytes, o + 3, 0) << 24;
    }

    private long u32(long o) {
        return word(o) & 0xFFFFFFFFL;
    }

    private SmkDecoder(byte[] bytes) {
        this.bytes = bytes;
        if (bytes.length < HEADER_BYTES) throw new SmkException("Not a Smacker file: too short");
        int sig = word(0);
        if (sig != SIG2 && sig != SIG4) throw new SmkException("Not a Smacker file");
        long width = u32(4);
        long height = u32(8);
        long frames = u32(12);
        int rate = word(16);
        int flags = word(20);
        long treesSize = u32(52);
        List<SmkAudioTrack> audio = new ArrayList<>();
        for (int k = 0; k < 7; k++) {
            int a = word(72 + k * 4);
            // Bink audio inside Smacker is not used by the games and not decoded.
            if ((a & AUDIO_PRESENT) == 0 || (a & 0xFFFFFF) == 0 || (a & AUDIO_BINK) != 0) continue;
            audio.add(new SmkAudioTrack(k, a & 0xFFFFFF, (a & AUDIO_STEREO) != 0 ? 2 : 1, (a & AUDIO_16) != 0 ? 16 : 8, (a & AUDIO_PACKED) != 0));
        }
        if (width == 0 || height == 0 || width > 4096 || height > 4096 || frames == 0 || frames > 100000) {
            throw new SmkException("Smacker header out of range");
        }
        boolean ringFrame = (flags & FLAG_RING) != 0;
        int total = (int) frames + (ringFrame ? 1 : 0);
        if (HEADER_BYTES + total * 5L + treesSize > bytes.length) throw new SmkException("Smacker file truncated");
        // Signed, as the TypeScript masks the flag bits off: a size over 2 GB is negative and its frame fails.
        sizes = new int[total];
        for (int i = 0; i < total; i++) sizes[i] = word(HEADER_BYTES + i * 4) & ~3;
        int at = HEADER_BYTES + total * 4;
        types = Arrays.copyOfRange(bytes, at, at + total);
        at += total;
        Bits trees = new Bits(bytes, at, at + treesSize);
        mmap = BigTree.read(trees);
        mclr = BigTree.read(trees);
        full = BigTree.read(trees);
        type = BigTree.read(trees);
        offsets = new long[total];
        long offset = at + treesSize;
        for (int i = 0; i < total; i++) {
            offsets[i] = offset;
            offset += sizes[i];
        }
        double frameMs = rate > 0 ? rate : rate < 0 ? -(double) rate / 100 : 100;
        info = new SmkInfo(sig == SIG4 ? "SMK4" : "SMK2", (int) width, (int) height, (int) frames, frameMs, (flags & FLAG_DOUBLE) != 0,
                (flags & FLAG_INTERLACE) != 0, ringFrame, List.copyOf(audio));
        pixels = new byte[(int) (width * height)];
    }

    /**
     * The next frame, or null after the last shown one (the ring frame is not shown).
     *
     * @throws SmkException when the frame is damaged; the call after it goes on with the following frame
     */
    public SmkFrame next() {
        if (index >= info.frames()) return null;
        int i = index++;
        long o = offsets[i];
        long end = o + sizes[i];
        if (end > bytes.length) throw new SmkException("Smacker frame runs past the end of the file");
        boolean paletteChanged = (types[i] & 1) != 0;
        if (paletteChanged) {
            int size = at(bytes, o, 0) * 4;
            if (size == 0 || o + size > end) throw new SmkException("Smacker palette chunk out of range");
            decodePalette((int) o + 1, (int) o + size);
            o += size;
        }
        List<SmkSound> sound = new ArrayList<>();
        for (int k = 0; k < 7; k++) {
            if ((types[i] & 2 << k) == 0) continue;
            long size = u32(o);
            if (size < 4 || o + size > end) throw new SmkException("Smacker audio chunk out of range");
            for (SmkAudioTrack track : info.audio()) {
                if (track.track() == k) sound.add(new SmkSound(k, decodeAudio(track, (int) o + 4, (int) (o + size))));
            }
            o += size;
        }
        decodeVideo(o, end);
        return new SmkFrame(i, pixels, palette, paletteChanged, sound);
    }

    /** Back to the first frame (the picture and palette start again from black). */
    public void rewind() {
        index = 0;
        Arrays.fill(pixels, (byte) 0);
        Arrays.fill(palette, (byte) 0);
    }

    /** A 6-bit palette level as 8 bits. */
    private static byte level(int v) {
        return (byte) ((v & 0x3F) << 2 | (v & 0x3F) >> 4);
    }

    private void decodePalette(int start, int end) {
        byte[] old = palette.clone();
        int o = start;
        int entry = 0;
        while (entry < 256 && o < end) {
            int t = bytes[o] & 0xFF;
            if ((t & 0x80) != 0) {
                entry += (t & 0x7F) + 1;
                o++;
            } else if ((t & 0x40) != 0) {
                int from = at(bytes, o + 1, -1);
                int count = (t & 0x3F) + 1;
                if (from >= 0) {
                    if (from + count > 256) throw new SmkException("Smacker palette copy out of range");
                    System.arraycopy(old, from * 3, palette, entry * 3, Math.min(count, 256 - entry) * 3);
                }
                entry += count;
                o += 2;
            } else {
                palette[entry * 3] = level(t);
                palette[entry * 3 + 1] = level(at(bytes, o + 1, 0));
                palette[entry * 3 + 2] = level(at(bytes, o + 2, 0));
                entry++;
                o += 3;
            }
        }
    }

    private static float sample8(int v) {
        return (v - 128) / 128f;
    }

    private static float sample16(int v) {
        return (short) v / 32768f;
    }

    /** {@code out} with room for sample {@code i} of {@code n}. Grown as it fills: the size a damaged chunk states can be huge. */
    private static float[] room(float[] out, long i, long n) {
        if (i < out.length) return out;
        if (i >= Integer.MAX_VALUE - 8) throw OpenPhotexException.range("Array buffer allocation failed");
        return Arrays.copyOf(out, (int) Math.min(Math.min(n, Integer.MAX_VALUE - 8), out.length * 2L));
    }

    private float[] decodeAudio(SmkAudioTrack track, int start, int end) {
        if (!track.packed()) {
            boolean wide = track.bits() == 16;
            float[] out = new float[wide ? (end - start) >> 1 : end - start];
            for (int i = 0; i < out.length; i++) {
                out[i] = wide ? sample16(bytes[start + i * 2] & 0xFF | bytes[start + i * 2 + 1] << 8) : sample8(bytes[start + i] & 0xFF);
            }
            return out;
        }
        int unpacked = word(start);
        Bits b = new Bits(bytes, start + 4, end);
        if (b.one() == 0) return new float[0];
        int stereo = b.one();
        int sixteen = b.one();
        if (stereo + 1 != track.channels() || (sixteen != 0 ? 16 : 8) != track.bits()) {
            throw new SmkException("Smacker audio does not match its header");
        }
        int[][] trees = new int[1 << (sixteen + stereo)][];
        for (int i = 0; i < trees.length; i++) {
            b.one();
            trees[i] = SmkTrees.readByteTree(b);
            b.one();
        }
        long n = sixteen != 0 ? unpacked >> 1 : unpacked & 0xFFFFFFFFL;
        if (n < 0) throw OpenPhotexException.range("Invalid typed array length: " + n);
        float[] out = new float[(int) Math.min(n, 1 << 16)];
        int[] pred = new int[2];
        for (int c = stereo; c >= 0; c--) {
            int v = b.read(sixteen != 0 ? 16 : 8);
            pred[c] = sixteen != 0 ? (v & 0xFF) << 8 | v >> 8 : v;
        }
        for (long i = 0; i < n; i++) {
            int c = (int) i & stereo;
            if (i > stereo) {
                pred[c] += sixteen != 0 ? SmkTrees.decode(trees[c * 2], b) | SmkTrees.decode(trees[c * 2 + 1], b) << 8
                        : SmkTrees.decode(trees[c], b);
                pred[c] &= sixteen != 0 ? 0xFFFF : 0xFF;
            }
            out = room(out, i, n);
            out[(int) i] = sixteen != 0 ? sample16(pred[c]) : sample8(pred[c]);
        }
        return out;
    }

    /** The number of blocks a block-type code stands for (its bits 2 to 7). */
    private static int blockRun(int code) {
        int run = code >> 2 & 0x3F;
        return run < 59 ? run + 1 : 128 << (run - 59);
    }

    private void decodeVideo(long start, long end) {
        for (BigTree t : List.of(mmap, mclr, full, type)) t.resetCache();
        Bits b = new Bits(bytes, start, end);
        int width = info.width();
        int bw = width >> 2;
        int blocks = bw * (info.height() >> 2);
        boolean v4 = info.version().equals("SMK4");
        int blk = 0;
        while (blk < blocks) {
            int t = type.code(b);
            int stop = Math.min(blocks, blk + blockRun(t));
            int kind = t & 3;
            if (kind == SKIP) {
                blk = stop;
                continue;
            }
            int mode = kind == FULL && v4 ? (b.one() != 0 ? 1 : b.one() != 0 ? 2 : 0) : 0;
            for (; blk < stop; blk++) {
                int at = blk / bw * 4 * width + blk % bw * 4;
                switch (kind) {
                    case MONO -> monoBlock(b, at, width);
                    case FULL -> fullBlock(b, at, width, mode);
                    default -> {
                        for (int r = 0; r < 4; r++) Arrays.fill(pixels, at + r * width, at + r * width + 4, (byte) (t >> 8));
                    }
                }
            }
        }
    }

    /** Two colours and a bit a pixel. */
    private void monoBlock(Bits b, int at, int width) {
        int clr = mclr.code(b);
        int map = mmap.code(b);
        for (int i = 0; i < 16; i++) pixels[at + (i >> 2) * width + (i & 3)] = (byte) ((map >> i & 1) != 0 ? clr >> 8 : clr);
    }

    /** Sixteen colours; SMK4 also has 2x2 pixels (mode 1) and doubled rows (mode 2). */
    private void fullBlock(Bits b, int at, int width, int mode) {
        int rows = mode == 0 ? 1 : 2;
        for (int r = 0; r < 4; r += rows) {
            int right = full.code(b);
            int left = mode == 1 ? (right & 0xFF) * 0x101 : full.code(b);
            if (mode == 1) right = (right >> 8) * 0x101;
            for (int k = r; k < r + rows; k++) {
                int p = at + k * width;
                pixels[p] = (byte) left;
                pixels[p + 1] = (byte) (left >> 8);
                pixels[p + 2] = (byte) right;
                pixels[p + 3] = (byte) (right >> 8);
            }
        }
    }
}

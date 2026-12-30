package openphotex.texture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/**
 * True-colour art as an 8-bit .RAW and its .ACT, the inverse of {@link RawTextures#decodeRawTexture}. Ports
 * {@code src/texture/encode.ts}. A colour histogram is a map from {@code 0xRRGGBB} to texel count; its insertion order
 * decides ties, so it is a {@link LinkedHashMap}. Colours are {@code int[3]} in 0..255.
 */
public final class TextureEncoder {
    private TextureEncoder() {}

    /** Keeps photographic art from growing a histogram without bound. */
    private static final int MAX_HISTOGRAM = 1 << 18;

    /**
     * A texture and its own palette.
     *
     * @param raw one palette index per texel
     * @param act 768 bytes
     */
    public record EncodedTexture(byte[] raw, byte[] act) {}

    /** {@link #sampleForPalette(LinkedHashMap, byte[], int)} with a budget of 4096 texels. */
    public static LinkedHashMap<Integer, Integer> sampleForPalette(LinkedHashMap<Integer, Integer> histogram, byte[] rgba) {
        return sampleForPalette(histogram, rgba, 4096);
    }

    /**
     * Add up to {@code budget} evenly spaced texels of an RGBA image to {@code histogram} and return it. Texels with
     * alpha under 128 are never drawn, so they are skipped.
     */
    public static LinkedHashMap<Integer, Integer> sampleForPalette(LinkedHashMap<Integer, Integer> histogram, byte[] rgba, int budget) {
        int texels = rgba.length >> 2;
        if (texels == 0) return histogram;
        // A budget of 0 gives an infinite step: the first texel only.
        long step = (long) Math.min(texels, Math.max(1, Math.ceil((double) texels / budget)));
        for (long i = 0; i < texels; i += step) {
            int at = (int) i << 2;
            if ((rgba[at + 3] & 0xFF) < 128) continue;
            int key = rgb(rgba, at);
            if (histogram.size() >= MAX_HISTOGRAM && !histogram.containsKey(key)) continue;
            histogram.merge(key, 1, Integer::sum);
        }
        return histogram;
    }

    private static int rgb(byte[] rgba, int at) {
        return (rgba[at] & 0xFF) << 16 | (rgba[at + 1] & 0xFF) << 8 | rgba[at + 2] & 0xFF;
    }

    /** A median cut box: the colours in {@code [from, to)}, its widest axis and what leaving it whole costs. */
    private record Box(int from, int to, int axis, double cost) {}

    /** The colours of a histogram, reordered in place as boxes are split. */
    private static final class Colours {
        final int[] keys;
        final int[] weights;
        private final int[] sortedKeys;
        private final int[] sortedWeights;

        Colours(Map<Integer, Integer> histogram) {
            keys = histogram.keySet().stream().mapToInt(Integer::intValue).toArray();
            weights = histogram.values().stream().mapToInt(Integer::intValue).toArray();
            sortedKeys = new int[keys.length];
            sortedWeights = new int[keys.length];
        }

        int channel(int i, int axis) {
            return keys[i] >> 16 - 8 * axis & 0xFF;
        }

        long weight(int from, int to) {
            long sum = 0;
            for (int i = from; i < to; i++) sum += weights[i];
            return sum;
        }

        /** Its cost is its population times its longest side cubed. */
        Box box(int from, int to) {
            int axis = 0;
            int spread = -1;
            for (int c = 0; c < 3; c++) {
                int low = 255;
                int high = 0;
                for (int i = from; i < to; i++) {
                    low = Math.min(low, channel(i, c));
                    high = Math.max(high, channel(i, c));
                }
                if (high - low > spread) {
                    spread = high - low;
                    axis = c;
                }
            }
            double side = Math.max(1, spread);
            return new Box(from, to, axis, weight(from, to) * (side * side * side));
        }

        /** A stable counting sort of a box along its axis. */
        void sort(Box box) {
            int[] next = new int[257];
            for (int i = box.from; i < box.to; i++) next[channel(i, box.axis) + 1]++;
            for (int v = 0; v < 256; v++) next[v + 1] += next[v];
            for (int i = box.from; i < box.to; i++) {
                int to = next[channel(i, box.axis)]++;
                sortedKeys[to] = keys[i];
                sortedWeights[to] = weights[i];
            }
            System.arraycopy(sortedKeys, 0, keys, box.from, box.to - box.from);
            System.arraycopy(sortedWeights, 0, weights, box.from, box.to - box.from);
        }

        int[] mean(Box box) {
            long weight = weight(box.from, box.to);
            int[] out = new int[3];
            for (int c = 0; c < 3; c++) {
                double sum = 0;
                for (int i = box.from; i < box.to; i++) sum += (double) channel(i, c) * weights[i];
                out[c] = (int) Js.round(sum / (weight == 0 ? 1 : weight));
            }
            return out;
        }
    }

    /**
     * Median cut: split the costliest box at the weighted median of its widest axis until there are {@code count}. Each
     * box becomes its population-weighted mean. Fewer colours come back when the art has fewer; an empty histogram gives
     * {@link #colourCube}.
     */
    public static int[][] medianCutPalette(Map<Integer, Integer> histogram, int count) {
        if (histogram.isEmpty()) return colourCube();
        Colours colours = new Colours(histogram);
        List<Box> boxes = new ArrayList<>(List.of(colours.box(0, histogram.size())));
        while (boxes.size() < count) {
            boxes.sort((a, b) -> Double.compare(b.cost, a.cost));
            Box box = boxes.get(0);
            if (box.to - box.from < 2) break;
            boxes.remove(0);
            colours.sort(box);
            long total = colours.weight(box.from, box.to);
            long seen = 0;
            int cut = box.from + 1;
            for (int i = box.from; i < box.to - 1; i++) {
                seen += colours.weights[i];
                if (seen * 2 >= total) {
                    cut = i + 1;
                    break;
                }
            }
            boxes.add(colours.box(box.from, cut));
            boxes.add(colours.box(cut, box.to));
        }
        return boxes.stream().map(colours::mean).toArray(int[][]::new);
    }

    /** The 6x6x6 colour cube and a 4-step grey ramp: the palette for art with no colours to fit. */
    public static int[][] colourCube() {
        int[][] out = new int[220][];
        int n = 0;
        for (int r = 0; r < 6; r++) {
            for (int g = 0; g < 6; g++) {
                for (int b = 0; b < 6; b++) out[n++] = new int[] {r * 51, g * 51, b * 51};
            }
        }
        for (int i = 0; i < 4; i++) out[n++] = new int[] {i * 85, i * 85, i * 85};
        return out;
    }

    /**
     * An RGBA image as a square .RAW with its own 256-colour .ACT. Legacy art keys transparency on black, so an image
     * with any alpha under 128 gives index 0 to it, left black.
     *
     * @throws OpenPhotexException ({@code RangeError}) when the image is not square
     */
    public static EncodedTexture encodeRawTexture(byte[] rgba, int width, int height) {
        if (width != height) throw OpenPhotexException.range("Legacy RAW art must be square, got " + width + "x" + height);
        int first = hasAlpha(rgba, rgba.length) ? 1 : 0;
        int[][] palette = medianCutPalette(sampleForPalette(new LinkedHashMap<>(), rgba, width * height), 256 - first);
        byte[] act = new byte[768];
        for (int i = 0; i < palette.length; i++) {
            for (int c = 0; c < 3; c++) act[(first + i) * 3 + c] = (byte) palette[i][c];
        }
        return new EncodedTexture(indices(rgba, width * height, palette, first), act);
    }

    /**
     * An RGBA image mapped onto an existing .ACT by squared RGB distance. Texels with alpha under 128 take index 0, which
     * no opaque texel then gets; an image without any may use all 256 entries.
     *
     * @return one palette index per texel
     * @throws OpenPhotexException ({@code RangeError}) when {@code act} is under 768 bytes or {@code rgba} is too short
     */
    public static byte[] quantizeToPalette(byte[] rgba, int width, int height, byte[] act) {
        if (act.length < 768) throw OpenPhotexException.range("A palette is 768 bytes, got " + act.length);
        long needed = (long) width * height * 4;
        if (rgba.length < needed) {
            throw OpenPhotexException.range(width + "x" + height + " RGBA needs " + needed + " bytes, got " + rgba.length);
        }
        int first = hasAlpha(rgba, (int) needed) ? 1 : 0;
        int[][] palette = new int[256 - first][];
        for (int i = 0; i < palette.length; i++) {
            int at = (first + i) * 3;
            palette[i] = new int[] {act[at] & 0xFF, act[at + 1] & 0xFF, act[at + 2] & 0xFF};
        }
        return indices(rgba, width * height, palette, first);
    }

    /** Each texel's nearest colour, plus {@code first}. When {@code first} is 1, index 0 is for transparent texels. */
    private static byte[] indices(byte[] rgba, int texels, int[][] palette, int first) {
        byte[] raw = new byte[texels];
        Map<Integer, Integer> memo = new HashMap<>();
        for (int i = 0; i < texels; i++) {
            int at = i << 2;
            if (at + 2 >= rgba.length) {
                raw[i] = (byte) first; // No such texel: no colour is nearer than another.
            } else if (first == 0 || at + 3 >= rgba.length || (rgba[at + 3] & 0xFF) >= 128) {
                raw[i] = (byte) (first + memo.computeIfAbsent(rgb(rgba, at), key -> nearest(palette, key)));
            }
        }
        return raw;
    }

    private static int nearest(int[][] palette, int key) {
        int best = 0;
        int distance = Integer.MAX_VALUE;
        for (int index = 0; index < palette.length; index++) {
            int dr = palette[index][0] - (key >> 16);
            int dg = palette[index][1] - (key >> 8 & 0xFF);
            int db = palette[index][2] - (key & 0xFF);
            int candidate = dr * dr + dg * dg + db * db;
            if (candidate < distance) {
                distance = candidate;
                best = index;
            }
        }
        return best;
    }

    private static boolean hasAlpha(byte[] rgba, int length) {
        for (int at = 3; at < length; at += 4) {
            if ((rgba[at] & 0xFF) < 128) return true;
        }
        return false;
    }
}

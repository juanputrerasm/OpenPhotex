package openphotex.video;

import static openphotex.internal.Bytes.at;

import java.util.Arrays;

/** The bit stream and Huffman trees of a Smacker film. */
final class SmkTrees {
    private SmkTrees() {}

    /** A node in a tree array (the sign bit): the other bits hold the size of its left (0) branch. */
    private static final int NODE = 0x80000000;

    /** Least-significant-bit-first reader of {@code data[start, end)}. */
    static final class Bits {
        private final byte[] data;
        private final long end;
        private long bit;

        Bits(byte[] data, long start, long end) {
            this.data = data;
            this.end = end * 8;
            this.bit = start * 8;
        }

        int one() {
            if (bit >= end) throw new SmkException("Smacker bit stream ran out");
            int v = at(data, bit >> 3, 0) >> (bit & 7) & 1;
            bit++;
            return v;
        }

        int read(int n) {
            int v = 0;
            for (int i = 0; i < n; i++) v |= one() << i;
            return v;
        }
    }

    /** A tree while it is read: leaves hold their value, nodes {@code NODE | left size}. */
    private abstract static class Builder {
        final Bits b;
        int[] out = new int[64];
        int size;

        Builder(Bits b) {
            this.b = b;
        }

        abstract int leaf();

        void push(int v) {
            if (size == out.length) out = Arrays.copyOf(out, size * 2);
            out[size++] = v;
        }

        int walk(int depth, int maxDepth) {
            if (depth > maxDepth) throw new SmkException("Smacker tree too deep");
            if (b.one() == 0) {
                push(leaf());
                return 1;
            }
            int at = size;
            push(0);
            int left = walk(depth + 1, maxDepth);
            out[at] = NODE | left;
            return 1 + left + walk(depth + 1, maxDepth);
        }
    }

    /** An 8-bit tree. A lone leaf takes no bits to decode. */
    static int[] readByteTree(Bits b) {
        Builder tree = new Builder(b) {
            @Override
            int leaf() {
                return b.read(8);
            }
        };
        tree.walk(0, 32);
        return Arrays.copyOf(tree.out, tree.size);
    }

    static int decode(int[] tree, Bits b) {
        int i = 0;
        while (tree[i] < 0) {
            if (b.one() != 0) i += tree[i] & ~NODE;
            i++;
        }
        return tree[i];
    }

    /** A 16-bit tree with its three-entry cache: escape leaves stand for the last three values decoded. */
    static final class BigTree {
        private final int[] values;
        /** The leaf indexes holding the cache, most recent first. */
        private final int[] last;

        private BigTree(int[] values, int[] last) {
            this.values = values;
            this.last = last;
        }

        static BigTree read(Bits b) {
            if (b.one() == 0) return new BigTree(new int[4], new int[] {1, 2, 3});
            int[][] halves = {{0}, {0}};
            for (int i = 0; i < 2; i++) {
                if (b.one() == 0) continue;
                halves[i] = readByteTree(b);
                b.one(); // closing bit
            }
            int[] escapes = {b.read(16), b.read(16), b.read(16)};
            int[] last = {-1, -1, -1};
            Builder tree = new Builder(b) {
                @Override
                int leaf() {
                    int v = decode(halves[0], b) | decode(halves[1], b) << 8;
                    // A leaf with an escape value holds a cache entry (the last such leaf, when there are more).
                    for (int e = 0; e < 3; e++) {
                        if (escapes[e] == v) {
                            last[e] = size;
                            return 0;
                        }
                    }
                    return v;
                }
            };
            tree.walk(0, 64);
            b.one(); // closing bit
            for (int k = 0; k < 3; k++) {
                if (last[k] == -1) {
                    last[k] = tree.size;
                    tree.push(0);
                }
            }
            return new BigTree(Arrays.copyOf(tree.out, tree.size), last);
        }

        int code(Bits b) {
            int v = decode(values, b);
            if (v != values[last[0]]) {
                values[last[2]] = values[last[1]];
                values[last[1]] = values[last[0]];
                values[last[0]] = v;
            }
            return v;
        }

        void resetCache() {
            for (int k : last) values[k] = 0;
        }
    }
}

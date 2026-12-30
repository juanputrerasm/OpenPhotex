package openphotex.terrain;

import openphotex.OpenPhotexException;

/**
 * The Community Patch 4 smooth-terrain spline: an N x N 16-bit height map (32 ft spacing) expanded into 4N x 4N (8 ft).
 * Ports {@code src/terrain/spline.ts}, itself the engine's {@code terrainspline.c}, bit for bit.
 *
 * <p>A segment is a monotone cubic Hermite curve sampled at t = 1/4, 2/4 and 3/4. A point's tangent is the harmonic mean
 * of its two secants, {@code n / q} with {@code n = 2 dl dr} and {@code q = dl + dr}, and zero at a crest, valley or flat.
 */
public final class TerrainSpline {
    private TerrainSpline() {}

    /** The spline version this port implements (terrainspline.h). */
    public static final int TERRAIN_SPLINE_VERSION = 2;
    public static final int TERRAIN_COARSE = 256;
    public static final int TERRAIN_FINE = 1024;

    /** Weights over 64 of p1, n1/q1, p2 and n2/q2 at t = k/4. */
    private static final int[] BA = {0, 54, 32, 10};
    private static final int[] BB = {0, 9, 8, 3};
    private static final int[] BC = {0, 10, 32, 54};
    private static final int[] BD = {0, -3, -8, -9};

    private static int clamp16(long v) {
        return (int) Math.max(0, Math.min(65535, v));
    }

    /**
     * One Hermite segment from {@code p1} to {@code p2} at t = {@code k} / 4 (k = 1..3), with {@code p0} and {@code p3} its
     * neighbours, clamped to 0..65535. Any other k gives p1, clamped. Exact for heights within +/-131072; beyond, the
     * 64-bit integers can overflow.
     */
    public static int terrainSplineSeg(int p0, int p1, int p2, int p3, int k) {
        if (k < 1 || k > 3) return clamp16(p1);
        int[] out = new int[4];
        fillSegment(p0, p1, p2, p3, out, 0, 1);
        return out[k];
    }

    /** Fill {@code out[o + step]}, {@code out[o + 2 step]} and {@code out[o + 3 step]} with the samples of p1 -> p2. */
    private static void fillSegment(int p0, int p1, int p2, int p3, int[] out, int o, int step) {
        long d0 = (long) p1 - p0;
        long d1 = (long) p2 - p1;
        long d2 = (long) p3 - p2;
        long n1 = 0;
        long q1 = 1;
        long n2 = 0;
        long q2 = 1;
        if (d0 * d1 > 0) {
            q1 = Math.abs(d0 + d1);
            n1 = 2 * d0 * d1 * Long.signum(d1);
        }
        if (d1 * d2 > 0) {
            q2 = Math.abs(d1 + d2);
            n2 = 2 * d1 * d2 * Long.signum(d1);
        }
        long den = 64 * q1 * q2;
        for (int k = 1; k <= 3; k++) {
            long n = ((long) BA[k] * p1 + (long) BC[k] * p2) * q1 * q2 + BB[k] * n1 * q2 + BD[k] * n2 * q1;
            out[o + k * step] = clamp16(Math.floorDiv(2 * n + den, 2 * den));
        }
    }

    /** {@link #terrainSplineExpand(int[], int)} of a 256 x 256 map. */
    public static int[] terrainSplineExpand(int[] coarse) {
        return terrainSplineExpand(coarse, TERRAIN_COARSE);
    }

    /**
     * Expand a {@code size x size} height map (rows along Z, unsigned 16-bit values) into the smooth grid of four times the
     * side: {@code fine[4z * 4 size + 4x]} equals {@code coarse[z * size + x]}. Indices wrap, as the world does.
     *
     * @param size a power of two, at least 4
     * @throws OpenPhotexException ({@code RangeError}) for another size or a map that does not have it
     */
    public static int[] terrainSplineExpand(int[] coarse, int size) {
        if (size < 4 || (size & size - 1) != 0) {
            throw OpenPhotexException.range("terrainSplineExpand: size " + size + " is not a power of two");
        }
        if (coarse.length != (long) size * size) {
            throw OpenPhotexException.range("terrainSplineExpand: expected " + (long) size * size + " heights, got " + coarse.length);
        }
        int side = 4 * size;
        int m = size - 1;
        int[] fine = new int[side * side];
        // Along X on the coarse rows, then along Z on every column, which reads only those rows.
        for (int z = 0; z < size; z++) {
            int from = z * size;
            for (int x = 0; x < size; x++) {
                int o = 4 * z * side + 4 * x;
                int p1 = coarse[from + x];
                fine[o] = p1;
                fillSegment(coarse[from + (x - 1 & m)], p1, coarse[from + (x + 1 & m)], coarse[from + (x + 2 & m)], fine, o, 1);
            }
        }
        int row = 4 * side;
        for (int z = 0; z < size; z++) {
            int r0 = (z - 1 & m) * row;
            int r1 = z * row;
            int r2 = (z + 1 & m) * row;
            int r3 = (z + 2 & m) * row;
            for (int x = 0; x < side; x++) fillSegment(fine[r0 + x], fine[r1 + x], fine[r2 + x], fine[r3 + x], fine, r1 + x, side);
        }
        return fine;
    }
}

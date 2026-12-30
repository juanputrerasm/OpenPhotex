package openphotex.tv;

import java.util.ArrayList;
import java.util.List;

/**
 * Tunnel geometry (.TNL) of Terminal Velocity and Fury3: a segment count, then 13 + N lines per segment of N sides.
 * Ports {@code src/tv/tnl.ts}, which gives the lines and the engine's addresses.
 */
public final class TvTnl {
    private TvTnl() {}

    /** The longest tunnel the engine accepts. */
    public static final int TUNNEL_MAX_SEGMENTS = 90;
    /** Segment length along the tube, in the file's units: one terrain cell. */
    public static final int TUNNEL_SEGMENT_LENGTH = 0x1000;
    /** World units per .TNL coordinate unit. */
    public static final int TUNNEL_UNIT = 256;

    /** One ring of a segment: start and end angle (65536 per turn) and radii (file units). */
    public record TunnelRing(double startAngle, double endAngle, double radiusX, double radiusY) {}

    /**
     * One segment as stored.
     *
     * @param centreA {@code [x, y]} of the ring at its start, file units
     * @param centreB the same at its end
     * @param open sides left out of the ring; 0 is a closed tube
     * @param type its behaviour, 0 plain, 2 a door
     * @param timer door countdown, 65535 when unused
     * @param sideTextures an index into the level's tunnel textures per side
     * @param unknown five fields the builder does not use, in file order
     */
    public record TunnelSegment(
            int index, double[] centreA, double[] centreB, int sides, TunnelRing ringA, TunnelRing ringB, double open, double type,
            double timer, double textureList, double[] sideTextures, double[] unknown) {}

    /** @param complete whether the file ended exactly after the last declared segment */
    public record TvTunnel(List<TunnelSegment> segments, boolean complete) {}

    /** Face {@code a} to {@code b}, vertices of both rings. */
    public record TunnelFace(int a, int b, double texture) {}

    /** A segment's two rings of {@code sides} vertices {@code [x, y, z]} and its faces, in file units. */
    public record TunnelSegmentGeometry(double[][] ringA, double[][] ringB, List<TunnelFace> faces) {}

    /** The line's integers, or null when it has fewer than {@code min} or anything else. */
    private static double[] ints(List<String> lines, int i, int min) {
        if (i >= lines.size()) return null;
        double[] values = TvText.ints(lines.get(i));
        return values.length >= min && TvText.allFinite(values) ? values : null;
    }

    /** The first value of each of {@code count} lines, or null when one has none. */
    private static double[] column(List<String> lines, int from, int count) {
        double[] out = new double[count];
        for (int k = 0; k < count; k++) {
            double[] v = ints(lines, from + k, 1);
            if (v == null) return null;
            out[k] = v[0];
        }
        return out;
    }

    /**
     * Parse a .TNL. A file that ends early keeps the segments read so far.
     *
     * @return null when the segment count is missing or out of range
     */
    public static TvTunnel parseTvTunnel(byte[] bytes) {
        if (bytes == null) return null;
        List<String> lines = TvCoords.toDataLines(bytes).stream().filter(line -> !line.isEmpty()).toList();
        double[] count = ints(lines, 0, 1);
        if (count == null || count[0] < 0 || count[0] > TUNNEL_MAX_SEGMENTS) return null;

        List<TunnelSegment> segments = new ArrayList<>();
        int i = 1;
        for (int n = 0; n < count[0]; n++) {
            double[] head = ints(lines, i, 5);
            double[] angleA = ints(lines, i + 1, 2);
            double[] radiusA = ints(lines, i + 2, 2);
            double[] angleB = ints(lines, i + 3, 2);
            double[] radiusB = ints(lines, i + 4, 2);
            double[] singles = column(lines, i + 5, 5);
            if (head == null || angleA == null || radiusA == null || angleB == null || radiusB == null || singles == null) break;
            if (head[4] < 1 || head[4] > 64) break;
            int sides = (int) head[4];
            double[] textures = column(lines, i + 10, sides);
            double[] tail = column(lines, i + 10 + sides, 3);
            if (textures == null || tail == null) break;
            segments.add(new TunnelSegment(n, new double[] {head[0], head[1]}, new double[] {head[2], head[3]}, sides,
                    new TunnelRing(angleA[0], angleA[1], radiusA[0], radiusA[1]), new TunnelRing(angleB[0], angleB[1], radiusB[0], radiusB[1]),
                    singles[2], singles[3], singles[0], singles[4], textures,
                    new double[] {angleA.length > 2 ? angleA[2] : 0, singles[1], tail[0], tail[1], tail[2]}));
            i += 13 + sides;
        }
        return new TvTunnel(segments, segments.size() == count[0] && i == lines.size());
    }

    /**
     * What the engine's tunnel builder makes of a segment: rings of {@code sides - open} vertices on their ellipses, the
     * remaining ones on ring A's centre so that the faces reaching them close the cut. The tube runs along +z, one
     * {@link #TUNNEL_SEGMENT_LENGTH} per index.
     */
    public static TunnelSegmentGeometry tunnelSegmentGeometry(TunnelSegment segment) {
        double z = (double) segment.index() * TUNNEL_SEGMENT_LENGTH;
        int sides = segment.sides();
        List<TunnelFace> faces = new ArrayList<>();
        for (int k = 0; k < sides; k++) {
            faces.add(new TunnelFace(k, (k + 1) % sides, k < segment.sideTextures().length ? segment.sideTextures()[k] : 0));
        }
        return new TunnelSegmentGeometry(ring(segment, segment.ringA(), segment.centreA(), z),
                ring(segment, segment.ringB(), segment.centreB(), z + TUNNEL_SEGMENT_LENGTH), faces);
    }

    private static double[][] ring(TunnelSegment segment, TunnelRing r, double[] centre, double z) {
        double count = Math.max(1, segment.sides() - Math.max(0, segment.open()));
        double quotient = (r.endAngle() - r.startAngle()) / count;
        // The builder adds up the truncated quotient.
        double step = quotient < 0 ? Math.ceil(quotient) : Math.floor(quotient);
        double[][] out = new double[segment.sides()][];
        for (int k = 0; k < out.length; k++) {
            if (k < count) {
                double t = (r.startAngle() + k * step) / 65536 * 2 * Math.PI;
                out[k] = new double[] {centre[0] + Math.cos(t) * r.radiusX(), centre[1] + Math.sin(t) * r.radiusY(), z};
            } else {
                out[k] = new double[] {segment.centreA()[0], segment.centreA()[1], z};
            }
        }
        return out;
    }
}

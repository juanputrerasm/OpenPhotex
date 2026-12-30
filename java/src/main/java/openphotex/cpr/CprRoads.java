package openphotex.cpr;

import java.util.ArrayList;
import java.util.List;
import openphotex.cpr.CprTrack.CprTrackSurface;
import openphotex.cpr.CprTrack.CprWallLayer;

/**
 * The road a .TRK describes as geometry: the quads and wall panels to draw and drive on, and its centreline. Ports
 * {@code src/cpr/road.ts}. Positions are the file's own, {@code [x, altitude, along]} in feet.
 */
public final class CprRoads {
    private CprRoads() {}

    /** Height of one wall panel, feet (CART.EXE 0x44a1a0). */
    public static final int CPR_WALL_PART_HEIGHT_FT = 4;

    /** Feet of track one road texture tile covers along the stretch. */
    private static final double ROAD_TILE_FT = 128;
    /** A section's u values when its record writes none: the texture once across, two pixels in from each edge. */
    private static final double DEFAULT_U_INNER = 262144;
    private static final double DEFAULT_U_OUTER = 16384000;

    /**
     * One section of one stretch.
     *
     * @param segment the record that owns the stretch
     * @param corners this record's point {@code slot}, the next record's, the next record's {@code slot + 1}, this record's
     * @param texture index into the .TTX
     * @param uvs per corner, v down the texture as stored
     */
    public record CprRoadQuad(int segment, int slot, double[][] corners, int texture, double[][] uvs) {}

    /**
     * One panel of a wall.
     *
     * @param baseFt feet above the wall's foot
     * @param fence whether it is the catch fence, whose texture is not in the .TTX ({@code texture} is then -1)
     * @param vTop top of its strip of the texture
     */
    public record CprRoadWallPanel(double baseFt, double topFt, boolean fence, int texture, double vTop, double vBottom) {}

    /**
     * A wall along one stretch.
     *
     * @param solid whether a car meets it: every wall but a tree
     * @param from its foot at this record's point
     * @param to its foot at the next record's
     * @param uRepeat how often a texture repeats along it
     * @param facing 1 when the track lies towards increasing cross section offset, else -1
     */
    public record CprRoadWall(
            int segment, int point, int wallType, boolean solid, double[] from, double[] to, double heightFt, double uRepeat, int facing,
            List<CprRoadWallPanel> panels) {}

    public record CprRoad(List<CprRoadQuad> quads, List<CprRoadWall> walls) {}

    /**
     * A point of the centreline.
     *
     * @param left how far the road reaches to its left, feet, positive as is {@code right}
     */
    public record CprLinePoint(double[] pos, double left, double right) {}

    private static double at(double[] a, int i, double otherwise) {
        return i < a.length ? a[i] : otherwise;
    }

    private static double[] at(double[][] a, int i) {
        return i < a.length ? a[i] : new double[0];
    }

    /** The first three coordinates, 0 for those missing. */
    private static double[] point(double[] p) {
        return new double[] {at(p, 0, 0), at(p, 1, 0), at(p, 2, 0)};
    }

    /** The road with every texture reference taken as it stands. */
    public static CprRoad buildCprRoad(List<CprTrackSurface> surfaces) {
        return buildCprRoad(surfaces, Integer.MAX_VALUE);
    }

    /** @param textureCount the .TTX's length: a reference outside it reads as texture 0 */
    public static CprRoad buildCprRoad(List<CprTrackSurface> surfaces, int textureCount) {
        List<CprRoadQuad> quads = new ArrayList<>();
        List<CprRoadWall> walls = new ArrayList<>();
        for (int[] pair : CprTrack.cprSegmentPairs(surfaces)) {
            CprTrackSurface a = surfaces.get(pair[0]);
            CprTrackSurface b = surfaces.get(pair[1]);
            int pointCount = Math.min(a.points().length, b.points().length);
            if (pointCount < 2) continue;
            CprTrack.CprSlotRange visible = CprTrack.cprVisibleSlots(a);
            for (int slot = Math.max(0, visible.first()); slot <= Math.min(pointCount - 2, visible.last()); slot++) {
                if (CprTrack.isDegenerateSlot(a, slot) && CprTrack.isDegenerateSlot(b, slot)) continue;
                quads.add(quad(pair[0], slot, a, b, textureCount));
            }
            for (int point = 0; point < pointCount; point++) {
                double wallType = at(a.wallTypes(), point, 0);
                List<CprWallLayer> layers = CprTrack.wallLayers(wallType);
                if (layers != null) walls.add(wall(pair[0], point, (int) wallType, layers, a, b, textureCount));
            }
        }
        return new CprRoad(quads, walls);
    }

    private static int texture(double reference, int textureCount) {
        int index = CprTrack.cprTextureIndex(reference);
        return index < textureCount ? index : 0;
    }

    private static CprRoadQuad quad(int segment, int slot, CprTrackSurface a, CprTrackSurface b, int textureCount) {
        double[] coords = at(a.textureCoordinates(), slot);
        double[] p0 = point(a.points()[slot]);
        double[] p1 = point(b.points()[slot]);
        double v = 1 - Math.max(1, Math.hypot(p1[0] - p0[0], p1[2] - p0[2]) / ROAD_TILE_FT);
        double[][] uvs = {
            {CprTrack.cprTextureU(at(coords, 1, DEFAULT_U_INNER)), 1}, {CprTrack.cprTextureU(at(coords, 3, DEFAULT_U_INNER)), v},
            {CprTrack.cprTextureU(at(coords, 4, DEFAULT_U_OUTER)), v}, {CprTrack.cprTextureU(at(coords, 2, DEFAULT_U_OUTER)), 1},
        };
        return new CprRoadQuad(segment, slot, new double[][] {p0, p1, point(b.points()[slot + 1]), point(a.points()[slot + 1])},
                texture(at(coords, 0, at(a.textureIndexes(), slot, 0)), textureCount), uvs);
    }

    private static CprRoadWall wall(
            int segment, int point, int wallType, List<CprWallLayer> layers, CprTrackSurface a, CprTrackSurface b, int textureCount) {
        double[] parts = at(a.wallTextures(), point);
        List<CprRoadWallPanel> panels = new ArrayList<>();
        double base = 0;
        for (CprWallLayer layer : layers) {
            double top = base + layer.units() * CPR_WALL_PART_HEIGHT_FT;
            if (layer.fence()) {
                panels.add(new CprRoadWallPanel(base, top, true, -1, 0, 1));
            } else {
                double reference = at(parts, layer.part(), at(parts, 0, 0));
                // The game draws rows 1 to 63 of a strip's 64, so the next strip never bleeds in (CART.EXE 0x448a80).
                int row = CprTrack.cprTextureSlice(reference) * 64;
                panels.add(new CprRoadWallPanel(base, top, false, texture(reference, textureCount), (row + 1) / 256.0, (row + 63) / 256.0));
            }
            base = top;
        }
        return new CprRoadWall(segment, point, wallType, wallType != CprTrack.CPR_TREE_WALL, point(a.points()[point]), point(b.points()[point]),
                base, 1, point < CprTrack.CPR_CROSS_SECTION_MIDPOINT ? 1 : -1, panels);
    }

    /**
     * The place at lateral offset 0 on each cross section, in the file's order, with how far the run of road and curb
     * sections holding it reaches either way. Records without such a place are skipped.
     */
    public static List<CprLinePoint> cprCentreline(List<CprTrackSurface> surfaces) {
        List<CprLinePoint> out = new ArrayList<>();
        for (CprTrackSurface s : surfaces) {
            double[] offs = s.pointOffsets();
            int n = Math.min(s.points().length, offs.length);
            int at = 0;
            while (at + 1 < n && !holdsCentre(offs, at)) at++;
            if (at + 1 >= n) continue;
            double t = offs[at + 1] == offs[at] ? 0 : -offs[at] / (offs[at + 1] - offs[at]);
            double[] p = point(s.points()[at]);
            double[] q = point(s.points()[at + 1]);
            double[] pos = {p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t, p[2] + (q[2] - p[2]) * t};

            int slots = Math.min(s.segmentTypes().length, n - 1);
            int centre = 0;
            while (centre < slots && !(holdsCentre(offs, centre) && isRoad(s, centre))) centre++;
            double left = 0;
            double right = 0;
            if (centre < slots) {
                for (int k = centre; k >= 0 && isRoad(s, k); k--) left = Math.max(left, -Math.min(offs[k], offs[k + 1]));
                for (int k = centre; k < slots && isRoad(s, k); k++) right = Math.max(right, Math.max(offs[k], offs[k + 1]));
            }
            out.add(new CprLinePoint(pos, left, right));
        }
        return out;
    }

    private static boolean holdsCentre(double[] offsets, int slot) {
        return offsets[slot] <= 0 && offsets[slot + 1] >= 0;
    }

    /** Road, curb, or a section of no width, which does not break the run. */
    private static boolean isRoad(CprTrackSurface s, int slot) {
        double type = s.segmentTypes()[slot];
        return type == CprTrack.CPR_SLOT_ROAD || type == CprTrack.CPR_SLOT_CURB || Math.abs(s.pointOffsets()[slot + 1] - s.pointOffsets()[slot]) < 0.5;
    }
}

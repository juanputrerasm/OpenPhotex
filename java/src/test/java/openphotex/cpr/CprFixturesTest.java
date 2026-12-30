package openphotex.cpr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import openphotex.cpr.CprTrack.CprCheckpointRole;
import openphotex.cpr.CprTrack.CprTrackSurface;
import openphotex.cpr.CprTrack.CprTrk;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** {@link CprTrack} and {@link CprRoads} against the groups "cpr-track" and "tv-extra". */
class CprFixturesTest {
    private static Map<String, Object> describe(List<CprTrackSurface> s, int lanes) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("closed", CprTrack.cprTrackIsClosed(s));
        out.put("pairs", CprTrack.cprSegmentPairs(s));
        out.put("visible", s.stream().map(CprTrack::cprVisibleSlots).toList());
        out.put("degenerate", s.stream().map(x -> IntStream.range(0, lanes).mapToObj(lane -> CprTrack.isDegenerateSlot(x, lane)).toList()).toList());
        out.put("centreline", CprRoads.cprCentreline(s));
        return out;
    }

    private static Object trkRun(byte[] bytes) {
        CprTrk trk = CprTrack.parseCprTrk(bytes);
        Map<String, Object> out = trk == null ? new LinkedHashMap<>() : describe(trk.surfaces(), 19);
        out.put("trk", trk);
        if (trk != null) {
            out.put("road", CprRoads.buildCprRoad(trk.surfaces()));
            out.put("roadCapped", CprRoads.buildCprRoad(trk.surfaces(), 5));
        }
        return out;
    }

    @Test
    void trk() {
        Fixtures.synthetic("cpr-track", "trk", f -> trkRun(f.bytes()));
        Fixtures.synthetic("tv-extra", "trk", f -> CprTrack.parseCprTrk(f.bytes()));
    }

    @Test
    void trkGames() {
        Fixtures.games("cpr-trk", f -> trkRun(f.bytes()));
    }

    @Test
    void ttx() {
        Fixtures.synthetic("cpr-track", "ttx", f -> CprTrack.parseCprTtx(f.bytes()));
        Fixtures.synthetic("tv-extra", "ttx", f -> CprTrack.parseCprTtx(f.bytes()));
        Fixtures.games("cpr-ttx", f -> CprTrack.parseCprTtx(f.bytes()));
    }

    private static List<Object> role(int sequence, int count) {
        CprCheckpointRole role = CprTrack.cprCheckpointRole(sequence, count);
        return List.of(role, CprTrack.isCprPitCheckpoint(role));
    }

    @Test
    void rolesAndTextureReferences() {
        Fixtures.synthetic("cpr-track", "roles", f -> List.of(role(0, 7), role(3, 7), role(5, 7), role(0, 3)));
        Fixtures.synthetic("tv-extra", "roles", f -> IntStream.of(2, 3, 4, 7)
                .mapToObj(count -> IntStream.of(-1, 0, 1, 2, 3, 4, 6).mapToObj(i -> role(i, count)).toList()).toList());
        Fixtures.synthetic("cpr-track", "texref", f -> DoubleStream.of(0, 4103, 12295, -1, 65535, 1.9e10)
                .mapToObj(v -> List.of(CprTrack.cprTextureIndex(v), CprTrack.cprTextureSlice(v), CprTrack.cprTextureU(v))).toList());
        assertFalse(CprTrack.isCprPitCheckpoint(null));
    }

    @Test
    void tables() {
        Fixtures.synthetic("tv-extra", "cpr-tables", f -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("points", CprTrack.CPR_POINT_NAMES);
            out.put("slots", CprTrack.CPR_SLOT_NAMES);
            out.put("slotValues", List.of(CprTrack.CPR_SLOT_OFF_TRACK, CprTrack.CPR_SLOT_CURB, CprTrack.CPR_SLOT_ROAD));
            out.put("midpoint", CprTrack.CPR_CROSS_SECTION_MIDPOINT);
            out.put("surfaces", CprTrack.CPR_SURFACE_TYPES);
            out.put("walls", CprTrack.CPR_WALL_TYPE_NAMES);
            out.put("indexMask", CprTrack.CPR_TEXTURE_INDEX_MASK);
            out.put("slices", CprTrack.CPR_TEXTURE_SLICE_COUNT);
            out.put("treeWall", CprTrack.CPR_TREE_WALL);
            out.put("layers", CprTrack.CPR_WALL_LAYERS);
            out.put("fences", CprTrack.CPR_CATCH_FENCE_NAMES);
            out.put("courses", CprTrack.CPR_COURSE_PURPOSES);
            out.put("roles", CprTrack.CPR_CHECKPOINT_ROLES);
            out.put("panelFt", CprRoads.CPR_WALL_PART_HEIGHT_FT);
            return out;
        });
    }

    private static double[][] rows(Object list) {
        return ((List<?>) list).stream().map(Fixtures::doubles).toArray(double[][]::new);
    }

    private static CprTrackSurface surface(Object json) {
        Map<?, ?> o = (Map<?, ?>) json;
        double[] n = Stream.of("curveFlag", "altitude", "grade", "interpolatedGrade", "width", "interpolatedWidth")
                .mapToDouble(k -> Fixtures.number(o.get(k))).toArray();
        return new CprTrackSurface(n[0], Fixtures.doubles(o.get("anchor")), Fixtures.doubles(o.get("segmentTypes")), rows(o.get("points")),
                Fixtures.doubles(o.get("textureIndexes")), rows(o.get("textureCoordinates")), Fixtures.doubles(o.get("wallTypes")),
                rows(o.get("wallTextures")), Fixtures.doubles(o.get("normal")), Fixtures.doubles(o.get("pointOffsets")), n[1], n[2], n[3], n[4],
                n[5], Fixtures.doubles(o.get("heightOffsets")));
    }

    @Test
    void road() {
        Fixtures.synthetic("tv-extra", "road", f -> {
            List<CprTrackSurface> s = f.list("surfaces").stream().map(CprFixturesTest::surface).toList();
            Integer count = f.integer("textureCount");
            Map<String, Object> out = describe(s, 21);
            out.put("road", count == null ? CprRoads.buildCprRoad(s) : CprRoads.buildCprRoad(s, count));
            return out;
        });
        assertFalse(CprTrack.cprTrackIsClosed(null));
        assertEquals(new CprTrack.CprSlotRange(0, -2), CprTrack.cprVisibleSlots(null));
    }
}

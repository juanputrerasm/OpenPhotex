package openphotex.truck;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.pod.PodArchive;
import openphotex.pod.PodEntry;
import openphotex.pod.PodFormat;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.truck.TruckCommon.Vec3;
import org.junit.jupiter.api.Test;

class TruckFixturesTest {
    private static final List<String> TEXTS = List.of("trk-edge", "car-edge", "trk-mtm1", "empty", "trk-tr2", "trk-tr2-flags", "trk-flags");

    private static void check(String suffix, String game, Fixtures.Port port) {
        for (String name : TEXTS) Fixtures.synthetic("media", name + suffix, port);
        Fixtures.games(game, port);
    }

    private static List<String> lines(Fixture f) {
        return TruckCommon.truckManifestLines(f.bytes());
    }

    @Test
    void truckLines() {
        check("-lines", "truck-lines", f -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("lines", lines(f));
            out.put("isCprCar", CprCar.isCprCarLines(lines(f)));
            out.put("cockpit", MtmTrkParser.mtmTrkCockpit(lines(f)));
            return out;
        });
    }

    @Test
    void mtmTrk() {
        check("-trk", "mtm-trk", f -> MtmTrkParser.parseMtmTrkLines(lines(f)));
    }

    @Test
    void cprCar() {
        check("-car", "cpr-car", f -> CprCar.parseCprCarLines(lines(f)));
    }

    @Test
    void manifest() {
        Fixtures.Port port = f -> {
            String text = f.text("text");
            List<String> lines = text != null ? TruckCommon.truckManifestLines(text) : lines(f);
            TruckManifest m = text != null ? TruckManifest.parseTruckManifest(text, "TEXT.TRK") : TruckManifest.parseTruckManifest(f.bytes(), f.text("name"));
            return Map.of("detected", TruckManifest.detectTruckManifest(lines), "manifest", Map.of("kind", m.kind(), "manifest", m.manifest()));
        };
        Fixtures.synthetic("evo", "manifest", port);
        Fixtures.games("truck-manifest", port);
    }

    private static Vec3 vec(Object o) {
        if (!(o instanceof Map<?, ?> m)) return null;
        return new Vec3(Fixtures.number(m.get("x")), Fixtures.number(m.get("y")), Fixtures.number(m.get("z")));
    }

    @Test
    void tr2Parts() {
        for (String name : List.of("tr2-part-defaults", "tr2-part-offset", "tr2-part-hinged", "tr2-part-half-way")) {
            Fixtures.synthetic("media", name, f -> {
                Map<?, ?> p = (Map<?, ?>) f.option("part");
                Map<?, ?> h = (Map<?, ?>) p.get("hinge");
                Tr2.MtmPartHinge hinge = h == null ? null : new Tr2.MtmPartHinge(vec(h.get("axis")), Fixtures.number(h.get("angle")));
                List<Integer> zones = p.get("zones") instanceof List<?> z ? z.stream().map(v -> (int) Fixtures.number(v)).toList() : null;
                Tr2.MtmTrkPart part = new Tr2.MtmTrkPart("p", vec(p.get("offset")), vec(p.get("pivot")), hinge, zones, List.of());
                Map<?, ?> b = (Map<?, ?>) f.option("box");
                Tr2.MtmPartBox box = new Tr2.MtmPartBox(vec(b.get("min")), vec(b.get("max")));
                List<Vec3> points = f.list("points").stream().map(TruckFixturesTest::vec).toList();
                Vec3 pivot = Tr2.mtmPartPivot(part, box);
                Double angle = f.number("angle");
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("pivot", pivot);
                out.put("zones", Tr2.mtmPartZones(part, box, points));
                out.put("turned", hinge == null ? null : points.stream().map(q -> angle == null
                        ? Tr2.mtmHingePoint(q, pivot, hinge) : Tr2.mtmHingePoint(q, pivot, hinge, angle)).toList());
                return out;
            });
        }
    }

    // ---- test/truck.test.ts, what the fixtures leave out

    @Test
    void theExtensionDecidesMtm22() {
        String text = "MTM2.2 truckName\r\nX\r\ntruckPartModelBaseName\r\nhood\r\n";
        MtmTrk named = assertInstanceOf(MtmTrk.class, TruckManifest.parseTruckManifest(text, "X.TRK").manifest());
        assertEquals(MtmTrk.Dialect.MTM2_1, named.dialect());
        assertEquals(List.of(), named.parts());
        MtmTrk unnamed = assertInstanceOf(MtmTrk.class, TruckManifest.parseTruckManifest(text, null).manifest());
        assertEquals(MtmTrk.Dialect.MTM2_2, unnamed.dialect());
        assertThrows(OpenPhotexException.class, () -> TruckManifest.parseTruckManifest("MTM2.1 truckName\r\nX\r\n", " x.tr2 "));
    }

    @Test
    void findTruckManifests() {
        List<PodEntry> entries = new ArrayList<>();
        for (String name : List.of("TRUCK/A.TRK", "TRUCK/A.TR2", "TRUCK/B.TRK", "TRUCK/C.TR2", "DATA/ROAD.TRK", "DATA/B.TR2", "VEHICLE/D.CAR")) {
            entries.add(new PodEntry(entries.size(), name, name, name, 0, 0, 0, null, null, null));
        }
        PodArchive archive = new PodArchive(PodFormat.POD1, "", entries, 0, 0, 0, null, null);
        assertEquals(List.of("TRUCK/A.TR2", "TRUCK/B.TRK", "TRUCK/C.TR2", "VEHICLE/D.CAR"),
                Tr2.findTruckManifests(archive).stream().map(PodEntry::name).toList());
    }

    @Test
    void engineSoundTables() {
        assertEquals("idle engineIdleSound startidl.wav, run engineRunSound m1-2-m2.wav, throttle engineThrottleSound accel3b.wav, "
                        + "secondGear engineSecondGearSound 2ndgear.wav, thirdGear engineThirdGearSound 3rdgear.wav",
                String.join(", ", Stream.of(Tr2.MtmEngineSound.values()).map(s -> s + " " + s.label() + " " + s.stock()).toList()));
    }
}

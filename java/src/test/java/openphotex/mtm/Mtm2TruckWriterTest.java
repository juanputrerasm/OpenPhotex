package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import openphotex.Windows1252;
import openphotex.mtm.Mtm2TruckWriter.Mtm2Tr2;
import openphotex.mtm.Mtm2TruckWriter.Mtm2Trk;
import openphotex.mtm.Mtm2TruckWriter.Mtm2TrkFlag;
import openphotex.mtm.Mtm2TruckWriter.Mtm2TrkLight;
import openphotex.mtm.Mtm2TruckWriter.Mtm2TrkPart;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.truck.MtmTrk;
import openphotex.truck.MtmTrkParser;
import openphotex.truck.Tr2;
import openphotex.truck.TruckCommon;
import openphotex.truck.TruckCommon.Vec3;
import org.junit.jupiter.api.Test;

/** Against {@code scripts/rust-fixtures/bin-truck-write.mjs}. */
class Mtm2TruckWriterTest {
    private static Double number(Object value) {
        return value == null ? null : (Double) Fixtures.number(value);
    }

    private static double orZero(Object value) {
        return value == null ? 0 : Fixtures.number(value);
    }

    private static Vec3 vec(Object o) {
        return o instanceof Map<?, ?> m ? new Vec3(orZero(m.get("x")), orZero(m.get("y")), orZero(m.get("z"))) : null;
    }

    private static List<?> list(Object o) {
        return o == null ? List.of() : (List<?>) o;
    }

    private static Mtm2Trk truck(Map<?, ?> t) {
        Map<String, Vec3> wheels = new LinkedHashMap<>();
        ((Map<?, ?>) t.get("wheelAnchors")).forEach((key, value) -> wheels.put((String) key, vec(value)));
        List<Mtm2TrkLight> lights = list(t.get("lights")).stream().map(o -> (Map<?, ?>) o).map(l -> new Mtm2TrkLight(
                number(l.get("type")), vec(l.get("pos")), number(l.get("bitmapRadius")), number(l.get("heading")), number(l.get("pitch")),
                number(l.get("spinSpeed")), number(l.get("coneLength")), number(l.get("coneBaseRadius")), number(l.get("coneRimRadius")),
                (String) l.get("coneTexture"), (String) l.get("sourceBitmap"), number(l.get("msOn")), number(l.get("msOff")))).toList();
        MtmTrk.SuperiorAxlebarOffset superior = t.get("superiorAxlebarOffset") instanceof Map<?, ?> s
                ? new MtmTrk.SuperiorAxlebarOffset(orZero(s.get("frontAxleY")), orZero(s.get("rearAxleY")), orZero(s.get("middleY"))) : null;
        return new Mtm2Trk((String) t.get("truckName"), (String) t.get("truckModelBaseName"), (String) t.get("tireModelBaseName"),
                (String) t.get("axleModelName"), (String) t.get("shockTextureName"), (String) t.get("barTextureName"),
                vec(t.get("axlebarOffset")), vec(t.get("driveshaftPos")), wheels,
                list(t.get("scrapePoints")).stream().map(Mtm2TruckWriterTest::vec).toList(), (String) t.get("instrumentCluster"),
                list(t.get("waveFiles")).stream().map(String.class::cast).toList(), lights, superior);
    }

    private static List<Mtm2TrkPart> parts(Object o) {
        return list(o).stream().map(e -> (Map<?, ?>) e).map(p -> new Mtm2TrkPart((String) p.get("modelBaseName"), vec(p.get("offset")),
                vec(p.get("pivot")),
                p.get("hinge") instanceof Map<?, ?> h ? new Tr2.MtmPartHinge(vec(h.get("axis")), orZero(h.get("angle"))) : null,
                list(p.get("zones")).stream().map(v -> (int) Fixtures.number(v)).toList(),
                list(p.get("lights")).stream().map(v -> (long) Fixtures.number(v)).toList())).toList();
    }

    private static List<Mtm2TrkFlag> flags(Object o) {
        return list(o).stream().map(e -> (Map<?, ?>) e).map(f -> new Mtm2TrkFlag((String) f.get("textureName"), vec(f.get("pos")),
                vec(f.get("pole")), number(f.get("length")), number(f.get("height")),
                f.get("part") == null ? null : (Long) (long) Fixtures.number(f.get("part")))).toList();
    }

    private static Tr2.MtmEngineSounds sounds(Object o) {
        return o instanceof Map<?, ?> s ? new Tr2.MtmEngineSounds((String) s.get("idle"), (String) s.get("run"), (String) s.get("throttle"),
                (String) s.get("secondGear"), (String) s.get("thirdGear")) : null;
    }

    private static Map<String, Object> written(byte[] bytes) {
        return Map.of("bytes", bytes, "text", Windows1252.decode(bytes));
    }

    @Test
    void trkWrite() {
        Fixtures.synthetic("bin-truck-write", "trk-write", f -> written(Mtm2TruckWriter.writeMtm2Trk(truck((Map<?, ?>) f.option("truck")))));
    }

    @Test
    void tr2Write() {
        Fixtures.synthetic("bin-truck-write", "tr2-write", f -> {
            Map<?, ?> t = (Map<?, ?>) f.option("truck");
            return written(Mtm2TruckWriter.writeMtm2Tr2(new Mtm2Tr2(truck(t), parts(t.get("parts")), t.get("flags") == null ? null : flags(t.get("flags")),
                    sounds(t.get("engineSounds")))));
        });
    }

    private static String or(String value, String fill) {
        return fill != null && (value == null || value.isEmpty()) ? fill : value;
    }

    /** The plugin's {@code truckOf}. */
    private static Mtm2Trk filled(Mtm2Trk t, String fill) {
        return new Mtm2Trk(or(t.truckName(), fill), or(t.truckModelBaseName(), fill), or(t.tireModelBaseName(), fill), or(t.axleModelName(), fill),
                or(t.shockTextureName(), fill), or(t.barTextureName(), fill), t.axlebarOffset(), t.driveshaftPos(), t.wheelAnchors(),
                t.scrapePoints(), or(t.instrumentCluster(), fill), t.waveFiles().stream().map(name -> or(name, fill)).toList(),
                t.lights().stream().map(l -> new Mtm2TrkLight(l.type(), l.pos(), l.bitmapRadius(), l.heading(), l.pitch(), l.spinSpeed(),
                        l.coneLength(), l.coneBaseRadius(), l.coneRimRadius(), l.coneTexture(), or(l.sourceBitmap(), fill), l.msOn(), l.msOff())).toList(),
                t.superiorAxlebarOffset());
    }

    private static byte[] rewrite(Fixture f) {
        Mtm2Tr2 read = Mtm2Tr2.of(MtmTrkParser.parseMtmTrkLines(TruckCommon.truckManifestLines(f.bytes())));
        Mtm2Trk truck = filled(read.truck(), f.text("fill"));
        if (f.text("form").equals("trk")) return Mtm2TruckWriter.writeMtm2Trk(truck);
        return Mtm2TruckWriter.writeMtm2Tr2(read.parts().isEmpty()
                ? new Mtm2Tr2(truck, parts(f.option("parts")), flags(f.option("flags")), sounds(f.option("engineSounds")))
                : new Mtm2Tr2(truck, read.parts(), read.flags(), read.engineSounds()));
    }

    @Test
    void truckRewrite() {
        Fixtures.games("truck-rewrite", f -> written(rewrite(f)));
    }

    /** What is written reads back as it was given: test/mtm-write.test.ts. */
    @Test
    void readsBack() {
        Vec3 origin = new Vec3(0, 0, 0);
        List<Tr2.MtmTrkPart> parts = List.of(
                new Tr2.MtmTrkPart("hood", origin, new Vec3(0, 2, 3), new Tr2.MtmPartHinge(new Vec3(1, 0, 0), -1.1), List.of(1, 2), List.of(0L)),
                new Tr2.MtmTrkPart("bar", new Vec3(0, 4.5, 0), null, null, null, List.of()));
        List<Tr2.MtmTrkFlag> flags = List.of(new Tr2.MtmTrkFlag("us.raw", new Vec3(1, 2, -3), new Vec3(0, 0.6, -0.8), 4, 2.5, 1L),
                new Tr2.MtmTrkFlag("b.raw", new Vec3(0, 5, 0), new Vec3(0, 1, 0), 3, 2, null));
        Tr2.MtmEngineSounds sounds = new Tr2.MtmEngineSounds("i.wav", null, null, "none", null);
        Mtm2TrkLight light = new Mtm2TrkLight(0.0, new Vec3(1, 2, 3), 0.5, null, null, null, null, null, null, "cone.raw", "glow.raw", 100.0, 50.0);
        Mtm2Trk truck = new Mtm2Trk("Test Truck", "test", "tire", "axle.bin", "shock.raw", "shock.raw", new Vec3(0, -1.5, 0), null, Map.of(),
                List.of(new Vec3(1, 2, 3)), "cluster.bmp", List.of("engine.wav", "horn.wav"), List.of(light), new MtmTrk.SuperiorAxlebarOffset(1, 2, 3));
        byte[] bytes = Mtm2TruckWriter.writeMtm2Tr2(new Mtm2Tr2(truck, parts.stream().map(Mtm2TrkPart::of).toList(),
                flags.stream().map(Mtm2TrkFlag::of).toList(), sounds));
        MtmTrk back = MtmTrkParser.parseMtmTrkLines(TruckCommon.truckManifestLines(bytes), "TEST.TR2");
        assertEquals(parts, back.parts());
        assertEquals(flags, back.flags());
        assertEquals(sounds, back.engineSounds());
        assertEquals(truck.waveFiles(), back.waveFiles());
        assertEquals(truck.superiorAxlebarOffset(), back.superiorAxlebarOffset());
        assertEquals(Map.of(), back.unknownFields());
        assertEquals(light.sourceBitmap(), back.lights().get(0).sourceBitmap());
    }
}

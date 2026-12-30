package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import openphotex.Windows1252;
import openphotex.mtm.Mtm2LevelWriter.Mtm2Lvl;
import openphotex.mtm.Mtm2LevelWriter.Mtm2Sit;
import openphotex.mtm.Mtm2LevelWriter.Mtm2SitTruck;
import openphotex.mtm.SitFile.MtmLvl;
import openphotex.mtm.SitFile.MtmSit;
import openphotex.mtm.SitFile.SitTruck;
import openphotex.mtm.SitFile.TtyEntry;
import openphotex.pod.PodLookup;
import openphotex.pod.PodParser;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** The {@code track-write} group: every output byte for byte what the TypeScript writes. */
class Mtm2LevelWriterTest {
    private static final String GROUP = "track-write";

    private static Object shown(byte[] bytes) {
        return Map.of("bytes", bytes, "text", Windows1252.decode(bytes));
    }

    @Test
    void sits() {
        Fixtures.synthetic(GROUP, "sit", f -> shown(Mtm2LevelWriter.writeMtm2Sit(Inputs.of(Mtm2Sit.class, f.option("sit")))));
    }

    @Test
    void parsedSits() {
        Fixtures.synthetic(GROUP, "parsed", f -> shown(Mtm2LevelWriter.writeMtm2Sit(Mtm2LevelWriter.mtm2SitFromParsed(parse(f)))));
    }

    private static MtmSit parse(Fixture f) {
        return SitFile.parseMtmSit(f.bytes(), f.text("title"), f.number("worldFt"));
    }

    @Test
    void gameSits() {
        Fixtures.games("track-write-sit", f -> {
            Mtm2Sit input = Mtm2LevelWriter.mtm2SitFromParsed(parse(f));
            List<Mtm2SitTruck> vehicles = input.vehicles().subList(0, Math.min(2, input.vehicles().size()));
            String replaced = Mtm2LevelWriter.replaceSitVehicles(Windows1252.decode(f.bytes()), vehicles, new double[] {1.5, 2.25, 1e6});
            return Map.of("written", Mtm2LevelWriter.writeMtm2Sit(input), "replaced", replaced.getBytes(StandardCharsets.UTF_8));
        });
    }

    /** What an editor relies on: a written MTM2 SIT reads back as the level it came from, its line count aside. */
    @Test
    void stockSitsReadBackTheSame() {
        Path pods = Fixtures.root().resolve("games/track-write-sit");
        int checked = 0;
        for (Path path : Fixtures.walk(pods)) {
            Map<String, Object> json = Fixtures.read(path);
            Path pod = json.get("pod") instanceof String p && p.startsWith("mtm2/") ? Fixtures.games().resolve(p) : null;
            if (pod == null || !Files.exists(pod) || json.get("error") != null || !json.get("entry").toString().endsWith(".SIT")) continue;
            byte[] data = Fixtures.bytes(pod);
            byte[] bytes = PodLookup.readPodEntry(data, PodParser.parsePod(data).entries().get((int) Fixtures.number(json.get("index"))));
            MtmSit sit = SitFile.parseMtmSit(bytes, "T.SIT");
            MtmSit back = SitFile.parseMtmSit(Mtm2LevelWriter.writeMtm2Sit(Mtm2LevelWriter.mtm2SitFromParsed(sit)), "T.SIT");
            assertEquals(describe(sit), describe(back), path.toString());
            checked++;
        }
        System.out.println("MTM2 SITs read back: " + checked);
    }

    /** A value's text with arrays and records written out, without {@code lineCount}. */
    private static String describe(Object value) {
        if (value instanceof double[] array) return Arrays.toString(array);
        if (value instanceof double[][] array) return Arrays.deepToString(array);
        if (value instanceof List<?> list) return list.stream().map(Mtm2LevelWriterTest::describe).toList().toString();
        if (!(value instanceof Record)) return String.valueOf(value);
        StringBuilder out = new StringBuilder("\n{");
        for (RecordComponent c : value.getClass().getRecordComponents()) {
            if (c.getName().equals("lineCount")) continue;
            try {
                out.append(c.getName()).append('=').append(describe(c.getAccessor().invoke(value))).append("; ");
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
        return out.append('}').toString();
    }

    @Test
    void truckLines() {
        Fixtures.synthetic(GROUP, "truck-lines", f -> Mtm2LevelWriter.sitTruckLines(Inputs.of(Mtm2SitTruck.class, f.option("truck"))));
    }

    @Test
    void replacedVehicles() {
        Fixtures.synthetic(GROUP, "replace", f -> Mtm2LevelWriter.replaceSitVehicles(f.text("text"), Inputs.list(Mtm2SitTruck.class, f.option("vehicles")),
                f.option("raceTimes") == null ? null : Fixtures.doubles(f.option("raceTimes"))));
    }

    @Test
    void levels() {
        Fixtures.synthetic(GROUP, "lvl", f -> shown(Mtm2LevelWriter.writeMtm2Lvl(Inputs.of(Mtm2Lvl.class, f.option("lvl")))));
    }

    @Test
    void lists() {
        Fixtures.synthetic(GROUP, "tex-list", f -> shown(Mtm2LevelWriter.writeTexList(Inputs.list(String.class, f.option("names")))));
        Fixtures.synthetic(GROUP, "tty", f -> shown(Mtm2LevelWriter.writeTty(Inputs.list(TtyEntry.class, f.option("entries")))));
        Fixtures.synthetic(GROUP, "empty-list", f -> shown(Mtm2LevelWriter.writeEmptyList()));
        Fixtures.games("track-write-tty", f -> Mtm2LevelWriter.writeTty(SitFile.parseTty(f.bytes())));
    }

    @Test
    void emptyGrids() {
        Fixtures.synthetic(GROUP, "empty-grids", f -> Mtm2LevelWriter.emptyGroundBoxGrids(f.integer("gridSize"), f.integer("depth")));
        assertEquals(List.of("RA0", "RA1", "RA2", "RA3", "RA4", "RA5", "CL0", "CL1", "CL2"), List.copyOf(Mtm2LevelWriter.emptyGroundBoxGrids().keySet()));
    }

    @Test
    void lightGrids() {
        Fixtures.synthetic(GROUP, "lte", f -> Mtm2LevelWriter.buildMtm2Lte(Fixtures.doubles(f.option("raw")), Fixtures.doubles(f.option("sun")), f.integer("cells")));
        Fixtures.games("track-write-lte", f -> Mtm2LevelWriter.buildMtm2Lte(f.bytes(), Fixtures.doubles(f.option("sun")), 256));
    }

    /** The text the TypeScript wrote for a synthetic case. */
    private static String written(String name) {
        Map<?, ?> result = (Map<?, ?>) Fixtures.read(Fixtures.root().resolve("synthetic/track-write/" + name + ".json")).get("result");
        return (String) result.get("text");
    }

    @Test
    void outputsReadBack() {
        MtmSit ramps = SitFile.parseMtmSit(written("sit--ramps"), "T");
        assertNull(ramps.boxes().get(0).modernRamp());
        assertArrayEquals(new double[] {120, 0, 300}, ramps.boxes().get(3).modernRamp());

        List<SitTruck> trucks = SitFile.parseMtmSit(written("sit--trucks"), "T").trucks();
        assertEquals(0xC0000003L, trucks.get(4).state().damageCode());
        assertEquals(20, trucks.get(4).state().lapTimes().length);
        assertEquals(21.125, trucks.get(4).state().checkpointTimes()[0][1]);
        assertNull(trucks.get(1).state().damageCode());

        MtmLvl lvl = SitFile.parseMtmLvl(written("lvl--defaults"));
        assertEquals("CLOUDY2.RAW", lvl.skyRawName());
        assertEquals("T.LTE", lvl.lteName());
        assertEquals(77, lvl.waterHeight());
    }

    /** A count that does not match its records is reported, and only the records before the next section are read. */
    @Test
    void miscountedBoxesAreReported() {
        String text = written("sit--boxes");
        assertEquals(List.of(), SitFile.parseMtmSit(text, "T.SIT").warnings());
        MtmSit more = SitFile.parseMtmSit(text.replace("*** Boxes ***\r\n4\r\n", "*** Boxes ***\r\n5\r\n"), "T.SIT");
        assertEquals(4, more.boxes().size());
        assertEquals(List.of("Box count 5 and real object count 4 doesn't match"), more.warnings());
        MtmSit fewer = SitFile.parseMtmSit(text.replace("*** Boxes ***\r\n4\r\n", "*** Boxes ***\r\n1\r\n"), "T.SIT");
        assertEquals(1, fewer.boxes().size());
        assertEquals(List.of("Box count 1 and real object count 4 doesn't match"), fewer.warnings());
    }
}

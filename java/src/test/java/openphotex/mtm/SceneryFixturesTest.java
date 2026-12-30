package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import openphotex.OpenPhotexException;
import openphotex.mtm.VegFile.Veg;
import openphotex.mtm.VegFile.VegClumps;
import openphotex.mtm.VegFile.VegGrassTile;
import openphotex.mtm.VegFile.VegSpecies;
import openphotex.mtm.VegFile.VegTrees;
import openphotex.mtm.VegFile.VegWrite;
import openphotex.mtm.WflFile.Wfl;
import openphotex.mtm.WflFile.WflFall;
import openphotex.mtm.WflFile.WflWriteFall;
import openphotex.mtm.WtrFile.V6HeightWindow;
import openphotex.mtm.WtrFile.Wtr;
import openphotex.mtm.WtrFile.WtrWriteLake;
import openphotex.mtm.WtrFile.WtrWriteOptions;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** A level's side files and the cockpit files against the group "scenery". */
class SceneryFixturesTest {
    private static void synthetic(String handler, Fixtures.Port port) {
        Cases.synthetic("scenery", kind -> kind.startsWith(handler + "--"), port);
    }

    private static void check(String handler, Fixtures.Port port) {
        synthetic(handler, port);
        Fixtures.games(handler, Cases.sameMessage(port));
    }

    private static Map<?, ?> opts(Fixture f) {
        return (Map<?, ?>) f.option("opts");
    }

    private static Integer cells(Map<?, ?> options) {
        return options.get("cells") == null ? null : (Integer) (int) Fixtures.number(options.get("cells"));
    }

    // ---- lakes

    @Test
    void wtr() {
        check("wtr", f -> {
            Wtr wtr = WtrFile.parseWtr(f.bytes(), f.integer("cells"));
            List<Integer> at = new ArrayList<>();
            for (Object p : f.list("at")) at.add(WtrFile.wtrLakeAt(wtr.tileMap(), Fixtures.doubles(p)[0], Fixtures.doubles(p)[1]));
            return Map.of("wtr", wtr, "lakeAt", at);
        });
    }

    private static byte[] tileMap(Fixture f) {
        byte[] map = Arrays.copyOf(Fixtures.byteList(f.option("tileMap")), f.integer("mapSize"));
        if ("map256".equals(f.option("fill"))) {
            Arrays.fill(map, 0, 10, (byte) 1);
            Arrays.fill(map, 300, 305, (byte) 2);
        } else if ("map512".equals(f.option("fill"))) {
            Arrays.fill(map, 1000, 1100, (byte) 1);
        }
        return map;
    }

    @Test
    void wtrWrite() {
        synthetic("wtr-write", f -> WtrFile.writeWtr(Inputs.list(WtrWriteLake.class, f.option("lakes")), tileMap(f),
                Inputs.of(WtrWriteOptions.class, opts(f))));
        Fixtures.games("wtr-rewrite", f -> {
            Wtr w = WtrFile.parseWtr(f.bytes());
            return WtrFile.writeWtr(w.lakes().stream().map(WtrWriteLake::of).toList(), w.tileMap(), new WtrWriteOptions(null, w.edgeRule(), null));
        });
    }

    @Test
    void heightRanges() {
        synthetic("wtr-height", f -> {
            double h = f.number("height");
            V6HeightWindow w = Inputs.of(V6HeightWindow.class, f.option("window"));
            return Map.of("ok", WtrFile.wtrV1HeightOk(h, w), "wfl", WflFile.wflFallFitsV1(h, w),
                    "range", w == null ? WtrFile.wtrHeightRange(2) : WtrFile.wtrHeightRange(2, w.step(), w.base()),
                    "range1", WtrFile.wtrHeightRange(1));
        });
    }

    // ---- falls

    @Test
    void wfl() {
        check("wfl", f -> {
            Wfl wfl = WflFile.parseWfl(f.bytes(), f.integer("cells"));
            return Map.of("wfl", wfl, "pointsFt", wfl.falls().stream().map(WflFall::points).map(WflFile::wflPointsFt).toList());
        });
    }

    @Test
    void wflWrite() {
        synthetic("wfl-write", f -> {
            Integer cells = cells(opts(f));
            return WflFile.writeWfl(Inputs.list(WflWriteFall.class, f.option("falls")), cells == null ? 256 : cells,
                    Inputs.of(V6HeightWindow.class, opts(f).get("heightWindow")));
        });
        Fixtures.games("wfl-rewrite", f -> {
            Wfl w = WflFile.parseWfl(f.bytes());
            return WflFile.writeWfl(w.falls().stream().map(WflWriteFall::of).toList(), w.cells(), null);
        });
    }

    // ---- vegetation

    @Test
    void veg() {
        check("veg", f -> {
            Veg veg = VegFile.parseMtm2Veg(f.bytes());
            int t = veg.trees().count();
            List<Object> trees = IntStream.of(0, 1, t / 2, t - 1).distinct().filter(i -> i >= 0 && i < t)
                    .<Object>mapToObj(i -> Map.of("i", i, "at", VegFile.vegTreeAt(veg.trees(), i))).toList();
            List<Object> clumps = new ArrayList<>();
            List<VegGrassTile> tiles = veg.clumps().tiles();
            for (int k : new int[] {0, tiles.size() / 2, tiles.size() - 1}) {
                if (k < 0 || k >= tiles.size()) continue;
                VegGrassTile tile = tiles.get(k);
                if (tile.count() == 0 || tile.first() >= veg.clumps().count()) continue;
                clumps.add(Map.of("tile", k, "i", tile.first(), "at", VegFile.vegClumpAt(veg.clumps(), tile, (int) tile.first())));
            }
            return Map.of("veg", veg, "trees", trees, "clumps", clumps);
        });
    }

    private static int[] ints(Object list) {
        return list == null ? null : Arrays.stream(Fixtures.doubles(list)).mapToInt(v -> (int) v).toArray();
    }

    private static int number(Map<?, ?> json, String key) {
        return (int) Fixtures.number(json.get(key));
    }

    private static VegWrite vegInput(Map<?, ?> raw) {
        List<VegSpecies> species = new ArrayList<>();
        for (Object item : (List<?>) raw.get("species")) {
            Map<?, ?> s = (Map<?, ?>) item;
            species.add(new VegSpecies((String) s.get("model"), (String) s.get("farModel"), number(s, "kind"), number(s, "collide"),
                    number(s, "flags"), number(s, "trunkDiameter"), number(s, "trunkHeight"), ints(s.get("modelFade")), ints(s.get("cardBand")),
                    s.get("grassDistance") == null ? null : (Long) (long) number(s, "grassDistance"), (String) s.get("name")));
        }
        Map<?, ?> t = (Map<?, ?>) raw.get("trees");
        Map<?, ?> c = (Map<?, ?>) raw.get("clumps");
        List<VegGrassTile> tiles = new ArrayList<>();
        for (Object item : (List<?>) c.get("tiles")) {
            Map<?, ?> tile = (Map<?, ?>) item;
            tiles.add(new VegGrassTile(number(tile, "tx"), number(tile, "tz"), number(tile, "first"), number(tile, "count")));
        }
        return new VegWrite(species,
                new VegTrees(number(t, "count"), ints(t.get("position")), ints(t.get("species")), ints(t.get("heading")), ints(t.get("scale")),
                        Fixtures.byteList(t.get("tint")), Fixtures.byteList(t.get("tier"))),
                new VegClumps(number(c, "count"), tiles, ints(c.get("species")),
                        Fixtures.byteList(c.get("offset")), ints(c.get("y")), Fixtures.byteList(c.get("heading")), Fixtures.byteList(c.get("scale")),
                        Fixtures.byteList(c.get("tint"))),
                (String) raw.get("rule"), (String) raw.get("info"));
    }


    @Test
    void vegWrite() {
        synthetic("veg-write", f -> {
            VegWrite veg = vegInput((Map<?, ?>) f.option("raw"));
            Integer cells = cells(opts(f));
            return cells == null ? VegFile.writeMtm2Veg(veg) : VegFile.writeMtm2Veg(veg, cells);
        });
        Fixtures.games("veg-rewrite", f -> {
            Veg v = VegFile.parseMtm2Veg(f.bytes());
            return VegFile.writeMtm2Veg(new VegWrite(v.species(), v.trees(), v.clumps(), v.rule(), null));
        });
    }

    @Test
    void vegBounds() {
        VegClumps none = new VegClumps(0, List.of(), new int[0], new byte[0], new int[0], new byte[0], new byte[0], new byte[0]);
        VegTrees edge = new VegTrees(1, new int[] {0x1FFFFF, -9, 0}, new int[1], new int[1], new int[1], new byte[1], new byte[1]);
        VegTrees out = new VegTrees(1, new int[] {0, 0, 0x200000}, new int[1], new int[1], new int[1], new byte[1], new byte[1]);
        assertDoesNotThrow(() -> VegFile.checkMtm2VegBounds(edge, none, 256));
        assertDoesNotThrow(() -> VegFile.checkMtm2VegBounds(out, none, 512));
        assertEquals("VEG: tree 0 at (0, 2097152) is outside a 256-cell world (0 to 2097152 1/256 ft)",
                assertThrows(OpenPhotexException.class, () -> VegFile.checkMtm2VegBounds(out, none, 256)).getMessage());
    }

    @Test
    void magics() {
        byte[] wtr = {'M', 'W', 'T', 'R'};
        assertTrue(WtrFile.isWtr(wtr));
        assertFalse(WflFile.isWfl(wtr));
        assertTrue(WflFile.isWfl(new byte[] {'M', 'W', 'F', 'L', 0}));
        assertTrue(VegFile.isMtm2Veg(new byte[] {'M', 'V', 'E', 'G'}));
        assertTrue(CpxFile.isCpx(new byte[] {'M', 'C', 'P', 'X'}));
        assertFalse(CpxFile.isCpx(new byte[] {'M', 'C', 'P'}));
        assertEquals(0, WtrFile.wtrLakeAt(null, 1, 1));
        assertArrayEquals(new double[] {201, 1224}, WtrFile.wtrHeightRange(2, 128, 100));
    }

    // ---- text

    @Test
    void textFormats() {
        check("loc", f -> LocFile.parseLoc(f.bytes()));
        check("sun", f -> SunFile.parseMtmSun(f.bytes()));
        check("cpt", f -> CptFile.parseCpt(f.bytes()));
        check("cockpit", f -> Cases.map("sections", CockpitFile.parseCockpitSections(f.bytes()), "layout", CockpitFile.parseCockpitLayout(f.bytes())));
    }

    /** Every small text file of the games through the line parsers. */
    @Test
    void textStress() {
        Fixtures.games("text-stress", f -> Cases.map("cpt", CptFile.parseCpt(f.bytes()), "sun", SunFile.parseMtmSun(f.bytes()),
                "ambient", MtmSound.parseMtmAmbientSounds(f.bytes()), "loc", LocFile.parseLoc(f.bytes()), "klp", MtmSound.parseKlp(f.bytes())));
    }

    @Test
    void gearLampsKeepTheObjectsOrder() {
        assertEquals(List.of("1", "3", "P"),
                List.copyOf(CptFile.parseCpt("GEARLAMP_P = A\nGEARLAMP_3 = B\nGEARLAMP_1 = C\n").gearLamps().keySet()));
    }
}

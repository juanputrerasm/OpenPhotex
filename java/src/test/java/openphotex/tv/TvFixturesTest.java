package openphotex.tv;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleFunction;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import openphotex.Windows1252;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.tv.TvAni.TextureAnimation;
import openphotex.tv.TvDef.DefFile;
import openphotex.tv.TvLevel.TvLvl;
import openphotex.tv.TvTnl.TvTunnel;
import org.junit.jupiter.api.Test;

/** The {@code tv} package against the groups "tv", "scenery" (.ANI) and "tv-extra". */
class TvFixturesTest {
    private record Scale(double grid, String origin) {}

    /** {@code Map.of} without its refusal of nulls. */
    private static Map<String, Object> object(Object... keysAndValues) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) out.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return out;
    }

    private static List<String> strings(Object list) {
        return ((List<?>) list).stream().map(s -> (String) s).toList();
    }

    @Test
    void coords() {
        Fixtures.synthetic("tv", "coords", f -> switch (f.caseName()) {
            case "angle" -> TvDef.TR_ANGLE_TO_RAD;
            case "triples" -> strings(f.option("lines")).stream().map(TvCoords::parseIntTriple).toList();
            case "scales" -> {
                List<double[]> cases = f.list("cases").stream().map(Fixtures::doubles).toList();
                String[] origins = {"HB", "TV/F3", "hb", ""};
                yield object("unitsPerCell", TvCoords.TV_UNITS_PER_CELL, "unitsPerStep", TvCoords.TV_UNITS_PER_HEIGHT_STEP,
                        "tv", cases.stream().map(c -> TvCoords.tvPlacementToEditor(c[0], c[1], c[2], c[3])).toList(),
                        "hb", cases.stream().map(c -> TvCoords.hbPlacementToEditor(c[0], c[1], c[2], c[3])).toList(),
                        "any", IntStream.range(0, cases.size()).mapToObj(i -> {
                            double[] c = cases.get(i);
                            return TvCoords.placementToEditor(c[0], c[1], c[2], c[3], origins[i % 4]);
                        }).toList(),
                        "altitude", DoubleStream.of(0, -1, 32768, 8388608, -65536, 98304.5, Double.NaN).map(TvCoords::tvHeightToAltitude).toArray());
            }
            default -> throw new IllegalStateException(f.kind());
        });
    }

    private static Object lvlRun(byte[] bytes, String entry) {
        TvLvl v = TvLevel.parseTvLvl(bytes);
        List<Boolean> nulls = Stream.of(v.briefingName(), v.rawOrTnlName(), v.clrName(), v.actName(), v.texName(), v.pupName(), v.aniName(),
                v.tdfName(), v.skyName(), v.skyActName(), v.defName(), v.navName(), v.lteName()).map(TvLevel::isNullAssetName).toList();
        return object("lvl", v, "nulls", nulls, "fallback", entry == null ? null : TvLevel.tvLvlFallbackName(entry));
    }

    @Test
    void lvl() {
        Fixtures.synthetic("tv", "lvl", f -> switch (f.caseName()) {
            case "nulls" -> strings(f.option("names")).stream().map(TvLevel::isNullAssetName).toList();
            case "fallback" -> strings(f.option("entries")).stream().map(TvLevel::tvLvlFallbackName).toList();
            case "detect" -> f.list("lines").stream().map(l -> TvLevel.detectTvLvlOrigin(strings(l))).toList();
            default -> lvlRun(f.bytes(), null);
        });
        Fixtures.games("tvlvl", f -> lvlRun(f.bytes(), (String) f.json().get(f.json().get("entry") != null ? "entry" : "file")));
    }

    private static Object defRun(byte[] bytes, Scale... scales) {
        DefFile def = TvDef.parseDef(bytes);
        if (def == null) return object("def", null, "editor", null);
        return object("def", def, "editor", Stream.of(scales).map(s -> object("grid", s.grid, "origin", s.origin, "at",
                def.placements().stream().map(pl -> {
                    TvDef.DefDefinition d = TvText.entry(def.definitions(), pl.defIndex());
                    return d == null ? null : TvDef.defPlacementToEditor(pl, d, s.grid, s.origin);
                }).toList())).toList());
    }

    @Test
    void def() {
        Scale tv = new Scale(256, "TV/F3");
        Scale hb = new Scale(128, "HB");
        Fixtures.synthetic("tv", "def",
                f -> defRun(f.bytes(), tv, hb, new Scale(0, "TV/F3"), new Scale(0, "HB"), new Scale(100, "tv"), new Scale(3.5, "HB")));
        Fixtures.games("tvdef", f -> defRun(f.bytes(), tv, hb));
    }

    private static Object navRun(byte[] bytes) {
        List<TvNav.NavPoint> tv = TvNav.parseNavPoints(bytes, 256);
        TvNav.NavPoint start = TvNav.findStartPoint(tv);
        return object("tv", tv, "tv0", TvNav.parseNavPoints(bytes, 0), "tv100", TvNav.parseNavPoints(bytes, 100),
                "hb", HbNav.parseHbNavPoints(bytes, 128), "hb0", HbNav.parseHbNavPoints(bytes, 0), "start", start == null ? null : start.index());
    }

    @Test
    void nav() {
        Fixtures.synthetic("tv", "nav", f -> f.caseName().equals("names")
                ? object("tv", TvNav.NAV_TYPE_NAMES, "hb", HbNav.HBNAV_TYPE_NAMES) : navRun(f.bytes()));
        Fixtures.games("tvnav", f -> navRun(f.bytes()));
    }

    /** Types 10 and 11, and the sync points the game adds (test/levels.test.ts). */
    @Test
    void hbNavTypesNoFixtureHas() {
        String entry = "%s\n0,0,0\n!priority,time\n0,0\n@Completion sound\nnull\nnull: line ignored\n; Proximity Sound file\nnull\n%s\n---\n";
        String text = "4\n" + entry.formatted(7, "Sync point: auto added") + entry.formatted(7, "Sync Point") + entry.formatted(10, "x\n0,0,0\n1")
                + entry.formatted(11, "y\n5");
        List<HbNav.HbNavPoint> points = HbNav.parseHbNavPoints(Windows1252.encode(text), 128);
        assertEquals(List.of(true, false, false, false), points.stream().map(HbNav.HbNavPoint::autoAdded).toList());
        assertEquals("Orientation (unused)", points.get(2).typeName());
        assertEquals("Random (unused)", points.get(3).typeName());
    }

    private static Object aniRun(byte[] bytes) {
        List<TextureAnimation> animations = TvAni.parseAnimations(bytes);
        return object("animations", animations, "written", TvAni.writeAnimations(animations), "baseFps", TvAni.ANIMATION_BASE_FPS);
    }

    @Test
    void ani() {
        Fixtures.synthetic("scenery", "ani", f -> aniRun(f.bytes()));
        Fixtures.games("ani", f -> aniRun(f.bytes()));
    }

    @Test
    void aniWrite() {
        Fixtures.synthetic("scenery", "ani-write", f -> TvAni.writeAnimations(f.list("animations").stream().map(o -> {
            Map<?, ?> a = (Map<?, ?>) o;
            return new TextureAnimation((String) a.get("baseName"), strings(a.get("frames")), Fixtures.number(a.get("rate")), 0);
        }).toList()));
        Fixtures.synthetic("scenery", "ani-roundtrip", f -> {
            byte[] written = TvAni.writeAnimations(TvAni.parseAnimations(f.bytes()));
            return object("written", written, "again", TvAni.parseAnimations(written));
        });
    }

    private static Object tnlRun(Fixture f) {
        TvTunnel tunnel = TvTnl.parseTvTunnel(f.bytes());
        int n = tunnel == null ? 0 : tunnel.segments().size();
        return object("tunnel", tunnel, "geometry", IntStream.of(0, n / 2, n - 1).distinct().filter(i -> i >= 0 && i < n)
                .mapToObj(i -> object("i", i, "of", TvTnl.tunnelSegmentGeometry(tunnel.segments().get(i)))).toList());
    }

    @Test
    void tnl() {
        Fixtures.synthetic("tv-extra", "tnl", f -> f.caseName().equals("constants")
                ? List.of(TvTnl.TUNNEL_MAX_SEGMENTS, TvTnl.TUNNEL_SEGMENT_LENGTH, TvTnl.TUNNEL_UNIT) : tnlRun(f));
        Fixtures.games("tv-tnl", TvFixturesTest::tnlRun);
    }

    @Test
    void tdf() {
        Fixtures.Port port = f -> TvTdf.parseTunnelDefs(f.bytes(), f.number("gridSize"), f.text("origin"));
        Fixtures.synthetic("tv-extra", "tdf", port);
        Fixtures.games("tv-tdf", port);
    }

    @Test
    void pup() {
        Fixtures.Port port = f -> TvPup.parsePowerups(f.bytes(), f.number("gridSize"), f.text("origin"));
        Fixtures.synthetic("tv-extra", "pup", port);
        Fixtures.games("tv-pup", port);
    }

    @Test
    void qke() {
        Fixtures.synthetic("tv-extra", "qke",
                f -> f.caseName().equals("constants") ? HbQke.HB_QUAKE_HEIGHT_UNIT : HbQke.parseHbQuakes(f.bytes()));
        Fixtures.games("hb-qke", f -> HbQke.parseHbQuakes(f.bytes()));
    }

    @Test
    void briefing() {
        Fixtures.synthetic("tv-extra", "briefing", f -> HbBriefings.parseHbBriefing(f.bytes()));
        Fixtures.games("hb-briefing", f -> HbBriefings.parseHbBriefing(f.bytes()));
    }

    @Test
    void tables() {
        Fixtures.synthetic("tv-extra", "tables", f -> {
            double[] at = Fixtures.doubles(f.option("at"));
            return object("tvPowerups", TvTables.TV_POWERUPS, "hbPowerups", TvTables.HB_POWERUPS, "logic", TvTables.TV_LOGIC_NAMES,
                    "weapons", TvTables.TV_WEAPON_NAMES, "tunnelLogic", TvTdf.TUNNEL_LOGIC_NAMES, "tvPowerup", each(at, TvTables::tvPowerup),
                    "hbPowerup", each(at, TvTables::hbPowerup), "tvLogicName", each(at, TvTables::tvLogicName),
                    "tvWeaponName", each(at, TvTables::tvWeaponName));
        });
    }

    private static List<Object> each(double[] at, DoubleFunction<Object> f) {
        List<Object> out = new ArrayList<>();
        for (double v : at) out.add(f.apply(v));
        return out;
    }

    @Test
    void nullInput() {
        assertTrue(TvAni.parseAnimations(null).isEmpty());
        assertTrue(TvNav.parseNavPoints(null, 256).isEmpty());
        assertNull(TvNav.findStartPoint(null));
        assertTrue(HbNav.parseHbNavPoints(null, 128).isEmpty());
        assertTrue(TvPup.parsePowerups(null, 256, "TV/F3").isEmpty());
        assertTrue(TvTdf.parseTunnelDefs(null, 256, "TV/F3").isEmpty());
        assertNull(TvTnl.parseTvTunnel(null));
        assertNull(HbQke.parseHbQuakes(null));
        assertNull(HbBriefings.parseHbBriefing(null));
    }
}

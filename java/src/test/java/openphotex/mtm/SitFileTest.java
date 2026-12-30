package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import openphotex.mtm.SitFile.MtmSit;
import openphotex.mtm.SitFile.SitCourseSegment;
import openphotex.mtm.SitFile.SitFog;
import openphotex.mtm.SitFile.SitOrigin;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class SitFileTest {
    private static Object sit(Fixture f) {
        String title = f.text("title");
        MtmSit sit = SitFile.parseMtmSit(f.bytes(), title, f.number("worldFt"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sit", sit);
        out.put("fogLines", sit.boxes().stream().map(SitFile.SitBox::fog).filter(Objects::nonNull).map(SitFile::formatSitFogLine).toList());
        out.put("trackTypeName", SitFile.sitTrackTypeName(sit.trackTypeCode() == null ? 0 : sit.trackTypeCode(), sit.origin()));
        out.put("extension", SitFile.mtm2SituationExtension(title));
        out.put("v6", SitFile.isMtm2V6Situation(title));
        return out;
    }

    @Test
    void syntheticSits() {
        Fixtures.synthetic("level", "sit", SitFileTest::sit);
    }

    @Test
    void gameSits() {
        Fixtures.games("mtm-sit", SitFileTest::sit);
    }

    @Test
    void lightFogAndHelpers() {
        Fixtures.synthetic("level", "sit-misc", f -> f.caseName().equals("light-fog") ? lightFog(f) : helpers(f));
    }

    private static Object lightFog(Fixture f) {
        List<Object> out = new ArrayList<>();
        for (Object line : f.list("lines")) {
            SitFog fog = SitFile.parseSitFog((String) line);
            out.add(Map.of("light", SitFile.parseSitLight((String) line), "fog", fog, "fogLine", SitFile.formatSitFogLine(fog)));
        }
        return out;
    }

    private static Object helpers(Fixture f) {
        List<String> triplets = f.list("triplets").stream().map(String.class::cast).toList();
        List<String> titles = f.list("titles").stream().map(String.class::cast).toList();
        List<String> typeNames = new ArrayList<>();
        for (double code : new double[] {-1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 1.5}) {
            for (SitOrigin origin : SitOrigin.values()) typeNames.add(SitFile.sitTrackTypeName(code, origin));
        }
        List<String> extensions = new ArrayList<>();
        titles.forEach(t -> extensions.add(SitFile.mtm2SituationExtension(t)));
        return Map.of("feet", triplets.stream().map(SitFile::sitFeetTriplet).toList(),
                "feetV6", triplets.stream().map(t -> SitFile.sitFeetTriplet(t, 16384)).toList(),
                "world", triplets.stream().map(SitFile::sitWorldTriplet).toList(),
                "origins", titles.stream().map(t -> SitFile.detectSitOrigin(List.of("*** VARLOW ***"), t)).toList(),
                "extensions", extensions, "v6", titles.stream().map(SitFile::isMtm2V6Situation).toList(), "typeNames", typeNames);
    }

    @Test
    void levels() {
        Fixtures.synthetic("level", "lvl", f -> SitFile.parseMtmLvl(f.bytes()));
        Fixtures.games("mtm-lvl", f -> SitFile.parseMtmLvl(f.bytes()));
    }

    @Test
    void textureLists() {
        Fixtures.synthetic("level", "tex", f -> SitFile.parseTexList(f.bytes()));
        Fixtures.games("tex-list", f -> SitFile.parseTexList(f.bytes()));
    }

    @Test
    void textureTypes() {
        Fixtures.synthetic("level", "tty", f -> SitFile.parseTty(f.bytes()));
        Fixtures.games("tty", f -> SitFile.parseTty(f.bytes()));
    }

    @Test
    void modernRampValuesAreReadTolerantly() {
        assertArrayEquals(new double[] {150, 100, 100}, SitFile.parseSitModernRamp("150"));
        assertArrayEquals(new double[] {300, 0, 50}, SitFile.parseSitModernRamp("999,-5,50"));
        assertArrayEquals(new double[] {7, 100, 8}, SitFile.parseSitModernRamp(" 7x, ,\t+8"));
        assertArrayEquals(new double[] {100, 100, 100}, SitFile.parseSitModernRamp(""));
    }

    @Test
    void headersFitTheEnginesLineBuffer() {
        assertEquals(78, SitFile.SIT_LIGHT_HEADER.length());
        assertTrue(SitFile.SIT_FOG_HEADER.length() < 80);
    }

    @Test
    void courseSegmentWithoutLimitsTakesTheGamesDefaults() {
        String star = "*********************************************";
        MtmSit sit = SitFile.parseMtmSit(String.join("\r\n", "!ambient sound,track length,weather mask", "3,1000.000000,65535", "*** Course ***",
                "c1Count,course_direction", "2,1", star + " 1", "ctype,cspeed_type", "1,0", "cstart", "1383.5,168.75,4031.5", "cend", "-10.0,167.0,-20.0",
                "cdec_point,cspeed,lastentry", "30.000000,73.293808,0", star + " 3", "cdec_point,cspeed,lastentry", "25.0,72.0,1", star + " 5",
                "&cSpeedLimit,cTrackWidth", "12.5,40.0", "*** Stadium ***", ""), "TEST.SIT");
        SitCourseSegment a = sit.primaryCourse().segments().get(0);
        assertArrayEquals(new double[] {8182, 167, 8172}, a.endFt());
        assertEquals(73.293808, a.cspeed());
        SitCourseSegment b = sit.primaryCourse().segments().get(1);
        assertEquals(0, b.speedLimit());
        assertEquals(32, b.trackWidthFt());
        assertEquals(64, b.trackWidth());
        assertEquals(1, b.lastEntry());
    }

    @Test
    void situationExtensions() {
        assertEquals(List.of("SIT", "SI2", "SI3"), SitFile.MTM2_SITUATION_EXTENSIONS);
        assertEquals("SI3", SitFile.mtm2SituationExtension("WORLD\\CHI1.si3"));
        assertNull(SitFile.mtm2SituationExtension("WORLD\\CHI1.SIX"));
        assertFalse(SitFile.isMtm2V6Situation("WORLD\\CHI1.SI2"));
        assertEquals(SitOrigin.MTM2, SitFile.detectSitOrigin(List.of("!foo"), "WORLD\\CHI1.SI3"));
        assertEquals(SitOrigin.MTM1, SitFile.detectSitOrigin(List.of("!foo"), "WORLD\\CHI1.SIT"));
    }
}

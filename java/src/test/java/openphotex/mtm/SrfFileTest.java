package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import openphotex.internal.Js;
import openphotex.mtm.SrfFile.Srf;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class SrfFileTest {
    private static Object srf(Fixture f) {
        Srf srf = SrfFile.parseSrf(f.bytes());
        List<String> textures = new ArrayList<>();
        for (String n : srf.materials().keySet()) {
            textures.addAll(List.of(n, Js.upper(n), n + ".RAW", n.substring(0, Math.min(15, n.length())) + "XYZ", "." + n));
        }
        textures.addAll(List.of("UNLISTED.RAW", ""));
        List<String> types = new ArrayList<>();
        textures.forEach(t -> types.add(SrfFile.srfTypeOf(srf, t)));
        return Map.of("srf", srf, "textures", textures, "types", types, "codes", SrfFile.SRF_TYPES.stream().map(SrfFile::srfTypeCode).toList());
    }

    @Test
    void synthetic() {
        Fixtures.synthetic("level", "srf", SrfFileTest::srf);
    }

    @Test
    void games() {
        Fixtures.games("srf", SrfFileTest::srf);
    }

    @Test
    void lookups() {
        Srf srf = SrfFile.parseSrf("DECK=wood\r\nROAD = Cement\r\n*=default\r\nPOOL=water2\r\nBAD\r\nX=lava\r\ndeck=metal\r\n");
        assertEquals("metal", SrfFile.srfTypeOf(srf, "DECK"));
        assertEquals("cement", SrfFile.srfTypeOf(srf, "road"));
        assertEquals("default", SrfFile.srfTypeOf(srf, "OTHER"));
        assertEquals(List.of(4, 5, 6), srf.rejected().stream().map(r -> r.line()).toList());
        Srf stems = SrfFile.parseSrf("; comment\r\n# another\r\nROADTEX=cement\r\nVERYLONGTEXTURE=mud\r\nX=water\r\n");
        assertEquals("cement", SrfFile.srfTypeOf(stems, "ROADTEX.RAW"));
        assertEquals("mud", SrfFile.srfTypeOf(stems, "VERYLONGTEXTURENAME2.PNG"));
        assertNull(SrfFile.srfTypeOf(stems, "OTHER.RAW"));
    }
}

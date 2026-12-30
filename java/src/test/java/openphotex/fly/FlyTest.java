package openphotex.fly;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.fly.FlyGlobe.FlyFolder;
import openphotex.fly.FlyGlobe.FlyTextureName;
import openphotex.fly.FlyQuadrant.FlyCellType;
import openphotex.testing.Cases;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** No fixtures cover {@code src/fly}: the expected values here are what the TypeScript returns for the same inputs. */
class FlyTest {
    /** Compare a parser's result, or its error, with the TypeScript's as JSON. */
    private static void check(Function<byte[], Object> parser, String input, String expected) {
        checkBytes(() -> parser.apply(Windows1252.encode(input)), expected);
    }

    private static void checkBytes(Supplier<Object> value, String expected) {
        try {
            Path file = Files.createTempFile("openphotex", ".json");
            Files.writeString(file, expected);
            Object ts = Fixtures.read(file);
            Files.delete(file);
            assertNull(Fixtures.difference(Cases.attempt(value), ts));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void fails(Function<byte[], Object> parser, String input, String code, String message) {
        assertEquals(Cases.map("error", code, "message", message), Cases.attempt(() -> parser.apply(Windows1252.encode(input))));
    }

    @Test
    void scf() {
        check(b -> FlyScenery.parseFlyScf(b, "SCF"), """
            <bgno> ==== BEGIN ====
             <name> ---- name ----
             San Francisco
             <call> ----
             36 43 17.33 N
             123 45 00.00 W
             <caur>
             38 57'32.71"N
             120 56'W
             <ldll>
             35 34 39.87 N
             <ldur>
             40 03 09.29 S
             119 31 52.50 E
             <file>
             sanfran1.epd
             <file>
             sfmodels.epd
            <endo> ==== END ====
            """, """
            {"ok":{"name":"San Francisco","coverage":{"south":36.72148055555556,"west":-123.75,"north":38.95908611111111,
            "east":-120.93333333333334},"load":null,"files":["sanfran1.epd","sfmodels.epd"]}}""");
    }

    @Test
    void tagged() {
        check(b -> FlyTagged.parseFlyTagged(b, "MAP"), """
            stray
            <grid> -- grid --
            2
            <bgno>
            <mpxy>
            100
            77
            <endo>
            <bgno>
            <bgno>
            <a  b>
            <endo>
            <endo>
            <id  >
            mobj2
            <long>x
            <toolong>
            """, """
            {"ok":[{"tag":"grid","values":["2"],"blocks":[[{"tag":"mpxy","values":["100","77"],"blocks":[]}],[{"tag":"","values":[],
            "blocks":[[{"tag":"a  b","values":[],"blocks":[]}]]}]]},{"tag":"id","values":["mobj2"],"blocks":[]},{"tag":"long",
            "values":["<toolong>"],"blocks":[]}]}""");
    }

    @Test
    void taggedErrors() {
        fails(b -> FlyTagged.parseFlyTagged(b, "MAP"), "<name>\nx\n<endo>\n", "Error", "MAP: <endo> without a matching <bgno>");
    }

    @Test
    void sceneryObjects() {
        check(b -> FlyScenery.parseFlySceneryObjects(b, "TEST.S11"), """
            <bgno>
            <wobj>
            mobj
            <bgno>
            <geop>
            37 54'43.8401"N
            122 22'41.5354"W
            139.93359375
            <type>
            mobj
            <flag>
            -2147483339
            <detl>
            1
            <id  >
            mobj2
            <name>
            Blue Gas Tank
            <nmgr>
            <bgno>
            <mdst>
            comp
            GOLD1.BSP
            0
            far
            <endo>
            <mmgr>
            <bgno>
            <simu>
            comp
            <modl>
            comp
            BLUTANK.BIN
            <endo>
            <iang>
            0.000000,0.067196,x
            <endo>
            <wobj>
            becn
            <bgno>
            <geop>
            37 00'00.0"N
            122 00'00.0"W
            <flag>
            2.5e0
            <lens>
            2
            <detl>
            Infinity
            <endo>
            <wobj>
            <bgno>
            <id  >
            broken
            <endo>
            <wobj>
            <endo>
            """, """
            {"ok":{"objects":[{"kind":"mobj","type":"mobj","id":"mobj2","name":"Blue Gas Tank","flag":-2147483339,
            "snapToGround":true,"detail":1,"latitude":37.91217780555555,"longitude":-122.37820427777777,"altitude":139.93359375,
            "orientation":[0,0.067196,0],"models":[{"part":"comp","file":"BLUTANK.BIN","near":null,"far":null},{"part":"comp",
            "file":"GOLD1.BSP","near":0,"far":null}],"lens":null},{"kind":"becn","type":"","id":"","name":"","flag":2.5,
            "snapToGround":false,"detail":null,"latitude":37,"longitude":-122,"altitude":0,"orientation":[0,0,0],"models":[],
            "lens":2}],"warnings":["TEST.S11: object broken has no readable <geop>","TEST.S11: object 2 has no readable <geop>"]}}""");
    }

    private static void angle(Double expected, String text) {
        assertEquals(expected, FlyTagged.parseFlyAngle(text), text);
    }

    @Test
    void angles() {
        angle(36.72148055555556, "36 43 17.33 N");
        angle(37.91217780555555, "37 54'43.8401\"N");
        angle(34.28333333333333, "34 17'N");
        angle(-12.5, "12 30's");
        angle(-1.0333333333333334, "1\u00a02 W");
        angle(1.0425, "1 2.5'3\"  e");
        angle(null, "12 3.N");
        angle(null, "1 2 '' N");
        angle(null, "nonsense");
        angle(null, "1 2 N\u0085");
    }

    @Test
    void globe() {
        assertEquals(-85.19962675344253, FlyGlobe.flyRowLatitude(0), 1e-12);
        assertEquals(-36.721482672476796, FlyGlobe.flyRowLatitude(100), 1e-12);
        assertEquals(-1.40625, FlyGlobe.flyRowLatitude(127), 1e-12);
        assertEquals(0, FlyGlobe.flyRowLatitude(128), 1e-12);
        assertEquals(1.40625, FlyGlobe.flyRowLatitude(129), 1e-12);
        assertEquals(36.721482672476796, FlyGlobe.flyRowLatitude(156), 1e-12);
        assertEquals(70.87123904041738, FlyGlobe.flyRowLatitude(200), 1e-12);
        assertEquals(85.19962675344253, FlyGlobe.flyRowLatitude(256), 1e-12);
        assertEquals("No globe tile row 257.", assertThrows(OpenPhotexException.class, () -> FlyGlobe.flyRowLatitude(257)).getMessage());
        assertEquals(-123.75, FlyGlobe.flyColumnLongitude(168));
        assertEquals(178.59375, FlyGlobe.flyColumnLongitude(127));
        checkBytes(() -> FlyGlobe.flyTileBounds(169, 156), """
            {"ok":{"south":36.721482672476796,"north":37.84866448665776,"west":-122.34375,"east":-120.9375}}""");
        checkBytes(() -> FlyGlobe.flyTileAt(37.8816, -121.9142), """
            {"ok":{"column":169,"row":157,"x":19.549297777778055,"y":1.8982611181280529}}""");
        checkBytes(() -> FlyGlobe.flyTileAt(90, 180), """
            {"ok":{"column":128,"row":255,"x":0,"y":2610.803256909311}}""");
        checkBytes(() -> FlyGlobe.flyTileAt(-90, -180), """
            {"ok":{"column":128,"row":0,"x":0,"y":-2546.803256909311}}""");
        checkBytes(() -> FlyGlobe.flyTileAt(-33.5, 720.5), """
            {"ok":{"column":0,"row":102,"x":22.755555555555556,"y":49.93527736516689}}""");
        checkBytes(() -> FlyGlobe.flyTileAt(Double.NaN, Double.POSITIVE_INFINITY), """
            {"ok":{"column":null,"row":128,"x":null,"y":null}}""");
        assertEquals("D061050", FlyGlobe.flyFolderName(61, 50));
        assertEquals("D0-51234", FlyGlobe.flyFolderName(-5, 1234));
        assertEquals(new FlyFolder(168, 156), FlyGlobe.parseFlyFolderName(" d168156 "));
        assertNull(FlyGlobe.parseFlyFolderName("G00"));
    }

    @Test
    void textureNames() {
        assertEquals(new FlyTextureName(168, 156, 50, 18), FlyGlobe.parseFlyTextureName("DATA\\D168156\\643A9672.RAW"));
        assertEquals(new FlyTextureName(61, 50, 1, 1), FlyGlobe.parseFlyTextureName("24637de1.raw"));
        assertNull(FlyGlobe.parseFlyTextureName("a.b/ffffffff"));
        assertNull(FlyGlobe.parseFlyTextureName("DATA/00000fff.x.raw"));
        assertNull(FlyGlobe.parseFlyTextureName("wt000s1.raw"));
        assertNull(FlyGlobe.parseFlyTextureName("a\n/00000001.raw"));
        assertNull(FlyGlobe.parseFlyTextureName("00001000.RAW"));
    }

    private static String typ(String cell2) {
        List<String> lines = new ArrayList<>(Collections.nCopies(1024, "type:0: 1,1"));
        lines.set(1, "type:1: 2,2");
        lines.set(2, cell2);
        return String.join("\r\n", lines);
    }

    /** Cell i is texture i % 7, with cell 2's sub-textures after it; {@code line} replaces one line. */
    private static String ref(int at, String line) {
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < 1024; i++) lines.add(String.valueOf(i % 7));
        lines.addAll(3, List.of("5 6 ", "-1 4"));
        lines.set(at, line);
        return String.join("\n", lines);
    }

    private static byte[] alt() {
        ByteBuffer out = ByteBuffer.allocate(33 * 33 * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 33 * 33; i++) out.putFloat(i / 2f);
        return out.array();
    }

    /** A quadrant of good files but for {@code file}. */
    private static FlyQuadrant quadrant(String file, Object data) {
        Map<String, Object> files = new HashMap<>(Map.of("alt", alt(), "typ", typ("TYPE: 2 : 2 , 2"), "tex", "2\rwt000s1.raw\r643A9672.RAW",
                "ref", ref(0, "0"), "al2", "1 2 3\n4 5 6\n7 8 9.5\n\n1 1 1\n2 2 2\n3 3 3"));
        files.put(file, data);
        files.replaceAll((k, v) -> v instanceof String s ? Windows1252.encode(s) : v);
        return FlyQuadrant.parseFlyQuadrant((byte[]) files.get("alt"), (byte[]) files.get("typ"), (byte[]) files.get("tex"),
                (byte[]) files.get("ref"), (byte[]) files.get("al2"), "G00");
    }

    @Test
    void quadrant() {
        FlyQuadrant q = quadrant("alt", alt());
        assertEquals(86f, q.heights()[5 * FlyQuadrant.FLY_ALT_SIDE + 7]);
        assertEquals(List.of(new FlyCellType(0, 1), new FlyCellType(1, 2), new FlyCellType(2, 2)), q.cellTypes().subList(0, 3));
        assertEquals(List.of("wt000s1.raw", "643A9672.RAW"), q.textures());
        assertArrayEquals(new int[] {0, 1, 2, 3, 4, 5, 6, 0, 1}, Arrays.copyOf(q.cellTextures(), 9));
        assertArrayEquals(new double[] {5, 6, -1, 4}, q.cellSubTextures()[2]);
        assertNull(q.cellSubTextures()[1]);
        assertNull(q.cellHeights()[0]);
        assertArrayEquals(new float[] {1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9.5f}, q.cellHeights()[1]);
        assertEquals(9, q.cellHeights()[2].length);
    }

    private static void quadrantFails(String file, Object data, String message) {
        assertEquals(message, assertThrows(OpenPhotexException.class, () -> quadrant(file, data)).getMessage());
    }

    @Test
    void quadrantErrors() {
        quadrantFails("alt", new byte[10], "G00.ALT: 10 bytes, expected 4356");
        quadrantFails("tex", "3\na.raw", "G00.TEX: 3 textures promised, 1 found");
        quadrantFails("tex", "-1", "G00.TEX: unreadable texture count \"-1\"");
        quadrantFails("tex", "", "G00.TEX: unreadable texture count \"\"");
        quadrantFails("typ", "type:0: 1,1", "G00.TYP: 1 cells, expected 1024");
        quadrantFails("typ", typ("type:2: 2,3"), "G00.TYP: cell 2 reads \"type:2: 2,3\"");
        quadrantFails("ref", ref(1, "0.5"), "G00.REF: cell 1 expected 1 index(es) on line 2");
        quadrantFails("ref", ref(4, "1"), "G00.REF: cell 2 expected 2 index(es) on line 5");
        quadrantFails("ref", ref(1, "1\n2"), "G00.REF: cell 2 expected 2 index(es) on line 4");
        quadrantFails("al2", "1 2 3\n4 5 6\n7 8", "G00.AL2: cell 1 expected 3 heights on line 3");
        quadrantFails("al2", "", "G00.AL2: cell 1 expected 3 heights on line 1");
        quadrantFails("al2", null, "G00.AL2: cell 1 expected 3 heights on line 1");
    }

    /** Two nodes with a textured triangle each over four vertices, made with the TypeScript's writeBin. */
    private static final String BSP = "PGJnbm8+ADx2YmluPgAwAAAAAAAAAAAAAAAAAAAAAGQAAAAAAAAAAAAAAGQAAAAAAAAAZAAAAAAAAAAAAAAAZAAAPGliaW4+AAQAAAAAAAAAPH"
            + "Jvb3Q+ADxiZ25vPgA8YWJjZD4AAAAAAAAAAAAAAAAAAAAAADxtcmdsPgANAAAAAAAAAEEuUkFXAAAAAAAAAAAAAAApAAAAAwAAAAAAAAAAAP//"
            + "AAAAAAAAAAAAAAAAAAAAAAAAAAABAAAAAAAAAAAAAAACAAAAAAAAAAAA/wAAAAAAPGZybnQ+ADxiZ25vPgA8YWJjZD4AAAAAAAAAAAAAAAAAAA"
            + "AAADxtcmdsPgANAAAAAAAAAEIuUkFXAAAAAAAAAAAAAAApAAAAAwAAAAAAAAAAAP//AAAAAAAAAAAAAAAAAAAAAAAAAAACAAAAAAAAAAAAAAAD"
            + "AAAAAAAAAAAA/wAAAAAAPGVuZG8+ADxlbmRvPgA8ZW5kbz4A";

    @Test
    void bsp() {
        checkBytes(() -> FlyBsp.parseFlyBsp(Base64.getDecoder().decode(BSP), "BSP"), """
            {"ok":{"model":{"kind":"mrgl","signature":20,"magnify":65536,"magnifyRecords":[],"vertexListValid":true,"vertices":[0,0,
            0,25600,0,0,25600,0,25600,0,0,25600],"faces":[{"opcode":41,"offset":92,"mapped":true,"textureName":"A.RAW",
            "textureOpcode":13,"solidColor":0,"material":null,"material2":null,"storedNormal":[0,-65536,0],"magic":0,
            "vertexIndices":[0,1,2],"u":[0,0,0],"v":[0,0,16711680],"oneBased":false},{"opcode":41,"offset":176,"mapped":true,
            "textureName":"B.RAW","textureOpcode":13,"solidColor":0,"material":null,"material2":null,"storedNormal":[0,-65536,0],
            "magic":0,"vertexIndices":[0,2,3],"u":[0,0,0],"v":[0,0,16711680],"oneBased":false}],"materials":[],"materials2":[],
            "frameNames":[],"frameSeconds":null,"incomplete":false,"stopReason":null,"warnings":[]},"nodeCount":2}}""");
    }

    @Test
    void bspErrors() {
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<bgno>\u0000<zzzz>\u0000", "Error", "BSP: unknown tag <zzzz> at 0x7");
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<bgno>\u0000<endo>\u0000", "Error", "BSP: no <vbin> vertex list");
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<bgno>\u0000junk", "Error", "BSP: expected a tag at 0x7");
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<vbin>\u0000\u0001", "Error", "BSP: <vbin> has no length");
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<ibin>\u0000\u0001\u0000\u0000\u0000", "Error", "BSP: <ibin> runs past the end");
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<vbin>\u0000\u0001\u0000\u0000\u0000x", "Error", "BSP: <vbin> is 1 bytes, not whole vertices");
        fails(b -> FlyBsp.parseFlyBsp(b, "BSP"), "<mrgl>\u0000\u0001\u0000\u0000\u0000<endo>\u0000", "Error", "BSP: the <mrgl> at 0x0 does not end in MRGL_EOL");
    }
}

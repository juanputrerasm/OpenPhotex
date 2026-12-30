package openphotex.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.pod.PodArchive;
import openphotex.pod.PodEntry;
import openphotex.pod.PodLookup;
import openphotex.pod.PodParser;
import openphotex.terrain.GroundBoxes.ClrWord;
import openphotex.terrain.GroundBoxes.GroundBox;
import openphotex.terrain.GroundBoxes.GroundBoxCell;
import openphotex.terrain.GroundBoxes.GroundBoxGrids;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class GroundBoxesTest {
    private record Pod(byte[] data, PodArchive archive) {}

    /** The last PODs a companion file was read from. */
    private static final Map<String, Pod> PODS = new LinkedHashMap<>(8, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Pod> eldest) {
            return size() > 2;
        }
    };

    /** Another entry of the fixture's POD, or another loose file. */
    private static byte[] companion(Fixture f, String name) {
        if (!(f.json().get("pod") instanceof String path)) return Fixtures.bytes(Fixtures.games().resolve(name));
        Pod pod;
        synchronized (PODS) {
            pod = PODS.computeIfAbsent(path, k -> {
                byte[] data = Fixtures.bytes(Fixtures.games().resolve(Path.of(k)));
                return new Pod(data, PodParser.parsePod(data));
            });
        }
        PodEntry entry = pod.archive().entries().stream().filter(e -> e.name().equals(name)).findFirst().orElseThrow();
        return PodLookup.readPodEntry(pod.data(), entry);
    }

    private static List<GroundBoxCell> cells(List<GroundBox> boxes) {
        return boxes.stream().map(GroundBox::cell).toList();
    }

    private static Object columns(byte[] ra0, byte[] ra1, byte[] cl0, Fixture f) {
        int gridSize = f.integer("gridSize");
        int heightOffset = f.integer("heightOffset");
        int depth = f.integer("depth");
        List<GroundBox> boxes = GroundBoxes.decodeGroundBoxes(ra0, ra1, cl0, gridSize, heightOffset, depth);
        Function<ToIntFunction<GroundBox>, int[]> column = get -> boxes.stream().mapToInt(get).toArray();
        Function<Function<GroundBox, int[]>, int[]> faces = get -> boxes.stream().flatMapToInt(b -> Arrays.stream(get.apply(b))).toArray();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("count", boxes.size());
        out.put("x", column.apply(GroundBox::x));
        out.put("y", column.apply(GroundBox::y));
        out.put("lower", column.apply(GroundBox::lower));
        out.put("upper", column.apply(GroundBox::upper));
        out.put("midX", column.apply(GroundBox::midX));
        out.put("midY", column.apply(GroundBox::midY));
        out.put("midZ", column.apply(GroundBox::midZ));
        out.put("faceTexture", faces.apply(GroundBox::faceTexture));
        out.put("faceRotation", faces.apply(GroundBox::faceRotation));
        out.put("faceMirror", faces.apply(GroundBox::faceMirror));
        out.put("encoded", GroundBoxes.encodeGroundBoxes(cells(boxes), gridSize, heightOffset, depth));
        return out;
    }

    @Test
    void boxes() {
        Fixtures.synthetic("scenery", "gbox", f -> {
            List<Object> lengths = f.list("lengths");
            int a = (int) Fixtures.number(lengths.get(0));
            int b = a + (int) Fixtures.number(lengths.get(1));
            byte[] ra0 = Arrays.copyOf(f.bytes(), a);
            byte[] ra1 = Arrays.copyOfRange(f.bytes(), a, b);
            byte[] cl0 = lengths.get(2) == null ? null : Arrays.copyOfRange(f.bytes(), b, f.bytes().length);
            return Map.of("boxes", GroundBoxes.decodeGroundBoxes(ra0, ra1, cl0, f.integer("gridSize"), f.integer("heightOffset"), f.integer("depth")),
                    "cols", columns(ra0, ra1, cl0, f));
        });
        Fixtures.games("gbox", f -> columns(companion(f, f.text("lower")), f.bytes(), f.text("faces") == null ? null : companion(f, f.text("faces")), f));
    }

    /** A JavaScript number where the port takes an int, as the bit operations read it. */
    private static int int32(Object number) {
        return Js.toInt32(Fixtures.number(number));
    }

    private static int[] ints(Object list) {
        return ((List<?>) list).stream().mapToInt(GroundBoxesTest::int32).toArray();
    }

    @Test
    void encodedBoxes() {
        Fixtures.synthetic("scenery", "gbox-encode", f -> {
            List<GroundBoxCell> boxes = f.list("boxes").stream().map(o -> (Map<?, ?>) o).map(b -> new GroundBoxCell(Fixtures.number(b.get("x")),
                    Fixtures.number(b.get("y")), Fixtures.number(b.get("lower")), Fixtures.number(b.get("upper")), ints(b.get("faceTexture")),
                    ints(b.get("faceRotation")), ints(b.get("faceMirror")))).toList();
            return GroundBoxes.encodeGroundBoxes(boxes, f.integer("gridSize"), f.integer("heightOffset"), f.integer("depth"));
        });
    }

    @Test
    void clrWords() {
        Fixtures.synthetic("scenery", "clr-word", f -> {
            int word = int32(f.option("word"));
            ClrWord w = GroundBoxes.decodeClrWord(word);
            return Map.of("word", w, "back", GroundBoxes.encodeClrWord(w.texture(), w.mirror(), w.rotation()), "defaults", GroundBoxes.encodeClrWord(word, 0, 0));
        });
        assertEquals(0xD123, GroundBoxes.encodeClrWord(0x123, 1, 3));
    }

    private static Object clrGrid(Fixture f) {
        int[] grid = GroundBoxes.decodeClrGrid(f.bytes(), f.integer("gridSize"));
        Map<String, Object> out = new HashMap<>();
        out.put("grid", grid);
        out.put("bytes", grid == null ? null : GroundBoxes.encodeClrGrid(grid));
        return out;
    }

    @Test
    void clrGrids() {
        Fixtures.synthetic("scenery", "clr-grid", GroundBoxesTest::clrGrid);
        Fixtures.games("clr-grid", GroundBoxesTest::clrGrid);
        Fixtures.synthetic("scenery", "clr-encode", f -> GroundBoxes.encodeClrGrid(ints(f.option("words"))));
    }

    @Test
    void gridSizes() {
        Fixtures.synthetic("scenery", "grid-size", f -> GroundBoxes.checkMtm2GridSize(f.text("name"), f.integer("length"), f.integer("cells")));
        Fixtures.games("grid-size", f -> GroundBoxes.checkMtm2GridSize(f.text("name"), f.bytes().length, f.integer("cells")));
    }

    @Test
    void depths() {
        Fixtures.synthetic("scenery", "gbox-depth", f -> {
            byte[] lower = new byte[f.integer("lower")];
            byte[] upper = new byte[f.integer("upper")];
            List<Object> names = f.list("names");
            return names == null ? GroundBoxes.mtm2GroundBoxDepth(lower, upper, f.integer("cells"))
                    : GroundBoxes.mtm2GroundBoxDepth(lower, upper, f.integer("cells"), (String) names.get(0), (String) names.get(1));
        });
        Fixtures.games("gbox-depth", f -> GroundBoxes.mtm2GroundBoxDepth(companion(f, f.text("lower")), f.bytes(), f.integer("cells"),
                (String) f.list("names").get(0), (String) f.list("names").get(1)));
    }

    @Test
    void heightsInFeet() {
        Fixtures.synthetic("scenery", "gbox-ft", f -> GroundBoxes.mtm2GroundBoxHeightFt(f.number("value"), f.integer("depth"),
                f.number("step") == null ? 128 : f.number("step"), f.number("base") == null ? 0 : f.number("base")));
        assertEquals(1000 / 128.0, GroundBoxes.mtm2GroundBoxHeightFt(1000, 16));
    }

    @Test
    void sixteenBitBoxesRoundTrip() {
        GroundBoxCell box = new GroundBoxCell(400, 300, 1000, 40000, new int[] {1, 2, 3, 4, 5, 6}, new int[] {0, 1, 2, 3, 0, 1}, new int[] {0, 0, 1, 1, 2, 3});
        GroundBoxGrids grids = GroundBoxes.encodeGroundBoxes(List.of(box), 512, 0, 16);
        GroundBox back = GroundBoxes.decodeGroundBoxes(grids.ra0(), grids.ra1(), grids.cl0(), 512, 0, 16).get(0);
        assertEquals(List.of(400, 300, 1000, 40000), List.of(back.x(), back.y(), back.lower(), back.upper()));
        assertArrayEquals(box.faceMirror(), back.faceMirror());
        String message = assertThrows(OpenPhotexException.class, () -> GroundBoxes.encodeGroundBoxes(List.of(box), 512, 0, 8)).getMessage();
        assertTrue(message.contains("8-bit"), message);
    }
}

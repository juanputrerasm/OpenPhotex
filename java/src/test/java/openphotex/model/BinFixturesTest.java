package openphotex.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class BinFixturesTest {
    private static final List<String> BINS = List.of("bin-basic", "bin-cycle", "bin-unknown-op", "bin-past-end", "bin-facet-last",
            "bin-bad-vertices", "bin-one-based", "bin-zero-magnify", "bin-truncated", "bin-lwo", "bin-animated", "bin-short");

    @Test
    void bin() {
        for (String name : BINS) Fixtures.synthetic("media", name, f -> BinParser.parseBin(f.bytes()));
        Fixtures.games("bin", f -> BinParser.parseBin(f.bytes()));
    }

    @Test
    void collSoup() {
        for (String name : BINS) Fixtures.synthetic("media", name + "-soup", f -> CollSoup.binBytesCollisionSoup(f.bytes()));
        Fixtures.games("coll-soup", f -> CollSoup.binBytesCollisionSoup(f.bytes()));
    }

    // ---- test/bin.test.ts, what the fixtures leave out

    /** Little-endian words; a String is a 32-byte name. */
    private static byte[] words(Object... values) {
        ByteBuffer out = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN);
        for (Object value : values) {
            if (value instanceof Integer i) out.putInt(i);
            else if (value instanceof int[] list) for (int i : list) out.putInt(i);
            else out.put(Arrays.copyOf(((String) value).getBytes(StandardCharsets.US_ASCII), 32));
        }
        return Arrays.copyOf(out.array(), out.position());
    }

    private static int[] quad(int opcode) {
        return new int[] {opcode, 4, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 2, 2, 2, 3, 3, 3};
    }

    @Test
    void secondVertexListTextureCycleAndOpacity() {
        BinModel bin = BinParser.parseBin(words(Mrgl.MAGNIFY, 65536,
                Mrgl.VLIST, 0, 5, new int[] {0, 0, 0, 2, 0, 0, 4, 0, 0, 6, 0, 0, 8, 0, 0},
                Mrgl.TEXTURECYCLE, 0, 2, 0, 0x400, 0, 0, "rotor1.raw", "rotor2.raw",
                Mrgl.VLIST, 0, 4, new int[] {10, 1, 1, 12, 1, 1, 14, 1, 1, 16, 1, 1},
                Mrgl.OPACITY, 0x4000, quad(Mrgl.ZXFACETTMAP), new int[] {Mrgl.FACET, 3, 0, 0, 0, 0, 0, 1, 4},
                quad(Mrgl.UZFACETTTMAP), quad(Mrgl.ZXFACETTMAP), Mrgl.EOL));
        assertEquals(false, bin.incomplete());
        assertEquals(27, bin.vertices().length);
        assertEquals(10, bin.vertices()[15]);
        BinModel.Face rotor = bin.faces().get(0);
        assertArrayEquals(new int[] {5, 6, 7, 8}, rotor.vertexIndices());
        assertEquals(List.of("rotor1.raw", "rotor2.raw"), rotor.textureFrames());
        assertEquals(1 / 64.0, rotor.textureFrameSeconds());
        assertEquals(64 / 255.0, rotor.opacity());
        assertArrayEquals(new int[] {5, 6, 4}, bin.faces().get(1).vertexIndices());
        assertNull(bin.faces().get(2).opacity());
        assertNull(bin.faces().get(3).opacity(), "a see-through facet puts the opacity back");
    }

    /** A slot past the first list leaves a gap no face may use; a slot out of range is read and dropped. */
    @Test
    void secondVertexListSlots() {
        BinModel bin = BinParser.parseBin(words(Mrgl.MAGNIFY, 1, Mrgl.VLIST, 0, 1, 0, 0, 0,
                Mrgl.VLIST, 3, 2, 1, 1, 1, 2, 2, 2, Mrgl.VLIST, Integer.MAX_VALUE, 1, 9, 9, 9,
                new int[] {Mrgl.FACET, 3, 0, 0, 0, 0, 0, 3, 4}, new int[] {Mrgl.FACET, 3, 0, 0, 0, 0, 0, 1, 4}, Mrgl.EOL));
        assertEquals(false, bin.incomplete());
        assertEquals(9, bin.vertices().length);
        assertEquals(1, bin.faces().size());
        assertArrayEquals(new int[] {0, 1, 2}, bin.faces().get(0).vertexIndices());
    }

    /** Each record the walk steps over, whole and cut short. */
    @Test
    void strides() {
        int[][] records = {
            {Mrgl.ILIST, 0, 0, 7, 7, 7}, {Mrgl.TLIST, 0, 2, 7, 7, 7, 7}, {Mrgl.CLIST, 0, 2, 7, 7}, {Mrgl.OUTLINE, 2, 7, 7},
            {Mrgl.ORDER, 7, 7, 7, 7, 7, 7}, {Mrgl.JUMP, 7}, {Mrgl.ZBUFFERPOLY, 7, 7}, {Mrgl.SCALL, 7}, {Mrgl.TCALL, 7, 7, 7, 7},
            {Mrgl.ICALL, 7, 7, 7, 7, 7, 7, 7}, {Mrgl.ORGIN, 7, 7, 7}, {Mrgl.TFACET, 1, 7, 7, 7, 7, 7},
            {Mrgl.FFACETTMAP, 1, 7, 7, 7, 7, 7, 7, 7}, Arrays.copyOf(new int[] {Mrgl.NORMALMAP}, 18),
            Arrays.copyOf(new int[] {Mrgl.KEYFRAME}, 86),
        };
        for (int[] record : records) {
            int[] head = {Mrgl.MAGNIFY, 1, Mrgl.VLIST, 0, 1, 0, 0, 0};
            BinModel whole = BinParser.parseBin(words(head, record, Mrgl.MAGNIFY, 5, Mrgl.EOL));
            assertNull(whole.stopReason(), "record " + record[0]);
            assertEquals(List.of(5), whole.magnifyRecords(), "record " + record[0]);
            assertEquals(true, BinParser.parseBin(words(head, Arrays.copyOf(record, record.length - 1))).incomplete(), "record " + record[0]);
        }
    }
}

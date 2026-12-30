package openphotex.evo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class EvoTrkFixturesTest {
    @Test
    void trk() {
        Fixtures.Port port = f -> Map.of("isEvo", EvoTrkParser.isEvoTrk(f.bytes()), "trk", EvoTrkParser.parseEvoTrk(f.bytes(), f.text("name")));
        Fixtures.synthetic("evo", "trk", port);
        Fixtures.games("evo-trk", port);
    }

    /** No fixture calls evo/text directly; the world readers' do. Expected values are the TypeScript's. */
    @Test
    void text() {
        assertEquals(List.of("a ", "", "\u2026b", "c", ""), EvoText.splitEvoLines(new byte[] {'a', ' ', '\r', '\n', '\n', (byte) 0x85, 'b', '\r', 'c', '\n'}));
        assertEquals(List.of(""), EvoText.splitEvoLines(new byte[0]));
        assertEquals("cast !x", EvoText.evoLabel("\t %$! cast !x\u00a0"));
        assertEquals("", EvoText.evoLabel(null));
        assertArrayEquals(new double[] {1, -0.5, 200, 3}, EvoText.evoNumbers(" 1, -.5x,,2e2, Infinity,abc,3,"));
        assertArrayEquals(new double[0], EvoText.evoNumbers(""));
        assertArrayEquals(new double[0], EvoText.evoNumbers(null));
        assertEquals("AUSTART.SMF", EvoText.evoUnquote(" \"AUSTART.SMF\" "));
        assertEquals("\"", EvoText.evoUnquote("\""));
        assertEquals("", EvoText.evoUnquote("\"\""));
        assertEquals("", EvoText.evoUnquote(null));
        assertEquals(new EvoText.EvoFieldLine("1,2", "pos // more"), EvoText.evoFieldLine(" 1,2 // pos // more"));
        assertEquals(new EvoText.EvoFieldLine("x", null), EvoText.evoFieldLine(" x "));
    }
}

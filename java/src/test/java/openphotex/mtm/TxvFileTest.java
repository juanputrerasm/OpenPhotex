package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.mtm.TxvFile.TxvLine;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class TxvFileTest {
    private static Object run(Fixture f) {
        if (f.bytes() == null) {
            String text = f.text("text");
            List<TxvLine> lines = TxvFile.parseTxv(text);
            return Map.of("lines", lines, "written", TxvFile.writeTxv(lines), "engine", TxvFile.parseTxvAsEngine(text));
        }
        List<TxvLine> lines = TxvFile.parseTxv(f.bytes());
        Map<String, Object> set = Cases.map("terrainGrid", "spline", "NEWKEY", 1.5, "tool", null, "10", "ten", "2", 2e21, "Tool", "again");
        return Cases.map("lines", lines, "engine", TxvFile.parseTxvAsEngine(f.bytes()), "info", TxvFile.readTxvInfo(lines),
                "v6", Cases.attempt(() -> TxvFile.readTxvV6(lines)), "usesV6", TxvFile.txvUsesV6Keys(lines),
                "ambience", TxvFile.readTxvAmbience(lines), "written", TxvFile.writeTxv(lines),
                "writtenSi3", Cases.attempt(() -> TxvFile.writeTxv(lines, "WORLD\\X.SI3")),
                "writtenSi2", Cases.attempt(() -> TxvFile.writeTxv(lines, "x.si2")), "set", TxvFile.setTxvValues(lines, set));
    }

    @Test
    void synthetic() {
        Cases.area("level", "txv", TxvFileTest::run);
    }

    @Test
    void games() {
        Fixtures.games("txv", TxvFileTest::run);
    }

    @Test
    void setValues() {
        Cases.area("level", "txv-set", f -> {
            List<TxvLine> lines = Inputs.list(TxvLine.class, f.option("lines"));
            List<Object> out = new ArrayList<>();
            for (Object pairs : f.list("cases")) {
                Map<String, Object> values = new LinkedHashMap<>();
                for (Object pair : (List<?>) pairs) values.put((String) ((List<?>) pair).get(0), ((List<?>) pair).get(1));
                out.add(TxvFile.setTxvValues(lines, values));
            }
            return out;
        });
    }

    @Test
    void situations() {
        Cases.area("level", "txv-write", f -> {
            Map<String, Object> out = new LinkedHashMap<>();
            for (String track : List.of("v6", "classic")) {
                List<TxvLine> lines = Inputs.list(TxvLine.class, f.option(track));
                out.put(track, f.list("situations").stream().map(s -> Cases.attempt(() -> TxvFile.writeTxv(lines, (String) s))).toList());
            }
            return out;
        });
    }

    @Test
    void noFile() {
        assertNull(TxvFile.readTxvAmbience(null));
        assertEquals("TXV: a .SI3 track needs DATA\\<stem>.TXV with formatVersion=6",
                assertThrows(OpenPhotexException.class, () -> TxvFile.readTxvV6(null)).getMessage());
    }
}

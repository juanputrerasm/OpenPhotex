package openphotex.cpr;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.Map;
import openphotex.cpr.CprGarage.CprPitStop;
import openphotex.cpr.CprGarage.CprSetup;
import openphotex.testing.Cases;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** {@link CprGarage} against its cases in the group "evo". */
class CprGarageTest {
    private static Object run(CprSetup setup) {
        String written = setup == null ? null : CprGarage.writeCprGarage(setup);
        return Cases.map("setup", setup, "written", written, "reparsed", written == null ? null : CprGarage.parseCprGarage(written));
    }

    @Test
    void setups() {
        Fixtures.synthetic("evo", "garage", f -> run(f.bytes() == null ? CprGarage.parseCprGarage(f.text("text")) : CprGarage.parseCprGarage(f.bytes())));
        Fixtures.games("cpr-garage", f -> run(CprGarage.parseCprGarage(f.bytes())));
    }

    private static CprSetup setup(Map<?, ?> json) throws ReflectiveOperationException {
        RecordComponent[] components = CprSetup.class.getRecordComponents();
        Class<?>[] types = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            Object v = json.get(components[i].getName());
            values[i] = types[i] == double[].class ? Fixtures.doubles(v) : types[i] == double.class ? (Object) Fixtures.number(v)
                    : ((List<?>) v).stream().map(s -> (Map<?, ?>) s).map(s -> new CprPitStop(Fixtures.number(s.get("lapMin")),
                            Fixtures.number(s.get("lapMax")), Fixtures.number(s.get("fuel")), Fixtures.number(s.get("type")))).toList();
        }
        return CprSetup.class.getDeclaredConstructor(types).newInstance(values);
    }

    @Test
    void written() {
        Fixtures.synthetic("evo", "garage-write", f -> {
            CprSetup setup = setup((Map<?, ?>) f.option("setup"));
            if (f.caseName().equals("stock")) assertNull(Fixtures.difference(CprGarage.defaultCprSetup(), f.option("setup")));
            return CprGarage.writeCprGarage(setup);
        });
    }

    @Test
    void aCloneSharesNothing() {
        CprSetup stock = CprGarage.defaultCprSetup();
        CprSetup copy = CprGarage.cloneCprSetup(stock);
        assertEquals(CprGarage.writeCprGarage(stock), CprGarage.writeCprGarage(copy));
        copy.gearRatio()[0] = 1;
        copy.mirrorAngles()[0] = 1;
        copy.pitStops().add(new CprPitStop(1, 2, 3, 4));
        assertEquals(19, stock.gearRatio()[0]);
        assertEquals(20, stock.mirrorAngles()[0]);
        assertEquals(0, stock.pitStops().size());
    }
}

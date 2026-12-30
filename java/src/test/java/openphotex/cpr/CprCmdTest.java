package openphotex.cpr;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import openphotex.cpr.CprCmd.CmdModel;
import openphotex.cpr.CprCmd.CmdPart;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.truck.TruckCommon.Vec3;
import org.junit.jupiter.api.Test;

class CprCmdTest {
    private static List<List<int[]>> triangles(CmdPart part) {
        double[] v = part.vertices();
        return part.faces().stream().map(face -> CprCmd.cmdFaceTriangles(face.corners().stream()
                .map(c -> new Vec3(v[c.vertexIndex() * 3], v[c.vertexIndex() * 3 + 1], v[c.vertexIndex() * 3 + 2])).toList())).toList();
    }

    private static Object cmd(Fixture f) {
        CmdModel model = CprCmd.parseCprCmd(f.bytes(), f.text("name"));
        return Cases.map("model", model, "triangles", model.parts().stream().map(CprCmdTest::triangles).toList(),
                "wings", CprCmd.cmdWingPackages(model.parts().stream().map(CmdPart::name).toList()));
    }

    @Test
    void models() {
        Fixtures.synthetic("cpr-track", "cmd", Cases.sameMessage(CprCmdTest::cmd));
        Fixtures.games("cpr-cmd", CprCmdTest::cmd);
    }

    @Test
    void faces() {
        Fixtures.synthetic("cpr-track", "faces", f -> {
            List<Object> out = new ArrayList<>();
            for (Object points : f.list("input")) {
                out.add(CprCmd.cmdFaceTriangles(((List<?>) points).stream().map(p -> (Map<?, ?>) p)
                        .map(p -> new Vec3(Fixtures.number(p.get("x")), Fixtures.number(p.get("y")), Fixtures.number(p.get("z")))).toList()));
            }
            return out;
        });
    }

    @Test
    void wings() {
        Fixtures.synthetic("cpr-track", "wings", f -> {
            List<Object> out = new ArrayList<>();
            for (Object names : f.list("input")) out.add(CprCmd.cmdWingPackages(((List<?>) names).stream().map(String.class::cast).toList()));
            return out;
        });
    }
}

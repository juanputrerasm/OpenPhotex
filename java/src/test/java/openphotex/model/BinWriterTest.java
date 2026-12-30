package openphotex.model;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** Against {@code scripts/rust-fixtures/bin-truck-write.mjs}. */
class BinWriterTest {
    private static Double number(Object value) {
        return value == null ? null : (Double) Fixtures.number(value);
    }

    private static Integer integer(Object value) {
        return value == null ? null : (Integer) (int) Fixtures.number(value);
    }

    private static int[] ints(Object list) {
        return list == null ? null : ((List<?>) list).stream().mapToInt(v -> (int) Fixtures.number(v)).toArray();
    }

    private static double[] doubles(Object list) {
        return list == null ? null : Fixtures.doubles(list);
    }

    private static BinWriter.BinWriteGroup group(Map<?, ?> g) {
        BinWriter.BinWriteMaterial material = g.get("material") instanceof Map<?, ?> m
                ? new BinWriter.BinWriteMaterial((long) Fixtures.number(m.get("flags")), number(m.get("reflectivity")), number(m.get("fresnelBias")),
                        number(m.get("fresnelStrength")), number(m.get("baseAlpha")), number(m.get("specPower")), number(m.get("emissive")),
                        doubles(m.get("tint")), integer(m.get("alphaRef")), integer(m.get("translucency")))
                : null;
        BinWriter.BinWriteMaterial2 material2 = g.get("material2") instanceof Map<?, ?> m
                ? new BinWriter.BinWriteMaterial2((long) Fixtures.number(m.get("flags2")), number(m.get("normalStrength")), ints(m.get("reserved")))
                : null;
        List<BinWriter.BinWriteFace> faces = ((List<?>) g.get("faces")).stream().map(f -> (Map<?, ?>) f)
                .map(f -> new BinWriter.BinWriteFace(ints(f.get("vertexIndices")), doubles(f.get("u")), doubles(f.get("v")))).toList();
        return new BinWriter.BinWriteGroup((String) g.get("texture"), integer(g.get("opcode")), material, material2, faces);
    }

    @Test
    void binWrite() {
        Fixtures.synthetic("bin-truck-write", "bin-write", f -> {
            Map<?, ?> model = (Map<?, ?>) f.option("model");
            Double magnify = number(model.get("magnify"));
            List<BinWriter.BinWriteGroup> groups = ((List<?>) model.get("groups")).stream().map(g -> group((Map<?, ?>) g)).toList();
            return BinWriter.writeBin(new BinWriter.BinWriteModel(magnify == null ? null : (Long) magnify.longValue(), doubles(model.get("vertices")), groups));
        });
    }

    /** The plugin's {@code asGroups}. */
    private static List<BinWriter.BinWriteGroup> asGroups(BinModel model) {
        List<BinWriter.BinWriteGroup> groups = new ArrayList<>();
        BinModel.Face last = null;
        for (BinModel.Face face : model.faces()) {
            if (last == null || !face.textureName().equals(last.textureName()) || face.opcode() != last.opcode()
                    || !Objects.equals(face.material(), last.material()) || !Objects.equals(face.material2(), last.material2())) {
                groups.add(new BinWriter.BinWriteGroup(face.textureName(), face.opcode(),
                        face.material() == null ? null : BinWriter.BinWriteMaterial.of(model.materials().get(face.material())),
                        face.material2() == null ? null : BinWriter.BinWriteMaterial2.of(model.materials2().get(face.material2())), new ArrayList<>()));
            }
            groups.get(groups.size() - 1).faces().add(BinWriter.BinWriteFace.of(face));
            last = face;
        }
        return groups;
    }

    @Test
    void binRewrite() {
        Fixtures.games("bin-rewrite", f -> {
            BinModel model = BinParser.parseBin(f.bytes());
            return BinWriter.writeBin(new BinWriter.BinWriteModel(model.magnify() == null ? null : (Long) model.magnify().longValue(), model.vertices(), asGroups(model)));
        });
    }

    @Test
    void normalsAndPlaneTerms() {
        int[] square = {0, 0, 0, 256, 0, 0, 256, 0, 256, 0, 0, 256};
        assertArrayEquals(new int[] {0, -65536, 0}, BinWriter.binFaceNormal(square, new int[] {0, 1, 2}));
        assertArrayEquals(new int[] {0, 65536, 0}, BinWriter.binFaceNormal(square, new int[] {0, 2, 1}));
        assertNull(BinWriter.binFaceNormal(square, new int[] {0, 0, 1}));
        assertEquals(65536 * 512, BinWriter.binPlaneTerm(new int[] {0, 65536, 0}, new int[] {0, 0, 0, 256, 512, 0}, 1));
    }
}

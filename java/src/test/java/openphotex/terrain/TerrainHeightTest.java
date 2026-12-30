package openphotex.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;
import openphotex.terrain.TerrainHeight.CellSplit;
import openphotex.terrain.TerrainHeight.HeightGrid;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class TerrainHeightTest {
    private static Integer integer(Object v) {
        return v == null ? null : (Integer) (int) Fixtures.number(v);
    }

    private static Object samples(Fixture f) {
        Map<?, ?> g = (Map<?, ?>) f.option("grid");
        HeightGrid grid = new HeightGrid(integer(g.get("gridSize")), integer(g.get("rawBytesPerCell")), (Double) g.get("heightDivisor"),
                (Double) g.get("heightUnitScale"));
        List<double[]> points = f.list("points").stream().map(Fixtures::doubles).toList();
        ToDoubleFunction<double[]> cell = p -> TerrainHeight.heightAtCell(grid, f.bytes(), Math.floor(p[0]), Math.floor(p[1]));
        return Map.of("cells", points.stream().mapToDouble(cell).toArray(),
                "fixed", points.stream().mapToDouble(p -> TerrainHeight.heightAtPoint(grid, f.bytes(), p[0], p[1], CellSplit.FIXED)).toArray(),
                "checkerboard", points.stream().mapToDouble(p -> TerrainHeight.heightAtPoint(grid, f.bytes(), p[0], p[1], CellSplit.CHECKERBOARD)).toArray());
    }

    private static Object misc(Fixture f) {
        List<Double> triangle = new ArrayList<>();
        for (Object o : f.list("triangle")) {
            List<?> t = (List<?>) o;
            double[] v = Fixtures.doubles(t.subList(0, 6));
            triangle.add(TerrainHeight.cellTriangleHeight(v[0], v[1], v[2], v[3], v[4], v[5], (Boolean) t.get(6)));
        }
        List<Boolean> diagonal = new ArrayList<>();
        for (Object o : f.list("diagonal")) {
            double[] d = Fixtures.doubles(o);
            for (CellSplit split : CellSplit.values()) diagonal.add(TerrainHeight.cellUsesOtherDiagonal(d[0], d[1], split));
        }
        byte[] row = {5, 6, 7};
        byte[] raw = {1, 2, 3};
        return Map.of("triangle", triangle, "diagonal", diagonal,
                "legacy", Arrays.stream(Fixtures.doubles(f.option("legacy"))).map(v -> TerrainHeight.legacyWholeHeight16((int) v)).toArray(),
                "noRaw", List.of(TerrainHeight.heightAtCell(null, null, 1, 1), TerrainHeight.heightAtPoint(null, null, 1.5, 1.5, CellSplit.FIXED)),
                "defaults", List.of(TerrainHeight.heightAtCell(null, row, 1, 0), TerrainHeight.heightAtPoint(null, row, 0.5, 0.25, CellSplit.FIXED),
                        TerrainHeight.heightAtCell(new HeightGrid(null, null, null, null), new byte[0], 3, 3)),
                "samples", List.of(TerrainHeight.decodeHeightSample(raw, 1, 2, null, 1), TerrainHeight.decodeHeightSample(raw, 2, 2, 64.0, 2),
                        TerrainHeight.decodeHeightSample(raw, 5, 1, null, 1), TerrainHeight.decodeHeightSample(raw, 0.5, 1, null, 1)));
    }

    @Test
    void synthetic() {
        Fixtures.synthetic("level", "height", f -> f.caseName().equals("misc") ? misc(f) : samples(f));
    }

    @Test
    void games() {
        Fixtures.games("height-sample", TerrainHeightTest::samples);
    }

    @Test
    void checkerboardSplit() {
        byte[] raw = {0, 0, 4, 0, 8, 8, 0, 0, 0};
        HeightGrid grid = new HeightGrid(3, null, null, null);
        assertEquals(4, TerrainHeight.heightAtPoint(grid, raw, 1.5, 0.5, CellSplit.FIXED));
        assertEquals(6, TerrainHeight.heightAtPoint(grid, raw, 1.5, 0.5, CellSplit.CHECKERBOARD));
    }
}

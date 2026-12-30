package openphotex.evo;

import static openphotex.testing.Cases.map;
import static openphotex.testing.Cases.sameMessage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.IntSupplier;
import java.util.stream.IntStream;
import openphotex.evo.EvoAiLines.CourseRun;
import openphotex.evo.EvoAiLines.EvoAiLine;
import openphotex.evo.EvoVegFile.EvoVeg;
import openphotex.evo.EvoVegFile.MinDistanceSquared;
import openphotex.evo.EvoVegFile.VegSize;
import openphotex.evo.EvoVegetation.EvoTreeField;
import openphotex.evo.EvoVegetation.EvoTreeFieldValues;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** The Evo world readers against the group "evo-world", and the parts list against its cases of "evo". */
class EvoWorldFixturesTest {
    /** The synthetic cases of {@code handler}, then the game files of {@code kind}; errors must have the same message. */
    private static void check(String handler, String kind, Fixtures.Port port) {
        synthetic(handler, port);
        Fixtures.games(kind, sameMessage(port));
    }

    private static void synthetic(String handler, Fixtures.Port port) {
        Fixtures.synthetic("evo-world", handler, sameMessage(port));
    }

    @Test
    void parts() {
        Fixtures.synthetic("evo", "parts", f -> f.text("text") != null ? EvoParts.parseEvoParts(f.text("text")) : EvoParts.parseEvoParts(f.bytes()));
        Fixtures.games("evo-parts", f -> EvoParts.parseEvoParts(f.bytes()));
    }

    @Test
    void sit() {
        check("sit", "evo-sit", f -> {
            boolean evo = EvoSitFile.isEvoSit(f.bytes());
            return map("isEvo", evo, "sit", evo ? EvoSitFile.parseEvoSit(f.bytes(), f.text("name")) : null);
        });
        synthetic("track-type", f -> Arrays.stream(Fixtures.doubles(f.option("input"))).mapToObj(EvoSitFile::evoTrackTypeName).toList());
    }

    @Test
    void smf() {
        check("smf", "evo-smf", f -> {
            SmfFile.SmfModel model = SmfFile.parseSmf(f.bytes(), f.text("name"));
            List<String> textures = new ArrayList<>();
            for (SmfFile.SmfGroup g : model.groups()) textures.add(SmfFile.smfTextureReference(g.material().textureName()));
            return map("isSmf", SmfFile.isSmfModel(f.bytes()), "model", model, "textures", textures);
        });
        synthetic("smf-texture", f -> {
            List<String> out = new ArrayList<>();
            for (Object name : f.list("input")) out.add(SmfFile.smfTextureReference((String) name));
            return out;
        });
    }

    @Test
    void lvlWatTex() {
        check("lvl", "evo-lvl", f -> EvoLvlFile.parseEvoLvl(f.bytes(), f.text("name")));
        check("wat", "evo-wat", f -> EvoLvlFile.parseEvoWat(f.bytes(), f.text("name")));
        check("tex", "evo-tex", f -> EvoTexFile.parseEvoTex(f.bytes(), f.text("name")));
    }

    @Test
    void veg() {
        check("veg", "evo-veg", f -> {
            EvoVeg veg = EvoVegFile.parseEvoVeg(f.bytes(), f.text("name"));
            List<EvoVegFile.EvoTree> first = veg.trees().stream().limit(50).toList();
            return map("veg", veg, "yaw", first.stream().map(t -> EvoVegFile.evoTreeYaw(t.value())).toList(),
                    "slot", first.stream().map(t -> EvoVegFile.evoTreeSlot(t.index())).toList());
        });
    }

    @Test
    void rtdSdw() {
        check("rtd", "evo-rtd", f -> {
            byte[] rtd = EvoVegetation.parseEvoRtd(f.bytes());
            List<double[]> probes = IntStream.range(0, 64).mapToObj(k -> new double[] {k * 977.3 % 9000 - 300, k * 613.7 % 8500}).toList();
            return map("rtd", rtd, "shade", rtd == null ? null : probes.stream().map(p -> EvoVegetation.evoShadeAt(rtd, p[0], p[1])).toList(),
                    "probes", probes);
        });
        check("sdw", "evo-sdw", f -> EvoVegetation.parseEvoSdw(f.bytes()));
    }

    @Test
    void randAndGrass() {
        synthetic("rand", f -> {
            IntSupplier rand = EvoVegetation.evoRand(f.integer("input"));
            return IntStream.generate(rand).limit(20).toArray();
        });
        synthetic("grass", f -> {
            Map<?, ?> input = (Map<?, ?>) f.option("input");
            List<VegSize> sizes = ((List<?>) input.get("sizes")).stream().map(s -> (Map<?, ?>) s)
                    .map(s -> new VegSize(Fixtures.number(s.get("min")), Fixtures.number(s.get("max")), 0)).toList();
            return sizes.isEmpty() ? EvoVegetation.evoGrassPattern()
                    : EvoVegetation.evoGrassPattern(sizes, (long) Fixtures.number(input.get("seed")));
        });
        synthetic("grass-count", f -> IntStream.range(0, 6).boxed()
                .flatMap(c -> List.of(EvoVegetation.evoGrassCount(c, false), EvoVegetation.evoGrassCount(c, true)).stream()).toList());
        synthetic("grass-index", f -> List.of(EvoVegetation.evoGrassIndex(0, 0, 0), EvoVegetation.evoGrassIndex(5, 9, 17),
                EvoVegetation.evoGrassIndex(31, 7, 7), EvoVegetation.evoGrassIndex(3, -1, -9)));
    }

    /** The {@code treeField} of scripts/rust-fixtures/evo-world.mjs. */
    private record Field(boolean unblocked) implements EvoTreeField {
        @Override
        public double heightAt(double x, double z) {
            return (x * 0.01 + z * 0.02) % 300;
        }

        @Override
        public double vegClassAt(double x, double z) {
            return (Math.floor(x / 32) + Math.floor(z / 32)) % 4;
        }

        @Override
        public boolean blocked(double x, double z) {
            return !unblocked && x > 4000 && x < 4200;
        }
    }

    @Test
    void trees() {
        synthetic("trees", f -> {
            Map<?, ?> input = (Map<?, ?>) f.option("input");
            Map<?, ?> v = (Map<?, ?>) input.get("values");
            Map<?, ?> d = (Map<?, ?>) v.get("minDistanceSquared");
            EvoTreeFieldValues values = new EvoTreeFieldValues((Double) v.get("waterLevelFt"), Fixtures.number(v.get("maxTrees")),
                    Fixtures.number(v.get("treeLine")),
                    new MinDistanceSquared(Fixtures.number(d.get("dense")), Fixtures.number(d.get("medium")), Fixtures.number(d.get("sparse"))),
                    Fixtures.doubles(v.get("biasY")));
            return EvoVegetation.evoGenerateTrees(new Field(Boolean.TRUE.equals(input.get("unblocked"))), values,
                    (long) Fixtures.number(input.get("seed")));
        });
    }

    private record Run(double[] start, double[] end) implements CourseRun {}

    @Test
    void aiLines() {
        check("aiLine", "evo-ai-line", f -> EvoAiLines.parseEvoAiLine(f.bytes()));
        synthetic("ai-name", f -> {
            List<Object> out = new ArrayList<>();
            for (Object c : f.list("input")) {
                List<?> pair = (List<?>) c;
                out.add(EvoAiLines.matchEvoAiLineName((String) pair.get(0), (String) pair.get(1)));
            }
            return out;
        });
        synthetic("lap-runs", f -> {
            Map<?, ?> input = (Map<?, ?>) f.option("input");
            List<Run> runs = ((List<?>) input.get("runs")).stream().map(r -> (Map<?, ?>) r)
                    .map(r -> new Run(Fixtures.doubles(r.get("start")), Fixtures.doubles(r.get("end")))).toList();
            List<EvoAiLine> lines = ((List<?>) input.get("lines")).stream().map(l -> (List<?>) ((Map<?, ?>) l).get("points"))
                    .map(points -> new EvoAiLine("", "", points.stream().map(Fixtures::doubles).toList(), new double[0])).toList();
            return List.of(EvoAiLines.lapRuns(runs, lines).size(), EvoAiLines.lapRuns(runs, List.of()).size(),
                    EvoAiLines.lapRuns(runs.subList(0, 2), lines).size());
        });
    }

    @Test
    void scripts() {
        check("script", "evo-script", f -> EvoScripts.parseEvoScript(f.bytes(), f.text("name")));
    }

    @Test
    void lite() {
        check("lte", "evo-lte", f -> {
            boolean lite = EvoLteFile.isEvoLite(f.bytes());
            String name = f.text("name") == null ? "short.lte" : f.text("name");
            return map("isLite", lite, "lite", lite ? EvoLteFile.parseEvoLte(f.bytes(), name) : null);
        });
        synthetic("lzw", f -> EvoLteFile.decodeEvoLzw(f.bytes()));
    }
}

package openphotex.mtm;

import static openphotex.testing.Cases.attempt;
import static openphotex.testing.Cases.map;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import openphotex.mtm.MtmHeights.Mtm2Heights;
import openphotex.mtm.MtmHeights.Mtm2PngHeights;
import openphotex.mtm.MtmHeights.Mtm2V6HeightOptions;
import openphotex.mtm.MtmHeights.Mtm2V6Heights;
import openphotex.terrain.TerrainSpline;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.texture.PngWriter;
import org.junit.jupiter.api.Test;

/** The spline and height fixtures of the {@code level} group (scripts/rust-fixtures/level.mjs). */
class HeightsTest {
    private static int[] middle(int[] v) {
        return Arrays.copyOfRange(v, Math.max(0, (v.length >> 1) - 512), Math.min(v.length, (v.length >> 1) + 512));
    }

    private static int[] u16(byte[] bytes) {
        int[] out = new int[bytes.length / 2];
        for (int i = 0; i < out.length; i++) out[i] = bytes[2 * i] & 0xFF | (bytes[2 * i + 1] & 0xFF) << 8;
        return out;
    }

    private static Object heights(Fixture f) {
        Mtm2Heights h = MtmHeights.decodeMtm2Heights(f.bytes(), f.text("terrainGrid"));
        int[] grid = middle(h.fine() != null ? h.fine() : h.coarse());
        return map("heights", h, "engineFt", MtmHeights.mtm2EngineHeightsFt(grid), "feet", MtmHeights.mtm2HeightsToFeet(grid));
    }

    private static Object heightPng(Fixture f) {
        Mtm2PngHeights h = MtmHeights.decodeMtm2HeightPng(f.bytes(), f.text("terrainGrid"));
        return map("heights", h, "engineFt", MtmHeights.mtm2EngineHeightsFt(middle(h.fine() != null ? h.fine() : h.coarse())));
    }

    private static Object v6(Fixture f) {
        Mtm2V6Heights h = MtmHeights.decodeMtm2V6Heights(f.bytes(),
                new Mtm2V6HeightOptions(f.text("name"), f.integer("cells"), f.number("step"), f.number("base"), f.text("terrainGrid")));
        return map("heights", h, "h128", MtmHeights.mtm2V6HeightsH128(h.coarse(), h.step(), h.base()),
                "ft", MtmHeights.mtm2V6HeightsFt(middle(h.fine() != null ? h.fine() : h.coarse()), h.step(), h.base()));
    }

    @Test
    void spline() {
        Cases.area("level", "spline", f -> {
            if (!f.kind().equals("spline.seg")) return TerrainSpline.terrainSplineExpand(u16(f.bytes()), f.integer("size"));
            return f.list("inputs").stream().map(Fixtures::doubles)
                    .map(p -> TerrainSpline.terrainSplineSeg((int) p[0], (int) p[1], (int) p[2], (int) p[3], (int) p[4])).toList();
        });
    }

    @Test
    void syntheticHeights() {
        Cases.area("level", "heights", HeightsTest::heights);
        Cases.area("level", "heights-png", HeightsTest::heightPng);
        Cases.area("level", "heights-v6", HeightsTest::v6);
    }

    @Test
    void modes() {
        Cases.synthetic("level", "heights-misc.modes"::equals, f -> {
            List<Object> modes = new ArrayList<>();
            for (Object length : f.list("lengths")) {
                for (Object key : f.list("keys")) {
                    modes.add(attempt(() -> MtmHeights.resolveMtm2TerrainMode((long) Fixtures.number(length), (String) key)));
                }
            }
            return map("keys", f.list("keys").stream().map(k -> MtmHeights.parseTerrainGridKey((String) k)).toArray(), "modes", modes);
        });
    }

    @Test
    void writers() {
        int[] samples = {0, 1, 255, 65535};
        int[] edges = {0, 1, 2, 3, 65535, 32768};
        Cases.synthetic("level", "heights-misc.writer"::equals, f -> {
            double[] feet = Fixtures.doubles(f.list("feet"));
            double[] raw = Fixtures.doubles(f.list("rawSamples"));
            List<Object> raws = new ArrayList<>(List.of(attempt(() -> MtmHeights.encodeMtm2HeightRaw16(Arrays.copyOf(raw, 4)))));
            for (int i = 4; i < raw.length; i++) {
                double v = raw[i];
                raws.add(attempt(() -> MtmHeights.encodeMtm2HeightRaw16(new double[] {0, v})));
            }
            return map(
                    "ranges", f.list("ranges").stream().map(Fixtures::doubles)
                            .map(r -> attempt(() -> MtmHeights.mtm2V6StepAndBase(r[0], r[1]))).toList(),
                    "samples", List.of(new double[] {128, 0}, new double[] {64, 0}, new double[] {1, 0}, new double[] {3, 0}, new double[] {2, 1})
                            .stream().map(p -> attempt(() -> MtmHeights.mtm2V6SamplesFromFt(feet, p[0], p[1]))).toList(),
                    "raw", raws,
                    "h128", List.of(new double[] {128, 0}, new double[] {1, 32767}, new double[] {16, 5.5}, new double[] {5, 0})
                            .stream().map(p -> attempt(() -> MtmHeights.mtm2V6HeightsH128(samples, p[0], p[1]))).toList(),
                    "ft", List.of(new double[] {128, 0}, new double[] {1, 32767}, new double[] {16, 5.5})
                            .stream().map(p -> attempt(() -> MtmHeights.mtm2V6HeightsFt(samples, p[0], p[1]))).toList(),
                    "engine", MtmHeights.mtm2EngineHeightsFt(edges),
                    "toFeet", MtmHeights.mtm2HeightsToFeet(edges));
        });
    }

    @Test
    void gameHeights() {
        Fixtures.games("mtm2-heights", HeightsTest::heights);
        Fixtures.games("mtm2-height-png", HeightsTest::heightPng);
        Fixtures.games("mtm2-v6-heights", HeightsTest::v6);
    }

    @Test
    void writtenHeightsReadBack() {
        int[] samples = MtmHeights.mtm2V6SamplesFromFt(new double[] {12, 12.03125, 1821}, 32, 12);
        assertArrayEquals(new int[] {0, 1, 57888}, samples);
        assertArrayEquals(new float[] {12, 12.03125f, 1821}, MtmHeights.mtm2V6HeightsFt(samples, 32, 12));
        assertEquals(new MtmHeights.Mtm2V6StepAndBase(32, 12), MtmHeights.mtm2V6StepAndBase(12, 1821));
        int[] grid = new int[512 * 512];
        for (int i = 0; i < grid.length; i++) grid[i] = i * 31 & 0xFFFF;
        assertArrayEquals(grid, MtmHeights.decodeMtm2V6Heights(MtmHeights.encodeMtm2HeightRaw16(grid),
                new Mtm2V6HeightOptions("DATA\\A.RAW", 512, null, null, null)).coarse());
        assertArrayEquals(grid, MtmHeights.decodeMtm2V6Heights(PngWriter.encodeGreyPng(grid, 512, 512),
                new Mtm2V6HeightOptions("DATA\\A.PNG", 512, null, null, null)).coarse());
    }

    private static String fnv1a64(byte[] bytes) {
        long h = 0xcbf29ce484222325L;
        for (byte b : bytes) h = (h ^ b & 0xFF) * 0x100000001b3L;
        return String.format("%016x", h);
    }

    /** terrainspline.c's own vectors, where a Traxx source tree is present (TRAXX_SRC). */
    @Test
    void splineVectors() throws Exception {
        String traxx = System.getenv("TRAXX_SRC");
        Path dir = (traxx != null ? Path.of(traxx) : Path.of(System.getProperty("user.home"), "dev/Traxx_OnGoing_Updates"))
                .resolve("tools/terrainspline_vectors");
        if (!Files.exists(dir.resolve("expected.txt"))) return;
        int checked = 0;
        for (String line : Files.readAllLines(dir.resolve("expected.txt"), java.nio.charset.StandardCharsets.ISO_8859_1)) {
            if (line.isBlank() || line.startsWith("#")) continue;
            String[] parts = line.trim().split("\\s+");
            byte[] bytes = Fixtures.bytes(dir.resolve(parts[0] + ".in.raw"));
            assertEquals(parts[1], fnv1a64(bytes), parts[0] + " input");
            assertEquals(parts[2], fnv1a64(MtmHeights.encodeMtm2HeightRaw16(TerrainSpline.terrainSplineExpand(u16(bytes)))), parts[0] + " output");
            checked++;
        }
        System.out.println("spline vectors checked: " + checked);
    }

    /** The 64-bit arithmetic against unbounded integers over the range the Javadoc promises. */
    @Test
    void splineSegmentsAreExact() {
        java.util.Random random = new java.util.Random(5);
        for (int i = 0; i < 20000; i++) {
            int[] p = new int[4];
            for (int j = 0; j < 4; j++) p[j] = i % 2 == 0 ? (random.nextBoolean() ? 131072 : -131072) + random.nextInt(9) - 4 : random.nextInt(262144) - 131072;
            for (int j = 0; j < 4; j++) p[j] = Math.max(-131072, Math.min(131072, p[j]));
            for (int k = 1; k <= 3; k++) {
                assertEquals(exact(p, k), TerrainSpline.terrainSplineSeg(p[0], p[1], p[2], p[3], k), Arrays.toString(p) + " " + k);
            }
        }
    }

    private static int exact(int[] p, int k) {
        long[] n = {0, 0};
        long[] q = {1, 1};
        for (int s = 0; s < 2; s++) {
            long a = (long) p[s + 1] - p[s];
            long b = (long) p[s + 2] - p[s + 1];
            if (a * b <= 0) continue;
            n[s] = 2 * a * b * Long.signum(b);
            q[s] = Math.abs(a + b);
        }
        long[][] weights = {{54, 9, 10, -3}, {32, 8, 32, -8}, {10, 3, 54, -9}};
        long[] w = weights[k - 1];
        BigInteger q1 = BigInteger.valueOf(q[0]);
        BigInteger q2 = BigInteger.valueOf(q[1]);
        BigInteger total = BigInteger.valueOf(w[0] * p[1] + w[2] * p[2]).multiply(q1).multiply(q2)
                .add(BigInteger.valueOf(w[1]).multiply(BigInteger.valueOf(n[0])).multiply(q2))
                .add(BigInteger.valueOf(w[3]).multiply(BigInteger.valueOf(n[1])).multiply(q1));
        BigInteger den = q1.multiply(q2).shiftLeft(6);
        BigInteger[] parts = total.shiftLeft(1).add(den).divideAndRemainder(den.shiftLeft(1));
        long value = parts[0].longValueExact() - (parts[1].signum() < 0 ? 1 : 0);
        return (int) Math.max(0, Math.min(65535, value));
    }
}

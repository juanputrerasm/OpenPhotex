package openphotex.evo;

import static openphotex.evo.EvoFields.emptyToNull;
import static openphotex.evo.EvoFields.integer;
import static openphotex.evo.EvoFields.line;
import static openphotex.evo.EvoFields.real;

import java.util.ArrayList;
import java.util.List;
import openphotex.internal.Js;

/**
 * 4x4 Evolution 2's .VEG v6: a level's tree and grass settings, then one {@code treeGrid} block of trees for each 512 ft
 * sector. Ports {@code src/evo/veg.ts}.
 */
public final class EvoVegFile {
    private EvoVegFile() {}

    /** Sectors per world side, the most trees one sector holds, and a sector's side in feet. */
    public static final int EVO_TREE_SECTORS = 16;
    public static final int EVO_TREES_PER_SECTOR = 100;
    public static final int EVO_TREE_SECTOR_FT = 512;

    private static final int TREE_MODEL_SLOTS = 4;

    /**
     * One tree, in Evo world units.
     *
     * @param value its yaw in 1/256 turns ({@link #evoTreeYaw})
     * @param sector x {@code sector % 16}, z {@code sector >> 4}
     * @param index its place in the sector's block, which picks the model ({@link #evoTreeSlot})
     */
    public record EvoTree(double x, double y, double z, double value, int sector, int index) {}

    /** The square of the least distance between trees, by vegetation class. */
    public record MinDistanceSquared(double dense, double medium, double sparse) {}

    public record TreeSize(double sizeX, double sizeY, double biasY) {}

    public record VegSize(double min, double max, double bias) {}

    public record VegColor(double min, double max, double scrub) {}

    /**
     * A parsed .VEG. Names are upper case, null when empty or absent.
     *
     * @param whackTrees read and never used by the game
     */
    public record EvoVeg(
            String sourceName, double version, double maxTrees, List<String> treeModels, String treeTexture, double treeLine,
            MinDistanceSquared minDistanceSquared, List<TreeSize> treeSizes, double whackTrees, String grassTexture,
            List<VegSize> vegSizes, VegColor color, List<EvoTree> trees, int gridCount, List<String> warnings) {}

    /** A tree's yaw about the vertical axis, radians, from its stored byte. */
    public static double evoTreeYaw(double value) {
        return Js.toUint8(value) * (Math.PI / 128);
    }

    /** A tree's model slot, 0 to 3, from its index in its sector. */
    public static int evoTreeSlot(int index) {
        return index & 3;
    }

    public static EvoVeg parseEvoVeg(byte[] bytes, String sourceName) {
        List<String> lines = EvoFields.trimmedLines(bytes);
        double version = 6;
        double maxTrees = 0;
        List<String> treeModels = new ArrayList<>();
        String treeTexture = null;
        double treeLine = 0;
        double dense = 0;
        double medium = 0;
        double sparse = 0;
        List<TreeSize> treeSizes = new ArrayList<>();
        double whackTrees = 0;
        String grassTexture = null;
        List<VegSize> vegSizes = new ArrayList<>();
        VegColor color = null;

        int i = 0;
        for (; i < lines.size() && !lines.get(i).equals("treeGrid"); i++) {
            String value = line(lines, i + 1);
            switch (lines.get(i)) {
                case "Version" -> version = integer(value);
                case "maxTrees" -> maxTrees = integer(value);
                case "treeTex" -> treeTexture = name(value);
                case "treeLine" -> treeLine = real(value);
                case "treeMinDist2 Dense" -> dense = real(value);
                case "treeMinDist2 Medium" -> medium = real(value);
                case "treeMinDist2 Sparse" -> sparse = real(value);
                case "whackTrees" -> whackTrees = integer(value);
                case "grassTexture" -> grassTexture = name(value);
                case "vegiColorMin,vegiColorMax,scrubColor" -> {
                    double[] v = EvoText.evoNumbers(value);
                    if (v.length == 3) color = new VegColor(v[0], v[1], v[2]);
                }
                case "treeModel" -> {
                    for (int m = 1; m <= TREE_MODEL_SLOTS; m++) {
                        String model = name(line(lines, i + m));
                        if (model != null) treeModels.add(model);
                    }
                    i += TREE_MODEL_SLOTS - 1;
                }
                case "treeSizeX,treeSizeY,treeBiasY" -> {
                    for (double[] v : triples(lines, i + 1)) treeSizes.add(new TreeSize(v[0], v[1], v[2]));
                    i += TREE_MODEL_SLOTS - 1;
                }
                case "vegMinSize,vegMaxSize,vegBias" -> {
                    for (double[] v : triples(lines, i + 1)) vegSizes.add(new VegSize(v[0], v[1], v[2]));
                    i += TREE_MODEL_SLOTS - 1;
                }
                default -> {
                    continue;
                }
            }
            i++;
        }

        List<EvoTree> trees = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int gridCount = 0;
        for (; i < lines.size(); i++) {
            if (!lines.get(i).equals("treeGrid")) continue;
            double declared = integer(line(lines, i + 1));
            int sector = gridCount++;
            if (!(declared >= 0 && declared < 1 << 20)) {
                warnings.add(sourceName + ": implausible treeGrid count " + line(lines, i + 1));
                break;
            }
            int count = (int) declared;
            for (int t = 0; t < count; t++) {
                double[] v = EvoText.evoNumbers(line(lines, i + 2 + t));
                if (v.length == 4) trees.add(new EvoTree(v[0], v[1], v[2], v[3], sector, t));
                else warnings.add(sourceName + ": malformed tree record in grid " + gridCount);
            }
            i += 1 + count;
        }
        return new EvoVeg(sourceName, version, maxTrees, treeModels, treeTexture, treeLine, new MinDistanceSquared(dense, medium, sparse),
                treeSizes, whackTrees, grassTexture, vegSizes, color, trees, gridCount, warnings);
    }

    private static String name(String value) {
        return value == null ? null : emptyToNull(Js.upper(value));
    }

    /** The lines of the four slots from {@code from} on that hold three numbers. */
    private static List<double[]> triples(List<String> lines, int from) {
        List<double[]> out = new ArrayList<>();
        for (int m = 0; m < TREE_MODEL_SLOTS; m++) {
            double[] v = EvoText.evoNumbers(line(lines, from + m));
            if (v.length == 3) out.add(v);
        }
        return out;
    }
}

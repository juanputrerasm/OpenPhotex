package openphotex.evo;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import openphotex.evo.EvoVegFile.EvoTree;
import openphotex.evo.EvoVegFile.MinDistanceSquared;
import openphotex.evo.EvoVegFile.VegSize;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * 4x4 Evolution's shade map (.RTD), shadow overlay (.SDW), grass table and generated trees, as 4x4 Evolution 2 builds
 * them. Ports {@code src/evo/vegetation.ts}.
 */
public final class EvoVegetation {
    private EvoVegetation() {}

    /** A .RTD is a square bitmask of this side, a bit per 8 ft square, least significant bit first. */
    public static final int EVO_RTD_SIZE = 1024;
    public static final int EVO_RTD_BYTES = EVO_RTD_SIZE * EVO_RTD_SIZE / 8;
    public static final int EVO_RTD_CELL_FT = 8;
    /** The terrain's vertex light in shade. */
    public static final double EVO_SHADE_LIGHT = 0.35;
    /** .SDW words: no shadow, and a value the game keeps without replacing it. */
    public static final int EVO_SDW_NONE = 0x8000;
    public static final int EVO_SDW_KEEP = 0x4000;

    private static final int SDW_CELLS = 256 * 256;

    /** The seed the game gives rand() before drawing the grass table. */
    public static final int EVO_GRASS_SEED = 873;
    public static final int EVO_GRASS_TUFTS = 2048;

    private static final int RAND_MAX = 32767;

    /** Per tuft: offset in the cell (ft), half-size (ft) and slot (0..3, the grass texture's quadrant). */
    public record EvoGrassPattern(float[] x, float[] z, float[] size, byte[] slot) {}

    /** The ground {@link #evoGenerateTrees} plants on. Points are in feet. */
    public interface EvoTreeField {
        double heightAt(double x, double z);

        /** The vegetation class (0..3) of the terrain cell under a point. */
        double vegClassAt(double x, double z);

        /** Whether a point lies inside a level object's box (the game widens each by 20 ft). */
        default boolean blocked(double x, double z) {
            return false;
        }
    }

    /**
     * The .VEG values trees are generated with, or the game's defaults when a level has none.
     *
     * @param waterLevelFt null without water
     * @param biasY treeBiasY per slot
     */
    public record EvoTreeFieldValues(Double waterLevelFt, double maxTrees, double treeLine, MinDistanceSquared minDistanceSquared, double[] biasY) {}

    /** A copy of a .RTD's shade map, or null when it is not 131,072 bytes. */
    public static byte[] parseEvoRtd(byte[] bytes) {
        return bytes.length == EVO_RTD_BYTES ? bytes.clone() : null;
    }

    /** Whether (x, z), in feet, is in shade; the map repeats with the world. */
    public static boolean evoShadeAt(byte[] rtd, double x, double z) {
        int cx = Js.toInt32(Math.floor(x / EVO_RTD_CELL_FT)) & (EVO_RTD_SIZE - 1);
        int cz = Js.toInt32(Math.floor(z / EVO_RTD_CELL_FT)) & (EVO_RTD_SIZE - 1);
        int bit = cx + cz * EVO_RTD_SIZE;
        return (Bytes.at(rtd, bit >> 3, 0) >> (bit & 7) & 1) == 1;
    }

    /** The shadow words of a .SDW, indices into the whole .TEX list, rows along z; null when it is not 256 x 256 words. */
    public static int[] parseEvoSdw(byte[] bytes) {
        if (bytes.length != SDW_CELLS * 2) return null;
        int[] out = new int[SDW_CELLS];
        for (int i = 0; i < out.length; i++) out[i] = Bytes.u16(bytes, i * 2L);
        return out;
    }

    /** The game's C library rand(), 0..32767; {@code seed} is taken modulo 2^32. */
    public static IntSupplier evoRand(long seed) {
        return new IntSupplier() {
            private int next = (int) seed;

            @Override
            public int getAsInt() {
                next = next * 1103515245 + 12345;
                return next >>> 16 & 0x7FFF;
            }
        };
    }

    /** {@link #evoGrassPattern(List, long)} without sizes: slots, and sizes uniform in [2, 4], of the first pass. */
    public static EvoGrassPattern evoGrassPattern() {
        return evoGrassPattern(List.of(), EVO_GRASS_SEED);
    }

    /**
     * The 2,048-tuft table. Offsets are the game's; with {@code vegSizes} (a .VEG's) slots and sizes are drawn again from
     * them with {@code seed}, as the game does unseeded.
     */
    public static EvoGrassPattern evoGrassPattern(List<VegSize> vegSizes, long seed) {
        EvoGrassPattern out = new EvoGrassPattern(
                new float[EVO_GRASS_TUFTS], new float[EVO_GRASS_TUFTS], new float[EVO_GRASS_TUFTS], new byte[EVO_GRASS_TUFTS]);
        IntSupplier rand = evoRand(EVO_GRASS_SEED);
        eachTuft(i -> {
            out.x[i] = (float) (rand.getAsInt() * 32 / (double) RAND_MAX);
            out.z[i] = (float) (rand.getAsInt() * 32 / (double) RAND_MAX);
            out.size[i] = (float) (rand.getAsInt() * 2 / (double) RAND_MAX + 2);
            out.slot[i] = (byte) (rand.getAsInt() & 3);
        });
        if (!vegSizes.isEmpty()) {
            IntSupplier again = evoRand(seed);
            eachTuft(i -> {
                int slot = again.getAsInt() & 3;
                VegSize s = vegSizes.get(slot < vegSizes.size() ? slot : 0);
                out.slot[i] = (byte) slot;
                out.size[i] = (float) ((s.max() - s.min()) * again.getAsInt() / RAND_MAX + s.min());
            });
        }
        return out;
    }

    /** The tufts in the order the game draws them: tuft, then cell row, then cell column. */
    private static void eachTuft(IntConsumer fill) {
        for (int t = 0; t < 32; t++) for (int z = 0; z < 8; z++) for (int x = 0; x < 8; x++) fill.accept(evoGrassIndex(t, x, z));
    }

    /** Tufts a cell of vegetation class {@code vegClass} draws. A long, as a class of 31 wraps like the TypeScript's. */
    public static long evoGrassCount(double vegClass, boolean highDetail) {
        if (!(vegClass > 0)) return 0;
        long n = 1 << Js.toInt32(vegClass);
        return highDetail ? Math.min(32, n * 4) : n;
    }

    /** The pattern index of tuft {@code t} of the cell at (cx, cz), cells of 32 ft. */
    public static int evoGrassIndex(int t, int cx, int cz) {
        return t + 32 * (cx & 7) + 256 * (cz & 7);
    }

    private record Planted(double x, double y, double z, int value) {}

    /** Trees generated for a level without a .VEG, in sector order like a .VEG's. */
    public static List<EvoTree> evoGenerateTrees(EvoTreeField field, EvoTreeFieldValues values, long seed) {
        IntSupplier rand = evoRand(seed);
        int side = EvoVegFile.EVO_TREE_SECTORS;
        List<List<Planted>> sectors = new ArrayList<>();
        for (int i = 0; i < side * side; i++) sectors.add(new ArrayList<>());
        double water = values.waterLevelFt() == null ? 0 : values.waterLevelFt();
        for (int k = 0; k < values.maxTrees(); k++) {
            double x = rand.getAsInt() * 8191 / (double) RAND_MAX;
            double z = rand.getAsInt() * 8191 / (double) RAND_MAX;
            double h = field.heightAt(x, z);
            if (!(h < values.treeLine())) continue;
            double vegClass = field.vegClassAt(x, z);
            if (!(vegClass > 0) || h < water + 1 || field.blocked(x, z)) continue;
            double min2 = spacing(values.minDistanceSquared(), vegClass);
            if (!(min2 > 0)) continue;
            List<Planted> list = sectors.get(sector(x) + sector(z) * side);
            if (list.size() >= EvoVegFile.EVO_TREES_PER_SECTOR) continue;
            if (list.stream().anyMatch(t -> (z - t.z) * (z - t.z) + (x - t.x) * (x - t.x) < min2)) continue;
            double bias = EvoFields.at(values.biasY(), list.size() & 3, 0);
            double y = (0 - bias) * rand.getAsInt() / RAND_MAX + bias + h;
            list.add(new Planted(x, y, z, rand.getAsInt() & 0xFF));
        }
        List<EvoTree> trees = new ArrayList<>();
        for (int s = 0; s < sectors.size(); s++) {
            List<Planted> list = sectors.get(s);
            for (int i = 0; i < list.size(); i++) {
                Planted t = list.get(i);
                trees.add(new EvoTree(t.x, t.y, t.z, t.value, s, i));
            }
        }
        return trees;
    }

    private static double spacing(MinDistanceSquared d, double vegClass) {
        if (vegClass == EvoTexFile.EVO_VEG_CLASS_SPARSE) return d.sparse();
        if (vegClass == EvoTexFile.EVO_VEG_CLASS_MEDIUM) return d.medium();
        return vegClass == EvoTexFile.EVO_VEG_CLASS_DENSE ? d.dense() : 0;
    }

    private static int sector(double at) {
        return Math.min(EvoVegFile.EVO_TREE_SECTORS - 1, (int) (at / EvoVegFile.EVO_TREE_SECTOR_FT));
    }
}

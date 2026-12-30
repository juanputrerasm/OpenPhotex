package openphotex.mtm;

import java.util.Arrays;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.terrain.TerrainSpline;
import openphotex.texture.Png;
import openphotex.texture.Png.PngSamples;

/**
 * MTM2 track heights: the original 8-bit grid, Community Patch 4's 16-bit ones and track format version 6's. Ports
 * {@code src/mtm/heights.ts}. Grids hold unsigned 16-bit values as {@code int}, rows along Z.
 *
 * <pre>
 * DATA\&lt;stem&gt;.RAW   samples            mode
 *     65,536         u8  256 x 256      classic8   32 ft cells
 *    131,072         u16 256 x 256      classic16  32 ft cells, or spline (terrainGrid=spline): expanded to 8 ft
 *  2,097,152         u16 1024 x 1024    fine       8 ft cells
 * </pre>
 *
 * <p>16-bit samples count 1/128 ft; a byte b is {@code b << 8}. CART Precision Racing's terrain has the same length and
 * another scale: use this only for MTM2 levels.
 */
public final class MtmHeights {
    private MtmHeights() {}

    /** How a height file is read. {@code toString} gives the TypeScript spelling. */
    public enum Mtm2TerrainMode {
        CLASSIC8, CLASSIC16, SPLINE, FINE;

        @Override
        public String toString() {
            return Js.lower(name());
        }
    }

    /** {@link Mtm2TerrainMode} in track format version 6, where all samples are 16-bit. */
    public enum Mtm2V6TerrainMode {
        CLASSIC, SPLINE, FINE;

        @Override
        public String toString() {
            return Js.lower(name());
        }
    }

    /** 16-bit height units per foot. */
    public static final int MTM2_H16_PER_FT = 128;
    public static final int MTM2_RAW_LENGTH_8BIT = 65536;
    public static final int MTM2_RAW_LENGTH_16BIT = 131072;
    public static final int MTM2_RAW_LENGTH_FINE = 2097152;
    /** Fine-grid spacing in feet (the coarse grid is 32 ft). */
    public static final int MTM2_FINE_CELL_FT = 8;

    /**
     * The heights of an MTM2 track, in 1/128 ft units.
     *
     * @param coarse 256 x 256 corner heights (for fine: every fourth fine point)
     * @param fine 1024 x 1024 at 8 ft for spline (expanded) and fine; null for the 32 ft modes
     * @param warning set when the .TXV key and the file disagree, else null
     */
    public record Mtm2Heights(Mtm2TerrainMode mode, int[] coarse, int[] fine, String warning) {}

    /** {@link Mtm2Heights} of a height PNG, with its bit depth, 8 or 16. */
    public record Mtm2PngHeights(Mtm2TerrainMode mode, int[] coarse, int[] fine, String warning, int bitDepth) {}

    /** The mode a height file is read in, and why it is not the one asked for (else null). */
    public record ResolvedTerrainMode(Mtm2TerrainMode mode, String warning) {}

    /** A .TXV {@code terrainGrid} value: classic, spline, fine, "unknown" for another, null when absent or blank. */
    public static String parseTerrainGridKey(String value) {
        if (value == null) return null;
        String v = Js.lower(Js.trim(value));
        return switch (v) {
            case "" -> null;
            case "classic", "spline", "fine" -> v;
            default -> "unknown";
        };
    }

    /**
     * The terrain mode for a height file of {@code length} bytes and a .TXV {@code terrainGrid} value (may be null).
     *
     * @throws OpenPhotexException ({@code RangeError}) for a length no MTM2 height file has
     */
    public static ResolvedTerrainMode resolveMtm2TerrainMode(long length, String terrainGrid) {
        String key = parseTerrainGridKey(terrainGrid);
        if (length == MTM2_RAW_LENGTH_FINE) {
            String warning = key == null || key.equals("fine") ? null
                    : key.equals("unknown") ? "unknown terrainGrid value \"" + terrainGrid + "\": the height file is 1024 x 1024, read as a Full Map"
                    : "terrainGrid=" + key + " but the height file is 1024 x 1024: read as a Full Map";
            return new ResolvedTerrainMode(Mtm2TerrainMode.FINE, warning);
        }
        if (length != MTM2_RAW_LENGTH_8BIT && length != MTM2_RAW_LENGTH_16BIT) {
            throw OpenPhotexException.range("MTM2 height file is " + length
                    + " bytes; expected 65536 (8-bit 256x256), 131072 (16-bit 256x256) or 2097152 (16-bit 1024x1024)");
        }
        Mtm2TerrainMode base = length == MTM2_RAW_LENGTH_16BIT ? Mtm2TerrainMode.CLASSIC16 : Mtm2TerrainMode.CLASSIC8;
        if (key == null) return new ResolvedTerrainMode(base, null);
        return switch (key) {
            case "spline" -> new ResolvedTerrainMode(Mtm2TerrainMode.SPLINE, null);
            case "fine" -> new ResolvedTerrainMode(base, "terrainGrid=fine but the height file is 256 x 256: read as a 32 ft grid");
            case "unknown" -> new ResolvedTerrainMode(base, "unknown terrainGrid value \"" + terrainGrid + "\": read as a 32 ft grid");
            default -> new ResolvedTerrainMode(base, null);
        };
    }

    private static int[] u16le(byte[] bytes) {
        int[] out = new int[bytes.length / 2];
        for (int i = 0; i < out.length; i++) out[i] = bytes[2 * i] & 0xFF | (bytes[2 * i + 1] & 0xFF) << 8;
        return out;
    }

    /** Every fourth point of every fourth row of a {@code 4 size} square grid. */
    private static int[] coarseOfFine(int[] fine, int size) {
        int[] coarse = new int[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) coarse[z * size + x] = fine[16 * z * size + 4 * x];
        }
        return coarse;
    }

    private static Mtm2Heights finish(ResolvedTerrainMode resolved, int[] samples) {
        Mtm2TerrainMode mode = resolved.mode();
        return switch (mode) {
            case FINE -> new Mtm2Heights(mode, coarseOfFine(samples, 256), samples, resolved.warning());
            case SPLINE -> new Mtm2Heights(mode, samples, TerrainSpline.terrainSplineExpand(samples), resolved.warning());
            default -> new Mtm2Heights(mode, samples, null, resolved.warning());
        };
    }

    /**
     * Decode {@code DATA\<stem>.RAW} of an MTM2 track.
     *
     * @param terrainGrid the .TXV value, or null
     * @throws OpenPhotexException ({@code RangeError}) for a length no MTM2 height file has
     */
    public static Mtm2Heights decodeMtm2Heights(byte[] bytes, String terrainGrid) {
        ResolvedTerrainMode resolved = resolveMtm2TerrainMode(bytes.length, terrainGrid);
        if (bytes.length != MTM2_RAW_LENGTH_8BIT) return finish(resolved, u16le(bytes));
        int[] coarse = new int[bytes.length];
        for (int i = 0; i < coarse.length; i++) coarse[i] = (bytes[i] & 0xFF) << 8;
        return finish(resolved, coarse);
    }

    /** The first channel of a PNG, 8-bit samples as {@code b << 8}. */
    private static int[] greySamples(PngSamples png) {
        int[] out = new int[png.width() * png.height()];
        int shift = png.bitDepth() == 8 ? 8 : 0;
        for (int i = 0; i < out.length; i++) out[i] = png.samples()[i * png.channels()] << shift;
        return out;
    }

    /**
     * Decode a Community Patch 4 height PNG (.TXV {@code terrainHeights}): grey or grey + alpha (ignored), 8 or 16 bits, 256
     * or 1024 square. A 1024 image is fine; a 256 one classic16, or spline when {@code terrainGrid} says so.
     *
     * @throws OpenPhotexException ({@code RangeError}) for any other PNG
     */
    public static Mtm2PngHeights decodeMtm2HeightPng(byte[] bytes, String terrainGrid) {
        PngSamples png = Png.decodePngSamples(bytes);
        if (png.colorType() != 0 && png.colorType() != 4) {
            throw OpenPhotexException.range("height PNG must be greyscale (RGB and palette images are refused, as the engine does)");
        }
        if (png.bitDepth() < 8) throw OpenPhotexException.range("png: bit depth " + png.bitDepth() + " is not supported");
        if (png.width() != png.height() || (png.width() != 256 && png.width() != 1024)) {
            throw OpenPhotexException.range("height PNG is " + png.width() + " x " + png.height() + "; expected 256 x 256 or 1024 x 1024");
        }
        boolean full = png.width() == 1024;
        ResolvedTerrainMode resolved = resolveMtm2TerrainMode(full ? MTM2_RAW_LENGTH_FINE : MTM2_RAW_LENGTH_16BIT, terrainGrid);
        Mtm2Heights h = finish(resolved, greySamples(png));
        String warning = h.warning() == null && full && png.bitDepth() == 8 ? "Full Map height PNG is 8-bit: 2 ft height steps only" : h.warning();
        return new Mtm2PngHeights(h.mode(), h.coarse(), h.fine(), warning, png.bitDepth());
    }

    /**
     * Heights in feet as the Community Patch 4 engine holds them: {@code v >> 1} in 1/64 ft, which drops the lowest bit. This
     * is what a game should drive on; for spline pass the expanded grid.
     */
    public static float[] mtm2EngineHeightsFt(int[] v) {
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = (v[i] >> 1) / 64f;
        return out;
    }

    /** Heights in feet of a 1/128 ft grid at the file's full precision, for an editor. */
    public static float[] mtm2HeightsToFeet(int[] v) {
        float[] out = new float[v.length];
        for (int i = 0; i < v.length; i++) out[i] = v[i] / (float) MTM2_H16_PER_FT;
        return out;
    }

    // ---- track format version 6: height_ft = terrainHeightBase + sample / terrainHeightStep

    /**
     * The version 6 heights of a track, in sample units: {@link #mtm2V6HeightsH128} and {@link #mtm2V6HeightsFt} apply step
     * and base.
     *
     * @param cells N, cells a side
     * @param coarse N x N corner samples (for fine: every fourth fine sample)
     * @param fine 4N x 4N at 8 ft for spline (expanded) and fine; null for classic
     * @param bitDepth 8 for an 8-bit PNG (samples are {@code b << 8}), else 16
     * @param warning set when the .TXV key and the file disagree, else null
     */
    public record Mtm2V6Heights(
            Mtm2V6TerrainMode mode, int cells, int[] coarse, int[] fine, double step, double base, int bitDepth, String warning) {}

    /**
     * What the .TXV says of a version 6 height map.
     *
     * @param name terrainHeightMap; its extension says PNG or RAW
     * @param cells worldCells
     * @param step terrainHeightStep; null means 128
     * @param base terrainHeightBase; null means 0
     * @param terrainGrid may be null
     */
    public record Mtm2V6HeightOptions(String name, int cells, Double step, Double base, String terrainGrid) {}

    /** The step and base a writer picks. */
    public record Mtm2V6StepAndBase(int step, int base) {}

    /** log2 of an allowed terrainHeightStep, or a RangeError. */
    private static int stepShift(double step) {
        for (int shift = 0; shift <= 7; shift++) if (step == 1 << shift) return shift;
        throw OpenPhotexException.range("terrainHeightStep=" + Js.string(step) + "; allowed: 1, 2, 4, 8, 16, 32, 64 or 128");
    }

    private static boolean hasExtension(String name, String ext) {
        return name.regionMatches(true, name.length() - ext.length(), ext, 0, ext.length());
    }

    /**
     * Decode a version 6 terrainHeightMap entry: a grey PNG or a RAW of little-endian u16 samples, N or 4N square. Step and
     * base are carried, not applied. An unknown terrainGrid reads as classic, as Community Patch 4 2.0.52.4 does.
     *
     * @throws OpenPhotexException ({@code RangeError}) for a wrong size, depth, colour type, step or cell count
     */
    public static Mtm2V6Heights decodeMtm2V6Heights(byte[] bytes, Mtm2V6HeightOptions options) {
        String name = options.name();
        int cells = options.cells();
        double step = options.step() == null ? 128 : options.step();
        double base = options.base() == null ? 0 : options.base();
        stepShift(step);
        if (cells != 256 && cells != 512) throw OpenPhotexException.range("worldCells=" + cells + "; allowed: 256 or 512");
        int fineSide = 4 * cells;
        int side;
        int bitDepth = 16;
        int[] samples;
        if (hasExtension(name, ".png")) {
            PngSamples png = Png.decodePngSamples(bytes);
            if (png.colorType() != 0 && png.colorType() != 4) {
                throw OpenPhotexException.range(name + ": a height PNG must be greyscale (colour type 0 or 4), not colour type " + png.colorType());
            }
            if (png.bitDepth() < 8) throw OpenPhotexException.range(name + ": a height PNG must be 8 or 16-bit, not " + png.bitDepth() + "-bit");
            if (png.width() != png.height() || (png.width() != cells && png.width() != fineSide)) {
                throw OpenPhotexException.range(name + " is " + png.width() + " x " + png.height() + "; a " + cells + "-cell world needs "
                        + cells + " x " + cells + " or " + fineSide + " x " + fineSide);
            }
            side = png.width();
            bitDepth = png.bitDepth();
            samples = greySamples(png);
        } else if (hasExtension(name, ".raw")) {
            int coarseBytes = 2 * cells * cells;
            int fineBytes = 2 * fineSide * fineSide;
            if (bytes.length != coarseBytes && bytes.length != fineBytes) {
                throw OpenPhotexException.range(name + " is " + bytes.length + " bytes; a " + cells + "-cell world needs " + coarseBytes
                        + " (" + cells + " x " + cells + ") or " + fineBytes + " (" + fineSide + " x " + fineSide + ") bytes of u16 samples");
            }
            side = bytes.length == coarseBytes ? cells : fineSide;
            samples = u16le(bytes);
        } else {
            throw OpenPhotexException.range("terrainHeightMap=" + name + "; it must name a .PNG or a .RAW");
        }

        String key = options.terrainGrid() == null ? "" : Js.lower(options.terrainGrid());
        if (side == fineSide) {
            String warning = key.equals("classic") || key.equals("spline")
                    ? "terrainGrid=" + key + " but the height file is " + side + " x " + side + ": read as 8 ft heights"
                    : bitDepth == 8 ? "8-bit fine height PNG: 256 sample steps only" : null;
            return new Mtm2V6Heights(Mtm2V6TerrainMode.FINE, cells, coarseOfFine(samples, cells), samples, step, base, bitDepth, warning);
        }
        boolean spline = key.equals("spline");
        return new Mtm2V6Heights(spline ? Mtm2V6TerrainMode.SPLINE : Mtm2V6TerrainMode.CLASSIC, cells, samples,
                spline ? TerrainSpline.terrainSplineExpand(samples, cells) : null, step, base, bitDepth,
                key.equals("fine") ? "terrainGrid=fine but the height file is " + side + " x " + side + ": read as a 32 ft grid" : null);
    }

    /** Samples as the format's recommended store, 32-bit 1/128 ft: {@code (sample << (7 - log2 step)) + base * 128}. */
    public static int[] mtm2V6HeightsH128(int[] samples, double step, double base) {
        int shift = 7 - stepShift(step);
        double offset = base * 128;
        int[] out = new int[samples.length];
        for (int i = 0; i < samples.length; i++) out[i] = Js.toInt32((samples[i] << shift) + offset);
        return out;
    }

    /** Samples to feet, {@code base + sample / step}. */
    public static float[] mtm2V6HeightsFt(int[] samples, double step, double base) {
        int shift = 7 - stepShift(step);
        double offset = base * 128;
        float[] out = new float[samples.length];
        for (int i = 0; i < samples.length; i++) out[i] = (float) (((samples[i] << shift) + offset) / 128);
        return out;
    }

    /**
     * The step and base for heights spanning {@code lowFt..highFt}: base the floor of the lowest point, step the largest
     * power of two up to 128 that keeps the highest in 16 bits.
     *
     * @throws OpenPhotexException ({@code RangeError}) for a span over 65535 ft, or a lowest point outside 0..32767 ft
     *     (Community Patch 4 refuses a negative base)
     */
    public static Mtm2V6StepAndBase mtm2V6StepAndBase(double lowFt, double highFt) {
        if (!Js.isFinite(lowFt) || !Js.isFinite(highFt) || highFt < lowFt) {
            throw OpenPhotexException.range("heights " + Js.string(lowFt) + ".." + Js.string(highFt) + " ft are not a range");
        }
        double base = Math.floor(lowFt);
        if (base < 0 || base > 32767) {
            throw OpenPhotexException.range("lowest point " + Js.string(lowFt)
                    + " ft: terrainHeightBase must be 0..32767 (Community Patch 4 refuses a negative base)");
        }
        for (int step = 128; step >= 1; step >>= 1) {
            if ((highFt - base) * step <= 65535) return new Mtm2V6StepAndBase(step, (int) base);
        }
        throw OpenPhotexException.range("heights span " + Js.string(highFt - base) + " ft; the most a track can hold is 65535 ft");
    }

    /**
     * Feet to samples, {@code round((ft - base) * step)}.
     *
     * @throws OpenPhotexException ({@code RangeError}) for a height outside 0..65535 samples
     */
    public static int[] mtm2V6SamplesFromFt(double[] feet, double step, double base) {
        stepShift(step);
        int[] out = new int[feet.length];
        for (int i = 0; i < feet.length; i++) {
            double s = Js.round((feet[i] - base) * step);
            if (!(s >= 0 && s <= 65535)) {
                throw OpenPhotexException.range("height " + Js.string(feet[i]) + " ft does not fit terrainHeightBase=" + Js.string(base)
                        + ", terrainHeightStep=" + Js.string(step));
            }
            out[i] = (int) s;
        }
        return out;
    }

    /** {@link #encodeMtm2HeightRaw16(double[])} of whole numbers. */
    public static byte[] encodeMtm2HeightRaw16(int[] samples) {
        return encodeMtm2HeightRaw16(Arrays.stream(samples).asDoubleStream().toArray());
    }

    /**
     * A RAW height file: little-endian u16 samples, row by row.
     *
     * @throws OpenPhotexException ({@code RangeError}) for a sample that is not a u16
     */
    public static byte[] encodeMtm2HeightRaw16(double[] samples) {
        byte[] out = new byte[2 * samples.length];
        for (int i = 0; i < samples.length; i++) {
            double v = samples[i];
            if (!(Js.isInteger(v) && v >= 0 && v <= 65535)) {
                throw OpenPhotexException.range("height sample " + i + " = " + Js.string(v) + " is not a u16");
            }
            out[2 * i] = (byte) (int) v;
            out[2 * i + 1] = (byte) ((int) v >> 8);
        }
        return out;
    }
}

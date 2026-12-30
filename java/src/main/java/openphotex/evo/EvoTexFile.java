package openphotex.evo;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/** 4x4 Evolution's .TEX v1, the terrain and shadow texture table. Ports {@code src/evo/tex.ts}. */
public final class EvoTexFile {
    private EvoTexFile() {}

    /** Vegetation density classes of a .TEX record. */
    public static final int EVO_VEG_CLASS_NONE = 0;
    public static final int EVO_VEG_CLASS_SPARSE = 1;
    public static final int EVO_VEG_CLASS_MEDIUM = 2;
    public static final int EVO_VEG_CLASS_DENSE = 3;

    private static final int TEX_RECORD_START = 4;

    /**
     * One texture. {@code param0} and {@code param1} are the first two under their old names.
     *
     * @param surfaceValue {@code type * 100 + depth}, the MTM2 encoding
     * @param vegClass its vegetation density, 0 to 3
     */
    public record EvoTexRecord(double surfaceValue, double vegClass, double param0, double param1, String name) {}

    /**
     * A parsed .TEX.
     *
     * @param version NaN when unreadable
     * @param ordinary the slots the .CLR grid indexes
     * @param shadow the slots the .SDW grid references, by an index still offset by {@code ordinaryCount}
     */
    public record EvoTex(
            double version, String sourceName, double ordinaryCount, double shadowCount, List<EvoTexRecord> ordinary,
            List<EvoTexRecord> shadow, List<String> warnings) {}

    /**
     * Parse a .TEX.
     *
     * @throws OpenPhotexException when the counts line does not hold two numbers
     */
    public static EvoTex parseEvoTex(byte[] bytes, String sourceName) {
        List<String> lines = EvoFields.trimmedLines(bytes);
        double[] counts = EvoText.evoNumbers(EvoFields.line(lines, 3));
        if (counts.length < 2) throw OpenPhotexException.error(sourceName + ": unreadable .TEX counts line");

        List<EvoTexRecord> records = new ArrayList<>();
        for (int i = TEX_RECORD_START; i < lines.size(); i++) {
            // A name keeps its own commas: only the first two split.
            String[] parts = lines.get(i).split(",", 3);
            if (parts.length < 3) continue;
            double surfaceValue = EvoFields.integerOrZero(parts[0]);
            double vegClass = EvoFields.integerOrZero(parts[1]);
            records.add(new EvoTexRecord(surfaceValue, vegClass, surfaceValue, vegClass, Js.trim(parts[2])));
        }

        double expected = counts[0] + counts[1];
        List<String> warnings = new ArrayList<>();
        if (records.size() != expected) {
            warnings.add(sourceName + ": expected " + Js.string(expected) + " texture records, read " + records.size());
        }
        return new EvoTex(Js.parseInt(EvoFields.trimmed(lines, 1)), sourceName, counts[0], counts[1], EvoFields.slice(records, 0, counts[0]),
                EvoFields.slice(records, counts[0], expected), warnings);
    }
}

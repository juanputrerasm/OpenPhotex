package openphotex.mtm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * {@code DATA\<name>_CP.CPT}, Community Patch 4's 3D cockpit layout: {@code KEY = value, value, ...} lines and {@code ;}
 * comments. Ports {@code src/mtm/cpt.ts}, which shows an example and says what is settled about each value.
 */
public final class CptFile {
    private CptFile() {}

    /**
     * A moving part.
     *
     * @param pivot truck feet
     * @param axis what it turns about
     * @param values the part's own numbers, as written
     */
    public record CptPart(String model, double[] pivot, double[] axis, double[] values) {}

    public record CptShiftLight(String model, double[] values) {}

    /** A line, its key in upper case. */
    public record CptEntry(String key, List<String> values) {}

    /**
     * A parsed .CPT; what the file lacks is null.
     *
     * @param gearLamps lamp models by gear letter: P, R, N, 1, 2, 3
     * @param entries every line, in file order
     */
    public record Cpt(
            Double version, String cab, double[] eye, CptPart speedo, CptPart tach, CptPart wheel, CptPart shifter,
            Map<String, String> gearLamps, CptShiftLight shiftLight, double[] mirror, List<CptEntry> entries) {}

    public static Cpt parseCpt(byte[] input) {
        return parseCpt(Windows1252.decode(input));
    }

    public static Cpt parseCpt(String input) {
        Double version = null;
        String cab = null;
        double[] eye = null;
        CptPart speedo = null;
        CptPart tach = null;
        CptPart wheel = null;
        CptPart shifter = null;
        Map<String, String> gearLamps = new LinkedHashMap<>();
        CptShiftLight shiftLight = null;
        double[] mirror = null;
        List<CptEntry> entries = new ArrayList<>();
        for (String raw : SitFile.toLines(input)) {
            String line = Js.trim(raw.replace("\u001a", ""));
            int eq = line.indexOf('=');
            if (line.startsWith(";") || eq < 0) continue;
            String key = Js.upper(Js.trim(line.substring(0, eq)));
            List<String> values = Stream.of(line.substring(eq + 1).split(",", -1)).map(Js::trim).filter(v -> !v.isEmpty()).toList();
            entries.add(new CptEntry(key, values));
            double[] numbers = values.stream().mapToDouble(Js::number).toArray();
            String first = values.isEmpty() ? null : values.get(0);
            switch (key) {
                case "VERSION" -> version = first == null ? null : (Double) numbers[0];
                case "CAB" -> cab = first;
                case "EYE" -> eye = numbers.length >= 3 ? Arrays.copyOf(numbers, 3) : eye;
                case "SPEEDO" -> speedo = part(values, numbers);
                case "TACH" -> tach = part(values, numbers);
                case "WHEEL" -> wheel = part(values, numbers);
                case "SHIFTER" -> shifter = part(values, numbers);
                case "MIRROR" -> mirror = numbers;
                default -> {
                    if (first == null) continue;
                    if (key.startsWith("GEARLAMP_")) gearLamps.put(key.substring(9), first);
                    else if (key.equals("SHIFTLIGHT")) shiftLight = new CptShiftLight(first, tail(numbers, 1));
                }
            }
        }
        return new Cpt(version, cab, eye, speedo, tach, wheel, shifter, SrfFile.objectOrder(gearLamps), shiftLight, mirror, entries);
    }

    private static CptPart part(List<String> values, double[] n) {
        if (n.length < 7) return null;
        return new CptPart(values.get(0), Arrays.copyOfRange(n, 1, 4), Arrays.copyOfRange(n, 4, 7), tail(n, 7));
    }

    private static double[] tail(double[] n, int from) {
        return Arrays.copyOfRange(n, from, n.length);
    }
}

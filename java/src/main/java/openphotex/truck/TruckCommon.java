package openphotex.truck;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import openphotex.Windows1252;
import openphotex.internal.Js;

/** What every truck and car manifest dialect shares. Ports {@code src/truck/common.ts}. */
public final class TruckCommon {
    private TruckCommon() {}

    /** Feet or radians along each axis: x lateral (+ right), y up, z longitudinal (+ forward). */
    public record Vec3(double x, double y, double z) {}

    /**
     * The non-empty, trimmed lines of a truck manifest (MTM TRK, Evo TRK, CPR CAR). NUL padding and the DOS
     * end-of-file marker (0x1A) are dropped; CRLF, LF and a bare CR all end a line.
     */
    public static List<String> truckManifestLines(byte[] input) {
        return truckManifestLines(Windows1252.decode(input));
    }

    /** {@link #truckManifestLines(byte[])} of text already decoded. */
    public static List<String> truckManifestLines(String input) {
        return Arrays.stream(input.replace("\0", "").replace("\u001a", "").split("[\r\n]", -1))
                .map(Js::trim).filter(line -> !line.isEmpty()).toList();
    }

    /** {@code fields[label] = value} on a plain JavaScript object, where {@code __proto__} is not stored. */
    public static <V> void setField(Map<String, V> fields, String label, V value) {
        if (!label.equals("__proto__")) fields.put(label, value);
    }
}

package openphotex.truck;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.truck.TruckCommon.Vec3;

/** The {@code <key>.x}, {@code <key>.y} and {@code <key>.z} label/value pairs of an MTM or CPR manifest, gathered by key. */
final class AxisLabel {
    private AxisLabel() {}

    // JavaScript's `.`, which takes U+0085.
    private static final Pattern LABEL = Pattern.compile("([^\n\r\u2028\u2029]*)\\.([xyzXYZ])");

    static boolean matches(String label) {
        return LABEL.matcher(label).matches();
    }

    /** Store {@code value} when {@code label} is an axis; false when it is not. */
    static boolean read(Map<String, Vec3> anchors, String label, double value) {
        Matcher m = LABEL.matcher(label);
        if (!m.matches()) return false;
        Vec3 v = anchors.getOrDefault(m.group(1), new Vec3(0, 0, 0));
        anchors.put(m.group(1), switch (m.group(2)) {
            case "x", "X" -> new Vec3(value, v.y(), v.z());
            case "y", "Y" -> new Vec3(v.x(), value, v.z());
            default -> new Vec3(v.x(), v.y(), value);
        });
        return true;
    }

    static Map<String, Vec3> finish(Map<String, Vec3> anchors) {
        Map<String, Vec3> out = new LinkedHashMap<>();
        anchors.forEach((key, value) -> TruckCommon.setField(out, key, value));
        return out;
    }
}

package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * MTM2's cockpit layout ({@code DATA\POWERBIG.200}, {@code .400}, {@code .480}): values in a fixed order, each group under
 * a {@code ;} comment. Ports {@code src/mtm/cockpit.ts}, which lists the fields. Coordinates are pixels at the file's
 * resolution. A number that is missing or unreadable is NaN.
 */
public final class CockpitFile {
    private CockpitFile() {}

    /** A comment and the lines under it, as written. */
    public record CockpitSection(String label, List<String> values) {}

    /**
     * A gauge.
     *
     * @param degreesPerUnit degrees per mph (speedometer) or per rpm (tachometer)
     */
    public record CockpitGauge(
            double[] center, double radius, String needleModel, double zeroAngle, double degreesPerUnit, double[] faceRedraw) {}

    public record CockpitMirror(
            double[] location, double[] angles, double[] translation, double zoom, double[] bitmapRect, String bitmap) {}

    /** A layout. Rectangles are four values. */
    public record MtmCockpitLayout(
            List<CockpitSection> sections, List<String> backgrounds, double[] window3d, CockpitGauge speedometer, CockpitGauge tachometer,
            double[] steeringWheel, double[] eraseWindow, String steeringWheelBase, List<CockpitMirror> mirrors, String shifter,
            double[] shifterRect, String shiftLight, double[] shiftLightRect) {}

    public static List<CockpitSection> parseCockpitSections(byte[] input) {
        return parseCockpitSections(Windows1252.decode(input));
    }

    /** The comments and their values. */
    public static List<CockpitSection> parseCockpitSections(String input) {
        List<CockpitSection> out = new ArrayList<>();
        for (String raw : SitFile.toLines(input)) {
            String line = Js.trim(raw);
            if (line.isEmpty()) continue;
            boolean comment = line.startsWith(";");
            if (comment || out.isEmpty()) out.add(new CockpitSection(comment ? Js.trim(line.substring(1)) : "", new ArrayList<>()));
            if (!comment) out.get(out.size() - 1).values().add(line);
        }
        return out;
    }

    public static MtmCockpitLayout parseCockpitLayout(byte[] input) {
        return parseCockpitLayout(Windows1252.decode(input));
    }

    /** Read a POWERBIG layout; null when it ends early. */
    public static MtmCockpitLayout parseCockpitLayout(String input) {
        List<CockpitSection> sections = parseCockpitSections(input);
        List<String> backgrounds = sections.isEmpty() ? List.of() : List.copyOf(sections.get(0).values());
        Cursor in = new Cursor(sections.stream().flatMap(s -> s.values().stream()).toList(), backgrounds.size());
        double[] window3d = in.numbers(4);
        CockpitGauge speedometer = in.gauge();
        CockpitGauge tachometer = in.gauge();
        double[] steeringWheel = in.numbers(4);
        double[] eraseWindow = in.numbers(4);
        String steeringWheelBase = in.text();
        double mirrorCount = Values.intOrZero(in.text());
        List<CockpitMirror> mirrors = new ArrayList<>();
        // Past the end the result is null whatever follows, so a huge count stops there.
        for (int m = 0; m < mirrorCount && !in.pastEnd(); m++) {
            mirrors.add(new CockpitMirror(in.numbers(4), in.numbers(3), in.numbers(3), in.number(), in.numbers(4), in.text()));
        }
        String shifter = in.text();
        double[] shifterRect = in.numbers(4);
        String shiftLight = in.text();
        double[] shiftLightRect = in.numbers(4);
        return in.pastEnd() ? null : new MtmCockpitLayout(sections, backgrounds, window3d, speedometer, tachometer, steeringWheel, eraseWindow,
                steeringWheelBase, mirrors, shifter, shifterRect, shiftLight, shiftLightRect);
    }

    private static final class Cursor {
        private final List<String> values;
        private int index;

        Cursor(List<String> values, int index) {
            this.values = values;
            this.index = index;
        }

        boolean pastEnd() {
            return index > values.size();
        }

        String text() {
            int i = index++;
            return i < values.size() ? values.get(i) : "";
        }

        double number() {
            return Js.parseFloat(text());
        }

        double[] numbers(int count) {
            return Values.first(Stream.of(text().split(",", -1)).mapToDouble(Js::parseFloat).toArray(), count, Double.NaN);
        }

        CockpitGauge gauge() {
            return new CockpitGauge(numbers(2), number(), text(), number(), number(), numbers(4));
        }
    }
}

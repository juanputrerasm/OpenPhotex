package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * MTM2's sun and lens flare ({@code DATA\SUN.TXT}): values in a fixed order, with {@code //} comment lines. Ports
 * {@code src/mtm/sun.ts}.
 */
public final class SunFile {
    private SunFile() {}

    /**
     * A flare layer; a number that is missing or unreadable is NaN.
     *
     * @param axisPosition 1 at the sun, negative past the screen's centre
     * @param tex x1, y1, x2, y2 in texels
     */
    public record SunFlareLayer(String texture, double axisPosition, double radius, double[] tex) {}

    /**
     * The sun.
     *
     * @param type 0 point, 1 offset
     * @param position 1/256 ft, as stored
     * @param masterRadius a radius this size fills the screen
     * @param rays visibility rays, 1/256 ft
     */
    public record MtmSun(double type, double[] position, double masterRadius, List<SunFlareLayer> layers, List<double[]> rays) {}

    public static MtmSun parseMtmSun(byte[] input) {
        return parseMtmSun(Windows1252.decode(input));
    }

    public static MtmSun parseMtmSun(String input) {
        List<String> rows = SitFile.toLines(input).stream().map(Js::trim).filter(l -> !l.isEmpty() && !l.startsWith("//")).toList();
        double type = Values.intOrZero(at(rows, 0));
        double[] position = place(at(rows, 1));
        double masterRadius = Js.orZero(Js.parseFloat(at(rows, 2)));
        double layerCount = Values.intOrZero(at(rows, 3));
        int i = 4;
        List<SunFlareLayer> layers = new ArrayList<>();
        for (int n = 0; n < layerCount && i < rows.size(); n++) {
            List<String> f = List.of(rows.get(i++).split(",", -1));
            double[] tex = new double[4];
            for (int k = 0; k < 4; k++) tex[k] = Js.parseInt(at(f, 3 + k));
            layers.add(new SunFlareLayer(Js.trim(f.get(0)), Js.parseFloat(at(f, 1)), Js.parseFloat(at(f, 2)), tex));
        }
        double rayCount = Values.intOrZero(at(rows, i++));
        List<double[]> rays = new ArrayList<>();
        for (int n = 0; n < rayCount && i < rows.size(); n++) rays.add(place(rows.get(i++)));
        return new MtmSun(type, position, masterRadius, layers, rays);
    }

    private static String at(List<String> list, int i) {
        return i < list.size() ? list.get(i) : "";
    }

    private static double[] place(String row) {
        return Values.first(Stream.of(row.split(",", -1)).mapToDouble(v -> Js.orZero(Js.parseFloat(v))).toArray(), 3, 0);
    }
}

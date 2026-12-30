package openphotex.cpr;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * CART Precision Racing car setups ({@code .gar}): a label line, then its comma-separated values. Ports
 * {@code src/cpr/garage.ts}, which says where the stock values come from.
 */
public final class CprGarage {
    private CprGarage() {}

    public record CprPitStop(double lapMin, double lapMax, double fuel, double type) {}

    /**
     * A setup. Four values are one per corner, FL, FR, RL, RR; two are front and rear; {@code gearRatio} has six. Pressures are
     * psi, stagger and ride height feet, spring rates lb/ft, dampers clicks, camber, toe and steering lock radians, wing angles
     * degrees, Gurney flaps inches, fuel gallons.
     *
     * @param differentialType 1 limited slip, 2 locked, 3 open
     * @param mirrorAngles left and right
     */
    public record CprSetup(
            double[] tireCompound, double[] tirePressure, double[] tireStagger, double brakeProportioning, double[] springRate,
            double[] dampingFastBump, double[] dampingSlowBump, double[] dampingFastRebound, double[] dampingSlowRebound, double[] camber,
            double[] installationRatio, double[] thirdSpringRate, double[] thirdSpringFreePlay, double[] antiRollBar, double steeringLock,
            double[] toeIn, double[] wingType, double[] wingAngle, double[] gurneyFlapSize, double[] staticRideHeight, double fuelAmount,
            double ballastPosition, double[] gearRatio, double finalDriveRatio, double differentialType, List<CprPitStop> pitStops,
            double[] mirrorAngles) {}

    private static final String PIT_STOP = "pitLapMin,pitLapMax,pitFuelAmount,pitStopType";
    private static final String MIRRORS = "leftMirrorAngle,rightMirrorAngle";

    /** The file's order of labels, which is also the record's. */
    private static final List<String> ORDER = List.of(
            "tireCompound", "tirePressure", "tireStagger", "brakeProportioning", "springRate", "dampingFastBump", "dampingSlowBump",
            "dampingFastRebound", "dampingSlowRebound", "camber", "installationRatio", "thirdSpringRate", "thirdSpringFreePlay",
            "antiRollBar", "steeringLock", "toeIn", "wingType", "wingAngle", "gurneyFlapSize", "staticRideHeight", "fuelAmount",
            "ballastPosition", "gearRatio", "finalDriveRatio", "differentialType");

    /** Rows the game writes as integers. */
    private static final Set<String> INTEGERS = Set.of("tireCompound", "dampingFastBump", "dampingSlowBump", "dampingFastRebound",
            "dampingSlowRebound", "wingType", "differentialType");

    private static double[] row(double... values) {
        return values;
    }

    /** The stock setup, a new copy each time. */
    public static CprSetup defaultCprSetup() {
        return new CprSetup(row(0, 0, 0, 0), row(26, 26, 22, 22), row(0, 0), 0.6, row(14723.37, 14723.37, 20870.38, 20870.38),
                row(3, 3, 3, 3), row(3, 3, 3, 3), row(3, 3, 3, 3), row(3, 3, 3, 3), row(-0.0524, -0.0524, -0.0349, -0.0349),
                row(0.75, 0.75, 0.75, 0.75), row(0, 0, 0, 0), row(0, 0, 0, 0), row(4800, 0), 0.31416, row(0, 0), row(3, 3), row(12, 15),
                row(0.25, 1), row(0.125, 0.208), 35, 0.5, row(19, 12.4, 9.3, 7.6, 6.4, 5.5), 1, 1, List.of(), row(20, -20));
    }

    /** A copy of a setup that shares nothing with it. */
    public static CprSetup cloneCprSetup(CprSetup setup) {
        return of(rows(setup).stream().map(double[]::clone).toList(), new ArrayList<>(setup.pitStops()), setup.mirrorAngles().clone());
    }

    /** The values in {@link #ORDER}, a single one as a row of one. */
    private static List<double[]> rows(CprSetup s) {
        return List.of(s.tireCompound(), s.tirePressure(), s.tireStagger(), row(s.brakeProportioning()), s.springRate(), s.dampingFastBump(),
                s.dampingSlowBump(), s.dampingFastRebound(), s.dampingSlowRebound(), s.camber(), s.installationRatio(), s.thirdSpringRate(),
                s.thirdSpringFreePlay(), s.antiRollBar(), row(s.steeringLock()), s.toeIn(), s.wingType(), s.wingAngle(), s.gurneyFlapSize(),
                s.staticRideHeight(), row(s.fuelAmount()), row(s.ballastPosition()), s.gearRatio(), row(s.finalDriveRatio()),
                row(s.differentialType()));
    }

    private static CprSetup of(List<double[]> r, List<CprPitStop> pitStops, double[] mirrors) {
        return new CprSetup(r.get(0), r.get(1), r.get(2), r.get(3)[0], r.get(4), r.get(5), r.get(6), r.get(7), r.get(8), r.get(9), r.get(10),
                r.get(11), r.get(12), r.get(13), r.get(14)[0], r.get(15), r.get(16), r.get(17), r.get(18), r.get(19), r.get(20)[0],
                r.get(21)[0], r.get(22), r.get(23)[0], r.get(24)[0], pitStops, mirrors);
    }

    public static CprSetup parseCprGarage(byte[] input) {
        return parseCprGarage(Windows1252.decode(input));
    }

    /** Read a setup; whatever the file lacks keeps the stock value. Null when nothing in it is a setup label. */
    public static CprSetup parseCprGarage(String input) {
        List<String> lines = Stream.of(input.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1)).map(Js::trim).toList();
        List<double[]> rows = rows(defaultCprSetup());
        List<CprPitStop> pitStops = new ArrayList<>();
        double[] mirrors = row(20, -20);
        boolean found = false;
        for (int i = 0; i < lines.size(); i++) {
            String label = lines.get(i);
            int key = ORDER.indexOf(label);
            if (key < 0 && !label.equals(PIT_STOP) && !label.equals(MIRRORS)) continue;
            i++;
            double[] values = i < lines.size() ? numbers(lines.get(i)) : new double[0];
            if (key >= 0) {
                double[] row = rows.get(key);
                System.arraycopy(values, 0, row, 0, Math.min(row.length, values.length));
                found = true;
            } else if (label.equals(PIT_STOP)) {
                double[] stop = new double[4];
                System.arraycopy(values, 0, stop, 0, Math.min(4, values.length));
                pitStops.add(new CprPitStop(stop[0], stop[1], stop[2], stop[3]));
            } else {
                mirrors = row(values.length > 0 ? values[0] : 20, values.length > 1 ? values[1] : -20);
            }
        }
        return found ? of(rows, pitStops, mirrors) : null;
    }

    private static double[] numbers(String line) {
        return Stream.of(line.split(",", -1)).map(Js::trim).filter(v -> !v.isEmpty()).mapToDouble(Js::number).filter(Js::isFinite).toArray();
    }

    /** The file's text for a setup, CRLF lines as the game writes them. */
    public static String writeCprGarage(CprSetup setup) {
        List<String> out = new ArrayList<>();
        List<double[]> rows = rows(setup);
        for (int i = 0; i < rows.size(); i++) {
            out.add(ORDER.get(i));
            out.add(join(rows.get(i), INTEGERS.contains(ORDER.get(i))));
        }
        out.add("pitStopCount");
        out.add(String.valueOf(setup.pitStops().size()));
        for (CprPitStop s : setup.pitStops()) {
            out.add(PIT_STOP);
            out.add(String.join(",", join(row(s.lapMin(), s.lapMax()), true), join(row(s.fuel()), false), join(row(s.type()), true)));
        }
        out.add(MIRRORS);
        out.add(join(setup.mirrorAngles(), false));
        return String.join("\r\n", out) + "\r\n";
    }

    private static String join(double[] values, boolean integers) {
        List<String> out = new ArrayList<>();
        for (double v : values) out.add(integers ? Js.string(Js.round(v)) : Js.toFixed(v, 6));
        return String.join(",", out);
    }
}

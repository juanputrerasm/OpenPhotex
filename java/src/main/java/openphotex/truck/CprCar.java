package openphotex.truck;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.truck.TruckCommon.Vec3;

/**
 * A CART Precision Racing car manifest ({@code VEHICLE\<car>.CAR}): the label/value text of an MTM1 truck, told apart by
 * its helmet or pace car labels. Ports {@code src/truck/cpr-car.ts}.
 *
 * @param headerLabel "truckName" or "gtruckName", as written
 * @param truckModelName the body model
 * @param tireModelNames the four wheel models, in file order (front left, front right, rear left, rear right)
 * @param wheelModelNames the same models keyed by wheel anchor key
 * @param unknownFields any other label/value pair, the last occurrence winning
 */
public record CprCar(
        String headerLabel, String truckName, String truckModelName, List<String> tireModelNames,
        Map<String, String> wheelModelNames, String helmetModelName, Vec3 helmetPosition, Double paceCarFlag,
        Double paceCarTireRadius, Map<String, Vec3> wheelAnchors, List<Vec3> scrapePoints, String instrumentCluster,
        List<String> waveFiles, Map<String, String> unknownFields) {

    /** The order a CAR lists its four wheel models in. */
    public static final List<String> CPR_WHEEL_KEYS_IN_FILE_ORDER = List.of(
            "faxle.ltire.static_bpos", "faxle.rtire.static_bpos", "raxle.ltire.static_bpos", "raxle.rtire.static_bpos");

    private static boolean isHeader(String line) {
        return line.equals("truckName") || line.equals("gtruckName");
    }

    /** True when these manifest lines are a CPR car rather than an MTM1 truck. */
    public static boolean isCprCarLines(List<String> lines) {
        return !lines.isEmpty() && isHeader(lines.get(0)) && (lines.contains("Helmet name") || lines.contains("paceCarFlag"));
    }

    /**
     * Parse a CPR CAR already split by {@link TruckCommon#truckManifestLines}.
     *
     * @throws OpenPhotexException when the first line is not "truckName" or "gtruckName"
     */
    public static CprCar parseCprCarLines(List<String> lines) {
        String headerLabel = lines.isEmpty() ? "" : lines.get(0);
        if (!isHeader(headerLabel)) {
            throw OpenPhotexException.error("Unsupported CPR CAR header: " + (headerLabel.isEmpty() ? "<empty>" : headerLabel));
        }
        String truckModelName = null;
        List<String> tires = new ArrayList<>();
        Map<String, String> wheelModelNames = new LinkedHashMap<>();
        String helmetModelName = null;
        Vec3 helmetPosition = null;
        Double paceCarFlag = null;
        Double paceCarTireRadius = null;
        Map<String, Vec3> anchors = new LinkedHashMap<>();
        List<Vec3> scrapePoints = new ArrayList<>();
        String instrumentCluster = null;
        List<String> waveFiles = new ArrayList<>();
        Map<String, String> unknownFields = new LinkedHashMap<>();

        for (int i = 2; i < lines.size(); ) {
            String label = lines.get(i++);
            if (label.equals("tireModelName")) {
                tires = lines.subList(i, Math.min(i + 4, lines.size()));
                i += tires.size();
                for (int k = 0; k < tires.size(); k++) wheelModelNames.put(CPR_WHEEL_KEYS_IN_FILE_ORDER.get(k), tires.get(k));
                continue;
            }
            if (label.equals("Wave File")) {
                while (i < lines.size() && !isCarLabel(lines.get(i))) waveFiles.add(lines.get(i++));
                continue;
            }
            String value = i < lines.size() ? lines.get(i) : "";
            i++;
            switch (label) {
                case "truckModelName" -> truckModelName = value;
                case "Instrument Cluster" -> instrumentCluster = value;
                case "Helmet name" -> helmetModelName = value;
                case "Helmet pos" -> helmetPosition = MtmTrkParser.vec3(value);
                case "paceCarFlag" -> paceCarFlag = Js.orZero(Js.parseInt(value));
                case "paceCarTireRadius" -> paceCarTireRadius = MtmTrkParser.number(value);
                default -> {
                    if (label.startsWith("Scrape point ")) scrapePoints.add(MtmTrkParser.vec3(value));
                    else if (!AxisLabel.read(anchors, label, MtmTrkParser.number(value))) TruckCommon.setField(unknownFields, label, value);
                }
            }
        }
        return new CprCar(headerLabel, lines.size() > 1 ? lines.get(1) : "", truckModelName, List.copyOf(tires), wheelModelNames,
                helmetModelName, helmetPosition, paceCarFlag, paceCarTireRadius, AxisLabel.finish(anchors), scrapePoints,
                instrumentCluster, waveFiles, unknownFields);
    }

    private static boolean isCarLabel(String line) {
        return switch (line) {
            case "truckModelName", "tireModelName", "Instrument Cluster", "Wave File", "Helmet name", "Helmet pos", "paceCarFlag",
                    "paceCarTireRadius" -> true;
            default -> line.startsWith("Scrape point ") || AxisLabel.matches(line);
        };
    }
}

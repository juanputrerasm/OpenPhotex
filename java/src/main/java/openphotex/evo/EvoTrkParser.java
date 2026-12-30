package openphotex.evo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.truck.TruckCommon;
import openphotex.truck.TruckCommon.Vec3;

/**
 * 4x4 Evolution vehicle manifests: TRK version 6 (Evo 1) and version 7 (Evo 2). MTM2's label/value text under a
 * "version" header, with one vec3 line per wheel, .SMF stems for models, and counted lists: a "&lt;label&gt;[]" line, then
 * as many bare values as an earlier field says. Ports {@code src/evo/trk.ts}.
 */
public final class EvoTrkParser {
    private EvoTrkParser() {}

    /** The four wheel-anchor labels, front right, front left, rear right, rear left. */
    public static final List<String> EVO_WHEEL_KEYS = List.of(
            "faxle.rtire.static_bpos", "faxle.ltire.static_bpos", "raxle.rtire.static_bpos", "raxle.ltire.static_bpos");

    /** Each counted list and the field holding its count. */
    private static final Map<String, String> COUNTED_LISTS = Map.of(
            "xm.gear_ratio[]", "xm.maxGear",
            "xm.gearInertia[]", "xm.maxGear",
            "eng.torqueTable[]", "eng.torqueTableCount",
            "stockPartList[]", "numStockParts",
            "colorList[]", "numColors");

    /**
     * What every JavaScript object inherits. The TypeScript looks labels up in a plain object, so one of these finds a
     * function there and reads as a list of 0 values.
     */
    private static final Set<String> OBJECT_PROTOTYPE = Set.of(
            "constructor", "__defineGetter__", "__defineSetter__", "hasOwnProperty", "__lookupGetter__", "__lookupSetter__",
            "isPrototypeOf", "propertyIsEnumerable", "toString", "valueOf", "__proto__", "toLocaleString");

    private static final Set<String> TEXT_SPECS = Set.of("truckMake", "truckModel", "truckClass", "teamRequirement");
    private static final Pattern LIGHT = Pattern.compile("Light ([0-9]+) ");
    private static final Pattern DECIMAL = Pattern.compile("[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?");

    /** True when these lines open with the Evo "version" / 6|7 pair rather than an MTM header. */
    public static boolean isEvoTrkLines(List<String> lines) {
        if (lines.size() < 2 || !Js.lower(Js.trim(lines.get(0))).equals("version")) return false;
        double version = Js.parseInt(lines.get(1));
        return version == 6 || version == 7;
    }

    /** True when these bytes are an Evo TRK. */
    public static boolean isEvoTrk(byte[] bytes) {
        return isEvoTrkLines(TruckCommon.truckManifestLines(Arrays.copyOf(bytes, Math.min(64, bytes.length))));
    }

    /**
     * Parse an Evo TRK.
     *
     * @throws OpenPhotexException when the bytes are not an Evo manifest
     */
    public static EvoTrk parseEvoTrk(byte[] bytes, String sourceName) {
        return parseEvoTrkLines(TruckCommon.truckManifestLines(bytes), sourceName);
    }

    /**
     * Parse an Evo TRK already split by {@link TruckCommon#truckManifestLines}.
     *
     * @throws OpenPhotexException when the lines are not an Evo manifest
     */
    public static EvoTrk parseEvoTrkLines(List<String> lines, String sourceName) {
        if (!isEvoTrkLines(lines)) {
            throw OpenPhotexException.error(sourceName + ": not an Evo TRK (expected a \"version\" header of 6 or 7)");
        }
        int version = (int) Js.parseInt(lines.get(1));
        Map<String, Vec3> wheelAnchors = new LinkedHashMap<>();
        List<Vec3> scrapePoints = new ArrayList<>();
        Map<Integer, LightLines> lights = new TreeMap<>();
        List<EvoTrk.Color> colors = List.of();
        List<String> stockParts = List.of();
        List<String> waveFiles = new ArrayList<>();
        Map<String, Object> specs = new LinkedHashMap<>();
        String signature = "";
        Map<String, String> rawValues = new LinkedHashMap<>();
        List<String> fieldOrder = new ArrayList<>();

        for (int i = 2; i < lines.size(); i++) {
            String label = lines.get(i);
            if (label.startsWith("signature:")) {
                signature = Js.trim(label.substring("signature:".length()).split("//", -1)[0]);
                continue;
            }
            if (label.equals("sc[].pt")) {
                while (i + 1 < lines.size() && isVec3(lines.get(i + 1))) scrapePoints.add(vec3(lines.get(++i)));
                continue;
            }

            int brackets = label.indexOf("[]");
            String listLabel = brackets < 0 ? label : label.substring(0, brackets + 2);
            String countField = COUNTED_LISTS.get(listLabel);
            if (countField != null || OBJECT_PROTOTYPE.contains(listLabel)) {
                double count = countField == null ? 0 : count(specs.get(countField));
                List<String> values = lines.subList(i + 1, i + 1 + (int) Math.min(Math.max(count, 0), lines.size() - i - 1));
                i += values.size();
                fieldOrder.add(listLabel);
                switch (listLabel) {
                    case "colorList[]" -> colors = values.stream().map(EvoTrkParser::colorEntry).toList();
                    case "stockPartList[]" -> stockParts = values.stream().map(Js::trim).toList();
                    default -> TruckCommon.setField(specs, listLabel, values.stream().mapToDouble(EvoTrkParser::number).toArray());
                }
                continue;
            }

            String value = i + 1 < lines.size() ? lines.get(++i) : "";
            if (label.equals("Wave File")) {
                waveFiles.add(value);
                // Neither counted nor bounded by a value shape: it ends at the first line that is not a sound file name.
                while (i + 1 < lines.size() && Js.lower(lines.get(i + 1)).endsWith(".wav")) waveFiles.add(lines.get(++i));
                continue;
            }
            Matcher light = LIGHT.matcher(label);
            if (light.lookingAt()) {
                lights.computeIfAbsent(lightIndex(light.group(1)), LightLines::new).read(Js.trim(label.substring(light.end())), value);
                continue;
            }

            TruckCommon.setField(rawValues, label, value);
            fieldOrder.add(label);
            if (EVO_WHEEL_KEYS.contains(label)) wheelAnchors.put(label, vec3(value));
            else if (!isNamed(label)) TruckCommon.setField(specs, label, TEXT_SPECS.contains(label) ? value : trkSpecValue(value));
        }

        // The named fields are the last pair of each label.
        String axlebar = rawValues.get("axlebarOffset");
        String driveshaft = rawValues.get("driveshaftPos");
        String lightCount = rawValues.get("Number of Lights");
        return new EvoTrk(sourceName, version, version - 5, rawValues.getOrDefault("truckName", ""), rawValues.get("truckModelBaseName"),
                rawValues.get("tireModelBaseName"), rawValues.get("axleModelName"), rawValues.get("shockTextureName"),
                rawValues.get("barTextureName"), axlebar == null ? null : vec3(axlebar), driveshaft == null ? null : vec3(driveshaft),
                wheelAnchors, scrapePoints, rawValues.get("Instrument Cluster"),
                lightCount == null ? null : (Double) Js.orZero(Js.parseInt(lightCount)),
                lights.values().stream().map(LightLines::light).toList(), colors, stockParts, waveFiles, specs, signature, rawValues,
                fieldOrder);
    }

    /** Whether a label is a field of its own rather than a spec. */
    private static boolean isNamed(String label) {
        return switch (label) {
            case "truckName", "truckModelBaseName", "tireModelBaseName", "axleModelName", "shockTextureName", "barTextureName",
                    "axlebarOffset", "driveshaftPos", "Instrument Cluster", "Number of Lights" -> true;
            default -> false;
        };
    }

    /** {@code Math.trunc(Number(spec) || 0)}. A tuple has two values or more, which is no number. */
    private static double count(Object spec) {
        double n = spec instanceof Double d ? d : spec instanceof String s ? Js.number(s) : 0;
        return Double.isNaN(n) ? 0 : n;
    }

    /** A light's number. The TypeScript fills an array up to it, so one no array can hold is refused. */
    private static int lightIndex(String digits) {
        double index = Js.parseInt(digits);
        if (index > Integer.MAX_VALUE) throw OpenPhotexException.range("Light " + digits + " is out of range.");
        return (int) index;
    }

    /** A light being read. */
    private static final class LightLines {
        final int index;
        Double type;
        Vec3 pos;
        Double bitmapRadius;
        Vec3 heading;
        Vec3 cone;
        String coneTexture;
        String sourceBitmap;
        Double msOn;
        Double msOff;

        LightLines(int index) {
            this.index = index;
        }

        void read(String property, String value) {
            String[] parts = value.split(",", -1);
            if (property.equals("type")) {
                type = Js.orZero(Js.parseInt(value));
            } else if (property.startsWith("body axis pos")) {
                pos = vec3(value);
                bitmapRadius = number(part(parts, 3));
            } else if (property.startsWith("heading")) {
                heading = vec3(value);
            } else if (property.startsWith("cone:")) {
                cone = vec3(value);
                coneTexture = Js.trim(part(parts, 3));
            } else if (property.startsWith("source:")) {
                sourceBitmap = Js.trim(value);
            } else if (property.startsWith("ms on")) {
                msOn = Js.orZero(Js.parseInt(part(parts, 0)));
                msOff = Js.orZero(Js.parseInt(part(parts, 1)));
            }
        }

        EvoTrk.Light light() {
            boolean turned = heading != null;
            boolean coned = cone != null;
            return new EvoTrk.Light(index, type, pos, bitmapRadius, turned ? (Double) heading.x() : null, turned ? (Double) heading.y() : null,
                    turned ? (Double) heading.z() : null, coned ? (Double) cone.x() : null, coned ? (Double) cone.y() : null,
                    coned ? (Double) cone.z() : null, coneTexture, sourceBitmap, msOn, msOff);
        }
    }

    private static String part(String[] parts, int i) {
        return i < parts.length ? parts[i] : "";
    }

    private static EvoTrk.Color colorEntry(String line) {
        String[] parts = line.split(",", -1);
        double[] n = new double[6];
        for (int i = 0; i < 6; i++) n[i] = number(part(parts, i));
        return new EvoTrk.Color(n[0], n[1], n[2], n[3], n[4], n[5], Js.trim(part(parts, 6)));
    }

    private static boolean isVec3(String line) {
        String[] parts = line.split(",", -1);
        return parts.length == 3 && Arrays.stream(parts).allMatch(part -> Js.isFinite(Js.parseFloat(part)));
    }

    private static Vec3 vec3(String value) {
        String[] parts = value.split(",", -1);
        return new Vec3(number(part(parts, 0)), number(part(parts, 1)), number(part(parts, 2)));
    }

    /** {@code parseFloat}, 0 when it is not finite. */
    private static double number(String value) {
        double parsed = Js.parseFloat(value);
        return Js.isFinite(parsed) ? parsed : 0;
    }

    /** A scalar gives a {@code Double}, a comma tuple of numbers a {@code double[]}, anything else its trimmed text. */
    public static Object trkSpecValue(String value) {
        String trimmed = Js.trim(value);
        String[] parts = trimmed.split(",", -1);
        if (!Arrays.stream(parts).allMatch(part -> DECIMAL.matcher(Js.trim(part)).matches())) return trimmed;
        return parts.length == 1 ? (Object) number(parts[0]) : Arrays.stream(parts).mapToDouble(EvoTrkParser::number).toArray();
    }
}

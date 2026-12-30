package openphotex.truck;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;
import openphotex.truck.TruckCommon.Vec3;

/**
 * The Monster Truck Madness truck manifest (.TRK): MTM1, MTM2 and the Community Patch "MTM2.1" form, and MTM2.2's
 * destructible truck (.TR2). Label/value line pairs naming the models, the four wheel centres, the scrape hull, the
 * axle bars, lights and sounds. Ports {@code src/truck/mtm-trk.ts}; see {@code docs/TRUCKS.md}.
 */
public final class MtmTrkParser {
    private MtmTrkParser() {}

    /** The four wheel anchor keys: front pair first, right before left, as the TRK lists them. */
    public static final List<String> MTM_WHEEL_KEYS = List.of(
            "faxle.rtire.static_bpos", "faxle.ltire.static_bpos", "raxle.rtire.static_bpos", "raxle.ltire.static_bpos");

    private static final Pattern LIGHT = Pattern.compile("Light ([0-9]+) ");

    /** The .CPT named by a TRK's last two non-blank lines, {@code COCKPIT} then the file name, or null. */
    public static String mtmTrkCockpit(List<String> lines) {
        List<String> kept = lines.stream().map(Js::trim).filter(line -> !line.isEmpty()).toList();
        int n = kept.size();
        if (n < 2 || !Js.upper(kept.get(n - 2)).equals("COCKPIT")) return null;
        String name = kept.get(n - 1);
        boolean plain = name.indexOf('\\') < 0 && name.indexOf('/') < 0 && name.indexOf(':') < 0;
        return name.length() >= 5 && name.length() <= 31 && plain ? name : null;
    }

    /** {@link #parseMtmTrkLines(List, String)} without a name: the header is believed. */
    public static MtmTrk parseMtmTrkLines(List<String> input) {
        return parseMtmTrkLines(input, null);
    }

    /**
     * Parse an MTM1/MTM2 TRK already split by {@link TruckCommon#truckManifestLines}. Any line set that is not an MTM2
     * header is read as MTM1; use {@link TruckManifest#detectTruckManifest} first to refuse Evo and CPR manifests.
     *
     * @param sourceName settles MTM2.2, which the extension decides: "MTM2.2" under any extension but {@code .TR2} is an
     *     MTM2.1 truck without parts. Null believes the header
     * @throws OpenPhotexException for a {@code .TR2} without an "MTM2.2" header
     */
    public static MtmTrk parseMtmTrkLines(List<String> input, String sourceName) {
        String headerLine = input.isEmpty() ? "" : input.get(0);
        String upperHeader = Js.upper(headerLine);
        boolean isMtm2 = upperHeader.startsWith("MTM2");
        boolean saysTr2 = upperHeader.startsWith("MTM2.2");
        boolean namedTr2 = sourceName != null && Tr2.isTr2Name(sourceName);
        if (namedTr2 && !saysTr2) {
            throw OpenPhotexException.error(sourceName + ": a .TR2 must open with an \"MTM2.2\" header, not \""
                    + headerLine.substring(0, Math.min(40, headerLine.length())) + "\".");
        }
        boolean isTr2 = saysTr2 && (sourceName == null || namedTr2);
        boolean isMtm1 = !isMtm2 && upperHeader.startsWith("TRUCKNAME");
        MtmTrk.Dialect dialect = isMtm1 ? MtmTrk.Dialect.MTM1 : isTr2 ? MtmTrk.Dialect.MTM2_2
                : saysTr2 || upperHeader.startsWith("MTM2.1") ? MtmTrk.Dialect.MTM2_1 : MtmTrk.Dialect.MTM2;
        int nameAt = isMtm2 || isMtm1 ? 1 : 0;
        List<String> lines = input.subList(Math.min(nameAt + 1, input.size()), input.size());
        return new Reading(lines, isTr2).read(dialect, isMtm2 ? headerLine : null, nameAt < input.size() ? input.get(nameAt) : "",
                mtmTrkCockpit(input));
    }

    /** The manifest as far as it is read. */
    private static final class Reading {
        final List<String> lines;
        final boolean isTr2;
        final Map<String, String> named = new LinkedHashMap<>();
        Vec3 axlebarOffset;
        MtmTrk.SuperiorAxlebarOffset superiorAxlebarOffset;
        Vec3 driveshaftPos;
        final Map<String, Vec3> anchors = new LinkedHashMap<>();
        final List<Vec3> scrapePoints = new ArrayList<>();
        final List<String> waveFiles = new ArrayList<>();
        Double numberOfLights;
        final Map<Integer, LightLines> lights = new TreeMap<>();
        final List<Tr2.PartBlock> parts = new ArrayList<>();
        final List<Tr2.FlagBlock> flags = new ArrayList<>();
        final EnumMap<Tr2.MtmEngineSound, String> sounds = new EnumMap<>(Tr2.MtmEngineSound.class);
        final Set<Tr2.MtmEngineSound> soundsRead = new HashSet<>();
        final Map<String, String> unknownFields = new LinkedHashMap<>();
        /** The open block, until a label that is not one of its keys ends it. */
        Tr2.PartBlock part;
        Tr2.FlagBlock flag;

        Reading(List<String> lines, boolean isTr2) {
            this.lines = lines;
            this.isTr2 = isTr2;
        }

        MtmTrk read(MtmTrk.Dialect dialect, String header, String truckName, String cockpit) {
            for (int i = 0; i < lines.size(); i += 2) {
                String label = lines.get(i);
                String value = i + 1 < lines.size() ? lines.get(i + 1) : "";
                if (isTr2 && readTr2(label, value)) continue;
                if (label.equals("Wave File")) {
                    waveFiles.add(value);
                    while (i + 2 < lines.size() && !isMtmTrkLabel(lines.get(i + 2), isTr2)) waveFiles.add(lines.get(++i + 1));
                } else {
                    readPair(label, value);
                }
            }
            return new MtmTrk(dialect, header, truckName, named.get("truckModel"), named.get("tireModel"), named.get("axleModelName"),
                    named.get("shockTextureName"), named.get("barTextureName"), axlebarOffset, superiorAxlebarOffset, driveshaftPos,
                    AxisLabel.finish(anchors), scrapePoints, named.get("Instrument Cluster"), waveFiles, numberOfLights,
                    lights.values().stream().map(LightLines::light).toList(), cockpit,
                    parts.stream().limit(Tr2.MTM_MAX_PARTS).map(Tr2.PartBlock::part).toList(), Math.max(0, parts.size() - Tr2.MTM_MAX_PARTS),
                    flags.stream().limit(Tr2.MTM_MAX_FLAGS).map(Tr2.FlagBlock::flag).toList(), Math.max(0, flags.size() - Tr2.MTM_MAX_FLAGS),
                    Tr2.engineSounds(sounds), unknownFields);
        }

        /** Take a pair only a .TR2 has; false for any other. */
        boolean readTr2(String label, String value) {
            if (label.equals("truckPartModelBaseName")) {
                parts.add(part = new Tr2.PartBlock(value));
                flag = null;
                return true;
            }
            if (!Tr2.isPartKey(label)) part = null;
            else if (part != null && part.read(label, value)) return true;
            if (label.equals("truckFlagTextureName")) {
                flags.add(flag = new Tr2.FlagBlock(value));
                return true;
            }
            if (!Tr2.isFlagKey(label)) flag = null;
            else if (flag != null && flag.read(label, value)) return true;
            Tr2.MtmEngineSound sound = Tr2.engineSoundOf(label);
            if (sound == null) return false;
            // Of a label that is repeated the first counts.
            if (soundsRead.add(sound)) sounds.put(sound, Tr2.engineSoundName(sound, value));
            return true;
        }

        void readPair(String label, String value) {
            switch (label) {
                case "truckModelBaseName", "truckModelName" -> named.put("truckModel", value);
                case "tireModelBaseName", "tireModelName" -> named.put("tireModel", value);
                case "axleModelName", "shockTextureName", "barTextureName", "Instrument Cluster" -> named.put(label, value);
                case "axlebarOffset" -> axlebarOffset = vec3(value);
                case "superiorAxlebarOffset" -> {
                    Vec3 v = vec3(value);
                    superiorAxlebarOffset = new MtmTrk.SuperiorAxlebarOffset(v.x(), v.y(), v.z());
                }
                case "driveshaftPos" -> driveshaftPos = vec3(value);
                case "Number of Lights" -> numberOfLights = Js.orZero(Js.parseInt(value));
                default -> {
                    Matcher light = LIGHT.matcher(label);
                    if (label.startsWith("Scrape point ")) {
                        scrapePoints.add(vec3(value));
                    } else if (light.lookingAt()) {
                        lights.computeIfAbsent(lightIndex(light.group(1)), LightLines::new).read(Js.trim(label.substring(light.end())), value);
                    } else if (!AxisLabel.read(anchors, label, number(value))) {
                        TruckCommon.setField(unknownFields, label, value);
                    }
                }
            }
        }
    }

    /** A light being read. */
    private static final class LightLines {
        final int index;
        Double type;
        Vec3 pos;
        Double bitmapRadius;
        double[] heading;
        double[] cone;
        String coneTexture;
        String sourceBitmap;
        Double msOn;
        Double msOff;
        final List<String> propertyLabels = new ArrayList<>();

        LightLines(int index) {
            this.index = index;
        }

        void read(String property, String value) {
            propertyLabels.add(property);
            String[] parts = value.split(",", -1);
            if (property.startsWith("body axis pos")) {
                pos = vec3(value);
                bitmapRadius = parts.length > 3 ? (Double) number(parts[3]) : null;
            } else if (property.startsWith("type")) {
                type = Js.orZero(Js.parseInt(value));
            } else if (property.startsWith("heading")) {
                heading = numbers(value);
            } else if (property.startsWith("cone:")) {
                cone = numbers(value);
                coneTexture = parts.length > 3 ? Js.trim(parts[3]) : "";
            } else if (property.startsWith("source:")) {
                sourceBitmap = Js.trim(value);
            } else if (property.startsWith("ms on")) {
                msOn = Js.orZero(Js.parseInt(parts[0]));
                msOff = parts.length > 1 ? (Double) Js.orZero(Js.parseInt(parts[1])) : null;
            }
        }

        private static Double part(double[] line, int i) {
            return line == null ? null : (Double) at(line, i);
        }

        MtmTrk.Light light() {
            return new MtmTrk.Light(index, type, pos, bitmapRadius, part(heading, 0), part(heading, 1), part(heading, 2), part(cone, 0),
                    part(cone, 1), part(cone, 2), coneTexture, sourceBitmap, msOn, msOff, List.copyOf(propertyLabels));
        }
    }

    /** The labels that end a "Wave File" run; a .TR2's flags and engine sounds only do in a .TR2. */
    private static boolean isMtmTrkLabel(String line, boolean isTr2) {
        return switch (line) {
            case "truckModelBaseName", "truckModelName", "tireModelBaseName", "tireModelName", "axleModelName", "shockTextureName",
                    "barTextureName", "axlebarOffset", "superiorAxlebarOffset", "driveshaftPos", "Instrument Cluster", "Wave File",
                    "Number of Lights", "truckPartModelBaseName" -> true;
            case "truckFlagTextureName", "flagPos", "flagPole", "flagSize", "flagPart" -> isTr2;
            default -> isTr2 && Tr2.engineSoundOf(line) != null || line.startsWith("Scrape point ") || LIGHT.matcher(line).lookingAt()
                    || AxisLabel.matches(line);
        };
    }

    // ---- values, shared by the MTM and CPR readers

    /** A light's number. The TypeScript fills an array up to it, so one no array can hold is refused. */
    private static int lightIndex(String digits) {
        double index = Js.parseInt(digits);
        if (index > Integer.MAX_VALUE) throw OpenPhotexException.range("Light " + digits + " is out of range.");
        return (int) index;
    }

    /** {@code parseFloat(v) || 0}. */
    static double number(String value) {
        return Js.orZero(Js.parseFloat(value));
    }

    static double[] numbers(String value) {
        String[] parts = value.split(",", -1);
        double[] out = new double[parts.length];
        for (int i = 0; i < out.length; i++) out[i] = number(parts[i]);
        return out;
    }

    static double at(double[] values, int i) {
        return i < values.length ? values[i] : 0;
    }

    static Vec3 vec3(String value) {
        double[] n = numbers(value);
        return new Vec3(at(n, 0), at(n, 1), at(n, 2));
    }
}

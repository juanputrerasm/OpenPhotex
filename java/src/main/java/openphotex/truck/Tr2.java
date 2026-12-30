package openphotex.truck;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import openphotex.internal.Js;
import openphotex.pod.PodArchive;
import openphotex.pod.PodEntry;
import openphotex.truck.TruckCommon.Vec3;

/**
 * What an MTM2.2 truck ({@code TRUCK\<name>.TR2}) adds to a TRK: the destructible parts, with the defaults that come
 * from a part's model, the flags and the engine sounds; and which manifests an archive offers. Ports
 * {@code src/truck/tr2.ts}; see {@code docs/TRUCKS.md}.
 */
public final class Tr2 {
    private Tr2() {}

    /** A truck may name up to 16 parts; a reader ignores the rest. */
    public static final int MTM_MAX_PARTS = 16;

    /** The dent radius of zones 1 to 12, ft: what "reaches" a part without {@code partZones}. */
    public static final List<Double> MTM_ZONE_RADII = List.of(2.0, 2.0, 2.0, 2.0, 1.5, 1.5, 1.5, 1.5, 1.5, 1.5, 1.5, 1.5);

    /** A truck may fly up to 4 flags; a reader ignores the rest. */
    public static final int MTM_MAX_FLAGS = 4;

    /** What each side of a flag is held to, ft: the least and the most. */
    public static final List<Double> MTM_FLAG_SIZE_RANGE = List.of(0.25, 8.0);

    /** The name that makes a gear change silent. */
    public static final String MTM_NO_SOUND = "none";

    /**
     * The axis a part hangs about and the angle, radians.
     *
     * @see #mtmHingePoint
     */
    public record MtmPartHinge(Vec3 axis, double angle) {}

    /**
     * A destructible part.
     *
     * @param modelBaseName {@code MODELS\<base>.bin}, or the file name when it already ends in {@code .bin}
     * @param offset where the model's origin sits, body axes, ft; 0,0,0 is "modelled in place"
     * @param pivot the point it turns about, body axes, after the offset; null is the middle of its box ({@link #mtmPartPivot})
     * @param hinge null when it has none
     * @param zones the scrape points, from 1, that damage it; null when not listed ({@link #mtmPartZones})
     * @param lights the lights, numbered from 0, that go with it
     */
    public record MtmTrkPart(String modelBaseName, Vec3 offset, Vec3 pivot, MtmPartHinge hinge, List<Integer> zones, List<Long> lights) {}

    /** The box of a part's model, ft: its own axes, before the offset. */
    public record MtmPartBox(Vec3 min, Vec3 max) {}

    /**
     * A flag: the cloth and how it moves are the engine's.
     *
     * @param textureName the picture, looked up by its stem as any texture of the truck
     * @param pos the top corner at the pole, body axes, ft; null when the file leaves it out, and then there is no flag
     * @param pole the way the pole points, foot to top, body axes, unit length
     * @param length how far the cloth reaches from the pole, ft
     * @param height how far it runs down the pole, ft
     * @param part the part it is fixed to, from 0, as written; null for the frame. It may name no part
     */
    public record MtmTrkFlag(String textureName, Vec3 pos, Vec3 pole, double length, double height, Long part) {}

    /**
     * The truck's own engine sounds, as named: a file of {@code SOUND\}, the {@code .wav} optional. Null is the stock
     * sound. A gear change may also be {@link #MTM_NO_SOUND}.
     */
    public record MtmEngineSounds(String idle, String run, String throttle, String secondGear, String thirdGear) {
        /** Every sound stock. */
        public static final MtmEngineSounds STOCK = new MtmEngineSounds(null, null, null, null, null);

        public String get(MtmEngineSound sound) {
            return switch (sound) {
                case IDLE -> idle;
                case RUN -> run;
                case THROTTLE -> throttle;
                case SECOND_GEAR -> secondGear;
                case THIRD_GEAR -> thirdGear;
            };
        }
    }

    /** The fields of {@link MtmEngineSounds}. {@code toString} gives the field's name. */
    public enum MtmEngineSound {
        IDLE("idle", "engineIdleSound", "startidl.wav"),
        RUN("run", "engineRunSound", "m1-2-m2.wav"),
        THROTTLE("throttle", "engineThrottleSound", "accel3b.wav"),
        SECOND_GEAR("secondGear", "engineSecondGearSound", "2ndgear.wav"),
        THIRD_GEAR("thirdGear", "engineThirdGearSound", "3rdgear.wav");

        private final String text;
        private final String label;
        private final String stock;

        MtmEngineSound(String text, String label, String stock) {
            this.text = text;
            this.label = label;
            this.stock = stock;
        }

        /** The manifest's label ({@code MTM_ENGINE_SOUND_LABELS}). */
        public String label() {
            return label;
        }

        /** The game's own sound, which the truck's takes the place of ({@code MTM_STOCK_ENGINE_SOUNDS}). */
        public String stock() {
            return stock;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** Whether a file name is a {@code .TR2}: the extension, not the header, is what makes a truck MTM2.2. */
    public static boolean isTr2Name(String name) {
        return Js.lower(Js.trim(name)).endsWith(".tr2");
    }

    // ---- reading

    private static final Pattern PART_KEY = Pattern.compile("part[A-Z]\\w*");
    private static final Pattern FLAG_KEY = Pattern.compile("flag[A-Z]\\w*");

    /** Whether a manifest label belongs to the part block it is in. */
    static boolean isPartKey(String label) {
        return PART_KEY.matcher(label).matches();
    }

    /** Whether a manifest label belongs to the flag block it is in. */
    static boolean isFlagKey(String label) {
        return FLAG_KEY.matcher(label).matches();
    }

    /** Which engine sound a label names, or null. */
    static MtmEngineSound engineSoundOf(String label) {
        for (MtmEngineSound sound : MtmEngineSound.values()) {
            if (sound.label.equals(label)) return sound;
        }
        return null;
    }

    /** An engine sound's name as read: {@code none} is a name only for the gear changes, and leaves a loop stock. */
    static String engineSoundName(MtmEngineSound sound, String value) {
        String name = Js.trim(value);
        if (!Js.lower(name).equals(MTM_NO_SOUND)) return name.isEmpty() ? null : name;
        return sound == MtmEngineSound.SECOND_GEAR || sound == MtmEngineSound.THIRD_GEAR ? MTM_NO_SOUND : null;
    }

    static MtmEngineSounds engineSounds(EnumMap<MtmEngineSound, String> named) {
        return new MtmEngineSounds(named.get(MtmEngineSound.IDLE), named.get(MtmEngineSound.RUN), named.get(MtmEngineSound.THROTTLE),
                named.get(MtmEngineSound.SECOND_GEAR), named.get(MtmEngineSound.THIRD_GEAR));
    }

    /** The distinct whole numbers of a comma list from {@code low} to {@code high}, in order. */
    private static List<Long> whole(String value, double low, double high) {
        List<Long> out = new ArrayList<>();
        for (String text : value.split(",", -1)) {
            double v = Js.parseInt(text);
            if (v >= low && v <= high && !out.contains((long) v)) out.add((long) v);
        }
        return out;
    }

    /** A part block being read. */
    static final class PartBlock {
        private final String modelBaseName;
        private Vec3 offset = new Vec3(0, 0, 0);
        private Vec3 pivot;
        private MtmPartHinge hinge;
        private List<Integer> zones;
        private List<Long> lights = List.of();

        PartBlock(String modelBaseName) {
            this.modelBaseName = modelBaseName;
        }

        /** Apply one key of the block. False for a key this version does not know, which is kept and ignored. */
        boolean read(String label, String value) {
            switch (label) {
                case "partOffset" -> offset = MtmTrkParser.vec3(value);
                case "partPivot" -> pivot = MtmTrkParser.vec3(value);
                case "partHinge" -> {
                    // An axis of no length turns nothing: no hinge.
                    Vec3 axis = MtmTrkParser.vec3(value);
                    boolean turns = axis.x() != 0 || axis.y() != 0 || axis.z() != 0;
                    hinge = turns ? new MtmPartHinge(axis, MtmTrkParser.at(MtmTrkParser.numbers(value), 3)) : null;
                }
                case "partZones" -> {
                    List<Integer> listed = whole(value, 1, MTM_ZONE_RADII.size()).stream().map(Long::intValue).toList();
                    zones = listed.isEmpty() ? null : listed;
                }
                case "partLights" -> lights = whole(value, 0, 9007199254740991.0);
                default -> {
                    return false;
                }
            }
            return true;
        }

        MtmTrkPart part() {
            return new MtmTrkPart(modelBaseName, offset, pivot, hinge, zones, lights);
        }
    }

    /** A flag block being read. */
    static final class FlagBlock {
        private final String textureName;
        private Vec3 pos;
        private Vec3 pole = new Vec3(0, 1, 0);
        private double length = 3;
        private double height = 2;
        private Long part;

        FlagBlock(String textureName) {
            this.textureName = textureName;
        }

        private static double side(double value, double otherwise) {
            return value == 0 ? otherwise : Math.min(MTM_FLAG_SIZE_RANGE.get(1), Math.max(MTM_FLAG_SIZE_RANGE.get(0), value));
        }

        /** Apply one key of the block. False for a key this version does not know, which is kept and ignored. */
        boolean read(String label, String value) {
            switch (label) {
                case "flagPos" -> pos = MtmTrkParser.vec3(value);
                case "flagPole" -> {
                    Vec3 v = MtmTrkParser.vec3(value);
                    double size = Js.hypot(v.x(), v.y(), v.z());
                    pole = size == 0 ? new Vec3(0, 1, 0) : new Vec3(v.x() / size, v.y() / size, v.z() / size);
                }
                case "flagSize" -> {
                    double[] n = MtmTrkParser.numbers(value);
                    length = side(MtmTrkParser.at(n, 0), 3);
                    height = side(MtmTrkParser.at(n, 1), 2);
                }
                case "flagPart" -> {
                    double v = Js.parseInt(value);
                    part = v >= 0 ? (Long) (long) v : null;
                }
                default -> {
                    return false;
                }
            }
            return true;
        }

        MtmTrkFlag flag() {
            return new MtmTrkFlag(textureName, pos, pole, length, height, part);
        }
    }

    // ---- a part's defaults and its turn

    /** A part's pivot in body axes: the one it names, or the middle of its box at its offset. */
    public static Vec3 mtmPartPivot(MtmTrkPart part, MtmPartBox box) {
        if (part.pivot() != null) return part.pivot();
        Vec3 min = box.min();
        Vec3 max = box.max();
        Vec3 offset = part.offset();
        return new Vec3((min.x() + max.x()) / 2 + offset.x(), (min.y() + max.y()) / 2 + offset.y(), (min.z() + max.z()) / 2 + offset.z());
    }

    /**
     * The zones that damage a part, from 1: the ones it lists, or every scrape point within its dent radius of the part's
     * box at its offset. Empty means nothing can ever take the part off.
     */
    public static List<Integer> mtmPartZones(MtmTrkPart part, MtmPartBox box, List<Vec3> scrapePoints) {
        if (part.zones() != null) return part.zones();
        Vec3 min = box.min();
        Vec3 max = box.max();
        Vec3 offset = part.offset();
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < Math.min(MTM_ZONE_RADII.size(), scrapePoints.size()); i++) {
            Vec3 p = scrapePoints.get(i);
            double away = Js.hypot(outside(p.x(), min.x() + offset.x(), max.x() + offset.x()),
                    outside(p.y(), min.y() + offset.y(), max.y() + offset.y()), outside(p.z(), min.z() + offset.z(), max.z() + offset.z()));
            if (away <= MTM_ZONE_RADII.get(i)) out.add(i + 1);
        }
        return out;
    }

    private static double outside(double value, double low, double high) {
        return Math.max(Math.max(low - value, 0), value - high);
    }

    /** {@link #mtmHingePoint(Vec3, Vec3, MtmPartHinge, double)} turned all the way. */
    public static Vec3 mtmHingePoint(Vec3 point, Vec3 pivot, MtmPartHinge hinge) {
        return mtmHingePoint(point, pivot, hinge, hinge.angle());
    }

    /**
     * A point of a part, body axes, once the part hangs from its hinge by {@code angle}. The usual rotation matrix on the
     * body axes' own numbers: about +x by a positive angle, +y goes to +z.
     */
    public static Vec3 mtmHingePoint(Vec3 point, Vec3 pivot, MtmPartHinge hinge, double angle) {
        Vec3 axis = hinge.axis();
        double size = Js.hypot(axis.x(), axis.y(), axis.z());
        double length = size == 0 || Double.isNaN(size) ? 1 : size;
        double kx = axis.x() / length;
        double ky = axis.y() / length;
        double kz = axis.z() / length;
        double x = point.x() - pivot.x();
        double y = point.y() - pivot.y();
        double z = point.z() - pivot.z();
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        double along = (kx * x + ky * y + kz * z) * (1 - c);
        return new Vec3(
                pivot.x() + x * c + (ky * z - kz * y) * s + kx * along,
                pivot.y() + y * c + (kz * x - kx * z) * s + ky * along,
                pivot.z() + z * c + (kx * y - ky * x) * s + kz * along);
    }

    // ---- archives

    private static final String REST = "[^\n\r\u2028\u2029]*";
    private static final Pattern TR2_PATH = Pattern.compile("TRUCK/" + REST + "\\.TR2");
    private static final Pattern TRK_PATH = Pattern.compile("TRUCK/" + REST + "\\.TRK");
    private static final Pattern CAR_PATH = Pattern.compile("VEHICLE/" + REST + "\\.CAR");

    /**
     * The truck and car manifests of an archive, in its own order: {@code TRUCK/*.TRK}, {@code TRUCK/*.TR2} and
     * {@code VEHICLE/*.CAR}. Of a {@code .TRK} and a {@code .TR2} with one stem only the {@code .TR2} is listed: the
     * {@code .TRK} is there for older readers.
     */
    public static List<PodEntry> findTruckManifests(PodArchive archive) {
        Set<String> tr2 = archive.entries().stream().map(PodEntry::normalizedName)
                .filter(name -> TR2_PATH.matcher(name).matches()).collect(Collectors.toSet());
        return archive.entries().stream().filter(entry -> {
            String name = entry.normalizedName();
            return tr2.contains(name) || CAR_PATH.matcher(name).matches()
                    || TRK_PATH.matcher(name).matches() && !tr2.contains(name.substring(0, name.length() - 3) + "TR2");
        }).toList();
    }
}

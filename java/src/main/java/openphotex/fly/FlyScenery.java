package openphotex.fly;

import static openphotex.fly.FlyTagged.flyTag;
import static openphotex.fly.FlyTagged.flyTags;
import static openphotex.fly.FlyTagged.parseFlyAngle;
import static openphotex.fly.FlyTagged.parseFlyTagged;

import java.util.ArrayList;
import java.util.List;
import openphotex.Windows1252;
import openphotex.fly.FlyGlobe.FlyBounds;
import openphotex.fly.FlyTagged.FlyTag;
import openphotex.internal.Js;

/**
 * A Fly! scenery set's manifest ({@code <SET>.SCF}) and its object placement files ({@code SCENERY.Sxx}). Ports
 * {@code src/fly/scenery.ts}, which shows both layouts; see also {@code docs/FLY.md}.
 */
public final class FlyScenery {
    private FlyScenery() {}

    /** {@code <flag>} bit 0: move the model vertically so that its lowest point rests on the terrain. */
    public static final int FLY_OBJECT_SNAP_TO_GROUND = 1;

    /**
     * @param coverage the area the set's detailed scenery covers, or null
     * @param load the area within which the game loads the set, or null
     * @param files the archives the set is made of, as written
     */
    public record FlySceneryManifest(String name, FlyBounds coverage, FlyBounds load, List<String> files) {}

    /**
     * One model of an object: a named part, or a model shown within a range of distances.
     *
     * @param file as written: .BIN, .BSP or .ARM
     * @param near with {@code far} the distance range of a {@code <mdst>} model, in the file's units; else null
     */
    public record FlyObjectModel(String part, String file, Double near, Double far) {}

    /**
     * One placed object.
     *
     * @param kind {@code mobj} (model), {@code becn} (beacon) or {@code wdsk} (windsock) in the stock files
     * @param name {@code NO-NAME} for most objects
     * @param flag as written, a signed 32-bit word
     * @param altitude presumably feet above sea level
     * @param orientation three angles, presumably radians, with the heading in the middle one
     * @param lens on beacons, else null
     */
    public record FlySceneryObject(
            String kind, String type, String id, String name, Double flag, boolean snapToGround, Double detail, double latitude,
            double longitude, double altitude, double[] orientation, List<FlyObjectModel> models, Double lens) {}

    /** @param warnings the objects skipped because their position cannot be read */
    public record FlySceneryObjects(List<FlySceneryObject> objects, List<String> warnings) {}

    public static FlySceneryManifest parseFlyScf(byte[] bytes, String sourceName) {
        return parseFlyScf(Windows1252.decode(bytes), sourceName);
    }

    /** Parse a {@code .SCF} manifest. */
    public static FlySceneryManifest parseFlyScf(String text, String sourceName) {
        List<FlyTag> tags = parseFlyTagged(text, sourceName);
        return new FlySceneryManifest(value(tags, "name", ""), bounds(flyTag(tags, "call"), flyTag(tags, "caur")),
                bounds(flyTag(tags, "ldll"), flyTag(tags, "ldur")), flyTags(tags, "file").stream().flatMap(t -> t.values().stream()).toList());
    }

    /** The first value of the first tag named {@code tag}, or {@code otherwise}. */
    private static String value(List<FlyTag> tags, String tag, String otherwise) {
        return value(flyTag(tags, tag), 0, otherwise);
    }

    private static String value(FlyTag tag, int index, String otherwise) {
        String value = tag == null ? null : tag.value(index);
        return value == null ? otherwise : value;
    }

    private static FlyBounds bounds(FlyTag lowerLeft, FlyTag upperRight) {
        Double south = parseFlyAngle(value(lowerLeft, 0, ""));
        Double west = parseFlyAngle(value(lowerLeft, 1, ""));
        Double north = parseFlyAngle(value(upperRight, 0, ""));
        Double east = parseFlyAngle(value(upperRight, 1, ""));
        return south == null || west == null || north == null || east == null ? null : new FlyBounds(south, west, north, east);
    }

    public static FlySceneryObjects parseFlySceneryObjects(byte[] bytes, String sourceName) {
        return parseFlySceneryObjects(Windows1252.decode(bytes), sourceName);
    }

    /** Parse a {@code SCENERY.Sxx} file. */
    public static FlySceneryObjects parseFlySceneryObjects(String text, String sourceName) {
        List<FlySceneryObject> objects = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        for (FlyTag wobj : flyTags(parseFlyTagged(text, sourceName), "wobj")) {
            List<FlyTag> body = wobj.blocks().isEmpty() ? List.of() : wobj.blocks().get(0);
            FlyTag geop = flyTag(body, "geop");
            Double latitude = parseFlyAngle(value(geop, 0, ""));
            Double longitude = parseFlyAngle(value(geop, 1, ""));
            String id = value(body, "id", "");
            if (latitude == null || longitude == null) {
                warnings.add(sourceName + ": object " + (id.isEmpty() ? objects.size() : id) + " has no readable <geop>");
                continue;
            }
            Double flag = number(body, "flag");
            objects.add(new FlySceneryObject(value(wobj, 0, ""), value(body, "type", ""), id, value(body, "name", ""), flag,
                    flag != null && (Js.toInt32(flag) & FLY_OBJECT_SNAP_TO_GROUND) != 0, number(body, "detl"), latitude, longitude,
                    Js.orZero(Js.number(value(geop, 2, "0"))), orientation(value(body, "iang", "")), models(body), number(body, "lens")));
        }
        return new FlySceneryObjects(objects, warnings);
    }

    private static double[] orientation(String angles) {
        String[] parts = angles.split(",", -1);
        double[] out = new double[3];
        for (int i = 0; i < Math.min(3, parts.length); i++) out[i] = Js.orZero(Js.number(parts[i]));
        return out;
    }

    private static List<FlyObjectModel> models(List<FlyTag> body) {
        List<FlyTag> managers = new ArrayList<>(flyTags(body, "mmgr"));
        managers.addAll(flyTags(body, "nmgr"));
        List<FlyObjectModel> models = new ArrayList<>();
        for (FlyTag manager : managers) {
            for (List<FlyTag> block : manager.blocks()) {
                for (FlyTag tag : block) {
                    List<String> v = tag.values();
                    if (tag.tag().equals("modl") && v.size() >= 2) {
                        models.add(new FlyObjectModel(v.get(0), v.get(1), null, null));
                    } else if (tag.tag().equals("mdst") && v.size() >= 4) {
                        models.add(new FlyObjectModel(v.get(0), v.get(1), Js.number(v.get(2)), Js.number(v.get(3))));
                    }
                }
            }
        }
        return models;
    }

    /** A tag's value as a number, or null when it is missing or not finite. */
    private static Double number(List<FlyTag> tags, String tag) {
        String value = value(tags, tag, null);
        double n = value == null ? Double.NaN : Js.number(value);
        return Js.isFinite(n) ? (Double) n : null;
    }
}

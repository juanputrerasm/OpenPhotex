package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;
import openphotex.truck.MtmTrk;
import openphotex.truck.MtmTrkParser;
import openphotex.truck.Tr2;
import openphotex.truck.TruckCommon.Vec3;

/**
 * Writes the MTM2 2.1 truck manifest and the MTM2.2 destructible truck ({@code .TR2}): label/value lines, CRLF, in the
 * stock order. The readers drop blank lines and pair what is left, so an empty value would shift every later label and
 * is refused. The truck writers of {@code src/mtm/write.ts}.
 */
public final class Mtm2TruckWriter {
    private Mtm2TruckWriter() {}

    private static final String CRLF = "\r\n";

    /**
     * The 2.1 manifest's fields. A null vector is written as 0,0,0; a null name is refused when written.
     *
     * @param wheelAnchors keyed by {@link MtmTrkParser#MTM_WHEEL_KEYS}; a missing wheel is written at the origin
     * @param superiorAxlebarOffset the 2.1 second axle-bar set, written last; null for none
     */
    public record Mtm2Trk(
            String truckName, String truckModelBaseName, String tireModelBaseName, String axleModelName, String shockTextureName,
            String barTextureName, Vec3 axlebarOffset, Vec3 driveshaftPos, Map<String, Vec3> wheelAnchors, List<Vec3> scrapePoints,
            String instrumentCluster, List<String> waveFiles, List<Mtm2TrkLight> lights,
            MtmTrk.SuperiorAxlebarOffset superiorAxlebarOffset) {

        /** A manifest as read. MTM1 trucks leave names null that have to be filled in. */
        public static Mtm2Trk of(MtmTrk t) {
            return new Mtm2Trk(t.truckName(), t.truckModelBaseName(), t.tireModelBaseName(), t.axleModelName(), t.shockTextureName(),
                    t.barTextureName(), t.axlebarOffset(), t.driveshaftPos(), t.wheelAnchors(), t.scrapePoints(), t.instrumentCluster(),
                    t.waveFiles(), t.lights().stream().map(Mtm2TrkLight::of).toList(), t.superiorAxlebarOffset());
        }
    }

    /** A light. Null is 0, or an empty text; {@code sourceBitmap} has to be given. */
    public record Mtm2TrkLight(
            Double type, Vec3 pos, Double bitmapRadius, Double heading, Double pitch, Double spinSpeed, Double coneLength,
            Double coneBaseRadius, Double coneRimRadius, String coneTexture, String sourceBitmap, Double msOn, Double msOff) {

        /** A light as read. */
        public static Mtm2TrkLight of(MtmTrk.Light l) {
            return new Mtm2TrkLight(l.type(), l.pos(), l.bitmapRadius(), l.heading(), l.pitch(), l.spinSpeed(), l.coneLength(),
                    l.coneBaseRadius(), l.coneRimRadius(), l.coneTexture(), l.sourceBitmap(), l.msOn(), l.msOff());
        }
    }

    /**
     * A destructible part; what is null (or an offset of 0,0,0, or an empty list) is not written.
     *
     * @param zones scrape points, from 1
     * @param lights lights, from 0
     */
    public record Mtm2TrkPart(
            String modelBaseName, Vec3 offset, Vec3 pivot, Tr2.MtmPartHinge hinge, List<Integer> zones, List<Long> lights) {

        /** A part as read. */
        public static Mtm2TrkPart of(Tr2.MtmTrkPart p) {
            return new Mtm2TrkPart(p.modelBaseName(), p.offset(), p.pivot(), p.hinge(), p.zones(), p.lights());
        }
    }

    /**
     * A flag.
     *
     * @param pole null, or straight up, is not written
     * @param length null for 3
     * @param height null for 2
     * @param part the part it is fixed to, from 0; null for the frame
     */
    public record Mtm2TrkFlag(String textureName, Vec3 pos, Vec3 pole, Double length, Double height, Long part) {
        /** A flag as read. */
        public static Mtm2TrkFlag of(Tr2.MtmTrkFlag f) {
            return new Mtm2TrkFlag(f.textureName(), f.pos(), f.pole(), f.length(), f.height(), f.part());
        }
    }

    /**
     * An MTM2.2 destructible truck. The TypeScript's {@code Mtm2Tr2} extends {@code Mtm2Trk}; here it holds one.
     *
     * @param truck the 2.1 fields; its {@code truckModelBaseName} is the frame, which never comes off
     * @param parts at most {@link Tr2#MTM_MAX_PARTS}
     * @param flags at most {@link Tr2#MTM_MAX_FLAGS}; null for none
     * @param engineSounds only the sounds that are named are written; null for none
     */
    public record Mtm2Tr2(Mtm2Trk truck, List<Mtm2TrkPart> parts, List<Mtm2TrkFlag> flags, Tr2.MtmEngineSounds engineSounds) {
        /** A manifest as read. */
        public static Mtm2Tr2 of(MtmTrk t) {
            return new Mtm2Tr2(Mtm2Trk.of(t), t.parts().stream().map(Mtm2TrkPart::of).toList(),
                    t.flags().stream().map(Mtm2TrkFlag::of).toList(), t.engineSounds());
        }
    }

    /**
     * The MTM2 2.1 truck manifest.
     *
     * @throws OpenPhotexException (code {@code RangeError}) for an empty name, wave file or light bitmap, or text that
     *     windows-1252 cannot hold
     */
    public static byte[] writeMtm2Trk(Mtm2Trk truck) {
        return truckManifest("MTM2.1 truckName", truck, List.of(), List.of(), Tr2.MtmEngineSounds.STOCK);
    }

    /**
     * The MTM2.2 {@code .TR2}: the 2.1 manifest under its own header, the parts and flags after the frame, and the engine
     * sounds before the instrument cluster.
     *
     * @throws OpenPhotexException (code {@code RangeError}) for what {@link #writeMtm2Trk} refuses and what a reader would
     *     drop: a 17th part or 5th flag, a zone, light or part the truck does not have, a hinge without an axis, a flag
     *     without a place
     */
    public static byte[] writeMtm2Tr2(Mtm2Tr2 truck) {
        List<Mtm2TrkFlag> flags = truck.flags() == null ? List.of() : truck.flags();
        if (truck.parts().size() > Tr2.MTM_MAX_PARTS) {
            throw OpenPhotexException.range(truck.parts().size() + " parts; a .TR2 holds " + Tr2.MTM_MAX_PARTS + ".");
        }
        if (flags.size() > Tr2.MTM_MAX_FLAGS) {
            throw OpenPhotexException.range(flags.size() + " flags; a .TR2 holds " + Tr2.MTM_MAX_FLAGS + ".");
        }
        return truckManifest("MTM2.2 truckName", truck.truck(), truck.parts(), flags,
                truck.engineSounds() == null ? Tr2.MtmEngineSounds.STOCK : truck.engineSounds());
    }

    private static byte[] truckManifest(
            String header, Mtm2Trk truck, List<Mtm2TrkPart> parts, List<Mtm2TrkFlag> flags, Tr2.MtmEngineSounds sounds) {
        Lines out = new Lines();
        out.pair(header, truck.truckName());
        out.pair("truckModelBaseName", truck.truckModelBaseName());
        for (Mtm2TrkPart part : parts) {
            out.pair("truckPartModelBaseName", part.modelBaseName());
            if (part.offset() != null && !isZero(part.offset())) out.pair("partOffset", vec(part.offset()));
            if (part.pivot() != null) out.pair("partPivot", vec(part.pivot()));
            if (part.hinge() != null) {
                if (isZero(part.hinge().axis())) throw OpenPhotexException.range("partHinge of " + part.modelBaseName() + " has no axis.");
                out.pair("partHinge", vec(part.hinge().axis()) + "," + six(part.hinge().angle()));
            }
            out.numbers("partZones", part.zones(), 1, Tr2.MTM_ZONE_RADII.size());
            out.numbers("partLights", part.lights(), 0, truck.lights().size() - 1);
        }
        for (Mtm2TrkFlag flag : flags) {
            if (flag.pos() == null) throw OpenPhotexException.range("Flag " + flag.textureName() + " has no place.");
            out.pair("truckFlagTextureName", flag.textureName());
            out.pair("flagPos", vec(flag.pos()));
            Vec3 pole = flag.pole();
            if (pole != null && (!isZero(pole.x()) || !isZero(pole.z()) || pole.y() < 0)) out.pair("flagPole", vec(pole));
            out.pair("flagSize", six(flag.length() == null ? 3 : flag.length()) + "," + six(flag.height() == null ? 2 : flag.height()));
            if (flag.part() != null) out.numbers("flagPart", List.of(flag.part()), 0, parts.size() - 1);
        }
        out.pair("tireModelBaseName", truck.tireModelBaseName());
        out.pair("axleModelName", truck.axleModelName());
        out.pair("shockTextureName", truck.shockTextureName());
        out.pair("barTextureName", truck.barTextureName());
        out.pair("axlebarOffset", vec(truck.axlebarOffset()));
        out.pair("driveshaftPos", vec(truck.driveshaftPos()));
        // By axis: all four x, then all four y, then all four z.
        for (int axis = 0; axis < 3; axis++) {
            for (String key : MtmTrkParser.MTM_WHEEL_KEYS) {
                Vec3 wheel = truck.wheelAnchors().get(key);
                double value = wheel == null ? 0 : axis == 0 ? wheel.x() : axis == 1 ? wheel.y() : wheel.z();
                out.pair(key + "." + "xyz".charAt(axis), six(value));
            }
        }
        for (int i = 0; i < truck.scrapePoints().size(); i++) {
            out.pair("Scrape point " + (i + 1) + " body axis x,y,z", vec(truck.scrapePoints().get(i)));
        }
        for (Tr2.MtmEngineSound sound : Tr2.MtmEngineSound.values()) {
            String name = sounds.get(sound);
            if (name != null && !name.isEmpty()) out.pair(sound.label(), name);
        }
        out.pair("Instrument Cluster", truck.instrumentCluster());
        out.line("Wave File");
        for (String name : truck.waveFiles()) out.line(filled("Wave File", name));
        out.pair("Number of Lights", Integer.toString(truck.lights().size()));
        for (int i = 0; i < truck.lights().size(); i++) {
            Mtm2TrkLight light = truck.lights().get(i);
            String label = "Light " + i;
            out.pair(label + " type", whole(light.type()));
            out.pair(label + " body axis pos x,y,z (ft), bitmap radius (ft)", vec(light.pos()) + "," + six(light.bitmapRadius()));
            out.pair(label + " heading (rad), pitch (rad), heading spin speed (rad/sec)",
                    six(light.heading()) + "," + six(light.pitch()) + "," + six(light.spinSpeed()));
            out.pair(label + " cone: length (ft), base radius (ft), rim radius (ft), texture name",
                    six(light.coneLength()) + "," + six(light.coneBaseRadius()) + "," + six(light.coneRimRadius()) + ","
                            + (light.coneTexture() == null ? "" : light.coneTexture()));
            out.pair(label + " source: bitmap name", light.sourceBitmap());
            out.pair(label + " ms on, ms off (0 if light doesn't blink)", whole(light.msOn()) + "," + whole(light.msOff()));
        }
        if (truck.superiorAxlebarOffset() != null) {
            MtmTrk.SuperiorAxlebarOffset bar = truck.superiorAxlebarOffset();
            out.pair("superiorAxlebarOffset", six(bar.frontAxleY()) + "," + six(bar.rearAxleY()) + "," + six(bar.middleY()));
        }
        return out.bytes();
    }

    /** The manifest's lines so far. */
    private static final class Lines {
        private final List<String> lines = new ArrayList<>();

        void line(String text) {
            lines.add(text);
        }

        void pair(String label, String value) {
            lines.add(label);
            lines.add(filled(label, value));
        }

        void numbers(String label, List<? extends Number> values, long low, long high) {
            if (values == null || values.isEmpty()) return;
            List<String> text = new ArrayList<>();
            for (Number v : values) {
                if (v.longValue() < low || v.longValue() > high) {
                    throw OpenPhotexException.range(label + " " + v + " is not one of the truck's (" + low + " to " + high + ").");
                }
                text.add(v.toString());
            }
            pair(label, String.join(",", text));
        }

        byte[] bytes() {
            String text = String.join(CRLF, lines) + CRLF;
            int bad = Windows1252.firstUnencodable(text);
            if (bad >= 0) {
                throw OpenPhotexException.range("\"" + text.charAt(bad) + "\" cannot be written in a windows-1252 text file.");
            }
            return Windows1252.encode(text);
        }
    }

    private static String filled(String label, String value) {
        if (value == null || Js.trim(value).isEmpty()) {
            throw OpenPhotexException.range(label + " has no value; a truck manifest cannot carry an empty line.");
        }
        return value;
    }

    private static boolean isZero(double value) {
        return value == 0 || Double.isNaN(value);
    }

    private static boolean isZero(Vec3 v) {
        return isZero(v.x()) && isZero(v.y()) && isZero(v.z());
    }

    private static String whole(Double value) {
        return Js.string(value == null ? 0 : value);
    }

    private static String six(Double value) {
        return six(value == null ? 0 : value.doubleValue());
    }

    private static String six(double value) {
        return Js.toFixed(Js.isFinite(value) ? value : 0, 6);
    }

    private static String vec(Vec3 v) {
        return v == null ? "0.000000,0.000000,0.000000" : six(v.x()) + "," + six(v.y()) + "," + six(v.z());
    }
}

package openphotex.truck;

import java.util.List;
import java.util.Map;
import openphotex.truck.TruckCommon.Vec3;

/**
 * A Monster Truck Madness truck manifest, as {@link MtmTrkParser#parseMtmTrkLines} reads it. Units are feet and radians.
 *
 * @param header the header line as written ("MTM2 truckName"), or null for headerless MTM1
 * @param truckModelBaseName "truckModelBaseName" (MTM2 stem) or "truckModelName" (MTM1 file name)
 * @param tireModelBaseName "tireModelBaseName" or "tireModelName"
 * @param superiorAxlebarOffset the MTM2.1 three-value form
 * @param wheelAnchors every "&lt;key&gt;.x/.y/.z" group, keyed by &lt;key&gt;; see {@link MtmTrkParser#MTM_WHEEL_KEYS}
 * @param cockpit Community Patch 4's custom 3D cockpit: the .CPT the last two lines name, or null
 * @param parts MTM2.2: the destructible parts, in file order, at most {@link Tr2#MTM_MAX_PARTS}
 * @param partsIgnored MTM2.2: how many parts past that the file names, which are not read
 * @param flags MTM2.2: the flags, in file order, at most {@link Tr2#MTM_MAX_FLAGS}
 * @param flagsIgnored MTM2.2: how many flags past that the file names, which are not read
 * @param engineSounds MTM2.2: the truck's own engine sounds; all null in every other dialect
 * @param unknownFields any other label/value pair, the last occurrence winning
 */
public record MtmTrk(
        Dialect dialect, String header, String truckName, String truckModelBaseName, String tireModelBaseName, String axleModelName,
        String shockTextureName, String barTextureName, Vec3 axlebarOffset, SuperiorAxlebarOffset superiorAxlebarOffset,
        Vec3 driveshaftPos, Map<String, Vec3> wheelAnchors, List<Vec3> scrapePoints, String instrumentCluster, List<String> waveFiles,
        Double numberOfLights, List<Light> lights, String cockpit, List<Tr2.MtmTrkPart> parts, int partsIgnored,
        List<Tr2.MtmTrkFlag> flags, int flagsIgnored, Tr2.MtmEngineSounds engineSounds, Map<String, String> unknownFields) {

    /** {@code MtmTrkDialect}. {@code toString} gives the TypeScript name. */
    public enum Dialect {
        MTM1("MTM1"),
        MTM2("MTM2"),
        /** The Community Patch form. */
        MTM2_1("MTM2.1"),
        /** The destructible truck, {@code .TR2}. */
        MTM2_2("MTM2.2");

        private final String text;

        Dialect(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** Front axle, rear axle and middle bar heights. */
    public record SuperiorAxlebarOffset(double frontAxleY, double rearAxleY, double middleY) {}

    /**
     * One light ({@code MtmTrkLight}). A property the file does not give is null.
     *
     * @param type 0 headlight, 1 brake, 3 roof, 4 special, 5 backup
     * @param bitmapRadius the fourth "body axis pos" value; null when the line has only three
     * @param propertyLabels property labels exactly as written, for each property read
     */
    public record Light(
            int index, Double type, Vec3 pos, Double bitmapRadius, Double heading, Double pitch, Double spinSpeed, Double coneLength,
            Double coneBaseRadius, Double coneRimRadius, String coneTexture, String sourceBitmap, Double msOn, Double msOff,
            List<String> propertyLabels) {}
}

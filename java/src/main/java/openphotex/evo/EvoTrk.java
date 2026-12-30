package openphotex.evo;

import java.util.List;
import java.util.Map;
import openphotex.truck.TruckCommon.Vec3;

/**
 * A 4x4 Evolution vehicle manifest, as {@link EvoTrkParser} reads it. Absent fields are null; positions are in feet.
 *
 * @param version 6 or 7
 * @param game 1 for 4x4 Evolution, 2 for 4x4 Evolution 2
 * @param wheelAnchors keyed by the manifest labels in {@link EvoTrkParser#EVO_WHEEL_KEYS}
 * @param specs every other label/value pair: a scalar as a {@code Double}, a comma tuple or a counted list (under its
 *     "&lt;name&gt;[]" label) as a {@code double[]}, text as a {@code String} (truckMake, truckModel, truckClass and
 *     teamRequirement always stay text)
 * @param rawValues the raw value line of each scalar label/value pair, including the named fields
 * @param fieldOrder scalar labels and counted-list labels in file order, repeats included
 */
public record EvoTrk(
        String sourceName, int version, int game, String truckName, String truckModelBaseName, String tireModelBaseName,
        String axleModelName, String shockTextureName, String barTextureName, Vec3 axlebarOffset, Vec3 driveshaftPos,
        Map<String, Vec3> wheelAnchors, List<Vec3> scrapePoints, String instrumentCluster, Double numberOfLights, List<Light> lights,
        List<Color> colors, List<String> stockParts, List<String> waveFiles, Map<String, Object> specs, String signature,
        Map<String, String> rawValues, List<String> fieldOrder) {

    /** One light ({@code EvoTrkLight}). A property the file does not give is null. */
    public record Light(
            int index, Double type, Vec3 pos, Double bitmapRadius, Double heading, Double pitch, Double spinSpeed, Double coneLength,
            Double coneBaseRadius, Double coneRimRadius, String coneTexture, String sourceBitmap, Double msOn, Double msOff) {}

    /**
     * A paint scheme ({@code EvoTrkColor}): an HSV shift, the RGB swatch the garage shows for it as written (not rounded or
     * clamped), and a decal texture ("NULL" in every stock entry).
     */
    public record Color(double hue, double saturation, double brightness, double red, double green, double blue, String textureName) {}
}

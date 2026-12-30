package openphotex.nocturne;

import java.util.ArrayList;
import java.util.List;
import openphotex.internal.Js;

/**
 * Nocturne's scenes ({@code .SET}, version 26). Ports {@code src/nocturne/set.ts}. Every {@code double[]} is a line's
 * numbers, however many it has; a single number that cannot be read is NaN.
 *
 * @param environmentModel with {@code sky} and {@code worldGeometry}, what follows the flag on their lines
 * @param trailingLines what follows the cameras, as written
 */
public record NocturneSet(
        int version, double unitScale, String palette, String geometry, double geometryScale, SetFog fog, double[] water,
        String environmentModel, boolean transparentWater, boolean hasSky, String sky, String worldGeometry, long weatherType,
        List<SetLight> lights, List<SetCamera> cameras, List<String> trailingLines) {

    public record SetFog(double[] colour, double[] velocity, double[] range, double temperature) {}

    public record SetLight(
            String name, double[] position, double[] orientation, double fov, double aspect, double intensity, double type,
            double[] colourAndAttenuation, double[] size, List<String> filters, double blendFilter, double filterFrame, double[] filterMotion,
            double[] timing, List<double[]> visibleIn) {}

    /**
     * @param viewMatrix three rows
     * @param fog the camera's own, null when it uses the scene's
     */
    public record SetCamera(
            String name, double[] position, double[] orientation, double fov, List<double[]> viewMatrix, boolean usesGlobalFog, SetFog fog,
            double[] boxMin, double[] boxMax, double reverbPreset) {}

    /** @param name for the error messages */
    public static NocturneSet parseNocturneSet(byte[] bytes, String name) {
        Reader r = new Reader(NocturneText.lines(bytes, name));
        long version = r.text.count("version");
        if (version != 26) throw r.text.error(": unsupported SET version " + version + ".");
        double unitScale = r.text.number("unit scale");
        String palette = r.text.next("palette");
        String geometry = r.text.next("geometry");
        double geometryScale = r.text.number("geometry scale");
        SetFog fog = r.fog();
        double[] water = r.nums("waterHeight", "water");
        String environmentModel = r.afterFlag("useEnviroModel", "environment model");
        boolean transparentWater = r.count("transparentWaterFlag", "transparent water") != 0;
        boolean hasSky = r.count("hasSky", "has sky") != 0;
        String sky = afterComma(r.text.next("sky"));
        String worldGeometry = r.afterFlag("useWorldGeometryFlag", "world geometry");
        long weatherType = r.count("weatherType", "weather type");
        long lightCount = r.count("lightCount", "light count");
        List<SetLight> lights = new ArrayList<>();
        for (long i = 0; i < lightCount; i++) lights.add(r.light());
        long cameraCount = r.count("cameraCount", "camera count");
        List<SetCamera> cameras = new ArrayList<>();
        for (long i = 0; i < cameraCount; i++) cameras.add(r.camera());
        return new NocturneSet((int) version, unitScale, palette, geometry, geometryScale, fog, water, environmentModel, transparentWater, hasSky,
                sky, worldGeometry, weatherType, lights, cameras, r.text.rest());
    }

    private static String afterComma(String line) {
        int comma = line.indexOf(',');
        return comma < 0 ? "" : line.substring(comma + 1);
    }

    /** Values under label lines, of which only the start is checked. */
    private record Reader(NocturneText text) {
        void label(String expected) {
            String got = text.next(expected);
            if (!Js.lower(got).startsWith(Js.lower(expected))) throw text.error(": expected " + expected + ", got '" + got + "'.");
        }

        double[] nums(String label, String what) {
            label(label);
            return text.nums(what);
        }

        double number(String label, String what) {
            label(label);
            return text.number(what);
        }

        long count(String label, String what) {
            label(label);
            return text.count(what);
        }

        String afterFlag(String label, String what) {
            label(label);
            return afterComma(text.next(what));
        }

        SetFog fog() {
            return new SetFog(nums("fogR", "fog colour"), nums("fogVel", "fog velocity"), text.nums("fog range"), text.number("fog temperature"));
        }

        SetLight light() {
            label("-- light name");
            String name = text.next("light name");
            double[] position = nums("pos", "position");
            double[] orientation = nums("orient", "orientation");
            double fov = number("fov", "fov");
            double aspect = number("aspect", "aspect");
            double intensity = number("intensity", "intensity");
            double type = number("type", "type");
            double[] colourAndAttenuation = nums("R,G,B", "colour and attenuation");
            double[] size = nums("sizeX", "size");
            long filterCount = count("filterCount", "filter count");
            double blendFilter = number("blendFilter", "blend filter");
            List<String> filters = NocturneText.list(filterCount, () -> text.next("filter"));
            double filterFrame = number("filterFrame", "filter frame");
            double[] filterMotion = nums("moveFilter", "filter motion");
            double[] timing = nums("onTime", "timing");
            List<double[]> visibleIn = NocturneText.list(count("visible", "visibility count"), () -> text.nums("visibility record"));
            return new SetLight(name, position, orientation, fov, aspect, intensity, type, colourAndAttenuation, size, filters, blendFilter,
                    filterFrame, filterMotion, timing, visibleIn);
        }

        SetCamera camera() {
            label("-- camera name");
            String name = text.next("camera name");
            double[] position = nums("pos", "position");
            double[] orientation = nums("orient", "orientation");
            double fov = number("fov", "fov");
            label("vmat");
            List<double[]> viewMatrix = NocturneText.list(3, () -> text.nums("view matrix row"));
            boolean usesGlobalFog = text.count("global fog flag") != 0;
            SetFog fog = usesGlobalFog ? null : fog();
            double[] boxMin = nums("box min", "box min");
            double[] boxMax = text.nums("box max");
            double reverbPreset = number("reverbPreset", "reverb preset");
            return new SetCamera(name, position, orientation, fov, viewMatrix, usesGlobalFog, fog, boxMin, boxMax, reverbPreset);
        }
    }
}

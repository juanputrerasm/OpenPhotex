package openphotex.tv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import openphotex.internal.Js;

/**
 * Hellbender's quakes (.QKE): the terrain cells and ground boxes that move between two heights (doors, lifts,
 * crushers). Ports {@code src/tv/hb-qke.ts}, which gives the script's layout. Terminal Velocity's file of that name is
 * another format.
 */
public final class HbQke {
    private HbQke() {}

    /** Engine units per height step in a quake's limits. */
    public static final int HB_QUAKE_HEIGHT_UNIT = 128;

    /** What ground and box quakes share. */
    public sealed interface HbQuakeBase permits HbGroundQuake, HbBoxQuake {
        int index();

        double mode();

        /** The upper limit, engine units (128 per height step). */
        double upper();

        double lower();

        /** The upper limit in height steps. */
        double upperStep();

        double lowerStep();

        double startDirection();

        /** Travel and wait times, in the engine's frame-clock units. */
        double riseTime();

        double topWait();

        double fallTime();

        double bottomWait();

        /** 1 loops, 2 runs once and stops. */
        double endMode();

        /** What follows the end mode on its line. */
        double[] flags();

        /** Rise, fall, at top, at bottom and a fifth sound; null for none. */
        List<String> sounds();

        double additionalInfo();

        /** Four integers of unknown meaning. */
        double[] unnamed();
    }

    /**
     * A quake of a rectangle of cells, inclusive and wrapping on the 128 grid.
     *
     * @param layer 1 surface, 2 cavern floor, 3 cavern ceiling
     */
    public record HbGroundQuake(
            int index, double mode, double upper, double lower, double upperStep, double lowerStep, double startDirection,
            double riseTime, double topWait, double fallTime, double bottomWait, double endMode, double[] flags, List<String> sounds,
            double additionalInfo, double[] unnamed, double x0, double z0, double x1, double z1, double layer) implements HbQuakeBase {}

    /**
     * A quake of one ground box.
     *
     * @param layer 1 the surface boxes, any other value the cavern's
     * @param switchFlag not 0 when the box is a switch another quake watches
     * @param switchTextures the switch's two states; null for none
     */
    public record HbBoxQuake(
            int index, double mode, double upper, double lower, double upperStep, double lowerStep, double startDirection,
            double riseTime, double topWait, double fallTime, double bottomWait, double endMode, double[] flags, List<String> sounds,
            double additionalInfo, double[] unnamed, double x, double z, double layer, double switchFlag, List<String> switchTextures)
            implements HbQuakeBase {}

    /** @param complete whether every declared entry was read */
    public record HbQuakes(List<HbGroundQuake> groundQuakes, List<HbBoxQuake> boxQuakes, boolean complete) {}

    /** The lines of a quake script, read in order. */
    private static final class Reader {
        final List<String> lines;
        int i;

        Reader(byte[] bytes) {
            lines = TvCoords.toDataLines(bytes).stream().filter(line -> !line.isEmpty()).toList();
        }

        boolean atLabel() {
            String line = lines.get(i);
            return line.startsWith("--") || line.startsWith("!--") || line.startsWith("@--");
        }

        /** Step over a label holding {@code text} (lower case). */
        boolean label(String text) {
            if (i >= lines.size() || !atLabel() || !Js.lower(lines.get(i)).contains(text)) return false;
            i++;
            return true;
        }

        /** A line of at least {@code min} integers, else null and the line stays. */
        double[] numbers(int min) {
            if (i >= lines.size() || atLabel()) return null;
            double[] values = TvText.ints(lines.get(i));
            if (values.length < min || !TvText.allFinite(values)) return null;
            i++;
            return values;
        }

        /** {@code n} names, null for "NULL"; or null when a label or the end comes first. */
        List<String> names(int n) {
            List<String> out = new ArrayList<>();
            for (int k = 0; k < n; k++) {
                if (i >= lines.size() || atLabel()) return null;
                String name = Js.upper(lines.get(i++));
                out.add(name.equals("NULL") ? null : name);
            }
            return out;
        }
    }

    /** The fields both kinds have, {@code cells} being the line that tells them apart. */
    private record Entry(double[] mode, double[] limits, double[] cells, double[] unnamed, double[] times, double[] end, List<String> sounds,
            double[] info) {

        /** Null when a field is missing. */
        static Entry read(Reader in, int cellFields, int endFields) {
            double[] mode = in.numbers(1);
            double[] limits = mode == null ? null : in.numbers(2);
            double[] cells = limits == null ? null : in.numbers(cellFields);
            double[] unnamed = cells == null ? null : in.numbers(4);
            double[] times = unnamed == null ? null : in.numbers(5);
            double[] end = times == null ? null : in.numbers(endFields);
            List<String> sounds = end == null ? null : in.names(5);
            double[] info = sounds != null && in.label("additional quake info") ? in.numbers(1) : null;
            return info == null ? null : new Entry(mode, limits, cells, Arrays.copyOf(unnamed, 4), times, end, sounds, info);
        }

        double step(int limit) {
            return limits[limit] / HB_QUAKE_HEIGHT_UNIT;
        }

        double[] flags() {
            return Arrays.copyOfRange(end, 1, end.length);
        }
    }

    /**
     * Parse a .QKE. An entry that does not parse ends the reading.
     *
     * @return null when the file does not start with the ground quake count
     */
    public static HbQuakes parseHbQuakes(byte[] bytes) {
        if (bytes == null) return null;
        Reader in = new Reader(bytes);
        if (!in.label("ground quake count")) return null;
        double[] groundCount = in.numbers(1);
        if (groundCount == null || groundCount[0] < 0) return null;

        List<HbGroundQuake> groundQuakes = new ArrayList<>();
        List<HbBoxQuake> boxQuakes = new ArrayList<>();
        for (int n = 0; n < groundCount[0]; n++) {
            in.label("ground quake entry");
            Entry e = Entry.read(in, 5, 4);
            if (e == null) return new HbQuakes(groundQuakes, boxQuakes, false);
            double[] t = e.times;
            double[] c = e.cells;
            groundQuakes.add(new HbGroundQuake(n, e.mode[0], e.limits[0], e.limits[1], e.step(0), e.step(1), t[0], t[1], t[2], t[3], t[4],
                    e.end[0], e.flags(), e.sounds, e.info[0], e.unnamed, c[0], c[1], c[2], c[3], c[4]));
        }

        double[] boxCount = in.label("box quake count") ? in.numbers(1) : null;
        if (boxCount == null) return new HbQuakes(groundQuakes, boxQuakes, in.i >= in.lines.size());
        for (int n = 0; n < boxCount[0]; n++) {
            in.label("box quake entry");
            Entry e = Entry.read(in, 3, 5);
            double[] flag = e != null && in.label("box quake switch info") ? in.numbers(1) : null;
            List<String> textures = flag == null ? null : in.names(2);
            if (textures == null) return new HbQuakes(groundQuakes, boxQuakes, false);
            double[] t = e.times;
            double[] c = e.cells;
            boxQuakes.add(new HbBoxQuake(n, e.mode[0], e.limits[0], e.limits[1], e.step(0), e.step(1), t[0], t[1], t[2], t[3], t[4],
                    e.end[0], e.flags(), e.sounds, e.info[0], e.unnamed, c[1], c[0], c[2], flag[0], textures));
        }
        return new HbQuakes(groundQuakes, boxQuakes, true);
    }
}

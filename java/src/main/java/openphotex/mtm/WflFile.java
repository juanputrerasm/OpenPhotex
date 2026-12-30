package openphotex.mtm;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.internal.Bytes;
import openphotex.internal.Js;
import openphotex.mtm.WtrFile.V6HeightWindow;

/**
 * {@code WORLD\<stem>.WFL}, Community Patch 4's waterfalls: crest lines that water pours over. Ports
 * {@code src/mtm/wfl.ts}, which documents the layout. Version 1 is the 256-cell world's, version 2 (track format version 6)
 * the 512-cell world's; a minor version of 1 adds the mist size and the rough-water speed.
 */
public final class WflFile {
    private WflFile() {}

    public static final String WFL_MAGIC = "MWFL";
    public static final int WFL_HEADER = 32;
    public static final int WFL_DIRENTRY = 16;
    public static final int WFL_CHUNKHEAD = 8;
    public static final int WFL_STRIDE = 128;
    public static final int WFL_STRIDE_V11 = 132;
    public static final int WFL_MAX_FALLS = 64;
    public static final int WFL_MAX_POINTS = 8;
    public static final int WFL_NAME_LEN = 16;
    /** Feet per crest point unit, feet per second per flow speed unit, and feet per crest height unit. */
    public static final double WFL_POINT_FT = 1.0 / 16;
    public static final double WFL_SPEED_FT = 1.0 / 16;
    public static final double WFL_HEIGHT_FT = 0.5;
    public static final int WFL_FLAG_FREEZE = 1;
    public static final int WFL_FLAG_SPLASH = 2;
    public static final int WFL_FLAG_SOUND = 4;
    /** Rough from: 0 = the engine's default speed, 255 = rough water off. */
    public static final int WFL_ROUGH_DEFAULT = 0;
    public static final int WFL_ROUGH_OFF = 255;
    /** The engine's default rough-from speed, ft/s. */
    public static final int WFL_ROUGH_DEFAULT_FT = 25;

    /** A crest point in 1/16 ft; a whole number when read. */
    public record WflPoint(double x, double z) {}

    /**
     * A fall.
     *
     * @param id the record's id byte; readers ignore it
     * @param source its lake's index + 1, or 0 for a spring
     * @param speed flow at the crest, 1/16 ft/s
     * @param height the crest's, in 0.5 ft units
     * @param opacity percent, as are {@code mist}, {@code volume}, {@code mistDepth} and {@code mistHeight}
     * @param roughFrom where the whitewater starts, as stored: 0 the default, 1..250 ft/s, 255 off, 251..254 invalid
     */
    public record WflFall(
            int id, int source, int flags, boolean freeze, boolean splash, boolean sound, int speed, double speedFtPerSec, double height,
            double heightFt, List<WflPoint> points, int opacity, int mist, int volume, int mistDepth, int mistHeight, int roughFrom,
            String soundName, String textureName) {}

    /** A parsed .WFL; {@code cells} is the header's tiles a side. */
    public record Wfl(int major, int cells, int minor, int stride, List<WflFall> falls) {}

    /**
     * A fall to write; fall i gets id i + 1.
     *
     * @param height the effective one: the lake's for a lake-fed fall
     * @param mistDepth 0, 100 or null is the default; anything else makes the file v1.1, as with {@code mistHeight}
     * @param roughFrom 0 or null is the default; anything else makes the file v1.1
     * @param soundName at most 15 characters; null or empty for none, as with {@code textureName}
     */
    public record WflWriteFall(
            double source, double flags, double speed, double height, List<WflPoint> points, double opacity, double mist, double volume,
            Double mistDepth, Double mistHeight, Double roughFrom, String soundName, String textureName) {
        /** A fall as read. */
        public static WflWriteFall of(WflFall f) {
            return new WflWriteFall(f.source(), f.flags(), f.speed(), f.height(), f.points(), f.opacity(), f.mist(), f.volume(),
                    (double) f.mistDepth(), (double) f.mistHeight(), (double) f.roughFrom(), f.soundName(), f.textureName());
        }
    }

    private static OpenPhotexException bad(String what) {
        return OpenPhotexException.range("WFL: " + what);
    }

    /** At most 15 characters, a code point a byte: the last of the 16 is always the terminator. */
    private static String readName(byte[] b, long at) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < WFL_NAME_LEN - 1 && Bytes.u8(b, at + i) != 0; i++) s.append((char) Bytes.u8(b, at + i));
        return s.toString();
    }

    public static boolean isWfl(byte[] bytes) {
        return WtrFile.startsWith(bytes, 0, WFL_MAGIC);
    }

    public static Wfl parseWfl(byte[] bytes) {
        return parseWfl(bytes, null);
    }

    /**
     * Read a .WFL with Traxx's rules.
     *
     * @param cells the track's world size, which the file must match; null checks nothing
     * @throws OpenPhotexException (code {@code RangeError}) for a file Traxx would refuse, naming why
     */
    public static Wfl parseWfl(byte[] bytes, Integer cells) {
        if (bytes.length < WFL_HEADER || !isWfl(bytes)) throw bad("not an MWFL file");
        int major = Bytes.u16(bytes, 4);
        if (major == 0 || major > 2) throw bad("major version " + major + " is not readable" + (major > 2 ? " (needs a newer reader)" : ""));
        int side = Bytes.u16(bytes, 16);
        if (Bytes.u16(bytes, 18) != side || side != (major == 1 ? 256 : 512) || (cells != null && side != cells)) {
            throw bad("authored for another terrain size");
        }
        long headerSize = Bytes.u32(bytes, 8);
        long count = Bytes.u32(bytes, 12);
        if (headerSize < WFL_HEADER || headerSize > bytes.length || count > (bytes.length - headerSize) / WFL_DIRENTRY) throw bad("bad header");
        long offset = 0;
        long size = 0;
        for (int i = 0; i < count; i++) {
            int e = (int) headerSize + i * WFL_DIRENTRY;
            if (!WtrFile.startsWith(bytes, e, "FALL")) continue;
            long o = Bytes.u32(bytes, e + 8);
            long s = Bytes.u32(bytes, e + 12);
            if (o <= bytes.length && s <= bytes.length - o && Bytes.u32(bytes, e + 4) == 1) {
                offset = o;
                size = s;
            }
            break; // the first FALL entry is claimed even when it is unusable
        }
        if (size < WFL_CHUNKHEAD) throw bad("no usable FALL chunk");
        long n = Bytes.u32(bytes, offset);
        int stride = Bytes.u16(bytes, offset + 4);
        if (stride < WFL_STRIDE || n > WFL_MAX_FALLS || n * stride > size - WFL_CHUNKHEAD) throw bad("bad FALL chunk");
        boolean v11 = stride >= WFL_STRIDE_V11;
        List<WflFall> falls = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            long r = offset + WFL_CHUNKHEAD + (long) i * stride;
            int pointCount = Bytes.u8(bytes, r + 2);
            if (pointCount < 2 || pointCount > WFL_MAX_POINTS) throw bad("fall " + (i + 1) + " has " + pointCount + " points (2 to 8)");
            int flags = Bytes.u16(bytes, r + 4);
            int speed = Bytes.u16(bytes, r + 6);
            double height = major >= 2 ? Bytes.i32(bytes, r + 8) : Bytes.u32(bytes, r + 8);
            List<WflPoint> points = new ArrayList<>();
            for (int k = 0; k < pointCount; k++) points.add(new WflPoint(Bytes.u32(bytes, r + 12 + 8 * k), Bytes.u32(bytes, r + 16 + 8 * k)));
            falls.add(new WflFall(Bytes.u8(bytes, r), Bytes.u8(bytes, r + 1), flags, (flags & WFL_FLAG_FREEZE) != 0,
                    (flags & WFL_FLAG_SPLASH) != 0, (flags & WFL_FLAG_SOUND) != 0, speed, speed * WFL_SPEED_FT, height,
                    height * WFL_HEIGHT_FT, points, Bytes.u8(bytes, r + 76), Bytes.u8(bytes, r + 77), Bytes.u8(bytes, r + 78),
                    v11 ? mistSize(Bytes.u8(bytes, r + 128)) : 100, v11 ? mistSize(Bytes.u8(bytes, r + 129)) : 100,
                    v11 ? Bytes.u8(bytes, r + 130) : 0, readName(bytes, r + 80), readName(bytes, r + 96)));
        }
        return new Wfl(major, side, Bytes.u16(bytes, 6), stride, falls);
    }

    private static int mistSize(int v) {
        return v == 0 ? 100 : Math.min(v, 250);
    }

    /** Whether a fall's height fits version 1: 0..4096 half-feet, or one in {@code heightWindow} (null for none). */
    public static boolean wflFallFitsV1(double height, V6HeightWindow heightWindow) {
        return Values.isWhole(height, 0, 4096) || WtrFile.inWindow(height, heightWindow);
    }

    /** {@link #writeWfl(List, int, V6HeightWindow)} for a 256-cell world without a height window. */
    public static byte[] writeWfl(List<WflWriteFall> falls) {
        return writeWfl(falls, 256, null);
    }

    /**
     * Write a .WFL exactly as Traxx lays one out. Whether the falls make sense is the caller's to check.
     *
     * @param cells the world's size, which picks the version: 256 or 512
     * @param heightWindow a 256-cell .SI3's height window, or null
     * @throws OpenPhotexException (code {@code RangeError}) for what the file cannot hold
     */
    public static byte[] writeWfl(List<WflWriteFall> falls, int cells, V6HeightWindow heightWindow) {
        if (falls.isEmpty() || falls.size() > WFL_MAX_FALLS) throw bad("1 to 64 falls");
        if (cells != 256 && cells != 512) throw bad("a world of " + cells + " cells (256 or 512)");
        int major = cells == 512 ? 2 : 1;
        int pointLimit = 16 * 32 * cells;
        boolean v11 = falls.stream().anyMatch(f -> custom(f.mistDepth()) || custom(f.mistHeight()) || (f.roughFrom() != null && f.roughFrom() != 0));
        int stride = v11 ? WFL_STRIDE_V11 : WFL_STRIDE;
        int chunk = WFL_HEADER + WFL_DIRENTRY;
        int chunkSize = WFL_CHUNKHEAD + falls.size() * stride;
        byte[] out = new byte[chunk + chunkSize];
        WtrFile.putText(out, 0, WFL_MAGIC);
        Bytes.putU16(out, 4, major);
        Bytes.putU16(out, 6, v11 ? 1 : 0);
        Bytes.putI32(out, 8, WFL_HEADER);
        Bytes.putI32(out, 12, 1);
        Bytes.putU16(out, 16, cells);
        Bytes.putU16(out, 18, cells);
        WtrFile.putChunk(out, WFL_HEADER, "FALL", chunk, chunkSize);
        Bytes.putI32(out, chunk, falls.size());
        Bytes.putU16(out, chunk + 4, stride);
        for (int i = 0; i < falls.size(); i++) {
            WflWriteFall f = falls.get(i);
            String fall = "fall " + (i + 1) + " ";
            int p = chunk + WFL_CHUNKHEAD + i * stride;
            int pointCount = f.points().size();
            if (pointCount < 2 || pointCount > WFL_MAX_POINTS) throw bad(fall + "needs 2 to 8 points");
            out[p] = (byte) (i + 1);
            out[p + 1] = octet(f.source(), fall + "source");
            out[p + 2] = (byte) pointCount;
            Bytes.putU16(out, p + 4, Values.u16(f.flags()));
            Bytes.putU16(out, p + 6, Values.u16(f.speed()));
            String height = Js.string(f.height());
            if (major == 1 && !wflFallFitsV1(f.height(), heightWindow)) {
                throw bad(fall + "is " + height + " half-feet high; a 256-cell world's falls (version 1) are 0..4096"
                        + (heightWindow != null ? ", or " + WtrFile.rangeText(heightWindow) + " (its height range)" : ""));
            }
            if (!Js.isInteger(f.height())) throw bad(fall + "height " + height + " is not whole half-feet");
            Bytes.putI32(out, p + 8, Js.toInt32(f.height()));
            for (int k = 0; k < pointCount; k++) {
                WflPoint pt = f.points().get(k);
                if (!Values.isWhole(pt.x(), 0, pointLimit - 1) || !Values.isWhole(pt.z(), 0, pointLimit - 1)) {
                    throw bad(fall + "point " + (k + 1) + " (" + Js.string(pt.x()) + ", " + Js.string(pt.z()) + ") is outside a " + cells + "-cell world");
                }
                Bytes.putI32(out, p + 12 + 8 * k, (int) pt.x());
                Bytes.putI32(out, p + 16 + 8 * k, (int) pt.z());
            }
            out[p + 76] = octet(f.opacity(), fall + "opacity");
            out[p + 77] = octet(f.mist(), fall + "mist");
            out[p + 78] = octet(f.volume(), fall + "volume");
            putName(out, p + 80, f.soundName(), "sound");
            putName(out, p + 96, f.textureName(), "texture");
            if (v11) {
                out[p + 128] = isSet(f.mistDepth()) ? octet(f.mistDepth(), fall + "mist depth") : 100;
                out[p + 129] = isSet(f.mistHeight()) ? octet(f.mistHeight(), fall + "mist height") : 100;
                out[p + 130] = f.roughFrom() == null ? 0 : octet(f.roughFrom(), fall + "rough from");
            }
        }
        return out;
    }

    private static boolean custom(Double v) {
        return v != null && v != 0 && v != 100;
    }

    /** A number JavaScript takes as true. */
    private static boolean isSet(Double v) {
        return v != null && v != 0 && !v.isNaN();
    }

    private static byte octet(double v, String what) {
        if (!Values.isWhole(v, 0, 255)) throw bad(what + " " + Js.string(v) + " is not 0..255");
        return (byte) (int) v;
    }

    private static void putName(byte[] out, int at, String name, String what) {
        if (name == null) return;
        if (name.length() > WFL_NAME_LEN - 1) throw bad(what + " \"" + name + "\" is longer than 15 characters");
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c == 0 || c > 255) throw bad(what + " \"" + name + "\" has a character a stem cannot hold");
            out[at + i] = (byte) c;
        }
    }

    /** Crest points as {@code [x, z]} in feet. */
    public static List<double[]> wflPointsFt(List<WflPoint> points) {
        return points.stream().map(p -> new double[] {p.x() * WFL_POINT_FT, p.z() * WFL_POINT_FT}).toList();
    }
}

package openphotex.mtm;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import openphotex.OpenPhotexException;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * {@code WORLD\<stem>.WTR}, Community Patch 4's lakes: water bodies above a track's main water. Ports
 * {@code src/mtm/wtr.ts}, which documents both versions of the file. Version 1 is the 256-cell world's, version 2 (track
 * format version 6) the 512-cell world's.
 */
public final class WtrFile {
    private WtrFile() {}

    public static final String WTR_MAGIC = "MWTR";
    public static final int WTR_HEADER = 32;
    public static final int WTR_STRIDE = 64;
    public static final int WTR_TILES = 65536;
    /** Feet per height unit (the .LVL water scale). */
    public static final double WTR_HEIGHT_FT = 0.5;
    public static final int WTR_FLAG_REFLECTIVE = 1;
    /** Header flags bit 0: the lakes were filled with the edge rule. */
    public static final int WTR_HEADER_EDGE_RULE = 1;

    /** A tile. Whole numbers when read; written as a 16-bit integer. */
    public record WtrSeed(double x, double z) {}

    /** A lake's bounding box in tiles. It wraps, so a minimum may exceed its maximum. */
    public record WtrBox(double minX, double minZ, double maxX, double maxZ) {}

    /** A lake; {@code height} is in 0.5 ft units, signed in version 2. */
    public record WtrLake(
            int id, int flags, boolean reflective, double height, double heightFt, List<WtrSeed> seeds, WtrBox box, long tileCount) {}

    public enum WtrSkipReason {
        ID("id"), SEEDS("seeds"), TILE_COUNT("tileCount");

        private final String text;

        WtrSkipReason(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** A lake record left out; {@code record} counts from 1, or is 0 for a wrong tile count. */
    public record WtrSkipped(int record, int id, WtrSkipReason reason) {}

    /**
     * A parsed .WTR.
     *
     * @param skipped records left out: an id of 0 or one already used, a seed count outside 1..8, or a tile count that is not
     *     the number of tiles carrying the id. Their tiles are dry in {@code tileMap}
     * @param tileMap tile to lake id (0 dry), x + z * N; null when the file has none
     */
    public record Wtr(
            int major, int minor, long headerFlags, boolean edgeRule, int tilesX, int tilesZ, List<WtrLake> lakes, List<WtrSkipped> skipped,
            byte[] tileMap) {}

    /** A version 6 track's terrainHeightStep and terrainHeightBase, which widen the heights a version 1 file may hold. */
    public record V6HeightWindow(double step, double base) {}

    /** A lake to write; lake i gets id i + 1. */
    public record WtrWriteLake(double flags, double height, List<WtrSeed> seeds, WtrBox box, double tileCount) {
        /** A lake as read. */
        public static WtrWriteLake of(WtrLake k) {
            return new WtrWriteLake(k.flags(), k.height(), k.seeds(), k.box(), k.tileCount());
        }
    }

    /**
     * How to write a .WTR.
     *
     * @param version null, or what the map's size must agree with
     * @param edgeRule marks a file filled with the edge rule, as Traxx 1.7.3 does
     * @param heightWindow a 256-cell .SI3's height window, or null
     */
    public record WtrWriteOptions(Integer version, boolean edgeRule, V6HeightWindow heightWindow) {
        public static final WtrWriteOptions DEFAULT = new WtrWriteOptions(null, false, null);
    }

    private static OpenPhotexException bad(String what) {
        return OpenPhotexException.range("WTR: " + what);
    }

    /** Whether {@code bytes} starts with {@code magic}. */
    static boolean startsWith(byte[] bytes, int at, String magic) {
        for (int i = 0; i < magic.length(); i++) if (Bytes.at(bytes, at + i, -1) != magic.charAt(i)) return false;
        return true;
    }

    public static boolean isWtr(byte[] bytes) {
        return startsWith(bytes, 0, WTR_MAGIC);
    }

    public static Wtr parseWtr(byte[] bytes) {
        return parseWtr(bytes, null);
    }

    /**
     * Parse a .WTR, version 1 or 2.
     *
     * @param cells a version 6 track's worldCells, which the file must match; null checks nothing
     * @throws OpenPhotexException (code {@code RangeError}) for a file the game would refuse
     */
    public static Wtr parseWtr(byte[] bytes, Integer cells) {
        if (bytes.length < WTR_HEADER || !isWtr(bytes)) throw bad("not an MWTR file");
        int major = Bytes.u16(bytes, 4);
        if (major < 1 || major > 2) throw bad("major version " + major + " needs a newer reader");
        long headerSize = Bytes.u32(bytes, 8);
        long count = Bytes.u32(bytes, 12);
        if (headerSize < WTR_HEADER || headerSize > bytes.length || count > (bytes.length - headerSize) / 16) throw bad("bad header");
        int tilesX = Bytes.u16(bytes, 16);
        int tilesZ = Bytes.u16(bytes, 18);
        if (major == 2 && (tilesX != 512 || tilesZ != 512)) {
            throw bad("version 2 is a 512-cell world's (512 x 512 tiles), not " + tilesX + " x " + tilesZ);
        }
        // Version 1's map is 256 x 256 whatever its header says.
        int side = major == 2 ? tilesX : 256;
        if (cells != null && (side != cells || (major == 1 && (tilesX != 256 || tilesZ != 256)))) {
            throw bad(tilesX + " x " + tilesZ + " tiles in a " + cells + "-cell world");
        }
        int tiles = side * side;
        long body = -1;
        long bodySize = 0;
        long map = -1;
        for (int i = 0; i < count; i++) {
            int e = (int) headerSize + i * 16;
            long offset = Bytes.u32(bytes, e + 8);
            long size = Bytes.u32(bytes, e + 12);
            if (offset > bytes.length || size > bytes.length - offset) continue;
            if (body < 0 && startsWith(bytes, e, "BODY")) {
                body = offset;
                bodySize = size;
            } else if (map < 0 && startsWith(bytes, e, "TMAP")) {
                if (size == tiles) map = offset;
                else if (major == 2 || cells != null) {
                    throw bad("TMAP is " + size + " bytes; " + tilesX + " x " + tilesZ + " tiles need " + tiles);
                }
            }
        }
        if (body < 0 || bodySize < 8) throw bad("no BODY chunk");
        long n = Bytes.u32(bytes, body);
        int stride = Bytes.u16(bytes, body + 4);
        if (stride < WTR_STRIDE || n > 255 || n * stride > bodySize - 8) throw bad("bad BODY chunk");

        List<WtrLake> lakes = new ArrayList<>();
        List<WtrSkipped> skipped = new ArrayList<>();
        Set<Integer> used = new HashSet<>();
        for (int i = 0; i < n; i++) {
            long r = body + 8 + (long) i * stride;
            int id = Bytes.u8(bytes, r);
            int seedCount = Bytes.u8(bytes, r + 1);
            // A malformed record is left out, the rest of the file kept.
            boolean fresh = id != 0 && used.add(id);
            if (!fresh || seedCount < 1 || seedCount > 8) {
                skipped.add(new WtrSkipped(i + 1, id, fresh ? WtrSkipReason.SEEDS : WtrSkipReason.ID));
                continue;
            }
            int flags = Bytes.u16(bytes, r + 2);
            double height = major == 2 ? Bytes.i32(bytes, r + 4) : Bytes.u32(bytes, r + 4);
            List<WtrSeed> seeds = new ArrayList<>();
            for (int s = 0; s < seedCount; s++) seeds.add(new WtrSeed(Bytes.u16(bytes, r + 8 + 4 * s), Bytes.u16(bytes, r + 10 + 4 * s)));
            WtrBox box = major == 2
                    ? new WtrBox(Bytes.u16(bytes, r + 40), Bytes.u16(bytes, r + 42), Bytes.u16(bytes, r + 44), Bytes.u16(bytes, r + 46))
                    : new WtrBox(Bytes.u8(bytes, r + 40), Bytes.u8(bytes, r + 41), Bytes.u8(bytes, r + 42), Bytes.u8(bytes, r + 43));
            lakes.add(new WtrLake(id, flags, (flags & WTR_FLAG_REFLECTIVE) != 0, height, height * WTR_HEIGHT_FT, seeds, box,
                    Bytes.u32(bytes, r + (major == 2 ? 48 : 44))));
        }

        byte[] tileMap = map < 0 ? null : Bytes.slice(bytes, map, map + tiles);
        if (tileMap != null) {
            int[] counts = new int[256];
            for (byte t : tileMap) counts[t & 0xFF]++;
            for (WtrLake k : lakes) if (k.tileCount() != counts[k.id()]) skipped.add(new WtrSkipped(0, k.id(), WtrSkipReason.TILE_COUNT));
            lakes.removeIf(k -> k.tileCount() != counts[k.id()]);
            // Tiles that name a lake left out (or no record at all) are dry.
            boolean[] kept = new boolean[256];
            for (WtrLake k : lakes) kept[k.id()] = true;
            for (int t = 0; t < tiles; t++) if (!kept[tileMap[t] & 0xFF]) tileMap[t] = 0;
        }
        long headerFlags = Bytes.u32(bytes, 20);
        return new Wtr(major, Bytes.u16(bytes, 6), headerFlags, (headerFlags & WTR_HEADER_EDGE_RULE) != 0, tilesX, tilesZ, lakes, skipped, tileMap);
    }

    /** {@link #wtrHeightRange(int, double, double)} with the default step of 128 and base of 0. */
    public static double[] wtrHeightRange(int major) {
        return wtrHeightRange(major, 128, 0);
    }

    /** The valid lake heights in half-feet, inclusive: 1..4096, or for version 2 the terrain's whole range. */
    public static double[] wtrHeightRange(int major, double step, double base) {
        return major == 2 ? new double[] {2 * base + 1, 2 * (base + 65536 / step)} : new double[] {1, 4096};
    }

    /** Whether a height is a whole number in the track's own window. */
    static boolean inWindow(double height, V6HeightWindow window) {
        if (window == null) return false;
        double[] range = wtrHeightRange(2, window.step(), window.base());
        return Values.isWhole(height, range[0], range[1]);
    }

    /** The window's range as the writers' messages give it. */
    static String rangeText(V6HeightWindow window) {
        double[] range = wtrHeightRange(2, window.step(), window.base());
        return Js.string(range[0]) + ".." + Js.string(range[1]);
    }

    /** Whether a reader takes a version 1 lake height (half-feet): 1..4096, or one in {@code heightWindow} (null for none). */
    public static boolean wtrV1HeightOk(double height, V6HeightWindow heightWindow) {
        return Values.isWhole(height, 1, 4096) || inWindow(height, heightWindow);
    }

    public static byte[] writeWtr(List<WtrWriteLake> lakes, byte[] tileMap) {
        return writeWtr(lakes, tileMap, WtrWriteOptions.DEFAULT);
    }

    /**
     * Write a .WTR as Traxx lays one out.
     *
     * @param tileMap lake ids, 256 x 256 for version 1 or 512 x 512 for version 2
     * @throws OpenPhotexException (code {@code RangeError}) for what the file cannot hold
     */
    public static byte[] writeWtr(List<WtrWriteLake> lakes, byte[] tileMap, WtrWriteOptions options) {
        int tiles = tileMap.length;
        if (tiles != 256 * 256 && tiles != 512 * 512) throw bad("tile map must be 256 x 256 or 512 x 512 bytes");
        int cells = tiles == 512 * 512 ? 512 : 256;
        if (lakes.isEmpty() || lakes.size() > 255) throw bad("1 to 255 lakes");
        int major = cells == 512 ? 2 : 1;
        if (options.version() != null && options.version() != major) {
            throw bad("a " + cells + " x " + cells + " map is version " + major + ", not " + options.version());
        }
        V6HeightWindow window = options.heightWindow();
        if (major == 1 && !lakes.stream().allMatch(k -> wtrV1HeightOk(k.height(), window))) {
            throw bad(window != null
                    ? "a 256-cell version 6 world's lakes (version 1) are 1..4096 half-feet high, or " + rangeText(window) + " (its height range)"
                    : "a 256-cell world's lakes (version 1) are 1..4096 half-feet high (0.5 to 2,048 ft)");
        }
        int bodySize = 8 + lakes.size() * WTR_STRIDE;
        int bodyOffset = WTR_HEADER + 32;
        int mapOffset = bodyOffset + bodySize;
        byte[] out = new byte[mapOffset + tiles];
        putText(out, 0, WTR_MAGIC);
        Bytes.putU16(out, 4, major);
        Bytes.putU16(out, 6, options.edgeRule() ? 1 : 0);
        Bytes.putI32(out, 8, WTR_HEADER);
        Bytes.putI32(out, 12, 2);
        Bytes.putU16(out, 16, cells);
        Bytes.putU16(out, 18, cells);
        Bytes.putI32(out, 20, options.edgeRule() ? WTR_HEADER_EDGE_RULE : 0);
        putChunk(out, WTR_HEADER, "BODY", bodyOffset, bodySize);
        putChunk(out, WTR_HEADER + 16, "TMAP", mapOffset, tiles);
        Bytes.putI32(out, bodyOffset, lakes.size());
        Bytes.putU16(out, bodyOffset + 4, WTR_STRIDE);
        for (int i = 0; i < lakes.size(); i++) {
            WtrWriteLake k = lakes.get(i);
            int p = bodyOffset + 8 + i * WTR_STRIDE;
            if (k.seeds().isEmpty() || k.seeds().size() > 8) throw bad("lake " + (i + 1) + " needs 1 to 8 seeds");
            if (!Values.isWhole(k.height(), Integer.MIN_VALUE, Integer.MAX_VALUE)) {
                throw bad("lake " + (i + 1) + " height " + Js.string(k.height()) + " is not a 32-bit integer");
            }
            double[] box = {k.box().minX(), k.box().minZ(), k.box().maxX(), k.box().maxZ()};
            for (double t : box) {
                if (!Values.isWhole(t, 0, cells - 1)) throw bad("lake " + (i + 1) + " box is outside the " + cells + " x " + cells + " tiles");
            }
            out[p] = (byte) (i + 1);
            out[p + 1] = (byte) k.seeds().size();
            Bytes.putU16(out, p + 2, Values.u16(k.flags()));
            Bytes.putI32(out, p + 4, Js.toInt32(k.height()));
            for (int j = 0; j < k.seeds().size(); j++) {
                Bytes.putU16(out, p + 8 + 4 * j, Values.u16(k.seeds().get(j).x()));
                Bytes.putU16(out, p + 10 + 4 * j, Values.u16(k.seeds().get(j).z()));
            }
            for (int j = 0; j < 4; j++) {
                if (major == 2) Bytes.putU16(out, p + 40 + 2 * j, (int) box[j]);
                else out[p + 40 + j] = (byte) box[j];
            }
            Bytes.putI32(out, p + (major == 2 ? 48 : 44), Js.toInt32(k.tileCount()));
        }
        System.arraycopy(tileMap, 0, out, mapOffset, tiles);
        return out;
    }

    static void putText(byte[] out, int at, String text) {
        for (int i = 0; i < text.length(); i++) out[at + i] = (byte) text.charAt(i);
    }

    /** A directory entry of the CP4 containers: id, version 1, offset, size. */
    static void putChunk(byte[] out, int at, String id, int offset, int size) {
        putText(out, at, id);
        Bytes.putI32(out, at + 4, 1);
        Bytes.putI32(out, at + 8, offset);
        Bytes.putI32(out, at + 12, size);
    }

    /** The lake id (0 none) of the 32 ft tile under world feet (x, z); the world wraps. {@code tileMap} may be null. */
    public static int wtrLakeAt(byte[] tileMap, double xFt, double zFt) {
        if (tileMap == null) return 0;
        int n = tileMap.length == 512 * 512 ? 512 : 256;
        int tx = Js.toInt32(Math.floor(xFt / 32)) & n - 1;
        int tz = Js.toInt32(Math.floor(zFt / 32)) & n - 1;
        return Bytes.at(tileMap, tx + tz * n, 0);
    }
}

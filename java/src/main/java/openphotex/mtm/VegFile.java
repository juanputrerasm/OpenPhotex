package openphotex.mtm;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * {@code WORLD\<stem>.VEG}, Community Patch 4's MTM2 vegetation (binary, magic "MVEG"): trees and grass already placed.
 * Ports {@code src/mtm/veg.ts}, which documents the layout. 4x4 Evolution's text .VEG is another format.
 */
public final class VegFile {
    private VegFile() {}

    public static final String VEG_MAGIC = "MVEG";
    public static final int VEG_SPEC_STRIDE = 192;
    public static final int VEG_TREE_STRIDE = 20;
    public static final int VEG_CLUMP_STRIDE = 12;
    /** Position units per foot (a tree's x, y, z and a clump's y). */
    public static final int VEG_UNITS_PER_FT = 256;
    public static final int VEG_KIND_PLACED = 0;
    public static final int VEG_KIND_GROUND = 1;
    public static final int VEG_FLAG_CAST_SHADOW = 1;
    public static final int VEG_FLAG_FAR_SHADOW = 2;
    public static final int VEG_FLAG_CROSSFADE = 4;
    public static final int VEG_FLAG_FACING = 8;
    public static final List<String> VEG_COLLIDE = List.of("none", "trunk", "model");

    /**
     * A species. The last four are null in a file whose records do not reach them.
     *
     * @param kind {@link #VEG_KIND_PLACED} or {@link #VEG_KIND_GROUND}
     * @param collide an index into {@link #VEG_COLLIDE}
     * @param trunkDiameter 1/64 ft
     * @param trunkHeight 1/16 ft
     * @param modelFade near and far, ft; 0 is the engine's 900 and 1000
     * @param cardBand the far card's near and far, ft; 0 is 900 and 1000
     * @param grassDistance ft; 0 is the engine's 1000
     */
    public record VegSpecies(
            String model, String farModel, int kind, int collide, int flags, int trunkDiameter, int trunkHeight, int[] modelFade,
            int[] cardBand, Long grassDistance, String name) {}

    /**
     * The trees, one array a field.
     *
     * @param position x, y, z in 1/256 ft, three per tree
     * @param heading 1/65536 turn
     * @param scale x 4096
     * @param tier scenery detail: 0 sparse, 1 normal, 2 complex
     */
    public record VegTrees(int count, int[] position, int[] species, int[] heading, int[] scale, byte[] tint, byte[] tier) {}

    /** A 32 ft tile's clumps: {@code count} of them from {@code first}. */
    public record VegGrassTile(int tx, int tz, long first, long count) {}

    /**
     * The grass clumps, one array a field, grouped by tile.
     *
     * @param offset 1/8 ft inside the tile, x and z, two per clump
     * @param y 1/256 ft
     * @param heading 1/256 turn
     * @param scale 0.25 + s / 64
     */
    public record VegClumps(
            int count, List<VegGrassTile> tiles, int[] species, byte[] offset, int[] y, byte[] heading, byte[] scale, byte[] tint) {}

    /**
     * A parsed .VEG.
     *
     * @param rule Traxx's planting recipe, or null for a file from another tool
     * @param info the INFO chunk's {@code key=value} lines
     */
    public record Veg(int major, int minor, List<VegSpecies> species, VegTrees trees, VegClumps clumps, String rule, Map<String, String> info) {}

    /** What {@link #writeMtm2Veg} writes; {@code rule} and {@code info} go in as given (CRLF text), null or empty for none. */
    public record VegWrite(List<VegSpecies> species, VegTrees trees, VegClumps clumps, String rule, String info) {}

    /** A placement in world feet. */
    public record VegPlacement(double x, double y, double z, double headingTurns, double scale) {}

    private record Chunk(int offset, int length) {}

    private static OpenPhotexException bad(String what) {
        return OpenPhotexException.range("VEG: " + what);
    }

    public static boolean isMtm2Veg(byte[] bytes) {
        return WtrFile.startsWith(bytes, 0, VEG_MAGIC);
    }

    // ---- reader

    /** A u16 that may run past the end of the file, where bytes read as 0. */
    private static int u16(byte[] b, long at) {
        return Bytes.at(b, at, 0) | Bytes.at(b, at + 1, 0) << 8;
    }

    private static long u32(byte[] b, long at) {
        return u16(b, at) | (long) u16(b, at + 2) << 16;
    }

    private static String name(byte[] b, int at, int size) {
        return Windows1252.decode(b, at, Bytes.nul(b, at, at + size));
    }

    /** @throws OpenPhotexException (code {@code RangeError}) for a file that is not a .VEG, or a bad chunk */
    public static Veg parseMtm2Veg(byte[] bytes) {
        if (bytes.length < 32 || !isMtm2Veg(bytes)) throw bad("not an MVEG file");
        int major = u16(bytes, 4);
        if (major > 1) throw bad("major version " + major + " needs a newer reader");
        long headerSize = u32(bytes, 8);
        long count = u32(bytes, 12);
        if (headerSize < 32 || headerSize > bytes.length || count > (bytes.length - headerSize) / 16) throw bad("bad header");
        // The first entry of an id wins: when it is unusable the id is absent, and a later duplicate is never consulted.
        Map<String, Chunk> chunks = new HashMap<>();
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int e = (int) headerSize + i * 16;
            String id = Windows1252.decode(bytes, e, e + 4);
            long offset = u32(bytes, e + 8);
            long length = u32(bytes, e + 12);
            if (!seen.add(id) || u32(bytes, e + 4) != 1 || offset > bytes.length || length > bytes.length - offset) continue;
            chunks.put(id, new Chunk((int) offset, (int) length));
        }
        String info = text(bytes, chunks.get("INFO"));
        return new Veg(major, u16(bytes, 6), species(bytes, chunks.get("SPEC")), trees(bytes, chunks.get("TREE")),
                clumps(bytes, chunks.get("GRAS")), text(bytes, chunks.get("RULE")), info == null ? Map.of() : keyValues(info));
    }

    private static String text(byte[] bytes, Chunk c) {
        return c == null ? null : Windows1252.decode(bytes, c.offset(), c.offset() + c.length());
    }

    private static Map<String, String> keyValues(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String line : SitFile.toLines(text)) {
            int eq = line.indexOf('=');
            if (eq <= 0 || line.startsWith("#")) continue;
            String key = Js.trim(line.substring(0, eq));
            // The TypeScript stores into a plain object, where this name sets nothing.
            if (!key.equals("__proto__")) out.put(key, Js.trim(line.substring(eq + 1)));
        }
        return SrfFile.objectOrder(out);
    }

    private static List<VegSpecies> species(byte[] b, Chunk c) {
        List<VegSpecies> out = new ArrayList<>();
        if (c == null) return out;
        long n = u32(b, c.offset());
        int stride = u16(b, c.offset() + 4);
        if (stride < 136 || 8 + n * stride > c.length()) throw bad("bad SPEC chunk");
        boolean full = stride >= 180;
        for (int i = 0; i < n; i++) {
            int p = c.offset() + 8 + i * stride;
            out.add(new VegSpecies(name(b, p, 64), name(b, p + 64, 64), Bytes.u8(b, p + 128), Bytes.u8(b, p + 129), Bytes.u8(b, p + 130),
                    u16(b, p + 132), u16(b, p + 134), full ? new int[] {u16(b, p + 136), u16(b, p + 138)} : null,
                    full ? new int[] {u16(b, p + 140), u16(b, p + 142)} : null, full ? (Long) u32(b, p + 144) : null,
                    full ? name(b, p + 148, 32) : null));
        }
        return out;
    }

    private static VegTrees trees(byte[] b, Chunk c) {
        long count = c == null ? 0 : u32(b, c.offset());
        int stride = c == null ? VEG_TREE_STRIDE : u16(b, c.offset() + 4);
        if (c != null && (stride < VEG_TREE_STRIDE || 8 + count * stride > c.length())) throw bad("bad TREE chunk");
        int n = (int) count;
        VegTrees t = new VegTrees(n, new int[3 * n], new int[n], new int[n], new int[n], new byte[n], new byte[n]);
        for (int i = 0; i < n; i++) {
            int p = c.offset() + 8 + i * stride;
            for (int k = 0; k < 3; k++) t.position()[3 * i + k] = Bytes.i32(b, p + 4 * k);
            t.species()[i] = u16(b, p + 12);
            t.heading()[i] = u16(b, p + 14);
            t.scale()[i] = u16(b, p + 16);
            t.tint()[i] = b[p + 18];
            t.tier()[i] = b[p + 19];
        }
        return t;
    }

    private static VegClumps clumps(byte[] b, Chunk c) {
        List<VegGrassTile> tiles = new ArrayList<>();
        long count = c == null ? 0 : u32(b, c.offset());
        int stride = c == null ? VEG_CLUMP_STRIDE : u16(b, c.offset() + 4);
        long tileCount = c == null ? 0 : u32(b, c.offset() + 8);
        long head = 12 + tileCount * 12;
        if (c != null && (stride < VEG_CLUMP_STRIDE || head + count * stride > c.length())) throw bad("bad GRAS chunk");
        for (int t = 0; t < tileCount; t++) {
            int p = c.offset() + 12 + t * 12;
            tiles.add(new VegGrassTile(u16(b, p), u16(b, p + 2), u32(b, p + 4), u32(b, p + 8)));
        }
        int n = (int) count;
        VegClumps g = new VegClumps(n, tiles, new int[n], new byte[2 * n], new int[n], new byte[n], new byte[n], new byte[n]);
        for (int i = 0; i < n; i++) {
            int p = c.offset() + (int) head + i * stride;
            g.species()[i] = u16(b, p);
            g.offset()[2 * i] = b[p + 2];
            g.offset()[2 * i + 1] = b[p + 3];
            g.y()[i] = Bytes.i32(b, p + 4);
            g.heading()[i] = b[p + 8];
            g.scale()[i] = b[p + 9];
            g.tint()[i] = b[p + 10];
        }
        return g;
    }

    /** Tree {@code i} for drawing. */
    public static VegPlacement vegTreeAt(VegTrees trees, int i) {
        int[] p = trees.position();
        double unit = VEG_UNITS_PER_FT;
        return new VegPlacement(p[3 * i] / unit, p[3 * i + 1] / unit, p[3 * i + 2] / unit, trees.heading()[i] / 65536.0, trees.scale()[i] / 4096.0);
    }

    /** Clump {@code i}, of {@code tile}, for drawing. */
    public static VegPlacement vegClumpAt(VegClumps clumps, VegGrassTile tile, int i) {
        return new VegPlacement(tile.tx() * 32 + (clumps.offset()[2 * i] & 0xFF) / 8.0, clumps.y()[i] / (double) VEG_UNITS_PER_FT,
                tile.tz() * 32 + (clumps.offset()[2 * i + 1] & 0xFF) / 8.0, (clumps.heading()[i] & 0xFF) / 256.0,
                0.25 + (clumps.scale()[i] & 0xFF) / 64.0);
    }

    // ---- writer

    /** {@link #writeMtm2Veg(VegWrite)} after {@link #checkMtm2VegBounds}. */
    public static byte[] writeMtm2Veg(VegWrite veg, int cells) {
        checkMtm2VegBounds(veg.trees(), veg.clumps(), cells);
        return writeMtm2Veg(veg);
    }

    /**
     * Write a .VEG in Traxx 1.7's layout. Trees are sorted by tile (z, then x), as Traxx does; clumps must already be grouped
     * by tile in ascending (tz, tx) order. The tints are written as 128.
     */
    public static byte[] writeMtm2Veg(VegWrite veg) {
        Map<String, byte[]> parts = new LinkedHashMap<>();
        if (!veg.species().isEmpty()) parts.put("SPEC", speciesChunk(veg.species()));
        if (veg.trees().count() != 0) parts.put("TREE", treeChunk(veg.trees()));
        if (veg.clumps().count() != 0) parts.put("GRAS", clumpChunk(veg.clumps()));
        if (veg.rule() != null && !veg.rule().isEmpty()) parts.put("RULE", Values.lowBytes(veg.rule()));
        if (veg.info() != null && !veg.info().isEmpty()) parts.put("INFO", Values.lowBytes(veg.info()));
        int offset = 32 + parts.size() * 16;
        byte[] out = new byte[offset + parts.values().stream().mapToInt(b -> b.length).sum()];
        WtrFile.putText(out, 0, VEG_MAGIC);
        Bytes.putU16(out, 4, 1);
        Bytes.putI32(out, 8, 32);
        Bytes.putI32(out, 12, parts.size());
        Bytes.putU16(out, 16, 256);
        Bytes.putU16(out, 18, 256);
        int entry = 32;
        for (Map.Entry<String, byte[]> part : parts.entrySet()) {
            byte[] b = part.getValue();
            WtrFile.putChunk(out, entry, part.getKey(), offset, b.length);
            System.arraycopy(b, 0, out, offset, b.length);
            entry += 16;
            offset += b.length;
        }
        return out;
    }

    private static void putName(byte[] out, int at, String name, int max) {
        byte[] b = Values.lowBytes(name);
        System.arraycopy(b, 0, out, at, Math.min(max, b.length));
    }

    private static void putPair(byte[] out, int at, int[] pair) {
        if (pair == null) return;
        Bytes.putU16(out, at, pair[0]);
        Bytes.putU16(out, at + 2, pair[1]);
    }

    private static byte[] speciesChunk(List<VegSpecies> species) {
        byte[] b = new byte[8 + species.size() * VEG_SPEC_STRIDE];
        Bytes.putI32(b, 0, species.size());
        Bytes.putU16(b, 4, VEG_SPEC_STRIDE);
        int p = 8;
        for (VegSpecies s : species) {
            putName(b, p, s.model(), 63);
            putName(b, p + 64, s.farModel(), 63);
            b[p + 128] = (byte) s.kind();
            b[p + 129] = (byte) (s.kind() == VEG_KIND_GROUND ? 0 : s.collide());
            b[p + 130] = (byte) s.flags();
            Bytes.putU16(b, p + 132, s.trunkDiameter());
            Bytes.putU16(b, p + 134, s.trunkHeight());
            putPair(b, p + 136, s.modelFade());
            putPair(b, p + 140, s.cardBand());
            if (s.grassDistance() != null) Bytes.putI32(b, p + 144, s.grassDistance().intValue());
            if (s.name() != null) putName(b, p + 148, s.name(), 31);
            p += VEG_SPEC_STRIDE;
        }
        return b;
    }

    private static byte[] treeChunk(VegTrees t) {
        int[] at = t.position();
        int[] order = IntStream.range(0, t.count()).boxed()
                .sorted(Comparator.<Integer>comparingInt(i -> at[3 * i + 2] / 8192).thenComparingInt(i -> at[3 * i] / 8192))
                .mapToInt(Integer::intValue).toArray();
        byte[] b = new byte[8 + t.count() * VEG_TREE_STRIDE];
        Bytes.putI32(b, 0, t.count());
        Bytes.putU16(b, 4, VEG_TREE_STRIDE);
        int p = 8;
        for (int i : order) {
            for (int k = 0; k < 3; k++) Bytes.putI32(b, p + 4 * k, at[3 * i + k]);
            Bytes.putU16(b, p + 12, t.species()[i]);
            Bytes.putU16(b, p + 14, t.heading()[i]);
            Bytes.putU16(b, p + 16, Math.max(256, t.scale()[i]));
            b[p + 18] = (byte) 128;
            b[p + 19] = t.tier()[i];
            p += VEG_TREE_STRIDE;
        }
        return b;
    }

    private static byte[] clumpChunk(VegClumps c) {
        byte[] b = new byte[12 + c.tiles().size() * 12 + c.count() * VEG_CLUMP_STRIDE];
        Bytes.putI32(b, 0, c.count());
        Bytes.putU16(b, 4, VEG_CLUMP_STRIDE);
        Bytes.putI32(b, 8, c.tiles().size());
        int p = 12;
        for (VegGrassTile tile : c.tiles()) {
            Bytes.putU16(b, p, tile.tx());
            Bytes.putU16(b, p + 2, tile.tz());
            Bytes.putI32(b, p + 4, (int) tile.first());
            Bytes.putI32(b, p + 8, (int) tile.count());
            p += 12;
        }
        for (int i = 0; i < c.count(); i++) {
            Bytes.putU16(b, p, c.species()[i]);
            b[p + 2] = c.offset()[2 * i];
            b[p + 3] = c.offset()[2 * i + 1];
            Bytes.putI32(b, p + 4, c.y()[i]);
            b[p + 8] = c.heading()[i];
            b[p + 9] = c.scale()[i];
            b[p + 10] = (byte) 128;
            p += VEG_CLUMP_STRIDE;
        }
        return b;
    }

    /**
     * Refuse placements outside a world of {@code cells} cells a side.
     *
     * @throws OpenPhotexException (code {@code RangeError}) naming the tree or tile
     */
    public static void checkMtm2VegBounds(VegTrees trees, VegClumps clumps, int cells) {
        long limit = cells * 32L * VEG_UNITS_PER_FT;
        for (int i = 0; i < trees.count(); i++) {
            int x = trees.position()[3 * i];
            int z = trees.position()[3 * i + 2];
            if (x < 0 || x >= limit || z < 0 || z >= limit) {
                throw bad("tree " + i + " at (" + x + ", " + z + ") is outside a " + cells + "-cell world (0 to " + limit + " 1/256 ft)");
            }
        }
        for (VegGrassTile tile : clumps.tiles()) {
            if (tile.tx() >= cells || tile.tz() >= cells) {
                throw bad("grass tile (" + tile.tx() + ", " + tile.tz() + ") is outside a " + cells + "-cell world (0 to " + (cells - 1) + ")");
            }
        }
    }
}

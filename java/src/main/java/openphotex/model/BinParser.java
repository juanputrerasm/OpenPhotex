package openphotex.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import openphotex.Windows1252;
import openphotex.internal.Bytes;
import openphotex.internal.Js;

/**
 * .BIN models: the MRGL command stream of Monster Truck Madness 1 and 2, CART Precision Racing, Terminal Velocity,
 * Fury3 and Hellbender. A sequence of little-endian int32 records, each an opcode and its payload: MRGL_MAGNIFY, the
 * vertex list, then state records and facets up to MRGL_EOL. Ports {@code src/model/bin.ts}, which has the evidence
 * behind each rule; see also {@code docs/BIN.md}.
 */
public final class BinParser {
    private BinParser() {}

    private static final int SIGNATURE_LWO = 0x4d524f46;
    private static final int SIGNATURE_ANIMATED_BIN = 0x00000020;
    private static final int MAX_CORNERS_PER_FACE = 256;
    private static final int MAX_VERTICES = 200000;

    /** Facets with per-corner texture coordinates. MATFACET also takes the current material. */
    public static final Set<Integer> BIN_MAPPED_FACETS = Set.of(
            Mrgl.FACETTTMAP, Mrgl.ZFACETTMAP, Mrgl.ZPFACETTMAP, Mrgl.ZGFACETTMAP, Mrgl.UZFACETTTMAP,
            Mrgl.UZFACETTMAP, Mrgl.FACETTMAP, Mrgl.MATFACET, Mrgl.ZXFACETTMAP);
    /** Facets with vertex indices only. */
    public static final Set<Integer> BIN_UNMAPPED_FACETS = Set.of(Mrgl.FACET, Mrgl.ZFACET, Mrgl.GFACET, Mrgl.TTFACET);

    /** Legacy transparent (colour-keyed) face types, for faces with no material. */
    public static final Set<Integer> BIN_TRANSPARENT_FACE_TYPES = Set.of(0x11, 0x33, 0x38);
    /** The untextured face type that takes its colour from the preceding MRGL_COLOR. */
    public static final int BIN_SOLID_FACE_TYPE = 0x19;

    /**
     * Geometry divisor of Monster Truck Madness and CART Precision Racing: editor units per vertex =
     * {@code (raw >> 1) * 65536 / (magnify * divisor)}. The three are {@code BIN_GEOMETRY_DIVISOR} of the TypeScript.
     */
    public static final int BIN_GEOMETRY_DIVISOR_LEGACY = 64;
    public static final int BIN_GEOMETRY_DIVISOR_HELLBENDER = 4096;
    /** Terminal Velocity and Fury3. */
    public static final int BIN_GEOMETRY_DIVISOR_TERMINAL_VELOCITY = 8192;

    /** One texture across, in raw u and v: 256 texels of 16.16. A coordinate outside wraps. */
    public static final int BIN_UV_SCALE = 0x1000000;

    /** The longest texture name the engine keeps, the POD1 name budget. */
    public static final int BIN_TEXTURE_NAME_MAX = 31;

    /**
     * Parse a .BIN. An unreadable model is returned with {@code kind} or {@code stopReason} saying so.
     *
     * @throws openphotex.OpenPhotexException (code {@code RangeError}) when the file ends on a facet's opcode
     */
    public static BinModel parseBin(byte[] bytes) {
        return new Walk(bytes).model();
    }

    private static String fixedString(byte[] bytes, int offset, int width) {
        return Windows1252.decode(bytes, offset, Bytes.nul(bytes, offset, Math.min(offset + width, bytes.length)));
    }

    /** The reader's position and the model as far as it is read. */
    private static final class Walk {
        final byte[] bytes;
        int position;

        BinModel.Kind kind = BinModel.Kind.UNKNOWN;
        Integer signature;
        Integer magnify;
        final List<Integer> magnifyRecords = new ArrayList<>();
        boolean vertexListValid;
        int[] vertices = {};
        final List<BinModel.Face> faces = new ArrayList<>();
        final List<BinModel.Material> materials = new ArrayList<>();
        final List<BinModel.Material2> materials2 = new ArrayList<>();
        final List<String> frameNames = new ArrayList<>();
        Double frameSeconds;
        String stopReason;
        final List<String> warnings = new ArrayList<>();

        int vertexCount;
        String texture = "";
        Integer textureOpcode;
        List<String> textureFrames;
        double textureFrameSeconds;
        /** The engine's 0 to 255 opacity, kept from facet to facet. */
        int opacity = 0xFF;
        /** Where each slot of the engine's vertex table is in {@code vertices}; null (itself) until a second vertex list. */
        int[] slots;
        int solidColor;
        Integer material;
        Integer material2;

        Walk(byte[] bytes) {
            this.bytes = bytes;
        }

        BinModel model() {
            if (bytes.length >= 4) {
                int first = readInt();
                signature = first;
                switch (first) {
                    case SIGNATURE_LWO -> kind = BinModel.Kind.LWO;
                    case SIGNATURE_ANIMATED_BIN -> readAnimated();
                    case Mrgl.MAGNIFY -> {
                        kind = BinModel.Kind.MRGL;
                        if (remaining() >= 4) {
                            magnify = readInt();
                            stopReason = walk();
                        }
                    }
                    default -> {}
                }
            }
            return new BinModel(kind, signature, magnify, List.copyOf(magnifyRecords), vertexListValid, vertices,
                    List.copyOf(faces), List.copyOf(materials), List.copyOf(materials2), List.copyOf(frameNames), frameSeconds,
                    stopReason != null, stopReason, List.copyOf(warnings));
        }

        int remaining() {
            return bytes.length - position;
        }

        int readInt() {
            int value = Bytes.i32(bytes, position);
            position += 4;
            return value;
        }

        int[] readInts(int n) {
            int[] out = new int[n];
            for (int i = 0; i < n; i++) out[i] = readInt();
            return out;
        }

        double readFixed() {
            return readInt() / 65536.0;
        }

        String readString(int width) {
            String value = fixedString(bytes, position, width);
            position += width;
            return value;
        }

        /*
          int[0] 0x20, int[2] frame count, int[3] the time one frame lasts (16.16 seconds), int[4] and int[5] the engine's
          own, then from byte 24 the frame names, 16 bytes each.
        */
        void readAnimated() {
            kind = BinModel.Kind.ANIMATED;
            if (bytes.length < 12) return;
            if (bytes.length >= 16) {
                magnify = Bytes.i32(bytes, 12);
                frameSeconds = magnify > 0 ? magnify / 65536.0 : null;
            }
            int frameCount = Bytes.i32(bytes, 8);
            if (frameCount < 1 || frameCount > 4096) return;
            for (int i = 0, at = 24; i < frameCount && at + 16 <= bytes.length; i++, at += 16) {
                String name = Js.trim(fixedString(bytes, at, 16));
                if (!name.isEmpty()) frameNames.add(name);
            }
        }

        static String pastEnd(int token) {
            return "record type " + token + " runs past the end of the file";
        }

        /** Reads the records after the magnify; why it stopped before MRGL_EOL, or null. */
        String walk() {
            position += 8;
            vertexCount = remaining() >= 4 ? readInt() : -1;
            if (vertexCount < 0 || vertexCount > MAX_VERTICES || remaining() < vertexCount * 12) {
                return "vertex count " + vertexCount + " is out of range";
            }
            vertexListValid = true;
            vertices = readInts(vertexCount * 3);
            while (remaining() >= 4) {
                int offset = position;
                int token = readInt();
                if (token == Mrgl.EOL) return null;
                String stop = record(token, offset);
                if (stop != null) return stop;
            }
            return null;
        }

        /** Reads one record; why the walk cannot go on, or null. */
        String record(int token, int offset) {
            switch (token) {
                case Mrgl.VLIST:
                    if (recordInts(token) <= 0) return pastEnd(token);
                    readSecondVertexList();
                    return null;
                case Mrgl.OPACITY:
                    if (remaining() < 4) return pastEnd(token);
                    opacity = Math.min(0xFF, Math.max(0, readInt() >> 8));
                    return null;
                case Mrgl.ILIST:
                    if (remaining() < 8) return "truncated MRGL_ILIST";
                    position += 8;
                    if (vertexCount < 1 || remaining() < vertexCount * 12) return "truncated MRGL_ILIST";
                    position += vertexCount * 12;
                    return null;
                case Mrgl.TLIST:
                    return countedList("truncated MRGL_TLIST", 4096, 8);
                case Mrgl.TEXTURE:
                    if (remaining() < 20) return "truncated MRGL_TEXTURE";
                    readTexture(token, 16);
                    return null;
                case Mrgl.TEXTURE64:
                    if (remaining() < 68) return truncated("MRGL_TEXTURE64");
                    readTexture(token, 64);
                    return null;
                case Mrgl.MATERIAL:
                    if (remaining() < 44) return truncated("MRGL_MATERIAL");
                    materials.add(readMaterial(materials.size() + 1));
                    material = materials.size() - 1;
                    return null;
                case Mrgl.MATERIAL2:
                    if (remaining() < 28) return truncated("MRGL_MATERIAL2");
                    materials2.add(new BinModel.Material2(readInt() & 0xFFFFFFFFL, readFixed(), readInts(5)));
                    material2 = materials2.size() - 1;
                    return null;
                case Mrgl.TEXTURECYCLE:
                    return readTextureCycle();
                // It must not clear the active texture, which stays in effect for later mapped faces.
                case Mrgl.COLOR:
                    if (remaining() < 4) return "truncated MRGL_COLOR";
                    solidColor = readInt() & 0x00FFFFFF;
                    return null;
                case Mrgl.ORDER:
                    return skip("truncated MRGL_ORDER", 24);
                case Mrgl.JUMP:
                    return skip("truncated MRGL_JUMP", 4);
                case Mrgl.MAGNIFY:
                    if (remaining() < 4) return "truncated MRGL_MAGNIFY";
                    magnifyRecords.add(readInt());
                    return null;
                case Mrgl.ZBUFFERPOLY:
                    return skip("truncated MRGL_ZBUFFERPOLY", 8);
                case Mrgl.CLIST:
                    return countedList("truncated MRGL_CLIST", MAX_VERTICES, 4);
                default:
                    if (BIN_MAPPED_FACETS.contains(token) || BIN_UNMAPPED_FACETS.contains(token)) {
                        readFacet(token, offset);
                        return null;
                    }
                    // A record whose length the engine knows is stepped over; only one with no stride stops the walk.
                    int ints = recordInts(token);
                    if (ints <= 0) return ints == 0 ? pastEnd(token) : "unknown record type " + token;
                    position += (ints - 1) * 4;
                    return null;
            }
        }

        String skip(String truncated, int size) {
            if (remaining() < size) return truncated;
            position += size;
            return null;
        }

        String truncated(String record) {
            warnings.add("Truncated " + record + " record");
            return "truncated " + record;
        }

        /** Steps over a slot, a count and that many items. */
        String countedList(String truncated, int max, int size) {
            if (remaining() < 8) return truncated;
            position += 4;
            int n = readInt();
            if (n < 0 || n > max || remaining() < n * size) return truncated;
            position += n * size;
            return null;
        }

        /*
          The engine transforms a second list into its vertex table from the record's slot on, over what was there. The
          points go at the end of `vertices`, and later faces index them there.
        */
        void readSecondVertexList() {
            int slot = readInt();
            int n = readInt();
            int[] words = readInts(n * 3);
            int base = vertices.length / 3;
            if (slot < 0 || (long) slot + n > MAX_VERTICES || base + n > MAX_VERTICES) return;
            int end = vertices.length;
            vertices = Arrays.copyOf(vertices, end + words.length);
            System.arraycopy(words, 0, vertices, end, words.length);
            if (slots == null) slots = IntStream.range(0, vertexCount).toArray();
            int known = slots.length;
            if (known < slot + n) {
                slots = Arrays.copyOf(slots, slot + n);
                Arrays.fill(slots, known, slots.length, -1);
            }
            for (int i = 0; i < n; i++) slots[slot + i] = base + i;
        }

        void readTexture(int token, int width) {
            position += 4; // slot
            texture = readString(width);
            textureOpcode = token;
            textureFrames = null;
        }

        /** Slot, frame count, the engine's frame, the time one frame lasts, two words, then 32-byte names. */
        String readTextureCycle() {
            if (remaining() < 24) return "truncated MRGL_TEXTURECYCLE";
            position += 4;
            int num = readInt();
            position += 4;
            int frameTime = readInt();
            position += 8;
            textureFrameSeconds = frameTime > 0 ? frameTime / 65536.0 : 0;
            if (num < 0 || num > 1024) return "implausible MRGL_TEXTURECYCLE count";
            if (remaining() < num * 32) return skip("truncated MRGL_TEXTURECYCLE", num * 8);
            List<String> names = new ArrayList<>();
            for (int i = 0; i < num; i++) names.add(readString(32));
            textureFrames = List.copyOf(names);
            if (num > 0) {
                texture = names.get(0);
                textureOpcode = Mrgl.TEXTURECYCLE;
            }
            return null;
        }

        BinModel.Material readMaterial(int id) {
            long flags = readInt() & 0xFFFFFFFFL;
            double[] v = new double[9];
            for (int i = 0; i < 9; i++) v[i] = readFixed();
            int foliage = readInt();
            return new BinModel.Material(id, flags, v[0], v[1], v[2], v[3], v[4], v[5], new double[] {v[6], v[7], v[8]},
                    foliage & 0xFFFF, foliage >>> 16);
        }

        /*
          The corner count, the stored normal and a fourth word, then per corner an index, or an index and u and v. A face
          whose count is implausible or runs past the file consumes only its count word; one whose indices fit neither
          zero- nor one-based numbering is consumed and dropped.
        */
        void readFacet(int token, int offset) {
            boolean mapped = BIN_MAPPED_FACETS.contains(token);
            // The see-through facets draw opaque and put the opacity back.
            if (token == Mrgl.UZFACETTTMAP || token == Mrgl.TTFACET) opacity = 0xFF;
            int count = slots != null ? slots.length : vertexCount;
            if (count < 1) return;
            int n = readInt();
            if (n < 3 || n > MAX_CORNERS_PER_FACE || remaining() < 16 + n * (mapped ? 12 : 4)) return;
            int[] storedNormal = readInts(3);
            int magic = readInt();
            int[] indices = new int[n];
            int[] u = new int[n];
            int[] v = new int[n];
            for (int i = 0; i < n; i++) {
                indices[i] = readInt();
                if (mapped) {
                    u[i] = readInt();
                    v[i] = readInt();
                }
            }
            boolean oneBased = false;
            if (!Arrays.stream(indices).allMatch(i -> i >= 0 && i < count)) {
                if (!Arrays.stream(indices).allMatch(i -> i >= 1 && i <= count)) return;
                for (int i = 0; i < n; i++) indices[i]--;
                oneBased = true;
            }
            if (slots != null) {
                for (int i = 0; i < n; i++) indices[i] = slots[indices[i]];
                if (Arrays.stream(indices).anyMatch(i -> i < 0)) return;
            }
            boolean cycles = textureFrames != null && textureFrames.size() > 1;
            boolean takesMaterial = token == Mrgl.MATFACET;
            faces.add(new BinModel.Face(token, offset, mapped, texture, textureOpcode, cycles ? textureFrames : null,
                    cycles && textureFrameSeconds > 0 ? (Double) textureFrameSeconds : null,
                    token == Mrgl.ZXFACETTMAP && opacity < 0xFF ? (Double) (opacity / 255.0) : null, solidColor,
                    takesMaterial ? material : null, takesMaterial ? material2 : null, storedNormal, magic, indices, u, v, oneBased));
        }

        /** A record's total length in ints (opcode included), 0 when it runs past the end, -1 when unknown. */
        int recordInts(int token) {
            int avail = 1 + Math.floorDiv(remaining(), 4);
            switch (token) {
                case Mrgl.VLIST: // TLIST and CLIST are read before they get here
                    return counted(avail, 2, 3, 3);
                case Mrgl.OUTLINE:
                    return counted(avail, 1, 2, 1);
                case Mrgl.FACET, Mrgl.GFACET, Mrgl.TFACET, Mrgl.GTFACET, Mrgl.TTFACET, Mrgl.PTFACET, Mrgl.ZTFACET, Mrgl.ZGFACET,
                        Mrgl.XTFACET:
                    return counted(avail, 1, 6, 1);
                case Mrgl.FFACETTMAP, Mrgl.ZPFACETTMAP, Mrgl.ZXFACETTMAP:
                    return counted(avail, 1, 6, 3);
                default:
                    int fixed = switch (token) {
                        case Mrgl.ORGIN -> 4;
                        case Mrgl.ICALL -> 8;
                        case Mrgl.SCALL -> 2;
                        case Mrgl.TCALL -> 5;
                        case Mrgl.NORMALMAP -> 18;
                        case Mrgl.KEYFRAME -> 86;
                        case Mrgl.KEYFRAME64 -> 1094;
                        default -> -1;
                    };
                    return avail < fixed ? 0 : fixed;
            }
        }

        /** {@code header} ints and {@code per} for each item, their count being the record's int {@code at}. */
        int counted(int avail, int at, int header, int per) {
            if (avail < header) return 0;
            int n = Bytes.i32(bytes, position + (at - 1) * 4L);
            return n < 0 || n > (avail - header) / per ? 0 : header + n * per;
        }
    }
}

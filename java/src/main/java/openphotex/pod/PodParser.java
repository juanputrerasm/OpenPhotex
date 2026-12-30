package openphotex.pod;

import static openphotex.internal.Bytes.i32;
import static openphotex.internal.Bytes.nul;
import static openphotex.internal.Bytes.u32;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * POD directory parsing. Ports {@code src/pod/parse.ts}, which documents the layouts and why each check exists; see
 * also {@code docs/POD.md}.
 */
public final class PodParser {
    private PodParser() {}

    private static final int POD1_HEADER_SIZE = 84;
    private static final int POD1_NAME_SIZE = 32;
    private static final int POD1_ENTRY_SIZE = 40;
    private static final int POD1_MAX_ITEMS = 8192;
    private static final int COMMENT_OFFSET = 4;
    private static final int COMMENT_SIZE = 80;

    private static final int POD2_SIGNATURE = 0x32444F50; // "POD2"
    private static final int POD2_CHECKSUM_OFFSET = 0x04;
    private static final int POD2_COMMENT_OFFSET = 0x08;
    private static final int POD2_COUNT_OFFSET = 0x58;
    private static final int POD2_AUDIT_COUNT_OFFSET = 0x5C;
    private static final int POD2_TABLE_OFFSET = 0x60;
    private static final int POD2_ENTRY_SIZE = 20;
    private static final int POD2_MAX_ITEMS = 65536;

    private static final int EPD_SIGNATURE = 0x65787464; // "dtxe"
    private static final int EPD_TITLE_OFFSET = 0x04;
    private static final int EPD_TITLE_SIZE = 9;
    private static final int EPD_COUNT_OFFSET = 0x104;
    private static final int EPD_TABLE_OFFSET = 0x110;
    private static final int EPD_ENTRY_SIZE = 80;
    private static final int EPD_PREFIX_SIZE = 4;
    private static final int EPD_REMAINDER_SIZE = 60;
    private static final int EPD_MAX_ITEMS = 65536;

    /** Parse a whole archive's header and directory. Payloads are not copied. */
    public static PodArchive parsePod(byte[] bytes) {
        return parsePod(bytes, bytes.length);
    }

    /**
     * Parse a header and directory from the start of an archive {@code byteLength} bytes long, so that the payloads
     * need not be loaded; see {@link #podDirectoryEnd}.
     *
     * @throws PodFormatException when the bytes are not a readable POD
     * @throws OpenPhotexException ({@code RangeError}) when {@code bytes} is too short to hold the directory
     */
    public static PodArchive parsePod(byte[] bytes, long byteLength) {
        if (byteLength < bytes.length) {
            throw OpenPhotexException.range("byteLength " + byteLength + " must be no smaller than the " + bytes.length + " bytes given.");
        }
        if (byteLength < 4) throw new PodFormatException("TOO_SMALL", "File too small to be a POD archive.");
        requirePrefix(bytes, 4);
        return switch (i32(bytes, 0)) {
            case EPD_SIGNATURE -> readEpd(bytes, byteLength);
            case POD2_SIGNATURE -> readPod2(bytes, byteLength);
            default -> readPod1(bytes, byteLength);
        };
    }

    /**
     * How many leading bytes of an archive {@link #parsePod(byte[], long)} needs, judged from the {@code prefix} read
     * so far. Read that many and call again until the answer stops growing. Never throws.
     */
    public static long podDirectoryEnd(byte[] prefix, long byteLength) {
        if (prefix.length < 4) return Math.min(POD2_TABLE_OFFSET, byteLength);
        int signature = i32(prefix, 0);
        if (signature == EPD_SIGNATURE) {
            int countEnd = EPD_COUNT_OFFSET + 4;
            if (prefix.length < countEnd) return Math.min(countEnd, byteLength);
            long itemCount = u32(prefix, EPD_COUNT_OFFSET);
            if (itemCount < 1 || itemCount > EPD_MAX_ITEMS) return countEnd;
            return Math.min(EPD_TABLE_OFFSET + itemCount * EPD_ENTRY_SIZE, byteLength);
        }
        if (signature == POD2_SIGNATURE) {
            if (prefix.length < POD2_TABLE_OFFSET) return Math.min(POD2_TABLE_OFFSET, byteLength);
            long itemCount = u32(prefix, POD2_COUNT_OFFSET);
            if (itemCount < 1 || itemCount > POD2_MAX_ITEMS) return POD2_TABLE_OFFSET;
            long nameTableOffset = POD2_TABLE_OFFSET + itemCount * POD2_ENTRY_SIZE;
            if (nameTableOffset > byteLength) return POD2_TABLE_OFFSET;
            if (prefix.length < nameTableOffset) return nameTableOffset;
            return pod2FirstPayload(prefix, (int) itemCount, nameTableOffset, byteLength);
        }
        int itemCount = i32(prefix, 0);
        if (itemCount < 1 || itemCount > POD1_MAX_ITEMS) return Math.min(POD1_HEADER_SIZE, byteLength);
        return Math.min(POD1_HEADER_SIZE + itemCount * POD1_ENTRY_SIZE, byteLength);
    }

    private static void requirePrefix(byte[] bytes, long length) {
        if (bytes.length < length) {
            throw OpenPhotexException.range(
                    "Only " + bytes.length + " leading bytes given; the POD directory needs " + length + ". See podDirectoryEnd().");
        }
    }

    private static PodArchive readPod1(byte[] bytes, long size) {
        if (size < POD1_HEADER_SIZE) throw new PodFormatException("TOO_SMALL", "File too small to be a POD archive.");
        requirePrefix(bytes, POD1_HEADER_SIZE);
        int itemCount = i32(bytes, 0);
        if (itemCount < 1 || itemCount > POD1_MAX_ITEMS) {
            throw new PodFormatException("BAD_ENTRY_COUNT", "Suspicious POD item count: " + itemCount);
        }
        String comment = comment(bytes, COMMENT_OFFSET);

        // POD1 has no signature: the only proof that this is one is a directory that makes sense.
        int directoryEnd = POD1_HEADER_SIZE + itemCount * POD1_ENTRY_SIZE;
        if (directoryEnd > size) throw new PodFormatException("DIRECTORY_OUT_OF_BOUNDS", "POD1 directory exceeds the file.");
        requirePrefix(bytes, directoryEnd);
        List<PodEntry> entries = new ArrayList<>(itemCount);
        for (int i = 0; i < itemCount; i++) {
            int record = POD1_HEADER_SIZE + i * POD1_ENTRY_SIZE;
            int limit = record + POD1_NAME_SIZE;
            int pathEnd = nul(bytes, record, limit);
            String name = trimPodString(Windows1252.decode(bytes, record, pathEnd));
            long length = u32(bytes, record + POD1_NAME_SIZE);
            long offset = u32(bytes, record + POD1_NAME_SIZE + 4);
            if (pathEnd == limit) throw new PodFormatException("BAD_ENTRY_NAME", "POD1 entry " + i + " has an unterminated path.", i);
            if (name.isEmpty()) throw new PodFormatException("BAD_ENTRY_NAME", "POD1 entry " + i + " has an empty path.", i);
            if (!isPlausibleArchivePath(name)) {
                throw new PodFormatException("BAD_ENTRY_NAME", "POD1 entry " + i + " is not a plausible archive path.", i);
            }
            requirePayload("POD1", i, offset, length, size);
            entries.add(entry(i, name, length, offset, record, pod1Palette(bytes, name, pathEnd, limit), null, null));
        }
        return new PodArchive(PodFormat.POD1, comment, entries, size, POD1_HEADER_SIZE, directoryEnd, null, null);
    }

    /**
     * A POD1 name field can hold a second NUL-terminated string: the {@code .ACT} a {@code .RAW} was authored against.
     * Only a properly terminated one that names a palette counts; the rest of the field is junk.
     */
    private static String pod1Palette(byte[] bytes, String name, int pathEnd, int limit) {
        if (!Js.upper(name).endsWith(".RAW") || pathEnd >= limit - 1) return null;
        int end = nul(bytes, pathEnd + 1, limit);
        String candidate = trimPodString(Windows1252.decode(bytes, pathEnd + 1, end));
        return end < limit && Js.upper(candidate).endsWith(".ACT") ? candidate : null;
    }

    private static PodArchive readPod2(byte[] bytes, long size) {
        if (size < POD2_TABLE_OFFSET) throw new PodFormatException("TOO_SMALL", "File too small to be a POD2 archive.");
        requirePrefix(bytes, POD2_TABLE_OFFSET);
        String comment = comment(bytes, POD2_COMMENT_OFFSET);
        long count = u32(bytes, POD2_COUNT_OFFSET);
        if (count < 1 || count > POD2_MAX_ITEMS) {
            throw new PodFormatException("BAD_ENTRY_COUNT", "Suspicious POD2 item count: " + count);
        }
        int itemCount = (int) count;
        int nameTable = POD2_TABLE_OFFSET + itemCount * POD2_ENTRY_SIZE;
        if (nameTable > size) throw new PodFormatException("DIRECTORY_OUT_OF_BOUNDS", "POD2 directory exceeds the file.");
        requirePrefix(bytes, nameTable);

        // Names run to the first payload, not to the end of the file: a corrupt offset must not walk into texture data.
        long firstPayload = pod2FirstPayload(bytes, itemCount, nameTable, size);
        requirePrefix(bytes, firstPayload);
        int nameTableEnd = (int) firstPayload;

        List<PodEntry> entries = new ArrayList<>(itemCount);
        for (int i = 0; i < itemCount; i++) {
            int record = POD2_TABLE_OFFSET + i * POD2_ENTRY_SIZE;
            long path = nameTable + u32(bytes, record);
            long length = u32(bytes, record + 4);
            long offset = u32(bytes, record + 8);
            if (path >= nameTableEnd) {
                throw new PodFormatException("BAD_ENTRY_NAME", "POD2 entry " + i + " names a path outside the name table.", i);
            }
            requirePayload("POD2", i, offset, length, size);
            int end = nul(bytes, (int) path, nameTableEnd);
            if (end == nameTableEnd) throw new PodFormatException("BAD_ENTRY_NAME", "POD2 entry " + i + " has an unterminated path.", i);
            String name = trimPodString(Windows1252.decode(bytes, (int) path, end));
            if (name.isEmpty()) throw new PodFormatException("BAD_ENTRY_NAME", "POD2 entry " + i + " has an empty path.", i);
            entries.add(entry(i, name, length, offset, record, null, u32(bytes, record + 12), u32(bytes, record + 16)));
        }
        return new PodArchive(PodFormat.POD2, comment, entries, size, POD2_TABLE_OFFSET, firstPayload,
                u32(bytes, POD2_CHECKSUM_OFFSET), u32(bytes, POD2_AUDIT_COUNT_OFFSET));
    }

    private static PodArchive readEpd(byte[] bytes, long size) {
        int countEnd = EPD_COUNT_OFFSET + 4;
        if (size < countEnd) throw new PodFormatException("TOO_SMALL", "File too small to be an EPD archive.");
        requirePrefix(bytes, countEnd);
        String comment = field(bytes, EPD_TITLE_OFFSET, EPD_TITLE_SIZE);
        long count = u32(bytes, EPD_COUNT_OFFSET);
        if (count < 1 || count > EPD_MAX_ITEMS) {
            throw new PodFormatException("BAD_ENTRY_COUNT", "Suspicious EPD item count: " + count);
        }
        int itemCount = (int) count;
        int directoryEnd = EPD_TABLE_OFFSET + itemCount * EPD_ENTRY_SIZE;
        if (directoryEnd > size) throw new PodFormatException("DIRECTORY_OUT_OF_BOUNDS", "EPD directory exceeds the file.");
        requirePrefix(bytes, directoryEnd);

        List<PodEntry> entries = new ArrayList<>(itemCount);
        for (int i = 0; i < itemCount; i++) {
            int record = EPD_TABLE_OFFSET + i * EPD_ENTRY_SIZE;
            long length = u32(bytes, record + 64);
            long offset = u32(bytes, record + 68);
            requirePayload("EPD", i, offset, length, size);
            entries.add(entry(i, epdPath(bytes, record), length, offset, record, null, u32(bytes, record + 72), null));
        }
        return new PodArchive(PodFormat.EPD, comment, entries, size, EPD_TABLE_OFFSET, directoryEnd, null, null);
    }

    /**
     * An EPD path is split across a 4-byte prefix and a 60-byte remainder ("MAPS" and "\SC24N.ACT"). The prefix counts
     * only when it looks like a directory name and the remainder starts with a backslash.
     */
    private static String epdPath(byte[] bytes, int record) {
        String prefix = field(bytes, record, EPD_PREFIX_SIZE);
        String remainder = field(bytes, record + EPD_PREFIX_SIZE, EPD_REMAINDER_SIZE);
        if (prefix.matches("[A-Z0-9_]+") && remainder.startsWith("\\")) return prefix + remainder;
        return remainder.isEmpty() ? field(bytes, record, EPD_PREFIX_SIZE + EPD_REMAINDER_SIZE) : remainder;
    }

    private static PodEntry entry(int index, String name, long length, long offset, int record, String palette, Long timestamp, Long crc) {
        return new PodEntry(index, name, PodPaths.normalizePodPath(name), PodPaths.podPathTitle(name), length, offset, record, palette, timestamp, crc);
    }

    private static void requirePayload(String format, int index, long offset, long length, long size) {
        if (offset > size || length > size - offset) {
            throw new PodFormatException("ENTRY_OUT_OF_BOUNDS", format + " entry " + index + " payload lies outside the file.", index);
        }
    }

    private static long pod2FirstPayload(byte[] bytes, int itemCount, long nameTableOffset, long size) {
        long first = size;
        for (int i = 0; i < itemCount; i++) {
            long offset = u32(bytes, POD2_TABLE_OFFSET + (long) i * POD2_ENTRY_SIZE + 8);
            if (offset >= nameTableOffset && offset < first) first = offset;
        }
        return first;
    }

    private static String comment(byte[] bytes, int at) {
        return Js.trim(Windows1252.decode(bytes, at, nul(bytes, at, at + COMMENT_SIZE)));
    }

    /** A NUL-terminated string inside a fixed-width field, trimmed like every POD string. */
    private static String field(byte[] bytes, int offset, int width) {
        int limit = Math.min(offset + width, bytes.length);
        return trimPodString(Windows1252.decode(bytes, offset, nul(bytes, offset, limit)));
    }

    /** Characters 0x00..0x20 removed at either end, which is exactly Java's own {@code trim}. */
    private static String trimPodString(String value) {
        return value.trim();
    }

    private static boolean isPlausibleArchivePath(String name) {
        return name.chars().noneMatch(c -> c < 0x20 || c == ':');
    }
}

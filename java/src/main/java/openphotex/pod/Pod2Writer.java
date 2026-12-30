package openphotex.pod;

import static openphotex.internal.Bytes.putI32;

import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import openphotex.OpenPhotexException;
import openphotex.internal.Js;

/**
 * POD2 writing. Ports {@code src/pod/write-pod2.ts}, which gives the layout: header, records, name table, payloads and
 * audit trail, the archive CRC over all that follows it.
 */
public final class Pod2Writer {
    private Pod2Writer() {}

    /** The byte offset of the archive CRC, for a streaming writer that patches it last. */
    public static final int POD2_CHECKSUM_OFFSET = 0x04;
    /** Where the archive CRC's coverage starts: everything from here to EOF. */
    public static final int POD2_CHECKSUM_START = 0x08;

    private static final int SIGNATURE = 0x32444F50; // "POD2"
    private static final int COMMENT_OFFSET = 0x08;
    private static final int COMMENT_SIZE = 80;
    private static final int COUNT_OFFSET = 0x58;
    private static final int AUDIT_COUNT_OFFSET = 0x5C;
    private static final int TABLE_OFFSET = 0x60;
    private static final int ENTRY_SIZE = 20;
    private static final int MAX_ENTRIES = 65536;
    /** The audit record's path field is 256 bytes, so no stored path may be longer than 255. */
    private static final int MAX_NAME_BYTES = 255;
    private static final int MAX_ARCHIVE_SIZE = 0x7FFFFFFF;
    private static final int AUDIT_SIZE = Pod2Integrity.POD2_AUDIT_RECORD_SIZE;

    /**
     * @param name the path exactly as it is to be stored, conventionally with {@code \} separators
     * @param length payload size in bytes
     * @param timestamp Unix seconds; the stock packers stored the source file's modification time
     * @param crc CRC-32/MPEG-2 of the payload
     */
    public record DirectoryEntry(String name, long length, long timestamp, long crc) {}

    /** A file to store, with its Unix timestamp. */
    public record FileEntry(String name, byte[] data, long timestamp) {
        public FileEntry(String name, byte[] data) {
            this(name, data, 0);
        }
    }

    /**
     * One audit-trail record to encode. Sizes and timestamps that do not apply are 0.
     *
     * @param timestamp when the edit was made, Unix seconds
     * @param action a {@link Pod2AuditAction#code()}, or any other code to preserve one as read
     */
    public record AuditInput(
            String user, long timestamp, long action, String path, long oldTimestamp, long oldSize, long newTimestamp, long newSize) {
        public AuditInput(String user, long timestamp, Pod2AuditAction action, String path, long oldTimestamp, long oldSize,
                long newTimestamp, long newSize) {
            this(user, timestamp, action.code(), path, oldTimestamp, oldSize, newTimestamp, newSize);
        }
    }

    /**
     * Encode a header, directory and name table, with 0 in the archive CRC slot. The payloads, concatenated in the same
     * order, follow it directly, then {@code auditCount} audit records; {@link #setPod2Checksum} goes last.
     *
     * @throws PodWriteException when the entries cannot be stored as a valid POD2
     */
    public static byte[] buildPod2Directory(String comment, List<DirectoryEntry> entries, long auditCount) {
        return directory(() -> encodeComment(comment), entries, auditCount);
    }

    /** The same with the comment field's raw bytes, at most 80, stored as given. */
    public static byte[] buildPod2Directory(byte[] comment, List<DirectoryEntry> entries, long auditCount) {
        return directory(() -> rawComment(comment), entries, auditCount);
    }

    private static byte[] directory(Supplier<byte[]> comment, List<DirectoryEntry> entries, long auditCount) {
        int count = entries.size();
        if (count < 1 || count > MAX_ENTRIES) {
            throw new PodWriteException("BAD_ENTRY_COUNT", "A POD2 holds 1 to " + MAX_ENTRIES + " entries, not " + count + ".", null);
        }
        if (auditCount < 0) throw OpenPhotexException.range("Invalid audit record count: " + auditCount);
        byte[] commentBytes = comment.get();

        byte[][] names = new byte[count][];
        int tableEnd = TABLE_OFFSET + count * ENTRY_SIZE;
        int directoryEnd = tableEnd;
        for (int i = 0; i < count; i++) {
            names[i] = encodeName(entries.get(i).name(), i);
            directoryEnd += names[i].length + 1;
        }
        byte[] out = new byte[directoryEnd];
        putI32(out, 0, SIGNATURE);
        System.arraycopy(commentBytes, 0, out, COMMENT_OFFSET, commentBytes.length);
        putI32(out, COUNT_OFFSET, count);
        putI32(out, AUDIT_COUNT_OFFSET, (int) auditCount);

        Map<String, Integer> seen = new HashMap<>();
        int nameOffset = 0;
        long payloadOffset = directoryEnd;
        for (int i = 0; i < count; i++) {
            DirectoryEntry entry = entries.get(i);
            String label = "Entry " + i + " (" + entry.name() + ")";
            Integer first = seen.putIfAbsent(Js.upper(entry.name().replace('\\', '/')), i);
            if (first != null) throw new PodWriteException("DUPLICATE_NAME", label + " repeats the path of entry " + first + ".", i);
            uint32(entry.length(), label + " length");
            uint32(entry.timestamp(), label + " timestamp");
            uint32(entry.crc(), label + " CRC");
            if (entry.length() > MAX_ARCHIVE_SIZE - payloadOffset) {
                throw new PodWriteException("TOO_LARGE",
                        "The archive would exceed " + MAX_ARCHIVE_SIZE + " bytes at entry " + i + " (" + entry.name() + ").", i);
            }
            int record = TABLE_OFFSET + i * ENTRY_SIZE;
            putI32(out, record, nameOffset);
            putI32(out, record + 4, (int) entry.length());
            putI32(out, record + 8, (int) payloadOffset);
            putI32(out, record + 12, (int) entry.timestamp());
            putI32(out, record + 16, (int) entry.crc());
            System.arraycopy(names[i], 0, out, tableEnd + nameOffset, names[i].length);
            nameOffset += names[i].length + 1;
            payloadOffset += entry.length();
        }
        if (auditCount > (MAX_ARCHIVE_SIZE - payloadOffset) / AUDIT_SIZE) {
            throw new PodWriteException("TOO_LARGE", "The archive would exceed " + MAX_ARCHIVE_SIZE + " bytes with its audit trail.", null);
        }
        return out;
    }

    /**
     * Encode one 312-byte audit-trail record.
     *
     * @throws PodWriteException ({@code BAD_TEXT}) for a user over 31 bytes, a path over 255, or text windows-1252
     *     cannot store
     */
    public static byte[] encodePod2AuditRecord(AuditInput record) {
        byte[] out = new byte[AUDIT_SIZE];
        byte[] user = auditText(record.user(), "The audit user", 31);
        byte[] path = auditText(record.path(), "The audit path", 255);
        System.arraycopy(user, 0, out, 0, user.length);
        putI32(out, 0x20, uint32(record.timestamp(), "The audit timestamp"));
        putI32(out, 0x24, uint32(record.action(), "The audit action"));
        System.arraycopy(path, 0, out, 0x28, path.length);
        putI32(out, 0x128, uint32(record.oldTimestamp(), "The audit old timestamp"));
        putI32(out, 0x12C, uint32(record.oldSize(), "The audit old size"));
        putI32(out, 0x130, uint32(record.newTimestamp(), "The audit new timestamp"));
        putI32(out, 0x134, uint32(record.newSize(), "The audit new size"));
        return out;
    }

    private static byte[] auditText(String text, String what, int max) {
        byte[] bytes = Pod1Writer.encodeText(text, what, null);
        if (bytes.length > max) {
            throw new PodWriteException("BAD_TEXT", what + " is " + bytes.length + " bytes; the field holds " + max + ".", null);
        }
        return bytes;
    }

    /** Write the archive CRC (bytes 0x08..EOF, stored at 0x04) into a complete POD2, and return it. */
    public static long setPod2Checksum(byte[] archive) {
        long crc = Pod2Integrity.crc32Mpeg2Update(Pod2Integrity.CRC32_MPEG2_INIT, archive, POD2_CHECKSUM_START, archive.length);
        putI32(archive, POD2_CHECKSUM_OFFSET, (int) crc);
        return crc;
    }

    /**
     * A complete POD2: directory, payloads and audit trail, with every CRC computed.
     *
     * @throws PodWriteException when the entries cannot be stored as a valid POD2
     */
    public static byte[] writePod2(String comment, List<FileEntry> entries, List<AuditInput> audit) {
        return write(() -> encodeComment(comment), entries, encodeTrail(audit));
    }

    public static byte[] writePod2(String comment, List<FileEntry> entries) {
        return writePod2(comment, entries, List.of());
    }

    /** The same with the comment field's raw bytes. */
    public static byte[] writePod2(byte[] comment, List<FileEntry> entries, List<AuditInput> audit) {
        return write(() -> rawComment(comment), entries, encodeTrail(audit));
    }

    /** The same with an existing audit trail's raw bytes, copied as they are. */
    public static byte[] writePod2(String comment, List<FileEntry> entries, byte[] trail) {
        return write(() -> encodeComment(comment), entries, trail);
    }

    /** The same with the comment field's and an existing audit trail's raw bytes. */
    public static byte[] writePod2(byte[] comment, List<FileEntry> entries, byte[] trail) {
        return write(() -> rawComment(comment), entries, trail);
    }

    private static byte[] encodeTrail(List<AuditInput> audit) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(audit.size() * AUDIT_SIZE);
        for (AuditInput record : audit) out.writeBytes(encodePod2AuditRecord(record));
        return out.toByteArray();
    }

    private static byte[] write(Supplier<byte[]> comment, List<FileEntry> entries, byte[] trail) {
        Pod2Integrity.requireWholeRecords(trail);
        byte[] directory = directory(comment, entries.stream()
                .map(e -> new DirectoryEntry(e.name(), e.data().length, e.timestamp(), Pod2Integrity.crc32Mpeg2(e.data()))).toList(),
                trail.length / AUDIT_SIZE);
        int size = directory.length + entries.stream().mapToInt(e -> e.data().length).sum() + trail.length;
        byte[] out = new byte[size];
        System.arraycopy(directory, 0, out, 0, directory.length);
        int at = directory.length;
        for (FileEntry entry : entries) {
            System.arraycopy(entry.data(), 0, out, at, entry.data().length);
            at += entry.data().length;
        }
        System.arraycopy(trail, 0, out, at, trail.length);
        setPod2Checksum(out);
        return out;
    }

    /** The directory entries of a parsed POD2, in the form {@link #buildPod2Directory} takes. */
    public static List<DirectoryEntry> pod2DirectoryEntries(List<PodEntry> entries) {
        return entries.stream().map(e -> new DirectoryEntry(e.name(), e.length(), e.timestamp() == null ? 0 : e.timestamp(),
                e.crc() == null ? 0 : e.crc())).toList();
    }

    private static byte[] rawComment(byte[] comment) {
        if (comment.length > COMMENT_SIZE) {
            throw new PodWriteException("BAD_TEXT", "The raw comment field is " + comment.length + " bytes; it holds " + COMMENT_SIZE + ".", null);
        }
        return comment;
    }

    private static byte[] encodeComment(String comment) {
        byte[] bytes = Pod1Writer.encodeText(comment, "The comment", null);
        if (bytes.length > COMMENT_SIZE - 1) {
            throw new PodWriteException("BAD_TEXT", "The comment is " + bytes.length + " bytes; the field holds " + (COMMENT_SIZE - 1) + ".", null);
        }
        return bytes;
    }

    private static byte[] encodeName(String name, int index) {
        if (Pod1Writer.isUnusableName(name)) {
            throw new PodWriteException("BAD_NAME", "Entry " + index + " has an unusable name: " + Pod1Writer.quote(name), index);
        }
        byte[] bytes = Pod1Writer.encodeText(name, "Entry " + index + " name", index);
        if (bytes.length > MAX_NAME_BYTES) {
            throw new PodWriteException("NAME_TOO_LONG",
                    "Entry " + index + " (" + name + ") is " + bytes.length + " bytes; a POD2 path holds " + MAX_NAME_BYTES + ".", index);
        }
        return bytes;
    }

    private static int uint32(long value, String what) {
        if (value < 0 || value > 0xFFFFFFFFL) throw OpenPhotexException.range(what + " is not a 32-bit unsigned value: " + value);
        return (int) value;
    }
}

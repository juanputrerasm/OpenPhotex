package openphotex.pod;

import static openphotex.internal.Bytes.nul;
import static openphotex.internal.Bytes.u32;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;

/** POD2 integrity data: CRCs and the audit trail. Ports {@code src/pod/pod2.ts}; see also {@code docs/POD.md}. */
public final class Pod2Integrity {
    private Pod2Integrity() {}

    /** The size of one audit-trail record. */
    public static final int POD2_AUDIT_RECORD_SIZE = 312;
    /** The CRC-32/MPEG-2 starting value, for {@link #crc32Mpeg2Update}. */
    public static final long CRC32_MPEG2_INIT = 0xFFFFFFFFL;

    private static final int[] CRC_TABLE = new int[256];

    static {
        for (int i = 0; i < 256; i++) {
            int c = i << 24;
            for (int k = 0; k < 8; k++) c = c < 0 ? (c << 1) ^ 0x04C11DB7 : c << 1;
            CRC_TABLE[i] = c;
        }
    }

    /** An entry whose stored CRC does not match its payload. */
    public record Mismatch(int index, String name, long stored, long computed) {}

    /** Whether the stored archive CRC matches bytes 0x08..EOF. */
    public record ArchiveChecksum(long stored, long computed, boolean ok) {}

    /** @param mismatches in directory order */
    public record PodChecksumReport(ArchiveChecksum archive, List<Mismatch> mismatches, int entriesChecked) {}

    /**
     * One audit-trail record: a packer's log of an edit to the archive. Times are Unix seconds.
     *
     * @param offset absolute file offset of the record
     * @param action null for a code not seen in any archive
     * @param oldTimestamp the entry's timestamp (and {@code oldSize}) before the change; zero for an add
     * @param newTimestamp the entry's timestamp (and {@code newSize}) after the change; zero for a remove
     */
    public record Pod2AuditRecord(
            int index, long offset, String user, long timestamp, long actionCode, Pod2AuditAction action, String path,
            long oldTimestamp, long oldSize, long newTimestamp, long newSize) {}

    /** CRC-32/MPEG-2: polynomial 0x04C11DB7, initial value 0xFFFFFFFF, not reflected, no final XOR. */
    public static long crc32Mpeg2(byte[] bytes) {
        return crc32Mpeg2Update(CRC32_MPEG2_INIT, bytes);
    }

    /** Continue a CRC over the next chunk; the running value after the last one is the checksum. */
    public static long crc32Mpeg2Update(long crc, byte[] bytes) {
        return crc32Mpeg2Update(crc, bytes, 0, bytes.length);
    }

    /** Continue a CRC over {@code bytes[from, to)}. */
    public static long crc32Mpeg2Update(long crc, byte[] bytes, int from, int to) {
        int c = (int) crc;
        for (int i = from; i < to; i++) c = (c << 8) ^ CRC_TABLE[((c >>> 24) ^ bytes[i]) & 0xFF];
        return c & 0xFFFFFFFFL;
    }

    /**
     * Check a POD2's stored CRCs against the whole archive's bytes, which parsing never does.
     *
     * @throws OpenPhotexException ({@code TypeError}) for an archive that is not POD2, ({@code RangeError}) when
     *     {@code bytes} is not the whole archive
     */
    public static PodChecksumReport verifyPodChecksums(byte[] bytes, PodArchive archive) {
        requireWholePod2(bytes, archive);
        long computed = crc32Mpeg2Update(CRC32_MPEG2_INIT, bytes, 8, bytes.length);
        List<Mismatch> mismatches = new ArrayList<>();
        for (PodEntry entry : archive.entries()) {
            long crc = crc32Mpeg2Update(CRC32_MPEG2_INIT, bytes, (int) entry.offset(), (int) (entry.offset() + entry.length()));
            if (crc != entry.crc()) mismatches.add(new Mismatch(entry.index(), entry.name(), entry.crc(), crc));
        }
        return new PodChecksumReport(new ArchiveChecksum(archive.checksum(), computed, computed == archive.checksum()), mismatches,
                archive.entries().size());
    }

    /**
     * Decode a POD2's audit trail: the last {@code auditCount * 312} bytes of the file.
     *
     * @throws PodFormatException ({@code ENTRY_OUT_OF_BOUNDS}) when the trail would overlap the payloads
     * @throws OpenPhotexException as {@link #verifyPodChecksums}
     */
    public static List<Pod2AuditRecord> readPod2AuditTrail(byte[] bytes, PodArchive archive) {
        requireWholePod2(bytes, archive);
        long count = archive.auditCount();
        long start = bytes.length - count * POD2_AUDIT_RECORD_SIZE;
        long payloadEnd = archive.directoryEnd();
        for (PodEntry e : archive.entries()) payloadEnd = Math.max(payloadEnd, e.offset() + e.length());
        if (start < payloadEnd) {
            throw new PodFormatException("ENTRY_OUT_OF_BOUNDS", count + " audit records of " + POD2_AUDIT_RECORD_SIZE
                    + " bytes do not fit between the last payload (ends " + payloadEnd + ") and EOF (" + bytes.length + ").");
        }
        return records(bytes, (int) start, start);
    }

    /** {@link #readPod2AuditRecords(byte[], long)} of a trail at offset 0. */
    public static List<Pod2AuditRecord> readPod2AuditRecords(byte[] trail) {
        return readPod2AuditRecords(trail, 0);
    }

    /**
     * Decode audit records from the trail's own bytes.
     *
     * @param baseOffset where the trail starts in the archive, so that each record's offset is absolute
     * @throws OpenPhotexException ({@code RangeError}) when {@code trail} is not a multiple of 312 bytes
     */
    public static List<Pod2AuditRecord> readPod2AuditRecords(byte[] trail, long baseOffset) {
        requireWholeRecords(trail);
        return records(trail, 0, baseOffset);
    }

    static void requireWholeRecords(byte[] trail) {
        if (trail.length % POD2_AUDIT_RECORD_SIZE != 0) {
            throw OpenPhotexException.range("An audit trail is a multiple of " + POD2_AUDIT_RECORD_SIZE + " bytes, not " + trail.length + ".");
        }
    }

    private static List<Pod2AuditRecord> records(byte[] b, int from, long baseOffset) {
        List<Pod2AuditRecord> records = new ArrayList<>();
        for (int at = from; at < b.length; at += POD2_AUDIT_RECORD_SIZE) {
            long code = u32(b, at + 0x24);
            records.add(new Pod2AuditRecord(records.size(), baseOffset + (at - from), text(b, at, 32), u32(b, at + 0x20), code,
                    Pod2AuditAction.of(code), text(b, at + 0x28, 256), u32(b, at + 0x128), u32(b, at + 0x12C), u32(b, at + 0x130),
                    u32(b, at + 0x134)));
        }
        return records;
    }

    /** Java's own {@code trim} takes 0x00..0x20, as the TypeScript does here. */
    private static String text(byte[] b, int at, int width) {
        return Windows1252.decode(b, at, nul(b, at, at + width)).trim();
    }

    private static void requireWholePod2(byte[] bytes, PodArchive archive) {
        if (archive.format() != PodFormat.POD2) {
            throw new OpenPhotexException("TypeError", "Only POD2 archives carry CRCs and an audit trail; this is " + archive.format() + ".");
        }
        if (bytes.length != archive.byteLength()) {
            throw OpenPhotexException.range("The whole " + archive.byteLength() + "-byte archive is needed; " + bytes.length + " bytes given.");
        }
    }
}

package openphotex.pod;

/**
 * One file stored in a POD archive. Holds no reference to the archive's bytes: read its payload with
 * {@link PodLookup#readPodEntry}.
 *
 * @param index zero-based position in the directory
 * @param name the path as stored, trimmed of NULs, spaces and control bytes at either end; usually backslash-separated
 * @param normalizedName {@code name} with {@code /} separators, trimmed and upper-cased: what lookups compare
 * @param title the last component of {@code normalizedName}
 * @param length payload length in bytes
 * @param offset absolute file offset of the payload
 * @param recordOffset absolute file offset of the directory record
 * @param paletteName POD1 only: the {@code .ACT} a {@code .RAW} was authored against, when the packer wrote it; else null
 * @param timestamp POD2 and EPD: Unix seconds as stored; null for POD1
 * @param crc POD2 only: the stored payload CRC-32/MPEG-2, not verified; else null
 */
public record PodEntry(
        int index, String name, String normalizedName, String title, long length, long offset, long recordOffset,
        String paletteName, Long timestamp, Long crc) {}

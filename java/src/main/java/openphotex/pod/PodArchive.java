package openphotex.pod;

import java.util.List;

/**
 * A parsed POD directory.
 *
 * @param comment the header comment (EPD: its title); for a track archive often the track's display name
 * @param entries in directory order
 * @param byteLength size of the whole archive
 * @param directoryOffset offset of the first directory record
 * @param directoryEnd first byte after all directory metadata
 * @param checksum POD2 only: the stored archive CRC-32/MPEG-2, not verified; else null
 * @param auditCount POD2 only: the audit record count; else null
 */
public record PodArchive(
        PodFormat format, String comment, List<PodEntry> entries, long byteLength, long directoryOffset, long directoryEnd,
        Long checksum, Long auditCount) {}

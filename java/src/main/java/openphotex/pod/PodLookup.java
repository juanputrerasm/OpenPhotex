package openphotex.pod;

import java.util.Arrays;
import java.util.List;
import openphotex.internal.Js;

/** Finding and reading archive entries. Ports {@code src/pod/lookup.ts}. */
public final class PodLookup {
    private PodLookup() {}

    /** The entry at {@code path}, ignoring case and separator style, or null. */
    public static PodEntry findPodEntry(PodArchive archive, String path) {
        String key = PodPaths.normalizePodPath(path);
        for (PodEntry entry : archive.entries()) {
            if (entry.normalizedName().equals(key)) return entry;
        }
        return null;
    }

    /** The first entry, in directory order, whose file name matches the last component of {@code name}, or null. */
    public static PodEntry findPodEntryByTitle(PodArchive archive, String name) {
        String title = PodPaths.podPathTitle(name);
        for (PodEntry entry : archive.entries()) {
            if (entry.title().equals(title)) return entry;
        }
        return null;
    }

    /** Every entry whose file name ends with {@code suffix}, ignoring case. Pass the dot to match an extension exactly. */
    public static List<PodEntry> findPodEntriesByExtension(PodArchive archive, String suffix) {
        String upper = Js.upper(suffix);
        return archive.entries().stream().filter(entry -> entry.title().endsWith(upper)).toList();
    }

    /** A copy of an entry's payload. */
    public static byte[] readPodEntry(byte[] bytes, PodEntry entry) {
        return readPodEntry(bytes, entry.offset(), entry.length());
    }

    /**
     * A copy of a range of an archive.
     *
     * @throws PodFormatException ({@code ENTRY_OUT_OF_BOUNDS}) if it does not lie inside {@code bytes}
     */
    public static byte[] readPodEntry(byte[] bytes, long offset, long length) {
        if (offset < 0 || length < 0 || offset + length > bytes.length) {
            throw new PodFormatException("ENTRY_OUT_OF_BOUNDS",
                    "Entry range " + offset + "+" + length + " lies outside the " + bytes.length + "-byte archive.");
        }
        return Arrays.copyOfRange(bytes, (int) offset, (int) (offset + length));
    }
}

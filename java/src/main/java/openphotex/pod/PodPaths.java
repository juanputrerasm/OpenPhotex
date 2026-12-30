package openphotex.pod;

import openphotex.internal.Js;

/** Archive path keys. Ports {@code src/pod/paths.ts}. */
public final class PodPaths {
    private PodPaths() {}

    /** The lookup key of a path: {@code \} becomes {@code /}, surrounding whitespace goes, upper-cased. Null gives "". */
    public static String normalizePodPath(String name) {
        return name == null ? "" : Js.upper(Js.trim(name.replace('\\', '/')));
    }

    /** The last component of a normalized path: {@code ART\grass.raw} gives {@code GRASS.RAW}. */
    public static String podPathTitle(String name) {
        String normalized = normalizePodPath(name);
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }
}

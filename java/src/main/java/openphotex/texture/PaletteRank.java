package openphotex.texture;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import openphotex.internal.Js;
import openphotex.pod.PodArchive;
import openphotex.pod.PodEntry;
import openphotex.pod.PodLookup;
import openphotex.pod.PodPaths;

/**
 * Choosing the .ACT palette for an 8-bit .RAW texture. Ports {@code src/texture/palette-rank.ts}, which explains the
 * ranking and the evidence for it. Best first: the same-stem .ACT, the one named in the POD1 entry, the archive's own
 * METALCR2.ACT or VGA.ACT, a bundled one, and last the other palettes of the texture's folder.
 */
public final class PaletteRank {
    private PaletteRank() {}

    /** The ranking a texture follows when its game is known. {@code toString} gives the TypeScript spelling. */
    public enum PaletteTextureKind {
        MODEL, TERRAIN;

        @Override
        public String toString() {
            return Js.lower(name());
        }
    }

    /** The rule that proposed a palette. {@code toString} gives the TypeScript spelling. */
    public enum PaletteSource {
        /** An .ACT with the texture's stem. */
        SAME_STEM("same-stem"),
        /** The palette named in the texture's POD1 entry. */
        POD_METADATA("pod-metadata"),
        /** The archive's METALCR2.ACT or VGA.ACT. */
        ARCHIVE("archive"),
        /** The level's own palette, which the caller holds. */
        TRACK("track"),
        BUNDLED("bundled"),
        /** Another .ACT of the texture's folder: a guess, never in an automatic chain. */
        SAME_FOLDER("same-folder");

        private final String text;

        PaletteSource(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * A palette a texture could be drawn with.
     *
     * @param name {@code POD_METADATA} only: the name as stored
     * @param entry the archive entry; null for {@code TRACK}, {@code BUNDLED} and a named palette the archive lacks
     * @param bundled the bundled palette, for {@code BUNDLED} and for a METALCR2.ACT named but not packed; else null
     */
    public record PaletteCandidate(PaletteSource source, String name, PodEntry entry, BundledPaletteId bundled) {
        private static PaletteCandidate of(PaletteSource source, PodEntry entry) {
            return new PaletteCandidate(source, null, entry, null);
        }

        private static PaletteCandidate of(BundledPaletteId bundled) {
            return new PaletteCandidate(PaletteSource.BUNDLED, null, null, bundled);
        }
    }

    /**
     * @param origin the texture's game, a key of {@link #BUNDLED_PALETTE_BY_ORIGIN}. Null gives a ranked picker list, any
     *     text an automatic chain; another game's name takes MTM1's bundled METALCR2 and the flight games' ranking
     * @param automatic an automatic chain even without an origin; null means whether {@code origin} is given
     * @param kind null means {@code MODEL}
     * @param trackPalette whether the caller holds the level's own palette: adds a {@code TRACK} candidate
     */
    public record PaletteCandidateOptions(String origin, Boolean automatic, PaletteTextureKind kind, boolean trackPalette) {
        /** A picker list. */
        public static final PaletteCandidateOptions DEFAULT = new PaletteCandidateOptions(null, null, null, false);
    }

    /** Where a texture's sibling files are looked for, in order, before any folder by name. */
    public static final List<String> TEXTURE_SIBLING_DIRS = List.of("ART/", "MODELS/", "DATA/", "TEXTURES/", "");

    /** The bundled palette each game's art is authored against: MTM1, MTM2, CPR, HB, TV, F3, TV/F3. */
    public static final Map<String, BundledPaletteId> BUNDLED_PALETTE_BY_ORIGIN;

    static {
        Map<String, BundledPaletteId> map = new LinkedHashMap<>();
        map.put("MTM1", BundledPaletteId.METALCR2_MTM1);
        map.put("MTM2", BundledPaletteId.METALCR2_MTM1);
        map.put("CPR", BundledPaletteId.METALCR2_CPR);
        map.put("HB", BundledPaletteId.VGA_HB);
        map.put("TV", BundledPaletteId.VGA_TV);
        map.put("F3", BundledPaletteId.VGA_TV);
        map.put("TV/F3", BundledPaletteId.VGA_TV);
        BUNDLED_PALETTE_BY_ORIGIN = Collections.unmodifiableMap(map);
    }

    private static final Set<String> SHARED_MODEL_PALETTE = Set.of("MTM1", "MTM2", "CPR");

    /** A texture's name without folder or extension, upper-cased: {@code art\Rd4a.raw} gives {@code RD4A}. */
    public static String textureStem(String name) {
        String title = PodPaths.podPathTitle(name);
        int dot = title.lastIndexOf('.');
        return dot < 0 ? title : title.substring(0, dot);
    }

    /**
     * {@code <stem><ext>} for a texture: first in the {@link #TEXTURE_SIBLING_DIRS}, then anywhere by file name, or null.
     *
     * @param ext with its dot
     */
    public static PodEntry findTextureSibling(PodArchive archive, String name, String ext) {
        String stem = textureStem(name);
        if (stem.isEmpty()) return null;
        String target = stem + Js.upper(ext);
        for (String dir : TEXTURE_SIBLING_DIRS) {
            String path = dir + target;
            for (PodEntry entry : archive.entries()) {
                if (entry.normalizedName().equals(path)) return entry;
            }
        }
        return PodLookup.findPodEntryByTitle(archive, target);
    }

    /** {@link #paletteCandidates(PodArchive, String, PodEntry, PaletteCandidateOptions)}: the picker list for a name. */
    public static List<PaletteCandidate> paletteCandidates(PodArchive archive, String name) {
        return paletteCandidates(archive, name, null, PaletteCandidateOptions.DEFAULT);
    }

    /**
     * The palettes a .RAW texture could be drawn with, best first. The caller reads them, and should skip one shorter than
     * 768 bytes. A picker list has every rule, all four bundled palettes and no entry twice; an automatic chain has one
     * bundled palette, the track's when there is one, and no same-folder guesses.
     *
     * @param name what the texture is referred to by
     * @param textureEntry its archive entry when the caller has it, else null
     */
    public static List<PaletteCandidate> paletteCandidates(
            PodArchive archive, String name, PodEntry textureEntry, PaletteCandidateOptions options) {
        String origin = options.origin();
        List<PaletteCandidate> out = new ArrayList<>();
        PodEntry entry = textureEntry != null ? textureEntry : findTextureSibling(archive, name, ".RAW");

        PodEntry sameStem = findTextureSibling(archive, name, ".ACT");
        if (sameStem != null) out.add(PaletteCandidate.of(PaletteSource.SAME_STEM, sameStem));

        String metadataName = entry == null || entry.paletteName() == null ? "" : Js.trim(entry.paletteName());
        PodEntry metadataEntry = null;
        if (Js.upper(metadataName).endsWith(".ACT")) {
            metadataEntry = PodLookup.findPodEntryByTitle(archive, metadataName);
            boolean metal = metadataEntry == null && Js.upper(metadataName).equals("METALCR2.ACT");
            out.add(new PaletteCandidate(PaletteSource.POD_METADATA, metadataName, metadataEntry, metal ? BundledPaletteId.METALCR2_MTM1 : null));
        }

        PodEntry archiveMetal = PodLookup.findPodEntryByTitle(archive, "METALCR2.ACT");
        PodEntry archiveVga = PodLookup.findPodEntryByTitle(archive, "VGA.ACT");

        if (options.automatic() != null ? options.automatic() : origin != null) {
            // Model art of the racing games, and MTM2 terrain without its own .ACT, is drawn in the shared palette;
            // elsewhere the level's own palette is the better answer.
            boolean sharedFirst = options.kind() == PaletteTextureKind.TERRAIN ? "MTM2".equals(origin)
                    : origin != null && SHARED_MODEL_PALETTE.contains(origin);
            PaletteCandidate track = PaletteCandidate.of(PaletteSource.TRACK, null);
            if (options.trackPalette() && !sharedFirst) out.add(track);
            PodEntry shared = archiveMetal != null ? archiveMetal : archiveVga;
            if (shared != null) out.add(PaletteCandidate.of(PaletteSource.ARCHIVE, shared));
            BundledPaletteId bundled = origin == null ? null : BUNDLED_PALETTE_BY_ORIGIN.get(origin);
            out.add(PaletteCandidate.of(bundled == null ? BundledPaletteId.METALCR2_MTM1 : bundled));
            if (options.trackPalette() && sharedFirst) out.add(track);
            return out;
        }

        List<PodEntry> listed = new ArrayList<>(Arrays.asList(sameStem, metadataEntry));
        for (PodEntry e : Arrays.asList(archiveMetal, archiveVga)) {
            if (e != null && !listed.contains(e)) {
                out.add(PaletteCandidate.of(PaletteSource.ARCHIVE, e));
                listed.add(e);
            }
        }
        for (BundledPaletteId id : BundledPalettes.BUNDLED_PALETTE_IDS) out.add(PaletteCandidate.of(id));

        String folder = folderOf(entry != null ? entry.normalizedName() : PodPaths.normalizePodPath(name));
        for (PodEntry e : archive.entries()) {
            if (e.title().endsWith(".ACT") && !listed.contains(e) && folderOf(e.normalizedName()).equals(folder)) {
                out.add(PaletteCandidate.of(PaletteSource.SAME_FOLDER, e));
            }
        }
        return out;
    }

    /** A path without its last component; one without a folder, or ending in a slash, is returned whole. */
    private static String folderOf(String normalizedName) {
        int slash = normalizedName.lastIndexOf('/');
        return slash < 0 || slash == normalizedName.length() - 1 ? normalizedName : normalizedName.substring(0, slash);
    }
}

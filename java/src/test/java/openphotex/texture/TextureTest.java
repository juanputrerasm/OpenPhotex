package openphotex.texture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;
import openphotex.pod.PodArchive;
import openphotex.pod.PodFormat;
import openphotex.pod.PodEntry;
import openphotex.pod.PodPaths;
import openphotex.texture.PaletteRank.PaletteCandidateOptions;
import org.junit.jupiter.api.Test;

/** Cases of test/texture.test.ts and test/palette-rank.test.ts that the fixtures do not cover. */
class TextureTest {
    @Test
    void palettesAreCopiesAndNullIsNoPalette() {
        byte[] act = new byte[800];
        act[0] = (byte) 200;
        assertNotSame(act, ActPalettes.decodeActPalette(act));
        assertEquals(768, ActPalettes.decodeActPalette(act).length);
        assertNull(ActPalettes.decodeActPalette(null));
    }

    @Test
    void anUnusableOpacityPlaneLeavesTheImageItself() {
        RgbaImage image = RawTextures.decodeRawTexture(new byte[64], new byte[768], RawTextureFamily.EVO, false);
        assertSame(image, RawTextures.applyOpacityPlane(image, new byte[63]));
        assertSame(image, RawTextures.applyOpacityPlane(image, null));
        assertSame(image.rgba(), RawTextures.applyOpacityPlane(image, new byte[64]).rgba());
    }

    @Test
    void quantizeKeysAlphaOnIndex0() {
        byte[] act = new byte[768];
        java.util.Arrays.fill(act, 12, 768, (byte) 255);
        act[3] = (byte) 250;
        act[7] = (byte) 250;
        act[9] = act[10] = act[11] = 10;
        byte[] rgba = {-1, 0, 0, -1, 0, (byte) 240, 0, -1, 0, 0, 0, -1, 9, 9, 9, 0};
        assertArrayEquals(new byte[] {1, 2, 3, 0}, TextureEncoder.quantizeToPalette(rgba, 2, 2, act));
        rgba[15] = -1;
        assertEquals(0, TextureEncoder.quantizeToPalette(rgba, 2, 2, act)[2]);
    }

    /** An archive of these names; {@code NAME=PALETTE.ACT} names a palette in the entry. */
    private static PodArchive archive(String... names) {
        List<PodEntry> entries = new ArrayList<>();
        for (String spec : names) {
            String[] parts = spec.split("=");
            entries.add(new PodEntry(entries.size(), parts[0], PodPaths.normalizePodPath(parts[0]), PodPaths.podPathTitle(parts[0]),
                    768, 0, 0, parts.length > 1 ? parts[1] : null, null, null));
        }
        return new PodArchive(PodFormat.POD1, "", entries, 0, 0, 0, null, null);
    }

    private static String describe(PodArchive pod, String name, String origin) {
        PaletteCandidateOptions options = new PaletteCandidateOptions(origin, null, null, origin != null);
        return String.join(" ", PaletteRank.paletteCandidates(pod, name, null, options).stream().map(c -> c.source()
                + (c.name() == null ? "" : ":" + c.name()) + (c.entry() == null ? "" : ":" + c.entry().name())
                + (c.bundled() == null ? "" : ":" + c.bundled())).toList());
    }

    private static final String ALL_BUNDLED = "bundled:metalcr2Mtm1 bundled:metalcr2Cpr bundled:vgaHB bundled:vgaTV";

    @Test
    void siblingsPreferTheArtFolders() {
        PodArchive pod = archive("OTHER\\RD4A.ACT", "DATA\\RD4A.ACT", "ART\\RD4A.RAW", "X\\SKY.ACT");
        assertEquals("DATA\\RD4A.ACT", PaletteRank.findTextureSibling(pod, "rd4a.raw", ".act").name());
        assertEquals("X\\SKY.ACT", PaletteRank.findTextureSibling(pod, "SKY.RAW", ".ACT").name());
        assertNull(PaletteRank.findTextureSibling(pod, "NONE.RAW", ".ACT"));
        assertNull(PaletteRank.findTextureSibling(pod, "", ".ACT"));
    }

    @Test
    void thePickerListHasEveryRuleAndNothingTwice() {
        PodArchive pod = archive("ART\\TREE.RAW=ROCK.ACT", "ART\\TREE.ACT", "ART\\ROCK.ACT", "ART\\METALCR2.ACT", "VGA.ACT", "LEVELS\\L1.ACT");
        assertEquals("same-stem:ART\\TREE.ACT pod-metadata:ROCK.ACT:ART\\ROCK.ACT archive:ART\\METALCR2.ACT archive:VGA.ACT " + ALL_BUNDLED,
                describe(pod, "TREE.RAW", null));
        assertEquals("pod-metadata:METALCR2.ACT:metalcr2Mtm1 " + ALL_BUNDLED, describe(archive("ART\\A.RAW=METALCR2.ACT"), "A.RAW", null));
        assertEquals("pod-metadata:LOST.ACT " + ALL_BUNDLED + " same-folder:ART\\B.ACT",
                describe(archive("ART\\A.RAW=LOST.ACT", "ART\\B.ACT"), "A.RAW", null));
    }

    @Test
    void anUnknownGameGetsAChainToo() {
        assertEquals("track bundled:metalcr2Mtm1", describe(archive("ART\\CKBOX.RAW"), "CKBOX.RAW", "EVO2"));
        assertEquals("bundled:metalcr2Mtm1 track", describe(archive("ART\\CKBOX.RAW"), "CKBOX.RAW", "MTM2"));
    }
}

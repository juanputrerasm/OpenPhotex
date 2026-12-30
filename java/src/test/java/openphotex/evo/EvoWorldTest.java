package openphotex.evo;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.evo.EvoParts.EvoPart;
import org.junit.jupiter.api.Test;

/** What no fixture covers. Expected values are the TypeScript's. */
class EvoWorldTest {
    private static byte[] lines(String... lines) {
        return Windows1252.encode(String.join("\n", lines));
    }

    /** test/evo-ai-line.test.ts, the terrain sampling. */
    @Test
    void coords() {
        assertEquals(8192, EvoCoords.EVO_WORLD_SIZE);
        byte[] raw = new byte[256 * 256 * 2];
        raw[1 * 2 + 1] = 2048 >> 8;
        raw[256 * 2 + 1] = 1024 >> 8;
        raw[raw.length - 2] = (byte) 0xFF;
        raw[raw.length - 1] = (byte) 0xFF;
        assertEquals(64, EvoCoords.evoHeightAtCell(raw, 1, 0));
        assertEquals(64, EvoCoords.evoHeightAtCell(raw, 1.9, -0.5));
        assertEquals(32, EvoCoords.evoHeightAtCell(raw, -5, 1));
        assertEquals(65535 / 32.0, EvoCoords.evoHeightAtCell(raw, 1000, 1000));
        assertEquals(32, EvoCoords.evoHeightAt(raw, 16, 0));
        assertEquals(16, EvoCoords.evoHeightAt(raw, 0, 16));
        assertEquals(24, EvoCoords.evoHeightAt(raw, 16, 16));
        assertEquals(0, EvoCoords.evoHeightAtCell(new byte[1], 0, 0));
        assertEquals(0, EvoCoords.evoHeightAtCell(null, 0, 0));
        assertEquals(0, EvoCoords.evoHeightAt(null, 5, 5));
    }

    /** test/evo-parts.test.ts. */
    @Test
    void fittedGroups() {
        List<EvoPart> parts = EvoParts.parseEvoParts(lines("--- Part 1 ---", "Code", "Bushguard", "Models", "BUSHBAR", "--- Part 2 ---", "Code",
                "FogLights", "Models", "fogb1  FOGB2", "--- Part 3 ---", "Code", "None"));
        Set<String> fitted = EvoParts.evoFittedGroups(List.of("bushguard ", "FogLights", "None", "NoSuchPart"), parts);
        assertEquals(List.of("BUSHBAR", "FOGB1", "FOGB2"), List.copyOf(fitted));
        for (String group : List.of("Body", "GLASSI", "AXLER", "LIGHTHL", "BushBar", "FOGB2")) assertTrue(EvoParts.evoGroupDrawn(group, fitted), group);
        for (String group : List.of("SNORKEL", "WINCH", "FOGR1", "")) assertFalse(EvoParts.evoGroupDrawn(group, fitted), group);
    }

    @Test
    void sitVersions() {
        assertEquals(1, EvoSitFile.evoGameForSitVersion(6));
        assertEquals(2, EvoSitFile.evoGameForSitVersion(7));
        assertEquals("UNKNOWN", EvoSitFile.evoTrackTypeName(Double.NaN));
    }

    /** A negative count is an array length the TypeScript cannot set. */
    @Test
    void sitNegativeVehicleCount() {
        byte[] sit = lines("version", "6", "X.LVL", "*** Vehicles ***", "-1");
        assertEquals("RangeError", assertThrows(OpenPhotexException.class, () -> EvoSitFile.parseEvoSit(sit, "N.SIT")).code());
    }

    /** {@code Array.slice} with counts that are negative or not whole. */
    @Test
    void texCounts() {
        EvoTexFile.EvoTex tex = EvoTexFile.parseEvoTex(lines("Version", "x", "", "1.5,1", "1,1,A", "2,2,B", "3,3,C"), "T.TEX");
        assertEquals(List.of("A"), tex.ordinary().stream().map(EvoTexFile.EvoTexRecord::name).toList());
        assertEquals(List.of("B"), tex.shadow().stream().map(EvoTexFile.EvoTexRecord::name).toList());
        assertEquals(List.of("T.TEX: expected 2.5 texture records, read 3"), tex.warnings());
        assertTrue(Double.isNaN(tex.version()));
    }

    @Test
    void grassCountWraps() {
        assertEquals(0, EvoVegetation.evoGrassCount(-1, true));
        assertEquals(1, EvoVegetation.evoGrassCount(32, false));
        assertEquals(-2147483648L, EvoVegetation.evoGrassCount(31, false));
        assertEquals(-8589934592L, EvoVegetation.evoGrassCount(31, true));
    }

    /** Without {@code blocked}, nothing is; the first draws of seed 1 are 16838, 5758, 10113 and 17515. */
    @Test
    void treesOnAPlainField() {
        EvoVegetation.EvoTreeField field = new EvoVegetation.EvoTreeField() {
            @Override
            public double heightAt(double x, double z) {
                return 10;
            }

            @Override
            public double vegClassAt(double x, double z) {
                return 3;
            }
        };
        EvoVegFile.EvoTree tree = EvoVegetation.evoGenerateTrees(field,
                new EvoVegetation.EvoTreeFieldValues(9.0, 1, 11, new EvoVegFile.MinDistanceSquared(1, 0, 0), new double[] {2}), 1).get(0);
        assertEquals(16838 * 8191 / 32767.0, tree.x());
        assertEquals(5758 * 8191 / 32767.0, tree.z());
        assertEquals(-2.0 * 10113 / 32767 + 2 + 10, tree.y());
        assertEquals(17515 & 0xFF, tree.value());
        assertEquals(8 + 2 * 16, tree.sector());
    }

    @Test
    void lite() {
        assertFalse(EvoLteFile.isEvoLite(new byte[0]));
        assertFalse(EvoLteFile.isEvoLite(new byte[EvoLteFile.EVO_LITE_MAX_FILE + 1]));
        assertArrayEquals(new byte[0], EvoLteFile.decodeEvoLzw(new byte[0]));
        assertEquals("track.lte: not a 4x4 Evolution Lite track (no \"LTE\" line)",
                assertThrows(OpenPhotexException.class, () -> EvoLteFile.parseEvoLte(new byte[0])).getMessage());
    }

    @Test
    void smfMagic() {
        assertTrue(SmfFile.isSmfModel(lines("C3DModel")));
        assertFalse(SmfFile.isSmfModel(lines("C3DMode")));
        assertFalse(SmfFile.isSmfModel(null));
        assertNull(SmfFile.smfTextureReference(null));
    }
}

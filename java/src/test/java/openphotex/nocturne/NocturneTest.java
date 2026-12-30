package openphotex.nocturne;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Function;
import java.util.function.Supplier;
import openphotex.Windows1252;
import openphotex.testing.Cases;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** No fixtures cover {@code src/nocturne}: the expected values here are what the TypeScript returns for the same inputs. */
class NocturneTest {
    /** Compare a parser's result, or its error, with the TypeScript's as JSON. */
    private static void check(Function<byte[], Object> parser, String input, String expected) {
        checkBytes(() -> parser.apply(Windows1252.encode(input)), expected);
    }

    private static void checkBytes(Supplier<Object> value, String expected) {
        try {
            Path file = Files.createTempFile("openphotex", ".json");
            Files.writeString(file, expected);
            Object ts = Fixtures.read(file);
            Files.delete(file);
            assertNull(Fixtures.difference(Cases.attempt(value), ts));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void fails(Function<byte[], Object> parser, String input, String code, String message) {
        assertEquals(Cases.map("error", code, "message", message), Cases.attempt(() -> parser.apply(Windows1252.encode(input))));
    }

    @Test
    void dfm() {
        check(b -> NocturneDfm.parseDfm(b, "DFM"), """
            // version
            7
            // counts
            1,1,2,1,1
            1,1,1,100,0
            ONE.SKL
            "body, x",0,1
            1
            1,1
            1
            0,.5,2,3,4
            0,0,0,0,1,1,0,2,0,1
            0,0,0,0,0,0,0,0,0,0
            4294967297
            ONE.RAW
            TWO.RAW
            0,,0x10
            1,1,1
            0,0,0
            0
            """, """
            {"ok":{"version":7,"textureSetCount":1,"textureCount":2,"boneCount":1,"skeleton":"ONE.SKL","lods":[{"vertexCount":1,
            "triangleCount":1,"capTriangleCount":1,"pixelHeight":100,"shadowOnly":false,"vertices":[[{"bone":0,"weight":0.5,
            "position":[2,3,4]}]],"triangles":[{"texture":0,"vertices":[0,1,2],"uv":[[0,0],[1,0],[0,1]]},{"texture":0,"vertices":[0,
            0,0],"uv":[[0,0],[0,0],[0,0]]}],"capTriangleParts":[1]}],"parts":[{"name":"body, x","dominantBone":0,"adjacentParts":[1],
            "lods":[{"triangleCount":1,"capTriangleCount":1}]}],"textures":["ONE.RAW","TWO.RAW"],"boneOrigins":[[0,0,16]],
            "rootOffsetScale":[1,1,1],"bias":[0,0,0],"partForBone":[0]}}""");
    }

    @Test
    void dfmErrors() {
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "", "Error", "DFM: missing version.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "6", "Error", "DFM: unsupported DFM version 6.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "x", "Error", "Invalid version: 'x'.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n1,2", "Error", "DFM: counts has 2 values, expected 5.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n-1,1,1,1,0\na\n1,1\n", "Error", "DFM: missing bone origin.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n1,1,1,1,1\n1,1,-2.5,1,0\ns\nb,0\n1,1", "RangeError", "Invalid typed array length: -2.5");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n0,1,1,1,1\ns\nb", "Error", "DFM: invalid part 0.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n0,1e200,1e200,0,0\ns", "RangeError", "Invalid array length");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n0,0,0,abc,0", "Error", "Expected a number, got 'abc'.");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n0,0,0,-1,0\ns\n0,0,0\n0,0,0", "RangeError", "Invalid typed array length: -1");
        fails(b -> NocturneDfm.parseDfm(b, "DFM"), "7\n0,0,0,0,0\ns\n0,0,0\n0,0,0\n9", "Error", "DFM: 1 trailing data lines.");
    }

    @Test
    void skl() {
        check(b -> NocturneSkl.parseSkl(b, "SKL"), "// version\n3\n1,1\n\"root\"\n1,0,0,.1\n1,2,3\nx\n2\n1\n\"IDLE\"\n1\n\"idle\",30,0,0\n1,0,0\n0,0,0\n0,0\n1\n1,2,3,4,5,6\n1\n1,2\n2 0\t7\n4,5,6\n", """
            {"ok":{"version":3,"boneCount":1,"frameCount":1,"bones":[{"name":"root","parent":null}],"rotations":[1,0,0,
            0.10000000149011612],"rootOffsets":[1,2,3],"cancelledMovement":[null],"motionListVersion":2,"states":["IDLE"],
            "motions":[{"name":"idle","fps":30,"state":0,"frameStart":0,"frameCount":null,"exitForward":[1,0,0],
            "exitForwardCommand":[0,0,0],"exitBackward":[0,0],"transitions":[[1,2,3,4,5,6]],"signals":[[1,2]],"markers":[0,7]}],
            "referenceOrigins":[4,5,6]}}""");
    }

    @Test
    void sklErrors() {
        fails(b -> NocturneSkl.parseSkl(b, "SKL"), "4", "Error", "SKL: unsupported text SKL version 4.");
        fails(b -> NocturneSkl.parseSkl(b, "SKL"), "3\n1.5,1\na\n1,2,3,4\n5,6,7,8", "RangeError", "offset is out of bounds");
        fails(b -> NocturneSkl.parseSkl(b, "SKL"), "3\n1,-1", "Error", "SKL: missing bone 0.");
        fails(b -> NocturneSkl.parseSkl(b, "SKL"), "2\n0,0\n2\n0\n1\nm\n1,1,1\n1,1,1\n1,1\n0\n0\n2 1", "Error", "SKL: invalid marker list.");
        fails(b -> NocturneSkl.parseSkl(b, "SKL"), "2\n0,0\n1\n1e300", "Error", "Invalid state count: '1e300'.");
    }

    @Test
    void textKfm() {
        check(b -> NocturneKfm.parseKfm(b, "KFM"), """
            // .KFM version
            8
            3,1,1,1,1
            0
            0
            1
            1
            0,0,0
            1.9,-1.9,0
            0,1,4294967295
            0,3,0,0,0,1,1,0,2,0,1
            426
            A.RAW
            3,1
            """, """
            {"ok":{"version":8,"binary":false,"vertexCount":3,"polygonCount":1,"textureCount":1,"partCount":1,"frameCount":1,
            "useCollisionList":false,"transparentPixel":false,"disableBackfaceCulling":true,"envMapList":true,"vertices":[0,0,0,1,-1,
            0,0,1,-1],"polygons":[{"type":0,"texture":0,"plane":null,"corners":[{"vertex":0,"u":0,"v":0},{"vertex":1,"u":1,"v":0},
            {"vertex":2,"u":0,"v":1}]}],"envMapOpacity":[170],"textures":["A.RAW"],"parts":[{"vertexCount":3,"polygonCount":1}]}}""");
    }

    @Test
    void textKfmErrors() {
        fails(b -> NocturneKfm.parseKfm(b, "KFM"), "//\n4", "Error", "KFM: unsupported text KFM version 4.");
        fails(b -> NocturneKfm.parseKfm(b, "KFM"), "//\n5\n0,1,0,0,0\n0\n5,2,1,1,1,1,1,1", "Error", "KFM: invalid polygon 0.");
        fails(b -> NocturneKfm.parseKfm(b, "KFM"), "//\n5\n1,0,0,0,1\n0\n1,2", "Error", "KFM: vertex has 2 values, expected 3.");
        fails(b -> NocturneKfm.parseKfm(b, "KFM"), "//\n7\n0,-1,0,0,0\n0\n0\n1", "RangeError", "Invalid typed array length: -1");
        fails(b -> NocturneKfm.parseKfm(b, "KFM"), "", "Error", "KFM: truncated binary KFM.");
    }

    private static byte[] binaryKfm(String texture) {
        int[] words = {4, 3, 1, 1, 1, 1, 0, 0, 0, 0, 256, 0, 0, 0, 256, 0,
            7, 3, 0, 0, 256, 0, 0, 0, 0, 65536, 1, 65536, 0, 2, 0, 65536, 0, 0, 5};
        ByteBuffer out = ByteBuffer.allocate(words.length * 4 + 32).order(ByteOrder.LITTLE_ENDIAN);
        for (int w : words) out.putInt(w);
        out.put(Windows1252.encode(texture)).position(words.length * 4 + 24);
        return out.putInt(3).putInt(1).array();
    }

    @Test
    void binaryKfm() {
        checkBytes(() -> NocturneKfm.parseKfm(binaryKfm("B.RAW\0junk"), "KFM"), """
            {"ok":{"version":4,"binary":true,"vertexCount":3,"polygonCount":1,"textureCount":1,"partCount":1,"frameCount":1,
            "useCollisionList":false,"transparentPixel":false,"disableBackfaceCulling":false,"envMapList":false,"vertices":[0,0,0,
            256,0,0,0,256,0],"polygons":[{"type":7,"texture":5,"plane":[0,0,256,0],"corners":[{"vertex":0,"u":0,"v":0},
            {"vertex":65536,"u":1,"v":65536},{"vertex":0,"u":2,"v":0}]}],"envMapOpacity":[],"textures":["B.RAW"],
            "parts":[{"vertexCount":3,"polygonCount":1}]}}""");
        checkBytes(() -> NocturneKfm.parseKfm(Arrays.copyOf(binaryKfm("B"), 60), "KFM"), """
            {"error":"Error","message":"KFM: truncated binary KFM."}""");
        checkBytes(() -> NocturneKfm.parseKfm(Arrays.copyOf(binaryKfm("B"), 173), "KFM"), """
            {"error":"Error","message":"KFM: 1 trailing binary KFM bytes."}""");
        // A line end after the NUL keeps the field whole: the TypeScript's pattern does not cross it.
        assertEquals("A\u0000b\nc", NocturneKfm.parseKfm(binaryKfm("A\0b\nc\0d"), "KFM").textures().get(0));
    }

    @Test
    void cth() {
        check(b -> NocturneCth.parseCth(b, "CTH"), """
            version
            1
            Model
            CAPE.KFM
            mass,gravity
            1,2,3,4,5,6
            transparency
            half
            lockedVertexCount
            1
            lockedVertexList
            7
            collideBoneCount
            1
            "root",1,x,3
            """, """
            {"ok":{"version":1,"model":"CAPE.KFM","weight":1,"gravity":2,"dampen":3,"spring":4,"bodyFriction":5,"floorFriction":6,
            "windArea":0,"momentOfInertia":0,"transparency":null,"doubleSided":false,"lockedVertices":[7],
            "collisionBones":[{"name":"root","values":[1,null,3]}]}}""");
    }

    @Test
    void cth3() {
        check(b -> NocturneCth.parseCth(b, "CTH"), """
            version
            3
            Model
            CAPE.KFM
            mass,gravity
            1,2,3,4,5,6,7,8
            transparency
            half
            doubleSided
            1
            lockedVertexCount
            1
            lockedVertexList
            7
            collideBoneCount
            1
            "root",1,x,3
            """, """
            {"ok":{"version":3,"model":"CAPE.KFM","weight":1,"gravity":2,"dampen":3,"spring":4,"bodyFriction":5,"floorFriction":6,
            "windArea":7,"momentOfInertia":8,"transparency":null,"doubleSided":true,"lockedVertices":[7],
            "collisionBones":[{"name":"root","values":[1,null,3]}]}}""");
    }

    @Test
    void cthErrors() {
        fails(b -> NocturneCth.parseCth(b, "CTH"), "v", "Error", "CTH: expected 'version', got 'v'.");
        fails(b -> NocturneCth.parseCth(b, "CTH"), "version\n0", "Error", "CTH: unsupported CTH version 0.");
        fails(b -> NocturneCth.parseCth(b, "CTH"), "version\n1\nmodel\nm\nl\n1,2", "Error", "CTH: expected six or eight physical properties.");
        fails(b -> NocturneCth.parseCth(b, "CTH"), "version\n1.5", "Error", "Invalid version: '1.5'.");
    }

    @Test
    void set() {
        check(b -> NocturneSet.parseNocturneSet(b, "SET"), """
            26
            1
            unused.act
            ROOM.geo
            0.1
            fogR,fogG,fogB
            1,2,3
            fogVel
            0,0,0
            0,1
            50
            waterHeight,waterTileSize
            0,32
            useEnviroModel,enviroModelName
            1,none, x,y
            transparentWaterFlag
            0
            hasSky
            1
            0,none
            useWorldGeometryFlag,worldGeometryName
            0
            weatherType
            0
            lightCount
            1
            -- light name
            lamp
            pos
            1,2,3
            orient
            0,0,0
            fov
            60
            aspect
            1
            intensity
            2
            type
            1
            R,G,B
            1,1,1,0,5
            sizeX
            1,2
            filterCount
            1
            blendFilter
            0
            f1
            filterFrame
            0
            moveFilter
            0,0
            onTime
            1,2
            visible
            1
            1,2
            cameraCount
            2
            -- camera name
            cam
            pos
            1,2,3
            orient
            0,0,0
            fov
            60
            vmat
            1,0,0
            0,1,0
            0,0,1
            1
            box min/max
            0,0,0
            1,1,1
            reverbPreset
            4
            -- camera name
            cam
            pos
            1,2,3
            orient
            0,0,0
            fov
            60
            vmat
            1,0,0
            0,1,0
            0,0,1
            0
            fogR
            1,2,3
            fogVel
            0,0,0
            0,1
            50
            box min/max
            0,0,0
            1,1,1
            reverbPreset
            4
            Room size info
            // kept
            """, """
            {"ok":{"version":26,"unitScale":1,"palette":"unused.act","geometry":"ROOM.geo","geometryScale":0.1,"fog":{"colour":[1,2,
            3],"velocity":[0,0,0],"range":[0,1],"temperature":50},"water":[0,32],"environmentModel":"none, x,y",
            "transparentWater":false,"hasSky":true,"sky":"none","worldGeometry":"","weatherType":0,"lights":[{"name":"lamp",
            "position":[1,2,3],"orientation":[0,0,0],"fov":60,"aspect":1,"intensity":2,"type":1,"colourAndAttenuation":[1,1,1,0,5],
            "size":[1,2],"filters":["f1"],"blendFilter":0,"filterFrame":0,"filterMotion":[0,0],"timing":[1,2],"visibleIn":[[1,2]]}],
            "cameras":[{"name":"cam","position":[1,2,3],"orientation":[0,0,0],"fov":60,"viewMatrix":[[1,0,0],[0,1,0],[0,0,1]],
            "usesGlobalFog":true,"fog":null,"boxMin":[0,0,0],"boxMax":[1,1,1],"reverbPreset":4},{"name":"cam","position":[1,2,3],
            "orientation":[0,0,0],"fov":60,"viewMatrix":[[1,0,0],[0,1,0],[0,0,1]],"usesGlobalFog":false,"fog":{"colour":[1,2,3],
            "velocity":[0,0,0],"range":[0,1],"temperature":50},"boxMin":[0,0,0],"boxMax":[1,1,1],"reverbPreset":4}],
            "trailingLines":["Room size info","// kept"]}}""");
    }

    @Test
    void setErrors() {
        fails(b -> NocturneSet.parseNocturneSet(b, "SET"), "25", "Error", "SET: unsupported SET version 25.");
        fails(b -> NocturneSet.parseNocturneSet(b, "SET"), "26\n1\np\ng\n1\nwater", "Error", "SET: expected fogR, got 'water'.");
        fails(b -> NocturneSet.parseNocturneSet(b, "SET"), "26\n1\np\ng\n1\nfogR\n1,x", "Error", "Expected a number, got 'x'.");
        fails(b -> NocturneSet.parseNocturneSet(b, "SET"), "26", "Error", "SET: missing unit scale.");
    }

    private static byte[] geoFile() {
        ByteBuffer out = ByteBuffer.allocate(193).order(ByteOrder.LITTLE_ENDIAN);
        for (int v : new int[] {4, 1, 1, 1}) out.putInt(v);
        for (float v : new float[] {0, 0, 0, 10, 10, 10, 10, 10, 10, 0, 0, 0, 10, 10, 10}) out.putFloat(v);
        out.putInt(1).putInt(1).putFloat(1.5f).putFloat(2).putFloat(3).putInt(0).putInt(1).putInt(-2);
        out.putFloat(0).putFloat(1).putFloat(0).putFloat(5).putInt(2).put((byte) 9);
        out.put(out.capacity() - 1, (byte) 255);
        return out.array();
    }

    /** Index -2 is 4294967294 in the TypeScript, whose arrays are unsigned. */
    @Test
    void geo() {
        checkBytes(() -> NocturneGeo.parseNocturneGeo(geoFile(), "GEO"), """
            {"ok":{"version":4,"grid":[1,1,1],"worldMin":[0,0,0],"worldMax":[10,10,10],"cellSize":[10,10,10],"cells":[{"min":[0,0,0],
            "max":[10,10,10],"vertices":[1.5,2,3],"triangles":{"indices":[0,1,-2],"normals":[0,1,0],"planeDistances":[5],
            "dominantAxes":[2],"groundTypes":[9]},"voxels":[0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,
            0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,255]}]}}""");
        checkBytes(() -> NocturneGeo.parseNocturneGeo(Arrays.copyOf(geoFile(), 101), "GEO"), """
            {"error":"Error","message":"GEO: truncated GEO at byte 100."}""");
        checkBytes(() -> NocturneGeo.parseNocturneGeo(Arrays.copyOf(geoFile(), 192), "GEO"), """
            {"error":"Error","message":"GEO: truncated GEO at byte 129."}""");
        checkBytes(() -> NocturneGeo.parseNocturneGeo(Arrays.copyOf(geoFile(), 195), "GEO"), """
            {"error":"Error","message":"GEO: 2 trailing GEO bytes."}""");
        byte[] grid = geoFile();
        grid[7] = (byte) 0x80;
        assertEquals("GEO: invalid GEO grid -2147483647x1x1.", Cases.attempt(() -> NocturneGeo.parseNocturneGeo(grid, "GEO")).get("message"));
    }

    @Test
    void fog() {
        byte[] file = new byte[4101];
        file[0] = 9;
        System.arraycopy(Windows1252.encode("EFD\1\2"), 0, file, 4096, 5);
        NocturneFog fog = NocturneFog.parseNocturneFog(file, "FOG");
        assertEquals(4096, fog.density().length);
        assertEquals("EFD", fog.encoding());
        assertArrayEquals(new byte[] {1, 2}, fog.payload());
        file[4096] = 'e';
        assertEquals("raw", NocturneFog.parseNocturneFog(file, "FOG").encoding());
        assertEquals(5, NocturneFog.parseNocturneFog(file, "FOG").payload().length);
        assertNull(NocturneFog.parseNocturneFog(new byte[4096], "FOG").encoding());
        checkBytes(() -> NocturneFog.parseNocturneFog(new byte[4095], "FOG"), """
            {"error":"Error","message":"FOG: FOG is smaller than its 16x16x16 density grid."}""");
    }

    @Test
    void thm() {
        byte[] file = new byte[320 * 240 * 4 * 10];
        System.arraycopy(new byte[] {10, 20, (byte) 200, 0}, 0, file, 0, 4);
        NocturneThm thm = NocturneThm.parseNocturneThm(file, "THM");
        assertEquals(10, thm.thumbnails().size());
        assertArrayEquals(new byte[] {10, 20, (byte) 200, (byte) 255, 0, 0, 0, (byte) 255}, Arrays.copyOf(thm.thumbnails().get(0).rgba(), 8));
        assertFalse(thm.thumbnails().get(0).empty());
        assertTrue(thm.thumbnails().get(1).empty());
        file[320 * 240 * 4 + 3] = 1;
        checkBytes(() -> NocturneThm.parseNocturneThm(file, "THM"), """
            {"error":"Error","message":"THM: THM slot 1 has a nonzero RGBX padding byte."}""");
        checkBytes(() -> NocturneThm.parseNocturneThm(new byte[3], "THM"), """
            {"error":"Error","message":"THM: THM is 3 bytes, expected 3072000."}""");
    }

    @Test
    void zth() {
        byte[] file = new byte[NocturneZth.NOCTURNE_ZTH_MAP_BYTES * 2];
        System.arraycopy(new byte[] {0x56, 0x34, (byte) 0xF2, 0}, 0, file, NocturneZth.NOCTURNE_ZTH_MAP_BYTES + 4, 4);
        NocturneZth zth = NocturneZth.parseNocturneZth(file, "ZTH");
        assertEquals(2, zth.depthMaps().size());
        assertEquals(0xF23456, zth.depthMaps().get(1)[1]);
        file[NocturneZth.NOCTURNE_ZTH_MAP_BYTES + 7] = (byte) 0x80;
        checkBytes(() -> NocturneZth.parseNocturneZth(file, "ZTH"), """
            {"error":"Error","message":"ZTH: ZTH map 1 has a value wider than 24 bits."}""");
        checkBytes(() -> NocturneZth.parseNocturneZth(new byte[0], "ZTH"), """
            {"error":"Error","message":"ZTH: ZTH length 0 is not a whole 64x48 depth map."}""");
    }
}

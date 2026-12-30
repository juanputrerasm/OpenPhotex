package openphotex.nocturne;

import java.util.ArrayList;
import java.util.List;
import openphotex.OpenPhotexException;
import openphotex.internal.Bytes;

/**
 * Nocturne's collision geometry ({@code .GEO}): triangles in a grid of cells. Ports {@code src/nocturne/geo.ts}.
 *
 * @param grid cells along each axis
 * @param cells {@code grid[0] * grid[1] * grid[2]} of them, in file order
 */
public record NocturneGeo(int version, int[] grid, float[] worldMin, float[] worldMax, float[] cellSize, List<GeoCell> cells) {
    /**
     * A cell's triangles, side by side.
     *
     * @param indices three a triangle, unsigned, as {@code dominantAxes}
     * @param normals three values a triangle
     */
    public record GeoTriangles(int[] indices, float[] normals, float[] planeDistances, int[] dominantAxes, byte[] groundTypes) {}

    /**
     * @param vertices three values a vertex
     * @param voxels 64 bytes, or none in a cell without triangles
     */
    public record GeoCell(float[] min, float[] max, float[] vertices, GeoTriangles triangles, byte[] voxels) {}

    private static final int MAX_COUNT = 10_000_000;

    private static final class Reader {
        final byte[] bytes;
        final String name;
        int offset;

        Reader(byte[] bytes, String name) {
            this.bytes = bytes;
            this.name = name;
        }

        OpenPhotexException error(String message) {
            return OpenPhotexException.error(name + ": " + message);
        }

        int take(int size) {
            if (offset + (long) size > bytes.length) throw error("truncated GEO at byte " + offset + ".");
            offset += size;
            return offset - size;
        }

        /** Fail now, as reading them one by one would, when {@code count} words are not there. */
        void needWords(long count) {
            int left = (bytes.length - offset) / 4;
            if (count > left) throw error("truncated GEO at byte " + (offset + left * 4) + ".");
        }

        int i32() {
            return Bytes.i32(bytes, take(4));
        }

        float f32() {
            return Bytes.f32(bytes, take(4));
        }

        float[] vec() {
            return new float[] {f32(), f32(), f32()};
        }

        byte[] copy(int size) {
            int at = take(size);
            return Bytes.slice(bytes, at, at + size);
        }
    }

    /** @param name for the error messages */
    public static NocturneGeo parseNocturneGeo(byte[] bytes, String name) {
        Reader r = new Reader(bytes, name);
        int version = r.i32();
        if (version != 4) throw r.error("unsupported GEO version " + version + ".");
        int[] grid = {r.i32(), r.i32(), r.i32()};
        double cellCount = (double) grid[0] * grid[1] * grid[2];
        if (grid[0] <= 0 || grid[1] <= 0 || grid[2] <= 0 || cellCount > MAX_COUNT) {
            throw r.error("invalid GEO grid " + grid[0] + "x" + grid[1] + "x" + grid[2] + ".");
        }
        float[] worldMin = r.vec();
        float[] worldMax = r.vec();
        float[] cellSize = r.vec();
        List<GeoCell> cells = new ArrayList<>();
        for (int i = 0; i < cellCount; i++) cells.add(cell(r, i));
        if (r.offset != bytes.length) throw r.error(bytes.length - r.offset + " trailing GEO bytes.");
        return new NocturneGeo(version, grid, worldMin, worldMax, cellSize, cells);
    }

    private static GeoCell cell(Reader r, int index) {
        float[] min = r.vec();
        float[] max = r.vec();
        int vertexCount = r.i32();
        int count = r.i32();
        if (vertexCount < 0 || count < 0 || vertexCount > MAX_COUNT || count > MAX_COUNT) throw r.error("invalid cell " + index + " counts.");
        r.needWords(vertexCount * 3L + count * 8L);
        float[] vertices = new float[vertexCount * 3];
        for (int i = 0; i < vertices.length; i++) vertices[i] = r.f32();
        int[] indices = new int[count * 3];
        float[] normals = new float[count * 3];
        float[] planeDistances = new float[count];
        int[] dominantAxes = new int[count];
        for (int i = 0; i < count; i++) {
            for (int k = 0; k < 3; k++) indices[i * 3 + k] = r.i32();
            for (int k = 0; k < 3; k++) normals[i * 3 + k] = r.f32();
            planeDistances[i] = r.f32();
            dominantAxes[i] = r.i32();
        }
        byte[] groundTypes = r.copy(count);
        byte[] voxels = r.copy(count > 0 ? 64 : 0);
        return new GeoCell(min, max, vertices, new GeoTriangles(indices, normals, planeDistances, dominantAxes, groundTypes), voxels);
    }
}

package openphotex.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import openphotex.internal.Js;

/**
 * A .BIN model as a collision triangle soup, as Community Patch 4 builds it: every facet fanned (v0, vi, vi+1), in
 * feet, in the game frame (x right, y up, z forward) about the model's own origin. Ports {@code src/model/coll-soup.ts}.
 *
 * @param positions nine numbers per triangle: three corners
 * @param textureIndex the texture of each triangle's face, as an index into {@code textures}; -1 for none
 * @param textures upper case
 * @param skipped faces with fewer than three corners or an index past the vertex list
 */
public record CollSoup(float[] positions, short[] textureIndex, List<String> textures, int skipped) {

    /** The soup of a parsed model, or null when it has no geometry or no magnify. */
    public static CollSoup binCollisionSoup(BinModel model) {
        if (model.kind() != BinModel.Kind.MRGL || !model.vertexListValid()) return null;
        List<Integer> later = model.magnifyRecords();
        Integer magnify = later.isEmpty() ? model.magnify() : later.get(later.size() - 1);
        if (magnify == null || magnify == 0) return null;
        double scale = 65536 / (magnify * 128.0);
        int[] w = model.vertices();
        int count = w.length / 3;
        int triangles = model.faces().stream().mapToInt(f -> Math.max(0, f.vertexIndices().length - 2)).sum();
        float[] positions = new float[triangles * 9];
        short[] textureIndex = new short[triangles];
        List<String> textures = new ArrayList<>();
        int skipped = 0;
        int at = 0;
        int triangle = 0;
        for (BinModel.Face face : model.faces()) {
            int[] idx = face.vertexIndices();
            if (idx.length < 3 || Arrays.stream(idx).anyMatch(n -> n < 0 || n >= count)) {
                skipped++;
                continue;
            }
            String name = Js.upper(face.textureName());
            int texture = name.isEmpty() ? -1 : textures.indexOf(name);
            if (texture < 0 && !name.isEmpty()) {
                texture = textures.size();
                textures.add(name);
            }
            for (int k = 1; k < idx.length - 1; k++) {
                for (int n : new int[] {idx[0], idx[k], idx[k + 1]}) {
                    for (int axis = 0; axis < 3; axis++) positions[at++] = (float) ((w[n * 3 + axis] >> 1) * scale);
                }
                textureIndex[triangle++] = (short) texture;
            }
        }
        return new CollSoup(Arrays.copyOf(positions, at), Arrays.copyOf(textureIndex, triangle), List.copyOf(textures), skipped);
    }

    /** The soup of a .BIN's bytes. */
    public static CollSoup binBytesCollisionSoup(byte[] bytes) {
        return binCollisionSoup(BinParser.parseBin(bytes));
    }
}

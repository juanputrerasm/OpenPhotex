package openphotex.model;

import java.util.List;

/**
 * A .BIN model as the file states it. Scaling, axes, triangulation and shading are the consumer's; see {@code docs/BIN.md}.
 *
 * @param signature the first word, which identifies the kind; null for a file too short to have one
 * @param magnify the leading MRGL_MAGNIFY power (mrgl) or the header's fourth word (animated), as stored
 * @param magnifyRecords any later MRGL_MAGNIFY records' powers, in order
 * @param vertexListValid whether the vertex count was readable and in range; without it no faces are read
 * @param vertices raw vertex words, three per vertex in file order. The engine shifts each right by one:
 *     {@code (w0 >> 1, w1 >> 1, w2 >> 1)} are (x, z, y) with z up
 * @param frameNames ANIMATED_BIN: the frame models, as written (up to 16 bytes each)
 * @param frameSeconds ANIMATED_BIN: how long one frame lasts, or null
 * @param incomplete whether the walk stopped before MRGL_EOL; {@code stopReason} says why
 */
public record BinModel(
        Kind kind, Integer signature, Integer magnify, List<Integer> magnifyRecords, boolean vertexListValid, int[] vertices,
        List<Face> faces, List<Material> materials, List<Material2> materials2, List<String> frameNames, Double frameSeconds,
        boolean incomplete, String stopReason, List<String> warnings) {

    /** What a .BIN holds. */
    public enum Kind {
        MRGL("mrgl"),
        /** A keyframe control file naming the frame models; no geometry of its own. */
        ANIMATED("animated"),
        /** A LightWave object, which the engine never draws. */
        LWO("lwo"),
        UNKNOWN("unknown");

        private final String text;

        Kind(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /**
     * MRGL_MATERIAL ({@code BinMaterial}); all but the flags and the foliage word are 16.16 in the file.
     *
     * @param id 1-based, in the order the model declares its materials
     * @param flags {@link Mrgl.Mat} bits, unsigned
     * @param tint three channels
     * @param alphaRef low 16 bits of the foliage word
     * @param translucency high 16 bits of the foliage word
     */
    public record Material(
            int id, long flags, double reflectivity, double fresnelBias, double fresnelStrength, double baseAlpha,
            double specPower, double emissive, double[] tint, int alphaRef, int translucency) {}

    /**
     * MRGL_MATERIAL2 ({@code BinMaterial2}).
     *
     * @param normalStrength as stored; meaningful only with {@link Mrgl.Mat2#NORMALMAP}
     * @param reserved five words
     */
    public record Material2(long flags2, double normalStrength, int[] reserved) {}

    /**
     * One facet, with the state in force when it was read ({@code BinFace}).
     *
     * @param offset byte offset of the facet record's opcode
     * @param mapped whether the record carries per-corner texture coordinates
     * @param textureName the current texture as written, "" for none
     * @param textureOpcode the record that set it: TEXTURE, TEXTURE64 or TEXTURECYCLE; null for none
     * @param textureFrames MRGL_TEXTURECYCLE: every frame's texture in order; null without a cycle of two or more
     * @param textureFrameSeconds how long each frame is shown; null without a cycle or when not above 0
     * @param opacity MRGL_OPACITY in force, 0 to under 1, on a ZXFACETTMAP; null when opaque
     * @param solidColor the current MRGL_COLOR, 0xRRGGBB
     * @param material index into {@code materials} (MATFACET only), or null
     * @param material2 index into {@code materials2} (MATFACET only), or null
     * @param storedNormal the header's normal, raw
     * @param magic the header's fourth word, raw
     * @param vertexIndices zero-based
     * @param u raw 16.16 texels, over {@link BinParser#BIN_UV_SCALE}, unbounded (the texture wraps); zeros when unmapped
     * @param oneBased whether the file stored the indices one-based (and they were corrected)
     */
    public record Face(
            int opcode, int offset, boolean mapped, String textureName, Integer textureOpcode, List<String> textureFrames,
            Double textureFrameSeconds, Double opacity, int solidColor, Integer material, Integer material2, int[] storedNormal,
            int magic, int[] vertexIndices, int[] u, int[] v, boolean oneBased) {}
}

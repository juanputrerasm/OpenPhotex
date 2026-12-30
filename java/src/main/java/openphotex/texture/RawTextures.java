package openphotex.texture;

import static openphotex.texture.ActPalettes.ACT_PALETTE_SIZE;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import openphotex.OpenPhotexException;

/**
 * Indexed .RAW textures (one palette index per texel, no header, square) and 4x4 Evolution's .OPA opacity planes. Ports
 * {@code src/texture/raw.ts}. Which palette a texture takes is the caller's decision: see {@link PaletteRank}.
 */
public final class RawTextures {
    private RawTextures() {}

    /** {@link #rawTextureSide(long, RawTextureFamily)} for the classic games. */
    public static int rawTextureSide(long byteLength) {
        return rawTextureSide(byteLength, RawTextureFamily.CLASSIC);
    }

    /** Side of a square 8-bit .RAW texture with this many bytes, or 0 when the family's games do not accept the size. */
    public static int rawTextureSide(long byteLength, RawTextureFamily family) {
        for (int side = family.minSide; side <= family.maxSide; side <<= 1) {
            if (byteLength == (long) side * side) return side;
        }
        return 0;
    }

    /** {@link #decodeRawTexture(byte[], byte[], RawTextureFamily, boolean)} for the classic games, without cutout. */
    public static RgbaImage decodeRawTexture(byte[] raw, byte[] palette) {
        return decodeRawTexture(raw, palette, RawTextureFamily.CLASSIC, false);
    }

    /**
     * Decode an indexed .RAW through an 8-bit RGB palette, as {@link ActPalettes#decodeActPalette} returns.
     *
     * @param cutout make texels of a black palette colour transparent: only for glass, trees, fences and grilles
     * @throws OpenPhotexException ({@code RangeError}) when the byte count is not a texture size of the family, or the
     *     palette is shorter than 768 bytes
     */
    public static RgbaImage decodeRawTexture(byte[] raw, byte[] palette, RawTextureFamily family, boolean cutout) {
        int side = rawTextureSide(raw.length, family);
        if (side == 0) throw OpenPhotexException.range(raw.length + " bytes is not a " + family + " .RAW texture size.");
        return decodeIndexedImage(raw, palette, side, side, cutout);
    }

    /** {@link #decodeIndexedImage(byte[], byte[], int, int, boolean)} without cutout. */
    public static RgbaImage decodeIndexedImage(byte[] indices, byte[] palette, int width, int height) {
        return decodeIndexedImage(indices, palette, width, height, false);
    }

    /**
     * Map palette indices to RGBA at any size. Texels beyond the end of {@code indices} are transparent black; indices
     * beyond {@code width * height} are ignored.
     *
     * @throws OpenPhotexException ({@code RangeError}) for a non-positive size or a palette shorter than 768 bytes
     */
    public static RgbaImage decodeIndexedImage(byte[] indices, byte[] palette, int width, int height, boolean cutout) {
        if (width < 1 || height < 1) throw OpenPhotexException.range("Invalid image size " + width + "x" + height + ".");
        if (palette.length < ACT_PALETTE_SIZE) {
            throw OpenPhotexException.range("A palette needs " + ACT_PALETTE_SIZE + " bytes, not " + palette.length + ".");
        }
        byte[] rgba = new byte[rgbaLength(width, height)];
        // The cutout key is black as a 16-bit texture holds it (five bits a channel): every channel below 8. A cut texel
        // is black, not the colour under it, because filtering bleeds it into its neighbours.
        int[] colours = new int[256];
        for (int i = 0; i < 256; i++) {
            int r = palette[i * 3] & 0xFF;
            int g = palette[i * 3 + 1] & 0xFF;
            int b = palette[i * 3 + 2] & 0xFF;
            colours[i] = cutout && (r | g | b) < 8 ? 0 : 0xFF000000 | b << 16 | g << 8 | r;
        }
        IntBuffer out = ByteBuffer.wrap(rgba).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        int texels = Math.min(indices.length, width * height);
        for (int i = 0; i < texels; i++) out.put(i, colours[indices[i] & 0xFF]);
        return new RgbaImage(width, height, rgba, cutout || texels < width * height);
    }

    /** {@code width * height * 4}, or a RangeError when no array can be that long. */
    static int rgbaLength(long width, long height) {
        double length = (double) width * height * 4;
        if (length < 0 || length > Integer.MAX_VALUE - 8) throw OpenPhotexException.range("Invalid typed array length: " + length);
        return (int) length;
    }

    /**
     * Put an .OPA opacity plane (one byte per texel) into an image's alpha channel, in place. Returns the image with
     * {@code hasAlpha} set, or {@code image} itself, untouched, when the plane is null or not one byte per texel.
     */
    public static RgbaImage applyOpacityPlane(RgbaImage image, byte[] opacity) {
        return putAlpha(image.rgba(), image.width(), image.height(), opacity)
                ? new RgbaImage(image.width(), image.height(), image.rgba(), true) : image;
    }

    /** {@link #applyOpacityPlane(RgbaImage, byte[])} for a TIFF. */
    public static TiffImage applyOpacityPlane(TiffImage image, byte[] opacity) {
        return putAlpha(image.rgba(), image.width(), image.height(), opacity)
                ? new TiffImage(image.width(), image.height(), image.rgba(), true, image.kind()) : image;
    }

    private static boolean putAlpha(byte[] rgba, int width, int height, byte[] opacity) {
        if (opacity == null || opacity.length != (long) width * height) return false;
        for (int i = 0; i < opacity.length; i++) rgba[i * 4 + 3] = opacity[i];
        return true;
    }
}

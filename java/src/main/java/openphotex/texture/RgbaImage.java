package openphotex.texture;

/**
 * A decoded texture.
 *
 * @param rgba {@code width * height} RGBA texels, row by row
 * @param hasAlpha whether any texel may be less than fully opaque
 */
public record RgbaImage(int width, int height, byte[] rgba, boolean hasAlpha) {}

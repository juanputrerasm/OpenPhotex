package openphotex.texture;

/**
 * A decoded TIFF.
 *
 * @param rgba {@code width * height} RGBA texels, row by row
 * @param hasAlpha whether any texel may be less than fully opaque
 * @param kind palette images are diffuse art; RGB ones are 4x4 Evolution 2's {@code _BUMP} normal maps
 */
public record TiffImage(int width, int height, byte[] rgba, boolean hasAlpha, Kind kind) {

    /** The two TIFF forms. {@code toString} gives the TypeScript spelling. */
    public enum Kind {
        PALETTE("palette"),
        RGB("rgb");

        private final String text;

        Kind(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** The same pixels (not copied) without the kind. */
    public RgbaImage image() {
        return new RgbaImage(width, height, rgba, hasAlpha);
    }
}

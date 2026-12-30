package openphotex.texture;

/** The stock palettes the library carries. {@code toString} gives the TypeScript spelling. */
public enum BundledPaletteId {
    /** MTM1's {@code ART/METALCR2.ACT}; MTM2 uses the same. */
    METALCR2_MTM1("metalcr2Mtm1"),
    /** CART Precision Racing's {@code ART/METALCR2.ACT}. */
    METALCR2_CPR("metalcr2Cpr"),
    /** Hellbender's {@code VGA.ACT}. */
    VGA_HB("vgaHB"),
    /** Terminal Velocity's and Fury3's {@code VGA.ACT}. */
    VGA_TV("vgaTV");

    private final String text;

    BundledPaletteId(String text) {
        this.text = text;
    }

    @Override
    public String toString() {
        return text;
    }
}

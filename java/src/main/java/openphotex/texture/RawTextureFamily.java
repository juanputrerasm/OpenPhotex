package openphotex.texture;

/** Which games' .RAW size rules apply. {@code toString} gives the TypeScript spelling. */
public enum RawTextureFamily {
    /** MTM 1 and 2, CART Precision Racing, Terminal Velocity, Fury3, Hellbender: power-of-two sides from 32 to 1024. */
    CLASSIC("classic", 32, 1024),
    /** 4x4 Evolution 1 and 2: power-of-two sides from 8 to 2048. */
    EVO("evo", 8, 2048);

    private final String text;
    final int minSide;
    final int maxSide;

    RawTextureFamily(String text, int minSide, int maxSide) {
        this.text = text;
        this.minSide = minSide;
        this.maxSide = maxSide;
    }

    @Override
    public String toString() {
        return text;
    }
}

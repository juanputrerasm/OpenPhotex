package openphotex.pod;

/** The POD container generations. {@code toString} gives the name the TypeScript library and the CLI use. */
public enum PodFormat {
    /** The original archive (MTM 1 and 2, CART Precision Racing, Terminal Velocity, Fury3, Hellbender). No signature. */
    POD1("pod1"),
    /** 4x4 Evolution 1 and 2: {@code "POD2"} signature and a separate name table. */
    POD2("pod2"),
    /** Fly!: {@code "dtxe"} signature. */
    EPD("epd");

    private final String text;

    PodFormat(String text) {
        this.text = text;
    }

    @Override
    public String toString() {
        return text;
    }
}

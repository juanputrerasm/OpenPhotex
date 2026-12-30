package openphotex.model;

/**
 * MRGL record opcodes, from the engine's 3D.H by way of Traxx. They are decimal in the engine. {@code MRGL} of
 * {@code src/model/bin.ts}.
 */
public final class Mrgl {
    private Mrgl() {}

    public static final int EOL = 0;
    public static final int ORGIN = 1;
    public static final int VLIST = 2;
    public static final int ILIST = 3;
    public static final int TLIST = 4;
    public static final int FACET = 5;
    public static final int GFACET = 6;
    public static final int TFACET = 7;
    public static final int GTFACET = 8;
    public static final int ICALL = 9;
    public static final int COLOR = 10;
    public static final int SCALL = 11;
    public static final int ORDER = 12;
    public static final int TEXTURE = 13;
    public static final int FACETTMAP = 14;
    public static final int TTFACET = 15;
    public static final int TCALL = 16;
    public static final int FACETTTMAP = 17;
    public static final int JUMP = 18;
    public static final int MAGNIFY = 20;
    public static final int PTFACET = 21;
    public static final int OUTLINE = 22;
    public static final int ZBUFFERPOLY = 23;
    public static final int ZFACETTMAP = 24;
    public static final int ZFACET = 25;
    public static final int ZTFACET = 26;
    public static final int ZGFACET = 27;
    public static final int TEXTURECYCLE = 29;
    public static final int FFACETTMAP = 30;
    public static final int CLIST = 31;
    public static final int KEYFRAME = 32;
    public static final int XTFACET = 33;
    public static final int ZPFACETTMAP = 34;
    public static final int ZGFACETTMAP = 41;
    public static final int UZFACETTTMAP = 51;
    public static final int UZFACETTMAP = 52;
    public static final int ZXFACETTMAP = 56;
    public static final int OPACITY = 61;
    public static final int TEXTURE64 = 62;
    public static final int MATERIAL = 63;
    public static final int MATFACET = 64;
    public static final int KEYFRAME64 = 65;
    public static final int MATERIAL2 = 66;
    public static final int NORMALMAP = 67;

    /** MRGL_MATERIAL flag bits ({@code MRGLMAT}). */
    public static final class Mat {
        private Mat() {}

        public static final int LIT = 0x0001;
        public static final int BLEND = 0x0004;
        public static final int ALPHATEST = 0x0008;
        public static final int ADDITIVE = 0x0010;
        public static final int TWOSIDED = 0x0080;
        public static final int NOZWRITE = 0x0100;
        public static final int EMISSIVE = 0x0200;
        public static final int TINT = 0x0400;
        public static final int ALPHAREF = 0x0800;
        public static final int TEXSOLID = 0x2000;
    }

    /** MRGL_MATERIAL2 flag bits ({@code MRGLMAT2}). */
    public static final class Mat2 {
        private Mat2() {}

        public static final int NORMALMAP = 0x0001;
    }
}

package openphotex.texture;

import static openphotex.testing.Cases.map;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.mtm.LevelPalette;
import openphotex.pod.PodArchive;
import openphotex.pod.PodEntry;
import openphotex.pod.PodLookup;
import openphotex.pod.PodParser;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.texture.PaletteRank.PaletteCandidateOptions;
import openphotex.texture.PaletteRank.PaletteTextureKind;
import org.junit.jupiter.api.Test;

/** The {@code texture} fixtures (scripts/rust-fixtures/texture.mjs). */
class TextureFixturesTest {
    private record Pod(String path, byte[] bytes, PodArchive archive) {}

    private Pod pod;

    /** The archive of a game fixture. The harness goes archive by archive, so keeping the last one is enough. */
    private synchronized Pod pod(Fixture f) {
        String path = (String) f.json().get("pod");
        if (pod == null || !pod.path.equals(path)) {
            byte[] bytes = Fixtures.bytes(Fixtures.games().resolve(path));
            pod = new Pod(path, bytes, PodParser.parsePod(bytes));
        }
        return pod;
    }

    private byte[] entry(Fixture f, Object index) {
        Pod p = pod(f);
        return PodLookup.readPodEntry(p.bytes, p.archive.entries().get((int) Fixtures.number(index)));
    }

    /** {@code { entry: index }} or {@code { bundled: id }}. */
    private byte[] palette(Fixture f) {
        Map<?, ?> spec = (Map<?, ?>) f.option("palette");
        if (spec.get("entry") != null) return ActPalettes.decodeActPalette(entry(f, spec.get("entry")));
        for (BundledPaletteId id : BundledPaletteId.values()) {
            if (id.toString().equals(spec.get("bundled"))) return ActPalettes.decodeActPalette(BundledPalettes.bundledPalette(id));
        }
        throw new IllegalStateException(spec.toString());
    }

    private static RawTextureFamily family(Fixture f) {
        return "evo".equals(f.text("family")) ? RawTextureFamily.EVO : RawTextureFamily.CLASSIC;
    }

    private static byte[] keyedPalette(int length) {
        byte[] p = new byte[768];
        for (int i = 0; i < p.length; i++) p[i] = (byte) (i * 5 + 3);
        System.arraycopy(new byte[] {0, 0, 0, 7, 7, 7, 8, 0, 0}, 0, p, 0, 9);
        return Arrays.copyOf(p, length);
    }

    private static byte[] syntheticPalette(Fixture f) {
        return keyedPalette("short".equals(f.text("palette")) ? 767 : 768);
    }

    private static Object act(Fixture f) {
        return map("palette", ActPalettes.decodeActPalette(f.bytes()), "depth", ActPalettes.actPaletteDepth(f.bytes()));
    }

    private static Object sky(Fixture f) {
        byte[] gradient = Sky.skyGradient(f.bytes());
        return map("gradient", gradient, "horizon", gradient == null ? null : Sky.skyHorizon(gradient));
    }

    private static Object tiff(Fixture f) {
        TiffImage image = null;
        String error = null;
        try {
            image = Tiff.decodeTiff(f.bytes(), f.text("name"));
        } catch (OpenPhotexException e) {
            error = e.code().equals("RangeError") ? e.code() : e.getMessage();
        }
        return map("isTiff", Tiff.isTiff(f.bytes()), "image", image, "error", error);
    }

    private static int[] flat(Map<Integer, Integer> histogram) {
        return histogram.entrySet().stream().flatMapToInt(e -> java.util.stream.IntStream.of(e.getKey(), e.getValue())).toArray();
    }

    private static LinkedHashMap<Integer, Integer> sample(byte[] rgba, int budget) {
        return TextureEncoder.sampleForPalette(new LinkedHashMap<>(), rgba, budget);
    }

    private static Object encodeAll(byte[] rgba, int width, int height, byte[] palette, boolean fog) {
        LinkedHashMap<Integer, Integer> histogram = TextureEncoder.sampleForPalette(new LinkedHashMap<>(), rgba);
        byte[] level = LevelPalette.mtm2LevelPalette(histogram);
        return map("histogram", flat(histogram),
                "cut", TextureEncoder.medianCutPalette(histogram, 219),
                "encoded", TextureEncoder.encodeRawTexture(rgba, width, height),
                "quantized", TextureEncoder.quantizeToPalette(rgba, width, height, palette),
                "level", level,
                "fog", fog ? LevelPalette.buildFogMap(level) : null);
    }

    private static Object encode(Fixture f) {
        byte[] rgba = f.bytes() == null ? new byte[0] : f.bytes();
        String only = f.text("only") == null ? "all" : f.text("only");
        return switch (only) {
            case "all" -> encodeAll(rgba, f.integer("width"), f.integer("height"), keyedPalette(768), f.flag("fog"));
            case "encode" -> TextureEncoder.encodeRawTexture(rgba, f.integer("width"), f.integer("height"));
            case "quantize" -> TextureEncoder.quantizeToPalette(rgba, f.integer("width"), f.integer("height"), keyedPalette(f.integer("act")));
            case "sample" -> flat(sample(rgba, f.integer("budget")));
            case "cut" -> TextureEncoder.medianCutPalette(sample(rgba, 4096), f.integer("count"));
            default -> throw new IllegalStateException(only);
        };
    }

    private static Object synthetic(Fixture f) {
        return switch (f.text("op")) {
            case "indexed" -> RawTextures.decodeIndexedImage(
                    f.bytes(), syntheticPalette(f), f.integer("width"), f.integer("height"), f.flag("cutout"));
            case "raw" -> RawTextures.decodeRawTexture(f.bytes(), syntheticPalette(f), family(f), f.flag("cutout"));
            case "sides" -> f.list("sizes").stream().map(v -> {
                int n = (int) Fixtures.number(v);
                return new int[] {n, RawTextures.rawTextureSide(n), RawTextures.rawTextureSide(n, RawTextureFamily.EVO)};
            }).toList();
            case "opacity" -> {
                byte[] indices = new byte[16];
                for (int i = 0; i < 16; i++) indices[i] = (byte) (i * 13);
                yield RawTextures.applyOpacityPlane(RawTextures.decodeIndexedImage(indices, keyedPalette(768), 4, 4), f.bytes());
            }
            case "tiff" -> tiff(f);
            case "sky" -> sky(f);
            case "horizon" -> Sky.skyHorizon(f.bytes());
            case "bundled" -> {
                Map<String, Object> palettes = new LinkedHashMap<>();
                for (BundledPaletteId id : BundledPalettes.BUNDLED_PALETTE_IDS) palettes.put(id.toString(), BundledPalettes.bundledPalette(id));
                yield map("ids", BundledPalettes.BUNDLED_PALETTE_IDS, "palettes", palettes,
                        "byOrigin", PaletteRank.BUNDLED_PALETTE_BY_ORIGIN, "siblingDirs", PaletteRank.TEXTURE_SIBLING_DIRS);
            }
            case "stem" -> PaletteRank.textureStem(f.text("name"));
            case "encode" -> encode(f);
            case "cap" -> {
                byte[] rgba = new byte[f.integer("n") * 4];
                for (int i = 0; i < f.integer("n"); i++) {
                    for (int c = 0; c < 3; c++) rgba[i * 4 + c] = (byte) (i >> 16 - 8 * c);
                    rgba[i * 4 + 3] = -1;
                }
                Map<Integer, Integer> histogram = sample(rgba, f.integer("n"));
                yield map("size", histogram.size(), "histogram", flat(histogram));
            }
            case "level" -> {
                byte[] level = LevelPalette.mtm2LevelPalette(f.bytes() == null ? null : sample(f.bytes(), 4096));
                yield map("level", level, "fog", LevelPalette.buildFogMap(level));
            }
            case "fog" -> map("level", null, "fog", LevelPalette.buildFogMap(f.bytes()));
            case "constants" -> new int[] {
                LevelPalette.MTM2_PALETTE_WHITE_INDEX, LevelPalette.MTM2_PALETTE_FIRST_AUTHORED, LevelPalette.MTM2_PALETTE_AUTHORED_COUNT,
                Sky.SKY_PALETTE_FIRST_SLOT, Sky.SKY_ACT_FIRST_COLOUR, Sky.SKY_GRADIENT_COLOURS};
            default -> throw new IllegalStateException(f.text("op"));
        };
    }

    @Test
    void syntheticActs() {
        Cases.synthetic("texture", kind -> kind.startsWith("act-"), TextureFixturesTest::act);
    }

    @Test
    void syntheticCases() {
        Cases.synthetic("texture", kind -> !kind.startsWith("act-"), TextureFixturesTest::synthetic);
    }

    @Test
    void acts() {
        Fixtures.games("act", TextureFixturesTest::act);
    }

    @Test
    void raws() {
        Fixtures.games("raw", f -> map("classic", RawTextures.rawTextureSide(f.bytes().length),
                "evo", RawTextures.rawTextureSide(f.bytes().length, RawTextureFamily.EVO),
                "image", RawTextures.decodeRawTexture(f.bytes(), palette(f), family(f), f.flag("cutout"))));
    }

    @Test
    void encoder() {
        byte[] metal = ActPalettes.decodeActPalette(BundledPalettes.bundledPalette(BundledPaletteId.METALCR2_MTM1));
        Fixtures.games("encode", f -> {
            boolean raw = f.text("source").equals("raw");
            byte[] palette = raw ? palette(f) : metal;
            RgbaImage image = raw ? RawTextures.decodeRawTexture(f.bytes(), palette, family(f), f.flag("cutout"))
                    : Tiff.decodeTiff(f.bytes(), f.text("name")).image();
            return encodeAll(image.rgba(), image.width(), image.height(), palette, f.flag("fog"));
        });
    }

    @Test
    void tiffs() {
        Fixtures.games("tiff", TextureFixturesTest::tiff);
    }

    @Test
    void opacityPlanes() {
        Fixtures.games("opa", f -> {
            byte[] texture = entry(f, f.option("texture"));
            if (f.text("form").equals("tif")) return RawTextures.applyOpacityPlane(Tiff.decodeTiff(texture, f.text("name")), f.bytes());
            return RawTextures.applyOpacityPlane(RawTextures.decodeRawTexture(texture, palette(f), RawTextureFamily.EVO, false), f.bytes());
        });
    }

    @Test
    void skies() {
        Fixtures.games("sky", TextureFixturesTest::sky);
    }

    @Test
    void levelActs() {
        Fixtures.games("level-act", f -> map("fog", LevelPalette.buildFogMap(f.bytes())));
    }

    private static Integer index(PodEntry entry) {
        return entry == null ? null : entry.index();
    }

    @Test
    void paletteCandidates() {
        Fixtures.games("palette-candidates", f -> {
            PodArchive archive = pod(f).archive;
            String name = f.text("name");
            PodEntry entry = f.flag("useEntry") ? archive.entries().get((int) Fixtures.number(f.json().get("index"))) : null;
            Map<?, ?> o = (Map<?, ?>) f.option("opts");
            PaletteTextureKind kind = o.get("kind") == null ? null : "terrain".equals(o.get("kind")) ? PaletteTextureKind.TERRAIN : PaletteTextureKind.MODEL;
            PaletteCandidateOptions options = new PaletteCandidateOptions(
                    (String) o.get("origin"), (Boolean) o.get("automatic"), kind, Boolean.TRUE.equals(o.get("trackPalette")));
            List<Object> candidates = PaletteRank.paletteCandidates(archive, name, entry, options).stream()
                    .map(c -> (Object) map("source", c.source(), "name", c.name(), "entry", index(c.entry()), "bundled", c.bundled())).toList();
            return map("stem", PaletteRank.textureStem(name),
                    "rawSibling", index(PaletteRank.findTextureSibling(archive, name, ".RAW")),
                    "actSibling", index(PaletteRank.findTextureSibling(archive, name, ".ACT")),
                    "candidates", candidates);
        });
    }
}

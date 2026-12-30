package openphotex.texture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.IntStream;
import openphotex.OpenPhotexException;
import openphotex.testing.Cases;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** Inflate, the PNG reader and the PNG writer: the {@code level} fixtures, and hashes of what the TypeScript writes. */
class PngTest {
    @Test
    void inflate() {
        Cases.area("level", "inflate", f -> Inflate.inflateZlib(f.bytes()));
        Cases.area("level", "inflate-raw", f -> Inflate.inflateRaw(f.bytes(), f.integer("start")));
    }

    @Test
    void png() {
        Cases.area("level", "png", f -> Png.decodePngSamples(f.bytes()));
    }

    @Test
    void gamePngs() {
        Fixtures.games("png", Cases.sameMessage(f -> Png.decodePngSamples(f.bytes())));
    }

    /** Length and SHA-256 of dist/'s output for the same input. */
    private static void assertWritten(int length, String sha256, byte[] written) {
        assertEquals(length, written.length);
        assertEquals(sha256, Fixtures.sha256(written));
    }

    private static byte[] mixed(int from, int length) {
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) out[i] = (byte) ((from + i) % 251 ^ (from + i) >> 9);
        return out;
    }

    @Test
    void deflateWritesTheTypeScriptBytes() {
        byte[] noise = new byte[200000];
        for (int i = 0, s = 1; i < noise.length; i++) {
            s = s * 1664525 + 1013904223;
            noise[i] = (byte) (s >>> 24 & 15);
        }
        byte[] data = mixed(0, 100000);
        byte[] z = PngWriter.deflateZlib(data);
        assertWritten(7671, "16a34eb199429f7888501beb75c001485ac1085f449035b4a30e7fe14621f9c6", z);
        assertArrayEquals(data, Inflate.inflateZlib(z));
        assertWritten(165519, "2937742e9ae22b848ca3254cc793bb2920379d6717e4c8055147133c127c56d5", PngWriter.deflateZlib(noise));
        assertArrayEquals(noise, Inflate.inflateZlib(PngWriter.deflateZlib(noise)));
        assertWritten(451, "b9447a065865b7a8375110e4c4c4a7130d194a45d64f73c0179da7e710a04ae0", PngWriter.deflateZlib(new byte[70000]));
        String[] tiny = {
            "aca503def43dc086a5aaa5c3d6f86bcbbc2aa6a80007ddea4a81bce2b376fceb",
            "7bab40b0545897ad40082f5d8c07a3a080ce6be33accaf94daf7ba2036ca2a49",
            "495210730bdd53527b1c78bd54134690a0cf9a474df55a25c40062455ebeeb81",
            "f3ca85250122da90d1a0fd4de96188be6fbb22cd4727512bc5d5de50da22e33a",
            "c26e0cab2efa99317e9f2e752ed8f50f87a84d27ffc2fbcec1f7f30b248c58dc"};
        for (int n = 0; n < tiny.length; n++) assertWritten(8 + n, tiny[n], PngWriter.deflateZlib(mixed(7, n)));
        byte[] text = "the quick brown fox jumps over the lazy dog ".repeat(300).getBytes(StandardCharsets.US_ASCII);
        assertArrayEquals(Fixtures.bytes(Fixtures.root().resolve("synthetic/level/inflate.lib-deflate.bin")), PngWriter.deflateZlib(text));
    }

    @Test
    void greyPngWritesTheTypeScriptBytes() {
        int[] hill = IntStream.range(0, 65536).map(i -> {
            int x = i % 256;
            int z = i >> 8;
            return (x * (255 - x) + z * (255 - z)) * 2 + x * z % 7 & 0xFFFF;
        }).toArray();
        byte[] png = PngWriter.encodeGreyPng(hill, 256, 256);
        assertWritten(63616, "465bcead675173c6661e440042d84672c8e0a08b1d40366f51b918cad3a4f51f", png);
        Png.PngSamples read = Png.decodePngSamples(png);
        assertArrayEquals(hill, read.samples());
        assertEquals(16, read.bitDepth());
        assertWritten(11291, "bf3b16d957d58f78229a9289abd09f5404e2383b79976a79f362ce124a4dff8b",
                PngWriter.encodeGreyPng(Arrays.stream(hill).map(v -> v >> 8).toArray(), 256, 256, 8));
        int[] part = Arrays.copyOf(hill, 300);
        assertWritten(651, "37867124eb5638fac81d91bca43d40f5b07e97acc97f0f70eb8834813f7d101f", PngWriter.encodeGreyPng(part, 100, 3));
        assertWritten(385, "ea33e601fa5c8da615601c29a97d1aa4f9b80209e889a16549a9018e61317021",
                PngWriter.encodeGreyPng(Arrays.stream(part).map(v -> v & 255).toArray(), 1, 300, 8));
    }

    @Test
    void greyPngRefusesWhatDoesNotFit() {
        assertEquals("png: sample 0 = 256 does not fit 8 bits",
                assertThrows(OpenPhotexException.class, () -> PngWriter.encodeGreyPng(new int[] {256}, 1, 1, 8)).getMessage());
        for (int[] size : new int[][] {{0, 0}, {2, 1}, {-1, -1}}) {
            assertEquals("RangeError",
                    assertThrows(OpenPhotexException.class, () -> PngWriter.encodeGreyPng(new int[1], size[0], size[1])).code());
        }
    }

    @Test
    void crc32() {
        byte[] digits = "123456789".getBytes(StandardCharsets.US_ASCII);
        assertEquals(0xCBF43926L, PngWriter.crc32(digits));
        assertEquals(0xCBF43926L, PngWriter.crc32(Arrays.copyOfRange(digits, 4, 9), PngWriter.crc32(Arrays.copyOf(digits, 4))));
    }
}

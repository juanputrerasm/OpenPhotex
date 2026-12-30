package openphotex.video;

import static openphotex.testing.Cases.map;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import openphotex.OpenPhotexException;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import openphotex.video.SmkDecoder.SmkFrame;
import openphotex.video.SmkDecoder.SmkSound;
import org.junit.jupiter.api.Test;

/** The {@code smk} fixtures (scripts/rust-fixtures/media.mjs): digests over every frame of a film. */
class SmkFixturesTest {
    private static MessageDigest sha() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(MessageDigest digest) {
        return HexFormat.of().formatHex(digest.digest());
    }

    private static byte[] littleEndian(float[] samples) {
        ByteBuffer out = ByteBuffer.allocate(samples.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        out.asFloatBuffer().put(samples);
        return out.array();
    }

    private static final class Sound {
        final MessageDigest hash = sha();
        int samples;
        int chunks;
    }

    /** The film decoded to its end or its first error. */
    private static Object film(Fixture f) {
        SmkDecoder d = SmkDecoder.openSmk(f.bytes());
        MessageDigest pixels = sha();
        MessageDigest palettes = sha();
        Map<Integer, Sound> audio = new TreeMap<>();
        List<Integer> changed = new ArrayList<>();
        int decoded = 0;
        String error = null;
        try {
            for (SmkFrame frame = d.next(); frame != null; frame = d.next()) {
                decoded++;
                pixels.update(frame.pixels());
                palettes.update(frame.palette());
                if (frame.paletteChanged()) changed.add(frame.index());
                for (SmkSound s : frame.audio()) {
                    Sound sound = audio.computeIfAbsent(s.track(), k -> new Sound());
                    sound.hash.update(littleEndian(s.samples()));
                    sound.samples += s.samples().length;
                    sound.chunks++;
                }
            }
        } catch (OpenPhotexException e) {
            error = e.code();
        }
        List<Object> tracks = new ArrayList<>();
        audio.forEach((track, s) -> tracks.add(map("track", track, "samples", s.samples, "chunks", s.chunks, "sha256", hex(s.hash))));
        return map("info", d.info(), "decoded", decoded, "error", error, "paletteChanged", changed, "pixels", hex(pixels), "palettes",
                hex(palettes), "audio", tracks);
    }

    @Test
    void synthetic() {
        Cases.synthetic("media", kind -> kind.startsWith("smk-"), SmkFixturesTest::film);
    }

    @Test
    void games() {
        Fixtures.games("smk", SmkFixturesTest::film);
    }

    /**
     * A made-up 4 x 4 SMK4 film of two frames, with a full block in each: 2 x 2 pixels, then doubled rows; 16-bit stereo sound
     * in the first. Expected values are the TypeScript's.
     */
    @Test
    void smk4() {
        SmkDecoder d = SmkDecoder.openSmk(HexFormat.of().parseHex(SMK4));
        assertEquals("SMK4", d.info().version());
        assertEquals(12.34, d.info().frameMs());
        SmkFrame frame = d.next();
        assertArrayEquals(bytes(FRAME_0), frame.pixels());
        assertArrayEquals(SAMPLES, frame.audio().get(0).samples());
        assertArrayEquals(bytes(FRAME_1), d.next().pixels());
        assertNull(d.next());
        d.rewind();
        assertArrayEquals(bytes(FRAME_0), d.next().pixels());
    }

    private static byte[] bytes(int[] values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < out.length; i++) out[i] = (byte) values[i];
        return out;
    }

    private static final int[] FRAME_0 = {17, 17, 51, 51, 17, 17, 51, 51, 34, 34, 200, 200, 34, 34, 200, 200};
    private static final int[] FRAME_1 = {34, 200, 17, 51, 34, 200, 17, 51, 17, 51, 34, 200, 17, 51, 34, 200};
    private static final float[] SAMPLES = {0.99993896484375f, 0.1422119140625f, 0.992218017578125f, 0.150299072265625f, 0.9844970703125f, 0.15838623046875f};
    private static final String SMK4 = "534d4b340400000004000000020000002efbffff0000000000000000000000000000000000000000000000000000000000000000150000"
            + "0000000000000000000000000000000000225600f000000000000000000000000000000000000000000000000000000000180000000400"
            + "000002005c04119b81ecffdfffbfff3f6c01fcfffbfff7ff03160000000c000000d7007d02f08f040490a0f9f3d70005001a000000";
}

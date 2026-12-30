package openphotex.audio;

import static openphotex.testing.Cases.map;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import openphotex.audio.ModFile.ModSong;
import openphotex.audio.ModFile.RenderModOptions;
import openphotex.audio.ModFile.RenderedMod;
import openphotex.testing.Cases;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

/** The {@code audio-probe}, {@code mod} and {@code mod-render} fixtures (scripts/rust-fixtures/media.mjs). */
class AudioFixturesTest {
    private static Object probe(Fixture f) {
        return map("format", AudioProbe.detectAudioFormat(f.bytes()), "rate", AudioProbe.audioSampleRate(f.bytes()));
    }

    /** The song with its patterns as their count and one flat list of cells. */
    private static Object song(Fixture f) {
        ModSong s = ModFile.parseMod(f.bytes());
        if (s == null) return null;
        int[] cells = s.patterns().stream().flatMap(List::stream)
                .flatMapToInt(c -> IntStream.of(c.sample(), c.period(), c.effect(), c.param())).toArray();
        return map("title", s.title(), "channels", s.channels(), "songLength", s.songLength(), "orders", s.orders(), "patterns",
                s.patterns().size(), "samples", s.samples(), "cells", cells);
    }

    /** Every 1009th frame. */
    private static float[] pick(float[] channel) {
        float[] out = new float[(channel.length + 1008) / 1009];
        for (int i = 0; i < out.length; i++) out[i] = channel[i * 1009];
        return out;
    }

    private static double or(Double value, double otherwise) {
        return value == null ? otherwise : value;
    }

    private static Object render(Fixture f) {
        ModSong s = ModFile.parseMod(f.bytes());
        if (s == null) return null;
        RenderModOptions d = RenderModOptions.DEFAULT;
        RenderedMod out = ModFile.renderMod(s, new RenderModOptions(or(f.number("sampleRate"), d.sampleRate()),
                or(f.number("separation"), d.separation()), or(f.number("maxSeconds"), d.maxSeconds())));
        return map("sampleRate", out.sampleRate(), "frames", out.left().length, "loopStartFrame", out.loopStartFrame(), "left",
                pick(out.left()), "right", pick(out.right()));
    }

    @Test
    void probes() {
        Cases.synthetic("media", kind -> kind.startsWith("probe-"), AudioFixturesTest::probe);
        Fixtures.games("audio-probe", AudioFixturesTest::probe);
    }

    @Test
    void modules() {
        Cases.synthetic("media", kind -> kind.equals("mod-synthetic") || kind.equals("mod-truncated"), AudioFixturesTest::song);
        Fixtures.games("mod", AudioFixturesTest::song);
    }

    @Test
    void rendering() {
        Cases.synthetic("media", kind -> kind.startsWith("mod-render-"), AudioFixturesTest::render);
        Fixtures.games("mod-render", AudioFixturesTest::render);
    }

    @Test
    void channels() {
        Fixtures.synthetic("media", "mod-channels",
                f -> Stream.of("M.K.", "6CHN", "FLT8", "12CH", "00CH", "1CH", "xxxx").mapToInt(ModFile::modChannels).toArray());
        assertEquals(4, ModFile.modChannels("M!K!"));
        assertEquals(8, ModFile.modChannels("CD81"));
    }
}

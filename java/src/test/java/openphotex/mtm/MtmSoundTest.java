package openphotex.mtm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.DoubleStream;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import openphotex.mtm.MtmSound.KlpLoop;
import openphotex.mtm.MtmSound.MtmAmbientSounds;
import openphotex.mtm.MtmSound.MtmKlp;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class MtmSoundTest {
    private static Object klp(Fixture f) {
        MtmKlp klp = MtmSound.parseKlp(f.bytes());
        Map<String, Object> out = new HashMap<>();
        out.put("klp", klp);
        out.put("written", klp == null ? null : MtmSound.writeKlp(klp));
        return out;
    }

    private static Object ambient(Fixture f) {
        MtmAmbientSounds sounds = MtmSound.parseMtmAmbientSounds(f.bytes());
        DoubleStream masks = Stream.of(sounds.oneShots().stream().map(s -> s.weatherMask()), sounds.loops().stream().map(s -> s.weatherMask()))
                .flatMap(s -> s).mapToDouble(m -> m);
        return Map.of("sounds", sounds,
                "masks", masks.mapToObj(m -> IntStream.range(0, 9).mapToObj(w -> MtmSound.weatherMaskIncludes(m, w)).toList()).toList());
    }

    @Test
    void loopPoints() {
        Fixtures.synthetic("scenery", "klp", MtmSoundTest::klp);
        Fixtures.games("klp", MtmSoundTest::klp);
    }

    @Test
    void writtenLoopPoints() {
        Fixtures.synthetic("scenery", "klp-write", f -> MtmSound.writeKlp(f.integer("type"), Inputs.list(LoopInput.class, f.option("loops")).stream()
                .map(l -> new KlpLoop(l.start(), l.end() == null ? null : Fixtures.number(l.end()))).toList()));
    }

    private record LoopInput(double start, Object end) {}

    @Test
    void ambientSounds() {
        Fixtures.synthetic("scenery", "ambient", MtmSoundTest::ambient);
        Fixtures.games("ambient", MtmSoundTest::ambient);
    }

    @Test
    void weatherMasks() {
        Fixtures.synthetic("scenery", "weather", f -> MtmSound.weatherMaskIncludes(f.number("mask"), f.number("weather")));
        assertTrue(MtmSound.weatherMaskIncludes(64, 6));
        assertFalse(MtmSound.weatherMaskIncludes(479, 5));
    }

    @Test
    void writeKlpIsTheInverseOfParseKlp() {
        for (String source : List.of("0", "1 0 0", "2 100 5000", "3 2 900 10 4000 1000", "6 1 0 50")) {
            MtmKlp klp = MtmSound.parseKlp(source);
            assertEquals(klp, MtmSound.parseKlp(MtmSound.writeKlp(klp)), source);
        }
    }
}

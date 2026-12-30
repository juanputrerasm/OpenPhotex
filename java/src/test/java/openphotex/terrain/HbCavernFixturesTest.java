package openphotex.terrain;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import openphotex.internal.Bytes;
import openphotex.pod.PodLookup;
import openphotex.pod.PodParser;
import openphotex.testing.Fixture;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class HbCavernFixturesTest {
    @Test
    void synthetic() {
        Fixtures.synthetic("tv-extra", "cavern", f -> {
            if (f.caseName().equals("bias")) return HbCavern.HB_UNDERGROUND_BIAS;
            List<Object> lengths = f.list("lengths");
            byte[][] files = new byte[3][];
            int at = 0;
            for (int i = 0; i < 3; i++) {
                if (lengths.get(i) == null) continue;
                int length = (int) Fixtures.number(lengths.get(i));
                files[i] = Bytes.slice(f.bytes(), at, at + length);
                at += length;
            }
            return HbCavern.decodeHbUnderground(files[0], files[1], files[2], f.integer("gridSize"));
        });
    }

    @Test
    void games() {
        Map<String, byte[]> pods = new ConcurrentHashMap<>();
        Fixtures.games("hb-cavern", f -> {
            byte[] pod = pods.computeIfAbsent((String) f.json().get("pod"), name -> Fixtures.bytes(Fixtures.games().resolve(name)));
            return HbCavern.decodeHbUnderground(f.bytes(), companion(f, pod, "ceiling"), companion(f, pod, "colours"), f.integer("gridSize"));
        });
    }

    private static byte[] companion(Fixture f, byte[] pod, String option) {
        Integer index = f.integer(option);
        return index == null ? null : PodLookup.readPodEntry(pod, PodParser.parsePod(pod).entries().get(index));
    }
}

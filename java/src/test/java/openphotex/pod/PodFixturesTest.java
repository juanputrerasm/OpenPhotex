package openphotex.pod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import openphotex.OpenPhotexException;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;

class PodFixturesTest {
    private static void check(Path fixture, Path file) {
        Map<String, Object> expected = Fixtures.read(fixture);
        byte[] bytes = Fixtures.bytes(file);
        assertEquals(expected.get("sha256"), Fixtures.sha256(bytes), fixture + ": the file changed since the fixture");
        PodArchive archive = PodParser.parsePod(bytes);
        assertNull(Fixtures.difference(archive, expected.get("archive")), fixture.toString());
        List<?> payloads = (List<?>) expected.get("payloads");
        for (PodEntry entry : archive.entries()) {
            assertEquals(payloads.get(entry.index()), Fixtures.sha256(PodLookup.readPodEntry(bytes, entry)), fixture + ": " + entry.name());
        }
        // The directory alone, found from a growing prefix, reads the same.
        long need = 0;
        for (long next = PodParser.podDirectoryEnd(new byte[0], bytes.length); next > need; ) {
            need = next;
            next = PodParser.podDirectoryEnd(Arrays.copyOf(bytes, (int) need), bytes.length);
        }
        assertEquals(archive, PodParser.parsePod(Arrays.copyOf(bytes, (int) need), bytes.length), fixture + ": from its prefix");
    }

    @Test
    void syntheticArchives() {
        List<Path> list = Fixtures.walk(Fixtures.root().resolve("synthetic/pod"));
        assertFalse(list.isEmpty(), "no fixtures: run `node scripts/rust-fixtures.mjs`");
        for (Path fixture : list) check(fixture, Path.of(fixture.toString().replaceFirst("json$", "pod")));
    }

    @Test
    void gameArchives() {
        long ran = Fixtures.walk(Fixtures.root().resolve("games/pod")).parallelStream().filter(fixture -> {
            Path file = Fixtures.games().resolve((String) Fixtures.read(fixture).get("file"));
            if (!Files.exists(file)) return false;
            check(fixture, file);
            return true;
        }).count();
        System.out.println("game archives checked: " + ran);
    }

    private static Pod1Writer.FileEntry file(String name, String text) {
        return new Pod1Writer.FileEntry(name, text.getBytes(StandardCharsets.US_ASCII));
    }

    @Test
    void writerMatchesTypeScript() {
        assertArrayEquals(Fixtures.bytes(Fixtures.root().resolve("synthetic/pod/pod1-basic.pod")), Pod1Writer.writePod1("Synthetic POD1",
                List.of(file("DATA\\HELLO.TXT", "hello"), file("ART\\EMPTY.RAW", ""), file("data\\lower.ini", "[a]\r\nb=1\r\n"))));
    }

    @Test
    void writerRefusesWhatTheEngineCannotRead() {
        assertRefused("BAD_ENTRY_COUNT", List.of());
        assertRefused("NAME_TOO_LONG", List.of(file("DATA\\" + "A".repeat(27), "")));
        assertRefused("DUPLICATE_NAME", List.of(file("DATA\\A.TXT", ""), file("data/a.txt", "")));
        assertRefused("BAD_NAME", List.of(file("C:\\A.TXT", "")));
        assertRefused("BAD_TEXT", List.of(file("DATA\\\u2603.TXT", "")));
        assertRefused("BAD_PALETTE", List.of(new Pod1Writer.FileEntry("ART\\A.TXT", new byte[0], "A.ACT")));
    }

    private static void assertRefused(String code, List<Pod1Writer.FileEntry> entries) {
        assertEquals(code, assertThrows(PodWriteException.class, () -> Pod1Writer.writePod1("", entries)).code());
    }

    /** Stock directories are rebuilt from their own entries, except for junk after a name's terminator. */
    @Test
    void stockDirectoriesRoundTrip() throws Exception {
        Path dir = Fixtures.games().resolve("mtm2");
        if (!Files.isDirectory(dir)) return;
        List<Path> pods = new ArrayList<>();
        try (var files = Files.list(dir)) {
            files.filter(p -> p.toString().toLowerCase().endsWith(".pod")).forEach(pods::add);
        }
        int checked = 0;
        for (Path pod : pods) {
            byte[] bytes = Fixtures.bytes(pod);
            PodArchive archive;
            byte[] directory;
            try {
                archive = PodParser.parsePod(bytes);
                directory = Pod1Writer.buildPod1Directory(archive.comment(), Pod1Writer.pod1DirectoryEntries(archive.entries()));
            } catch (OpenPhotexException e) {
                continue;
            }
            long at = archive.directoryEnd();
            boolean inOrder = archive.format() == PodFormat.POD1;
            for (PodEntry entry : archive.entries()) {
                inOrder &= entry.offset() == at;
                at += entry.length();
            }
            if (!inOrder) continue;
            assertEquals(archive.entries(), PodParser.parsePod(directory, bytes.length).entries(), pod.toString());
            checked++;
        }
        assertTrue(checked > 0, "no stock POD1 was rebuilt");
    }
}

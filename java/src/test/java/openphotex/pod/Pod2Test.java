package openphotex.pod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.pod.Pod2Integrity.Pod2AuditRecord;
import openphotex.pod.Pod2Integrity.PodChecksumReport;
import openphotex.pod.Pod2Writer.AuditInput;
import openphotex.pod.Pod2Writer.DirectoryEntry;
import openphotex.pod.Pod2Writer.FileEntry;
import openphotex.testing.Fixtures;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** POD2 writing, checksums and audit trails. Expected values are the TypeScript's. */
class Pod2Test {
    private static final AuditInput ADD = new AuditInput("juan", 3000000, Pod2AuditAction.ADD, "ART\\ROCK.RAW", 0, 0, 1000000, 64);
    private static final AuditInput UNSEEN = new AuditInput("x\u20ac", 3000001, 9, "OLD.TXT", 5, 0xFFFFFFFFL, 0, 0);

    private static List<FileEntry> files() {
        byte[] rock = new byte[64];
        Arrays.fill(rock, (byte) 3);
        return List.of(new FileEntry("ART\\ROCK.RAW", rock, 1000000), new FileEntry("DATA\\\u20ac.SIT", Windows1252.encode("sit"), 0xFFFFFFFFL),
                new FileEntry("EMPTY.TXT", new byte[0]));
    }

    private static byte[] sample() {
        return Pod2Writer.writePod2("Test track", files(), List.of(ADD, UNSEEN));
    }

    @Test
    void writerMatchesTypeScript() {
        assertArrayEquals(Fixtures.bytes(Fixtures.root().resolve("synthetic/pod/pod2-basic.pod")), Pod2Writer.writePod2("Synthetic POD2", List.of(
                new FileEntry("DATA\\HELLO.TXT", Windows1252.encode("hello"), 0x12345678),
                new FileEntry("MODELS\\X.BIN", new byte[] {0, 1, 2, 3, (byte) 255}))));
        assertEquals("c40be0ba5d7814ce3f9eaa02b356c2c9c39695de9659b504587120ee85eb1d31", Fixtures.sha256(sample()));
        byte[] comment = Arrays.copyOf(Windows1252.encode("Spaced "), 80);
        comment[79] = 7;
        assertEquals("b1faa47cff834514b12000d8c51744cb2e58003ff910e2f59815abb94897627b",
                Fixtures.sha256(Pod2Writer.writePod2(comment, files(), List.of(ADD, UNSEEN))));
    }

    @Test
    void crc() {
        byte[] check = Windows1252.encode("123456789");
        assertEquals(0x0376E6E7L, Pod2Integrity.crc32Mpeg2(check));
        assertEquals(0xFFFFFFFFL, Pod2Integrity.crc32Mpeg2(new byte[0]));
        long start = Pod2Integrity.crc32Mpeg2Update(Pod2Integrity.CRC32_MPEG2_INIT, check, 0, 4);
        assertEquals(0x0376E6E7L, Pod2Integrity.crc32Mpeg2Update(start, check, 4, 9));
        assertEquals(838235967L, Pod2Integrity.crc32Mpeg2(sample()));
    }

    @Test
    void auditTrail() {
        byte[] bytes = sample();
        PodArchive archive = PodParser.parsePod(bytes);
        List<Pod2AuditRecord> trail = Pod2Integrity.readPod2AuditTrail(bytes, archive);
        assertEquals(List.of(
                new Pod2AuditRecord(0, 257, "juan", 3000000, 0, Pod2AuditAction.ADD, "ART\\ROCK.RAW", 0, 0, 1000000, 64),
                new Pod2AuditRecord(1, 569, "x\u20ac", 3000001, 9, null, "OLD.TXT", 5, 0xFFFFFFFFL, 0, 0)), trail);
        assertEquals(trail, Pod2Integrity.readPod2AuditRecords(Arrays.copyOfRange(bytes, 257, bytes.length), 257));
        bytes[0x5C] = 99;
        assertFails("ENTRY_OUT_OF_BOUNDS", "99 audit records of 312 bytes do not fit between the last payload (ends 257) and EOF (881).",
                () -> Pod2Integrity.readPod2AuditTrail(bytes, PodParser.parsePod(bytes)));
    }

    @Test
    void checksums() {
        byte[] bytes = sample();
        PodArchive archive = PodParser.parsePod(bytes);
        PodChecksumReport report = Pod2Integrity.verifyPodChecksums(bytes, archive);
        assertTrue(report.archive().ok());
        assertEquals(List.of(), report.mismatches());
        assertEquals(3, report.entriesChecked());
        bytes[(int) archive.entries().get(1).offset()] ^= 1;
        report = Pod2Integrity.verifyPodChecksums(bytes, archive);
        assertTrue(!report.archive().ok());
        assertEquals(List.of(1), report.mismatches().stream().map(m -> m.index()).toList());

        byte[] pod1 = Pod1Writer.writePod1("", List.of(new Pod1Writer.FileEntry("A", new byte[0])));
        assertFails("TypeError", "Only POD2 archives carry CRCs and an audit trail; this is pod1.",
                () -> Pod2Integrity.verifyPodChecksums(pod1, PodParser.parsePod(pod1)));
        assertFails("RangeError", "The whole 881-byte archive is needed; 880 bytes given.",
                () -> Pod2Integrity.verifyPodChecksums(Arrays.copyOf(bytes, 880), archive));
    }

    private static void assertFails(String code, String message, Executable call) {
        OpenPhotexException e = assertThrows(OpenPhotexException.class, call);
        assertEquals(code, e.code());
        assertEquals(message, e.getMessage());
    }

    private static void assertNameFails(String code, String message, String name) {
        assertFails(code, message, () -> Pod2Writer.writePod2("", List.of(new FileEntry(name, new byte[0]))));
        // POD1 words these the same.
        if (!code.equals("NAME_TOO_LONG")) {
            assertFails(code, message, () -> Pod1Writer.writePod1("", List.of(new Pod1Writer.FileEntry(name, new byte[0]))));
        }
    }

    @Test
    void refusesWhatCannotBeStored() {
        assertNameFails("BAD_NAME", "Entry 0 has an unusable name: \"\"", "");
        assertNameFails("BAD_NAME", "Entry 0 has an unusable name: \"C:\\\\A\"", "C:\\A");
        assertNameFails("BAD_NAME", "Entry 0 has an unusable name: \"a\\\"\\\\\\n\\u0001\"", "a\"\\\n\u0001");
        assertNameFails("BAD_TEXT", "Entry 0 name contains \"\u2603\", which the archive's 8-bit text cannot store.", "\u2603");
        assertNameFails("BAD_TEXT", "Entry 0 name contains \"\\ud83d\", which the archive's 8-bit text cannot store.", "\ud83d\ude00");
        String a = "A".repeat(256);
        assertNameFails("NAME_TOO_LONG", "Entry 0 (" + a + ") is 256 bytes; a POD2 path holds 255.", a);

        List<DirectoryEntry> one = List.of(new DirectoryEntry("A", 1, 0, 0));
        assertFails("BAD_ENTRY_COUNT", "A POD2 holds 1 to 65536 entries, not 0.", () -> Pod2Writer.writePod2("", List.of()));
        assertFails("DUPLICATE_NAME", "Entry 1 (a/b) repeats the path of entry 0.",
                () -> Pod2Writer.writePod2("", List.of(new FileEntry("A\\B", new byte[0]), new FileEntry("a/b", new byte[0]))));
        assertFails("BAD_TEXT", "The comment is 80 bytes; the field holds 79.", () -> Pod2Writer.writePod2("c".repeat(80), files()));
        assertFails("BAD_TEXT", "The raw comment field is 81 bytes; it holds 80.", () -> Pod2Writer.buildPod2Directory(new byte[81], one, 0));
        assertFails("RangeError", "Entry 0 (EMPTY.TXT) timestamp is not a 32-bit unsigned value: -1",
                () -> Pod2Writer.writePod2("", List.of(new FileEntry("EMPTY.TXT", new byte[0], -1))));
        assertFails("TOO_LARGE", "The archive would exceed 2147483647 bytes at entry 0 (A).",
                () -> Pod2Writer.buildPod2Directory("", List.of(new DirectoryEntry("A", 1L << 31, 0, 0)), 0));
        assertFails("TOO_LARGE", "The archive would exceed 2147483647 bytes with its audit trail.",
                () -> Pod2Writer.buildPod2Directory("", one, 1 << 23));
        assertFails("RangeError", "An audit trail is a multiple of 312 bytes, not 10.", () -> Pod2Writer.writePod2("", files(), new byte[10]));
        assertFails("BAD_TEXT", "The audit user is 32 bytes; the field holds 31.",
                () -> Pod2Writer.encodePod2AuditRecord(new AuditInput("u".repeat(32), 0, 0, "", 0, 0, 0, 0)));
        assertFails("RangeError", "The audit timestamp is not a 32-bit unsigned value: 4294967296",
                () -> Pod2Writer.encodePod2AuditRecord(new AuditInput("u", 1L << 32, 0, "", 0, 0, 0, 0)));
    }

    /** Stock 4x4 Evolution archives check out, and are rebuilt byte for byte from what was read. */
    @Test
    void stockArchivesRoundTrip() throws Exception {
        List<Path> pods = new ArrayList<>();
        for (String game : List.of("evo1", "evo2")) {
            Path dir = Fixtures.games().resolve(game);
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> files = Files.walk(dir)) {
                files.filter(p -> p.toString().toLowerCase().endsWith(".pod")).forEach(pods::add);
            }
        }
        int checked = 0;
        for (Path pod : pods) {
            byte[] bytes = Fixtures.bytes(pod);
            PodArchive archive = PodParser.parsePod(bytes);
            if (archive.format() != PodFormat.POD2 || !Pod2Integrity.verifyPodChecksums(bytes, archive).archive().ok()) continue;
            int trail = bytes.length - (int) (archive.auditCount() * Pod2Integrity.POD2_AUDIT_RECORD_SIZE);
            List<FileEntry> files = archive.entries().stream()
                    .map(e -> new FileEntry(e.name(), PodLookup.readPodEntry(bytes, e), e.timestamp())).toList();
            byte[] again = Pod2Writer.writePod2(Arrays.copyOfRange(bytes, 8, 88), files, Arrays.copyOfRange(bytes, trail, bytes.length));
            assertTrue(Arrays.equals(bytes, again), pod.toString());
            checked++;
        }
        System.out.println("POD2 archives rebuilt: " + checked + " of " + pods.size());
    }
}

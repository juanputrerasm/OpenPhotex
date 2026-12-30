package openphotex.testing;

import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Array;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import openphotex.OpenPhotexException;
import openphotex.pod.PodArchive;
import openphotex.pod.PodLookup;
import openphotex.pod.PodParser;

/**
 * Checks this port against what the TypeScript library decoded, with the rules of
 * {@code rust/crates/openphotex/tests/common/mod.rs}. The fixtures are shared with the Rust port
 * ({@code rust/fixtures}); game fixtures are skipped where the game files are missing.
 */
public final class Fixtures {
    private Fixtures() {}

    private static final Path ROOT = Path.of("..", "rust", "fixtures");
    private static final int REPORTED = 12;

    /** Turns a fixture's input into what the TypeScript returned. */
    @FunctionalInterface
    public interface Port {
        Object run(Fixture fixture) throws Exception;
    }

    public static Path root() {
        return ROOT;
    }

    public static Path games() {
        String games = System.getenv("OPENPHOTEX_GAMES");
        return games != null ? Path.of(games) : Path.of(System.getProperty("user.home"), "games");
    }

    /**
     * Run {@code port} over every synthetic fixture of {@code group} whose name or kind is {@code handler}, as in
     * {@code handler--<case>} (or {@code handler.<case>}, as the level group names them). Fails when there are none.
     */
    public static void synthetic(String group, String handler, Port port) {
        Run run = new Run(group + "/" + handler);
        walk(ROOT.resolve("synthetic").resolve(group)).parallelStream().forEach(path -> {
            String name = path.getFileName().toString().replaceFirst("\\.json$", "");
            if (!name.equals(handler) && !name.split("--|\\.", 2)[0].equals(handler)) return;
            Map<String, Object> json = read(path);
            byte[] bytes = json.get("file") instanceof String file ? bytes(ROOT.resolve("synthetic").resolve(file)) : null;
            run.check(new Fixture(path, json, bytes), port);
        });
        if (run.count.get() == 0) fail(run.what + ": no fixtures; run `node scripts/rust-fixtures.mjs`");
        run.report();
    }

    /** Run {@code port} over every game fixture of {@code kind} whose source file is on this machine. */
    public static void games(String kind, Port port) {
        Run run = new Run("games/" + kind);
        // One directory a POD (loose files share the top one). Each fixture is parsed only while it is checked.
        Map<Path, List<Path>> byDirectory = new TreeMap<>();
        for (Path p : walk(ROOT.resolve("games").resolve(kind))) byDirectory.computeIfAbsent(p.getParent(), k -> new ArrayList<>()).add(p);
        for (List<Path> list : byDirectory.values()) {
            Map<Path, Pod> pods = new ConcurrentHashMap<>();
            list.parallelStream().forEach(path -> {
                Map<String, Object> json = read(path);
                String pod = (String) json.get("pod");
                Path file = games().resolve(pod != null ? pod : (String) json.get("file"));
                if (!Files.exists(file)) return;
                run.check(new Fixture(path, json, pod == null ? bytes(file)
                        : pods.computeIfAbsent(file, Pod::open).entry((int) number(json.get("index")))), port);
            });
        }
        run.report();
    }

    private record Pod(byte[] data, PodArchive archive) {
        static Pod open(Path file) {
            byte[] data = bytes(file);
            return new Pod(data, PodParser.parsePod(data));
        }

        byte[] entry(int index) {
            return PodLookup.readPodEntry(data, archive.entries().get(index));
        }
    }

    private static final class Run {
        final String what;
        final AtomicInteger count = new AtomicInteger();
        final Queue<String> failures = new ConcurrentLinkedQueue<>();

        Run(String what) {
            this.what = what;
        }

        void check(Fixture f, Port port) {
            count.incrementAndGet();
            String name = ROOT.relativize(f.path()).toString();
            if (f.bytes() != null && !sha256(f.bytes()).equals(f.json().get("sha256"))) {
                failures.add(name + ": the input changed since the fixture was written");
                return;
            }
            Object value;
            try {
                value = port.run(f);
            } catch (OpenPhotexException e) {
                if (!e.code().equals(f.error())) {
                    failures.add(name + ": Java failed with " + e.code() + " (" + e.getMessage() + "), TypeScript "
                            + (f.error() == null ? "decoded it" : "with " + f.error()));
                }
                return;
            } catch (Exception | StackOverflowError e) {
                StackTraceElement[] trace = e.getStackTrace();
                failures.add(name + ": " + e + (trace.length > 0 ? " at " + trace[0] : "")
                        + (trace.length > 1 ? " < " + trace[1] : ""));
                return;
            }
            if (f.error() != null) {
                failures.add(name + ": TypeScript threw " + f.error() + " (" + f.json().get("message") + "), Java decoded it");
                return;
            }
            String difference = difference(value, f.result());
            if (difference != null) failures.add(name + ": " + difference);
        }

        void report() {
            System.out.println(what + ": " + count + " fixtures checked");
            if (!failures.isEmpty()) {
                fail(what + ": " + failures.size() + " of " + count + " differ\n  "
                        + String.join("\n  ", failures.stream().sorted().limit(REPORTED).toList()));
            }
        }
    }

    // ---- comparison

    /**
     * Null when {@code java} equals the TypeScript value, else the first difference. Numbers agree within
     * {@link #close}; text and booleans must be equal; a missing field equals null; NaN and infinities equal null.
     * Records compare by component name (a trailing {@code _} is dropped, for names Java reserves), enums by
     * {@code toString}, and {@code byte[]} is unsigned.
     */
    public static String difference(Object java, Object ts) {
        return compare(java, ts, "$");
    }

    private static String compare(Object java, Object ts, String path) {
        if (java instanceof Double d && (d.isNaN() || d.isInfinite())) java = null;
        if (java instanceof Float d && (d.isNaN() || d.isInfinite())) java = null;
        if (java instanceof Enum<?> || java instanceof Character) java = java.toString();
        if (java instanceof Record record) java = fields(record);
        if (java instanceof Collection<?> collection && !(java instanceof List)) java = new ArrayList<>(collection);

        if (ts instanceof Map<?, ?> spec && java != null && isArray(java)) {
            if (spec.get("$bytes") instanceof Map<?, ?> bytes) return compareBytes(java, bytes, path);
            if (spec.get("$floats") instanceof Map<?, ?> floats) return compareFloats(java, floats, path);
        }
        if (java instanceof Number a && ts instanceof Double b) {
            return close(a.doubleValue(), b) ? null : differs(path, java, ts);
        }
        if (java != null && isArray(java) && ts instanceof List<?> list) {
            int length = length(java);
            if (length != list.size()) return differs(path + ".length", length, list.size());
            for (int i = 0; i < length; i++) {
                String d = compare(get(java, i), list.get(i), path + "[" + i + "]");
                if (d != null) return d;
            }
            return null;
        }
        if (java instanceof Map<?, ?> a && ts instanceof Map<?, ?> b) {
            Map<String, Object> mine = new LinkedHashMap<>();
            a.forEach((k, v) -> mine.put(k.toString(), v));
            Collection<String> keys = new LinkedHashSet<>(mine.keySet());
            b.keySet().forEach(k -> keys.add((String) k));
            for (String key : keys) {
                String d = compare(mine.get(key), b.get(key), path + "." + key);
                if (d != null) return d;
            }
            return null;
        }
        return java == null ? (ts == null ? null : differs(path, null, ts)) : java.equals(ts) ? null : differs(path, java, ts);
    }

    private static Map<String, Object> fields(Record record) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (RecordComponent c : record.getClass().getRecordComponents()) {
            try {
                c.getAccessor().setAccessible(true);
                out.put(c.getName().replaceFirst("_$", ""), c.getAccessor().invoke(record));
            } catch (IllegalAccessException | InvocationTargetException e) {
                throw new IllegalStateException(e);
            }
        }
        return out;
    }

    private static boolean isArray(Object o) {
        return o instanceof List || o.getClass().isArray();
    }

    private static int length(Object o) {
        return o instanceof List<?> list ? list.size() : Array.getLength(o);
    }

    private static Object get(Object o, int i) {
        if (o instanceof byte[] bytes) return bytes[i] & 0xFF;
        return o instanceof List<?> list ? list.get(i) : Array.get(o, i);
    }

    private static String compareBytes(Object java, Map<?, ?> spec, String path) {
        int length = length(java);
        if (length != (int) number(spec.get("length"))) return differs(path + ".length", length, spec.get("length"));
        String type = (String) spec.get("type");
        int size = switch (type) {
            case "Uint8Array", "Uint8ClampedArray", "Buffer", "Int8Array" -> 1;
            case "Uint16Array", "Int16Array" -> 2;
            case "Uint32Array", "Int32Array" -> 4;
            default -> throw new IllegalStateException(type);
        };
        byte[] bytes;
        if (java instanceof byte[] raw && size == 1) {
            bytes = raw;
        } else {
            ByteBuffer out = ByteBuffer.allocate(length * size).order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < length; i++) {
                long v = java instanceof char[] c ? c[i] : ((Number) get(java, i)).longValue();
                switch (size) {
                    case 1 -> out.put((byte) v);
                    case 2 -> out.putShort((short) v);
                    default -> out.putInt((int) v);
                }
            }
            bytes = out.array();
        }
        return sha256(bytes).equals(spec.get("sha256")) ? null : path + ": the " + length + " values of this " + type + " differ";
    }

    private static String compareFloats(Object java, Map<?, ?> spec, String path) {
        int length = length(java);
        if (length != (int) number(spec.get("length"))) return differs(path + ".length", length, spec.get("length"));
        int step = Math.max(1, (int) number(spec.get("step")));
        List<?> values = (List<?>) spec.get("values");
        for (int k = 0; k < values.size(); k++) {
            String d = compare(get(java, k * step), values.get(k), path + "[" + k * step + "]");
            if (d != null) return d;
        }
        return null;
    }

    private static String differs(String path, Object java, Object ts) {
        return "differs at " + path + "\n      java " + brief(java) + "\n      ts   " + brief(ts);
    }

    private static String brief(Object o) {
        String s = o != null && o.getClass().isArray() ? o.getClass().getSimpleName() + " of " + Array.getLength(o) : String.valueOf(o);
        return s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    /** Equal within 1e-5 relative or 1e-6 absolute. */
    public static boolean close(double a, double b) {
        return a == b || Math.abs(a - b) <= Math.max(1e-6, 1e-5 * Math.max(Math.abs(a), Math.abs(b)));
    }

    // ---- input

    /** A number of a fixture; plugins write NaN and the infinities as text. */
    public static double number(Object value) {
        if (value instanceof Double d) return d;
        return value instanceof String s ? Double.parseDouble(s) : Double.NaN;
    }

    /** A list of numbers as a {@code double[]}. */
    public static double[] doubles(Object list) {
        return ((List<?>) list).stream().mapToDouble(Fixtures::number).toArray();
    }

    /** A list of byte values as a {@code byte[]}. */
    public static byte[] byteList(Object list) {
        List<?> values = (List<?>) list;
        byte[] out = new byte[values.size()];
        for (int i = 0; i < out.length; i++) out[i] = (byte) (int) number(values.get(i));
        return out;
    }

    /** Every {@code .json} under {@code dir}, sorted; none when it does not exist. */
    public static List<Path> walk(Path dir) {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> paths = Files.walk(dir)) {
            return paths.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> read(Path path) {
        try {
            return (Map<String, Object>) Json.parse(Files.readString(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static byte[] bytes(Path path) {
        try {
            return Files.readAllBytes(path);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

package openphotex.testing;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;
import openphotex.OpenPhotexException;

/** Helpers for synthetic groups whose kinds are plain names or {@code area.case}, and for results that hold errors. */
public final class Cases {
    private Cases() {}

    /** {@link Fixtures#synthetic} over every kind of {@code group} that {@code wanted} takes. */
    public static void synthetic(String group, Predicate<String> wanted, Fixtures.Port port) {
        List<String> kinds = Fixtures.walk(Fixtures.root().resolve("synthetic").resolve(group)).stream()
                .map(p -> p.getFileName().toString().replaceFirst("\\.json$", "")).filter(wanted).toList();
        assertFalse(kinds.isEmpty(), group + ": no such fixtures");
        for (String kind : kinds) Fixtures.synthetic(group, kind, sameMessage(port));
    }

    /** Every {@code <area>.<case>} of {@code group}. */
    public static void area(String group, String area, Fixtures.Port port) {
        synthetic(group, kind -> kind.startsWith(area + "."), port);
    }

    /** A port that must also fail with the TypeScript error's message, not only its code. */
    public static Fixtures.Port sameMessage(Fixtures.Port port) {
        return f -> {
            try {
                return port.run(f);
            } catch (OpenPhotexException e) {
                if (f.error() != null && !e.getMessage().equals(f.json().get("message"))) {
                    throw new IllegalStateException("message \"" + e.getMessage() + "\", TypeScript \"" + f.json().get("message") + "\"");
                }
                throw e;
            }
        };
    }

    /** {@code { ok: value }}, or {@code { error, message }} when it throws, as the plugins' {@code attempt} writes it. */
    public static Map<String, Object> attempt(Supplier<Object> value) {
        try {
            return map("ok", value.get());
        } catch (OpenPhotexException e) {
            return map("error", e.code(), "message", e.getMessage());
        }
    }

    /** A map of alternating keys and values, which may be null. */
    public static Map<String, Object> map(Object... pairs) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) out.put((String) pairs[i], pairs[i + 1]);
        return out;
    }
}

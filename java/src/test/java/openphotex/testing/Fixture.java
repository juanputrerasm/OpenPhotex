package openphotex.testing;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * One fixture written by {@code scripts/rust-fixtures.mjs}.
 *
 * @param path the JSON file
 * @param json its contents
 * @param bytes the input (a POD entry, a loose file or a synthetic {@code .bin}), or null for a synthetic case with none
 */
public record Fixture(Path path, Map<String, Object> json, byte[] bytes) {

    public String kind() {
        return (String) json.get("kind");
    }

    /** The case name of a synthetic kind: what follows the first {@code --} or dot. */
    public String caseName() {
        String[] parts = kind().split("--|\\.", 2);
        return parts.length < 2 ? "" : parts[1];
    }

    /** The options as a map; empty when there are none. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> options() {
        return json.get("options") instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    public Object option(String name) {
        return options().get(name);
    }

    public String text(String name) {
        return (String) option(name);
    }

    public Double number(String name) {
        return option(name) == null ? null : Fixtures.number(option(name));
    }

    public Integer integer(String name) {
        return option(name) == null ? null : (int) Fixtures.number(option(name));
    }

    public boolean flag(String name) {
        return Boolean.TRUE.equals(option(name));
    }

    @SuppressWarnings("unchecked")
    public List<Object> list(String name) {
        return (List<Object>) option(name);
    }

    public Object result() {
        return json.get("result");
    }

    /** The TypeScript error code, or null when it did not throw. */
    public String error() {
        return (String) json.get("error");
    }
}

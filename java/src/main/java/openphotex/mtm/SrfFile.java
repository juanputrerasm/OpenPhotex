package openphotex.mtm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * {@code MODELS\<model>.SRF}, Community Patch 4's surface-mesh sidecar: {@code material = type} lines that make a placed
 * model drivable. Ports {@code src/mtm/srf.ts}, which documents the engine's rules.
 */
public final class SrfFile {
    private SrfFile() {}

    /** Surface type names and the engine's code for each (id x 100). */
    public static final Map<String, Integer> SRF_TYPE_CODES = codes();
    public static final List<String> SRF_TYPES = List.copyOf(SRF_TYPE_CODES.keySet());
    public static final int SRF_MAX_LINES = 64;

    /** A line the engine would reject; {@code line} counts from 1. */
    public record SrfRejected(int line, String text, String reason) {}

    /**
     * A parsed .SRF.
     *
     * @param materials material name as written to surface type
     * @param fallback the {@code *} default, or null
     */
    public record Srf(Map<String, String> materials, String fallback, List<SrfRejected> rejected) {}

    private static Map<String, Integer> codes() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("default", 0);
        map.put("cement", 100);
        map.put("dirt", 200);
        map.put("mud", 400);
        map.put("sand", 500);
        map.put("grass", 600);
        map.put("gravel", 700);
        map.put("ice", 800);
        map.put("snow", 900);
        map.put("metal", 1000);
        map.put("wood", 1100);
        map.put("rocks", 1200);
        return Collections.unmodifiableMap(map);
    }

    public static Srf parseSrf(byte[] input) {
        return parseSrf(Windows1252.decode(input));
    }

    public static Srf parseSrf(String input) {
        int nul = input.indexOf('\0');
        List<String> lines = SitFile.toLines(nul < 0 ? input : input.substring(0, nul));
        Map<String, String> materials = new LinkedHashMap<>();
        Map<String, String> byLower = new HashMap<>();
        List<SrfRejected> rejected = new ArrayList<>();
        String fallback = null;
        int accepted = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = Js.trim(lines.get(i));
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue;
            int eq = line.indexOf('=');
            String name = eq < 0 ? "" : Js.trim(line.substring(0, eq));
            String type = eq < 0 ? "" : Js.lower(Js.trim(line.substring(eq + 1)));
            String reason = eq < 0 ? "no '='"
                    : name.isEmpty() || type.isEmpty() ? "empty name or type"
                    : type.equals("water") || type.equals("water2") ? type + " is not allowed on a mesh (a mesh never sinks you)"
                    : !isType(type) ? "unknown type '" + type + "'"
                    : accepted >= SRF_MAX_LINES ? "more than " + SRF_MAX_LINES + " material lines" : null;
            if (reason != null) {
                rejected.add(new SrfRejected(i + 1, lines.get(i), reason));
                continue;
            }
            accepted++;
            if (name.equals("*")) {
                fallback = type;
                continue;
            }
            String previous = byLower.put(Js.lower(name), name);
            if (previous != null) materials.remove(previous);
            // The TypeScript stores into a plain object, where this name sets nothing.
            if (!name.equals("__proto__")) materials.put(name, type);
        }
        return new Srf(objectOrder(materials), fallback, rejected);
    }

    /** {@code type in SRF_TYPE_CODES}, which in JavaScript also finds the two lower-case names every object inherits. */
    private static boolean isType(String type) {
        return SRF_TYPE_CODES.containsKey(type) || type.equals("constructor") || type.equals("__proto__");
    }

    /** A JavaScript object's key order: array indices ascending, then the rest as inserted. */
    static <V> Map<String, V> objectOrder(Map<String, V> map) {
        TreeMap<Long, String> indices = new TreeMap<>();
        for (String key : map.keySet()) {
            if (key.matches("0|[1-9][0-9]{0,9}") && Long.parseLong(key) < 0xFFFFFFFFL) indices.put(Long.parseLong(key), key);
        }
        Map<String, V> out = new LinkedHashMap<>();
        indices.values().forEach(key -> out.put(key, map.get(key)));
        map.forEach(out::putIfAbsent);
        return out;
    }

    /** The surface type of a model texture, or null (not a surface): its name, its stem, its first 15 characters, then {@code *}. */
    public static String srfTypeOf(Srf srf, String texture) {
        String want = Js.lower(texture);
        int dot = want.lastIndexOf('.');
        String stem = dot > 0 ? want.substring(0, dot) : want;
        for (String key : List.of(want, stem, want.substring(0, Math.min(15, want.length())))) {
            for (Map.Entry<String, String> e : srf.materials().entrySet()) if (Js.lower(e.getKey()).equals(key)) return e.getValue();
        }
        return srf.fallback();
    }

    /** The engine's code of a surface type, or null for a name outside the table. */
    public static Integer srfTypeCode(String type) {
        return SRF_TYPE_CODES.get(type);
    }
}

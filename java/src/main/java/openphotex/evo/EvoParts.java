package openphotex.evo;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import openphotex.internal.Js;
import openphotex.truck.TruckCommon;

/** 4x4 Evolution 2's parts list, {@code PARTS\PARTS.TXT}, and the body groups its parts add. Ports {@code src/evo/parts.ts}. */
public final class EvoParts {
    private EvoParts() {}

    /** {@code /^--- Part \d+ ---$/m}: JavaScript's line ends, which do not include Java's U+0085. */
    private static final Pattern SEPARATOR = Pattern.compile("(?<![^\\n\\r\\u2028\\u2029])--- Part [0-9]+ ---(?![^\\n\\r\\u2028\\u2029])");
    private static final Pattern SPACES = Pattern.compile(EvoFields.SPACE + "+");

    /**
     * One part.
     *
     * @param weightMod between -1 and 1 a share of the weight, otherwise pounds
     * @param models the body groups it adds, separated by spaces
     * @param fields every field as written, by label
     */
    public record EvoPart(
            String name, String code, String type, double cost, double aeroMod, double brakeMod, double cgMod, double tireCfMod,
            double torqueMod, double weightMod, String models, Map<String, String> fields) {}

    /** The groups of a vehicle's body that are drawn whatever parts it has, its axles and lamps included. */
    public static final List<String> EVO_BASE_GROUPS = List.of(
            "BEDCOVR", "BODY", "BUMPERF", "BUMPERR", "CLADFR", "CLADLT", "CLADRR", "CLADRT", "GLASSE", "MIRRORL", "MIRRORR", "UNDBODY",
            "WIPERLT", "WIPERRR", "WIPERRT", "XHAUST", "RFRACK", "SPARE", "SPARE2", "STEPS", "SUPPORT",
            "COCKPIT", "GLASSI",
            "AXLEF", "AXLEFL", "AXLER", "AXLERL",
            "LIGHTBC", "LIGHTBL", "LIGHTBR", "LIGHTFL", "LIGHTFR", "LIGHTHL", "LIGHTHR", "LIGHTRL", "LIGHTRR");

    /** The parts of a PARTS.TXT, in file order. Its text is true Latin-1, not windows-1252. */
    public static List<EvoPart> parseEvoParts(byte[] input) {
        return parseEvoParts(new String(input, StandardCharsets.ISO_8859_1));
    }

    /** {@link #parseEvoParts(byte[])} of text already decoded. */
    public static List<EvoPart> parseEvoParts(String input) {
        String[] blocks = SEPARATOR.split(input.replace("\r", ""), -1);
        List<EvoPart> parts = new ArrayList<>();
        for (int b = 1; b < blocks.length; b++) parts.add(part(blocks[b].split("\n", -1)));
        return parts;
    }

    private static EvoPart part(String[] lines) {
        Map<String, String> fields = new LinkedHashMap<>();
        // Labels and values alternate; the first line is the rest of the separator's line.
        for (int i = 1; i + 1 < lines.length; i += 2) {
            String label = Js.trim(lines[i]);
            if (label.isEmpty() || label.startsWith("signature")) break;
            TruckCommon.setField(fields, label, Js.trim(lines[i + 1]));
        }
        return new EvoPart(fields.getOrDefault("Name", ""), fields.getOrDefault("Code", ""), fields.getOrDefault("Type", ""),
                number(fields, "Cost"), number(fields, "Aero Mod"), number(fields, "Brake Mod"), number(fields, "CG Mod"),
                number(fields, "Tire CF Mod"), number(fields, "Torque Mod"), number(fields, "Weight Mod"),
                fields.getOrDefault("Models", ""), fields);
    }

    private static double number(Map<String, String> fields, String label) {
        double v = Js.number(fields.getOrDefault(label, ""));
        return Js.isFinite(v) ? v : 0;
    }

    /** The body groups that the parts fitted ({@code codes}, a .TRK's {@code stockParts}) add, upper case. */
    public static Set<String> evoFittedGroups(Collection<String> codes, List<EvoPart> parts) {
        Map<String, String> models = new HashMap<>();
        for (EvoPart part : parts) models.put(Js.lower(part.code()), part.models());
        Set<String> groups = new LinkedHashSet<>();
        for (String code : codes) {
            groups.addAll(Arrays.asList(SPACES.split(Js.upper(models.getOrDefault(Js.lower(Js.trim(code)), "")))));
        }
        groups.remove("");
        return groups;
    }

    /** Whether a body's group is drawn with those parts on ({@link #evoFittedGroups}). A group the game does not know never is. */
    public static boolean evoGroupDrawn(String group, Set<String> fitted) {
        String name = Js.upper(group);
        return EVO_BASE_GROUPS.contains(name) || fitted.contains(name);
    }
}

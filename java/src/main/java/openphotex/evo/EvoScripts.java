package openphotex.evo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.internal.Js;

/**
 * 4x4 Evolution 2's track scripts, {@code SCRIPTS\<track>.SC}. A line is one rule: conditions joined by {@code &&} or
 * {@code &}, {@code ->}, then actions separated by {@code ;}. Without an arrow it is actions only; {@code //} starts a
 * comment. Ports {@code src/evo/script.ts}.
 */
public final class EvoScripts {
    private EvoScripts() {}

    private static final Pattern FLAG = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern CALL = Pattern.compile("([A-Za-z_][A-Za-z0-9_]*)" + EvoFields.SPACE + "*\\((.*)\\)", Pattern.DOTALL);

    /** A call; quoted arguments are without their quotes. */
    public record EvoScriptCall(String name, List<String> args) {}

    /** A condition: either {@code call} or the name of a {@code flag}, the other is null. */
    public record EvoScriptCondition(boolean negate, EvoScriptCall call, String flag) {}

    /** A rule; {@code line} counts from 1. */
    public record EvoScriptRule(List<EvoScriptCondition> conditions, List<EvoScriptCall> actions, int line) {}

    public record EvoScript(String sourceName, List<EvoScriptRule> rules, List<String> warnings) {}

    public static EvoScript parseEvoScript(byte[] bytes, String sourceName) {
        List<EvoScriptRule> rules = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        int number = 0;
        for (String raw : EvoText.splitEvoLines(bytes)) {
            number++;
            int comment = indexOutsideQuotes(raw, "//");
            String text = Js.trim(comment < 0 ? raw : raw.substring(0, comment));
            if (text.isEmpty()) continue;
            int arrow = indexOutsideQuotes(text, "->");
            List<EvoScriptCondition> conditions = new ArrayList<>();
            for (String part : splitOutside(arrow < 0 ? "" : text.substring(0, arrow), '&')) {
                boolean negate = part.startsWith("!");
                String body = negate ? Js.trim(part.substring(1)) : part;
                EvoScriptCall call = parseCall(body);
                if (call != null) conditions.add(new EvoScriptCondition(negate, call, null));
                else if (FLAG.matcher(body).matches()) conditions.add(new EvoScriptCondition(negate, null, body));
                else warnings.add(sourceName + ":" + number + ": unreadable condition \"" + part + "\"");
            }
            List<EvoScriptCall> actions = new ArrayList<>();
            for (String part : splitOutside(arrow < 0 ? text : text.substring(arrow + 2), ';')) {
                EvoScriptCall call = parseCall(part);
                if (call != null) actions.add(call);
                else warnings.add(sourceName + ":" + number + ": unreadable action \"" + part + "\"");
            }
            if (!actions.isEmpty()) rules.add(new EvoScriptRule(conditions, actions, number));
        }
        return new EvoScript(sourceName, rules, warnings);
    }

    /** The trimmed, non-empty parts of {@code text} between separators outside quotes and brackets; {@code &&} counts as one. */
    private static List<String> splitOutside(String text, char separator) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        boolean quoted = false;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                quoted = !quoted;
            } else if (quoted) {
                continue;
            } else if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (depth == 0 && c == separator) {
                parts.add(Js.trim(text.substring(start, i)));
                if (c == '&' && text.startsWith("&", i + 1)) i++;
                start = i + 1;
            }
        }
        parts.add(Js.trim(text.substring(start)));
        parts.removeIf(String::isEmpty);
        return parts;
    }

    private static EvoScriptCall parseCall(String text) {
        Matcher m = CALL.matcher(Js.trim(text));
        if (!m.matches()) return null;
        return new EvoScriptCall(m.group(1), splitOutside(m.group(2), ',').stream().map(EvoText::evoUnquote).toList());
    }

    /** Where {@code mark} first stands outside quotes, or -1. */
    private static int indexOutsideQuotes(String line, String mark) {
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            if (line.charAt(i) == '"') quoted = !quoted;
            else if (!quoted && line.startsWith(mark, i)) return i;
        }
        return -1;
    }
}

package openphotex.fly;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import openphotex.OpenPhotexException;
import openphotex.Windows1252;
import openphotex.internal.Js;

/**
 * Fly!'s tagged text, shared by the scenery manifests ({@code .SCF}), the object placement files ({@code SCENERY.Sxx})
 * and the sectional chart descriptions ({@code .MAP}). Ports {@code src/fly/tagged.ts}; see also {@code docs/FLY.md}.
 */
public final class FlyTagged {
    private FlyTagged() {}

    /**
     * One tag, its value lines and the blocks that belong to it.
     *
     * @param tag the four characters between the brackets, trailing spaces removed
     */
    public record FlyTag(String tag, List<String> values, List<List<FlyTag>> blocks) {
        private FlyTag(String tag) {
            this(tag, new ArrayList<>(), new ArrayList<>());
        }

        /** The value at {@code index}, or null. */
        String value(int index) {
            return index < values.size() ? values.get(index) : null;
        }
    }

    /** JavaScript's {@code \s}, which Java's is a part of. */
    static final String SPACE = "[\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]";

    /** Degrees, minutes, optional seconds and a hemisphere, in any of Fly!'s three spellings. */
    private static final Pattern ANGLE = Pattern.compile(
            "([0-9]+)_+([0-9]+(?:\\.[0-9]+)?)_*'?_*(?:([0-9]+(?:\\.[0-9]+)?)_*\"?)?_*([NSEW])".replace("_", SPACE), Pattern.CASE_INSENSITIVE);

    /** {@link #parseFlyTagged(String, String)} of a file's bytes. */
    public static List<FlyTag> parseFlyTagged(byte[] bytes, String sourceName) {
        return parseFlyTagged(Windows1252.decode(bytes), sourceName);
    }

    /**
     * Reads tagged text into its tags, unwrapping the block the whole file sits in.
     *
     * @param sourceName for the error message
     */
    public static List<FlyTag> parseFlyTagged(String text, String sourceName) {
        List<FlyTag> top = new ArrayList<>();
        // The lists of the open blocks, innermost last.
        List<List<FlyTag>> stack = new ArrayList<>(List.of(top));
        for (String line : textLines(text)) {
            List<FlyTag> list = stack.get(stack.size() - 1);
            FlyTag last = list.isEmpty() ? null : list.get(list.size() - 1);
            String tag = tagOf(line);
            if (tag == null) {
                if (last != null) last.values().add(line);
            } else if (tag.equals("bgno")) {
                // A block belongs to the tag before it; one with nothing in front gets an anonymous owner.
                if (last == null) {
                    last = new FlyTag("");
                    list.add(last);
                }
                List<FlyTag> block = new ArrayList<>();
                last.blocks().add(block);
                stack.add(block);
            } else if (tag.equals("endo")) {
                if (stack.size() == 1) throw OpenPhotexException.error(sourceName + ": <endo> without a matching <bgno>");
                stack.remove(stack.size() - 1);
            } else {
                list.add(new FlyTag(tag));
            }
        }
        if (top.size() == 1 && top.get(0).tag().isEmpty() && top.get(0).blocks().size() == 1) return top.get(0).blocks().get(0);
        return top;
    }

    /** The tag a line starts with, trailing spaces removed, or null. */
    private static String tagOf(String line) {
        if (line.length() < 6 || line.charAt(0) != '<' || line.charAt(5) != '>') return null;
        String tag = line.substring(1, 5);
        if (tag.indexOf('\u2028') >= 0 || tag.indexOf('\u2029') >= 0) return null;
        int end = 4;
        while (end > 0 && Js.isWhitespace(tag.charAt(end - 1))) end--;
        return tag.substring(0, end);
    }

    /** The lines, trimmed, blank ones left out. */
    static List<String> textLines(String text) {
        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\r\n|\r|\n")) {
            String line = Js.trim(raw);
            if (!line.isEmpty()) lines.add(line);
        }
        return lines;
    }

    /** The first tag named {@code tag}, or null. */
    public static FlyTag flyTag(List<FlyTag> tags, String tag) {
        for (FlyTag t : tags) {
            if (t.tag().equals(tag)) return t;
        }
        return null;
    }

    /** Every tag named {@code tag}, in file order. */
    public static List<FlyTag> flyTags(List<FlyTag> tags, String tag) {
        return tags.stream().filter(t -> t.tag().equals(tag)).toList();
    }

    /**
     * A latitude or longitude ({@code 36 43 17.33 N}, {@code 37 54'43.8401"N} or {@code 34 17'N}) in signed decimal
     * degrees, south and west negative; null for anything else.
     */
    public static Double parseFlyAngle(String text) {
        Matcher m = ANGLE.matcher(Js.trim(text));
        if (!m.matches()) return null;
        double seconds = m.group(3) == null ? 0 : Js.number(m.group(3));
        double degrees = Js.number(m.group(1)) + Js.number(m.group(2)) / 60 + seconds / 3600;
        return "SWsw".contains(m.group(4)) ? -degrees : degrees;
    }
}

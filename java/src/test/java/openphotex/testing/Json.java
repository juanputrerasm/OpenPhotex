package openphotex.testing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A small JSON reader for the fixtures: maps, lists, strings, doubles, booleans and null. */
final class Json {
    private final String s;
    private int at;

    private Json(String s) {
        this.s = s;
    }

    static Object parse(String text) {
        Json json = new Json(text);
        Object value = json.value();
        json.space();
        if (json.at != text.length()) throw json.bad();
        return value;
    }

    private IllegalArgumentException bad() {
        return new IllegalArgumentException("Bad JSON at character " + at);
    }

    private void space() {
        while (at < s.length() && s.charAt(at) <= ' ') at++;
    }

    private char next() {
        space();
        if (at >= s.length()) throw bad();
        return s.charAt(at);
    }

    private Object value() {
        switch (next()) {
            case '{': {
                Map<String, Object> map = new LinkedHashMap<>();
                at++;
                if (next() == '}') {
                    at++;
                    return map;
                }
                while (true) {
                    if (next() != '"') throw bad();
                    String key = string();
                    if (next() != ':') throw bad();
                    at++;
                    map.put(key, value());
                    char c = next();
                    at++;
                    if (c == '}') return map;
                    if (c != ',') throw bad();
                }
            }
            case '[': {
                List<Object> list = new ArrayList<>();
                at++;
                if (next() == ']') {
                    at++;
                    return list;
                }
                while (true) {
                    list.add(value());
                    char c = next();
                    at++;
                    if (c == ']') return list;
                    if (c != ',') throw bad();
                }
            }
            case '"':
                return string();
            case 't':
                return word("true", true);
            case 'f':
                return word("false", false);
            case 'n':
                return word("null", null);
            default: {
                int from = at;
                boolean whole = true;
                while (at < s.length() && "+-.eE0123456789".indexOf(s.charAt(at)) >= 0) {
                    char c = s.charAt(at++);
                    if (c == '.' || c == 'e' || c == 'E') whole = false;
                }
                if (at == from) throw bad();
                String number = s.substring(from, at);
                return whole && number.length() < 16 ? (Double) (double) Long.parseLong(number) : Double.valueOf(number);
            }
        }
    }

    private Object word(String word, Object value) {
        if (!s.startsWith(word, at)) throw bad();
        at += word.length();
        return value;
    }

    private String string() {
        int from = ++at;
        StringBuilder out = null;
        while (true) {
            char c = s.charAt(at++);
            if (c == '"') return out == null ? s.substring(from, at - 1) : out.toString();
            if (c != '\\') {
                if (out != null) out.append(c);
                continue;
            }
            if (out == null) out = new StringBuilder(s.substring(from, at - 1));
            char e = s.charAt(at++);
            switch (e) {
                case 'n' -> out.append('\n');
                case 't' -> out.append('\t');
                case 'r' -> out.append('\r');
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'u' -> {
                    out.append((char) Integer.parseInt(s.substring(at, at + 4), 16));
                    at += 4;
                }
                default -> out.append(e);
            }
        }
    }
}

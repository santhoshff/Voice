package dev.stardive.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Just enough JSON, so the core has no dependencies and runs in plain JVM tests. */
public final class Json {
    private final String s;
    private int i, depth;

    private Json(String s) { this.s = s; }

    public static Object parse(String text) {
        Json p = new Json(text);
        Object v = p.value();
        p.space();
        if (p.i != text.length()) throw new IllegalArgumentException("trailing data in JSON");
        return v;
    }

    /** Builds an ordered object from key, value pairs. */
    public static Map<String, Object> obj(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
        return m;
    }

    public static String write(Object v) {
        StringBuilder b = new StringBuilder();
        write(v, b);
        return b.toString();
    }

    private static void write(Object v, StringBuilder b) {
        if (v instanceof String) {
            b.append('"');
            for (char c : ((String) v).toCharArray()) {
                if (c == '"' || c == '\\') b.append('\\').append(c);
                else if (c < 32) b.append(String.format("\\u%04x", (int) c));
                else b.append(c);
            }
            b.append('"');
        } else if (v instanceof Map) {
            b.append('{');
            String comma = "";
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                b.append(comma);
                write(e.getKey(), b);
                b.append(':');
                write(e.getValue(), b);
                comma = ",";
            }
            b.append('}');
        } else if (v instanceof List) {
            b.append('[');
            String comma = "";
            for (Object o : (List<?>) v) {
                b.append(comma);
                write(o, b);
                comma = ",";
            }
            b.append(']');
        } else {
            b.append(String.valueOf(v));
        }
    }

    private void space() {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
    }

    private char peek() {
        space();
        if (i >= s.length()) throw new IllegalArgumentException("unexpected end of JSON");
        return s.charAt(i);
    }

    private Object value() {
        if (++depth > 64) throw new IllegalArgumentException("JSON nested too deeply");
        try {
            char c = peek();
            if (c == '{') {
                i++;
                Map<String, Object> m = new LinkedHashMap<>();
                while (peek() != '}') {
                    String key = string();
                    if (peek() != ':') throw new IllegalArgumentException("expected ':'");
                    i++;
                    m.put(key, value());
                    if (peek() == ',') i++;
                    else if (peek() != '}') throw new IllegalArgumentException("expected ','");
                }
                i++;
                return m;
            }
            if (c == '[') {
                i++;
                List<Object> l = new ArrayList<>();
                while (peek() != ']') {
                    l.add(value());
                    if (peek() == ',') i++;
                    else if (peek() != ']') throw new IllegalArgumentException("expected ','");
                }
                i++;
                return l;
            }
            if (c == '"') return string();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            int start = i;
            while (i < s.length() && "+-.eE0123456789".indexOf(s.charAt(i)) >= 0) i++;
            return Double.parseDouble(s.substring(start, i));
        } finally {
            depth--;
        }
    }

    private String string() {
        if (peek() != '"') throw new IllegalArgumentException("expected a string");
        i++;
        StringBuilder b = new StringBuilder();
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            char e = s.charAt(i++);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                default: b.append(e);
            }
        }
        throw new IllegalArgumentException("unterminated string");
    }
}

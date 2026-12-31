package dev.swinginweb;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Minimal JSON support: parses flat JSON objects ({"k": v, ...}) where values are
 * strings, numbers, booleans or null, and builds small flat objects for the
 * server-to-client metadata messages. No external dependencies on purpose.
 */
final class MiniJson {

    private MiniJson() {
    }

    static Map<String, Object> parse(String json) {
        Map<String, Object> out = new LinkedHashMap<>();
        int i = skipWs(json, 0);
        if (i >= json.length() || json.charAt(i) != '{') {
            throw new IllegalArgumentException("expected '{' at " + i);
        }
        i++;
        i = skipWs(json, i);
        if (i < json.length() && json.charAt(i) == '}') {
            return out;
        }
        while (true) {
            i = skipWs(json, i);
            if (i >= json.length() || json.charAt(i) != '"') {
                throw new IllegalArgumentException("expected string key at " + i);
            }
            int[] p = {i};
            String key = readString(json, p);
            i = p[0];
            i = skipWs(json, i);
            if (i >= json.length() || json.charAt(i) != ':') {
                throw new IllegalArgumentException("expected ':' at " + i);
            }
            i = skipWs(json, i + 1);
            Object value = readValue(json, i);
            // recompute position by re-reading (cheap for tiny messages)
            i = valueEnd(json, i);
            out.put(key, value);
            i = skipWs(json, i);
            if (i < json.length() && json.charAt(i) == ',') {
                i++;
                continue;
            }
            if (i < json.length() && json.charAt(i) == '}') {
                return out;
            }
            throw new IllegalArgumentException("expected ',' or '}' at " + i);
        }
    }

    private static Object readValue(String s, int i) {
        if (i >= s.length()) {
            throw new IllegalArgumentException("unexpected end of input");
        }
        char c = s.charAt(i);
        if (c == '"') {
            int[] p = {i};
            return readString(s, p);
        }
        if (c == 't' && s.startsWith("true", i)) {
            return Boolean.TRUE;
        }
        if (c == 'f' && s.startsWith("false", i)) {
            return Boolean.FALSE;
        }
        if (c == 'n' && s.startsWith("null", i)) {
            return null;
        }
        // number
        int j = i;
        if (j < s.length() && (s.charAt(j) == '-' || s.charAt(j) == '+')) {
            j++;
        }
        boolean dot = false;
        while (j < s.length()) {
            char d = s.charAt(j);
            if (d >= '0' && d <= '9') {
                j++;
            } else if (d == '.' && !dot) {
                dot = true;
                j++;
            } else if ((d == 'e' || d == 'E') && j > i) {
                dot = true; // mark exponent so valueEnd stops correctly
                j++;
                if (j < s.length() && (s.charAt(j) == '+' || s.charAt(j) == '-')) {
                    j++;
                }
            } else {
                break;
            }
        }
        String num = s.substring(i, j);
        if (num.isEmpty() || num.equals("-") || num.equals("+")) {
            throw new IllegalArgumentException("invalid number at " + i);
        }
        return Double.parseDouble(num);
    }

    private static int valueEnd(String s, int i) {
        if (i >= s.length()) {
            return i;
        }
        char c = s.charAt(i);
        if (c == '"') {
            int[] p = {i};
            readString(s, p);
            return p[0];
        }
        if (s.startsWith("true", i)) {
            return i + 4;
        }
        if (s.startsWith("false", i)) {
            return i + 5;
        }
        if (s.startsWith("null", i)) {
            return i + 4;
        }
        int j = i;
        while (j < s.length()) {
            char d = s.charAt(j);
            if ((d >= '0' && d <= '9') || d == '.' || d == 'e' || d == 'E' || d == '+' || d == '-') {
                j++;
            } else {
                break;
            }
        }
        return j;
    }

    private static String readString(String s, int[] p) {
        int i = p[0];
        char c = s.charAt(i);
        if (c != '"') {
            throw new IllegalArgumentException("expected '\"' at " + i);
        }
        i++;
        StringBuilder sb = new StringBuilder();
        while (i < s.length()) {
            char d = s.charAt(i++);
            if (d == '"') {
                p[0] = i;
                return sb.toString();
            }
            if (d == '\\') {
                if (i >= s.length()) {
                    throw new IllegalArgumentException("bad escape at end");
                }
                char e = s.charAt(i++);
                switch (e) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (i + 4 > s.length()) {
                            throw new IllegalArgumentException("bad unicode escape");
                        }
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                    }
                    default -> throw new IllegalArgumentException("invalid escape \\" + e);
                }
            } else {
                sb.append(d);
            }
        }
        throw new IllegalArgumentException("unterminated string");
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    /** Build a flat JSON object from alternating key/value pairs. */
    static String object(Object... kv) {
        if (kv.length % 2 != 0) {
            throw new IllegalArgumentException("odd number of arguments");
        }
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append('"').append(esc(String.valueOf(kv[i]))).append("\":");
            Object v = kv[i + 1];
            if (v == null) {
                sb.append("null");
            } else if (v instanceof Number || v instanceof Boolean) {
                sb.append(v);
            } else {
                sb.append('"').append(esc(String.valueOf(v))).append('"');
            }
        }
        return sb.append('}').toString();
    }

    static String esc(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }
}
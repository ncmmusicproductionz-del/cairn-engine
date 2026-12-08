/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal, dependency-free JSON parser.
 * Produces: Map<String,Object> (ordered), List<Object>, String, Double, Boolean, or Json.NULL.
 * Errors report line and column so pack authors can find mistakes quickly.
 */
public final class Json {

    /** Sentinel for JSON null (so maps can distinguish "absent" from "null"). */
    public static final Object NULL = new Object() {
        @Override public String toString() { return "null"; }
    };

    private final String src;
    private int pos;

    private Json(String src) { this.src = src; }

    public static Object parse(String text) {
        Json p = new Json(text);
        p.skipWs();
        Object v = p.readValue();
        p.skipWs();
        if (p.pos != p.src.length()) throw p.error("Unexpected trailing content");
        return v;
    }

    public static JsonView parseView(String text, String sourceName) {
        return new JsonView(parse(text), sourceName, "$");
    }

    private Object readValue() {
        if (pos >= src.length()) throw error("Unexpected end of input");
        char c = src.charAt(pos);
        return switch (c) {
            case '{' -> readObject();
            case '[' -> readArray();
            case '"' -> readString();
            case 't' -> literal("true", Boolean.TRUE);
            case 'f' -> literal("false", Boolean.FALSE);
            case 'n' -> literal("null", NULL);
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) yield readNumber();
                throw error("Unexpected character '" + c + "'");
            }
        };
    }

    private Map<String, Object> readObject() {
        Map<String, Object> map = new LinkedHashMap<>();
        pos++; // {
        skipWs();
        if (peek() == '}') { pos++; return map; }
        while (true) {
            skipWs();
            if (peek() != '"') throw error("Expected string key");
            String key = readString();
            skipWs();
            expect(':');
            skipWs();
            if (map.containsKey(key)) throw error("Duplicate key \"" + key + "\"");
            map.put(key, readValue());
            skipWs();
            char c = next();
            if (c == '}') return map;
            if (c != ',') throw error("Expected ',' or '}'");
        }
    }

    private List<Object> readArray() {
        List<Object> list = new ArrayList<>();
        pos++; // [
        skipWs();
        if (peek() == ']') { pos++; return list; }
        while (true) {
            skipWs();
            list.add(readValue());
            skipWs();
            char c = next();
            if (c == ']') return list;
            if (c != ',') throw error("Expected ',' or ']'");
        }
    }

    private String readString() {
        pos++; // opening quote
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (pos >= src.length()) throw error("Unterminated string");
            char c = src.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                char e = next();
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
                        if (pos + 4 > src.length()) throw error("Bad unicode escape");
                        sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                        pos += 4;
                    }
                    default -> throw error("Bad escape '\\" + e + "'");
                }
            } else {
                if (c < 0x20) throw error("Control character in string");
                sb.append(c);
            }
        }
    }

    private Double readNumber() {
        int start = pos;
        if (peek() == '-') pos++;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') pos++;
            else break;
        }
        try {
            return Double.parseDouble(src.substring(start, pos));
        } catch (NumberFormatException ex) {
            pos = start;
            throw error("Malformed number");
        }
    }

    private Object literal(String word, Object value) {
        if (!src.startsWith(word, pos)) throw error("Expected '" + word + "'");
        pos += word.length();
        return value;
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') { pos++; continue; }
            // Allow // line comments in pack files for author convenience.
            if (c == '/' && pos + 1 < src.length() && src.charAt(pos + 1) == '/') {
                while (pos < src.length() && src.charAt(pos) != '\n') pos++;
                continue;
            }
            break;
        }
    }

    private char peek() { return pos < src.length() ? src.charAt(pos) : '\0'; }

    private char next() {
        if (pos >= src.length()) throw error("Unexpected end of input");
        return src.charAt(pos++);
    }

    private void expect(char c) {
        if (next() != c) { pos--; throw error("Expected '" + c + "'"); }
    }

    private JsonException error(String msg) {
        int line = 1, col = 1;
        for (int i = 0; i < Math.min(pos, src.length()); i++) {
            if (src.charAt(i) == '\n') { line++; col = 1; } else col++;
        }
        return new JsonException(msg + " at line " + line + ", column " + col);
    }

    public static final class JsonException extends RuntimeException {
        public JsonException(String msg) { super(msg); }
    }
}

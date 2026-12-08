/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.json;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Typed, path-aware accessor over parsed JSON. Every error message names the
 * file and JSON path (e.g. "mypack/cairn-pack.json $.models.sofa.lods[1].mesh")
 * so pack authors see exactly what's wrong.
 */
public final class JsonView {

    private final Object node;
    private final String source;
    private final String path;

    public JsonView(Object node, String source, String path) {
        this.node = node;
        this.source = source;
        this.path = path;
    }

    public String path() { return path; }
    public String source() { return source; }
    public Object raw() { return node; }

    public boolean isObject() { return node instanceof Map; }
    public boolean isArray() { return node instanceof List; }
    public boolean isString() { return node instanceof String; }
    public boolean isNumber() { return node instanceof Double; }

    @SuppressWarnings("unchecked")
    private Map<String, Object> obj() {
        if (!(node instanceof Map)) throw fail("expected an object");
        return (Map<String, Object>) node;
    }

    @SuppressWarnings("unchecked")
    private List<Object> arr() {
        if (!(node instanceof List)) throw fail("expected an array");
        return (List<Object>) node;
    }

    public boolean has(String key) {
        Object v = obj().get(key);
        return v != null && v != Json.NULL;
    }

    public JsonView get(String key) {
        Object v = obj().get(key);
        if (v == null || v == Json.NULL) throw new SchemaException(source, path + "." + key, "is required");
        return new JsonView(v, source, path + "." + key);
    }

    public JsonView opt(String key) {
        Object v = isObject() ? obj().get(key) : null;
        if (v == null || v == Json.NULL) return null;
        return new JsonView(v, source, path + "." + key);
    }

    public List<String> keys() {
        return new ArrayList<>(obj().keySet());
    }

    public int size() { return arr().size(); }

    public JsonView at(int i) {
        return new JsonView(arr().get(i), source, path + "[" + i + "]");
    }

    public List<JsonView> items() {
        List<Object> a = arr();
        List<JsonView> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++) out.add(new JsonView(a.get(i), source, path + "[" + i + "]"));
        return out;
    }

    public List<JsonView> itemsOrEmpty() {
        return node == null ? Collections.emptyList() : items();
    }

    public String asString() {
        if (!(node instanceof String s)) throw fail("expected a string");
        return s;
    }

    public double asDouble() {
        if (!(node instanceof Double d)) throw fail("expected a number");
        return d;
    }

    public float asFloat() { return (float) asDouble(); }

    public int asInt() {
        double d = asDouble();
        if (d != Math.rint(d)) throw fail("expected an integer");
        return (int) d;
    }

    public boolean asBool() {
        if (!(node instanceof Boolean b)) throw fail("expected true or false");
        return b;
    }

    public float[] asFloats(int expectedLen) {
        List<JsonView> it = items();
        if (it.size() != expectedLen) throw fail("expected an array of " + expectedLen + " numbers");
        float[] out = new float[expectedLen];
        for (int i = 0; i < expectedLen; i++) out[i] = it.get(i).asFloat();
        return out;
    }

    public List<String> asStrings() {
        List<String> out = new ArrayList<>();
        for (JsonView v : items()) out.add(v.asString());
        return out;
    }

    // ---- defaults helpers ----
    public String optString(String key, String def) { JsonView v = opt(key); return v == null ? def : v.asString(); }
    public float optFloat(String key, float def) { JsonView v = opt(key); return v == null ? def : v.asFloat(); }
    public int optInt(String key, int def) { JsonView v = opt(key); return v == null ? def : v.asInt(); }
    public boolean optBool(String key, boolean def) { JsonView v = opt(key); return v == null ? def : v.asBool(); }
    public float[] optFloats(String key, float[] def) { JsonView v = opt(key); return v == null ? def : v.asFloats(def.length); }

    public <E extends Enum<E>> E asEnum(Class<E> type) {
        String s = asString();
        for (E e : type.getEnumConstants()) {
            if (e.name().equalsIgnoreCase(s)) return e;
        }
        StringBuilder allowed = new StringBuilder();
        for (E e : type.getEnumConstants()) {
            if (allowed.length() > 0) allowed.append(", ");
            allowed.append(e.name().toLowerCase());
        }
        throw fail("must be one of: " + allowed);
    }

    public <E extends Enum<E>> E optEnum(String key, Class<E> type, E def) {
        JsonView v = opt(key);
        return v == null ? def : v.asEnum(type);
    }

    public SchemaException fail(String msg) {
        return new SchemaException(source, path, msg);
    }

    /** Thrown for any pack/schema problem; message is author-friendly. */
    public static final class SchemaException extends RuntimeException {
        public SchemaException(String source, String path, String msg) {
            super(source + " " + path + ": " + msg);
        }
    }
}

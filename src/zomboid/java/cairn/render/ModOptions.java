package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Options mods put on the MOD OPTIONS screen (Options > Mod options, and the pause menu): tick boxes,
 * sliders, lists, keys and buttons, a page per mod. Zomboid mods fill it through PZAPI.ModOptions;
 * Cairn mods can call it directly. Choices are kept in mods/modoptions.txt.
 */
public final class ModOptions {
    private ModOptions() {}

    public static final class Option {
        /** title, description, separator, space, tickbox, slider, combo, keybind, button, text, color */
        public final String type, id, name;
        public String tooltip = "";
        /** Boolean (tickbox), Double (slider, keybind: the game's key number), Double 1-based (combo), String (text). */
        public Object value;
        public double min, max = 1, step = 1;
        public final List<String> items = new ArrayList<>();
        public boolean enabled = true;
        public Runnable onClick, onChange;
        Page page;
        Option(String type, String id, String name) { this.type = type; this.id = id; this.name = name == null ? "" : name; }
        public void set(Object v) {
            value = v;
            changed(this);
        }
    }

    public static final class Page {
        public final String id, name;
        public final List<Option> options = new ArrayList<>();
        /** Called after any change on the page (Zomboid's options.apply). */
        public Runnable onApply;
        Page(String id, String name) { this.id = id; this.name = name; }
    }

    public static final List<Page> pages = new ArrayList<>();
    /** How a key number shows (set by the Lua runtime: Zomboid's key numbers to names). */
    public static java.util.function.Function<Object, String> keyLabel = v -> String.valueOf(v);
    /** A pressed GLFW key as the value a keybind option keeps (set by the Lua runtime). */
    public static java.util.function.IntFunction<Object> keyFromGlfw = k -> (double) k;

    private static Properties saved;

    /** A mod's page, made the first time (the same page if the mod asks again). */
    public static synchronized Page page(String id, String name) {
        for (Page p : pages) if (p.id.equals(id)) return p;
        Page p = new Page(id, name == null || name.isBlank() ? id : name);
        pages.add(p);
        return p;
    }

    /** Adds a line to a page; a value saved from last time replaces the mod's default. */
    public static synchronized Option add(Page p, String type, String id, String name, Object defaultValue) {
        Option o = new Option(type, id, name);
        o.page = p;
        o.value = defaultValue;
        p.options.add(o);
        String k = key(o);
        if (k != null && saved().containsKey(k)) {
            String v = saved().getProperty(k);
            try {
                switch (type) {
                    case "tickbox" -> o.value = Boolean.parseBoolean(v);
                    case "slider", "keybind", "combo" -> o.value = Double.parseDouble(v);
                    case "text" -> o.value = v;
                    default -> { }
                }
            } catch (NumberFormatException ignored) { }
        }
        return o;
    }

    /** After a combo's items are added: a saved choice beyond the list falls back to the default. */
    public static void check(Option o) {
        if (o.type.equals("combo") && o.value instanceof Double d && (d < 1 || d > Math.max(1, o.items.size()))) o.value = 1.0;
    }

    static String key(Option o) { return o.id == null || o.id.isEmpty() ? null : o.page.id + "." + o.id; }

    static void changed(Option o) {
        String k = key(o);
        if (k != null && o.value != null && !o.type.equals("button")) { saved().setProperty(k, String.valueOf(o.value)); save(); }
        run(o.onChange);
        if (o.page != null) run(o.page.onApply);
    }
    static void run(Runnable r) {
        if (r == null) return;
        try { r.run(); }
        catch (RuntimeException | StackOverflowError e) { System.out.println("mod option: " + e); Cairn.toast("That mod option failed: " + e.getMessage()); }
    }

    private static Path file() { return Mods.dir == null ? Path.of("modoptions.txt") : Mods.dir.resolve("modoptions.txt"); }
    private static Properties saved() {
        if (saved == null) {
            saved = new Properties();
            try { if (Files.isRegularFile(file())) try (var r = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) { saved.load(r); } }
            catch (Exception e) { System.out.println("mod options not read: " + e); }
        }
        return saved;
    }
    private static void save() {
        try (var w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) { saved().store(w, "Cairn360 mod options"); }
        catch (Exception e) { System.out.println("mod options not saved: " + e); }
    }

    /** For tests and Cairn mods: every page's values. */
    public static Map<String, Object> values() {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Page p : pages) for (Option o : p.options) if (o.id != null && !o.id.isEmpty()) m.put(p.id + "." + o.id, o.value);
        return m;
    }
}

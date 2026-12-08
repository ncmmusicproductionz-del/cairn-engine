package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zomboid's sandbox settings, which many mods read as SandboxVars.Something.
 * World options: the game's own (zombie count, day length, loot, zombie lore...), read at run time from the game's
 * Apocalypse preset and named from its Sandbox translation file. Sandbox options: each enabled mod's
 * media/sandbox-options.txt. Both show as pages on their own screens and keep their values between sessions;
 * the Lua runtime copies them into SandboxVars and answers getSandboxOptions() from them.
 */
public final class SandboxOpts {
    private SandboxOpts() {}

    public static final List<ModOptions.Page> world = new ArrayList<>(), mods = new ArrayList<>();
    /** Where each option lives in SandboxVars: {group, name} or {name} at the top. */
    public static final Map<ModOptions.Option, String[]> path = new LinkedHashMap<>();
    public static final Map<String, ModOptions.Option> byName = new HashMap<>();
    /** Set by the Lua runtime: a value changed, put it in SandboxVars. */
    public static java.util.function.BiConsumer<String[], Object> onSet = (p, v) -> { };
    /** Set by the Lua runtime: a translation key to its text (the mod's own translation files). */
    public static java.util.function.Function<String, String> text = k -> k;
    static boolean loaded;
    /** Set by the Lua runtime: copy everything into SandboxVars now (run after load, before mods start). */
    public static Runnable afterLoad = () -> { };
    static Map<String, String> gameText = new HashMap<>();

    public static synchronized void load(Path gameMedia, List<Path> modRoots) {
        world.clear(); mods.clear(); path.clear(); byName.clear();
        loaded = true;
        try { readGameText(gameMedia); readWorld(gameMedia); } catch (Exception e) { System.out.println("world options: " + e); }
        for (Path root : modRoots) {
            try (var st = Files.walk(root, 5)) {
                for (Path f : st.filter(p -> p.getFileName().toString().equalsIgnoreCase("sandbox-options.txt")).toList()) readMod(f);
            } catch (Exception e) { System.out.println("sandbox options in " + root + ": " + e); }
        }
        int n = 0; for (ModOptions.Page p : mods) n += p.options.size();
        int w = 0; for (ModOptions.Page p : world) w += p.options.size();
        try { afterLoad.run(); } catch (Throwable e) { System.out.println("sandbox into SandboxVars: " + e); }
        if (System.getProperty("cairn.sandboxcheck") != null) for (ModOptions.Page p : concat()) {
            StringBuilder b = new StringBuilder("CHECK page " + p.name + ":");
            for (int i = 0; i < Math.min(4, p.options.size()); i++) { ModOptions.Option o = p.options.get(i); b.append(" [").append(o.name).append(" = ").append(o.type.equals("combo") && !o.items.isEmpty() ? o.items.get(Math.max(0, Math.min(o.items.size() - 1, (int) Math.round((Double) o.value) - 1))) : o.value).append("]"); }
            System.out.println(b);
        }
        System.out.println("sandbox: " + w + " world options on " + world.size() + " pages, " + n + " mod options on " + mods.size() + " pages");
    }

    static List<ModOptions.Page> concat() { List<ModOptions.Page> l = new ArrayList<>(world); l.addAll(mods); return l; }
    /** Every value, ready to copy into SandboxVars. */
    public static synchronized List<Object[]> all() {
        List<Object[]> l = new ArrayList<>();
        for (Map.Entry<ModOptions.Option, String[]> e : path.entrySet()) l.add(new Object[]{e.getValue(), e.getKey().value});
        return l;
    }

    // ---------------------------------------------------------------- the game's own
    private static void readGameText(Path media) throws Exception {
        Path f = media.resolve("lua/shared/Translate/EN/Sandbox.json");
        if (!Files.isRegularFile(f)) return;
        Matcher m = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(Files.readString(f, StandardCharsets.UTF_8));
        while (m.find()) gameText.put(m.group(1), m.group(2).replace("\\\"", "\""));
    }
    private static final Map<String, String> RENAME = Map.of("Zombies", "ZombieCount", "Distribution", "ZombieDistribution", "ZombieRespawn", "ZombieRespawn");

    private static void readWorld(Path media) throws Exception {
        Path f = media.resolve("lua/shared/Sandbox/Apocalypse.lua");
        if (!Files.isRegularFile(f)) return;
        ModOptions.Page top = page(world, "world", "World");
        ModOptions.Page cur = top;
        String group = null;
        Pattern val = Pattern.compile("^\\s*(\\w+)\\s*=\\s*([^,{]+?)\\s*,?\\s*$"), open = Pattern.compile("^\\s*(\\w+)\\s*=\\s*\\{\\s*$");
        for (String line : Files.readAllLines(f, StandardCharsets.ISO_8859_1)) {
            Matcher o = open.matcher(line), v = val.matcher(line);
            if (o.matches()) { group = o.group(1); cur = page(world, "world." + group, words(group)); continue; }
            if (line.trim().startsWith("}")) { group = null; cur = top; continue; }
            if (!v.matches() || v.group(1).equals("Version")) continue;
            String name = v.group(1), raw = v.group(2).trim();
            String key = "Sandbox_" + RENAME.getOrDefault(name, name);
            if (!gameText.containsKey(key) && group != null && gameText.containsKey("Sandbox_" + group + "_" + name)) key = "Sandbox_" + group + "_" + name;
            String label = gameText.getOrDefault(key, words(name));
            List<String> items = new ArrayList<>();
            for (int i = 1; gameText.containsKey(key + "_option" + i); i++) items.add(gameText.get(key + "_option" + i));
            ModOptions.Option op;
            if (raw.equals("true") || raw.equals("false")) op = add(cur, "tickbox", name, label, Boolean.parseBoolean(raw));
            else if (raw.startsWith("\"")) op = add(cur, "text", name, label, raw.replace("\"", ""));
            else {
                double d;
                try { d = Double.parseDouble(raw); } catch (NumberFormatException e) { continue; }
                if (!items.isEmpty() && d == Math.rint(d) && d >= 1 && d <= items.size()) {
                    op = add(cur, "combo", name, label, d);
                    op.items.addAll(items);
                } else {
                    op = add(cur, "slider", name, label, d);
                    boolean whole = d == Math.rint(d) && !raw.contains(".");
                    op.min = 0; op.max = Math.max(whole ? 10 : 4, Math.ceil(d * 4)); op.step = whole ? 1 : 0.05;
                }
            }
            op.tooltip = gameText.getOrDefault(key + "_tooltip", "");
            register(op, group == null ? new String[]{name} : new String[]{group, name});
        }
        world.removeIf(p -> p.options.isEmpty());
    }

    // ---------------------------------------------------------------- a mod's sandbox-options.txt
    private static void readMod(Path f) throws Exception {
        String s = Files.readString(f, StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("option\\s+([\\w.]+)\\s*=?\\s*\\{(.*?)\\}", Pattern.DOTALL).matcher(s);
        while (m.find()) {
            String full = m.group(1);
            Map<String, String> pr = new HashMap<>();
            Matcher kv = Pattern.compile("(\\w+)\\s*=\\s*([^,\\n]+)").matcher(m.group(2));
            while (kv.find()) pr.put(kv.group(1).toLowerCase(java.util.Locale.ROOT), kv.group(2).trim());
            String type = pr.getOrDefault("type", "string"), def = pr.getOrDefault("default", "");
            String[] parts = full.split("\\.");
            String pageId = pr.getOrDefault("page", parts.length > 1 ? parts[0] : "Mods");
            ModOptions.Page pg = page(mods, "sandbox." + pageId, label("Sandbox_" + pageId, words(pageId)));
            String tr = pr.getOrDefault("translation", full.replace('.', '_'));
            String name = label("Sandbox_" + tr, words(parts[parts.length - 1]));
            ModOptions.Option op;
            switch (type) {
                case "boolean" -> op = add(pg, "tickbox", full, name, def.equalsIgnoreCase("true"));
                case "integer", "double" -> {
                    double d = num(def, 0);
                    op = add(pg, "slider", full, name, d);
                    op.min = num(pr.get("min"), Math.min(0, d)); op.max = num(pr.get("max"), Math.max(10, d * 4));
                    op.step = type.equals("integer") ? 1 : Math.max(0.01, (op.max - op.min) / 100);
                }
                case "enum" -> {
                    op = add(pg, "combo", full, name, num(def, 1));
                    int n = (int) num(pr.get("numvalues"), 1);
                    String vt = pr.getOrDefault("valuetranslation", tr);
                    for (int i = 1; i <= n; i++) op.items.add(label("Sandbox_" + vt + "_option" + i, String.valueOf(i)));
                    ModOptions.check(op);
                }
                default -> op = add(pg, "text", full, name, def.replace("\"", ""));
            }
            op.tooltip = label("Sandbox_" + tr + "_tooltip", "");
            register(op, parts);
        }
    }

    // ---------------------------------------------------------------- helpers
    private static ModOptions.Page page(List<ModOptions.Page> list, String id, String name) {
        for (ModOptions.Page p : list) if (p.id.equals(id)) return p;
        ModOptions.Page p = new ModOptions.Page(id, name);
        list.add(p);
        return p;
    }
    private static ModOptions.Option add(ModOptions.Page p, String type, String id, String name, Object def) {
        // ModOptions.add keeps the value from last time; it puts the line on our own page, not on the Mod Options list
        return ModOptions.add(p, type, id, name, def);
    }
    private static void register(ModOptions.Option op, String[] where) {
        path.put(op, where);
        byName.put(String.join(".", where), op);
        op.onChange = () -> onSet.accept(where, op.value);
    }
    private static String label(String key, String fallback) {
        String t = text.apply(key);
        if (t == null || t.equals(key)) t = gameText.get(key);
        return t == null || t.isBlank() ? fallback : t;
    }
    private static double num(String s, double d) {
        if (s == null) return d;
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return d; }
    }
    /** ZombieLore -> Zombie Lore. */
    static String words(String s) { return s.replaceAll("([a-z])([A-Z])", "$1 $2").replace('_', ' '); }

    /** A value as SandboxVars holds it: tickboxes true/false, numbers (combo: 1-based) as numbers, text as text. */
    public static Object get(String name) { ModOptions.Option o = byName.get(name); return o == null ? null : o.value; }

    /** Set one sandbox option from the engine (a mod's difficulty preset), and push it into SandboxVars. */
    public static synchronized void set(String name, Object value) {
        ModOptions.Option o = byName.get(name);
        if (o == null || value == null) return;
        o.set(value);
        if (o.onChange != null) o.onChange.run();
    }
}

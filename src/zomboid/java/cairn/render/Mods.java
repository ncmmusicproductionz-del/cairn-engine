package cairn.render;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Mods. Each is a folder in the mods folder, turned on or off on the Mods screen, later ones winning. A mod can hold:
 *   mod.info        its name, author, description, version
 *   media/...       files laid over the game's own: textures, sounds, models, and scripts that add items and recipes
 *   media/cairn/... Cairn360 model packs (a folder with cairn-pack.json)
 *   rules.txt       simple changes to how the game plays, key=value
 *   items.txt       changes to one item, Base.BaseballBat.maxDmg=5
 *   code/*.java     code, compiled when the game starts, using the Cairn class
 *   mod.jar         the same, built already, with main=YourClass in mod.info
 */
public final class Mods {
    static final class Mod {
        String folder, name, author = "", about = "", version = "", main = "";
        /** The mod's id (mod.info id=) and the ids it needs started first (require=, as the game reads it). */
        String id = "";
        final List<String> requires = new ArrayList<>();
        Path path;
        boolean on, hasFiles, hasPack, hasRules, hasItems, hasCode, hasLua;
        String problem;
        /** A Project Zomboid mod (Lua, in any layout): Cairn runs the translated copy in mods/.translated. */
        Path source;
        boolean zomboid, translated;
        volatile boolean translating;
        /** More translated parts, when one download holds several Zomboid mods. */
        final List<Path> extra = new ArrayList<>();
        String changes() {
            List<String> l = new ArrayList<>();
            if (hasPack) l.add("3D models");
            if (hasFiles) l.add("game files");
            if (hasRules) l.add("rules");
            if (hasItems) l.add("items");
            if (hasCode) l.add("code");
            String s = l.isEmpty() ? "nothing yet" : String.join(", ", l);
            if (translating) return "Translating its Lua for Cairn...";
            if (zomboid && translated) s += "  (Zomboid mod, translated for Cairn)";
            else if (zomboid) s += "  (Zomboid mod: translated when you switch it on)";
            else if (hasLua) s += "  (its Lua files don't run in Cairn)";
            return s;
        }
    }

    static final List<Mod> all = new ArrayList<>();
    static Path dir;
    /** The list changed since the game started: files, models and code need a restart. */
    static boolean changed;
    static String status = "";
    static final Map<String, String> rules = new LinkedHashMap<>();
    static float playerDamage = 1f, zombieToughness = 1f;
    /** A mod's unlimited ammo: the magazine never empties. */
    static boolean unlimitedAmmo;
    static boolean chooseWanted;
    private static final List<Object[]> running = new ArrayList<>();      // the mod, its code
    private static List<Path> scripts;
    static final String[] MEDIA_SKIP = {"lua"};

    private static String[] launch = new String[0];
    static void rememberArgs(String[] args) { launch = args; }

    // ------------------------------------------------------------------ the game's own main menu
    /** Substrings in a mod's Lua that mean it changes the game's main menu (its screens, new-game flow or presets). */
    private static final String[] MENU_MARKS = {"MainScreen", "NewGameScreen", "SandboxOptionsScreen", "MainOptions", "OptionScreens/"};
    private static volatile boolean menuChecked, menuWant;
    /** Whether any enabled mod changes the game's main menu: Cairn shows the game's menu (and the mod's screens) then. */
    public static boolean wantsMainMenu() {
        if (menuChecked) return menuWant;
        menuChecked = true;
        for (Mod m : on()) {
            if (!m.zomboid || m.source == null) continue;
            if (luaMentions(m.source)) { menuWant = true; System.out.println("mod changes the main menu: " + m.folder); return true; }
        }
        return false;
    }
    private static boolean luaMentions(Path root) {
        try (var st = Files.walk(root, 9)) {
            for (Path f : st.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".lua")).toList()) {
                String s;
                try { s = Files.readString(f); } catch (Exception e) { continue; }
                for (String mark : MENU_MARKS) if (s.contains(mark)) return true;
            }
        } catch (Exception e) { }
        return false;
    }

    static void find() {
        try {
            String set = System.getProperty("cairn.mods");
            if (set != null) dir = Path.of(set);
            else {
                Path classes = Path.of(TestArea.class.getProtectionDomain().getCodeSource().getLocation().toURI());
                dir = classes.getParent().getParent().resolve("mods");
            }
            Files.createDirectories(dir);
        } catch (Exception e) { System.out.println("mods folder: " + e); dir = Path.of("mods"); }
        scan();
        translateEnabled();
        readRules();
    }

    static void scan() {
        menuChecked = false; menuWant = false;
        Map<String, String> trouble = new LinkedHashMap<>();
        for (Mod m : all) if (m.problem != null) trouble.put(m.folder, m.problem);
        all.clear(); scripts = null;
        List<String> enabled = new ArrayList<>();
        try { Path e = dir.resolve("enabled.txt"); if (Files.isRegularFile(e)) for (String l : Files.readAllLines(e)) if (!l.isBlank()) enabled.add(l.trim()); } catch (Exception ignored) { }
        List<Mod> found = new ArrayList<>();
        try (var st = Files.list(dir)) {
            for (Path p : (Iterable<Path>) st::iterator) {
                if (!Files.isDirectory(p) || p.getFileName().toString().startsWith(".")) continue;
                Mod m = read(p);
                if (m != null) found.add(m);
            }
        } catch (Exception e) { System.out.println("mods not listed: " + e); }
        // tests: -Dcairn.modsOn=all (every mod) or a,b,c, for this run only; enabled.txt isn't read or written
        String testOn = System.getProperty("cairn.modsOn");
        if (testOn != null) { enabled.clear(); for (Mod m : found) if (testOn.equals("all") ? m.zomboid : java.util.Arrays.asList(testOn.split(",")).contains(m.folder)) enabled.add(m.folder); }
        for (String name : enabled) for (Mod m : found) if (m.folder.equalsIgnoreCase(name) && !all.contains(m)) { m.on = true; all.add(m); }
        found.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        for (Mod m : found) if (!all.contains(m)) all.add(m);
        for (Mod m : all) if (m.problem == null) m.problem = trouble.get(m.folder);
        System.out.printf("mods: %d found, %d on, folder %s%n", all.size(), on().size(), dir);
    }

    private static Mod read(Path p) {
        Mod z = readZomboid(p);
        if (z != null) return z;
        boolean info = Files.isRegularFile(p.resolve("mod.info"));
        boolean media = Files.isDirectory(p.resolve("media"));
        boolean r = Files.isRegularFile(p.resolve("rules.txt")), it = Files.isRegularFile(p.resolve("items.txt"));
        boolean code = Files.isDirectory(p.resolve("code")) || Files.isRegularFile(p.resolve("mod.jar"));
        if (!info && !media && !r && !it && !code) return null;
        Mod m = new Mod();
        m.folder = p.getFileName().toString(); m.name = m.folder; m.path = p;
        m.hasRules = r; m.hasItems = it; m.hasCode = code;
        if (info) try {
            for (String l : Files.readAllLines(p.resolve("mod.info"), StandardCharsets.ISO_8859_1)) {
                int e = l.indexOf('=');
                if (e <= 0) continue;
                String k = l.substring(0, e).trim().toLowerCase(Locale.ROOT), v = l.substring(e + 1).trim();
                switch (k) {
                    case "name" -> m.name = v;
                    case "author" -> m.author = v;
                    case "description" -> m.about = v;
                    case "version", "modversion" -> m.version = v;
                    case "main" -> m.main = v;
                    case "id" -> m.id = v;
                    case "require" -> { for (String req : v.split("[,;]")) { String rr = req.trim().replace("\\", ""); if (!rr.isEmpty()) m.requires.add(rr); } }
                    default -> { }
                }
            }
        } catch (Exception e) { m.problem = "mod.info not read"; }
        if (media) try (var st = Files.walk(p.resolve("media"))) {
            for (Path f : (Iterable<Path>) st::iterator) {
                if (!Files.isRegularFile(f)) continue;
                String rel = p.resolve("media").relativize(f).toString().replace('\\', '/').toLowerCase(Locale.ROOT);
                if (rel.startsWith("cairn/")) m.hasPack = true;
                else if (rel.startsWith("lua/") && rel.endsWith(".lua")) m.hasLua = true;
                else m.hasFiles = true;
            }
        } catch (Exception e) { m.problem = "files not read"; }
        return m;
    }

    // ---------------------------------------------------------------- Zomboid mods, translated automatically
    /** A Project Zomboid mod: Lua under media/lua (flat, 42/common, or a Workshop item's mods/...), no Cairn code of its own. */
    private static Mod readZomboid(Path p) {
        if (Files.isDirectory(p.resolve("code")) || Files.isRegularFile(p.resolve("mod.jar"))) return null;
        Path info = zomboidInfo(p);
        if (info == null) return null;
        boolean lua;
        try (var st = Files.walk(p, 9)) { lua = st.anyMatch(f -> f.toString().toLowerCase(Locale.ROOT).endsWith(".lua") && f.toString().replace('\\', '/').contains("/lua/")); }
        catch (Exception e) { lua = false; }
        if (!lua) return null;
        Mod m = new Mod();
        m.folder = p.getFileName().toString(); m.name = m.folder; m.path = p; m.source = p; m.zomboid = true; m.hasLua = true;
        try {
            for (String l : Files.readAllLines(info, StandardCharsets.ISO_8859_1)) {
                int e = l.indexOf('=');
                if (e <= 0) continue;
                String k = l.substring(0, e).trim().toLowerCase(Locale.ROOT), v = l.substring(e + 1).trim();
                switch (k) {
                    case "name" -> m.name = v;
                    case "author" -> m.author = v;
                    case "description" -> m.about = v.replace("<LINE>", " ").replaceAll("\\s+", " ");
                    case "version", "modversion" -> m.version = v;
                    case "id" -> m.id = v;
                    case "require" -> { for (String req : v.split("[,;]")) { String rr = req.trim().replace("\\", ""); if (!rr.isEmpty()) m.requires.add(rr); } }
                    default -> { }
                }
            }
        } catch (Exception e) { m.problem = "mod.info not read"; }
        useTranslation(m);
        return m;
    }
    /** The mod.info of a Zomboid mod in this folder: here, or in 42/, common/, mods/<x>/, Contents/mods/<x>/... */
    private static Path zomboidInfo(Path p) {
        if (Files.isRegularFile(p.resolve("mod.info")) && Files.isDirectory(p.resolve("media/lua"))) return p.resolve("mod.info");
        try (var st = Files.walk(p, 5)) {
            List<Path> infos = st.filter(f -> f.getFileName().toString().equalsIgnoreCase("mod.info")).sorted().toList();
            for (Path f : infos) if (f.getParent().getFileName().toString().startsWith("42")) return f;
            return infos.isEmpty() ? null : infos.get(0);
        } catch (Exception e) { return null; }
    }
    static Path translatedDir(Mod m) { return dir.resolve(".translated").resolve(m.folder); }
    /** What the translation was made from: when this changes, it's made again. */
    private static String fingerprint(Mod m) {
        long newest = 0, n = 0;
        try (var st = Files.walk(m.source)) {
            for (Path f : (Iterable<Path>) st::iterator) if (Files.isRegularFile(f)) { newest = Math.max(newest, Files.getLastModifiedTime(f).toMillis()); n++; }
        } catch (Exception ignored) { }
        Path tool = translator();
        long t = 0;
        try { if (tool != null) t = Files.getLastModifiedTime(tool).toMillis(); } catch (Exception ignored) { }
        return newest + ":" + n + ":" + t + ":" + System.getProperty("cairn.lua", "interp");
    }
    /** Points the mod at its translated copy when that is up to date. */
    private static void useTranslation(Mod m) {
        Path out = translatedDir(m), stamp = out.resolve(".source");
        m.translated = false; m.extra.clear(); m.path = m.source;
        try {
            if (!Files.isRegularFile(stamp) || !Files.readString(stamp).trim().equals(fingerprint(m))) return;
            List<Path> parts;
            try (var st = Files.list(out)) { parts = st.filter(Files::isDirectory).filter(d -> Files.isDirectory(d.resolve("code")) || Files.isDirectory(d.resolve("media"))).sorted().toList(); }
            if (parts.isEmpty()) return;
            m.path = parts.get(0);
            m.extra.addAll(parts.subList(1, parts.size()));
            m.translated = true;
            m.hasCode = parts.stream().anyMatch(d -> Files.isDirectory(d.resolve("code")));
            m.hasFiles = true;
        } catch (Exception ignored) { }
    }
    /** lua2cairn.py, beside the editor folder. */
    static Path translator() {
        String set = System.getProperty("cairn.lua2cairn", "");
        if (!set.isBlank() && Files.isRegularFile(Path.of(set))) return Path.of(set);
        List<Path> starts = new ArrayList<>();
        if (dir != null) starts.add(dir.toAbsolutePath());
        try { starts.add(Path.of(TestArea.class.getProtectionDomain().getCodeSource().getLocation().toURI())); } catch (Exception ignored) { }
        for (Path start : starts)
            for (Path p = start; p != null; p = p.getParent()) { Path t = p.resolve("lua2cairn").resolve("lua2cairn.py"); if (Files.isRegularFile(t)) return t; }
        return null;
    }
    private static String python;
    private static String python() {
        if (python != null) return python.isEmpty() ? null : python;
        List<String> tries = new ArrayList<>(List.of("python", "py"));
        // installed but not on PATH (a shortcut start): the usual places, newest first; never the Store's placeholder
        for (String base : new String[]{System.getenv("LOCALAPPDATA") + "/Programs/Python", "C:/Program Files", "C:/Program Files/Python"}) {
            try (var st = Files.list(Path.of(base))) {
                st.filter(d -> d.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("python3"))
                  .sorted(java.util.Comparator.reverseOrder())
                  .map(d -> d.resolve("python.exe")).filter(Files::isRegularFile).forEach(f -> tries.add(f.toString()));
            } catch (Exception ignored) { }
        }
        for (String c : tries) {
            try {
                Process pr = new ProcessBuilder(c, "--version").redirectErrorStream(true).start();
                pr.getInputStream().readAllBytes();
                if (pr.waitFor() == 0) { python = c; return c; }
            } catch (Exception ignored) { }
        }
        python = "";
        return null;
    }
    /** Translates a Zomboid mod's Lua (and copies its media) into mods/.translated/<folder>. True when it worked. */
    static boolean translate(Mod m) {
        Path tool = translator();
        String py = python();
        if (tool == null) { m.problem = "can't translate: lua2cairn is missing from the Cairn folder"; return false; }
        if (py == null) { m.problem = "can't translate its Lua: Python isn't installed (python.org)"; return false; }
        m.translating = true;
        Path out = translatedDir(m);
        try {
            if (Files.isDirectory(out)) deleteTranslated(out);
            Files.createDirectories(out);
            String fp = fingerprint(m);
            List<String> cmd = new ArrayList<>(List.of(py, "-I", tool.toString(), m.source.toString(), out.toString()));
            if (py.equals("py")) cmd.add(1, "-3");
            ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
            // "interp": the mod's Lua runs as it is in the engine's interpreter; "java": converted to Java, the old way
            pb.environment().put("CAIRN_LUA", System.getProperty("cairn.lua", "interp"));
            Process pr = pb.start();
            String log = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int rc = pr.waitFor();
            Files.writeString(out.resolve("translate.log"), log);
            System.out.println("translated " + m.folder + " (exit " + rc + "):\n" + log.strip());
            if (rc != 0) { m.problem = "its Lua didn't translate: " + lastLine(log); return false; }
            Files.writeString(out.resolve(".source"), fp);
            useTranslation(m);
            if (!m.translated) { m.problem = "translation made nothing to run"; return false; }
            m.problem = null;
            return true;
        } catch (Exception e) {
            m.problem = "its Lua didn't translate: " + e.getMessage();
            return false;
        } finally { m.translating = false; scripts = null; }
    }
    private static String lastLine(String log) {
        String[] l = log.strip().split("\\R");
        return l.length == 0 ? "" : l[l.length - 1];
    }
    /** Removes a folder Cairn made (mods/.translated/...): links inside are unlinked, never followed. */
    private static void deleteTranslated(Path p) throws Exception {
        Path base = dir.resolve(".translated").toAbsolutePath().normalize();
        if (!p.toAbsolutePath().normalize().startsWith(base)) throw new IllegalStateException("not Cairn's folder: " + p);
        try (var st = Files.walk(p)) {
            for (Path f : st.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
        }
    }
    /** In the background, so the menu keeps drawing: a mod just switched on. */
    static void translateLater(Mod m) {
        if (m.translating) return;
        m.translating = true;
        status = "Translating " + m.name + " for Cairn...";
        Thread t = new Thread(() -> {
            boolean ok = translate(m);
            status = ok ? m.name + " is translated. Restart to use it." : m.name + ": " + m.problem;
            changed = true;
        }, "translate " + m.folder);
        t.setDaemon(true);
        t.start();
    }
    /** At start: enabled Zomboid mods without a fresh translation get one now (before the game reads mods' files). */
    static void translateEnabled() {
        for (Mod m : on()) if (m.zomboid && !m.translated && !m.translating) {
            System.out.println("translating " + m.folder + "...");
            translate(m);
        }
    }

    /** The folder holding an enabled mod's mod.info for this id (where its own files are: media/..., common/...), or null. */
    public static Path rootOf(String id) {
        for (Mod m : on()) for (Path root : new Path[]{m.source, m.path}) {
            if (root == null) continue;
            try (var st = Files.walk(root, 4)) {
                for (Path f : st.filter(p -> p.getFileName().toString().equalsIgnoreCase("mod.info")).toList())
                    for (String line : Files.readAllLines(f, java.nio.charset.StandardCharsets.ISO_8859_1))
                        if (line.trim().regionMatches(true, 0, "id=", 0, 3) && line.trim().substring(3).trim().equalsIgnoreCase(id)) return f.getParent();
            } catch (Exception ignored) { }
            if (m.folder.equalsIgnoreCase(id)) return root;
        }
        return null;
    }
    /** The ids (mod.info id=) of every enabled mod, as Zomboid's getActivatedMods() lists them; the folder when there's none. */
    public static List<String> activeIds() {
        List<String> ids = new ArrayList<>();
        for (Mod m : on()) {
            Path root = m.source != null ? m.source : m.path;
            boolean any = false;
            if (root != null) try (var st = Files.walk(root, 4)) {
                for (Path f : st.filter(p -> p.getFileName().toString().equalsIgnoreCase("mod.info")).toList())
                    for (String line : Files.readAllLines(f, java.nio.charset.StandardCharsets.ISO_8859_1)) {
                        String t = line.trim();
                        if (t.regionMatches(true, 0, "id=", 0, 3)) {
                            String id = t.substring(3).trim();
                            if (!id.isEmpty() && !ids.contains(id)) ids.add(id);
                            any = true;
                        }
                    }
            } catch (Exception ignored) { }
            if (!any && !ids.contains(m.folder)) ids.add(m.folder);
        }
        return ids;
    }
    static List<Mod> on() {
        List<Mod> l = new ArrayList<>();
        for (Mod m : all) if (m.on) l.add(m);
        // a mod's requirements start before it (the game's require=); otherwise your list's order is kept
        List<Mod> ordered = new ArrayList<>();
        java.util.Set<Mod> doing = new java.util.HashSet<>();
        for (Mod m : l) placeAfterNeeds(m, l, ordered, doing);
        return ordered;
    }
    /** Is a mod with this folder name or id enabled (Crossed, Cairn360...)? */
    static boolean isOn(String idOrFolder) {
        for (Mod m : on()) if (m.folder.equalsIgnoreCase(idOrFolder) || m.id.equalsIgnoreCase(idOrFolder)) return true;
        return false;
    }
    private static void placeAfterNeeds(Mod m, List<Mod> on, List<Mod> ordered, java.util.Set<Mod> doing) {
        if (ordered.contains(m) || !doing.add(m)) return;
        for (String need : m.requires)
            for (Mod o : on) if (o != m && (need.equalsIgnoreCase(o.id) || need.equalsIgnoreCase(o.folder))) placeAfterNeeds(o, on, ordered, doing);
        ordered.add(m);
    }

    static void saveList() {
        if (System.getProperty("cairn.modsOn") != null) { changed = true; return; }
        try { Files.write(dir.resolve("enabled.txt"), on().stream().map(m -> m.folder).toList()); }
        catch (Exception e) { status = "List not saved: " + e.getMessage(); }
        changed = true;
    }
    static void toggle(Mod m) { m.on = !m.on; saveList(); if (m.on && m.zomboid && !m.translated) translateLater(m); }
    static void move(Mod m, int by) {
        int i = all.indexOf(m), j = Math.max(0, Math.min(all.size() - 1, i + by));
        if (i == j) return;
        all.remove(i); all.add(j, m); saveList();
    }

    // ---------------------------------------------------------------- files
    /** A game file, or the same file in the last enabled mod that has it. */
    static Path over(Path media, String rel) {
        for (int i = all.size() - 1; i >= 0; i--) {
            Mod m = all.get(i);
            if (!m.on) continue;
            for (Path root : roots(m)) { Path p = root.resolve("media").resolve(rel); if (Files.isRegularFile(p)) return p; }
        }
        return media.resolve(rel);
    }
    /** Script files of enabled mods, in order: they add items, recipes and models, and replace ones with the same name. */
    static List<Path> scriptFiles() {
        if (scripts != null) return scripts;
        List<Path> l = new ArrayList<>();
        for (Mod m : on()) for (Path root : roots(m)) {
            Path s = root.resolve("media/scripts");
            if (!Files.isDirectory(s)) continue;
            try (var st = Files.walk(s)) { st.filter(p -> p.toString().endsWith(".txt")).sorted().forEach(l::add); }
            catch (Exception e) { System.out.println("mod scripts not read: " + m.folder + ": " + e); }
        }
        scripts = l;
        return l;
    }
    /** The folders a mod's files come from: itself, or its translated parts. A Zomboid mod not translated yet has none. */
    /** The game's own copy of a media file and every enabled mod's (voiceStyles/voiceStyles.xml...), in load order. */
    static List<Path> allMedia(Path media, String rel) {
        List<Path> l = new ArrayList<>();
        if (media != null && Files.isRegularFile(media.resolve(rel))) l.add(media.resolve(rel));
        for (Mod m : on()) for (Path root : roots(m)) { Path p = root.resolve("media").resolve(rel); if (Files.isRegularFile(p) && !l.contains(p)) l.add(p); }
        return l;
    }
    static List<Path> roots(Mod m) {
        if (m.zomboid && !m.translated) return List.of();
        List<Path> l = new ArrayList<>();
        l.add(m.path);
        l.addAll(m.extra);
        return l;
    }
    /** Enabled mods' tile sheets: media/*.tiles and media/tile_definitions/*.tiles (what a Zomboid mod's tiledef= names). */
    static List<Path> tileFiles() {
        List<Path> l = new ArrayList<>();
        for (Mod m : on()) for (Path root : roots(m)) for (String sub : new String[]{"media", "media/tile_definitions"}) {
            Path d = root.resolve(sub);
            if (!Files.isDirectory(d)) continue;
            try (var st = Files.list(d)) { st.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".tiles")).sorted().forEach(l::add); }
            catch (Exception e) { System.out.println("mod tile sheets not listed: " + m.folder + ": " + e); }
        }
        return l;
    }
    /** Enabled mods' picture packs: media/texturepacks/*.pack (what a Zomboid mod's pack= names). */
    static List<Path> packFiles() {
        List<Path> l = new ArrayList<>();
        for (Mod m : on()) for (Path root : roots(m)) {
            Path d = root.resolve("media/texturepacks");
            if (!Files.isDirectory(d)) continue;
            try (var st = Files.list(d)) { st.filter(p -> p.toString().toLowerCase(Locale.ROOT).endsWith(".pack")).sorted().forEach(l::add); }
            catch (Exception e) { System.out.println("mod packs not listed: " + m.folder + ": " + e); }
        }
        return l;
    }
    /** Folders to look in for Cairn360 model packs. */
    static List<Path> packRoots() { List<Path> l = new ArrayList<>(); for (Mod m : on()) if (m.hasPack) l.add(m.path); return l; }

    // ---------------------------------------------------------------- rules and items
    private static void readRules() {
        rules.clear();
        for (Mod m : on()) {
            Path f = m.path.resolve("rules.txt");
            if (!Files.isRegularFile(f)) continue;
            try { for (String[] kv : pairs(f)) rules.put(kv[0].toLowerCase(Locale.ROOT), kv[1]); }
            catch (Exception e) { m.problem = "rules.txt not read"; }
        }
        playerDamage = num("player.damage", 1f);
        zombieToughness = num("zombie.toughness", 1f);
    }
    private static List<String[]> pairs(Path f) throws Exception {
        List<String[]> out = new ArrayList<>();
        for (String raw : Files.readAllLines(f, StandardCharsets.UTF_8)) {
            String l = raw.trim();
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("//")) continue;
            int e = l.indexOf('=');
            if (e <= 0) continue;
            out.add(new String[]{l.substring(0, e).trim(), l.substring(e + 1).trim()});
        }
        return out;
    }
    private static float num(String key, float fallback) {
        String v = rules.get(key);
        if (v == null) return fallback;
        try { return Float.parseFloat(v); } catch (NumberFormatException e) { System.out.println("rule " + key + ": not a number: " + v); return fallback; }
    }

    /** Applied every time play begins, new game or save. */
    static void worldRules() {
        if (rules.containsKey("zombie.speed")) TestArea.zombieSpeed = num("zombie.speed", 1f);
        if (rules.containsKey("loot.amount")) TestArea.lootFactor = num("loot.amount", 1f);
        if (rules.containsKey("needs.speed")) TestArea.needsFactor = num("needs.speed", 1f);
        if (rules.containsKey("player.speed")) Chat.speed = num("player.speed", 1f);
        if (rules.containsKey("infection")) TestArea.health.infectionOn = !rules.get("infection").equalsIgnoreCase("off");
        call(c -> c.worldReady());
        startingNew = false;
    }
    /** True while a brand-new game is starting (mods hear it as OnInitGlobalModData's isNewGame). */
    public static volatile boolean startingNew;
    /** Only at the very start of a new game. */
    static void newGameRules() {
        startingNew = true;
        if (rules.containsKey("start.hour")) TestArea.hour = ((num("start.hour", 9f) % 24f) + 24f) % 24f;
        if (rules.containsKey("zombie.count")) {
            int n = Math.max(0, Math.min(5000, (int) num("zombie.count", 100f)));
            float[][] now = TestArea.zs;
            TestArea.zs = new float[n][18];
            TestArea.zombiesOn = n > 0;
            if (now.length > 0) for (int i = 0; i < n; i++) System.arraycopy(now[i % now.length], 0, TestArea.zs[i], 0, 18);
            for (float[] q : TestArea.zs) TestArea.spawn(q);
        }
        String items = rules.get("start.items");
        if (items != null) for (String part : items.split(",")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int n = 1, star = p.indexOf('*');
            if (star > 0) { try { n = Integer.parseInt(p.substring(star + 1).trim()); } catch (NumberFormatException ignored) { } p = p.substring(0, star).trim(); }
            if (!Cairn.give(p, n)) System.out.println("start.items: no item " + p);
        }
    }
    /** items.txt: Base.BaseballBat.maxDmg = 5, for any field an item has. */
    static void itemChanges(Inventory inv) {
        for (Mod m : on()) {
            Path f = m.path.resolve("items.txt");
            if (!Files.isRegularFile(f)) continue;
            try {
                for (String[] kv : pairs(f)) {
                    int dot = kv[0].lastIndexOf('.');
                    if (dot <= 0) continue;
                    Inventory.Item it = inv.items.get(kv[0].substring(0, dot));
                    if (it == null) { System.out.println("items.txt in " + m.folder + ": no item " + kv[0].substring(0, dot)); continue; }
                    try {
                        var field = Inventory.Item.class.getDeclaredField(kv[0].substring(dot + 1));
                        field.setAccessible(true);
                        Class<?> t = field.getType();
                        if (t == float.class) field.setFloat(it, Float.parseFloat(kv[1]));
                        else if (t == int.class) field.setInt(it, Integer.parseInt(kv[1]));
                        else if (t == boolean.class) field.setBoolean(it, Boolean.parseBoolean(kv[1]));
                        else if (t == String.class) field.set(it, kv[1]);
                    } catch (Exception e) { System.out.println("items.txt in " + m.folder + ": can't set " + kv[0] + ": " + e); }
                }
            } catch (Exception e) { m.problem = "items.txt not read"; }
        }
    }

    // ---------------------------------------------------------------- code
    private interface Call { void on(CairnMod c) throws Exception; }
    private static void call(Call what) {
        for (int i = running.size() - 1; i >= 0; i--) {
            Object[] r = running.get(running.size() - 1 - i);
            try { what.on((CairnMod) r[1]); }
            catch (Throwable e) {
                Mod m = (Mod) r[0];
                m.problem = "code stopped: " + e;
                System.out.println("mod " + m.folder + " stopped: " + e);
                Cairn.toast("Mod \"" + m.name + "\" hit an error and was stopped.");
                running.remove(r);
                return;
            }
        }
    }
    static void frame(float dt) { if (!running.isEmpty()) call(c -> c.frame(dt)); }
    static void zombieKilled(float x, float z) { if (!running.isEmpty()) call(c -> c.zombieKilled(x, z)); }
    static void keyPressed(int k) { if (!running.isEmpty()) call(c -> c.keyPressed(k)); }
    static void keyReleased(int k) { if (!running.isEmpty()) call(c -> c.keyReleased(k)); }
    static void mouseButton(int b, boolean down) { if (!running.isEmpty()) call(c -> c.mouseButton(b, down)); }
    static void weaponSwing(String item) { if (!running.isEmpty()) call(c -> c.weaponSwing(item)); }
    static void weaponHitCharacter(float[] row, String item, float damage) { if (!running.isEmpty()) call(c -> c.weaponHitCharacter(row, item, damage)); }
    static void playerDamaged(float[] row, float damage) { if (!running.isEmpty()) call(c -> c.playerDamaged(row, damage)); }
    static void worldSound(float x, float z, float radius) { if (!running.isEmpty()) call(c -> c.worldSound(x, z, radius)); }
    static void deadBodySpawn(float x, float z) { if (!running.isEmpty()) call(c -> c.deadBodySpawn(x, z)); }
    static void clothingUpdated() { if (!running.isEmpty()) call(CairnMod::clothingUpdated); }
    static void recipeMade(String id, String cb, List<Object> made, List<String> used) { if (!running.isEmpty()) call(c -> c.recipeMade(id, cb == null ? "" : cb, made, used)); }
    static boolean recipeTest(String id, String cb) {
        if (cb == null || cb.isEmpty()) return true;
        for (Object[] r : new ArrayList<>(running)) {
            try { if (!((CairnMod) r[1]).recipeTest(id, cb)) return false; }
            catch (Throwable e) { System.out.println("mod recipe test " + id + ": " + e); }
        }
        return true;
    }
    static void mouseWheel(float d) { if (!running.isEmpty()) call(c -> c.mouseWheel(d)); }
    static boolean playerDying() {
        for (Object[] r : new ArrayList<>(running)) {
            try { if (((CairnMod) r[1]).playerDying()) return true; }
            catch (Throwable e) { System.out.println("mod playerDying: " + e); }
        }
        return false;
    }
    static void playerDied() { if (!running.isEmpty()) call(CairnMod::playerDied); }
    static void saving() { if (!running.isEmpty()) call(CairnMod::saving); }
    static void drawUi() { if (!running.isEmpty()) call(CairnMod::drawUi); }
    static boolean command(String name, String[] args) {
        for (Object[] r : new ArrayList<>(running)) {
            try { if (((CairnMod) r[1]).command(name, args)) return true; }
            catch (Throwable e) { System.out.println("mod command " + name + ": " + e); Cairn.toast("That mod command failed: " + e.getMessage()); return true; }
        }
        return false;
    }

    static void startCode() {
        running.clear();
        for (Mod m : on()) for (Path root : roots(m)) {
            try {
                List<Path> folders = new ArrayList<>();
                List<String> mains = new ArrayList<>();
                Path jar = root.resolve("mod.jar");
                if (Files.isRegularFile(jar)) { folders.add(jar); if (!m.main.isEmpty()) mains.add(m.main); }
                Path code = root.resolve("code");
                if (Files.isDirectory(code)) {
                    Path out = compile(m, root, code);
                    if (out != null) { folders.add(out); mains.addAll(classesIn(out)); }
                }
                if (folders.isEmpty()) continue;
                URL[] urls = new URL[folders.size()];
                for (int i = 0; i < urls.length; i++) urls[i] = folders.get(i).toUri().toURL();
                ClassLoader cl = new URLClassLoader(urls, TestArea.class.getClassLoader());
                for (String c : mains) {
                    Class<?> k = Class.forName(c, true, cl);
                    if (!CairnMod.class.isAssignableFrom(k) || k.isInterface()) continue;
                    CairnMod made = (CairnMod) k.getDeclaredConstructor().newInstance();
                    running.add(new Object[]{m, made});
                    System.out.println("mod code running: " + m.folder + " / " + c);
                }
            } catch (Throwable e) { m.problem = "code not started: " + e; System.out.println("mod " + m.folder + ": " + e); }
        }
        // the game's own inventory window runs in the shared Lua world: with no Lua mod on to start that world, Cairn starts it
        if ((cairn.host.CairnSettings.flag("luaInventory", true) || cairn.host.CairnSettings.flag("luaMenus", false)) && running.stream().noneMatch(r -> r[1].getClass().getName().startsWith("LuaMod_"))) {
            try {
                Class<?> k = Class.forName("LuaGameUI", true, TestArea.class.getClassLoader());
                Mod self = new Mod();
                self.folder = "(game UI)"; self.name = "Game inventory window";
                running.add(new Object[]{self, k.getDeclaredConstructor().newInstance()});
                System.out.println("game UI Lua running (no Lua mods on)");
            } catch (Throwable e) { System.out.println("game UI Lua not started: " + e); }
        }
        // the world and sandbox options (the game's own, and each mod's sandbox-options.txt) before any mod reads them
        try {
            List<Path> roots = new ArrayList<>();
            for (Mod m : on()) { if (m.path != null) roots.add(m.path); roots.addAll(m.extra); }
            String gm = System.getProperty("cairn.gameMedia");
            SandboxOpts.load(gm == null ? Path.of("media") : Path.of(gm), roots);
            List<Path> src = new ArrayList<>(roots);
            for (Mod m : on()) if (m.source != null) src.add(m.source);
            AnimVars.load(src);
            ZedAnims.load(src);
        } catch (Throwable e) { System.out.println("sandbox options: " + e); }
        call(c -> c.start());
    }
    private static List<String> classesIn(Path out) throws Exception {
        try (var st = Files.walk(out)) {
            return st.filter(p -> p.toString().endsWith(".class") && !p.getFileName().toString().contains("$"))
                    .map(p -> { String r = out.relativize(p).toString().replace('\\', '.').replace('/', '.'); return r.substring(0, r.length() - 6); }).toList();
        }
    }
    private static Path compile(Mod m, Path root, Path code) throws Exception {
        List<Path> src;
        try (var st = Files.walk(code)) { src = st.filter(p -> p.toString().endsWith(".java")).toList(); }
        if (src.isEmpty()) return null;
        Path out = root.resolve(".built");
        long newest = 0L;
        for (Path p : src) newest = Math.max(newest, Files.getLastModifiedTime(p).toMillis());
        Path stamp = out.resolve(".stamp");
        if (Files.isRegularFile(stamp) && Files.getLastModifiedTime(stamp).toMillis() >= newest) return out;
        var javac = javax.tools.ToolProvider.getSystemJavaCompiler();
        if (javac == null) { m.problem = "needs a JDK to compile its code"; return null; }
        Files.createDirectories(out);
        List<String> a = new ArrayList<>(List.of("-nowarn", "-encoding", "UTF-8", "-cp", System.getProperty("java.class.path"), "-d", out.toString()));
        for (Path p : src) a.add(p.toString());
        java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        int rc = javac.run(null, null, err, a.toArray(new String[0]));
        if (rc != 0) {
            String msg = err.toString(StandardCharsets.UTF_8);
            System.out.println("mod " + m.folder + " did not compile:\n" + msg);
            String first = msg.lines().findFirst().orElse("did not compile");
            m.problem = "code error: " + first.substring(Math.max(0, first.lastIndexOf(m.folder)));
            return null;
        }
        Files.writeString(stamp, "built");
        return out;
    }

    // ---------------------------------------------------------------- adding mods
    /** Copies in a mod folder or a zip. Never writes outside its own new folder. */
    static String install(Path from) {
        try {
            String name = from.getFileName().toString();
            if (Files.isDirectory(from)) {
                Path root = findRoot(from);
                if (root == null) return "No mod in " + name + ": it needs a mod.info, media folder, rules.txt, items.txt or code folder.";
                String folder = free(clean(root.getFileName().toString()));
                Path to = dir.resolve(folder);
                try (var st = Files.walk(root)) {
                    for (Path p : (Iterable<Path>) st::iterator) {
                        Path t = to.resolve(root.relativize(p).toString());
                        if (Files.isDirectory(p)) Files.createDirectories(t);
                        else { Files.createDirectories(t.getParent()); Files.copy(p, t, StandardCopyOption.REPLACE_EXISTING); }
                    }
                }
                return added(folder);
            }
            if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                String folder = free(clean(name.substring(0, name.length() - 4)));
                Path to = dir.resolve(folder).toAbsolutePath().normalize();
                try (ZipFile z = new ZipFile(from.toFile())) {
                    var look = z.entries();
                    while (look.hasMoreElements()) if (!to.resolve(look.nextElement().getName()).normalize().startsWith(to)) return "That zip tries to write outside its own folder, so it wasn't added.";
                    var en = z.entries();
                    while (en.hasMoreElements()) {
                        ZipEntry e = en.nextElement();
                        Path t = to.resolve(e.getName()).normalize();
                        if (e.isDirectory()) { Files.createDirectories(t); continue; }
                        Files.createDirectories(t.getParent());
                        try (var in = z.getInputStream(e)) { Files.copy(in, t, StandardCopyOption.REPLACE_EXISTING); }
                    }
                }
                // a zip that holds one folder with the mod inside it
                Path root = findRoot(to);
                if (root == null) { deleteTree(to); return "No mod in that zip: it needs a mod.info, media folder, rules.txt, items.txt or code folder."; }
                if (!root.equals(to)) {
                    Path tmp = dir.resolve(folder + ".unpacking");
                    Files.move(root, tmp);
                    deleteTree(to);
                    Files.move(tmp, to);
                }
                return added(folder);
            }
            return "Drop a mod folder or a .zip.";
        } catch (Exception e) {
            System.out.println("mod not added: " + e);
            return "That mod couldn't be added: " + e.getMessage();
        }
    }
    private static String added(String folder) {
        scan();
        for (Mod m : all) if (m.folder.equals(folder)) { m.on = true; saveList(); return "Added \"" + m.name + "\". Restart the game to use it."; }
        return "Added " + folder + ".";
    }
    /** The folder inside this one that's really the mod: itself, or a single level or two down. */
    private static Path findRoot(Path p) throws Exception {
        if (read(p) != null) return p;
        try (var st = Files.walk(p, 4)) {
            for (Path q : (Iterable<Path>) st::iterator) if (Files.isDirectory(q) && !q.equals(p) && Files.isRegularFile(q.resolve("mod.info"))) return q;
        }
        return null;
    }
    private static void deleteTree(Path p) throws Exception {
        if (!p.toAbsolutePath().normalize().startsWith(dir.toAbsolutePath().normalize())) return;
        try (var st = Files.walk(p)) { for (Path q : st.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(q); }
    }
    private static String clean(String s) { String c = s.replaceAll("[^A-Za-z0-9 _.-]", "_").trim(); return c.isEmpty() ? "mod" : c; }
    private static String free(String s) { String n = s; int i = 2; while (Files.exists(dir.resolve(n))) n = s + " " + i++; return n; }

    /** A new mod of your own, ready to edit, with every kind of change shown and commented. */
    static String newMod() {
        try {
            String folder = free("My Mod");
            Path m = dir.resolve(folder);
            Files.createDirectories(m.resolve("media/scripts"));
            Files.createDirectories(m.resolve("media/textures"));
            Files.createDirectories(m.resolve("media/sound"));
            Files.createDirectories(m.resolve("code"));
            Files.writeString(m.resolve("mod.info"), "name=" + folder + "\nauthor=\ndescription=What this mod does.\nversion=1.0\n");
            Files.writeString(m.resolve("rules.txt"), """
                    # Take the # off a line to use it.
                    # zombie.speed = 1.5        how fast they move (1 is normal)
                    # zombie.count = 800        how many, in a new game
                    # zombie.toughness = 2      how much it takes to kill one
                    # player.damage = 1.5       how hard you hit
                    # player.speed = 1.2        how fast you move
                    # loot.amount = 2           how much you find
                    # needs.speed = 0.5         how fast you get hungry and tired
                    # infection = off           bites don't turn you
                    # start.hour = 20           the time a new game begins
                    # start.items = Base.Axe, Base.Pistol, Base.Apple*5
                    """);
            Files.writeString(m.resolve("items.txt"), """
                    # Change any item: Base.ItemName.field = value
                    # Base.BaseballBat.maxDmg = 3
                    # Base.BaseballBat.weight = 0.5
                    """);
            Files.writeString(m.resolve("media/scripts/my_items.txt"), """
                    module Base
                    {
                        /* Add items and recipes in the game's own script format. Same name replaces the game's. */
                    }
                    """);
            Files.writeString(m.resolve("code/MyMod.java"), """
                    import cairn.render.Cairn;
                    import cairn.render.CairnMod;

                    public class MyMod implements CairnMod {
                        @Override public void worldReady() { Cairn.toast("My mod is running."); }
                        @Override public boolean command(String name, String[] args) {
                            if (name.equals("hello")) { Cairn.toast("Hello from my mod. Type /hello in the game."); return true; }
                            return false;
                        }
                    }
                    """);
            Files.writeString(m.resolve("READ ME.txt"), README);
            scan();
            status = "Made \"" + folder + "\" in the mods folder. Turn it on and restart to use it.";
            openFolder(m);
            return status;
        } catch (Exception e) { return "Couldn't make a mod: " + e.getMessage(); }
    }
    static final String README = """
            A Cairn mod is a folder. Everything in it is optional.

            mod.info       name, author, description, version
            rules.txt      simple changes to how the game plays (the list is in the file)
            items.txt      change any item: Base.BaseballBat.maxDmg = 3
            media/         files laid over the game's. Use the same path as in the game's media folder:
                             media/textures/...png     replaces a model's picture
                             media/sound/name.ogg      replaces a sound
                             media/models_X/...        replaces a model
                             media/scripts/*.txt       adds items and recipes in the game's script format.
                                                       A recipe you can make by hand needs: Tags = AnySurfaceCraft,
                             media/lua/.../Translate   replaces names
            media/cairn/   Cairn360 model packs: a folder holding cairn-pack.json
            code/*.java    code, compiled when the game starts. It implements cairn.render.CairnMod and uses cairn.render.Cairn.
            mod.jar        the same code, built already, with main=YourClass in mod.info

            Later mods on the list win over earlier ones. Files, models and code take effect after a restart.
            Code mods run with the same rights as the game, so only use code you trust.
            The game's own Lua mods don't run in Cairn, though their textures, sounds and scripts can.
            """;
    static void openFolder(Path p) {
        new Thread(() -> { try { java.awt.Desktop.getDesktop().open(p.toFile()); } catch (Exception e) { status = "Folder: " + p; } }, "cairn open folder").start();
    }
    /** The window for choosing a mod. It runs beside the game, which keeps drawing. */
    static void choose() {
        Thread t = new Thread(() -> {
            try {
                javax.swing.JFileChooser c = new javax.swing.JFileChooser();
                c.setDialogTitle("Choose a mod folder or .zip");
                c.setFileSelectionMode(javax.swing.JFileChooser.FILES_AND_DIRECTORIES);
                c.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Mod folders and .zip files", "zip"));
                javax.swing.JFrame top = new javax.swing.JFrame();
                top.setAlwaysOnTop(true);
                if (c.showOpenDialog(top) == javax.swing.JFileChooser.APPROVE_OPTION) status = install(c.getSelectedFile().toPath());
                top.dispose();
            } catch (Throwable e) { status = "Drop the mod onto this window instead: " + e.getMessage(); }
        }, "cairn choose mod");
        t.setDaemon(true);
        t.start();
    }
    /** The game again, as it was started, with the new list of mods. */
    static boolean restart() {
        try {
            List<String> c = new ArrayList<>();
            c.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
            c.addAll(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
            c.add("-cp"); c.add(System.getProperty("java.class.path"));
            c.add("cairn.render.TestArea");
            c.addAll(List.of(launch));
            new ProcessBuilder(c).inheritIO().start();
            return true;
        } catch (Exception e) { status = "Couldn't restart: " + e.getMessage() + ". Close the game and start it again."; return false; }
    }
}

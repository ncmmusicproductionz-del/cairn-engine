package cairn.launcher;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * What PLAY starts: Cairn360, the real game with Project Viewpoint (someone else's mod, which the player points the
 * launcher at; nothing of it ships with Cairn360), or the real game with no mods and no Steam.
 * Viewpoint and Vanilla each get their own Zomboid folder (the game's -cachedir), so the player's own mod list,
 * saves and settings are never touched.
 */
final class Modes {
    private Modes() {}

    static final String CAIRN = "Cairn360", VIEWPOINT = "Viewpoint", VANILLA = "Vanilla (offline)";
    static final String VP_CREDIT = "Project Viewpoint is made by ellu and norkus";
    static final String VP_URL = "https://steamcommunity.com/sharedfiles/filedetails/?id=3809306528";

    /** Kept out of the install and out of updates: the player's own copies, in their own app-data folder. */
    static Path data() {
        String local = System.getenv("LOCALAPPDATA");
        return (local == null ? Path.of(System.getProperty("user.home"), "AppData", "Local") : Path.of(local)).resolve("Cairn360").resolve("modes");
    }
    static Path viewpointHome() { return data().resolve("viewpoint"); }
    static Path vanillaHome() { return data().resolve("vanilla"); }
    /** Viewpoint style's own settings (the look preset, shader pack, mouse, field of view), apart from normal Cairn360's. */
    static Path vpStyleHome() { return data().resolve("viewpoint-style"); }

    /**
     * Cairn360 played the Viewpoint way: the extra settings for the engine. The first time, it starts from a copy of
     * your normal Cairn settings and pack choice; after that the two are kept apart.
     */
    static List<String> vpStyleArgs(Path home) throws IOException {
        Path d = vpStyleHome();
        Files.createDirectories(d);
        Path set = d.resolve("settings.properties"), arf = d.resolve("arf.properties");
        Path area = home.resolve("editor/shots/areahome");
        // your Cairn settings live in your Zomboid folder (Cairn reads them in at every start)
        Path mine = Path.of(System.getProperty("user.home"), "Zomboid", "cairn", "settings.properties");
        if (!Files.exists(set) && Files.isRegularFile(mine)) Files.copy(mine, set);
        if (!Files.exists(arf) && Files.isRegularFile(area.resolve("shaders/cairn/arf.properties"))) Files.copy(area.resolve("shaders/cairn/arf.properties"), arf);
        return List.of("-Dcairn.style=viewpoint", "-Dcairn.settingsFile=" + set, "-Dcairn.arfFile=" + arf);
    }

    // ---------------------------------------------------------------- the player's Viewpoint (a folder or its zip)
    /** Why this isn't the Viewpoint mod, in a sentence; null when it is. */
    static String whyNotViewpoint(Path p) {
        if (p == null || !Files.exists(p)) return "That file or folder doesn't exist.";
        if (Files.isRegularFile(p) && p.toString().toLowerCase().endsWith(".zip")) {
            try (ZipFile z = new ZipFile(p.toFile())) {
                String root = zipRoot(z);
                return root != null ? null : "That zip doesn't have the Viewpoint mod in it (no mod.info with id=Viewpoint).";
            } catch (IOException e) { return "That zip couldn't be read: " + e.getMessage(); }
        }
        if (Files.isDirectory(p)) return modFolder(p) != null ? null : "No Viewpoint mod here: choose the Viewpoint folder (the one with common and 42 in it) or Viewpoint.zip.";
        return "Choose the Viewpoint folder or Viewpoint.zip.";
    }

    /** The folder that is the mod itself (holds common/mod.info with id=Viewpoint), at or just under p. */
    static Path modFolder(Path p) {
        for (Path c : new Path[]{p, p.resolve("Viewpoint"), p.resolve("mods/Viewpoint")}) {
            if (isViewpointInfo(Paths.lines(c.resolve("common/mod.info"))) || isViewpointInfo(Paths.lines(c.resolve("42/mod.info")))) return c;
        }
        return null;
    }
    private static boolean isViewpointInfo(List<String> lines) {
        for (String l : lines) if (l.trim().equalsIgnoreCase("id=Viewpoint")) return true;
        return false;
    }
    /** The zip's folder for the mod ("Viewpoint/"), or null. */
    private static String zipRoot(ZipFile z) throws IOException {
        for (var en = z.entries(); en.hasMoreElements(); ) {
            ZipEntry e = en.nextElement();
            String n = e.getName().replace('\\', '/');
            if (!n.endsWith("common/mod.info")) continue;
            try (InputStream in = z.getInputStream(e)) {
                if (isViewpointInfo(List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")))) return n.substring(0, n.length() - "common/mod.info".length());
            }
        }
        return null;
    }

    /** Its poster picture (common/poster.png), or null: shown beside the credit. */
    static byte[] poster(Path chosen) {
        try {
            if (Files.isDirectory(chosen)) { Path m = modFolder(chosen); return m == null ? null : Files.readAllBytes(m.resolve("common/poster.png")); }
            try (ZipFile z = new ZipFile(chosen.toFile())) {
                String root = zipRoot(z);
                ZipEntry e = root == null ? null : z.getEntry(root + "common/poster.png");
                if (e == null) return null;
                try (InputStream in = z.getInputStream(e)) { return in.readAllBytes(); }
            }
        } catch (Exception e) { return null; }
    }

    /** The Viewpoint Zomboid folder, ready: the mod in its mods folder (linked, or unpacked from the zip) and only ZombieBuddy and Viewpoint on. */
    static void prepareViewpoint(Path chosen) throws IOException, InterruptedException { prepareViewpoint(chosen, null); }
    /** As above, plus Cairn Look (our own grade drawn over Viewpoint's finished picture) when this Cairn360 has it. */
    static void prepareViewpoint(Path chosen, Path home) throws IOException, InterruptedException {
        Path mods = viewpointHome().resolve("mods");
        Files.createDirectories(mods);
        Path target = mods.resolve("Viewpoint");
        if (Files.isDirectory(chosen)) {
            Path src = modFolder(chosen);
            if (src == null) throw new IOException(whyNotViewpoint(chosen));
            removeOurCopy(target);
            Process pr = new ProcessBuilder("cmd", "/c", "mklink", "/J", target.toString(), src.toString()).redirectErrorStream(true).start();
            String out = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (pr.waitFor() != 0) throw new IOException("Couldn't link the Viewpoint folder: " + out.trim());
        } else {
            Path stamp = mods.resolve("Viewpoint.from");
            String want = chosen.toAbsolutePath() + "|" + Files.getLastModifiedTime(chosen).toMillis() + "|" + Files.size(chosen);
            if (!Files.isDirectory(target) || !Files.isRegularFile(stamp) || !Files.readString(stamp).equals(want)) {
                removeOurCopy(target);
                try (ZipFile z = new ZipFile(chosen.toFile())) {
                    String root = zipRoot(z);
                    if (root == null) throw new IOException(whyNotViewpoint(chosen));
                    for (var en = z.entries(); en.hasMoreElements(); ) {
                        ZipEntry e = en.nextElement();
                        String n = e.getName().replace('\\', '/');
                        if (!n.startsWith(root) || n.contains("..")) continue;
                        Path out = target.resolve(n.substring(root.length())).normalize();
                        if (!out.startsWith(target)) continue;
                        if (e.isDirectory()) { Files.createDirectories(out); continue; }
                        Files.createDirectories(out.getParent());
                        try (InputStream in = z.getInputStream(e)) { Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING); }
                    }
                }
                Files.writeString(stamp, want);
            }
        }
        Path look = home == null ? null : home.resolve("viewpoint-look/CairnLook");
        if (look != null && Files.isRegularFile(look.resolve("42/media/java/CairnLook.jar"))) {
            Path dst = mods.resolve("CairnLook");
            if (Files.isDirectory(dst)) try (var st = Files.walk(dst)) { for (Path p : st.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p); }
            try (var st = Files.walk(look)) {
                for (Path p : st.toList()) {
                    Path q = dst.resolve(look.relativize(p).toString());
                    if (Files.isDirectory(p)) Files.createDirectories(q); else Files.copy(p, q, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            writeModList(viewpointHome(), List.of("ZombieBuddy", "Viewpoint", "CairnLook"));
        } else writeModList(viewpointHome(), List.of("ZombieBuddy", "Viewpoint"));
    }

    /** Takes away what we put at mods/Viewpoint before: a link (never what it points at) or our own unpacked copy. */
    private static void removeOurCopy(Path target) throws IOException {
        if (!Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        if (!target.startsWith(viewpointHome())) throw new IOException("Not ours: " + target);
        boolean link = Files.isSymbolicLink(target) || isJunction(target);
        if (link) {
            try { new ProcessBuilder("cmd", "/c", "rmdir", target.toString()).start().waitFor(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return;
        }
        try (var st = Files.walk(target)) {
            for (Path p : st.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        }
    }
    private static boolean isJunction(Path p) {
        try { return !p.toRealPath().equals(p.toAbsolutePath().normalize()); } catch (IOException e) { return false; }
    }

    /** A clean Zomboid folder with no mods at all. */
    static void prepareVanilla() throws IOException {
        Files.createDirectories(vanillaHome().resolve("mods"));
        writeModList(vanillaHome(), List.of());
    }

    /** The game's own list of mods that are on (Zomboid\mods\default.txt), for a folder of ours. */
    private static void writeModList(Path zomboid, List<String> on) throws IOException {
        List<String> l = new ArrayList<>(List.of("VERSION = 1,", "", "mods", "{"));
        for (String m : on) l.add("    mod = " + m + ",");
        l.addAll(List.of("}", "", "maps", "{", "}", ""));
        Files.write(zomboid.resolve("mods/default.txt"), l, StandardCharsets.UTF_8);
    }

    /** Does the game load ZombieBuddy (its installer adds it to the game's launch settings)? Viewpoint needs it. */
    static boolean zombieBuddyReady(Path game) {
        try {
            String json = Files.readString(game.resolve("ProjectZomboid64.json"));
            return json.contains("zbNative") || json.contains("ZombieBuddy");
        } catch (IOException e) { return false; }
    }

    /**
     * The game's own engine started the way Cairn360 is: Java run directly with the game's jar, not through
     * ProjectZomboid64.exe or Steam. The main class, classpath and Java options come from the game's own
     * ProjectZomboid64.json, read when you press Play (so a game update is followed), with its own Zomboid folder.
     */
    static List<String> gameCommand(Path home, Path game, Path zomboid, boolean offline, int memoryGB) throws IOException {
        String json = Files.readString(game.resolve("ProjectZomboid64.json"));
        java.util.regex.Matcher mm = java.util.regex.Pattern.compile("\"mainClass\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        String main = mm.find() ? mm.group(1).replace('/', '.') : "zombie.gameStates.MainScreenState";
        List<String> cp = new ArrayList<>();
        for (String s : jsonList(json, "classpath")) cp.add(game.resolve(s).normalize().toString());
        if (cp.isEmpty()) { cp.add(game.toString()); cp.add(game.resolve("projectzomboid.jar").toString()); }
        Path exe = home.resolve("jdk/bin/javaw.exe");
        if (!Files.isRegularFile(exe)) exe = home.resolve("jdk/bin/java.exe");
        if (!Files.isRegularFile(exe)) exe = game.resolve("jre64/bin/java.exe");
        List<String> c = new ArrayList<>(List.of(exe.toString()));
        for (String a : jsonList(json, "vmArgs")) {
            if (a.startsWith("-Xmx")) a = "-Xmx" + memoryGB + "g";
            else if (a.startsWith("-Djava.library.path=")) a = "-Djava.library.path=" + game.resolve("win64") + java.io.File.pathSeparator + game;
            else if (a.startsWith("-Dzomboid.steam=")) a = "-Dzomboid.steam=" + (offline ? "0" : "1");
            else if (offline && (a.contains("zbNative") || a.contains("ZombieBuddy"))) continue;   // vanilla: not even ZombieBuddy
            c.add(a);
        }
        if (c.stream().noneMatch(a -> a.startsWith("-XX:+Use") && a.endsWith("GC"))) c.add("-XX:+UseG1GC");
        c.addAll(List.of("-cp", String.join(java.io.File.pathSeparator, cp), main, "-cachedir=" + zomboid));
        if (offline) c.add("-nosteam");
        return c;
    }

    /** The strings of the first "name": [ ... ] list in the game's json (the top-level one, before the per-Windows-version extras). */
    private static List<String> jsonList(String json, String name) {
        List<String> out = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"" + name + "\"\\s*:\\s*\\[(.*?)\\]", java.util.regex.Pattern.DOTALL).matcher(json);
        if (!m.find()) return out;
        java.util.regex.Matcher s = java.util.regex.Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(m.group(1));
        while (s.find()) out.add(s.group(1).replace("\\\\", "\\").replace("\\/", "/"));
        return out;
    }
}

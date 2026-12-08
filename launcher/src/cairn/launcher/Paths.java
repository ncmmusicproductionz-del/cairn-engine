package cairn.launcher;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Where things are: the player's Project Zomboid (found through Steam), Cairn360's own folder, and the launcher's settings. */
final class Paths {
    private Paths() {}

    /** A Project Zomboid install has its jar and its media folder. */
    static boolean isGame(Path p) {
        return p != null && Files.isRegularFile(p.resolve("projectzomboid.jar")) && Files.isDirectory(p.resolve("media"));
    }
    /** Why a folder isn't the game, in a sentence; null when it is. */
    static String whyNotGame(Path p) {
        if (p == null || p.toString().isBlank()) return "Choose the Project Zomboid folder.";
        if (!Files.isDirectory(p)) return "That folder doesn't exist.";
        if (isGame(p)) return null;
        if (p.getFileName() != null && p.getFileName().toString().equalsIgnoreCase("media") && isGame(p.getParent())) return "That's the media folder: choose the folder above it.";
        if (isGame(p.resolve("ProjectZomboid"))) return "Choose the ProjectZomboid folder inside it.";
        return "No projectzomboid.jar and media folder here.";
    }

    /** Steam's own folder, from the registry (no admin rights needed to read it). */
    static Path steamFolder() {
        try {
            Process pr = new ProcessBuilder("reg", "query", "HKCU\\Software\\Valve\\Steam", "/v", "SteamPath").redirectErrorStream(true).start();
            String out = new String(pr.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Matcher m = Pattern.compile("SteamPath\\s+REG_SZ\\s+(.+)").matcher(out);
            if (m.find()) return Path.of(m.group(1).trim().replace('/', '\\'));
        } catch (Exception ignored) { }
        return null;
    }

    /** Every place Project Zomboid might be: a remembered folder, Steam and its library folders, then the usual spots on each drive. */
    static Path findGame(Path remembered) {
        Set<Path> c = new LinkedHashSet<>();
        String env = System.getenv("CAIRN_GAME_PATH");
        if (remembered != null) c.add(remembered);
        if (env != null && !env.isBlank()) c.add(Path.of(env.replace("\"", "").trim()));
        Path steam = steamFolder();
        if (steam != null) {
            c.add(steam.resolve("steamapps/common/ProjectZomboid"));
            Path vdf = steam.resolve("steamapps/libraryfolders.vdf");
            try {
                Matcher m = Pattern.compile("\"path\"\\s+\"([^\"]+)\"").matcher(Files.readString(vdf));
                while (m.find()) c.add(Path.of(m.group(1).replace("\\\\", "\\")).resolve("steamapps/common/ProjectZomboid"));
            } catch (IOException ignored) { }
        }
        for (java.io.File root : java.io.File.listRoots()) {
            for (String s : new String[]{"SteamLibrary\\steamapps\\common\\ProjectZomboid", "Steam\\steamapps\\common\\ProjectZomboid",
                    "Program Files (x86)\\Steam\\steamapps\\common\\ProjectZomboid", "Program Files\\Steam\\steamapps\\common\\ProjectZomboid",
                    "Games\\Steam\\steamapps\\common\\ProjectZomboid", "Games\\SteamLibrary\\steamapps\\common\\ProjectZomboid", "ProjectZomboid"})
                c.add(root.toPath().resolve(s));
        }
        for (Path p : c) if (isGame(p)) return p;
        return null;
    }

    /** The folder the launcher runs from: beside Cairn360.exe when installed, or the build folder when run by hand. */
    static Path home() {
        String set = System.getProperty("cairn.home");
        if (set != null) return Path.of(set);
        String exe = System.getProperty("jpackage.app-path");
        if (exe != null) return Path.of(exe).toAbsolutePath().getParent();
        return Path.of("").toAbsolutePath();
    }

    /** The Cairn360 mod folder (models, shaders, texture packs): in the install, else the Zomboid workshop copy. */
    static Path cairnMod(Path home) {
        Path repo = home.resolve("mod/Cairn360");
        if (isRepo(home) && Files.isDirectory(repo)) return repo;
        Path in = home.resolve("Cairn360/Contents/mods/Cairn360");
        if (Files.isDirectory(in)) return in;
        return Path.of(System.getProperty("user.home"), "Zomboid/Workshop/Cairn360/Contents/mods/Cairn360");
    }

    /** Is this folder a checkout of the GitHub repository (built by Setup.ps1)? */
    static boolean isRepo(Path home) { return Files.isDirectory(home.resolve("src/main/java")) && Files.isDirectory(home.resolve("launcher/src")); }

    /** Is this folder a Cairn360 install (the engine and its Java are in it)? */
    static boolean isCairn(Path home) {
        if (isRepo(home)) return Files.isRegularFile(home.resolve("jdk/bin/java.exe")) && Files.isDirectory(home.resolve("out/classes"));
        return Files.isRegularFile(home.resolve("jdk/bin/java.exe")) && Files.isDirectory(home.resolve("editor/shots/classes"));
    }

    // ---------------------------------------------------------------- the launcher's own settings
    static Properties load(Path home) {
        Properties p = new Properties();
        Path f = home.resolve("launcher.properties");
        try (var in = Files.newInputStream(f)) { p.load(in); } catch (IOException ignored) { }
        return p;
    }
    static void save(Path home, Properties p) {
        try (var out = Files.newOutputStream(home.resolve("launcher.properties"))) { p.store(out, "Cairn360 launcher"); } catch (IOException ignored) { }
    }

    /** Free space on the drive a folder is (or would be) on, in bytes. */
    static long freeSpace(Path p) {
        Path q = p.toAbsolutePath();
        while (q != null && !Files.exists(q)) q = q.getParent();
        try { return q == null ? -1 : Files.getFileStore(q).getUsableSpace(); } catch (IOException e) { return -1; }
    }
    static String size(long bytes) {
        if (bytes < 0) return "?";
        double g = bytes / 1073741824.0;
        if (g >= 1) return String.format("%.1f GB", g);
        if (bytes >= 1048576) return String.format("%.0f MB", bytes / 1048576.0);
        return String.format("%.0f KB", Math.max(1, bytes / 1024.0));
    }
    static List<String> lines(Path f) {
        try { return Files.readAllLines(f, StandardCharsets.UTF_8); } catch (IOException e) { return new ArrayList<>(); }
    }
}

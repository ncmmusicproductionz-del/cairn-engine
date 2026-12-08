/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.shaders;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * Cairn's stand-in for the shader-pack picker that ARF talks to. Same static API ARF was built
 * against (folder / entries / selected / select / isEnabled / setEnabled), backed by Cairn's own
 * settings file instead of the Minecraft-shaderpack mod. Only ARF packs are listed.
 *
 * Packs live in Zomboid/shaderpacks/ (ARF installs its bundled packs there on first run);
 * the choice is saved in Zomboid/cairn/arf.properties.
 */
public final class AtomicShaders {

    private static volatile Path root;
    private static volatile Boolean enabled;
    private static volatile String selected;
    private static volatile boolean cairnDefaultApplied;

    private AtomicShaders() {}

    /** Zomboid user folder (where saves, mods and console.txt live). */
    private static Path zomboidDir() {
        Path r = root;
        if (r != null) return r;
        String dir = null;
        try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
        if (dir == null || dir.isEmpty()) dir = System.getProperty("user.home") + "/Zomboid";
        root = r = Path.of(dir);
        return r;
    }

    /** For tests and tools: use another base folder instead of the Zomboid folder. */
    public static void setRoot(Path base) { root = base; enabled = null; selected = null; }

    public static Path folder() {
        Path p = zomboidDir().resolve("shaderpacks");
        try { Files.createDirectories(p); } catch (IOException ignored) { }
        return p;
    }

    /** "name|arf" for every ARF pack folder or zip, sorted by name. */
    public static List<String> entries() {
        List<String> out = new ArrayList<>();
        try (Stream<Path> s = Files.list(folder())) {
            s.filter(p -> {
                try { return atomics.arf.ArfRuntime.isArfPackPath(p); } catch (Throwable t) { return false; }
            }).map(p -> p.getFileName().toString()).sorted(String::compareToIgnoreCase).forEach(n -> out.add(n + "|arf"));
        } catch (IOException ignored) { }
        return out;
    }

    public static boolean isEnabled() {
        load();
        return enabled;
    }

    public static void setEnabled(boolean on) {
        load();
        enabled = on;
        save();
    }

    /** Selected pack folder name, or "" for ARF's built-in default. */
    public static String selected() {
        load();
        return selected;
    }

    public static void select(String name) {
        load();
        selected = name == null ? "" : name;
        save();
    }

    /**
     * Cairn starts with ARF switched off. Run after ARF's own first-run setup (which turns its
     * example pack on): the first time Cairn sees this settings file it switches ARF off once;
     * from then on the player's choice (F8, the ARF panel) is kept.
     */
    public static void applyCairnDefault() {
        load();
        if (cairnDefaultApplied) return;
        cairnDefaultApplied = true;
        enabled = false;
        save();
    }

    /** One-line state for the ARF panel ("Minecraft packs" line in the original loader). */
    public static String status() {
        load();
        int n = entries().size();
        return (enabled ? "on" : "off") + ", " + n + " ARF pack" + (n == 1 ? "" : "s") + " in " + folder()
                + (selected.isEmpty() ? "" : ", selected " + selected);
    }

    /** Re-read the selection from disk (after the file was edited by hand). */
    public static synchronized void reload() {
        enabled = null;
        selected = null;
        load();
    }

    // ------------------------------------------------------------------ settings file

    private static Path settingsFile() {
        // -Dcairn.arfFile=path: a mode of its own (Viewpoint style) keeps its own pack choice
        String own = System.getProperty("cairn.arfFile");
        if (own != null && !own.isBlank()) return Path.of(own);
        return zomboidDir().resolve("cairn").resolve("arf.properties");
    }

    private static synchronized void load() {
        if (enabled != null) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(settingsFile())) {
            p.load(in);
        } catch (IOException ignored) {
            // first run: ARF's firstRun() picks ARF-Example
        }
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "false"));
        selected = p.getProperty("selected", "");
        cairnDefaultApplied = Boolean.parseBoolean(p.getProperty("cairnDefaultOff", "false"));
    }

    private static synchronized void save() {
        Properties p = new Properties();
        p.setProperty("enabled", String.valueOf(enabled));
        p.setProperty("selected", selected == null ? "" : selected);
        p.setProperty("cairnDefaultOff", String.valueOf(cairnDefaultApplied));
        try {
            Files.createDirectories(settingsFile().getParent());
            try (OutputStream out = Files.newOutputStream(settingsFile())) {
                p.store(out, "Cairn ARF shader pack selection");
            }
        } catch (IOException ignored) { }
    }
}

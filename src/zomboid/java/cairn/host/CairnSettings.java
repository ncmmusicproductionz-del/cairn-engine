/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Cairn's own settings: a flat key/value store saved in Zomboid/cairn/settings.properties.
 * Lua reads and writes it through {@code CairnAPI.setting / setSetting / flag / setFlag}
 * (and the AtomicHD option pages through the PZ3DGarden compatibility table).
 *
 * Keys Java reads: skybox, footage, viewRadius, fov, bushes3d, rugs3d, start3d, lastView.
 * Any other key is stored for Lua.
 */
public final class CairnSettings {

    private static final Properties props = new Properties();
    private static boolean loaded;
    private static volatile int version;

    private CairnSettings() {}

    private static Path file() {
        // -Dcairn.settingsFile=path: a mode of its own (Viewpoint style) keeps its own settings
        String own = System.getProperty("cairn.settingsFile");
        if (own != null && !own.isBlank()) return Path.of(own);
        String dir = null;
        try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
        if (dir == null || dir.isEmpty()) dir = System.getProperty("user.home") + "/Zomboid";
        return Path.of(dir, "cairn", "settings.properties");
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Path f = file();
        if (!read(f)) read(f.resolveSibling("settings.properties.bak"));   // the last good copy
        // A save cut short by a crash or power cut can leave a run of NUL bytes in the file,
        // which reads back as one long junk key: drop anything that isn't a real key.
        boolean junk = false;
        for (Object k : new java.util.ArrayList<>(props.keySet())) {
            if (!(k instanceof String key) || junkKey(key)) { props.remove(k); junk = true; }
        }
        if (junk) CairnHost.log("settings: dropped damaged entries from " + f.getFileName());
        if (migrate() || junk) save();
    }

    private static boolean read(Path f) {
        if (!Files.isRegularFile(f)) return false;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(f)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            CairnHost.log("settings: could not read " + f.getFileName() + " (" + e + ")");
            return false;
        }
        if (p.isEmpty()) return false;
        props.clear();
        props.putAll(p);
        return true;
    }

    private static boolean junkKey(String k) {
        if (k.isEmpty() || k.length() > 120) return true;
        for (int i = 0; i < k.length(); i++) {
            char c = k.charAt(i);
            if (c < 0x20 || c == 0x7F) return true;
        }
        return false;
    }

    /** The settings format this version writes (see migrate). */
    private static final int FORMAT = 126;

    /**
     * One-time changes for players coming from an older version. 1.26: every sprite without a
     * model now gets a shape carved from its own picture, so hiding them is no longer needed (it
     * left holes where roof pieces, beds, lamps and grass should be); fine meshes on.
     */
    private static boolean migrate() {
        int was = 0;
        try { was = Integer.parseInt(props.getProperty("settingsFormat", "0").trim()); } catch (NumberFormatException ignored) { }
        if (was >= FORMAT) return false;
        if (was < 126) {
            props.remove("hideUnassigned");
            props.remove("fineMeshes");
        }
        props.setProperty("settingsFormat", Integer.toString(FORMAT));
        return true;
    }

    private static volatile boolean dirty;
    private static Thread writer;

    /**
     * Saves soon, off the game's threads: a slider dragged across its range changes a setting
     * every frame, and each write goes to disk. The file is written whole to a temporary file and
     * then swapped in, so a crash mid-write can never leave a damaged settings file behind.
     */
    private static synchronized void save() {
        dirty = true;
        if (writer != null) return;
        writer = new Thread(() -> {
            while (true) {
                try { Thread.sleep(400); } catch (InterruptedException e) { /* flush now */ }
                synchronized (CairnSettings.class) {
                    if (!dirty) { writer = null; return; }
                    dirty = false;
                }
                writeNow();
            }
        }, "cairn-settings");
        writer.setDaemon(true);
        writer.start();
        if (!hooked) {
            hooked = true;
            try { Runtime.getRuntime().addShutdownHook(new Thread(CairnSettings::flush, "cairn-settings-flush")); } catch (Throwable ignored) { }
        }
    }

    private static boolean hooked;

    /** Writes pending changes at once (the game is closing). */
    public static void flush() {
        boolean d;
        synchronized (CairnSettings.class) { d = dirty; dirty = false; }
        if (d) writeNow();
    }

    private static void writeNow() {
        Properties snap = new Properties();
        synchronized (CairnSettings.class) { snap.putAll(props); }
        Path f = file();
        Path tmp = f.resolveSibling("settings.properties.tmp");
        try {
            Files.createDirectories(f.getParent());
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp.toFile())) {
                snap.store(out, "Cairn settings");
                out.flush();
                out.getFD().sync();
            }
            if (Files.isRegularFile(f)) {
                try { Files.copy(f, f.resolveSibling("settings.properties.bak"), java.nio.file.StandardCopyOption.REPLACE_EXISTING); } catch (IOException ignored) { }
            }
            try {
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            CairnHost.log("could not save settings: " + e);
        }
    }

    /** Bumped on every change, so the scanner can rebuild when a world setting changes. */
    public static int version() { return version; }

    public static synchronized String get(String key, String def) {
        // -Dcairn.set.<key>=value: a test run's own value, never written to anyone's settings
        String forced = System.getProperty("cairn.set." + key);
        if (forced != null) return forced;
        load();
        return props.getProperty(key, def);
    }

    public static synchronized void set(String key, String value) {
        load();
        String v = value == null ? "" : value;
        if (v.equals(props.getProperty(key))) return;
        if (v.isEmpty()) props.remove(key); else props.setProperty(key, v);
        // "look.*" keys only change the finishing pass and "ui.*" keys only the menu: no world rebuild for them
        if (key.startsWith("look.")) lookVersion++;
        else if (!key.startsWith("ui.")) version++;
        save();
    }

    private static volatile int lookVersion;

    /** Bumped when a "look.*" (picture finishing) setting changes. */
    public static int lookVersion() { return lookVersion; }

    public static boolean flag(String key, boolean def) {
        String v = get(key, null);
        if (v == null || v.isEmpty()) return def;
        return v.equalsIgnoreCase("true") || v.equals("1") || v.equalsIgnoreCase("on");
    }

    public static void setFlag(String key, boolean on) { set(key, on ? "true" : "false"); }

    public static float number(String key, float def, float min, float max) {
        String v = get(key, null);
        float f = def;
        if (v != null && !v.isEmpty()) {
            try { f = Float.parseFloat(v.trim()); } catch (NumberFormatException ignored) { }
        }
        return Math.max(min, Math.min(max, f));
    }

    /** Most the 3D world radius can be set to (past 40 it is heavy, past 80 a big PC; the loaded area caps it). */
    public static final int MAX_RADIUS = 160;

    /**
     * Full-detail radius around the player, in tiles. Never past the area the game has loaded
     * (FarSight sets it; vanilla is 76 tiles each way): past it there is nothing to build.
     */
    public static int viewRadius() {
        int r = Math.min(radiusCap, Math.round(number("viewRadius", 22, 12, MAX_RADIUS)));
        int loaded = FarSight.radiusTiles();
        if (loaded > 0) r = Math.min(r, Math.max(12, loaded - 6));
        return r;
    }

    /** What the setting asks for (the menu shows when the loaded area holds it back). */
    public static int wantedRadius() { return Math.round(number("viewRadius", 22, 12, MAX_RADIUS)); }

    /** Lowered for this session when the 3D world didn't fit in memory. */
    static volatile int radiusCap = MAX_RADIUS;

    /** First-person field of view in degrees (third person uses 10 less). */
    public static float fov() { return number("fov", 75, 50, 110); }
}

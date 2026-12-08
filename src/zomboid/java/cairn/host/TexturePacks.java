/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cairn texture packs: folders that change how the 3D world looks without touching the mod.
 *
 * Where packs live (each pack is one folder):
 *  - {@code <Zomboid>/cairn/texturepacks/<Pack>/} - your own, no modding needed;
 *  - {@code media/cairn/texturepacks/<Pack>/} in any loaded mod (Cairn ships its examples here,
 *    and Workshop add-ons can ship packs the same way).
 *
 * Nothing is on until it is ticked in Options > Mods > Cairn360 > Texture packs (setting
 * {@code texturePacks}: comma-separated folder names, first = wins over the later ones).
 *
 * What a pack can contain (anything left out falls through to the next pack, then to Cairn):
 *  - {@code materials/NAME.png}, {@code rugs/rug_SPRITE.png}, {@code sky/skybox_NAME.png}:
 *    replace Cairn's own files of the same name (furniture materials, foliage cards, rugs, skies);
 *  - {@code tiles/SPRITE.png}: replaces a game sprite's art in 3D. Same picture as the game's
 *    sprite (the whole untrimmed frame, any resolution, same proportions);
 *  - {@code floors/SPRITE.png}: a top-down picture for one floor tile;
 *  - rules in {@code pack.txt} (see {@link #load}).
 *
 * Main thread (the options page reads {@link #listing()} at boot).
 */
public final class TexturePacks {

    private TexturePacks() {}

    /** One pack folder. */
    public record Pack(String id, String name, String author, String description, Path dir,
                       List<String[]> tints, List<String[]> floors) {}

    private static String lastSetting;
    private static List<Pack> enabled = List.of();
    private static int generation;
    private static final Map<String, Object> cache = new java.util.HashMap<>();
    private static final Object NONE = new Object();

    /** Bumps whenever the set of enabled packs changes (callers drop their caches). */
    public static int generation() {
        refresh();
        return generation;
    }

    /** Enabled packs, highest priority first. */
    static List<Pack> enabled() {
        refresh();
        return enabled;
    }

    /** The seasonal pack for the game's calendar ("Autumn_Knox" Sep-Nov, "Winter_Knox" Dec-Feb), or null. */
    static String seasonalPack() {
        if (!CairnSettings.flag("seasonalPacks", true)) return null;
        int month;
        try { month = zombie.GameTime.getInstance().getMonth(); } catch (Throwable t) { return null; }   // 0 = January
        if (month >= 8 && month <= 10) return "Autumn_Knox";
        if (month == 11 || month <= 1) return "Winter_Knox";
        return null;
    }

    private static void refresh() {
        String s = CairnSettings.get("texturePacks", "");
        // the season's pack goes last, so packs you ticked yourself win over it
        String season = seasonalPack();
        if (season != null && !("," + s + ",").contains("," + season + ",")) s = s.isEmpty() ? season : s + "," + season;
        if (s.equals(lastSetting)) return;
        lastSetting = s;
        Map<String, Pack> all = new LinkedHashMap<>();
        for (Pack p : scan()) all.putIfAbsent(p.id, p);
        List<Pack> on = new ArrayList<>();
        for (String id : s.split(",")) {
            Pack p = all.get(id.trim());
            if (p != null && !on.contains(p)) on.add(p);
        }
        enabled = List.copyOf(on);
        cache.clear();
        generation++;
        ModFiles.reset();
        if (!on.isEmpty()) {
            StringBuilder b = new StringBuilder();
            for (Pack p : on) b.append(b.length() == 0 ? "" : ", ").append(p.name);
            CairnHost.log("texture packs on: " + b);
        }
    }

    // ------------------------------------------------------------------ finding packs

    static Path userFolder() {
        String dir = null;
        try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
        if (dir == null || dir.isEmpty()) dir = System.getProperty("user.home") + "/Zomboid";
        return Path.of(dir, "cairn", "texturepacks");
    }

    /** Every pack folder that exists (user folder first, then mods in load order), by folder name. */
    static List<Pack> scan() {
        List<Path> roots = new ArrayList<>();
        Path user = userFolder();
        ensureUserFolder(user);
        roots.add(user);
        for (Path m : ModFolders.loaded()) roots.add(m.resolve("media/cairn/texturepacks"));
        List<Pack> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Path r : roots) {
            if (!Files.isDirectory(r)) continue;
            try (var s = Files.list(r)) {
                for (Path d : (Iterable<Path>) s.sorted()::iterator) {
                    if (!Files.isDirectory(d)) continue;
                    String id = d.getFileName().toString();
                    if (id.startsWith(".") || id.startsWith("_") || !seen.add(id)) continue;
                    out.add(load(id, d));
                }
            } catch (IOException e) {
                CairnHost.log("texture packs: cannot read " + r + ": " + e);
            }
        }
        return out;
    }

    /**
     * Reads {@code pack.txt}. Lines (# starts a comment):
     * <pre>
     * name = Winter Knox
     * author = AtomicHD
     * description = Snow on the ground and frosted bushes.
     * tint  PREFIX = r g b              # multiply the colour of game sprites whose name starts with PREFIX
     * floor PREFIX = FILE.png [tiles]   # top-down picture for those floor tiles, one picture per [tiles] x [tiles]
     * </pre>
     */
    public static Pack load(String id, Path dir) {
        String name = id.replace('_', ' '), author = "", desc = "";
        List<String[]> tints = new ArrayList<>(), floors = new ArrayList<>();
        Path f = dir.resolve("pack.txt");
        if (Files.isRegularFile(f)) {
            try {
                for (String raw : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    String line = raw;
                    int hash = line.indexOf('#');
                    if (hash >= 0) line = line.substring(0, hash);
                    line = line.trim();
                    int eq = line.indexOf('=');
                    if (line.isEmpty() || eq < 0) continue;
                    String key = line.substring(0, eq).trim(), val = line.substring(eq + 1).trim();
                    String lk = key.toLowerCase(Locale.ROOT);
                    if (lk.equals("name")) name = val;
                    else if (lk.equals("author")) author = val;
                    else if (lk.equals("description")) desc = val;
                    else if (lk.startsWith("tint ")) tints.add(new String[]{key.substring(5).trim(), val});
                    else if (lk.startsWith("floor ")) floors.add(new String[]{key.substring(6).trim(), val});
                }
            } catch (IOException | RuntimeException e) {
                CairnHost.log("texture pack " + id + ": cannot read pack.txt: " + e);
            }
        }
        return new Pack(id, name, author, desc, dir, tints, floors);
    }

    private static boolean userFolderMade;

    private static void ensureUserFolder(Path user) {
        if (userFolderMade) return;
        userFolderMade = true;
        try {
            Files.createDirectories(user);
            Path readme = user.resolve("README.txt");
            if (!Files.exists(readme)) {
                Files.writeString(readme, """
                        Cairn360 texture packs (by AtomicHD - https://www.youtube.com/atomichd)

                        Put each texture pack in its own folder here, then hold F7 in game for the
                        Cairn menu > Packs > Rescan folders, and click the pack to turn it on
                        (or restart and tick it in Options > Mods > Cairn360 > Texture packs).
                        Packs change the 3D view only. Anything a pack doesn't include stays as it was.

                        Inside a pack folder (all optional):
                          pack.txt            name, author, description and rules (see below)
                          materials/NAME.png  replaces Cairn's material NAME (furniture, foliage cards...)
                          rugs/rug_SPRITE.png replaces a rug picture
                          sky/skybox_NAME.png replaces a skybox (2:1 panorama)
                          tiles/SPRITE.png    replaces a game sprite's art in 3D: the whole frame, any size,
                                              same proportions as the game's sprite
                          floors/SPRITE.png   a square top-down picture for one floor tile

                        pack.txt rules:
                          name = My Pack
                          author = Me
                          description = What it does.
                          tint  blends_natural_01 = 1.0 0.8 0.6     colour game sprites starting with that name
                          floor blends_natural_01 = snow.png 2       a top-down picture over those floors (2x2 tiles each)

                        Cairn's example packs (in the mod's media/cairn/texturepacks folder) show all of this.
                        """, StandardCharsets.UTF_8);
            }
        } catch (IOException | RuntimeException ignored) {
            // read-only folders are fine: packs from mods still work
        }
    }

    /** For the options page: "id|name|description" entries joined by newlines. */
    public static String listing() {
        StringBuilder b = new StringBuilder();
        for (Pack p : scan()) {
            if (b.length() > 0) b.append('\n');
            String d = p.description + (p.author.isEmpty() ? "" : " (by " + p.author + ")");
            b.append(p.id).append('|').append(p.name.replace('|', '/')).append('|').append(d.replace('|', '/').replace('\n', ' '));
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ lookups

    /** A file under {@code media/cairn/} (rel without that prefix) from the enabled packs, or null. */
    static Path file(String rel) {
        for (Pack p : enabled()) {
            Path f = p.dir.resolve(rel);
            if (Files.isRegularFile(f)) return f;
        }
        return null;
    }

    /** Replacement art for a game sprite (whole frame), or null. */
    static Path tile(String sprite) {
        if (sprite == null || enabled().isEmpty()) return null;
        Object hit = cache.computeIfAbsent("t:" + sprite, k -> {
            Path f = file("tiles/" + sprite + ".png");
            return f == null ? NONE : f;
        });
        return hit == NONE ? null : (Path) hit;
    }

    /** A top-down floor picture for this floor sprite: {path, tiles per picture}, or null. */
    static Object[] floor(String sprite) {
        if (sprite == null || enabled().isEmpty()) return null;
        Object hit = cache.computeIfAbsent("f:" + sprite, k -> {
            for (Pack p : enabled) {
                Path f = p.dir.resolve("floors/" + sprite + ".png");
                if (Files.isRegularFile(f)) return new Object[]{f, 1f};
                for (String[] r : p.floors) {
                    if (!sprite.startsWith(r[0])) continue;
                    String[] v = r[1].split("\\s+");
                    Path img = p.dir.resolve(v[0]);
                    if (!Files.isRegularFile(img)) continue;
                    float n = 1f;
                    try { if (v.length > 1) n = Math.max(0.25f, Math.min(16f, Float.parseFloat(v[1]))); } catch (NumberFormatException ignored) { }
                    return new Object[]{img, n};
                }
            }
            return NONE;
        });
        return hit == NONE ? null : (Object[]) hit;
    }

    /** Colour multiplier for a game sprite from the packs' tint rules (longest prefix in the first pack that has one), or null. */
    static float[] tint(String sprite) {
        if (sprite == null || enabled().isEmpty()) return null;
        Object hit = cache.computeIfAbsent("c:" + sprite, k -> {
            for (Pack p : enabled) {
                String[] best = null;
                for (String[] r : p.tints) if (sprite.startsWith(r[0]) && (best == null || r[0].length() > best[0].length())) best = r;
                if (best == null) continue;
                String[] v = best[1].split("\\s+");
                try {
                    return new float[]{Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])};
                } catch (RuntimeException e) {
                    return NONE;
                }
            }
            return NONE;
        });
        return hit == NONE ? null : (float[]) hit;
    }

    // ------------------------------------------------------------------ for the Cairn menu (Lua)

    /** Look at the pack folders again (new folders, edited pack.txt) and reload the enabled packs' files. */
    public static void rescan() {
        lastSetting = null;
        refresh();
    }

    /**
     * Every pack found: "id|name|author|description|where|tiles|materials|on" lines, where = "Cairn",
     * "your folder" or the mod's folder name, tiles / materials = how many files it replaces, on =
     * "ticked", "season" or "".
     */
    public static String details() {
        refresh();
        Path user = userFolder();
        String season = seasonalPack();
        StringBuilder b = new StringBuilder();
        for (Pack p : scan()) {
            if (b.length() > 0) b.append('\n');
            String where;
            if (p.dir.startsWith(user)) where = "your folder";
            else {
                // <mod>/[42/]media/cairn/texturepacks/<pack>
                Path mod = p.dir;
                for (int i = 0; i < 4 && mod != null; i++) mod = mod.getParent();
                String m = mod == null || mod.getFileName() == null ? "a mod" : mod.getFileName().toString();
                if ((m.equals("42") || m.equals("common")) && mod.getParent() != null && mod.getParent().getFileName() != null)
                    m = mod.getParent().getFileName().toString();
                where = m.toLowerCase(Locale.ROOT).contains("cairn") ? "Cairn" : m;
            }
            String on = "";
            for (Pack e : enabled) if (e.id.equals(p.id)) on = p.id.equals(season) ? "season" : "ticked";
            if (p.id.equals(season) && on.isEmpty()) on = "season";
            b.append(p.id).append('|').append(clean(p.name)).append('|').append(clean(p.author)).append('|')
                    .append(clean(p.description)).append('|').append(clean(where)).append('|')
                    .append(count(p.dir.resolve("tiles")) + count(p.dir.resolve("floors"))).append('|')
                    .append(count(p.dir.resolve("materials")) + count(p.dir.resolve("rugs")) + count(p.dir.resolve("sky"))).append('|')
                    .append(on);
        }
        return b.toString();
    }

    private static String clean(String s) { return s == null ? "" : s.replace('|', '/').replace('\n', ' '); }

    private static int count(Path dir) {
        if (!Files.isDirectory(dir)) return 0;
        try (var s = Files.list(dir)) {
            return (int) s.filter(f -> f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".png")).count();
        } catch (IOException e) {
            return 0;
        }
    }

    /** "month|season|seasonal pack id" for the game's date (pack id empty when none or seasons are off). */
    public static String seasonInfo() {
        int month = -1;
        try { month = zombie.GameTime.getInstance().getMonth(); } catch (Throwable ignored) { }
        String[] names = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
        String m = month >= 0 && month < 12 ? names[month] : "";
        String season = month < 0 ? "" : month == 11 || month <= 1 ? "Winter" : month <= 4 ? "Spring" : month <= 7 ? "Summer" : "Autumn";
        String p = seasonalPack();
        return m + "|" + season + "|" + (p == null ? "" : p);
    }

    /** Names of the packs in use now, highest priority first ("" when none). */
    public static String activeNames() {
        StringBuilder b = new StringBuilder();
        for (Pack p : enabled()) b.append(b.length() == 0 ? "" : ", ").append(p.name);
        return b.toString();
    }

    public static String userFolderPath() { return userFolder().toString(); }
}

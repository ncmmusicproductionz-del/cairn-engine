/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.FurnitureShapes.Kind;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Exact sprite -> 3D model assignments, from {@code media/cairn/models/sprite_models.txt}
 * (an enabled texture pack or another mod can ship its own copy, which wins).
 *
 * Lines: {@code sprite_name = WHAT}, or {@code prefix* = WHAT} for a family (an exact name beats
 * the longest prefix). WHAT is one of:
 *  - a furniture kind ({@code FRIDGE}, {@code CHAIR}, {@code PICNIC_TABLE}...), optionally followed
 *    by a height in metres;
 *  - {@code CARD material [height]}: upright crossed foliage cards with one of Cairn's materials;
 *  - {@code DECAL}: flat on the floor; {@code BILLBOARD}: the game's picture standing upright;
 *  - {@code NONE}: no model (the usual fallback).
 *
 * Your own assignments, made in the Cairn menu's Sprites page, are kept in
 * {@code Zomboid/cairn/models/sprite_models.txt} (same format) and win over every other list.
 *
 * Main thread.
 */
public final class SpriteModels {

    private SpriteModels() {}

    enum Type { KIND, CARD, DECAL, BILLBOARD, NONE }

    record Entry(Type type, Kind kind, String material, float height) {}

    private static final Map<String, Entry> exact = new HashMap<>();
    private static final List<Map.Entry<String, Entry>> prefixes = new ArrayList<>();
    private static final Map<String, Entry> cache = new HashMap<>();
    /** Sprites with an exact line in your own list (the Cairn menu). */
    private static final java.util.Set<String> userNames = new java.util.HashSet<>();
    private static final Entry MISS = new Entry(Type.NONE, null, null, Float.NaN);
    private static int loadedFor = Integer.MIN_VALUE, userVersion, loadedUser = -1;

    /** The entry for a sprite, or null when the table says nothing about it. */
    static Entry of(String sprite) {
        if (sprite == null) return null;
        ensure();
        Entry e = cache.get(sprite);
        if (e == null) {
            e = exact.get(sprite);
            if (e == null) {
                int best = -1;
                for (Map.Entry<String, Entry> p : prefixes) {
                    if (sprite.startsWith(p.getKey()) && p.getKey().length() > best) {
                        best = p.getKey().length();
                        e = p.getValue();
                    }
                }
            }
            if (e == null) e = MISS;
            cache.put(sprite, e);
        }
        return e == MISS ? null : e;
    }

    /** True when the table gives this sprite a furniture model. */
    static boolean hasKind(String sprite) {
        Entry e = of(sprite);
        return e != null && e.type == Type.KIND;
    }

    private static void ensure() {
        int gen = TexturePacks.generation();
        if (gen == loadedFor && userVersion == loadedUser) return;
        loadedFor = gen;
        loadedUser = userVersion;
        exact.clear();
        prefixes.clear();
        cache.clear();
        read(ModFiles.find("media/cairn/models/sprite_models.txt"), false);
        userNames.clear();
        Path user = userFile();
        if (Files.isRegularFile(user)) read(user, true);
    }

    /** True when you gave this exact sprite a model in the Cairn menu (it then wins over the wall-piece handling too). */
    static boolean isUser(String sprite) {
        if (sprite == null) return false;
        ensure();
        return userNames.contains(sprite);
    }

    private static void read(Path f) { read(f, false); }

    private static void read(Path f, boolean user) {
        if (f == null) return;
        int n = 0;
        try {
            for (String raw : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String line = raw;
                int hash = line.indexOf('#');
                if (hash >= 0) line = line.substring(0, hash);
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                Entry e = parse(line.substring(eq + 1).trim());
                if (e == null) {
                    CairnHost.log("sprite_models.txt: cannot read \"" + raw.trim() + "\"");
                    continue;
                }
                for (String key : line.substring(0, eq).split(",")) {
                    key = key.trim();
                    if (key.isEmpty()) continue;
                    if (key.endsWith("*")) prefixes.add(Map.entry(key.substring(0, key.length() - 1), e));
                    else {
                        exact.put(key, e);
                        if (user) userNames.add(key);
                    }
                    n++;
                }
            }
        } catch (Exception ex) {
            CairnHost.log("sprite_models.txt unreadable: " + ex);
        }
        CairnHost.log("sprite models: " + n + " assignments from " + f);
    }

    // ------------------------------------------------------------------ your own assignments (Cairn menu)

    static Path userFile() {
        return TexturePacks.userFolder().getParent().resolve("models").resolve("sprite_models.txt");
    }

    /** The model names the menu offers: BILLBOARD, DECAL, then every furniture kind. */
    public static String choices() {
        StringBuilder b = new StringBuilder("BILLBOARD,DECAL");
        for (Kind k : Kind.values()) b.append(',').append(k.name());
        return b.toString();
    }

    /** Your own assignment for this exact sprite ("" when none). */
    public static String userAssignment(String sprite) {
        Path f = userFile();
        if (sprite == null || !Files.isRegularFile(f)) return "";
        try {
            for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                int eq = line.indexOf('=');
                if (eq > 0 && line.substring(0, eq).trim().equals(sprite)) return line.substring(eq + 1).trim();
            }
        } catch (Exception ignored) { }
        return "";
    }

    /**
     * Gives a sprite a model in your own list ({@code what} like "CHAIR", "CHAIR 0.9", "BILLBOARD",
     * "CARD bush_green"), or removes your assignment when {@code what} is empty. Returns false when
     * {@code what} can't be read.
     */
    public static boolean assign(String sprite, String what) {
        if (sprite == null || sprite.isBlank() || sprite.contains("=") || sprite.contains(",")) return false;
        sprite = sprite.trim();
        String w = what == null ? "" : what.trim();
        if (!w.isEmpty() && parse(w) == null) return false;
        Path f = userFile();
        try {
            List<String> lines = new ArrayList<>();
            if (Files.isRegularFile(f)) lines.addAll(Files.readAllLines(f, StandardCharsets.UTF_8));
            else {
                lines.add("# Cairn360: your own sprite -> 3D model assignments (made in the Cairn menu's Sprites page).");
                lines.add("# Same format as media/cairn/models/sprite_models.txt. These win over Cairn's list and texture packs.");
            }
            final String key = sprite;
            lines.removeIf(l -> { int eq = l.indexOf('='); return eq > 0 && !l.trim().startsWith("#") && l.substring(0, eq).trim().equals(key); });
            if (!w.isEmpty()) lines.add(sprite + " = " + w);
            Files.createDirectories(f.getParent());
            Files.write(f, lines, StandardCharsets.UTF_8);
        } catch (Exception e) {
            CairnHost.log("could not save " + f + ": " + e);
            return false;
        }
        userVersion++;
        if (!w.isEmpty()) Unassigned.forget(sprite);
        // the 3D world rebuilds when a setting changes
        CairnSettings.set("userModels", Long.toString(System.currentTimeMillis()));
        CairnHost.log("sprite " + sprite + (w.isEmpty() ? ": your assignment removed" : " = " + w));
        return true;
    }

    private static Entry parse(String v) {
        String[] w = v.split("\\s+");
        if (w.length == 0 || w[0].isEmpty()) return null;
        String head = w[0].toUpperCase(Locale.ROOT);
        try {
            switch (head) {
                case "NONE": return new Entry(Type.NONE, null, null, Float.NaN);
                case "DECAL": return new Entry(Type.DECAL, null, null, Float.NaN);
                case "BILLBOARD": return new Entry(Type.BILLBOARD, null, null, Float.NaN);
                case "CARD":
                    if (w.length < 2) return null;
                    return new Entry(Type.CARD, null, w[1], w.length > 2 ? Float.parseFloat(w[2]) : Float.NaN);
                default:
                    return new Entry(Type.KIND, Kind.valueOf(head), null, w.length > 1 ? Float.parseFloat(w[1]) : Float.NaN);
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

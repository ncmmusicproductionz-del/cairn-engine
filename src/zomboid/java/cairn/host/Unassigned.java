/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import zombie.core.properties.PropertyContainer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The sprites Cairn has no 3D model for (drawn as a box painted with the sprite, or flat on a
 * wall), so they can be hidden with a key and listed for modelling.
 *
 * Every scan counts them; the most seen in any one scan is kept, and the list is written to
 * Zomboid/cairn/unassigned.txt (most common first) at most every 20 seconds while it changes.
 * Main thread.
 */
public final class Unassigned {

    private Unassigned() {}

    private static final class Entry {
        String kind, group, custom;
        /** count in the scan running now, in the last finished scan, and the most in any one scan */
        int scan, last, best;
    }

    private static final Map<String, Entry> seen = new HashMap<>();
    private static boolean changed;
    private static int listVersion;
    private static long lastWrite;

    static void beginScan() {
        for (Entry e : seen.values()) e.scan = 0;
    }

    static void note(String name, PropertyContainer pc, String kind) {
        if (name == null || seen.size() > 20000) return;
        Entry e = seen.get(name);
        if (e == null) {
            e = new Entry();
            e.kind = kind;
            e.group = pc != null && pc.has("GroupName") ? pc.get("GroupName") : "";
            e.custom = pc != null && pc.has("CustomName") ? pc.get("CustomName") : "";
            seen.put(name, e);
            changed = true;
        }
        e.scan++;
    }

    static void endScan() {
        for (Entry e : seen.values()) {
            e.last = e.scan;
            if (e.scan > e.best) { e.best = e.scan; changed = true; }
        }
        listVersion++;
        long now = System.currentTimeMillis();
        if (!changed || now - lastWrite < 20_000) return;
        lastWrite = now;
        changed = false;
        try {
            List<Map.Entry<String, Entry>> list = new ArrayList<>(seen.entrySet());
            list.sort((a, b) -> b.getValue().best != a.getValue().best ? b.getValue().best - a.getValue().best : a.getKey().compareTo(b.getKey()));
            StringBuilder sb = new StringBuilder();
            sb.append("# Cairn: sprites without a 3D model, most common first (count = most seen around you at once)\n");
            sb.append("# count\tdrawn as\tsprite\tGroupName\tCustomName\n");
            for (Map.Entry<String, Entry> me : list) {
                Entry e = me.getValue();
                sb.append(e.best).append('\t').append(e.kind).append('\t').append(me.getKey()).append('\t')
                        .append(e.group).append('\t').append(e.custom).append('\n');
            }
            String dir = System.getProperty("user.home") + "/Zomboid";
            try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
            Path f = Path.of(dir, "cairn", "unassigned.txt");
            Files.createDirectories(f.getParent());
            Files.writeString(f, sb.toString());
        } catch (Throwable t) {
            CairnHost.log("could not write the unassigned sprite list: " + t);
        }
    }

    // ------------------------------------------------------------------ for the Cairn menu (Lua)

    /** Bumps after every finished scan, so the menu knows when to refresh. */
    public static int version() { return listVersion; }

    /** How many different sprites are listed (all seen this session / around you now). */
    public static int count(boolean nearOnly) {
        if (!nearOnly) return seen.size();
        int n = 0;
        for (Entry e : seen.values()) if (e.last > 0) n++;
        return n;
    }

    /**
     * "sprite|drawn as|around you now|most at once|GroupName|CustomName" lines.
     * @param filter  text the sprite (or its group / custom name) must contain, case-insensitive; "" = all
     * @param kind    "box", "wall" or "" for both
     * @param sort    0 = most common first, 1 = by name
     */
    public static String listing(int max, boolean nearOnly, String filter, String kind, int sort) {
        String f = filter == null ? "" : filter.trim().toLowerCase(java.util.Locale.ROOT);
        List<Map.Entry<String, Entry>> list = new ArrayList<>();
        for (Map.Entry<String, Entry> me : seen.entrySet()) {
            Entry e = me.getValue();
            if (nearOnly && e.last <= 0) continue;
            if (kind != null && !kind.isEmpty() && !kind.equals(e.kind)) continue;
            if (!f.isEmpty() && !me.getKey().toLowerCase(java.util.Locale.ROOT).contains(f)
                    && !e.group.toLowerCase(java.util.Locale.ROOT).contains(f)
                    && !e.custom.toLowerCase(java.util.Locale.ROOT).contains(f)) continue;
            list.add(me);
        }
        if (sort == 1) list.sort(Map.Entry.comparingByKey());
        else list.sort((a, b) -> {
            int ca = nearOnly ? a.getValue().last : a.getValue().best, cb = nearOnly ? b.getValue().last : b.getValue().best;
            return ca != cb ? cb - ca : a.getKey().compareTo(b.getKey());
        });
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (Map.Entry<String, Entry> me : list) {
            if (n++ >= max) break;
            Entry e = me.getValue();
            if (sb.length() > 0) sb.append('\n');
            sb.append(me.getKey()).append('|').append(e.kind).append('|').append(e.last).append('|').append(e.best).append('|')
                    .append(e.group.replace('|', '/')).append('|').append(e.custom.replace('|', '/'));
        }
        return sb.toString();
    }

    /** A sprite was given a model: drop it from the list. */
    public static void forget(String name) {
        if (name != null && seen.remove(name) != null) { changed = true; listVersion++; }
    }

    /** Where the full list is written. */
    public static String file() {
        String dir = System.getProperty("user.home") + "/Zomboid";
        try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
        return Path.of(dir, "cairn", "unassigned.txt").toString();
    }
}

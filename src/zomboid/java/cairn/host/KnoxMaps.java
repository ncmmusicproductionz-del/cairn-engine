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
import java.util.List;
import java.util.stream.Stream;

/**
 * Maps made with KnoxMap (euclid80tr's real-place map maker, github.com/spytheeuclidean-a11y/knoxmap).
 *
 * KnoxMap's Install step writes each map as a mod of its own in the game's mods folder:
 *
 *   Zomboid/mods/<id>/mod.info  (and the same in common/ and 42/)
 *   Zomboid/mods/<id>/common/media/maps/<Map Name>/  map.info, *.lotheader, *.lotpack, chunkdata, spawnpoints.lua ...
 *   Zomboid/mods/<id>/ATTRIBUTION.txt, HOW TO PLAY.txt ("A Project Zomboid map made with KnoxMap.")
 *
 * Cairn finds those mods here so its Maps tab can list them and switch them on for new games.
 * Nothing is copied or changed: the mod stays exactly as KnoxMap installed it.
 */
public final class KnoxMaps {

    private KnoxMaps() {}

    /** A map of this many cells or more wants more memory than the game's default (KnoxMap's BIG_MAP_CELLS). */
    public static final int BIG_CELLS = 40;

    /** One KnoxMap map: its mod, its map folder and what it needs. */
    public record Map(String modId, String name, String mapFolder, String title, int cells, boolean spawns,
                      String require, long bytes, Path modRoot) {
        public boolean big() { return cells >= BIG_CELLS; }

        /** "ready", or what is wrong with it. */
        public String status() {
            if (cells == 0) return "has no map cells (build and install it again in KnoxMap)";
            if (!spawns) return "has no spawn points (install it again in KnoxMap)";
            return "ready";
        }
    }

    /** Zomboid/mods (where KnoxMap installs; the same folder as the Cairn Maps mod). */
    public static Path modsFolder() { return CairnMaps.modRoot().getParent(); }

    /** Every KnoxMap map installed on this PC, by name. */
    public static List<Map> list() { return list(modsFolder()); }

    static List<Map> list(Path mods) {
        List<Map> out = new ArrayList<>();
        if (mods == null || !Files.isDirectory(mods)) return out;
        try (Stream<Path> s = Files.list(mods)) {
            for (Path mod : (Iterable<Path>) s.sorted()::iterator) {
                if (!Files.isDirectory(mod) || !isKnox(mod)) continue;
                String[] info = modInfo(mod);
                for (Path maps : new Path[]{mod.resolve("common/media/maps"), mod.resolve("42/media/maps"), mod.resolve("media/maps")}) {
                    if (!Files.isDirectory(maps)) continue;
                    try (Stream<Path> m = Files.list(maps)) {
                        for (Path d : (Iterable<Path>) m.sorted()::iterator) {
                            if (Files.isRegularFile(d.resolve("map.info"))) out.add(read(mod, info, d));
                        }
                    }
                }
            }
        } catch (IOException e) {
            CairnHost.log("KnoxMap maps: could not list " + mods + ": " + e);
        }
        return out;
    }

    /** A mod KnoxMap made: its notes say so, or its description does. */
    static boolean isKnox(Path mod) {
        for (String f : new String[]{"HOW TO PLAY.txt", "ATTRIBUTION.txt"}) {
            String t = text(mod.resolve(f), 4096);
            if (t.contains("KnoxMap")) return true;
        }
        for (String where : new String[]{"", "common", "42"}) {
            if (text(mod.resolve(where).resolve("mod.info"), 8192).contains("KnoxMap")) return true;
        }
        return false;
    }

    /** { id, name, require } from the mod's mod.info (root, then 42/, then common/). */
    static String[] modInfo(Path mod) {
        String id = mod.getFileName().toString(), name = id, req = "";
        for (String where : new String[]{"", "42", "common"}) {
            Path p = mod.resolve(where).resolve("mod.info");
            if (!Files.isRegularFile(p)) continue;
            for (String line : text(p, 16384).split("\\R")) {
                String l = line.trim();
                if (l.startsWith("id=")) id = l.substring(3).trim();
                else if (l.startsWith("name=")) name = l.substring(5).trim();
                else if (l.startsWith("require=")) req = l.substring(8).trim().replace("\\", "");
            }
            break;
        }
        return new String[]{id, name, req};
    }

    static Map read(Path mod, String[] info, Path d) {
        String title = d.getFileName().toString();
        for (String line : text(d.resolve("map.info"), 16384).split("\\R")) {
            if (line.trim().startsWith("title=")) title = line.trim().substring(6).trim();
        }
        int cells = 0;
        long bytes = 0;
        try (Stream<Path> s = Files.list(d)) {
            for (Path f : (Iterable<Path>) s::iterator) {
                if (f.getFileName().toString().endsWith(".lotheader")) cells++;
                try { if (Files.isRegularFile(f)) bytes += Files.size(f); } catch (IOException ignored) { }
            }
        } catch (IOException ignored) { }
        return new Map(info[0], info[1], d.getFileName().toString(), title, cells,
                Files.isRegularFile(d.resolve("spawnpoints.lua")), info[2], bytes, mod);
    }

    private static String text(Path p, int max) {
        try {
            if (!Files.isRegularFile(p)) return "";
            byte[] b = Files.readAllBytes(p);
            return new String(b, 0, Math.min(b.length, max), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }

    /** The memory limit (MB) Cairn suggests for a big map: a third of the RAM, at least the normal recommendation. */
    public static long bigMapLimit(long ramMb) {
        long normal = Memory.recommended(ramMb);
        if (ramMb <= 0) return normal;
        long third = (ramMb / 3) / 1024 * 1024;
        return Math.max(normal, Math.min(third, ramMb - 4096));
    }
}

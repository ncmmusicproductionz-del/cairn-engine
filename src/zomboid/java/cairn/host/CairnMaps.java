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
 * Custom maps for Cairn: a maps folder the game can load from.
 *
 * The game finds a map by its {@code media/maps/<map>/map.info} in the active mods. So Cairn keeps
 * its custom maps in a small mod of its own, "Cairn Maps", in the game's mods folder:
 *
 *   Zomboid/mods/CairnMaps/42/mod.info
 *   Zomboid/mods/CairnMaps/42/media/maps/        <- the custom maps folder: one folder per map
 *   Zomboid/mods/CairnMaps/README.txt
 *
 * A map folder holds what a map editor (WorldEd) exports: map.info, the .lotheader / .lotpack
 * files, chunkdata, spawnpoints.lua, objects.lua, worldmap.xml... With the mod switched on, the
 * maps show in the game's New Game map list. Nothing is copied or moved: the folder is the map.
 */
public final class CairnMaps {

    private CairnMaps() {}

    public static final String MOD_ID = "CairnMaps";

    /** Zomboid/mods/CairnMaps. */
    static Path modRoot() {
        String dir = null;
        try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
        Path base = dir == null ? Path.of(System.getProperty("user.home"), "Zomboid") : Path.of(dir);
        return base.resolve("mods").resolve(MOD_ID);
    }

    /** The custom maps folder (made, with the mod around it, the first time). */
    public static Path folder() {
        Path root = modRoot();
        Path maps = root.resolve("42").resolve("media").resolve("maps");
        try {
            Files.createDirectories(maps);
            Files.createDirectories(root.resolve("common"));
            Path info = root.resolve("42").resolve("mod.info");
            if (!Files.exists(info)) {
                Files.writeString(info, String.join("\n",
                        "name=Cairn Maps",
                        "id=" + MOD_ID,
                        "author=AtomicHD",
                        "description=Custom maps for Cairn360 by AtomicHD (www.youtube.com/atomichd). Put a map's folder in 42/media/maps; switch this mod on and pick the map in New Game.",
                        "url=https://www.youtube.com/atomichd",
                        "versionMin=42.0",
                        ""), StandardCharsets.UTF_8);
            }
            Path readme = root.resolve("README.txt");
            if (!Files.exists(readme)) Files.writeString(readme, README, StandardCharsets.UTF_8);
        } catch (IOException e) {
            CairnHost.log("custom maps: could not make the folder " + maps + ": " + e);
        }
        return maps;
    }

    static final String README = String.join("\n",
            "CAIRN MAPS - custom maps for Cairn360 by AtomicHD (www.youtube.com/atomichd)",
            "",
            "Put each map in its own folder in:   42/media/maps/<Map Name>/",
            "",
            "A map folder holds what WorldEd exports for a map:",
            "  map.info               title, lots, description (see the template Cairn makes)",
            "  *.lotheader *.lotpack  the map's cells",
            "  chunkdata_*.bin        (B42)",
            "  spawnpoints.lua        where new characters can start",
            "  objects.lua, worldmap.xml (optional)",
            "",
            "Then, from the game's main menu:",
            "  1. Hold F7 > Maps: tick 'Use custom maps in new games' (this switches the Cairn Maps mod on).",
            "  2. New Game: pick your map in the map list, then play as normal.",
            "",
            "map.info 'lots=' lists other maps this one sits next to (for example lots=Muldraugh, KY).",
            "Leave it empty for a map on its own (an island, a test map).",
            "");

    /** One map in the folder. */
    public record MapInfo(String folder, String title, String description, String lots, int cells, boolean spawns, boolean info, long bytes) {
        /** "ready", or what it still needs. */
        public String status() {
            if (!info) return "needs a map.info";
            if (cells == 0) return "needs its map cells (.lotheader / .lotpack from WorldEd)";
            if (!spawns) return "needs a spawnpoints.lua (where characters start)";
            return "ready";
        }
    }

    public static List<MapInfo> list() {
        List<MapInfo> out = new ArrayList<>();
        Path maps = folder();
        try (Stream<Path> s = Files.list(maps)) {
            for (Path d : (Iterable<Path>) s.sorted()::iterator) {
                if (!Files.isDirectory(d)) continue;
                out.add(read(d));
            }
        } catch (IOException e) {
            CairnHost.log("custom maps: could not list " + maps + ": " + e);
        }
        return out;
    }

    static MapInfo read(Path d) {
        String name = d.getFileName().toString();
        String title = name, desc = "", lots = "";
        boolean info = false;
        Path mi = d.resolve("map.info");
        if (Files.isRegularFile(mi)) {
            info = true;
            try {
                for (String line : Files.readAllLines(mi, StandardCharsets.UTF_8)) {
                    String l = line.trim();
                    if (l.startsWith("title=")) title = l.substring(6).trim();
                    else if (l.startsWith("description=")) desc = (desc.isEmpty() ? "" : desc + " ") + l.substring(12).trim();
                    else if (l.startsWith("lots=")) lots = (lots.isEmpty() ? "" : lots + ", ") + l.substring(5).trim();
                }
            } catch (IOException ignored) { }
        }
        int cells = 0;
        long bytes = 0;
        try (Stream<Path> s = Files.list(d)) {
            for (Path f : (Iterable<Path>) s::iterator) {
                String n = f.getFileName().toString();
                if (n.endsWith(".lotheader")) cells++;
                try { if (Files.isRegularFile(f)) bytes += Files.size(f); } catch (IOException ignored) { }
            }
        } catch (IOException ignored) { }
        return new MapInfo(name, title, desc, lots, cells, Files.isRegularFile(d.resolve("spawnpoints.lua")), info, bytes);
    }

    /** A new map folder from the template (map.info, spawnpoints.lua, a note); returns its folder name. */
    public static String create(String wanted) {
        Path maps = folder();
        String base = clean(wanted == null || wanted.isBlank() ? "My Map" : wanted);
        String name = base;
        for (int n = 2; Files.exists(maps.resolve(name)); n++) name = base + " " + n;
        Path d = maps.resolve(name);
        try {
            Files.createDirectories(d);
            Files.writeString(d.resolve("map.info"), String.join("\n",
                    "title=" + name,
                    "lots=",
                    "description=A custom map for Cairn360. Made by AtomicHD.",
                    "fixed2x=true",
                    ""), StandardCharsets.UTF_8);
            Files.writeString(d.resolve("spawnpoints.lua"), String.join("\n",
                    "-- Where new characters start on this map: worldX / worldY pick the map cell, posX / posY the",
                    "-- tile inside it, posZ the floor. Use the numbers your map tool gives you (or copy the layout",
                    "-- of a map you know works), one line per spawn point.",
                    "function SpawnPoints()",
                    "    return {",
                    "        unemployed = {",
                    "            { worldX = 0, worldY = 0, posX = 128, posY = 128, posZ = 0 },",
                    "        },",
                    "    }",
                    "end",
                    ""), StandardCharsets.UTF_8);
            Files.writeString(d.resolve("PUT THE MAP FILES HERE.txt"), String.join("\n",
                    "Export your map from WorldEd into this folder (the .lotheader / .lotpack / chunkdata files),",
                    "set the spawn point in spawnpoints.lua, and it shows as ready in the Cairn menu (hold F7 > Maps).",
                    ""), StandardCharsets.UTF_8);
        } catch (IOException e) {
            CairnHost.log("custom maps: could not make " + d + ": " + e);
            return "";
        }
        return name;
    }

    /** Folder names the game and Windows accept. */
    static String clean(String s) {
        String c = s.replaceAll("[\\\\/:*?\"<>|]", "").trim();
        return c.isEmpty() ? "My Map" : (c.length() > 48 ? c.substring(0, 48).trim() : c);
    }

    /**
     * Lets the game see the Cairn Maps mod made this session: the game lists the mods folder once
     * at start-up, so the list is dropped and read again (main menu only).
     */
    public static void refreshMods() {
        folder();
        try { zombie.ZomboidFileSystem.instance.resetModFolders(); } catch (Throwable t) { CairnHost.log("custom maps: mod list not refreshed: " + t); }
    }

    /** Opens the maps folder in the file manager; false if the system has no way to. */
    public static boolean open() { return open(folder()); }

    /** Opens a folder in the file manager; false if the system has no way to. */
    public static boolean open(Path p) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            ProcessBuilder pb = os.contains("win") ? new ProcessBuilder("explorer.exe", p.toString())
                    : os.contains("mac") ? new ProcessBuilder("open", p.toString())
                    : new ProcessBuilder("xdg-open", p.toString());
            pb.start();
            return true;
        } catch (Throwable t) {
            CairnHost.log("custom maps: could not open the folder (" + t + "); it is " + p);
            return false;
        }
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Roof census for 3D roof-model work: scans every map cell's .lotpack, counts every roof tile
 * (tileset + sprite index + level) and attributes roof squares to buildings (IsoMetaGrid building defs).
 * Writes Zomboid/AtomicsDH/roof_census.md (summary) and roof_census_buildings.csv (every roofed building).
 * Started from Lua: AtomicsDH_roofCensus()
 */
public final class RoofCensus {
    private RoofCensus() {}

    static final class SetStats {
        long tiles; final TreeMap<Integer, Long> sprites = new TreeMap<>(); final long[] levels = new long[32];
        final Set<Long> cells = new HashSet<>(); int buildings;
    }
    static final class Bld {
        int x, y, x2, y2, levels; final HashMap<String, Integer> roofSets = new HashMap<>(); int roofTiles, topZ;
        String mainSet() { return roofSets.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("?"); }
    }

    private static volatile String state = "not run";
    private static volatile boolean running;
    private static final AtomicInteger done = new AtomicInteger(), total = new AtomicInteger();

    public static String status() {
        return running ? "roof census running: " + done.get() + "/" + total.get() + " cells" : "roof census: " + state;
    }

    public static synchronized boolean start() {
        if (running) return false;
        running = true;
        done.set(0); total.set(0);
        Thread t = new Thread(() -> {
            try { state = run(); } catch (Throwable e) { state = "failed: " + e; DHLog.error("roof census failed", e); }
            running = false;
            DHLog.info("roof census: " + state);
        }, "AtomicsDH-RoofCensus");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
        return true;
    }

    static String setOf(String tile) {
        int u = tile.lastIndexOf('_');
        return u > 0 ? tile.substring(0, u) : tile;
    }
    static int indexOf(String tile) {
        int u = tile.lastIndexOf('_');
        try { return Integer.parseInt(tile.substring(u + 1)); } catch (Exception e) { return -1; }
    }
    static boolean isRoof(String n) { return n.startsWith("roofs_") || n.contains("roof"); }

    static String run() throws Exception {
        MapIndex idx = MapIndex.capture();
        // first layer that has the cell owns it
        LinkedHashMap<Long, MapIndex.Fileset> cells = new LinkedHashMap<>();
        for (MapIndex.Layer l : idx.layers) for (Map.Entry<Long, MapIndex.Fileset> e : l.files.entrySet()) cells.putIfAbsent(e.getKey(), e.getValue());
        total.set(cells.size());
        ConcurrentHashMap<String, SetStats> sets = new ConcurrentHashMap<>();
        ConcurrentLinkedQueue<Bld> buildings = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 2)));
        List<Future<?>> fs = new ArrayList<>();
        for (Map.Entry<Long, MapIndex.Fileset> e : cells.entrySet()) {
            int cx = (int) (e.getKey() >> 32), cy = (int) (long) e.getKey();
            MapIndex.Fileset f = e.getValue();
            fs.add(pool.submit(() -> {
                try { scanCell(cx, cy, f, sets, buildings); } catch (Throwable t) { DHLog.error("roof census: cell " + cx + "," + cy, t); }
                done.incrementAndGet();
            }));
        }
        for (Future<?> f : fs) f.get();
        pool.shutdown();
        return write(sets, new ArrayList<>(buildings), cells.size());
    }

    private static void scanCell(int cx, int cy, MapIndex.Fileset f, Map<String, SetStats> sets, Queue<Bld> out) throws IOException {
        ByteBuffer h = ByteBuffer.wrap(Files.readAllBytes(f.header)).order(ByteOrder.LITTLE_ENDIAN);
        int a = h.getInt();
        int ver = a == 1213484876 ? h.getInt() : a;
        int n = h.getInt();
        String[] names = new String[n];
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.setLength(0);
            int b;
            while ((b = h.get()) != 10) sb.append((char) (b & 255));
            String nm = sb.toString().trim();
            names[i] = isRoof(nm.toLowerCase(Locale.ROOT)) ? nm : null;
        }
        if (ver == 0) h.get();
        h.getInt(); h.getInt();
        int minL = ver == 0 ? 0 : h.getInt();
        int maxL = h.getInt() - (ver == 0 ? 1 : 0);

        // buildings in this cell -> lookup grid (bbox grown by 1 for eaves)
        List<Bld> blds = new ArrayList<>();
        short[] owner = new short[256 * 256];
        int x0 = cx * 256, y0 = cy * 256;
        try {
            ArrayList<zombie.iso.BuildingDef> list = new ArrayList<>();
            zombie.iso.IsoWorld.instance.getMetaGrid().getBuildingsIntersecting(x0, y0, 256, 256, list);
            for (zombie.iso.BuildingDef d : list) {
                if (d == null || d.getX() < x0 || d.getY() < y0 || d.getX() >= x0 + 256 || d.getY() >= y0 + 256) continue; // count once (origin cell)
                if (blds.size() >= 32000) break;
                Bld bd = new Bld();
                bd.x = d.getX(); bd.y = d.getY(); bd.x2 = d.getX2(); bd.y2 = d.getY2();
                int lv = 0;
                if (d.getRooms() != null) for (zombie.iso.RoomDef r : new ArrayList<>(d.getRooms())) if (r != null) lv = Math.max(lv, r.getZ() + 1);
                bd.levels = lv;
                blds.add(bd);
                short id = (short) blds.size();
                for (int y = Math.max(bd.y - 1, y0); y <= Math.min(bd.y2 + 1, y0 + 255); y++)
                    for (int x = Math.max(bd.x - 1, x0); x <= Math.min(bd.x2 + 1, x0 + 255); x++) owner[(y - y0) * 256 + x - x0] = id;
            }
        } catch (Throwable ignored) { }

        ByteBuffer p = ByteBuffer.wrap(Files.readAllBytes(f.pack)).order(ByteOrder.LITTLE_ENDIAN);
        int m = p.getInt();
        int tableStart = m == 1347702604 ? 12 : 4;
        long cellKey = MapIndex.key(cx, cy);
        for (int chx = 0; chx < 32; chx++) for (int chy = 0; chy < 32; chy++) {
            int off = p.getInt(tableStart + (chx * 32 + chy) * 8);
            if (off < 0) continue;
            p.position(off);
            int skip = 0;
            for (int z = minL; z <= maxL; z++) for (int x = 0; x < 8; x++) for (int y = 0; y < 8; y++) {
                if (skip > 0) { skip--; continue; }
                int cnt = p.getInt();
                if (cnt == -1) { skip = p.getInt() - 1; continue; }
                if (cnt <= 1) continue;
                p.getInt();
                for (int t = 1; t < cnt; t++) {
                    int ti = p.getInt();
                    if (ti < 0 || ti >= n || names[ti] == null) continue;
                    String nm = names[ti], set = setOf(nm);
                    SetStats s = sets.computeIfAbsent(set, k -> new SetStats());
                    synchronized (s) {
                        s.tiles++;
                        s.sprites.merge(indexOf(nm), 1L, Long::sum);
                        if (z >= 0 && z < 32) s.levels[z]++;
                        s.cells.add(cellKey);
                    }
                    int o = owner[(chy * 8 + y) * 256 + chx * 8 + x];
                    if (o > 0) {
                        Bld b = blds.get(o - 1);
                        b.roofTiles++;
                        b.roofSets.merge(set, 1, Integer::sum);
                        b.topZ = Math.max(b.topZ, z);
                    }
                }
            }
        }
        for (Bld b : blds) if (b.roofTiles > 0) out.add(b);
    }

    /** Approximate town areas (vanilla tile coordinates) - labels only, verify on pzmap. */
    private static final Object[][] TOWNS = {
            {"Muldraugh", 10500, 9000, 11200, 10800}, {"West Point", 11000, 6500, 12400, 7400},
            {"Riverside", 5800, 5000, 7000, 5800}, {"Rosewood", 7900, 11300, 8600, 12000},
            {"March Ridge", 9700, 12400, 10400, 13100}, {"Louisville", 11600, 300, 15000, 4500},
            {"Valley Station", 12500, 4500, 14000, 5800}, {"Ekron", 300, 9300, 1400, 10300},
            {"Irvington", 1800, 13800, 3200, 15100}, {"Brandenburg", 1500, 5500, 3300, 7300}};
    static String town(int x, int y) {
        for (Object[] t : TOWNS) if (x >= (int) t[1] && y >= (int) t[2] && x <= (int) t[3] && y <= (int) t[4]) return (String) t[0];
        return "";
    }

    private static String write(Map<String, SetStats> sets, List<Bld> blds, int cellCount) throws IOException {
        Path dir = CellCache.baseDir();
        Map<String, List<Bld>> bySet = new HashMap<>();
        for (Bld b : blds) bySet.computeIfAbsent(b.mainSet(), k -> new ArrayList<>()).add(b);
        bySet.forEach((k, v) -> { SetStats s = sets.get(k); if (s != null) s.buildings = v.size(); });

        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(dir.resolve("roof_census_buildings.csv"), StandardCharsets.UTF_8))) {
            w.println("x,y,x2,y2,width,depth,levels,roof_top_level,main_roof_tileset,roof_tiles,all_roof_tilesets,town_guess");
            for (Bld b : blds) {
                StringBuilder all = new StringBuilder();
                b.roofSets.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                        .forEach(e -> all.append(all.length() == 0 ? "" : " ").append(e.getKey()).append(':').append(e.getValue()));
                w.println(b.x + "," + b.y + "," + b.x2 + "," + b.y2 + "," + (b.x2 - b.x + 1) + "," + (b.y2 - b.y + 1) + "," + b.levels + ","
                        + b.topZ + "," + b.mainSet() + "," + b.roofTiles + "," + all + "," + town(b.x, b.y));
            }
        }
        List<Map.Entry<String, SetStats>> order = new ArrayList<>(sets.entrySet());
        order.sort((a, b) -> Long.compare(b.getValue().tiles, a.getValue().tiles));
        long all = order.stream().mapToLong(e -> e.getValue().tiles).sum();
        try (PrintWriter w = new PrintWriter(Files.newBufferedWriter(dir.resolve("roof_census.md"), StandardCharsets.UTF_8))) {
            w.println("# Roof census - " + cellCount + " map cells, " + blds.size() + " roofed buildings, " + all + " roof tiles");
            w.println();
            w.println("| Roof tileset | Tiles | Share | Buildings (main roof) | Cells | Levels used | Top sprite indices (index:count) |");
            w.println("|---|---|---|---|---|---|---|");
            for (Map.Entry<String, SetStats> e : order) {
                SetStats s = e.getValue();
                StringBuilder lv = new StringBuilder();
                for (int z = 0; z < 32; z++) if (s.levels[z] > 0) lv.append(lv.length() == 0 ? "" : " ").append("L").append(z).append(':').append(s.levels[z]);
                StringBuilder top = new StringBuilder();
                s.sprites.entrySet().stream().sorted(Map.Entry.<Integer, Long>comparingByValue().reversed()).limit(12)
                        .forEach(x -> top.append(top.length() == 0 ? "" : " ").append(x.getKey()).append(':').append(x.getValue()));
                w.printf(Locale.ROOT, "| %s | %d | %.1f%% | %d | %d | %s | %s |%n", e.getKey(), s.tiles, 100.0 * s.tiles / Math.max(1, all),
                        s.buildings, s.cells.size(), lv, top);
            }
            w.println();
            w.println("## Example buildings per roof tileset (largest roofs, spread over the map; town = rough guess, verify on pzmap)");
            for (Map.Entry<String, SetStats> e : order) {
                List<Bld> list = bySet.getOrDefault(e.getKey(), List.of());
                if (list.isEmpty()) continue;
                w.println();
                w.println("### " + e.getKey() + " (" + list.size() + " buildings)");
                list.sort((a, b) -> Integer.compare(b.roofTiles, a.roofTiles));
                Set<Long> usedCells = new HashSet<>();
                int shown = 0;
                for (Bld b : list) { // big ones first, one per cell for spread
                    if (!usedCells.add(MapIndex.key(Math.floorDiv(b.x, 256), Math.floorDiv(b.y, 256)))) continue;
                    w.println("- " + b.x + "," + b.y + " to " + b.x2 + "," + b.y2 + " (" + (b.x2 - b.x + 1) + "x" + (b.y2 - b.y + 1) + ", "
                            + b.levels + " floor(s), roof tiles " + b.roofTiles + ")" + (town(b.x, b.y).isEmpty() ? "" : " - " + town(b.x, b.y)));
                    if (++shown >= 6) break;
                }
                List<Bld> small = new ArrayList<>(list);
                small.sort(Comparator.comparingInt(b -> Math.abs(b.roofTiles - 60)));
                for (Bld b : small) {
                    if (shown >= 9) break;
                    if (!usedCells.add(MapIndex.key(Math.floorDiv(b.x, 256), Math.floorDiv(b.y, 256)))) continue;
                    w.println("- typical: " + b.x + "," + b.y + " (" + (b.x2 - b.x + 1) + "x" + (b.y2 - b.y + 1) + ", " + b.levels + " floor(s))"
                            + (town(b.x, b.y).isEmpty() ? "" : " - " + town(b.x, b.y)));
                    shown++;
                }
            }
        }
        return "done - " + blds.size() + " roofed buildings, " + order.size() + " roof tilesets -> " + dir.resolve("roof_census.md");
    }
}

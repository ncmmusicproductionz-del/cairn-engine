/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Loads CellData for a map cell: from the disk cache, else by reading the cell's .lotheader + .lotpack
 * (same binary format PZ3D's UtilityMap reads), else from the building defs in IsoMetaGrid.
 * Thread-safe; called from LOD worker threads.
 */
final class CellCache {
    private static final int CACHE_MAGIC = 0x33484441; // "ADH3" (1.12: road markings)
    /** Bytes one parsed cell holds (7 arrays of 256 x 256). */
    static final int CELL_BYTES = 7 * CellData.N * CellData.N;

    private final LinkedHashMap<Long, CellData> lru = new LinkedHashMap<>(64, 0.75f, true);
    private final ConcurrentHashMap<Long, Object> locks = new ConcurrentHashMap<>();
    private volatile MapIndex index;
    private Path cacheDir;
    volatile int parsed, fromDisk, fallback, failed;

    void clear() {
        synchronized (lru) { lru.clear(); }
        index = null;
    }

    int size() { synchronized (lru) { return lru.size(); } }

    private MapIndex index() {
        MapIndex i = index;
        if (i == null) {
            synchronized (this) {
                if (index == null) index = MapIndex.capture();
                i = index;
            }
        }
        return i;
    }

    CellData get(int cx, int cy) {
        long k = MapIndex.key(cx, cy);
        synchronized (lru) {
            CellData d = lru.get(k);
            if (d != null) return d;
        }
        Object lock = locks.computeIfAbsent(k, x -> new Object());
        synchronized (lock) {
            synchronized (lru) {
                CellData d = lru.get(k);
                if (d != null) return d;
            }
            CellData d = load(cx, cy);
            synchronized (lru) {
                lru.put(k, d);
                while (lru.size() > Math.max(16, DHConfig.cellCache)) {
                    Iterator<Long> it = lru.keySet().iterator();
                    it.next();
                    it.remove();
                }
            }
            locks.remove(k);
            return d;
        }
    }

    /** Whether the map has this 256x256-tile cell at all (the far LOD skips empty sea and void). */
    boolean exists(int cx, int cy) {
        if (testSource != null) return true;
        long k = MapIndex.key(cx, cy);
        for (MapIndex.Layer layer : index().layers) if (layer.files.containsKey(k)) return true;
        return false;
    }

    /** Tests: map cells come from here instead of the game's map files. */
    static volatile java.util.function.BiFunction<Integer, Integer, CellData> testSource;

    private CellData load(int cx, int cy) {
        java.util.function.BiFunction<Integer, Integer, CellData> ts = testSource;
        if (ts != null) return ts.apply(cx, cy);
        MapIndex idx = index();
        long k = MapIndex.key(cx, cy);
        List<MapIndex.Fileset> sets = new ArrayList<>();
        List<Set<Long>> coverBefore = new ArrayList<>();
        Set<Long> acc = new HashSet<>();
        for (MapIndex.Layer layer : idx.layers) {
            MapIndex.Fileset fs = layer.files.get(k);
            if (fs != null) {
                sets.add(fs);
                coverBefore.add(new HashSet<>(acc));
            }
            acc.addAll(layer.coverage300);
        }
        if (sets.isEmpty()) {
            CellData d = new CellData(cx, cy);
            fromMetaGrid(d);
            return d;
        }
        String sig = signature(sets);
        Path cached = DHConfig.diskCache ? cacheFile(cx, cy, sig) : null;
        if (cached != null) {
            CellData d = readCache(cached, cx, cy);
            if (d != null) { fromDisk++; return d; }
        }
        CellData d = new CellData(cx, cy);
        byte[] owner = new byte[CellData.N * CellData.N];
        boolean any = false;
        for (int i = 0; i < sets.size(); i++) {
            try {
                readLots(sets.get(i), d, owner, (byte) (i + 1), coverBefore.get(i));
                any = true;
            } catch (Throwable t) {
                failed++;
                DHLog.error("could not read map cell " + cx + "," + cy + " (" + sets.get(i).pack + ")", t);
            }
        }
        if (!any) {
            fromMetaGrid(d);
            return d;
        }
        d.source = "lotpack";
        parsed++;
        if (cached != null) writeCache(cached, d);
        return d;
    }

    // ---------------------------------------------------------------- lotheader / lotpack

    private static ByteBuffer readFile(Path p, int max) throws IOException {
        long size = Files.size(p);
        if (size > max || size < 12) throw new IOException("Invalid map file size " + size);
        return ByteBuffer.wrap(Files.readAllBytes(p)).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static void readLots(MapIndex.Fileset fs, CellData d, byte[] owner, byte me, Set<Long> covered) throws IOException {
        ByteBuffer h = readFile(fs.header, 16 << 20);
        int a = h.getInt();
        int ver = a == 1213484876 ? h.getInt() : a;
        if (ver < 0 || ver > 1) throw new IOException("Unsupported lotheader version " + ver);
        int nTiles = h.getInt();
        if (nTiles < 0 || nTiles > 1_000_000) throw new IOException("Invalid tile dictionary");
        int[] codes = new int[nTiles];
        int[] gid = new int[nTiles];
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nTiles; i++) {
            sb.setLength(0);
            int b, n = 0;
            while ((b = h.get()) != 10) {
                if (++n > 4096) throw new IOException("Invalid tile name");
                sb.append((char) (b & 255));
            }
            String nm = sb.toString().trim();
            codes[i] = TileClass.classify(nm);
            if ((codes[i] & (TileClass.IS_GROUND | TileClass.WALL | TileClass.ROOF | TileClass.MARK)) != 0) gid[i] = TileColors.id(nm);
        }
        if (ver == 0) h.get();
        int cw = h.getInt(), ch = h.getInt();
        if (cw != 8 || ch != 8) throw new IOException("Unsupported map chunk dimensions");
        int minL = ver == 0 ? 0 : h.getInt();
        int maxL = h.getInt() - (ver == 0 ? 1 : 0);
        if (minL < -32 || maxL > 31 || maxL < minL) throw new IOException("Invalid map levels");

        ByteBuffer p = readFile(fs.pack, 128 << 20);
        int m = p.getInt();
        int pver = m == 1347702604 ? p.getInt() : 0;
        if (pver < 0 || pver > 1) throw new IOException("Unsupported lotpack version");
        int tableStart = m == 1347702604 ? 12 : 4;

        int baseX = d.cx * 256, baseY = d.cy * 256;
        boolean checkCover = !covered.isEmpty();
        for (int chx = 0; chx < 32; chx++) {
            for (int chy = 0; chy < 32; chy++) {
                int off = p.getInt(tableStart + (chx * 32 + chy) * 8);
                if (off < 0) continue;
                if (off < tableStart + 8192 || off >= p.limit()) throw new IOException("Invalid chunk offset");
                p.position(off);
                int skip = 0;
                for (int z = minL; z <= maxL; z++) {
                    for (int x = 0; x < 8; x++) {
                        for (int y = 0; y < 8; y++) {
                            if (skip > 0) { skip--; continue; }
                            int cnt = p.getInt();
                            if (cnt == -1) {
                                skip = p.getInt() - 1;
                                if (skip < 0 || skip > 4096) throw new IOException("Invalid empty run");
                                continue;
                            }
                            if (cnt <= 1) continue;
                            if (cnt > 4096) throw new IOException("Invalid square tile count");
                            int room = p.getInt();
                            int lx = chx * 8 + x, ly = chy * 8 + y;
                            int i = ly * 256 + lx;
                            boolean mine = owner[i] == 0 || owner[i] == me;
                            if (mine && checkCover) {
                                long c300 = MapIndex.key(Math.floorDiv(baseX + lx, 300), Math.floorDiv(baseY + ly, 300));
                                if (covered.contains(c300)) mine = false;
                            }
                            if (mine) owner[i] = me;
                            boolean groundSet = d.ground[i] != 0;
                            for (int t = 1; t < cnt; t++) {
                                int ti = p.getInt();
                                if (ti < 0 || ti >= codes.length) throw new IOException("Invalid tile index");
                                if (!mine) continue;
                                if (z < 0) continue;
                                int c = codes[ti];
                                if ((c & TileClass.WALL) != 0 && d.wTile[i] == 0) d.wTile[i] = d.localTile(gid[ti]);
                                if ((c & TileClass.ROOF) != 0) d.rTile[i] = d.localTile(gid[ti]);
                                if (z == 0) {
                                    if ((c & TileClass.MARK) != 0) { d.mTile[i] = d.localTile(gid[ti]); continue; }
                                    if ((c & TileClass.WATER) != 0) { d.ground[i] = TileClass.G_WATER; groundSet = true; }
                                    else if ((c & TileClass.RAIL) != 0 && d.ground[i] != TileClass.G_WATER) { d.ground[i] = TileClass.G_RAIL; groundSet = true; }
                                    else if ((c & TileClass.IS_GROUND) != 0 && !groundSet) { d.ground[i] = (byte) (c & 31); d.gTile[i] = d.localTile(gid[ti]); groundSet = true; }
                                    if ((c & TileClass.TREE) != 0) d.flags[i] |= (byte) (CellData.F_TREE | ((c & TileClass.CONIFER) != 0 ? CellData.F_CONIFER : 0));
                                    if ((c & TileClass.WALL) != 0) d.flags[i] |= CellData.F_WALL;
                                    if ((c & TileClass.ROOF) != 0) d.flags[i] |= CellData.F_ROOF;
                                } else if (z > d.top[i]) {
                                    d.top[i] = (byte) z;
                                }
                            }
                            if (mine && z == 0 && room >= 0) d.flags[i] |= CellData.F_ROOM;
                        }
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- fallback: IsoMetaGrid building defs

    private void fromMetaGrid(CellData d) {
        d.source = "metagrid";
        fallback++;
        try {
            zombie.iso.IsoWorld w = zombie.iso.IsoWorld.instance;
            if (w == null || w.getMetaGrid() == null) return;
            ArrayList<zombie.iso.BuildingDef> list = new ArrayList<>();
            int x0 = d.cx * 256, y0 = d.cy * 256;
            w.getMetaGrid().getBuildingsIntersecting(x0, y0, 256, 256, list);
            for (zombie.iso.BuildingDef b : list) {
                if (b == null || b.getRooms() == null) continue;
                for (zombie.iso.RoomDef r : new ArrayList<>(b.getRooms())) {
                    if (r == null || r.getRects() == null) continue;
                    int z = r.getZ();
                    if (z < 0) continue;
                    for (zombie.iso.RoomDef.RoomRect rr : new ArrayList<>(r.getRects())) {
                        for (int y = Math.max(rr.getY(), y0); y < Math.min(rr.getY() + rr.getH(), y0 + 256); y++)
                            for (int x = Math.max(rr.getX(), x0); x < Math.min(rr.getX() + rr.getW(), x0 + 256); x++) {
                                int i = (y - y0) * 256 + (x - x0);
                                d.top[i] = (byte) Math.max(d.top[i], Math.min(31, z + 1));
                                d.flags[i] |= CellData.F_ROOM;
                                d.ground[i] = TileClass.G_INTERIOR;
                            }
                    }
                }
            }
        } catch (Throwable t) {
            DHLog.error("metagrid building fallback failed", t);
        }
    }

    // ---------------------------------------------------------------- disk cache

    private static String signature(List<MapIndex.Fileset> sets) {
        long h = 1125899906842597L;
        for (MapIndex.Fileset fs : sets) {
            for (Path p : new Path[]{fs.header, fs.pack}) {
                h = 31 * h + p.toString().hashCode();
                try {
                    h = 31 * h + Files.size(p);
                    h = 31 * h + Files.getLastModifiedTime(p).toMillis();
                } catch (IOException ignored) { }
            }
        }
        return Long.toHexString(h);
    }

    private static Path base;
    /** Zomboid/AtomicsDH (created on demand). */
    static synchronized Path baseDir() throws IOException {
        if (base == null) {
            String b = null;
            try { b = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
            if (b == null || b.isBlank()) b = System.getProperty("user.home") + File.separator + "Zomboid";
            base = Path.of(b, "AtomicsDH");
            Files.createDirectories(base);
        }
        return base;
    }

    private Path cacheFile(int cx, int cy, String sig) {
        try {
            if (cacheDir == null) {
                cacheDir = baseDir().resolve("cache-v2");
                Files.createDirectories(cacheDir);
                DHLog.info("LOD cell cache: " + cacheDir);
            }
            return cacheDir.resolve("cell_" + cx + "_" + cy + "_" + sig + ".bin");
        } catch (Throwable t) {
            DHLog.error("LOD disk cache unavailable", t);
            DHConfig.diskCache = false;
            return null;
        }
    }

    private static CellData readCache(Path f, int cx, int cy) {
        if (!Files.isRegularFile(f)) return null;
        try (DataInputStream in = new DataInputStream(new InflaterInputStream(new BufferedInputStream(Files.newInputStream(f))))) {
            if (in.readInt() != CACHE_MAGIC) return null;
            CellData d = new CellData(cx, cy);
            int n = in.readInt();
            if (n < 1 || n > 256) return null;
            for (int i = 1; i < n; i++) { String nm = in.readUTF(); d.table[i] = TileColors.id(nm); }
            d.tableSize = n;
            in.readFully(d.ground);
            in.readFully(d.top);
            in.readFully(d.flags);
            in.readFully(d.gTile);
            in.readFully(d.wTile);
            in.readFully(d.rTile);
            in.readFully(d.mTile);
            d.source = "cache";
            return d;
        } catch (Throwable t) {
            try { Files.deleteIfExists(f); } catch (IOException ignored) { }
            return null;
        }
    }

    private static void writeCache(Path f, CellData d) {
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new DeflaterOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp))))) {
            out.writeInt(CACHE_MAGIC);
            out.writeInt(d.tableSize);
            for (int i = 1; i < d.tableSize; i++) out.writeUTF(TileColors.name(d.table[i]));
            out.write(d.ground);
            out.write(d.top);
            out.write(d.flags);
            out.write(d.gTile);
            out.write(d.wTile);
            out.write(d.rTile);
            out.write(d.mTile);
        } catch (Throwable t) {
            DHLog.error("could not write LOD cache " + f, t);
            return;
        }
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
        }
    }
}

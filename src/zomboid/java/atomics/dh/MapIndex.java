/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.nio.file.Path;
import java.util.*;

/** Snapshot of the map file layers the game loaded (base map + map mods), same rules as PZ3D's UtilityMap. */
final class MapIndex {
    static final class Fileset {
        final Path header, pack;
        Fileset(Path h, Path p) { header = h; pack = p; }
    }
    static final class Layer {
        final Map<Long, Fileset> files;
        final Set<Long> coverage300;
        Layer(Map<Long, Fileset> f, Set<Long> c) { files = f; coverage300 = c; }
    }

    final List<Layer> layers;
    final int cellCount;
    private MapIndex(List<Layer> l, int n) { layers = l; cellCount = n; }

    static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }

    static MapIndex capture() {
        List<Layer> layers = new ArrayList<>();
        int cells = 0;
        ArrayList<zombie.iso.MapFiles> all = zombie.iso.IsoLot.MapFiles;
        if (all != null) {
            for (zombie.iso.MapFiles mf : new ArrayList<>(all)) {
                if (mf == null) continue;
                Map<Long, Fileset> files = new HashMap<>();
                try {
                    for (zombie.iso.LotHeader h : mf.infoHeaders.values()) {
                        if (h == null || h.absoluteFilePath == null) continue;
                        String pack = mf.infoFileNames.get("world_" + h.cellX + "_" + h.cellY + ".lotpack");
                        if (pack == null) continue;
                        files.put(key(h.cellX, h.cellY), new Fileset(Path.of(h.absoluteFilePath), Path.of(pack)));
                    }
                } catch (Throwable t) {
                    DHLog.error("map layer headers unreadable", t);
                }
                Set<Long> cov = new HashSet<>();
                try {
                    for (int y = mf.minCell300Y; y <= mf.maxCell300Y; y++)
                        for (int x = mf.minCell300X; x <= mf.maxCell300X; x++)
                            if (mf.hasCell300(x, y)) cov.add(key(x, y));
                } catch (Throwable t) {
                    DHLog.error("map layer coverage unreadable", t);
                }
                cells += files.size();
                layers.add(new Layer(files, cov));
            }
        }
        DHLog.info("map index: " + layers.size() + " layer(s), " + cells + " cell file(s)");
        return new MapIndex(layers, cells);
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.swap;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** Interns tag strings to small ints. Tag sets are sorted int[] for cheap matching. */
public final class Tags {

    private static final ConcurrentHashMap<String, Integer> IDS = new ConcurrentHashMap<>();
    private static final List<String> NAMES = new ArrayList<>();

    private Tags() {}

    public static int id(String tag) {
        String t = tag.toLowerCase();
        Integer id = IDS.get(t);
        if (id != null) return id;
        synchronized (NAMES) {
            return IDS.computeIfAbsent(t, k -> { NAMES.add(k); return NAMES.size() - 1; });
        }
    }

    public static String name(int id) {
        synchronized (NAMES) { return NAMES.get(id); }
    }

    public static int[] set(Collection<String> tags) {
        return tags.stream().mapToInt(Tags::id).distinct().sorted().toArray();
    }

    public static int[] union(int[] a, int[] b) {
        if (a.length == 0) return b;
        if (b.length == 0) return a;
        return java.util.stream.IntStream.concat(Arrays.stream(a), Arrays.stream(b)).distinct().sorted().toArray();
    }

    public static boolean contains(int[] sorted, int tag) {
        return Arrays.binarySearch(sorted, tag) >= 0;
    }
}

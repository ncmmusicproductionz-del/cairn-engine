/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Console logging, tagged [AtomicsDH]. once() prints a given message a single time. */
public final class DHLog {
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();
    private DHLog() {}
    public static void info(String m) { System.out.println("[AtomicsDH] " + m); }
    public static void once(String m) { if (SEEN.size() < 256 && SEEN.add(m)) info(m); }
    public static void error(String m, Throwable t) {
        if (SEEN.size() < 256 && SEEN.add(m + t)) {
            info(m + ": " + t);
            t.printStackTrace(System.out);
        }
    }
}

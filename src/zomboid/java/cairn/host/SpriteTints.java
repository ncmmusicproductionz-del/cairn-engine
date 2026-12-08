/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The real average colour of game sprites (furniture fabric, roof shingles, walls), worked out on
 * a background thread from the game's texture packs. Until a colour is known, callers get null
 * and use a neutral colour; the scanner rebuilds often enough to pick the real one up.
 */
final class SpriteTints {

    private static final float[] NONE = new float[0];
    private final Map<String, float[]> done = new ConcurrentHashMap<>();
    private final Map<String, Boolean> asked = new ConcurrentHashMap<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Cairn sprite colours");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** sRGB 0..1, or null while unknown. */
    float[] of(String sprite) {
        if (sprite == null) return null;
        float[] c = done.get(sprite);
        if (c != null) return c == NONE ? null : c;
        if (asked.putIfAbsent(sprite, Boolean.TRUE) == null) {
            worker.execute(() -> {
                int rgb = -1;
                try { rgb = atomics.dh.SpriteColors.rgb(sprite); } catch (Throwable ignored) { }
                done.put(sprite, rgb < 0 ? NONE : new float[]{((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f});
            });
        }
        return null;
    }
}

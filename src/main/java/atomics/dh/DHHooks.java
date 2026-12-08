/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

/**
 * Called from PZ3D's WorldMirror.update (inserted at build time by PatchWorldMirror).
 * Limits the chunk range the real 3D world is built from to DHConfig.realRadius tiles
 * around the player. side 0 = lower bound, 1 = upper bound. Returns the bound unchanged when off.
 */
public final class DHHooks {
    private DHHooks() {}
    public static volatile int lastSpanChunks;

    public static int clampChunk(int bound, int centerTile, int side) {
        try {
            int r = DHConfig.realRadius;
            if (r <= 0) return bound;
            r = Math.max(24, r);
            int out = side == 0 ? Math.max(bound, Math.floorDiv(centerTile - r, 8))
                                : Math.min(bound, Math.floorDiv(centerTile + r, 8));
            if (side == 1) lastSpanChunks = out - Math.floorDiv(centerTile - r, 8) + 1;
            return out;
        } catch (Throwable t) {
            return bound;
        }
    }
}

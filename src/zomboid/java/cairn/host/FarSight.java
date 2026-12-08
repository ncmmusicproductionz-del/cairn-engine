/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import zombie.iso.IsoChunkMap;

import java.io.File;

/**
 * Atomics FarSight (AtomicHD) for Cairn: a larger loaded-chunk area around the player.
 *
 * The game sizes its chunk grid in {@code IsoChunkMap.CalcChunkWidth()} from the screen
 * resolution. Cairn's patch runs after it and, when a size was requested, replaces the grid
 * width (always odd, so the player sits in the centre chunk). A new size only takes effect when
 * the game recalculates, i.e. when a save is loaded; Lua requests it from the options page.
 *
 * Emergency switch: an empty file AtomicsFarSight.disable in the Zomboid folder forces vanilla.
 */
public final class FarSight {

    static final int MIN_GRID = 5;
    static final int SAFE_MAX_GRID = 39;
    static final int EXPERIMENTAL_MAX_GRID = 63;

    private static volatile int requested;
    private static volatile int armed;
    private static volatile int vanilla = -1;
    private static volatile int applied = -1;

    private FarSight() {}

    static int clamp(int grid, boolean experimental) {
        if (grid <= 0) return 0;
        int max = experimental ? EXPERIMENTAL_MAX_GRID : SAFE_MAX_GRID;
        int g = Math.max(MIN_GRID, Math.min(max, grid));
        if ((g & 1) == 0) g = g + 1 <= max ? g + 1 : g - 1;
        return g;
    }

    /** Lua: grid width in chunks (0 = vanilla). Applies on the next save load (or {@link #applyNow}). */
    public static void request(int grid, boolean experimental) {
        requested = clamp(grid, experimental);
    }

    /** Arms the requested size and lets the game recalculate now (main menu / before loading). */
    public static boolean applyNow() {
        armed = requested;
        try {
            IsoChunkMap.CalcChunkWidth(); // our patch on this method calls afterCalc()
        } catch (Throwable t) {
            CairnHost.log("FarSight: CalcChunkWidth failed (" + t + "), setting the size directly");
            afterCalc();
        }
        return true;
    }

    private static boolean killSwitch() {
        try {
            String dir = null;
            try { dir = zombie.ZomboidFileSystem.instance.getCacheDir(); } catch (Throwable ignored) { }
            File base = dir == null ? new File(System.getProperty("user.home"), "Zomboid") : new File(dir);
            return new File(base, "AtomicsFarSight.disable").exists();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Patch: after the game has computed its own grid width. */
    public static synchronized void afterCalc() {
        try {
            int now = IsoChunkMap.chunkGridWidth;
            if (applied < 0 || now != applied) vanilla = now;
            int want = armed;
            boolean kill = want > 0 && killSwitch();
            int per = IsoChunkMap.CHUNKS_PER_WIDTH;
            if (want <= 0 || kill) {
                if (kill) CairnHost.log("FarSight: AtomicsFarSight.disable found, using the vanilla size");
                if (applied > 0 && vanilla > 0 && now == applied) {
                    IsoChunkMap.chunkGridWidth = vanilla;
                    IsoChunkMap.chunkWidthInTiles = vanilla * per;
                }
                applied = -1;
                return;
            }
            if (now == want && applied == want) return;
            IsoChunkMap.chunkGridWidth = want;
            IsoChunkMap.chunkWidthInTiles = want * per;
            applied = want;
            CairnHost.log("FarSight: chunk grid " + vanilla + " -> " + want + " (" + want * per + " x " + want * per + " tiles)");
        } catch (Throwable t) {
            CairnHost.log("FarSight: could not change the loaded area, vanilla kept: " + t);
        }
    }

    /** Half the loaded area in tiles. */
    public static int radiusTiles() {
        try {
            return IsoChunkMap.chunkGridWidth * IsoChunkMap.CHUNKS_PER_WIDTH / 2;
        } catch (Throwable t) {
            return -1;
        }
    }

    public static String status() {
        try {
            int g = IsoChunkMap.chunkGridWidth, per = IsoChunkMap.CHUNKS_PER_WIDTH;
            String size = g + "x" + g + " chunks = " + g * per + "x" + g * per + " tiles";
            String pending = requested != armed ? " - change pending, reload the save" : "";
            if (killSwitch()) return "kill switch active - vanilla " + size;
            if (applied > 0) return "ACTIVE " + size + " (vanilla " + (vanilla > 0 ? vanilla * per + " tiles" : "unknown") + ")" + pending;
            return "vanilla " + size + pending;
        } catch (Throwable t) {
            return "status error: " + t;
        }
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.ext;

import atomics.dh.DHConfig;
import atomics.dh.DHRenderer;

/**
 * Cairn's connection to Atomics Distant Horizons: draws the LOD world into Cairn's scene
 * beyond the area Cairn builds in full detail. The LOD engine is unchanged.
 */
public final class LodLink {

    private LodLink() {}

    public static boolean enabled() {
        try { return DHConfig.enabled; } catch (Throwable t) { return false; }
    }

    public static boolean toggle() {
        DHConfig.enabled = !DHConfig.enabled;
        if (!DHConfig.enabled) DHRenderer.requestRebuild(false);
        return DHConfig.enabled;
    }

    /**
     * Render thread, with Cairn's scene framebuffer bound and its viewport set.
     * World coordinates in tiles (x east, y south), height in render units (one floor = 2.44949).
     */
    /** Where the real 3D world is (world tiles): the LOD world leaves its square there. */
    public static void cut(double x, double y) {
        DHRenderer.cutX = x;
        DHRenderer.cutY = y;
    }

    public static void render(double camX, double camY, double camZ, float dirX, float dirY, float dirZ, float fovRad,
                              float[] skyDisplay, float[] sunUp, float daylight, int innerRadius) {
        float[] direct = {0.65f * daylight, 0.62f * daylight, 0.58f * daylight};
        float[] ambient = {0.25f + 0.2f * daylight, 0.27f + 0.2f * daylight, 0.32f + 0.2f * daylight};
        DHRenderer.render(camX, camY, camZ, dirX, dirY, dirZ, fovRad, skyDisplay, sunUp, direct, ambient, innerRadius);
    }

    public static String status() {
        try { return DHRenderer.status(); } catch (Throwable t) { return "LOD unavailable"; }
    }
}

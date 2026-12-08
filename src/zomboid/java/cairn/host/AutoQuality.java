/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.render.FrameRate;

/**
 * "Hold my frame rate": lowers the graphics quality step by step while the 3D view runs below the
 * target, and raises it again only after a long stretch well above it, so it doesn't keep flipping
 * (changing the shadow map's size costs a small hitch).
 *
 * Main thread.
 */
public final class AutoQuality {

    private static final long CHECK_MS = 3000, RAISE_AFTER_MS = 30000;
    private static int drop;
    private static long lastCheck, goodSince;

    private static float dynScale = 1f, shownScale = 1f;
    private static long lastScale;

    private AutoQuality() {}

    /**
     * Lowering the picture only helps when the graphics card is what's holding the frame back. When
     * the processor is, it costs sharpness and gains nothing.
     */
    private static boolean cardIsTheLimit() {
        float frame = FrameRate.frameMs(), gpu = FrameRate.gpuMs();
        return frame <= 0f || gpu >= frame * 0.7f;
    }

    /** Auto tune switches on everything that keeps the frame rate up. */
    private static boolean tuning(String own) {
        return CairnSettings.flag("autoTune", true) || CairnSettings.flag(own, false);
    }

    public static float scaleNow() { return shownScale; }

    /**
     * The share of the screen to draw at: the chosen render scale, lowered in steps while the frame
     * rate is below the target when "Dynamic resolution" is on.
     */
    static float scale(float chosen) {
        if (!tuning("dynamicRes")) { dynScale = 1f; return shownScale = chosen; }
        long now = System.currentTimeMillis();
        int fps = FrameRate.fps();
        if (fps > 0 && now - lastScale >= CHECK_MS) {
            lastScale = now;
            int target = Math.round(CairnSettings.number("autoQualityFps", 60f, 30f, 144f));
            if (fps < target * 0.9f && cardIsTheLimit()) dynScale = Math.max(0.6f, dynScale - 0.05f);
            else if (fps > target * 1.25f || !cardIsTheLimit()) dynScale = Math.min(1f, dynScale + 0.05f);
        }
        return shownScale = Math.min(chosen, dynScale);
    }

    /** The quality step to use (0 low .. 3 ultra) in place of the chosen one. */
    static int apply(int chosen) {
        if (!tuning("autoQuality")) { drop = 0; return chosen; }
        // with Auto tune, resolution gives way first: quality only drops once it's at its lowest
        if (CairnSettings.flag("autoTune", true) && dynScale > 0.601f) return Math.max(0, chosen - drop);
        long now = System.currentTimeMillis();
        int fps = FrameRate.fps();
        if (fps > 0 && now - lastCheck >= CHECK_MS) {
            lastCheck = now;
            int target = Math.round(CairnSettings.number("autoQualityFps", 60f, 30f, 144f));
            if (fps < target * 0.9f && cardIsTheLimit()) {
                goodSince = 0;
                if (drop < chosen) drop++;
            } else if (fps > target * 1.3f && drop > 0) {
                if (goodSince == 0) goodSince = now;
                if (now - goodSince >= RAISE_AFTER_MS) { drop--; goodSince = 0; }
            } else {
                goodSince = 0;
            }
        }
        return Math.max(0, chosen - drop);
    }
}

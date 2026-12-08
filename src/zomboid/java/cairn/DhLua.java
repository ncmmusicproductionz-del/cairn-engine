/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn;

import atomics.dh.DHConfig;
import atomics.dh.DHRenderer;
import atomics.dh.RoofCensus;
import cairn.host.FarSight;
import me.zed_0xff.zombie_buddy.Exposer;

/**
 * Lua global {@code AtomicsDHAPI}: the settings interface of Atomics Distant Horizons
 * (PZ3DDistantHorizons.lua), implemented on Cairn.
 *
 * In Cairn the LOD world fills everything beyond Cairn's full-detail radius (Options > Mods >
 * Cairn > "3D world radius"); the "real 3D world radius" value is kept in DHConfig for the
 * profile logic but Cairn's own radius decides where full detail ends.
 * The roof-kit settings belong to the PZ3D roof models, which are not part of Cairn: they are
 * stored and ignored.
 */
@Exposer.LuaClass(name = "AtomicsDHAPI")
public final class DhLua {

    private DhLua() {}

    private static double num(Object o, double def) {
        if (o instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(String.valueOf(o)); } catch (Exception e) { return def; }
    }

    private static boolean bool(Object o) {
        if (o instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(String.valueOf(o));
    }

    private static int radius(Object r) {
        int rr = (int) num(r, 0);
        return rr <= 0 ? 0 : Math.max(24, Math.min(256, rr));
    }

    public static void configure(Object enabled, Object distance, Object quality, Object trees, Object buildings, Object realRadius, Object haze) {
        DHConfig.enabled = bool(enabled);
        DHConfig.lodDistance = (int) Math.max(256, Math.min(UNLIMITED, num(distance, 1536)));
        DHConfig.setMeshSettings((int) num(quality, 1), bool(trees), bool(buildings));
        DHConfig.realRadius = radius(realRadius);
        DHConfig.haze = (float) Math.max(0, Math.min(2, num(haze, 1)));
    }

    public static void setExtras(Object withShaders, Object diskCache, Object brightness) {
        DHConfig.withShaders = bool(withShaders);
        DHConfig.diskCache = bool(diskCache);
        DHConfig.brightness = (float) Math.max(0.3, Math.min(2, num(brightness, 1)));
    }

    public static void setRealRadius(Object r) { DHConfig.realRadius = radius(r); }

    public static void setDistance(Object d) { DHConfig.lodDistance = (int) Math.max(256, Math.min(UNLIMITED, num(d, 1536))); }

    /** "Unlimited" view distance: far enough to reach the whole map from anywhere on it. */
    public static final int UNLIMITED = 32768;

    public static int distance() { return DHConfig.lodDistance; }

    public static void setQuality(Object q) { DHConfig.setMeshSettings((int) num(q, 1), DHConfig.trees, DHConfig.buildings); }

    public static void setRoofKit(Object enabled, Object ridges, Object parapets, Object chimneys, Object hvac) {
        DHConfig.roofKit = bool(enabled);
        DHConfig.kitRidges = bool(ridges);
        DHConfig.kitParapets = bool(parapets);
        DHConfig.kitChimneys = bool(chimneys);
        DHConfig.kitHvac = bool(hvac);
    }

    public static void setRoofDetail(Object shingles, Object dormers, Object flat, Object metal) {
        DHConfig.kitShingles = (int) Math.max(0, Math.min(3, num(shingles, 2)));
        DHConfig.kitDormers = bool(dormers);
        DHConfig.kitFlatDetail = bool(flat);
        DHConfig.kitMetal = bool(metal);
    }

    public static String roofKitStatus() { return "roof models are not part of Cairn"; }

    public static int realRadius() { return DHConfig.realRadius; }

    public static int realSpanChunks() { return cairn.host.CairnSettings.viewRadius() * 2 / 8 + 1; }

    public static int loadedRadius() { return FarSight.radiusTiles(); }

    /** Frames per second of the 3D view (counted by Cairn's renderer). */
    public static int fps() { return cairn.render.FrameRate.fps(); }

    public static String status() { return DHRenderer.status() + " | " + RoofCensus.status(); }

    public static boolean roofCensus() { return RoofCensus.start(); }

    public static String roofCensusStatus() { return RoofCensus.status(); }

    public static void rebuild() { DHRenderer.requestRebuild(false); }

    public static void reloadMap() { DHRenderer.requestRebuild(true); }
}

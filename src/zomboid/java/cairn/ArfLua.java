/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn;

import atomics.arf.Arf;
import atomics.arf.ArfFov;
import atomics.arf.ArfLuaSupport;
import atomics.arf.ArfRuntime;
import atomics.shaders.AtomicShaders;
import cairn.host.CairnSettings;
import me.zed_0xff.zombie_buddy.Exposer;

/**
 * Lua global {@code ArfAPI}: the interface AtomicHD's ARF settings window and pack panel
 * (PZ3DRenderFramework.lua / PZ3DRenderFrameworkUI.lua) talk to, implemented on Cairn.
 *
 * Engine switches go straight to ARF. Controller settings and loading-screen options are kept
 * in Cairn's settings (Cairn has no controller look or loading-screen preload yet; "start in 3D"
 * is honoured).
 */
@Exposer.LuaClass(name = "ArfAPI")
public final class ArfLua {

    private ArfLua() {}

    private static boolean bool(Object o, boolean def) { return ArfLuaSupport.bool(o, def); }

    private static double num(Object o, double def) { return ArfLuaSupport.num(o, def); }

    private static float clamp(double v, double lo, double hi) { return (float) Math.max(lo, Math.min(hi, v)); }

    public static String version() { return Arf.VERSION; }

    public static String build() { return Arf.BUILD + " (Cairn " + cairn.host.CairnHost.VERSION + ")"; }

    public static double api() { return 3.0; }

    public static String status() { return Arf.status(); }

    /** Next ARF shader pack (same as F8): off -> each pack -> off. Returns what is on now. */
    public static String cycle() { return cairn.render.ext.ArfLink.cycle(); }

    public static String describe() { return ArfRuntime.describe(); }

    public static String lastError() { return ArfRuntime.lastError(); }

    public static String folder() { return Arf.packFolder().toString(); }

    public static void configure(Object enabled, Object pbr, Object specular, Object wet, Object hdr, Object post, Object hotReload) {
        Arf.enabled = bool(enabled, true);
        Arf.pbr = bool(pbr, true);
        Arf.specular = clamp(num(specular, 1.0), 0, 2);
        Arf.wetSurfaces = bool(wet, true);
        Arf.hdr = bool(hdr, true);
        Arf.post = bool(post, true);
        Arf.hotReload = bool(hotReload, true);
    }

    public static void setFov(Object deg) { ArfFov.set(num(deg, 78.0)); }

    public static double fov() { return ArfFov.degrees(); }

    public static void setEffects(Object ssr, Object volumetrics) {
        Arf.ssr = bool(ssr, true);
        Arf.volumetrics = bool(volumetrics, true);
    }

    public static void setSmooth(Object taa, Object unused, Object motionBlur, Object renderScale, Object sharpen, Object targetFps) {
        Arf.taa = bool(taa, false);
        Arf.motionBlur = clamp(num(motionBlur, 0.35), 0, 1);
        Arf.renderScale = clamp(num(renderScale, 1.0), 0.5, 1);
        Arf.sharpen = clamp(num(sharpen, 0.35), 0, 1);
        Arf.targetFps = (int) clamp(num(targetFps, 0), 0, 360);
    }

    public static String timing() { return ArfRuntime.timing(); }

    // ------------------------------------------------------------------ controller (stored for later)

    public static void setPad(Object enabled, Object lookSpeed, Object curve, Object invertY, Object adsScale, Object accel) {
        CairnSettings.setFlag("pad.enabled", bool(enabled, true));
        CairnSettings.set("pad.lookSpeed", String.valueOf(clamp(num(lookSpeed, 180), 30, 720)));
        CairnSettings.set("pad.curve", String.valueOf(clamp(num(curve, 2), 1, 4)));
        CairnSettings.setFlag("pad.invertY", bool(invertY, false));
        CairnSettings.set("pad.adsScale", String.valueOf(clamp(num(adsScale, 0.55), 0.1, 1)));
        CairnSettings.setFlag("pad.accel", bool(accel, true));
    }

    public static void padUi(Object focused) { }

    public static String padStatus() {
        return "controller look is not part of Cairn yet; the game's own controller handling is used";
    }

    // ------------------------------------------------------------------ loading

    public static void setLoading(Object preload, Object start3d) {
        CairnSettings.setFlag("preload", bool(preload, true));
        CairnSettings.setFlag("start3d", bool(start3d, true));
    }

    public static boolean startIn3D() { return CairnSettings.flag("start3d", true); }

    public static String loadingStatus() {
        return startIn3D() ? "Cairn starts the game in the 3D view (it builds the view in the first frames)" : "Cairn starts in the normal view";
    }

    // ------------------------------------------------------------------ world and player state

    public static void setWorld(Object rain, Object snow, Object fog, Object wind, Object clouds, Object outdoors,
                                Object nightVision, Object day, Object season) {
        Arf.rain = (float) num(rain, 0);
        Arf.snow = (float) num(snow, 0);
        Arf.fog = (float) num(fog, 0);
        Arf.wind = (float) num(wind, 0);
        Arf.clouds = (float) num(clouds, 0);
        Arf.outdoors = bool(outdoors, true);
        Arf.nightVision = bool(nightVision, false);
        Arf.day = (int) num(day, 0);
        Arf.season = (int) num(season, 0);
    }

    public static void setPlayer(Object health, Object panic, Object drunk, Object aiming, Object inVehicle) {
        Arf.health = 1f;  // body effects removed
        Arf.panic = 0f;  // body effects removed
        Arf.drunk = 0f;  // body effects removed
        Arf.aiming = bool(aiming, false);
        Arf.inVehicle = bool(inVehicle, false);
    }

    public static void setBody(Object tired, Object sick, Object cold, Object wet, Object pain, Object exertion, Object airTemp) {
        Arf.tired = 0f;  // body effects removed
        Arf.sick = 0f;  // body effects removed
        Arf.cold = 0f;  // body effects removed
        Arf.bodyWet = 0f;  // body effects removed
        Arf.pain = 0f;  // body effects removed
        Arf.exertion = 0f;  // body effects removed
        Arf.airTemperature = (float) num(airTemp, 0);
    }

    public static void hit(Object amount) { Arf.hit((float) num(amount, 0.1)); }

    // ------------------------------------------------------------------ packs and options

    public static String packs() { return String.join("\n", ArfRuntime.packs()); }

    public static String allPacks() { return ArfLuaSupport.allPacks(); }

    public static String selectedAny() { return AtomicShaders.isEnabled() ? AtomicShaders.selected() : ""; }

    public static String kind(Object name) { return ArfLuaSupport.kind(name == null ? "" : String.valueOf(name)); }

    public static String irisStatus() { return AtomicShaders.status(); }

    public static String firstRun() {
        String r = ArfLuaSupport.firstRun();
        AtomicShaders.applyCairnDefault();
        return r;
    }

    public static String selected() { return ArfRuntime.selectedArfPack(); }

    public static void select(Object name) {
        String n = name == null ? "" : String.valueOf(name).trim();
        if (n.isEmpty()) {
            AtomicShaders.setEnabled(false);
        } else {
            AtomicShaders.select(n);
            AtomicShaders.setEnabled(true);
        }
        ArfRuntime.reload();
    }

    public static void reload() {
        ArfRuntime.reload();
        AtomicShaders.reload();
    }

    public static String packInfo() { return ArfLuaSupport.packInfo(); }

    public static String options() { return ArfLuaSupport.options(); }

    public static boolean setOption(Object key, Object value) {
        return ArfRuntime.setOption(String.valueOf(key), ArfLuaSupport.text(value));
    }

    public static boolean stepOption(Object key, Object dir) {
        return ArfRuntime.stepOption(String.valueOf(key), num(dir, 1) < 0 ? -1 : 1);
    }

    public static String profiles() { return ArfLuaSupport.profiles(); }

    public static String profile() { return ArfLuaSupport.profile(); }

    public static boolean setProfile(Object name) { return ArfRuntime.setProfile(String.valueOf(name)); }

    public static boolean resetOptions() { return ArfRuntime.resetOptions(); }

    public static String installExamples() { return ArfLuaSupport.installExamples(); }
}

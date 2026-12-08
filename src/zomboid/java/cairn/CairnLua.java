/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn;

import cairn.host.CairnHost;
import cairn.host.CairnSettings;
import cairn.host.FarSight;
import cairn.host.Skies;
import cairn.view.ViewMode;
import me.zed_0xff.zombie_buddy.Exposer;

/**
 * Lua global {@code CairnAPI}: view control and settings for Lua (Cairn's options page, and the
 * PZ3D / PZ3DGarden compatibility tables AtomicHD's scripts use, see CairnCompat.lua).
 * All calls run on the main thread (Lua).
 */
@Exposer.LuaClass(name = "CairnAPI")
public final class CairnLua {

    private CairnLua() {}

    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }

    private static boolean bool(Object o) {
        if (o instanceof Boolean b) return b;
        String s = str(o);
        return s.equalsIgnoreCase("true") || s.equals("1") || s.startsWith("on");
    }

    private static double num(Object o, double def) {
        if (o instanceof Number n) return n.doubleValue();
        try { return Double.parseDouble(str(o)); } catch (Exception e) { return def; }
    }

    public static String version() { return CairnHost.VERSION; }

    /** Name of the roof style an add-on mod registered (Cairn360 Vanilla Roofs), or "". */
    public static String roofStyle() {
        cairn.api.RoofStyle s = cairn.api.CairnRoofs.style();
        return s == null ? "" : s.name();
    }

    /** Version of the nature add-on API (cairn.api.CairnNature), for AtomicsNature's soft check. */
    public static int natureApiVersion() { return cairn.api.CairnNature.API_VERSION; }

    /** Name of the registered nature add-on, or "". */
    public static String natureAddon() {
        cairn.api.CairnNature.Nature n = cairn.api.CairnNature.nature();
        return n == null ? "" : n.name();
    }

    /** The Cairn menu's "Try 3D again": clears the off switch set after repeated errors. */
    public static void retry3D() { cairn.render.RenderStatus.enable(); }

    public static String status() {
        return "Cairn " + CairnHost.VERSION + ": view " + CairnHost.mode() + (CairnHost.isDisabled() ? " (DISABLED, see console.txt)" : "")
                + ", radius " + CairnSettings.viewRadius() + ", FarSight " + FarSight.status();
    }

    // ------------------------------------------------------------------ views

    public static boolean active() { return CairnHost.mode() != ViewMode.OFF; }

    /** Main menu: start reading the model packs now, so the props are there when the game starts. */
    public static void preloadPacks() { CairnHost.preloadPacks(); }

    /** "off", "iso", "overview", "third" ("first" is accepted and gives third person). */
    public static String mode() { return CairnHost.mode().name().toLowerCase(); }

    public static boolean setMode(Object name) {
        try {
            CairnHost.setMode(ViewMode.valueOf(str(name).trim().toUpperCase()));
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static void cycle() { CairnHost.cycle(); }

    /** "connected|free|freeName|players": controllers plugged in and free to join as the next player. */
    public static String controllers() { return cairn.host.Controllers.info(); }

    public static void toggle() { CairnHost.toggle(); }

    public static int cameraMode() { return CairnHost.cameraMode(); }

    public static void setCameraMode(Object n) { CairnHost.setCameraMode((int) num(n, 2)); }

    public static void togglePerspective() { CairnHost.togglePerspective(); }

    /** The distant LOD world on or off (F9); returns the new state. */
    public static boolean toggleLod() { return cairn.render.ext.LodLink.toggle(); }

    /** True while the distant LOD world is on. */
    public static boolean lodOn() { return cairn.render.ext.LodLink.enabled(); }

    /** What the LOD system is doing (one line). */
    public static String lodStatus() { return cairn.render.ext.LodLink.status(); }

    /** Photo mode on or off (a free camera; the game pauses and the UI hides). */
    public static void togglePhoto() { CairnHost.togglePhoto(); }

    /** True while photo mode is on. */
    public static boolean photoMode() { return cairn.host.PhotoMode.active(); }

    /** Split screen: turn local player {@code pi}'s (0-3) 3D iso view by one step, +1 right or -1 left. */
    public static void turnView(Object pi, Object dir) { cairn.host.IsoTurn.request((int) num(pi, 0), (int) num(dir, 1)); }

    /** Split screen: local player {@code pi}'s 3D iso view back to the game's own angle. */
    public static void resetTurn(Object pi) { cairn.host.IsoTurn.requestReset((int) num(pi, 0)); }

    public static boolean inVehicle() { return CairnHost.inVehicle(); }

    public static boolean dead() { return CairnHost.dead(); }

    public static int transitionMillis() { return 600; }

    // ------------------------------------------------------------------ settings

    /** Setting value ("" when unset). "iso3d" reports the view preference (PZ3D style "on:N"). */
    public static String setting(Object key) {
        String k = str(key);
        if (k.equals("iso3d")) return CairnHost.isoPreferred() ? "on:1" : "";
        return CairnSettings.get(k, "");
    }

    // ------------------------------------------------------------------ ticket desk (CairnTickets.lua)

    /** Grab this frame for ticket id (call from OnPostUIDraw so the UI is in it). */
    public static void ticketShot(Object id) { cairn.render.Tickets.shot(str(id)); }

    /** "", "pending", "ok" or "fail: ..." */
    public static String ticketState(Object id) { return cairn.render.Tickets.state(str(id)); }

    /** Saves the note and the marked picture; returns the tickets folder ("" on failure). */
    public static String ticketSave(Object id, Object text, Object strokes, Object context, Object w, Object h) {
        int sw = 0, sh = 0;
        try { sw = (int) Double.parseDouble(str(w)); sh = (int) Double.parseDouble(str(h)); } catch (NumberFormatException ignored) { }
        return cairn.render.Tickets.save(str(id), str(text), str(strokes), str(context), sw, sh);
    }

    public static String ticketFolder() { return cairn.render.Tickets.dir().getAbsolutePath(); }

    public static void setSetting(Object key, Object value) {
        String k = str(key), v = str(value);
        switch (k) {
            case "iso3d" -> CairnHost.setIsoPreferred(v.startsWith("on"));
            default -> CairnSettings.set(k, v);
        }
    }

    public static boolean flag(Object key) { return CairnSettings.flag(str(key), false); }

    public static boolean flagOr(Object key, Object def) { return CairnSettings.flag(str(key), bool(def)); }

    public static void setFlag(Object key, Object on) { CairnSettings.setFlag(str(key), bool(on)); }

    /** Comma-separated skybox names (for the options page). */
    public static String skyboxes() { return String.join(",", Skies.NAMES); }

    /** Saves the sprites around the player as PNGs in Zomboid/cairn/export (for texture packs). Returns how many. */
    public static int exportNearby(Object radius) {
        try { return cairn.host.SpriteExport.nearby((int) num(radius, 8)); } catch (Throwable t) { return 0; }
    }

    /** Saves every loaded sprite whose name starts with the prefix as PNGs in Zomboid/cairn/export. */
    public static int exportSprites(Object prefix) {
        try { return cairn.host.SpriteExport.byPrefix(str(prefix)); } catch (Throwable t) { return 0; }
    }

    /** Texture packs found (user folder and mods): "id|name|description" lines, for the options page. */
    public static String texturePacks() {
        try { return cairn.host.TexturePacks.listing(); } catch (Throwable t) { return ""; }
    }

    // ------------------------------------------------------------------ what PC this is

    /** "0" until the graphics card was read, then "1|tier|tier name|score|gpu|vram MB|threads|ram MB|reason". */
    public static String pcInfo() { return cairn.render.PcTier.info(); }

    /** Main menu "Scan System": read the graphics card, memory and CPU again (render thread). */
    public static void rescanPc() {
        cairn.render.PcTier.forget();
        try {
            zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(cairn.render.PcTier::probeGlNow);
        } catch (Throwable t) {
            CairnHost.log("PC scan could not start: " + t);
        }
    }

    /** Reads the graphics card now (on the render thread), if it hasn't been read yet. */
    public static void probePc() {
        if (cairn.render.PcTier.ready()) return;
        try {
            zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(cairn.render.PcTier::probeGlNow);
        } catch (Throwable t) {
            CairnHost.log("PC check could not start: " + t);
        }
    }

    /** Frames per second of the 3D view (0 when it isn't drawing). */
    public static float frameMs() { return cairn.render.FrameRate.frameMs(); }
    public static float gpuMs() { return cairn.render.FrameRate.gpuMs(); }
    /** The game's own world drawing each frame (ms, smoothed), Cairn's part taken out. */
    public static float gameWorldMs() { return cairn.host.FrameStats.gameWorldMs(); }
    public static float renderScaleNow() { return cairn.host.AutoQuality.scaleNow(); }

    public static int fps() { return cairn.render.FrameRate.fps(); }

    // ------------------------------------------------------------------ model packs (Zomboid/cairn/modelpacks)

    /** "folder|name|author|description|models|sprites|on|problem" lines. */
    public static String modelPacks() {
        try { return cairn.host.ModelPacks.details(); } catch (Throwable t) { return ""; }
    }

    public static void setModelPack(Object folder, Object on) {
        try { cairn.host.ModelPacks.setEnabled(str(folder), bool(on)); } catch (Throwable t) { CairnHost.log("model pack switch failed: " + t); }
    }

    /** Load the ticked model packs' files again (after editing a model). */
    public static void reloadModelPacks() {
        try { CairnHost.reloadModelPacks(); } catch (Throwable t) { CairnHost.log("model pack reload failed: " + t); }
    }

    public static String modelPackFolder() {
        try { return cairn.host.ModelPacks.folder().toString(); } catch (Throwable t) { return "Zomboid/cairn/modelpacks"; }
    }

    // ------------------------------------------------------------------ the Cairn menu

    /** Bumps each time F7 is held (or Shift+F7 pressed): the Lua menu opens or closes on a change. */
    public static int menuRequests() { return CairnHost.menuRequests(); }
    /** F8 presses so far and the shader pack the last one switched to ("off" = none). */
    public static int shaderToasts() { return CairnHost.shaderToasts(); }
    public static String shaderToast() { return CairnHost.shaderToast(); }

    /** Texture packs with details: "id|name|author|description|where|tiles|materials|on" lines. */
    public static String packDetails() {
        try { return cairn.host.TexturePacks.details(); } catch (Throwable t) { return ""; }
    }

    /** "month|season|seasonal pack id". */
    public static String seasonInfo() {
        try { return cairn.host.TexturePacks.seasonInfo(); } catch (Throwable t) { return "||"; }
    }

    /** Names of the packs in use now. */
    public static String activePacks() {
        try { return cairn.host.TexturePacks.activeNames(); } catch (Throwable t) { return ""; }
    }

    public static void rescanPacks() {
        try { cairn.host.TexturePacks.rescan(); } catch (Throwable t) { CairnHost.log("pack rescan failed: " + t); }
    }

    public static String packFolder() {
        try { return cairn.host.TexturePacks.userFolderPath(); } catch (Throwable t) { return "Zomboid/cairn/texturepacks"; }
    }

    public static String exportFolder() {
        try { return cairn.host.SpriteExport.folderPath(); } catch (Throwable t) { return "Zomboid/cairn/export"; }
    }

    /** Saves these sprites (comma separated names) as PNGs in Zomboid/cairn/export. */
    public static int exportNames(Object names) {
        try { return cairn.host.SpriteExport.names(str(names)); } catch (Throwable t) { return 0; }
    }

    /** Sprites without a 3D model: "sprite|drawn as|around you now|most at once|GroupName|CustomName" lines. */
    public static String unassigned(Object max, Object nearOnly, Object filter, Object kind, Object sort) {
        try {
            return cairn.host.Unassigned.listing((int) num(max, 300), bool(nearOnly), str(filter), str(kind), (int) num(sort, 0));
        } catch (Throwable t) {
            return "";
        }
    }

    public static int unassignedCount(Object nearOnly) {
        try { return cairn.host.Unassigned.count(bool(nearOnly)); } catch (Throwable t) { return 0; }
    }

    public static int unassignedVersion() {
        try { return cairn.host.Unassigned.version(); } catch (Throwable t) { return 0; }
    }

    public static String unassignedFile() {
        try { return cairn.host.Unassigned.file(); } catch (Throwable t) { return "Zomboid/cairn/unassigned.txt"; }
    }

    /** The models a sprite can be given: comma-separated. */
    public static String modelChoices() {
        try { return cairn.host.SpriteModels.choices(); } catch (Throwable t) { return "BILLBOARD,DECAL"; }
    }

    /** Gives a sprite a model in your own list (empty = remove yours). */
    public static boolean assignModel(Object sprite, Object what) {
        try { return cairn.host.SpriteModels.assign(str(sprite), str(what)); } catch (Throwable t) { CairnHost.log("assign failed: " + t); return false; }
    }

    public static String userModel(Object sprite) {
        try { return cairn.host.SpriteModels.userAssignment(str(sprite)); } catch (Throwable t) { return ""; }
    }

    // ------------------------------------------------------------------ first person

    /** Lua: a menu or window needs the mouse cursor (frees it from first-person mouse look). */
    public static void setCursorFree(Object free) { cairn.host.FirstPersonControls.setCursorFree(bool(free)); }

    /** Cairn's own outline on an object. */
    public static void ownOutline(Object o, Object on, Object r, Object g, Object b) {
        if (o instanceof zombie.iso.IsoObject io) cairn.host.Outlines3D.own(io, bool(on), (float) num(r, 1), (float) num(g, 1), (float) num(b, 1));
    }

    /** NVIDIA's DLSS files: "missing", "downloading", "ready" or "failed". */
    public static String dlssState() { return cairn.host.DlssFiles.state(); }
    public static int dlssPercent() { return cairn.host.DlssFiles.percent(); }
    public static int dlssSizeMb() { return cairn.host.DlssFiles.sizeMb(); }
    public static String dlssProblem() { return cairn.host.DlssFiles.problem(); }
    public static void dlssDownload() { cairn.host.DlssFiles.download(); }

    public static float worldBuildMs() { return cairn.host.WorldScanner.buildMs(); }

    public static int realMouseX() { return cairn.host.IsoTurn.realMouseX(); }
    public static int realMouseY() { return cairn.host.IsoTurn.realMouseY(); }

    /** True while the first-person keys are in charge. */
    /** First-person feel (CairnFeel.lua): a swing started, a blow landed, a gun fired. */
    public static void fpSwung(Object skill, Object weight, Object twoHanded) {
        cairn.host.SwingFeel.swung(str(skill), num(weight), bool(twoHanded));
    }
    public static void fpLanded(Object skill, Object weight, Object twoHanded, Object killed) {
        cairn.host.SwingFeel.landed(str(skill), num(weight), bool(twoHanded), bool(killed));
    }
    public static void fpFired(Object recoil) { cairn.host.SwingFeel.fired(num(recoil)); }
    private static float num(Object o) { try { return Float.parseFloat(str(o)); } catch (NumberFormatException e) { return 0f; } }



    // ------------------------------------------------------------------ dev bridge (test runs only)
    public static String wallStats() { return cairn.host.WorldScanner.wallStats(); }
    public static void devStart() { cairn.host.DevBridge.start(); }
    public static String devNext() { return cairn.host.DevBridge.next(); }
    public static void devReply(Object id, Object text) { cairn.host.DevBridge.reply((long) num(id), str(text)); }
    public static String devLog(Object n) { return cairn.host.CairnHost.recentLog((int) num(n)); }

    public static boolean fpActive() { return cairn.host.FirstPersonKeys.on(); }

    /** Mouse wheel movement since the last call, while the first-person keys are in charge. */
    public static int fpWheel() { return cairn.host.FirstPersonKeys.drainWheel(); }

    /** Right-click taps since the last call, while the first-person keys are in charge. */
    public static int fpTaps() { return cairn.host.FirstPersonKeys.drainTaps(); }

    /** True while the mouse steers the first-person camera. */
    public static boolean mouseLook() { return cairn.host.FirstPersonControls.captured(); }

    // ------------------------------------------------------------------ name picker

    /**
     * What the 3D view shows at a screen point: "kind|label|x|y|level", or "".
     * useMouse false = the screen centre (first / third person crosshair).
     */
    public static String identify(Object useMouse, Object mx, Object my) {
        try {
            boolean mouse = bool(useMouse);
            return CairnHost.identify(mouse ? (float) num(mx, -1) : -1f, mouse ? (float) num(my, -1) : -1f);
        } catch (Throwable t) {
            CairnHost.log("name picker failed: " + t);
            return "";
        }
    }

    // ------------------------------------------------------------------ custom maps (Cairn menu > Maps)

    /** The custom maps folder (made the first time). */
    public static String mapsFolder() { return cairn.host.CairnMaps.folder().toString(); }

    /** The Cairn Maps mod's id (switch it on to play the maps). */
    public static String mapsModId() { return cairn.host.CairnMaps.MOD_ID; }

    /** One line per map: folder|title|status|cells|description|lots|MB. */
    public static String maps() {
        StringBuilder b = new StringBuilder();
        for (cairn.host.CairnMaps.MapInfo m : cairn.host.CairnMaps.list()) {
            if (b.length() > 0) b.append('\n');
            b.append(m.folder().replace('|', ' ')).append('|').append(m.title().replace('|', ' ')).append('|').append(m.status())
                    .append('|').append(m.cells()).append('|').append(m.description().replace('|', ' ').replace('\n', ' '))
                    .append('|').append(m.lots().replace('|', ' ')).append('|').append(String.format("%.1f", m.bytes() / 1048576.0));
        }
        return b.toString();
    }

    /** A new map folder from the template; returns its name ("" on failure). */
    public static String newMap(Object name) { return cairn.host.CairnMaps.create(str(name)); }

    /** Main menu: lets the game see the Cairn Maps mod if it was made this session. */
    public static void refreshMods() { cairn.host.CairnMaps.refreshMods(); }

    /** Opens the maps folder in the file manager. */
    public static boolean openMaps() { return cairn.host.CairnMaps.open(); }

    // ------------------------------------------------------------------ KnoxMap maps

    /** One line per KnoxMap map: modId|name|title|cells|spawns(1/0)|require|MB|big(1/0)|status|mapFolder. */
    public static String knoxMaps() {
        StringBuilder b = new StringBuilder();
        for (cairn.host.KnoxMaps.Map m : cairn.host.KnoxMaps.list()) {
            if (b.length() > 0) b.append('\n');
            b.append(clean(m.modId())).append('|').append(clean(m.name())).append('|').append(clean(m.title())).append('|')
                    .append(m.cells()).append('|').append(m.spawns() ? 1 : 0).append('|').append(clean(m.require())).append('|')
                    .append(String.format(java.util.Locale.ROOT, "%.1f", m.bytes() / 1048576.0)).append('|').append(m.big() ? 1 : 0)
                    .append('|').append(clean(m.status())).append('|').append(clean(m.mapFolder()));
        }
        return b.toString();
    }

    private static String clean(String s) { return s == null ? "" : s.replace('|', ' ').replace('\n', ' '); }

    /** The game's mods folder (where KnoxMap installs its maps). */
    public static String modsFolder() { return String.valueOf(cairn.host.KnoxMaps.modsFolder()); }

    /** Opens the game's mods folder in the file manager. */
    public static boolean openModsFolder() { return cairn.host.CairnMaps.open(cairn.host.KnoxMaps.modsFolder()); }

    /** The memory limit (MB) Cairn suggests for a big map on this PC. */
    public static int bigMapLimit() { return (int) cairn.host.KnoxMaps.bigMapLimit(cairn.host.Memory.systemRam()); }

    // ------------------------------------------------------------------ performance & memory

    /** Memory readout for the menu: key=value pairs separated by '|' (see cairn.host.Memory.report). */
    public static String memory() { return cairn.host.Memory.report(); }

    /** Sets the game's memory limit (-Xmx, MB) for the next start; "" when done, else why not. */
    public static String setMemoryLimit(Object mb) { return cairn.host.Memory.setXmx((long) num(mb, 0)); }

    /** Puts the game's launch settings back from Cairn's backup; "" when done. */
    public static String restoreMemoryLimit() { return cairn.host.Memory.restore(); }

    /** Tidies the Java heap now (a short pause); MB freed. */
    public static int freeMemory() { return (int) cairn.host.Memory.collect(); }

    /** The game is back on the main menu: release everything that belonged to the old world. */
    public static void leftGame() { cairn.host.CairnHost.leftGame(); }

    /** "radius in use|half the loaded area in tiles" (the menu explains a radius held back by the loaded area). */
    public static String radiusInfo() { return CairnSettings.viewRadius() + "|" + cairn.host.FarSight.radiusTiles(); }

    /** Compressed textures: "off", "not supported ..." or "n textures compressed, n MB ... saved". */
    public static String compressionStatus() { return cairn.render.gl.TextureCompression.status(); }

    /** "n chunks drawn, n out of view, n hidden" (player 1's view, last frame). */
    public static String cullStatus() { return cairn.render.CairnRenderer.cullStatus; }
}

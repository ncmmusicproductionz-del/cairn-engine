/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.pack.PackDiscovery;
import cairn.asset.swap.SwapService;
import cairn.frame.FrameSnapshot;
import cairn.render.CairnDrawer;
import cairn.render.CairnRenderer;
import cairn.render.RenderStatus;
import cairn.render.gl.GlStateGuard;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import cairn.view.ViewMode;
import org.lwjglx.input.Keyboard;
import zombie.GameTime;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLStateRenderThread;
import zombie.core.textures.Texture;
import zombie.input.GameKeyboard;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoWorld;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Main-thread side of Cairn. Called from the ZombieBuddy patches; owns the camera mode,
 * captures a {@link FrameSnapshot} per frame and queues it for the render thread.
 *
 * Every entry point is wrapped so a Cairn bug turns Cairn off instead of crashing the game.
 */
public final class CairnHost {

    /** Cycle ARF shader packs: off -> each pack -> off. */
    public static final int ARF_KEY = Keyboard.KEY_F8;
    public static final String VERSION = "1.46.1";
    public static final int TOGGLE_KEY = Keyboard.KEY_F7;
    /** Distant LOD world on/off. */
    public static final int LOD_KEY = Keyboard.KEY_F9;
    /** Last camera pose and the frame's view radius (main thread), for picking. */
    private static CameraState lastPose;
    private static int radius = 22;
    /** Which perspective "3rd person" means when Lua asks for camera mode 2 (PZ3D compatibility). */
    private static boolean isoPref = true, overviewPref;
    private static boolean firstPerson;

    private static final CameraRig rig = new CameraRig();

    // F7: a tap = next view (on release), held for a moment (or Shift+F7) = the Cairn menu
    private static final long MENU_HOLD_MS = 350;
    private static boolean f7Down, f7Menu;
    private static long f7At;
    private static int menuRequests;

    public static int menuRequests() { return menuRequests; }

    /** F8: the shader pack it switched to, and how many times it was pressed (the HUD shows the name). */
    private static volatile String shaderToast = "";
    private static volatile int shaderToasts;
    public static String shaderToast() { return shaderToast; }
    public static int shaderToasts() { return shaderToasts; }

    private static void f7() {
        boolean down = GameKeyboard.isKeyDown(TOGGLE_KEY);
        long now = System.currentTimeMillis();
        if (down && !f7Down) {
            f7Down = true;
            f7At = now;
            if (GameKeyboard.isKeyDown(Keyboard.KEY_LCONTROL) || GameKeyboard.isKeyDown(Keyboard.KEY_RCONTROL)) {
                f7Menu = true;
                boolean shift = GameKeyboard.isKeyDown(Keyboard.KEY_LSHIFT) || GameKeyboard.isKeyDown(Keyboard.KEY_RSHIFT);
                // Ctrl+F7 belongs to a nature add-on's menu (AtomicsNature's tree picker, its own Lua) when one
                // is installed; photo mode is then Ctrl+Shift+F7. Without an add-on Ctrl+F7 is still photo mode.
                if (shift || cairn.api.CairnNature.nature() == null) togglePhoto();
                return;
            }
            f7Menu = GameKeyboard.isKeyDown(Keyboard.KEY_LSHIFT) || GameKeyboard.isKeyDown(Keyboard.KEY_RSHIFT);
            if (f7Menu) menuRequests++;
        } else if (down) {
            if (!f7Menu && now - f7At >= MENU_HOLD_MS) { f7Menu = true; menuRequests++; }
        } else if (f7Down) {
            f7Down = false;
            if (!f7Menu) cycle();
        }
    }
    private static final WorldScanner scanner = new WorldScanner();

    // ---- split screen: each local player gets their own camera, 3D world and renderer
    /** Local players the game supports (split screen). */
    static final int MAX_PLAYERS = 4;
    /** Players 2-4: their own camera (always the game's iso angle; F7 and the mouse belong to player 1). */
    private static final CameraRig[] guestRigs = new CameraRig[MAX_PLAYERS];
    private static final WorldScanner[] scanners = new WorldScanner[MAX_PLAYERS];
    private static final CairnRenderer[] renderers = new CairnRenderer[MAX_PLAYERS];
    private static final long[] frameNanos = new long[MAX_PLAYERS];
    /** When each player's view was last drawn (ms), to give an absent player's video memory back. */
    private static final long[] lastDrawn = new long[MAX_PLAYERS];
    private static final boolean[] released = new boolean[MAX_PLAYERS];
    static { scanners[0] = scanner; }

    private static int slot(int pi) { return pi < 0 || pi >= MAX_PLAYERS ? 0 : pi; }

    /** The camera for a local player. Player 1 owns the view mode; others follow it in the iso view. */
    private static CameraRig rigFor(int pi) {
        pi = slot(pi);
        if (pi == 0) return rig;
        CameraRig g = guestRigs[pi];
        if (g == null) {
            g = new CameraRig();
            g.setOccluder(CairnHost::clearFraction);
            guestRigs[pi] = g;
        }
        ViewMode m = rig.mode();
        ViewMode want = m == ViewMode.OFF ? ViewMode.OFF : ViewMode.ISO;
        if (g.mode() != want) g.setMode(want);
        return g;
    }

    private static WorldScanner scannerFor(int pi) {
        pi = slot(pi);
        WorldScanner w = scanners[pi];
        if (w == null) scanners[pi] = w = new WorldScanner();
        return w;
    }

    private static CairnRenderer rendererFor(int pi) {
        pi = slot(pi);
        if (pi == 0) {
            if (renderer == null) renderer = new CairnRenderer(assets, swaps);
            renderers[0] = renderer;
            return renderer;
        }
        CairnRenderer r = renderers[pi];
        if (r == null) renderers[pi] = r = new CairnRenderer(assets, swaps);
        return r;
    }

    /** Player {@code pi} (2-4) turned their own view: their wall cutaway is rebuilt. Main thread. */
    static void cutawayChanged(int pi) {
        if (pi > 0 && pi < MAX_PLAYERS && scanners[pi] != null) scanners[pi].invalidate();
    }

    /** Every renderer made so far (player 1 first). */
    private static java.util.List<CairnRenderer> allRenderers() {
        java.util.List<CairnRenderer> out = new java.util.ArrayList<>(MAX_PLAYERS);
        if (renderer != null) out.add(renderer);
        for (int i = 1; i < MAX_PLAYERS; i++) if (renderers[i] != null) out.add(renderers[i]);
        return out;
    }

    /**
     * A split-screen player who hasn't been drawn for a while (left the game): give their video
     * memory back and drop their 3D world. Made again if they come back. Main thread.
     */
    private static void releaseAbsentPlayers() {
        long now = System.currentTimeMillis();
        for (int i = 1; i < MAX_PLAYERS; i++) {
            final CairnRenderer r = renderers[i];
            if (r == null || released[i] || now - lastDrawn[i] < 10_000) continue;
            released[i] = true;
            CairnRenderer.renderTasks.add(r::releaseGpu);
            if (scanners[i] != null) scanners[i].reset();
            frameNanos[i] = 0;
            IsoTurn.forget(i);
            log("player " + (i + 1) + "'s 3D view is not in use: its video memory is released");
        }
    }
    private static final ConcurrentLinkedQueue<FrameSnapshot> snapshotPool = new ConcurrentLinkedQueue<>();

    private static int consecutiveErrors;
    private static boolean hooksInstalled;

    private static AssetRegistry assets;
    private static SwapService swaps;
    private static CairnRenderer renderer;

    private CairnHost() {}

    private static int roomReport;

    private static final java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();

    public static void log(String msg) {
        RenderStatus.log(msg);
        synchronized (recent) {                      // the last lines, for the dev bridge (dev.log)
            recent.addLast(msg);
            while (recent.size() > 200) recent.removeFirst();
        }
    }

    /** The last n lines Cairn logged. */
    public static String recentLog(int n) {
        synchronized (recent) {
            java.util.List<String> all = new java.util.ArrayList<>(recent);
            return String.join("\n", all.subList(Math.max(0, all.size() - Math.max(1, n)), all.size()));
        }
    }

    public static AssetRegistry assets() { return assets; }
    public static SwapService swaps() { return swaps; }
    public static ViewMode mode() { return rig.mode(); }

    /** Switch camera mode from code or Lua. */
    public static void setMode(ViewMode m) {
        // Third person is removed; requests for it get 3D iso.
        if (m == ViewMode.THIRD) m = ViewMode.ISO;
        if (m == ViewMode.OVERVIEW) m = ViewMode.ISO;   // overview removed from the cycle
        if (m != ViewMode.OFF) m = ViewMode.ISO;         // isometric 3D only: every other view is gone
        if (RenderStatus.isDisabled() || m == rig.mode()) return;
        rig.setMode(m);
        switch (m) {
            case ISO -> { isoPref = true; overviewPref = false; }
            default -> { }
        }
        if (m != ViewMode.OFF) CairnSettings.set("lastView", m.name());
        else { PhotoMode.stop(); releaseGpuSoon(); }
        log("view: " + m);
    }

    /**
     * The 3D view went off: once its blend back to the game's view is over, give the video memory
     * of Cairn's frame buffers and shadow map back to the game (made again when 3D comes back).
     */
    private static void releaseGpuSoon() {
        final java.util.List<CairnRenderer> rs = allRenderers();
        if (rs.isEmpty()) return;
        Thread t = new Thread(() -> {
            try { Thread.sleep(3000); } catch (InterruptedException ignored) { return; }
            if (rig.mode() != ViewMode.OFF || RenderStatus.isDisabled()) return;
            try {
                zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(() -> {
                    if (rig.mode() == ViewMode.OFF) for (CairnRenderer r : rs) r.releaseGpu();
                });
                dropWorlds = true;   // the main thread drops the 3D worlds (system memory) too
            } catch (Throwable e) {
                log("could not queue the video memory release: " + e);
            }
        }, "Cairn-release");
        t.setDaemon(true);
        t.start();
    }

    /**
     * The game went back to the main menu (Lua, OnMainMenuEnter). The 3D view may still be "on",
     * so the usual release never ran: every scanner held the old map (IsoCell, rooms, buildings)
     * and the renderers its 3D world, all through the next save's loading. Let go of all of it.
     */
    public static void leftGame() {
        if (scanner != null) scanner.forgetWorld();
        for (int i = 0; i < MAX_PLAYERS; i++) {
            if (scanners[i] != null) scanners[i].forgetWorld();
            frameNanos[i] = 0;
            IsoTurn.forget(i);
        }
        lastPose = null;
        pendingEnd = null;
        final java.util.List<CairnRenderer> rs = allRenderers();
        if (!rs.isEmpty()) {
            try {
                zombie.core.opengl.RenderThread.queueInvokeOnRenderContext(() -> { for (CairnRenderer r : rs) r.releaseGpu(); });
            } catch (Throwable e) {
                log("could not queue the video memory release: " + e);
            }
        }
        log("back to the main menu: the old world's 3D data is released");
    }

    /** Set when 3D has been off for a moment: the main thread lets go of the 3D worlds. */
    private static volatile boolean dropWorlds;

    /** Main thread: 3D is off, so give the memory of every player's 3D world back to the game. */
    private static void dropWorldsIfOff() {
        if (!dropWorlds) return;
        dropWorlds = false;
        if (rig.mode() != ViewMode.OFF) return;
        for (int i = 0; i < MAX_PLAYERS; i++) {
            if (scanners[i] != null) scanners[i].reset();
            frameNanos[i] = 0;
        }
        snapshotPool.clear();
        log("3D view off: the 3D world's memory is released (it is rebuilt when 3D comes back)");
    }

    /** The Experimental tab's screen effects, their switches and what they react to. */
    private static void extraFx(FrameSnapshot s, Object who) {
        String[] names = cairn.render.ExtraFx.NAMES;
        int mask = 0;
        for (int i = 0; i < names.length; i++) if (CairnSettings.flag(names[i], false)) mask |= 1 << i;
        s.fxMask = mask;
        s.fxHealth = 1f;
        s.fxDanger = 0f;
        if (mask == 0 || !(who instanceof zombie.characters.IsoGameCharacter ch)) return;
        try {
            if ((mask & (1 << 18)) != 0) s.fxHealth = Math.max(0f, Math.min(1f, ch.getBodyDamage().getOverallBodyHealth() / 100f));
        } catch (Throwable ignored) { }
        try {
            if ((mask & (1 << 19)) != 0) {
                float best = 0f;
                java.util.List<?> zs = ch.getCell().getZombieList();
                for (int i = 0, n = zs.size(); i < n; i++) {
                    zombie.characters.IsoZombie z = (zombie.characters.IsoZombie) zs.get(i);
                    if (z.isDead() || (int) z.getZ() != (int) ch.getZ()) continue;
                    float dx = z.getX() - ch.getX(), dy = z.getY() - ch.getY();
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d < 8f) best = Math.max(best, 1f - d / 8f);
                }
                s.fxDanger = best;
            }
        } catch (Throwable ignored) { }
    }

    /** Experimental views need their switch (Experimental tab); iso and off are always allowed. */
    private static boolean viewAllowed(ViewMode m) {
        return switch (m) {
            case OFF, ISO -> true;
            default -> false;                            // isometric 3D only
        };
    }

    /** F7: the next view (experimental views join it when switched on). */
    public static void cycle() {
        setMode(rig.mode() == ViewMode.OFF ? ViewMode.ISO : ViewMode.OFF);   // F7: 3D iso <-> off
    }

    /** Photo mode on or off (only in a 3D view; turning it on in the normal view enters 3D iso first). */
    public static void togglePhoto() {
        if (PhotoMode.active()) { PhotoMode.stop(); return; }
        if (true) return;                                // photo mode removed (isometric 3D only)
        if (rig.mode() == ViewMode.OFF || lastPose == null) {
            log("photo mode works in the 3D views: press F7 first");
            return;
        }
        PhotoMode.toggle(lastPose);
    }

    /** 3D on/off. On returns to the last 3D view used. */
    public static void toggle() {
        if (rig.mode() != ViewMode.OFF) { setMode(ViewMode.OFF); return; }
        ViewMode last = ViewMode.ISO;
        try { last = ViewMode.valueOf(CairnSettings.get("lastView", "ISO")); } catch (IllegalArgumentException ignored) { }
        setMode(last == ViewMode.OFF ? ViewMode.ISO : last);
    }

    /** PZ3D-style camera mode: 0 = off, 1 = first person, 2 = another 3D view. */
    public static int cameraMode() {
        return rig.mode() == ViewMode.OFF ? 0 : rig.mode() == ViewMode.FIRST ? 1 : 2;
    }

    /** PZ3D-style: 1 = first person (3D iso with its experiment off), 2 = 3D iso. */
    public static void setCameraMode(int n) {
        if (n == 1) setMode(ViewMode.FIRST);
        else if (n == 2) setMode(ViewMode.ISO);
        else if (n == 0) setMode(ViewMode.OFF);
    }

    /** 3D iso only now (overview removed): a no-op that keeps iso. */
    public static void togglePerspective() {
        setMode(ViewMode.ISO);
    }

    public static boolean isoPreferred() { return isoPref; }

    public static boolean overviewPreferred() { return overviewPref; }

    /** PZ3D "iso3d" garden setting: iso preferred for camera mode 2. */
    public static void setIsoPreferred(boolean on) {
        isoPref = on; overviewPref = false;
        if (on && rig.mode() == ViewMode.OFF) setMode(ViewMode.ISO);
    }

    /** PZ3D "overview3d" garden setting: overview is gone, so this now just keeps iso. */
    public static void setOverviewPreferred(boolean on) {
        overviewPref = false; isoPref = on;
        if (on && rig.mode() == ViewMode.OFF) setMode(ViewMode.ISO);
    }

    /** The player this frame follows (player 1), or null. */
    private static IsoPlayer player() {
        return IsoPlayer.players[0];
    }

    public static boolean inVehicle() {
        IsoPlayer p = player();
        return p != null && p.getVehicle() != null;
    }

    public static boolean dead() {
        IsoPlayer p = player();
        return p == null || p.isDead();
    }

    /**
     * Name picker: what is under the screen point (pixels; negative = screen centre) in the
     * current 3D view, as "kind|label|x|y|level", or "" for nothing.
     */
    /**
     * The ground point (game x, y) under a screen pixel in the current 3D view, on the plane of
     * level {@code z}; null when the view has no pose yet or the ray misses the plane.
     */
    static float[] groundUnder(float mx, float my, float z) {
        CameraState c = lastPose;
        if (c == null) return null;
        // player 1's part of the screen (all of it, or half in split screen)
        float w = Math.max(1, IsoCamera.getScreenWidth(0)), h = Math.max(1, IsoCamera.getScreenHeight(0));
        mx -= IsoCamera.getScreenLeft(0);
        my -= IsoCamera.getScreenTop(0);
        float aspect = w / Math.max(1f, h);
        org.joml.Matrix4f proj = new org.joml.Matrix4f(), view = new org.joml.Matrix4f();
        if (c.ortho()) {
            float hh = c.orthoHalfHeight();
            proj.setOrtho(-hh * aspect, hh * aspect, -hh, hh, c.near(), c.far());
        } else {
            proj.setPerspective((float) Math.toRadians(c.fovYDeg()), aspect, c.near(), c.far());
        }
        view.setLookAt(c.eyeX(), c.eyeY(), c.eyeZ(), c.targetX(), c.targetY(), c.targetZ(), 0f, 1f, 0f);
        org.joml.Matrix4f inv = proj.mul(view).invert();
        float nx = 2f * mx / w - 1f, ny = 1f - 2f * my / h;
        org.joml.Vector4f a = inv.transform(new org.joml.Vector4f(nx, ny, -1f, 1f));
        org.joml.Vector4f b = inv.transform(new org.joml.Vector4f(nx, ny, 1f, 1f));
        a.div(a.w); b.div(b.w);
        float planeY = z * cairn.view.CameraRig.LEVEL_HEIGHT;
        float dy = b.y - a.y;
        if (Math.abs(dy) < 1e-6f) return null;
        float t = (planeY - a.y) / dy;
        if (t < 0f || t > 1f) return null;
        return new float[]{a.x + (b.x - a.x) * t, a.z + (b.z - a.z) * t};
    }

    public static String identify(float mx, float my) {
        CameraState c = lastPose;
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (c == null || cell == null || rig.mode() == ViewMode.OFF) return "";
        float w = Math.max(1, IsoCamera.getScreenWidth(0)), h = Math.max(1, IsoCamera.getScreenHeight(0));
        if (mx >= 0) mx -= IsoCamera.getScreenLeft(0);
        if (my >= 0) my -= IsoCamera.getScreenTop(0);
        float aspect = w / Math.max(1f, h);
        org.joml.Matrix4f proj = new org.joml.Matrix4f(), view = new org.joml.Matrix4f();
        if (c.ortho()) {
            float hh = c.orthoHalfHeight();
            proj.setOrtho(-hh * aspect, hh * aspect, -hh, hh, c.near(), c.far());
        } else {
            proj.setPerspective((float) Math.toRadians(c.fovYDeg()), aspect, c.near(), c.far());
        }
        view.setLookAt(c.eyeX(), c.eyeY(), c.eyeZ(), c.targetX(), c.targetY(), c.targetZ(), 0f, 1f, 0f);
        org.joml.Matrix4f inv = proj.mul(view).invert();
        float nx = mx < 0 ? 0f : 2f * mx / w - 1f, ny = my < 0 ? 0f : 1f - 2f * my / h;
        org.joml.Vector4f a = inv.transform(new org.joml.Vector4f(nx, ny, -1f, 1f));
        org.joml.Vector4f b = inv.transform(new org.joml.Vector4f(nx, ny, 1f, 1f));
        a.div(a.w); b.div(b.w);
        float dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
        // The iso camera sits 80 units from the player: start the ray 45 units in, which still
        // leaves several floors above the player in front of it.
        float start = 0f;
        if (c.ortho()) start = 45f / (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        String hit = scanner.pick(cell, a.x + dx * start, a.y + dy * start, a.z + dz * start, dx, dy, dz, 120f);
        return hit == null ? "" : hit;
    }

    // ------------------------------------------------------------------ patch entry points

    /** ZombieBuddy patch: after IsoWorld.render() on the main thread. */
    public static void afterWorldRender() {
        if (RenderStatus.isDisabled()) return;
        if (IsoCamera.frameState.playerIndex == 0 && worldT0 != 0) {
            // the game's own world drawing this frame (Cairn's own time taken out), for the profiler card
            FrameStats.gameWorld((System.nanoTime() - worldT0 - cairnNs) / 1e6f);
            worldT0 = 0;
        }
        try {
            installHooks();
            // The world renders once per local player in split-screen; read the key only once per frame.
            if (IsoCamera.frameState.playerIndex == 0) {
                f7();
                if (!viewAllowed(rig.mode())) setMode(ViewMode.ISO);   // its experiment was switched off
                GameSavers.frame();
                // F8: next shader pack (off -> each pack -> off); the HUD shows its name (CairnHud.lua)
                if (GameKeyboard.isKeyPressed(ARF_KEY) && !GameKeyboard.isKeyDown(Keyboard.KEY_LCONTROL) && !GameKeyboard.isKeyDown(Keyboard.KEY_RCONTROL)) {
                    shaderToast = cairn.render.ext.ArfLink.cycle();
                    shaderToasts++;
                    log("shader pack: " + shaderToast);
                }
            }
            if (IsoCamera.frameState.playerIndex == 0) {
                firstPerson = FirstPersonControls.update(RenderStatus.isDisabled() ? ViewMode.OFF : rig.mode(), IsoPlayer.players[0]);
            }
            int pi = slot(IsoCamera.frameState.playerIndex);
            if (pi == 0) { releaseAbsentPlayers(); dropWorldsIfOff(); }
            FrameSnapshot open = pendingEnd;
            pendingEnd = null;
            if (open != null) {
                // the frame opened before the game drew the world: close it now
                SpriteRenderer.instance.drawGeneric(CairnDrawer.obtain(rendererFor(open.playerIndex), open, CairnDrawer.Phase.END));
            } else if (rigFor(pi).active()) {
                FrameSnapshot s = captureAndQueue(false);   // first frame after switching on
                if (s != null) SpriteRenderer.instance.drawGeneric(CairnDrawer.obtain(rendererFor(s.playerIndex), s, CairnDrawer.Phase.FULL));
            } else {
                frameNanos[pi] = 0;
            }
            consecutiveErrors = 0;
        } catch (Throwable t) {
            if (++consecutiveErrors >= 3) disable("main thread", t);
            else { log("frame skipped: " + t); }
        }
    }

    /** The frame opened in {@link #beforeWorldRender}, waiting for its END phase. */
    private static FrameSnapshot pendingEnd;

    /**
     * ZombieBuddy patch: before IsoWorld.render() on the main thread. Opens Cairn's frame (BEGIN
     * phase) so that the game's own 3D models, queued by the world drawing that follows, are drawn
     * into Cairn's view; afterWorldRender closes it.
     */
    /** The game's hidden 2D world is skipped this frame (read by the patches; main thread). */
    private static volatile boolean skip2d;
    private static long worldT0, cairnNs;

    public static boolean skip2d() { return skip2d; }

    /** After skipping, the game's own view needs its cached floors back: every loaded chunk is redrawn once. */
    private static void redrawGame2d() {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (cell == null) return;
        for (int p = 0; p < 4; p++) {
            try {
                zombie.iso.IsoChunkMap cm = cell.getChunkMap(p);
                zombie.iso.IsoChunk[] cs = cm == null ? null : cm.getChunks();
                if (cs == null) continue;
                for (zombie.iso.IsoChunk c : cs) {
                    if (c == null) continue;
                    zombie.iso.fboRenderChunk.FBORenderLevels l = c.getRenderLevels(p);
                    if (l != null) l.invalidateAll(zombie.iso.fboRenderChunk.FBORenderChunk.DIRTY_REDRAW);
                }
            } catch (Throwable t) {
                if (p == 0) log("2D redraw: " + t);
            }
        }
    }

    public static void beforeWorldRender() {
        if (RenderStatus.isDisabled()) { if (skip2d) { skip2d = false; redrawGame2d(); } return; }
        try {
            if (IsoCamera.frameState.playerIndex == 0) {
                worldT0 = System.nanoTime();
                cairnNs = 0;
                boolean want = rigFor(0).active() && CairnSettings.flag("skip2d", false);
                if (skip2d && !want) redrawGame2d();
                skip2d = want;
            }
            if (!rigFor(IsoCamera.frameState.playerIndex).active()) {
                // 3D off: still time the game's own frames, so vanilla and 3D can be compared
                if (IsoCamera.frameState.playerIndex == 0) FrameStats.frame(System.nanoTime(), "vanilla");
                return;
            }
            if (pendingEnd != null) {
                // the previous frame never closed (the game's drawing threw): close it first
                SpriteRenderer.instance.drawGeneric(CairnDrawer.obtain(rendererFor(pendingEnd.playerIndex), pendingEnd, CairnDrawer.Phase.END));
                pendingEnd = null;
            }
            long cpu0 = System.nanoTime();
            FrameSnapshot s = captureAndQueue(true);
            if (IsoCamera.frameState.playerIndex == 0) { cairnNs = System.nanoTime() - cpu0; FrameStats.cairnCpu(cairnNs); }
            if (s == null) return;
            SpriteRenderer.instance.drawGeneric(CairnDrawer.obtain(rendererFor(s.playerIndex), s, CairnDrawer.Phase.BEGIN));
            pendingEnd = s;
            if (s.gameModels && CairnSettings.flag("items3d", true)) groundItems(s);
        } catch (Throwable t) {
            if (++consecutiveErrors >= 3) disable("main thread", t);
            else log("frame skipped: " + t);
        }
    }

    /**
     * Items lying on the ground, as the game's own 3D item models. With chunk caching the game
     * paints them into its cached ground textures, which Cairn doesn't use, so they are queued
     * again here for every item near the player; Cairn's model bridge places them in 3D.
     */
    private static void groundItems(FrameSnapshot s) {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        IsoPlayer p = IsoPlayer.players[s.playerIndex];
        if (cell == null || p == null) return;
        int px = (int) Math.floor(p.getX()), py = (int) Math.floor(p.getY()), pz = (int) Math.floor(p.getZ());
        int r = Math.min(14, radius), budget = 160;
        for (int z = pz - 1; z <= pz + 1; z++) {
            for (int y = py - r; y <= py + r; y++) {
                for (int x = px - r; x <= px + r; x++) {
                    IsoGridSquare sq = cell.getGridSquare(x, y, z);
                    if (sq == null) continue;
                    java.util.ArrayList<zombie.iso.objects.IsoWorldInventoryObject> items = sq.getWorldObjects();
                    if (items == null || items.isEmpty()) continue;
                    for (int i = 0; i < items.size() && budget > 0; i++) {
                        zombie.iso.objects.IsoWorldInventoryObject wo = items.get(i);
                        if (wo == null || wo.getItem() == null) continue;
                        budget--;
                        float rot = wo.getItem().getWorldZRotation();
                        try {
                            zombie.core.skinnedmodel.model.WorldItemModelDrawer.renderMain(wo.getItem(), sq, sq,
                                    wo.getWorldPosX(), wo.getWorldPosY(), wo.getWorldPosZ(), 0f, rot < 0 ? 0f : rot, false);
                        } catch (Throwable t) {
                            // an item that can't be drawn this way stays out of the 3D view
                        }
                    }
                }
            }
        }
    }

    /** ZombieBuddy patch: leaving the in-game state (back to main menu). */
    public static void onWorldExit() {
        try {
            PhotoMode.forget();
            DoorSwings.reset();
            forgetPan();
            rig.setMode(ViewMode.OFF);
            lastPose = null;
            FirstPersonControls.reset();
            pendingEnd = null;
            for (int i = 0; i < MAX_PLAYERS; i++) {
                if (scanners[i] != null) scanners[i].reset();
                if (guestRigs[i] != null) guestRigs[i].setMode(ViewMode.OFF);
                frameNanos[i] = 0;
            }
            for (CairnRenderer r : allRenderers()) r.requestWorldReset();
        } catch (Throwable t) {
            log("world exit cleanup failed: " + t);
        }
    }

    public static void disable(String where, Throwable t) { RenderStatus.disable(where, t); }

    public static boolean isDisabled() { return RenderStatus.isDisabled(); }

    /** Point the renderer's GL state guard at the game's state-cache reset (same as the game's own 3D drawing). */
    private static void installHooks() {
        if (hooksInstalled) return;
        hooksInstalled = true;
        log("world render hook active. Press F7 to switch to the 3D view.");
        rig.setOccluder(CairnHost::clearFraction);
        CairnRenderer.beforeFrame = FirstPersonControls::renderThread;
        GlStateGuard.afterRestore = () -> {
            GLStateRenderThread.restore();
            Texture.lastTextureID = -1;
            SpriteRenderer.ringBuffer.restoreBoundTextures = true;
            SpriteRenderer.ringBuffer.restoreVbos = true;
        };
    }

    public static void releaseSnapshot(FrameSnapshot s) {
        s.clear();
        snapshotPool.add(s);
    }

    // ------------------------------------------------------------------ capture

    /** Captures this frame's snapshot (main thread); the caller queues the drawer phases. */
    private static FrameSnapshot captureAndQueue(boolean withGameModels) {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (cell == null) return null;
        int pi = slot(IsoCamera.frameState.playerIndex);
        CameraRig rig = rigFor(pi);
        WorldScanner scanner = scannerFor(pi);
        IsoGameCharacter who = IsoCamera.frameState.camCharacter;
        if (who == null) who = IsoPlayer.players[pi];
        if (who == null) return null;

        ensureAssets();

        long now = System.nanoTime();
        float dt = frameNanos[pi] == 0 ? 0.016f : Math.min(0.1f, (now - frameNanos[pi]) / 1e9f);
        frameNanos[pi] = now;
        if (pi == 0) FrameStats.frame(now, "3d");
        if (pi == 0) HillsLook.update(who.getX(), who.getY());
        // experimental hills: the camera stands on the drawn hill (ground floor only)
        float hillZ = who.getZ() + (who.getZ() < 0.5f ? HillsLook.cached(who.getX(), who.getY()) / CameraRig.LEVEL_HEIGHT : 0f);
        lastDrawn[pi] = System.currentTimeMillis();
        released[pi] = false;

        FrameSnapshot s = snapshotPool.poll();
        if (s == null) s = new FrameSnapshot();
        s.playerIndex = pi;

        // Camera: blend from the previous mode's pose to the current one.
        float fx = who.getForwardDirectionX(), fy = who.getForwardDirectionY();
        float flen = (float) Math.sqrt(fx * fx + fy * fy);
        if (flen < 1e-4f) { fx = 0; fy = 1; } else { fx /= flen; fy /= flen; }
        Core core = Core.getInstance();
        float zoom = core.getZoom(pi);
        float tilePx = 64f * Math.max(1, Core.tileScale);
        // this player's part of the screen (all of it, or half in split screen)
        int viewH = IsoCamera.getScreenHeight(pi);
        if (viewH <= 0) viewH = core.getScreenHeight();
        float orthoHalf = viewH * 0.5f * zoom * (float) Math.sqrt(2) / tilePx;
        ViewMode target = rig.mode() == ViewMode.OFF ? ViewMode.ISO : rig.mode();
        float blend = rig.blend();
        if (pi == 0) try { rig.setFov(atomics.arf.ArfFov.degrees()); } catch (Throwable ignored) { }
        if (CairnRenderer.takeWorldLost()) {
            for (WorldScanner w : scanners) if (w != null) w.invalidate();
        }
        if (CairnRenderer.takeMemoryTrouble()) {
            int was = CairnSettings.viewRadius();
            CairnSettings.radiusCap = Math.max(12, was - 6);
            log("the 3D world didn't fit in memory at radius " + was + ": using " + CairnSettings.radiusCap
                    + " for this session (close other programs or lower \"3D world radius\" in the Cairn menu)");
            try {
                if (who instanceof IsoPlayer pl) pl.setHaloNote("Cairn: low memory - 3D world radius lowered to " + CairnSettings.radiusCap, 255, 200, 120, 400);
            } catch (Throwable ignored) { }
        }
        radius = CairnSettings.viewRadius();
        // isometric 3D only: build just what the iso camera can see at this zoom (plus a margin),
        // never the whole view radius. Rounded up to steps of 16 so zooming doesn't rebuild every frame.
        if (CairnSettings.flag("isoFitRadius", true)) {
            float aspect = Math.max(1f, core.getScreenWidth() / (float) Math.max(1, viewH));
            float halfW = orthoHalf * aspect;
            // the view is turned 45 degrees and tilted: ground reaches about 1.5x further than the half height
            float need = (float) Math.sqrt(halfW * halfW + (orthoHalf * 1.5f) * (orthoHalf * 1.5f)) + 10f;
            int fit = Math.max(32, (int) Math.ceil(need / 16f) * 16);
            radius = Math.min(radius, fit);
        }
        rig.setIsoYaw(IsoTurn.update(pi, target, dt));
        CameraState to = rig.pose(target, who.getX(), who.getY(), hillZ, fx, fy, orthoHalf, radius, dt);
        boolean mouse = pi == 0 && firstPerson && who == IsoPlayer.players[0];
        boolean look = mouse && target == ViewMode.FIRST;
        boolean orbit = mouse && target == ViewMode.THIRD && FirstPersonControls.thirdActive();
        if (look) to = FirstPersonControls.pose((IsoPlayer) who, radius, rig.fovFirst());
        if (orbit) {
            to = FirstPersonControls.thirdPose(rig.fovFirst(), radius);
            FirstPersonControls.captureOrbit(rig.fovFirst(), radius, s.orbit);
        }
        s.mouseLook = look;
        s.farLive = CairnSettings.flag("farLive", true);
        s.orbitLook = orbit;
        s.arfInIso = CairnSettings.flag("arfIso", true);
        s.isoPixelSnap = CairnSettings.flag("isoPixelSnap", true);
        // shader packs and the distant LOD world keep one state for the whole screen: player 1 only
        s.extras = pi == 0;
        s.smoothTextures = CairnSettings.flag("smoothMips", false);
        // unless "crosshairPlain": the Lua overlay (CairnCrosshair.lua) draws the Blender crosshair instead of this plain cross
        s.crosshair = (look || orbit) && FirstPersonControls.captured() && CairnSettings.flag("crosshair", true)
                && CairnSettings.flag("crosshairPlain", false);
        s.compass = CairnSettings.flag("compass", true);
        s.compassCorner = "left".equals(CairnSettings.get("compassCorner", "right")) ? 1 : 0;
        s.compassScale = CairnSettings.number("compassSize", 1f, 0.5f, 2f);
        Outlines3D.capture(s, pi);
        extraFx(s, who);
        boolean photo = pi == 0 && PhotoMode.active();
        if (photo) {
            PhotoMode.update();
            photo = PhotoMode.active();
        }
        if (photo) {
            to = PhotoMode.pose(radius * 2f + 30f);
            blend = 1f;
            s.mouseLook = s.orbitLook = false;
            s.crosshair = false;
        }
        s.photo = photo;
        CameraState from = to;
        if (blend < 1f) {
            // blend from where the camera really was: the mouse cameras when they were in use
            ViewMode prev = rig.previous();
            if (mouse && prev == ViewMode.THIRD && FirstPersonControls.hadThird()) from = FirstPersonControls.thirdPose(rig.fovFirst(), radius);
            else from = rig.pose(prev, who.getX(), who.getY(), hillZ, fx, fy, orthoHalf, radius, 0f);
        }
        s.camFrom = from;
        s.camTo = to;
        s.camBlend = blend;
        if (pi == 0 && !photo) lastPose = to;

        boolean upperFloors = !target.fromAbove();
        // foliage cards (AtomicHD's bushes and grass, texture packs) in every 3D view unless switched off for iso
        boolean cards = target.perspective() || CairnSettings.flag("cardsIso", true);
        boolean vanilla = vanillaLook(target, photo);
        scanner.vanilla(vanilla);
        if (vanilla) cards = false;
        photoWorld(scanner, photo, who, radius);
        long buildStart = System.nanoTime();
        s.statics = scanner.statics(cell, who, pi, radius, upperFloors, cards, assets);
        if (pi == 0) WorldScanner.addBuildTime(System.nanoTime() - buildStart);
        // perspective views: leave out the insides of buildings nobody can see into (RoomCulling)
        try {
            s.hiddenGroups = photo ? null : RoomCulling.hidden(s.statics, to, blend, who.getX(), who.getY());
            if (pi == 0 && RoomCulling.lastGroups > 0 && (++roomReport % 600) == 0)
                log("rooms left out " + RoomCulling.lastHidden + " of " + RoomCulling.lastGroups);
        } catch (RuntimeException e) {
            s.hiddenGroups = null;
        }
        scanner.actors(cell, who, pi, radius, s);
        if (target != ViewMode.FIRST || blend < 0.5f) s.actors.self = -1; // only hide our body in first person

        sunAndSky(s);

        worldState(s, who, false);   // overview removed: no perspective view needs its own world state
        weather(s, who, pi, photo);
        s.lightCones = CairnSettings.flag("lightCones", true);
        if (scanner.centered()) Lights.capture(cell, scanner.centerX() + 0.5f, scanner.centerY() + 0.5f, radius, s);
        else Lights.capture(cell, who.getX(), who.getY(), radius, s);
        s.viewRadius = radius;
        // the iso view has no horizon to hide: fog only right at the 3D world's edge, so a turned view
        // doesn't wash the near buildings at the screen's edge into pale ghosts
        boolean isoView = target == ViewMode.ISO && !photo;
        s.fogStart = radius * (isoView ? 0.85f : 0.55f);
        s.fogEnd = radius * (isoView ? 1.0f : 0.98f);
        skybox(s);

        s.gameModels = withGameModels && CairnSettings.flag("gameModels", true);
        quality(s);
        s.vanilla = vanilla;
        if (vanilla) {
            // the game's own look: nothing Cairn adds on top of the sprites and the game's light
            // iso sun shadows (Graphics > "Sun shadows in iso"): one shadow map fitted to the iso view, redrawn
            // only when the sun moves or the world rebuilds (CairnRenderer.sunShadows)
            if (CairnSettings.flag("isoShadows", false)) {
                s.shadowSize = Math.max(s.shadowSize, 2048);
                s.shadowRange = Math.max(16f, Math.min(s.shadowRange > 0 ? s.shadowRange : 34f, radius + 2f));
                s.shadowSoftness = Math.max(s.shadowSoftness, 1.6f);
            } else s.shadowSize = 0;
            s.aoLevel = 0;
            // a Look picked in the menu (Look tab) goes on top of the game's own picture; "game" = nothing added
            s.grading = !"game".equalsIgnoreCase(CairnSettings.get("isoLook", "game"));
            s.lampLimit = 0;
            s.lightCones = false;
            s.surfaceDetail = false;
            // a soft patch under cars, people and zombies (as the game draws one), plus a short cast one in sunshine:
            // one small quad each, so it stays on unless turned off ("isoBlobs")
            s.contactShadows = CairnSettings.flag("isoBlobs", true);
            // a shader pack you turned on (F8) still runs on top of the game's look
            // see-through art (wire mesh, glass) blends as in the game: its alpha becomes coverage
            // multisampling smooths see-through art (wire mesh, glass); it costs a lot at full resolution,
            // so it's a setting ("isoMsaa", 0 = as the quality mode sets it)
            s.msaa = Math.max(s.msaa, (int) CairnSettings.number("isoMsaa", 0f, 0f, 8f));
            s.alphaToCoverage = s.msaa > 0;
        }
        lodTrees();
        s.hideSelf = (target == ViewMode.FIRST && blend >= 0.5f) || (orbit && blend >= 1f && FirstPersonControls.thirdTooClose());
        s.selfX = who.getX();
        s.selfY = who.getY();
        s.selfZ = who.getZ();

        rendererFor(pi);
        return s;
    }

    /**
     * The game's own look in this view? Setting "vanillaLook": "off", "iso" (the 3D iso view, any
     * turn), "photo" (iso and photo mode; the default) or "all" (every view).
     */
    static boolean vanillaLook(ViewMode target, boolean photo) {
        if (true) return true;                           // the game's own look, always (vanilla-look iso mod)
        String v = CairnSettings.get("vanillaLook", "photo");
        return switch (v) {
            case "off" -> false;
            case "iso" -> target == ViewMode.ISO && !photo;
            case "all" -> true;
            default -> target == ViewMode.ISO || photo;
        };
    }

    private static long lodTreesChecked;

    /** Distant trees use the game's tree pictures for the season (texture packs may replace them). */
    private static void lodTrees() {
        long now = System.currentTimeMillis();
        if (now - lodTreesChecked < 3000) return;
        lodTreesChecked = now;
        String season = "summer";
        try {
            int month = zombie.GameTime.getInstance().getMonth();   // 0 = January
            if (month >= 8 && month <= 10) season = "autumn";
            else if (month == 11 || month <= 1) season = "winter";
        } catch (Throwable ignored) { }
        java.nio.file.Path p = ModFiles.find("media/cairn/lod/trees_" + season + ".png");
        try { atomics.dh.DHRenderer.treeAtlasPath = p == null ? null : p.toString(); } catch (Throwable ignored) { }
    }

    /**
     * Graphics quality: the preset (Low / Medium / High / Ultra) sets the levels, and each effect
     * has its own switch on top.
     */
    private static void quality(FrameSnapshot s) {
        int q = switch (CairnSettings.get("gfxQuality", "high")) {
            case "low" -> 0;
            case "medium" -> 1;
            case "ultra" -> 3;
            default -> 2;
        };
        q = AutoQuality.apply(q);
        s.temporalUpscale = CairnSettings.flag("temporalUpscale", false);
        s.dlssMode = s.photo || !"ready".equals(DlssFiles.state()) ? 1 : Math.round(CairnSettings.number("dlssMode", 1f, 1f, 5f));
        s.renderScale = s.photo ? 1f : AutoQuality.scale(CairnSettings.number("renderScalePct", 100f, 50f, 100f) / 100f);
        boolean shadows = CairnSettings.flag("shadows", true);
        s.shadowSize = shadows ? new int[]{0, 1024, 2048, 4096}[q] : 0;
        s.shadowTaps = new int[]{4, 8, 12, 16}[q];
        s.shadowRange = new float[]{20f, 26f, 34f, 44f}[q];
        s.shadowSoftness = new float[]{1.2f, 1.4f, 1.6f, 2.0f}[q];
        s.contactShadows = shadows;
        s.aoLevel = CairnSettings.flag("ambientOcclusion", true) ? new int[]{0, 1, 1, 2}[q] : 0;
        s.msaa = CairnSettings.flag("antiAliasing", true) ? new int[]{2, 4, 4, 8}[q] : 0;
        s.alphaToCoverage = s.msaa > 0;
        s.anisotropy = new float[]{2f, 4f, 8f, 16f}[q];
        s.grading = CairnSettings.flag("cinematicColor", true);
        s.lampLimit = CairnSettings.flag("nightLights", true) ? new int[]{8, 16, 24, 32}[q] : 0;
        s.surfaceDetail = CairnSettings.flag("surfaceDetail", true) && q >= 1;
        s.temporalAA = false;   // temporal smoothing was removed (1.19)
        s.footprintFilter = CairnSettings.flag("textureFilter", true);
        s.frustumCulling = CairnSettings.flag("chunkCulling", true);
        s.occlusionCulling = CairnSettings.flag("xOcclusion", false);
        s.fastDraw = CairnSettings.flag("fastDraw", true);
        cairn.render.gl.TextureCompression.enabled = CairnSettings.flag("compressTextures", false);
        try {
            atomics.dh.DHConfig.cellCache = (int) CairnSettings.number("lodCellCache", 48, 16, 256);
            atomics.dh.DHConfig.setExperiments(CairnSettings.flag("xLodWindows", false), CairnSettings.flag("xLodWater", false),
                    CairnSettings.flag("xLodGround", false), CairnSettings.flag("xLodTrees", false),
                    CairnSettings.flag("xLodTex", false), CairnSettings.flag("xLodRoofs", false), CairnSettings.flag("xLodRoads", false));
        } catch (Throwable ignored) { }
        s.particleBudget = (int) CairnSettings.number("rainParticles", new float[]{1500f, 3000f, 5000f, 8000f}[q], 0f, 8000f);
    }

    private static void sunAndSky(FrameSnapshot s) {
        float hour = GameTime.getInstance().getTimeOfDay();
        double a = (hour - 6.0) / 12.0 * Math.PI;             // 0 at 6:00 (east), PI at 18:00 (west)
        float elev = (float) Math.sin(a);
        float day = smoothstep(-0.12f, 0.3f, elev);
        float dx = (float) Math.cos(a), dy = Math.max(elev, 0.08f), dz = 0.35f;
        // "Long low sun" (option isoLowSun): the sun never climbs high, so shadows stay long all day
        if (CairnSettings.flag("isoLowSun", false) && elev > 0f) dy = Math.min(dy, 0.38f);
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        s.sunDir[0] = dx / len; s.sunDir[1] = dy / len; s.sunDir[2] = dz / len;
        s.daylight = day;
        s.sky[0] = lerp(0.006f, 0.32f, day);
        s.sky[1] = lerp(0.008f, 0.46f, day);
        s.sky[2] = lerp(0.016f, 0.72f, day);
    }

    /** AtomicHD skybox for the weather and hour (perspective views only). */
    private static void skybox(FrameSnapshot s) {
        s.skybox = null;
        if (!s.camTo.ortho()) {
            boolean thunder = false;
            float clouds = 0f;
            try {
                zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
                thunder = cm.getIsThunderStorming();
                clouds = cm.getCloudIntensity();
            } catch (Throwable ignored) { }
            String name = Skies.pick(s.hour, clouds, s.rain, s.snow, s.fogAmount, thunder);
            if (name != null) {
                java.nio.file.Path p = ModFiles.find("media/cairn/sky/skybox_" + name + ".png");
                if (p != null) s.skybox = p.toString();
            }
        }
        // Night darkens the sky; the dawn/dusk boxes already carry their own light.
        s.skyBrightness = 0.1f + 0.9f * s.daylight;
    }

    /** Weather, time and character state for ARF (rain, wetness, body effects, seasons). */
    private static void worldState(FrameSnapshot s, IsoGameCharacter who, boolean third) {
        s.thirdPerson = third;
        try {
            GameTime gt = GameTime.getInstance();
            s.hour = gt.getTimeOfDay();
            s.day = gt.getNightsSurvived();
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            float precip = cm.getPrecipitationIntensity();
            boolean snowing = cm.getPrecipitationIsSnow();
            s.rain = snowing ? 0f : precip;
            s.snow = snowing ? precip : 0f;
            s.fogAmount = cm.getFogIntensity();
            s.cloudCover = cm.getCloudIntensity();
            s.windSpeed = cm.getWindIntensity();
            zombie.iso.IsoGridSquare sq = who.getCurrentSquare();
            s.outdoors = sq == null || sq.isOutside();
            atomics.arf.Arf.rain = s.rain;
            atomics.arf.Arf.snow = s.snow;
            atomics.arf.Arf.fog = s.fogAmount;
            atomics.arf.Arf.wind = cm.getWindIntensity();
            atomics.arf.Arf.clouds = cm.getCloudIntensity();
            atomics.arf.Arf.airTemperature = cm.getTemperature();
            atomics.arf.Arf.outdoors = s.outdoors;
            atomics.arf.Arf.inVehicle = who.getVehicle() != null;
            atomics.arf.Arf.day = s.day;
            String season = cm.getSeasonName();
            atomics.arf.Arf.season = season == null ? 0 : season.toLowerCase().contains("spring") ? 0
                    : season.toLowerCase().contains("summer") ? 1 : season.toLowerCase().contains("autumn") || season.toLowerCase().contains("fall") ? 2 : 3;
            if (who instanceof IsoPlayer p) atomics.arf.Arf.aiming = p.isAiming();
        } catch (Throwable t) {
            // Weather/character data is optional for rendering.
        }
    }

    /**
     * Photo mode: wherever the camera flies, it is as if you were there (setting "xPhotoWorld",
     * on unless switched off in the Experimental tab):
     *  - the full-detail world (every floor, interiors, roofs) is built around the point the
     *    camera looks at instead of around the character;
     *  - zombies, players, animals and cars are gathered there, and shown even where your
     *    character can't see them (the game hides what you can't see);
     *  - squares your character hasn't seen get the light they would have (daylight, a lit room)
     *    instead of the game's black;
     *  - the game's own camera is panned there too, so the game draws its real 3D characters,
     *    zombies and cars there (Cairn draws them into its picture).
     * As far as the game has the map loaded around the character (FarSight makes that bigger);
     * further out the distant LOD world takes over.
     */
    private static void photoWorld(WorldScanner scanner, boolean photo, IsoGameCharacter who, int radius) {
        if (!photo || !CairnSettings.flag("xPhotoWorld", true)) {
            scanner.center(false, 0, 0, 0);
            scanner.photoLight(false, 1f);
            unpanGameCamera();
            return;
        }
        int half = 76;
        try { half = zombie.iso.IsoChunkMap.chunkGridWidth * zombie.iso.IsoChunkMap.CHUNKS_PER_WIDTH / 2; } catch (Throwable ignored) { }
        int limit = Math.max(0, half - radius - 3);
        float px = who.getX(), py = who.getY();
        float cx = px + Math.max(-limit, Math.min(limit, PhotoMode.targetX() - px));
        float cy = py + Math.max(-limit, Math.min(limit, PhotoMode.targetZ() - py));
        int cz = Math.max(0, Math.min(8, (int) Math.floor(PhotoMode.targetY() / CameraRig.LEVEL_HEIGHT)));
        scanner.center(true, (int) Math.floor(cx), (int) Math.floor(cy), cz);
        scanner.photoLight(true, dayNow());
        panGameCamera(who, cx, cy);
        revealAround(who, cx, cy, radius);
    }

    /** How much daylight there is now, 0 (night) .. 1 (day), as the sky uses it. */
    private static float dayNow() {
        try {
            float hour = GameTime.getInstance().getTimeOfDay();
            double a = (hour - 6.0) / 12.0 * Math.PI;
            return smoothstep(-0.12f, 0.3f, (float) Math.sin(a));
        } catch (Throwable t) {
            return 1f;
        }
    }

    // The game's own camera, panned to the photo camera's spot while photo mode is on.
    private static boolean panned;
    private static float savedDefX, savedDefY;

    private static void panGameCamera(IsoGameCharacter who, float cx, float cy) {
        try {
            zombie.iso.PlayerCamera c = zombie.iso.IsoCamera.cameras[0];
            if (!panned) { savedDefX = c.deferedX; savedDefY = c.deferedY; panned = true; }
            c.deferedX = cx - who.getX();
            c.deferedY = cy - who.getY();
            // the game moves its camera in its update, which doesn't run while paused: move it now
            c.center();
            c.lastOffX = c.offX;
            c.lastOffY = c.offY;
        } catch (Throwable ignored) { }
    }

    private static void unpanGameCamera() {
        if (!panned) return;
        panned = false;
        try {
            zombie.iso.PlayerCamera c = zombie.iso.IsoCamera.cameras[0];
            c.deferedX = savedDefX;
            c.deferedY = savedDefY;
            c.center();
            c.lastOffX = c.offX;
            c.lastOffY = c.offY;
        } catch (Throwable ignored) { }
    }

    /** Leaving the game: the camera pan goes with the world. */
    static void forgetPan() { panned = false; }

    /**
     * Everyone near the photo camera is shown: the game fades out characters your character
     * can't see (and draws no model for them). While the game is paused nothing fades them back;
     * when photo mode ends the game works out again who you can see.
     */
    private static void revealAround(IsoGameCharacter who, float cx, float cy, int radius) {
        try {
            zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.getCell();
            float r2 = (radius + 2f) * (radius + 2f);
            for (zombie.iso.IsoMovingObject m : cell.getObjectList()) {
                float dx = m.getX() - cx, dy = m.getY() - cy;
                if (dx * dx + dy * dy > r2) continue;
                if (m instanceof IsoGameCharacter c) {
                    if (c.isDead() || c.isInvisible()) continue;
                    c.setAlphaAndTarget(0, 1f);
                    if (c.isVisibleToPlayer != null && c.isVisibleToPlayer.length > 0) c.isVisibleToPlayer[0] = true;
                } else if (m instanceof zombie.vehicles.BaseVehicle v) {
                    v.setAlphaAndTarget(0, 1f);
                }
            }
        } catch (Throwable ignored) {
            // a list changing under us: next frame
        }
    }

    // ---- weather in 3D: wet ground and settled snow build up and go again over time
    private static float wet, snowLying, weatherClock;
    private static long weatherNs;

    private static void weather(FrameSnapshot s, IsoGameCharacter who, int pi, boolean photo) {
        s.weatherFx = CairnSettings.flag("weather3d", true);
        if (pi == 0) {
            long now = System.nanoTime();
            float dt = weatherNs == 0 ? 0f : Math.min(0.25f, (now - weatherNs) / 1e9f);
            weatherNs = now;
            boolean paused = false;
            try { paused = GameTime.isGamePaused(); } catch (Throwable ignored) { }
            float speed = 1f;
            try { speed = Math.max(1f, Math.min(40f, GameTime.getInstance().getTrueMultiplier())); } catch (Throwable ignored) { }
            if (!paused) {
                weatherClock = (weatherClock + dt) % 3600f;
                float gdt = dt * speed;
                // wet in about half a minute of rain, dry in a few minutes
                if (s.rain > 0.05f) wet += (Math.min(1f, 0.35f + s.rain) - wet) * (1f - (float) Math.exp(-gdt / 25f));
                else wet -= wet * (1f - (float) Math.exp(-gdt / 200f));
                float temp = 0f;
                try { temp = zombie.iso.weather.ClimateManager.getInstance().getTemperature(); } catch (Throwable ignored) { }
                if (s.snow > 0.05f) snowLying += (Math.min(1f, 0.3f + s.snow) - snowLying) * (1f - (float) Math.exp(-gdt / 60f));
                else if (temp > 1f) snowLying -= snowLying * (1f - (float) Math.exp(-gdt / 300f));
            }
        }
        s.wetness = wet;
        s.snowCover = snowLying;
        s.time = weatherClock;
        try {
            zombie.iso.weather.ClimateManager cm = zombie.iso.weather.ClimateManager.getInstance();
            float a = cm.getWindAngleRadians();
            float v = cm.getWindIntensity() * 4.5f;
            s.windX = (float) Math.cos(a) * v;
            s.windZ = (float) Math.sin(a) * v;
        } catch (Throwable t) {
            s.windX = s.windZ = 0f;
        }
        // autumn leaves: September to November, more of them the windier it is
        s.leaves = 0f;
        if (CairnSettings.flag("autumnLeaves", true)) {
            try {
                int month = GameTime.getInstance().getMonth();   // 0 = January
                if (month >= 8 && month <= 10) {
                    float wind = (float) Math.sqrt(s.windX * s.windX + s.windZ * s.windZ) / 4.5f;
                    float peak = month == 9 ? 1f : 0.6f;
                    s.leaves = Math.min(1f, (0.35f + 0.65f * wind) * peak * CairnSettings.number("leafAmount", 1f, 0f, 2f));
                }
            } catch (Throwable ignored) { }
        }
        if (photo) {
            s.weatherX = PhotoMode.targetX(); s.weatherY = PhotoMode.targetY(); s.weatherZ = PhotoMode.targetZ();
        } else {
            s.weatherX = who.getX(); s.weatherY = who.getZ() * CameraRig.LEVEL_HEIGHT; s.weatherZ = who.getY();
        }
    }

    private static void ensureAssets() {
        if (assets != null) return;
        cairn.render.ext.ArfLink.init();
        assets = new AssetRegistry(cairn.render.gl.GlBackend.INSTANCE, AssetConfig.defaults());
        assets.streamer().setErrorSink(CairnHost::log);
        swaps = new SwapService(assets);
        swaps.setErrorSink(CairnHost::log);
        loadPacksInBackground();
    }

    private static final java.util.concurrent.atomic.AtomicInteger packLoads = new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Reads the model packs on a background thread (a pack can hold thousands of model files, and
     * reading them on the render thread froze the game when the 3D view was switched on), then
     * installs them on the render thread and rebuilds the 3D world with them. Until then the world
     * shows the game's sprites.
     */
    private static void loadPacksInBackground() {
        int ticket = packLoads.incrementAndGet();
        List<Path> roots = ModFolders.loaded();   // asks the game, so on this thread
        Path cacheFile = headerCacheFile();
        // read at the main menu already (preloadPacks) with the same mods: use that, waiting if it is still going
        java.util.concurrent.CompletableFuture<PackSet> pre = early;
        early = null;
        boolean usePre = pre != null && roots.equals(earlyRoots);
        Thread t = new Thread(() -> {
            long t0 = System.nanoTime();
            PackSet set;
            try {
                set = usePre ? pre.join() : readPacks(roots, cacheFile);
            } catch (Throwable e) {
                log("model packs could not be read: " + e);
                return;
            }
            log(String.format("model packs read in %.1f s", (System.nanoTime() - t0) / 1e9));
            CairnRenderer.renderTasks.add(() -> {
                if (ticket != packLoads.get()) return;   // a newer reload is on its way
                for (CairnRenderer r : allRenderers()) r.requestWorldReset();
                try {
                    swaps.reset();
                    assets.uninstallAll();
                    applyPacks(set);
                } catch (Throwable e) {
                    log("model packs could not be installed: " + e);
                }
                CairnSettings.set("modelPacksLoaded", Long.toString(System.nanoTime()));   // rebuild the world with them
            });
        }, "Cairn model packs");
        t.setDaemon(true);
        // normal priority: at the lowest the game's own threads starved it and the props took minutes to show
        t.setPriority(Thread.NORM_PRIORITY);
        t.start();
    }

    private static volatile java.util.concurrent.CompletableFuture<PackSet> early;
    private static volatile List<Path> earlyRoots;

    /**
     * Starts reading the model packs at the main menu, so they are ready (or nearly) when a game
     * starts instead of being read while the world loads. Safe to call more than once.
     */
    public static void preloadPacks() {
        if (assets != null || early != null) return;
        try {
            List<Path> roots = ModFolders.loaded();
            Path cacheFile = headerCacheFile();
            java.util.concurrent.CompletableFuture<PackSet> f = new java.util.concurrent.CompletableFuture<>();
            Thread t = new Thread(() -> {
                long t0 = System.nanoTime();
                try {
                    f.complete(readPacks(roots, cacheFile));
                    log(String.format("model packs read early in %.1f s", (System.nanoTime() - t0) / 1e9));
                } catch (Throwable e) {
                    f.completeExceptionally(e);
                }
            }, "Cairn model packs (early)");
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY);
            earlyRoots = roots;
            early = f;
            t.start();
        } catch (Throwable e) {
            log("model packs could not be read early: " + e);
        }
    }

    /** Where the model files' headers are remembered between starts (null if the game gives no folder). */
    private static Path headerCacheFile() {
        try {
            return Path.of(zombie.ZomboidFileSystem.instance.getCacheDir(), "cairn", "cache", "obj_headers.bin");
        } catch (Throwable e) {
            return null;
        }
    }

    private record PackSet(List<Path> roots, PackDiscovery.Result found, List<cairn.asset.pack.PackManifest> mine, List<String> errs) {}

    /** Any thread: find and read the packs (file work only, no GPU, no registry changes). */
    private static PackSet readPacks(List<Path> roots, Path headerCache) {
        if (headerCache != null) cairn.asset.gltf.ObjLoader.useHeaderCache(headerCache);
        try {
            PackDiscovery.Result found = PackDiscovery.discover(roots);
            for (String e : found.errors()) log("pack error: " + e);
            for (String w : found.warnings()) log("pack warning: " + w);
            List<String> errs = new java.util.ArrayList<>();
            List<cairn.asset.pack.PackManifest> mine = ModelPacks.enabledManifests(errs);
            return new PackSet(roots, found, mine, errs);
        } finally {
            cairn.asset.gltf.ObjLoader.saveHeaderCache();
        }
    }

    /** Render thread: install what readPacks found. */
    private static void applyPacks(PackSet ps) {
        List<Path> roots = ps.roots();
        PackDiscovery.Result found = ps.found();
        List<cairn.asset.pack.PackManifest> mine = ps.mine();
        for (String e : ps.errs()) log(e);
        List<cairn.asset.pack.PackManifest> all = new java.util.ArrayList<>(found.packs());
        for (cairn.asset.pack.PackManifest m : mine) {
            if (all.stream().anyMatch(p -> p.id().equals(m.id()))) { log("model pack " + m.id() + " skipped: a pack with that id is already loaded"); continue; }
            all.add(m);
        }
        AssetRegistry.InstallReport rep = assets.install(all);
        for (String e : rep.errors()) log("pack error: " + e);
        for (String w : rep.warnings()) log("pack warning: " + w);
        swaps.installPackLayers(rep.swapLayers());
        log("installed " + found.packs().size() + " model pack(s) from " + roots.size() + " mod folder(s)"
                + (mine.isEmpty() ? "" : " and " + mine.size() + " of your own (Zomboid/cairn/modelpacks)"));
    }

    /**
     * After a model pack was ticked or unticked: on the render thread (which owns the GPU side),
     * drop every pack model in view, reinstall the packs, and rebuild the 3D world.
     */
    public static void reloadModelPacks() {
        if (assets == null || renderer == null) return;      // not started yet: installs with the new list
        for (CairnRenderer r : allRenderers()) r.requestWorldReset();
        loadPacksInBackground();
    }

    /**
     * Walks the line from the character toward the desired camera spot in small steps and stops
     * at the first wall, window or closed door between neighbouring tiles (third-person collision).
     */
    /** How far from a to b (game x/y, one level) before a wall: 1 = clear. */
    static float clearFractionAt(float ax, float ay, float bx, float by, int z) {
        try { return clearFraction(ax, ay, bx, by, z); } catch (RuntimeException e) { return 1f; }
    }

    private static float clearFraction(float ax, float ay, float bx, float by, int z) {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (cell == null) return 1f;
        float len = (float) Math.hypot(bx - ax, by - ay);
        if (len < 1e-3f) return 1f;
        int steps = Math.max(1, (int) Math.ceil(len / 0.05f));
        int cx = (int) Math.floor(ax), cy = (int) Math.floor(ay);
        for (int i = 1; i <= steps; i++) {
            float t = (float) i / steps;
            int nx = (int) Math.floor(ax + (bx - ax) * t), ny = (int) Math.floor(ay + (by - ay) * t);
            if (nx == cx && ny == cy) continue;
            // Diagonal step: test through one orthogonal neighbour first.
            if (nx != cx && ny != cy) {
                if (blocked(cell, cx, cy, nx, cy, z) && blocked(cell, cx, cy, cx, ny, z)) return (float) (i - 1) / steps;
                if (blocked(cell, cx, cy, nx, cy, z) ? blocked(cell, cx, ny, nx, ny, z) : blocked(cell, nx, cy, nx, ny, z)) {
                    return (float) (i - 1) / steps;
                }
            } else if (blocked(cell, cx, cy, nx, ny, z)) {
                return (float) (i - 1) / steps;
            }
            cx = nx; cy = ny;
        }
        return 1f;
    }

    private static boolean blocked(IsoCell cell, int ax, int ay, int bx, int by, int z) {
        IsoGridSquare a = cell.getGridSquare(ax, ay, z);
        IsoGridSquare b = cell.getGridSquare(bx, by, z);
        if (a == null || b == null) return false;
        return a.isWallTo(b) || a.isWindowTo(b) || (a.isDoorTo(b) && a.isBlockedTo(b));
    }

    private static float smoothstep(float a, float b, float x) {
        float t = Math.max(0, Math.min(1, (x - a) / (b - a)));
        return t * t * (3 - 2 * t);
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

}

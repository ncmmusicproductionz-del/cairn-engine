/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.view.ViewMode;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import zombie.core.Core;
import zombie.input.GameKeyboard;
import zombie.iso.IsoCamera;
import zombie.iso.IsoUtils;
import zombie.iso.Vector2;
import zombie.characters.IsoPlayer;
import zombie.ui.UIElementInterface;
import zombie.ui.UIManager;

import java.lang.reflect.Field;

/**
 * Turning the isometric 3D view (and the overview) around the player.
 *
 * [ turns left and ] turns right, by 90 degrees (or 45, an option); Backspace puts the view back
 * to the game's own angle. Split-screen players on a controller each turn their own view with a
 * flick of the right stick (not while aiming; Lua reads the stick, see CairnPlayers.lua). The turn eases over a fraction of a second. While the view is turned:
 *  - WASD stays screen-relative (W is still "up the screen"): the move vector is turned too;
 *  - the game's cursor is moved to the spot under the real mouse pointer in the turned view, so
 *    clicking, aiming and right-click menus pick what you point at. Over the game's UI windows
 *    the cursor is left alone.
 *
 * Main thread.
 */
public final class IsoTurn {

    private IsoTurn() {}

    /** Players 1-4 each have their own turn (player 1's is remembered between games). */
    private static final int N = 4;
    private static final float[] targetDeg = {Float.NaN, 0f, 0f, 0f};
    private static final float[] currentDeg = new float[N];
    /** The turn each player's camera actually used this frame (radians); movement and aim follow it. */
    private static final float[] appliedRad = new float[N];
    private static final boolean[] turnedView = new boolean[N];
    /** Turns asked for from Lua (a controller's right stick): steps of the turn, or a reset. */
    private static final int[] pendingSteps = new int[N];
    private static final boolean[] pendingReset = new boolean[N];
    /** Edge-detected middle-button state per player, for middle-click rotate. */
    static final boolean[] middleTurnPressed = new boolean[N];
    /** Middle-drag: free turning (player 1, mouse). */
    private static int dragFromX;
    private static float dragFromDeg;
    private static boolean dragging;
    /** Degrees of turn per pixel of middle-drag ("isoDragSpeed"). */
    private static final float DRAG_PX = 6f;

    private static Field mouseX, mouseY;
    private static boolean reflectionFailed;
    private static int realX = -1, realY = -1;
    private static boolean remapped;

    /** Where the real pointer is while the game's cursor is moved for the turned view, or -1. */
    public static int realMouseX() { return remapped ? realX : -1; }
    public static int realMouseY() { return remapped ? realY : -1; }

    private static int slot(int pi) { return pi < 0 || pi >= N ? 0 : pi; }

    /** Lua (controller players): turn player {@code pi}'s 3D iso view by {@code steps} (+1 right, -1 left). */
    public static void request(int pi, int steps) { pendingSteps[slot(pi)] += Integer.signum(steps); }

    /** Lua: player {@code pi}'s view back to the game's own angle. */
    public static void requestReset(int pi) { pendingReset[slot(pi)] = true; }

    /** Per frame of player {@code pi}, before the camera pose: keys, requests and easing. Returns the turn in radians. */
    static float update(int pi, ViewMode mode, float dt) {
        pi = slot(pi);
        if (Float.isNaN(targetDeg[0])) {
            targetDeg[0] = CairnSettings.number("isoAngle", 0f, -3600f, 3600f);
            currentDeg[0] = targetDeg[0];
        }
        boolean iso = mode == ViewMode.ISO;   // turning only in the iso view now
        float step = CairnSettings.flag("isoStep45", false) ? 45f : 90f;
        float before = targetDeg[pi];
        if (iso) {
            if (pi == 0 && !Core.getInstance().isDoingTextEntry()) {
                if (GameKeyboard.isKeyPressed(Keyboard.KEY_LBRACKET)) targetDeg[0] -= step;
                if (GameKeyboard.isKeyPressed(Keyboard.KEY_RBRACKET)) targetDeg[0] += step;
                if (GameKeyboard.isKeyPressed(Keyboard.KEY_BACK)) pendingReset[0] = true;
                // middle mouse: drag to turn freely to any angle; a click without dragging turns one step
                boolean middleDown = Mouse.isButtonDown(2);
                int mx = Mouse.getX();
                if (middleDown && !middleTurnPressed[pi]) {
                    middleTurnPressed[pi] = true;
                    dragFromX = mx;
                    dragFromDeg = targetDeg[0];
                    dragging = false;
                }
                if (middleDown && middleTurnPressed[pi]) {
                    int dx = mx - dragFromX;
                    if (!dragging && Math.abs(dx) > DRAG_PX) dragging = true;
                    if (dragging) {
                        float speed = CairnSettings.number("isoDragSpeed", 0.35f, 0.05f, 2f);
                        targetDeg[0] = dragFromDeg + dx * speed;
                        currentDeg[0] = targetDeg[0];          // follows the mouse directly, no easing
                    }
                }
                if (!middleDown && middleTurnPressed[pi]) {
                    middleTurnPressed[pi] = false;
                    if (dragging) {                           // a plain middle-click does nothing: drag to turn
                        dragging = false;
                        CairnSettings.set("isoAngle", Float.toString(targetDeg[0]));   // saved and the cutaway rebuilt once, on release
                    }
                }
            }
            targetDeg[pi] += pendingSteps[pi] * step;
            if (pendingReset[pi]) {
                // back to the game's angle the short way round
                float wrapped = ((targetDeg[pi] % 360f) + 540f) % 360f - 180f;
                currentDeg[pi] += wrapped - targetDeg[pi];
                targetDeg[pi] = 0f;
            }
        }
        pendingSteps[pi] = 0;
        pendingReset[pi] = false;
        if (targetDeg[pi] != before && !(pi == 0 && dragging)) {
            // keep the numbers small; the eased angle moves with it
            float wrapped = ((targetDeg[pi] % 360f) + 360f) % 360f;
            currentDeg[pi] += wrapped - targetDeg[pi];
            targetDeg[pi] = wrapped;
            if (pi == 0) CairnSettings.set("isoAngle", Float.toString(targetDeg[0]));   // also rebuilds the cutaway
            else CairnHost.cutawayChanged(pi);
        }
        float k = dt <= 0 ? 1f : 1f - (float) Math.exp(-dt * 9f);
        currentDeg[pi] += (targetDeg[pi] - currentDeg[pi]) * k;
        if (Math.abs(targetDeg[pi] - currentDeg[pi]) < 0.05f) currentDeg[pi] = targetDeg[pi];
        float rad = (float) Math.toRadians(currentDeg[pi]);
        appliedRad[pi] = rad;
        turnedView[pi] = iso && Math.abs(Math.sin(rad * 0.5)) > 1e-4;
        return rad;
    }

    /** A player left the game: their view starts at the game's angle when they come back. */
    static void forget(int pi) {
        if (pi <= 0 || pi >= N) return;
        targetDeg[pi] = currentDeg[pi] = appliedRad[pi] = 0f;
        turnedView[pi] = false;
    }

    /** The settled turn of player {@code pi} (radians), for the wall cutaway. */
    public static float targetRad(int pi) {
        float t = targetDeg[slot(pi)];
        return Float.isNaN(t) ? 0f : (float) Math.toRadians(t);
    }

    /** The settled turn of player 1 (radians). */
    public static float targetRad() { return targetRad(0); }

    /** True while player {@code pi}'s iso / overview view is turned away from the game's own angle. */
    public static boolean turned(int pi) { return turnedView[slot(pi)] && CairnHost.mode() != ViewMode.OFF; }

    /** Player 1's view is turned. */
    public static boolean turned() { return turned(0); }

    // ------------------------------------------------------------------ movement and aim

    private static int indexOf(IsoPlayer p) {
        if (p == null) return -1;
        IsoPlayer[] ps = IsoPlayer.players;
        for (int i = 0; i < ps.length && i < N; i++) if (ps[i] == p) return i;
        return -1;
    }

    /** The move stick / WASD stays screen-relative in a turned view: turn the game's move vector with the camera. */
    static void rotateMove(IsoPlayer p, Vector2 out) {
        int pi = indexOf(p);
        if (out == null || pi < 0 || !turned(pi)) return;
        float mx = out.x, my = out.y;
        if (mx == 0f && my == 0f) return;
        // the game moves along world (mx + my, my - mx); the camera's turn is R(a) in (x, y)
        float wx = mx + my, wy = my - mx;
        float c = (float) Math.cos(appliedRad[pi]), s = (float) Math.sin(appliedRad[pi]);
        float rx = wx * c - wy * s, ry = wx * s + wy * c;
        out.x = (rx - ry) * 0.5f;
        out.y = (rx + ry) * 0.5f;
    }

    /**
     * IsoPlayer.getAimVector exit: a controller's aiming reticle sits at a point on the screen,
     * which the game reads with its own (unturned) angle. In a turned view the spot under the
     * reticle is that direction turned with the camera. (The mouse is handled by moving the
     * game's cursor, see afterMouseUpdate, so mouse players are left alone.)
     */
    public static void rotateAim(IsoPlayer p, Vector2 out) {
        if (out == null || (out.x == 0f && out.y == 0f)) return;
        int pi = indexOf(p);
        if (pi < 0 || !turned(pi)) return;
        try {
            if (p.getJoypadBind() < 0) return;
        } catch (Throwable t) {
            return;
        }
        float c = (float) Math.cos(appliedRad[pi]), s = (float) Math.sin(appliedRad[pi]);
        float x = out.x, y = out.y;
        out.x = x * c - y * s;
        out.y = x * s + y * c;
    }

    // ------------------------------------------------------------------ mouse

    /** zombie.input.Mouse.update exit: put the game's cursor on the spot under the real pointer. */
    static void afterMouseUpdate() {
        remapped = false;
        if (!turned() || reflectionFailed) { cairn.render.CairnRenderer.pickNx = Float.NaN; return; }
        try {
            if (mouseX == null) {
                mouseX = zombie.input.Mouse.class.getDeclaredField("x");
                mouseY = zombie.input.Mouse.class.getDeclaredField("y");
                mouseX.setAccessible(true);
                mouseY.setAccessible(true);
            }
            int x = mouseX.getInt(null), y = mouseY.getInt(null);
            if (overUi(x, y)) { cairn.render.CairnRenderer.pickNx = Float.NaN; return; }
            IsoPlayer p = IsoPlayer.players[0];
            if (p == null) return;
            float z = p.getZ();
            float[] g = null;
            // What the pointer is really on in 3D (a wall, a door, a zombie, a table top), from the
            // frame's depth: the game's cursor goes where that point is in the game's own view, so
            // clicks, right-click menus and aiming pick what you point at, not the ground behind it.
            float w = Math.max(1, IsoCamera.getScreenWidth(0)), h = Math.max(1, IsoCamera.getScreenHeight(0));
            float nx = 2f * (x - IsoCamera.getScreenLeft(0)) / w - 1f, ny = 1f - 2f * (y - IsoCamera.getScreenTop(0)) / h;
            cairn.render.CairnRenderer.pickNx = nx;
            cairn.render.CairnRenderer.pickNy = ny;
            float[] hit = cairn.render.CairnRenderer.pickResult();
            if (hit != null && Math.abs(hit[3] - nx) * w < 6f && Math.abs(hit[4] - ny) * h < 6f) {
                float level = hit[1] / cairn.view.CameraRig.LEVEL_HEIGHT;
                if (level > z - 1.2f && level < z + 3f) {
                    g = new float[]{hit[0], hit[2]};
                    z = level;
                }
            }
            if (g == null) g = CairnHost.groundUnder(x, y, p.getZ());
            if (g == null) return;
            float zoom = Core.getInstance().getZoom(0);
            int sx = Math.round((IsoUtils.XToScreen(g[0], g[1], z, 0) - IsoCamera.getOffX(0)) / zoom) + IsoCamera.getScreenLeft(0);
            int sy = Math.round((IsoUtils.YToScreen(g[0], g[1], z, 0) - IsoCamera.getOffY(0)) / zoom) + IsoCamera.getScreenTop(0);
            realX = x;
            realY = y;
            reticleDx = x - sx;
            reticleDy = y - sy;
            mouseX.setInt(null, sx);
            mouseY.setInt(null, sy);
            remapped = true;
        } catch (Throwable t) {
            reflectionFailed = true;
            CairnHost.log("turned iso view: cannot move the game cursor (" + t + ")");
        }
    }

    /** Mouse.renderCursorTexture: the drawn cursor stays at the real pointer. */
    public static void beforeCursorDraw() {
        if (!remapped || mouseX == null) return;
        try {
            int sx = mouseX.getInt(null), sy = mouseY.getInt(null);
            mouseX.setInt(null, realX);
            mouseY.setInt(null, realY);
            realX = sx;
            realY = sy;
        } catch (Throwable ignored) {
        }
    }

    public static void afterCursorDraw() { beforeCursorDraw(); }

    /** Real pointer minus the game's (moved) cursor, this frame: where the aim reticle is drawn in a turned view. */
    private static int reticleDx, reticleDy;

    /**
     * AimingReticle.getX / getXA exit: the game puts its aim reticle (ring and line) at its own cursor, which in a
     * turned view sits at the matching spot of the unturned picture; drawn there it showed away from the pointer.
     * Player 1 on the mouse: shifted onto the real pointer, at any turn (90, 45 or free).
     */
    public static int reticleX(int pi, int v) {
        return remapped && pi == 0 && turned(0) && mouseAim() ? v + reticleDx : v;
    }

    public static int reticleY(int pi, int v) {
        return remapped && pi == 0 && turned(0) && mouseAim() ? v + reticleDy : v;
    }

    private static boolean mouseAim() {
        IsoPlayer p = IsoPlayer.players[0];
        try { return p != null && p.getJoypadBind() < 0; } catch (Throwable t) { return false; }
    }


    private static boolean overUi(int x, int y) {
        try {
            if (UIManager.modal != null) return true;
            java.util.ArrayList<UIElementInterface> ui = UIManager.getUI();
            for (int i = ui.size() - 1; i >= 0; i--) {
                UIElementInterface e = ui.get(i);
                if (e == null || !Boolean.TRUE.equals(e.isVisible())) continue;
                if (Boolean.TRUE.equals(e.isFollowGameWorld())) continue;
                if (Boolean.TRUE.equals(e.isPointOver(x, y))) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** The wall cutaway: is player {@code pi}'s camera (horizontally) on the +x / +y side of them? */
    public static float camDirX(int pi) {
        double a = targetRad(pi);
        return (float) (Math.cos(a) - Math.sin(a));
    }

    public static float camDirY(int pi) {
        double a = targetRad(pi);
        return (float) (Math.sin(a) + Math.cos(a));
    }
}

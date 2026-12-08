/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.view.CameraRig;
import cairn.view.CameraState;
import cairn.view.MouseLook;
import cairn.view.OrbitCamera;
import cairn.view.ViewMode;
import org.lwjgl.glfw.GLFW;
import org.lwjglx.input.Keyboard;
import org.lwjglx.opengl.Display;
import zombie.GameTime;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.input.GameKeyboard;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoUtils;
import zombie.iso.IsoWorld;
import zombie.iso.Vector2;

import java.lang.reflect.Field;

/**
 * Mouse-and-keyboard controls for first person and third person (the same controls in both).
 *
 *  - Mouse look: the mouse is captured (hidden, unbounded) and turns the camera; the render
 *    thread reads the movement so the view turns in the same frame.
 *  - WASD move relative to where you look (patch on IsoPlayer.getInputMoveVector).
 *  - The character faces where you look, so attacks, shoves and aiming go forward.
 *  - The game's mouse cursor is placed on the spot you look at, so vanilla aiming, shooting,
 *    right-click menus and "click on this" all target the crosshair (patch on Mouse.update).
 *  - Hold Left Alt for a free cursor (inventory, menus); menus and pause free it automatically.
 *
 * Third person uses the same mouse look, WASD and crosshair, with the camera on a boom over the
 * shoulder ({@link OrbitCamera}): the crosshair is where the camera ray meets the ground, aiming
 * (right mouse) pulls the camera in, the mouse wheel sets the distance (the game's zoom), walls
 * and ceilings push the camera in, and the middle mouse button swaps the shoulder. The character
 * turns to where you walk, and to the crosshair when you aim or attack ("Facing: follow the camera"
 * keeps it facing the crosshair all the time, like first person).
 *
 * Main thread unless noted.
 */
public final class FirstPersonControls {

    /** How far ahead the virtual cursor sits when nothing is hit (tiles). */
    private static final float CURSOR_REACH = 5f;

    private static volatile boolean wantCapture;
    private static volatile boolean captured;
    private static boolean wasFirst;
    private static volatile boolean luaFree;

    /** Virtual game-cursor position (unzoomed screen pixels), valid while {@link #cursorActive}. */
    private static volatile int cursorX, cursorY;
    private static volatile boolean cursorActive;

    private static Field displayCursorState;
    private static Field mouseX, mouseY;
    private static boolean reflectionFailed;
    private static final Vector2 tmp = new Vector2();

    // ---- third person (main thread)
    private static final float TPS_DOWN = (float) Math.toRadians(-70), TPS_UP = (float) Math.toRadians(50);
    private static final float FPS_LIMIT = (float) Math.toRadians(85);
    private static volatile boolean third;
    private static boolean wasThird;
    private static float aimK, sideK = 1f, side = 1f, pivotLift = Float.NaN, boomNow = Float.NaN;
    /** Where the crosshair points from the character (unit, game x/y), for facing. */
    private static volatile float aimDirX, aimDirY = 1f;
    private static long lastNanos;
    /** Orbit parameters of the last frame (for the render thread and the snapshot). */
    private static volatile float oPx, oPy, oPz, oBoom = 3f, oShoulder, oMinY, oMaxY = 1e4f;

    private FirstPersonControls() {}

    private static boolean everThird;
    private static String shoulderSetting;

    /** The orbit camera has been used (its last pose is a good start for a blend out of third person). */
    public static boolean hadThird() { return everThird; }

    /** True while the third-person camera follows the mouse. */
    public static boolean thirdActive() { return third && MouseLook.active(); }

    /** Lua: free the cursor while a menu / window that needs it is open. */
    public static void setCursorFree(boolean free) { luaFree = free; }

    public static boolean lookActive() { return MouseLook.active(); }

    /** True when the first-person controls steer this player. */
    public static boolean steering(IsoPlayer p) {
        return MouseLook.active() && p != null && p == IsoPlayer.players[0];
    }

    // ------------------------------------------------------------------ per frame (main thread)

    /**
     * Called every frame for player 1 with the current view (first person or not).
     * @return true when the first-person camera should follow {@link MouseLook}.
     */
    static boolean update(ViewMode view, IsoPlayer p) {
        boolean tps = view == ViewMode.THIRD && CairnSettings.flag("tpsMouse", true);
        // a controller player keeps the controller camera in third person
        if (tps && p != null && p.getJoypadBind() != -1) tps = false;
        boolean usable = (view == ViewMode.FIRST || tps) && p != null && !p.isDead() && p.getVehicle() == null;
        if (tps) MouseLook.setPitchLimits(TPS_DOWN, TPS_UP);
        else MouseLook.setPitchLimits(-FPS_LIMIT, FPS_LIMIT);
        if (usable && !wasFirst) {
            float fx = p.getForwardDirectionX(), fy = p.getForwardDirectionY();
            // third person starts looking a little down at the character
            MouseLook.reset((float) Math.atan2(fx, fy), tps ? (float) Math.toRadians(-14) : 0f);
            boomNow = Float.NaN;
            pivotLift = Float.NaN;
        }
        if (usable && tps && !wasThird) boomNow = Float.NaN;
        wasFirst = usable;
        wasThird = usable && tps;
        third = usable && tps;
        if (third) everThird = true;
        long nowNs = System.nanoTime();
        float dt = lastNanos == 0 ? 0.016f : Math.min(0.1f, (nowNs - lastNanos) / 1e9f);
        lastNanos = nowNs;
        MouseLook.configure(CairnSettings.number("mouseSensitivity", 1f, 0.1f, 5f), CairnSettings.flag("invertMouse", false),
                CairnSettings.number("mouseSmoothing", 0.2f, 0f, 1f));

        boolean free = !usable || luaFree || GameTime.isGamePaused()
                || GameKeyboard.isKeyDown(Keyboard.KEY_LMENU)
                || Core.getInstance().isDoingTextEntry()
                || !Display.isActive();
        wantCapture = usable && !free;
        MouseLook.setActive(usable);
        if (!wantCapture && captured) release();

        FirstPersonKeys.update(p, view == ViewMode.FIRST && usable && wantCapture && captured);
        cursorActive = false;
        if (usable) {
            if (third) {
                orbit(p, dt);
                if (wantCapture) placeCursorThird(p);
                faceThird(p, dt);
            } else {
                face(p);
                if (wantCapture) placeCursor(p);
            }
        }
        return usable;
    }

    // ------------------------------------------------------------------ third person

    /** Works out this frame's boom, shoulder, pivot and height limits. */
    /** The orbit camera's pivot follows the character smoothly (see Follow). */
    private static final cairn.view.Follow pivot = new cairn.view.Follow();

    private static void orbit(IsoPlayer p, float dt) {
        pivot.update(p.getX(), p.getZ() * CameraRig.LEVEL_HEIGHT, p.getY(), dt);
        float base = pivot.y();
        float k = 1f - (float) Math.exp(-dt * 10f);
        // pivot: shoulder height, lower while sneaking
        float lift = p.isSneaking() ? 1.2f : 1.52f;
        pivotLift = Float.isNaN(pivotLift) ? lift : pivotLift + (lift - pivotLift) * k;
        // aiming pulls the camera in over the shoulder
        float aim = p.isAiming() ? 1f : 0f;
        aimK += (aim - aimK) * (1f - (float) Math.exp(-dt * 9f));
        // middle mouse swaps the shoulder (unless it's used for middle-click names)
        String sideWanted = CairnSettings.get("tpsShoulder", "right");
        if (!sideWanted.equals(shoulderSetting)) {      // the setting changed (or first frame)
            shoulderSetting = sideWanted;
            side = sideWanted.equals("left") ? -1f : 1f;
        }
        if (zombie.input.Mouse.isMiddlePressed() && !CairnSettings.flag("middlenames", false) && !IsoTurn.middleTurnPressed[0] && captured) side = -side;
        sideK += (side - sideK) * (1f - (float) Math.exp(-dt * 7f));
        // distance: the game's zoom (mouse wheel) times the distance setting
        float zoom = Core.getInstance().getZoom(0);
        float dist = CairnSettings.number("tpsDistance", 1f, 0.5f, 2f);
        float boom = Math.max(1.3f, Math.min(7.5f, 3.0f * (float) Math.pow(Math.max(0.25f, zoom), 0.65) * dist));
        boom += (Math.max(1.0f, boom * 0.48f) - boom) * aimK;
        float shoulder = (0.48f + 0.16f * aimK) * sideK;

        float yaw = MouseLook.yaw(), pitch = MouseLook.pitch();
        float px = pivot.x(), py = pivot.z();
        int lv = (int) Math.floor(p.getZ());
        // sideways: don't put the camera into a wall beside the character
        float rx = -(float) Math.cos(yaw), ry = (float) Math.sin(yaw);
        float sf = CairnHost.clearFractionAt(px, py, px + rx * shoulder * 1.6f, py + ry * shoulder * 1.6f, lv);
        shoulder *= Math.max(0f, sf);
        // backwards: shorten the boom in front of walls (instantly), ease back out
        float[] d = OrbitCamera.direction(yaw, pitch);
        float hx = (float) Math.sqrt(d[0] * d[0] + d[2] * d[2]);
        float sx = px + rx * shoulder, sy = py + ry * shoulder;
        float bx = sx - d[0] / Math.max(1e-3f, hx) * boom * hx, by = sy - d[2] / Math.max(1e-3f, hx) * boom * hx;
        float f = hx < 1e-3f ? 1f : CairnHost.clearFractionAt(sx, sy, bx, by, lv);
        float want = f >= 1f ? boom : Math.max(0.35f, boom * f - 0.3f);
        if (Float.isNaN(boomNow) || want < boomNow) boomNow = want;
        else boomNow += (want - boomNow) * (1f - (float) Math.exp(-dt * 4f));

        // heights: above the floor, under the ceiling of a roofed square
        float minY = base + 0.3f, maxY = base + 12f;
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (cell != null) {
            IsoGridSquare above = cell.getGridSquare((int) Math.floor(px), (int) Math.floor(py), lv + 1);
            IsoGridSquare here = cell.getGridSquare((int) Math.floor(px), (int) Math.floor(py), lv);
            boolean roofed = (above != null && above.getFloor() != null) || (here != null && here.getRoom() != null);
            if (roofed) maxY = base + CameraRig.LEVEL_HEIGHT - 0.22f;
        }
        oPx = px; oPy = base + pivotLift; oPz = py;
        oBoom = boomNow;
        oShoulder = shoulder;
        oMinY = minY;
        oMaxY = Math.max(minY + 0.2f, maxY);
    }

    /** Third-person camera with the newest mouse angles (main thread). */
    public static CameraState thirdPose(float fovFirst, float viewRadius) {
        float fov = fovFirst - 6f - 10f * aimK;
        return OrbitCamera.pose(oPx, oPy, oPz, MouseLook.yaw(), MouseLook.pitch(), oBoom, oShoulder, oMinY, oMaxY,
                fov, 0.1f, viewRadius * 1.6f + oBoom);
    }

    /**
     * This frame's orbit (pivot, boom, shoulder, height limits, lens, far plane) for the snapshot.
     * The render thread turns it to the newest mouse angles, but around this frame's pivot: the
     * world and the characters it draws are this frame's, so the camera must be too (taking the
     * main thread's newer pivot made the view shake against the world while walking).
     */
    public static void captureOrbit(float fovFirst, float viewRadius, float[] out) {
        out[0] = oPx; out[1] = oPy; out[2] = oPz; out[3] = oBoom; out[4] = oShoulder;
        out[5] = oMinY; out[6] = oMaxY; out[7] = fovFirst - 6f - 10f * aimK; out[8] = viewRadius * 1.6f + oBoom;
    }

    /** IsoPlayer.setAngleFromAim exit: in first person a swing or shot goes where you look, whatever the game worked out. */
    public static void afterAim(IsoPlayer p) {
        if (third || !captured || !steering(p)) return;
        p.setForwardDirection(MouseLook.forwardX(), MouseLook.forwardY());
    }

    /** Too close to see the character properly (backed into a corner): hide its body. */
    public static boolean thirdTooClose() { return third && oBoom < 0.55f; }

    /**
     * The crosshair in third person: the camera ray's first floor hit beyond the character
     * (within 30 tiles), else a spot 10 tiles ahead at the character's level.
     */
    private static void placeCursorThird(IsoPlayer p) {
        CameraState c = thirdPose(75f, 30f);
        float[] d = OrbitCamera.direction(MouseLook.yaw(), MouseLook.pitch());
        float ex = c.eyeX(), ey = c.eyeY(), ez = c.eyeZ();
        float hx = Float.NaN, hy = Float.NaN;
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        float start = 0.2f;   // the first floor the ray meets (one behind the character ends up 1.5 tiles ahead, below)
        if (cell != null && d[1] < -0.01f) {
            float prev = ey + d[1] * start;
            for (float t = start; t <= 40f; t += 0.08f) {
                float y = ey + d[1] * t;
                int lvPrev = (int) Math.floor(prev / CameraRig.LEVEL_HEIGHT), lvNow = (int) Math.floor(y / CameraRig.LEVEL_HEIGHT);
                if (lvNow < lvPrev || (y - lvNow * CameraRig.LEVEL_HEIGHT) < 0.03f) {
                    int lv = lvPrev > lvNow ? lvPrev : lvNow;
                    float x = ex + d[0] * t, z = ez + d[2] * t;
                    IsoGridSquare sq = cell.getGridSquare((int) Math.floor(x), (int) Math.floor(z), lv);
                    if (sq != null && sq.getFloor() != null) { hx = x; hy = z; break; }
                }
                if (y < (p.getZ() - 1.5f) * CameraRig.LEVEL_HEIGHT) break;
                prev = y;
            }
        }
        float hl = (float) Math.sqrt(d[0] * d[0] + d[2] * d[2]);
        float fx = hl < 1e-3f ? MouseLook.forwardX() : d[0] / hl, fy = hl < 1e-3f ? MouseLook.forwardY() : d[2] / hl;
        if (Float.isNaN(hx)) { hx = p.getX() + fx * 10f; hy = p.getY() + fy * 10f; }
        // not through walls: stop at the first wall between the character and the spot
        float wf = CairnHost.clearFractionAt(p.getX(), p.getY(), hx, hy, (int) Math.floor(p.getZ()));
        if (wf < 1f) { hx = p.getX() + (hx - p.getX()) * wf; hy = p.getY() + (hy - p.getY()) * wf; }
        float ox = hx - p.getX(), oy = hy - p.getY();
        float len = (float) Math.sqrt(ox * ox + oy * oy);
        // never at the character's feet: at least 1.5 tiles out along the view
        if (len < 1.5f || ox * fx + oy * fy < 0.5f) { hx = p.getX() + fx * 1.5f; hy = p.getY() + fy * 1.5f; ox = hx - p.getX(); oy = hy - p.getY(); len = 1.5f; }
        aimDirX = ox / len;
        aimDirY = oy / len;
        setCursor(p, hx, hy);
    }

    /** Third person: turn to the crosshair while aiming is the game's job; this handles the rest. */
    private static void faceThird(IsoPlayer p, float dt) {
        if (p.isAiming()) return;
        if (!p.getCharacterActions().isEmpty()) return;
        if (p.isSitOnGround() || p.isSittingOnFurniture() || p.isAsleep() || p.isClimbing()) return;
        if (!"camera".equals(CairnSettings.get("tpsFacing", "auto"))) return;
        // "follow the camera": face the crosshair like first person, turning smoothly
        turnToward(p, aimDirX, aimDirY, 14f * dt);
    }

    private static void turnToward(IsoPlayer p, float tx, float ty, float maxStep) {
        float fx = p.getForwardDirectionX(), fy = p.getForwardDirectionY();
        float a = (float) Math.atan2(fx, fy), b = (float) Math.atan2(tx, ty);
        float diff = b - a;
        while (diff > Math.PI) diff -= (float) (2 * Math.PI);
        while (diff < -Math.PI) diff += (float) (2 * Math.PI);
        if (Math.abs(diff) <= maxStep) a = b; else a += Math.signum(diff) * maxStep;
        p.setForwardDirection((float) Math.sin(a), (float) Math.cos(a));
    }

    /** The character turns to the view unless an action or aiming controls its facing. */
    private static void face(IsoPlayer p) {
        if (p.isAiming()) return;                 // aiming follows the virtual cursor, i.e. the view
        if (!p.getCharacterActions().isEmpty()) return;
        if (p.isSitOnGround() || p.isSittingOnFurniture() || p.isAsleep() || p.isClimbing()) return;
        p.setForwardDirection(MouseLook.forwardX(), MouseLook.forwardY());
    }

    /**
     * Puts the game's cursor where the view points: the first floor hit within reach, else a spot
     * {@link #CURSOR_REACH} tiles ahead, projected at the character's aim height so the game's own
     * aim maths gives exactly the view direction.
     */
    private static void placeCursor(IsoPlayer p) {
        float yaw = MouseLook.yaw(), pitch = MouseLook.pitch();
        float dx = (float) (Math.sin(yaw) * Math.cos(pitch)), dy = (float) (Math.cos(yaw) * Math.cos(pitch));
        float dz = (float) Math.sin(pitch);
        float eyeZ = p.getZ() + eyeHeight(p) / CameraRig.LEVEL_HEIGHT;
        float hx = p.getX() + dx * CURSOR_REACH, hy = p.getY() + dy * CURSOR_REACH;
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        if (cell != null && dz < -0.02f) {
            for (float t = 0.3f; t <= CURSOR_REACH; t += 0.1f) {
                float z = eyeZ + dz * t / CameraRig.LEVEL_HEIGHT; // in levels
                float x = p.getX() + dx * t, y = p.getY() + dy * t;
                int lv = (int) Math.floor(z);
                IsoGridSquare sq = cell.getGridSquare((int) Math.floor(x), (int) Math.floor(y), lv);
                if (z - lv < 0.02f && sq != null && sq.getFloor() != null) { hx = x; hy = y; break; }
                if (z < p.getZ() - 1f) break;
            }
        }
        // keep the cursor at least one tile ahead so the aim direction is never ambiguous
        float ox = hx - p.getX(), oy = hy - p.getY();
        float len = (float) Math.sqrt(ox * ox + oy * oy);
        if (len < 1f) { hx = p.getX() + dx / Math.max(1e-3f, (float) Math.cos(pitch)); hy = p.getY() + dy / Math.max(1e-3f, (float) Math.cos(pitch)); }
        aimDirX = MouseLook.forwardX(); aimDirY = MouseLook.forwardY();
        setCursor(p, hx, hy);
    }

    /** Puts the game's cursor over game point (hx, hy), at the character's aim height. */
    private static void setCursor(IsoPlayer p, float hx, float hy) {
        float aimZ = p.getAimOriginPosZ();
        float zoom = Core.getInstance().getZoom(0);
        float sx = (IsoUtils.XToScreen(hx, hy, aimZ, 0) - IsoCamera.getOffX(0)) / zoom;
        float sy = (IsoUtils.YToScreen(hx, hy, aimZ, 0) - IsoCamera.getOffY(0)) / zoom;
        cursorX = Math.round(sx);
        cursorY = Math.round(sy);
        cursorActive = true;
    }

    static float eyeHeight(IsoPlayer p) {
        return (p.isSneaking() ? 1.18f : CameraRig.EYE_HEIGHT) + FirstPersonKeys.jumpLift();
    }

    /** First-person pose from the mouse-look angles, eye at the character's head. */
    static CameraState pose(IsoPlayer p, float viewRadius, float fovDeg) {
        float yaw = MouseLook.yaw(), pitch = MouseLook.pitch();
        float fx = (float) Math.sin(yaw), fy = (float) Math.cos(yaw);
        float ex = p.getX() + fx * 0.12f, ez = p.getY() + fy * 0.12f;
        float ey = p.getZ() * CameraRig.LEVEL_HEIGHT + eyeHeight(p);
        float hill = 0f;
        ey += hill;
        zombie.vehicles.BaseVehicle car = p.getVehicle();
        if (car != null && CairnSettings.flag("fpSeat", true)) {
            // seated: lower eye, plus the seat studio's correction along the car's facing
            float[] fit = Seats.of(car);
            float cx = p.getForwardDirectionX(), cy = p.getForwardDirectionY();
            float cl = (float) Math.sqrt(cx * cx + cy * cy);
            if (cl > 1e-4f) { cx /= cl; cy /= cl; } else { cx = fx; cy = fy; }
            ex = p.getX() + cx * fit[2] + cy * fit[0];
            ez = p.getY() + cy * fit[2] - cx * fit[0];
            ey = p.getZ() * CameraRig.LEVEL_HEIGHT + Seats.SEATED_EYE + fit[1] + hill;
        }
        float c = (float) Math.cos(pitch);
        return SwingFeel.apply(new CameraState(false, ex, ey, ez, ex + fx * c, ey + (float) Math.sin(pitch), ez + fy * c,
                fovDeg, 0f, 0.08f, viewRadius * 1.6f));
    }

    // ------------------------------------------------------------------ patches

    /** IsoPlayer.getInputMoveVector exit: turn screen-relative WASD into view-relative movement. */
    public static void rotateMove(IsoPlayer p, Vector2 out) {
        if (out == null) return;
        if (!steering(p)) { IsoTurn.rotateMove(p, out); return; }
        // Third person: a click attacks toward the crosshair. This runs in the player's input update,
        // just before the game starts the swing, so the swing goes the right way.
        if (third && captured && !p.isAiming() && zombie.input.Mouse.isLeftDown()
                && p.getCharacterActions().isEmpty()) {
            p.setForwardDirection(aimDirX, aimDirY);
        }
        float mx = out.x, my = out.y;
        if (mx == 0f && my == 0f) return;
        // The game moves along (my + mx, my - mx); W is my = -1, D is mx = +1.
        float forward = -my, right = mx;
        float fx = MouseLook.forwardX(), fy = MouseLook.forwardY();
        float rx = -fy, ry = fx;                     // right of forward, seen from above (north up)
        float wx = (forward * fx + right * rx) * (float) Math.sqrt(2);
        float wy = (forward * fy + right * ry) * (float) Math.sqrt(2);
        out.x = (wx - wy) * 0.5f;
        out.y = (wx + wy) * 0.5f;
    }

    /** zombie.input.Mouse.update exit: the game's cursor sits on the spot the view points at. */
    public static void afterMouseUpdate() {
        if (!cursorActive || !captured || reflectionFailed) { IsoTurn.afterMouseUpdate(); return; }
        try {
            if (mouseX == null) {
                mouseX = zombie.input.Mouse.class.getDeclaredField("x");
                mouseY = zombie.input.Mouse.class.getDeclaredField("y");
                mouseX.setAccessible(true);
                mouseY.setAccessible(true);
            }
            mouseX.setInt(null, cursorX);
            mouseY.setInt(null, cursorY);
        } catch (Throwable t) {
            reflectionFailed = true;
            CairnHost.log("first person: cannot move the game cursor (" + t + "); aiming uses the screen centre");
        }
    }

    // ------------------------------------------------------------------ mouse capture

    /** Render thread (the window's thread), every Cairn frame. */
    public static void renderThread() {
        try {
            long win = Display.getWindow();
            if (win == 0) return;
            if (wantCapture) {
                int[] w = new int[1], h = new int[1];
                GLFW.glfwGetWindowSize(win, w, h);
                double cx = w[0] * 0.5, cy = h[0] * 0.5;
                if (!captured) {
                    GLFW.glfwSetInputMode(win, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_DISABLED);
                    GLFW.glfwSetCursorPos(win, cx, cy);
                    captured = true;
                    return;
                }
                double[] x = new double[1], y = new double[1];
                GLFW.glfwGetCursorPos(win, x, y);
                double dx = x[0] - cx, dy = y[0] - cy;
                if (dx != 0 || dy != 0) {
                    MouseLook.addMouse(dx, dy);
                    GLFW.glfwSetCursorPos(win, cx, cy);
                }
            } else if (captured) {
                release();
            }
        } catch (Throwable t) {
            CairnHost.log("first person mouse capture failed: " + t);
            wantCapture = false;
        }
    }

    /** Gives the cursor back: the game re-applies its own cursor mode on its next window update. */
    static void release() {
        captured = false;
        try {
            if (displayCursorState == null) {
                displayCursorState = Display.class.getDeclaredField("mouseCursorState");
                displayCursorState.setAccessible(true);
            }
            displayCursorState.setInt(null, -1);
        } catch (Throwable t) {
            CairnHost.log("first person: could not hand the cursor back cleanly: " + t);
        }
    }

    /** Leaving the game or turning Cairn off. */
    static void reset() {
        wantCapture = false;
        wasFirst = false;
        wasThird = false;
        third = false;
        MouseLook.setActive(false);
        cursorActive = false;
        if (captured) release();
    }

    /** Render-thread state for the crosshair. */
    public static boolean captured() { return captured; }

    /** The game's own cursor (its iso aiming crosshair) is hidden while first-person mouse look has the mouse. */
    public static boolean hideGameCursor() {
        return captured && MouseLook.active() && CairnSettings.flag("hideIsoCursorFp", true);
    }
}

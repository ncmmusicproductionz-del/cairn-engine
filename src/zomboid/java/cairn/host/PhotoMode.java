/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.view.CameraState;
import org.lwjglx.input.Keyboard;
import zombie.input.GameKeyboard;
import zombie.input.Mouse;

/**
 * Photo mode: a free camera for screenshots and video.
 *
 * Ctrl+F7 (or the Cairn menu) starts it: the game pauses, every piece of UI hides (the game's
 * and Cairn's), and the camera comes loose from the player, starting where the view was.
 *
 *   drag with the left mouse button   orbit around the point you look at
 *   mouse wheel                       closer / further
 *   W A S D                           move the point you look at (Shift = faster)
 *   Q / E                             down / up
 *   Z / X                             zoom the lens in / out (field of view)
 *   Ctrl+F7 again (or Escape)         back to the game, as it was
 *
 * Main thread. The game's own speed and UI are put back exactly as they were.
 */
public final class PhotoMode {

    private PhotoMode() {}

    private static boolean active;
    /** The lowest the camera and the point it looks at go (render height of the ground floor). */
    private static final float GROUND = 0f;
    private static float yaw, pitch, dist, tx, ty, tz, fov = 50f;
    private static int savedSpeed = -1;
    private static boolean savedUi = true;
    private static int lastMx, lastMy;
    private static boolean dragging;
    private static long lastNs;

    public static boolean active() { return active; }

    /** Turn photo mode on or off, starting from the camera the view used last. */
    public static synchronized void toggle(CameraState from) {
        if (active) { stop(); return; }
        if (from == null) return;
        float dx = from.eyeX() - from.targetX(), dy = from.eyeY() - from.targetY(), dz = from.eyeZ() - from.targetZ();
        float l = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (l < 1e-3f) { dx = 0; dy = 1; dz = 1; l = 1.414f; }
        tx = from.targetX(); ty = from.targetY(); tz = from.targetZ();
        yaw = (float) Math.atan2(dx, dz);
        pitch = (float) Math.asin(Math.max(-0.99f, Math.min(0.99f, dy / l)));
        // the iso view sits very far away (orthographic): start at a natural distance instead
        dist = from.ortho() ? Math.max(8f, from.orthoHalfHeight() * 1.6f) : Math.max(2f, Math.min(40f, l));
        fov = from.ortho() ? 40f : Math.max(20f, Math.min(90f, from.fovYDeg()));
        try {
            zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
            savedSpeed = sc == null ? -1 : sc.getCurrentGameSpeed();
            if (sc != null) sc.SetCurrentGameSpeed(0);
        } catch (Throwable t) {
            savedSpeed = -1;
        }
        try {
            savedUi = zombie.ui.UIManager.visibleAllUi;
            zombie.ui.UIManager.setVisibleAllUI(false);
        } catch (Throwable ignored) { }
        lastMx = Mouse.getXA();
        lastMy = Mouse.getYA();
        dragging = false;
        lastNs = 0;
        active = true;
        CairnHost.log("photo mode: drag to orbit, wheel to zoom, WASD/QE to move, Z/X lens, Ctrl+F7 or Escape to leave");
    }

    /** Back to the game: speed and UI as they were. */
    public static synchronized void stop() {
        if (!active) return;
        active = false;
        try {
            zombie.ui.SpeedControls sc = zombie.ui.UIManager.getSpeedControls();
            if (sc != null && savedSpeed >= 0) sc.SetCurrentGameSpeed(savedSpeed);
        } catch (Throwable ignored) { }
        try { zombie.ui.UIManager.setVisibleAllUI(savedUi); } catch (Throwable ignored) { }
        CairnHost.log("photo mode off");
    }

    /** Leaving the game while in photo mode: just make sure the UI is visible again. */
    static synchronized void forget() {
        if (!active) return;
        active = false;
        try { zombie.ui.UIManager.setVisibleAllUI(true); } catch (Throwable ignored) { }
    }

    /** Per frame (player 1): the controls. */
    static void update() {
        if (!active) return;
        // the game's HUD (side icons, hotbar) switches itself back on: keep every bit of UI hidden
        try { if (zombie.ui.UIManager.visibleAllUi) zombie.ui.UIManager.setVisibleAllUI(false); } catch (Throwable ignored) { }
        long now = System.nanoTime();
        float dt = lastNs == 0 ? 0.016f : Math.min(0.1f, (now - lastNs) / 1e9f);
        lastNs = now;
        if (GameKeyboard.isKeyPressed(Keyboard.KEY_ESCAPE)) { stop(); return; }

        int mx = Mouse.getXA(), my = Mouse.getYA();
        if (Mouse.isLeftDown()) {
            if (dragging) {
                yaw -= (mx - lastMx) * 0.0055f;
                pitch += (my - lastMy) * 0.0045f;
                pitch = Math.max(-0.2f, Math.min(1.45f, pitch));
            }
            dragging = true;
        } else {
            dragging = false;
        }
        lastMx = mx;
        lastMy = my;

        int wheel = Mouse.getWheelState();
        if (wheel != 0) dist = Math.max(1.5f, Math.min(80f, dist * (float) Math.pow(0.9, Math.signum(wheel))));

        boolean fast = GameKeyboard.isKeyDown(Keyboard.KEY_LSHIFT) || GameKeyboard.isKeyDown(Keyboard.KEY_RSHIFT);
        float speed = (fast ? 18f : 6f) * dt * Math.max(0.5f, dist / 12f);
        float fx = -(float) Math.sin(yaw), fz = -(float) Math.cos(yaw);       // forward on the ground
        float rx = -fz, rz = fx;                                              // right
        if (GameKeyboard.isKeyDown(Keyboard.KEY_W)) { tx += fx * speed; tz += fz * speed; }
        if (GameKeyboard.isKeyDown(Keyboard.KEY_S)) { tx -= fx * speed; tz -= fz * speed; }
        if (GameKeyboard.isKeyDown(Keyboard.KEY_D)) { tx += rx * speed; tz += rz * speed; }
        if (GameKeyboard.isKeyDown(Keyboard.KEY_A)) { tx -= rx * speed; tz -= rz * speed; }
        if (GameKeyboard.isKeyDown(Keyboard.KEY_E)) ty += speed;
        if (GameKeyboard.isKeyDown(Keyboard.KEY_Q)) ty -= speed;
        if (GameKeyboard.isKeyDown(Keyboard.KEY_Z)) fov = Math.max(12f, fov - 30f * dt);
        if (GameKeyboard.isKeyDown(Keyboard.KEY_X)) fov = Math.min(100f, fov + 30f * dt);
    }

    /** The photo camera this frame. */
    static CameraState pose(float far) {
        // never under the ground (the world has nothing to show from below)
        ty = Math.max(GROUND, ty);
        float cp = (float) Math.cos(pitch);
        float ex = tx + (float) Math.sin(yaw) * cp * dist;
        float ey = Math.max(GROUND + 0.35f, ty + (float) Math.sin(pitch) * dist);
        float ez = tz + (float) Math.cos(yaw) * cp * dist;
        return new CameraState(false, ex, ey, ez, tx, ty, tz, fov, 0f, Math.max(0.05f, dist * 0.02f), dist + far);
    }

    /** The point the photo camera looks at (render space), for the falling rain. */
    static float targetX() { return tx; }
    static float targetY() { return ty; }
    static float targetZ() { return tz; }
}

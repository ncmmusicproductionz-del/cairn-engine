/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

/**
 * First-person look angles driven by the mouse. The render thread adds raw mouse movement
 * (it owns the window), so the camera turns in the same frame the mouse moved; the main thread
 * reads the angles to steer the character.
 *
 * Yaw is in game space: 0 = south (+y), PI/2 = east (+x), matching atan2(fx, fy).
 * Pitch is positive looking up, limited to +-85 degrees.
 */
public final class MouseLook {

    private static final float MAX_PITCH = (float) Math.toRadians(85);
    /** Current pitch limits (first person looks almost straight up and down; third person less). */
    private static volatile float minPitch = -MAX_PITCH, maxPitch = MAX_PITCH;

    /** Where the mouse says to look (raw) and the smoothed view that is drawn. */
    private static volatile float yaw, pitch, tYaw, tPitch;
    /** Smoothing time constant in seconds (0 = raw input). */
    private static volatile float tau = 0.012f;
    private static long lastNanos;
    /** Radians per mouse pixel. */
    private static volatile float sensitivity = 0.0022f;
    private static volatile boolean invertY;
    /** True while the mouse is captured and steering the first-person camera. */
    private static volatile boolean active;

    private MouseLook() {}

    public static float yaw() { advance(); return yaw; }

    public static float pitch() { advance(); return pitch; }

    /** Frame-rate independent ease of the drawn view toward the raw mouse aim (removes jitter from uneven frames). */
    private static synchronized void advance() {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.1f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        if (tau <= 0f) { yaw = tYaw; pitch = tPitch; return; }
        float k = 1f - (float) Math.exp(-dt / tau);
        float d = tYaw - yaw;
        if (d > Math.PI) d -= (float) (2 * Math.PI);
        if (d < -Math.PI) d += (float) (2 * Math.PI);
        float y = yaw + d * k;
        if (y > Math.PI) y -= (float) (2 * Math.PI);
        if (y < -Math.PI) y += (float) (2 * Math.PI);
        yaw = y;
        pitch += (tPitch - pitch) * k;
    }

    public static boolean active() { return active; }

    public static void setActive(boolean on) { active = on; }

    /** Main thread: start looking where the character faces (entering first person). */
    public static void reset(float yawRad, float pitchRad) {
        yaw = tYaw = yawRad;
        pitch = tPitch = Math.max(minPitch, Math.min(maxPitch, pitchRad));
    }

    /** Limits for looking down / up (radians); the current pitch is pulled inside them. */
    public static void setPitchLimits(float down, float up) {
        minPitch = Math.max(-MAX_PITCH, Math.min(0f, down));
        maxPitch = Math.min(MAX_PITCH, Math.max(0f, up));
        pitch = Math.max(minPitch, Math.min(maxPitch, pitch));
        tPitch = Math.max(minPitch, Math.min(maxPitch, tPitch));
    }

    /** @param scale 1.0 = default speed */
    public static void configure(float scale, boolean invert, float smoothing) {
        tau = Math.max(0f, Math.min(1f, smoothing)) * 0.06f;
        configure(scale, invert);
    }

    public static void configure(float scale, boolean invert) {
        sensitivity = 0.0022f * Math.max(0.1f, Math.min(5f, scale));
        invertY = invert;
    }

    /** Render thread: raw mouse movement in pixels (x right, y down). */
    public static void addMouse(double dx, double dy) {
        float y = tYaw - (float) dx * sensitivity;  // mouse right turns right (clockwise seen from above)
        if (y > Math.PI) y -= (float) (2 * Math.PI);
        if (y < -Math.PI) y += (float) (2 * Math.PI);
        tYaw = y;
        float p = tPitch + (float) (invertY ? dy : -dy) * sensitivity;
        tPitch = Math.max(minPitch, Math.min(maxPitch, p));
    }

    /** Forward direction in game x/y (unit). */
    public static float forwardX() { return (float) Math.sin(tYaw); }

    public static float forwardY() { return (float) Math.cos(tYaw); }
}

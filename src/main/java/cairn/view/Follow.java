/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

/**
 * The point a perspective camera follows (third person, overview): the character's position
 * through a critically damped spring.
 *
 * Fed straight from the character, a camera repeats every unevenness of the game's movement
 * (frames that move the character a little more or less than the next, animation steps, the
 * position settling on stairs) and the whole world shakes on screen. The spring passes the walk
 * through smoothly and lags a few centimetres at most; it never overshoots. A jump (teleport,
 * a new view, a long pause) puts it straight on the character.
 */
public final class Follow {

    /** Seconds to close most of a gap: short enough that the character stays centred. */
    public static final float SMOOTH_TIME = 0.08f;
    private static final float SNAP_DISTANCE = 2.5f;

    private float x, y, z, vx, vy, vz;
    private boolean init;
    private long lastNs;

    public float x() { return x; }
    public float y() { return y; }
    public float z() { return z; }

    /** Forget the past: the next update starts on the character. */
    public void reset() { init = false; }

    /** Moves towards (tx, ty, tz) over dt seconds; returns this. */
    public Follow update(float tx, float ty, float tz, float dt) {
        long now = System.nanoTime();
        boolean stale = lastNs != 0 && now - lastNs > 300_000_000L;   // not used for a while (another view)
        lastNs = now;
        float dx = tx - x, dy = ty - y, dz = tz - z;
        if (!init || stale || dx * dx + dy * dy + dz * dz > SNAP_DISTANCE * SNAP_DISTANCE || !(dt > 0f) || dt > 0.25f) {
            if (!init || stale || dx * dx + dy * dy + dz * dz > SNAP_DISTANCE * SNAP_DISTANCE) {
                x = tx; y = ty; z = tz;
                vx = vy = vz = 0f;
                init = true;
            }
            return this;
        }
        x = damp(x, tx, 0, dt); vx = lastV;
        y = damp(y, ty, 1, dt); vy = lastV;
        z = damp(z, tz, 2, dt); vz = lastV;
        return this;
    }

    private float lastV;

    /** One axis of the critically damped spring (the usual closed-form step). */
    private float damp(float cur, float target, int axis, float dt) {
        float v = axis == 0 ? vx : axis == 1 ? vy : vz;
        float omega = 2f / SMOOTH_TIME;
        float k = omega * dt;
        float e = 1f / (1f + k + 0.48f * k * k + 0.235f * k * k * k);
        float change = cur - target;
        float temp = (v + omega * change) * dt;
        v = (v - omega * temp) * e;
        float out = target + (change + temp) * e;
        // never overshoot the target
        if ((target - cur > 0f) == (out > target)) { out = target; v = (out - target) / dt; }
        lastV = v;
        return out;
    }
}

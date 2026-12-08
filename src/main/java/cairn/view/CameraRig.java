/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

/**
 * Computes camera poses for each {@link ViewMode} from the followed character, and blends
 * between the previous and current mode when the mode changes (orthographic iso view
 * smoothly opening into perspective, and back). Main thread only.
 */
public final class CameraRig {

    /** One game floor in render units (the game's own 3D level height). */
    public static final float LEVEL_HEIGHT = 2.44949f;
    public static final float EYE_HEIGHT = 1.62f;
    private static final float TRANSITION_SECONDS = 0.6f;
    private static final float OVERVIEW_FOV = 45f;

    private ViewMode mode = ViewMode.OFF;
    private ViewMode previous = ViewMode.OFF;
    private long switchNanos;

    /** Smoothed yaw so the third-person camera doesn't snap with every turn of the character. */
    private float smoothYaw = Float.NaN;
    /** Smoothed third-person boom length (shortens instantly on collision, eases back out). */
    private float boom = Float.NaN;

    /**
     * Answers how far along a straight line (game x/y, one level) the camera can go before a
     * wall: 1 = clear, 0.4 = blocked 40% of the way. Supplied by the host from game data.
     */
    public interface Occluder {
        float clearFraction(float ax, float ay, float bx, float by, int level);
    }

    private Occluder occluder;

    public void setOccluder(Occluder o) { this.occluder = o; }

    public ViewMode mode() { return mode; }

    /** The point third person and overview follow (smoothed; the iso view stays locked to the game). */
    private final Follow follow = new Follow();
    private boolean smoothFollow = true;

    /** Off = the camera sits exactly on the character every frame (the old way; for comparison). */
    public void setSmoothFollow(boolean on) { smoothFollow = on; }

    /** Turn of the iso / overview camera around the player (radians, 0 = the game's angle). */
    private float isoYaw;

    public void setIsoYaw(float rad) { isoYaw = rad; }

    public void setMode(ViewMode m) {
        if (m == mode) return;
        long now = System.nanoTime();
        // Two switches in the same moment (e.g. "iso off" then "first person" from Lua) blend
        // from where the camera really was, not from the in-between mode that was never shown.
        if (now - switchNanos > 50_000_000L || mode == ViewMode.OFF) {
            previous = mode == ViewMode.OFF ? ViewMode.ISO : mode;
        }
        mode = m;
        switchNanos = now;
    }

    /** First-person field of view in degrees; third person and overview derive from it. */
    private float fovFirst = 75f;

    public void setFov(float deg) { fovFirst = Math.max(50f, Math.min(110f, deg)); }

    public float fovFirst() { return fovFirst; }

    /** 0..1 progress of the current transition (1 = settled). */
    public float blend() {
        float t = (System.nanoTime() - switchNanos) / 1e9f / TRANSITION_SECONDS;
        if (t >= 1f) return 1f;
        if (t <= 0f) return 0f;
        return t * t * (3f - 2f * t); // smoothstep
    }

    /** True while something should be drawn (a 3D mode is active, or we're easing back to 2D). */
    public boolean active() {
        return mode != ViewMode.OFF || blend() < 1f;
    }

    public ViewMode previous() { return previous; }

    /**
     * @param px,py,pz  character position in game coords (tiles; pz = level)
     * @param fx,fy     character facing (unit vector in game x/y)
     * @param orthoHalfHeight half the visible height of the game's iso view, in render units
     */
    public CameraState pose(ViewMode m, float px, float py, float pz, float fx, float fy,
                            float orthoHalfHeight, float viewRadius, float dt) {
        float baseY = pz * LEVEL_HEIGHT;
        float yaw = (float) Math.atan2(fx, fy);
        if (Float.isNaN(smoothYaw)) smoothYaw = yaw;
        float k = 1f - (float) Math.exp(-dt * 8f);
        smoothYaw += wrapPi(yaw - smoothYaw) * k;

        switch (m) {
            case FIRST -> {
                float ex = px + fx * 0.12f, ez = py + fy * 0.12f, ey = baseY + EYE_HEIGHT;
                return new CameraState(false, ex, ey, ez, ex + fx, ey - 0.05f, ez + fy,
                        fovFirst, 0f, 0.08f, viewRadius * 1.6f);
            }
            case THIRD -> {
                float sx = (float) Math.sin(smoothYaw), sz = (float) Math.cos(smoothYaw);
                if (!smoothFollow) follow.reset();
                follow.update(px, baseY, py, dt);
                float tx = follow.x(), ty = follow.y() + 1.45f, tz = follow.z();
                // Over the right shoulder: back 3.4, up 0.9, right 0.45. Right = forward x up = (-z, x).
                float rx = -sz, rz = sx;
                float want = 3.4f;
                if (occluder != null) {
                    float bx = tx - sx * want + rx * 0.45f, bz = tz - sz * want + rz * 0.45f;
                    float f = occluder.clearFraction(tx, tz, bx, bz, (int) Math.floor(pz));
                    want = Math.max(0.35f, want * f - 0.25f);
                }
                if (Float.isNaN(boom) || want < boom || dt == 0f) boom = want;
                else boom += (want - boom) * (1f - (float) Math.exp(-dt * 3f));
                float side = 0.45f * Math.min(1f, boom / 3.4f);
                float ex = tx - sx * boom + rx * side, ey = ty + 0.9f * Math.min(1f, 0.4f + boom / 3.4f), ez = tz - sz * boom + rz * side;
                return new CameraState(false, ex, ey, ez, tx + rx * side, ty, tz + rz * side,
                        fovFirst - 10f, 0f, 0.1f, viewRadius * 1.6f);
            }
            case OVERVIEW -> {
                // The iso heading (camera south-east of the player) at 35 degrees down, in
                // perspective. Distance follows the game's zoom so the framing matches the iso view.
                float fov = OVERVIEW_FOV;
                float dist = orthoHalfHeight / (float) Math.tan(Math.toRadians(fov * 0.5)) * 1.1f;
                dist = Math.max(4f, Math.min(30f, dist));
                float h = (float) Math.sin(Math.toRadians(35)) * dist;
                float g = (float) Math.cos(Math.toRadians(35)) * dist / (float) Math.sqrt(2);
                if (!smoothFollow) follow.reset();
                follow.update(px, baseY, py, dt);
                float tx = follow.x(), ty = follow.y() + 0.9f, tz = follow.z();
                float c = (float) Math.cos(isoYaw), s = (float) Math.sin(isoYaw);
                float ox = g * (c - s), oz = g * (s + c);
                return new CameraState(false, tx + ox, ty + h, tz + oz, tx, ty, tz,
                        fov, 0f, 0.1f, dist + viewRadius * 1.6f);
            }
            default -> {
                // The game's isometric angle: camera south-east of the player, 30 degrees up.
                float dist = 80f;
                float h = (float) Math.sin(Math.toRadians(30)) * dist;
                float g = (float) Math.cos(Math.toRadians(30)) * dist / (float) Math.sqrt(2);
                float tx = px, ty = baseY, tz = py;
                float c = (float) Math.cos(isoYaw), s = (float) Math.sin(isoYaw);
                float ox = g * (c - s), oz = g * (s + c);
                return new CameraState(true, tx + ox, ty + h, tz + oz, tx, ty, tz,
                        0f, orthoHalfHeight, 1f, dist + viewRadius * 2f);
            }
        }
    }

    private static float wrapPi(float a) {
        while (a > Math.PI) a -= (float) (2 * Math.PI);
        while (a < -Math.PI) a += (float) (2 * Math.PI);
        return a;
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.view;

import org.joml.Matrix4f;
import org.joml.Vector4f;

/**
 * Camera shake in third person and overview. A character walks (and runs, turns, climbs stairs)
 * with the uneven per-frame steps a game produces (some frames move it 40% more or less than
 * the next); the test projects a fixed point of the world to the screen each frame and measures
 * how much it wobbles (the second difference of its screen position, in pixels): the steady
 * motion of walking cancels out, only shake remains. Compared with the old rigid follow.
 * Also: the camera keeps up (small lag), and a teleport doesn't fly the camera across the map.
 */
public final class CameraShakeTest {
    static int passed, failed;

    public static void main(String[] a) {
        for (ViewMode m : new ViewMode[]{ViewMode.THIRD, ViewMode.OVERVIEW}) {
            double rigid = shake(m, false), smooth = shake(m, true);
            System.out.printf("%s: shake %.3f px/frame rigid, %.3f px/frame smoothed%n", m, rigid, smooth);
            check(m + ": shake at least 4x smaller than the rigid follow", smooth * 4 < rigid, smooth + " vs " + rigid);
            check(m + ": under a fifth of a pixel per frame", smooth < 0.2, smooth);
        }
        // lag while running at 6 tiles per second
        Follow f = new Follow();
        float x = 0, lag = 0;
        for (int i = 0; i < 300; i++) { x += 6f / 60f; f.update(x, 0, 0, 1f / 60f); if (i > 60) lag = Math.max(lag, x - f.x()); }
        check("running: the camera stays within 0.6 tiles of the character", lag < 0.6f, lag);
        check("never overshoots", f.x() <= x + 1e-4f, f.x() + " vs " + x);
        // standing still: settles exactly
        for (int i = 0; i < 120; i++) f.update(x, 0, 0, 1f / 60f);
        check("stopping: settles on the character", Math.abs(f.x() - x) < 1e-3f, x - f.x());
        // teleport
        f.update(x + 50, 0, 0, 1f / 60f);
        check("teleport: the camera jumps with the character", Math.abs(f.x() - (x + 50)) < 1e-4f, f.x());
        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }

    /** Mean |second difference| of a world point's screen position (pixels at 1920x1080). */
    static double shake(ViewMode mode, boolean smoothed) {
        CameraRig rig = new CameraRig();
        rig.setSmoothFollow(smoothed);
        java.util.Random r = new java.util.Random(7);
        float x = 10, y = 10, z = 0, fx = 0.6f, fy = 0.8f;
        float orthoHalf = 1080 * 0.5f * (float) Math.sqrt(2) / 128f;
        double[] prev2 = null, prev1 = null;
        float ax = 0, ay = 0, az = 0;
        double sum = 0;
        int n = 0;
        for (int i = 0; i < 900; i++) {
            float dt = 1f / 60f;
            // uneven steps: 3.2 (walking) or 5.5 (running) tiles/s on average, +-40% frame to frame; a gentle turn
            float speed = (i % 300 < 150 ? 3.2f : 5.5f) * (0.6f + 0.8f * r.nextFloat());
            float ang = (float) Math.atan2(fx, fy) + 0.004f;
            fx = (float) Math.sin(ang); fy = (float) Math.cos(ang);
            x += fx * speed * dt; y += fy * speed * dt;
            if (i > 600 && i < 700) z += 0.01f * (0.5f + r.nextFloat());   // stairs
            CameraState c = rig.pose(mode, x, y, z, fx, fy, orthoHalf, 22, dt);
            // a fixed point of the world near the character, re-picked every half second
            if (i % 30 == 0) { ax = x + fx * 4f + fy * 1f; az = y + fy * 4f - fx * 1f; ay = z * CameraRig.LEVEL_HEIGHT; prev1 = prev2 = null; }
            double[] p = project(c, ax, ay, az);
            if (prev1 != null && prev2 != null && i > 30) {
                double ddx = p[0] - 2 * prev1[0] + prev2[0], ddy = p[1] - 2 * prev1[1] + prev2[1];
                sum += Math.sqrt(ddx * ddx + ddy * ddy);
                n++;
            }
            prev2 = prev1;
            prev1 = p;
        }
        return sum / Math.max(1, n);
    }

    static double[] project(CameraState c, float x, float y, float z) {
        Matrix4f proj = new Matrix4f().setPerspective((float) Math.toRadians(c.fovYDeg()), 1920f / 1080f, c.near(), c.far());
        Matrix4f view = new Matrix4f().setLookAt(c.eyeX(), c.eyeY(), c.eyeZ(), c.targetX(), c.targetY(), c.targetZ(), 0, 1, 0);
        Vector4f v = proj.mul(view).transform(new Vector4f(x, y, z, 1f));
        return new double[]{(v.x / v.w * 0.5 + 0.5) * 1920, (v.y / v.w * 0.5 + 0.5) * 1080};
    }

    static void check(String name, boolean ok, Object detail) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok || detail == null ? "" : " (" + detail + ")"));
    }
}

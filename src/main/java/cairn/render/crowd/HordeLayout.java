/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.crowd;

/**
 * Placement of the synthetic Odin horde. Dependency-free so it can be tested without OpenGL.
 * The same formulas are written into CrowdRenderer's vertex and culling shaders; keep them in sync.
 */
public final class HordeLayout {

    public static final float KEEP_OUT = 1.5f;
    public static final float GOLDEN_ANGLE = 2.3999632f;
    public static final String WALK_SETTING = "odinHordeWalk";
    public static final String FIT_SETTING = "odinHordeFit";

    private HordeLayout() {}

    /** Walk target in GL world space, spiral spacing and inward speed (0 = static spiral). */
    public record Params(float targetX, float targetY, float targetZ, float spacing, float walk) {
        /** The old static spiral, used for real zombies drawn by the crowd. */
        public static Params fixed() { return new Params(0f, 0f, 0f, 0.95f, 0f); }
    }

    /** Spiral spacing that puts the outermost of {@code count} zombies at {@code outer}. */
    public static float spacing(int count, float outer) {
        return outer / (float) Math.sqrt(Math.max(1, count) + 6f);
    }

    /** Visible ground radius, with a margin and a floor for tiny view radii. */
    public static float outerRadius(int viewRadius) {
        return Math.max(8f, viewRadius - 2f);
    }

    /** Matches the GLSL uint hash bit for bit (Java int multiplication wraps the same way). */
    public static float rnd(int id, int seed) {
        int x = id * 4 + seed;
        x ^= x >>> 16;
        x *= 0x7feb352d;
        x ^= x >>> 15;
        x *= 0x846ca68b;
        x ^= x >>> 16;
        return (float) (x & 0xffffff) / 16777216f;
    }

    /** Returns {x, z, yaw} in GL world space for one synthetic horde member. */
    public static float[] place(int id, float time, Params p, float cx, float cz) {
        float k = id + 6f;
        float angle = k * GOLDEN_ANGLE;
        float dirX = (float) Math.cos(angle), dirZ = (float) Math.sin(angle);
        float maxR = p.spacing() * (float) Math.sqrt(k);
        float travel;
        if (p.walk() <= 0f) travel = 0f;
        else travel = time * p.walk() * (0.85f + 0.3f * rnd(id, 3)) + rnd(id, 6) * maxR;
        float r = travel - maxR * (float) Math.floor(travel / maxR);
        float radius = maxR - r + KEEP_OUT;
        float x = cx + dirX * radius + (rnd(id, 0) - 0.5f) * 0.5f;
        float z = cz + dirZ * radius + (rnd(id, 1) - 0.5f) * 0.5f;
        float tx = p.targetX() - x, tz = p.targetZ() - z;
        float yaw = (float) Math.atan2(-tz, tx);
        return new float[]{x, z, yaw};
    }
}

package cairn.render;

import java.util.ArrayList;
import java.util.List;

/**
 * Birds over the land: small dark "M" shapes in loose flocks, wings beating then gliding, wheeling slowly high up
 * around wherever you are. Drawn as thin triangles with Cairn's effect lines (no model files). Out by day in fair
 * weather; home before dark.
 */
final class Birds {
    private Birds() {}

    private static final class Bird { float ox, oy, oz, phase, rate, size; }
    private static final class Flock {
        float cx, cz, height, radius, angle, speed, drift;
        final List<Bird> birds = new ArrayList<>();
    }

    private static final List<Flock> flocks = new ArrayList<>();
    private static final java.util.Random rnd = new java.util.Random(1987);
    private static float time, show;

    /** Moves the flocks on and returns their triangles (7 floats a corner: x y z r g b a), empty when none are out. */
    static float[] frame(float dt, float px, float pz, int period, int weather) {
        time += dt;
        boolean out = period == 0 && weather == 0 && cairn.host.CairnSettings.flag("birds", true);
        show += ((out ? 1f : 0f) - show) * Math.min(1f, dt * 0.5f);          // they leave and come back slowly
        if (show < 0.01f) return new float[0];
        if (flocks.isEmpty()) for (int i = 0; i < 4; i++) flocks.add(newFlock(px, pz));
        float[] v = new float[flocks.size() * 12 * 2 * 4 * 3 * 7];
        int n = 0;
        for (int fi = 0; fi < flocks.size(); fi++) {
            Flock f = flocks.get(fi);
            // a slow circle round a centre that drifts; a flock that falls far behind you comes back in near you
            f.angle += f.speed * dt / f.radius;
            f.cx += (float) Math.cos(f.drift) * dt * 1.2f; f.cz += (float) Math.sin(f.drift) * dt * 1.2f;
            if (Math.hypot(f.cx - px, f.cz - pz) > 160f) { flocks.set(fi, newFlock(px, pz)); continue; }
            float hx = f.cx + (float) Math.cos(f.angle) * f.radius, hz = f.cz + (float) Math.sin(f.angle) * f.radius;
            float hdx = (float) -Math.sin(f.angle), hdz = (float) Math.cos(f.angle);     // the way they fly
            float ground = Ground.at(hx, hz);
            for (Bird b : f.birds) {
                // place in the flock, turned to the way it flies, with a little wander of its own
                float wob = (float) Math.sin(time * 0.7f + b.phase * 3f) * 0.8f;
                float bx = hx + hdx * b.oz + hdz * (b.ox + wob), bz = hz + hdz * b.oz - hdx * (b.ox + wob);
                float by = ground + f.height + b.oy + (float) Math.sin(time * 0.9f + b.phase) * 0.6f;
                n = wings(v, n, bx, by, bz, hdx, hdz, b, show);
            }
        }
        return java.util.Arrays.copyOf(v, n);
    }

    private static Flock newFlock(float px, float pz) {
        Flock f = new Flock();
        double a = rnd.nextDouble() * Math.PI * 2;
        float d = 25f + rnd.nextFloat() * 70f;
        f.cx = px + (float) Math.cos(a) * d; f.cz = pz + (float) Math.sin(a) * d;
        f.height = 14f + rnd.nextFloat() * 22f;
        f.radius = 12f + rnd.nextFloat() * 26f;
        f.speed = (6f + rnd.nextFloat() * 4f) * (rnd.nextBoolean() ? 1 : -1);
        f.angle = rnd.nextFloat() * 6.28f;
        f.drift = rnd.nextFloat() * 6.28f;
        int count = 3 + rnd.nextInt(7);
        for (int i = 0; i < count; i++) {
            Bird b = new Bird();
            b.ox = (rnd.nextFloat() - 0.5f) * 7f; b.oz = -i * 1.4f + rnd.nextFloat(); b.oy = (rnd.nextFloat() - 0.5f) * 2.5f;
            b.phase = rnd.nextFloat() * 6.28f; b.rate = 7f + rnd.nextFloat() * 3f; b.size = 0.55f + rnd.nextFloat() * 0.25f;
            f.birds.add(b);
        }
        return f;
    }

    /** One bird: two wings, each in two pieces bent at the elbow, so from below and afar it reads as an "M". */
    private static int wings(float[] v, int n, float x, float y, float z, float fx, float fz, Bird b, float alpha) {
        // beat a few times, then glide with the wings held up a little
        float cycle = (time * 0.35f + b.phase) % 3f;
        float beat = cycle < 1.4f ? (float) Math.sin(time * b.rate + b.phase) : 0.25f;
        float s = b.size;
        float sx = fz, sz = -fx;                              // the bird's right, level
        float elbowUp = 0.18f + 0.32f * beat, tipDown = -0.10f + 0.40f * beat;
        float[] col = {0.08f, 0.08f, 0.09f, 0.85f * alpha};
        for (int side = -1; side <= 1; side += 2) {
            float ex = x + sx * side * 0.55f * s, ez = z + sz * side * 0.55f * s, ey = y + elbowUp * s;     // the elbow
            float tx = x + sx * side * 1.1f * s - fx * 0.15f * s, tz = z + sz * side * 1.1f * s - fz * 0.15f * s, ty = y + (elbowUp + tipDown) * s;   // the tip
            float w = 0.09f * s;                              // how deep the wing is, front to back
            n = quad(v, n, x, y, z, ex, ey, ez, fx * w, fz * w, col);
            n = quad(v, n, ex, ey, ez, tx, ty, tz, fx * w * 0.7f, fz * w * 0.7f, col);
        }
        return n;
    }
    private static int quad(float[] v, int n, float ax, float ay, float az, float bx, float by, float bz, float dx, float dz, float[] c) {
        float[][] p = {{ax - dx, ay, az - dz}, {bx - dx, by, bz - dz}, {bx + dx, by, bz + dz}, {ax - dx, ay, az - dz}, {bx + dx, by, bz + dz}, {ax + dx, ay, az + dz}};
        for (float[] q : p) { v[n++] = q[0]; v[n++] = q[1]; v[n++] = q[2]; v[n++] = c[0]; v[n++] = c[1]; v[n++] = c[2]; v[n++] = c[3]; }
        return n;
    }
}

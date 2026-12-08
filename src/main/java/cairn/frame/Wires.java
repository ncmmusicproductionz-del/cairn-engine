/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

/**
 * Hanging wires: a wire from one point to another sagging under its own weight (a parabola, which
 * at these sags is the catenary to within a hair), built as two crossed thin ribbons per segment so
 * it shows from every side. Untextured: set the colour and light on the builder first.
 */
public final class Wires {

    private Wires() {}

    /** How far a wire of this span (render units) hangs at its middle. */
    public static float sag(float span) { return 0.05f + 0.022f * span; }

    /** A wire from (ax, ay, az) to (bx, by, bz), r thick. */
    public static void hang(GeometryBuilder geo, float ax, float ay, float az, float bx, float by, float bz, float r) {
        float span = (float) Math.sqrt((bx - ax) * (bx - ax) + (bz - az) * (bz - az));
        float sag = sag(span);
        int segs = Math.max(4, Math.min(14, Math.round(span * 1.2f)));
        float px = ax, py = ay, pz = az;
        // both faces of each ribbon: seen from the far side a one-sided ribbon vanished and the wire broke into dashes
        boolean was = geo.isOneSided();
        geo.oneSided(false);
        for (int s = 1; s <= segs; s++) {
            float t = (float) s / segs;
            float qx = ax + (bx - ax) * t, qz = az + (bz - az) * t;
            float qy = ay + (by - ay) * t - sag * 4f * t * (1f - t);
            segment(geo, px, py, pz, qx, qy, qz, r);
            px = qx; py = qy; pz = qz;
        }
        geo.oneSided(was);
    }

    /** One straight piece: a ribbon standing up and one lying flat, both along the piece. */
    static void segment(GeometryBuilder geo, float x0, float y0, float z0, float x1, float y1, float z1, float r) {
        float dx = x1 - x0, dz = z1 - z0;
        float l = (float) Math.sqrt(dx * dx + dz * dz);
        if (l < 1e-5f) return;
        float sx = -dz / l * r, sz = dx / l * r;          // sideways, level
        geo.quad(x0, y0 - r, z0, x1, y1 - r, z1, x1, y1 + r, z1, x0, y0 + r, z0, -dz / l, 0, dx / l);
        geo.quad(x0 - sx, y0, z0 - sz, x1 - sx, y1, z1 - sz, x1 + sx, y1, z1 + sz, x0 + sx, y0, z0 + sz, 0, 1, 0);
    }
}

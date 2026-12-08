/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.util.HashMap;

/**
 * Painted road lines for the LOD world, read from the game's own line sprites
 * (street_trafficlines): every painted pixel is put back on the ground (the iso view's floor
 * projection, undone), and the line through them gives where the stripe lies on its tile, which
 * way it runs, how wide it is and its colour (white or yellow). So the LOD roads get their lines
 * exactly where the game paints them.
 */
final class Marks {
    private Marks() {}

    /** A stripe in tile-local units (0..1 across the tile): from (u0, v0) to (u1, v1), width, colour (0xRRGGBB). */
    record Shape(float u0, float v0, float u1, float v1, float width, int rgb) {}

    private static final HashMap<Integer, Shape> cache = new HashMap<>();
    private static final Shape NONE = new Shape(0, 0, 0, 0, 0, -1);

    static synchronized Shape of(int gid) {
        if (gid <= 0) return null;
        Shape s = cache.get(gid);
        if (s == null) {
            try {
                s = read(SpriteArt.frame(TileColors.name(gid)));
            } catch (Throwable t) {
                s = null;
            }
            if (s == null) s = NONE;
            cache.put(gid, s);
        }
        return s == NONE ? null : s;
    }

    static Shape read(SpriteArt.Frame f) {
        if (f == null) return null;
        float t = f.w;
        double su = 0, sv = 0, n = 0;
        long r = 0, g = 0, b = 0;
        java.util.ArrayList<float[]> pts = new java.util.ArrayList<>();
        for (int y = 0; y < f.h; y++) for (int x = 0; x < f.w; x++) {
            int c = f.argb[y * f.w + x];
            if ((c >>> 24) < 100) continue;
            // the floor under this pixel: px = w/2 + (u - v) t/2, py = h - (2 - u - v) t/4
            float a = (x + 0.5f - f.w * 0.5f) * 2f / t;           // u - v
            float s = 2f - (f.h - (y + 0.5f)) * 4f / t;          // u + v
            float u = (a + s) * 0.5f, v = (s - a) * 0.5f;
            if (u < -0.1f || v < -0.1f || u > 1.1f || v > 1.1f) continue;
            pts.add(new float[]{u, v});
            su += u; sv += v; n++;
            r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
        }
        if (n < 6) return null;
        float mu = (float) (su / n), mv = (float) (sv / n);
        // the stripe's direction: the main axis of the painted points
        double cuu = 0, cvv = 0, cuv = 0;
        for (float[] p : pts) { float du = p[0] - mu, dv = p[1] - mv; cuu += du * du; cvv += dv * dv; cuv += du * dv; }
        double ang = 0.5 * Math.atan2(2 * cuv, cuu - cvv);
        float dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE, wlo = Float.MAX_VALUE, whi = -Float.MAX_VALUE;
        for (float[] p : pts) {
            float du = p[0] - mu, dv = p[1] - mv;
            float al = du * dx + dv * dy, ac = -du * dy + dv * dx;
            lo = Math.min(lo, al); hi = Math.max(hi, al);
            wlo = Math.min(wlo, ac); whi = Math.max(whi, ac);
        }
        float width = Math.max(0.04f, Math.min(0.35f, whi - wlo));
        int rgb = (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        return new Shape(mu + dx * lo, mv + dy * lo, mu + dx * hi, mv + dy * hi, width, rgb);
    }
}

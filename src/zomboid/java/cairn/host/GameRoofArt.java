/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.api.RoofJob;
import cairn.frame.GeometryBuilder;
import cairn.frame.RoofMesh;
import cairn.frame.TexInfo;

import java.util.HashMap;
import java.util.Map;

/**
 * The game's own roof art on Cairn's 3D roofs.
 *
 * Which way each of a building's roof pictures slopes (rising north, south, east or west, in the
 * bottom, middle or top row) is read from the picture's outline: the game's roof tiles are slopes
 * rising a third of a floor per tile. Every triangle of Cairn's roof is then painted with the
 * picture that slopes the same way, unwarped onto the slope, so the roofs wear the game's tiles in
 * every view, the iso view included. (Also the base of the Cairn360 Vanilla Roofs add-on.)
 */
final class GameRoofArt {

    /** Rise of every game roof slope: a third of a floor per tile. */
    static final float RISE = 1f / 3f;
    /** Pictures must match a slope this well to be used. */
    static final float MIN_FIT = 0.8f;

    /** How a roof picture lies: rising toward dir ('N', 'S', 'E', 'W'), base and rise in floors. */
    record Fit(char dir, float base, float rise, float score) {}

    private final Map<String, Fit> fits = new HashMap<>();
    private boolean warnedNoMask;

    void reset() { fits.clear(); }

    /** A surface painting the building's roof art, or null when none of its pictures is a plain slope (or loaded yet). */
    RoofMesh.Surface surface(RoofJob j) {
        Map<Character, String> best = new HashMap<>();
        Map<Character, Float> score = new HashMap<>();
        for (String s : j.roofSprites()) {
            Fit f = fit(j, s);
            if (f == null || f.score < MIN_FIT) continue;
            if (f.score > score.getOrDefault(f.dir, 0f)) { score.put(f.dir, f.score); best.put(f.dir, s); }
        }
        if (best.isEmpty()) return null;
        Map<Character, TexInfo> art = new HashMap<>();
        for (Map.Entry<Character, String> e : best.entrySet()) {
            TexInfo t = j.art(e.getValue());
            if (t != null && t.glId() != 0) art.put(e.getKey(), t);
        }
        if (art.isEmpty()) return null;
        return new Surface(j, best, art, j.levelHeight());
    }

    /** Draws each roof triangle with the game roof picture that slopes the same way. */
    private final class Surface implements RoofMesh.Surface {
        private final RoofJob j;
        private final Map<Character, String> sprite;
        private final Map<Character, TexInfo> art;
        private final float H;
        private final Map<Long, float[]> lights = new HashMap<>();

        Surface(RoofJob j, Map<Character, String> sprite, Map<Character, TexInfo> art, float H) {
            this.j = j; this.sprite = sprite; this.art = art; this.H = H;
        }

        @Override
        public void triangle(GeometryBuilder g, float ax, float ay, float az, float bx, float by, float bz,
                             float cx, float cy, float cz, float nx, float ny, float nz) {
            // the slope rises against the way its normal leans
            float hx = -nx, hz = -nz;
            char dir;
            if (Math.abs(hx) < 0.05f && Math.abs(hz) < 0.05f) dir = 'F';
            else if (Math.abs(hz) >= Math.abs(hx)) dir = hz < 0 ? 'N' : 'S';
            else dir = hx > 0 ? 'E' : 'W';
            char use = pick(dir);
            TexInfo t = art.get(use);
            Fit f = fits.get(sprite.get(use));
            int tx = (int) Math.floor((ax + bx + cx) / 3f), ty = (int) Math.floor((az + bz + cz) / 3f);
            float[] l = light(tx, ty);
            g.texture(t).color(1, 1, 1).light(l[0], l[1], l[2]);
            float[] a = uv(t, f, dir, ax - tx, az - ty), b = uv(t, f, dir, bx - tx, bz - ty), c = uv(t, f, dir, cx - tx, cz - ty);
            g.triUV(ax, ay, az, a[0], a[1], bx, by, bz, b[0], b[1], cx, cy, cz, c[0], c[1], nx, ny, nz);
        }

        /** The picture for a slope rising toward dir: one that rises the same way, else the closest. */
        private char pick(char dir) {
            if (dir == 'F') dir = 'N';
            if (art.containsKey(dir)) return dir;
            char same = (dir == 'N' || dir == 'S') ? (dir == 'N' ? 'S' : 'N') : (dir == 'E' ? 'W' : 'E');
            if (art.containsKey(same)) return same;
            if (dir == 'N' || dir == 'S') return art.containsKey('W') ? 'W' : art.keySet().iterator().next();
            return art.containsKey('N') ? 'N' : art.keySet().iterator().next();
        }

        private float[] light(int x, int y) {
            long k = ((long) x << 32) ^ (y & 0xFFFFFFFFL);
            float[] l = lights.get(k);
            if (l == null) {
                l = j.lightAt(x, y, j.level() + 1);
                if (l == null) l = new float[]{1, 1, 1};
                lights.put(k, l);
            }
            return l;
        }

        /**
         * Atlas uv of the point (lx, ly) of a tile (0..1 each) on a slope rising toward dir, taken
         * from the picture whose slope is fit: the same spot of the slope (along it, up it).
         */
        private float[] uv(TexInfo t, Fit f, char dir, float lx, float ly) {
            float s, u;      // s = across the slope, u = up it (0 at the low edge)
            switch (dir) {
                case 'S' -> { u = ly; s = 1 - lx; }
                case 'E' -> { u = lx; s = ly; }
                case 'W' -> { u = 1 - lx; s = 1 - ly; }
                default -> { u = 1 - ly; s = lx; }    // N and flat
            }
            // keep inside the picture's outline (its edge pixels are dark lines and fades)
            s = Math.max(0.01f, Math.min(0.99f, s));
            u = Math.max(0.01f, Math.min(0.99f, u));
            float pu, pv;    // tile-local spot in the picture's own tile
            switch (f.dir) {
                case 'S' -> { pu = 1 - s; pv = u; }
                case 'E' -> { pu = u; pv = s; }
                case 'W' -> { pu = 1 - u; pv = 1 - s; }
                default -> { pu = s; pv = 1 - u; }
            }
            float h = (f.base + f.rise * u) * H;
            float px = t.px(pu, pv), py = t.py(pu, pv, h, H);
            return new float[]{t.s(px), t.t(py)};
        }
    }

    /** How the sprite's picture lies, from its outline (cached). Null when it isn't a plain slope. */
    Fit fit(RoofJob j, String sprite) {
        if (fits.containsKey(sprite)) return fits.get(sprite);
        TexInfo t = j.art(sprite);
        if (t == null) return null;      // not loaded yet: try again later (not cached)
        Fit f = fit(t, (px, py) -> j.opaque(sprite, px, py), j.levelHeight());
        if (f == null && !warnedNoMask) {
            boolean any = false;
            for (int y = 0; y < (int) t.hOrig() && !any; y += 4) for (int x = 0; x < (int) t.wOrig() && !any; x += 4) any = j.opaque(sprite, x, y);
            if (!any) {
                warnedNoMask = true;
                CairnHost.log("roofs: the game gave no outline for roof picture " + sprite + "; Cairn's own roof texture is used where that happens");
            }
        }
        fits.put(sprite, f);
        return f;
    }

    interface Opaque { boolean at(int px, int py); }

    /** For tests: the fit of a picture given its outline. */
    static Fit fitImage(TexInfo t, Opaque op, float H) { return fit(t, op, H); }

    /** Best slope for a picture: rising N, S, E or W a third of a floor per tile, in one of the rows. */
    static Fit fit(TexInfo t, Opaque op, float H) {
        int W = Math.round(t.wOrig()), Hh = Math.round(t.hOrig());
        if (W <= 0 || Hh <= 0) return null;
        int step = Math.max(1, W / 64);
        // the picture's opaque pixels, sampled
        int gw = W / step, gh = Hh / step;
        boolean[] on = new boolean[gw * gh];
        int count = 0;
        for (int y = 0; y < gh; y++) for (int x = 0; x < gw; x++) {
            boolean o = op.at(x * step + step / 2, y * step + step / 2);
            on[y * gw + x] = o;
            if (o) count++;
        }
        if (count < 8) return null;
        Fit best = null;
        for (char d : new char[]{'N', 'W', 'S', 'E'}) {
            for (int bi = 0; bi <= 6; bi++) {
                float base = bi / 6f;
                float[][] q = new float[4][];
                float[][] corners = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
                for (int k = 0; k < 4; k++) {
                    float u = corners[k][0], v = corners[k][1];
                    float up = switch (d) { case 'N' -> 1 - v; case 'S' -> v; case 'E' -> u; default -> 1 - u; };
                    q[k] = new float[]{t.px(u, v), t.py(u, v, (base + RISE * up) * H, H)};
                }
                int inter = 0, union = 0;
                for (int y = 0; y < gh; y++) for (int x = 0; x < gw; x++) {
                    boolean in = inside(q, x * step + step * 0.5f, y * step + step * 0.5f);
                    boolean o = on[y * gw + x];
                    if (in && o) inter++;
                    if (in || o) union++;
                }
                float sc = union == 0 ? 0 : inter / (float) union;
                if (best == null || sc > best.score) best = new Fit(d, base, RISE, sc);
            }
        }
        return best;
    }

    private static boolean inside(float[][] q, float x, float y) {
        boolean pos = false, neg = false;
        for (int i = 0; i < 4; i++) {
            float[] a = q[i], b = q[(i + 1) % 4];
            float c = (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]);
            if (c > 0) pos = true; else if (c < 0) neg = true;
            if (pos && neg) return false;
        }
        return true;
    }
}

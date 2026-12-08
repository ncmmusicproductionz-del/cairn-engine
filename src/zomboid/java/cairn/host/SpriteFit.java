/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.TexInfo;
import zombie.core.textures.Texture;

import java.util.IdentityHashMap;
import java.util.Map;

/**
 * A 3D shape for sprites nothing else gives a model: fitted to the sprite's own picture.
 *
 * Such a sprite used to become a box the size of the whole tile, as tall as the art. It looks
 * right in the iso view (the picture is projected onto it), but from any other angle a stool is
 * a crate, a thin post is a wall, and the shadows are tile-sized. Here the box is fitted instead:
 * its footprint and height are searched so that its iso outline covers the sprite's opaque
 * pixels (from the game's own pixel mask) with as little empty space as possible. The picture is
 * still projected onto it, so the iso view looks the same; in third person and in the shadows
 * the object has its real size and position on the tile.
 *
 * Works for every sprite, the game's and other mods', with no files. Each sprite is fitted once
 * (about a millisecond) and remembered; a few per frame at most, the rest on later rebuilds.
 *
 * Main thread.
 */
public final class SpriteFit {

    private SpriteFit() {}

    /**
     * Fitted shape in tile-local units: u0, u1, v0, v1 (0..1 across the tile), height (render units).
     * Two-part shapes (experiment "xArtShapes"): the box above runs from the floor to {@code split},
     * and a second box with footprint tu0..tu1 x tv0..tv1 from {@code split} to {@code height}
     * (a post with a sign on it, a table on its legs, a mailbox on its stake). split = 0: one box.
     */
    public record Box(float u0, float u1, float v0, float v1, float height,
                      float split, float tu0, float tu1, float tv0, float tv1) {
        public Box(float u0, float u1, float v0, float v1, float height) { this(u0, u1, v0, v1, height, 0f, u0, u1, v0, v1); }

        public boolean twoPart() { return split > 0f; }
    }

    private static final Box NO_FIT = new Box(0, 1, 0, 1, -1);
    private static final Map<Texture, Box> cache = new IdentityHashMap<>();
    private static int fitsThisFrame;
    static int fitted, rejected;

    static void beginFrame() { fitsThisFrame = 0; }

    static void reset() { cache.clear(); }

    /** This sprite has been fitted (or found unfittable): {@link #of} answers for good. */
    static boolean known(Texture tex) { return tex != null && cache.containsKey(tex); }

    /** Two-part shapes (experiment): the setting the cached fits were made with. */
    private static boolean twoParts, cachedTwo;

    /** The fitted box, or null: use the whole tile (no mask, a poor fit, or not fitted yet this frame). */
    static Box of(Texture tex, TexInfo t, float levelHeight) {
        if (tex == null || t == null || !CairnSettings.flag("fitBoxes", true)) return null;
        twoParts = CairnSettings.flag("xArtShapes", true);
        if (twoParts != cachedTwo) { cache.clear(); cachedTwo = twoParts; }
        Box b = cache.get(tex);
        if (b == null) {
            if (fitsThisFrame >= 3) return null;
            fitsThisFrame++;
            try {
                b = fit(tex, t, levelHeight);
            } catch (Throwable e) {
                b = null;
            }
            if (b == null) { b = NO_FIT; rejected++; } else fitted++;
            cache.put(tex, b);
        }
        return b == NO_FIT ? null : b;
    }

    // ------------------------------------------------------------------ the fit

    /** The sprite's opaque pixels, in frame pixel coordinates. */
    public interface Mask { boolean at(int x, int y); }

    private static Box fit(Texture tex, TexInfo t, float H) {
        if (tex.getMask() == null) return null;
        return fit(tex::isMaskSet, t, H, twoParts);
    }

    /** One box (public for the tests, which feed it the alpha of exported sprite art). */
    public static Box fit(Mask mask, TexInfo t, float H) { return fit(mask, t, H, false); }

    /** The fit itself; {@code two}: also try a shape in two parts, one above the other. */
    public static Box fit(Mask mask, TexInfo t, float H, boolean two) {
        // The tallest a box could need: its top at the art's top row, its front at the tile's south
        // corner (a full-tile box needs less, contentHeight; a pole in the middle of its tile more).
        // (with the experiment off, the fit stays exactly as it was: full-tile height limit, no extra terms)
        float hmax = Math.max(0.05f, Math.min(two ? (t.hOrig() - t.offY()) / t.pxPerHeight(H) : t.contentHeight(H), H * 2.5f));
        int x0 = (int) Math.floor(t.offX()), y0 = (int) Math.floor(t.offY());
        int w = (int) Math.ceil(t.w()), h = (int) Math.ceil(t.h());
        if (w < 4 || h < 4) return null;
        int step = Math.max(1, Math.round(Math.max(w, h) / 40f));
        int nx = (w + step - 1) / step, ny = (h + step - 1) / step;
        float[] px = new float[nx * ny], py = new float[nx * ny];
        boolean[] on = new boolean[nx * ny];
        int n = 0, opaque = 0;
        for (int j = 0; j < ny; j++) {
            for (int i = 0; i < nx; i++) {
                int fx = x0 + i * step + step / 2, fy = y0 + j * step + step / 2;
                px[n] = fx + 0.5f;
                py[n] = fy + 0.5f;
                on[n] = mask.at(fx, fy);
                if (on[n]) opaque++;
                n++;
            }
        }
        if (opaque < 12) return null;
        Eval ev = new Eval(t, H, px, py, on, n, opaque);
        ev.opaqueArea = opaque * (float) step * step;
        ev.shaped = two;

        float[] p = {0f, 1f, 0f, 1f, hmax};
        float best = ev.cost(p);
        float full = best;
        for (float s : new float[]{0.12f, 0.06f, 0.03f}) {
            boolean better = true;
            int guard = 0;
            while (better && guard++ < 40) {
                better = false;
                for (int k = 0; k < 5; k++) {
                    for (int sign = -1; sign <= 1; sign += 2) {
                        float old = p[k];
                        float d = k == 4 ? s * hmax : s;
                        p[k] = old + sign * d;
                        if (valid(p, hmax)) {
                            float c = ev.cost(p);
                            if (c < best - 1e-4f) { best = c; better = true; continue; }
                        }
                        p[k] = old;
                    }
                }
            }
        }
        float vol = (p[1] - p[0]) * (p[3] - p[2]) * (p[4] / hmax);
        Box one = null;
        if (vol <= 0.85f && best < full) {
            // keep it only when it covers the picture: checked again pixel by pixel (thin parts can
            // fall between the samples)
            ev.hull(p);
            if (covers(mask, ev, x0, y0, w, h)) one = new Box(p[0], p[1], p[2], p[3], p[4]);
        }
        if (!two) return one;

        // Two parts: a lower box from the floor to the split and an upper box from there to the
        // top, each with its own footprint, starting from the one box (or the whole tile).
        float[] q = one != null ? new float[]{p[0], p[1], p[2], p[3], p[4] * 0.5f, p[0], p[1], p[2], p[3], p[4]}
                : new float[]{0f, 1f, 0f, 1f, hmax * 0.5f, 0f, 1f, 0f, 1f, hmax};
        float start = one != null ? best : full;
        float best2 = ev.cost2(q);
        for (float s : new float[]{0.12f, 0.06f, 0.03f}) {
            boolean better = true;
            int guard = 0;
            while (better && guard++ < 40) {
                better = false;
                for (int k = 0; k < 10; k++) {
                    for (int sign = -1; sign <= 1; sign += 2) {
                        float old = q[k];
                        float d = (k == 4 || k == 9) ? s * hmax : s;
                        q[k] = old + sign * d;
                        if (valid2(q, hmax)) {
                            float c = ev.cost2(q);
                            if (c < best2 - 1e-4f) { best2 = c; better = true; continue; }
                        }
                        q[k] = old;
                    }
                }
            }
        }
        // worth it only when clearly closer to the picture than one box, and the parts differ
        float diff = Math.abs(q[0] - q[5]) + Math.abs(q[1] - q[6]) + Math.abs(q[2] - q[7]) + Math.abs(q[3] - q[8]);
        if (best2 < start * 0.8f && diff > 0.12f) {
            ev.hull2(q);
            if (covers(mask, ev, x0, y0, w, h)) return new Box(q[0], q[1], q[2], q[3], q[9], q[4], q[5], q[6], q[7], q[8]);
        }
        return one;
    }

    private static boolean covers(Mask mask, Eval ev, int x0, int y0, int w, int h) {
        int all = 0, hit = 0;
        for (int y = y0; y < y0 + h; y++)
            for (int x = x0; x < x0 + w; x++) {
                if (!mask.at(x, y)) continue;
                all++;
                if (ev.inside(x + 0.5f, y + 0.5f)) hit++;
            }
        return all > 0 && hit >= 0.97f * all;
    }

    private static boolean valid2(float[] q, float hmax) {
        for (int b = 0; b < 2; b++) {
            int o = b * 5;
            if (!(q[o] >= 0f && q[o + 1] <= 1f && q[o + 2] >= 0f && q[o + 3] <= 1f
                    && q[o + 1] - q[o] >= 0.06f && q[o + 3] - q[o + 2] >= 0.06f)) return false;
        }
        return q[4] >= 0.04f && q[9] >= q[4] + 0.04f && q[9] <= hmax + 1e-4f;
    }

    private static boolean valid(float[] p, float hmax) {
        return p[0] >= 0f && p[1] <= 1f && p[2] >= 0f && p[3] <= 1f
                && p[1] - p[0] >= 0.08f && p[3] - p[2] >= 0.08f
                && p[4] >= 0.04f && p[4] <= hmax + 1e-4f;
    }

    /** Scores a box against the sprite's sampled mask. */
    private static final class Eval {
        final TexInfo t;
        final float H;
        final float[] px, py;
        final boolean[] on;
        final int n, opaque;
        /** Pixels the picture covers (about). */
        float opaqueArea = 1f;
        /** The experiment's extra terms (outline area, standing on the floor). */
        boolean shaped;
        final float[] hx = new float[8], hy = new float[8];
        final float[] cx = new float[9], cy = new float[9];
        int hn;
        /** The upper part's outline (two-part shapes); bn = 0 while there is none. */
        final float[] bx = new float[9], by = new float[9];
        int bn;

        Eval(TexInfo t, float H, float[] px, float[] py, boolean[] on, int n, int opaque) {
            this.t = t; this.H = H; this.px = px; this.py = py; this.on = on; this.n = n; this.opaque = opaque;
        }

        /** 6 x (missed opaque fraction) + (empty samples inside the outline, as a fraction of the samples). */
        float cost(float[] p) {
            hull(p);
            int missed = 0, empty = 0;
            for (int i = 0; i < n; i++) {
                boolean in = inside(px[i], py[i]);
                if (on[i]) { if (!in) missed++; } else if (in) empty++;
            }
            return 6f * missed / opaque + (float) empty / n + (shaped ? spare(missed, area(cx, cy, hn)) + stand(p[1], p[3]) : 0f);
        }

        /**
         * Things stand on the floor: the box's front corner on the floor should be drawn at the art's
         * lowest row. Without this a box further back and taller covers the picture just as well
         * (the iso view can't tell them apart), and posts and buckets came out tall and far back.
         */
        /**
         * The outline's area beyond the picture, as a share of the picture: samples only cover the
         * picture's rectangle, so without this a thin post could hide in a big box behind it.
         */
        float spare(int missed, float hullArea) {
            float covered = opaqueArea * (opaque - missed) / opaque;
            return 0.5f * Math.max(0f, hullArea - covered) / opaqueArea;
        }

        private static float area(float[] x, float[] y, int m) {
            if (m < 3) return 0f;
            float a = 0f;
            for (int i = 0; i < m; i++) {
                int j = i + 1 == m ? 0 : i + 1;
                a += x[i] * y[j] - x[j] * y[i];
            }
            return Math.abs(a) * 0.5f;
        }

        float stand(float u1, float v1) {
            float d = Math.abs(t.py(u1, v1, 0f, H) - t.contentBottom()) / t.tilePx();
            return 0.6f * d;
        }

        /** cost for a two-part shape: q = lower u0 u1 v0 v1 split, upper u0 u1 v0 v1 top. */
        float cost2(float[] q) {
            hull2(q);
            int missed = 0, empty = 0;
            for (int i = 0; i < n; i++) {
                boolean in = inside(px[i], py[i]);
                if (on[i]) { if (!in) missed++; } else if (in) empty++;
            }
            return 6f * missed / opaque + (float) empty / n + (shaped ? spare(missed, area(cx, cy, hn) + area(bx, by, bn)) + stand(q[1], q[3]) : 0f);
        }

        void hull2(float[] q) {
            hullOf(q[5], q[6], q[7], q[8], q[4], q[9]);
            bn = hn;
            for (int i = 0; i < hn; i++) { bx[i] = cx[i]; by[i] = cy[i]; }
            hullOf(q[0], q[1], q[2], q[3], 0f, q[4]);
        }

        float coverage(float[] p) {
            hull(p);
            int hit = 0;
            for (int i = 0; i < n; i++) if (on[i] && inside(px[i], py[i])) hit++;
            return (float) hit / opaque;
        }

        void hull(float[] p) {
            bn = 0;
            hullOf(p[0], p[1], p[2], p[3], 0f, p[4]);
        }

        private void hullOf(float u0, float u1, float v0, float v1, float h0, float h1) {
            int k = 0;
            for (int a = 0; a < 2; a++)
                for (int b = 0; b < 2; b++)
                    for (int c = 0; c < 2; c++) {
                        float u = a == 0 ? u0 : u1, v = b == 0 ? v0 : v1, hh = c == 0 ? h0 : h1;
                        hx[k] = t.px(u, v);
                        hy[k] = t.py(u, v, hh, H);
                        k++;
                    }
            // convex hull (monotone chain) of the 8 corners
            Integer[] idx = {0, 1, 2, 3, 4, 5, 6, 7};
            java.util.Arrays.sort(idx, (i, j) -> hx[i] != hx[j] ? Float.compare(hx[i], hx[j]) : Float.compare(hy[i], hy[j]));
            int m = 0;
            float[] ox = new float[16], oy = new float[16];
            for (int q = 0; q < 8; q++) {
                int i = idx[q];
                while (m >= 2 && cross(ox[m - 2], oy[m - 2], ox[m - 1], oy[m - 1], hx[i], hy[i]) <= 0) m--;
                ox[m] = hx[i]; oy[m] = hy[i]; m++;
            }
            int lower = m + 1;
            for (int q = 6; q >= 0; q--) {
                int i = idx[q];
                while (m >= lower && cross(ox[m - 2], oy[m - 2], ox[m - 1], oy[m - 1], hx[i], hy[i]) <= 0) m--;
                ox[m] = hx[i]; oy[m] = hy[i]; m++;
            }
            hn = Math.min(9, m - 1);
            for (int i = 0; i < hn; i++) { cx[i] = ox[i]; cy[i] = oy[i]; }
        }

        private static float cross(float ax, float ay, float bx, float by, float qx, float qy) {
            return (bx - ax) * (qy - ay) - (by - ay) * (qx - ax);
        }

        boolean inside(float x, float y) {
            return in(cx, cy, hn, x, y) || (bn >= 3 && in(bx, by, bn, x, y));
        }

        private static boolean in(float[] hx, float[] hy, int m, float x, float y) {
            if (m < 3) return false;
            for (int i = 0; i < m; i++) {
                int j = i + 1 == m ? 0 : i + 1;
                if (cross(hx[i], hy[i], hx[j], hy[j], x, y) < 0) return false;
            }
            return true;
        }
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.TexInfo;
import zombie.core.textures.Texture;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * A real shape for every sprite that has no model, worked out from its own picture.
 *
 * Three kinds:
 *  - FLAT: the picture is one floor diamond lifted off the floor (the flat tops of the game's
 *    roofs sit a third or two thirds of a storey up). A level slab at that height.
 *  - WIRES: the picture is one to four thin lines along the tile's axes (overhead power and
 *    phone cables). Each becomes a thin cable at the height and place it is drawn.
 *  - CARVED: anything else. The box SpriteFit fits to the picture is cut into small cells and
 *    every cell whose spot in the iso picture is empty is carved away (the "visual hull" seen
 *    from the game's camera): a table keeps its legs and loses the block under its top, a lamp
 *    is a pole and a shade, a chair has the gap under its seat. The picture is projected onto
 *    it, so the iso view looks exactly as before; turned, it has its real outline instead of a
 *    crate's.
 *
 * Works for every sprite (the game's and other mods') with no files; each sprite is worked out
 * once (well under a millisecond) and remembered. Main thread.
 */
public final class SpriteCarve {

    private SpriteCarve() {}

    public enum Kind { FLAT, WIRES, CARVED }

    /**
     * Tile-local shape: u across the tile (x), v down it (y), h up from its floor (render units).
     * FLAT: {@code lift}. WIRES: {@code data} holds segments (u0, h0, v0, u1, h1, v1). CARVED:
     * {@code data} holds quads (4 corners of u, h, v, then the normal: 15 floats each).
     */
    public record Shape(Kind kind, float lift, float[] data, int count) {}

    private static final Shape NONE = new Shape(null, 0, null, 0);
    /** Worked-out shapes (NONE = nothing sensible), filled in by the shaping thread. */
    private static final Map<Texture, Shape> cache = java.util.Collections.synchronizedMap(new IdentityHashMap<>());
    /** Sprites waiting for, or being shaped on, the shaping thread. */
    private static final java.util.Set<Texture> queued = java.util.Collections.newSetFromMap(java.util.Collections.synchronizedMap(new IdentityHashMap<>()));
    private static volatile int generation;
    static volatile int carved, flats, wires;

    /**
     * Shaping runs on a thread of its own (a sprite takes up to a few milliseconds): the game's
     * frame never waits for it. Until a sprite's shape is ready it keeps its fitted box; the next
     * rebuild of the 3D world picks the shape up.
     */
    private static final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread th = new Thread(r, "cairn-carve");
        th.setDaemon(true);
        th.setPriority(Thread.MIN_PRIORITY);
        return th;
    });

    static void beginFrame() { }

    static void reset() {
        generation++;
        cache.clear();
        queued.clear();
    }

    /** Pixels of the sprite's frame (true = opaque). */
    public interface Mask { boolean at(int x, int y); }

    /** The shape for this sprite, or null (no mask, nothing sensible, or not worked out yet). Main thread. */
    static Shape of(Texture tex, TexInfo t, float levelHeight, SpriteFit.Box fit) {
        if (tex == null || t == null || tex.getMask() == null) return null;
        Shape s = cache.get(tex);
        if (s != null) return s == NONE ? null : s;
        if (queued.size() < 4096 && queued.add(tex)) {
            int gen = generation;
            try {
                worker.execute(() -> {
                    Shape r;
                    try {
                        r = make(tex::isMaskSet, t, levelHeight, fit);
                    } catch (Throwable e) {
                        r = null;
                    }
                    if (gen != generation) return;          // the world was reset meanwhile
                    if (r == null) r = NONE;
                    else if (r.kind == Kind.FLAT) flats++;
                    else if (r.kind == Kind.WIRES) wires++;
                    else carved++;
                    cache.put(tex, r);
                    queued.remove(tex);
                });
            } catch (java.util.concurrent.RejectedExecutionException e) {
                queued.remove(tex);
            }
        }
        return null;
    }

    /** Public for the tests (they feed it the alpha of exported sprite art). */
    public static Shape make(Mask m, TexInfo t, float H, SpriteFit.Box fit) {
        Shape s = flat(m, t, H);
        if (s != null) return s;
        s = wires(m, t, H);
        if (s != null) return s;
        return carve(m, t, H, fit);
    }

    // ------------------------------------------------------------------ flat, lifted

    private static Shape flat(Mask m, TexInfo t, float H) {
        float T = t.tilePx();
        float tol = Math.max(3f, T * 0.04f);
        if (t.w() < T * 0.9f || Math.abs(t.h() - T * 0.5f) > tol) return null;
        float lift = (t.hOrig() - (t.offY() + t.h())) / t.pxPerHeight(H);
        if (lift < 0.04f || lift > H * 2.5f) return null;
        // a diamond: its middle and its four points are solid, the corners of its box are empty
        float x0 = t.offX(), y0 = t.offY(), x1 = x0 + t.w() - 1, y1 = y0 + t.h() - 1, cx = (x0 + x1) * 0.5f, cy = (y0 + y1) * 0.5f;
        float in = Math.max(3f, T * 0.05f);
        if (!m.at(Math.round(cx), Math.round(cy))) return null;
        if (!m.at(Math.round(x0 + in), Math.round(cy)) || !m.at(Math.round(x1 - in), Math.round(cy))) return null;
        if (!m.at(Math.round(cx), Math.round(y0 + in * 0.5f)) || !m.at(Math.round(cx), Math.round(y1 - in * 0.5f))) return null;
        int corners = 0;
        if (m.at(Math.round(x0 + in), Math.round(y0 + in * 0.5f))) corners++;
        if (m.at(Math.round(x1 - in), Math.round(y0 + in * 0.5f))) corners++;
        if (m.at(Math.round(x0 + in), Math.round(y1 - in * 0.5f))) corners++;
        if (m.at(Math.round(x1 - in), Math.round(y1 - in * 0.5f))) corners++;
        if (corners > 0) return null;
        return new Shape(Kind.FLAT, lift, null, 0);
    }

    // ------------------------------------------------------------------ wires

    private static Shape wires(Mask m, TexInfo t, float H) {
        float T = t.tilePx();
        int x0 = (int) Math.floor(t.offX()), y0 = (int) Math.floor(t.offY());
        int w = (int) Math.ceil(t.w()), h = (int) Math.ceil(t.h());
        if (w < T * 0.3f || w * h > 200_000) return null;
        boolean[] on = new boolean[w * h];
        int opaque = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (m.at(x0 + x, y0 + y)) { on[y * w + x] = true; opaque++; }
        if (opaque < 12 || opaque > w * h * 0.2f) return null;
        int[] comp = new int[w * h];
        int[] stack = new int[w * h];
        ArrayList<float[]> segs = new ArrayList<>();
        int label = 0;
        for (int start = 0; start < w * h; start++) {
            if (!on[start] || comp[start] != 0) continue;
            label++;
            if (label > 6) return null;
            // gather the piece (8-connected)
            int sp = 0, n = 0;
            stack[sp++] = start;
            comp[start] = label;
            double sx = 0, sy = 0, sxx = 0, sxy = 0;
            int minX = w, maxX = -1;
            int[] colCount = new int[w];
            float[] colY = new float[w];
            while (sp > 0) {
                int p = stack[--sp];
                int px = p % w, py = p / w;
                n++;
                sx += px; sy += py; sxx += (double) px * px; sxy += (double) px * py;
                minX = Math.min(minX, px); maxX = Math.max(maxX, px);
                colCount[px]++;
                colY[px] += py;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int qx = px + dx, qy = py + dy;
                        if (qx < 0 || qy < 0 || qx >= w || qy >= h) continue;
                        int q = qy * w + qx;
                        if (on[q] && comp[q] == 0) { comp[q] = label; stack[sp++] = q; }
                    }
            }
            if (n < 6) continue;                                   // a stray pixel
            int span = maxX - minX;
            if (span < T * 0.2f) {
                if (n < 40) continue;                              // a short piece of a broken cable
                return null;
            }
            for (int x = minX; x <= maxX; x++) if (colCount[x] > 6) return null;   // thick: not a cable
            double den = n * sxx - sx * sx;
            if (den <= 0) return null;
            double slope = (n * sxy - sx * sy) / den;
            boolean alongU = Math.abs(slope - 0.5) < 0.14, alongV = Math.abs(slope + 0.5) < 0.14;
            boolean across = Math.abs(slope) < 0.08;           // level on screen: corner to corner across the tile
            if (!alongU && !alongV && !across) return null;
            float xl = minX + x0 + 0.5f, xr = maxX + x0 + 0.5f;
            float yl = colY[minX] / colCount[minX] + y0 + 0.5f, yr = colY[maxX] / colCount[maxX] + y0 + 0.5f;
            float half = T * 0.5f, W2 = t.wOrig() * 0.5f;
            float len = (xr - xl) / half;
            float u0, v0, u1, v1;
            if (across) {
                // through the middle of the tile (u + v = 1), from its west corner toward its east one
                u0 = (1f + (xl - W2) / half) * 0.5f; v0 = 1f - u0;
                u1 = (1f + (xr - W2) / half) * 0.5f; v1 = 1f - u1;
            } else if (alongV) {
                // x falls as v grows: the right end is the north one
                float vR = 0.5f - len * 0.5f, vL = 0.5f + len * 0.5f;
                float u = (xr - W2) / half + vR;
                u0 = u; v0 = vL; u1 = u; v1 = vR;                    // (u0, v0) = left end
            } else {
                float uL = 0.5f - len * 0.5f, uR = 0.5f + len * 0.5f;
                float v = uL - (xl - W2) / half;
                u0 = uL; v0 = v; u1 = uR; v1 = v;
            }
            float h0 = heightAt(t, H, u0, v0, yl), h1 = heightAt(t, H, u1, v1, yr);
            if (h0 < 0.05f || h1 < 0.05f) return null;              // lines on the floor: markings, not cables
            segs.add(new float[]{u0, h0, v0, u1, h1, v1});
        }
        if (segs.isEmpty() || segs.size() > 4) return null;
        float[] d = new float[segs.size() * 6];
        for (int i = 0; i < segs.size(); i++) System.arraycopy(segs.get(i), 0, d, i * 6, 6);
        return new Shape(Kind.WIRES, 0, d, segs.size());
    }

    private static float heightAt(TexInfo t, float H, float u, float v, float py) {
        float floorPy = t.hOrig() - (2f - u - v) * t.tilePx() * 0.25f;
        return (floorPy - py) / t.pxPerHeight(H);
    }

    // ------------------------------------------------------------------ carved

    private static final int MAX_QUADS = 1400;

    private static Shape carve(Mask m, TexInfo t, float H, SpriteFit.Box fit) {
        // The carve works in the whole tile's column, as tall as the art reaches; the fitted box
        // says where the object most likely is (cells inside it are kept first), cells outside it
        // are kept only where the picture needs them (a part that sticks out of the box).
        float top = Math.min(Math.max(t.contentHeight(H), (t.hOrig() - t.offY()) / t.pxPerHeight(H)), H * 2.5f);
        // no fitted box (a lamp, a plant, something thin and tall): grow the shape out from the
        // tile's upright middle, as compact as the picture allows
        float fu0 = 0.5f, fu1 = 0.5f, fv0 = 0.5f, fv1 = 0.5f, ftop = top;
        if (fit != null) {
            fu0 = fit.u0(); fu1 = fit.u1(); fv0 = fit.v0(); fv1 = fit.v1();
            ftop = fit.height();
            if (fit.twoPart()) {
                fu0 = Math.min(fu0, fit.tu0()); fu1 = Math.max(fu1, fit.tu1());
                fv0 = Math.min(fv0, fit.tv0()); fv1 = Math.max(fv1, fit.tv1());
            }
        }
        if (top < 0.06f) return null;
        final float u0 = 0f, v0 = 0f;
        int nu = 18, nv = 18;
        int nh = clamp((int) Math.ceil(top / H * 18f), 2, 36);
        float du = 1f / nu, dv = 1f / nv, dh = top / nh;
        int cells = nu * nv * nh;
        // The sprite's opaque pixels as a summed-area table: how many lie under any rectangle, at once.
        int fw = (int) Math.ceil(t.wOrig()), fh = (int) Math.ceil(t.hOrig());
        if (fw * fh > 1_000_000) return null;
        boolean[] opaque = new boolean[fw * fh];
        int[] sat = new int[(fw + 1) * (fh + 1)];
        for (int y = 0; y < fh; y++) {
            int row = 0;
            for (int x = 0; x < fw; x++) {
                if (m.at(x, y)) { row++; opaque[y * fw + x] = true; }
                sat[(y + 1) * (fw + 1) + x + 1] = sat[y * (fw + 1) + x + 1] + row;
            }
        }
        // each cell's outline in the picture (its six-sided outline's box, pulled in a little)
        int[] rect = new int[cells * 4];
        boolean[] cand = new boolean[cells], inFit = new boolean[cells], solid = new boolean[cells];
        float[] away = new float[cells];
        for (int k = 0; k < nh; k++)
            for (int j = 0; j < nv; j++)
                for (int i = 0; i < nu; i++) {
                    int c = (k * nv + j) * nu + i;
                    float ua = u0 + i * du, ub = ua + du, va = v0 + j * dv, vb = va + dv, ha = k * dh, hb = ha + dh;
                    float xa = t.px(ua, vb), xb = t.px(ub, va);
                    float ya = t.py(ua, va, hb, H), yb = t.py(ub, vb, ha, H);
                    float px = (xb - xa) * 0.15f, py = (yb - ya) * 0.15f;
                    int rx0 = Math.max(0, (int) Math.floor(xa + px)), rx1 = Math.min(fw, (int) Math.ceil(xb - px));
                    int ry0 = Math.max(0, (int) Math.floor(ya + py)), ry1 = Math.min(fh, (int) Math.ceil(yb - py));
                    rect[c * 4] = rx0; rect[c * 4 + 1] = ry0; rect[c * 4 + 2] = rx1; rect[c * 4 + 3] = ry1;
                    if (rx1 <= rx0 || ry1 <= ry0) continue;
                    int n = sat[ry1 * (fw + 1) + rx1] - sat[ry0 * (fw + 1) + rx1] - sat[ry1 * (fw + 1) + rx0] + sat[ry0 * (fw + 1) + rx0];
                    if (n == 0) continue;
                    cand[c] = true;
                    // clearly part of the object: most of the middle of its outline is solid
                    float cxm = (xa + xb) * 0.5f, cym = (ya + yb) * 0.5f, hw = (xb - xa) * 0.22f, hh2 = (yb - ya) * 0.22f;
                    int ix0 = Math.max(0, (int) Math.floor(cxm - hw)), ix1 = Math.min(fw, (int) Math.ceil(cxm + hw));
                    int iy0 = Math.max(0, (int) Math.floor(cym - hh2)), iy1 = Math.min(fh, (int) Math.ceil(cym + hh2));
                    if (ix1 > ix0 && iy1 > iy0) {
                        int ni = sat[iy1 * (fw + 1) + ix1] - sat[iy0 * (fw + 1) + ix1] - sat[iy1 * (fw + 1) + ix0] + sat[iy0 * (fw + 1) + ix0];
                        solid[c] = ni >= (ix1 - ix0) * (iy1 - iy0) * 0.45f;
                    }
                    float cu = ua + du * 0.5f, cv = va + dv * 0.5f, ch = ha + dh * 0.5f;
                    float ou = Math.max(0f, Math.max(fu0 - cu, cu - fu1)), ov = Math.max(0f, Math.max(fv0 - cv, cv - fv1));
                    float oh = Math.max(0f, ch - ftop);
                    // which cell shows a pixel the picture still needs: the one nearest the object's
                    // upright middle (a lamp's shade stays round its pole, a sign on its post),
                    // whatever its height
                    float mu = cu - (fu0 + fu1) * 0.5f, mv = cv - (fv0 + fv1) * 0.5f;
                    away[c] = ou + ov + 0.05f * (float) Math.sqrt(mu * mu + mv * mv);
                    inFit[c] = ou <= du * 0.5f && ov <= dv * 0.5f && oh <= dh * 0.5f;
                }
        boolean[] keep = new boolean[cells];
        boolean[] covered = new boolean[fw * fh];
        int kept = 0, fitCells = 0;
        for (int c = 0; c < cells; c++) {
            if (inFit[c]) fitCells++;
            if (!solid[c] || !inFit[c]) continue;
            keep[c] = true;
            kept++;
            cover(rect, c, covered, fw);
        }
        // what the picture still needs (thin parts, edges, parts outside the fitted box): the nearest cells that show them
        long[] rest = new long[cells];
        int nr = 0;
        // every other cell that shows part of the picture, those in the fitted box first
        for (int c = 0; c < cells; c++)
            if (cand[c] && !keep[c]) rest[nr++] = ((long) Float.floatToIntBits(inFit[c] ? away[c] : away[c] + 1f) << 32) | c;
        java.util.Arrays.sort(rest, 0, nr);             // nearest the fitted box first (positive floats sort as their bits)
        int added = 0;
        for (int r = 0; r < nr; r++) {
            int c = (int) rest[r];
            boolean needed = false;
            for (int y = rect[c * 4 + 1]; y < rect[c * 4 + 3] && !needed; y++)
                for (int x = rect[c * 4]; x < rect[c * 4 + 2]; x++)
                    if (opaque[y * fw + x] && !covered[y * fw + x]) { needed = true; break; }
            if (!needed) continue;
            keep[c] = true;
            kept++;
            added++;
            cover(rect, c, covered, fw);
        }
        if (kept < 3) return null;
        // nothing was carved and nothing added: the fitted box is already the shape (the caller draws it)
        if (kept >= fitCells && allIn(keep, inFit)) return null;
        float[] q = new float[256 * 15];
        int[] count = {0};
        float[][] out = {q};
        // greedy meshing: for each of the six directions, merge the exposed faces of a slice into rectangles
        int[] dims = {nu, nh, nv};
        int[] pos = new int[3];
        float[] size = {du, dh, dv};
        float[] origin = {u0, 0f, v0};
        // (keep is indexed (k * nv + j) * nu + i, as at() reads it)
        for (int axis = 0; axis < 3; axis++) {
            int a1 = (axis + 1) % 3, a2 = (axis + 2) % 3;
            int n1 = dims[a1], n2 = dims[a2];
            boolean[] faceMask = new boolean[n1 * n2];
            for (int dir = -1; dir <= 1; dir += 2) {
                for (int slice = 0; slice < dims[axis]; slice++) {
                    int faces = 0;
                    for (int b = 0; b < n2; b++)
                        for (int a = 0; a < n1; a++) {
                            pos[axis] = slice; pos[a1] = a; pos[a2] = b;
                            boolean here = at(keep, dims, pos[0], pos[1], pos[2]);
                            pos[axis] = slice + dir;
                            boolean next = at(keep, dims, pos[0], pos[1], pos[2]);
                            boolean f = here && !next;
                            faceMask[b * n1 + a] = f;
                            if (f) faces++;
                        }
                    if (faces == 0) continue;
                    for (int b = 0; b < n2; b++)
                        for (int a = 0; a < n1; ) {
                            if (!faceMask[b * n1 + a]) { a++; continue; }
                            int wa = 1;
                            while (a + wa < n1 && faceMask[b * n1 + a + wa]) wa++;
                            int hb = 1;
                            outer:
                            while (b + hb < n2) {
                                for (int k = 0; k < wa; k++) if (!faceMask[(b + hb) * n1 + a + k]) break outer;
                                hb++;
                            }
                            for (int bb = 0; bb < hb; bb++) for (int k = 0; k < wa; k++) faceMask[(b + bb) * n1 + a + k] = false;
                            float plane = origin[axis] + (slice + (dir > 0 ? 1 : 0)) * size[axis];
                            float s0 = origin[a1] + a * size[a1], s1 = origin[a1] + (a + wa) * size[a1];
                            float t0 = origin[a2] + b * size[a2], t1 = origin[a2] + (b + hb) * size[a2];
                            if (!emit(out, count, axis, a1, a2, plane, s0, s1, t0, t1, dir)) return null;
                            a += wa;
                        }
                }
            }
        }
        if (count[0] == 0) return null;
        return new Shape(Kind.CARVED, 0, out[0], count[0]);
    }

    private static boolean allIn(boolean[] keep, boolean[] inFit) {
        for (int c = 0; c < keep.length; c++) if (keep[c] != inFit[c]) return false;
        return true;
    }

    private static void cover(int[] rect, int c, boolean[] covered, int fw) {
        for (int y = rect[c * 4 + 1]; y < rect[c * 4 + 3]; y++)
            for (int x = rect[c * 4]; x < rect[c * 4 + 2]; x++) covered[y * fw + x] = true;
    }

    private static boolean at(boolean[] keep, int[] dims, int i, int k, int j) {
        if (i < 0 || k < 0 || j < 0 || i >= dims[0] || k >= dims[1] || j >= dims[2]) return false;
        return keep[(k * dims[2] + j) * dims[0] + i];
    }

    /** One rectangle on the plane axis = plane, spanning s0..s1 on axis a1 and t0..t1 on a2; out = (u, h, v) corners + normal. */
    private static boolean emit(float[][] out, int[] count, int axis, int a1, int a2, float plane,
                                float s0, float s1, float t0, float t1, int dir) {
        if (count[0] >= MAX_QUADS) return false;
        float[] q = out[0];
        if ((count[0] + 1) * 15 > q.length) { q = java.util.Arrays.copyOf(q, q.length * 2); out[0] = q; }
        int o = count[0] * 15;
        float[][] corners = {{s0, t0}, {s1, t0}, {s1, t1}, {s0, t1}};
        for (int c = 0; c < 4; c++) {
            float[] p = new float[3];
            p[axis] = plane; p[a1] = corners[c][0]; p[a2] = corners[c][1];
            q[o + c * 3] = p[0]; q[o + c * 3 + 1] = p[1]; q[o + c * 3 + 2] = p[2];
        }
        float[] n = new float[3];
        n[axis] = dir;
        q[o + 12] = n[0]; q[o + 13] = n[1]; q[o + 14] = n[2];
        count[0]++;
        return true;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}

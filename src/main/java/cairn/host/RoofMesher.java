package cairn.host;

/**
 * Roof meshes (Java port of the Odin prototype native/roof.odin; same output). Triangles are written as 21 floats:
 * ax ay az au av, bx by bz bu bv, cx cy cz cu cv, nx ny nz, tex, tile x, tile z. tex: >= 0 picture index,
 * -1 gable wall, -2 plain backing (roof colour), -3 trim, -4 AC unit, -5 fan.
 */
final class RoofMesher {
    private RoofMesher() {}

    static final int TRI = 21;

    /** A roof picture: TexInfo (12 floats: id s0 t0 s1 t1 offX offY w h wOrig hOrig tilePx) + fit dir, base, rise. */
    static float pxOf(float[] t, float u, float v) { return t[9] * 0.5f + (u - v) * t[11] * 0.5f; }
    static float pyOf(float[] t, float u, float v, float h, float levelH) { return t[10] - (2 - u - v) * t[11] * 0.25f - h * (1.5f * t[11] / levelH); }
    static float sOf(float[] t, float x) { return t[1] + (x - t[5]) / t[7] * (t[3] - t[1]); }
    static float tOf(float[] t, float y) { return t[2] + (y - t[6]) / t[8] * (t[4] - t[2]); }

    static final class In {
        int w, h, ox, oz, mode;
        float base, slope, levelH, eave, maxRise = 1e9f;
        float[] d, centre, gables;
        boolean[] inside;
        int[] tileTex, tileLv;
        float[][] texs;
    }

    private static void fillHoles(float[] d, int gw, int gh, boolean[] inside) {
        int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int pass = 0; pass < 32; pass++) {
            boolean changed = false;
            for (int j = 0; j < gh; j++) for (int i = 0; i < gw; i++) {
                int k = j * gw + i;
                if (!Float.isNaN(d[k]) || !inside[k]) continue;
                float sum = 0;
                int n = 0;
                for (int[] o : nb) {
                    int x = i + o[0], y = j + o[1];
                    if (x < 0 || y < 0 || x >= gw || y >= gh) continue;
                    float v = d[y * gw + x];
                    if (!Float.isNaN(v)) { sum += v; n++; }
                }
                if (n > 0) { d[k] = sum / n; changed = true; }
            }
            if (!changed) break;
        }
    }

    private static float height(float dd, In in) { return in.base + Math.min(dd * in.slope, in.maxRise); }

    private static int put(float[] out, int n, float[] a, float[] b, float[] c, float[] uv, float nx, float ny, float nz, float code, float tx, float tz) {
        if ((n + 1) * TRI > out.length) return n;
        int o = n * TRI;
        float[][] p = {a, b, c};
        for (int i = 0; i < 3; i++) {
            out[o + i * 5] = p[i][0]; out[o + i * 5 + 1] = p[i][1]; out[o + i * 5 + 2] = p[i][2];
            out[o + i * 5 + 3] = uv == null ? 0 : uv[i * 2]; out[o + i * 5 + 4] = uv == null ? 0 : uv[i * 2 + 1];
        }
        out[o + 15] = nx; out[o + 16] = ny; out[o + 17] = nz;
        out[o + 18] = code; out[o + 19] = tx; out[o + 20] = tz;
        return n + 1;
    }

    private static int emit(float[] out, int n, In in, int tw, float[] a, float[] b, float[] c) {
        if ((n + 2) * TRI > out.length) return n;
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2], vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        if (ny < 0) { nx = -nx; ny = -ny; nz = -nz; }
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-6f) return n;
        nx /= l; ny /= l; nz /= l;
        float hx = -nx, hz = -nz;
        int dir;
        if (Math.abs(hx) < 0.05f && Math.abs(hz) < 0.05f) dir = 0;
        else if (Math.abs(hz) >= Math.abs(hx)) dir = hz < 0 ? 0 : 1;
        else dir = hx > 0 ? 2 : 3;
        int tx = (int) Math.floor((a[0] + b[0] + c[0]) / 3), tz = (int) Math.floor((a[2] + b[2] + c[2]) / 3);
        // the picture of the game roof tile this triangle lies on (or the nearest one)
        int ti = -1, lv = 0, bestD = 99, bdx = 0, bdz = 0;
        int lx = tx - in.ox + 1, lz = tz - in.oz + 1, th = in.tileTex.length / tw;
        for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
            int x = lx + dx, z = lz + dz;
            if (x < 0 || z < 0 || x >= tw || z >= th) continue;
            int k = in.tileTex[z * tw + x];
            if (k < 0) continue;
            int dd = Math.abs(dx) + Math.abs(dz);
            if (dd < bestD) { bestD = dd; ti = k; lv = in.tileLv[z * tw + x]; bdx = dx; bdz = dz; }
        }
        // a plain backing a hair below: where the picture is see-through, roof colour shows, never a gap
        n = put(out, n, new float[]{a[0], a[1] - 0.03f, a[2]}, new float[]{b[0], b[1] - 0.03f, b[2]}, new float[]{c[0], c[1] - 0.03f, c[2]},
                null, nx, ny, nz, -2, tx, tz);
        float[][] pts = {a, b, c};
        if (in.mode == 1) {
            // tile rows along the slope's contours: u across the slope, v up it (3 rows per tile)
            float[] uv = new float[6];
            for (int i = 0; i < 3; i++) {
                float dist = (pts[i][1] - in.base) / Math.max(in.slope, 1e-3f);
                uv[i * 2] = (dir <= 1 ? pts[i][0] : pts[i][2]) * 0.75f;
                uv[i * 2 + 1] = -dist * 0.75f;
            }
            return put(out, n, a, b, c, uv, nx, ny, nz, 0, tx, tz);
        }
        if (ti < 0) return n;
        // the picture's own tile, in world units (borrowed from a neighbour: project from that neighbour's square)
        float stx = tx + bdx, stz = tz + bdz;
        float floorY = in.base + lv * in.levelH;
        float[] t = in.texs[ti];
        float[] uv = new float[6];
        for (int i = 0; i < 3; i++) {
            float u = pts[i][0] - stx, v = pts[i][2] - stz, hh = pts[i][1] - floorY;
            uv[i * 2] = sOf(t, pxOf(t, u, v));
            uv[i * 2 + 1] = tOf(t, pyOf(t, u, v, hh, in.levelH));
        }
        return put(out, n, a, b, c, uv, nx, ny, nz, ti, tx, tz);
    }

    private static boolean on(float[] d, int gw, int gh, int i, int j, float eave) {
        if (i < 0 || j < 0 || i >= gw - 1 || j >= gh - 1) return false;
        float a = d[j * gw + i], b = d[j * gw + i + 1], c = d[(j + 1) * gw + i], e = d[(j + 1) * gw + i + 1];
        if (Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(e)) return false;
        return Math.min(Math.min(a, b), Math.min(c, e)) >= -eave - 1e-3f;
    }

    /** Meshes a roof into out; returns the triangle count. */
    static int mesh(In in, float[] out) {
        int w = in.w, h = in.h, gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1, tw = w + 2;
        float[] d = in.d.clone();
        fillHoles(d, gw, gh, in.inside);
        int n = 0;
        float ox = in.ox, oz = in.oz;
        for (int j = 0; j < gh - 1; j++) for (int i = 0; i < gw - 1; i++) {
            float d00 = d[j * gw + i], d10 = d[j * gw + i + 1], d01 = d[(j + 1) * gw + i], d11 = d[(j + 1) * gw + i + 1];
            if (Float.isNaN(d00) || Float.isNaN(d10) || Float.isNaN(d01) || Float.isNaN(d11)) continue;
            if (Math.min(Math.min(d00, d10), Math.min(d01, d11)) < -(in.mode == 1 ? in.eave : 0) - 1e-3f) continue;
            float x0 = ox + i * 0.5f - 1, z0 = oz + j * 0.5f - 1, x1 = x0 + 0.5f, z1 = z0 + 0.5f;
            float h00 = height(d00, in), h10 = height(d10, in), h01 = height(d01, in), h11 = height(d11, in);
            float cv = in.centre[j * (gw - 1) + i];
            boolean main;
            if (Float.isNaN(cv)) main = Math.abs(h00 - h11) <= Math.abs(h10 - h01);
            else { float hc = height(cv, in); main = Math.abs((h00 + h11) * 0.5f - hc) <= Math.abs((h10 + h01) * 0.5f - hc); }
            float[] p00 = {x0, h00, z0}, p10 = {x1, h10, z0}, p01 = {x0, h01, z1}, p11 = {x1, h11, z1};
            if (main) { n = emit(out, n, in, tw, p00, p10, p11); n = emit(out, n, in, tw, p00, p11, p01); }
            else { n = emit(out, n, in, tw, p00, p10, p01); n = emit(out, n, in, tw, p10, p11, p01); }
        }
        if (in.mode == 1) {
            // a thin trim board along every outer edge of the roof (no gutters, no pipes)
            final float TRIM = 0.12f;
            for (int j = 0; j < gh - 1; j++) for (int i = 0; i < gw - 1; i++) {
                if (!on(d, gw, gh, i, j, in.eave)) continue;
                float x0 = ox + i * 0.5f - 1, z0 = oz + j * 0.5f - 1, x1 = x0 + 0.5f, z1 = z0 + 0.5f;
                // di dj ax az bx bz ai aj bi bj nx nz
                float[][] edges = {
                        {0, -1, x0, z0, x1, z0, i, j, i + 1, j, 0, -1},
                        {0, 1, x1, z1, x0, z1, i + 1, j + 1, i, j + 1, 0, 1},
                        {-1, 0, x0, z1, x0, z0, i, j + 1, i, j, -1, 0},
                        {1, 0, x1, z0, x1, z1, i + 1, j, i + 1, j + 1, 1, 0}};
                for (float[] e : edges) {
                    if (on(d, gw, gh, i + (int) e[0], j + (int) e[1], in.eave)) continue;
                    float ha = in.base + Math.min(d[(int) e[7] * gw + (int) e[6]] * in.slope, in.maxRise);
                    float hb = in.base + Math.min(d[(int) e[9] * gw + (int) e[8]] * in.slope, in.maxRise);
                    float[] pa = {e[2], ha + 0.02f, e[3]}, pb = {e[4], hb + 0.02f, e[5]};
                    float[] qa = {e[2], ha - TRIM, e[3]}, qb = {e[4], hb - TRIM, e[5]};
                    float tx = (float) Math.floor((e[2] + e[4]) / 2), tz = (float) Math.floor((e[3] + e[5]) / 2);
                    n = put(out, n, pa, pb, qb, null, e[10], 0, e[11], -3, tx, tz);
                    n = put(out, n, pa, qb, qa, null, e[10], 0, e[11], -3, tx, tz);
                }
            }
        }
        int ng = in.gables == null ? 0 : in.gables.length / 9;
        for (int gi = 0; gi < ng; gi++) {
            int g = gi * 9;
            float[] G = in.gables;
            float ax = ox + G[g], az = oz + G[g + 1], bx = ox + G[g + 2], bz = oz + G[g + 3], base = in.base;
            float tx = (float) Math.floor((ax + bx) / 2), tz = (float) Math.floor((az + bz) / 2);
            if (G[g + 8] == 0) {
                // a gable end of a wing: a triangle from the wall top up to the ridge
                float mx = (ax + bx) * 0.5f, mz = (az + bz) * 0.5f, top = base + G[g + 4];
                n = put(out, n, new float[]{ax, base, az}, new float[]{bx, base, bz}, new float[]{mx, top, mz}, null, G[g + 5], 0, G[g + 6], -1, tx, tz);
                n = put(out, n, new float[]{bx, base, bz}, new float[]{ax, base, az}, new float[]{mx, top, mz}, null, -G[g + 5], 0, -G[g + 6], -1, tx, tz);
                continue;
            }
            float ha = base + G[g + 4], hb = base + G[g + 7];
            float[] A = {ax, base, az}, B = {bx, base, bz}, Bh = {bx, hb, bz}, Ah = {ax, ha, az};
            n = put(out, n, A, B, Bh, null, G[g + 5], 0, G[g + 6], -1, tx, tz);
            n = put(out, n, A, Bh, Ah, null, G[g + 5], 0, G[g + 6], -1, tx, tz);
            n = put(out, n, B, A, Bh, null, -G[g + 5], 0, -G[g + 6], -1, tx, tz);
            n = put(out, n, Bh, A, Ah, null, -G[g + 5], 0, -G[g + 6], -1, tx, tz);
        }
        return n;
    }

    // ---------------------------------------------------------------- flat roofs

    private static int quad(float[] out, int n, float[] a, float[] b, float[] c, float[] d, float nx, float ny, float nz, float code) {
        float tx = (float) Math.floor((a[0] + c[0]) * 0.5f), tz = (float) Math.floor((a[2] + c[2]) * 0.5f);
        n = put(out, n, a, b, c, null, nx, ny, nz, code, tx, tz);
        return put(out, n, a, c, d, null, nx, ny, nz, code, tx, tz);
    }

    private static int box(float[] out, int n, float x0, float y0, float z0, float x1, float y1, float z1, float side, float top) {
        n = quad(out, n, new float[]{x0, y1, z0}, new float[]{x1, y1, z0}, new float[]{x1, y1, z1}, new float[]{x0, y1, z1}, 0, 1, 0, top);
        n = quad(out, n, new float[]{x0, y0, z0}, new float[]{x1, y0, z0}, new float[]{x1, y1, z0}, new float[]{x0, y1, z0}, 0, 0, -1, side);
        n = quad(out, n, new float[]{x1, y0, z1}, new float[]{x0, y0, z1}, new float[]{x0, y1, z1}, new float[]{x1, y1, z1}, 0, 0, 1, side);
        n = quad(out, n, new float[]{x0, y0, z1}, new float[]{x0, y0, z0}, new float[]{x0, y1, z0}, new float[]{x0, y1, z1}, -1, 0, 0, side);
        return quad(out, n, new float[]{x1, y0, z0}, new float[]{x1, y0, z1}, new float[]{x1, y1, z1}, new float[]{x1, y1, z0}, 1, 0, 0, side);
    }

    private static boolean in(boolean[][] m, int x, int y) { return y >= 0 && y < m.length && x >= 0 && x < m[y].length && m[y][x]; }

    /** A low parapet round a flat roof (wall colour, lighter cap) and a few AC units, placed from the seed. */
    static int flat(boolean[][] mask, float ox, float oz, float base, int seed, float[] out) {
        int h = mask.length, w = h == 0 ? 0 : mask[0].length, n = 0, cells = 0;
        final float PH = 0.38f, PT = 0.14f;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (!in(mask, x, y)) continue;
            cells++;
            float x0 = ox + x, z0 = oz + y;
            if (!in(mask, x, y - 1)) n = box(out, n, x0, base, z0, x0 + 1, base + PH, z0 + PT, -1, -3);
            if (!in(mask, x, y + 1)) n = box(out, n, x0, base, z0 + 1 - PT, x0 + 1, base + PH, z0 + 1, -1, -3);
            if (!in(mask, x - 1, y)) n = box(out, n, x0, base, z0, x0 + PT, base + PH, z0 + 1, -1, -3);
            if (!in(mask, x + 1, y)) n = box(out, n, x0 + 1 - PT, base, z0, x0 + 1, base + PH, z0 + 1, -1, -3);
        }
        int units = Math.max(1, Math.min(4, cells / 40));
        int[] r = {seed * (int) 2654435761L + 1};
        java.util.function.IntSupplier next = () -> { int v = r[0]; v ^= v << 13; v ^= v >>> 17; v ^= v << 5; r[0] = v; return v; };
        int placed = 0;
        for (int tries = 0; tries < 200 && placed < units; tries++) {
            int x = Integer.remainderUnsigned(next.getAsInt(), Math.max(w, 1));
            int y = Integer.remainderUnsigned(next.getAsInt(), Math.max(h, 1));
            boolean ok = true;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) if (!in(mask, x + dx, y + dy)) ok = false;
            if (!ok) continue;
            float x0 = ox + x + 0.12f, z0 = oz + y + 0.2f;
            boolean big = Integer.remainderUnsigned(next.getAsInt(), 2) == 0;
            float lx = big ? 0.85f : 0.7f, lz = big ? 0.6f : 0.55f, hy = big ? 0.55f : 0.42f;
            n = box(out, n, x0, base, z0, x0 + lx, base + hy, z0 + lz, -4, -4);
            float f = lz * 0.36f, cx = x0 + lx * 0.5f, cz = z0 + lz * 0.5f;
            n = box(out, n, cx - f, base + hy, cz - f, cx + f, base + hy + 0.03f, cz + f, -5, -5);
            placed++;
        }
        return n;
    }
}

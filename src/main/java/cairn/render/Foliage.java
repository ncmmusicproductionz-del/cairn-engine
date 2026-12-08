package cairn.render;

import cairn.frame.GeometryBuilder;

/** Cairn's own 3D plants: grass, ground plants, bushes and trees, built from a tile's hash so they stay put between rebuilds. */
final class Foliage {
    private Foliage() {}

    private static final float T = 1.618034f;
    private static final float[][] ICO = {{-1, T, 0}, {1, T, 0}, {-1, -T, 0}, {1, -T, 0}, {0, -1, T}, {0, 1, T}, {0, -1, -T}, {0, 1, -T}, {T, 0, -1}, {T, 0, 1}, {-T, 0, -1}, {-T, 0, 1}};
    private static final int[][] FACES = {{0, 11, 5}, {0, 5, 1}, {0, 1, 7}, {0, 7, 10}, {0, 10, 11}, {1, 5, 9}, {5, 11, 4}, {11, 10, 2}, {10, 7, 6}, {7, 1, 8}, {3, 9, 4}, {3, 4, 2}, {3, 2, 6}, {3, 6, 8}, {3, 8, 9}, {4, 9, 5}, {2, 4, 11}, {6, 2, 10}, {8, 6, 7}, {9, 8, 1}};

    /** A small repeatable random stream. */
    private static final class R {
        int s;
        R(int seed) { s = seed * 1274126177 ^ 0x5bd1e995; next(); next(); }
        int next() { s ^= s << 13; s ^= s >>> 17; s ^= s << 5; return s; }
        float f() { return (next() >>> 8) / 16777216f; }
        float f(float a, float b) { return a + (b - a) * f(); }
    }
    static int seed(int x, int y) { int h = x * 73856093 ^ y * 19349663; h ^= h >>> 13; h *= 1274126177; return h ^ (h >>> 16); }

    private static void tri(GeometryBuilder g, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float nx, float ny, float nz) {
        g.quad(ax, ay, az, bx, by, bz, cx, cy, cz, cx, cy, cz, nx, ny, nz);
    }

    /** Season from the month (0 January): how much leaf is left and which way its colour has turned. */
    private static float leafAmount(int month) { return month == 11 || month <= 1 ? 0f : month == 2 ? 0.45f : month == 10 ? 0.35f : 1f; }
    private static float autumn(int month) { return month == 8 ? 0.35f : month == 9 ? 0.85f : month == 10 ? 1f : 0f; }

    /** A clump of thin bending blades, in the lawn's own colours. {@code amount} scales the count, so far grass costs less. */
    static void grass(GeometryBuilder g, int x, int z, float base, float l, float amount, int month) {
        R r = new R(seed(x, z));
        g.untextured().light(l, l, l);
        float dry = autumn(month) * 0.5f + (month == 11 || month <= 1 ? 0.55f : 0f);
        float tone = r.f(0.86f, 1.12f);
        boolean far = amount < 0.5f;
        int clumps = 2 + (int) (r.f() * 3f);
        for (int c = 0; c < clumps; c++) {
            float cx = x + r.f(0.05f, 0.95f), cz = z + r.f(0.05f, 0.95f);
            int blades = (int) (r.f(14f, 26f) * amount);
            for (int b = 0; b < blades; b++) {
                float a = r.f() * 6.283f, h = r.f(0.14f, 0.4f), w = r.f(0.008f, 0.015f) * (far ? 2.2f : 1f), out = r.f(0.03f, 0.16f);
                float dx = (float) Math.cos(a), dz = (float) Math.sin(a), sx = -dz * w, sz = dx * w;
                float rx = cx + dx * r.f(0f, 0.13f), rz = cz + dz * r.f(0f, 0.13f);
                float tx = rx + dx * out, tz = rz + dz * out, ty = base + h;
                float gr = (0.3f + dry * 0.3f) * tone, gg = (0.42f - dry * 0.04f) * tone, gb = (0.11f + dry * 0.03f) * tone;
                if (far) {
                    g.color(gr, gg, gb);
                    tri(g, rx - sx, base, rz - sz, rx + sx, base, rz + sz, tx, ty, tz, 0, 1, 0);
                    continue;
                }
                float mx = rx + dx * out * 0.35f, mz = rz + dz * out * 0.35f, my = base + h * 0.58f;
                g.color(gr * 0.72f, gg * 0.72f, gb * 0.72f);
                g.quad(rx - sx, base, rz - sz, rx + sx, base, rz + sz, mx + sx * 0.7f, my, mz + sz * 0.7f, mx - sx * 0.7f, my, mz - sz * 0.7f, 0, 1, 0);
                g.color(gr * 1.2f, gg * 1.2f, gb * 1.15f);
                tri(g, mx - sx * 0.7f, my, mz - sz * 0.7f, mx + sx * 0.7f, my, mz + sz * 0.7f, tx, ty, tz, 0, 1, 0);
            }
        }
        g.color(1, 1, 1);
    }

    /** A low leafy plant, sometimes in flower. */
    static void plant(GeometryBuilder g, int x, int z, float base, float l, int month) {
        R r = new R(seed(x, z) ^ 0x77);
        g.untextured().light(l, l, l);
        float cx = x + r.f(0.3f, 0.7f), cz = z + r.f(0.3f, 0.7f), dry = autumn(month) * 0.6f;
        int leaves = (int) r.f(9f, 17f);
        for (int i = 0; i < leaves; i++) {
            float a = r.f() * 6.283f, len = r.f(0.14f, 0.32f), w = len * 0.28f, up = r.f(0.1f, 0.34f);
            float dx = (float) Math.cos(a), dz = (float) Math.sin(a), sx = -dz * w, sz = dx * w, tone = r.f(0.75f, 1.2f);
            g.color((0.17f + dry * 0.3f) * tone, 0.36f * tone, 0.1f * tone);
            float mx = cx + dx * len * 0.55f, mz = cz + dz * len * 0.55f, my = base + up;
            g.quad(cx, base + 0.02f, cz, mx + sx, my, mz + sz, cx + dx * len, base + up * 0.75f, cz + dz * len, mx - sx, my, mz - sz, 0, 1, 0);
        }
        if (month >= 3 && month <= 8 && r.f() < 0.55f) {
            float[][] kinds = {{0.85f, 0.75f, 0.12f}, {0.72f, 0.18f, 0.32f}, {0.82f, 0.82f, 0.78f}, {0.42f, 0.25f, 0.68f}};
            float[] k = kinds[(int) (r.f() * 4f) % 4];
            int n = (int) r.f(3f, 7f);
            for (int i = 0; i < n; i++) {
                float fx = cx + r.f(-0.22f, 0.22f), fz = cz + r.f(-0.22f, 0.22f), fy = base + r.f(0.2f, 0.42f), s = 0.035f;
                g.color(0.09f, 0.22f, 0.07f);
                g.quad(fx - 0.006f, base, fz, fx + 0.006f, base, fz, fx + 0.006f, fy, fz, fx - 0.006f, fy, fz, 0, 1, 0);
                g.color(k[0], k[1], k[2]);
                g.quad(fx - s, fy, fz, fx, fy, fz - s, fx + s, fy, fz, fx, fy, fz + s, 0, 1, 0);
                g.quad(fx - s, fy, fz, fx, fy + s, fz, fx + s, fy, fz, fx, fy - s, fz, 0, 1, 0);
            }
        }
        g.color(1, 1, 1);
    }

    private static void blob(GeometryBuilder g, R r, float cx, float cy, float cz, float rx, float ry, float rz, float cr, float cg, float cb) {
        for (int[] f : FACES) {
            float[] p0 = norm(ICO[f[0]]), p1 = norm(ICO[f[1]]), p2 = norm(ICO[f[2]]);
            float[] m01 = norm(mid(p0, p1)), m12 = norm(mid(p1, p2)), m20 = norm(mid(p2, p0));
            float[][][] tris = {{p0, m01, m20}, {p1, m12, m01}, {p2, m20, m12}, {m01, m12, m20}};
            for (float[][] t : tris) {
                float nx = (t[0][0] + t[1][0] + t[2][0]) / 3f, ny = (t[0][1] + t[1][1] + t[2][1]) / 3f, nz = (t[0][2] + t[1][2] + t[2][2]) / 3f;
                float tone = r.f(0.86f, 1.08f) * (0.74f + 0.34f * (ny + 1f) * 0.5f);
                g.color(cr * tone, cg * tone, cb * tone);
                float[] a = pos(t[0], cx, cy, cz, rx, ry, rz), b2 = pos(t[1], cx, cy, cz, rx, ry, rz), c = pos(t[2], cx, cy, cz, rx, ry, rz);
                tri(g, a[0], a[1], a[2], b2[0], b2[1], b2[2], c[0], c[1], c[2], nx, ny, nz);
            }
        }
    }
    private static float[] norm(float[] p) { float l = (float) Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]); return new float[]{p[0] / l, p[1] / l, p[2] / l}; }
    private static float[] mid(float[] a, float[] b) { return new float[]{a[0] + b[0], a[1] + b[1], a[2] + b[2]}; }
    private static float[] pos(float[] p, float cx, float cy, float cz, float rx, float ry, float rz) {
        float wob = 1f + (float) Math.sin(p[0] * 7.1f + p[1] * 11.3f + p[2] * 5.7f + cx * 3f + cz * 2f) * 0.13f;
        return new float[]{cx + p[0] * rx * wob, cy + p[1] * ry * wob, cz + p[2] * rz * wob};
    }

    /** Loose leaves round a blob, so its edge reads as leaves and not as a ball. */
    private static void leaves(GeometryBuilder g, R r, float cx, float cy, float cz, float rx, float ry, float rz, float cr, float cg, float cb, int n) { leaves(g, r, cx, cy, cz, rx, ry, rz, cr, cg, cb, n, 0.12f); }
    private static void leaves(GeometryBuilder g, R r, float cx, float cy, float cz, float rx, float ry, float rz, float cr, float cg, float cb, int n, float big) {
        for (int i = 0; i < n; i++) {
            float a = r.f() * 6.283f, b = r.f(-1f, 1f), k = (float) Math.sqrt(1f - b * b), rad = r.f(0.8f, 1.08f);
            float nx = (float) Math.cos(a) * k, nz = (float) Math.sin(a) * k;
            float px = cx + nx * rx * rad, py = cy + b * ry * rad, pz = cz + nz * rz * rad;
            float s = r.f(big * 0.6f, big), tone = r.f(0.8f, 1.14f) * (0.78f + 0.34f * (b + 1f) * 0.5f), t1 = r.f() * 6.283f;
            float sx = (float) Math.cos(t1) * s, sz = (float) Math.sin(t1) * s, sy = r.f(-0.5f, 0.5f) * s;
            g.color(cr * tone, cg * tone, cb * tone);
            g.quad(px - sx, py - sy, pz - sz, px - sz * 0.5f, py + s * 0.5f, pz + sx * 0.5f, px + sx, py + sy, pz + sz, px + sz * 0.5f, py - s * 0.5f, pz - sx * 0.5f, nx, b, nz);
        }
    }

    /** A scattered wild bush. */
    static void bush(GeometryBuilder g, int x, int z, float base, float l, int month) {
        R r = new R(seed(x, z) ^ 0x123);
        g.untextured().light(l, l, l);
        float cx = x + 0.5f, cz = z + 0.5f, au = autumn(month), left = leafAmount(month);
        float cr = 0.16f + au * 0.25f, cg = 0.31f - au * 0.05f, cb = 0.09f;
        int n = (int) r.f(4f, 7f);
        for (int i = 0; i < n; i++) {
            float a = r.f() * 6.283f, d = r.f(0f, 0.28f), s = r.f(0.22f, 0.36f);
            float bx = cx + (float) Math.cos(a) * d, bz = cz + (float) Math.sin(a) * d, by = base + s * 0.8f;
            if (left > 0.2f) {
                blob(g, r, bx, by, bz, s, s * 0.85f, s, cr, cg, cb);
                leaves(g, r, bx, by, bz, s, s * 0.85f, s, cr * 1.25f, cg * 1.25f, cb * 1.25f, 34);
            } else for (int t = 0; t < 4; t++) {
                g.color(0.13f, 0.09f, 0.06f);
                float tx = bx + r.f(-s, s), tz = bz + r.f(-s, s);
                g.quad(bx - 0.012f, base, bz, bx + 0.012f, base, bz, tx + 0.006f, by + s, tz, tx - 0.006f, by + s, tz, 0, 1, 0);
            }
        }
        g.color(1, 1, 1);
    }

    /** One tapered six-sided length of trunk or bough. */
    private static void limb(GeometryBuilder g, float ax, float ay, float az, float ra, float bx, float by, float bz, float rb, float cr, float cg, float cb) {
        float dx = bx - ax, dy = by - ay, dz = bz - az, len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-4f) return;
        dx /= len; dy /= len; dz /= len;
        float ux = Math.abs(dy) > 0.9f ? 1f : 0f, uy = Math.abs(dy) > 0.9f ? 0f : 1f;
        float sx = uy * dz, sy = -ux * dz, sz = ux * dy - uy * dx, sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        sx /= sl; sy /= sl; sz /= sl;
        float tx = dy * sz - dz * sy, ty = dz * sx - dx * sz, tz = dx * sy - dy * sx;
        for (int i = 0; i < 6; i++) {
            double a0 = i * Math.PI / 3, a1 = (i + 1) * Math.PI / 3;
            float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
            float tone = 0.8f + 0.28f * (i % 3) / 2f;
            g.color(cr * tone, cg * tone, cb * tone);
            float n0x = sx * c0 + tx * s0, n0y = sy * c0 + ty * s0, n0z = sz * c0 + tz * s0, n1x = sx * c1 + tx * s1, n1y = sy * c1 + ty * s1, n1z = sz * c1 + tz * s1;
            g.quad(ax + n0x * ra, ay + n0y * ra, az + n0z * ra, ax + n1x * ra, ay + n1y * ra, az + n1z * ra,
                    bx + n1x * rb, by + n1y * rb, bz + n1z * rb, bx + n0x * rb, by + n0y * rb, bz + n0z * rb, (n0x + n1x) / 2f, (n0y + n1y) / 2f, (n0z + n1z) / 2f);
        }
    }

    /** A whole tree, as tall as the sprite it stands in for. {@code fine} adds the loose leaves that matter close up. */
    static void tree(GeometryBuilder g, int x, int z, float base, float height, String name, float l, int leafCount, int month) {
        R r = new R(seed(x, z) ^ name.hashCode());
        g.untextured().light(l, l, l);
        boolean conifer = name.contains("hemlock") || name.contains("pine") || name.contains("spruce") || name.contains("cedar");
        float h = Math.max(2.2f, height), cx = x + 0.5f, cz = z + 0.5f;
        float trunkR = Math.min(0.26f, 0.05f + h * 0.024f), lean = 0.05f * h;
        float a0 = r.f() * 6.283f, topX = cx + (float) Math.cos(a0) * lean, topZ = cz + (float) Math.sin(a0) * lean;
        float br = 0.17f, bg = 0.115f, bb = 0.075f;
        float forkY = base + h * (conifer ? 0.92f : 0.42f);
        limb(g, cx, base, cz, trunkR * 1.25f, cx + (topX - cx) * 0.4f, base + h * 0.1f, cz + (topZ - cz) * 0.4f, trunkR, br, bg, bb);
        limb(g, cx + (topX - cx) * 0.4f, base + h * 0.1f, cz + (topZ - cz) * 0.4f, trunkR, topX, forkY, topZ, trunkR * (conifer ? 0.2f : 0.72f), br, bg, bb);
        float au = autumn(month), left = conifer ? 1f : leafAmount(month);
        boolean maple = name.contains("maple"), flowering = name.contains("dogwood") || name.contains("silverbell") || name.contains("hawthorn");
        float cr = conifer ? 0.07f : 0.15f + (maple ? au * 0.5f : au * 0.28f), cg = conifer ? 0.19f : 0.3f - au * (maple ? 0.15f : 0.04f), cb = conifer ? 0.1f : 0.085f;
        if (conifer) {
            int tiers = 6;
            for (int t = 0; t < tiers; t++) {
                float k = t / (float) (tiers - 1), y = base + h * (0.2f + 0.72f * k), w = (1f - k * 0.86f) * h * 0.2f;
                blob(g, r, cx + (topX - cx) * k, y, cz + (topZ - cz) * k, w * 0.8f, h * 0.075f, w * 0.8f, cr * 0.6f, cg * 0.6f, cb * 0.6f);
                leaves(g, r, cx + (topX - cx) * k, y, cz + (topZ - cz) * k, w, h * 0.09f, w, cr, cg, cb, leafCount / 2, 0.16f);
            }
            g.color(1, 1, 1);
            return;
        }
        int boughs = 4 + (int) (r.f() * 3f);
        float crown = h * r.f(0.27f, 0.34f);
        float[][] ends = new float[boughs][];
        for (int i = 0; i < boughs; i++) {
            float a = i * 6.283f / boughs + r.f(-0.3f, 0.3f), reach = crown * r.f(0.55f, 0.85f);
            float ex = topX + (float) Math.cos(a) * reach, ez = topZ + (float) Math.sin(a) * reach, ey = forkY + h * r.f(0.12f, 0.3f);
            limb(g, topX, forkY, topZ, trunkR * 0.56f, ex, ey, ez, trunkR * 0.16f, br, bg, bb);
            ends[i] = new float[]{ex, ey, ez};
        }
        if (left <= 0.01f) {
            for (float[] e : ends) for (int t = 0; t < 3; t++)
                limb(g, e[0], e[1], e[2], trunkR * 0.14f, e[0] + r.f(-crown, crown) * 0.5f, e[1] + r.f(0.1f, 0.8f), e[2] + r.f(-crown, crown) * 0.5f, 0.008f, br, bg, bb);
            g.color(1, 1, 1);
            return;
        }
        // the crown: leaf masses over the bough ends and through the middle, fewer as the leaves fall
        int masses = Math.max(3, Math.round((boughs + 5) * left));
        for (int i = 0; i < masses; i++) {
            float[] e = i < boughs ? ends[i] : new float[]{topX + r.f(-crown, crown) * 0.45f, forkY + h * r.f(0.26f, 0.5f), topZ + r.f(-crown, crown) * 0.45f};
            float s = crown * r.f(0.5f, 0.74f), tone = r.f(0.86f, 1.14f);
            blob(g, r, e[0], e[1], e[2], s * 0.86f, s * 0.68f, s * 0.86f, cr * tone * 0.78f, cg * tone * 0.78f, cb * tone * 0.78f);
            leaves(g, r, e[0], e[1], e[2], s, s * 0.8f, s, cr * tone, cg * tone, cb * tone, leafCount, 0.2f);
            if (flowering && month >= 3 && month <= 4) leaves(g, r, e[0], e[1], e[2], s, s * 0.8f, s, 0.75f, 0.72f, 0.72f, leafCount / 6, 0.14f);
        }
        g.color(1, 1, 1);
    }
}

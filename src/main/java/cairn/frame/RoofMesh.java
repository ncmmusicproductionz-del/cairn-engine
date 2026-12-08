/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import java.util.ArrayList;
import java.util.List;

/**
 * Pitched roofs over building footprints: cross-gabled, with valleys, fascias, gutters and
 * downpipes.
 *
 * A footprint (any set of tiles) is split into rectangular wings, largest first. Each wing gets a
 * roof whose ridge runs along its long side. A wing end that meets another wing runs on into it,
 * so the two roofs cut into each other and form valleys. A free end gets a gable wall, or a hip
 * when the wing is nearly square. The roof is the highest of the wing roofs at each point. It is
 * sampled on a half-tile grid, so ridges, hips and valleys land exactly on grid points and grid
 * diagonals. It overhangs the walls by {@code eave} and rises no higher than {@code maxRise}, so
 * wide buildings get a flat top.
 *
 * Along every level eave edge there is a gutter, with a downpipe to the ground at each end of the
 * run. Every roof edge gets a fascia board.
 */
public final class RoofMesh {

    private RoofMesh() {}

    public record Style(float slope, float maxRise, float eave, boolean gableIfRectangle) {
        /** Simple (vanilla-like): hip roofs everywhere, no gable walls to poke out at any angle. */
        public static Style house() { return detailed ? new Style(0.8f, 3.4f, 0.5f, true) : new Style(0.85f, 3.4f, 0.5f, false); }
    }

    /**
     * Detailed roofs (option): cross gables, white fascias and soffits, gutters and downpipes.
     * Off (default): plain vanilla-like roofs, hips and valleys, edges in the roof's own colour.
     */
    public static volatile boolean detailed = false;
    /**
     * Remastered roofs (option): shingle courses that step down the slope, raised caps on every
     * ridge and hip, metal flashing in the valleys, and a brick chimney on bigger houses.
     */
    public static volatile boolean remastered = true;
    /**
     * Light roofs (option "roofLight"): only the roof surface and the gable ends. No shingle lips,
     * caps, flashing, chimneys, soffits, fascias, gutters or downpipes. Callers turn remastered off with it.
     */
    public static volatile boolean light = false;
    /** Rise between shingle courses, how far each course's lip stands proud, cap and flashing sizes. */
    private static final float COURSE = 0.21f, LIP = 0.045f, CAP_W = 0.11f, CAP_H = 0.07f, FLASH_W = 0.16f;
    /** Roof triangles of the roof being drawn (main thread), for ridge caps and valleys: 9 coords + normal. */
    private static final List<float[]> drawn = new ArrayList<>();
    /** Colour of the edge boards and underside in the simple style (set per roof). */
    private static float[] plainTrim = {0.3f, 0.3f, 0.3f};

    private static float[] trim() { return detailed ? TRIM : plainTrim; }

    private static final float FASCIA = 0.16f, GUTTER = 0.13f, PIPE = 0.075f;
    private static final float[] TRIM = {0.92f, 0.91f, 0.88f}, GUTTER_COL = {0.86f, 0.86f, 0.84f};

    /**
     * @param tiles     footprint, tiles[y][x] true = covered; tile (0,0) is at world (ox, oz)
     * @param base      height of the wall tops (render units)
     * @param roof      roof surface texture (tiled; may be null) and its colour
     * @param gableWall gable-end colour (sRGB)
     */
    public static void build(GeometryBuilder g, boolean[][] tiles, int ox, int oz, float base, Style st,
                             TexInfo roof, float[] roofColor, float[] gableWall, float[] light) {
        Shape sh = shape(tiles, st);
        if (sh != null) emit(g, sh, ox, oz, base, base - 2.449f, st, roof, roofColor, gableWall, light);
    }

    /**
     * The roof's shape for a footprint, worked out once and drawn on every rebuild.
     *
     * @param d      distance from the eave line on the half-tile grid ((w+2)*2+1 by (h+2)*2+1, one
     *               tile of border), NaN where there is no roof
     * @param gables per gable wall {x0, z0, x1, z1, rise}, footprint-local
     */
    public record Shape(int w, int h, float[] d, float[] centre, List<float[]> gables) {}

    /** A rectangular part of the footprint, roofed along its long side. */
    private static final class Wing {
        int x0, z0, x1, z1;          // tiles [x0, x1) x [z0, z1)
        boolean alongX, hip;
        float extLo, extHi;          // how far the roof runs on past each end (into a joined wing)
        boolean joinLo, joinHi;
    }

    public static Shape shape(boolean[][] tiles, Style st) {
        int h = tiles.length, w = h == 0 ? 0 : tiles[0].length;
        if (w == 0) return null;
        List<Wing> wings = wings(tiles, st);
        if (wings.isEmpty()) return null;

        int gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1;
        float[] d = new float[gw * gh];
        float eave = st.eave();
        for (int j = 0; j < gh; j++) {
            for (int i = 0; i < gw; i++) {
                float x = (i * 0.5f) - 1f, z = (j * 0.5f) - 1f;
                float best = Float.NaN;
                for (Wing wg : wings) {
                    float v = wingDist(wg, x, z, eave);
                    if (!Float.isNaN(v) && (Float.isNaN(best) || v > best)) best = v;
                }
                d[j * gw + i] = best;
            }
        }

        // the true roof at each cell's centre, to pick the diagonal that follows hips and valleys
        float[] centre = new float[(gw - 1) * (gh - 1)];
        for (int j = 0; j < gh - 1; j++) {
            for (int i = 0; i < gw - 1; i++) {
                float x = (i * 0.5f) - 0.75f, z = (j * 0.5f) - 0.75f;
                float best = Float.NaN;
                for (Wing wg : wings) {
                    float v = wingDist(wg, x, z, eave);
                    if (!Float.isNaN(v) && (Float.isNaN(best) || v > best)) best = v;
                }
                centre[j * (gw - 1) + i] = best;
            }
        }

        List<float[]> gables = new ArrayList<>();
        for (Wing wg : wings) {
            if (wg.hip) continue;
            float span = wg.alongX ? wg.z1 - wg.z0 : wg.x1 - wg.x0;
            float rise = Math.min(span * 0.5f * st.slope(), st.maxRise());
            if (wg.alongX) {
                if (!wg.joinLo) gables.add(new float[]{wg.x0, wg.z0, wg.x0, wg.z1, rise, -1, 0});
                if (!wg.joinHi) gables.add(new float[]{wg.x1, wg.z0, wg.x1, wg.z1, rise, 1, 0});
            } else {
                if (!wg.joinLo) gables.add(new float[]{wg.x0, wg.z0, wg.x1, wg.z0, rise, 0, -1});
                if (!wg.joinHi) gables.add(new float[]{wg.x0, wg.z1, wg.x1, wg.z1, rise, 0, 1});
            }
        }
        return new Shape(w, h, d, centre, gables);
    }

    /** Signed distance from the wing's eaves at (x, z), or NaN outside the wing's roof. */
    private static float wingDist(Wing wg, float x, float z, float eave) {
        float a = wg.alongX ? x : z, c = wg.alongX ? z : x;
        float a0 = wg.alongX ? wg.x0 : wg.z0, a1 = wg.alongX ? wg.x1 : wg.z1;
        float c0 = wg.alongX ? wg.z0 : wg.x0, c1 = wg.alongX ? wg.z1 : wg.x1;
        float lo = a0 - (wg.joinLo ? wg.extLo : eave), hi = a1 + (wg.joinHi ? wg.extHi : eave);
        if (c < c0 - eave - 1e-4f || c > c1 + eave + 1e-4f || a < lo - 1e-4f || a > hi + 1e-4f) return Float.NaN;
        float dist = Math.min(c - c0, c1 - c);
        if (wg.hip) {
            if (!wg.joinLo) dist = Math.min(dist, a - a0);
            if (!wg.joinHi) dist = Math.min(dist, a1 - a);
        }
        return dist;
    }

    /** Splits the footprint into rectangles, largest first, and decides how each one is roofed. */
    private static List<Wing> wings(boolean[][] tiles, Style st) {
        int h = tiles.length, w = tiles[0].length;
        boolean[][] left = new boolean[h][w];
        int remaining = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { left[y][x] = tiles[y][x]; if (tiles[y][x]) remaining++; }
        List<Wing> out = new ArrayList<>();
        while (remaining > 0 && out.size() < 24) {
            int[] r = largestRect(left);
            if (r == null) break;
            Wing wg = new Wing();
            wg.x0 = r[0]; wg.z0 = r[1]; wg.x1 = r[0] + r[2]; wg.z1 = r[1] + r[3];
            for (int y = wg.z0; y < wg.z1; y++) for (int x = wg.x0; x < wg.x1; x++) { left[y][x] = false; remaining--; }
            out.add(wg);
        }
        for (Wing wg : out) {
            int wx = wg.x1 - wg.x0, wz = wg.z1 - wg.z0;
            int longSide = Math.max(wx, wz), shortSide = Math.min(wx, wz);
            wg.alongX = wx >= wz;
            float half = shortSide * 0.5f;
            wg.extLo = run(tiles, wg, false, half);
            wg.extHi = run(tiles, wg, true, half);
            wg.joinLo = wg.extLo > 0;
            wg.joinHi = wg.extHi > 0;
            boolean squareish = longSide < shortSide * 1.15f;
            wg.hip = !st.gableIfRectangle() || (squareish && shortSide >= 3);
        }
        return out;
    }

    /**
     * How far (tiles) the footprint carries on past one end of a wing, across most of its width,
     * up to {@code max}: that far the wing's roof runs on into the neighbouring roof.
     */
    private static float run(boolean[][] t, Wing wg, boolean high, float max) {
        int steps = 0;
        int limit = (int) Math.ceil(max);
        for (int k = 0; k < limit; k++) {
            int covered = 0, total = 0;
            if (wg.alongX) {
                int x = high ? wg.x1 + k : wg.x0 - 1 - k;
                for (int z = wg.z0; z < wg.z1; z++) { total++; if (cov(t, x, z)) covered++; }
            } else {
                int z = high ? wg.z1 + k : wg.z0 - 1 - k;
                for (int x = wg.x0; x < wg.x1; x++) { total++; if (cov(t, x, z)) covered++; }
            }
            if (covered * 2 < total || covered == 0) break;
            steps++;
        }
        return Math.min(steps, max);
    }

    /** {x, z, w, d} of the largest rectangle of true cells, or null. */
    private static int[] largestRect(boolean[][] t) {
        int h = t.length, w = t[0].length;
        int[] heights = new int[w];
        int bestArea = 0;
        int[] best = null;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) heights[x] = t[y][x] ? heights[x] + 1 : 0;
            for (int x = 0; x < w; x++) {
                if (heights[x] == 0) continue;
                int minH = Integer.MAX_VALUE;
                for (int x2 = x; x2 < w && heights[x2] > 0; x2++) {
                    minH = Math.min(minH, heights[x2]);
                    int rw = x2 - x + 1;
                    // prefer roofable proportions: a 1-wide strip only when nothing better is left
                    int area = rw * minH * (Math.min(rw, minH) >= 2 ? 4 : 1);
                    if (area > bestArea) {
                        bestArea = area;
                        best = new int[]{x, y - minH + 1, rw, minH};
                    }
                }
            }
        }
        return best;
    }

    public static void emit(GeometryBuilder g, Shape sh, int ox, int oz, float base, Style st,
                            TexInfo roof, float[] roofColor, float[] gableWall, float[] light) {
        emit(g, sh, ox, oz, base, base - 2.449f, st, roof, roofColor, gableWall, light);
    }

    /** Draws the roof's sloped surface, one triangle at a time (add-on roof styles). */
    public interface Surface {
        /** Corners a, b, c (render units: x east, y up, z south) and the upward unit normal. */
        void triangle(GeometryBuilder g, float ax, float ay, float az, float bx, float by, float bz,
                      float cx, float cy, float cz, float nx, float ny, float nz);
    }

    /** Set while {@link #emit(GeometryBuilder, Shape, int, int, float, float, Style, Surface, float[], float[], float[])} runs (main thread). */
    private static Surface surface;

    /** Like the other emit, but the sloped surface is drawn by {@code surf} (edges, soffits and gables as usual). */
    public static void emit(GeometryBuilder g, Shape sh, int ox, int oz, float base, float ground, Style st, Surface surf,
                            float[] roofColor, float[] gableWall, float[] light) {
        surface = surf;
        try {
            emit(g, sh, ox, oz, base, ground, st, (TexInfo) null, roofColor, gableWall, light);
        } finally {
            surface = null;
        }
    }

    /** @param ground height of the ground under the building (downpipes reach it) */
    public static void emit(GeometryBuilder g, Shape sh, int ox, int oz, float base, float ground, Style st,
                            TexInfo roof, float[] roofColor, float[] gableWall, float[] light) {
        int w = sh.w(), h = sh.h();
        int gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1;
        float[] d = sh.d();
        float[] col = roofColor;
        plainTrim = new float[]{col[0] * 0.75f, col[1] * 0.75f, col[2] * 0.75f};
        uvOrigin = ox + oz;
        g.light(light[0], light[1], light[2]).color(col[0], col[1], col[2]);
        if (roof != null) g.texture(roof); else g.untextured();
        drawn.clear();
        lips.clear();
        courseBase = base;
        boolean[] cell = new boolean[(gw - 1) * (gh - 1)];
        for (int j = 0; j < gh - 1; j++) {
            for (int i = 0; i < gw - 1; i++) {
                float d00 = d[j * gw + i], d10 = d[j * gw + i + 1], d01 = d[(j + 1) * gw + i], d11 = d[(j + 1) * gw + i + 1];
                if (Float.isNaN(d00) || Float.isNaN(d10) || Float.isNaN(d01) || Float.isNaN(d11)) continue;
                if (Math.min(Math.min(d00, d10), Math.min(d01, d11)) < -st.eave() - 1e-3f) continue;
                cell[j * (gw - 1) + i] = true;
                float x0 = ox + i * 0.5f - 1f, z0 = oz + j * 0.5f - 1f, x1 = x0 + 0.5f, z1 = z0 + 0.5f;
                float h00 = height(d00, base, st), h10 = height(d10, base, st), h01 = height(d01, base, st), h11 = height(d11, base, st);
                // split along the diagonal that follows the roof's hips and valleys
                if (mainDiagonal(sh, gw, i, j, base, st, h00, h10, h01, h11, 0f)) {
                    tri(g, x0, h00, z0, d00, x1, h10, z0, d10, x1, h11, z1, d11);
                    tri(g, x0, h00, z0, d00, x1, h11, z1, d11, x0, h01, z1, d01);
                } else {
                    tri(g, x0, h00, z0, d00, x1, h10, z0, d10, x0, h01, z1, d01);
                    tri(g, x1, h10, z0, d10, x1, h11, z1, d11, x0, h01, z1, d01);
                }
            }
        }
        // soffits: the underside of the overhang, seen from the street. One-sided (facing down), so
        // from above it is culled and can't show through gaps in the roof art as light strips
        if (RoofMesh.light) {
            // light roofs: the surface above plus the gable ends, nothing else
            gables(g, sh.gables(), ox, oz, base, gableWall);
            if (roof != null) g.texture(roof);
            drawn.clear();
            lips.clear();
            return;
        }
        boolean wasOneSided = g.isOneSided();
        g.oneSided(true).untextured().light(light[0], light[1], light[2]);
        for (int j = 0; j < gh - 1; j++) {
            for (int i = 0; i < gw - 1; i++) {
                if (!cell[j * (gw - 1) + i]) continue;
                float d00 = d[j * gw + i], d10 = d[j * gw + i + 1], d01 = d[(j + 1) * gw + i], d11 = d[(j + 1) * gw + i + 1];
                // overhang: painted soffit; over the rooms: the plain boards under the roof (porches)
                boolean over = Math.min(Math.min(d00, d10), Math.min(d01, d11)) < -1e-3f;
                float[] tr = trim();
                if (over || !detailed) g.color(tr[0] * 0.78f, tr[1] * 0.78f, tr[2] * 0.76f);
                else g.color(0.72f, 0.66f, 0.56f);
                float x0 = ox + i * 0.5f - 1f, z0 = oz + j * 0.5f - 1f, x1 = x0 + 0.5f, z1 = z0 + 0.5f;
                // A thicker roof (was 0.04) so the underside can't show through the top
                // in the distant iso/overview cameras; the 0.16 fascia still closes the edge
                float s = -0.14f;
                float h00 = height(d00, base, st) + s, h10 = height(d10, base, st) + s, h01 = height(d01, base, st) + s, h11 = height(d11, base, st) + s;
                // the same diagonal as the roof above, so the underside never pokes through it at
                // hips, ridges and valleys (it showed as flickering light patches on the roof)
                if (mainDiagonal(sh, gw, i, j, base, st, h00, h10, h01, h11, s)) {
                    under(g, x0, h00, z0, x1, h10, z0, x1, h11, z1);
                    under(g, x0, h00, z0, x1, h11, z1, x0, h01, z1);
                } else {
                    under(g, x0, h00, z0, x1, h10, z0, x0, h01, z1);
                    under(g, x1, h10, z0, x1, h11, z1, x0, h01, z1);
                }
            }
        }
        g.oneSided(wasOneSided);
        gables(g, sh.gables(), ox, oz, base, gableWall);
        edges(g, sh, cell, ox, oz, base, ground, st);
        if (remastered) {
            // the shingle rows last and untextured, so they never disturb the roof art's own state
            g.untextured().color(col[0] * 0.62f, col[1] * 0.62f, col[2] * 0.62f);
            for (float[] q : lips) g.quad(q[0], q[1], q[2], q[3], q[4], q[5], q[6], q[7], q[8], q[9], q[10], q[11], q[12], q[13], q[14]);
            lips.clear();
            creases(g, col);
            chimney(g, cell, gw, ox, oz, base, st, d);
            if (roof != null) g.texture(roof);
            drawn.clear();
        }
    }

    // ------------------------------------------------------------------ remastered roofs

    private static float courseBase;
    /** Shingle-row lips of the roof being drawn: 4 corners + outward normal. */
    private static final List<float[]> lips = new ArrayList<>();

    /**
     * Shingle courses on one roof triangle: at every COURSE of rise a lip (the bottom edge of the
     * course above) stands out from the slope. Lit from the sun's side it reads as rows of shingles.
     */
    private static void courses(GeometryBuilder g, float ax, float ay, float az, float bx, float by, float bz,
                                float cx, float cy, float cz, float nx, float ny, float nz) {
        if (ny > 0.985f) return;                                   // flat tops: no rows
        float lo = Math.min(ay, Math.min(by, cy)), hi = Math.max(ay, Math.max(by, cy));
        float dl = (float) Math.sqrt(nx * nx + nz * nz);
        if (dl < 1e-4f) return;
        float sx = nx / dl, sz = nz / dl;                         // downslope, on the ground
        int k0 = (int) Math.ceil((lo - courseBase) / COURSE - 1e-4f), k1 = (int) Math.floor((hi - courseBase) / COURSE + 1e-4f);
        float[][] v = {{ax, ay, az}, {bx, by, bz}, {cx, cy, cz}};
        for (int k = Math.max(1, k0); k <= k1; k++) {
            float y = courseBase + k * COURSE;
            float[] p = new float[6];
            int n = 0;
            for (int e = 0; e < 3 && n < 6; e++) {
                float[] u = v[e], w = v[(e + 1) % 3];
                if ((u[1] - y) * (w[1] - y) > 0 || Math.abs(w[1] - u[1]) < 1e-6f) continue;
                float t = (y - u[1]) / (w[1] - u[1]);
                if (t < 0 || t > 1) continue;
                p[n++] = u[0] + (w[0] - u[0]) * t; p[n++] = y; p[n++] = u[2] + (w[2] - u[2]) * t;
                if (n == 6 && Math.abs(p[0] - p[3]) + Math.abs(p[2] - p[5]) < 1e-4f) n = 3;
            }
            if (n < 6) continue;
            float ox = nx * LIP, oy = ny * LIP, oz = nz * LIP;
            lips.add(new float[]{p[0], p[1], p[2], p[3], p[4], p[5], p[3] + ox, p[4] + oy, p[5] + oz, p[0] + ox, p[1] + oy, p[2] + oz, sx, 0, sz});
        }
    }

    /** Raised caps along ridges and hips, flashing down the valleys: every edge where two roof triangles meet at an angle. */
    private static void creases(GeometryBuilder g, float[] col) {
        java.util.Map<String, float[]> first = new java.util.HashMap<>();
        List<float[][]> crest = new ArrayList<>(), valley = new ArrayList<>();
        for (float[] t : drawn) {
            for (int e = 0; e < 3; e++) {
                int a = e * 3, b = ((e + 1) % 3) * 3, o = ((e + 2) % 3) * 3;
                String ka = key(t[a], t[a + 1], t[a + 2]), kb = key(t[b], t[b + 1], t[b + 2]);
                String k = ka.compareTo(kb) < 0 ? ka + "|" + kb : kb + "|" + ka;
                float[] prev = first.remove(k);
                if (prev == null) { first.put(k, new float[]{t[a], t[a + 1], t[a + 2], t[b], t[b + 1], t[b + 2], t[o], t[o + 1], t[o + 2], t[9], t[10], t[11]}); continue; }
                float dot = prev[9] * t[9] + prev[10] * t[10] + prev[11] * t[11];
                if (dot > 0.9f) continue;                           // nearly one plane (the grid's own diagonals): no crease
                // convex (a crest) when this triangle's far corner lies below the other triangle's plane
                float px = t[o] - prev[0], py = t[o + 1] - prev[1], pz = t[o + 2] - prev[2];
                boolean convex = px * prev[9] + py * prev[10] + pz * prev[11] < 0;
                float[][] seg = {{t[a], t[a + 1], t[a + 2]}, {t[b], t[b + 1], t[b + 2]}, {prev[9] + t[9], prev[10] + t[10], prev[11] + t[11]}};
                (convex ? crest : valley).add(seg);
            }
        }
        g.untextured();
        g.color(0.46f, 0.47f, 0.48f);
        for (float[][] s : valley) strip(g, s, FLASH_W, 0.012f);
        g.color(col[0] * 0.55f, col[1] * 0.55f, col[2] * 0.55f);
        for (float[][] s : crest) cap(g, s);
    }

    private static String key(float x, float y, float z) { return Math.round(x * 100) + "," + Math.round(y * 100) + "," + Math.round(z * 100); }

    /** A flat strip of width w lying on the crease, lifted by `lift` along the averaged normal. */
    private static void strip(GeometryBuilder g, float[][] s, float w, float lift) {
        float[] a = s[0], b = s[1], n = norm(s[2]);
        float ex = b[0] - a[0], ey = b[1] - a[1], ez = b[2] - a[2];
        float sx = ey * n[2] - ez * n[1], sy = ez * n[0] - ex * n[2], sz = ex * n[1] - ey * n[0];
        float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1e-6f) return;
        sx *= w * 0.5f / sl; sy *= w * 0.5f / sl; sz *= w * 0.5f / sl;
        float lx = n[0] * lift, ly = n[1] * lift, lz = n[2] * lift;
        g.quad(a[0] - sx + lx, a[1] - sy + ly, a[2] - sz + lz, b[0] - sx + lx, b[1] - sy + ly, b[2] - sz + lz,
               b[0] + sx + lx, b[1] + sy + ly, b[2] + sz + lz, a[0] + sx + lx, a[1] + sy + ly, a[2] + sz + lz, n[0], n[1], n[2]);
    }

    /** A ridge cap: a little roof of its own over the crease (two boards meeting CAP_H above it). */
    private static void cap(GeometryBuilder g, float[][] s) {
        float[] a = s[0], b = s[1], n = norm(s[2]);
        float ex = b[0] - a[0], ey = b[1] - a[1], ez = b[2] - a[2];
        float sx = ey * n[2] - ez * n[1], sy = ez * n[0] - ex * n[2], sz = ex * n[1] - ey * n[0];
        float sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
        if (sl < 1e-6f) return;
        sx *= CAP_W / sl; sy *= CAP_W / sl; sz *= CAP_W / sl;
        float tx = n[0] * CAP_H, ty = n[1] * CAP_H, tz = n[2] * CAP_H, bx = -n[0] * 0.01f, by = -n[1] * 0.01f, bz = -n[2] * 0.01f;
        for (int side = -1; side <= 1; side += 2) {
            float ox = sx * side, oy = sy * side, oz = sz * side;
            float[] on = norm(new float[]{ox / CAP_W + n[0], oy / CAP_W + n[1], oz / CAP_W + n[2]});
            g.quad(a[0] + tx, a[1] + ty, a[2] + tz, b[0] + tx, b[1] + ty, b[2] + tz,
                   b[0] + ox + bx, b[1] + oy + by, b[2] + oz + bz, a[0] + ox + bx, a[1] + oy + by, a[2] + oz + bz, on[0], on[1], on[2]);
        }
    }

    private static float[] norm(float[] v) {
        float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        return l < 1e-6f ? new float[]{0, 1, 0} : new float[]{v[0] / l, v[1] / l, v[2] / l};
    }

    /** A brick chimney through the roof of a bigger house, just below the crest, part way along it. */
    private static void chimney(GeometryBuilder g, boolean[] cell, int gw, int ox, int oz, float base, Style st, float[] d) {
        int n = 0;
        for (boolean c : cell) if (c) n++;
        if (n < 4 * 30) return;                                    // cells are half tiles: 30+ tiles of roof
        int gh = d.length / gw;
        float best = -1;
        for (float v : d) if (!Float.isNaN(v)) best = Math.max(best, v);
        if (best <= 0.6f) return;
        List<int[]> top = new ArrayList<>();
        for (int j = 1; j < gh - 1; j++)
            for (int i = 1; i < gw - 1; i++) {
                float v = d[j * gw + i];
                if (!Float.isNaN(v) && v >= best - 0.26f) top.add(new int[]{i, j});
            }
        if (top.isEmpty()) return;
        int third = Math.max(1, top.size() / 3);
        int[] p = top.get(Math.min(top.size() - 1, top.size() / 3 + Math.floorMod(ox * 31 + oz * 17, third)));
        float x = ox + p[0] * 0.5f - 1f, z = oz + p[1] * 0.5f - 1f;
        float roofH = base + Math.min(d[p[1] * gw + p[0]] * st.slope(), st.maxRise());
        float lowH = roofH - 0.6f, topH = roofH + 0.85f, r = 0.3f;
        float[] keep = g.colorNow();
        g.untextured().color(0.52f, 0.27f, 0.2f);
        boxSides(g, x - r, x + r, lowH, topH, z - r, z + r);
        g.color(0.66f, 0.62f, 0.56f);                              // the cap stone
        boxSides(g, x - r - 0.04f, x + r + 0.04f, topH, topH + 0.09f, z - r - 0.04f, z + r + 0.04f);
        g.quad(x - r - 0.04f, topH + 0.09f, z - r - 0.04f, x + r + 0.04f, topH + 0.09f, z - r - 0.04f, x + r + 0.04f, topH + 0.09f, z + r + 0.04f, x - r - 0.04f, topH + 0.09f, z + r + 0.04f, 0, 1, 0);
        g.color(0.42f, 0.26f, 0.2f);                               // the flue pot
        boxSides(g, x - 0.1f, x + 0.1f, topH + 0.09f, topH + 0.32f, z - 0.1f, z + 0.1f);
        g.color(0.08f, 0.07f, 0.07f);
        g.quad(x - 0.08f, topH + 0.31f, z - 0.08f, x + 0.08f, topH + 0.31f, z - 0.08f, x + 0.08f, topH + 0.31f, z + 0.08f, x - 0.08f, topH + 0.31f, z + 0.08f, 0, 1, 0);
        g.color(keep[0], keep[1], keep[2]);
    }

    private static void boxSides(GeometryBuilder g, float x0, float x1, float y0, float y1, float z0, float z1) {
        g.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1);
        g.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1);
        g.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0);
        g.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0);
    }


    /**
     * True to split a cell along its 00-11 diagonal. The diagonal whose midpoint is closest to the
     * true roof at the cell's centre is the crease (hip, ridge or valley) running through it.
     */
    private static boolean mainDiagonal(Shape sh, int gw, int i, int j, float base, Style st,
                                        float h00, float h10, float h01, float h11, float offset) {
        float c = sh.centre()[j * (gw - 1) + i];
        if (Float.isNaN(c)) return Math.abs(h00 - h11) <= Math.abs(h10 - h01);
        float hc = height(c, base, st) + offset;
        return Math.abs((h00 + h11) * 0.5f - hc) <= Math.abs((h10 + h01) * 0.5f - hc);
    }

    /** One downward-facing triangle of the roof's underside. */
    private static void under(GeometryBuilder g, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz) {
        float ux = bx - ax, uy = by - ay, uz = bz - az, vx = cx - ax, vy = cy - ay, vz = cz - az;
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        if (ny > 0) { nx = -nx; ny = -ny; nz = -nz; }
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-6f) return;
        g.triUV(ax, ay, az, 0, 0, bx, by, bz, 0, 0, cx, cy, cz, 0, 0, nx / l, ny / l, nz / l);
    }

    /** x + z of the roof's corner (main thread: one roof is built at a time). */
    private static float uvOrigin;

    private static float height(float dist, float base, Style st) {
        return base + Math.min(dist * st.slope(), st.maxRise());
    }

    private static void tri(GeometryBuilder g, float ax, float ay, float az, float ad,
                            float bx, float by, float bz, float bd, float cx, float cy, float cz, float cd) {
        float ux = bx - ax, uy = by - ay, uz = bz - az, vx = cx - ax, vy = cy - ay, vz = cz - az;
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        if (ny < 0) { nx = -nx; ny = -ny; nz = -nz; }
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-6f) return;
        if (remastered) {
            drawn.add(new float[]{ax, ay, az, bx, by, bz, cx, cy, cz, nx / l, ny / l, nz / l});
            courses(g, ax, ay, az, bx, by, bz, cx, cy, cz, nx / l, ny / l, nz / l);
        }
        if (surface != null) { surface.triangle(g, ax, ay, az, bx, by, bz, cx, cy, cz, nx / l, ny / l, nz / l); return; }
        // shingle rows run along the contour lines (v = distance from the eaves), u along the roof
        // u from the building's own corner: world coordinates (10000s) would leave the texture's
        // uv range and lose precision
        float o = uvOrigin;
        g.triUV(ax, ay, az, (ax + az - o) * 1.2f, -ad * 3f, bx, by, bz, (bx + bz - o) * 1.2f, -bd * 3f,
                cx, cy, cz, (cx + cz - o) * 1.2f, -cd * 3f, nx / l, ny / l, nz / l);
    }

    /** Triangular walls closing the free ends of gabled wings. */
    private static void gables(GeometryBuilder g, List<float[]> gables, int ox, int oz, float base, float[] wall) {
        g.untextured().color(wall[0], wall[1], wall[2]);
        for (float[] gb : gables) {
            if (gb.length >= 9) {
                // a wall piece under a free roof edge (a roof read from the game's roof plan): rise gb[4] at
                // (x0, z0), gb[7] at (x1, z1)
                float ax = ox + gb[0], az = oz + gb[1], bx = ox + gb[2], bz = oz + gb[3];
                float ha = base + gb[4], hb = base + gb[7];
                g.triUV(ax, base, az, 0, 0, bx, base, bz, 0, 0, bx, hb, bz, 0, 0, gb[5], 0, gb[6]);
                g.triUV(ax, base, az, 0, 0, bx, hb, bz, 0, 0, ax, ha, az, 0, 0, gb[5], 0, gb[6]);
                g.triUV(bx, base, bz, 0, 0, ax, base, az, 0, 0, bx, hb, bz, 0, 0, -gb[5], 0, -gb[6]);
                g.triUV(bx, hb, bz, 0, 0, ax, base, az, 0, 0, ax, ha, az, 0, 0, -gb[5], 0, -gb[6]);
                continue;
            }
            float x0 = ox + gb[0], z0 = oz + gb[1], x1 = ox + gb[2], z1 = oz + gb[3], rise = gb[4];
            float xm = (x0 + x1) * 0.5f, zm = (z0 + z1) * 0.5f;
            g.triUV(x0, base, z0, 0, 0, x1, base, z1, 0, 0, xm, base + rise, zm, 0, 0, gb[5], 0, gb[6]);
            g.triUV(x1, base, z1, 0, 0, x0, base, z0, 0, 0, xm, base + rise, zm, 0, 0, -gb[5], 0, -gb[6]);
        }
    }

    /**
     * Fascia boards on every outside edge of the roof. Level eave edges (all at the eave height)
     * also get a gutter, joined into runs, with a downpipe at each end of a run.
     */
    private static void edges(GeometryBuilder g, Shape sh, boolean[] cell, int ox, int oz, float base, float ground, Style st) {
        int w = sh.w(), h = sh.h();
        int gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1, cw = gw - 1, chh = gh - 1;
        float[] d = sh.d();
        float eaveH = height(-st.eave(), base, st);
        // gutter runs: {x0, z0, x1, z1, nx, nz} in world units, merged along straight lines
        List<float[]> runs = new ArrayList<>();
        g.untextured();
        // horizontal grid lines (edges along x) and vertical ones (along z)
        for (int pass = 0; pass < 2; pass++) {
            boolean alongX = pass == 0;
            int lines = alongX ? gh : gw, segs = alongX ? cw : chh;
            for (int L = 0; L < lines; L++) {
                float[] open = null;
                for (int s = 0; s < segs; s++) {
                    // the two cells on either side of this segment
                    boolean a, b;
                    int pi, pj, qi, qj;
                    if (alongX) {
                        a = L > 0 && cell[(L - 1) * cw + s];
                        b = L < chh && cell[L * cw + s];
                        pi = s; pj = L; qi = s + 1; qj = L;
                    } else {
                        a = L > 0 && cell[s * cw + L - 1];
                        b = L < cw && cell[s * cw + L];
                        pi = L; pj = s; qi = L; qj = s + 1;
                    }
                    float[] seg = null;
                    if (a != b) {
                        float nx = alongX ? 0 : (a ? 1 : -1), nz = alongX ? (a ? 1 : -1) : 0;
                        float px = ox + pi * 0.5f - 1f, pz = oz + pj * 0.5f - 1f, qx = ox + qi * 0.5f - 1f, qz = oz + qj * 0.5f - 1f;
                        float hp = height(d[pj * gw + pi], base, st), hq = height(d[qj * gw + qi], base, st);
                        fascia(g, px, hp, pz, qx, hq, qz, nx, nz);
                        if (Math.abs(hp - eaveH) < 1e-3f && Math.abs(hq - eaveH) < 1e-3f) seg = new float[]{px, pz, qx, qz, nx, nz};
                    }
                    if (seg != null && open != null && open[4] == seg[4] && open[5] == seg[5]) {
                        open[2] = seg[2]; open[3] = seg[3];
                    } else {
                        if (open != null) runs.add(open);
                        open = seg;
                    }
                }
                if (open != null) runs.add(open);
            }
        }
        if (!detailed) return;                 // simple style: no gutters or downpipes
        g.color(GUTTER_COL[0], GUTTER_COL[1], GUTTER_COL[2]);
        List<float[]> pipes = new ArrayList<>();
        for (float[] r : runs) {
            gutter(g, r, eaveH);
            float len = Math.abs(r[2] - r[0]) + Math.abs(r[3] - r[1]);
            if (len < 1.5f) continue;
            for (int e = 0; e < 2; e++) {
                float ex = e == 0 ? r[0] : r[2], ez = e == 0 ? r[1] : r[3];
                float dx = Math.signum(r[2] - r[0]) * (e == 0 ? 1 : -1), dz = Math.signum(r[3] - r[1]) * (e == 0 ? 1 : -1);
                // at the gutter's centre line, just inside the run's end
                float px = ex + dx * (st.eave() + 0.12f) + r[4] * (0.012f + GUTTER * 0.5f);
                float pz = ez + dz * (st.eave() + 0.12f) + r[5] * (0.012f + GUTTER * 0.5f);
                boolean dup = false;
                for (float[] p : pipes) if (Math.abs(p[0] - px) < 1.2f && Math.abs(p[1] - pz) < 1.2f) { dup = true; break; }
                if (dup) continue;
                pipes.add(new float[]{px, pz, r[4], r[5]});
            }
        }
        for (float[] p : pipes) downpipe(g, p[0], p[1], p[2], p[3], st.eave(), eaveH, ground);
    }

    /** A board facing outward under one roof edge segment (both sides, so it reads from below). */
    private static void fascia(GeometryBuilder g, float px, float hp, float pz, float qx, float hq, float qz, float nx, float nz) {
        float[] tr = trim();
        g.color(tr[0], tr[1], tr[2]);
        float o = 0.01f;
        g.quad(px + nx * o, hp - FASCIA, pz + nz * o, qx + nx * o, hq - FASCIA, qz + nz * o,
                qx + nx * o, hq + 0.02f, qz + nz * o, px + nx * o, hp + 0.02f, pz + nz * o, nx, 0, nz);
    }

    /** A box gutter hung on the fascia along a level eave run. */
    private static void gutter(GeometryBuilder g, float[] r, float eaveH) {
        float nx = r[4], nz = r[5];
        float x0 = Math.min(r[0], r[2]), x1 = Math.max(r[0], r[2]), z0 = Math.min(r[1], r[3]), z1 = Math.max(r[1], r[3]);
        float yb = eaveH - FASCIA - 0.02f, yt = eaveH - 0.02f;
        // the gutter sits outside the fascia
        float o0 = 0.012f, o1 = 0.012f + GUTTER;
        float ax0, ax1, az0, az1;
        if (nz != 0) { ax0 = x0; ax1 = x1; az0 = z0 + nz * o0; az1 = z0 + nz * o1; }
        else { az0 = z0; az1 = z1; ax0 = x0 + nx * o0; ax1 = x0 + nx * o1; }
        float lx = Math.min(ax0, ax1), hx = Math.max(ax0, ax1), lz = Math.min(az0, az1), hz = Math.max(az0, az1);
        boxFaces(g, lx, hx, yb, yt, lz, hz, true);
        // the dark inside of the trough
        g.color(0.25f, 0.25f, 0.25f);
        float in = 0.015f;
        g.quad(lx + in, yt - 0.005f, lz + in, hx - in, yt - 0.005f, lz + in, hx - in, yt - 0.005f, hz - in, lx + in, yt - 0.005f, hz - in, 0, 1, 0);
        g.color(GUTTER_COL[0], GUTTER_COL[1], GUTTER_COL[2]);
    }

    /** A downpipe from the gutter to the ground, with an elbow back to the wall and a shoe at the foot. */
    private static void downpipe(GeometryBuilder g, float px, float pz, float nx, float nz, float eave, float eaveH, float ground) {
        float r = PIPE * 0.5f;
        float top = eaveH - FASCIA - 0.02f;
        // vertical run against the wall, which is `eave` back from the roof edge
        float back = eave + 0.012f + GUTTER * 0.5f - r - 0.01f;
        float wx = px - nx * back, wz = pz - nz * back;
        float bendTop = top - 0.25f;
        boxFaces(g, wx - r, wx + r, ground + 0.05f, bendTop, wz - r, wz + r, false);
        // elbow from the gutter back to the wall
        float gx = px, gz = pz;
        float lx = Math.min(gx, wx) - r, hx = Math.max(gx, wx) + r, lz = Math.min(gz, wz) - r, hz = Math.max(gz, wz) + r;
        boxFaces(g, lx, hx, bendTop, bendTop + PIPE, lz, hz, false);
        boxFaces(g, gx - r, gx + r, bendTop, top, gz - r, gz + r, false);
        // shoe kicking out at the bottom
        float sx = wx + nx * 0.18f, sz = wz + nz * 0.18f;
        boxFaces(g, Math.min(wx, sx) - r, Math.max(wx, sx) + r, ground + 0.02f, ground + 0.02f + PIPE, Math.min(wz, sz) - r, Math.max(wz, sz) + r, false);
    }

    private static void boxFaces(GeometryBuilder g, float x0, float x1, float y0, float y1, float z0, float z1, boolean bottom) {
        g.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1);
        g.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1);
        g.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0);
        g.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0);
        g.quad(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, 0, 1, 0);
        if (bottom) g.quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0);
    }

    /** Edge segments between covered and uncovered tiles, as {x0, z0, x1, z1} in footprint-local units. */
    static List<float[]> boundary(boolean[][] t) {
        int h = t.length, w = t[0].length;
        List<float[]> out = new ArrayList<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!t[y][x]) continue;
                if (y == 0 || !t[y - 1][x]) out.add(new float[]{x, y, x + 1, y});
                if (y == h - 1 || !t[y + 1][x]) out.add(new float[]{x, y + 1, x + 1, y + 1});
                if (x == 0 || !t[y][x - 1]) out.add(new float[]{x, y, x, y + 1});
                if (x == w - 1 || !t[y][x + 1]) out.add(new float[]{x + 1, y, x + 1, y + 1});
            }
        }
        return out;
    }

    private static boolean cov(boolean[][] t, int x, int z) {
        return z >= 0 && z < t.length && x >= 0 && x < t[0].length && t[z][x];
    }

    /** {x, z, w, d} when the covered tiles form one solid rectangle, else null. */
    static int[] rectangle(boolean[][] t) {
        int h = t.length, w = t[0].length;
        int minX = w, minZ = h, maxX = -1, maxZ = -1, n = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (t[y][x]) {
            n++;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x); minZ = Math.min(minZ, y); maxZ = Math.max(maxZ, y);
        }
        if (n == 0) return null;
        int rw = maxX - minX + 1, rd = maxZ - minZ + 1;
        return rw * rd == n ? new int[]{minX, minZ, rw, rd} : null;
    }
}

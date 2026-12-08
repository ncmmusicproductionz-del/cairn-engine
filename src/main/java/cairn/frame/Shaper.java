/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

/**
 * Builds simple solids in an object's local space and writes them into a {@link GeometryBuilder}.
 *
 * Local space: x to the object's right, y up, z toward its front. The object stands at
 * (cx, y0, cz) in render space and is turned by yaw (local +z points to (sin yaw, cos yaw)).
 * Faces are textured with tiling materials (UVs in world units times the material scale) or,
 * for a "front" picture such as a fridge door, with the whole picture stretched over the face.
 */
public final class Shaper {

    private final GeometryBuilder g;
    private float cx, y0, cz, c = 1, s = 0;

    /** A texture for a part: tiling (scale = repeats per unit) or stretched (scale <= 0). */
    public record Mat(TexInfo tex, float scale) {
        public static Mat tiled(TexInfo t, float scale) { return new Mat(t, scale); }
        public static Mat picture(TexInfo t) { return new Mat(t, 0f); }
    }

    public static final int TOP = 1, BOTTOM = 2, FRONT = 4, BACK = 8, LEFT = 16, RIGHT = 32, ALL = 63, SIDES = 60;

    public Shaper(GeometryBuilder g) { this.g = g; }

    public GeometryBuilder geo() { return g; }

    public Shaper place(float x, float y, float z, float yaw) {
        cx = x; y0 = y; cz = z;
        c = (float) Math.cos(yaw);
        s = (float) Math.sin(yaw);
        fine = g.fine(x, z);
        return this;
    }

    public Shaper color(float r, float gg, float b) { g.color(r, gg, b); return this; }

    public Shaper color(float[] rgb) { g.color(rgb[0], rgb[1], rgb[2]); return this; }

    public Shaper light(float[] l) { g.light(l[0], l[1], l[2]); return this; }

    public Shaper light(float r, float gg, float b) { g.light(r, gg, b); return this; }

    /** World position of a point in the placed object's own axes. */
    public float worldX(float lx, float lz) { return wx(lx, lz); }

    public float worldZ(float lx, float lz) { return wz(lx, lz); }

    public float baseY() { return y0; }

    private float wx(float lx, float lz) { return cx + lx * c + lz * s; }

    private float wz(float lx, float lz) { return cz - lx * s + lz * c; }

    /** Keep whatever texture state the builder is in (projected art, for GeometryBuilder.box). */
    public static final Mat KEEP = new Mat(null, 1f);

    private void use(Mat m) {
        if (m == KEEP) return;
        if (m == null || m.tex() == null) g.untextured();
        else g.texture(m.tex());
    }

    /** Edge bevel of fine meshes (render units: 1 = a tile). */
    public static final float BEVEL = 0.018f;
    /** Pieces placed where the builder wants fine meshes get bevelled edges and rounder parts. */
    private boolean fine = true;

    /** Whether the placed piece gets the fine mesh (set by {@link #place} from the builder's detail area). */
    public boolean fine() { return fine; }

    /**
     * Axis-aligned (local) box. {@code faces} picks the faces to emit; {@code front} (may be null)
     * replaces the material on the front face with a stretched picture.
     *
     * Fine meshes bevel every edge between two emitted faces (and round off the corners where
     * three meet): the edges catch the light like real furniture instead of meeting in a hard
     * crease. A box with a face left out (standing on the floor, against a wall) keeps that
     * edge square, so it still meets what it stands on. Thin parts are bevelled less.
     */
    public void box(Mat m, float x0, float x1, float yb, float yt, float z0, float z1, int faces, Mat front) {
        float minExt = Math.min(x1 - x0, Math.min(yt - yb, z1 - z0));
        float b = fine ? Math.min(BEVEL, minExt * 0.22f) : 0f;
        if (b < 0.004f) { plainBox(m, x0, x1, yb, yt, z0, z1, faces, front); return; }
        boolean T = (faces & TOP) != 0, B = (faces & BOTTOM) != 0, F = (faces & FRONT) != 0,
                K = (faces & BACK) != 0, L = (faces & LEFT) != 0, R = (faces & RIGHT) != 0;
        float sc = m == null ? 1f : m.scale();
        // the faces, inset where a bevel runs along their border
        float ax0 = x0 + (L ? b : 0), ax1 = x1 - (R ? b : 0);
        float ay0 = yb + (B ? b : 0), ay1 = yt - (T ? b : 0);
        float az0 = z0 + (K ? b : 0), az1 = z1 - (F ? b : 0);
        if (T) { use(m); face(ax0, yt, az0, ax1, yt, az0, ax1, yt, az1, ax0, yt, az1, 0, 1, 0, uvT(sc, ax0, az0), uvT(sc, ax1, az0), uvT(sc, ax1, az1), uvT(sc, ax0, az1)); }
        if (B) { use(m); face(ax0, yb, az0, ax1, yb, az0, ax1, yb, az1, ax0, yb, az1, 0, -1, 0, uvT(sc, ax0, az0), uvT(sc, ax1, az0), uvT(sc, ax1, az1), uvT(sc, ax0, az1)); }
        if (F) {
            Mat fm = front != null ? front : m;
            use(fm);
            float[][] uv = fm != null && fm.scale() <= 0 ? picPart(x0, x1, yb, yt, ax0, ax1, ay0, ay1) : sideAt(sc, ax0, ax1, ay0, ay1, yt);
            face(ax0, ay0, z1, ax1, ay0, z1, ax1, ay1, z1, ax0, ay1, z1, 0, 0, 1, uv[0], uv[1], uv[2], uv[3]);
        }
        if (K) { use(m); float[][] uv = sideAt(sc, -ax1, -ax0, ay0, ay1, yt); face(ax1, ay0, z0, ax0, ay0, z0, ax0, ay1, z0, ax1, ay1, z0, 0, 0, -1, uv[0], uv[1], uv[2], uv[3]); }
        if (L) { use(m); float[][] uv = sideAt(sc, az0, az1, ay0, ay1, yt); face(x0, ay0, az0, x0, ay0, az1, x0, ay1, az1, x0, ay1, az0, -1, 0, 0, uv[0], uv[1], uv[2], uv[3]); }
        if (R) { use(m); float[][] uv = sideAt(sc, -az1, -az0, ay0, ay1, yt); face(x1, ay0, az1, x1, ay0, az0, x1, ay1, az0, x1, ay1, az1, 1, 0, 0, uv[0], uv[1], uv[2], uv[3]); }
        use(m);
        float h = 0.70710677f;
        // the four top edges, the four bottom ones, the four upright ones
        if (T && F) bevel(ax0, yt, az1, ax1, yt, az1, ax1, ay1, z1, ax0, ay1, z1, 0, h, h, sc);
        if (T && K) bevel(ax1, yt, az0, ax0, yt, az0, ax0, ay1, z0, ax1, ay1, z0, 0, h, -h, sc);
        if (T && L) bevel(ax0, yt, az0, ax0, yt, az1, x0, ay1, az1, x0, ay1, az0, -h, h, 0, sc);
        if (T && R) bevel(ax1, yt, az1, ax1, yt, az0, x1, ay1, az0, x1, ay1, az1, h, h, 0, sc);
        if (B && F) bevel(ax0, ay0, z1, ax1, ay0, z1, ax1, yb, az1, ax0, yb, az1, 0, -h, h, sc);
        if (B && K) bevel(ax1, ay0, z0, ax0, ay0, z0, ax0, yb, az0, ax1, yb, az0, 0, -h, -h, sc);
        if (B && L) bevel(x0, ay0, az0, x0, ay0, az1, ax0, yb, az1, ax0, yb, az0, -h, -h, 0, sc);
        if (B && R) bevel(x1, ay0, az1, x1, ay0, az0, ax1, yb, az0, ax1, yb, az1, h, -h, 0, sc);
        if (F && L) bevel(x0, ay0, az1, ax0, ay0, z1, ax0, ay1, z1, x0, ay1, az1, -h, 0, h, sc);
        if (F && R) bevel(ax1, ay0, z1, x1, ay0, az1, x1, ay1, az1, ax1, ay1, z1, h, 0, h, sc);
        if (K && L) bevel(ax0, ay0, z0, x0, ay0, az0, x0, ay1, az0, ax0, ay1, z0, -h, 0, -h, sc);
        if (K && R) bevel(x1, ay0, az0, ax1, ay0, z0, ax1, ay1, z0, x1, ay1, az0, h, 0, -h, sc);
        // corners where three bevelled faces meet
        float q = 0.57735026f;
        if (T && F && L) corner(ax0, yt, az1, ax0, ay1, z1, x0, ay1, az1, -q, q, q, sc);
        if (T && F && R) corner(ax1, yt, az1, x1, ay1, az1, ax1, ay1, z1, q, q, q, sc);
        if (T && K && L) corner(ax0, yt, az0, x0, ay1, az0, ax0, ay1, z0, -q, q, -q, sc);
        if (T && K && R) corner(ax1, yt, az0, ax1, ay1, z0, x1, ay1, az0, q, q, -q, sc);
        if (B && F && L) corner(ax0, yb, az1, x0, ay0, az1, ax0, ay0, z1, -q, -q, q, sc);
        if (B && F && R) corner(ax1, yb, az1, ax1, ay0, z1, x1, ay0, az1, q, -q, q, sc);
        if (B && K && L) corner(ax0, yb, az0, ax0, ay0, z0, x0, ay0, az0, -q, -q, -q, sc);
        if (B && K && R) corner(ax1, yb, az0, x1, ay0, az0, ax1, ay0, z0, q, -q, -q, sc);
    }

    /** One bevel strip (corners in order, any winding), lit along its 45-degree normal. */
    private void bevel(float ax, float ay, float az, float bx, float by, float bz, float qx, float qy, float qz,
                       float dx, float dy, float dz, float nx, float ny, float nz, float sc) {
        float k = sc > 0 ? sc : 1;
        // tiled along the strip: u by the longer of x / z, v across it
        boolean alongX = Math.abs(bx - ax) + Math.abs(qx - dx) >= Math.abs(bz - az) + Math.abs(qz - dz);
        float[] ua = alongX ? new float[]{ax * k, (ay + az) * k} : new float[]{az * k, (ay + ax) * k};
        float[] ub = alongX ? new float[]{bx * k, (by + bz) * k} : new float[]{bz * k, (by + bx) * k};
        float[] uc = alongX ? new float[]{qx * k, (qy + qz) * k} : new float[]{qz * k, (qy + qx) * k};
        float[] ud = alongX ? new float[]{dx * k, (dy + dz) * k} : new float[]{dz * k, (dy + dx) * k};
        face(ax, ay, az, bx, by, bz, qx, qy, qz, dx, dy, dz, nx, ny, nz, ua, ub, uc, ud);
    }

    private void corner(float ax, float ay, float az, float bx, float by, float bz, float qx, float qy, float qz,
                        float nx, float ny, float nz, float sc) {
        tri(ax, ay, az, bx, by, bz, qx, qy, qz, nx, ny, nz, sc);
    }

    /** The box without bevels (far away, thin parts, or fine meshes off). */
    private void plainBox(Mat m, float x0, float x1, float yb, float yt, float z0, float z1, int faces, Mat front) {
        float sc = m == null ? 1f : m.scale();
        if ((faces & TOP) != 0) {
            use(m);
            face(x0, yt, z0, x1, yt, z0, x1, yt, z1, x0, yt, z1, 0, 1, 0,
                    uvT(sc, x0, z0), uvT(sc, x1, z0), uvT(sc, x1, z1), uvT(sc, x0, z1));
        }
        if ((faces & BOTTOM) != 0) {
            use(m);
            face(x0, yb, z0, x1, yb, z0, x1, yb, z1, x0, yb, z1, 0, -1, 0,
                    uvT(sc, x0, z0), uvT(sc, x1, z0), uvT(sc, x1, z1), uvT(sc, x0, z1));
        }
        if ((faces & FRONT) != 0) {
            Mat fm = front != null ? front : m;
            use(fm);
            float[][] uv = fm != null && fm.scale() <= 0 ? pic() : side(sc, x0, x1, yb, yt);
            face(x0, yb, z1, x1, yb, z1, x1, yt, z1, x0, yt, z1, 0, 0, 1, uv[0], uv[1], uv[2], uv[3]);
        }
        if ((faces & BACK) != 0) {
            use(m);
            float[][] uv = side(sc, -x1, -x0, yb, yt);
            face(x1, yb, z0, x0, yb, z0, x0, yt, z0, x1, yt, z0, 0, 0, -1, uv[0], uv[1], uv[2], uv[3]);
        }
        if ((faces & LEFT) != 0) {
            use(m);
            float[][] uv = side(sc, z0, z1, yb, yt);
            face(x0, yb, z0, x0, yb, z1, x0, yt, z1, x0, yt, z0, -1, 0, 0, uv[0], uv[1], uv[2], uv[3]);
        }
        if ((faces & RIGHT) != 0) {
            use(m);
            float[][] uv = side(sc, -z1, -z0, yb, yt);
            face(x1, yb, z1, x1, yb, z0, x1, yt, z0, x1, yt, z1, 1, 0, 0, uv[0], uv[1], uv[2], uv[3]);
        }
    }

    public void box(Mat m, float x0, float x1, float yb, float yt, float z0, float z1) {
        box(m, x0, x1, yb, yt, z0, z1, ALL & ~BOTTOM, null);
    }

    /**
     * Upright prism (a cylinder with {@code sides} sides) around local (px, pz), radius r0 at the
     * bottom and r1 at the top (a cone or lamp shade when they differ). Top cap optional.
     */
    public void prism(Mat m, float px, float pz, float r0, float r1, float yb, float yt, int sides, boolean top, boolean bottom) {
        use(m);
        float sc = m == null ? 1f : m.scale();
        // Fine meshes: rounder (twice the sides for anything meant to be round, up to 24) and
        // smooth-shaded, so a pot, a lamp or a table leg reads round instead of faceted.
        boolean round = fine && sides >= 5;
        if (round) sides = Math.min(24, sides * 2);
        float circ = (float) (2 * Math.PI * Math.max(r0, r1));
        float slope = (r0 - r1) / Math.max(1e-3f, yt - yb);
        for (int i = 0; i < sides; i++) {
            double a0 = 2 * Math.PI * i / sides, a1 = 2 * Math.PI * (i + 1) / sides, am = (a0 + a1) * 0.5;
            float x0b = px + (float) Math.cos(a0) * r0, z0b = pz + (float) Math.sin(a0) * r0;
            float x1b = px + (float) Math.cos(a1) * r0, z1b = pz + (float) Math.sin(a1) * r0;
            float x0t = px + (float) Math.cos(a0) * r1, z0t = pz + (float) Math.sin(a0) * r1;
            float x1t = px + (float) Math.cos(a1) * r1, z1t = pz + (float) Math.sin(a1) * r1;
            float nx = (float) Math.cos(am), nz = (float) Math.sin(am), ny = slope;
            float nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            float u0 = sc > 0 ? circ * i / sides * sc : (float) i / sides, u1 = sc > 0 ? circ * (i + 1) / sides * sc : (float) (i + 1) / sides;
            float vb = sc > 0 ? 0 : 1, vt = sc > 0 ? -(yt - yb) * sc : 0;
            if (round) {
                float[] n0 = wn((float) Math.cos(a0), slope, (float) Math.sin(a0)), n1 = wn((float) Math.cos(a1), slope, (float) Math.sin(a1));
                faceN(x0b, yb, z0b, x1b, yb, z1b, x1t, yt, z1t, x0t, yt, z0t, n0, n1, n1, n0, nx / nl, ny / nl, nz / nl,
                        new float[]{u0, vb}, new float[]{u1, vb}, new float[]{u1, vt}, new float[]{u0, vt});
            } else {
                face(x0b, yb, z0b, x1b, yb, z1b, x1t, yt, z1t, x0t, yt, z0t, nx / nl, ny / nl, nz / nl,
                        new float[]{u0, vb}, new float[]{u1, vb}, new float[]{u1, vt}, new float[]{u0, vt});
            }
            if (top && r1 > 0) tri(px, yt, pz, x1t, yt, z1t, x0t, yt, z0t, 0, 1, 0, sc);
            if (bottom && r0 > 0) tri(px, yb, pz, x0b, yb, z0b, x1b, yb, z1b, 0, -1, 0, sc);
        }
    }

    /** A local normal, normalised and turned to the world. */
    private float[] wn(float nx, float ny, float nz) {
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        nx /= l; ny /= l; nz /= l;
        return new float[]{nx * c + nz * s, ny, -nx * s + nz * c};
    }

    /** A face with a normal per corner (already in world axes); fn (local) decides the winding. */
    private void faceN(float ax, float ay, float az, float bx, float by, float bz,
                       float qx, float qy, float qz, float dx, float dy, float dz,
                       float[] na, float[] nb, float[] nc, float[] nd, float fnx, float fny, float fnz,
                       float[] ua, float[] ub, float[] uc, float[] ud) {
        float wnx = fnx * c + fnz * s, wnz = -fnx * s + fnz * c;
        g.quadUVN(wx(ax, az), y0 + ay, wz(ax, az), ua[0], ua[1], na,
                wx(bx, bz), y0 + by, wz(bx, bz), ub[0], ub[1], nb,
                wx(qx, qz), y0 + qy, wz(qx, qz), uc[0], uc[1], nc,
                wx(dx, dz), y0 + dy, wz(dx, dz), ud[0], ud[1], nd, wnx, fny, wnz);
    }

    /** An upright picture card from local (x0,z0) to (x1,z1), between heights yb and yt. */
    public void card(Mat m, float x0, float z0, float x1, float z1, float yb, float yt) {
        use(m);
        float nx = z1 - z0, nz = -(x1 - x0);
        float l = (float) Math.sqrt(nx * nx + nz * nz);
        if (l < 1e-6f) return;
        face(x0, yb, z0, x1, yb, z1, x1, yt, z1, x0, yt, z0, nx / l, 0, nz / l,
                new float[]{0, 1}, new float[]{1, 1}, new float[]{1, 0}, new float[]{0, 0});
    }

    /** Any flat quad in local space (corners in order), the whole picture or tiled UVs over it. */
    public void quad(Mat m, float ax, float ay, float az, float bx, float by, float bz,
                     float cx2, float cy2, float cz2, float dx, float dy, float dz) {
        use(m);
        float ux = bx - ax, uy = by - ay, uz = bz - az, vx = dx - ax, vy = dy - ay, vz = dz - az;
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-6f) return;
        float sc = m == null ? 1f : m.scale();
        float lu = (float) Math.sqrt(ux * ux + uy * uy + uz * uz), lv = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
        float[] ua, ub, uc, ud;
        if (m != null && sc <= 0) { float[][] p = pic(); ua = p[0]; ub = p[1]; uc = p[2]; ud = p[3]; }
        else { ua = new float[]{0, 0}; ub = new float[]{lu * sc, 0}; uc = new float[]{lu * sc, lv * sc}; ud = new float[]{0, lv * sc}; }
        face(ax, ay, az, bx, by, bz, cx2, cy2, cz2, dx, dy, dz, nx / l, ny / l, nz / l, ua, ub, uc, ud);
    }

    private void tri(float ax, float ay, float az, float bx, float by, float bz, float qx, float qy, float qz,
                     float nx, float ny, float nz, float sc) {
        float k = sc > 0 ? sc : 1;
        float wnx = nx * c + nz * s, wnz = -nx * s + nz * c;
        g.triUV(wx(ax, az), y0 + ay, wz(ax, az), ax * k, az * k,
                wx(bx, bz), y0 + by, wz(bx, bz), bx * k, bz * k,
                wx(qx, qz), y0 + qy, wz(qx, qz), qx * k, qz * k, wnx, ny, wnz);
    }

    private void face(float ax, float ay, float az, float bx, float by, float bz,
                      float qx, float qy, float qz, float dx, float dy, float dz,
                      float nx, float ny, float nz, float[] ua, float[] ub, float[] uc, float[] ud) {
        float wnx = nx * c + nz * s, wnz = -nx * s + nz * c;
        g.quadUV(wx(ax, az), y0 + ay, wz(ax, az), ua[0], ua[1],
                wx(bx, bz), y0 + by, wz(bx, bz), ub[0], ub[1],
                wx(qx, qz), y0 + qy, wz(qx, qz), uc[0], uc[1],
                wx(dx, dz), y0 + dy, wz(dx, dz), ud[0], ud[1], wnx, ny, wnz);
    }

    private static float[] uvT(float sc, float x, float z) {
        float k = sc > 0 ? sc : 1;
        return new float[]{x * k, z * k};
    }

    /** Side face UVs: u along the face, v down from the top (texture top = face top). */
    private static float[][] side(float sc, float a0, float a1, float yb, float yt) {
        float k = sc > 0 ? sc : 1;
        return new float[][]{{a0 * k, (yt - yb) * k}, {a1 * k, (yt - yb) * k}, {a1 * k, 0}, {a0 * k, 0}};
    }

    /** Side UVs of the part [y0, y1] of a face whose top is yTop (so the bevelled face keeps the same texture). */
    private static float[][] sideAt(float sc, float a0, float a1, float y0, float y1, float yTop) {
        float k = sc > 0 ? sc : 1;
        return new float[][]{{a0 * k, (yTop - y0) * k}, {a1 * k, (yTop - y0) * k}, {a1 * k, (yTop - y1) * k}, {a0 * k, (yTop - y1) * k}};
    }

    /** The part [px0, px1] x [py0, py1] of a picture stretched over [x0, x1] x [yb, yt]. */
    private static float[][] picPart(float x0, float x1, float yb, float yt, float px0, float px1, float py0, float py1) {
        float w = Math.max(1e-6f, x1 - x0), hgt = Math.max(1e-6f, yt - yb);
        float u0 = (px0 - x0) / w, u1 = (px1 - x0) / w, v0 = 1 - (py0 - yb) / hgt, v1 = 1 - (py1 - yb) / hgt;
        return new float[][]{{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
    }

    /** Whole picture over the face (picture top at the face top). */
    private static float[][] pic() {
        return new float[][]{{0, 1}, {1, 1}, {1, 0}, {0, 0}};
    }
}

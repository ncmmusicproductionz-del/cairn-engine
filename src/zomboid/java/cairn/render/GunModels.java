package cairn.render;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;
import static org.lwjgl.opengl.GL33.*;

/**
 * Cairn's own firearm models, built here from code, far finer than the game's. In metres, z towards the muzzle,
 * y up, origin where the shooting hand holds the grip. Each has moving parts so it can really work.
 */
final class GunModels {
    static final int STEEL = 0, PARK = 1, POLY = 2, WOOD = 3, BRASS = 4, DARK = 5, RED = 6, CHROME = 7, TOY = 8, COUNT = 9;
    private static final float[] SHINE = {0.9f, 0.3f, 0.16f, 0.32f, 1f, 0f, 0.3f, 1.4f, 0.5f};
    private static final int[] TEX = new int[COUNT];

    /** A gun ready to draw. */
    static final class Model {
        String style = "pistol";
        final Map<String, Characters.Mesh[]> parts = new HashMap<>();
        float sightY, muzzleY, muzzleZ, foreY = -0.02f, foreZ = 0.2f, ejectY, ejectZ, magY = -0.07f, magZ = -0.02f, rackZ, hipDrop, scopeZoom = 1f, buttZ;
        boolean twoHands, longGun;
        int tris;
    }

    /** Geometry for one gun, gathered per part and material. */
    private static final class B {
        final Map<String, FloatList[]> vp = new HashMap<>();
        final Map<String, IntList[]> ip = new HashMap<>();
        String part = "body";
        float oz;
        void use(String p) { part = p; }
        FloatList v(int mat) { return vp.computeIfAbsent(part, k -> { FloatList[] f = new FloatList[COUNT]; for (int i = 0; i < COUNT; i++) f[i] = new FloatList(); return f; })[mat]; }
        IntList idx(int mat) { return ip.computeIfAbsent(part, k -> { IntList[] f = new IntList[COUNT]; for (int i = 0; i < COUNT; i++) f[i] = new IntList(); return f; })[mat]; }
        int vert(int m, float x, float y, float z, float nx, float ny, float nz) {
            FloatList l = v(m);
            int n = l.n / 8;
            float az = Math.abs(nz), ay = Math.abs(ny), ax = Math.abs(nx), u, w;
            if (ax >= ay && ax >= az) { u = z; w = y; } else if (ay >= az) { u = z; w = x; } else { u = x; w = y; }
            l.add(x); l.add(y); l.add(z + oz); l.add(nx); l.add(ny); l.add(nz); l.add(u * 7f); l.add(w * 7f);
            return n;
        }
        void quad(int m, float[] a, float[] b, float[] c, float[] d) {
            float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2], vx = d[0] - a[0], vy = d[1] - a[1], vz = d[2] - a[2];
            float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx, l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (l < 1e-9f) { ux = c[0] - a[0]; uy = c[1] - a[1]; uz = c[2] - a[2]; nx = uy * vz - uz * vy; ny = uz * vx - ux * vz; nz = ux * vy - uy * vx; l = Math.max(1e-9f, (float) Math.sqrt(nx * nx + ny * ny + nz * nz)); }
            nx /= l; ny /= l; nz /= l;
            int i = vert(m, a[0], a[1], a[2], nx, ny, nz), j = vert(m, b[0], b[1], b[2], nx, ny, nz), k = vert(m, c[0], c[1], c[2], nx, ny, nz), o = vert(m, d[0], d[1], d[2], nx, ny, nz);
            IntList t = idx(m); t.add(i); t.add(j); t.add(k); t.add(i); t.add(k); t.add(o);
        }
        void tri(int m, float[] a, float[] b, float[] c) { quad(m, a, b, c, c); }
        /** A block with its edges taken off, so the light catches them. */
        void box(int m, float x0, float x1, float y0, float y1, float z0, float z1, float e) {
            e = Math.min(e, Math.min(Math.abs(x1 - x0), Math.min(Math.abs(y1 - y0), Math.abs(z1 - z0))) * 0.45f);
            float[][][][] c = new float[2][2][2][];
            for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) for (int k = 0; k < 2; k++) c[i][j][k] = null;
            float a0 = x0 + e, a1 = x1 - e, b0 = y0 + e, b1 = y1 - e, d0 = z0 + e, d1 = z1 - e;
            // the six faces
            quad(m, p(x0, b0, d0), p(x0, b1, d0), p(x0, b1, d1), p(x0, b0, d1));
            quad(m, p(x1, b0, d0), p(x1, b1, d0), p(x1, b1, d1), p(x1, b0, d1));
            quad(m, p(a0, y0, d0), p(a1, y0, d0), p(a1, y0, d1), p(a0, y0, d1));
            quad(m, p(a0, y1, d0), p(a1, y1, d0), p(a1, y1, d1), p(a0, y1, d1));
            quad(m, p(a0, b0, z0), p(a1, b0, z0), p(a1, b1, z0), p(a0, b1, z0));
            quad(m, p(a0, b0, z1), p(a1, b0, z1), p(a1, b1, z1), p(a0, b1, z1));
            if (e <= 0f) return;
            // the twelve edges
            for (float[] s : new float[][]{{x0, a0, y0, b0}, {x1, a1, y0, b0}, {x0, a0, y1, b1}, {x1, a1, y1, b1}}) quad(m, p(s[0], s[3], d0), p(s[1], s[2], d0), p(s[1], s[2], d1), p(s[0], s[3], d1));
            for (float[] s : new float[][]{{x0, a0, z0, d0}, {x1, a1, z0, d0}, {x0, a0, z1, d1}, {x1, a1, z1, d1}}) quad(m, p(s[0], b0, s[3]), p(s[1], b0, s[2]), p(s[1], b1, s[2]), p(s[0], b1, s[3]));
            for (float[] s : new float[][]{{y0, b0, z0, d0}, {y1, b1, z0, d0}, {y0, b0, z1, d1}, {y1, b1, z1, d1}}) quad(m, p(a0, s[0], s[3]), p(a0, s[1], s[2]), p(a1, s[1], s[2]), p(a1, s[0], s[3]));
            // the eight corners
            for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) for (int k = 0; k < 2; k++) {
                float xo = i == 0 ? x0 : x1, xi = i == 0 ? a0 : a1, yo = j == 0 ? y0 : y1, yi = j == 0 ? b0 : b1, zo = k == 0 ? z0 : z1, zi = k == 0 ? d0 : d1;
                tri(m, p(xo, yi, zi), p(xi, yo, zi), p(xi, yi, zo));
            }
        }
        /** A flat shape in (z, y) given thickness along x, with bevelled faces. */
        void ext(int m, float cx, float hx, float bev, float... zy) {
            int n = zy.length / 2;
            float area = 0f;
            for (int i = 0; i < n; i++) { int j = (i + 1) % n; area += zy[i * 2] * zy[j * 2 + 1] - zy[j * 2] * zy[i * 2 + 1]; }
            float[] pz = new float[n], py = new float[n];
            for (int i = 0; i < n; i++) { int s = area > 0 ? i : n - 1 - i; pz[i] = zy[s * 2]; py[i] = zy[s * 2 + 1]; }
            // inward offsets for the bevel
            float[] iz = new float[n], iy = new float[n];
            for (int i = 0; i < n; i++) {
                int a = (i + n - 1) % n, b = (i + 1) % n;
                float e0z = pz[i] - pz[a], e0y = py[i] - py[a], e1z = pz[b] - pz[i], e1y = py[b] - py[i];
                float l0 = Math.max(1e-6f, (float) Math.hypot(e0z, e0y)), l1 = Math.max(1e-6f, (float) Math.hypot(e1z, e1y));
                float nz = -e0y / l0 - e1y / l1, ny = e0z / l0 + e1z / l1, l = Math.max(1e-6f, (float) Math.hypot(nz, ny));
                iz[i] = pz[i] + nz / l * bev; iy[i] = py[i] + ny / l * bev;
            }
            float x0 = cx - hx, x1 = cx + hx, a0 = x0 + bev, a1 = x1 - bev;
            for (int i = 0; i < n; i++) {
                int j = (i + 1) % n;
                quad(m, p(a0, py[i], pz[i]), p(a1, py[i], pz[i]), p(a1, py[j], pz[j]), p(a0, py[j], pz[j]));
                if (bev > 0f) {
                    quad(m, p(a0, py[i], pz[i]), p(x0, iy[i], iz[i]), p(x0, iy[j], iz[j]), p(a0, py[j], pz[j]));
                    quad(m, p(a1, py[i], pz[i]), p(x1, iy[i], iz[i]), p(x1, iy[j], iz[j]), p(a1, py[j], pz[j]));
                }
            }
            // both faces, by clipping ears
            List<Integer> left = new ArrayList<>();
            for (int i = 0; i < n; i++) left.add(i);
            int guard = n * n + 8;
            while (left.size() > 2 && guard-- > 0) {
                boolean cut = false;
                for (int q = 0; q < left.size() && !cut; q++) {
                    int a = left.get((q + left.size() - 1) % left.size()), b = left.get(q), c = left.get((q + 1) % left.size());
                    float cr = (iz[b] - iz[a]) * (iy[c] - iy[a]) - (iy[b] - iy[a]) * (iz[c] - iz[a]);
                    if (cr <= 1e-10f) continue;
                    boolean inside = false;
                    for (int r : left) {
                        if (r == a || r == b || r == c) continue;
                        float d1 = (iz[b] - iz[a]) * (iy[r] - iy[a]) - (iy[b] - iy[a]) * (iz[r] - iz[a]), d2 = (iz[c] - iz[b]) * (iy[r] - iy[b]) - (iy[c] - iy[b]) * (iz[r] - iz[b]), d3 = (iz[a] - iz[c]) * (iy[r] - iy[c]) - (iy[a] - iy[c]) * (iz[r] - iz[c]);
                        if (d1 >= 0 && d2 >= 0 && d3 >= 0) { inside = true; break; }
                    }
                    if (inside) continue;
                    tri(m, p(x0, iy[a], iz[a]), p(x0, iy[b], iz[b]), p(x0, iy[c], iz[c]));
                    tri(m, p(x1, iy[a], iz[a]), p(x1, iy[b], iz[b]), p(x1, iy[c], iz[c]));
                    left.remove(q);
                    cut = true;
                }
                if (!cut) break;
            }
        }
        /** A round bar from one point to another, tapered if asked. */
        void cyl(int m, float ax, float ay, float az, float bx, float by, float bz, float r0, float r1, int seg, boolean caps) {
            float dx = bx - ax, dy = by - ay, dz = bz - az, l = Math.max(1e-6f, (float) Math.sqrt(dx * dx + dy * dy + dz * dz));
            dx /= l; dy /= l; dz /= l;
            float ux = Math.abs(dy) < 0.9f ? 0f : 1f, uy = Math.abs(dy) < 0.9f ? 1f : 0f, uz = 0f;
            float sx = uy * dz - uz * dy, sy = uz * dx - ux * dz, sz = ux * dy - uy * dx, sl = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
            sx /= sl; sy /= sl; sz /= sl;
            float tx = dy * sz - dz * sy, ty = dz * sx - dx * sz, tz = dx * sy - dy * sx;
            IntList ids = idx(m);
            int first = -1;
            for (int i = 0; i <= seg; i++) {
                double an = i * Math.PI * 2 / seg;
                float c = (float) Math.cos(an), s = (float) Math.sin(an), nx = sx * c + tx * s, ny = sy * c + ty * s, nz = sz * c + tz * s;
                int v0 = vert(m, ax + nx * r0, ay + ny * r0, az + nz * r0, nx, ny, nz), v1 = vert(m, bx + nx * r1, by + ny * r1, bz + nz * r1, nx, ny, nz);
                if (first < 0) first = v0;
                if (i > 0) { ids.add(v0 - 2); ids.add(v1 - 2); ids.add(v1); ids.add(v0 - 2); ids.add(v1); ids.add(v0); }
            }
            if (!caps) return;
            for (int e = 0; e < 2; e++) {
                float cx = e == 0 ? ax : bx, cy = e == 0 ? ay : by, cz = e == 0 ? az : bz, r = e == 0 ? r0 : r1, sg = e == 0 ? -1f : 1f;
                int mid = vert(m, cx, cy, cz, dx * sg, dy * sg, dz * sg);
                int base = -1;
                for (int i = 0; i <= seg; i++) {
                    double an = i * Math.PI * 2 / seg;
                    float c = (float) Math.cos(an), s = (float) Math.sin(an);
                    int v = vert(m, cx + (sx * c + tx * s) * r, cy + (sy * c + ty * s) * r, cz + (sz * c + tz * s) * r, dx * sg, dy * sg, dz * sg);
                    if (i > 0) { ids.add(mid); ids.add(v - 1); ids.add(v); }
                }
            }
        }
        void z(int m, float x, float y, float z0, float z1, float r, int seg) { cyl(m, x, y, z0, x, y, z1, r, r, seg, true); }
        void pin(int m, float y, float z, float hx, float r) { cyl(m, -hx, y, z, hx, y, z, r, r, 10, true); }
        private static float[] p(float x, float y, float z) { return new float[]{x, y, z}; }
    }
    private static final class FloatList { float[] a = new float[256]; int n; void add(float v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; } }
    private static final class IntList { int[] a = new int[256]; int n; void add(int v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; } }

    private static final Map<String, Model> built = new HashMap<>();

    /** The right model for one of the game's guns, made the first time it's needed. */
    static Model of(Characters people, Inventory.Item item) {
        return built.computeIfAbsent(item.weaponSprite, k -> make(people, k));
    }

    private static Model make(Characters people, String sprite) {
        if (TEX[0] == 0) textures();
        B b = new B();
        Model m = new Model();
        String s = sprite.toLowerCase(java.util.Locale.ROOT);
        if (s.contains("handgun03")) pistol(b, m, 0.195f, 0.0145f, POLY, STEEL, false);
        else if (s.contains("handgun02")) pistol(b, m, 0.205f, 0.0135f, WOOD, STEEL, true);
        else if (s.equals("handgun")) pistol(b, m, 0.255f, 0.018f, POLY, CHROME, false);
        else if (s.contains("capgun") && s.contains("revolver")) revolver(b, m, 0.11f, TOY, TOY);
        else if (s.contains("revolver_short")) revolver(b, m, 0.06f, WOOD, STEEL);
        else if (s.contains("revolver_long")) revolver(b, m, 0.19f, WOOD, CHROME);
        else if (s.contains("revolver")) revolver(b, m, 0.115f, WOOD, STEEL);
        else if (s.contains("doublebarrel") && s.contains("sawn")) doubleBarrel(b, m, 0.26f, false);
        else if (s.contains("doublebarrel")) doubleBarrel(b, m, 0.62f, true);
        else if (s.contains("sawnoff")) pump(b, m, 0.26f, false, WOOD);
        else if (s.contains("js3t")) pump(b, m, 0.6f, true, POLY);
        else if (s.contains("shotgun")) pump(b, m, 0.56f, true, WOOD);
        else if (s.contains("assaultrifle")) rifleAR(b, m);
        else if (s.contains("m14") || s.contains("js14")) rifleBattle(b, m, s.contains("js14") ? POLY : WOOD);
        else if (s.contains("trapper")) carbine(b, m);
        else if (s.contains("l92") || s.contains("l94")) lever(b, m, s.contains("l92") ? 0.42f : 0.55f);
        else if (s.contains("rifle_capgun")) lever(b, m, 0.42f);
        else if (s.contains("hunting") || s.contains("msr7t")) bolt(b, m, 0.56f, s.contains("msr7t") ? POLY : WOOD, true);
        else bolt(b, m, 0.58f, WOOD, false);
        m.buttZ = m.longGun ? m.buttZ : 0f;
        for (var e : b.vp.entrySet()) {
            Characters.Mesh[] meshes = new Characters.Mesh[COUNT];
            IntList[] idx = b.ip.get(e.getKey());
            for (int i = 0; i < COUNT; i++) {
                if (e.getValue()[i].n == 0) continue;
                meshes[i] = people.staticMesh(e.getValue()[i].a, e.getValue()[i].n / 8, idx[i].a, idx[i].n);
                m.tris += idx[i].n / 3;
            }
            m.parts.put(e.getKey(), meshes);
        }
        System.out.println("gun " + sprite + ": " + m.style + ", " + m.tris + " triangles");
        return m;
    }

    /** One part of a gun at a placement, in the people pass. */
    /** A moving camo over the gun's finish (a mod's), or 0. */
    static int camoTex;
    static boolean camoOn;
    static void drawPart(Characters people, Model m, String part, Matrix4f place) {
        Characters.Mesh[] meshes = m.parts.get(part);
        if (meshes == null) return;
        boolean camo = camoOn && camoTex != 0;
        for (int i = 0; i < COUNT; i++) if (meshes[i] != null) {
            boolean painted = camo && (i == STEEL || i == PARK || i == POLY || i == WOOD || i == DARK);
            people.drawShiny(meshes[i], painted ? camoTex : TEX[i], place, painted ? 0.7f : SHINE[i]);
        }
    }

    // ---------------------------------------------------------------- the models
    private static void triggerGroup(B b, int mat, float z, float y) {
        // guard: a loop round the trigger
        b.ext(mat, 0f, 0.0052f, 0.001f, z + 0.052f, y + 0.008f, z + 0.057f, y - 0.002f, z + 0.05f, y - 0.03f, z + 0.03f, y - 0.041f, z, y - 0.041f, z - 0.006f, y - 0.034f, z - 0.001f, y - 0.031f, z + 0.028f, y - 0.033f, z + 0.043f, y - 0.025f, z + 0.049f, y - 0.002f, z + 0.046f, y + 0.008f);
        b.ext(CHROME, 0f, 0.0034f, 0.0008f, z + 0.021f, y + 0.008f, z + 0.031f, y + 0.004f, z + 0.025f, y - 0.013f, z + 0.018f, y - 0.022f, z + 0.015f, y - 0.021f, z + 0.021f, y - 0.01f);
    }

    private static void pistol(B b, Model m, float len, float hw, int grip, int metal, boolean flat) {
        m.style = "pistol"; m.twoHands = false;
        float rear = -0.045f, front = rear + len, top = 0.1f, low = 0.058f, bore = 0.078f;
        m.sightY = top + 0.012f; m.muzzleY = bore; m.muzzleZ = front + 0.003f; m.ejectY = top - 0.008f; m.ejectZ = rear + len * 0.42f; m.rackZ = rear + 0.03f;
        b.use("slide");
        b.ext(metal, 0f, hw, 0.0018f, rear, low, rear, top - 0.007f, rear + 0.008f, top, front - 0.012f, top, front, top - 0.012f, front, low);
        for (int i = 0; i < 11; i++) { float z = rear + 0.006f + i * 0.0048f; b.box(DARK, -hw - 0.0003f, hw + 0.0003f, low + 0.005f, top - 0.008f, z, z + 0.0021f, 0f); }
        for (int i = 0; i < 5; i++) { float z = front - 0.04f + i * 0.0048f; b.box(DARK, -hw - 0.0003f, hw + 0.0003f, low + 0.008f, top - 0.012f, z, z + 0.002f, 0f); }
        b.box(DARK, -hw - 0.0004f, -hw + 0.004f, top - 0.024f, top + 0.0002f, m.ejectZ - 0.022f, m.ejectZ + 0.022f, 0f);          // ejection port
        b.box(BRASS, -hw + 0.001f, -hw + 0.0045f, top - 0.022f, top - 0.012f, m.ejectZ - 0.014f, m.ejectZ + 0.012f, 0.001f);
        // sights: a post in front, a notch behind, each with its white dot
        b.box(metal, -0.0022f, 0.0022f, top - 0.001f, top + 0.0105f, front - 0.022f, front - 0.009f, 0.0008f);
        b.box(RED, -0.0012f, 0.0012f, top + 0.0065f, top + 0.0095f, front - 0.0225f, front - 0.0215f, 0f);
        b.box(metal, -hw * 0.75f, -0.0024f, top - 0.001f, top + 0.0105f, rear + 0.006f, rear + 0.016f, 0.0008f);
        b.box(metal, 0.0024f, hw * 0.75f, top - 0.001f, top + 0.0105f, rear + 0.006f, rear + 0.016f, 0.0008f);
        b.box(metal, -hw * 0.75f, hw * 0.75f, top - 0.001f, top + 0.0045f, rear + 0.006f, rear + 0.016f, 0.0006f);
        b.z(metal, 0f, bore, front - 0.002f, front + 0.003f, 0.0082f, 18);
        b.z(DARK, 0f, bore, front + 0.003f, front + 0.0034f, 0.0052f, 14);
        b.use("body");
        // the frame under the slide, with a rail
        b.ext(flat ? metal : POLY, 0f, hw - 0.0012f, 0.0014f, rear + 0.006f, low + 0.001f, front - 0.02f, low + 0.001f, front - 0.02f, low - 0.016f, 0.042f, low - 0.022f, 0.012f, 0.03f, -0.02f, 0.03f, -0.038f, 0.04f, rear + 0.004f, low - 0.009f);
        for (int i = 0; i < 3 && !flat; i++) { float z = front - 0.052f + i * 0.011f; b.box(DARK, -hw + 0.0006f, hw - 0.0006f, low - 0.019f, low - 0.015f, z, z + 0.005f, 0f); }
        triggerGroup(b, flat ? metal : POLY, 0.012f, 0.036f);
        // the grip, slanted back, panels each side
        float g0 = -0.041f, g1 = 0.011f, gb = -0.083f, sl = 0.022f;
        b.ext(flat ? metal : POLY, 0f, hw - 0.0022f, 0.0012f, g0, 0.042f, g1, 0.034f, g1 - sl + 0.003f, gb, g0 - sl - 0.001f, gb, g0 - 0.008f, 0.012f);
        for (int side = -1; side <= 1; side += 2) {
            b.ext(grip, side * (hw - 0.0008f), 0.0018f, 0.0009f, g0 + 0.005f, 0.028f, g1 - 0.003f, 0.024f, g1 - sl + 0.005f, gb + 0.008f, g0 - sl + 0.006f, gb + 0.008f, g0 - 0.002f, 0.012f);
            for (int r = 0; r < 9; r++) for (int c = 0; c < 5; c++) {
                float y = 0.018f - r * 0.0098f, z = g0 + 0.006f - (0.02f - y) * 0.22f + c * 0.0088f + (r % 2) * 0.0044f;
                b.box(DARK, side * (hw + 0.0009f) - 0.0003f, side * (hw + 0.0009f) + 0.0003f, y, y + 0.0035f, z, z + 0.0035f, 0f);
            }
        }
        // hammer, pins, safety, slide stop
        b.ext(metal, 0f, 0.0034f, 0.0008f, rear - 0.009f, top - 0.012f, rear + 0.002f, top - 0.012f, rear + 0.002f, low - 0.012f, rear - 0.003f, low - 0.012f);
        b.pin(CHROME, low - 0.012f, front - 0.06f, hw - 0.0006f, 0.0019f);
        b.pin(CHROME, 0.046f, -0.018f, hw - 0.0002f, 0.0021f);
        b.box(metal, -hw - 0.0018f, -hw + 0.0008f, low - 0.001f, low + 0.0055f, 0.012f, 0.047f, 0.0008f);
        b.box(metal, hw - 0.0008f, hw + 0.0018f, low + 0.018f, low + 0.03f, rear + 0.002f, rear + 0.018f, 0.0008f);
        b.use("mag");
        b.ext(STEEL, 0f, hw - 0.0042f, 0.0005f, g0 - 0.002f, 0.02f, g1 - 0.009f, 0.018f, g1 - sl - 0.002f, gb, g0 - sl + 0.002f, gb);
        b.box(POLY, -hw + 0.0012f, hw - 0.0012f, gb - 0.007f, gb, g0 - sl - 0.004f, g1 - sl + 0.005f, 0.0013f);
        m.magY = gb; m.magZ = (g0 + g1) / 2f - sl;
        m.foreY = -0.02f; m.foreZ = 0f;
    }

    private static void revolver(B b, Model m, float barrel, int grip, int metal) {
        m.style = "revolver"; m.twoHands = false;
        float axis = 0.072f, cz0 = 0.016f, cz1 = 0.056f, top = 0.1f;
        m.sightY = top + 0.012f; m.muzzleY = axis + 0.012f; m.muzzleZ = cz1 + 0.012f + barrel; m.ejectY = axis; m.ejectZ = cz1; m.rackZ = 0f;
        b.use("body");
        b.ext(metal, 0f, 0.0088f, 0.0014f, -0.033f, 0.1f, -0.012f, top, cz0, top, cz1, top, cz1 + 0.012f, top, cz1 + 0.012f, axis - 0.007f, cz1, 0.05f, cz0, 0.05f, cz0 - 0.002f, 0.042f, -0.012f, 0.03f, -0.036f, 0.038f, -0.042f, 0.074f);
        b.box(DARK, -0.0098f, 0.0098f, axis - 0.02f, axis + 0.024f, cz0 + 0.0005f, cz1 - 0.0005f, 0f);    // the window for the cylinder
        // barrel with its rib and ejector rod
        float by = axis + 0.012f;
        b.cyl(metal, 0f, by, cz1 + 0.012f, 0f, by, m.muzzleZ, 0.0088f, 0.0082f, 20, true);
        b.z(DARK, 0f, by, m.muzzleZ, m.muzzleZ + 0.0005f, 0.0052f, 14);
        b.box(metal, -0.0035f, 0.0035f, by + 0.005f, by + 0.0135f, cz1 + 0.012f, m.muzzleZ, 0.0012f);
        for (int i = 0; i < 2 && barrel > 0.09f; i++) { float z = cz1 + 0.03f + i * (barrel - 0.05f); b.box(DARK, -0.0037f, 0.0037f, by + 0.0075f, by + 0.0115f, z, z + 0.014f, 0f); }
        b.box(metal, -0.0048f, 0.0048f, by - 0.0115f, by - 0.0035f, cz1 + 0.012f, cz1 + 0.012f + Math.min(barrel, 0.085f), 0.0018f);
        b.z(CHROME, 0f, by - 0.0125f, cz1 + 0.012f, cz1 + 0.012f + Math.min(barrel, 0.085f) + 0.003f, 0.0031f, 12);
        b.ext(metal, 0f, 0.0024f, 0.0008f, m.muzzleZ - 0.022f, by + 0.012f, m.muzzleZ - 0.003f, by + 0.012f, m.muzzleZ - 0.003f, by + 0.0215f, m.muzzleZ - 0.01f, by + 0.0215f);
        // rear notch and hammer
        b.box(metal, -0.0048f, -0.0016f, top - 0.001f, top + 0.0085f, -0.01f, 0.002f, 0.0006f);
        b.box(metal, 0.0016f, 0.0048f, top - 0.001f, top + 0.0085f, -0.01f, 0.002f, 0.0006f);
        b.ext(CHROME, 0f, 0.0032f, 0.0007f, -0.046f, top + 0.011f, -0.036f, top + 0.015f, -0.024f, 0.086f, -0.03f, 0.08f, -0.04f, 0.09f);
        triggerGroup(b, metal, 0.008f, 0.04f);
        // the grip
        b.ext(grip, 0f, 0.0132f, 0.0032f, -0.044f, 0.05f, -0.002f, 0.034f, -0.006f, 0.008f, -0.022f, -0.055f, -0.056f, -0.068f, -0.065f, -0.052f, -0.056f, 0.012f);
        for (int r = 0; r < 7; r++) for (int side = -1; side <= 1; side += 2) { float y = -0.03f + r * 0.0085f; b.box(DARK, side * 0.0134f - 0.0004f, side * 0.0134f + 0.0004f, y, y + 0.0028f, -0.047f + r * 0.0045f, -0.012f + r * 0.0019f, 0f); }
        b.pin(CHROME, -0.012f, -0.03f, 0.0138f, 0.0038f);
        b.use("cyl");
        b.z(metal, 0f, axis, cz0, cz1, 0.0195f, 28);
        for (int i = 0; i < 6; i++) {
            double a = i * Math.PI / 3;
            float cx = (float) Math.cos(a) * 0.0122f, cy = axis + (float) Math.sin(a) * 0.0122f;
            b.z(DARK, cx, cy, cz1, cz1 + 0.0004f, 0.0042f, 12);
            b.z(DARK, cx, cy, cz0 - 0.0004f, cz0, 0.0042f, 12);
            float fa = (float) (a + Math.PI / 6), fx = (float) Math.cos(fa) * 0.0187f, fy = axis + (float) Math.sin(fa) * 0.0187f;
            b.z(DARK, fx, fy, cz0 + 0.012f, cz1 - 0.001f, 0.0028f, 8);
        }
        m.foreY = -0.02f; m.foreZ = 0f;
    }

    private static void stockShoulder(B b, int mat, float wrist, float buttZ, float top, float low, float hw) {
        b.ext(mat, 0f, hw, 0.0038f, wrist, top, wrist - 0.05f, top - 0.008f, buttZ + 0.02f, top + 0.012f, buttZ, top + 0.015f, buttZ - 0.012f, low - 0.055f, buttZ + 0.012f, low - 0.078f, wrist - 0.095f, low + 0.002f, wrist - 0.03f, low + 0.02f, wrist, low + 0.022f);
        b.box(POLY, -hw - 0.0006f, hw + 0.0006f, low - 0.08f, top + 0.018f, buttZ - 0.02f, buttZ - 0.006f, 0.003f);       // the butt pad
    }

    private static void pump(B b, Model m, float barrel, boolean stock, int wood) {
        m.style = "pump"; m.twoHands = true; m.longGun = stock;
        float rt = 0.1f, r0 = -0.03f, r1 = 0.175f, bore = 0.082f;
        m.sightY = rt + 0.003f; m.muzzleY = bore; m.muzzleZ = r1 + barrel; m.ejectY = bore + 0.002f; m.ejectZ = r1 - 0.09f; m.foreY = bore - 0.05f; m.foreZ = r1 + 0.12f; m.rackZ = r1 + 0.1f;
        m.buttZ = -0.34f;
        b.use("body");
        // receiver, milled, with a port and a loading gate
        b.ext(STEEL, 0f, 0.0165f, 0.0026f, r0, rt - 0.008f, r0 + 0.012f, rt, r1 - 0.012f, rt, r1, rt - 0.008f, r1, bore - 0.03f, r0, bore - 0.03f);
        b.box(DARK, -0.0172f, -0.012f, bore - 0.012f, bore + 0.012f, m.ejectZ - 0.035f, m.ejectZ + 0.035f, 0f);
        b.box(CHROME, -0.0168f, -0.0145f, bore - 0.008f, bore + 0.006f, m.ejectZ + 0.02f, m.ejectZ + 0.033f, 0.0008f);
        b.box(DARK, -0.009f, 0.009f, bore - 0.0305f, bore - 0.029f, r0 + 0.04f, r1 - 0.012f, 0f);
        b.pin(CHROME, bore - 0.022f, r0 + 0.018f, 0.0168f, 0.0024f);
        b.pin(CHROME, bore - 0.022f, r1 - 0.02f, 0.0168f, 0.0024f);
        // barrel and the tube under it, with a clamp and a bead
        b.cyl(STEEL, 0f, bore, r1, 0f, bore, m.muzzleZ, 0.0118f, 0.0105f, 24, true);
        b.z(DARK, 0f, bore, m.muzzleZ, m.muzzleZ + 0.0006f, 0.0088f, 18);
        float tube = bore - 0.0245f, tend = r1 + Math.min(barrel * 0.82f, 0.45f);
        b.cyl(STEEL, 0f, tube, r1, 0f, tube, tend, 0.0108f, 0.0108f, 20, true);
        b.z(CHROME, 0f, tube, tend, tend + 0.007f, 0.0118f, 18);
        b.box(STEEL, -0.0098f, 0.0098f, tube - 0.002f, bore + 0.006f, tend - 0.012f, tend, 0.002f);
        b.box(STEEL, -0.003f, 0.003f, bore + 0.0105f, bore + 0.0135f, r1, m.muzzleZ, 0.0008f);     // the rib
        b.cyl(BRASS, 0f, bore + 0.0135f, m.muzzleZ - 0.012f, 0f, m.sightY + 0.002f, m.muzzleZ - 0.012f, 0.0026f, 0.0018f, 10, true);
        triggerGroup(b, STEEL, 0.008f, bore - 0.03f);
        if (stock) {
            stockShoulder(b, wood, r0 + 0.006f, m.buttZ, rt - 0.012f, bore - 0.04f, 0.0178f);
            if (wood == WOOD) for (int i = 0; i < 6; i++) for (int s = -1; s <= 1; s += 2) { float z = r0 - 0.012f - i * 0.0072f; b.box(DARK, s * 0.0178f - 0.0003f, s * 0.0178f + 0.0003f, bore - 0.055f, bore - 0.018f, z, z + 0.0028f, 0f); }
        } else {
            // a bare pistol grip where the stock was cut
            b.ext(wood, 0f, 0.0158f, 0.0032f, r0 + 0.006f, rt - 0.015f, r0 + 0.04f, bore - 0.03f, -0.018f, -0.06f, -0.062f, -0.066f, -0.074f, -0.052f, r0 - 0.012f, 0.022f, r0 - 0.012f, rt - 0.04f);
        }
        m.magY = tube; m.magZ = r1 + 0.03f;
        b.use("pump");
        // the slide you work, ribbed for grip
        float pz0 = r1 + 0.06f, pz1 = pz0 + 0.135f;
        b.cyl(wood, 0f, tube - 0.002f, pz0, 0f, tube - 0.002f, pz1, 0.0178f, 0.0178f, 22, true);
        for (int i = 0; i < 11; i++) { float z = pz0 + 0.012f + i * 0.0104f; b.cyl(DARK, 0f, tube - 0.002f, z, 0f, tube - 0.002f, z + 0.0034f, 0.0183f, 0.0183f, 22, false); }
        b.box(STEEL, -0.0088f, 0.0088f, bore - 0.017f, tube + 0.008f, pz0 + 0.005f, pz0 + 0.03f, 0.001f);
    }

    private static void doubleBarrel(B b, Model m, float barrel, boolean stock) {
        m.style = "double"; m.twoHands = true; m.longGun = stock;
        float bore = 0.075f, r1 = 0.115f;
        m.sightY = bore + 0.022f; m.muzzleY = bore; m.muzzleZ = r1 + barrel; m.ejectY = bore; m.ejectZ = r1; m.foreY = bore - 0.04f; m.foreZ = r1 + 0.09f; m.rackZ = r1; m.buttZ = -0.33f;
        b.use("body");
        b.ext(CHROME, 0f, 0.0192f, 0.0034f, -0.038f, bore + 0.01f, r1 - 0.018f, bore + 0.018f, r1, bore + 0.018f, r1, bore - 0.02f, 0.05f, bore - 0.028f, -0.03f, bore - 0.028f, -0.048f, bore - 0.006f);
        // engraved panels
        for (int s = -1; s <= 1; s += 2) for (int i = 0; i < 7; i++) { float z = -0.02f + i * 0.017f; b.box(DARK, s * 0.0193f - 0.00025f, s * 0.0193f + 0.00025f, bore - 0.018f + (i % 2) * 0.006f, bore - 0.006f + (i % 2) * 0.006f, z, z + 0.01f, 0f); }
        for (int s = -1; s <= 1; s += 2) b.ext(CHROME, s * 0.007f, 0.0032f, 0.0008f, -0.042f, bore + 0.03f, -0.028f, bore + 0.033f, -0.018f, bore + 0.012f, -0.028f, bore + 0.01f);   // two hammers
        triggerGroup(b, STEEL, 0.004f, bore - 0.028f);
        b.ext(CHROME, 0f, 0.0034f, 0.0008f, 0.052f, bore - 0.03f, 0.06f, bore - 0.034f, 0.053f, bore - 0.05f, 0.048f, bore - 0.05f);
        if (stock) stockShoulder(b, WOOD, -0.028f, m.buttZ, bore + 0.01f, bore - 0.03f, 0.0185f);
        else b.ext(WOOD, 0f, 0.0172f, 0.0036f, -0.028f, bore + 0.01f, 0.004f, bore - 0.03f, -0.018f, -0.056f, -0.058f, -0.066f, -0.07f, -0.05f, -0.046f, bore - 0.03f);
        b.use("barrels");
        for (int s = -1; s <= 1; s += 2) {
            b.cyl(STEEL, s * 0.0118f, bore, r1 - 0.01f, s * 0.0112f, bore, m.muzzleZ, 0.0125f, 0.0115f, 22, true);
            b.z(DARK, s * 0.0112f, bore, m.muzzleZ, m.muzzleZ + 0.0006f, 0.0092f, 16);
        }
        b.box(STEEL, -0.0042f, 0.0042f, bore + 0.009f, bore + 0.0145f, r1 - 0.01f, m.muzzleZ, 0.0014f);
        b.cyl(BRASS, 0f, bore + 0.0145f, m.muzzleZ - 0.012f, 0f, bore + 0.0195f, m.muzzleZ - 0.012f, 0.0024f, 0.0017f, 10, true);
        // forend, hung under the barrels
        b.ext(WOOD, 0f, 0.0192f, 0.0042f, r1 + 0.01f, bore - 0.006f, r1 + 0.16f, bore - 0.006f, r1 + 0.17f, bore - 0.018f, r1 + 0.15f, bore - 0.04f, r1 + 0.03f, bore - 0.04f, r1 + 0.008f, bore - 0.024f);
    }

    private static void rifleAR(B b, Model m) {
        m.style = "ar"; m.twoHands = true; m.longGun = true;
        float bore = 0.074f, up = 0.094f, zr0 = -0.05f, zr1 = 0.19f;
        m.sightY = 0.163f; m.muzzleY = bore; m.muzzleZ = 0.72f; m.ejectY = bore + 0.004f; m.ejectZ = 0.085f; m.foreY = bore - 0.038f; m.foreZ = 0.34f; m.rackZ = -0.012f; m.buttZ = -0.3f;
        b.use("body");
        // upper and lower receiver
        b.ext(PARK, 0f, 0.0145f, 0.0024f, zr0, up - 0.002f, zr1, up + 0.002f, zr1, 0.052f, 0.145f, 0.052f, zr0, 0.052f);
        b.ext(PARK, 0f, 0.0148f, 0.0024f, zr0 + 0.008f, 0.052f, zr1 - 0.015f, 0.052f, zr1 - 0.015f, 0.031f, 0.105f, 0.02f, 0.052f, 0.017f, 0.012f, 0.02f, zr0 + 0.008f, 0.03f);
        // takedown pins, selector, magazine button, ejection cover, forward assist, shell deflector
        b.pin(CHROME, 0.042f, zr1 - 0.028f, 0.0152f, 0.0024f);
        b.pin(CHROME, 0.042f, zr0 + 0.018f, 0.0152f, 0.0024f);
        b.box(STEEL, 0.0148f, 0.0172f, 0.034f, 0.042f, 0.015f, 0.033f, 0.0008f);
        b.z(CHROME, -0.0152f, 0.033f, 0.082f, 0.082f + 0.0002f, 0.0036f, 10);
        b.box(DARK, -0.0152f, -0.0098f, bore - 0.01f, bore + 0.012f, 0.05f, 0.122f, 0f);
        b.box(STEEL, -0.0162f, -0.0138f, bore + 0.006f, bore + 0.0165f, 0.052f, 0.122f, 0.0008f);
        b.cyl(STEEL, -0.0118f, bore + 0.012f, 0.002f, -0.0118f, bore + 0.012f, 0.03f, 0.0052f, 0.0052f, 14, true);
        // carry handle with its rear sight
        b.ext(PARK, 0f, 0.0075f, 0.0014f, -0.018f, up + 0.002f, -0.008f, 0.134f, 0.135f, 0.134f, 0.15f, up + 0.002f, 0.12f, up + 0.002f, 0.113f, 0.117f, 0.018f, 0.117f, 0.01f, up + 0.002f);
        b.box(STEEL, -0.0092f, 0.0092f, 0.134f, 0.1485f, -0.012f, -0.002f, 0.001f);
        // aperture: a real ring you look through
        b.box(STEEL, -0.0068f, -0.0026f, 0.1485f, 0.168f, -0.008f, -0.004f, 0.0004f);
        b.box(STEEL, 0.0026f, 0.0068f, 0.1485f, 0.168f, -0.008f, -0.004f, 0.0004f);
        b.box(STEEL, -0.0068f, 0.0068f, 0.1485f, 0.158f, -0.008f, -0.004f, 0f);
        b.box(STEEL, -0.0068f, 0.0068f, 0.1665f, 0.1695f, -0.008f, -0.004f, 0f);
        // handguard: round with rows of vents and a delta ring
        b.cyl(POLY, 0f, bore - 0.002f, zr1 + 0.006f, 0f, bore - 0.002f, 0.47f, 0.0278f, 0.0245f, 22, true);
        b.cyl(STEEL, 0f, bore - 0.002f, zr1, 0f, bore - 0.002f, zr1 + 0.012f, 0.031f, 0.031f, 22, true);
        for (int a = 0; a < 16; a++) {
            double an = a * Math.PI * 2 / 16 + Math.PI / 16;
            float ca = (float) Math.cos(an), sa = (float) Math.sin(an);
            for (int i = 0; i < 9; i++) {
                float z = zr1 + 0.025f + i * 0.026f, rr = 0.0282f - i * 0.0004f;
                b.cyl(DARK, ca * rr, bore - 0.002f + sa * rr, z, ca * (rr + 0.0004f), bore - 0.002f + sa * (rr + 0.0004f), z + 0.013f, 0.0038f, 0.0038f, 8, true);
            }
        }
        // barrel, gas block, front sight, bayonet lug, flash hider
        b.cyl(STEEL, 0f, bore, 0.47f, 0f, bore, m.muzzleZ - 0.06f, 0.0089f, 0.0075f, 18, true);
        b.cyl(STEEL, 0f, bore + 0.014f, zr1, 0f, bore + 0.014f, 0.47f, 0.0042f, 0.0042f, 10, true);
        b.ext(STEEL, 0f, 0.0105f, 0.0018f, 0.47f, bore - 0.016f, 0.52f, bore - 0.014f, 0.52f, bore + 0.012f, 0.47f, bore + 0.024f);
        b.ext(STEEL, 0f, 0.0075f, 0.0012f, 0.478f, bore + 0.02f, 0.482f, 0.142f, 0.496f, 0.142f, 0.5f, bore + 0.012f);
        b.box(DARK, -0.0048f, 0.0048f, 0.114f, 0.14f, 0.4835f, 0.4945f, 0f);
        b.box(STEEL, -0.0013f, 0.0013f, 0.112f, 0.162f, 0.487f, 0.49f, 0f);          // the post itself
        b.box(STEEL, -0.0045f, 0.0045f, bore - 0.022f, bore - 0.014f, 0.5f, 0.522f, 0.0012f);
        b.cyl(STEEL, 0f, bore, m.muzzleZ - 0.06f, 0f, bore, m.muzzleZ, 0.0108f, 0.0108f, 18, true);
        for (int a = 0; a < 6; a++) {
            double an = a * Math.PI / 3 + Math.PI / 6;
            float x = (float) Math.cos(an) * 0.0105f, y = bore + (float) Math.sin(an) * 0.0105f;
            b.cyl(DARK, x, y, m.muzzleZ - 0.038f, x, y, m.muzzleZ - 0.003f, 0.0022f, 0.0022f, 6, true);
        }
        b.z(DARK, 0f, bore, m.muzzleZ, m.muzzleZ + 0.0006f, 0.0058f, 14);
        triggerGroup(b, PARK, 0.012f, 0.03f);
        // pistol grip with finger ridges, buffer tube, stock
        b.ext(POLY, 0f, 0.0128f, 0.0028f, -0.032f, 0.03f, 0.016f, 0.02f, -0.006f, -0.075f, -0.052f, -0.078f, -0.044f, -0.03f, -0.038f, 0.008f);
        for (int i = 0; i < 3; i++) { float y = -0.012f - i * 0.018f; b.box(POLY, -0.0132f, 0.0132f, y - 0.0034f, y + 0.0034f, 0.002f - (0.012f + y) * -0.22f, 0.008f - (0.012f + y) * -0.22f, 0.002f); }
        for (int r = 0; r < 8; r++) for (int s = -1; s <= 1; s += 2) { float y = 0.012f - r * 0.0098f; b.box(DARK, s * 0.0131f - 0.0003f, s * 0.0131f + 0.0003f, y, y + 0.0042f, -0.036f + r * 0.0018f, -0.006f + r * 0.0018f - 0.016f, 0f); }
        b.z(PARK, 0f, 0.07f, -0.08f, zr0, 0.0172f, 18);
        b.ext(POLY, 0f, 0.0168f, 0.0036f, -0.08f, 0.09f, -0.14f, 0.092f, m.buttZ + 0.012f, 0.097f, m.buttZ + 0.012f, -0.012f, -0.17f, 0.024f, -0.08f, 0.05f);
        for (int s = -1; s <= 1; s += 2) b.box(DARK, s * 0.0168f - 0.0003f, s * 0.0168f + 0.0003f, 0.055f, 0.078f, -0.24f, -0.15f, 0f);
        b.box(STEEL, -0.0172f, 0.0172f, -0.018f, 0.102f, m.buttZ, m.buttZ + 0.014f, 0.0034f);
        b.use("bolt");
        b.box(STEEL, -0.0062f, 0.0062f, up + 0.002f, up + 0.008f, -0.054f, -0.018f, 0.0012f);
        b.box(STEEL, -0.0135f, 0.0135f, up + 0.002f, up + 0.0078f, -0.056f, -0.047f, 0.001f);       // charging handle
        b.use("mag");
        b.ext(STEEL, 0f, 0.0118f, 0.0016f, 0.056f, 0.045f, 0.112f, 0.045f, 0.107f, -0.03f, 0.085f, -0.12f, 0.04f, -0.13f, 0.036f, -0.12f, 0.05f, -0.03f);
        for (int s = -1; s <= 1; s += 2) for (int i = 0; i < 7; i++) { float y = 0.005f - i * 0.018f, zz = 0.055f - (y < -0.03f ? (-0.03f - y) * 0.22f : 0f); b.box(DARK, s * 0.0119f - 0.0003f, s * 0.0119f + 0.0003f, y, y + 0.0032f, zz + 0.012f, zz + 0.05f, 0f); }
        m.magY = -0.09f; m.magZ = 0.07f;
    }

    private static void rifleBattle(B b, Model m, int wood) {
        m.style = "ar"; m.twoHands = true; m.longGun = true;
        float bore = 0.082f;
        m.sightY = 0.126f; m.muzzleY = bore; m.muzzleZ = 0.8f; m.ejectY = bore + 0.008f; m.ejectZ = 0.09f; m.foreY = bore - 0.038f; m.foreZ = 0.36f; m.rackZ = 0.13f; m.buttZ = -0.33f;
        b.use("body");
        // the long stock, wrist to fore-end, one piece
        b.ext(wood, 0f, 0.0195f, 0.0048f, 0.03f, bore + 0.002f, 0.52f, bore + 0.004f, 0.53f, bore - 0.012f, 0.5f, bore - 0.034f, 0.2f, bore - 0.04f, 0.12f, bore - 0.045f, 0.055f, bore - 0.05f, -0.012f, -0.04f, -0.052f, -0.05f, -0.09f, 0.02f, m.buttZ + 0.012f, -0.018f, m.buttZ + 0.012f, 0.095f, -0.03f, 0.082f);
        b.box(STEEL, -0.0202f, 0.0202f, -0.022f, 0.098f, m.buttZ, m.buttZ + 0.014f, 0.003f);
        for (int i = 0; i < 9; i++) for (int s = -1; s <= 1; s += 2) { float z = 0.3f + i * 0.021f; b.box(DARK, s * 0.0195f - 0.0003f, s * 0.0195f + 0.0003f, bore - 0.03f, bore - 0.012f, z, z + 0.008f, 0f); }
        // receiver on top
        b.ext(STEEL, 0f, 0.0148f, 0.0028f, -0.03f, bore + 0.002f, -0.02f, bore + 0.024f, 0.145f, bore + 0.024f, 0.15f, bore - 0.004f);
        b.box(DARK, -0.0152f, -0.0102f, bore + 0.004f, bore + 0.018f, 0.055f, 0.13f, 0f);
        triggerGroup(b, STEEL, 0.008f, bore - 0.05f);
        // hand guard, gas tube, barrel, front ears, flash hider
        b.ext(wood, 0f, 0.0135f, 0.0036f, 0.16f, bore + 0.002f, 0.158f, bore + 0.018f, 0.39f, bore + 0.018f, 0.4f, bore + 0.002f);
        b.cyl(STEEL, 0f, bore, 0.15f, 0f, bore, 0.74f, 0.0112f, 0.0082f, 18, true);
        b.cyl(STEEL, 0f, bore - 0.017f, 0.52f, 0f, bore - 0.017f, 0.615f, 0.0062f, 0.0062f, 12, true);
        b.box(STEEL, -0.0075f, 0.0075f, bore - 0.024f, bore + 0.009f, 0.615f, 0.633f, 0.0014f);
        b.ext(STEEL, 0f, 0.0068f, 0.0012f, 0.718f, bore + 0.008f, 0.722f, 0.118f, 0.74f, 0.118f, 0.744f, bore + 0.008f);
        b.box(DARK, -0.0042f, 0.0042f, bore + 0.018f, 0.119f, 0.728f, 0.737f, 0f);
        b.box(STEEL, -0.0012f, 0.0012f, bore + 0.015f, m.sightY, 0.731f, 0.734f, 0f);
        b.cyl(STEEL, 0f, bore, 0.74f, 0f, bore, m.muzzleZ, 0.0115f, 0.0115f, 18, true);
        for (int s = -1; s <= 1; s += 2) b.box(DARK, s * 0.0113f - 0.0004f, s * 0.0113f + 0.0004f, bore - 0.0065f, bore + 0.0065f, m.muzzleZ - 0.045f, m.muzzleZ - 0.006f, 0f);
        b.z(DARK, 0f, bore, m.muzzleZ, m.muzzleZ + 0.0006f, 0.0052f, 14);
        // peep sight
        b.box(STEEL, -0.0092f, 0.0092f, bore + 0.024f, bore + 0.034f, -0.008f, 0.012f, 0.001f);
        b.box(STEEL, -0.0065f, -0.0026f, bore + 0.034f, m.sightY + 0.006f, -0.003f, 0.001f, 0f);
        b.box(STEEL, 0.0026f, 0.0065f, bore + 0.034f, m.sightY + 0.006f, -0.003f, 0.001f, 0f);
        b.box(STEEL, -0.0065f, 0.0065f, m.sightY + 0.004f, m.sightY + 0.007f, -0.003f, 0.001f, 0f);
        b.box(STEEL, -0.0065f, 0.0065f, bore + 0.034f, m.sightY - 0.005f, -0.003f, 0.001f, 0f);
        b.use("bolt");
        b.box(CHROME, 0.0148f, 0.0178f, bore + 0.009f, bore + 0.018f, 0.055f, 0.15f, 0.0008f);
        b.cyl(CHROME, 0.0178f, bore + 0.014f, 0.135f, 0.038f, bore + 0.014f, 0.135f, 0.004f, 0.0045f, 10, true);
        b.use("mag");
        b.ext(STEEL, 0f, 0.0128f, 0.0016f, 0.056f, bore - 0.045f, 0.118f, bore - 0.045f, 0.112f, bore - 0.15f, 0.05f, bore - 0.155f, 0.043f, bore - 0.145f);
        for (int s = -1; s <= 1; s += 2) for (int i = 0; i < 6; i++) { float y = bore - 0.06f - i * 0.016f; b.box(DARK, s * 0.0129f - 0.0003f, s * 0.0129f + 0.0003f, y, y + 0.0028f, 0.062f, 0.106f, 0f); }
        m.magY = bore - 0.12f; m.magZ = 0.08f;
    }

    private static void bolt(B b, Model m, float barrel, int wood, boolean scope) {
        m.style = "bolt"; m.twoHands = true; m.longGun = true;
        float bore = 0.08f, r1 = 0.16f;
        m.muzzleY = bore; m.muzzleZ = r1 + barrel; m.ejectY = bore + 0.008f; m.ejectZ = 0.08f; m.foreY = bore - 0.04f; m.foreZ = 0.27f; m.rackZ = -0.012f; m.buttZ = -0.36f;
        b.use("body");
        // stock with a raised comb, chequered wrist and fore-end, sling swivels
        b.ext(wood, 0f, 0.0205f, 0.005f, -0.005f, bore - 0.004f, r1 + 0.29f, bore - 0.002f, r1 + 0.3f, bore - 0.016f, r1 + 0.27f, bore - 0.04f, 0.08f, bore - 0.046f, 0.03f, bore - 0.05f, -0.002f, -0.034f, -0.046f, -0.056f, -0.082f, 0.012f, m.buttZ + 0.012f, -0.038f, m.buttZ + 0.012f, 0.098f, -0.09f, 0.098f, -0.052f, 0.086f, -0.028f, bore - 0.004f);
        b.box(POLY, -0.021f, 0.021f, -0.04f, 0.102f, m.buttZ, m.buttZ + 0.014f, 0.003f);
        for (int s = -1; s <= 1; s += 2) {
            for (int i = 0; i < 14; i++) { float z = 0.13f + i * 0.0105f; b.box(DARK, s * 0.0205f - 0.0003f, s * 0.0205f + 0.0003f, bore - 0.034f, bore - 0.012f, z, z + 0.0034f, 0f); }
            for (int i = 0; i < 7; i++) { float z = -0.05f + i * 0.0072f; b.box(DARK, s * 0.0205f - 0.0003f, s * 0.0205f + 0.0003f, -0.015f + i * 0.006f, 0.035f + i * 0.004f, z, z + 0.0026f, 0f); }
        }
        b.box(CHROME, -0.0032f, 0.0032f, bore - 0.052f, bore - 0.044f, r1 + 0.22f, r1 + 0.24f, 0.001f);
        b.box(CHROME, -0.0032f, 0.0032f, -0.044f, -0.036f, -0.26f, -0.24f, 0.001f);
        triggerGroup(b, STEEL, 0.006f, bore - 0.05f);
        // action and tapered barrel
        b.z(STEEL, 0f, bore + 0.002f, -0.03f, r1, 0.0168f, 24);
        b.box(DARK, -0.0172f, -0.009f, bore + 0.002f, bore + 0.018f, 0.05f, 0.118f, 0f);
        b.cyl(STEEL, 0f, bore, r1, 0f, bore, m.muzzleZ, 0.0132f, 0.0088f, 22, true);
        b.z(DARK, 0f, bore, m.muzzleZ, m.muzzleZ + 0.0006f, 0.0048f, 12);
        if (scope) {
            float sy = bore + 0.056f;
            m.sightY = sy; m.scopeZoom = 0.42f;
            b.box(STEEL, -0.0065f, 0.0065f, bore + 0.014f, bore + 0.024f, -0.012f, 0.12f, 0.0012f);
            for (float z : new float[]{0.0f, 0.09f}) { b.box(STEEL, -0.0138f, 0.0138f, bore + 0.022f, sy - 0.012f, z, z + 0.018f, 0.0014f); b.z(STEEL, 0f, sy, z, z + 0.018f, 0.0138f, 22); }
            // an open tube you really look through: eyepiece, body, bell, lens rings
            tube(b, STEEL, 0f, sy, -0.09f, -0.03f, 0.0175f, 0.0175f);
            tube(b, STEEL, 0f, sy, -0.03f, 0.13f, 0.0128f, 0.0128f);
            tube(b, STEEL, 0f, sy, 0.13f, 0.17f, 0.0128f, 0.0215f);
            tube(b, STEEL, 0f, sy, 0.17f, 0.21f, 0.0215f, 0.0215f);
            b.z(STEEL, 0f, sy + 0.0138f, 0.03f, 0.056f, 0.0065f, 14);
            b.cyl(STEEL, 0.0132f, sy, 0.043f, 0.024f, sy, 0.043f, 0.0065f, 0.0065f, 14, true);
        } else {
            m.sightY = bore + 0.033f;
            b.ext(STEEL, 0f, 0.0042f, 0.0009f, m.muzzleZ - 0.05f, bore + 0.008f, m.muzzleZ - 0.012f, bore + 0.008f, m.muzzleZ - 0.012f, m.sightY, m.muzzleZ - 0.02f, m.sightY);
            b.box(BRASS, -0.0012f, 0.0012f, m.sightY - 0.004f, m.sightY + 0.0005f, m.muzzleZ - 0.022f, m.muzzleZ - 0.018f, 0f);
            b.box(STEEL, -0.0088f, -0.0018f, bore + 0.012f, m.sightY + 0.002f, r1 + 0.03f, r1 + 0.038f, 0.0006f);
            b.box(STEEL, 0.0018f, 0.0088f, bore + 0.012f, m.sightY + 0.002f, r1 + 0.03f, r1 + 0.038f, 0.0006f);
            b.box(STEEL, -0.0088f, 0.0088f, bore + 0.012f, m.sightY - 0.006f, r1 + 0.03f, r1 + 0.038f, 0.0006f);
        }
        b.use("bolt");
        b.z(CHROME, 0f, bore + 0.002f, -0.05f, 0.02f, 0.0108f, 18);
        b.cyl(CHROME, -0.008f, bore + 0.004f, -0.008f, -0.042f, bore - 0.02f, -0.012f, 0.0042f, 0.0036f, 12, true);
        b.cyl(CHROME, -0.04f, bore - 0.019f, -0.012f, -0.042f, bore - 0.021f, -0.012f, 0.0098f, 0.0098f, 14, true);
        m.magY = bore - 0.05f; m.magZ = 0.07f;
    }

    private static void tube(B b, int mat, float x, float y, float z0, float z1, float r0, float r1) { b.cyl(mat, x, y, z0, x, y, z1, r0, r1, 26, false); }

    private static void lever(B b, Model m, float barrel) {
        m.style = "lever"; m.twoHands = true; m.longGun = true;
        float bore = 0.078f, r1 = 0.14f;
        m.sightY = bore + 0.034f; m.muzzleY = bore; m.muzzleZ = r1 + barrel; m.ejectY = bore + 0.018f; m.ejectZ = 0.06f; m.foreY = bore - 0.042f; m.foreZ = 0.27f; m.rackZ = 0f; m.buttZ = -0.33f;
        b.use("body");
        b.ext(STEEL, 0f, 0.0145f, 0.0024f, -0.03f, bore + 0.018f, r1, bore + 0.018f, r1, bore - 0.03f, 0.04f, bore - 0.034f, -0.03f, bore - 0.032f);
        b.box(DARK, -0.0098f, 0.0098f, bore + 0.0165f, bore + 0.0185f, 0.03f, 0.11f, 0f);
        for (int s = -1; s <= 1; s += 2) b.box(BRASS, s * 0.0145f - 0.0004f, s * 0.0145f + 0.0004f, bore - 0.012f, bore + 0.002f, 0.06f, 0.1f, 0.0006f);
        b.cyl(STEEL, 0f, bore, r1, 0f, bore, m.muzzleZ, 0.0108f, 0.0096f, 20, true);
        b.z(DARK, 0f, bore, m.muzzleZ, m.muzzleZ + 0.0006f, 0.0058f, 12);
        float tb = bore - 0.0215f;
        b.z(STEEL, 0f, tb, r1, m.muzzleZ - 0.03f, 0.0088f, 16);
        b.box(BRASS, -0.0108f, 0.0108f, tb - 0.012f, bore + 0.012f, m.muzzleZ - 0.06f, m.muzzleZ - 0.048f, 0.0018f);
        b.box(STEEL, -0.0108f, 0.0108f, tb - 0.012f, bore + 0.012f, r1 + 0.2f, r1 + 0.212f, 0.0018f);
        b.ext(WOOD, 0f, 0.0165f, 0.0042f, r1, bore + 0.005f, r1 + 0.2f, bore + 0.005f, r1 + 0.2f, tb - 0.016f, r1, bore - 0.04f);
        stockShoulder(b, WOOD, -0.026f, m.buttZ, bore + 0.012f, bore - 0.03f, 0.0172f);
        // sights
        b.ext(STEEL, 0f, 0.0028f, 0.0008f, m.muzzleZ - 0.04f, bore + 0.01f, m.muzzleZ - 0.012f, bore + 0.01f, m.muzzleZ - 0.012f, m.sightY, m.muzzleZ - 0.018f, m.sightY);
        b.box(STEEL, -0.0078f, -0.0016f, bore + 0.009f, m.sightY + 0.002f, r1 + 0.05f, r1 + 0.056f, 0.0005f);
        b.box(STEEL, 0.0016f, 0.0078f, bore + 0.009f, m.sightY + 0.002f, r1 + 0.05f, r1 + 0.056f, 0.0005f);
        b.box(STEEL, -0.0078f, 0.0078f, bore + 0.009f, m.sightY - 0.005f, r1 + 0.05f, r1 + 0.056f, 0.0005f);
        b.use("lever");
        b.ext(STEEL, 0f, 0.0044f, 0.001f, 0.03f, bore - 0.026f, 0.056f, bore - 0.032f, 0.062f, bore - 0.056f, 0.04f, bore - 0.092f, -0.01f, bore - 0.098f, -0.066f, bore - 0.078f, -0.06f, bore - 0.068f, -0.01f, bore - 0.087f, 0.032f, bore - 0.082f, 0.05f, bore - 0.054f, 0.044f, bore - 0.036f, 0.024f, bore - 0.032f);
        m.magY = tb; m.magZ = r1 + 0.05f;
    }

    private static void carbine(B b, Model m) {
        lever(b, m, 0.3f);
        m.style = "bolt";
    }

    // ---------------------------------------------------------------- what they're made of
    private static void textures() {
        Random r = new Random(1933);
        int size = 256;
        for (int t = 0; t < COUNT; t++) {
            ByteBuffer buf = BufferUtils.createByteBuffer(size * size * 4);
            float[][] streak = new float[size][size];
            for (int y = 0; y < size; y++) { float a = r.nextFloat(); for (int x = 0; x < size; x++) { a += (r.nextFloat() - 0.5f) * 0.2f; a = Math.max(0f, Math.min(1f, a)); streak[y][x] = a; } }
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                float n = r.nextFloat(), s = streak[y][x];
                float cr, cg, cb;
                switch (t) {
                    case STEEL -> { float w = n > 0.996f ? 0.35f : 0f; float v = 0.46f + s * 0.07f + w; cr = v * 0.97f; cg = v; cb = v * 1.06f; }
                    case PARK -> { float v = 0.4f + n * 0.06f; cr = v; cg = v; cb = v * 0.96f; }
                    case POLY -> { float v = 0.34f + n * 0.07f; cr = cg = cb = v; }
                    case WOOD -> {
                        double ring = Math.sin((x * 0.0123 + Math.sin(y * 0.0246) * 0.9 + Math.sin(y * 0.049 + x * 0.0123) * 0.3) * 5.0);
                        float g = (float) (0.5 + 0.5 * ring), fine = (s - 0.5f) * 0.09f;
                        cr = 0.6f + g * 0.1f + fine; cg = 0.42f + g * 0.08f + fine * 0.7f; cb = 0.27f + g * 0.05f + fine * 0.4f;
                    }
                    case BRASS -> { cr = 0.86f + s * 0.1f; cg = 0.7f + s * 0.08f; cb = 0.36f + s * 0.05f; }
                    case DARK -> { cr = cg = cb = 0.13f; }
                    case RED -> { cr = 0.95f; cg = 0.95f; cb = 0.9f; }
                    case CHROME -> { float v = 0.72f + s * 0.1f; cr = v; cg = v; cb = v * 1.02f; }
                    default -> { cr = 0.85f; cg = 0.42f; cb = 0.12f; }
                }
                buf.put((byte) (Math.min(1f, cr) * 255f)).put((byte) (Math.min(1f, cg) * 255f)).put((byte) (Math.min(1f, cb) * 255f)).put((byte) 255);
            }
            buf.flip();
            int gl = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, gl);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, size, size, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
            TEX[t] = gl;
        }
        glBindTexture(GL_TEXTURE_2D, 0);
    }
}

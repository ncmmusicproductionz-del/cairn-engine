/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Builds the LOD mesh of one 128x128-tile region at a detail level (0 = per tile ... 3 = 8x8 tiles,
 * 4 = 16x16 tiles: the far ring of an unlimited view, merged 4x4 regions at a time by RegionManager).
 * Vertex: 3 floats position (tiles, relative to region origin; z = height, 2.44949 per floor) + RGBA8,
 * where A carries the surface kind (0 ground, 1 water, 2 building, 3 tree).
 */
final class MeshBuilder {
    static final float FLOOR = 2.44949f;
    static final int RS = RegionManager.RS;
    static final int K_GROUND = 0, K_WATER = 1, K_BUILDING = 2, K_TREE = 3, K_WALL_TEX = 4, K_ROOF_TEX = 5;

    static final class Mesh {
        long key; int rx, ry, level, version; long generation;
        ByteBuffer vertices, indices; int indexCount, vertexCount;
        int bytes() { return vertices == null ? 0 : vertices.capacity() + indices.capacity(); }
    }

    private float[] pos = new float[3 * 4096];
    private int[] col = new int[4096];
    private int vn;
    private int[] idx = new int[8192];
    private int in;

    private static final float[][] WALLS = {
            {0.80f, 0.78f, 0.72f}, {0.72f, 0.66f, 0.54f}, {0.56f, 0.34f, 0.28f}, {0.63f, 0.61f, 0.58f},
            {0.60f, 0.67f, 0.71f}, {0.74f, 0.70f, 0.56f}, {0.66f, 0.55f, 0.45f}, {0.78f, 0.74f, 0.66f}};
    private static final float[][] ROOFS = {
            {0.24f, 0.24f, 0.26f}, {0.34f, 0.22f, 0.18f}, {0.30f, 0.30f, 0.31f}, {0.38f, 0.33f, 0.29f},
            {0.20f, 0.25f, 0.30f}};

    static int hash(int a, int b) {
        int h = a * 0x27d4eb2d ^ b * 0x165667b1;
        h ^= h >>> 15; h *= 0x85ebca6b; h ^= h >>> 13;
        return h & 0x7fffffff;
    }
    static float hf(int a, int b) { return (hash(a, b) & 0xffff) / 65535f; }

    private static int rgba(float r, float g, float b, int kind) {
        int R = Math.max(0, Math.min(255, Math.round(r * 255))), G = Math.max(0, Math.min(255, Math.round(g * 255))),
            B = Math.max(0, Math.min(255, Math.round(b * 255)));
        return R | G << 8 | B << 16 | kind << 24;
    }

    private int v(float x, float y, float z, int c) {
        if (vn * 3 + 3 > pos.length) {
            pos = java.util.Arrays.copyOf(pos, pos.length * 2);
            col = java.util.Arrays.copyOf(col, col.length * 2);
        }
        pos[vn * 3] = x; pos[vn * 3 + 1] = y; pos[vn * 3 + 2] = z;
        col[vn] = c;
        return vn++;
    }
    private void tri(int a, int b, int c) {
        if (in + 3 > idx.length) idx = java.util.Arrays.copyOf(idx, idx.length * 2);
        idx[in++] = a; idx[in++] = b; idx[in++] = c;
    }
    private void quad(int a, int b, int c, int d) { tri(a, b, c); tri(a, c, d); }

    Mesh build(CellData cell, int rx, int ry, int level, boolean trees, boolean buildings) {
        vn = 0; in = 0;
        int s = 1 << level;
        int n = RS / s;
        int lx0 = rx * RS - cell.cx * 256, ly0 = ry * RS - cell.cy * 256; // 0 or 128
        if (DHConfig.richGround && level <= 1) richGround(cell, lx0, ly0, s, n, rx, ry);
        else ground(cell, lx0, ly0, s, n, rx, ry);
        if (buildings) {
            if (DHConfig.realRoofs && level <= 1) realBuildings(cell, lx0, ly0, s, n, rx, ry);
            else buildings(cell, lx0, ly0, s, n, rx, ry, level);
        }
        if (DHConfig.roadLines && level <= 1) roadLines(cell, lx0, ly0, level);
        if (trees) trees(cell, lx0, ly0, level, rx, ry);

        Mesh m = new Mesh();
        m.rx = rx; m.ry = ry; m.level = level;
        m.vertexCount = vn; m.indexCount = in;
        if (in > 0) {
            ByteBuffer vb = ByteBuffer.allocateDirect(vn * 16).order(ByteOrder.nativeOrder());
            for (int i = 0; i < vn; i++) {
                vb.putFloat(pos[i * 3]).putFloat(pos[i * 3 + 1]).putFloat(pos[i * 3 + 2]);
                int c = col[i];
                vb.put((byte) c).put((byte) (c >>> 8)).put((byte) (c >>> 16)).put((byte) (c >>> 24));
            }
            vb.flip();
            ByteBuffer ib = ByteBuffer.allocateDirect(in * 4).order(ByteOrder.nativeOrder());
            for (int i = 0; i < in; i++) ib.putInt(idx[i]);
            ib.flip();
            m.vertices = vb; m.indices = ib;
        }
        return m;
    }

    // ------------------------------------------------------------------ real colours

    /** Average REAL sprite colour of each ground class in this cell (from the actual floor tiles). */
    private static int[] classRgb(CellData cell) {
        int[] c = cell.classRgb;
        if (c != null) return c;
        long[] r = new long[TileClass.G_COUNT], g = new long[TileClass.G_COUNT], b = new long[TileClass.G_COUNT];
        int[] n = new int[TileClass.G_COUNT];
        int[] perTile = new int[256];
        java.util.Arrays.fill(perTile, -2);
        for (int i = 0; i < CellData.N * CellData.N; i += 3) {
            int lt = cell.gTile[i] & 255;
            if (lt == 0) continue;
            if (perTile[lt] == -2) perTile[lt] = cell.rgbOf((byte) lt);
            int v = perTile[lt];
            if (v < 0) continue;
            int k = cell.ground[i];
            r[k] += (v >> 16) & 255; g[k] += (v >> 8) & 255; b[k] += v & 255; n[k]++;
        }
        c = new int[TileClass.G_COUNT];
        for (int k = 0; k < c.length; k++)
            c[k] = n[k] < 8 ? -1 : (int) (r[k] / n[k]) << 16 | (int) (g[k] / n[k]) << 8 | (int) (b[k] / n[k]);
        cell.classRgb = c;
        return c;
    }

    private static float[] rgbF(int v, float[] fallback) {
        if (v < 0) return fallback;
        return new float[]{((v >> 16) & 255) / 255f, ((v >> 8) & 255) / 255f, (v & 255) / 255f};
    }

    private static float[] groundColor(int[] real, int c) {
        if (c == TileClass.G_WATER) return TileClass.GROUND_RGB[c];          // water sprites are shader-animated
        if (c == TileClass.G_FOREST) {
            float[] grass = rgbF(real[TileClass.G_GRASS], TileClass.GROUND_RGB[TileClass.G_GRASS]);
            float[] f = TileClass.GROUND_RGB[TileClass.G_FOREST];
            return new float[]{grass[0] * 0.4f + f[0] * 0.6f, grass[1] * 0.4f + f[1] * 0.6f, grass[2] * 0.4f + f[2] * 0.6f};
        }
        return rgbF(real[c], TileClass.GROUND_RGB[c]);
    }

    /** most common non-zero local tile in a rect of a tile layer */
    private static int commonTile(byte[] layer, int lx0, int ly0, int x0, int y0, int x1, int y1) {
        int[] cnt = new int[256];
        int best = 0, bc = 0;
        int step = Math.max(1, Math.min(x1 - x0, y1 - y0) / 12);
        for (int y = y0; y < y1; y += step) for (int x = x0; x < x1; x += step) {
            int t = layer[(ly0 + y) * 256 + lx0 + x] & 255;
            if (t != 0 && ++cnt[t] > bc) { bc = cnt[t]; best = t; }
        }
        return best;
    }

    // ------------------------------------------------------------------ ground

    private void ground(CellData cell, int lx0, int ly0, int s, int n, int rx, int ry) {
        byte[] g = new byte[n * n];
        int[] counts = new int[TileClass.G_COUNT];
        for (int by = 0; by < n; by++) {
            for (int bx = 0; bx < n; bx++) {
                java.util.Arrays.fill(counts, 0);
                int treesHere = 0;
                for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
                    int i = (ly0 + by * s + y) * 256 + lx0 + bx * s + x;
                    int c = cell.ground[i];
                    counts[c == TileClass.G_NONE ? TileClass.G_GRASS : c]++;
                    if ((cell.flags[i] & CellData.F_TREE) != 0) treesHere++;
                }
                int best = TileClass.G_GRASS, bc = -1;
                for (int c = 1; c < TileClass.G_COUNT; c++) if (counts[c] > bc) { bc = counts[c]; best = c; }
                if (treesHere * 4 >= s * s && TileClass.natural(best)) best = TileClass.G_FOREST;
                g[by * n + bx] = (byte) best;
            }
        }
        int[] real = classRgb(cell);
        boolean[] used = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                if (used[i]) continue;
                int c = g[i];
                int w = 1;
                while (x + w < n && !used[i + w] && g[i + w] == c) w++;
                int h = 1;
                outer:
                while (y + h < n) {
                    for (int k = 0; k < w; k++) {
                        int j = (y + h) * n + x + k;
                        if (used[j] || g[j] != c) break outer;
                    }
                    h++;
                }
                for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) used[(y + yy) * n + x + xx] = true;
                float[] rgb = groundColor(real, c);
                float vary = 0.96f + 0.08f * hf(rx * 977 + x, ry * 991 + y);
                boolean water = c == TileClass.G_WATER;
                int col = rgba(rgb[0] * vary, rgb[1] * vary, rgb[2] * vary, water ? K_WATER : K_GROUND);
                float z = water ? -0.06f : 0f;
                float x0 = x * s, y0 = y * s, x1 = (x + w) * s, y1 = (y + h) * s;
                quad(v(x0, y0, z, col), v(x1, y0, z, col), v(x1, y1, z, col), v(x0, y1, z, col));
            }
        }
    }

    /**
     * Experimental "detailed LOD ground": every tile's own colour (from its real floor sprite),
     * on a grid whose corners blend the tiles around them, so fields, verges, paths and yards
     * show their real shapes and colours and the ground has no blocky look. Water keeps its own
     * flat, slightly lower surface. Only the nearer detail levels (the rest stays merged).
     */
    private void richGround(CellData cell, int lx0, int ly0, int s, int n, int rx, int ry) {
        int[] real = classRgb(cell);
        float[] cr = new float[n * n], cg = new float[n * n], cb = new float[n * n];
        boolean[] water = new boolean[n * n];
        int[] tileRgb = new int[256];
        java.util.Arrays.fill(tileRgb, -2);
        for (int by = 0; by < n; by++) {
            for (int bx = 0; bx < n; bx++) {
                float r = 0, g = 0, b = 0;
                int wet = 0, cnt = 0;
                for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
                    int i = (ly0 + by * s + y) * 256 + lx0 + bx * s + x;
                    int c = cell.ground[i];
                    if (c == TileClass.G_WATER) { wet++; continue; }
                    int lt = cell.gTile[i] & 255;
                    float[] rgb;
                    if (lt != 0) {
                        if (tileRgb[lt] == -2) tileRgb[lt] = cell.rgbOf((byte) lt);
                        rgb = tileRgb[lt] >= 0 ? rgbF(tileRgb[lt], null) : groundColor(real, c == TileClass.G_NONE ? TileClass.G_GRASS : c);
                    } else {
                        rgb = groundColor(real, c == TileClass.G_NONE ? TileClass.G_GRASS : c);
                    }
                    float k = (cell.flags[i] & CellData.F_TREE) != 0 ? 0.72f : 1f;   // shade under trees
                    r += rgb[0] * k; g += rgb[1] * k; b += rgb[2] * k;
                    cnt++;
                }
                int j = by * n + bx;
                water[j] = wet * 2 > s * s;
                if (cnt > 0) { cr[j] = r / cnt; cg[j] = g / cnt; cb[j] = b / cnt; }
                else { float[] w = TileClass.GROUND_RGB[TileClass.G_GRASS]; cr[j] = w[0]; cg[j] = w[1]; cb[j] = w[2]; }
            }
        }
        // corners: the average of the land cells around them
        int m = n + 1;
        int[] vid = new int[m * m];
        for (int y = 0; y <= n; y++) {
            for (int x = 0; x <= n; x++) {
                float r = 0, g = 0, b = 0;
                int c = 0;
                for (int dy = -1; dy <= 0; dy++) for (int dx = -1; dx <= 0; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx < 0 || yy < 0 || xx >= n || yy >= n) continue;
                    int j = yy * n + xx;
                    if (water[j]) continue;
                    r += cr[j]; g += cg[j]; b += cb[j]; c++;
                }
                if (c == 0) { int j = Math.min(n - 1, y) * n + Math.min(n - 1, x); r = cr[j]; g = cg[j]; b = cb[j]; c = 1; }
                vid[y * m + x] = v(x * s, y * s, 0f, rgba(r / c, g / c, b / c, K_GROUND));
            }
        }
        float[] wc = TileClass.GROUND_RGB[TileClass.G_WATER];
        int wcol = rgba(wc[0], wc[1], wc[2], K_WATER);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                if (water[y * n + x]) {
                    float x0 = x * s, y0 = y * s, x1 = x0 + s, y1 = y0 + s;
                    quad(v(x0, y0, -0.06f, wcol), v(x1, y0, -0.06f, wcol), v(x1, y1, -0.06f, wcol), v(x0, y1, -0.06f, wcol));
                    continue;
                }
                quad(vid[y * m + x], vid[y * m + x + 1], vid[(y + 1) * m + x + 1], vid[(y + 1) * m + x]);
            }
        }
    }

    // ------------------------------------------------------------------ buildings

    private void buildings(CellData cell, int lx0, int ly0, int s, int n, int rx, int ry, int level) {
        byte[] hgt = new byte[n * n];
        boolean any = false;
        for (int by = 0; by < n; by++) {
            for (int bx = 0; bx < n; bx++) {
                int cnt = 0, mx = 0;
                for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
                    int i = (ly0 + by * s + y) * 256 + lx0 + bx * s + x;
                    int h = cell.height(i);
                    if (h > 0) { cnt++; if (h > mx) mx = h; }
                }
                if (cnt > 0 && cnt * 10 >= s * s * 4) { hgt[by * n + bx] = (byte) mx; any = true; }
            }
        }
        if (!any) return;
        boolean[] used = new boolean[n * n];
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * n + x;
                int hv = hgt[i];
                if (used[i] || hv <= 0) continue;
                int w = 1;
                while (x + w < n && !used[i + w] && hgt[i + w] == hv) w++;
                int h = 1;
                outer:
                while (y + h < n) {
                    for (int k = 0; k < w; k++) {
                        int j = (y + h) * n + x + k;
                        if (used[j] || hgt[j] != hv) break outer;
                    }
                    h++;
                }
                for (int yy = 0; yy < h; yy++) for (int xx = 0; xx < w; xx++) used[(y + yy) * n + x + xx] = true;
                int wt = commonTile(cell.wTile, lx0, ly0, x * s, y * s, (x + w) * s, (y + h) * s);
                int rt = commonTile(cell.rTile, lx0, ly0, x * s, y * s, (x + w) * s, (y + h) * s);
                wallSlot = DHConfig.texBuildings && wt > 0 ? Swatches.wall(cell.table[wt]) : 0;
                roofSlot = DHConfig.texBuildings && rt > 0 ? Swatches.roof(cell.table[rt]) : 0;
                // no roof tile, or the game's tile there lies flat: a flat-roofed store or office (sloped or unknown art: gable)
                roofFlat = rt <= 0 || TileColors.pitched(cell.table[rt]) == 0;
                box(x * s, y * s, (x + w) * s, (y + h) * s, hv, rx, ry, level,
                        cell.rgbOf((byte) wt), cell.rgbOf((byte) rt));
            }
        }
    }

    private void box(float x0, float y0, float x1, float y1, int levels, int rx, int ry, int level, int realWall, int realRoof) {
        float W = x1 - x0, D = y1 - y0, z1 = levels * FLOOR;
        float area = W * D;
        int wx = rx * RS + (int) ((x0 + x1) * 0.5f), wy = ry * RS + (int) ((y0 + y1) * 0.5f);
        int hb = hash(Math.floorDiv(wx, 14), Math.floorDiv(wy, 14));
        float[] wc, rc;
        if (area > 500 || levels >= 4) {
            wc = (hb & 1) == 0 ? WALLS[3] : WALLS[2];
            rc = new float[]{0.47f, 0.46f, 0.44f};
        } else {
            wc = WALLS[hb % WALLS.length];
            rc = ROOFS[(hb >>> 8) % ROOFS.length];
        }
        wc = rgbF(realWall, wc);   // real wall / roof sprite colours when the tiles are known
        rc = rgbF(realRoof, rc);
        int wTop = rgba(wc[0], wc[1], wc[2], K_BUILDING);
        int wBot = rgba(wc[0] * 0.78f, wc[1] * 0.78f, wc[2] * 0.78f, K_BUILDING);
        int roof = rgba(rc[0], rc[1], rc[2], K_BUILDING);
        if (wallSlot > 0) { wTop = texCol(wallSlot, K_WALL_TEX, 1f); wBot = texCol(wallSlot, K_WALL_TEX, 0.8f); }
        if (roofSlot > 0) roof = texCol(roofSlot, K_ROOF_TEX, 1f);
        // walls
        quad(v(x0, y0, 0, wBot), v(x1, y0, 0, wBot), v(x1, y0, z1, wTop), v(x0, y0, z1, wTop));
        quad(v(x1, y0, 0, wBot), v(x1, y1, 0, wBot), v(x1, y1, z1, wTop), v(x1, y0, z1, wTop));
        quad(v(x1, y1, 0, wBot), v(x0, y1, 0, wBot), v(x0, y1, z1, wTop), v(x1, y1, z1, wTop));
        quad(v(x0, y1, 0, wBot), v(x0, y0, 0, wBot), v(x0, y0, z1, wTop), v(x0, y1, z1, wTop));
        // a flat-roofed store's roof tiles are not sloped in the game: no gable on it (only sloped or unknown roofs get one)
        boolean gable = !roofFlat && level <= 1 && levels <= 3 && W <= 30 && D <= 30 && Math.min(W, D) >= 3 && area <= 500;
        if (!gable) {
            quad(v(x0, y0, z1, roof), v(x1, y0, z1, roof), v(x1, y1, z1, roof), v(x0, y1, z1, roof));
            return;
        }
        float r = Math.max(0.8f, Math.min(3.0f, 0.4f * Math.min(W, D)));
        float zr = z1 + r;
        if (W >= D) {
            float ym = (y0 + y1) * 0.5f;
            quad(v(x0, y0, z1, roof), v(x1, y0, z1, roof), v(x1, ym, zr, roof), v(x0, ym, zr, roof));
            quad(v(x1, y1, z1, roof), v(x0, y1, z1, roof), v(x0, ym, zr, roof), v(x1, ym, zr, roof));
            tri(v(x0, y0, z1, wTop), v(x0, ym, zr, wTop), v(x0, y1, z1, wTop));
            tri(v(x1, y1, z1, wTop), v(x1, ym, zr, wTop), v(x1, y0, z1, wTop));
        } else {
            float xm = (x0 + x1) * 0.5f;
            quad(v(x0, y1, z1, roof), v(x0, y0, z1, roof), v(xm, y0, zr, roof), v(xm, y1, zr, roof));
            quad(v(x1, y0, z1, roof), v(x1, y1, z1, roof), v(xm, y1, zr, roof), v(xm, y0, zr, roof));
            tri(v(x0, y0, z1, wTop), v(xm, y0, zr, wTop), v(x1, y0, z1, wTop));
            tri(v(x1, y1, z1, wTop), v(xm, y1, zr, wTop), v(x0, y1, z1, wTop));
        }
    }

    /** Swatch slots for the building being built (0 = plain colours). */
    private int wallSlot, roofSlot;
    private boolean roofFlat;

    /** A textured vertex: the swatch slot in R and G, a shade (0..2, 1 = as is) in B. */
    private static int texCol(int slot, int kind, float shade) {
        int b = Math.max(0, Math.min(255, Math.round(shade * 127.5f)));
        return (slot & 255) | ((slot >> 8) & 255) << 8 | b << 16 | kind << 24;
    }

    // ------------------------------------------------------------------ real roofs (experimental)

    private static final float PITCH = 0.5f, MAX_RISE = 3.4f;

    /**
     * Buildings with their real footprint: a wall on every outer edge (up to the next lower part
     * of the building, so wings and lower annexes step down), and a roof that rises from every
     * outer edge at the same pitch, so ridges and hips follow the real shape (L-shapes, wings,
     * porches). Big or tall buildings (shops, factories, flats) get flat roofs. Walls and roofs
     * wear the real sprites when "textured buildings" is on.
     */
    private void realBuildings(CellData cell, int lx0, int ly0, int s, int n, int rx, int ry) {
        byte[] hgt = new byte[n * n];
        int[] wt = new int[n * n], rt = new int[n * n];
        boolean any = false;
        for (int by = 0; by < n; by++) {
            for (int bx = 0; bx < n; bx++) {
                int cnt = 0, mx = 0;
                for (int y = 0; y < s; y++) for (int x = 0; x < s; x++) {
                    int i = (ly0 + by * s + y) * 256 + lx0 + bx * s + x;
                    int h = cell.height(i);
                    if (h > 0) { cnt++; if (h > mx) mx = h; }
                }
                if (cnt > 0 && cnt * 10 >= s * s * 4) {
                    int j = by * n + bx;
                    hgt[j] = (byte) mx;
                    wt[j] = commonTile(cell.wTile, lx0, ly0, bx * s, by * s, bx * s + s, by * s + s);
                    rt[j] = commonTile(cell.rTile, lx0, ly0, bx * s, by * s, bx * s + s, by * s + s);
                    any = true;
                }
            }
        }
        if (!any) return;
        // buildings (4-connected parts): size, and their most common wall and roof
        int[] comp = new int[n * n];
        java.util.Arrays.fill(comp, -1);
        java.util.ArrayList<int[]> comps = new java.util.ArrayList<>();   // area, maxHeight, wallTile, roofTile, % sloped roof
        int[] queue = new int[n * n];
        for (int start = 0; start < n * n; start++) {
            if (hgt[start] <= 0 || comp[start] >= 0) continue;
            int id = comps.size(), head = 0, tail = 0, area = 0, maxH = 0, sloped = 0;
            int[] wc = new int[256], rc = new int[256];
            queue[tail++] = start;
            comp[start] = id;
            while (head < tail) {
                int j = queue[head++];
                area++;
                maxH = Math.max(maxH, hgt[j]);
                wc[wt[j] & 255]++;
                rc[rt[j] & 255]++;
                if ((rt[j] & 255) > 0 && TileColors.pitched(cell.table[rt[j] & 255]) != 0) sloped++;
                int x = j % n, y = j / n;
                int[] nb = {x > 0 ? j - 1 : -1, x < n - 1 ? j + 1 : -1, y > 0 ? j - n : -1, y < n - 1 ? j + n : -1};
                for (int k : nb) if (k >= 0 && hgt[k] > 0 && comp[k] < 0) { comp[k] = id; queue[tail++] = k; }
            }
            int bw = 0, br = 0;
            for (int k = 1; k < 256; k++) { if (wc[k] > wc[bw]) bw = k; if (rc[k] > rc[br]) br = k; }
            comps.add(new int[]{area * s * s, maxH, bw, br, sloped * 100 / Math.max(1, area)});
        }
        // distance (in blocks) from the building's outer edge: an edge is a neighbour lower than the block;
        // outside the region counts as more building (the next region draws its own part)
        int[] dist = new int[n * n];
        java.util.Arrays.fill(dist, Integer.MAX_VALUE);
        int head = 0, tail = 0;
        for (int j = 0; j < n * n; j++) {
            if (hgt[j] <= 0) { dist[j] = 0; continue; }
            int x = j % n, y = j / n;
            if ((x > 0 && hgt[j - 1] < hgt[j]) || (x < n - 1 && hgt[j + 1] < hgt[j])
                    || (y > 0 && hgt[j - n] < hgt[j]) || (y < n - 1 && hgt[j + n] < hgt[j])) {
                dist[j] = 1;
                queue[tail++] = j;
            }
        }
        while (head < tail) {
            int j = queue[head++];
            int x = j % n, y = j / n;
            int[] nb = {x > 0 ? j - 1 : -1, x < n - 1 ? j + 1 : -1, y > 0 ? j - n : -1, y < n - 1 ? j + n : -1};
            for (int k : nb) if (k >= 0 && hgt[k] == hgt[j] && dist[k] > dist[j] + 1) { dist[k] = dist[j] + 1; queue[tail++] = k; }
        }
        for (int j = 0; j < n * n; j++) if (dist[j] == Integer.MAX_VALUE) dist[j] = n;   // no edge in this region
        for (int by = 0; by < n; by++) {
            for (int bx = 0; bx < n; bx++) {
                int j = by * n + bx;
                int hv = hgt[j];
                if (hv <= 0) continue;
                int[] c = comps.get(comp[j]);
                // big or tall, or the game's own roof tiles there are flat ones (stores, offices): a flat roof
                boolean flat = c[0] > 520 || c[1] >= 4 || c[4] < 34;
                int wTile = wt[j] != 0 ? wt[j] : c[2], rTile = rt[j] != 0 ? rt[j] : c[3];
                int wSlot = DHConfig.texBuildings && wTile > 0 ? Swatches.wall(cell.table[wTile]) : 0;
                int rSlot = DHConfig.texBuildings && rTile > 0 ? Swatches.roof(cell.table[rTile]) : 0;
                float[] wcol = rgbF(cell.rgbOf((byte) wTile), WALLS[hash(rx * 131 + comp[j], ry) % WALLS.length]);
                float[] rcol = rgbF(cell.rgbOf((byte) rTile), flat ? new float[]{0.47f, 0.46f, 0.44f} : ROOFS[hash(ry * 71 + comp[j], rx) % ROOFS.length]);
                int roofV = rSlot > 0 ? texCol(rSlot, K_ROOF_TEX, flat ? 0.9f : 1f) : rgba(rcol[0], rcol[1], rcol[2], K_BUILDING);
                float base = hv * FLOOR;
                float x0 = bx * s, y0 = by * s, x1 = x0 + s, y1 = y0 + s;
                // roof corners: the lowest distance of the blocks around each corner (lower blocks count 0)
                float z00 = base + rise(flat, cornerDist(hgt, dist, n, bx, by, hv), s);
                float z10 = base + rise(flat, cornerDist(hgt, dist, n, bx + 1, by, hv), s);
                float z11 = base + rise(flat, cornerDist(hgt, dist, n, bx + 1, by + 1, hv), s);
                float z01 = base + rise(flat, cornerDist(hgt, dist, n, bx, by + 1, hv), s);
                int a = v(x0, y0, z00, roofV), b = v(x1, y0, z10, roofV), cc = v(x1, y1, z11, roofV), d = v(x0, y1, z01, roofV);
                if (Math.abs(z00 - z11) <= Math.abs(z10 - z01)) { tri(a, b, cc); tri(a, cc, d); }
                else { tri(a, b, d); tri(b, cc, d); }
                // walls on the edges that step down (to the ground or a lower part)
                int wTopV = wSlot > 0 ? texCol(wSlot, K_WALL_TEX, 1f) : rgba(wcol[0], wcol[1], wcol[2], K_BUILDING);
                int wBotV = wSlot > 0 ? texCol(wSlot, K_WALL_TEX, 0.82f) : rgba(wcol[0] * 0.78f, wcol[1] * 0.78f, wcol[2] * 0.78f, K_BUILDING);
                edgeWall(bx > 0 ? hgt[j - 1] : hv, hv, x0, y1, x0, y0, wBotV, wTopV);
                edgeWall(bx < n - 1 ? hgt[j + 1] : hv, hv, x1, y0, x1, y1, wBotV, wTopV);
                edgeWall(by > 0 ? hgt[j - n] : hv, hv, x0, y0, x1, y0, wBotV, wTopV);
                edgeWall(by < n - 1 ? hgt[j + n] : hv, hv, x1, y1, x0, y1, wBotV, wTopV);
            }
        }
    }

    private static int cornerDist(byte[] hgt, int[] dist, int n, int cx, int cy, int hv) {
        int best = Integer.MAX_VALUE;
        for (int dy = -1; dy <= 0; dy++) for (int dx = -1; dx <= 0; dx++) {
            int x = cx + dx, y = cy + dy;
            if (x < 0 || y < 0 || x >= n || y >= n) continue;           // outside the region: more building
            int k = y * n + x;
            int d = hgt[k] >= hv ? dist[k] : 0;
            if (hgt[k] > hv) d = Math.max(d, 1);
            best = Math.min(best, d);
        }
        return best == Integer.MAX_VALUE ? 0 : best;
    }

    private static float rise(boolean flat, int corner, int s) {
        if (flat) return 0f;
        return Math.min(MAX_RISE, corner * s * PITCH);
    }

    private void edgeWall(int neighbour, int own, float ax, float ay, float bx, float by, int bot, int top) {
        if (neighbour >= own) return;
        float zb = Math.max(0, neighbour) * FLOOR, zt = own * FLOOR;
        quad(v(ax, ay, zb, bot), v(bx, by, zb, bot), v(bx, by, zt, top), v(ax, ay, zt, top));
    }

    // ------------------------------------------------------------------ road lines (experimental)

    /**
     * Painted lines on the roads: the map's own line sprites where it has them (their exact place
     * on the tile, direction, width and colour, read from the sprites); on roads the map gives no
     * lines, a dashed white centre line worked out from the road's shape.
     */
    private void roadLines(CellData cell, int lx0, int ly0, int level) {
        float minW = level == 0 ? 0.08f : 0.16f;
        boolean real = false;
        for (int y = 0; y < RS; y++) for (int x = 0; x < RS; x++) {
            int lt = cell.mTile[(ly0 + y) * 256 + lx0 + x] & 255;
            if (lt == 0) continue;
            Marks.Shape m = Marks.of(cell.table[lt]);
            if (m == null) continue;
            real = true;
            stripe(x + m.u0(), y + m.v0(), x + m.u1(), y + m.v1(), Math.max(minW, m.width()), m.rgb());
        }
        if (real || cellHasMarks(cell)) return;
        // no painted lines in this part of the map: centre lines from the shape of the asphalt
        int white = 0xD8D8D2;
        for (int y = 0; y < RS; y++) {
            for (int x = 0; x < RS; x++) {
                if (!asphalt(cell, lx0, ly0, x, y)) continue;
                int x0 = x, x1 = x, y0 = y, y1 = y;
                while (x0 > 0 && asphalt(cell, lx0, ly0, x0 - 1, y)) x0--;
                while (x1 < RS - 1 && asphalt(cell, lx0, ly0, x1 + 1, y)) x1++;
                while (y0 > 0 && asphalt(cell, lx0, ly0, x, y0 - 1)) y0--;
                while (y1 < RS - 1 && asphalt(cell, lx0, ly0, x, y1 + 1)) y1++;
                int lenX = x1 - x0 + 1, lenY = y1 - y0 + 1;
                int wx = lx0 + x, wy = ly0 + y;
                if (lenX >= 10 && lenY >= 4 && lenY <= 16) {            // a road running along x
                    float c = (y0 + y1 + 1) * 0.5f;
                    if (y == (int) Math.floor(c - 0.001f) && Math.floorMod(wx, 6) < 3) {
                        float v = c - y;
                        stripe(x, y + v, x + 1, y + v, Math.max(minW, 0.12f), white);
                    }
                } else if (lenY >= 10 && lenX >= 4 && lenX <= 16) {     // along y
                    float c = (x0 + x1 + 1) * 0.5f;
                    if (x == (int) Math.floor(c - 0.001f) && Math.floorMod(wy, 6) < 3) {
                        float u = c - x;
                        stripe(x + u, y, x + u, y + 1, Math.max(minW, 0.12f), white);
                    }
                }
            }
        }
    }

    private static boolean asphalt(CellData cell, int lx0, int ly0, int x, int y) {
        return cell.ground[(ly0 + y) * 256 + lx0 + x] == TileClass.G_ASPHALT;
    }

    private static boolean cellHasMarks(CellData cell) {
        Boolean b = cell.hasMarks;
        if (b == null) {
            boolean any = false;
            for (byte m : cell.mTile) if (m != 0) { any = true; break; }
            cell.hasMarks = b = any;
        }
        return b;
    }

    private void stripe(float x0, float y0, float x1, float y1, float w, int rgb) {
        float dx = x1 - x0, dy = y1 - y0, l = (float) Math.sqrt(dx * dx + dy * dy);
        if (l < 1e-4f) return;
        float px = -dy / l * w * 0.5f, py = dx / l * w * 0.5f;
        float r = ((rgb >> 16) & 255) / 255f, g = ((rgb >> 8) & 255) / 255f, b = (rgb & 255) / 255f;
        int c = rgba(Math.min(1f, r * 1.05f), Math.min(1f, g * 1.05f), Math.min(1f, b * 1.05f), K_GROUND);
        float z = 0.03f;
        quad(v(x0 - px, y0 - py, z, c), v(x1 - px, y1 - py, z, c), v(x1 + px, y1 + py, z, c), v(x0 + px, y0 + py, z, c));
    }

    // ------------------------------------------------------------------ trees

    private static final int[] TREE_BLOCK = {2, 4, 8, 0, 0};
    private static final int[] TREE_MIN = {1, 3, 10, 0, 0};
    private static final float[] TREE_SCALE = {1f, 1.5f, 2.3f, 0f, 0f};

    private void trees(CellData cell, int lx0, int ly0, int level, int rx, int ry) {
        int b = TREE_BLOCK[level];
        // experimental: every tree in the nearest ring, and twice as many in the next
        if (DHConfig.denseTrees && level <= 1) b = level == 0 ? 1 : 2;
        if (b == 0) return;
        int nb = RS / b;
        for (int by = 0; by < nb; by++) {
            for (int bx = 0; bx < nb; bx++) {
                int cnt = 0, con = 0, fx = -1, fy = -1;
                for (int y = 0; y < b; y++) for (int x = 0; x < b; x++) {
                    int lx = bx * b + x, ly = by * b + y;
                    int f = cell.flags[(ly0 + ly) * 256 + lx0 + lx];
                    if ((f & CellData.F_TREE) != 0) {
                        cnt++;
                        if ((f & CellData.F_CONIFER) != 0) con++;
                        if (fx < 0) { fx = lx; fy = ly; }
                    }
                }
                if (cnt < (DHConfig.denseTrees && level <= 1 ? 1 : TREE_MIN[level])) continue;
                int wx = rx * RS + bx * b, wy = ry * RS + by * b;
                float jx = (hf(wx, wy) - 0.5f) * b * 0.5f, jy = (hf(wy, wx + 7) - 0.5f) * b * 0.5f;
                boolean dense = DHConfig.denseTrees && level == 0;
                float px = level == 0 ? fx + 0.5f + (dense ? jx * 0.8f : 0f) : bx * b + b * 0.5f + jx;
                float py = level == 0 ? fy + 0.5f + (dense ? jy * 0.8f : 0f) : by * b + b * 0.5f + jy;
                float sc = TREE_SCALE[level];
                float hs = (float) Math.sqrt(sc) * (0.85f + 0.3f * hf(wx + 3, wy + 11));
                float tint = 0.85f + 0.3f * hf(wx + 5, wy + 1);
                boolean conifer = con * 2 > cnt;
                pictureTree(px, py, sc, hs, tint, conifer, hash(wx, wy));
            }
        }
    }

    /**
     * A tree as three crossed cards carrying one of the game's tree pictures (the renderer's season
     * atlas: slots 0-5 broadleaf, 6-7 conifer). The vertex colour carries the picture coordinates:
     * R = across (0..1), G = down (0 top .. 1 ground), B = slot | brightness << 3.
     */
    private void pictureTree(float px, float py, float sc, float hs, float tint, boolean conifer, int h) {
        float height = (conifer ? 9.0f : 8.2f) * hs * (0.6f + 0.4f * sc);
        float half = height * 0.25f;                        // slots are 1:2
        int slot = conifer ? 6 + (h & 1) : (h >>> 3) % 6;
        int bright = Math.max(0, Math.min(31, Math.round((tint - 0.85f) / 0.3f * 31)));
        int b = slot | bright << 3;
        float rot = (h & 1023) / 1023f * 1.05f;
        for (int k = 0; k < CARDS; k++) {
            double a = rot + k * Math.PI / CARDS;
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            int v0 = cv(px, py, ca, sa, -half, 0, tex(0, 255, b)), v1 = cv(px, py, ca, sa, half, 0, tex(255, 255, b));
            int v2 = cv(px, py, ca, sa, half, height, tex(255, 0, b)), v3 = cv(px, py, ca, sa, -half, height, tex(0, 0, b));
            quad(v0, v1, v2, v3);
        }
    }

    private static int tex(int u, int v, int b) { return u | v << 8 | b << 16 | K_TREE << 24; }

    // Trees are crossed cards: three vertical panels through the trunk, each cut to a tree's
    // outline (a tiered fir, or a round, lumpy crown on a trunk) and shaded darker toward the
    // bottom. Light and cheap at a distance, and they read as trees from any side.

    private static final int CARDS = 3;

    /** World point on a card turned to angle {@code a}: {@code s} across it, {@code z} up. */
    private int cv(float px, float py, float ca, float sa, float s, float z, int c) {
        return v(px + ca * s, py + sa * s, z, c);
    }

    private void cardTrunk(float px, float py, float ca, float sa, float w, float top) {
        int c = rgba(0.30f, 0.22f, 0.15f, K_TREE);
        quad(cv(px, py, ca, sa, -w, 0, c), cv(px, py, ca, sa, w, 0, c), cv(px, py, ca, sa, w, top, c), cv(px, py, ca, sa, -w, top, c));
    }

    private void cone(float px, float py, float sc, float hs, float tint, boolean withTrunk, int h) {
        float base = 1.0f * hs, apex = 8.5f * hs, r = 1.8f * sc;
        float rot = (h & 1023) / 1023f * 1.05f;
        int dark = rgba(0.09f * tint, 0.19f * tint, 0.10f * tint, K_TREE);
        int mid = rgba(0.13f * tint, 0.26f * tint, 0.13f * tint, K_TREE);
        int lite = rgba(0.18f * tint, 0.33f * tint, 0.16f * tint, K_TREE);
        for (int k = 0; k < CARDS; k++) {
            double a = rot + k * Math.PI / CARDS;
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            cardTrunk(px, py, ca, sa, 0.13f * hs, base + 0.5f);
            // three overlapping tiers, each a triangle a little narrower than the one below
            float span = apex - base;
            for (int t = 0; t < 3; t++) {
                float zb = base + span * (t * 0.27f), zt = base + span * (0.5f + t * 0.25f);
                if (t == 2) zt = apex;
                float w = r * (1f - t * 0.27f);
                int l = cv(px, py, ca, sa, -w, zb, dark), rr = cv(px, py, ca, sa, w, zb, dark);
                int top = cv(px, py, ca, sa, 0, zt, t == 2 ? lite : mid);
                tri(l, rr, top);
            }
        }
    }

    private void blob(float px, float py, float sc, float hs, float tint, boolean withTrunk, int h) {
        float zc = 4.6f * hs, rv = 2.5f * hs, rh = 2.2f * sc;
        float rot = (h & 1023) / 1023f * 1.57f;
        int dark = rgba(0.15f * tint, 0.26f * tint, 0.09f * tint, K_TREE);
        int mid = rgba(0.22f * tint, 0.35f * tint, 0.13f * tint, K_TREE);
        int lite = rgba(0.30f * tint, 0.44f * tint, 0.17f * tint, K_TREE);
        final int n = 11;
        for (int k = 0; k < CARDS; k++) {
            double a = rot + k * Math.PI / CARDS;
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            cardTrunk(px, py, ca, sa, 0.16f * hs, zc - rv * 0.4f);
            // a lumpy round crown: a fan of points around the centre, each pushed in or out a little
            int centre = cv(px, py, ca, sa, 0, zc, mid);
            int first = -1, prev = -1;
            for (int i = 0; i < n; i++) {
                double t = 2 * Math.PI * i / n;
                float lump = 0.82f + 0.3f * hf(h + k * 31 + i, i * 7 + k);
                float s = (float) Math.cos(t) * rh * lump;
                float z = zc + (float) Math.sin(t) * rv * lump;
                int col = Math.sin(t) > 0.35 ? lite : Math.sin(t) < -0.35 ? dark : mid;
                int cur = cv(px, py, ca, sa, s, z, col);
                if (first < 0) first = cur; else tri(centre, prev, cur);
                prev = cur;
            }
            tri(centre, prev, first);
        }
    }
}

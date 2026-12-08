/*
 * Cairn360 Vanilla Roofs by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.api.RoofJob;
import cairn.api.RoofStyle;
import cairn.frame.GeometryBuilder;
import cairn.frame.RoofMesh;
import cairn.frame.TexInfo;

import java.util.HashMap;
import java.util.Map;

/**
 * Roofs that look like the game's own, as real 3D for Cairn360 (built in from the Cairn360 Vanilla Roofs add-on in
 * 1.45: the iso look uses it when no add-on roof style is on, option "isoGameRoofs").
 *
 * The shape is the game's: every roof slope rises a third of a floor per tile, from the top of
 * the walls, with no overhang, and gable ends on rectangular wings (Cairn's roof builder works
 * out ridges, hips and valleys from the building's floor plan). The surface wears the game's own
 * roof art: each tile of the roof shows the picture of one of the building's roof tiles, unwarped
 * from the iso picture onto the slope. So the iso view looks like the vanilla game, and the roof
 * stays solid and correct when the view is turned or seen from third person.
 *
 * Which way a roof picture slopes (and how high its tile sits) is read from the picture's own
 * outline: the game's roof tiles are slopes rising toward the north or the west, a third of a
 * floor per tile, in three rows (bottom, middle, top).
 */
public final class VanillaRoofs implements RoofStyle {

    /** Rise of every game roof slope: a third of a floor per tile. */
    static final float RISE = 1f / 3f;
    /** Pictures must match a slope this well to be used. */
    static final float MIN_FIT = 0.8f;

    /** How a roof picture lies: rising toward dir ('N', 'S', 'E', 'W'), base and rise in floors. */
    public record Fit(char dir, float base, float rise, float score) {}

    private final Map<String, Fit> fits = new HashMap<>();
    private final Map<Long, RoofMesh.Shape> shapes = new HashMap<>();
    private final Map<Long, RoofMesh.Shape> pitchedShapes = new HashMap<>();
    private boolean warnedNoMask;
    private int noBest;

    @Override public String name() { return "Vanilla Roofs"; }

    @Override
    public boolean roof(RoofJob j) {
        float H = j.levelHeight();
        // the building's roof pictures, best one for each direction
        Map<Character, String> best = new HashMap<>();
        Map<Character, Float> score = new HashMap<>();
        for (String s : j.roofSprites()) {
            Fit f = fit(j, s);
            if (f == null || f.score < MIN_FIT) continue;
            if (f.score > score.getOrDefault(f.dir, 0f)) { score.put(f.dir, f.score); best.put(f.dir, s); }
        }
        RoofMesh.Style st0 = new RoofMesh.Style(H * RISE, 99f, 0f, true);
        // 1.46 "engineRoofs" (default on): the standalone Cairn360 engine's roofs (RiverMap): the game's low pitch, each
        // slope wearing the building's roof picture for its direction, with shingle rows, ridge caps, valley flashing
        // and chimneys (RoofMesh remastered). Off: the Odin-meshed roof tiles below.
        boolean engine = CairnSettings.flag("engineRoofs", true);
        if (!engine && NativeRoofs.wanted()) {
            // one to one with the iso view, meshed in Odin: every tile's own picture (no outline fit needed)
            RoofMesh.Shape sh0;
            float slope0;
            if (NativeRoofs.pitched()) {
                // a real roof to a ridge over the building's floor plan (hips, gables, a small overhang)
                RoofMesh.Style ps = new RoofMesh.Style(NativeRoofs.PITCH, NativeRoofs.MAX_RISE, NativeRoofs.EAVE, true);
                sh0 = pitchedShapes.computeIfAbsent(j.key(), k -> RoofMesh.shape(j.footprint(), ps));
                slope0 = ps.slope();
            } else {
                sh0 = shapeOf(j, st0);
                slope0 = st0.slope();
            }
            if (sh0 != null) {
                try {
                    if (NativeRoofs.emit(j, sh0, slope0, best, this)) return true;
                } catch (Throwable t) {
                    CairnHost.log("roof tiles skipped: " + t);
                }
            }
        }
        if (best.isEmpty()) { if (++noBest % 25 == 1 && cairn.render.NativeCrowd.stats()) CairnHost.log("roofTiles: " + noBest + " roofs with no fitting game roof picture"); return false; }
        Map<Character, TexInfo> art = new HashMap<>();
        for (Map.Entry<Character, String> e : best.entrySet()) {
            TexInfo t = j.art(e.getValue());
            if (t != null && t.glId() != 0) art.put(e.getKey(), t);
        }
        if (art.isEmpty()) return false;     // not uploaded yet: Cairn tries again on a later rebuild

        RoofMesh.Style st = new RoofMesh.Style(H * RISE, 99f, 0f, true);
        // the game's own roof plan (its bottom / middle / top roof rows) when it covers the building; the floor plan's
        // guessed roof only where the game has none
        RoofMesh.Shape sh = shapeOf(j, st);
        if (sh == null) return false;
        float[] roofCol = j.roofColor() != null ? j.roofColor() : new float[]{0.35f, 0.3f, 0.28f};
        float[] wall = j.wallColor() != null ? j.wallColor() : new float[]{0.72f, 0.68f, 0.6f};
        int cx = j.originX() + j.footprint()[0].length / 2, cy = j.originY() + j.footprint().length / 2;
        float[] light = j.lightAt(cx, cy, j.level() + 1);
        if (light == null) light = new float[]{1, 1, 1};

        Surface surf = new Surface(j, best, art, H);
        boolean detailed = RoofMesh.detailed, remastered = RoofMesh.remastered, lite = RoofMesh.light;
        RoofMesh.detailed = false;      // the game's roofs: no gutters or white trim
        RoofMesh.light = CairnSettings.flag("roofLight", false);
        if (RoofMesh.light) RoofMesh.remastered = false;
        try {
            RoofMesh.emit(j.geo(), sh, j.originX(), j.originY(), j.base(), j.ground(), st, surf, roofCol, wall, light);
        } finally {
            RoofMesh.detailed = detailed;
            RoofMesh.remastered = remastered;
            RoofMesh.light = lite;
        }
        return true;
    }

    /** The game's own roof plan when it covers the building; the floor plan's guessed roof where the game has none. */
    private RoofMesh.Shape shapeOf(RoofJob j, RoofMesh.Style st) {
        return shapes.computeIfAbsent(j.key(), k -> {
            RoofMesh.Shape fp = RoofMesh.shape(j.footprint(), st);
            if (fp == null || !CairnSettings.flag("roofPlan", true)) return fp;
            try {
                RoofMesh.Shape plan = planShape(j, fp, st);
                return plan != null ? plan : fp;
            } catch (RuntimeException e) {
                CairnHost.log("roof plan skipped: " + e);
                return fp;
            }
        });
    }

    /** For NativeRoofs: the game's roof row (0 bottom, 1 middle, 2 top) on a square, or -1. */
    static int rowAt(int x, int y, int z) {
        zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance == null ? null : zombie.iso.IsoWorld.instance.getCell();
        return cell == null ? -1 : rankAt(cell, x, y, z);
    }

    // ------------------------------------------------------------------ the game's roof plan

    private static int rank(zombie.iso.SpriteDetails.IsoObjectType t) {
        return t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofB ? 0 : t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofM ? 1
                : t == zombie.iso.SpriteDetails.IsoObjectType.WestRoofT ? 2 : -1;
    }

    /** The game's roof row on a square (0 bottom, 1 middle, 2 top), or -1. */
    private static int rankAt(zombie.iso.IsoCell cell, int x, int y, int z) {
        zombie.iso.IsoGridSquare sq = cell.getGridSquare(x, y, z);
        if (sq == null) return -1;
        zombie.iso.IsoObject f = sq.getFloor();
        int r = f == null ? -1 : rank(f.getType());
        if (r >= 0) return r;
        java.util.List<zombie.iso.IsoObject> objs = sq.getObjects();
        for (int i = 0, n = objs.size(); i < n; i++) {
            zombie.iso.IsoObject o = objs.get(i);
            if (o != null && (r = rank(o.getType())) >= 0) return r;
        }
        return -1;
    }

    /**
     * The roof shape read from the game's roof tiles: each tile is one row of a slope a third of a floor high
     * (rows on the floors above continue the count), rising toward the next row up. Heights are worked out per
     * tile and averaged where tiles meet, so ridges, hips and valleys fall where the game's art puts them.
     * Free edges standing above the wall tops get gable walls. Null when the game's tiles cover too little of
     * the footprint (then the floor plan's roof is used).
     */
    private static RoofMesh.Shape planShape(RoofJob j, RoofMesh.Shape fallback, RoofMesh.Style st) {
        zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance == null ? null : zombie.iso.IsoWorld.instance.getCell();
        if (cell == null) return null;
        boolean[][] fp = j.footprint();
        int h = fp.length, w = h == 0 ? 0 : fp[0].length;
        if (w == 0) return null;
        int ox = j.originX(), oy = j.originY(), z = j.level() + 1;
        // run height (in tiles of slope) of each game roof tile; the grid has a one-tile border
        int tw = w + 2, th = h + 2;
        int[] t = new int[tw * th];
        java.util.Arrays.fill(t, -1);
        int covered = 0, cells = 0;
        for (int y = -1; y <= h; y++) for (int x = -1; x <= w; x++) {
            int r = -1;
            for (int lv = 0; lv < 3 && r < 0; lv++) {
                int rr = rankAt(cell, ox + x, oy + y, z + lv);
                if (rr >= 0) { r = lv * 3 + rr; break; }
                // a room on this floor (the house's next storey beside a lower wing): the roof doesn't go on up here
                zombie.iso.IsoGridSquare q = cell.getGridSquare(ox + x, oy + y, z + lv);
                if (q != null && q.getRoom() != null) break;
            }
            t[(y + 1) * tw + x + 1] = r;
            boolean in = y >= 0 && x >= 0 && y < h && x < w && fp[y][x];
            if (in) { cells++; if (r >= 0) covered++; }
        }
        if (cells == 0 || covered < cells * 0.6f) return null;
        // each tile's slope: 0 flat, 1 rises north, 2 south, 3 east, 4 west, 5 ridge along x (low N and S), 6 ridge along z
        int[] dir = new int[tw * th];
        int[][] nb = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int y = 0; y < th; y++) for (int x = 0; x < tw; x++) {
            int r = t[y * tw + x];
            if (r < 0) continue;
            int[] n = new int[4];
            for (int k = 0; k < 4; k++) {
                int xx = x + nb[k][0], yy = y + nb[k][1];
                n[k] = xx < 0 || yy < 0 || xx >= tw || yy >= th ? -1 : t[yy * tw + xx];
            }
            int dd = 0;
            if (r > 0 && n[0] == r - 1 && n[1] == r - 1) dd = 5;
            else if (r > 0 && n[2] == r - 1 && n[3] == r - 1) dd = 6;
            else {
                for (int k = 0; k < 4 && dd == 0; k++) if (n[k] == r + 1) dd = k + 1;
                for (int k = 0; k < 4 && dd == 0; k++) if (r > 0 && n[k] == r - 1) dd = (k ^ 1) + 1;
            }
            dir[y * tw + x] = dd;
        }
        int gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1;
        float[] d = new float[gw * gh], centre = new float[(gw - 1) * (gh - 1)];
        // grid point (i, jj) sits at local (i * 0.5 - 1, jj * 0.5 - 1); local tile (x, y) covers [x, x + 1] x [y, y + 1]
        for (int jj = 0; jj < gh; jj++) for (int i = 0; i < gw; i++) {
            float px = i * 0.5f - 1f, pz = jj * 0.5f - 1f;
            float sum = 0;
            int n = 0;
            for (int y = (int) Math.floor(pz) - 1; y <= (int) Math.floor(pz); y++) for (int x = (int) Math.floor(px) - 1; x <= (int) Math.floor(px); x++) {
                if (px < x - 1e-4f || px > x + 1 + 1e-4f || pz < y - 1e-4f || pz > y + 1 + 1e-4f) continue;
                float v = tileAt(t, dir, tw, th, x, y, px - x, pz - y);
                if (Float.isNaN(v)) continue;
                sum += v;
                n++;
            }
            float v = n > 0 ? sum / n : Float.NaN;
            if (Float.isNaN(v)) v = fallback.d()[jj * gw + i];
            d[jj * gw + i] = v;
        }
        for (int jj = 0; jj < gh - 1; jj++) for (int i = 0; i < gw - 1; i++) {
            float px = i * 0.5f - 0.75f, pz = jj * 0.5f - 0.75f;
            int x = (int) Math.floor(px), y = (int) Math.floor(pz);
            float v = tileAt(t, dir, tw, th, x, y, px - x, pz - y);
            centre[jj * (gw - 1) + i] = Float.isNaN(v) ? fallback.centre()[jj * (gw - 1) + i] : v;
        }
        // gable walls: every free edge of the roof that stands above the wall tops
        java.util.List<float[]> gables = new java.util.ArrayList<>();
        int cw = gw - 1, ch = gh - 1;
        boolean[] on = new boolean[cw * ch];
        for (int jj = 0; jj < ch; jj++) for (int i = 0; i < cw; i++) {
            float a = d[jj * gw + i], b = d[jj * gw + i + 1], c = d[(jj + 1) * gw + i], e = d[(jj + 1) * gw + i + 1];
            on[jj * cw + i] = !(Float.isNaN(a) || Float.isNaN(b) || Float.isNaN(c) || Float.isNaN(e))
                    && Math.min(Math.min(a, b), Math.min(c, e)) >= -st.eave() - 1e-3f;
        }
        float slope = st.slope();
        for (int jj = 0; jj < ch; jj++) for (int i = 0; i < cw; i++) {
            if (!on[jj * cw + i]) continue;
            float x0 = i * 0.5f - 1f, z0 = jj * 0.5f - 1f, x1 = x0 + 0.5f, z1 = z0 + 0.5f;
            if (jj == 0 || !on[(jj - 1) * cw + i]) wall(gables, x0, z0, x1, z0, d[jj * gw + i], d[jj * gw + i + 1], 0, -1, slope);
            if (jj == ch - 1 || !on[(jj + 1) * cw + i]) wall(gables, x0, z1, x1, z1, d[(jj + 1) * gw + i], d[(jj + 1) * gw + i + 1], 0, 1, slope);
            if (i == 0 || !on[jj * cw + i - 1]) wall(gables, x0, z0, x0, z1, d[jj * gw + i], d[(jj + 1) * gw + i], -1, 0, slope);
            if (i == cw - 1 || !on[jj * cw + i + 1]) wall(gables, x1, z0, x1, z1, d[jj * gw + i + 1], d[(jj + 1) * gw + i + 1], 1, 0, slope);
        }
        return new RoofMesh.Shape(w, h, d, centre, gables);
    }

    /** A gable wall piece under a free roof edge: {x0, z0, x1, z1, rise at 0, nx, nz, rise at 1, 1}. */
    private static void wall(java.util.List<float[]> out, float x0, float z0, float x1, float z1, float d0, float d1,
                             float nx, float nz, float slope) {
        if (d0 < 0.02f && d1 < 0.02f) return;
        out.add(new float[]{x0, z0, x1, z1, Math.max(0f, d0) * slope, nx, nz, Math.max(0f, d1) * slope, 1f});
    }

    /** Height (tiles of slope) of the game roof tile at local tile (x, y) (-1..w), at (fx, fz) inside it, or NaN. */
    private static float tileAt(int[] t, int[] dir, int tw, int th, int x, int y, float fx, float fz) {
        int gx = x + 1, gy = y + 1;
        if (gx < 0 || gy < 0 || gx >= tw || gy >= th) return Float.NaN;
        int r = t[gy * tw + gx];
        if (r < 0) return Float.NaN;
        fx = Math.max(0f, Math.min(1f, fx));
        fz = Math.max(0f, Math.min(1f, fz));
        return switch (dir[gy * tw + gx]) {
            case 1 -> r + (1f - fz);
            case 2 -> r + fz;
            case 3 -> r + fx;
            case 4 -> r + (1f - fx);
            case 5 -> r + 0.5f - Math.abs(fz - 0.5f);
            case 6 -> r + 0.5f - Math.abs(fx - 0.5f);
            default -> (r % 3 == 2) ? r + 0.5f : r;
        };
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
                System.out.println("[Cairn Vanilla Roofs] the game gave no outline for roof picture " + sprite + "; Cairn's roofs are used where that happens");
            }
        }
        fits.put(sprite, f);
        return f;
    }

    public interface Opaque { boolean at(int px, int py); }

    /** For tests: the fit of a picture given its outline. */
    public static Fit fitImage(TexInfo t, Opaque op, float H) { return fit(t, op, H); }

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

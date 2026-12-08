package cairn.host;

import cairn.api.RoofJob;
import cairn.frame.GeometryBuilder;
import cairn.frame.RoofMesh;
import cairn.frame.TexInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Odin roofs (meshed by RoofMesher, the Java port of the Odin prototype native/roof.odin): the game's roof tiles as 3D,
 * one to one with the iso view - every tile wears its own roof picture, the surface is closed
 * (holes inside the roof's area are filled), and nothing is added: no soffits, fascia, gutters,
 * shingle rows or trim. Gable walls close the free ends. Setting "roofTiles" (default on).
 */
final class NativeRoofs {
    private NativeRoofs() {}

    private static final int TRI = RoofMesher.TRI;

    /** Flat roofs (pitched look only): a parapet round the edge and a few AC units, meshed in Odin. */
    static void flat(GeometryBuilder g, boolean[][] top, int ox, int oy, float base, float[] wall, long seed) {
        if (!wanted() || !pitched() || !CairnSettings.flag("roofParapets", true)) return;
        int h = top.length, w = h == 0 ? 0 : top[0].length;
        if (w == 0) return;
        int maxTris = w * h * 40 + 200;
        float[] out = new float[maxTris * TRI];
        {
            int n = RoofMesher.flat(top, ox, oy, base, (int) seed, out);
            float[] cap = {Math.min(1f, wall[0] * 1.25f + 0.08f), Math.min(1f, wall[1] * 1.25f + 0.08f), Math.min(1f, wall[2] * 1.25f + 0.08f)};
            float[] o = new float[TRI];
            g.untextured().light(0.95f, 0.95f, 0.95f);
            for (int i = 0; i < n; i++) {
                System.arraycopy(out, i * TRI, o, 0, TRI);
                switch ((int) o[18]) {
                    case -1 -> g.color(wall[0], wall[1], wall[2]);
                    case -3 -> g.color(cap[0], cap[1], cap[2]);
                    case -4 -> g.color(0.78f, 0.79f, 0.8f);
                    default -> g.color(0.22f, 0.23f, 0.24f);
                }
                g.triUV(o[0], o[1], o[2], 0, 0, o[5], o[6], o[7], 0, 0, o[10], o[11], o[12], 0, 0, o[15], o[16], o[17]);
            }
        }
    }

    private static int ok, noArt, noTris, built;
    private static void note() {
        if (++built % 25 == 1 && cairn.render.NativeCrowd.stats()) CairnHost.log("roofTiles: " + ok + " roofs meshed in Odin, " + noArt + " without fitting art, " + noTris + " empty");
    }

    static boolean wanted() { return CairnSettings.flag("roofTiles", true); }

    /**
     * Emits the roof; false = not done (the caller draws it the old way).
     * @param best the building's best picture per direction ('N', 'S', 'E', 'W')
     */
    /** "pitched" (default): roofs to a ridge with shingle rows, a thin trim and gable ends; "game": the game's roof pictures, 1:1. */
    static boolean pitched() { return !"game".equals(CairnSettings.get("roofLook", "pitched")); }

    static final float PITCH = 0.7f, EAVE = 0.25f, MAX_RISE = 3.2f;

    static boolean emit(RoofJob j, RoofMesh.Shape sh, float slope, Map<Character, String> best, VanillaRoofs style) {
        boolean pitched = pitched();
        int w = sh.w(), h = sh.h();
        int gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1, tw = w + 2, th = h + 2;
        int ox = j.originX(), oy = j.originY(), z = j.level() + 1;
        float H = j.levelHeight();
        boolean[][] fp = j.footprint();

        // every tile's own roof picture (rows continue on the floors above)
        List<String> names = new ArrayList<>();
        List<TexInfo> infos = new ArrayList<>();
        List<VanillaRoofs.Fit> fits = new ArrayList<>();
        Map<String, Integer> index = new HashMap<>();
        // every roof picture whose art is loaded (it is projected from the iso camera: no slope fit needed)
        java.util.function.BiFunction<String, Integer, Integer> texOfRow = (s, row) -> {
            if (s == null) return -1;
            Integer k = index.get(s);
            if (k != null) return k;
            TexInfo t = j.art(s);
            int r = -1;
            if (t != null && t.glId() != 0) {
                r = names.size();
                names.add(s); infos.add(t); fits.add(new VanillaRoofs.Fit('N', 0f, VanillaRoofs.RISE, 1f));
            }
            index.put(s, r);
            return r;
        };
        java.util.function.Function<String, Integer> texOf = s -> texOfRow.apply(s, -1);
        int[] tileTex = new int[tw * th], tileLv = new int[tw * th];
        boolean[] roofTile = new boolean[tw * th];
        for (int y = -1; y <= h; y++) for (int x = -1; x <= w; x++) {
            String s = null;
            int row = -1;
            int lvAt = 0;
            for (int lv = 0; lv < 3 && s == null; lv++) {
                s = j.roofSpriteAt(ox + x, oy + y, z + lv);
                if (s != null) { row = VanillaRoofs.rowAt(ox + x, oy + y, z + lv); lvAt = lv; }
            }
            int k = (y + 1) * tw + x + 1;
            tileLv[k] = lvAt;
            tileTex[k] = texOfRow.apply(s, row);
            boolean in = y >= 0 && x >= 0 && y < h && x < w && fp[y][x];
            roofTile[k] = s != null || in;
        }
        int[] bestIdx = new int[4];
        char[] dirs = {'N', 'S', 'E', 'W'};
        for (int i = 0; i < 4; i++) bestIdx[i] = texOf.apply(best.get(dirs[i]));
        if (pitched) {
            // texture 0 = Cairn's shingles (tinted with the building's roof colour)
            TexInfo sh0 = Roofs.shinglesTex;
            if (sh0 == null || sh0.glId() == 0) { noArt++; note(); return false; }
            names.add(0, "shingles"); infos.add(0, sh0); fits.add(0, new VanillaRoofs.Fit('N', 0f, VanillaRoofs.RISE, 1f));
        }
        if (names.isEmpty()) { noArt++; note(); return false; }

        // grid points inside the roof's area (touching a roof tile): holes there are filled
        int[] inside = new int[gw * gh];
        for (int jj = 0; jj < gh; jj++) for (int i = 0; i < gw; i++) {
            float px = i * 0.5f - 1f, pz = jj * 0.5f - 1f;
            boolean any = false;
            for (int y = (int) Math.floor(pz) - 1; y <= (int) Math.floor(pz) && !any; y++)
                for (int x = (int) Math.floor(px) - 1; x <= (int) Math.floor(px) && !any; x++) {
                    if (px < x - 1e-4f || px > x + 1 + 1e-4f || pz < y - 1e-4f || pz > y + 1 + 1e-4f) continue;
                    int gx = x + 1, gy = y + 1;
                    if (gx >= 0 && gy >= 0 && gx < tw && gy < th && roofTile[gy * tw + gx]) any = true;
                }
            inside[jj * gw + i] = any ? 1 : 0;
        }
        List<float[]> gables = new ArrayList<>();
        if (pitched) {
            // the wings' gable ends ({x0, z0, x1, z1, rise, nx, nz} -> 9 floats, last 0 = triangle)
            for (float[] g : sh.gables()) {
                if (g.length >= 9) gables.add(g);
                else if (g.length >= 7) gables.add(new float[]{g[0], g[1], g[2], g[3], Math.min(g[4], MAX_RISE), g[5], g[6], 0f, 0f});
            }
        } else if (CairnSettings.flag("roofGables", false)) {
            // the game's own wall tiles on the floor above close real gable ends (1:1 with iso)
            for (float[] g : sh.gables()) if (g.length >= 9) gables.add(g);
        }

        int maxTris = (gw - 1) * (gh - 1) * 4 + gables.size() * 4 + 16;
        RoofMesher.In in = new RoofMesher.In();
        in.w = w; in.h = h; in.ox = ox; in.oz = oy; in.base = j.base(); in.slope = slope; in.levelH = H;
        in.mode = pitched ? 1 : 0; in.eave = EAVE; in.maxRise = pitched ? MAX_RISE : 1e9f;
        in.d = sh.d(); in.centre = sh.centre(); in.tileTex = tileTex; in.tileLv = tileLv;
        in.inside = new boolean[inside.length];
        for (int i = 0; i < inside.length; i++) in.inside[i] = inside[i] != 0;
        in.texs = new float[names.size()][];
        for (int i = 0; i < names.size(); i++) {
            TexInfo t = infos.get(i);
            VanillaRoofs.Fit f = fits.get(i);
            int fd = switch (f.dir()) { case 'S' -> 1; case 'E' -> 2; case 'W' -> 3; case '*' -> -1; default -> 0; };
            in.texs[i] = new float[]{t.glId(), t.s0(), t.t0(), t.s1(), t.t1(), t.offX(), t.offY(), t.w(), t.h(), t.wOrig(), t.hOrig(), t.tilePx(),
                    fd, f.base(), f.rise()};
        }
        in.gables = new float[gables.size() * 9];
        for (int i = 0; i < gables.size(); i++) System.arraycopy(gables.get(i), 0, in.gables, i * 9, 9);
        float[] out = new float[maxTris * TRI];
        {
            int n = RoofMesher.mesh(in, out);
            if (n <= 0) { noTris++; note(); return false; }
            ok++; note();
            GeometryBuilder g = j.geo();
            float[] wall = j.wallColor() != null ? j.wallColor() : new float[]{0.72f, 0.68f, 0.6f};
            float[] roofCol = j.roofColor() != null ? j.roofColor() : new float[]{0.35f, 0.3f, 0.28f};
            float[] trim = {roofCol[0] * 0.55f, roofCol[1] * 0.55f, roofCol[2] * 0.55f};
            Map<Long, float[]> lights = new HashMap<>();
            float[] o = new float[TRI];
            for (int i = 0; i < n; i++) {
                System.arraycopy(out, i * TRI, o, 0, TRI);
                int ti = (int) o[18];
                int tx = (int) o[19], tz = (int) o[20];
                long lk = ((long) tx << 32) ^ (tz & 0xFFFFFFFFL);
                float[] l = lights.computeIfAbsent(lk, k -> { float[] v = j.lightAt(tx, tz, z); return v != null ? v : new float[]{1, 1, 1}; });
                if (ti >= 0) {
                    g.texture(infos.get(ti));
                    if (pitched && ti == 0) g.color(roofCol[0] * 1.6f, roofCol[1] * 1.6f, roofCol[2] * 1.6f);
                    else g.color(1, 1, 1);
                }
                else if (ti == -2) g.untextured().color(roofCol[0], roofCol[1], roofCol[2]);
                else if (ti == -3) g.untextured().color(trim[0], trim[1], trim[2]);
                else g.untextured().color(wall[0], wall[1], wall[2]);
                g.light(l[0], l[1], l[2]);
                g.triUV(o[0], o[1], o[2], o[3], o[4], o[5], o[6], o[7], o[8], o[9], o[10], o[11], o[12], o[13], o[14],
                        o[15], o[16], o[17]);
            }
            return true;
        }
    }
}

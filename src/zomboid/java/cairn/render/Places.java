package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Matrix4f;

/**
 * Pieces a mod puts into the world (stalls, tents, palisades, towers...), modelled in Blender: drawn with the people,
 * solid where they stand. Also lays out whole places from the real map around a point: a trading station outside a
 * shop's door, a roadside camp, or an outpost's walls round a house, with the gate at its door.
 * Files: a mod's media/models_X/Ashborne/places/ (places.json: piece -> file, footprint, solid).
 */
final class Places {
    private Places() {}

    record Piece(String tag, String name, float x, float z, float yaw, float hw, float hd, boolean solid) {}
    static final List<Piece> placed = new CopyOnWriteArrayList<>();
    private static final String DIR = "models_X/Ashborne/places/";
    private static Map<String, float[]> foot;          // piece -> {w, d, solid}
    private static final Map<String, Characters.Mesh> meshes = new HashMap<>();
    private static int tex = -1;
    // a quick reject for collision: the box round every solid piece
    private static volatile float bx0 = 1e9f, bz0 = 1e9f, bx1 = -1e9f, bz1 = -1e9f;

    private static synchronized void readFoot() {
        if (foot != null) return;
        foot = new HashMap<>();
        try {
            Path f = Mods.over(TestArea.people.media, DIR + "places.json");
            if (!Files.isRegularFile(f)) { System.out.println("places: no places.json"); return; }
            Matcher m = Pattern.compile("\"(\\w+)\":\\s*\\{\\s*\"file\":\\s*\"[^\"]+\",\\s*\"foot\":\\s*\\[\\s*([0-9.]+),\\s*([0-9.]+)\\s*\\],\\s*\"solid\":\\s*(true|false)").matcher(Files.readString(f));
            while (m.find()) foot.put(m.group(1), new float[]{Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3)), m.group(4).equals("true") ? 1f : 0f});
        } catch (Exception e) { System.out.println("places not read: " + e); }
    }
    static boolean known(String piece) { readFoot(); return foot.containsKey(piece); }

    /** Puts one piece down: the base of it at x, z (on the ground), its front turned toward yaw. */
    static void put(String tag, String piece, float x, float z, float yaw) {
        readFoot();
        float[] f = foot.get(piece);
        if (f == null) return;
        boolean solid = f[2] > 0.5f;
        if (piece.equals("gate")) {       // a gate is solid only at its posts
            float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
            placed.add(new Piece(tag, "gate", x, z, yaw, f[0] / 2, f[1] / 2, false));
            for (float o : new float[]{-1.45f, 1.45f}) placed.add(new Piece(tag, "", x + c * o, z - s * o, yaw, 0.2f, 0.2f, true));
        } else placed.add(new Piece(tag, piece, x, z, yaw, f[0] / 2, f[1] / 2, solid));
        if (solid || piece.equals("gate")) { float r = Math.max(f[0], f[1]); bx0 = Math.min(bx0, x - r); bz0 = Math.min(bz0, z - r); bx1 = Math.max(bx1, x + r); bz1 = Math.max(bz1, z + r); }
    }
    static void clear(String tagPrefix) {
        placed.removeIf(p -> p.tag().startsWith(tagPrefix));
        bx0 = bz0 = 1e9f; bx1 = bz1 = -1e9f;
        for (Piece p : placed) if (p.solid()) { float r = Math.max(p.hw(), p.hd()) * 2; bx0 = Math.min(bx0, p.x() - r); bz0 = Math.min(bz0, p.z() - r); bx1 = Math.max(bx1, p.x() + r); bz1 = Math.max(bz1, p.z() + r); }
    }

    /** Is a circle at x, z (radius r) inside any solid piece? (the ground floor only) */
    static boolean blocks(float x, float z, float r) {
        if (x < bx0 - r || x > bx1 + r || z < bz0 - r || z > bz1 + r) return false;
        for (Piece p : placed) {
            if (!p.solid()) continue;
            float dx = x - p.x(), dz = z - p.z();
            float c = (float) Math.cos(p.yaw()), s = (float) Math.sin(p.yaw());
            float lx = dx * c - dz * s, lz = dx * s + dz * c;      // into the piece's own frame
            if (Math.abs(lx) < p.hw() + r && Math.abs(lz) < p.hd() + r) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- drawing (inside the people pass)
    static void draw() {
        if (placed.isEmpty() || TestArea.level != 0) return;
        Characters ch = TestArea.people;
        try {
            if (tex < 0) { tex = 0; try { tex = ch.texture("Ashborne/places"); } catch (Exception e) { System.out.println("places texture: " + e); } }
            for (Piece p : placed) {
                if (p.name().isEmpty() || Math.abs(p.x() - TestArea.px) > 90f || Math.abs(p.z() - TestArea.pz) > 90f) continue;
                Characters.Mesh m = meshes.computeIfAbsent(p.name(), n -> { try { return ch.mesh(DIR + n + ".glb"); } catch (Exception e) { System.out.println("place piece " + n + ": " + e); return null; } });
                if (m == null) continue;
                ch.drawShiny(m, tex, new Matrix4f().translate(p.x(), Ground.at(p.x(), p.z()), p.z()).rotateY(p.yaw()), 0.05f);
                ModelPass.recordDrawn(p.x(), p.z());
            }
        } catch (Exception e) { System.out.println("places not drawn: " + e); }
    }

    // ---------------------------------------------------------------- the map round a point
    private static RiverMap map() { return TestArea.map; }
    private static boolean indoors(int x, int y) { return map().inside(x + 0.5f, y + 0.5f, 0); }
    private static int flags(int x, int y) { int[] t = map().tilesAt(x, y, 0); int f = 0; if (t != null) for (int id : t) f |= map().flagsOf(id); return f; }
    private static boolean road(int x, int y) {
        int[] t = map().tilesAt(x, y, 0);
        if (t != null) for (int id : t) { String n = map().names.get(id).toLowerCase(Locale.ROOT); if (n.contains("street") || n.contains("road")) return true; }
        return false;
    }
    /** Room for a piece w x d (metres) at x, z turned to yaw: outdoors, nothing solid, no water. */
    static boolean open(float x, float z, float yaw, float w, float d, boolean noRoad) {
        float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
        for (float a = -w / 2; a <= w / 2 + 1e-3f; a += Math.max(0.5f, w / 4))
            for (float b = -d / 2; b <= d / 2 + 1e-3f; b += Math.max(0.5f, d / 3)) {
                float px = x + a * c + b * s, pz = z - a * s + b * c;
                int tx = (int) Math.floor(px), ty = (int) Math.floor(pz);
                if (indoors(tx, ty) || map().blockedAt(px, pz, 0.15f, 0) || map().waterAt(tx, ty, 0) || blocks(px, pz, 0.1f)) return false;
                if (noRoad && road(tx, ty)) return false;
            }
        return true;
    }
    /** The way from x, z to the nearest road (radians, Cairn yaw), or NaN. */
    private static float towardRoad(float x, float z, int range) {
        float best = Float.NaN, bd = 1e9f;
        for (int dy = -range; dy <= range; dy++) for (int dx = -range; dx <= range; dx++) {
            if (dx * dx + dy * dy >= bd || !road((int) Math.floor(x) + dx, (int) Math.floor(z) + dy)) continue;
            bd = dx * dx + dy * dy; best = (float) Math.atan2(dx, dy);
        }
        return best;
    }

    /** A building's footprint: the indoor tiles joined to x, z (at most a big house's worth). {x0, y0, x1, y1} or null. */
    static int[] footprint(float x, float z, Set<Long> into) {
        int sx = (int) Math.floor(x), sy = (int) Math.floor(z);
        if (!indoors(sx, sy)) {      // standing at the door: the nearest indoor tile
            int[] near = null; int bd = 99;
            for (int dy = -3; dy <= 3; dy++) for (int dx = -3; dx <= 3; dx++) if (indoors(sx + dx, sy + dy) && dx * dx + dy * dy < bd) { bd = dx * dx + dy * dy; near = new int[]{sx + dx, sy + dy}; }
            if (near == null) return null;
            sx = near[0]; sy = near[1];
        }
        java.util.ArrayDeque<int[]> q = new java.util.ArrayDeque<>();
        q.add(new int[]{sx, sy}); into.add(((long) sx << 32) ^ (sy & 0xffffffffL));
        int x0 = sx, y0 = sy, x1 = sx, y1 = sy;
        while (!q.isEmpty() && into.size() < 900) {
            int[] t = q.poll();
            x0 = Math.min(x0, t[0]); x1 = Math.max(x1, t[0]); y0 = Math.min(y0, t[1]); y1 = Math.max(y1, t[1]);
            for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                int nx = t[0] + d[0], ny = t[1] + d[1];
                long k = ((long) nx << 32) ^ (ny & 0xffffffffL);
                if (!into.contains(k) && indoors(nx, ny)) { into.add(k); q.add(new int[]{nx, ny}); }
            }
        }
        return new int[]{x0, y0, x1, y1};
    }
    /** The building's outside doors: {x, z, outward x, outward z} at each door's middle. */
    static List<float[]> doors(Set<Long> tiles) {
        List<float[]> out = new ArrayList<>();
        for (long k : tiles) {
            int x = (int) (k >> 32), y = (int) k;
            int here = flags(x, y), south = flags(x, y + 1), east = flags(x + 1, y);
            if ((here & RiverMap.DOOR_N) != 0 && !indoors(x, y - 1)) out.add(new float[]{x + 0.5f, y, 0, -1});
            if ((here & RiverMap.DOOR_W) != 0 && !indoors(x - 1, y)) out.add(new float[]{x, y + 0.5f, -1, 0});
            if ((south & RiverMap.DOOR_N) != 0 && !indoors(x, y + 1)) out.add(new float[]{x + 0.5f, y + 1, 0, 1});
            if ((east & RiverMap.DOOR_W) != 0 && !indoors(x + 1, y)) out.add(new float[]{x + 1, y + 0.5f, 1, 0});
        }
        return out;
    }

    /** A trading station outside the shop at x, z (or a roadside camp when there's no shop): returns the pieces put down. */
    static int station(String tag, float x, float z) {
        clear(tag);
        int before = placed.size();
        Set<Long> tiles = new HashSet<>();
        int[] fp = indoors((int) Math.floor(x), (int) Math.floor(z)) ? footprint(x, z, tiles) : null;
        if (fp == null) return camp(tag, x, z);
        // in front of the shop's door, facing out: the stall, the sign beside it, a lantern, crates
        List<float[]> ds = doors(tiles);
        ds.sort((a, b) -> Float.compare((float) Math.hypot(a[0] - x, a[1] - z), (float) Math.hypot(b[0] - x, b[1] - z)));
        for (float[] d : ds) {
            float yaw = (float) Math.atan2(d[2], d[3]);
            float sideX = d[3], sideZ = -d[2];            // along the wall
            for (float out = 2.2f; out <= 7.0f; out += 0.6f)
                for (float along : new float[]{2.4f, -2.4f, 3.4f, -3.4f, 0f, 4.6f, -4.6f}) {
                    float sxp = d[0] + d[2] * out + sideX * along, szp = d[1] + d[3] * out + sideZ * along;
                    if (!open(sxp, szp, yaw, 2.8f, 1.8f, false)) continue;
                    put(tag, "stall", sxp, szp, yaw);
                    // the sign, a lantern and crates: each in the first of a few spots round the stall that's free
                    float fx = (float) Math.sin(yaw), fz = (float) Math.cos(yaw);
                    for (Object[] w : new Object[][]{{"sign", new float[][]{{1.8f, 0.4f}, {-1.8f, 0.4f}, {1.8f, -0.6f}, {-1.8f, -0.6f}, {2.6f, 0f}}},
                                                     {"lantern", new float[][]{{-1.6f, 0.9f}, {1.6f, 0.9f}, {-1.5f, -0.5f}, {1.5f, -0.5f}}},
                                                     {"crates", new float[][]{{-2.3f, -0.3f}, {2.3f, -0.3f}, {0f, -1.6f}, {-2.6f, 0.8f}, {2.6f, 0.8f}}}}) {
                        float[] f = foot.get((String) w[0]);
                        for (float[] o : (float[][]) w[1]) {
                            float qx = sxp + sideX * o[0] + fx * o[1], qz = szp + sideZ * o[0] + fz * o[1];
                            if (f != null && open(qx, qz, yaw, f[0], f[1], false)) { put(tag, (String) w[0], qx, qz, yaw); break; }
                        }
                    }
                    return placed.size() - before;
                }
        }
        return camp(tag, x, z);
    }

    /** A roadside camp near x, z: a stall facing the road, two tents, a fire, the wagon, crates, a lantern, a sign;
     *  the spot and the turn that fit the most of it within ten metres. */
    static int camp(String tag, float x, float z) {
        readFoot();
        int before = placed.size();
        float road = towardRoad(x, z, 14);
        Object[][] want = {{"stall", 0f, 1.5f, 0f}, {"campfire", 0f, -1.6f, 0f}, {"tent", -3.2f, -2.4f, (float) Math.PI}, {"tent", 3.2f, -2.6f, (float) Math.PI},
                           {"wagon", 4.4f, 1.0f, (float) Math.PI / 2}, {"crates", -2.4f, 1.6f, 0f}, {"lantern", -1.6f, 2.4f, 0f}, {"sign", 1.9f, 2.5f, 0f}};
        float bestX = x, bestZ = z, bestYaw = Float.isNaN(road) ? 0f : road; int best = -1;
        for (int r = 0; r <= 10; r += 2)
            for (int k = 0; k < (r == 0 ? 1 : 8); k++) {
                float cx = x + (float) Math.cos(k * Math.PI / 4) * r, cz = z + (float) Math.sin(k * Math.PI / 4) * r;
                for (int t = 0; t < 4; t++) {
                    float yaw = (Float.isNaN(road) ? 0f : road) + t * (float) Math.PI / 2;
                    int fit = layout(tag, cx, cz, yaw, want, true);
                    if (fit > best) { best = fit; bestX = cx; bestZ = cz; bestYaw = yaw; }
                    if (best == want.length) break;
                }
                if (best == want.length) break;
            }
        layout(tag, bestX, bestZ, bestYaw, want, false);
        return placed.size() - before;
    }
    /** Lays pieces out round a point (offsets across, along the yaw); dry: only count what fits. */
    private static int layout(String tag, float x, float z, float yaw, Object[][] want, boolean dry) {
        float fx = (float) Math.sin(yaw), fz = (float) Math.cos(yaw), rx = fz, rz = -fx;
        int n = 0;
        for (Object[] w : want) {
            float px = x + rx * (float) w[1] + fx * (float) w[2], pz = z + rz * (float) w[1] + fz * (float) w[2], py = yaw + (float) w[3];
            float[] f = foot.get((String) w[0]);
            if (f == null || !open(px, pz, py, f[0], f[1], false)) continue;
            n++;
            if (!dry) put(tag, (String) w[0], px, pz, py);
        }
        return n;
    }

    /**
     * An outpost round the house at x, z, by its level: 1 a banner, a workbench and bedrolls in the yard; 2 adds a
     * palisade round the lot with a gate at the house door; 3 adds a watchtower and sandbags at the gate.
     */
    static int fortify(String tag, float x, float z, int level) {
        readFoot();
        clear(tag);
        int before = placed.size();
        Set<Long> tiles = new HashSet<>();
        int[] fp = footprint(x, z, tiles);
        if (fp == null) return 0;
        List<float[]> ds = doors(tiles);
        float[] door = ds.isEmpty() ? new float[]{(fp[0] + fp[2] + 1) / 2f, fp[3] + 1, 0, 1} : ds.get(0);
        for (float[] d : ds) if (Math.abs(d[3]) > 0.5f && d[3] > 0) { door = d; break; }     // a front door (south) if there is one
        float yawOut = (float) Math.atan2(door[2], door[3]);
        // the yard beside the door: banner, workbench, bedrolls
        float sideX = door[3], sideZ = -door[2];
        Object[][] yard = {{"banner", 1.4f, 1.3f, 0f}, {"workbench", -2.6f, 1.6f, 0f}, {"bedroll", 3.4f, 1.8f, (float) Math.PI / 2}, {"bedroll", 4.5f, 1.8f, (float) Math.PI / 2}};
        for (Object[] w : yard) {
            float px = door[0] + door[2] * (float) w[2] + sideX * (float) w[1], pz = door[1] + door[3] * (float) w[2] + sideZ * (float) w[1];
            float[] f = foot.get((String) w[0]);
            if (f != null && open(px, pz, yawOut + (float) w[3], f[0], f[1], false)) put(tag, (String) w[0], px, pz, yawOut + (float) w[3]);
        }
        if (level < 2) return placed.size() - before;
        // the palisade round the lot, 4 metres out from the walls, in 2-metre lengths; a gap for the gate before the door
        int M = 4;
        float X0 = fp[0] - M, Y0 = fp[1] - M, X1 = fp[2] + 1 + M, Y1 = fp[3] + 1 + M;
        float gx = door[2] != 0 ? (door[2] > 0 ? X1 : X0) : door[0], gz = door[3] != 0 ? (door[3] > 0 ? Y1 : Y0) : door[1];
        put(tag, "gate", gx, gz, door[2] != 0 ? (float) Math.PI / 2 * Math.signum(door[2]) : (door[3] > 0 ? 0f : (float) Math.PI));
        float[][] sides = {{X0, Y0, X1, Y0, (float) Math.PI}, {X0, Y1, X1, Y1, 0f}, {X0, Y0, X0, Y1, -(float) Math.PI / 2}, {X1, Y0, X1, Y1, (float) Math.PI / 2}};
        for (float[] s : sides) {
            float len = (float) Math.hypot(s[2] - s[0], s[3] - s[1]);
            int n = Math.max(1, Math.round(len / 2f));
            for (int i = 0; i < n; i++) {
                float t = (i + 0.5f) / n, px = s[0] + (s[2] - s[0]) * t, pz = s[1] + (s[3] - s[1]) * t;
                if (Math.hypot(px - gx, pz - gz) < 2.2f) continue;
                if (open(px, pz, s[4], 1.9f, 0.3f, false)) put(tag, "palisade", px, pz, s[4]);
            }
        }
        if (level < 3) return placed.size() - before;
        // a watchtower in a free corner, sandbags either side of the gate
        for (float[] c : new float[][]{{X0 + 1.4f, Y0 + 1.4f}, {X1 - 1.4f, Y0 + 1.4f}, {X0 + 1.4f, Y1 - 1.4f}, {X1 - 1.4f, Y1 - 1.4f}})
            if (open(c[0], c[1], 0f, 2.4f, 2.4f, false)) { put(tag, "tower", c[0], c[1], yawOut); break; }
        float gyaw = door[2] != 0 ? (float) Math.PI / 2 * Math.signum(door[2]) : (door[3] > 0 ? 0f : (float) Math.PI);
        float ax = (float) Math.cos(gyaw), az = -(float) Math.sin(gyaw), ox = (float) Math.sin(gyaw), oz = (float) Math.cos(gyaw);
        for (float sgn : new float[]{-1f, 1f}) {
            float px = gx + ax * sgn * 2.6f + ox * 1.4f, pz = gz + az * sgn * 2.6f + oz * 1.4f;
            if (open(px, pz, gyaw, 2.0f, 0.7f, false)) put(tag, "sandbags", px, pz, gyaw);
        }
        return placed.size() - before;
    }

    /** Everything placed, for Blender: one line per piece "tag piece x z yaw". */
    static String dump() {
        StringBuilder b = new StringBuilder();
        for (Piece p : placed) if (!p.name().isEmpty()) b.append(p.tag()).append(' ').append(p.name()).append(' ').append(String.format(Locale.ROOT, "%.3f %.3f %.4f", p.x(), p.z(), p.yaw())).append('\n');
        return b.toString();
    }
}

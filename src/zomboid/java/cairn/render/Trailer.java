package cairn.render;

import static org.lwjgl.opengl.GL33.*;

import cairn.view.CameraState;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/** A two-minute film, played out by the engine itself and recorded frame by frame. Run with -Dcairn.trailer=folder. */
final class Trailer {
    static final boolean on = System.getProperty("cairn.trailer") != null;
    static final int FPS = 30, SAMPLES = 44100 / FPS, BAR = 96;
    static final float STEP = 1f / FPS, LENGTH = 120f;
    static final int preview = Integer.getInteger("cairn.trailer.preview", 0);
    /** For checking part of the film: -Dcairn.trailer.only=from,to (seconds). */
    private static final float ONLY_FROM, ONLY_TO;
    static {
        String o = System.getProperty("cairn.trailer.only");
        ONLY_FROM = o == null ? 0f : Float.parseFloat(o.split(",")[0]);
        ONLY_TO = o == null ? LENGTH : Float.parseFloat(o.split(",")[1]);
    }

    static float t = ONLY_FROM;
    static long frame;
    static boolean ready, stale = true;
    static CameraState cam;
    static boolean first, walking, sprinting, showMoodles;
    static int top = RiverMap.LEVELS - 1;
    /** What the hero is doing: a clip, and where in it (below zero: it runs by itself, in step with the feet). */
    static Characters.Clip heroClip;
    static float heroT = -1f;
    static final java.util.Map<float[], Characters.Clip> zClip = new java.util.IdentityHashMap<>();
    private static final java.util.Map<String, Characters.Clip> clips = new java.util.HashMap<>();
    private static int shot = -1;
    private static float shotStart, slow = 1f, shake, lastStep = -9f;
    private static Avi avi;
    private static boolean setUp;
    private static boolean a1, a2, a3, a4, a5, a6;
    private static final float LV = 2.44949f;

    // ---- the running order
    private static final float[] AT = {0f, 8f, 16f, 23f, 28f, 32f, 35f, 40f, 44f, 50f, 59f, 66f, 70f, 78f, 86f, 92f, 99f, 108f, 115f};
    private static final int AERIAL = 0, WALK = 1, GARDEN = 2, TURN = 3, SPOT = 4, ZOM = 5, PANIC = 6, SHOOT = 7, ECHO = 8, RUN = 9, KICK = 10, ROOFTOP = 11, STAND = 12, ORBIT = 13, LOW = 14, ESCAPE = 15, CAR = 16, FIRE = 17, TITLE = 18;

    // ---- the places, found on the map rather than guessed
    private static float[][] way;         // the run: wall, turn, far end of the road
    private static float[] segLen;
    private static float L;
    private static float wallX, wallZ, outX, outZ, depth, garX, garZ;
    private static float sHero;           // where the hero got to along the road when he spotted it

    /** Moves the film on one frame. Returns the time step the world should use. */
    static float tick() throws Exception {
        if (!setUp) {
            if (TestArea.menu.isOpen() && !TestArea.inWorld) {
                TestArea.menu.name = "Survivor"; TestArea.menu.preset = 0;
                if (TestArea.map.vanillaLook) { TestArea.map.vanillaLook = false; TestArea.menu.vanilla = false; }
                TestArea.menu.action = "start";
                return 0f;
            }
            if (!TestArea.inWorld) return 0f;
            setUp = true;
            TestArea.rnd.setSeed(7L);
            TestArea.enterWorld(6321.5f, 5402.5f);
            findPlaces();
            if (preview == 0) Sound.playScore(score(), 0.8f);
            Files.createDirectories(out());
            if (preview == 0) avi = new Avi(out().resolve("Cairn_Trailer.avi"), TestArea.W, TestArea.H);
            run(0f);
            return 0f;
        }
        if (stale) { run(0f); return 0f; }       // the world is still being built: the clock waits, so nothing shows
        t += STEP;
        if (t >= ONLY_TO) finish();
        float dt = STEP * slow;
        run(dt);
        return dt;
    }

    private static Path out() { return Path.of(System.getProperty("cairn.trailer")); }

    private static void finish() throws Exception {
        for (int i = 0; i < clipCount.length; i++) if (clipCount[i][0] > 0) System.out.printf("CLIPS shot %d, %d frames: hero in object %d, zombie in object %d, zombie in car %d, zombies overlapping %d, camera in object %d%n", i, clipCount[i][0], clipCount[i][1], clipCount[i][2], clipCount[i][3], clipCount[i][4], clipCount[i][5]);
        if (avi != null) { avi.close(); System.out.println("TRAILER written: " + out().resolve("Cairn_Trailer.avi") + ", " + frame + " frames"); }
        else System.out.println("TRAILER preview done, " + frame + " frames");
        System.exit(0);
    }

    private static Characters.Clip bob(String name, boolean loop) { return load("anims_X/Bob/Bob_" + name + ".x", loop); }
    private static Characters.Clip zed(String name, boolean loop) { return load("anims_X/Zombie/Zombie_" + name + ".x", loop); }
    private static Characters.Clip load(String file, boolean loop) {
        Characters.Clip c = clips.get(file);
        if (c != null) return c;
        try { c = TestArea.people.clip(file, loop); }
        catch (Exception e) { System.out.println("TRAILER no clip " + file); c = TestArea.cIdle; }
        clips.put(file, c);
        return c;
    }

    // ---------------------------------------------------------------- finding somewhere to film
    private static boolean clear(float x0, float z0, float x1, float z1) {
        RiverMap m = TestArea.map;
        float d = (float) Math.hypot(x1 - x0, z1 - z0);
        for (float k = 0f; k <= d; k += 0.5f) {
            float x = x0 + (x1 - x0) * k / Math.max(0.01f, d), z = z0 + (z1 - z0) * k / Math.max(0.01f, d);
            if (m.blockedAt(x, z, 0.35f, 0) || m.inside(x, z, 0)) return false;
        }
        return true;
    }
    private static void findPlaces() {
        RiverMap m = TestArea.map;
        int R = 200, W = 2 * R + 1, ox = 6330 - R, oz = 5407 - R;
        boolean[] seen = new boolean[W * W];
        int[] st = new int[W * W];
        float bestScore = -1f;
        for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
            int c0 = j * W + i;
            if (seen[c0] || !m.room(ox + i, oz + j, 0)) continue;
            int sp = 0, n = 0, x0 = i, x1 = i, y0 = j, y1 = j; boolean two = false;
            st[sp++] = c0; seen[c0] = true;
            while (sp > 0) {
                int c = st[--sp]; n++;
                int a = c % W, b = c / W;
                x0 = Math.min(x0, a); x1 = Math.max(x1, a); y0 = Math.min(y0, b); y1 = Math.max(y1, b);
                if (m.room(ox + a, oz + b, 1)) two = true;
                int[] nb = {a > 0 ? c - 1 : -1, a < W - 1 ? c + 1 : -1, b > 0 ? c - W : -1, b < W - 1 ? c + W : -1};
                for (int q : nb) if (q >= 0 && !seen[q] && m.room(ox + q % W, oz + q / W, 0)) { seen[q] = true; st[sp++] = q; }
            }
            int bw = x1 - x0 + 1, bd = y1 - y0 + 1;
            if (two || n < 45 || n > 170 || n < bw * bd * 0.8f) continue;
            float mx = ox + (x0 + x1 + 1) / 2f, mz = oz + (y0 + y1 + 1) / 2f;
            float[][] sides = {{mx, oz + y1 + 1f, 0f, 1f, bd}, {ox + x1 + 1f, mz, 1f, 0f, bw}, {mx, oz + (float) y0, 0f, -1f, bd}, {ox + (float) x0, mz, -1f, 0f, bw}};
            for (float[] f : sides) {
                float ax = f[0] + f[2] * 0.6f, az = f[1] + f[3] * 0.6f;
                for (float d = 7f; d <= 26f; d += 1f) {
                    float cx = ax + f[2] * d, cz = az + f[3] * d;
                    if (!clear(ax + f[2] * 0.5f, az + f[3] * 0.5f, cx, cz)) break;
                    for (int sgn = -1; sgn <= 1; sgn += 2) {
                        float tx = -f[3] * sgn, tz = f[2] * sgn;
                        float run = 0f;
                        while (run < 90f && clear(cx + tx * run, cz + tz * run, cx + tx * (run + 2f), cz + tz * (run + 2f))) run += 2f;
                        if (run < 54f) continue;
                        // the wall side must have room beside it for the camera, and the score favours a long clean run
                        float score = Math.min(run, 76f) - Math.abs(d - 13f) * 0.6f - (float) Math.hypot(cx - 6330f, cz - 5407f) * 0.02f;
                        if (score > bestScore) {
                            bestScore = score;
                            way = new float[][]{{ax, az}, {cx, cz}, {cx + tx * run, cz + tz * run}};
                            wallX = f[0]; wallZ = f[1]; outX = f[2]; outZ = f[3]; depth = f[4];
                        }
                    }
                }
            }
        }
        if (way == null) throw new IllegalStateException("no building with a run up to it");
        segLen = new float[]{(float) Math.hypot(way[1][0] - way[0][0], way[1][1] - way[0][1]), (float) Math.hypot(way[2][0] - way[1][0], way[2][1] - way[1][1])};
        L = segLen[0] + segLen[1];
        sHero = L - 16f;
        // a patch of open grass for the garden and the fire
        garX = way[1][0]; garZ = way[1][1];
        float[] tryAt = pt(L - 40f);
        boolean got = false;
        for (int r = 4; r < 90 && !got; r++) for (int ka = 0; ka < 8 * r && !got; ka++) {
            double ang = ka * Math.PI * 2 / (8 * r);
            float x = (float) Math.floor(tryAt[0] + Math.cos(ang) * r) + 0.5f, z = (float) Math.floor(tryAt[1] + Math.sin(ang) * r) + 0.5f;
            boolean ok = true;
            for (int a = -4; a <= 7 && ok; a++) for (int b = -4; b <= 4 && ok; b++)
                if (m.blockedAt(x + a, z + b, 0.3f, 0) || m.inside(x + a, z + b, 0) || m.surfaceAt((int) Math.floor(x + a), (int) Math.floor(z + b), 0) != 0) ok = false;
            if (ok) { garX = x; garZ = z; got = true; }
        }
        Land land = TestArea.land;
        List<Land.Crop> kinds = new ArrayList<>(land.crops.values());
        if (got && !kinds.isEmpty()) for (int a = 0; a < 4; a++) for (int b = 0; b < 3; b++) {
            Land.Plot p = new Land.Plot(); p.x = (int) garX + 2 + a; p.z = (int) garZ - 1 + b; p.crop = kinds.get((a + b * 3) % kinds.size());
            p.stage = Math.min(p.crop.harvest(), 2 + (a + b) % 3); p.grown = p.crop.hours() * p.stage / Math.max(1, p.crop.harvest()); p.water = 1f;
            land.plots.add(p);
        }
        System.out.printf("TRAILER way %s, wall (%.1f, %.1f) out (%.0f, %.0f) depth %.0f, road %.0f long, garden %s (%.0f, %.0f)%n", java.util.Arrays.deepToString(way), wallX, wallZ, outX, outZ, depth, L, got, garX, garZ);
    }
    /** A point along the run, 0 at the wall. Past the far end it carries straight on. */
    private static float[] pt(float s) {
        if (s <= segLen[0]) { float k = Math.max(0f, s) / Math.max(0.01f, segLen[0]); return new float[]{way[0][0] + (way[1][0] - way[0][0]) * k, way[0][1] + (way[1][1] - way[0][1]) * k}; }
        float k = (s - segLen[0]) / Math.max(0.01f, segLen[1]);
        return new float[]{way[1][0] + (way[2][0] - way[1][0]) * k, way[1][1] + (way[2][1] - way[1][1]) * k};
    }
    /** The way toward the wall from here, rounded through the corner. */
    private static float[] toWall(float s) {
        float[] a = pt(s), b = pt(s - 2f);
        float dx = b[0] - a[0], dz = b[1] - a[1], l = Math.max(0.001f, (float) Math.hypot(dx, dz));
        return new float[]{dx / l, dz / l};
    }
    private static float[] side(float s) { float[] d = toWall(s); return new float[]{-d[1], d[0]}; }

    // ---------------------------------------------------------------- helpers
    private static float ease(float a) { a = Math.max(0f, Math.min(1f, a)); return a * a * (3f - 2f * a); }
    private static float mix(float a, float b, float k) { return a + (b - a) * k; }
    private static CameraState look(float ex, float ey, float ez, float tx, float ty, float tz, float fov) {
        return new CameraState(false, ex, ey, ez, tx, ty, tz, fov, 0f, 0.08f, 320f);
    }
    private static void hero(float x, float z, float y, float dx, float dz) {
        TestArea.px = x; TestArea.pz = z; TestArea.level = 0; TestArea.playerZ = y / LV;
        float l = (float) Math.hypot(dx, dz);
        if (l > 1e-3f) { TestArea.fx = dx / l; TestArea.fz = dz / l; }
    }
    private static void action(Characters.Clip c, float time) { heroClip = c; heroT = time; }
    private static void footsteps(float every, float dt) {
        if (t - lastStep > every) { lastStep = t; Sound.any("PZ_grassFoot_0", 3, 1, 0.55f); }
    }
    private static float[] zombie(float x, float z, int look) {
        float[] q = new float[18];
        q[0] = x; q[1] = z; q[3] = 100f; q[5] = look; q[6] = TestArea.rnd.nextFloat() * 4f;
        q[10] = 99f; q[11] = 2f; q[14] = 60f; q[15] = TestArea.rnd.nextFloat() * 6f;
        return q;
    }
    private static void hold(float[] q) { q[2] = 0f; q[10] = 99f; q[11] = 2f; q[14] = 60f; q[8] = 0f; q[9] = 0f; }
    private static void face(float[] q, float x, float z) { q[7] = (float) Math.atan2(x - q[0], z - q[1]); hold(q); }
    private static void kill(float[] q, float[] stillThere) {
        TestArea.kills++;
        Sound.at((int) q[5] % 4 >= 2 ? Sound.pick("PZ_Female_zombie_Death_0", 4, 1) : Sound.pick("PZ_MaleDeath_0", 7, 1), q[0], q[1], 0.8f, 40f);
        Sound.play("bathit", 0.5f);
        TestArea.spark(q[0], 1.25f, q[1], 0.55f, 0.04f, 0.03f, 14);
        TestArea.inv.addCorpse(q[0], q[1], q[7], (int) q[5], (int) q[5] % 4 >= 2, 0);
        zClip.remove(q);
        List<float[]> keep = new ArrayList<>();
        for (float[] z : TestArea.zs) if (z != q) keep.add(z);
        TestArea.zs = keep.toArray(new float[0][]);
    }
    /** A shot from the gun in your hand to a point in the world. */
    private static void bang(float tx, float ty, float tz) {
        Inventory.Stack gun = TestArea.inv.equipped;
        if (gun == null) return;
        Guns.fired(GunModels.of(TestArea.people, gun.item), false);
        TestArea.gunFlash = 0.06f; TestArea.gunKick = 1f; TestArea.shotsFired++;
        Sound.play("stormy9mmFire", 0.95f, 0f, 0.97f + TestArea.rnd.nextFloat() * 0.06f);
        float ox = Guns.placed ? Guns.muzzle.x : TestArea.px + TestArea.fx * 0.65f, oy = Guns.placed ? Guns.muzzle.y : TestArea.playerZ * LV + 1.3f, oz = Guns.placed ? Guns.muzzle.z : TestArea.pz + TestArea.fz * 0.65f;
        TestArea.fxFlash.add(new float[]{ox, oy, oz, 0.16f, 0.05f});
        TestArea.fxLines.add(new float[]{ox, oy, oz, tx, ty, tz, 1f, 0.85f, 0.45f, 0.05f, 0.05f});
        shake = Math.max(shake, 0.5f);
    }
    private static Inventory.Stack pistol;
    private static Inventory.Stack gun() {
        Inventory inv = TestArea.inv;
        if (pistol == null) {
            pistol = new Inventory.Stack(inv.items.get("Base.Pistol")); pistol.ammo = 15;
            for (int i = 0; i < 2; i++) { Inventory.Item box = inv.items.get("Base.Bullets9mmBox"); if (box != null) inv.carried.add(new Inventory.Stack(box)); }
        }
        if (!inv.carried.contains(pistol)) inv.carried.add(pistol);
        return pistol;
    }

    // ---- the crowd that comes after the shot: each has a place along the road and a lane across it
    private static float[][] crowd = new float[0][];
    private static float[] crowdS = new float[0], crowdLane = new float[0], crowdV = new float[0];
    private static void makeCrowd(int n, float nearS, float farS) {
        java.util.Random r = new java.util.Random(11L);
        crowd = new float[n][]; crowdS = new float[n]; crowdLane = new float[n]; crowdV = new float[n];
        for (int i = 0; i < n; i++) {
            crowdS[i] = nearS + (farS - nearS) * (i + r.nextFloat()) / n;
            crowdLane[i] = ((i % 7) - 3) * 1.3f + (r.nextFloat() - 0.5f) * 0.3f;
            crowdV[i] = 0.88f + r.nextFloat() * 0.16f;
            float[] p = pt(crowdS[i]), nn = side(crowdS[i]);
            float[] spot = freeNear(p[0] + nn[0] * crowdLane[i], p[1] + nn[1] * crowdLane[i]);
            if (!TestArea.map.sees(p[0], p[1], spot[0], spot[1], 0)) spot = p;
            crowd[i] = zombie(spot[0], spot[1], 1 + r.nextInt(23));
            hold(crowd[i]);
        }
        TestArea.zs = crowd;
    }
    /** Walks toward a spot at up to a speed, going round fences, trees and cars rather than through them. */
    private static void walkRound(float[] q, float x, float z, float speed, float dt) {
        float gx = x - q[0], gz = z - q[1], gap = (float) Math.hypot(gx, gz);
        if (gap < 0.04f || speed <= 0f || dt <= 0f) return;
        float[] way = TestArea.steer(q, gx, gz, 0, true);
        float go = Math.min(gap, speed * dt);
        float nx = q[0] + way[0] * go, nz = q[1] + way[1] * go;
        if (TestArea.map.blockedAt(nx, nz, 0.14f, 0)) return;
        q[0] = nx; q[1] = nz;
        q[7] = (float) Math.atan2(way[0], way[1]);
    }
    /** A spot near another with nothing standing on it. */
    private static float[] freeNear(float x, float z) {
        RiverMap m = TestArea.map;
        for (float r = 0f; r < 9f; r += 0.7f) for (int k = 0; k < 8; k++) {
            double a = k * Math.PI / 4;
            float tx = x + (float) Math.cos(a) * r, tz = z + (float) Math.sin(a) * r;
            if (!m.blockedAt(tx, tz, 0.3f, 0) && !m.inside(tx, tz, 0) && !TestArea.vehicles.inside(tx, tz, 0.3f)) return new float[]{tx, tz};
        }
        return new float[]{x, z};
    }
    /** The crowd runs up the road at a speed; those at the wall press against it. */
    private static void crowdRun(float speed, float dt) {
        for (int i = 0; i < crowd.length; i++) {
            float[] q = crowd[i];
            boolean alive = false;
            for (float[] z : TestArea.zs) if (z == q) alive = true;
            if (!alive) continue;
            float stop = 0.75f + (i / 7) * 0.9f;
            crowdS[i] = Math.max(stop, crowdS[i] - speed * crowdV[i] * dt);
            if (i >= 7) crowdS[i] = Math.max(crowdS[i], crowdS[i - 7] + 0.7f);
            float laneNow = crowdLane[i];
            float[] p = pt(crowdS[i]), nn = side(crowdS[i]);
            float nx = p[0] + nn[0] * laneNow, nz = p[1] + nn[1] * laneNow;
            walkRound(q, nx, nz, speed * 1.3f, dt);
            hold(q);
            if (crowdS[i] <= stop + 0.01f) { zClip.put(q, TestArea.zAttack); q[7] = (float) Math.atan2(wallX - q[0], wallZ - q[1]); }
            else zClip.remove(q);
        }
    }
    private static float[] nearestTo(float x, float z, float min) {
        float[] best = null; float bd = 1e9f;
        for (float[] q : TestArea.zs) { float d = (float) Math.hypot(q[0] - x, q[1] - z); if (d > min && d < bd) { bd = d; best = q; } }
        return best;
    }
    private static float eave() { return TestArea.map.roofAt(wallX - outX * 1.2f, wallZ - outZ * 1.2f, LV + 0.5f); }

    // ---------------------------------------------------------------- the film
    private static int shotAt(float time) { int s = 0; for (int i = 0; i < AT.length; i++) if (time >= AT[i]) s = i; return s; }

    private static void run(float dt) {
        int s = shotAt(t);
        boolean fresh = s != shot;
        if (fresh) { shot = s; shotStart = t; a1 = a2 = a3 = a4 = a5 = a6 = false; zClip.clear(); start(s); }
        float l = t - shotStart;
        float len = (s + 1 < AT.length ? AT[s + 1] : LENGTH) - AT[s];
        float k = l / len;
        TestArea.flashlight = false;
        shake = Math.max(0f, shake - STEP * 2.2f);
        slow = 1f;
        Inventory inv = TestArea.inv;
        Needs needs = TestArea.needs;
        TestArea.hp = 100f;
        walking = false; sprinting = false; first = false; showMoodles = false; top = RiverMap.LEVELS - 1;
        heroClip = TestArea.cIdle; heroT = -1f; Guns.aimDown = 0f;
        clearTheWay();
        TestArea.healthOpen = false; inv.open = false;
        float handheld = 0f;
        switch (s) {
            case AERIAL -> {
                TestArea.hour = 7.5f;
                float[] p = pt(L - 42f), d = toWall(L - 42f), mid = pt(segLen[0]);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                float e = ease(k);
                cam = look(mix(mid[0] - 62f, mid[0] - 26f, e), mix(58f, 20f, e), mix(mid[1] + 44f, mid[1] + 30f, e), mix(mid[0], p[0], e), 2f, mix(mid[1], p[1], e), mix(46f, 40f, e));
            }
            case WALK -> {
                TestArea.hour = 8.5f;
                float sNow = L - 42f + l * 2.1f;
                float[] p = pt(sNow), d = toWall(sNow), n = side(sNow);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                heroClip = TestArea.cWalk; walking = true;
                footsteps(0.55f, dt);
                cam = look(p[0] + n[0] * 4.6f - d[0] * mix(3f, -1f, k), 1.15f, p[1] + n[1] * 4.6f - d[1] * mix(3f, -1f, k), p[0], 1.25f, p[1], 40f);
            }
            case GARDEN -> {
                TestArea.hour = 9.5f;
                action(bob("SitGround_Idle", true), -1f);
                hero(garX, garZ, -TestArea.people.poseLift(TestArea.playerLook.meshes.get(0), heroClip, 0f), 1f, 0.4f);
                float e = ease(k);
                cam = look(garX - 5f + e * 2f, mix(5.5f, 1.3f, e), garZ + 5.5f - e * 1.5f, garX + 1.5f, 0.7f, garZ, 44f);
            }
            case TURN -> {
                TestArea.hour = 10f;
                float sNow = L - 26.4f + l * 2f;
                float[] p = pt(sNow), d = toWall(sNow), n = side(sNow), ahead = pt(sNow + 12f);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                heroClip = TestArea.cWalk; walking = true;
                footsteps(0.55f, dt);
                cam = look(p[0] + d[0] * 2.6f + n[0] * 0.75f, 1.72f, p[1] + d[1] * 2.6f + n[1] * 0.75f, ahead[0], 1.1f, ahead[1], 44f);
                eater(false);
            }
            case SPOT -> {
                TestArea.hour = 10f;
                float[] p = pt(sHero), d = toWall(sHero), n = side(sHero);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                if (l < 0.25f) { heroClip = TestArea.cWalk; walking = true; }
                else if (l < 1.5f) action(bob("HitReact_01", false), l - 0.25f);
                else action(bob("Idle_HeavyBreathing", true), -1f);
                if (l > 0.3f && !a1) { a1 = true; shake = 1f; Sound.play("PZ_Swallowing", 0.8f); }
                handheld = 0.12f;
                needs.panic = 0.3f + k * 0.7f; showMoodles = true;
                float fov = mix(42f, 31f, ease(l / 3f));
                cam = look(p[0] - d[0] * 1.5f + n[0] * 0.3f, 1.5f, p[1] - d[1] * 1.5f + n[1] * 0.3f, p[0], 1.5f, p[1], fov);
                eater(false);
            }
            case ZOM -> {
                TestArea.hour = 10f;
                float[] h = pt(sHero), d = toWall(sHero);
                hero(h[0], h[1], 0f, -d[0], -d[1]);
                float[] z = eater(l > 0.9f);
                float[] n = side(L - 2f);
                if (l > 1.0f && !a1) { a1 = true; Sound.play("PZ_MaleZombie_03", 1f); shake = 0.5f; }
                cam = look(z[0] + n[0] * 2.3f + d[0] * 1.4f, mix(0.8f, 1.05f, k), z[1] + n[1] * 2.3f + d[1] * 1.4f, z[0], 0.95f, z[1], mix(44f, 34f, k));
            }
            case PANIC -> {
                TestArea.hour = 10f;
                float sNow = sHero - l * 1.15f, sZ = L - 2f - (l < 1.2f ? l * 1.4f : 1.7f + (l - 1.2f) * 3.3f);
                float[] p = pt(sNow), d = toWall(sNow), n = side(sNow), zp = pt(sZ);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                if (l > 1.6f && !a1) { a1 = true; inv.equipped = gun(); Sound.play("stormy9mmCock", 0.8f); }
                action(bob("WalkBwdAim1Hand", true), -1f); walking = true;
                footsteps(0.42f, dt);
                needs.panic = 1f; showMoodles = true; handheld = 0.22f;
                float[] q = TestArea.zs.length > 0 ? TestArea.zs[0] : null;
                if (q != null) { q[7] = (float) Math.atan2(p[0] - zp[0], p[1] - zp[1]); q[0] = zp[0]; q[1] = zp[1]; hold(q); }
                if (l > 0.4f && !a2) { a2 = true; Sound.play("PZ_MaleZombie_05", 1f); }
                if (l < 2.8f) cam = look(p[0] - d[0] * 2.1f + n[0] * 0.9f, 1.3f, p[1] - d[1] * 2.1f + n[1] * 0.9f, p[0], 1.35f, p[1], 38f);
                else cam = look(p[0] + d[0] * 2f - n[0] * 0.9f, 1.55f, p[1] + d[1] * 2f - n[1] * 0.9f, zp[0], 1.2f, zp[1], 42f);
            }
            case SHOOT -> {
                TestArea.hour = 10f;
                float sNow = sHero - 5.75f;
                float[] p = pt(sNow), d = toWall(sNow), n = side(sNow);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                inv.equipped = gun();
                heroClip = TestArea.cAimHand;
                slow = l < 0.5f ? 1f : l < 1.9f ? 0.6f : l < 3.2f ? 0.28f : 0.8f;
                handheld = 0.08f;
                needs.panic = 1f; showMoodles = true;
                float[] q = TestArea.zs.length > 0 ? TestArea.zs[0] : null;
                if (q != null) {
                    if (!a3) { float gap = (float) Math.hypot(q[0] - p[0], q[1] - p[1]); if (gap > 2.6f) { q[0] += (p[0] - q[0]) / gap * 3.6f * dt; q[1] += (p[1] - q[1]) / gap * 3.6f * dt; } }
                    face(q, p[0], p[1]);
                    if (l > 0.75f && !a1) { a1 = true; bang(q[0] + n[0] * 1.1f, 1.5f, q[1] + n[1] * 1.1f); TestArea.spark(q[0] + n[0] * 1.1f - d[0] * 6f, 0.05f, q[1] + n[1] * 1.1f - d[1] * 6f, 0.8f, 0.75f, 0.6f, 5); }
                    if (l > 2f && !a2) { a2 = true; a3 = true; bang(q[0], 1.4f, q[1]); kill(q, null); }
                    if (TestArea.zs.length > 0) { float[] q2 = TestArea.zs[0]; }
                    cam = look(p[0] + d[0] * 1.5f + n[0] * 0.62f, 1.66f, p[1] + d[1] * 1.5f + n[1] * 0.62f, a3 ? p[0] - d[0] * 3f : q[0], 1.15f, a3 ? p[1] - d[1] * 3f : q[1], 44f);
                } else cam = look(p[0] + d[0] * 1.5f + n[0] * 0.62f, 1.66f, p[1] + d[1] * 1.5f + n[1] * 0.62f, p[0] - d[0] * 3f, 1.1f, p[1] - d[1] * 3f, 44f);
            }
            case ECHO -> {
                TestArea.hour = 10.5f;
                float sNow = sHero - 5.75f;
                float[] p = pt(sNow), d = toWall(sNow), n = side(sNow);
                hero(p[0], p[1], 0f, -d[0], -d[1]);
                inv.equipped = gun();
                action(bob("Idle_HeavyBreathing_Hgun", true), -1f);
                float e = ease(l / 5.6f);
                cam = look(p[0] + n[0] * mix(3f, 22f, e) - d[0] * mix(0f, 2f, e), mix(1.4f, 30f, e), p[1] + n[1] * mix(3f, 22f, e) - d[1] * mix(0f, 2f, e), p[0] - d[0] * mix(0f, 9f, e), 1.2f, p[1] - d[1] * mix(0f, 9f, e), mix(38f, 52f, e));
                if (l > 0.2f && !a1) { a1 = true; Sound.play("stormy9mmFire", 0.14f, 0f, 0.8f); }
                if (l > 1.1f && !a2) { a2 = true; Sound.play("stormy9mmFire", 0.06f, 0f, 0.7f); }
                if (l > 2.6f && !a3) { a3 = true; Sound.play("PZ_MaleZombie_0" + (1 + TestArea.rnd.nextInt(8)), 0.8f); }
                if (l > 3.6f && !a4) { a4 = true; Sound.play("distscream1", 0.7f); }
                crowdRun(l < 2.4f ? 0f : l < 3.6f ? 1.6f : 4.2f, dt);
            }
            case RUN -> {
                TestArea.hour = 11f;
                inv.equipped = null;
                float s0 = sHero - 5.75f, sNow = mix(s0, 6f, k);
                float[] p = pt(sNow), d = toWall(sNow), n = side(sNow);
                hero(p[0], p[1], 0f, d[0], d[1]);
                heroClip = TestArea.cRun; walking = true; sprinting = true;
                footsteps(0.3f, dt);
                needs.panic = 1f;
                crowdRun((s0 - 6f) / len * 0.93f, dt);
                handheld = 0.1f;
                if (l < 3.5f) cam = look(p[0] + n[0] * 3.4f + d[0] * 0.8f, 0.8f, p[1] + n[1] * 3.4f + d[1] * 0.8f, p[0], 1.1f, p[1], 46f);
                else if (l < 6.2f) cam = look(p[0] + d[0] * 6f - n[0] * 1.6f, 2f, p[1] + d[1] * 6f - n[1] * 1.6f, p[0], 1.25f, p[1], 30f);
                else cam = look(p[0] - d[0] * 7f + n[0] * 3f, 7f, p[1] - d[1] * 7f + n[1] * 3f, p[0] + d[0] * 2f, 0.9f, p[1] + d[1] * 2f, 50f);
            }
            case KICK -> {
                TestArea.hour = 11.5f;
                inv.equipped = null;
                float wx = -outZ, wz = outX;       // along the wall
                float gap, y;
                if (l < 0.7f) {
                    float sNow = mix(6f, 0f, l / 0.7f);
                    float[] p = pt(sNow), d = toWall(sNow);
                    hero(p[0], p[1], 0f, d[0], d[1]);
                    heroClip = TestArea.cRun; walking = true; sprinting = true;
                } else {
                    float eaveY = eave();
                    if (l < 1.25f) { gap = mix(0.6f, 0.34f, (l - 0.7f) / 0.55f); y = mix(0f, 0.95f, ease((l - 0.7f) / 0.55f)); action(bob("ClimbFence_Start", false), (l - 0.7f) * 1.4f); }
                    else if (l < 2.05f) { gap = 0.34f; y = mix(0.95f, eaveY - 1.55f, ease((l - 1.25f) / 0.8f)); action(bob("FallIdle02", true), -1f); }
                    else if (l < 4.3f) { float e = ease((l - 2.05f) / 2.25f); gap = mix(0.34f, -1.2f, e); y = mix(eaveY - 1.55f, eaveY, Math.min(1f, e * 1.4f)); action(bob("ClimbFence_Success", false), (l - 2.05f) * 0.8f); }
                    else { gap = -1.2f; y = eaveY; action(bob("Idle_HeavyBreathing", true), -1f); }
                    hero(wallX + outX * gap, wallZ + outZ * gap, y, -outX, -outZ);
                    if (l > 0.95f && !a1) { a1 = true; shake = 1.2f; Sound.play("PZ_WoodFoot_01", 1f); Sound.play("breakdoor", 0.25f, 0f, 1.6f); }
                    if (l > 2.05f && !a2) { a2 = true; Sound.play("PZ_WoodFoot_02", 0.9f); shake = 0.6f; }
                    if (l > 4.2f && !a3) { a3 = true; Sound.play("PZ_WoodFoot_03", 0.9f); }
                }
                slow = l > 0.55f && l < 2.2f ? 0.42f : 1f;
                crowdRun(5.2f, dt);
                float ly = TestArea.playerZ * LV + 1f;
                float cy = mix(1.1f, 3.2f, ease((l - 1f) / 3f));
                cam = look(wallX + wx * 5.6f + outX * 2.7f, cy, wallZ + wz * 5.6f + outZ * 2.7f, TestArea.px, ly, TestArea.pz, 46f);
            }
            case ROOFTOP -> {
                TestArea.hour = 12f;
                inv.equipped = null;
                float ey = eave();
                hero(wallX - outX * 1.2f, wallZ - outZ * 1.2f, ey, outX, outZ);
                action(bob("Idle_HeavyBreathing", true), -1f);
                crowdRun(3f, dt);
                float wx = -outZ, wz = outX, e = ease(k);
                cam = look(wallX + outX * mix(10f, 6f, e) + wx * mix(3f, 6f, e), mix(0.8f, 8f, e), wallZ + outZ * mix(10f, 6f, e) + wz * mix(3f, 6f, e), TestArea.px, ey + 1.1f, TestArea.pz, mix(50f, 42f, e));
                needs.panic = 0.7f; showMoodles = true;
            }
            case STAND -> {
                TestArea.hour = 13f;
                inv.equipped = gun();
                float ey = eave();
                float hx = wallX - outX * 1.2f, hz = wallZ - outZ * 1.2f;
                float[] targetZ = runners.length > 0 && aliveAt(runners, runnerIdx) ? runners[runnerIdx] : nearestTo(hx, hz, 2f);
                hero(hx, hz, ey, targetZ == null ? outX : targetZ[0] - hx, targetZ == null ? outZ : targetZ[1] - hz);
                heroClip = TestArea.cAimHand;
                aimAt(targetZ, ey);
                crowdRun(3f, dt);
                for (int i = 0; i < runners.length; i++) if (aliveAt(runners, i)) {
                    float[] q = runners[i];
                    walkRound(q, wallX + outX, wallZ + outZ, 4.2f, dt);
                    hold(q);
                }
                float[] times = {1.9f, 3.7f, 5.3f};
                slow = 1f;
                for (float tm : times) if (l > tm - 0.25f && l < tm + 0.75f) slow = 0.35f;
                for (int i = 0; i < times.length; i++) {
                    boolean done = i == 0 ? a1 : i == 1 ? a2 : a3;
                    if (l > times[i] && !done) {
                        if (i == 0) a1 = true; else if (i == 1) a2 = true; else a3 = true;
                        if (targetZ != null) { bang(targetZ[0], 1.3f, targetZ[1]); kill(targetZ, null); }
                        runnerIdx++;
                    }
                }
                if (l > 6.3f && !a4) { a4 = true; if (inv.equipped != null) { inv.equipped.ammo = 2; TestArea.reload(); } }
                float aimX = targetZ == null ? hx + outX * 8f : targetZ[0], aimZ = targetZ == null ? hz + outZ * 8f : targetZ[1];
                float wx = -outZ, wz = outX;
                cam = look(hx - outX * 2.6f + wx * 1.25f, ey + 2.5f, hz - outZ * 2.6f + wz * 1.25f, mix(aimX, hx + outX * 3f, 0.6f), ey * 0.42f, mix(aimZ, hz + outZ * 3f, 0.6f), 54f);
            }
            case ORBIT -> {
                TestArea.hour = 15f;
                inv.equipped = gun();
                float ey = eave();
                float hx = wallX - outX * 1.2f, hz = wallZ - outZ * 1.2f;
                float[] q = nearestTo(hx, hz, 3f);
                hero(hx, hz, ey, q == null ? outX : q[0] - hx, q == null ? outZ : q[1] - hz);
                heroClip = TestArea.cAimHand;
                aimAt(q, ey);
                slow = 0.16f;
                crowdRun(3.4f, dt);
                float[] times = {1.1f, 3.5f, 5.9f};
                for (int i = 0; i < times.length; i++) {
                    boolean done = i == 0 ? a1 : i == 1 ? a2 : a3;
                    if (l > times[i] && !done) {
                        if (i == 0) a1 = true; else if (i == 1) a2 = true; else a3 = true;
                        if (q != null) { bang(q[0], 1.3f, q[1]); kill(q, null); }
                    }
                }
                float a0 = (float) Math.atan2(outX, outZ), a = a0 + 0.9f + l * 0.72f, r = mix(5.8f, 4.2f, k);
                float ox = hx + (float) Math.sin(a) * r, oz = hz + (float) Math.cos(a) * r;
                float floor = Math.max(TestArea.map.roofAt(ox, oz, 0f), Math.max(TestArea.map.roofAt((ox + hx) / 2f, (oz + hz) / 2f, 0f), ey)) + 1.25f;
                cam = look(ox, floor + 0.5f + 0.5f * (float) Math.sin(l * 0.8f), oz, hx, ey + 1.05f, hz, 46f);
            }
            case LOW -> {
                TestArea.hour = 17f + k * 1.3f;
                inv.equipped = gun();
                float ey = eave();
                float hx = wallX - outX * 1.2f, hz = wallZ - outZ * 1.2f;
                hero(hx, hz, ey, outX, outZ);
                heroClip = TestArea.cAimHand;
                Guns.aimDown = 0.5f;
                crowdRun(3.2f, dt);
                float sCam = mix(segLen[0] * 0.95f, 7f, ease(k));
                float[] p = pt(sCam), n = side(sCam);
                cam = look(p[0] + n[0] * 0.9f, 0.62f, p[1] + n[1] * 0.9f, hx, ey * 0.8f, hz, 58f);
                if (l > 0.3f && !a1) { a1 = true; Sound.play("PZ_MaleZombie_07", 0.9f); }
                if (l > 2.6f && !a2) { a2 = true; bang(wallX + outX * 3f, 1f, wallZ + outZ * 3f); }
                if (l > 4.4f && !a3) { a3 = true; Sound.play("stormy9mmClick", 1f); }
            }
            case ESCAPE -> {
                TestArea.hour = 18.4f;
                inv.equipped = null;
                float run = Math.min(1f, l / 2.8f);
                float along = -1.2f - (depth + 0.2f) * run;
                float x = wallX + outX * along, z = wallZ + outZ * along;
                float wx = -outZ, wz = outX;
                if (l < 2.8f) {
                    float y = TestArea.map.roofAt(x, z, eave());
                    hero(x, z, y, -outX, -outZ);
                    heroClip = TestArea.cRun; walking = true; sprinting = true;
                    footsteps(0.3f, dt);
                    backTop = y;
                    cam = look(x + wx * 8f - outX * 1f, y + 2.2f, z + wz * 8f - outZ * 1f, x, y + 1f, z, 44f);
                } else {
                    float f = Math.min(1f, (l - 2.8f) / 0.8f);
                    float gx = -1.2f - depth - 0.2f - f * 2.2f;
                    x = wallX + outX * gx; z = wallZ + outZ * gx;
                    float y = Math.max(0f, backTop * (1f - f * f));
                    hero(x, z, y, -outX, -outZ);
                    if (f < 1f) action(bob("FallIdle02", true), -1f);
                    else if (l < 5.1f) action(bob("FallLanding_Heavy", false), l - 3.6f);
                    else { heroClip = TestArea.cRun; walking = true; sprinting = true; float go = (l - 5.1f) * 3f; x -= outX * go; z -= outZ * go; hero(x, z, 0f, -outX, -outZ); }
                    if (f >= 1f && !a1) { a1 = true; shake = 1.5f; Sound.play("PZ_WoodFoot_01", 1f); }
                    float base = -1.2f - depth - 3.4f;
                    cam = look(wallX + outX * (base - 7f) + wx * 1.6f, 2.1f, wallZ + outZ * (base - 7f) + wz * 1.6f, x, Math.max(1f, y + 0.9f), z, 44f);
                }
            }
            case CAR -> {
                TestArea.hour = 18.9f;
                Vehicles v = TestArea.vehicles;
                float sNow = segLen[0] + 4f + (L - segLen[0] - 4f) * (l / len);
                float[] p = carAt(sNow), d = toWall(sNow), n = side(sNow), pn = carAt(sNow + 1.5f);
                if (filmCar != null) {
                    filmCar.x = p[0]; filmCar.z = p[1]; filmCar.yaw = (float) Math.atan2(pn[0] - p[0], pn[1] - p[1]); filmCar.speed = 9f; filmCar.spin += dt * 20f;
                    v.placeDriver();
                }
                TestArea.px = p[0]; TestArea.pz = p[1]; TestArea.playerZ = 0f;
                for (float[] q : TestArea.zs.clone()) {
                    if (TestArea.map.blockedAt(q[0], q[1], 0.05f, 0)) {        // never left standing inside something
                        System.out.printf("TRAILER zombie inside something at (%.1f, %.1f): removed%n", q[0], q[1]);
                        List<float[]> keep = new ArrayList<>();
                        for (float[] z : TestArea.zs) if (z != q) keep.add(z);
                        TestArea.zs = keep.toArray(new float[0][]);
                        continue;
                    }
                    float gap = (float) Math.hypot(q[0] - p[0], q[1] - p[1]);
                    if (gap < 1.9f) { kill(q, null); Sound.any("VehicleCrash", 2, 1, 0.75f); shake = 1.3f; TestArea.spark(p[0], 1f, p[1], 0.55f, 0.04f, 0.03f, 18); continue; }
                    q[7] = (float) Math.atan2(p[0] - q[0], p[1] - q[1]);
                    if (gap > 2f && gap < 30f) { walkRound(q, p[0], p[1], 3.4f, dt); q[7] = (float) Math.atan2(p[0] - q[0], p[1] - q[1]); }
                    hold(q);
                }
                if (l < 4f) { float[] c = pt(segLen[0] + 1f + (L - segLen[0] - 1f) * (4f / len) + 8f); float[] cn = side(sNow); cam = look(c[0] + cn[0] * 3f, 0.6f, c[1] + cn[1] * 3f, p[0], 1f, p[1], 36f); }
                else cam = look(p[0] + d[0] * 6.5f + n[0] * 0.8f, 2.3f, p[1] + d[1] * 6.5f + n[1] * 0.8f, p[0] - d[0] * 4f, 1f, p[1] - d[1] * 4f, 52f);
            }
            case FIRE -> {
                TestArea.hour = 21.5f;
                action(bob("SitGround_Idle", true), -1f);
                hero(garX, garZ, -TestArea.people.poseLift(TestArea.playerLook.meshes.get(0), heroClip, 0f), 1f, 0.5f);
                float a = (float) Math.atan2(1f, 0.5f) + 0.75f + k * 0.45f;
                cam = look(garX + (float) Math.sin(a) * 3.6f, 1.05f, garZ + (float) Math.cos(a) * 3.6f, garX + 0.45f, 0.72f, garZ + 0.25f, 42f);
                needs.reset();
            }
            default -> {
                TestArea.zs = new float[0][18];
                cam = look(0f, 500f, 0f, 1f, 500f, 1f, 50f);
            }
        }
        if (cam != null && cam.eyeY() < 3.2f && TestArea.playerZ < 0.05f && cam.targetY() < 2.2f && !TestArea.map.inside(cam.targetX(), cam.targetZ(), 0)) {
            float ex = cam.eyeX(), ez = cam.eyeZ(), tx = cam.targetX(), tz = cam.targetZ(), dd = (float) Math.hypot(ex - tx, ez - tz);
            for (float g = Math.min(1.2f, dd); g < dd; g += 0.25f) {
                float x = tx + (ex - tx) * g / dd, z = tz + (ez - tz) * g / dd;
                if (TestArea.map.blockedAt(x, z, 0.5f, 0)) { cam = look(tx + (ex - tx) * (g - 0.3f) / dd, cam.eyeY(), tz + (ez - tz) * (g - 0.3f) / dd, cam.targetX(), cam.targetY(), cam.targetZ(), cam.fovYDeg()); break; }
            }
        }
        if (cam != null && cam.eyeY() < 3.4f) {
            // never inside anything: slide along the line to what it's looking at until it's clear
            RiverMap mp = TestArea.map;
            float ex = cam.eyeX(), ez = cam.eyeZ(), tx = cam.targetX(), tz = cam.targetZ();
            for (int i = 0; i < 40 && (mp.blockedAt(ex, ez, 0.2f, 0) || mp.inside(ex, ez, 0) || TestArea.vehicles.inside(ex, ez, 0.2f)); i++) { ex += (tx - ex) * 0.04f; ez += (tz - ez) * 0.04f; }
            float ey = mp.blockedAt(ex, ez, 0.2f, 0) || mp.inside(ex, ez, 0) ? 5.5f : cam.eyeY();
            if (ex != cam.eyeX() || ez != cam.eyeZ() || ey != cam.eyeY()) cam = look(ex, ey, ez, tx, cam.targetY(), tz, cam.fovYDeg());
        }
        if (s != FIRE && s != TITLE) countClips(s);
        if (cam != null && (shake > 0f || handheld > 0f)) {
            float amt = shake * 0.06f + handheld * 0.09f;
            float n1 = (float) (Math.sin(t * 13.1) + Math.sin(t * 7.3)) * amt, n2 = (float) (Math.sin(t * 11.7 + 2) + Math.sin(t * 5.9)) * amt;
            cam = look(cam.eyeX(), cam.eyeY() + n2 * 0.6f, cam.eyeZ(), cam.targetX() + n1, cam.targetY() + n2, cam.targetZ() - n1 * 0.6f, cam.fovYDeg());
        }
    }
    private static float backTop;
    private static float[] carLine = new float[0];
    /** Is the whole car clear, nose to tail, at this place on the road? */
    private static boolean carFits(float s, float off) {
        float[] n = side(s), d = toWall(s), p = pt(s);
        float x = p[0] + n[0] * off, z = p[1] + n[1] * off;
        for (float a = -2.4f; a <= 2.4f; a += 0.8f) if (TestArea.map.blockedAt(x + d[0] * a, z + d[1] * a, 1.15f, 0)) return false;
        return true;
    }
    /** Picks a line down the road the car's whole width can take, turning gently onto it. */
    private static void planCarLine() {
        int n = (int) (L + 12f);
        carLine = new float[n];
        float prev = 0f; int stuck = 0;
        for (int i = 0; i < n; i++) {
            float best = Float.NaN;
            for (float off = 0f; off <= 7f && Float.isNaN(best); off += 0.25f) {
                if (carFits(i, prev + off)) best = prev + off;
                else if (carFits(i, prev - off)) best = prev - off;
            }
            if (Float.isNaN(best)) { stuck++; best = prev; }
            carLine[i] = best; prev = best;
        }
        // look ahead: start easing over before it's needed
        for (int pass = 0; pass < 6; pass++) {
            float[] soft = carLine.clone();
            for (int i = 2; i < n - 2; i++) {
                float v = (carLine[i - 2] + carLine[i - 1] + carLine[i] + carLine[i + 1] + carLine[i + 2]) / 5f;
                if (carFits(i, v)) soft[i] = v;
            }
            carLine = soft;
        }
        System.out.println("TRAILER car line: " + stuck + " tight spots out of " + n);
    }
    private static float[] carAt(float s) {
        if (carLine.length == 0) return pt(s);
        int i = Math.max(0, Math.min(carLine.length - 2, (int) s));
        float off = carLine[i] + (carLine[i + 1] - carLine[i]) * (s - i);
        float[] p = pt(s), n = side(s);
        return new float[]{p[0] + n[0] * off, p[1] + n[1] * off};
    }
    private static final int[][] clipCount = new int[AT.length][6];
    /** Counts anything inside anything, shot by shot, so a clip can't hide in a long film. */
    private static void countClips(int s) {
        RiverMap m = TestArea.map;
        int[] c = clipCount[s];
        c[0]++;
        if (TestArea.playerZ < 0.05f && TestArea.vehicles.driving == null && m.blockedAt(TestArea.px, TestArea.pz, 0.05f, 0)) c[1]++;
        if (TestArea.vehicles.driving != null && m.blockedAt(TestArea.vehicles.driving.x, TestArea.vehicles.driving.z, 0.85f, 0)) c[1]++;
        for (float[] q : TestArea.zs) if (m.blockedAt(q[0], q[1], 0.05f, 0)) { c[2]++; if (s == CAR && c[2] % 40 == 1) System.out.printf("CLIPZ t %.1f at (%.2f, %.2f) walkable near %s%n", t, q[0], q[1], java.util.Arrays.toString(q)); }
        for (float[] q : TestArea.zs) if (TestArea.vehicles.inside(q[0], q[1], 0f) && (TestArea.vehicles.driving == null || !TestArea.vehicles.inside(TestArea.px, TestArea.pz, 0f))) c[3]++;
        float[][] all = TestArea.zs;
        for (int i = 0; i < all.length; i++) for (int j = i + 1; j < all.length; j++) if (Math.abs(all[i][0] - all[j][0]) < 0.25f && Math.hypot(all[i][0] - all[j][0], all[i][1] - all[j][1]) < 0.25f) c[4]++;
        if (cam != null && cam.eyeY() < 3.4f && (m.blockedAt(cam.eyeX(), cam.eyeZ(), 0.05f, 0) || m.inside(cam.eyeX(), cam.eyeZ(), 0))) c[5]++;
    }
    /** Parked cars never sit on the run or the road the car takes: the map's cars are placed as you come near them. */
    private static void clearTheWay() {
        TestArea.vehicles.cars.removeIf(c -> {
            if (c == filmCar) return false;
            for (float sq = 0f; sq < L + 6f; sq += 2f) { float[] p = pt(sq); if (Math.hypot(c.x - p[0], c.z - p[1]) < 6f) return true; }
            return false;
        });
    }
    private static void aimAt(float[] q, float fromY) {
        if (q == null) { Guns.aimDown = 0.4f; return; }
        float d = Math.max(1f, (float) Math.hypot(q[0] - TestArea.px, q[1] - TestArea.pz));
        Guns.aimDown = Math.min(0.85f, (float) Math.atan2(fromY + 1.3f - 1.2f, d));
    }
    private static Vehicles.Car filmCar;
    private static float[][] runners = new float[0][];
    private static int runnerIdx;
    private static boolean aliveAt(float[][] list, int i) {
        if (i < 0 || i >= list.length) return false;
        for (float[] z : TestArea.zs) if (z == list[i]) return true;
        return false;
    }
    /** The first one: knelt over a body in the road, its back to you, until it hears you. */
    private static float[] eater(boolean turning) {
        float[] q = TestArea.zs.length > 0 ? TestArea.zs[0] : null;
        if (q == null) return new float[]{0f, 0f};
        float[] p = pt(L - 2f), d = toWall(L - 2f);
        q[0] = p[0]; q[1] = p[1]; q[7] = (float) Math.atan2(-d[0], -d[1]); hold(q);
        zClip.put(q, turning ? zed("TurnR180_Alerted", false) : zed("IdleEating_OnKnees", true));
        return q;
    }

    private static void start(int s) {
        Inventory inv = TestArea.inv;
        TestArea.zombiesOn = true;
        switch (s) {
            case AERIAL, WALK, GARDEN -> { TestArea.zs = new float[0][18]; inv.equipped = null; TestArea.map.vanillaLook = false; }
            case TURN, SPOT, ZOM, PANIC, SHOOT -> {
                inv.equipped = s == SHOOT ? gun() : null;
                if (TestArea.zs.length != 1) {
                    float sZ = s == SHOOT ? sHero - 5.75f + 9f : L - 2f;
                    float[] p = pt(sZ);
                    TestArea.zs = new float[][]{zombie(p[0], p[1], 5)};
                    hold(TestArea.zs[0]);
                }
                if (s == TURN) { float[] b = pt(L - 2.9f), bn = side(L - 2f); inv.addCorpse(b[0] - bn[0] * 1.3f, b[1] - bn[1] * 1.3f, 1f, 3, false, 0); for (float[] ft : inv.falling.values()) ft[0] = 100f; }
            }
            case ECHO, RUN, KICK, ROOFTOP -> {
                if (crowd.length == 0) {
                    makeCrowd(30, sHero + 6f, L + 26f);
                    if (s >= KICK) for (int i = 0; i < crowdS.length; i++) crowdS[i] = 3f + i * 1.2f;
                }
                TestArea.zs = crowd;
                inv.equipped = s == ECHO ? gun() : null;
            }
            case STAND -> {
                if (crowd.length == 0) { makeCrowd(30, sHero + 6f, L + 26f); for (int i = 0; i < crowdS.length; i++) crowdS[i] = 3f + i * 1.2f; }
                // the ones that got ahead: straight for the wall you went up
                List<float[]> all = new ArrayList<>(java.util.Arrays.asList(crowd));
                float wx = -outZ, wz = outX;
                float[] r1 = freeNear(wallX + outX * 13f + wx * 5f, wallZ + outZ * 13f + wz * 5f), r2 = freeNear(wallX + outX * 16f - wx * 4f, wallZ + outZ * 16f - wz * 4f), r3 = freeNear(wallX + outX * 19f + wx * 1f, wallZ + outZ * 19f + wz * 1f);
                runners = new float[][]{zombie(r1[0], r1[1], 7), zombie(r2[0], r2[1], 10), zombie(r3[0], r3[1], 14)};
                runnerIdx = 0;
                for (float[] q : runners) { hold(q); all.add(q); }
                TestArea.zs = all.toArray(new float[0][]);
            }
            case ORBIT, LOW -> {
                if (TestArea.zs.length < 8) { if (crowd.length == 0) makeCrowd(30, 6f, 44f); TestArea.zs = crowd; }
            }
            case ESCAPE -> { }
            case CAR -> {
                Vehicles v = TestArea.vehicles;
                List<float[]> zs = new ArrayList<>();
                java.util.Random r = new java.util.Random(5L);
                for (int i = 0; i < 12; i++) {
                    float sq = segLen[0] + 10f + (segLen[1] - 12f) * i / 12f;
                    float[] p = pt(sq), n = side(sq);
                    float[] spot = freeNear(p[0] + n[0] * (r.nextFloat() - 0.5f) * 3.2f, p[1] + n[1] * (r.nextFloat() - 0.5f) * 3.2f);
                    if (!TestArea.map.sees(p[0], p[1], spot[0], spot[1], 0)) spot = p;
                    if (TestArea.map.blockedAt(spot[0], spot[1], 0.2f, 0)) continue;
                    float[] q = zombie(spot[0], spot[1], 1 + r.nextInt(23));
                    hold(q); zs.add(q);
                }
                TestArea.zs = zs.toArray(new float[0][]);
                if (filmCar == null && !v.usable.isEmpty()) {
                    filmCar = new Vehicles.Car();
                    filmCar.kind = v.usable.get(0); filmCar.id = "film"; filmCar.fuel = 1f; filmCar.engine = true; filmCar.paint = 2;
                    v.cars.add(filmCar);
                }
                inv.equipped = null;
                if (filmCar != null) { v.driving = filmCar; planCarLine(); }
                Sound.play("VehicleCrash1", 0.2f, 0f, 1.4f);
            }
            case FIRE -> {
                TestArea.zs = new float[0][18];
                TestArea.vehicles.driving = null;
                if (filmCar != null) { TestArea.vehicles.cars.remove(filmCar); }
                Land.Fire f = new Land.Fire(); f.x = garX + 0.9f; f.z = garZ + 0.5f; f.fuel = 500f; f.level = 0;
                TestArea.land.fires.clear(); TestArea.land.fires.add(f);
                TestArea.builtLit = -1f;
            }
            default -> { TestArea.land.fires.clear(); }
        }
    }

    // ---------------------------------------------------------------- the picture on top: bars, words, fades
    private static final Object[][] WORDS = {
        {1.6f, 6.4f, "Riverside, Kentucky", 44},
        {9.2f, 14.6f, "Forty-three days since anyone answered.", 40},
        {17.2f, 22.2f, "You learned to live quietly.", 40},
        {45.6f, 49.6f, "That was loud.", 46},
        {109.4f, 113.8f, "Day 44", 46},
    };

    static void overlay() {
        GameMenu menu = TestArea.menu;
        int W = TestArea.W, H = TestArea.H;
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, W, H);
        TestArea.begin2D();
        if (shot != TITLE) {
            TestArea.quad(0, 0, W, BAR, 0f, 0f, 0f, 1f);
            TestArea.quad(0, H - BAR, W, H, 0f, 0f, 0f, 1f);
        }
        for (Object[] w : WORDS) {
            float a0 = (Float) w[0], a1 = (Float) w[1];
            if (t < a0 || t > a1) continue;
            String s = (String) w[2];
            int size = (Integer) w[3];
            float a = Math.min(1f, Math.min((t - a0) / 0.5f, (a1 - t) / 0.5f));
            menu.textAlpha = a;
            float x = (W - menu.textWidth(s, size, false)) / 2f, y = H - BAR - size * 2.2f;
            menu.text(s, x + 2, y + 2, size, false, 0f, 0f, 0f);
            menu.text(s, x, y, size, false, 0.96f, 0.93f, 0.86f);
            menu.textAlpha = 1f;
        }
        float fade = 0f;
        fade = Math.max(fade, 1f - t / 1.8f);
        fade = Math.max(fade, band(15.6f, 16f, 16.4f));
        fade = Math.max(fade, band(22.6f, 23f, 23.4f));
        fade = Math.max(fade, band(98.5f, 99f, 99.4f));
        fade = Math.max(fade, band(107.1f, 108f, 108.8f));
        if (t > 114.3f && t < 115f) fade = Math.max(fade, (t - 114.3f) / 0.6f);
        if (t >= 115f && t < 115.1f) fade = 1f;
        if (t > 118.9f) fade = Math.max(fade, (t - 118.9f) / 1f);
        if (fade > 0.001f) TestArea.quad(0, 0, W, H, 0f, 0f, 0f, Math.min(1f, fade));
        if (shot == TITLE) {
            TestArea.quad(0, 0, W, H, 0f, 0f, 0f, 1f);
            float l = t - AT[TITLE];
            float a = Math.min(1f, l / 0.25f) * Math.min(1f, (LENGTH - t) / 0.9f);
            menu.textAlpha = Math.max(0f, a);
            String title = "CAIRN";
            int sz = 150;
            menu.text(title, (W - menu.textWidth(title, sz, true)) / 2f, H / 2f - 130f, sz, true, 0.96f, 0.93f, 0.86f);
            float b = Math.max(0f, Math.min(1f, (l - 0.9f) / 0.5f)) * Math.min(1f, (LENGTH - t) / 0.9f);
            menu.textAlpha = Math.max(0f, b);
            String line = "Nobody's coming.";
            menu.text(line, (W - menu.textWidth(line, 34, false)) / 2f, H / 2f + 50f, 34, false, 0.75f, 0.72f, 0.66f);
            menu.textAlpha = 1f;
        }
        TestArea.end2D();
    }

    private static float band(float a, float mid, float b) {
        if (t < a || t > b) return 0f;
        return t < mid ? (t - a) / Math.max(0.001f, mid - a) : (b - t) / Math.max(0.001f, b - mid);
    }

    /** Records what's on screen, with the sound that goes with it. */
    static void endFrame() throws Exception {
        if (!setUp || stale) return;
        ready = true;
        frame++;
        if (preview > 0) {
            if (frame % preview == 1) ImageIO.write(grab(), "jpg", out().resolve(String.format("t%05.1f.jpg", t)).toFile());
            Sound.renderFrame(SAMPLES);
            return;
        }
        avi.frame(jpeg(grab()), Sound.renderFrame(SAMPLES));
    }

    private static ByteBuffer pixels;
    private static BufferedImage image;
    private static BufferedImage grab() {
        int W = TestArea.W, H = TestArea.H;
        if (pixels == null) { pixels = ByteBuffer.allocateDirect(W * H * 4); image = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB); }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glReadBuffer(GL_BACK);
        glPixelStorei(GL_PACK_ALIGNMENT, 1);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        int[] data = ((java.awt.image.DataBufferInt) image.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int i = (x + (H - 1 - y) * W) * 4;
            data[y * W + x] = (pixels.get(i) & 255) << 16 | (pixels.get(i + 1) & 255) << 8 | (pixels.get(i + 2) & 255);
        }
        return image;
    }

    private static byte[] jpeg(BufferedImage im) throws Exception {
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam p = w.getDefaultWriteParam();
        p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        p.setCompressionQuality(0.9f);
        ByteArrayOutputStream b = new ByteArrayOutputStream(400000);
        try (MemoryCacheImageOutputStream o = new MemoryCacheImageOutputStream(b)) {
            w.setOutput(o);
            w.write(null, new IIOImage(im, null, null), p);
        }
        w.dispose();
        return b.toByteArray();
    }



    // ---------------------------------------------------------------- an original score, made here from plain tones
    private static final int RATE = 44100;
    private static float[] left, right;

    private static void tone(float at, float seconds, float freq, float gain, float attack, float decay, int harmonics, float pan) {
        int a = (int) (at * RATE), n = (int) (seconds * RATE);
        float gl = gain * Math.min(1f, 1f - pan), gr = gain * Math.min(1f, 1f + pan);
        for (int i = 0; i < n && a + i < left.length; i++) {
            float s = i / (float) RATE;
            float env = Math.min(1f, s / attack) * (float) Math.exp(-s * decay) * Math.min(1f, (seconds - s) / 0.05f);
            float v = 0f;
            for (int h = 1; h <= harmonics; h++) v += (float) Math.sin(2.0 * Math.PI * freq * h * s) / h;
            left[a + i] += v * env * gl; right[a + i] += v * env * gr;
        }
    }

    private static void thump(float at, float gain) {
        int a = (int) (at * RATE), n = RATE / 2;
        for (int i = 0; i < n && a + i < left.length; i++) {
            float s = i / (float) RATE;
            float f = 42f + 70f * (float) Math.exp(-s * 30f);
            float v = (float) Math.sin(2.0 * Math.PI * f * s) * (float) Math.exp(-s * 8f) * gain;
            left[a + i] += v; right[a + i] += v;
        }
    }



    private static void stab(float at, float seconds, float gain) { tone(at, seconds, 41.2f, 0.17f * gain, 0.02f, 0.9f, 14, 0f); tone(at, seconds, 61.74f, 0.09f * gain, 0.02f, 0.9f, 10, 0f); }
    private static void bed(float from, float to, float f1, float f2, float gain) {
        int a = (int) (from * RATE), b = Math.min(left.length, (int) (to * RATE));
        for (int i = a; i < b; i++) {
            float s = i / (float) RATE, in = Math.min(1f, (s - from) / 1.5f), out = Math.min(1f, (to - s) / 1.5f);
            float v = (float) (Math.sin(2 * Math.PI * f1 * s) + 0.6 * Math.sin(2 * Math.PI * f2 * s) + 0.25 * Math.sin(2 * Math.PI * f1 * 2.01 * s));
            v *= gain * in * out * (0.82f + 0.18f * (float) Math.sin(s * 0.7f));
            left[i] += v; right[i] += v;
        }
    }

    static short[] score() {
        left = new float[RATE * 121]; right = new float[RATE * 121];
        // ---- a quiet world, a few lonely notes
        bed(0f, 28.4f, 55f, 82.41f, 0.07f);
        float[][] notes = {{1.8f, 440f}, {3.8f, 523.25f}, {5.8f, 392f}, {8.6f, 349.23f}, {11.8f, 440f}, {13.8f, 523.25f}, {15.8f, 587.33f}, {18.6f, 523.25f}, {20.8f, 349.23f}, {22.8f, 329.63f}, {25.4f, 293.66f}};
        for (float[] n : notes) { tone(n[0], 3.2f, n[1], 0.085f, 0.008f, 1.5f, 3, n[1] > 450f ? 0.25f : -0.25f); tone(n[0], 3.2f, n[1] / 2f, 0.04f, 0.01f, 1.2f, 2, 0f); }
        // ---- it stops. Just your heart
        for (float s = 28.3f; s < 40f; s += Math.max(0.42f, 0.95f - (s - 28.3f) * 0.05f)) { thump(s, 0.3f + (s - 28.3f) * 0.012f); thump(s + 0.22f, 0.17f); }
        stab(32.9f, 2.6f, 0.8f);
        bed(35f, 41f, 58.27f, 87.31f, 0.11f);
        // ---- two shots, and the ringing after
        stab(40.75f, 2f, 1f); stab(42f, 2.4f, 1.3f);
        tone(43.4f, 3.2f, 2093f, 0.012f, 0.1f, 0.8f, 1, 0f);
        bed(44.6f, 50.5f, 46.25f, 69.3f, 0.09f);
        stab(47.6f, 2.8f, 0.9f);
        // ---- run
        for (float s = 50f; s < 66f; s += 0.25f) {
            int beat = Math.round((s - 50f) * 4f);
            thump(s, beat % 4 == 0 ? 0.62f : beat % 2 == 0 ? 0.34f : 0.17f);
            if (beat % 8 == 0) tone(s, 1.9f, 55f, 0.11f, 0.01f, 1.2f, 12, 0f);
            if (beat % 8 == 6) tone(s, 0.45f, 82.41f, 0.09f, 0.01f, 2f, 10, 0f);
        }
        for (float s = 50f; s < 59f; s += 2f) tone(s, 1.7f, 220f, 0.022f, 0.3f, 0.4f, 5, s % 4 < 2 ? 0.3f : -0.3f);
        for (int i = (int) (59f * RATE); i < (int) (61.6f * RATE); i++) { float s = i / (float) RATE - 59f; float v = (float) Math.sin(2 * Math.PI * (90f + s * s * 70f) * s) * 0.05f * s; left[i] += v; right[i] += v; }
        stab(61f, 3f, 1.5f);
        // ---- the roof
        bed(66f, 78.5f, 55f, 65.41f, 0.1f);
        for (float s = 70f; s < 78f; s += 0.75f) thump(s, 0.42f);
        for (float h : new float[]{71.9f, 73.7f, 75.3f}) stab(h, 2f, 1.1f);
        // ---- slow time: one long chord, nothing else
        for (float f : new float[]{110f, 130.81f, 164.81f, 220f}) tone(78f, 8.4f, f, 0.03f, 2f, 0.05f, 4, f > 150f ? 0.3f : -0.3f);
        for (float h : new float[]{79.1f, 81.5f, 83.9f}) thump(h, 0.7f);
        bed(86f, 92.5f, 49f, 73.42f, 0.11f);
        for (float s = 86f; s < 92f; s += 0.5f) thump(s, 0.3f + (s - 86f) * 0.05f);
        stab(90.4f, 2f, 1.2f);
        // ---- out
        for (float s = 92f; s < 107.6f; s += 0.25f) {
            int beat = Math.round((s - 92f) * 4f);
            thump(s, beat % 4 == 0 ? 0.66f : beat % 2 == 0 ? 0.38f : 0.2f);
            if (beat % 8 == 0) tone(s, 1.9f, s < 99f ? 55f : 61.74f, 0.12f, 0.01f, 1.1f, 12, 0f);
            if (beat % 16 == 12) tone(s, 1f, 110f, 0.07f, 0.01f, 1.5f, 10, 0f);
        }
        for (int i = (int) (99f * RATE); i < (int) (107.8f * RATE); i++) { float s = i / (float) RATE; float v = (float) (Math.sin(2 * Math.PI * 38 * s) + 0.5 * Math.sin(2 * Math.PI * 76.5 * s)) * 0.07f * Math.min(1f, (107.8f - s) / 0.8f); left[i] += v; right[i] += v; }
        // ---- the fire
        float[][] end = {{108.8f, 349.23f}, {110.8f, 329.63f}, {112.8f, 293.66f}};
        for (float[] n : end) { tone(n[0], 3.6f, n[1], 0.09f, 0.01f, 1.2f, 3, 0.15f); tone(n[0], 3.6f, n[1] / 2f, 0.05f, 0.01f, 1f, 2, -0.15f); }
        bed(108f, 114.8f, 55f, 82.41f, 0.05f);
        // ---- the title
        tone(115f, 4.6f, 41.2f, 0.27f, 0.005f, 0.7f, 16, 0f); tone(115f, 4.6f, 55f, 0.14f, 0.005f, 0.7f, 12, 0f); thump(115f, 0.8f);
        short[] out = new short[left.length * 2];
        float pk = 0.001f;
        for (int i = 0; i < left.length; i++) pk = Math.max(pk, Math.max(Math.abs(left[i]), Math.abs(right[i])));
        float g = Math.min(1f, 0.85f / pk) * 32767f;
        for (int i = 0; i < left.length; i++) { out[i * 2] = (short) (left[i] * g); out[i * 2 + 1] = (short) (right[i] * g); }
        left = null; right = null;
        return out;
    }

    // ---------------------------------------------------------------- a plain AVI: motion JPEG pictures and PCM sound
    static final class Avi {
        private final RandomAccessFile f;
        private final int w, h;
        private long moviStart, moviSizeAt, riffSizeAt, framesAt1, framesAt2, audioLenAt;
        private final List<long[]> index = new ArrayList<>();
        private int frames;
        private long audioSamples;

        Avi(Path p, int w, int h) throws Exception {
            this.f = new RandomAccessFile(p.toFile(), "rw");
            f.setLength(0);
            this.w = w; this.h = h;
            cc("RIFF"); riffSizeAt = f.getFilePointer(); i32(0); cc("AVI ");
            long hdrl = list("hdrl");
            cc("avih"); i32(56);
            i32(1000000 / FPS); i32(0); i32(0); i32(0x10);
            framesAt1 = f.getFilePointer(); i32(0);
            i32(0); i32(2); i32(1 << 20); i32(w); i32(h); i32(0); i32(0); i32(0); i32(0);
            long v = list("strl");
            cc("strh"); i32(56); cc("vids"); cc("MJPG"); i32(0); i32(0); i32(0); i32(1); i32(FPS); i32(0);
            framesAt2 = f.getFilePointer(); i32(0);
            i32(1 << 20); i32(-1); i32(0); i16(0); i16(0); i16(w); i16(h);
            cc("strf"); i32(40); i32(40); i32(w); i32(h); i16(1); i16(24); cc("MJPG"); i32(w * h * 3); i32(0); i32(0); i32(0); i32(0);
            end(v);
            long a = list("strl");
            cc("strh"); i32(56); cc("auds"); i32(0); i32(0); i32(0); i32(0); i32(4); i32(RATE * 4); i32(0);
            audioLenAt = f.getFilePointer(); i32(0);
            i32(RATE); i32(-1); i32(4); i16(0); i16(0); i16(0); i16(0);
            cc("strf"); i32(18); i16(1); i16(2); i32(RATE); i32(RATE * 4); i16(4); i16(16); i16(0);
            end(a);
            end(hdrl);
            cc("LIST"); moviSizeAt = f.getFilePointer(); i32(0);
            moviStart = f.getFilePointer();
            cc("movi");
        }

        void frame(byte[] jpeg, byte[] pcm) throws Exception {
            chunk("00dc", jpeg, 0x63643030L);
            chunk("01wb", pcm, 0x62773130L);
            frames++;
            audioSamples += pcm.length / 4;
        }

        private void chunk(String id, byte[] data, long code) throws Exception {
            index.add(new long[]{code, f.getFilePointer() - moviStart, data.length});
            cc(id); i32(data.length); f.write(data);
            if ((data.length & 1) != 0) f.write(0);
        }

        void close() throws Exception {
            long end = f.getFilePointer();
            f.seek(moviSizeAt); i32((int) (end - moviStart));
            f.seek(end);
            cc("idx1"); i32(index.size() * 16);
            ByteBuffer b = ByteBuffer.allocate(index.size() * 16).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (long[] e : index) { b.putInt((int) e[0]); b.putInt(0x10); b.putInt((int) e[1]); b.putInt((int) e[2]); }
            f.write(b.array());
            long total = f.getFilePointer();
            f.seek(riffSizeAt); i32((int) (total - 8));
            f.seek(framesAt1); i32(frames);
            f.seek(framesAt2); i32(frames);
            f.seek(audioLenAt); i32((int) audioSamples);
            f.close();
        }

        private long list(String name) throws Exception { cc("LIST"); long at = f.getFilePointer(); i32(0); cc(name); return at; }
        private void end(long at) throws Exception { long now = f.getFilePointer(); f.seek(at); i32((int) (now - at - 4)); f.seek(now); }
        private void cc(String s) throws Exception { f.writeBytes(s); }
        private void i32(int v) throws Exception { f.write(v & 255); f.write(v >> 8 & 255); f.write(v >> 16 & 255); f.write(v >>> 24); }
        private void i16(int v) throws Exception { f.write(v & 255); f.write(v >> 8 & 255); }
    }
}


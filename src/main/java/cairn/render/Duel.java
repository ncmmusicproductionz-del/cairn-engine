package cairn.render;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.lwjgl.opengl.GL11.*;

/**
 * A 1v1 against one bot with a rifle, for mods: the bot moves between cover, peeks, aims and fires; one hit
 * drops either of you; first to the target score wins, and a rematch starts by itself. Draws its own scoreboard,
 * kill feed, hit marker and banners, and paints your gun in a moving camo. Everything here is Cairn's own.
 */
final class Duel {
    private Duel() {}

    static boolean on;
    static int you, bot, target = 10;
    static float matchTime, overFor = -1f;
    static final List<float[]> youSpawns = new ArrayList<>(), botSpawns = new ArrayList<>(), cover = new ArrayList<>();
    static String botName = "BOT", gunId = "Base.HuntingRifle";
    /** How many bots take the field (1..16), and whether the shots are paint: a hit is a splat, not a kill. */
    static int botCount = 1;
    static boolean paintball;
    static String gunLabel = "";
    private static final Random rnd = new Random();

    // ---- the bots
    static final class Bot {
        float x, z, yaw, tx, tz, hold, aimT, reaction = 1.2f, cool, deadFor = -1f;
        boolean moving;
        final Characters.Anim anim = new Characters.Anim();
        int id;
        float[] paint = {1f, 0.4f, 0.1f};
    }
    static final List<Bot> bots = new ArrayList<>();
    private static Bot hitBot;
    private static Characters.Look look;
    private static boolean lookTried;
    /** The paint colours the bots shoot, one each in turn. */
    static final float[][] TEAM = {{1f, 0.4f, 0.1f}, {0.95f, 0.15f, 0.55f}, {0.2f, 0.85f, 0.35f}, {0.95f, 0.85f, 0.15f}, {0.6f, 0.3f, 0.95f}, {0.15f, 0.8f, 0.9f}};

    // ---- what the screen shows
    private static final List<Object[]> feed = new ArrayList<>();     // text, colour, age
    private static String banner = "", sub = "";
    private static float bannerT = -1f, hitT = -1f, deathFlash;
    private static float[] bannerCol = {1f, 1f, 1f};
    private static int streak;

    /** Starts (or restarts) the match. */
    static void start(int firstTo) {
        on = true; target = Math.max(1, firstTo); you = 0; bot = 0; matchTime = 0f; overFor = -1f; streak = 0;
        feed.clear();
        TestArea.zombiesOn = false; TestArea.zs = new float[0][18];
        Animals.list.clear(); Animals.maxAlive = 0;
        TestArea.weather = 0; TestArea.hour = 14.5f; TestArea.period = TestArea.periodFor(TestArea.hour);
        bots.clear();
        for (int i = 0; i < Math.max(1, Math.min(16, botCount)); i++) { Bot b = new Bot(); b.id = i; b.paint = TEAM[i % TEAM.length]; bots.add(b); }
        respawnYou(false);
        for (Bot b : bots) respawnBot(b);
        show("FIRST TO " + target, paintball ? (bots.size() == 1 ? "One bot. Tag it before it tags you." : bots.size() + " bots. Tag them before they tag you.")
                : "Find the bot. One hit drops either of you.", 1f, 0.85f, 0.3f);
    }
    /** Changes how many bots there are, now: the match restarts with that many. */
    static void setBotCount(int n) { botCount = Math.max(1, Math.min(16, n)); if (on) start(target); }

    // ---------------------------------------------------------------- every frame
    static void step(float dt) {
        if (!on || !TestArea.inWorld) return;
        if (TestArea.menu != null && TestArea.menu.isOpen()) return;
        TestArea.zombiesOn = false;
        if (TestArea.zs.length > 0) TestArea.zs = new float[0][18];
        TestArea.hp = Math.max(TestArea.hp, 99f);         // only the bots' shots hurt here
        matchTime += dt;
        for (Object[] f : feed) f[2] = (Float) f[2] + dt;
        feed.removeIf(f -> (Float) f[2] > 7f);
        if (bannerT >= 0f) bannerT += dt;
        if (hitT >= 0f) hitT += dt;
        deathFlash = Math.max(0f, deathFlash - dt * 1.4f);
        camoStep(dt);
        if (overFor >= 0f) {
            overFor += dt;
            if (overFor > 9f) start(target);
            return;
        }
        for (Bot b : new ArrayList<>(bots)) {
            if (overFor >= 0f) break;
            stepBot(b, dt);
        }
    }

    private static void stepBot(Bot b, float dt) {
        if (b.deadFor >= 0f) {
            b.deadFor += dt;
            if (b.deadFor > (paintball ? 3.2f : 2.2f)) respawnBot(b);
            return;
        }
        float px = TestArea.px, pz = TestArea.pz;
        float d = (float) Math.hypot(px - b.x, pz - b.z);
        boolean sees = d < 90f && clear(b.x, b.z, px, pz);
        b.cool -= dt;
        if (b.moving) {
            float mx = b.tx - b.x, mz = b.tz - b.z, md = (float) Math.hypot(mx, mz);
            float sp = 3.6f * dt;
            if (md <= sp) { b.x = b.tx; b.z = b.tz; b.moving = false; b.hold = 2.5f + rnd.nextFloat() * 4.5f; b.aimT = 0f; }
            else { b.x += mx / md * sp; b.z += mz / md * sp; b.yaw = (float) Math.atan2(mx, mz); }
            if (sees && d < 26f && rnd.nextFloat() < dt * 0.8f) { b.moving = false; b.hold = 1.5f + rnd.nextFloat() * 2f; }   // caught in the open: stop and fight
        } else {
            b.hold -= dt;
            if (sees) {
                b.yaw = turnTo(b.yaw, (float) Math.atan2(px - b.x, pz - b.z), dt * 5f);
                b.aimT += dt;
                if (b.aimT >= b.reaction && b.cool <= 0f) fire(b, px, pz, d);
            } else b.aimT = Math.max(0f, b.aimT - dt * 2f);
            if (b.hold <= 0f) pickCover(b, px, pz);
        }
    }

    private static float turnTo(float a, float b, float max) {
        float diff = (float) Math.atan2(Math.sin(b - a), Math.cos(b - a));
        return a + Math.max(-max, Math.min(max, diff));
    }

    /** Somewhere to go: cover that isn't too close to you, reachable in a straight line. Likes places that see you. */
    private static void pickCover(Bot b, float px, float pz) {
        float[] best = null; float bestS = -1e9f;
        for (float[] c : cover) {
            float dc = (float) Math.hypot(c[0] - b.x, c[1] - b.z);
            if (dc < 2f || dc > 34f) continue;
            if (!walkable(b.x, b.z, c[0], c[1])) continue;
            float dp = (float) Math.hypot(c[0] - px, c[1] - pz);
            if (dp < 9f) continue;
            float s = rnd.nextFloat() * 10f - Math.abs(dp - 24f) * 0.3f + (clear(c[0], c[1], px, pz) ? 6f : 0f);
            for (Bot o : bots) if (o != b && Math.hypot(c[0] - o.tx, c[1] - o.tz) < 3f) s -= 7f;     // not all behind the same bunker
            if (s > bestS) { bestS = s; best = c; }
        }
        if (best == null) { b.hold = 1.5f; return; }
        b.tx = best[0]; b.tz = best[1]; b.moving = true; b.aimT = 0f;
        b.reaction = 0.8f + rnd.nextFloat() * 0.9f;
    }

    private static boolean walkable(float ax, float az, float cx, float cz) {
        float d = (float) Math.hypot(cx - ax, cz - az);
        for (float t = 0.4f; t < d; t += 0.4f) {
            float x = ax + (cx - ax) * t / d, z = az + (cz - az) * t / d;
            if (TestArea.map.blockedAt(x, z, 0.28f, 0) || TestArea.vehicles.inside(x, z, 0.3f)) return false;
        }
        return true;
    }

    /** Nothing in the way: no wall, and no parked car. */
    static boolean clear(float ax, float az, float cx, float cz) {
        if (!TestArea.map.sees(ax, az, cx, cz, 0)) return false;
        float d = (float) Math.hypot(cx - ax, cz - az);
        for (float t = 1.2f; t < d - 1.2f; t += 0.5f) if (TestArea.vehicles.inside(ax + (cx - ax) * t / d, az + (cz - az) * t / d, 0.1f)) return false;
        return true;
    }

    private static void fire(Bot b, float px, float pz, float d) {
        b.cool = paintball ? 1.1f + rnd.nextFloat() * 0.6f : 1.7f;
        boolean youMove = TestArea.moving;
        // the more bots, the less each one's aim is to be feared
        float crowd = 1f - 0.035f * Math.min(8, bots.size() - 1);
        float chance = (0.66f - (youMove ? (TestArea.running ? 0.3f : 0.18f) : 0f) - d * 0.005f) * crowd;
        boolean hit = rnd.nextFloat() < chance;
        float ox = b.x + (float) Math.sin(b.yaw) * 0.7f, oz = b.z + (float) Math.cos(b.yaw) * 0.7f, eye = 1.35f;
        float ex = px + (hit ? 0f : (rnd.nextFloat() - 0.5f) * 2.4f), ez = pz + (hit ? 0f : (rnd.nextFloat() - 0.5f) * 2.4f);
        if (paintball) TestArea.fxLines.add(new float[]{ox, eye, oz, ex, 1.2f, ez, b.paint[0], b.paint[1], b.paint[2], 0.1f, 0.1f});
        else TestArea.fxLines.add(new float[]{ox, eye, oz, ex, 1.2f, ez, 1f, 0.45f, 0.35f, 0.08f, 0.08f});
        TestArea.fxFlash.add(new float[]{ox, eye, oz, 0.16f, 0.05f});
        Sound.at(paintball ? "PZ_Hammer" : "stormyRifleFire", b.x, b.z, 1f, 140f);
        b.aimT = 0f;
        if (hit) youDied(b);
    }

    /** Your shot along this line, up to where it stops: does it hit a bot? The distance, or -1 (which one is hitBot). */
    static float onLine(float px, float pz, float dx, float dz, float maxT) {
        if (!on || overFor >= 0f) return -1f;
        float best = -1f;
        for (Bot b : bots) {
            if (b.deadFor >= 0f) continue;
            float qx = b.x - px, qz = b.z - pz, t = qx * dx + qz * dz;
            if (t <= 0f || t >= maxT) continue;
            if (Math.abs(qx * dz - qz * dx) > 0.42f) continue;
            if (!clear(px, pz, b.x, b.z)) continue;
            if (best < 0f || t < best) { best = t; hitBot = b; }
        }
        return best;
    }
    static void botHit() {
        Bot b = hitBot != null ? hitBot : bots.isEmpty() ? null : bots.get(0);
        if (b != null) { b.deadFor = 0f; b.moving = false; }
        you++; streak++;
        hitT = 0f;
        Sound.play(paintball ? "PZ_PutInBag" : "bathit", 0.6f);
        String who = paintball && bots.size() > 1 && b != null ? "BOT " + (b.id + 1) : botName;
        feed.add(new Object[]{"YOU  >  " + who, paintball && b != null ? b.paint : new float[]{0.45f, 0.75f, 1f}, 0f});
        String s = streak >= 5 ? "UNSTOPPABLE" : streak >= 3 ? "ON A ROLL" : streak == 2 ? "DOUBLE UP" : paintball ? "TAGGED" : "ENEMY DOWN";
        show(s, "+100", 0.45f, 0.85f, 1f);
        if (you % 3 == 0) { camo = (camo + 1) % CAMOS.length; show("CAMO UNLOCKED", CAMOS[camo], 1f, 0.8f, 0.3f); }
        if (you >= target) { overFor = 0f; show("VICTORY", you + " - " + bot + "   Rematch in a few seconds", 1f, 0.85f, 0.3f); }
    }
    private static void youDied(Bot by) {
        bot++; streak = 0;
        deathFlash = 1f; TestArea.hurt = 1f;
        String who = paintball && bots.size() > 1 ? "BOT " + (by.id + 1) : botName;
        feed.add(new Object[]{who + "  >  YOU", paintball ? by.paint : new float[]{1f, 0.4f, 0.35f}, 0f});
        show(paintball ? "YOU GOT SPLATTED" : "YOU WERE SNIPED", "by " + who, 1f, 0.35f, 0.3f);
        if (bot >= target) { overFor = 0f; show("DEFEAT", you + " - " + bot + "   Rematch in a few seconds", 1f, 0.35f, 0.3f); }
        respawnYou(true);
    }

    private static void respawnYou(boolean far) {
        if (youSpawns.isEmpty()) return;
        float bx = 0f, bz = 0f;
        for (Bot b : bots) { bx += b.x; bz += b.z; }
        if (!bots.isEmpty()) { bx /= bots.size(); bz /= bots.size(); }
        float[] s = farthest(youSpawns, bx, bz, far);
        TestArea.px = s[0]; TestArea.pz = s[1];
        TestArea.hp = 100f;
        try { TestArea.needs.reset(); } catch (RuntimeException ignored) { }
    }
    private static void respawnBot(Bot b) {
        b.deadFor = -1f;
        if (botSpawns.isEmpty()) return;
        float[] s = farthest(botSpawns, TestArea.px, TestArea.pz, true);
        // spread them out: a few steps off the spawn, never on top of another bot
        float ox = 0f, oz = 0f;
        for (int k = 0; k < 8; k++) {
            ox = (rnd.nextFloat() - 0.5f) * 5f; oz = (rnd.nextFloat() - 0.5f) * 5f;
            boolean free = !TestArea.map.blockedAt(s[0] + ox, s[1] + oz, 0.3f, 0);
            for (Bot o : bots) if (o != b && o.deadFor < 0f && Math.hypot(o.x - (s[0] + ox), o.z - (s[1] + oz)) < 1.3f) free = false;
            if (free) break;
            ox = 0f; oz = 0f;
        }
        b.x = s[0] + ox; b.z = s[1] + oz; b.moving = false; b.hold = 1f + rnd.nextFloat() * 2f; b.aimT = 0f; b.cool = 1f + rnd.nextFloat();
        b.yaw = (float) Math.atan2(TestArea.px - b.x, TestArea.pz - b.z);
    }
    private static float[] farthest(List<float[]> l, float x, float z, boolean far) {
        float[] best = l.get(rnd.nextInt(l.size()));
        if (!far) return best;
        float bd = -1f;
        for (float[] s : l) { float d = (float) Math.hypot(s[0] - x, s[1] - z) + rnd.nextFloat() * 6f; if (d > bd) { bd = d; best = s; } }
        return best;
    }

    private static void show(String big, String small, float r, float g, float b) {
        banner = big; sub = small; bannerT = 0f; bannerCol = new float[]{r, g, b};
    }

    // ---------------------------------------------------------------- the bots in the world
    static void draw() {
        if (!on) return;
        Characters people = TestArea.people;
        if (look == null && !lookTried) { lookTried = true; try { look = makeLook(); } catch (Exception e) { System.out.println("duel bot look: " + e); } }
        if (look == null) return;
        for (Bot b : bots) {
            if (b.deadFor > 0.15f) continue;
            Inventory.Item gunItem = TestArea.inv.items.get(gunId);
            Characters.Clip c = b.moving ? TestArea.cWalkRifle : TestArea.cAimRifle;
            if (c == null) c = TestArea.cIdle;
            float dt = TestArea.menu.isOpen() || TestArea.director ? 0f : TestArea.lastDt;
            Characters.step(b.anim, c, dt, b.moving ? 1.5f : 1f, 0.2f);
            float yaw = b.yaw + TestArea.YAW_FIX;
            people.use(b.anim);
            try {
                if (gunItem != null && gunItem.ranged) {
                    GunModels.Model gm = GunModels.of(people, gunItem);
                    Characters.Mesh body = look.meshes.get(0);
                    org.joml.Vector3f chest = people.boneAt(body, c, b.anim.t, "Bip01_Spine1");
                    org.joml.Vector3f neck = people.boneAt(body, c, b.anim.t, "Bip01_Neck");
                    float side = Math.signum(people.boneAt(body, c, b.anim.t, "Bip01_R_UpperArm").x);
                    Guns.Hold h = Guns.pose(gm, gunItem, new org.joml.Vector3f(chest.x, neck.y, chest.z), side, false, 0f, b.moving, people.unit, -1f);
                    java.util.Map<String, org.joml.Matrix4f> arms = people.armsTo(body, c, b.anim.t, h, side);
                    org.joml.Matrix4f place = new org.joml.Matrix4f().translate(b.x, people.footY, b.z).rotateY(yaw).scale(people.unit);
                    people.drawArmed(look, c, b.anim.t, place, 0, arms);
                    boolean keep = GunModels.camoOn; GunModels.camoOn = false;
                    Guns.drawGun(people, gm, new org.joml.Matrix4f(place).mul(h.gun), h);
                    GunModels.camoOn = keep;
                } else people.draw(look, c, b.anim.t, b.x, 0f, b.z, yaw, 1f, 1f, 1f);
            } finally { people.use(null); }
            ModelPass.recordDrawn(b.x, b.z);
        }
    }

    /** Camo clothes from the game's own wardrobe, whatever it has. */
    private static Characters.Look makeLook() throws Exception {
        Characters people = TestArea.people;
        Characters.Look l = new Characters.Look();
        l.add(TestArea.bodyMale, people.texture("Body/MaleBody01"), false, new float[]{0.86f, 0.74f, 0.64f}, 0f, null);
        // inner layers first, painted on the skin; then what has its own shape
        String[] want = {"Base.Shirt_CamoDesert", "Base.Trousers_ArmyService", "Base.Shoes_ArmyBootsDesert", "Base.Jacket_ArmyCamoDesert", "Base.Hat_Army"};
        boolean hat = false;
        List<String> worn = new ArrayList<>();
        for (String id : want) {
            Inventory.Item it = TestArea.inv.items.get(id);
            if (it == null || it.clothing.isEmpty()) continue;
            Inventory.ClothingDef d = TestArea.inv.clothing(it.clothing);
            if (d == null) continue;
            if (!d.bases.isEmpty()) { int t = people.texture(d.bases.get(0)); if (t != 0) l.add(TestArea.bodyMale, t, true, null, 0f, null); }
            TestArea.dress(l, it.clothing, false);
            worn.add(id);
            if (id.contains("Hat")) hat = true;
        }
        System.out.println("duel bot wears " + worn);
        people.putHair(l, false, people.anyHair(false, rnd), hat, Inventory.HAIR[1]);
        return l;
    }

    // ---------------------------------------------------------------- the screen
    static void hud(GameMenu menu) {
        if (!on || !TestArea.inWorld) return;
        float W = TestArea.W, H = TestArea.H;
        // the score: you on the left in blue, the bot on the right in red, slanted ends
        float cx = W / 2f, y0 = 14f, h = 46f;
        TestArea.quad(cx - 250, y0, cx + 250, y0 + h, 0.04f, 0.05f, 0.07f, 0.72f);
        TestArea.quad(cx - 250, y0, cx - 120, y0 + h, 0.12f, 0.36f, 0.78f, 0.85f);
        TestArea.quad(cx + 120, y0, cx + 250, y0 + h, 0.78f, 0.16f, 0.13f, 0.85f);
        float lead = Math.min(1f, you / (float) target), lag = Math.min(1f, bot / (float) target);
        TestArea.quad(cx - 250, y0 + h, cx - 250 + 500 * 0.5f * lead, y0 + h + 4, 0.35f, 0.7f, 1f, 0.95f);
        TestArea.quad(cx + 250 - 500 * 0.5f * lag, y0 + h, cx + 250, y0 + h + 4, 1f, 0.4f, 0.3f, 0.95f);
        menu.text("YOU", cx - 238, y0 + 12, 18, true, 0.9f, 0.95f, 1f);
        String ys = String.valueOf(you), bs = String.valueOf(bot);
        menu.text(ys, cx - 128 - menu.textWidth(ys, 32, true), y0 + 4, 32, true, 1f, 1f, 1f);
        menu.text(bs, cx + 128, y0 + 4, 32, true, 1f, 1f, 1f);
        String shownName = bots.size() > 1 ? botName + " x" + bots.size() : botName;
        menu.text(shownName, cx + 238 - menu.textWidth(shownName, 18, true), y0 + 12, 18, true, 1f, 0.92f, 0.9f);
        int secs = (int) matchTime;
        String mid = String.format("%d:%02d", secs / 60, secs % 60);
        menu.text(mid, cx - menu.textWidth(mid, 22, true) / 2f, y0 + 4, 22, true, 1f, 0.86f, 0.35f);
        String ft = "FIRST TO " + target;
        menu.text(ft, cx - menu.textWidth(ft, 13, false) / 2f, y0 + 29, 13, false, 0.8f, 0.8f, 0.82f);

        // the bot has you in its sights: a warning glint
        boolean glint = false;
        for (Bot gb : bots) if (gb.deadFor < 0f && !gb.moving && gb.aimT > gb.reaction * 0.45f) glint = true;
        if (overFor < 0f && glint) {
            float p = 0.6f + 0.4f * (float) Math.sin(matchTime * 18f);
            TestArea.quad(cx - 60, y0 + h + 12, cx + 60, y0 + h + 34, 0.6f * p, 0.05f, 0.04f, 0.8f);
            String gl = paintball ? "TAKING AIM" : "SCOPE GLINT";
            menu.text(gl, cx - menu.textWidth(gl, 14, true) / 2f, y0 + h + 15, 14, true, 1f, 0.9f, 0.85f);
        }

        // the kill feed
        float fy = 90f;
        for (Object[] f : feed) {
            String t = (String) f[0]; float[] c = (float[]) f[1];
            float a = Math.min(1f, (7f - (Float) f[2]) / 1.2f), w = menu.textWidth(t, 17, true);
            TestArea.quad(W - w - 36, fy - 3, W - 16, fy + 23, 0.03f, 0.03f, 0.05f, 0.6f * a);
            TestArea.quad(W - w - 36, fy - 3, W - w - 32, fy + 23, c[0], c[1], c[2], a);
            menu.textAlpha = a;
            menu.text(t, W - w - 24, fy, 17, true, c[0], c[1], c[2]);
            menu.textAlpha = 1f;
            fy += 30f;
        }

        // the hit marker
        if (hitT >= 0f && hitT < 0.35f) {
            float a = 1f - hitT / 0.35f, s = 9f + hitT * 30f;
            for (int i = 0; i < 6; i++) {
                float o = s + i * 2.2f;
                for (int q = 0; q < 4; q++) {
                    float sx = (q & 1) == 0 ? -1 : 1, sy = (q & 2) == 0 ? -1 : 1;
                    float x = W / 2f + sx * o, y = H / 2f + sy * o;
                    TestArea.quad(x - 1.6f, y - 1.6f, x + 1.6f, y + 1.6f, 1f, 1f, 1f, a);
                }
            }
        }

        // the big banner, punching in
        if (bannerT >= 0f && bannerT < 2.6f) {
            float k = bannerT < 0.18f ? bannerT / 0.18f : 1f, a = bannerT > 2f ? (2.6f - bannerT) / 0.6f : 1f;
            int size = (int) (60 - 18 * k);
            float w = menu.textWidth(banner, size, true), by = H * 0.3f;
            TestArea.quad(W / 2f - w / 2f - 40, by - 8, W / 2f + w / 2f + 40, by + size + 34, 0.02f, 0.02f, 0.03f, 0.55f * a);
            TestArea.quad(W / 2f - w / 2f - 40, by - 8, W / 2f + w / 2f + 40, by - 4, bannerCol[0], bannerCol[1], bannerCol[2], a);
            menu.textAlpha = a;
            menu.text(banner, W / 2f - w / 2f + 3, by + 3, size, true, 0f, 0f, 0f);
            menu.text(banner, W / 2f - w / 2f, by, size, true, bannerCol[0], bannerCol[1], bannerCol[2]);
            float sw = menu.textWidth(sub, 18, false);
            menu.text(sub, W / 2f - sw / 2f, by + size + 6, 18, false, 0.92f, 0.92f, 0.92f);
            menu.textAlpha = 1f;
        }
        if (deathFlash > 0f) TestArea.quad(0, 0, W, H, 0.55f, 0.02f, 0.02f, deathFlash * 0.45f);

        // the gun, the ammo you'll never run out of, and the camo with its swatch
        float rx = W - 300, ry = H - 112;
        TestArea.quad(rx, ry, W - 20, H - 24, 0.04f, 0.05f, 0.07f, 0.62f);
        Inventory.Item g = TestArea.inv.items.get(gunId);
        String gn = !gunLabel.isEmpty() ? gunLabel : (g == null ? "RIFLE" : g.name).toUpperCase(java.util.Locale.ROOT);
        menu.text(gn, rx + 16, ry + 10, 18, true, 1f, 1f, 1f);
        menu.text("∞", W - 64, ry + 2, 44, true, 1f, 0.86f, 0.35f);
        float[] sw = camoSwatch();
        TestArea.quad(rx + 16, ry + 46, rx + 40, ry + 70, sw[0], sw[1], sw[2], 1f);
        menu.text("CAMO  " + CAMOS[camo], rx + 50, ry + 48, 16, true, sw[0] * 0.5f + 0.5f, sw[1] * 0.5f + 0.5f, sw[2] * 0.5f + 0.5f);
    }

    // ---------------------------------------------------------------- animated camos (Cairn's own patterns)
    static final String[] CAMOS = {"MAGMA", "AURORA", "NEON GRID", "PRISM"};
    static int camo;
    private static int tex;
    private static float camoTime, camoWait;
    private static final int CS = 128;
    private static ByteBuffer camoBuf;

    private static void camoStep(float dt) {
        camoTime += dt;
        camoWait -= dt;
        GunModels.camoOn = on;
        if (camoWait > 0f && tex != 0) return;
        camoWait = 1f / 30f;
        if (camoBuf == null) camoBuf = org.lwjgl.BufferUtils.createByteBuffer(CS * CS * 4);
        float t = camoTime;
        for (int y = 0; y < CS; y++) for (int x = 0; x < CS; x++) {
            float u = x / (float) CS, v = y / (float) CS;
            float r, g, b;
            double tau = Math.PI * 2;
            switch (camo) {
                case 0 -> {      // magma: dark rock with glowing cracks that flow
                    float n = (float) (Math.sin(u * tau * 3 + t * 0.9) + Math.sin(v * tau * 4 - t * 0.7) + Math.sin((u + v) * tau * 5 + t * 1.3));
                    float crack = (float) Math.pow(Math.max(0, 1 - Math.abs(n) * 1.6), 3);
                    r = 0.12f + crack * 1.1f; g = 0.06f + crack * 0.45f; b = 0.05f + crack * 0.05f;
                }
                case 1 -> {      // aurora: soft bands drifting through green and violet
                    float w = (float) Math.sin(v * tau * 2 + Math.sin(u * tau + t * 0.6) * 1.8 + t * 0.4);
                    float k = 0.5f + 0.5f * w;
                    r = 0.08f + 0.45f * (1 - k) * k * 4 * 0.5f; g = 0.15f + 0.75f * k; b = 0.25f + 0.6f * (1 - k);
                }
                case 2 -> {      // neon grid: lines that pulse as a wave runs along them
                    float gx = (float) Math.abs(((u * 8) % 1f) - 0.5f), gy = (float) Math.abs(((v * 8) % 1f) - 0.5f);
                    float line = (float) Math.pow(Math.max(gx, gy) * 2, 12);
                    float wave = 0.5f + 0.5f * (float) Math.sin((u + v) * tau * 2 - t * 3);
                    r = 0.05f + line * (0.2f + 0.8f * wave); g = 0.04f + line * 0.25f; b = 0.12f + line * (0.6f + 0.4f * (1 - wave));
                }
                default -> {     // prism: hue that rolls across the metal
                    float hue = (float) ((u * 0.7 + v * 0.4 + t * 0.15 + 0.1 * Math.sin(v * tau * 3 + t)) % 1.0);
                    float[] c = hsv(hue, 0.75f, 0.95f); r = c[0]; g = c[1]; b = c[2];
                }
            }
            int i = (y * CS + x) * 4;
            camoBuf.put(i, (byte) (int) (Math.min(1f, r) * 255)).put(i + 1, (byte) (int) (Math.min(1f, g) * 255)).put(i + 2, (byte) (int) (Math.min(1f, b) * 255)).put(i + 3, (byte) 255);
        }
        if (tex == 0) {
            tex = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, CS, CS, 0, GL_RGBA, GL_UNSIGNED_BYTE, camoBuf);
        } else {
            glBindTexture(GL_TEXTURE_2D, tex);
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, CS, CS, GL_RGBA, GL_UNSIGNED_BYTE, camoBuf);
        }
        glBindTexture(GL_TEXTURE_2D, 0);
        GunModels.camoTex = tex;
    }
    private static float[] camoSwatch() {
        if (camoBuf == null) return new float[]{0.5f, 0.5f, 0.5f};
        int i = ((CS / 2) * CS + CS / 2) * 4;
        return new float[]{(camoBuf.get(i) & 255) / 255f, (camoBuf.get(i + 1) & 255) / 255f, (camoBuf.get(i + 2) & 255) / 255f};
    }
    private static float[] hsv(float h, float s, float v) {
        float c = v * s, x = c * (1 - Math.abs((h * 6) % 2 - 1)), m = v - c;
        float[][] t = {{c, x, 0}, {x, c, 0}, {0, c, x}, {0, x, c}, {x, 0, c}, {c, 0, x}};
        float[] q = t[Math.min(5, (int) (h * 6))];
        return new float[]{q[0] + m, q[1] + m, q[2] + m};
    }
    static void setCamo(String name) {
        for (int i = 0; i < CAMOS.length; i++) if (CAMOS[i].replace(" ", "").equalsIgnoreCase(name.replace(" ", ""))) camo = i;
    }
}

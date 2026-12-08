package cairn.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Wildlife and farm animals: rabbits, hens, deer, raccoons, pigs and cows, in the game's own skinned models and
 * animations. They wander the open ground, graze, and bolt when you come near or a shot is fired. Hit one and it
 * dies; butcher it for meat. Original behaviour code; the game supplies only the models, textures and clips.
 */
final class Animals {
    private Animals() {}

    static final class Species {
        final String name, mesh, tex, dir, walk, run, death, dead, meat;
        final String[] idle;
        final float length, walkSpeed, runSpeed, alert, hp;
        final int meatCount, weight;
        Characters.Look look;
        float unit, foot;
        Characters.Clip walkC, runC, deathC, deadC;
        Characters.Clip[] idleC;
        boolean ready, broken;
        Species(String name, String mesh, String tex, String dir, String[] idle, String walk, String run, String death, String dead, float length, float walkSpeed, float runSpeed, float alert, float hp, String meat, int meatCount, int weight) {
            this.name = name; this.mesh = mesh; this.tex = tex; this.dir = dir; this.idle = idle; this.walk = walk; this.run = run; this.death = death; this.dead = dead;
            this.length = length; this.walkSpeed = walkSpeed; this.runSpeed = runSpeed; this.alert = alert; this.hp = hp; this.meat = meat; this.meatCount = meatCount; this.weight = weight;
        }
    }

    static final Species[] ALL = {
        new Species("Rabbit", "Skinned/Rab_Body", "Body/Rabbit_Cottontail", "Rabbit", new String[]{"Rab_Idle01", "Rab_Idle02", "Rab_Idle03", "Rab_Eating01"}, "Rab_Walk", "Rab_RunFast", "Rab_Death", "Rab_Dead", 0.5f, 0.7f, 5.5f, 12f, 1f, "Base.Rabbitmeat", 1, 5),
        new Species("Hen", "Skinned/Chicken_Hen", "Body/Chicken", "Chicken", new String[]{"Chk_Idle01", "Chk_Idle02", "Chk_Idle03", "Chk_Eating01", "Chk_Eating02"}, "Chk_Walk", "Chk_Run", "Chk_Death", "Chk_Dead", 0.5f, 0.6f, 3.5f, 7f, 1f, "Base.ChickenWhole", 1, 4),
        new Species("Deer", "Skinned/DeerStag", "Body/DeerStag", "Deer", new String[]{"DeerStag_Idle01", "DeerStag_Idle02", "DeerStag_Idle03", "DeerStag_IdleEating01"}, "DeerStag_Walk", "DeerStag_Run", "DeerStag_Death", "DeerStag_Dead", 2.0f, 1.1f, 8f, 22f, 4f, "Base.Venison", 4, 3),
        new Species("Raccoon", "Skinned/Raccoon_Body", "Body/Raccoon", "Raccoon", new String[]{"Rac_Idle01", "Rac_Idle02", "Rac_Idle03"}, "Rac_Walk", "Rac_Run", "Rac_Death", "Rac_Dead", 0.8f, 0.8f, 4.5f, 9f, 2f, "Base.Rabbitmeat", 1, 2),
        new Species("Pig", "Skinned/FarmPig_SowBody", "Body/FarmPig", "Pig", new String[]{"FarmPig_Idle01", "FarmPig_Idle02", "FarmPig_Idle03", "FarmPig_IdleEating01"}, "FarmPig_Walk", "FarmPig_Run", "FarmPig_Death", "FarmPig_Dead", 1.6f, 0.8f, 4.5f, 5f, 5f, "Base.Pork", 4, 1),
        new Species("Cow", "Skinned/CowBody", "Body/Cow_BW_01", "Cow", new String[]{"Cow_Idle01", "Cow_Idle02", "Cow_Idle03", "Cow_IdleEating01"}, "Cow_Walk", "Cow_Run", "Cow_Death", "Cow_Dead", 2.5f, 0.7f, 4.5f, 6f, 8f, "Base.Beef", 6, 1),
    };

    static final class Animal {
        Species sp;
        float x, z, yaw, hp, speed, timer, calm;
        int state;                // 0 idle, 1 wander, 2 flee, 3 dead
        int idleAt;
        float heading;
        final Characters.Anim anim = new Characters.Anim();
        float fall;               // how far into the death clip
        boolean butchered;
        float flightMax;
    }

    static final List<Animal> list = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final Random rnd = new Random(41);
    static int maxAlive = 9;
    static boolean on = true;
    private static float spawnWait;

    // ---------------------------------------------------------------- loading
    private static void prepare(Species s) {
        if (s.ready || s.broken) return;
        try {
            Characters ch = TestArea.people;
            Characters.Mesh mesh = ch.modelFile(s.mesh);
            int tex = ch.texture(s.tex);
            if (mesh == null || tex == 0) throw new IllegalStateException("no mesh or texture for " + s.name);
            s.look = new Characters.Look();
            s.look.add(mesh, tex, false);
            float[] b = ch.bounds(mesh);
            float big = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2]));
            s.unit = s.length / Math.max(1e-4f, big);
            s.foot = -b[2] * s.unit;      // built with z up: its lowest z stands on the ground
            s.walkC = ch.clip("anims_X/" + s.dir + "/" + s.walk + ".x", true);
            s.runC = ch.clip("anims_X/" + s.dir + "/" + s.run + ".x", true);
            s.deathC = ch.clip("anims_X/" + s.dir + "/" + s.death + ".x", false);
            s.deadC = ch.clip("anims_X/" + s.dir + "/" + s.dead + ".x", false);
            List<Characters.Clip> ic = new ArrayList<>();
            for (String n : s.idle) try { ic.add(ch.clip("anims_X/" + s.dir + "/" + n + ".x", true)); } catch (Exception e) { System.out.println("animal clip " + n + ": " + e); }
            if (ic.isEmpty()) throw new IllegalStateException("no idle clips for " + s.name);
            s.idleC = ic.toArray(new Characters.Clip[0]);
            float[] pb = ch.posedBounds(mesh, s.idleC[0]);
            System.out.printf("animal %s posed: x %.2f..%.2f, y %.2f..%.2f, z %.2f..%.2f (bind x %.2f..%.2f y %.2f..%.2f z %.2f..%.2f)%n", s.name, pb[0], pb[3], pb[1], pb[4], pb[2], pb[5], b[0], b[3], b[1], b[4], b[2], b[5]);
            s.foot = -pb[1] * s.unit;      // the clips stand it on its feet, y up; its lowest point meets the ground
            s.ready = true;
            System.out.printf("animal %s ready: model %.2f..%.2f, unit %.3f%n", s.name, b[1], b[4], s.unit);
        } catch (Throwable e) { s.broken = true; System.out.println("animal " + s.name + " not loaded: " + e); }
    }

    // ---------------------------------------------------------------- the world
    private static boolean openGround(float x, float z) {
        RiverMap m = TestArea.map;
        if (m.blockedAt(x, z, 0.5f, 0) || m.inside(x, z, 0) || TestArea.vehicles.inside(x, z, 0.8f)) return false;
        int[] t = m.tilesAt((int) Math.floor(x), (int) Math.floor(z), 0);
        if (t == null) return false;
        for (int id : t) { String n = m.names.get(id); if (n.startsWith("blends_natural_01") || n.startsWith("floors_exterior_natural")) return (m.flagsOf(id) & RiverMap.WATER) == 0; }
        return false;
    }
    static Species pickSpecies() {
        int total = 0;
        for (Species s : ALL) if (!s.broken) total += s.weight;
        if (total == 0) return null;
        int r = rnd.nextInt(total);
        for (Species s : ALL) { if (s.broken) continue; if ((r -= s.weight) < 0) return s; }
        return ALL[0];
    }
    static Animal spawnAt(Species sp, float x, float z) {
        prepare(sp);
        if (!sp.ready) return null;
        Animal a = new Animal();
        a.sp = sp; a.x = x; a.z = z; a.yaw = rnd.nextFloat() * 6.28f; a.hp = sp.hp; a.timer = 1f + rnd.nextFloat() * 4f; a.heading = a.yaw;
        a.anim.t = rnd.nextFloat() * 3f;
        list.add(a);
        return a;
    }
    private static void keepUp(float dt) {
        spawnWait -= dt;
        float px = TestArea.px, pz = TestArea.pz;
        int alive = 0;
        for (Animal a : list) {
            float d = (float) Math.hypot(a.x - px, a.z - pz);
            if (d > 95f) { list.remove(a); continue; }
            if (a.state != 3) alive++;
        }
        if (alive >= maxAlive || spawnWait > 0f || TestArea.level != 0) return;
        spawnWait = 2.5f;
        Species sp = pickSpecies();
        if (sp == null) return;
        for (int tries = 0; tries < 24; tries++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            float d = 24f + rnd.nextFloat() * 44f, x = px + (float) Math.cos(ang) * d, z = pz + (float) Math.sin(ang) * d;
            if (!openGround(x, z)) continue;
            if (spawnAt(sp, x, z) != null) return;
        }
    }

    /** A noise out in the world: everything near it bolts. */
    static void scare(float x, float z, float radius) {
        for (Animal a : list) {
            if (a.state == 3) continue;
            float d = (float) Math.hypot(a.x - x, a.z - z);
            if (d < radius) { a.state = 2; a.timer = 3f + rnd.nextFloat() * 3f; a.heading = (float) Math.atan2(a.x - x, a.z - z) + (rnd.nextFloat() - 0.5f) * 0.8f; }
        }
    }

    static void step(float dt) {
        if (!on || Trailer.on || !TestArea.inWorld || TestArea.og) return;
        keepUp(dt);
        float px = TestArea.px, pz = TestArea.pz;
        float speedScale = TestArea.zombiesOn ? 1f : 1f;
        for (Animal a : list) {
            Species sp = a.sp;
            if (a.state == 3) { a.fall += dt; continue; }
            float d = (float) Math.hypot(a.x - px, a.z - pz);
            boolean sneaking = TestArea.sneaking;
            float noticed = sp.alert * (sneaking ? 0.45f : TestArea.running ? 1.4f : 1f);
            if (d < noticed && a.state != 2) { a.state = 2; a.timer = 2.5f + rnd.nextFloat() * 2f; a.heading = (float) Math.atan2(a.x - px, a.z - pz) + (rnd.nextFloat() - 0.5f) * 0.9f; }
            a.timer -= dt;
            float v = 0f;
            switch (a.state) {
                case 2 -> {
                    v = sp.runSpeed;
                    if (d < 40f) a.heading = rotate(a.heading, (float) Math.atan2(a.x - px, a.z - pz), dt * 1.5f);
                    if (a.timer <= 0f && d > noticed * 1.3f) { a.state = 0; a.timer = 2f + rnd.nextFloat() * 4f; }
                    else if (a.timer <= 0f) a.timer = 1f;
                }
                case 1 -> { v = sp.walkSpeed; if (a.timer <= 0f) { a.state = 0; a.timer = 2f + rnd.nextFloat() * 6f; a.idleAt = rnd.nextInt(sp.idleC.length); } }
                default -> {
                    if (a.timer <= 0f) {
                        if (rnd.nextFloat() < 0.5f) { a.state = 1; a.timer = 3f + rnd.nextFloat() * 6f; a.heading = rnd.nextFloat() * 6.28f; }
                        else { a.timer = 2f + rnd.nextFloat() * 5f; a.idleAt = rnd.nextInt(sp.idleC.length); }
                    }
                }
            }
            if (v > 0f) {
                a.yaw = rotate(a.yaw, a.heading, dt * (a.state == 2 ? 7f : 3f));
                float nx = a.x + (float) Math.sin(a.yaw) * v * dt, nz = a.z + (float) Math.cos(a.yaw) * v * dt;
                if (TestArea.map.blockedAt(nx, nz, 0.45f, 0) || TestArea.map.inside(nx, nz, 0) || TestArea.vehicles.inside(nx, nz, 0.6f)) {
                    a.heading += 1.6f + rnd.nextFloat();
                    float tx = a.x + (float) Math.sin(a.heading) * v * dt, tz = a.z + (float) Math.cos(a.heading) * v * dt;
                    if (!TestArea.map.blockedAt(tx, tz, 0.45f, 0)) { a.x = tx; a.z = tz; }
                } else { a.x = nx; a.z = nz; }
            }
            a.speed = v;
        }
    }
    private static float rotate(float from, float to, float amount) {
        float d = (float) Math.atan2(Math.sin(to - from), Math.cos(to - from));
        return from + Math.max(-amount, Math.min(amount, d));
    }

    // ---------------------------------------------------------------- hunting
    /** The animal nearest a point, alive or dead. */
    static Animal nearest(float x, float z, float range, boolean aliveOnly) {
        Animal best = null; float bd = range;
        for (Animal a : list) { if (aliveOnly && a.state == 3) continue; float d = (float) Math.hypot(a.x - x, a.z - z); if (d < bd) { bd = d; best = a; } }
        return best;
    }
    /** A swing or a shot: damage to whatever animal is there. True if one was hit. */
    static boolean hit(Animal a, float damage) {
        if (a == null || a.state == 3) return false;
        a.hp -= damage;
        Sound.at("bathit", a.x, a.z, 0.5f, 20f);
        if (a.hp <= 0f) { a.state = 3; a.fall = 0f; a.anim.t = 0f; TestArea.menu.toast(a.sp.name + " down. E to butcher it."); }
        else { a.state = 2; a.timer = 4f; a.heading = (float) Math.atan2(a.x - TestArea.px, a.z - TestArea.pz); }
        return true;
    }
    /** A swing in front of you, or null. */
    static Animal inFront(float reach) {
        Animal best = null; float bd = reach;
        for (Animal a : list) {
            if (a.state == 3) continue;
            float dx = a.x - TestArea.px, dz = a.z - TestArea.pz, d = (float) Math.hypot(dx, dz);
            if (d > bd || d < 0.01f) continue;
            if ((dx * TestArea.fx + dz * TestArea.fz) / d < 0.5f) continue;
            bd = d; best = a;
        }
        return best;
    }
    /** The nearest animal along a line, for a bullet. */
    static Animal onLine(float ox, float oz, float dx, float dz, float maxT) {
        Animal best = null; float bt = maxT;
        for (Animal a : list) {
            if (a.state == 3) continue;
            float qx = a.x - ox, qz = a.z - oz, t = qx * dx + qz * dz;
            if (t <= 0f || t >= bt) continue;
            if (Math.abs(qx * dz - qz * dx) > 0.45f + a.sp.length * 0.2f) continue;
            bt = t; best = a;
        }
        return best;
    }

    static Animal carcassNear() { Animal a = nearest(TestArea.px, TestArea.pz, 1.8f, false); return a != null && a.state == 3 && !a.butchered ? a : null; }
    static String prompt() {
        Animal a = carcassNear();
        if (a == null) return null;
        return a.sp.name + "   |   " + Controls.of("interact") + ": butcher it";
    }
    static boolean interact() {
        Animal a = carcassNear();
        if (a == null) return false;
        boolean sharp = false;
        for (Inventory.Stack s : TestArea.inv.carried) if (s.item.categories.toLowerCase(Locale.ROOT).contains("blade") || s.item.tags.contains("sharpknife") || s.item.id.contains("Knife")) sharp = true;
        final boolean knife = sharp;
        a.butchered = true;
        float secs = 3f + a.sp.length * 2.5f * (knife ? 1f : 2f);
        TestArea.land.busy("Butchering the " + a.sp.name.toLowerCase(Locale.ROOT), secs, () -> {
            int n = Math.max(1, Math.round(a.sp.meatCount * (knife ? 1f : 0.6f)));
            for (int k = 0; k < n; k++) Cairn.give(a.sp.meat, 1);
            list.remove(a);
            TestArea.gain("Cooking", 1f);
            TestArea.menu.toast("You got " + n + " " + (TestArea.inv.items.containsKey(a.sp.meat) ? TestArea.inv.items.get(a.sp.meat).name : "meat") + (knife ? "." : ". A knife would have got more."));
        });
        return true;
    }

    // ---------------------------------------------------------------- drawing
    static void draw(float amb) {
        if (!on || list.isEmpty() || Trailer.on || TestArea.level != 0) return;
        Characters ch = TestArea.people;
        float keepUnit = ch.unit, keepFoot = ch.footY, keepTilt = ch.tiltX;
        try {
            for (Animal a : list) {
                Species sp = a.sp;
                if (!sp.ready) continue;
                float d = (float) Math.hypot(a.x - TestArea.px, a.z - TestArea.pz);
                if (d > 70f) continue;
                Characters.Clip c;
                if (a.state == 3) c = a.fall < sp.deathC.seconds() ? sp.deathC : sp.deadC;
                else if (a.state == 2) c = sp.runC;
                else if (a.state == 1) c = sp.walkC;
                else c = sp.idleC[a.idleAt % sp.idleC.length];
                Characters.step(a.anim, c, TestArea.menu.isOpen() || TestArea.director ? 0f : TestArea.lastDt, 1f, a.state == 3 ? 0.05f : 0.2f);
                ch.unit = sp.unit; ch.footY = sp.foot; ch.tiltX = 0f;
                ch.use(a.anim);
                ch.draw(sp.look, c, a.anim.t, a.x, 0f, a.z, a.yaw + TestArea.YAW_FIX, 1f, 1f, 1f);
                ch.use(null);
                ModelPass.recordDrawn(a.x, a.z);
            }
        } finally { ch.unit = keepUnit; ch.footY = keepFoot; ch.tiltX = keepTilt; ch.use(null); }
    }
}

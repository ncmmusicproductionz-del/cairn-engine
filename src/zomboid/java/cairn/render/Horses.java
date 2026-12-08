package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Horses, when the Horse mod (HorseMod) is on. The mod supplies the breeds (read from its HorseDefinitions.lua),
 * the stallion and mare models, the coats, the horse's clips and the rider's clips, and its sounds. How horses
 * graze and spook, how you win one's trust, mount it, ride it at a walk, trot or gallop, tire it, jump fences and
 * ride zombies down is Cairn's own code.
 */
final class Horses {
    private Horses() {}

    static final class Horse {
        String breed, name = "";
        boolean mare;
        float x, z, yaw, heading, hp = 40f, stamina = 1f, trust, timer, speed, jumpT = -1f, fall, snortWait;
        /** 0 standing, 1 grazing, 2 walking about, 3 spooked, 4 ridden, 5 dead */
        int state, idleAt;
        boolean owned;
        String saddle = "", bags = "", reins = "";
        /** The body's physics: height of the hooves (absolute), rise speed, nose up/down, lean into turns, the dip on landing. */
        float hy = Float.NaN, vy, pitch, roll, dip, turnRate;
        int variant;     // a test's choice of how to read the saddle's turn
        final Characters.Anim anim = new Characters.Anim();
    }

    static final List<Horse> list = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final Random rnd = new Random(1871);
    static Horse riding;
    /** Getting on or off: seconds into it, or below 0. */
    static float mountT = -1f, dismountT = -1f;
    static float footX, footZ;            // where the rider stands beside the horse, getting on or off
    static int maxNear = 4;
    private static float spawnWait = 2f, blownToast;
    private static Boolean modOn;
    private static boolean ready, broken;

    // the mod's data
    static final List<String> breeds = new ArrayList<>();
    private static Characters.Mesh stallion, mareMesh;
    private static final java.util.Map<String, Characters.Look> looks = new java.util.HashMap<>();
    private static Characters.Clip idle, earTwist, scratch, graze, walk, walkL, walkR, trot, trotL, trotR, gallop, gallopL, gallopR, jump, death, dead, pet;
    private static float unit, foot, facing;   // facing: PI when the model's nose points down its -z
    static final float LENGTH = 2.2f;      // nose to tail: about 1.5 m at the back, like a real saddle horse

    static final float WALK = 1.7f, TROT = 4.3f, GALLOP = 9.5f, BACK = -0.9f;

    // ---------------------------------------------------------------- loading
    /** Is the Horse mod on? */
    static boolean on() {
        if (modOn == null) {
            Characters ch = TestArea.people;
            if (ch == null) return false;
            Path p = Mods.over(ch.media, "models_X/HorseMod/Horse/Stallion.glb");
            modOn = Files.isRegularFile(p) && !p.startsWith(ch.media);
            System.out.println("horses: " + (modOn ? "the Horse mod is on" : "no Horse mod"));
        }
        return modOn;
    }

    private static void prepare() {
        if (ready || broken) return;
        try {
            Characters ch = TestArea.people;
            readBreeds(ch.media);
            // the rider's clips come from a rig whose bones point along other axes: retarget them in world space
            for (String pre : new String[]{"anims_X/Bob/Bob_Mount", "anims_X/Bob/Bob_Dismount", "anims_X/Bob/Bob_Mounted"}) Characters.worldRetarget.add(pre);
            Characters.worldLegSpread = 0.27f;      // about 15 degrees: knees from 0.19 m out to clear a 0.24 m barrel
            stallion = ch.mesh("models_X/HorseMod/Horse/Stallion.glb");
            mareMesh = ch.mesh("models_X/HorseMod/Horse/Mare.glb");
            idle = clip("Idle", true); earTwist = clip("IdleEarTwist", true); scratch = clip("IdleGroundScratch", true);
            graze = clip("Eat_Grass", true); pet = clip("PettingIdle", true);
            walk = clip("Walk", true); walkL = clip("Walk_Left", true); walkR = clip("Walk_Right", true);
            trot = clip("Trot", true); trotL = clip("Trot_Left", true); trotR = clip("Trot_Right", true);
            gallop = clip("Gallop", true); gallopL = clip("Gallop_Left", true); gallopR = clip("Gallop_Right", true);
            jump = clip("Gallop_Jump", false); death = clip("Death", false); dead = clip("Dead", true);
            float[] b = ch.bounds(stallion);
            float big = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2]));
            unit = LENGTH / Math.max(1e-4f, big);
            float[] pb = ch.posedBounds(stallion, idle);
            foot = -pb[1] * unit;
            // which way the nose points: the head bone ahead of or behind the middle
            String head = null;
            for (String bn : stallion.bones) if (bn.toLowerCase(Locale.ROOT).contains("head")) { head = bn; break; }
            org.joml.Vector3f hv = head == null ? new org.joml.Vector3f(0, 0, 1) : ch.boneAt(stallion, idle, 0f, head);
            facing = hv.z < 0f ? (float) Math.PI : 0f;
            org.joml.Vector3f seat = seatLocal(idle, 0f);
            System.out.printf("horses ready: %d breeds, unit %.4f, foot %.2f, head bone %s at z %.2f, seat %.2f up %.2f along%n", breeds.size(), unit, foot, head, hv.z, seat.y, seat.z);
            ready = true;
        } catch (Throwable e) { broken = true; System.out.println("horses not loaded: " + e); e.printStackTrace(System.out); }
    }

    private static Characters.Clip clip(String name, boolean loop) throws Exception {
        return TestArea.people.clip("anims_X/Horse/Horse_" + name + ".glb", loop);
    }

    /** The breeds, from the mod's own list (HorseDefinitions.SHORT_NAMES), kept to those whose coat is there. */
    private static void readBreeds(Path media) {
        breeds.clear();
        List<Path> files = new ArrayList<>(Mods.allMedia(media, "lua/shared/HorseMod/definitions/HorseDefinitions.lua"));
        // a translated mod keeps its Lua beside media/, not in it
        for (Mods.Mod m : Mods.on()) for (Path root : Mods.roots(m)) { Path f = root.resolve("lua/shared/HorseMod/definitions/HorseDefinitions.lua"); if (Files.isRegularFile(f) && !files.contains(f)) files.add(f); }
        for (Path f : files) {
            try {
                String s = Files.readString(f);
                int a = s.indexOf("SHORT_NAMES"), e = a < 0 ? -1 : s.indexOf('}', a);
                if (a < 0 || e < 0) continue;
                Matcher m = Pattern.compile("\"([A-Za-z]+)\"").matcher(s.substring(a, e));
                while (m.find()) if (Files.isRegularFile(Mods.over(media, "textures/Body/HorseMod/Horse_" + m.group(1) + ".png")) && !breeds.contains(m.group(1))) breeds.add(m.group(1));
            } catch (Exception ex) { System.out.println("horse breeds not read: " + ex); }
        }
        if (breeds.isEmpty()) breeds.add("AmericanQuarterPalomino");
    }

    private static Characters.Look lookOf(Horse h) throws Exception {
        String key = h.breed + (h.mare ? "|m" : "|s");
        Characters.Look l = looks.get(key);
        if (l != null) return l;
        Characters ch = TestArea.people;
        l = new Characters.Look();
        l.add(h.mare ? mareMesh : stallion, ch.texture("Body/HorseMod/Horse_" + h.breed), false);
        looks.put(key, l);
        return l;
    }

    /** "Palomino", "Blue Roan": the colour part of a breed's name. */
    static String coat(String breed) {
        String[] fams = {"AmericanQuarter", "AmericanPaint", "Appaloosa", "Thoroughbred", "Mustang", "Camarillo", "RockyMountain"};
        String c = breed;
        for (String f : fams) if (breed.startsWith(f)) { c = breed.substring(f.length()); break; }
        return c.replaceAll("([a-z])([A-Z])", "$1 $2");
    }
    static String family(String breed) {
        String[][] f = {{"AmericanQuarter", "American Quarter"}, {"AmericanPaint", "American Paint"}, {"Appaloosa", "Appaloosa"}, {"Thoroughbred", "Thoroughbred"}, {"Mustang", "Mustang"}, {"Camarillo", "Camarillo"}, {"RockyMountain", "Rocky Mountain"}};
        for (String[] p : f) if (breed.startsWith(p[0])) return p[1];
        return "horse";
    }
    static String describe(Horse h) {
        String who = h.name.isEmpty() ? coat(h.breed) + " " + (h.mare ? "mare" : "stallion") : h.name;
        return who + (h.owned ? " (yours)" : "");
    }

    // ---------------------------------------------------------------- the world
    private static boolean openGround(float x, float z) {
        RiverMap m = TestArea.map;
        if (m.blockedAt(x, z, 1.0f, 0) || m.inside(x, z, 0) || TestArea.vehicles.inside(x, z, 1.5f)) return false;
        int[] t = m.tilesAt((int) Math.floor(x), (int) Math.floor(z), 0);
        if (t == null) return false;
        for (int id : t) { String n = m.names.get(id); if (n.startsWith("blends_natural_01") || n.startsWith("floors_exterior_natural")) return (m.flagsOf(id) & RiverMap.WATER) == 0; }
        return false;
    }

    static Horse spawnAt(float x, float z, String breed, boolean mare) {
        prepare();
        if (!ready) return null;
        Horse h = new Horse();
        h.breed = breed == null ? breeds.get(rnd.nextInt(breeds.size())) : breed;
        h.mare = mare;
        h.x = x; h.z = z; h.yaw = rnd.nextFloat() * 6.28f; h.heading = h.yaw;
        h.timer = 1f + rnd.nextFloat() * 4f; h.trust = rnd.nextFloat() * 0.25f;
        h.anim.t = rnd.nextFloat() * 3f;
        list.add(h);
        return h;
    }

    /** A small herd now and then, out on open ground, while fewer than a few are near. */
    private static void keepUp(float dt) {
        spawnWait -= dt;
        float px = TestArea.px, pz = TestArea.pz;
        int near = 0;
        for (Horse h : list) {
            float d = (float) Math.hypot(h.x - px, h.z - pz);
            if (d > 130f && !h.owned && h != riding) { list.remove(h); continue; }
            if (d < 90f && h.state != 5) near++;
        }
        if (near >= maxNear || spawnWait > 0f || TestArea.level != 0) return;
        spawnWait = 12f;
        for (int tries = 0; tries < 30; tries++) {
            double ang = rnd.nextDouble() * Math.PI * 2;
            float d = 30f + rnd.nextFloat() * 45f, x = px + (float) Math.cos(ang) * d, z = pz + (float) Math.sin(ang) * d;
            if (!openGround(x, z)) continue;
            String breed = breeds.get(rnd.nextInt(breeds.size()));
            int herd = 1 + rnd.nextInt(3);
            for (int k = 0; k < herd; k++) {
                float hx = x + (rnd.nextFloat() - 0.5f) * 6f, hz = z + (rnd.nextFloat() - 0.5f) * 6f;
                if (k == 0 || openGround(hx, hz)) spawnAt(k == 0 ? x : hx, k == 0 ? z : hz, rnd.nextFloat() < 0.7f ? breed : null, k > 0 || rnd.nextBoolean());
            }
            return;
        }
    }

    /** A noise out in the world: loose horses near it bolt. The one you're on only startles. */
    static void scare(float x, float z, float radius) {
        for (Horse h : list) {
            if (h.state == 5 || h == riding) continue;
            float d = (float) Math.hypot(h.x - x, h.z - z);
            if (d < radius && (!h.owned || d < radius * 0.4f)) spook(h, x, z, 3f + rnd.nextFloat() * 3f);
        }
    }
    private static void spook(Horse h, float fromX, float fromZ, float secs) {
        if (h.state != 3) Sound.at("HorseMod/stressed", h.x, h.z, 0.7f, 30f);
        h.state = 3; h.timer = secs;
        h.heading = (float) Math.atan2(h.x - fromX, h.z - fromZ) + (rnd.nextFloat() - 0.5f) * 0.8f;
    }

    static void step(float dt) {
        if (!on() || Trailer.on || !TestArea.inWorld || TestArea.og) return;
        prepare();
        if (!ready) return;
        keepUp(dt);
        float px = TestArea.px, pz = TestArea.pz;
        for (Horse h : list) {
            if (h == riding) continue;
            if (h.state == 5) { h.fall += dt; physics(h, dt); continue; }
            float d = (float) Math.hypot(h.x - px, h.z - pz);
            // a wild one keeps its distance from someone running at it
            if (!h.owned && riding == null && h.state != 3 && TestArea.running && d < 7f && h.trust < 0.6f) spook(h, px, pz, 2f + rnd.nextFloat() * 2f);
            h.timer -= dt;
            h.stamina = Math.min(1f, h.stamina + dt * 0.05f);
            float v = 0f;
            switch (h.state) {
                case 3 -> {
                    v = h.owned ? TROT : GALLOP * 0.8f;
                    if (h.timer <= 0f) { h.state = 0; h.timer = 2f + rnd.nextFloat() * 4f; }
                }
                case 2 -> { v = WALK * 0.8f; if (h.timer <= 0f) { h.state = rnd.nextFloat() < 0.6f ? 1 : 0; h.timer = 4f + rnd.nextFloat() * 8f; h.idleAt = rnd.nextInt(3); } }
                case 1 -> {
                    if (h.timer <= 0f) { h.state = rnd.nextFloat() < 0.5f ? 2 : 0; h.timer = 3f + rnd.nextFloat() * 6f; h.heading = rnd.nextFloat() * 6.28f; }
                    h.snortWait -= dt;
                    if (h.snortWait <= 0f) { h.snortWait = 6f + rnd.nextFloat() * 10f; Sound.at("HorseMod/eating-grass", h.x, h.z, 0.35f, 14f); }
                }
                default -> {
                    if (h.timer <= 0f) {
                        float r = rnd.nextFloat();
                        if (r < 0.4f) { h.state = 1; h.timer = 6f + rnd.nextFloat() * 10f; }
                        else if (r < 0.75f) { h.state = 2; h.timer = 3f + rnd.nextFloat() * 6f; h.heading = rnd.nextFloat() * 6.28f; }
                        else { h.timer = 2f + rnd.nextFloat() * 4f; h.idleAt = rnd.nextInt(3); }
                        if (rnd.nextFloat() < 0.15f) Sound.at("HorseMod/idle-snort", h.x, h.z, 0.5f, 20f);
                    }
                }
            }
            if (v > 0f) {
                float was = h.yaw;
                float ny = rotate(h.yaw, h.heading, dt * (h.state == 3 ? 4f : 2f));
                if (!bodyBlocked(h, ny) || bodyBlocked(h, h.yaw)) h.yaw = ny;
                h.turnRate = (h.yaw - was) / dt;
                if (!stepTo(h, v * dt, false)) { h.heading += 1.4f + rnd.nextFloat(); }
            } else h.turnRate = 0f;
            h.speed = v;
            physics(h, dt);
        }
    }

    // ---------------------------------------------------------------- physics
    static final float GRAVITY = 9.8f, HALF = 0.95f;
    /** Is it off the ground (a jump, or going over an edge)? */
    static boolean airborne(Horse h) { return !Float.isNaN(h.hy) && (h.vy > 0f || h.hy > Ground.at(h.x, h.z) + 0.05f); }
    /**
     * The body follows the ground: it falls when the ground drops away and lands with a dip, pitches to the slope
     * under its legs (nose up a hill, down a dip), and leans into turns as hard as its speed and the turn ask.
     */
    static void physics(Horse h, float dt) {
        if (dt <= 0f) return;
        float g = Ground.at(h.x, h.z);
        if (Float.isNaN(h.hy)) h.hy = g;
        boolean air = h.vy > 0f || h.hy > g + 0.05f;
        if (air) {
            h.vy -= GRAVITY * dt;
            h.hy += h.vy * dt;
            if (h.hy <= g) { float hit = -h.vy; h.hy = g; h.vy = 0f; landed(h, hit); }
        } else if (g >= h.hy - 0.35f) {
            // up a slope or a step the legs carry it; a steep drop is a fall (the branch above, next frame)
            h.hy += (g - h.hy) * Math.min(1f, dt * 16f); h.vy = 0f;
        }
        h.dip += (0f - h.dip) * Math.min(1f, dt * 7f);
        float sy = (float) Math.sin(h.yaw), cy = (float) Math.cos(h.yaw);
        float gf = Ground.at(h.x + sy * HALF, h.z + cy * HALF), gb = Ground.at(h.x - sy * HALF, h.z - cy * HALF);
        // the model's x turn puts the nose down for a positive angle: up a hill is negative
        float wantPitch = air ? Math.max(-0.35f, Math.min(0.35f, -h.vy * 0.06f)) : -(float) Math.atan2(gf - gb, HALF * 2f);
        h.pitch += (wantPitch - h.pitch) * Math.min(1f, dt * 8f);
        // a lean into the turn, like a bike: more at speed (turning right, the right side goes down)
        float sp = Math.abs(h.speed);
        float wantRoll = Math.max(-0.24f, Math.min(0.24f, -h.turnRate * sp / GRAVITY * 0.5f));
        if (air) wantRoll *= 0.3f;
        h.roll += (wantRoll - h.roll) * Math.min(1f, dt * 5f);
    }
    /** Hooves down after a jump or a drop: a dip that springs back, and a hard landing hurts. */
    private static void landed(Horse h, float speedDown) {
        h.dip = Math.min(0.2f, speedDown * 0.035f);
        if (speedDown > 2.5f) Sound.at("HorseMod/" + (onGrass(h.x, h.z) ? "trot-dirt" : "trot-concrete"), h.x, h.z, 0.7f, 30f);
        if (speedDown > 8f) {      // more than about three metres
            float hurt = (speedDown - 8f) * 6f;
            h.hp -= hurt;
            Sound.at("HorseMod/pain", h.x, h.z, 0.8f, 30f);
            if (h == riding) { TestArea.hp -= hurt * 0.5f; TestArea.menu.toast("A hard landing. " + h.name + " stumbles."); }
            if (h.hp <= 0f) { h.hp = 0.001f; hit(h, 1f); }
        }
        if (h.jumpT >= 0f) h.jumpT = -1f;
    }
    /** Does the body (chest to rump) meet anything at this yaw, from where it stands? */
    static boolean bodyBlocked(Horse h, float yaw) {
        RiverMap m = TestArea.map;
        float sy = (float) Math.sin(yaw), cy = (float) Math.cos(yaw);
        float keep = m.vaultFeet;
        m.vaultFeet = Float.isNaN(h.hy) ? 0f : Math.max(0f, h.hy - Ground.at(h.x, h.z) - 0.2f);
        try {
            for (float along : new float[]{0.9f, -0.95f}) {
                float x = h.x + sy * along, z = h.z + cy * along;
                if (m.blockedAt(x, z, 0.4f, 0) || m.inside(x, z, 0)) return true;
            }
        } finally { m.vaultFeet = keep; }
        return false;
    }

    /** Moves a horse along its yaw; false when something's in the way. */
    private static boolean stepTo(Horse h, float dist, boolean jumping) {
        RiverMap m = TestArea.map;
        float nx = h.x + (float) Math.sin(h.yaw) * dist, nz = h.z + (float) Math.cos(h.yaw) * dist;
        // its chest, a body length ahead of its middle, is what meets things
        float ax = nx + (float) Math.sin(h.yaw) * Math.signum(dist) * 0.9f, az = nz + (float) Math.cos(h.yaw) * Math.signum(dist) * 0.9f;
        float keep = m.vaultFeet;
        // over a fence only when the hooves really are above it (a jump), never a wall
        m.vaultFeet = jumping && !Float.isNaN(h.hy) ? Math.max(0f, h.hy - Ground.at(h.x, h.z) + 0.25f) : 0f;
        boolean blocked;
        try {
            blocked = m.blockedAt(ax, az, 0.45f, 0) || m.blockedAt(nx, nz, 0.45f, 0) || m.inside(ax, az, 0) || TestArea.vehicles.inside(ax, az, 0.6f)
                || m.waterAt((int) Math.floor(ax), (int) Math.floor(az), 0);
        } finally { m.vaultFeet = keep; }
        if (blocked) {
            if (h == riding) whyBlocked = (m.blockedAt(ax, az, 0.45f, 0) ? "chest " : "") + (m.blockedAt(nx, nz, 0.45f, 0) ? "body " : "") + (m.inside(ax, az, 0) ? "indoors " : "") + (TestArea.vehicles.inside(ax, az, 0.6f) ? "car " : "") + (m.waterAt((int) Math.floor(ax), (int) Math.floor(az), 0) ? "water" : "") + String.format(" at %.1f,%.1f", ax, az);
            return false;
        }
        h.x = nx; h.z = nz;
        return true;
    }

    private static float rotate(float from, float to, float amount) {
        float d = (float) Math.atan2(Math.sin(to - from), Math.cos(to - from));
        return from + Math.max(-amount, Math.min(amount, d));
    }

    // ---------------------------------------------------------------- you and a horse
    static Horse near(float range) {
        Horse best = null; float bd = range;
        for (Horse h : list) { if (h.state == 5 || h == riding) continue; float d = (float) Math.hypot(h.x - TestArea.px, h.z - TestArea.pz); if (d < bd) { bd = d; best = h; } }
        return best;
    }

    /** Something a horse likes to eat, from what you carry. */
    static Inventory.Stack treat() {
        for (Inventory.Stack s : TestArea.inv.carried) {
            String id = s.item.id.toLowerCase(Locale.ROOT);
            if (id.contains("apple") || id.contains("carrot") || id.contains("sugar") || id.contains("oats") || id.contains("hay") || id.contains("lettuce") || id.contains("cabbage") || id.contains("corn") || id.contains("wheat")) return s;
        }
        return null;
    }
    /** Horse gear you carry that this horse hasn't got on: saddle, saddlebags, reins. */
    static List<Inventory.Stack> gearToPut(Horse h) {
        List<Inventory.Stack> l = new ArrayList<>();
        boolean s = false, b = false, r = false;
        for (Inventory.Stack st : TestArea.inv.carried) {
            String id = st.item.id;
            if (HorseGear.isSaddle(id) && h.saddle.isEmpty() && !s) { l.add(st); s = true; }
            else if (HorseGear.isBags(id) && h.bags.isEmpty() && !b) { l.add(st); b = true; }
            else if (HorseGear.isReins(id) && h.reins.isEmpty() && !r) { l.add(st); r = true; }
        }
        return l;
    }
    static boolean hasGear(Horse h) { return !h.saddle.isEmpty() || !h.bags.isEmpty() || !h.reins.isEmpty(); }

    static String prompt() {
        if (!on()) return null;
        String e = Controls.of("interact");
        if (riding != null) {
            Horse h = riding;
            return describe(h) + "   |   " + e + ": get off   |   " + Controls.of("forward") + ": trot, +" + Controls.of("sneak") + " walk, +" + Controls.of("run") + " gallop   |   " + Controls.of("jump") + ": jump   |   stamina " + Math.round(h.stamina * 100) + "%";
        }
        Horse h = near(REACH);
        if (h == null) return null;
        if (h.owned || h.trust >= 0.6f) {
            List<Inventory.Stack> put = gearToPut(h);
            String gearBit = !put.isEmpty() ? "   |   " + Controls.of("smash") + ": put on the " + String.join(", ", put.stream().map(st -> st.item.name).toList())
                : hasGear(h) ? "   |   " + Controls.of("smash") + ": take the gear off" : "";
            return describe(h) + "   |   " + e + ": ride" + gearBit;
        }
        Inventory.Stack t = treat();
        return describe(h) + ", wary of you (trust " + Math.round(h.trust * 100) + "%)   |   " + e + ": " + (t != null ? "feed it the " + t.item.name : "calm it");
    }

    /** E by a horse (or on one). True if it was for a horse. */
    static boolean interact() {
        if (!on()) return false;
        if (riding != null) { if (mountT < 0f && dismountT < 0f) getOff(); return true; }
        Horse h = near(REACH);
        if (h == null) return false;
        if (h.owned || h.trust >= 0.6f) { getOn(h); return true; }
        Inventory.Stack t = treat();
        h.state = 0; h.timer = 4f; h.speed = 0f;
        h.yaw = (float) Math.atan2(TestArea.px - h.x, TestArea.pz - h.z);
        if (t != null) {
            TestArea.inv.carried.remove(t);
            h.trust = Math.min(1f, h.trust + 0.45f);
            h.stamina = Math.min(1f, h.stamina + 0.2f);
            Sound.at("HorseMod/eating-grass", h.x, h.z, 0.6f, 12f);
            TestArea.menu.toast(h.trust >= 0.6f ? "It takes the " + t.item.name + " from your hand and lets you close. E to ride." : "It takes the " + t.item.name + ", still unsure of you.");
        } else {
            h.trust = Math.min(1f, h.trust + 0.2f);
            Sound.at("HorseMod/idle-snort", h.x, h.z, 0.5f, 12f);
            TestArea.menu.toast(h.trust >= 0.6f ? "It settles under your hand. E to ride." : "You talk to it softly and stroke its neck. It lets you, warily.");
        }
        return true;
    }

    /** G by a horse: on with the gear you carry (saddle, saddlebags, reins), or all of it off. True if it was for a horse. */
    static boolean gear() {
        if (!on() || riding != null) return false;
        Horse h = near(REACH);
        if (h == null || !(h.owned || h.trust >= 0.6f)) return false;
        List<Inventory.Stack> put = gearToPut(h);
        if (put.isEmpty()) {
            if (!hasGear(h)) return false;
            for (String id : new String[]{h.saddle, h.bags, h.reins}) if (!id.isEmpty()) Cairn.give(id, 1);
            h.saddle = ""; h.bags = ""; h.reins = "";
            Sound.play("HorseMod/Saddle/unequip", 0.6f);
            TestArea.menu.toast("You take the gear off " + describe(h) + ".");
            return true;
        }
        List<String> names = new ArrayList<>();
        for (Inventory.Stack st : put) {
            TestArea.inv.carried.remove(st);
            String id = st.item.id;
            if (HorseGear.isSaddle(id)) h.saddle = id; else if (HorseGear.isBags(id)) h.bags = id; else h.reins = id;
            names.add(st.item.name);
        }
        Sound.play("HorseMod/Saddle/equip", 0.6f);
        TestArea.menu.toast("On " + describe(h) + ": " + String.join(", ", names) + ".");
        return true;
    }

    static void getOn(Horse h) {
        if (TestArea.level != 0) return;
        riding = h;
        h.state = 4; h.speed = 0f;
        footX = TestArea.px; footZ = TestArea.pz;
        mountT = 0f;
        Sound.at("HorseMod/mount-snort", h.x, h.z, 0.7f, 20f);
        if (!h.owned) {
            h.owned = true;
            if (h.name.isEmpty()) h.name = NAMES[rnd.nextInt(NAMES.length)];
            TestArea.menu.toast("The " + coat(h.breed).toLowerCase(Locale.ROOT) + " " + family(h.breed) + " is yours now. You call " + (h.mare ? "her" : "him") + " " + h.name + ".");
        }
    }

    static void getOff() {
        Horse h = riding;
        if (h == null) return;
        // the left side if there's room, else the right
        for (float side : new float[]{-1f, 1f}) {
            float rx = (float) Math.cos(h.yaw) * side, rz = -(float) Math.sin(h.yaw) * side;
            float ox = h.x + rx * 1.0f, oz = h.z + rz * 1.0f;
            if (!TestArea.map.blockedAt(ox, oz, 0.28f, 0) && !TestArea.vehicles.inside(ox, oz, 0.2f)) {
                footX = ox; footZ = oz; dismountT = 0f; h.speed = 0f;
                return;
            }
        }
        TestArea.menu.toast("There's no room to get down here.");
    }

    /** Thrown: you land beside the horse, hurt, and it stands there blowing. */
    static void throwRider(Horse h) {
        if (riding != h) return;
        float side = rnd.nextBoolean() ? 1f : -1f;
        footX = h.x + (float) Math.cos(h.yaw) * side * 1.3f - (float) Math.sin(h.yaw) * 0.6f;
        footZ = h.z - (float) Math.sin(h.yaw) * side * 1.3f - (float) Math.cos(h.yaw) * 0.6f;
        if (TestArea.map.blockedAt(footX, footZ, 0.28f, 0)) { footX = h.x - (float) Math.sin(h.yaw) * 1.6f; footZ = h.z - (float) Math.cos(h.yaw) * 1.6f; }
        mountT = -1f;
        finishOff();
        TestArea.hp -= 9f;
        Sound.at("HorseMod/pain", h.x, h.z, 0.8f, 30f);
        TestArea.menu.toast(h.name + " hits the wall and throws you.");
    }

    private static void finishOff() {
        Horse h = riding;
        riding = null; dismountT = -1f;
        TestArea.px = footX; TestArea.pz = footZ;
        if (h != null) { h.state = 0; h.timer = 3f; h.speed = 0f; }
    }

    /** How close to a horse's middle you must be: it's a long animal. */
    static final float REACH = 3.3f;
    static final float MOUNT_SECS = 1.3f, DISMOUNT_SECS = 1.1f;

    /**
     * One step on horseback. fwd and side are -1..1 (side + = right); run gallops, slow walks.
     * Returns how far the horse turned, for the first-person view to turn with it.
     */
    static float ride(float fwd, float side, boolean run, boolean slow, boolean jumpKey, float dt) {
        Horse h = riding;
        rides++; lastRideDt = dt;
        if (h == null || dt <= 0f) return 0f;
        if (mountT >= 0f) { mountT += dt; if (mountT >= MOUNT_SECS) mountT = -1f; else { place(h); return 0f; } }
        if (dismountT >= 0f) { dismountT += dt; h.speed = 0f; if (dismountT >= DISMOUNT_SECS) finishOff(); else place(h); return 0f; }
        float want = fwd > 0f ? (run && h.stamina > 0.08f ? GALLOP : slow ? WALK : TROT) : fwd < 0f ? BACK : 0f;
        if (fwd > 0f && run && h.stamina <= 0.08f) { want = TROT; blownToast -= dt; if (blownToast <= 0f) { blownToast = 6f; TestArea.menu.toast(h.name + " is blown. Let " + (h.mare ? "her" : "him") + " walk a while."); } }
        // a hill slows it going up and hurries it going down
        float sy0 = (float) Math.sin(h.yaw), cy0 = (float) Math.cos(h.yaw);
        float grade = (Ground.at(h.x + sy0 * HALF, h.z + cy0 * HALF) - Ground.at(h.x - sy0 * HALF, h.z - cy0 * HALF)) / (HALF * 2f);
        if (want > 0f) want *= Math.max(0.45f, Math.min(1.12f, 1f - grade * 0.9f));
        boolean air = airborne(h);
        // weight: it gathers speed over a few strides and stops in a few; no steering or speeding up in the air
        if (!air) {
            float acc = want > h.speed ? (h.speed < TROT ? 3.5f : 2.6f) : 6f;
            h.speed += Math.max(-acc * dt, Math.min(acc * dt, want - h.speed));
        }
        float sp = Math.abs(h.speed);
        float rate = sp < 0.3f ? 1.5f : sp < WALK + 0.5f ? 1.9f : sp < TROT + 1f ? 1.5f : 1.05f;
        float turned = air ? 0f : -side * rate * dt;
        // turning in place by a wall: the rump mustn't swing through it
        if (turned != 0f && bodyBlocked(h, h.yaw + turned) && !bodyBlocked(h, h.yaw)) turned = 0f;
        h.yaw += turned;
        h.turnRate = turned / dt;
        // stamina: a gallop spends it fast, a trot slowly, a walk or a rest gives it back; uphill costs more
        float mult = 1f + Math.max(0f, grade) * 1.5f;
        if (sp > TROT + 1f) h.stamina -= dt * 0.06f * mult * (h.saddle.isEmpty() ? 1.15f : 1f);
        else if (sp > WALK + 0.5f) h.stamina -= dt * 0.006f * mult;
        else h.stamina += dt * (sp < 0.3f ? 0.07f : 0.04f);
        h.stamina = Math.max(0f, Math.min(1f, h.stamina));
        // a jump: at a trot or faster it leaps, about a metre high and a couple of body lengths long
        if (jumpKey && !air && h.jumpT < 0f && sp > TROT - 0.5f && h.stamina > 0.05f) {
            h.jumpT = 0f; h.vy = 4.4f; h.stamina = Math.max(0f, h.stamina - 0.04f);
            Sound.at("HorseMod/idle-snort", h.x, h.z, 0.6f, 20f);
        }
        if (h.jumpT >= 0f) h.jumpT += dt;
        if (sp > 0.01f && !stepTo(h, h.speed * dt, airborne(h))) {
            if (sp > TROT + 1f) {
                Sound.at("HorseMod/stressed", h.x, h.z, 0.7f, 30f);
                // into a wall at a gallop: it rears back, and may throw you
                if (sp > GALLOP * 0.8f && rnd.nextFloat() < 0.45f) { h.speed = -1.2f; throwRider(h); return 0f; }
                TestArea.menu.toast(h.name + " pulls up short.");
            }
            h.speed = sp > TROT ? -0.8f : 0f;      // a bump back off whatever it met
        }
        physics(h, dt);
        maxAir = Math.max(maxAir, h.hy - Ground.at(h.x, h.z));
        // zombies: ridden down at a gallop, and never inside the horse's body
        for (float[] q : TestArea.zs) {
            if (q[3] <= 0f || (int) q[8] != 0) continue;
            float dx = q[0] - h.x, dz = q[1] - h.z, d = (float) Math.hypot(dx, dz);
            if (d > 2.4f) continue;
            float sy = (float) Math.sin(h.yaw), cy = (float) Math.cos(h.yaw);
            float along = Math.max(-1.0f, Math.min(1.0f, dx * sy + dz * cy));
            float ox = q[0] - (h.x + sy * along), oz = q[1] - (h.z + cy * along), od = (float) Math.hypot(ox, oz);
            if (sp > TROT + 1f && !ZombieDown.down(q) && d < 1.6f && d > 0.01f && (dx * sy + dz * cy) / d > 0.3f) { ZombieDown.knock(q, false); q[3] -= 0.3f; Sound.at("bathit", q[0], q[1], 0.6f, 20f); }
            if (od < 0.62f) {
                float push = 0.62f - od;
                if (od < 1e-3f) { ox = cy; oz = -sy; od = 1f; }
                q[0] += ox / od * push; q[1] += oz / od * push;
            }
        }
        footsteps(h, dt);
        place(h);
        return turned;
    }
    static final float JUMP_SECS = 0.95f;

    private static float stepWait;
    private static void footsteps(Horse h, float dt) {
        float sp = Math.abs(h.speed);
        stepWait -= dt;
        if (sp < 0.3f || stepWait > 0f) return;
        boolean hard = !TestArea.map.inside(h.x, h.z, 0) && !onGrass(h.x, h.z);
        String gait = sp > TROT + 1f ? (h.stamina < 0.2f ? "gallop-tired" : "gallop") : sp > WALK + 0.5f ? "trot" : "walk";
        String file = gait.equals("gallop-tired") ? "HorseMod/gallop-tired" : "HorseMod/" + gait + (hard ? "-concrete" : "-dirt");
        Sound.at(file, h.x, h.z, 0.55f, 30f);
        stepWait = gait.startsWith("gallop") ? 1.15f : gait.equals("trot") ? 1.6f : 2.2f;
    }
    private static boolean onGrass(float x, float z) {
        int[] t = TestArea.map.tilesAt((int) Math.floor(x), (int) Math.floor(z), 0);
        if (t == null) return true;
        for (int id : t) { String n = TestArea.map.names.get(id); if (n.startsWith("blends_natural_01") || n.startsWith("floors_exterior_natural")) return true; }
        return false;
    }

    /** Puts you where you sit, getting on, or getting off. */
    private static void place(Horse h) {
        float[] s = seatWorld(h);
        if (mountT >= 0f || dismountT >= 0f) {
            float k = mountT >= 0f ? Math.min(1f, mountT / MOUNT_SECS) : 1f - Math.min(1f, dismountT / DISMOUNT_SECS);
            k = k * k * (3f - 2f * k);
            TestArea.px = footX + (s[0] - footX) * k; TestArea.pz = footZ + (s[2] - footZ) * k;
        } else { TestArea.px = s[0]; TestArea.pz = s[2]; }
        TestArea.fx = (float) Math.sin(h.yaw); TestArea.fz = (float) Math.cos(h.yaw);
        TestArea.level = 0; TestArea.playerZ = 0f;
    }

    // ---------------------------------------------------------------- where the rider sits
    /** +1 when the horse model's nose points down its +z (its forward), else -1. */
    static float forwardSign() { return facing == 0f ? 1f : -1f; }
    /** The rider's seat, nudged by hand (metres in the horse's frame {forward, up}), from the player's placement in Blender. */
    static final float[] SEAT_NUDGE = {0.106f, 0.048f};     // 2026-11-18, from F:\cairn-buildlender\horse_workbench.blend
    /** A world point as {forward, up} from the horse's hooves, along its heading (ignoring pitch and lean). */
    static float[] inHorseFrame(Horse h, org.joml.Vector3f w) {
        float dx = w.x - h.x, dz = w.z - h.z, sy = (float) Math.sin(h.yaw), cy = (float) Math.cos(h.yaw);
        float base = Float.isNaN(h.hy) ? Ground.at(h.x, h.z) : h.hy;
        return new float[]{dx * sy + dz * cy, w.y - base};
    }
    static Characters.Mesh bodyOf(Horse h) { return h.mare && mareMesh != null ? mareMesh : stallion; }
    /** The horse's model matrix: where it stands (with any jump and the landing dip), its heading, pitch and lean. */
    static org.joml.Matrix4f modelOf(Horse h) {
        float y = (Float.isNaN(h.hy) ? Ground.at(h.x, h.z) : h.hy) - h.dip;
        return new org.joml.Matrix4f().translate(h.x, y + foot, h.z).rotateY(h.yaw + facing + TestArea.YAW_FIX).rotateX(h.pitch).rotateZ(h.roll).scale(unit);
    }
    /** The saddle point in the horse model's own space (its units), for this moment of a clip. */
    private static org.joml.Vector3f seatLocal(Characters.Clip c, float t) {
        org.joml.Vector3f v = TestArea.people.boneAt(stallion, c, t, "DEF_Spine2");
        if (v.lengthSquared() == 0f) v = TestArea.people.boneAt(stallion, c, t, "DEF_Spine1");
        return v;
    }
    /** The saddle in the world: x, height (absolute, the ground included), z. A saddle sits you a little higher. */
    static float[] seatWorld(Horse h) {
        Characters.Clip c = h.anim.cur != null ? h.anim.cur : idle;
        org.joml.Vector3f w;
        HorseGear.Point sp = HorseGear.point(h.mare, "saddle");
        if (sp != null) {
            // where the mod puts the saddle: the rider sits in it, saddle on or not
            org.joml.Matrix4f b = TestArea.people.boneOf(bodyOf(h), c, h.anim.t, sp.bone());
            org.joml.Vector3f sc = b.getScale(new org.joml.Vector3f());
            b.scale(1f / Math.max(1e-5f, sc.x));
            w = modelOf(h).mul(b).transformPosition(new org.joml.Vector3f(sp.offset()));
        } else w = modelOf(h).transformPosition(seatLocal(c, h.anim.t));
        // up out of the spine to the top of the back (and the saddle), along the horse's own up
        org.joml.Vector3f up = new org.joml.Matrix4f().rotateY(h.yaw + facing).rotateX(h.pitch).rotateZ(h.roll).transformDirection(new org.joml.Vector3f(0f, 1f, 0f));
        float lift = h.saddle.isEmpty() ? 0.03f : 0.11f;     // the saddle's seat stands a little above the back
        if (SEAT_NUDGE[0] != 0f || SEAT_NUDGE[1] != 0f) {
            org.joml.Vector3f f = new org.joml.Matrix4f().rotateY(h.yaw + facing).rotateX(h.pitch).rotateZ(h.roll).transformDirection(new org.joml.Vector3f(0f, SEAT_NUDGE[1], SEAT_NUDGE[0] * forwardSign()));
            w.add(f);
        }
        return new float[]{w.x + up.x * lift, w.y + up.y * lift, w.z + up.z * lift};
    }
    /** How much higher your eyes are on horseback (or partway, getting on or off). */
    static float eyeLift() {
        Horse h = riding;
        if (h == null) return 0f;
        float full = seatWorld(h)[1] - Ground.at(TestArea.px, TestArea.pz) - 0.6f;
        if (mountT >= 0f) return full * Math.min(1f, mountT / MOUNT_SECS);
        if (dismountT >= 0f) return full * (1f - Math.min(1f, dismountT / DISMOUNT_SECS));
        return full;
    }
    /**
     * Draws you on the horse: tilted with the horse, placed so your hips are in the saddle whatever the clip does
     * with them. Getting on or off, you rise from (or sink to) the ground beside it.
     */
    static void drawRider(Characters ch, Characters.Look look, Characters.Mesh body, Characters.Clip c, float t, float yaw) {
        Horse h = riding;
        if (h == null) return;
        float[] seat = seatWorld(h);
        org.joml.Matrix4f rot = new org.joml.Matrix4f().rotateY(yaw).rotateX(h.pitch).rotateZ(h.roll);
        org.joml.Vector3f hip = rot.transformDirection(ch.boneAt(body, c, t, "Bip01_Pelvis").mul(ch.unit));
        float ox = seat[0] - hip.x, oz = seat[2] - hip.z, oy = seat[1] - hip.y - ch.footY;
        float k = 1f;
        if (mountT >= 0f) k = Math.min(1f, mountT / MOUNT_SECS);
        if (dismountT >= 0f) k = 1f - Math.min(1f, dismountT / DISMOUNT_SECS);
        k = k * k * (3f - 2f * k);
        if (k < 1f) {
            float gy = Ground.at(footX, footZ);
            ox = footX + (ox - footX) * k; oz = footZ + (oz - footZ) * k; oy = gy + (oy - gy) * k;
        }
        float keepX = ch.tiltX, keepZ = ch.tiltZ;
        ch.tiltX = h.pitch * k; ch.tiltZ = h.roll * k;
        try { ch.draw(look, c, t, ox, oy - Ground.at(ox, oz), oz, yaw, 1f, 1f, 1f); }
        finally { ch.tiltX = keepX; ch.tiltZ = keepZ; }
    }
    /** The rider's clip name (the mod's Bob_ clips), for the gait and the way the horse is turning. */
    static String riderClip(float side) {
        Horse h = riding;
        if (h == null) return null;
        boolean saddle = !h.saddle.isEmpty();
        if (mountT >= 0f) return saddle ? "Bob_Mount_Saddle_Left" : "Bob_Mount_Bareback_Left";
        if (dismountT >= 0f) return saddle ? "Bob_Dismount_Saddle_Left" : "Bob_Dismount_Bareback_Left";
        String r = h.reins.isEmpty() ? "_NoReins" : "_Reins";      // hands on the reins when it has them
        if (h.jumpT >= 0f) return "Bob_Mounted_GallopJump" + r;
        float sp = Math.abs(h.speed);
        String turn = side > 0.1f ? "_Right" : side < -0.1f ? "_Left" : "";
        if (sp > TROT + 1f) return "Bob_Mounted_Gallop" + turn + r;
        if (sp > WALK + 0.5f) return "Bob_Mounted_Trot" + turn + r;
        if (sp > 0.2f) return "Bob_Mounted_Walking" + turn + r;
        return "Bob_Mounted" + r;
    }
    static boolean riderOnce() { return riding != null && (mountT >= 0f || dismountT >= 0f || riding.jumpT >= 0f); }
    static float riderTime() {
        Horse h = riding;
        if (h == null) return 0f;
        return mountT >= 0f ? mountT : dismountT >= 0f ? dismountT : h.jumpT >= 0f ? h.jumpT : 0f;
    }
    static float turnNow;      // what the steering keys say, for the clips
    /** The length of the one-off move now playing (getting on, off, a jump), for its clip to fit. */
    static float riderSecs() { return mountT >= 0f ? MOUNT_SECS : dismountT >= 0f ? DISMOUNT_SECS : JUMP_SECS; }
    /** A test's hands on the reins: forward, side, gallop (1), jump (1). */
    static float[] auto;

    /** -Dcairn.horsecheck=1: a horse in front of you; calm it, get on, trot, gallop and turn, jump, get off. */
    static void check(int i) {
        if (!on()) { if (i == 2) System.out.println("CHECK horse: the Horse mod is off"); return; }
        prepare();
        spawnWait = 9999f;
        switch (i) {
            case 2 -> {
                System.out.println("CHECK horse: ready " + ready + ", breeds " + breeds.size() + " " + breeds);
                TestArea.director = false;
                // -Dcairn.horsehills=1: the Hills mod's ground on, to ride over slopes
                if (System.getProperty("cairn.horsehills") != null) { Mods.command("hills", new String[]{"on"}); System.out.printf("CHECK horse hills: ground here %.1f%n", Ground.at(TestArea.px, TestArea.pz)); }
                // somewhere open, with a clear run east
                outer:
                for (int r = System.getProperty("cairn.horsehills") != null ? 999 : 0; r <= 90; r += 3) for (int k = 0; k < 24; k++) {
                    float x = TestArea.px + (float) Math.cos(k * Math.PI / 12) * r, z = TestArea.pz + (float) Math.sin(k * Math.PI / 12) * r;
                    if (!openGround(x, z) || !openGround(x + 3.2f, z)) continue;
                    boolean clear = true;
                    for (float d = 0f; d < 40f && clear; d += 1f) clear = !TestArea.map.blockedAt(x + d, z, 1.2f, 0) && !TestArea.map.inside(x + d, z, 0);
                    if (!clear) continue;
                    TestArea.px = x; TestArea.pz = z; TestArea.fx = 1f; TestArea.fz = 0f;
                    System.out.printf("CHECK horse field: %.0f,%.0f%n", x, z);
                    break outer;
                }
                long modItems = TestArea.inv.items.keySet().stream().filter(k -> k.startsWith("HorseMod.")).count();
                System.out.println("CHECK horse items: " + modItems + " HorseMod items, saddle " + TestArea.inv.items.containsKey("HorseMod.HorseSaddle_Crude") + ", Lua sees it " + (Cairn.itemInfo("HorseMod.HorseSaddle_Crude") != null));
                list.clear();
                Horse h = spawnAt(TestArea.px + TestArea.fx * 3.2f, TestArea.pz + TestArea.fz * 3.2f, null, false);
                if (h == null) { System.out.println("CHECK horse: none made"); return; }
                h.yaw = (float) Math.atan2(TestArea.fx, TestArea.fz); h.state = 0; h.timer = 999f;
                System.out.println("CHECK horse prompt: [" + prompt() + "]");
                interact(); interact(); interact();
                System.out.println("CHECK horse after calming: trust " + Math.round(h.trust * 100) + "%, [" + prompt() + "]");
                for (String g : new String[]{"HorseMod.HorseSaddle_Crude", "HorseMod.HorseSaddlebags_Crude", "HorseMod.HorseReins_Crude"}) Cairn.give(g, 1);
                System.out.println("CHECK horse gear prompt: [" + prompt() + "]");
                gear();
                System.out.println("CHECK horse gear on: saddle " + h.saddle + ", bags " + h.bags + ", reins " + h.reins);
                if (System.getProperty("cairn.saddletest") != null) {
                    // three more saddled horses in a row beside it, each reading the saddle's turn another way
                    for (int v = 1; v <= 3; v++) {
                        Horse o2 = spawnAt(h.x - TestArea.fz * 3.2f * v, h.z + TestArea.fx * 3.2f * v, h.breed, false);
                        if (o2 == null) continue;
                        o2.yaw = h.yaw; o2.state = 0; o2.timer = 999f; o2.variant = v; o2.saddle = h.saddle; o2.owned = true; o2.trust = 1f;
                    }
                    h.timer = 999f;
                }
            }
            case 3 -> {
                Horse h = near(4f);
                if (h == null) { System.out.println("CHECK horse: none near to get on"); return; }
                h.timer = 999f;
                interact();
                System.out.println("CHECK horse mounted: " + (riding == h) + ", " + describe(h) + ", rider clip " + riderClip(0f));
            }
            case 4 -> {
                Horse h = riding; if (h == null) { System.out.println("CHECK horse: not riding"); return; }
                System.out.printf("CHECK horse riding: clip %s, eye lift %.2f, seat %.2f%n", riderClip(0f), eyeLift(), seatWorld(h)[1]);
                float[] seat = inHorseFrame(h, new org.joml.Vector3f(seatWorld(h)[0], seatWorld(h)[1], seatWorld(h)[2]));
                System.out.printf("CHECK horse fit: seat (hips) forward %.3f up %.3f", seat[0], seat[1]);
                for (String k : new String[]{"saddle", "saddlebags"}) { float[] a = HorseGear.lastAt.get(k); if (a != null) System.out.printf(", %s forward %.3f up %.3f", k, a[0], a[1]); }
                org.joml.Vector3f spw = modelOf(h).transformPosition(TestArea.people.boneAt(bodyOf(h), idle, 0f, "DEF_Spine2"));
                float[] spf = inHorseFrame(h, spw);
                System.out.printf(", spine2 forward %.3f up %.3f", spf[0], spf[1]);
                System.out.println();
                auto = new float[]{1f, 0f, 0f, 0f};
                startX = h.x; startZ = h.z;
            }
            case 5 -> {
                Horse h = riding; if (h == null) return;
                System.out.println("CHECK horse state: director " + TestArea.director + ", menu open " + TestArea.menu.isOpen() + ", keys off " + Cairn.keysOff + ", rides " + rides + ", last dt " + lastRideDt + ", mountT " + mountT + ", blocked by [" + whyBlocked + "]");
                System.out.printf("CHECK horse trot: speed %.1f, went %.1f m, stamina %d%%, clip %s%n", h.speed, Math.hypot(h.x - startX, h.z - startZ), Math.round(h.stamina * 100), riderClip(0f));
                System.out.printf("CHECK horse body: height %.2f over ground %.2f, pitch %.1f, roll %.1f deg%n", h.hy, Ground.at(h.x, h.z), Math.toDegrees(h.pitch), Math.toDegrees(h.roll));
                auto = new float[]{1f, 0.25f, 1f, 0f};
                startX = h.x; startZ = h.z;
            }
            case 6 -> {
                Horse h = riding; if (h == null) return;
                System.out.println("CHECK horse blocked by [" + whyBlocked + "]");
                System.out.printf("CHECK horse gallop: speed %.1f, went %.1f m, stamina %d%%, clip %s%n", h.speed, Math.hypot(h.x - startX, h.z - startZ), Math.round(h.stamina * 100), riderClip(0.6f));
                System.out.printf("CHECK horse turning: roll %.1f deg, pitch %.1f deg, hooves %.2f, ground %.2f%n", Math.toDegrees(h.roll), Math.toDegrees(h.pitch), h.hy, Ground.at(h.x, h.z));
                // the clearest way (20 m), a trot, and jump
                float best = h.yaw; int bestRun = -1;
                for (int k = 0; k < 16; k++) {
                    float yw = (float) (k * Math.PI / 8), sx = (float) Math.sin(yw), sz = (float) Math.cos(yw);
                    int run = 0;
                    while (run < 20 && !TestArea.map.blockedAt(h.x + sx * (run + 1.5f), h.z + sz * (run + 1.5f), 0.7f, 0) && !TestArea.map.inside(h.x + sx * (run + 1.5f), h.z + sz * (run + 1.5f), 0)) run++;
                    if (run > bestRun) { bestRun = run; best = yw; }
                }
                h.yaw = best; h.speed = TROT; maxAir = 0f;
                System.out.println("CHECK horse jump run: " + bestRun + " m clear");
                auto = new float[]{1f, 0f, 0f, 1f};
            }
            case 7 -> {
                Horse h = riding; if (h == null) return;
                System.out.printf("CHECK horse after jump: speed %.1f, stamina %d%%, highest off the ground %.2f m%n", h.speed, Math.round(h.stamina * 100), maxAir);
                auto = null;
                interact();
                System.out.println("CHECK horse getting off: " + (dismountT >= 0f) + ", clip " + riderClip(0f));
            }
            case 8 -> {
                java.util.Properties p = new java.util.Properties();
                save(p);
                System.out.println("CHECK horse off: riding " + (riding != null) + ", saved [" + p.getProperty("horses") + "]");
            }
            default -> { }
        }
    }
    private static float startX, startZ;
    static float maxAir;
    static int rides; static float lastRideDt; static String whyBlocked = "";

    // ---------------------------------------------------------------- drawing
    static void draw(float amb) {
        if (!on() || !ready || list.isEmpty() || Trailer.on || TestArea.level != 0) return;
        Characters ch = TestArea.people;
        float keepUnit = ch.unit, keepFoot = ch.footY, keepTilt = ch.tiltX;
        float dtNow = TestArea.menu.isOpen() || TestArea.director ? 0f : TestArea.lastDt;
        try {
            for (Horse h : list) {
                float d = (float) Math.hypot(h.x - TestArea.px, h.z - TestArea.pz);
                if (d > 80f) continue;
                Characters.Clip c = clipFor(h);
                float sp = Math.abs(h.speed);
                float rate = h.state == 5 ? 1f : sp > TROT + 1f ? sp / GALLOP : sp > WALK + 0.5f ? sp / TROT : sp > 0.2f ? sp / WALK : 1f;
                Characters.step(h.anim, c, dtNow, Math.max(0.5f, Math.min(1.5f, rate)), h.state == 5 ? 0.05f : 0.25f);
                if (c == jump && h.jumpT >= 0f) h.anim.t = Math.min(jump.seconds() - 0.01f, h.jumpT / JUMP_SECS * jump.seconds());
                if (c == death) h.anim.t = Math.min(h.fall, death.seconds());
                ch.unit = unit; ch.footY = foot; ch.tiltX = h.pitch; ch.tiltZ = h.roll;
                ch.use(h.anim);
                float y = (Float.isNaN(h.hy) ? Ground.at(h.x, h.z) : h.hy) - h.dip;
                ch.draw(lookOf(h), c, h.anim.t, h.x, y - Ground.at(h.x, h.z), h.z, h.yaw + facing + TestArea.YAW_FIX, 1f, 1f, 1f);
                HorseGear.draw(ch, bodyOf(h), c, h.anim.t, modelOf(h), h);
                ch.use(null);
                ModelPass.recordDrawn(h.x, h.z);
            }
        } catch (Exception e) { System.out.println("horse not drawn: " + e); }
        finally { ch.unit = keepUnit; ch.footY = keepFoot; ch.tiltX = keepTilt; ch.tiltZ = 0f; ch.use(null); }
    }

    private static Characters.Clip clipFor(Horse h) {
        if (h.state == 5) return h.fall < death.seconds() ? death : dead;
        if (h.jumpT >= 0f || (h == riding && airborne(h))) return jump;
        float sp = Math.abs(h.speed);
        float side = h == riding ? turnNow : 0f;
        if (sp > TROT + 1f) return side > 0.1f ? gallopR : side < -0.1f ? gallopL : gallop;
        if (sp > WALK + 0.5f) return side > 0.1f ? trotR : side < -0.1f ? trotL : trot;
        if (sp > 0.2f) return side > 0.1f ? walkR : side < -0.1f ? walkL : walk;
        if (h.state == 1) return graze;
        if (h == riding) return idle;
        return h.idleAt == 1 ? earTwist : h.idleAt == 2 ? scratch : idle;
    }

    // ---------------------------------------------------------------- hurt
    /** A swing or shot at a horse. True if it hit one. */
    static boolean hit(Horse h, float damage) {
        if (h == null || h.state == 5) return false;
        h.hp -= damage;
        Sound.at("HorseMod/pain", h.x, h.z, 0.8f, 30f);
        if (h.hp <= 0f) {
            if (h == riding) { mountT = -1f; footX = TestArea.px; footZ = TestArea.pz; finishOff(); TestArea.menu.toast("Your horse goes down under you."); }
            h.state = 5; h.fall = 0f; h.speed = 0f; h.anim.t = 0f; h.owned = false;
            Sound.at("HorseMod/death", h.x, h.z, 0.9f, 40f);
        } else if (h != riding) { h.trust = Math.max(0f, h.trust - 0.4f); spook(h, TestArea.px, TestArea.pz, 5f); }
        return true;
    }
    static Horse onLine(float ox, float oz, float dx, float dz, float maxT) {
        Horse best = null; float bt = maxT;
        for (Horse h : list) {
            if (h.state == 5 || h == riding) continue;
            float qx = h.x - ox, qz = h.z - oz, t = qx * dx + qz * dz;
            if (t <= 0f || t >= bt) continue;
            if (Math.abs(qx * dz - qz * dx) > 0.7f) continue;
            bt = t; best = h;
        }
        return best;
    }

    // ---------------------------------------------------------------- saves
    /** Horses that are yours are kept with the save, where you left them (and whether you were riding). */
    static void save(Properties p) {
        StringBuilder b = new StringBuilder();
        for (Horse h : list) {
            if (!h.owned || h.state == 5) continue;
            if (b.length() > 0) b.append(';');
            b.append(h.breed).append(',').append(h.mare ? 'm' : 's').append(',').append(h.name.replace(",", " ").replace(";", " ")).append(',')
             .append(h.x).append(',').append(h.z).append(',').append(h.yaw).append(',').append(h.stamina).append(',').append(h.saddle).append(',').append(h == riding ? 1 : 0).append(',').append(h.bags).append(',').append(h.reins);
        }
        p.setProperty("horses", b.toString());
    }
    static void load(Properties p) {
        list.clear(); riding = null; mountT = -1f; dismountT = -1f;
        String s = p.getProperty("horses", "");
        if (s.isEmpty() || !on()) return;
        prepare();
        if (!ready) return;
        for (String one : s.split(";")) {
            String[] f = one.split(",", -1);
            if (f.length < 9) continue;
            try {
                Horse h = spawnAt(Float.parseFloat(f[3]), Float.parseFloat(f[4]), f[0], f[1].equals("m"));
                if (h == null) continue;
                h.name = f[2]; h.yaw = Float.parseFloat(f[5]); h.stamina = Float.parseFloat(f[6]); h.saddle = f[7]; h.owned = true; h.trust = 1f;
                if (f.length > 10) { h.bags = f[9]; h.reins = f[10]; }
                if (f[8].equals("1")) { riding = h; h.state = 4; place(h); }
            } catch (NumberFormatException e) { System.out.println("horse not read: " + one); }
        }
    }

    static final String[] NAMES = {"Bramble", "Clover", "Dusty", "Juniper", "Maverick", "Hazel", "Ranger", "Willow", "Ember", "Tumbleweed", "Sage", "Biscuit", "Comet", "Duchess", "Rook", "Marigold", "Shiloh", "Cobalt", "Thistle", "Scout"};
}

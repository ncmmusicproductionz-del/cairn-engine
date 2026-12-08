package cairn.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * More of the game, rebuilt: fire that spreads and burns, books that teach, generators that bring the power back,
 * and snow in the cold. Original code; the game's own item data says which things are books and generators.
 */
final class Living {
    private Living() {}

    // ================================================================ fire that spreads
    /** Tiles burning now, by tile, so a fire never doubles up. */
    static final Map<Long, Land.Fire> burning = new HashMap<>();
    /** Tiles already burned: nothing left to catch. */
    static final Set<Long> burned = new HashSet<>();
    private static float spreadClock, rebuildWait;
    static final int MAX_BURNING = 450;
    private static long key(int x, int z, int lv) { return ((long) x << 36) ^ ((long) (z & 0xFFFFFF) << 8) ^ lv; }

    /** What a tile has that can burn: 0 nothing, 1 grass and plants, 2 wood and furniture indoors. */
    static int fuelAt(int x, int z, int lv) {
        RiverMap m = TestArea.map;
        if (burned.contains(key(x, z, lv))) return 0;
        String[] names = m.namesAt(x, z, lv);
        if (names.length == 0) return 0;
        boolean inside = m.inside(x + 0.5f, z + 0.5f, lv);
        int best = 0;
        for (String n : names) {
            String l = n.toLowerCase(Locale.ROOT);
            if (l.startsWith("blends_natural_01") || l.startsWith("vegetation") || l.startsWith("e_") || l.contains("grass") || l.contains("_trees_")) best = Math.max(best, inside ? 0 : 1);
            if (inside && (l.startsWith("furniture") || l.contains("wood") || l.startsWith("floors_interior_tilesandwood") || l.startsWith("carpentry"))) best = 2;
        }
        return best;
    }

    /** Sets a tile alight. False if it can't burn or there's too much fire already. */
    static boolean ignite(int x, int z, int lv, float fuel) {
        long k = key(x, z, lv);
        if (burning.containsKey(k) || burning.size() >= MAX_BURNING) return false;
        Land.Fire f = new Land.Fire();
        f.x = x + 0.5f; f.z = z + 0.5f; f.level = lv; f.fuel = fuel; f.wild = true;
        burning.put(k, f);
        TestArea.land.fires.add(f);
        return true;
    }

    /** A Molotov or a spill: a patch of fire around a point. */
    static int startFire(float cx, float cz, int lv, int radius) {
        int lit = 0;
        for (int dz = -radius; dz <= radius; dz++) for (int dx = -radius; dx <= radius; dx++) {
            if (dx * dx + dz * dz > radius * radius + 1) continue;
            int x = (int) Math.floor(cx) + dx, z = (int) Math.floor(cz) + dz;
            if (TestArea.map.blockedAt(x + 0.5f, z + 0.5f, 0.05f, lv) && fuelAt(x, z, lv) == 0) continue;
            if (ignite(x, z, lv, 0.35f + TestArea.rnd.nextFloat() * 0.25f)) lit++;
        }
        TestArea.makeNoise(cx, cz, 30f);
        Sound.play("MolotovCocktailExplode", 0.9f);
        return lit;
    }

    /** Game hours pass: wild fires spread to what can burn, burn out, and leave it scorched. */
    static void stepFire(float hours, boolean rain, float realSeconds) {
        if (burning.isEmpty()) return;
        spreadClock += hours;
        rebuildWait -= realSeconds;
        boolean spreadNow = spreadClock >= 0.05f;      // every three game minutes
        if (spreadNow) spreadClock = 0f;
        List<long[]> catchList = new ArrayList<>();
        List<Long> out = new ArrayList<>();
        for (var e : burning.entrySet()) {
            Land.Fire f = e.getValue();
            f.fuel -= hours * (rain ? 6f : 1f);
            if (f.fuel <= 0f) { out.add(e.getKey()); continue; }
            if (spreadNow && !rain) {
                int x = (int) Math.floor(f.x), z = (int) Math.floor(f.z);
                int[][] nb = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
                for (int[] d : nb) {
                    int fuel = fuelAt(x + d[0], z + d[1], f.level);
                    if (fuel == 0) continue;
                    float chance = fuel == 2 ? 0.35f : 0.22f;
                    if (TestArea.rnd.nextFloat() < chance) catchList.add(new long[]{x + d[0], z + d[1], f.level, fuel});
                }
            }
        }
        for (long[] c : catchList) ignite((int) c[0], (int) c[1], (int) c[2], c[3] == 2 ? 0.8f : 0.3f);
        for (Long k : out) {
            Land.Fire f = burning.remove(k);
            TestArea.land.fires.remove(f);
            burned.add(k);
            scorch((int) Math.floor(f.x), (int) Math.floor(f.z), f.level);
        }
        if (!out.isEmpty() && rebuildWait <= 0f) { TestArea.builtLit = -1f; rebuildWait = 2f; }
    }

    /** What's left: no plants, no furniture, a black floor where there was wood or grass. */
    static void scorch(int x, int z, int lv) {
        RiverMap m = TestArea.map;
        String[] names = m.namesAt(x, z, lv);
        for (String n : names) {
            String l = n.toLowerCase(Locale.ROOT);
            if (l.startsWith("vegetation") || l.startsWith("e_") || l.contains("_trees_") || l.startsWith("blends_grassoverlays") || l.startsWith("furniture") || l.startsWith("d_plants")) m.removeSprite(x, z, lv, n);
        }
        if (lv == 0 && m.hasArt("floors_burnt_01_0")) {
            String[] left = m.namesAt(x, z, lv);
            boolean has = false;
            for (String n : left) if (n.startsWith("floors_burnt")) has = true;
            if (!has) m.addSprite(x, z, lv, "floors_burnt_01_" + (Math.floorMod(x * 31 + z * 17, 2)));
        }
    }

    /** Fire hurts whoever stands in it, you and them. Every frame. */
    static boolean burningAt(float x, float z, int lv) { return burning.containsKey(key((int) Math.floor(x), (int) Math.floor(z), lv)); }
    static int burnCalls;
    static void burnPeople(float dt) {
        burnCalls++;
        if (burning.isEmpty()) return;
        int px = (int) Math.floor(TestArea.px), pz = (int) Math.floor(TestArea.pz);
        if (burning.containsKey(key(px, pz, TestArea.level)) && !Chat.god) {
            TestArea.hp -= 12f * dt;
            TestArea.hurt = Math.max(TestArea.hurt, 0.4f);
            if (TestArea.rnd.nextFloat() < dt * 2f) TestArea.menu.toast("You're on fire! Get out of it!");
        }
        for (float[] q : TestArea.zs.clone()) {
            if (!burning.containsKey(key((int) Math.floor(q[0]), (int) Math.floor(q[1]), (int) q[8]))) continue;
            q[3] -= 0.6f * dt;
            if (q[3] <= 0f) TestArea.killZombie(q);
        }
    }

    static void saveFire(Properties p) {
        StringBuilder b = new StringBuilder();
        for (Land.Fire f : burning.values()) b.append(b.length() == 0 ? "" : ";").append(f.x).append(',').append(f.z).append(',').append(f.level).append(',').append(f.fuel);
        p.setProperty("wildfires", b.toString());
        StringBuilder c = new StringBuilder();
        for (Long k : burned) c.append(c.length() == 0 ? "" : ";").append(k);
        p.setProperty("burned", c.toString());
    }
    static void loadFire(Properties p) {
        for (Land.Fire f : burning.values()) TestArea.land.fires.remove(f);
        burning.clear(); burned.clear();
        for (String s : p.getProperty("wildfires", "").split(";")) {
            String[] a = s.split(",");
            if (a.length == 4) ignite((int) Math.floor(Float.parseFloat(a[0])), (int) Math.floor(Float.parseFloat(a[1])), Integer.parseInt(a[2]), Float.parseFloat(a[3]));
        }
        for (String s : p.getProperty("burned", "").split(";")) if (!s.isEmpty()) burned.add(Long.parseLong(s));
    }

    // ================================================================ books
    /** XP multiplier from a skill book read: per skill, the levels it covers and how much faster you learn. */
    static final Map<String, float[]> bookBoost = new HashMap<>();
    static final Set<String> booksRead = new HashSet<>();
    static boolean isBook(Inventory.Item i) { return !i.skillTrained.isEmpty() || i.category.equalsIgnoreCase("SkillBook") || i.type.endsWith("literature"); }
    /** The game's own steps: the first book triples what you learn, the fifth makes it sixteen times. */
    static float multiplierFor(int fromLevel) { return fromLevel <= 1 ? 3f : fromLevel <= 3 ? 5f : fromLevel <= 5 ? 8f : fromLevel <= 7 ? 12f : 16f; }
    static float bookMultiplier(String skill, int level) {
        float[] b = bookBoost.get(skill);
        if (b == null) return 1f;
        return level + 1 >= b[0] && level + 1 < b[0] + b[1] ? b[2] : 1f;
    }
    static boolean canSeeToRead() {
        return TestArea.period != 2 || TestArea.flashlight || (TestArea.map.inside(TestArea.px, TestArea.pz, TestArea.level) && poweredAt(TestArea.px, TestArea.pz));
    }
    static void read(Inventory inv, Inventory.Stack st) {
        Inventory.Item it = st.item;
        if (!canSeeToRead()) { TestArea.menu.toast("It's too dark to read. A torch, a lamp or daylight."); return; }
        if (!it.skillTrained.isEmpty() && TestArea.skills.of(it.skillTrained) + 1 >= it.lvlTrained + it.levelsTrained) { TestArea.menu.toast("You already know everything in " + it.name + "."); return; }
        float secs = Math.max(4f, Math.min(60f, it.pages * 0.15f));
        TestArea.land.busy("Reading " + it.name, secs, () -> {
            booksRead.add(it.id);
            if (!it.skillTrained.isEmpty()) {
                bookBoost.put(it.skillTrained, new float[]{it.lvlTrained, it.levelsTrained, multiplierFor(it.lvlTrained)});
                TestArea.menu.toast(String.format("%s: you'll learn %s %.0f times faster at levels %d to %d.", it.name, it.skillTrained, multiplierFor(it.lvlTrained), it.lvlTrained, it.lvlTrained + it.levelsTrained - 1));
            } else if (!it.teaches.isEmpty()) {
                int n = 0;
                for (String r : it.teaches.split(";")) { String id = r.trim(); if (!id.isEmpty() && TestArea.skills.recipes.add(id)) n++; }
                TestArea.menu.toast(n > 0 ? "You learned " + n + " new recipe" + (n == 1 ? "" : "s") + " from " + it.name + "." : "Nothing new in " + it.name + ".");
            } else {
                TestArea.needs.panic = Math.max(0f, TestArea.needs.panic - 0.5f);
                TestArea.menu.toast("You read " + it.name + ". You feel a little calmer.");
            }
        });
    }
    static void saveBooks(Properties p) {
        StringBuilder b = new StringBuilder();
        for (var e : bookBoost.entrySet()) b.append(b.length() == 0 ? "" : ";").append(e.getKey()).append('=').append(e.getValue()[0]).append('=').append(e.getValue()[1]).append('=').append(e.getValue()[2]);
        p.setProperty("books", b.toString());
        p.setProperty("booksRead", String.join(";", booksRead));
    }
    static void loadBooks(Properties p) {
        bookBoost.clear(); booksRead.clear();
        for (String s : p.getProperty("books", "").split(";")) { String[] a = s.split("="); if (a.length == 4) bookBoost.put(a[0], new float[]{Float.parseFloat(a[1]), Float.parseFloat(a[2]), Float.parseFloat(a[3])}); }
        for (String s : p.getProperty("booksRead", "").split(";")) if (!s.isEmpty()) booksRead.add(s);
    }

    // ================================================================ generators
    static final class Generator { float x, z, fuel; int level, tx, tz; boolean on; Inventory.Stack item; float noiseWait; String sprite; }
    static final List<Generator> gens = new java.util.concurrent.CopyOnWriteArrayList<>();
    static final float REACH = 20f, FUEL_PER_CAN = 1f, HOURS_PER_CAN = 10f;

    /** Power here: the grid while it lasts, or a running generator close enough. */
    static boolean poweredAt(float x, float z) {
        if (TestArea.map.powerOn) return true;
        for (Generator g : gens) if (g.on && g.fuel > 0f && Math.hypot(g.x - x, g.z - z) < REACH) return true;
        return false;
    }
    static boolean isGenerator(Inventory.Item i) { return i.id.equals("Base.Generator") || i.tags.contains("generator"); }
    static void place(Inventory inv, Inventory.Stack st) {
        float x = TestArea.px + TestArea.fx * 1.1f, z = TestArea.pz + TestArea.fz * 1.1f;
        if (TestArea.map.blockedAt(x, z, 0.35f, TestArea.level)) { TestArea.menu.toast("There's no room there."); return; }
        if (TestArea.map.inside(x, z, TestArea.level)) TestArea.menu.toast("Careful: a generator indoors fills the place with fumes.");
        Generator g = new Generator();
        g.tx = (int) Math.floor(x); g.tz = (int) Math.floor(z);
        g.x = g.tx + 0.5f; g.z = g.tz + 0.5f; g.level = TestArea.level; g.item = st; g.fuel = 0f;
        inv.carried.remove(st);
        if (inv.equipped == st) inv.equipped = null;
        if (!st.item.worldSprite.isEmpty() && TestArea.map.hasArt(st.item.worldSprite)) {
            g.sprite = st.item.worldSprite;
            TestArea.map.addSprite(g.tx, g.tz, g.level, g.sprite);
            TestArea.builtLit = -1f;
        } else inv.dropAt(st, x, z, TestArea.level);
        gens.add(g);
        TestArea.menu.toast("Generator placed. Fuel it, then E to start it.");
    }
    static Generator near() {
        Generator best = null; double bd = 1.8;
        for (Generator g : gens) { double d = Math.hypot(g.x - TestArea.px, g.z - TestArea.pz); if (g.level == TestArea.level && d < bd) { bd = d; best = g; } }
        return best;
    }
    /** The prompt when you're by one, or null. */
    static String prompt() {
        Generator g = near();
        if (g == null) return null;
        String i = Controls.of("interact");
        boolean can = hasFuelCan(TestArea.inv);
        return String.format(Locale.ROOT, "Generator %s, fuel %d%%   |   %s: %s%s", g.on ? "running" : "off", Math.round(Math.min(1f, g.fuel) * 100f), i,
                g.on ? "turn off" : g.fuel <= 0f ? (can ? "fill it" : "needs petrol") : "turn on", g.on ? "" : "   |   " + Controls.of("move") + ": pick it up");
    }
    static boolean hasFuelCan(Inventory inv) { for (Inventory.Stack s : inv.carried) if (s.item.id.equals("Base.PetrolCan") && s.ammo >= 0) return true; return false; }
    /** E by a generator. True if there was one. */
    static boolean interact() {
        Generator g = near();
        if (g == null) return false;
        if (g.on) { g.on = false; TestArea.menu.toast("Generator off."); TestArea.builtLit = -1f; Sound.play("GeneratorStop", 0.7f); return true; }
        if (g.fuel <= 0f) { fill(g); return true; }
        g.on = true;
        TestArea.menu.toast("Generator running: power for " + (int) REACH + " tiles around it. It's loud.");
        Sound.play("GeneratorStart", 0.8f);
        TestArea.builtLit = -1f;
        return true;
    }
    /** The move key by a generator that's off: back into your arms, fuel and all. True if there was one. */
    static boolean pickUp() {
        Generator g = near();
        if (g == null) return false;
        if (g.on) { TestArea.menu.toast("Turn it off first."); return true; }
        if (g.sprite != null) TestArea.map.removeSprite(g.tx, g.tz, g.level, g.sprite);
        else for (Inventory.Box b : TestArea.inv.boxes.values()) b.items.remove(g.item);
        Inventory.Stack st = g.item != null ? g.item : new Inventory.Stack(TestArea.inv.items.get("Base.Generator"));
        TestArea.inv.carried.add(st);
        gens.remove(g);
        TestArea.builtLit = -1f;
        TestArea.menu.toast("You picked up the generator. It's heavy.");
        return true;
    }
    static void fill(Generator g) {
        Inventory inv = TestArea.inv;
        Inventory.Stack can = null;
        for (Inventory.Stack s : inv.carried) if (s.item.id.equals("Base.PetrolCan") && s.ammo >= 0) can = s;
        if (can == null) { TestArea.menu.toast("You need a petrol can with petrol in it."); return; }
        final Inventory.Stack use = can;
        TestArea.land.busy("Filling the generator", 4f, () -> {
            g.fuel = Math.min(1f, g.fuel + FUEL_PER_CAN);
            use.ammo = -1;
            TestArea.menu.toast("The generator's full.");
        });
    }
    /** Fuel burns, and the noise draws them in. Game hours, and real seconds for the noise. */
    static void stepGenerators(float hours, float realSeconds) {
        for (Generator g : gens) {
            // picked up again from the ground: it's gone
            if (g.sprite == null && !TestArea.inv.lyingContains(g.item)) { gens.remove(g); TestArea.builtLit = -1f; continue; }
            if (!g.on) continue;
            g.fuel -= hours / HOURS_PER_CAN;
            if (g.fuel <= 0f) { g.fuel = 0f; g.on = false; TestArea.builtLit = -1f; TestArea.menu.toast("A generator ran out of fuel."); continue; }
            g.noiseWait -= realSeconds;
            if (g.noiseWait <= 0f) { g.noiseWait = 8f; TestArea.makeNoise(g.x, g.z, 24f); }
        }
    }
    static float nearestRunning(float x, float z) {
        float d = 1e9f;
        for (Generator g : gens) if (g.on) d = Math.min(d, (float) Math.hypot(g.x - x, g.z - z));
        return d;
    }
    static void saveGens(Properties p) {
        StringBuilder b = new StringBuilder();
        for (Generator g : gens) b.append(b.length() == 0 ? "" : ";").append(g.x).append(',').append(g.z).append(',').append(g.level).append(',').append(g.fuel).append(',').append(g.on).append(',').append(g.sprite == null ? "" : g.sprite);
        p.setProperty("generators", b.toString());
    }
    static void loadGens(Properties p) {
        gens.clear();
        for (String s : p.getProperty("generators", "").split(";")) {
            String[] a = s.split(",", -1);
            if (a.length < 5) continue;
            Generator g = new Generator();
            g.x = Float.parseFloat(a[0]); g.z = Float.parseFloat(a[1]); g.level = Integer.parseInt(a[2]); g.fuel = Float.parseFloat(a[3]); g.on = Boolean.parseBoolean(a[4]);
            g.tx = (int) Math.floor(g.x); g.tz = (int) Math.floor(g.z);
            g.sprite = a.length > 5 && !a[5].isEmpty() ? a[5] : null;
            g.item = g.sprite != null ? new Inventory.Stack(TestArea.inv.items.get("Base.Generator")) : TestArea.inv.lyingNear("Base.Generator", g.x, g.z, 1.5f);
            if (g.item != null || g.sprite != null) gens.add(g);
        }
    }

    // ================================================================ snow
    static float snowCover;
    /** How deep it lies, in metres. */
    static float snowDepth;
    static int month() { return TestArea.world.date(TestArea.dayNumber)[0]; }
    /** The least snow that lies on the ground in each month of a Kentucky winter (cover 0..1) and how deep (metres). */
    static float winterCover(int m) { return switch (m) { case 11 -> 0.85f; case 0 -> 1f; case 1 -> 0.92f; case 10, 2 -> 0.3f; default -> 0f; }; }
    static float winterDepth(int m) { return switch (m) { case 11 -> 0.30f; case 0 -> 0.45f; case 1 -> 0.36f; case 10, 2 -> 0.06f; default -> 0f; }; }
    /** In December to February the snow is already down when you start (or load): it lies until the spring. */
    static void seedWinter() {
        int m = month();
        if (winterCover(m) <= 0f || TestArea.world.airTemp(TestArea.dayNumber, TestArea.hour, 0) > 8f) return;
        snowCover = Math.max(snowCover, winterCover(m));
        snowDepth = Math.max(snowDepth, winterDepth(m));
        stepSnow(0f);
    }
    /** Wading through deep snow slows you: 1 on bare ground, down to 0.6 knee deep. Indoors and on a road it doesn't. */
    static float snowSlow() {
        if (snowCover < 0.5f || snowDepth < 0.05f || TestArea.level != 0 || TestArea.map.inside(TestArea.px, TestArea.pz, 0)) return 1f;
        return 1f - 0.4f * Math.min(1f, snowDepth / 0.4f);
    }
    static boolean forceSnow;
    /** It snows when it's cold enough to, and it lies until it warms up. */
    static boolean snowing() { return TestArea.weather > 0 && (forceSnow || TestArea.world.airTemp(TestArea.dayNumber, TestArea.hour, TestArea.weather) <= 0.5f); }
    private static int snowStep = -1;
    static void stepSnow(float hours) {
        stepSnowOnly(hours);
        int step = Math.round(snowCover * 4f) + 16 * Math.round(snowDepth * 8f);
        if (step != snowStep) {
            snowStep = step;
            TestArea.map.snowNow = Math.round(snowCover * 4f) / 4f;
            TestArea.map.snowDepthNow = Math.round(snowDepth * 8f) / 8f;
            if (step > 0) try { TestArea.map.loadSnowArt(); } catch (Exception e) { System.out.println("snow art: " + e); }
            TestArea.builtLit = -1f;
        }
    }
    private static void stepSnowOnly(float hours) {
        float t = TestArea.world.airTemp(TestArea.dayNumber, TestArea.hour, TestArea.weather);
        int m = month();
        if (snowing()) {
            snowCover = Math.min(1f, snowCover + hours * (TestArea.weather == 2 ? 0.25f : 0.12f));
            snowDepth = Math.min(0.7f, snowDepth + hours * (TestArea.weather == 2 ? 0.07f : 0.035f));
        } else if (t > 2f && !forceSnow) {
            float melt = hours * Math.min(4f, (t - 1f) / 3f);
            snowCover = Math.max(0f, snowCover - melt * 0.08f);
            snowDepth = Math.max(0f, snowDepth - melt * 0.012f);
        }
        // deep winter: what lies stays down through the cold months, however mild an afternoon
        if (t < 9f) { snowCover = Math.max(snowCover, Math.min(winterCover(m), snowCover + hours * 1.5f)); snowDepth = Math.max(snowDepth, Math.min(winterDepth(m), snowDepth + hours * 0.1f)); }
    }
}

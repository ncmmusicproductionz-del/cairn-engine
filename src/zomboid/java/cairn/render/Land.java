package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Living off the land: food that goes off, cooking, fire, crops, fish, traps and foraging. Crop data is the game's; the rules are Cairn's. */
final class Land {
    record Crop(String id, String veg, String seed, float hours, int harvest, int full, int minV, int maxV, List<String> sprites, Set<Integer> bad, boolean hardy,
                Set<Integer> sow, Set<Integer> best, Set<Integer> risk) {}
    /** A plot of dug ground: what grows in it, how wet it is, its health; pests (0 none, 1 mildew, 2 aphids, 3 flies),
     *  fertiliser left in the soil, how long it has stood ripe, and whether it was sown out of season. */
    static final class Plot { int x, z; Crop crop; float grown, water = 0.35f, hp = 100f; boolean dead; int stage = -1; int pest; float fert, over; boolean offSeason; }
    static final String[] PESTS = {"", "mildew", "aphids", "flies"};
    /** Which of the game's sprays deals with which pest. */
    static final String[] PEST_CURE = {"", "Base.GardeningSprayMilk", "Base.GardeningSprayAphids", "Base.GardeningSprayCigarettes"};
    static final class Trap { int x, z; String item; float hours; String got; }
    static final class Fire { float x, z, fuel; int level; boolean wild; }

    final Map<String, Crop> crops = new HashMap<>();
    final Map<String, Crop> bySeed = new HashMap<>();
    final List<Plot> plots = new java.util.concurrent.CopyOnWriteArrayList<>();
    final List<Trap> traps = new java.util.concurrent.CopyOnWriteArrayList<>();
    final List<Fire> fires = new java.util.concurrent.CopyOnWriteArrayList<>();
    final Map<String, Float> searched = new HashMap<>();
    float clock;
    private static final Map<String, String[]> TRAP_ART = Map.of(
            "Base.TrapBox", new String[]{"constructedobjects_01_4", "constructedobjects_01_5"},
            "Base.TrapCage", new String[]{"constructedobjects_01_8", "constructedobjects_01_9"},
            "Base.TrapCrate", new String[]{"constructedobjects_01_3", "constructedobjects_01_2"});
    private static final String[] FISH = {"Bluegill", "BlackCrappie", "WhiteCrappie", "YellowPerch", "LargemouthBass", "SmallmouthBass", "ChannelCatfish", "RedearSunfish", "GreenSunfish", "Walleye"};
    private static final String[] ANIMALS = {"DeadRabbit", "DeadSquirrel", "DeadBird", "DeadRat", "DeadMouse"};
    private static final String[] FORAGE = {"BerryBlack", "BerryBlue", "BerryGeneric1", "BerryGeneric2", "BerryGeneric3", "BerryGeneric4", "BerryGeneric5", "MushroomGeneric1", "MushroomGeneric2", "MushroomGeneric3", "MushroomGeneric4", "MushroomGeneric5", "MushroomGeneric6", "MushroomGeneric7", "Twigs", "Twigs", "Twigs", "TreeBranch2", "TreeBranch2", "Worm", "Worm", "Stone2", "Acorn", "RoseHips", "Dandelions", "Nettles", "Plantain"};
    private static final Set<String> BAD_WILD = Set.of("BerryGeneric4", "BerryGeneric5", "MushroomGeneric6", "MushroomGeneric7");

    // ---- something taking a moment
    String busyLabel; float busyLeft, busyTotal; Runnable busyDone;
    void busy(String label, float seconds, Runnable done) { busyLabel = label; busyLeft = busyTotal = seconds; busyDone = done; }

    void read(Path media) throws Exception {
        Path dir = media.resolve("lua/server/Farming");
        readCrops(dir, "farming_vegetableconf_vegetables");
        if (Files.isRegularFile(dir.resolve("farming_vegetableconf_herbs.lua"))) readCrops(dir, "farming_vegetableconf_herbs");
        System.out.println("land: " + crops.size() + " crops");
    }
    private static Set<Integer> months(String b, String key) {
        Set<Integer> out = new HashSet<>();
        Matcher m = Pattern.compile(key + "\\s*=\\s*\\{([^}]*)\\}").matcher(b);
        if (m.find()) for (String s : m.group(1).split(",")) if (!s.isBlank()) try { out.add(Integer.parseInt(s.trim())); } catch (NumberFormatException ignored) { }
        return out;
    }
    private void readCrops(Path dir, String file) throws Exception {
        String conf = Files.readString(dir.resolve(file + ".lua"), StandardCharsets.ISO_8859_1);
        Path artFile = dir.resolve(file + "_sprites.lua");
        String art = Files.isRegularFile(artFile) ? Files.readString(artFile, StandardCharsets.ISO_8859_1) : "";
        Map<String, List<String>> sprites = new HashMap<>();
        Matcher sm = Pattern.compile("sprite(?:\\.(\\w+)|\\[\"(\\w+)\"\\])\\s*=\\s*\\{(.*?)\\}", Pattern.DOTALL).matcher(art);
        while (sm.find()) {
            List<String> l = new ArrayList<>();
            Matcher q = Pattern.compile("\"([^\"]+)\"").matcher(sm.group(3));
            while (q.find()) l.add(q.group(1));
            sprites.put(sm.group(1) != null ? sm.group(1) : sm.group(2), l);
        }
        Matcher m = Pattern.compile("props(?:\\.(\\w+)|\\[\"(\\w+)\"\\])\\s*=\\s*\\{(.*?)\\n\\}", Pattern.DOTALL).matcher(conf);
        while (m.find()) {
            String id = m.group(1) != null ? m.group(1) : m.group(2), b = m.group(3).replaceAll("(?m)^\\s*--.*$", "");
            List<String> spr = sprites.get(id);
            String veg = field(b, "vegetableName"), seed = first(b, "seedTypes");
            if (seed.isEmpty()) seed = field(b, "seedName");
            if (spr == null || spr.isEmpty() || veg.isEmpty() || seed.isEmpty()) continue;
            Set<Integer> bad = new HashSet<>();
            Matcher bm = Pattern.compile("badMonth\\s*=\\s*\\{([^}]*)\\}").matcher(b);
            if (bm.find()) for (String s : bm.group(1).split(",")) if (!s.isBlank()) bad.add(Integer.parseInt(s.trim()));
            Crop c = new Crop(id, veg, seed, num(b, "timeToGrow", 240f), (int) num(b, "harvestLevel", 5f), (int) num(b, "fullGrown", 6f), (int) num(b, "minVeg", 2f), (int) num(b, "maxVeg", 4f), spr, bad, b.contains("coldHardy = true"),
                    months(b, "sowMonth"), months(b, "bestMonth"), months(b, "riskMonth"));
            crops.put(id, c);
            bySeed.put(seed, c);
        }
    }
    private static String field(String b, String k) { Matcher m = Pattern.compile(k + "\\s*=\\s*\"([^\"]*)\"").matcher(b); return m.find() ? m.group(1) : ""; }
    private static String first(String b, String k) { Matcher m = Pattern.compile(k + "\\s*=\\s*\\{\\s*\"([^\"]*)\"").matcher(b); return m.find() ? m.group(1) : ""; }
    private static float num(String b, String k, float d) { Matcher m = Pattern.compile(k + "\\s*=\\s*([\\d.]+)").matcher(b); return m.find() ? Float.parseFloat(m.group(1)) : d; }

    /** Every picture the land might need, so it's ready before it's wanted. */
    Set<String> allSprites() {
        Set<String> s = new HashSet<>();
        for (Crop c : crops.values()) s.addAll(c.sprites);
        for (String[] a : TRAP_ART.values()) { s.add(a[0]); s.add(a[1]); }
        s.add("camping_01_6");
        return s;
    }
    String spriteOf(Plot p) {
        if (p.crop == null || p.stage < 0) return null;
        List<String> l = p.crop.sprites;
        return p.dead ? l.get(l.size() - 1) : l.get(Math.min(l.size() - 1, p.stage));
    }
    String spriteOf(Trap t) {
        String[] a = TRAP_ART.getOrDefault(t.item, TRAP_ART.get("Base.TrapBox"));
        return t.got != null ? a[1] : a[0];
    }
    boolean mature(Plot p) { return p.crop != null && !p.dead && p.stage >= p.crop.harvest; }

    void reset() { plots.clear(); traps.clear(); fires.clear(); searched.clear(); clock = 0f; busyDone = null; busyLabel = null; }

    /** Moves all of it on. */
    void tick(float hours, boolean rain, float air, int month, Inventory inv, boolean powerOn, Random rnd) {
        clock += hours;
        boolean changed = false;
        for (Plot p : plots) {
            if (rain) p.water = 1f; else p.water = Math.max(0f, p.water - 0.022f * hours);
            if (p.crop == null || p.dead) continue;
            float g = hours;
            if (p.water < 0.08f) { g = 0f; p.hp -= 1.2f * hours; }
            if (air < 0f && !p.crop.hardy) p.hp -= 6f * hours;
            if (p.crop.bad.contains(month + 1)) g *= 0.5f;
            if (p.crop.best.contains(month + 1)) g *= 1.5f;           // its best months
            if (p.offSeason) g *= 0.4f;                               // sown out of its season: it struggles
            if (p.fert > 0f) { g *= 1.3f; p.hp = Math.min(100f, p.hp + 0.6f * hours); p.fert = Math.max(0f, p.fert - hours / 72f); }
            // pests: likelier in its risky months and in sodden ground
            if (p.pest == 0 && !mature(p)) {
                float chance = 0.0015f * hours * (p.crop.risk.contains(month + 1) ? 4f : 1f) * (p.water > 0.9f ? 2f : 1f);
                if (rnd.nextFloat() < chance) { p.pest = 1 + rnd.nextInt(3); TestArea.menu.toast("Your " + p.crop.id + " has " + PESTS[p.pest] + "."); changed = true; }
            }
            if (p.pest > 0) { g *= 0.6f; p.hp -= 0.8f * hours; }
            // left standing ripe, it goes over and rots
            if (mature(p)) { p.over += hours; if (p.over > 96f) { p.dead = true; changed = true; TestArea.menu.toast("Your " + p.crop.id + " rotted where it stood."); } }
            // crops grow three times as fast as the game's numbers: a season in days
            p.grown += g * 3f;
            int st = Math.min(p.crop.harvest, (int) (p.grown / Math.max(1f, p.crop.hours) * p.crop.harvest));
            if (st != p.stage) { p.stage = st; changed = true; }
            if (p.hp <= 0f) { p.dead = true; changed = true; }
        }
        for (Trap t : traps) {
            if (t.got != null) continue;
            t.hours += hours;
            if (t.hours >= 6f) {
                t.hours = 0f;
                if (rnd.nextFloat() < 0.2f + 0.02f * TestArea.skills.of("Trapping")) {
                    String a = "Base." + ANIMALS[rnd.nextInt(ANIMALS.length)];
                    if (inv.items.containsKey(a)) { t.got = a; changed = true; }
                }
            }
        }
        for (Fire f : fires) {
            f.fuel -= hours * (rain ? 2f : 1f);
            if (f.fuel <= 0f) { fires.remove(f); TestArea.builtLit = -1f; TestArea.menu.toast("A fire has burned out."); }
        }
        // what's on the shelves ages too: slowly in a cold fridge, hardly at all frozen
        for (Inventory.Stack s : inv.carried) s.age += hours;
        for (Inventory.Box b : inv.boxes.values()) {
            float rate = b.label.contains("Freezer") ? (powerOn ? 0.03f : 1f) : b.label.contains("Fridge") ? (powerOn ? 0.25f : 1f) : 1f;
            for (Inventory.Stack s : b.items) s.age += hours * rate;
        }
        if (changed) TestArea.builtLit = -1f;
    }

    // ---------------------------------------------------------------- food
    static float fresh(Inventory.Item i) { return i.daysFresh * 24f; }
    static float rotten(Inventory.Item i) { return (i.daysRotten > 0f ? i.daysRotten : i.daysFresh * 1.6f) * 24f; }
    /** "fresh", "stale" or "rotten". Empty for food that keeps. */
    static String state(Inventory.Stack s) {
        if (!s.item.food() || s.item.daysFresh <= 0f) return "";
        return s.age > rotten(s.item) ? "rotten" : s.age > fresh(s.item) ? "stale" : "fresh";
    }
    static String label(Inventory.Stack s) {
        StringBuilder b = new StringBuilder();
        if (s.burnt) b.append("  (burnt)");
        else if (s.cooked) b.append(s.item.food() ? "  (cooked)" : "  (boiled)");
        if (!Float.isNaN(s.hungerSet)) b.append("  (feeds ").append(Math.round(-s.hungerSet)).append(")");
        String st = state(s);
        if (st.equals("stale") || st.equals("rotten")) b.append("  (").append(st).append(")");
        if (isBottle(s.item) && s.ammo > 0) b.append("  (water ").append(s.ammo).append(")");
        return b.toString();
    }
    static boolean isBottle(Inventory.Item i) { return i.id.equals("Base.WaterBottle") || i.id.equals("Base.PopBottle") || i.id.equals("Base.Bucket"); }

    /** A tin's contents, or null if this isn't a tin. */
    Inventory.Item tinned(Inventory inv, Inventory.Item i) {
        if (i.hunger != 0f) return null;
        for (String c : new String[]{i.id + "Open", i.id.replace("Tinned", "Open"), i.id.replace("Canned", "Open"), i.id.replace("TinnedSoup", "TinnedSoupOpen")}) {
            if (!c.equals(i.id) && inv.items.containsKey(c)) return inv.items.get(c);
        }
        return null;
    }
    static boolean hasOpener(Inventory inv) {
        for (Inventory.Stack s : inv.carried) if (s.item.id.contains("TinOpener") || s.item.tags.contains("canopener")) return true;
        return false;
    }

    /** How much good a mouthful does, with what it does to your stomach. */
    float eaten(Inventory.Stack s, Inventory inv, Random rnd) {
        Health h = TestArea.health;
        String st = state(s);
        float good = 1f;
        if (s.cooked) good *= 1.2f;
        if (s.burnt) { good *= 0.5f; TestArea.menu.toast("It tastes burnt."); }
        if (st.equals("stale")) { good *= 0.7f; if (rnd.nextFloat() < 0.25f) h.sick += 0.15f; }
        if (st.equals("rotten")) { good *= 0.4f; h.sick += 0.55f; }
        if (s.item.dangerousRaw && !s.cooked) { h.sick += 0.4f; TestArea.menu.toast("That should have been cooked first..."); }
        String bare = s.item.id.replace("Base.", "");
        if (BAD_WILD.contains(bare)) { h.sick += TestArea.skills.of("PlantScavenging") >= 4 ? 0.1f : 0.65f; TestArea.menu.toast("It tasted wrong."); }
        h.sick = Math.min(1f, h.sick);
        return good;
    }

    // ---------------------------------------------------------------- heat
    boolean heatNear(RiverMap map, float px, float pz, int level, boolean powerOn) {
        for (Fire f : fires) if (f.level == level && Math.hypot(f.x - px, f.z - pz) < 2.6f) return true;
        return map.heatWithin(px, pz, level, 1.7f, powerOn);
    }
    /** How much warmer it is here because of a fire. */
    float warmth(float px, float pz) {
        float w = 0f;
        for (Fire f : fires) w = Math.max(w, 14f * (1f - (float) Math.hypot(f.x - px, f.z - pz) / 5f));
        return Math.max(0f, w);
    }

    void cook(Inventory.Stack s, boolean powerOn) {
        if (!heatNear(TestArea.map, TestArea.px, TestArea.pz, TestArea.level, powerOn)) { TestArea.menu.toast("You need a working stove or a fire here."); return; }
        float secs = Math.max(2f, Math.min(9f, s.item.minutesCook / 4f));
        Sound.play("PZ_FoodSwoosh", 0.6f);
        busy(isBottle(s.item) ? "Boiling water" : "Cooking " + s.item.name, secs, () -> {
            s.cooked = true;
            TestArea.gain("Cooking", 3f);
            float burn = isBottle(s.item) ? 0f : Math.max(0f, 0.15f - 0.03f * TestArea.skills.of("Cooking"));
            if (TestArea.rnd.nextFloat() < burn) { s.burnt = true; TestArea.menu.toast("You burnt the " + s.item.name + "."); return; }
            TestArea.menu.toast(isBottle(s.item) ? "The water's safe to drink now." : "Cooked: " + s.item.name);
        });
    }

    void makeFire(Inventory inv, Inventory.Stack fuel) {
        Inventory.Stack starter = null;
        for (Inventory.Stack s : inv.carried) if (s.item.tags.contains("startfire")) starter = s;
        Fire near = null;
        for (Fire f : fires) if (Math.hypot(f.x - TestArea.px, f.z - TestArea.pz) < 2.6f) near = f;
        float give = fuel.item.id.equals("Base.Log") ? 5f : fuel.item.id.contains("Plank") ? 3f : 1.5f;
        if (near != null) { inv.carried.remove(fuel); near.fuel += give; TestArea.menu.toast("You fed the fire."); return; }
        if (starter == null) { TestArea.menu.toast("You need matches or a lighter."); return; }
        if (TestArea.map.inside(TestArea.px, TestArea.pz, TestArea.level)) { TestArea.menu.toast("Not indoors: you'd burn the place down."); return; }
        float x = (float) Math.floor(TestArea.px + TestArea.fx * 0.9f) + 0.5f, z = (float) Math.floor(TestArea.pz + TestArea.fz * 0.9f) + 0.5f;
        final Inventory.Stack burn = fuel;
        busy("Lighting a fire", 2.5f, () -> {
            inv.carried.remove(burn);
            Fire f = new Fire(); f.x = x; f.z = z; f.fuel = give; f.level = TestArea.level;
            fires.add(f);
            Sound.play("placeingCampfire", 0.7f);
            TestArea.builtLit = -1f;
        });
    }

    // ---------------------------------------------------------------- the ground
    Plot plotAt(float x, float z, float reach) {
        Plot best = null; double bd = reach;
        for (Plot p : plots) { double d = Math.hypot(p.x + 0.5f - x, p.z + 0.5f - z); if (d < bd) { bd = d; best = p; } }
        return best;
    }
    private static Inventory.Stack rod(Inventory inv) { for (Inventory.Stack s : inv.carried) if (s.item.tags.contains("fishingrod") || s.item.id.startsWith("Base.FishingRod")) return s; return null; }
    private static Inventory.Stack water(Inventory inv) { for (Inventory.Stack s : inv.carried) if (isBottle(s.item) && s.ammo > 0) return s; return null; }
    Trap trapAt(float x, float z) { for (Trap t : traps) if (Math.hypot(t.x + 0.5f - x, t.z + 0.5f - z) < 1.4f) return t; return null; }

    /** What the land key would do here, or null. */
    String prompt(RiverMap map, Inventory inv, float px, float pz, int level) {
        Plot p = plotAt(px, pz, 1.4f);
        if (p != null) {
            if (p.crop == null) return "Empty plot: right-click seeds in the inventory to plant";
            if (p.dead) return "Dead " + p.crop.id + ": clear it";
            if (mature(p)) return "Harvest " + p.crop.id + (p.over > 48f ? " (going over!)" : "");
            if (p.pest > 0 && sprayFor(inv, p.pest) != null) return "Spray the " + PESTS[p.pest] + " on the " + p.crop.id;
            int month = TestArea.world.date(TestArea.dayNumber)[0] + 1;
            String season = p.offSeason ? ", out of season" : p.crop.best.contains(month) ? ", best season" : "";
            return String.format("Water %s (%d%% grown, soil %s, health %d%%%s%s%s)", p.crop.id, Math.round(100f * p.stage / Math.max(1, p.crop.harvest)),
                    p.water < 0.2f ? "dry" : p.water > 0.9f ? "sodden" : "damp", Math.round(p.hp), p.pest > 0 ? ", " + PESTS[p.pest] + "!" : "", p.fert > 0f ? ", fed" : "", season);
        }
        Trap t = trapAt(px, pz);
        if (t != null) return t.got != null ? "Take what's in the trap" : "Pick up the trap";
        if (level != 0) return null;
        if (rod(inv) != null && map.waterWithin(px, pz, 0, 3.5f)) return "Fish";
        if (!map.inside(px, pz, 0) && map.surfaceAt((int) Math.floor(px), (int) Math.floor(pz), 0) == 0) return "Search the ground";
        return null;
    }

    void act(RiverMap map, Inventory inv, float px, float pz, int level, Random rnd) {
        Plot p = plotAt(px, pz, 1.4f);
        if (p != null) {
            if (p.crop == null) { TestArea.menu.toast("Right-click some seeds in your inventory to plant here."); return; }
            final Plot plot = p;
            if (p.dead) { busy("Clearing the plot", 2f, () -> { plot.crop = null; plot.dead = false; plot.grown = 0f; plot.hp = 100f; plot.stage = -1; TestArea.builtLit = -1f; }); return; }
            if (mature(p)) {
                busy("Harvesting " + p.crop.id, 2.5f, () -> {
                    int n = plot.crop.minV + rnd.nextInt(Math.max(1, plot.crop.maxV - plot.crop.minV + 1)) + TestArea.skills.of("Farming") / 3;
                    if (plot.hp < 50f) n = Math.max(1, n / 2);
                    for (int i = 0; i < n; i++) if (inv.items.containsKey(plot.crop.veg)) inv.carried.add(new Inventory.Stack(inv.items.get(plot.crop.veg)));
                    int seeds = 1 + rnd.nextInt(3);
                    if (inv.items.containsKey(plot.crop.seed)) for (int i = 0; i < seeds; i++) inv.carried.add(new Inventory.Stack(inv.items.get(plot.crop.seed)));
                    TestArea.gain("Farming", 12f);
                    TestArea.menu.toast("You picked " + n + " and saved " + seeds + " seeds.");
                    plot.crop = null; plot.grown = 0f; plot.hp = 100f; plot.stage = -1;
                    TestArea.builtLit = -1f;
                });
                return;
            }
            if (p.pest > 0) {
                Inventory.Stack spray = sprayFor(inv, p.pest);
                if (spray != null) {
                    busy("Spraying the " + PESTS[p.pest], 2.5f, () -> { plot.pest = 0; TestArea.gain("Farming", 5f); TestArea.menu.toast("The " + plot.crop.id + " is clear of pests."); if (rnd.nextFloat() < 0.25f) { inv.carried.remove(spray); if (inv.items.containsKey("Base.GardeningSprayEmpty")) inv.carried.add(new Inventory.Stack(inv.items.get("Base.GardeningSprayEmpty"))); } });
                    return;
                }
            }
            Inventory.Stack w = water(inv);
            if (w == null) { TestArea.menu.toast("You need a bottle or bucket of water. Fill it at a tap or river with " + Controls.of("drink") + "."); return; }
            w.ammo--;
            p.water = 1f;
            Sound.play("PZ_GetWater", 0.5f);
            TestArea.gain("Farming", 2f);
            TestArea.menu.toast("You watered the " + p.crop.id + ".");
            return;
        }
        Trap t = trapAt(px, pz);
        if (t != null) {
            if (t.got != null) { inv.carried.add(new Inventory.Stack(inv.items.get(t.got))); TestArea.menu.toast("You caught: " + inv.items.get(t.got).name); t.got = null; TestArea.gain("Trapping", 10f); }
            else { traps.remove(t); if (inv.items.containsKey(t.item)) inv.carried.add(new Inventory.Stack(inv.items.get(t.item))); }
            TestArea.builtLit = -1f;
            return;
        }
        if (level != 0) return;
        if (rod(inv) != null && map.waterWithin(px, pz, 0, 3.5f)) {
            float secs = 6f + rnd.nextFloat() * 8f;
            Sound.play("fishingline", 0.5f);
            busy("Fishing", secs, () -> {
                float chance = 0.55f + 0.04f * TestArea.skills.of("Fishing");
                TestArea.gain("Fishing", 4f);
                if (rnd.nextFloat() > chance) { TestArea.menu.toast("Nothing took the bait."); return; }
                String f = "Base." + FISH[rnd.nextInt(FISH.length)];
                if (!inv.items.containsKey(f)) f = "Base.Bluegill";
                inv.carried.add(new Inventory.Stack(inv.items.get(f)));
                Sound.play("getFish", 0.6f);
                TestArea.menu.toast("You caught a " + inv.items.get(f).name + "!");
            });
            return;
        }
        if (map.inside(px, pz, 0) || map.surfaceAt((int) Math.floor(px), (int) Math.floor(pz), 0) != 0) return;
        String key = Math.floorDiv((int) px, 12) + "," + Math.floorDiv((int) pz, 12);
        Sound.any("bushes", 3, 1, 0.5f);
        busy("Searching the ground", 3f, () -> {
            Float last = searched.get(key);
            if (last != null && clock - last < 24f) { TestArea.menu.toast("You've picked this patch clean for now."); return; }
            searched.put(key, clock);
            TestArea.gain("PlantScavenging", 3f);
            int finds = rnd.nextFloat() < 0.7f + 0.03f * TestArea.skills.of("PlantScavenging") ? 1 + rnd.nextInt(3) : 0;
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < finds; i++) {
                String f = "Base." + FORAGE[rnd.nextInt(FORAGE.length)];
                if (!inv.items.containsKey(f)) continue;
                inv.carried.add(new Inventory.Stack(inv.items.get(f)));
                b.append(b.length() == 0 ? "" : ", ").append(inv.items.get(f).name);
            }
            TestArea.menu.toast(b.length() == 0 ? "You found nothing useful." : "You found: " + b);
        });
    }

    /** Turns the ground over where you stand, ready for seeds. */
    void dig(RiverMap map) {
        float px = TestArea.px, pz = TestArea.pz;
        int x = (int) Math.floor(px), z = (int) Math.floor(pz);
        if (TestArea.level != 0 || map.inside(px, pz, 0)) { TestArea.menu.toast("You can only dig outside."); return; }
        if (map.surfaceAt(x, z, 0) != 0) { TestArea.menu.toast("You can only dig bare ground or grass."); return; }
        for (Plot p : plots) if (p.x == x && p.z == z) { TestArea.menu.toast("There's already a plot here."); return; }
        Sound.play("shoveling", 0.7f);
        busy("Digging", 3f, () -> {
            Plot p = new Plot(); p.x = x; p.z = z;
            plots.add(p);
            TestArea.gain("Farming", 2f);
            TestArea.builtLit = -1f;
        });
    }
    void plant(Inventory inv, Inventory.Stack seed) {
        Crop c = bySeed.get(seed.item.id);
        if (c == null) { TestArea.menu.toast("Cairn doesn't know how to grow that yet."); return; }
        Plot best = null; double bd = 2.2f;
        for (Plot p : plots) { double d = Math.hypot(p.x + 0.5f - TestArea.px, p.z + 0.5f - TestArea.pz); if (p.crop == null && d < bd) { bd = d; best = p; } }
        if (best == null) { TestArea.menu.toast("Dig a plot first: right-click a shovel, trowel or hoe."); return; }
        inv.carried.remove(seed);
        best.crop = c; best.grown = 0f; best.hp = 100f; best.dead = false; best.stage = 0; best.pest = 0; best.over = 0f;
        int month = TestArea.world.date(TestArea.dayNumber)[0] + 1;
        best.offSeason = !c.sow.isEmpty() && !c.sow.contains(month);
        if (best.offSeason) TestArea.menu.toast(c.id + " isn't sown this month: it'll struggle. (Sow it in months " + c.sow + ".)");
        TestArea.gain("Farming", 2f);
        TestArea.builtLit = -1f;
    }
    /** Feeds the nearest crop: fertiliser or compost. */
    void fertilize(Inventory inv, Inventory.Stack st) {
        Plot p = plotAt(TestArea.px, TestArea.pz, 2.2f);
        if (p == null || p.crop == null || p.dead) { TestArea.menu.toast("Stand by a growing crop to feed it."); return; }
        if (p.fert > 0.5f) { TestArea.menu.toast("The soil's still rich from last time."); return; }
        busy("Feeding the " + p.crop.id, 2f, () -> {
            inv.carried.remove(st);
            p.fert = 1f;
            TestArea.gain("Farming", 4f);
            TestArea.menu.toast("You worked the " + st.item.name + " into the soil.");
        });
    }
    Inventory.Stack sprayFor(Inventory inv, int pest) {
        for (Inventory.Stack s : inv.carried) if (s.item.id.equals(PEST_CURE[pest]) || s.item.id.equals("Base.KnapsackSprayer")) return s;
        return null;
    }
    static boolean isFertilizer(Inventory.Item i) { return i.id.equals("Base.Fertilizer") || i.id.equals("Base.CompostBag"); }

    void setTrap(Inventory inv, Inventory.Stack st) {
        if (TestArea.map.inside(TestArea.px, TestArea.pz, TestArea.level)) { TestArea.menu.toast("Animals won't come indoors."); return; }
        inv.carried.remove(st);
        Trap t = new Trap(); t.x = (int) Math.floor(TestArea.px); t.z = (int) Math.floor(TestArea.pz); t.item = st.item.id;
        traps.add(t);
        TestArea.builtLit = -1f;
    }

    // ---------------------------------------------------------------- saves
    void save(Properties p) {
        StringBuilder a = new StringBuilder();
        for (Plot q : plots) a.append(a.length() == 0 ? "" : ";").append(q.x).append(',').append(q.z).append(',').append(q.crop == null ? "-" : q.crop.id).append(',').append(q.grown).append(',').append(q.water).append(',').append(q.hp).append(',').append(q.dead).append(',').append(q.stage)
                .append(',').append(q.pest).append(',').append(q.fert).append(',').append(q.over).append(',').append(q.offSeason);
        p.setProperty("land.plots", a.toString());
        StringBuilder b = new StringBuilder();
        for (Trap t : traps) b.append(b.length() == 0 ? "" : ";").append(t.x).append(',').append(t.z).append(',').append(t.item).append(',').append(t.hours).append(',').append(t.got == null ? "-" : t.got);
        p.setProperty("land.traps", b.toString());
        StringBuilder c = new StringBuilder();
        for (Fire f : fires) if (!f.wild) c.append(c.length() == 0 ? "" : ";").append(f.x).append(',').append(f.z).append(',').append(f.fuel).append(',').append(f.level);
        p.setProperty("land.fires", c.toString());
        p.setProperty("land.clock", String.valueOf(clock));
    }
    void load(Properties p) {
        reset();
        clock = Float.parseFloat(p.getProperty("land.clock", "0"));
        for (String s : p.getProperty("land.plots", "").split(";")) {
            String[] a = s.split(",");
            if (a.length < 8) continue;
            Plot q = new Plot(); q.x = Integer.parseInt(a[0]); q.z = Integer.parseInt(a[1]); q.crop = crops.get(a[2]); q.grown = Float.parseFloat(a[3]); q.water = Float.parseFloat(a[4]); q.hp = Float.parseFloat(a[5]); q.dead = Boolean.parseBoolean(a[6]); q.stage = Integer.parseInt(a[7]);
            if (a.length >= 12) { q.pest = Integer.parseInt(a[8]); q.fert = Float.parseFloat(a[9]); q.over = Float.parseFloat(a[10]); q.offSeason = Boolean.parseBoolean(a[11]); }
            plots.add(q);
        }
        for (String s : p.getProperty("land.traps", "").split(";")) {
            String[] a = s.split(",");
            if (a.length < 5) continue;
            Trap t = new Trap(); t.x = Integer.parseInt(a[0]); t.z = Integer.parseInt(a[1]); t.item = a[2]; t.hours = Float.parseFloat(a[3]); t.got = a[4].equals("-") ? null : a[4];
            traps.add(t);
        }
        for (String s : p.getProperty("land.fires", "").split(";")) {
            String[] a = s.split(",");
            if (a.length < 4) continue;
            Fire f = new Fire(); f.x = Float.parseFloat(a[0]); f.z = Float.parseFloat(a[1]); f.fuel = Float.parseFloat(a[2]); f.level = Integer.parseInt(a[3]);
            fires.add(f);
        }
    }
}

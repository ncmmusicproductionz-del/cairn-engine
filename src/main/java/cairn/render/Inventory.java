package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.opengl.GL11.*;

/**
 * Items, loot and the inventory screen. Item stats and loot tables are read from the player's game
 * files at run time; the rules that use them are Cairn's own.
 */
final class Inventory {
    // ---------------------------------------------------------------- items
    static final class Item {
        String id, name, icon = "", category = "", type = "";
        String weaponSprite = "", tags = "", categories = "", worldModel = "", ammoType = "", reloadKind = "";
        /** Which dishes it can go into, and how much: the game's EvolvedRecipe ("Soup:3;Stew:3"). */
        String evolved = "";
        /** The game's SwingAnim for it (Bat, Heavy, Stab, Spear, Handgun, Rifle, Throw...): which attack animations it uses. */
        String swingAnim = "";
        boolean ranged, autoFire, cookable, dangerousRaw;
        /** Guns this takes as a magazine (ids like "Base.Pistol3"); empty for anything that isn't a magazine. */
        java.util.List<String> gunTypes = new java.util.ArrayList<>();
        boolean magazine() { return !ranged && !gunTypes.isEmpty() && clip > 0; }
        float daysFresh, daysRotten, minutesCook = 20f;
        int clip, count = 1;
        float hitChance = 50f, soundRadius = 40f, recoil = 15f;
        float insulation;
        boolean canBarricade;
        boolean canBandage;
        float weight = 0.1f, hunger, thirst, minDmg, maxDmg, range, swing = 3f, crit, critMul = 2f;
        int condMax, condChance;
        String clothing = "", location = "";
        float bite, scratch, run = 1f, capacity, reduction;
        String skillTrained = "", teaches = "", worldSprite = ""; int lvlTrained, levelsTrained, pages;
        boolean wearable() { return !location.isEmpty(); }
        boolean weapon() { return type.endsWith("weapon") && maxDmg > 0f; }
        boolean food() { return type.endsWith("food"); }
    }
    /** One thing in a container. Condition only matters for weapons. */
    static final class Stack {
        final Item item; int cond;
        int variant = -1;          // which of the item's looks
        float[] tint;
        int ammo;
        float age;           // game hours since it was fresh
        boolean cooked;
        /** A dish: how much it feeds (NaN: the item's own number), what went into it, and whether it was burnt. */
        float hungerSet = Float.NaN;
        String parts = "";
        boolean burnt;
        float wx = Float.NaN, wz, wyaw;     // where it lies, when placed by hand
        Stack(Item i) { item = i; cond = i.condMax; }
    }
    /** Anything that holds things: a fridge, a pile on the floor, a body. */
    static final class Box {
        final String key, label; final float capacity; final List<Stack> items = new ArrayList<>();
        Box(String key, String label, float capacity) { this.key = key; this.label = label; this.capacity = capacity; }
        float weight() { float w = 0; for (Stack s : items) w += s.item.weight; return w; }
    }

    final Map<String, Item> items = new HashMap<>();
    final Map<String, Object> procedural, rooms;
    final Random rnd = new Random();
    final GameMenu menu;
    final RiverMap map;

    final List<Stack> carried = new ArrayList<>();
    Stack equipped;
    final List<Stack> worn = new ArrayList<>();
    boolean female, lookChanged = true;
    final Map<String, Box> boxes = new HashMap<>();
    final List<float[]> corpses = new ArrayList<>();    // x, z, yaw, look
    final Map<Integer, String> corpseKeys = new HashMap<>();
    static final float CARRY_LIMIT = 15f;

    boolean open;
    private float scrollL, scrollR;
    private int activeBox;
    private List<Box> near = new ArrayList<>();
    Stack menuFor;
    /** What mods offer for menuFor (asked once when the menu opens). */
    private Stack modActsFor;
    private List<ItemActions.Action> modActs = new ArrayList<>();
    private float menuX, menuY;
    String prompt;
    int[] nearestTile;
    Box nearestBox;
    float[] food = {0f, 0f};     // eaten so far (hunger, thirst): used by the survival system when it arrives

    Inventory(Path media, GameMenu menu, RiverMap map) throws Exception {
        this.menu = menu;
        this.map = map;
        readItems(media);
        procedural = table(Mods.over(media, "lua/server/Items/ProceduralDistributions.lua"), "ProceduralDistributions.list");
        rooms = table(Mods.over(media, "lua/server/Items/Distributions.lua"), "local distributionTable");
        System.out.printf("items: %d, loot tables: %d, room types: %d%n", items.size() / 2, procedural.size(), rooms.size());
    }

    private static float num(String body, String key, float fallback) {
        Matcher m = Pattern.compile("(?m)^\\s*" + key + "\\s*=\\s*(-?[\\d.]+)").matcher(body);
        return m.find() ? Float.parseFloat(m.group(1)) : fallback;
    }
    private static String word(String body, String key) {
        Matcher m = Pattern.compile("(?m)^\\s*" + key + "\\s*=\\s*([^,\\r\\n]+)").matcher(body);
        return m.find() ? m.group(1).trim() : "";
    }

    private void readItems(Path media) throws Exception {
        String tr = Files.readString(Mods.over(media, "lua/shared/Translate/EN/ItemName.json"), StandardCharsets.UTF_8);
        Map<String, String> names = new HashMap<>();
        Matcher t = Pattern.compile("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]++|\\\\.)*+)\"").matcher(tr);
        while (t.find()) names.put(t.group(1), t.group(2));
        // the brace on its own line (the game's scripts) or on the item's line (many mods')
        Pattern block = Pattern.compile("(?m)^\\s*item\\s+(\\w+)\\s*(?:\\r?\\n\\s*)?\\{(.*?)\\r?\\n\\s*\\}", Pattern.DOTALL);
        List<Path> itemFiles;
        try (var st0 = Files.list(media.resolve("scripts/generated/items"))) { itemFiles = new ArrayList<>(st0.toList()); }
        itemFiles.addAll(Mods.scriptFiles());
        {
            for (Path f : itemFiles) {
                if (!f.toString().endsWith(".txt")) continue;
                String text = Files.readString(f, StandardCharsets.UTF_8);
                // which module each part of the file is in (module Base { ... }, module ZombieBuddy { ... })
                List<Integer> at = new ArrayList<>(); List<String> mods = new ArrayList<>();
                Matcher mm = Pattern.compile("(?m)^\\s*module\\s+(\\w+)").matcher(text);
                while (mm.find()) { at.add(mm.start()); mods.add(mm.group(1)); }
                Matcher m = block.matcher(text);
                while (m.find()) {
                    Item i = new Item();
                    String body = m.group(2), bare = m.group(1);
                    String module = "Base";
                    for (int k = 0; k < at.size(); k++) if (at.get(k) < m.start()) module = mods.get(k);
                    i.id = module + "." + bare;
                    String shown = word(body, "DisplayName");
                    String named = names.get(i.id);
                    if (named == null) named = Texts.get(i.id);
                    if (named == null) named = Texts.get("ItemName_" + i.id);
                    i.name = named != null ? named : shown.isEmpty() ? bare.replace('_', ' ') : shown;
                    i.icon = word(body, "Icon");
                    if (i.icon.isEmpty()) { String many = word(body, "IconsForTexture"); if (!many.isEmpty()) i.icon = many.split(";")[0]; }
                    i.category = word(body, "DisplayCategory");
                    i.swingAnim = word(body, "SwingAnim");
                    i.type = word(body, "ItemType");
                    i.weight = num(body, "Weight", 0.1f);
                    i.weaponSprite = word(body, "WeaponSprite");
                    i.skillTrained = word(body, "SkillTrained");
                    try { i.lvlTrained = Integer.parseInt(word(body, "LvlSkillTrained").isEmpty() ? "0" : word(body, "LvlSkillTrained")); i.levelsTrained = Integer.parseInt(word(body, "NumLevelsTrained").isEmpty() ? "0" : word(body, "NumLevelsTrained")); i.pages = Integer.parseInt(word(body, "NumberOfPages").isEmpty() ? "0" : word(body, "NumberOfPages")); } catch (NumberFormatException e) { }
                    i.teaches = word(body, "TeachedRecipes");
                    i.worldSprite = word(body, "WorldObjectSprite");
                    if (i.weaponSprite.isEmpty()) { String many = word(body, "WeaponSpritesByIndex"); if (!many.isEmpty()) i.weaponSprite = many.split(";")[0].trim(); }
                    i.tags = word(body, "Tags");
                    i.daysFresh = num(body, "DaysFresh", 0f);
                    i.daysRotten = num(body, "DaysTotallyRotten", 0f);
                    i.cookable = word(body, "IsCookable").equalsIgnoreCase("true");
                    i.minutesCook = num(body, "MinutesToCook", 20f);
                    i.evolved = word(body, "EvolvedRecipe");
                    i.dangerousRaw = word(body, "DangerousUncooked").equalsIgnoreCase("true");
                    i.worldModel = word(body, "WorldStaticModel");
                    if (i.worldModel.isEmpty()) i.worldModel = word(body, "StaticModel");
                    if (i.worldModel.isEmpty()) { String many = word(body, "WorldStaticModelsByIndex"); if (!many.isEmpty()) i.worldModel = many.split(";")[0].trim(); }
                    if (i.worldModel.isEmpty()) { String many = word(body, "StaticModelsByIndex"); if (!many.isEmpty()) i.worldModel = many.split(";")[0].trim(); }
                    i.ranged = word(body, "Ranged").equalsIgnoreCase("true");
                    i.ammoType = word(body, "AmmoType");
                    i.clip = (int) Math.max(num(body, "MaxAmmo", 0f), 0f);
                    for (String g : word(body, "GunType").split(";")) if (!g.isBlank()) i.gunTypes.add(g.trim().replace("base:", "Base."));
                    i.hitChance = num(body, "HitChance", 50f);
                    i.soundRadius = num(body, "SoundRadius", 40f);
                    i.recoil = num(body, "RecoilDelay", 15f);
                    i.autoFire = word(body, "FireMode").equalsIgnoreCase("Auto");
                    i.count = (int) num(body, "count", 1f);
                    i.reloadKind = word(body, "WeaponReloadType");
                    i.categories = word(body, "Categories");
                    i.insulation = num(body, "Insulation", 0f);
                    i.canBarricade = word(body, "CanBarricade").equalsIgnoreCase("true");
                    i.canBandage = word(body, "CanBandage").equalsIgnoreCase("true");
                    i.hunger = num(body, "HungerChange", 0f);
                    i.thirst = num(body, "ThirstChange", 0f);
                    i.minDmg = num(body, "MinDamage", 0f);
                    i.maxDmg = num(body, "MaxDamage", 0f);
                    i.range = num(body, "MaxRange", 0f);
                    i.swing = num(body, "MinimumSwingtime", 3f);
                    i.crit = num(body, "CriticalChance", 20f);
                    i.critMul = num(body, "CritDmgMultiplier", 2f);
                    i.condMax = (int) num(body, "ConditionMax", 0f);
                    i.condChance = (int) num(body, "ConditionLowerChanceOneIn", 0f);
                    i.clothing = word(body, "ClothingItem");
                    i.location = word(body, "BodyLocation");
                    if (i.location.isEmpty()) i.location = word(body, "CanBeEquipped");
                    i.bite = num(body, "BiteDefense", 0f);
                    i.scratch = num(body, "ScratchDefense", 0f);
                    i.run = num(body, "RunSpeedModifier", 1f);
                    i.capacity = num(body, "Capacity", 0f);
                    i.reduction = num(body, "WeightReduction", 0f);
                    items.put(i.id, i);
                    items.put(bare, i);
                }
            }
        }
    }

    // ---------------------------------------------------------------- a small reader for the game's Lua data tables
    private static final class Lua {
        final String s; int p;
        Lua(String s, int p) { this.s = s; this.p = p; }
        void skip() {
            while (p < s.length()) {
                char c = s.charAt(p);
                if (Character.isWhitespace(c)) p++;
                else if (c == '-' && s.startsWith("--", p)) {
                    if (s.startsWith("--[[", p)) { int e = s.indexOf("]]", p); p = e < 0 ? s.length() : e + 2; }
                    else { int e = s.indexOf('\n', p); p = e < 0 ? s.length() : e + 1; }
                } else break;
            }
        }
        Object value() {
            skip();
            char c = s.charAt(p);
            if (c == '{') return tableValue();
            if (c == '"' || c == '\'') {
                int e = p + 1;
                while (s.charAt(e) != c) { if (s.charAt(e) == '\\') e++; e++; }
                String v = s.substring(p + 1, e);
                p = e + 1;
                return v;
            }
            int b = p;
            while (p < s.length() && ",}".indexOf(s.charAt(p)) < 0 && !s.startsWith("--", p)) {
                if (s.charAt(p) == '(' || s.charAt(p) == '{') { skipBalanced(); continue; }
                p++;
            }
            String w = s.substring(b, p).trim();
            if (w.equals("true")) return Boolean.TRUE;
            if (w.equals("false")) return Boolean.FALSE;
            try { return Double.valueOf(w); } catch (NumberFormatException e) { return null; }
        }
        private void skipBalanced() {
            char o = s.charAt(p), cl = o == '(' ? ')' : '}';
            int d = 0;
            do { char c = s.charAt(p++); if (c == o) d++; else if (c == cl) d--; } while (d > 0 && p < s.length());
        }
        /** Table: named entries by name, array entries under their position as "#0", "#1"... */
        Map<String, Object> tableValue() {
            Map<String, Object> t = new LinkedHashMap<>();
            p++;
            int index = 0;
            while (true) {
                skip();
                if (p >= s.length()) return t;
                char c = s.charAt(p);
                if (c == '}') { p++; return t; }
                if (c == ',' || c == ';') { p++; continue; }
                String key = null;
                if (Character.isLetter(c) || c == '_') {
                    int e = p;
                    while (e < s.length() && (Character.isLetterOrDigit(s.charAt(e)) || s.charAt(e) == '_')) e++;
                    int a = e;
                    while (a < s.length() && Character.isWhitespace(s.charAt(a))) a++;
                    if (a < s.length() && s.charAt(a) == '=' && s.charAt(a + 1) != '=') { key = s.substring(p, e); p = a + 1; }
                } else if (c == '[') {
                    int e = s.indexOf(']', p);
                    key = s.substring(p + 1, e).trim().replace("\"", "").replace("'", "");
                    p = s.indexOf('=', e) + 1;
                }
                Object v = value();
                if (key == null) key = "#" + index++;
                if (v != null) t.put(key, v);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> table(Path file, String marker) throws Exception {
        String s = Files.readString(file, StandardCharsets.UTF_8);
        int i = s.indexOf(marker);
        if (i < 0) return new HashMap<>();
        i = s.indexOf('{', i);
        return (Map<String, Object>) new Lua(s, i).value();
    }

    // ---------------------------------------------------------------- loot
    @SuppressWarnings("unchecked")
    private static Map<String, Object> sub(Map<String, Object> t, String k) {
        Object o = t == null ? null : t.get(k);
        return o instanceof Map ? (Map<String, Object>) o : null;
    }
    private static double dbl(Map<String, Object> t, String k, double d) {
        Object o = t.get(k);
        return o instanceof Double v ? v : d;
    }

    /** Rolls one table's list: each entry is an item name followed by how likely it is. */
    private void roll(Map<String, Object> t, Box box, double luck) {
        Map<String, Object> list = sub(t, "items");
        if (list == null) return;
        int rolls = (int) dbl(t, "rolls", 1);
        for (int r = 0; r < rolls; r++) {
            for (int i = 0; i + 1 < list.size() + 1; i += 2) {
                Object name = list.get("#" + i), w = list.get("#" + (i + 1));
                if (!(name instanceof String n) || !(w instanceof Double weight)) continue;
                if (rnd.nextDouble() * 100.0 < weight * luck) {
                    Item it = items.get(n);
                    if (it != null && box.weight() + it.weight <= box.capacity) box.items.add(new Stack(it));
                }
            }
        }
    }

    /** Fills a container the way its room and type say: a room's own table, else the "all" table. */
    void fill(Box box, String room, String type, String tile) {
        Map<String, Object> t = sub(sub(rooms, room), type);
        if (t == null) t = sub(sub(rooms, "all"), type);
        if (t == null) return;
        double luck = 0.6 * TestArea.lootFactor;
        if (Boolean.TRUE.equals(t.get("procedural"))) {
            Map<String, Object> procs = sub(t, "procList");
            if (procs == null) return;
            List<Map<String, Object>> options = new ArrayList<>();
            double total = 0;
            for (Object o : procs.values()) {
                if (!(o instanceof Map)) continue;
                @SuppressWarnings("unchecked") Map<String, Object> pl = (Map<String, Object>) o;
                Object force = pl.get("forceForTiles");
                if (force instanceof String f && tile != null && Arrays.asList(f.split(";")).contains(tile)) { roll(sub(procedural, (String) pl.get("name")), box, luck); return; }
                if (force == null) { options.add(pl); total += dbl(pl, "weightChance", 50); }
            }
            double pick = rnd.nextDouble() * total;
            for (Map<String, Object> pl : options) {
                pick -= dbl(pl, "weightChance", 50);
                if (pick <= 0) { roll(sub(procedural, (String) pl.get("name")), box, luck); return; }
            }
        } else roll(t, box, luck);
    }

    float carriedWeight() { float w = 0; for (Stack s : carried) w += s.item.weight * (s == equipped || worn.contains(s) ? 0.3f : 1f); return w; }
    /** What you can carry: a worn bag adds room, by its size and how well it spreads the load. */
    float carryLimit() { float l = CARRY_LIMIT + TestArea.skills.carry(); for (Stack s : worn) l += s.item.capacity * s.item.reduction / 100f; return l; }
    /** Carrying more than you can manage slows you down, and so does heavy clothing. */
    float speedFactor() {
        float over = carriedWeight() / carryLimit();
        float f = over <= 1f ? 1f : Math.max(0.35f, 1f - (over - 1f) * 0.9f);
        for (Stack s : worn) f *= s.item.run;
        return f;
    }
    /** Share of a zombie's damage your clothes stop: the game's numbers, added up by Cairn's own simple rule. */
    void dropAt(Stack st, float x, float z, int lv) { st.wx = x; st.wz = z; st.wyaw = 0f; floorBox((int) Math.floor(x), (int) Math.floor(z), lv).items.add(st); }
    boolean lyingContains(Stack st) { for (Box b : boxes.values()) if (b.key.startsWith("g") && b.items.contains(st)) return true; return false; }
    Stack lyingNear(String id, float x, float z, float r) {
        Stack[] got = {null};
        lying(x, z, r + 1f, o -> { Stack s0 = (Stack) o[3]; if (got[0] == null && s0.item.id.equals(id) && Math.hypot((Float) o[0] - x, (Float) o[1] - z) < r) got[0] = s0; });
        return got[0];
    }
    /** Things lying on the floors around a point: {x, z, height, stack}. */
    void lying(float px, float pz, float range, java.util.function.Consumer<Object[]> out) {
        for (Box b : boxes.values()) {
            if (!b.key.startsWith("g") || b.items.isEmpty()) continue;
            String[] c = b.key.substring(1).split(",");
            int x = Integer.parseInt(c[0]), z = Integer.parseInt(c[1]), lv = c.length > 2 ? Integer.parseInt(c[2]) : 0;
            if (Math.abs(x - px) > range || Math.abs(z - pz) > range) continue;
            int n = 0;
            for (Stack s : b.items) {
                float wx = s.wx, wz = s.wz, yaw = s.wyaw;
                if (Float.isNaN(wx)) {
                    int spot = n % 9;
                    wx = x + 0.2f + (spot % 3) * 0.3f; wz = z + 0.2f + (spot / 3) * 0.3f;
                    yaw = (x * 13 + z * 7 + n * 53) % 360 * 0.01745f;
                }
                out.accept(new Object[]{wx, wz, lv + 0f, s, yaw});
                n++;
            }
        }
    }

    float insulation() { float n = 0f; for (Stack s : worn) n += s.item.insulation; return Math.min(1.2f, n); }
    float protection() {
        float p = TestArea.skills.toughness();
        for (Stack s : worn) p += (s.item.bite + s.item.scratch) * 0.5f / 100f;
        return Math.max(0f, Math.min(0.75f, p));
    }

    // ---------------------------------------------------------------- clothing files
    /** What the game's clothing file says about one item. */
    static final class ClothingDef {
        String male = "", female = "", bone = "";
        boolean isStatic, tint, hue;
        final List<String> textures = new ArrayList<>(), bases = new ArrayList<>();
    }
    private final Map<String, ClothingDef> clothingDefs = new HashMap<>();
    Path clothingDir;

    private static String xml(String s, String tag) {
        Matcher m = Pattern.compile("<" + tag + ">([^<]*)</" + tag + ">").matcher(s);
        return m.find() ? m.group(1).trim() : "";
    }
    ClothingDef clothing(String name) {
        return clothingDefs.computeIfAbsent(name, n -> {
            ClothingDef d = new ClothingDef();
            try {
                Path f = clothingDir.resolve(n + ".xml");
                if (!Files.isRegularFile(f)) return d;
                String x = Files.readString(f, StandardCharsets.UTF_8);
                d.male = xml(x, "m_MaleModel"); d.female = xml(x, "m_FemaleModel"); d.bone = xml(x, "m_AttachBone");
                d.isStatic = xml(x, "m_Static").equals("true"); d.tint = xml(x, "m_AllowRandomTint").equals("true"); d.hue = xml(x, "m_AllowRandomHue").equals("true");
                if (d.male.equals("null")) d.male = "";
                if (d.female.equals("null")) d.female = "";
                Matcher m = Pattern.compile("<textureChoices>([^<]*)</textureChoices>").matcher(x);
                while (m.find()) d.textures.add(m.group(1).trim().replace('\\', '/'));
                m = Pattern.compile("<m_BaseTextures>([^<]*)</m_BaseTextures>").matcher(x);
                while (m.find()) d.bases.add(m.group(1).trim().replace('\\', '/'));
            } catch (Exception e) {
                System.out.println("clothing file not read: " + n + ": " + e);
            }
            return d;
        });
    }
    /** Fixes an item's look the first time it's worn: which colour choice, and a tint if it takes one. */
    void prepare(Stack s) {
        ClothingDef d = clothing(s.item.clothing);
        int choices = Math.max(d.textures.size(), d.bases.size());
        if (s.variant < 0) s.variant = choices == 0 ? 0 : rnd.nextInt(choices);
        if (s.tint == null && (d.tint || d.hue)) { float a = 0.35f + rnd.nextFloat() * 0.65f, b = 0.35f + rnd.nextFloat() * 0.65f, c = 0.35f + rnd.nextFloat() * 0.65f; s.tint = new float[]{a, b, c}; }
    }
    void wear(Stack s) {
        if (worn.contains(s)) { worn.remove(s); menu.toast("Took off: " + s.item.name); lookChanged = true; Mods.clothingUpdated(); return; }
        for (Stack o : new ArrayList<>(worn)) if (o.item.location.equals(s.item.location)) worn.remove(o);
        if (equipped == s) equipped = null;
        prepare(s);
        worn.add(s);
        lookChanged = true;
        Mods.clothingUpdated();
        menu.toast("Wearing: " + s.item.name);
    }
    /** Starts you dressed, in clothes that are real items you can change. */
    void startOutfit(boolean femaleBody) { startOutfit(femaleBody, java.util.Map.of()); }
    /** Dressed as chosen in the character creator: each slot's item, else the usual clothes for it. */
    void startOutfit(boolean femaleBody, java.util.Map<String, String> chosen) {
        female = femaleBody;
        List<String> ids = new ArrayList<>(List.of("Base.Tshirt_WhiteTINT", "Base.Trousers_Denim", "Base.Shoes_Black", "Base.Socks_Ankle"));
        if (chosen.containsKey("Top")) ids.remove("Base.Tshirt_WhiteTINT");
        if (chosen.containsKey("Pants")) ids.remove("Base.Trousers_Denim");
        if (chosen.containsKey("Shoes")) ids.remove("Base.Shoes_Black");
        for (String v : chosen.values()) if (v != null && !v.isEmpty()) ids.add(v);
        ids.add(femaleBody ? "Base.Underpants_White" : "Base.Briefs_White");
        if (femaleBody) ids.add("Base.Bra_Straps_White");
        for (String id : ids) {
            Item it = items.get(id);
            if (it == null || !it.wearable()) { System.out.println("starting clothes: no item " + id); continue; }
            Stack st = new Stack(it);
            carried.add(st);
            prepare(st);
            worn.add(st);
        }
        lookChanged = true;
    }

    /** The container a sprite on a tile is (a fridge, a crate), made and filled the first time, as when the player
     *  walks up to it; null if that sprite isn't a container there. */
    Box boxFor(int x, int y, int level, String sprite) {
        int[] t = map.tilesAt(x, y, level);
        if (t == null) return null;
        int n = 0;
        for (int id : t) {
            String type = map.containerOf(id);
            if (type == null) continue;
            String key = x + "," + y + "," + level + "," + n++;
            if (!map.names.get(id).equals(sprite)) continue;
            Box b = boxes.get(key);
            if (b == null) {
                b = new Box(key, prettyType(type), map.capacityOf(id));
                boxes.put(key, b);
                fill(b, map.roomNameAt(x, y, level), type, map.names.get(id));
            }
            return b;
        }
        return null;
    }
    static String prettyType(String c) {
        if (c.isEmpty()) return "Container";
        if (c.startsWith("fruitbush")) return "Fruit bush";
        String s = c.replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Containers within arm's reach of the player: tiles, the floor pile, nearby bodies. */
    void refreshNear(float px, float pz, int level) { refreshNear(px, pz, level, px, pz); }

    /** As above, but the one picked for E is the nearest to (ax, az): where you're looking, in Viewpoint style. */
    void refreshNear(float px0, float pz0, int level, float ax, float az) {
        float px = px0, pz = pz0;
        List<Box> found = new ArrayList<>();
        int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
        float bestD = 1e9f;
        nearestTile = null; nearestBox = null;
        for (int y = cz - 1; y <= cz + 1; y++) for (int x = cx - 1; x <= cx + 1; x++) {
            if (!map.reachable(cx, cz, x, y, level)) continue;
            int[] t = map.tilesAt(x, y, level);
            if (t == null) continue;
            int n = 0;
            for (int id : t) {
                String type = map.containerOf(id);
                if (type == null) continue;
                String key = x + "," + y + "," + level + "," + n++;
                Box b = boxes.get(key);
                if (b == null) {
                    b = new Box(key, prettyType(type), map.capacityOf(id));
                    boxes.put(key, b);
                    fill(b, map.roomNameAt(x, y, level), type, map.names.get(id));
                }
                found.add(b);
                float d = (x + 0.5f - ax) * (x + 0.5f - ax) + (y + 0.5f - az) * (y + 0.5f - az);
                if (d < bestD) { bestD = d; nearestTile = new int[]{x, y}; nearestBox = b; }
            }
        }
        for (int i = 0; i < corpses.size(); i++) {
            float[] c = corpses.get(i);
            if (Math.hypot(c[0] - px, c[1] - pz) > 1.7f || (c.length > 4 && (int) c[4] != level)) continue;
            Box b = boxes.get(corpseKeys.get(i));
            if (b == null) continue;
            found.add(b);
            float d = (c[0] - ax) * (c[0] - ax) + (c[1] - az) * (c[1] - az);
            if (d < bestD) { bestD = d; nearestTile = new int[]{(int) Math.floor(c[0]), (int) Math.floor(c[1])}; nearestBox = b; }
        }
        // furniture put down in the designer: the same loot as the game's own, kept with the piece
        synchronized (map.placed) {
            for (RiverMap.PlacedObject o : map.placed) {
                if (o.z() != level || Math.abs(o.x() - px) > 3f || Math.abs(o.y() - pz) > 3f) continue;
                String type = map.containerOfName(o.sprite());
                if (type == null) continue;
                String key = "p:" + (int) Math.floor(o.x()) + "," + (int) Math.floor(o.y()) + "," + o.z() + "," + o.sprite();
                Box b = boxes.get(key);
                if (b == null) {
                    b = new Box(key, prettyType(type), map.capacityOfName(o.sprite()));
                    boxes.put(key, b);
                    fill(b, "all", type, o.sprite());
                }
                found.add(b);
                float d = (o.x() + 0.5f - ax) * (o.x() + 0.5f - ax) + (o.y() + 0.5f - az) * (o.y() + 0.5f - az);
                if (d < bestD) { bestD = d; nearestTile = new int[]{(int) Math.floor(o.x()), (int) Math.floor(o.y())}; nearestBox = b; }
            }
        }
        // a car's trunk, at its tail: the same rolled loot as a crate, kept with the car
        if (level == 0 && TestArea.vehicles != null) for (Vehicles.Car car : TestArea.vehicles.cars) {
            if (car.id == null || car.aloft() || Math.abs(car.x - px) > 8f || Math.abs(car.z - pz) > 8f) continue;
            float sy = (float) Math.sin(car.yaw), cy = (float) Math.cos(car.yaw);
            float rx = car.x - sy * car.kind.halfL, rz = car.z - cy * car.kind.halfL;
            if (Math.hypot(rx - px, rz - pz) > 1.7f) continue;
            String key = "car:" + car.id;
            Box b = boxes.get(key);
            if (b == null) {
                b = new Box(key, "Trunk", 45f);
                boxes.put(key, b);
                for (String type : new String[]{"crate", "wardrobe", "metal_shelves", "counter"}) { fill(b, "all", type, null); if (!b.items.isEmpty()) break; }
            }
            found.add(b);
            float d = (rx - ax) * (rx - ax) + (rz - az) * (rz - az);
            if (d < bestD) { bestD = d; nearestTile = new int[]{(int) Math.floor(rx), (int) Math.floor(rz)}; nearestBox = b; }
        }
        found.add(floorBox(cx, cz, level));
        near = found;
        if (activeBox >= near.size()) activeBox = 0;
        prompt = nearestBox == null ? null : "E: open " + nearestBox.label + (open ? "" : "   |   Tab: inventory");
    }

    /** Is this item in a pocket or in hand? id like "Base.Crowbar". */
    boolean hasItem(String id) {
        String bare = id.substring(id.indexOf('.') + 1);
        for (Stack s : carried) if (s.item.id.equals(id) || s.item.id.equals(bare)) return true;
        return equipped != null && (equipped.item.id.equals(id) || equipped.item.id.equals(bare));
    }

    Box floorBox(int x, int z) { return floorBox(x, z, 0); }
    Box floorBox(int x, int z, int level) {
        String key = "g" + x + "," + z + (level == 0 ? "" : "," + level);
        return boxes.computeIfAbsent(key, k -> new Box(k, "Floor", 50f));
    }

    /** A zombie falls: its body can be searched. */
    void addCorpse(float x, float z, float yaw, int look, boolean female) { addCorpse(x, z, yaw, look, female, 0); }
    void addCorpse(float x, float z, float yaw, int look, boolean female, int level) {
        if (corpses.size() >= 40) { corpseKeys.remove(0); corpses.remove(0); Map<Integer, String> shifted = new HashMap<>(); corpseKeys.forEach((k, v) -> shifted.put(k - 1, v)); corpseKeys.clear(); corpseKeys.putAll(shifted); }
        String key = "z" + System.nanoTime();
        Box b = new Box(key, "Body", 50f);
        fill(b, "all", female ? "inventoryfemale" : "inventorymale", null);
        boxes.put(key, b);
        corpseKeys.put(corpses.size(), key);
        float[] body = new float[]{x, z, yaw, look, level};
        corpses.add(body);
        falling.put(body, new float[]{0f});
    }
    /** Bodies still on their way down, with how long they've been falling. */
    final java.util.Map<float[], float[]> falling = new java.util.IdentityHashMap<>();

    // ---------------------------------------------------------------- acting on items
    void take(Stack s, Box from) {
        from.items.remove(s);
        carried.add(s);
    }
    boolean put(Stack s, Box to) {
        if (to.weight() + s.item.weight > to.capacity) { menu.toast(to.label + " is full."); return false; }
        carried.remove(s);
        if (equipped == s) equipped = null;
        if (worn.remove(s)) lookChanged = true;
        to.items.add(s);
        Sound.play("PZ_PutInBag", 0.45f);
        return true;
    }
    java.util.List<String> lastOpts = java.util.List.of();
    /** A piece of furniture you're carrying. The spec says which pictures and where they go: name:dx,dy+name:dx,dy */
    Item moveable(String spec) {
        String id = "Moveables." + spec;
        Item it = items.get(id);
        if (it != null) return it;
        it = new Item();
        it.id = id;
        float w = 0f;
        for (String p : spec.split("\\+")) w += map.pickWeight.getOrDefault(p.split(":")[0], 5f);
        it.weight = w / 10f;
        it.name = map.moveName(spec.split(":")[0]);
        items.put(id, it);
        return it;
    }
    /** A container's box, filled the first time anyone looks. */
    Box boxFor(int x, int y, int level, int n, int id) {
        String key = x + "," + y + "," + level + "," + n;
        Box b = boxes.get(key);
        if (b == null) { b = new Box(key, prettyType(map.containerOf(id)), map.capacityOf(id)); boxes.put(key, b); fill(b, map.roomNameAt(x, y, level), map.containerOf(id), map.names.get(id)); }
        return b;
    }
    String hairStyle = "";
    int hairColour;
    /** Skin (0..4: the game's five body textures), beard style ("" none) and voice (a voice style's name). */
    int skin;
    String beard = "", voice = "";
    static final float[][] HAIR = {{0.11f, 0.07f, 0.04f}, {0.24f, 0.14f, 0.07f}, {0.38f, 0.23f, 0.11f}, {0.62f, 0.45f, 0.2f}, {0.82f, 0.68f, 0.38f}, {0.04f, 0.035f, 0.035f}, {0.42f, 0.14f, 0.06f}, {0.5f, 0.5f, 0.5f}};
    void eat(Stack s) {
        Item what = s.item;
        Item tin = TestArea.land.tinned(this, s.item);
        if (tin != null) {
            if (!Land.hasOpener(this)) { menu.toast("You need a tin opener for that."); return; }
            what = tin;
        } else if (s.item.hunger == 0f && s.item.thirst == 0f && Float.isNaN(s.hungerSet)) { menu.toast("You can't eat that as it is."); return; }
        if (s.item.cookable && !s.cooked && !Float.isNaN(s.hungerSet) && Cooking.byResult(s.item.id)) { menu.toast("Cook it first: right-click it by a stove or fire."); return; }
        carried.remove(s);
        float good = TestArea.land.eaten(s, this, rnd);
        float hunger = Float.isNaN(s.hungerSet) ? what.hunger : s.hungerSet;
        food[0] += hunger * good; food[1] += what.thirst * good;
        // the pot, bowl or pan is left once a dish is eaten
        if (!Float.isNaN(s.hungerSet)) { String back = Cooking.baseOf(s.item.id); if (back != null && items.containsKey(back)) carried.add(new Stack(items.get(back))); }
        Sound.play("PZ_Eating", 0.7f);
        menu.toast("You ate: " + s.item.name);
    }
    void equip(Stack s) {
        equipped = equipped == s ? null : s;
        menu.toast(equipped == null ? "Put away: " + s.item.name : "Holding: " + s.item.name);
    }
    /** How hard the next hit lands. Bare hands are weak. Weapons wear out and break, by the game's numbers. */
    float damage() {
        if (equipped == null) return 0.2f + rnd.nextFloat() * 0.2f;
        Item i = equipped.item;
        float d = i.minDmg + rnd.nextFloat() * Math.max(0f, i.maxDmg - i.minDmg);
        if (rnd.nextFloat() * 100f < i.crit) d *= Math.max(1f, i.critMul);
        return d;
    }
    void wearWeapon() {
        if (equipped == null || equipped.item.condChance <= 0) return;
        if (rnd.nextInt(equipped.item.condChance) == 0 && --equipped.cond <= 0) {
            menu.toast("Your " + equipped.item.name + " broke!");
            carried.remove(equipped);
            equipped = null;
        }
    }
    float reach() { return equipped == null ? 1.35f : Math.max(1.5f, equipped.item.range + 0.75f); }
    float swingSeconds() { return equipped == null ? 0.42f : Math.max(0.3f, equipped.item.swing * 0.16f); }

    // ---------------------------------------------------------------- saving
    private static String pack(List<Stack> l) {
        StringBuilder b = new StringBuilder();
        for (Stack s : l) {
            if (b.length() > 0) b.append(';');
            b.append(s.item.id).append('@').append(s.cond).append('@').append(s.variant);
            if (s.tint != null) b.append('@').append(s.tint[0]).append(',').append(s.tint[1]).append(',').append(s.tint[2]);
            if (s.ammo > 0) b.append("@A").append(s.ammo);
            if (s.age > 0f) b.append("@M").append(s.age);
            if (s.cooked) b.append("@C");
            if (!Float.isNaN(s.hungerSet)) b.append("@H").append(s.hungerSet);
            if (s.burnt) b.append("@B");
            if (!Float.isNaN(s.wx)) b.append("@P").append(s.wx).append(',').append(s.wz).append(',').append(s.wyaw);
        }
        return b.toString();
    }
    private void unpack(String v, List<Stack> out) {
        out.clear();
        if (v == null || v.isEmpty()) return;
        for (String e : v.split(";")) {
            String[] p = e.split("@");
            Item it = p[0].startsWith("Moveables.") ? moveable(p[0].substring(10)) : items.get(p[0]);
            if (it == null) continue;
            Stack s = new Stack(it);
            if (p.length > 1) s.cond = Integer.parseInt(p[1]);
            if (p.length > 2) s.variant = Integer.parseInt(p[2]);
            for (int q = 3; q < p.length; q++) {
                if (p[q].startsWith("A")) s.ammo = Integer.parseInt(p[q].substring(1));
                else if (p[q].startsWith("M")) s.age = Float.parseFloat(p[q].substring(1));
                else if (p[q].equals("C")) s.cooked = true;
                else if (p[q].startsWith("H")) s.hungerSet = Float.parseFloat(p[q].substring(1));
                else if (p[q].equals("B")) s.burnt = true;
                else if (p[q].startsWith("P")) { String[] w = p[q].substring(1).split(","); s.wx = Float.parseFloat(w[0]); s.wz = Float.parseFloat(w[1]); s.wyaw = Float.parseFloat(w[2]); }
            }
            if (p.length > 3 && !p[3].startsWith("A") && !p[3].startsWith("P") && !p[3].startsWith("M") && !p[3].equals("C") && !p[3].startsWith("H") && !p[3].equals("B")) { String[] t = p[3].split(","); s.tint = new float[]{Float.parseFloat(t[0]), Float.parseFloat(t[1]), Float.parseFloat(t[2])}; }
            out.add(s);
        }
    }
    void save(Properties p) {
        p.setProperty("inv", pack(carried));
        p.setProperty("inv.equipped", String.valueOf(equipped == null ? -1 : carried.indexOf(equipped)));
        p.setProperty("inv.ate", food[0] + "," + food[1]);
        StringBuilder wi = new StringBuilder();
        for (Stack s : worn) { if (wi.length() > 0) wi.append(','); wi.append(carried.indexOf(s)); }
        p.setProperty("inv.worn", wi.toString());
        p.setProperty("female", String.valueOf(female));
        for (Box b : boxes.values()) p.setProperty("box." + b.key, b.label + "|" + b.capacity + "|" + pack(b.items));
        for (int i = 0; i < corpses.size(); i++) { float[] c = corpses.get(i); p.setProperty("corpse." + i, c[0] + "," + c[1] + "," + c[2] + "," + c[3] + "," + corpseKeys.get(i) + "," + (c.length > 4 ? c[4] : 0f)); }
    }
    void load(Properties p) {
        reset();
        unpack(p.getProperty("inv"), carried);
        int e = Integer.parseInt(p.getProperty("inv.equipped", "-1"));
        equipped = e >= 0 && e < carried.size() ? carried.get(e) : null;
        female = "true".equals(p.getProperty("female"));
        if (!p.containsKey("inv.worn")) startOutfit(female);    // a save from before clothes existed
        else for (String w : p.getProperty("inv.worn").split(",")) {
            if (w.isEmpty()) continue;
            int wi = Integer.parseInt(w);
            if (wi >= 0 && wi < carried.size()) { prepare(carried.get(wi)); worn.add(carried.get(wi)); }
        }
        lookChanged = true;
        String[] a = p.getProperty("inv.ate", "0,0").split(",");
        food[0] = Float.parseFloat(a[0]); food[1] = Float.parseFloat(a[1]);
        for (String k : p.stringPropertyNames()) {
            if (k.startsWith("box.")) {
                String[] v = p.getProperty(k).split("\\|", 3);
                Box b = new Box(k.substring(4), v[0], Float.parseFloat(v[1]));
                unpack(v.length > 2 ? v[2] : "", b.items);
                boxes.put(b.key, b);
            }
        }
        for (int i = 0; p.containsKey("corpse." + i); i++) {
            String[] c = p.getProperty("corpse." + i).split(",");
            corpses.add(new float[]{Float.parseFloat(c[0]), Float.parseFloat(c[1]), Float.parseFloat(c[2]), Float.parseFloat(c[3]), c.length > 5 ? Float.parseFloat(c[5]) : 0f});
            corpseKeys.put(i, c[4]);
        }
    }
    void reset() {
        carried.clear(); equipped = null; worn.clear(); lookChanged = true; boxes.clear(); corpses.clear(); corpseKeys.clear();
        food[0] = food[1] = 0f; open = false; menuFor = null; scrollL = scrollR = 0;
    }

    // ---------------------------------------------------------------- the screen
    private static final int ROW = 40;
    private static final float PANEL_W = 620, PANEL_Y = 84, PANEL_H = 700;

    private boolean over(double mx, double my, float x, float y, float w, float h) { return mx >= x && my >= y && mx < x + w && my < y + h; }

    private record Row(Stack first, int count, String label, boolean equipped, boolean isWorn) {}

    private List<Row> rows(List<Stack> list) {
        Map<String, List<Stack>> groups = new LinkedHashMap<>();
        List<Stack> sorted = new ArrayList<>(list);
        sorted.sort(Comparator.comparing((Stack s) -> !worn.contains(s)).thenComparing(s -> s.item.category).thenComparing(s -> s.item.name));
        for (Stack s : sorted) groups.computeIfAbsent(s.item.id + (s == equipped ? "!" : "") + (worn.contains(s) ? "w" : "") + Land.label(s), k -> new ArrayList<>()).add(s);
        List<Row> out = new ArrayList<>();
        for (List<Stack> g : groups.values()) out.add(new Row(g.get(0), g.size(), g.get(0).item.name + Land.label(g.get(0)) + (worn.contains(g.get(0)) ? "  (worn)" : ""), g.get(0) == equipped, worn.contains(g.get(0))));
        return out;
    }

    private void icon(Item it, float x, float y, float s) {
        float[] ic = it.icon.isEmpty() ? null : map.icon("Item_" + it.icon);
        if (ic == null) { TestArea.quad(x + 6, y + 6, x + s - 6, y + s - 6, 0.3f, 0.3f, 0.32f, 1f); return; }
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glEnable(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, (int) ic[0]);
        glColor4f(1, 1, 1, 1);
        glBegin(GL_QUADS);
        glTexCoord2f(ic[1], ic[2]); glVertex2f(x, y);
        glTexCoord2f(ic[3], ic[2]); glVertex2f(x + s, y);
        glTexCoord2f(ic[3], ic[4]); glVertex2f(x + s, y + s);
        glTexCoord2f(ic[1], ic[4]); glVertex2f(x, y + s);
        glEnd();
        glBindTexture(GL_TEXTURE_2D, 0);
        glDisable(GL_TEXTURE_2D);
    }

    private static void scissorOn(float x, float y, float w, float h) {
        glEnable(GL_SCISSOR_TEST);
        glScissor((int) x, (int) (TestArea.H - y - h), (int) w, (int) h);
    }

    /** Draws a list; returns the row the mouse is over, or null. */
    private Row list(List<Row> rows, float x, float y, float h, float scroll, double mx, double my) {
        Row hot = null;
        scissorOn(x, y, PANEL_W - 24, h);
        for (int i = 0; i < rows.size(); i++) {
            float ry = y + i * ROW - scroll;
            if (ry + ROW < y || ry > y + h) continue;
            Row r = rows.get(i);
            boolean isHot = over(mx, my, x, Math.max(ry, y), PANEL_W - 24, ROW) && my < y + h;
            if (isHot) { hot = r; TestArea.quad(x, ry, x + PANEL_W - 24, ry + ROW - 2, 0.26f, 0.2f, 0.15f, 0.95f); }
            else if (i % 2 == 0) TestArea.quad(x, ry, x + PANEL_W - 24, ry + ROW - 2, 0.12f, 0.12f, 0.14f, 0.6f);
            icon(r.first.item, x + 4, ry + 2, 34);
            boolean mark = r.equipped || r.isWorn;
            menu.text(r.label + (r.count > 1 ? "  x" + r.count : ""), x + 46, ry + 6, 19, r.equipped, mark ? 0.94f : 0.93f, mark ? 0.6f : 0.91f, mark ? 0.37f : 0.87f);
            String right = String.format("%.1f", r.first.item.weight * r.count);
            if (r.first.item.weapon() && r.first.item.condMax > 0) right = (100 * r.first.cond / r.first.item.condMax) + "%   " + right;
            menu.text(right, x + PANEL_W - 24 - 8 - menu.textWidth(right, 18, false), ry + 7, 18, false, 0.68f, 0.66f, 0.62f);
        }
        glDisable(GL_SCISSOR_TEST);
        return hot;
    }

    /** Returns true when the mouse is over the screen, so clicks don't also swing a weapon. */
    void frame(double mx, double my, boolean left, boolean right, float wheel) {
        // ---- your things
        float xL = 90, xR = TestArea.W - 90 - PANEL_W;
        TestArea.quad(xL, PANEL_Y, xL + PANEL_W, PANEL_Y + PANEL_H, 0.06f, 0.06f, 0.07f, 0.93f);
        TestArea.quad(xR, PANEL_Y, xR + PANEL_W, PANEL_Y + PANEL_H, 0.06f, 0.06f, 0.07f, 0.93f);
        menu.text("You", xL + 14, PANEL_Y + 10, 28, true, 0.95f, 0.93f, 0.9f);
        String w = String.format("%.1f / %.0f", carriedWeight(), carryLimit());
        boolean heavy = carriedWeight() > carryLimit();
        menu.text(w, xL + PANEL_W - 14 - menu.textWidth(w, 22, false), PANEL_Y + 14, 22, false, heavy ? 0.9f : 0.75f, heavy ? 0.35f : 0.73f, heavy ? 0.3f : 0.69f);
        String holding = equipped == null ? "Holding: nothing (bare hands)" : "Holding: " + equipped.item.name;
        menu.text(holding, xL + 14, PANEL_Y + 50, 18, false, 0.94f, 0.6f, 0.37f);
        String prot = String.format("Clothes stop %.0f%% of hits", protection() * 100f);
        menu.text(prot, xL + PANEL_W - 14 - menu.textWidth(prot, 18, false), PANEL_Y + 50, 18, false, 0.75f, 0.73f, 0.69f);
        List<Row> mine = rows(carried);
        float listY = PANEL_Y + 84, listH = PANEL_H - 96;
        // ---- what's nearby: one tab per container
        Box box = near.isEmpty() ? null : near.get(Math.min(activeBox, near.size() - 1));
        float tx = xR + 10;
        for (int i = 0; i < near.size(); i++) {
            Box b = near.get(i);
            int tw = menu.textWidth(b.label, 18, false) + 22;
            boolean on = b == box;
            TestArea.quad(tx, PANEL_Y + 10, tx + tw, PANEL_Y + 44, on ? 0.36f : 0.14f, on ? 0.25f : 0.14f, on ? 0.17f : 0.16f, 1f);
            menu.text(b.label, tx + 10, PANEL_Y + 14, 18, false, 0.93f, 0.91f, 0.87f);
            if (left && over(mx, my, tx, PANEL_Y + 10, tw, 34)) { activeBox = i; box = b; scrollR = 0; left = false; }
            tx += tw + 5;
        }
        List<Row> theirs = box == null ? List.of() : rows(box.items);
        if (box != null) {
            String bw = String.format("%.1f / %.0f", box.weight(), box.capacity);
            menu.text(bw, xR + 14, PANEL_Y + 52, 18, false, 0.75f, 0.73f, 0.69f);
            float bx = xR + PANEL_W - 130;
            boolean hot = over(mx, my, bx, PANEL_Y + 48, 118, 30) && !theirs.isEmpty();
            TestArea.quad(bx, PANEL_Y + 48, bx + 118, PANEL_Y + 78, hot ? 0.82f : 0.3f, hot ? 0.5f : 0.3f, hot ? 0.3f : 0.32f, theirs.isEmpty() ? 0.4f : 1f);
            menu.text("Take all", bx + 22, PANEL_Y + 50, 18, false, 0.95f, 0.93f, 0.9f);
            if (left && hot) { for (Stack s : new ArrayList<>(box.items)) take(s, box); left = false; }
        }
        // ---- scrolling with the wheel over a list
        float maxL = Math.max(0, mine.size() * ROW - listH), maxR = Math.max(0, theirs.size() * ROW - listH);
        if (wheel != 0f) {
            if (mx < TestArea.W / 2f) scrollL = Math.max(0, Math.min(maxL, scrollL - wheel * ROW * 2));
            else scrollR = Math.max(0, Math.min(maxR, scrollR - wheel * ROW * 2));
        }
        scrollL = Math.min(scrollL, maxL); scrollR = Math.min(scrollR, maxR);
        boolean menuOpen = menuFor != null;
        Row hotL = list(mine, xL + 12, listY, listH, scrollL, menuOpen ? -1 : mx, my);
        Row hotR = list(theirs, xR + 12, listY, listH, scrollR, menuOpen ? -1 : mx, my);
        if (mine.isEmpty()) menu.text("You're carrying nothing.", xL + 18, listY + 8, 19, false, 0.6f, 0.58f, 0.55f);
        if (box != null && theirs.isEmpty()) menu.text(box.label + " is empty.", xR + 18, listY + 8, 19, false, 0.6f, 0.58f, 0.55f);
        menu.text("Click: move an item     Right-click your items: wear, eat, hold, drop     Tab: close", 90, PANEL_Y + PANEL_H + 12, 18, false, 0.8f, 0.78f, 0.74f);
        // ---- the little menu for one of your items
        if (menuOpen) {
            List<String> opts = new ArrayList<>();
            if (menuFor.item.id.startsWith("Moveables.")) opts.add("Put it down");
            if (menuFor.item.food()) opts.add(TestArea.land.tinned(this, menuFor.item) != null ? "Open and eat" : "Eat");
            if (menuFor.item.canBandage) opts.add("Bandage a wound");
            // anything that isn't clothing can be held in the hand: tools, food, a mod's gadget...
            if (!menuFor.item.wearable() || menuFor.item.weapon()) opts.add(equipped == menuFor ? "Put away" : "Hold");
            if (menuFor.item.wearable()) opts.add(worn.contains(menuFor) ? "Take off" : "Wear");
            if (menuFor.item.wearable() && !worn.contains(menuFor) && items.containsKey("Base.RippedSheets")) opts.add("Rip into bandages");
            if ((menuFor.item.cookable && !menuFor.cooked) || (Land.isBottle(menuFor.item) && menuFor.ammo > 0 && !menuFor.cooked)) opts.add("Cook");
            if (Land.isBottle(menuFor.item) && menuFor.ammo > 0) opts.add("Drink");
            if (menuFor.item.tags.contains("isfirefuel") || menuFor.item.id.equals("Base.Plank")) opts.add("Make or feed a fire");
            if (menuFor.item.tags.contains("digplow")) opts.add("Dig a plot here");
            if (Living.isBook(menuFor.item)) opts.add("Read");
            if (Living.isGenerator(menuFor.item)) opts.add("Place the generator");
            if (menuFor.item.id.contains("Molotov")) opts.add("Light and throw");
            if (TestArea.land.bySeed.containsKey(menuFor.item.id)) opts.add("Plant it");
            if (Land.isFertilizer(menuFor.item)) opts.add("Feed the crop here");
            for (Cooking.Dish d : Cooking.forBase(menuFor.item.id)) opts.add(d.name());
            if (menuFor.item.id.contains("BagSeed") && !menuFor.item.id.endsWith("_Empty")) opts.add("Open the packet");
            if (menuFor.item.id.startsWith("Base.Trap")) opts.add("Set the trap here");
            if (modActsFor != menuFor) { modActsFor = menuFor; modActs = ItemActions.forItem(menuFor.item.id); }
            for (ItemActions.Action a : modActs) opts.add(a.label);
            opts.add("Drop");
            opts.add("Place in front of you");
            lastOpts = opts;
            float mh = opts.size() * 36 + 6;
            float mw = 170;
            for (String o : opts) mw = Math.max(mw, menu.textWidth(o, 19, false) + 28);
            TestArea.quad(menuX, menuY, menuX + mw, menuY + mh, 0.1f, 0.1f, 0.12f, 1f);
            boolean acted = false;
            for (int i = 0; i < opts.size(); i++) {
                float oy = menuY + 3 + i * 36;
                boolean hot = over(mx, my, menuX, oy, mw, 36);
                if (hot) TestArea.quad(menuX, oy, menuX + mw, oy + 36, 0.72f, 0.43f, 0.24f, 1f);
                menu.text(opts.get(i), menuX + 12, oy + 4, 19, false, 0.95f, 0.93f, 0.9f);
                ItemActions.Action modAct = null;
                for (ItemActions.Action a : modActs) if (a.label.equals(opts.get(i))) modAct = a;
                if (hot && left && modAct != null) { ModOptions.run(modAct.run); acted = true; continue; }
                if (hot && left) {
                    switch (opts.get(i)) {
                        case "Eat", "Open and eat" -> eat(menuFor);
                        case "Put it down" -> TestArea.works.beginMove(menuFor);
                        case "Cook" -> TestArea.land.cook(menuFor, TestArea.world.powerOn(TestArea.dayNumber));
                        case "Drink" -> TestArea.drinkBottle(menuFor);
                        case "Make or feed a fire" -> TestArea.land.makeFire(this, menuFor);
                        case "Dig a plot here" -> TestArea.land.dig(TestArea.map);
                        case "Read" -> Living.read(this, menuFor);
                        case "Place the generator" -> Living.place(this, menuFor);
                        case "Light and throw" -> TestArea.throwMolotov(menuFor);
                        case "Plant it" -> TestArea.land.plant(this, menuFor);
                        case "Feed the crop here" -> TestArea.land.fertilize(this, menuFor);
                        case "Open the packet" -> {
                            String name = menuFor.item.id.replace("Base.", "").replaceAll("BagSeed\\d*", "");
                            String seed = null;
                            for (String k : TestArea.land.bySeed.keySet()) if (k.replace("Base.", "").toLowerCase(java.util.Locale.ROOT).startsWith(name.toLowerCase(java.util.Locale.ROOT).substring(0, Math.min(4, name.length())))) seed = k;
                            if (seed == null || !items.containsKey(seed)) menu.toast("The packet's seeds aren't known to Cairn yet.");
                            else { carried.remove(menuFor); for (int n = 0; n < 8; n++) carried.add(new Stack(items.get(seed))); menu.toast("You've got " + items.get(seed).name + " x8."); }
                        }
                        case "Set the trap here" -> TestArea.land.setTrap(this, menuFor);
                        case "Place in front of you" -> TestArea.placeItem(menuFor);
                        case "Bandage a wound" -> TestArea.useBandage(menuFor);
                        case "Rip into bandages" -> {
                            carried.remove(menuFor);
                            if (equipped == menuFor) equipped = null;
                            carried.add(new Stack(items.get("Base.RippedSheets"))); carried.add(new Stack(items.get("Base.RippedSheets")));
                            Sound.play("PZ_ClothesRipping", 0.7f);
                            menu.toast("You ripped it into bandages.");
                        }
                        case "Hold", "Put away" -> equip(menuFor);
                        case "Wear", "Take off" -> wear(menuFor);
                        default -> { Cooking.Dish d = Cooking.byName(opts.get(i)); if (d != null) Cooking.start(this, menuFor, d); else put(menuFor, floorForDrop()); }
                    }
                    acted = true;
                }
            }
            if (left || right || acted) { menuFor = null; modActsFor = null; }
            return;
        }
        if (left && hotL != null && box != null) put(hotL.first, box);
        if (left && hotR != null && box != null) take(hotR.first, box);
        if (right && hotL != null) { menuFor = hotL.first; menuX = (float) mx; menuY = (float) my; }
    }

    private Box floorForDrop() { return near.get(near.size() - 1); }

    void openOn(Box b) {
        open = true;
        int i = near.indexOf(b);
        activeBox = Math.max(i, 0);
        scrollR = 0;
    }
    /** For the scripted check: moves everything in view. */
    List<Box> nearNow() { return near; }
}

package cairn.render;

/** What code mods can do to the game. Everything here is safe to call from a CairnMod. */
public final class Cairn {
    private Cairn() {}

    /** A message across the top of the screen. */
    /** Where a point of the world is on screen, in the UI's pixels: Zomboid's (x, y) and floor z (a fraction lifts it,
     *  so z + 0.6 is a person's head). Off screen or behind the camera: far off to the side. */
    public static float[] worldToScreen(float x, float y, float z) {
        org.joml.Vector4f v = new org.joml.Vector4f(x, z * cairn.view.CameraRig.LEVEL_HEIGHT + Ground.at(x, y), y, 1f);
        new org.joml.Matrix4f(ModelPass.proj).mul(ModelPass.view).transform(v);
        if (v.w <= 0.01f) return new float[]{-10000f, -10000f};
        return new float[]{(v.x / v.w + 1f) * 0.5f * TestArea.W, (1f - v.y / v.w) * 0.5f * TestArea.H};
    }
    /** Can you see from one tile's middle to another's on this floor (walls, closed doors and windows block it)? */
    public static boolean lineClear(float x0, float z0, float x1, float z1, int level) {
        return TestArea.map == null || TestArea.map.sees(x0 + 0.5f, z0 + 0.5f, x1 + 0.5f, z1 + 0.5f, level);
    }
    /** Mods hear what you say in chat (Zomboid's processSayMessage): set by the Lua runtime. */
    public static java.util.function.Consumer<String> onSay = t -> { };
    /** Shows/hides the game's own inventory window (set by the Lua runtime); answers false if it couldn't, and Cairn's own window is used. */
    public static java.util.function.Predicate<Boolean> luaInventory;
    /** The game's own front end (main menu, options, creators), filled by the Lua runtime; null when there's none. */
    public static FrontEnd frontEnd;
    /** Is a mod's (or the game's) Lua window at this screen spot? Set by the Lua runtime. */
    public static java.util.function.BiPredicate<Double, Double> uiAt;
    static boolean uiAt(double x, double y) { try { return uiAt != null && uiAt.test(x, y); } catch (RuntimeException e) { return false; } }
    /** The game's right-click world menu, filled by the Lua runtime: {tile x, tile y, level}. */
    public static java.util.function.Consumer<int[]> contextMenu;
    /** What Cairn offers where the player stands right now, as its key hints show it: {control id, words}. */
    public static volatile java.util.List<String[]> prompts = java.util.List.of();
    /** Does one of Cairn's own actions (by control id: interact, move, craft, drink...) as if its key was pressed. */
    public static void doControl(String id) { try { int k = Controls.k(id); if (k > 0) TestArea.fakeKey = k; } catch (RuntimeException e) { System.out.println("no control " + id); } }
    static java.util.List<String[]> splitPrompts(String... lines) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        String[] ids = {"interact", "move", "craft", "land", "drink", "sleep"};
        for (String line : lines) {
            if (line == null) continue;
            for (String seg : line.split("\\s*\\|\\s*|\\s{3,}")) {
                seg = seg.trim();
                for (String id : ids) {
                    String key = Controls.of(id) + ": ";
                    if (seg.startsWith(key)) { out.add(new String[]{id, seg.substring(key.length())}); break; }
                }
            }
        }
        return out;
    }
    /** One of Cairn's on/off settings (luaMenus, luaInventory...). */
    public static boolean setting(String key, boolean def) { return cairn.host.CairnSettings.flag(key, def); }
    /** Is the game's inventory window still up (its own close button shuts it)? */
    public static java.util.function.BooleanSupplier luaInventoryVisible;
    /** Runs one of the game inventory window's check helpers by name (report, clickFirstLoot...). */
    public static java.util.function.Consumer<String> luaInventoryCheck;
    static void said(String text) { try { onSay.accept(text); } catch (RuntimeException e) { System.out.println("chat to mods: " + e); } }
    /** A line in the chat box (a mod's NPC talking, a message to you). */
    public static void chatLine(String text) { if (text != null && !text.isBlank()) TestArea.chat.say(text); }
    public static void toast(String text) { if (TestArea.menu != null) TestArea.menu.toast(text); }
    /** A value from any enabled mod's rules.txt, or the fallback. */
    public static String rule(String key, String fallback) { return Mods.rules.getOrDefault(key, fallback); }

    public static boolean inWorld() { return TestArea.inWorld; }
    public static float hour() { return TestArea.hour; }
    public static void setHour(float h) { TestArea.hour = ((h % 24f) + 24f) % 24f; }
    /** 0 clear, 1 rain, 2 storm. */
    public static void setWeather(int w) { TestArea.weather = Math.max(0, Math.min(2, w)); }
    public static float playerX() { return TestArea.px; }
    public static float playerZ() { return TestArea.pz; }
    public static float health() { return TestArea.hp; }
    public static void setHealth(float h) { TestArea.hp = Math.max(0f, Math.min(100f, h)); }
    /** Die now (IsoPlayer:die()): the next frame runs the death and mods get the player's dead body. */
    public static void playerDie() { TestArea.hp = 0f; }
    public static int kills() { return TestArea.kills; }
    public static void setRunSpeed(float times) { Chat.speed = Math.max(0.1f, times); }
    public static void setZombieSpeed(float times) { TestArea.zombieSpeed = Math.max(0.05f, times); }
    public static void setPlayerDamage(float times) { Mods.playerDamage = Math.max(0f, times); }
    public static void setZombieToughness(float times) { Mods.zombieToughness = Math.max(0.05f, times); }

    /** Puts items in your hands' reach. Takes "Base.Axe" or "Axe". False if there's no such item. */
    public static boolean give(String item, int count) {
        Inventory.Item it = TestArea.inv.items.get(item);
        if (it == null) it = TestArea.inv.items.get("Base." + item);
        if (it == null) return false;
        for (int i = 0; i < Math.max(1, count); i++) TestArea.inv.carried.add(new Inventory.Stack(it));
        return true;
    }
    /** An item from the game's scripts ("Base.Axe" or "Axe"): name, type, weight, category, icon, tags, location...; null if unknown. */
    public static java.util.Map<String, Object> itemInfo(String item) {
        if (TestArea.inv == null || item == null) return null;
        Inventory.Item i = TestArea.inv.items.get(item);
        if (i == null) i = TestArea.inv.items.get("Base." + item);
        if (i == null) return null;
        java.util.Map<String, Object> m = new java.util.HashMap<>();
        m.put("id", i.id); m.put("name", i.name); m.put("type", i.type); m.put("category", i.category); m.put("icon", i.icon);
        m.put("tags", i.tags); m.put("categories", i.categories); m.put("location", i.location); m.put("ammoType", i.ammoType);
        m.put("weight", (double) i.weight); m.put("hunger", (double) i.hunger); m.put("thirst", (double) i.thirst);
        m.put("minDamage", (double) i.minDmg); m.put("maxDamage", (double) i.maxDmg); m.put("range", (double) i.range);
        m.put("conditionMax", (double) i.condMax); m.put("capacity", (double) i.capacity); m.put("clip", (double) i.clip);
        m.put("ranged", i.ranged); m.put("weapon", i.weapon()); m.put("food", i.food()); m.put("wearable", i.wearable());
        return m;
    }
    /** The game's or a mod's English text for a key ("UI_mainscreen_option"), or null if there's none. */
    public static String text(String key) { return key == null ? null : Texts.get(key); }
    /** Does a model script by this name exist (the game's or a mod's)? */
    public static boolean modelExists(String name) {
        if (Characters.modelOverrides.containsKey(name)) return true;
        return TestArea.people != null && TestArea.people.itemModel(name) != null;
    }
    /** A model script as {mesh, texture, scale}, or null. */
    public static String[] modelOf(String name) {
        String[] o = Characters.modelOverrides.get(name);
        if (o != null) return o.clone();
        String[] m = TestArea.people == null ? null : TestArea.people.itemModel(name);
        return m == null ? null : m.clone();
    }
    /** Replaces a model script's mesh, texture and scale (a mod swapping in a better model); items using it change look. */
    public static void setModel(String name, String mesh, String texture, String scale) {
        if (name == null || mesh == null || mesh.isBlank()) return;
        Characters.modelOverrides.put(name, new String[]{mesh, texture == null || texture.isBlank() ? mesh : texture, scale == null || scale.isBlank() ? "1" : scale});
        TestArea.itemLook.clear();
    }
    /** The item the player holds ("Base.Axe"), or null. */
    public static String heldItem() { return TestArea.inv == null || TestArea.inv.equipped == null ? null : TestArea.inv.equipped.item.id; }
    /** Puts an item the player carries into their hand (true if they had it). */
    public static boolean holdItem(String item) {
        if (TestArea.inv == null || item == null) return false;
        for (Inventory.Stack s : TestArea.inv.carried) if (same(s.item.id, item)) { if (TestArea.inv.equipped != s) TestArea.inv.equip(s); return TestArea.inv.equipped == s; }
        return false;
    }

    /** Where the player is aiming on the ground: under the mouse (third person) or the crosshair (first person);
     *  a few tiles ahead when neither meets the ground. {x, z}. */
    public static float[] aimPoint() {
        float[] g = null;
        if (TestArea.viewNow == cairn.view.ViewMode.FIRST) g = TestArea.groundUnder(TestArea.W / 2.0, TestArea.H / 2.0);
        else if (TestArea.aimX != 0f || TestArea.aimZ != 0f) g = new float[]{TestArea.aimX, TestArea.aimZ};
        if (g == null || Math.hypot(g[0] - TestArea.px, g[1] - TestArea.pz) > 80f) {
            float l = (float) Math.max(1e-4, Math.hypot(TestArea.fx, TestArea.fz));
            g = new float[]{TestArea.px + TestArea.fx / l * 6f, TestArea.pz + TestArea.fz / l * 6f};
        }
        return g;
    }
    /** Moves the player (x, z on the map, level 0 = ground floor): a teleport. */
    public static void setPlayerPos(float x, float z, int level) {
        TestArea.px = x; TestArea.pz = z;
        TestArea.level = Math.max(0, level); TestArea.playerZ = TestArea.level;
    }
    /** Which way the player faces, {x, z}. */

    /** Puts an item on the ground at x, z (level 0 = ground floor), turned yawDeg; it's drawn with its own model
     *  and can be picked up like any dropped item. Returns a handle for removeWorldItem, or null if no such item. */
    public static Object placeWorldItem(String item, float x, float z, int level, float yawDeg) {
        if (TestArea.inv == null || item == null) return null;
        Inventory.Item it = TestArea.inv.items.get(item);
        if (it == null) it = TestArea.inv.items.get("Base." + item);
        if (it == null) return null;
        Inventory.Stack st = new Inventory.Stack(it);
        st.wx = x; st.wz = z; st.wyaw = (float) Math.toRadians(yawDeg);
        TestArea.inv.floorBox((int) Math.floor(x), (int) Math.floor(z), level).items.add(st);
        return st;
    }
    /** Takes an item placed with placeWorldItem (or anything lying) off the ground. */
    public static void removeWorldItem(Object handle) {
        if (!(handle instanceof Inventory.Stack st) || TestArea.inv == null) return;
        for (Inventory.Box b : TestArea.inv.boxes.values()) if (b.items.remove(st)) return;
    }
    /** Is it still lying where it was put? */
    public static boolean worldItemThere(Object handle) {
        if (!(handle instanceof Inventory.Stack st) || TestArea.inv == null) return false;
        for (Inventory.Box b : TestArea.inv.boxes.values()) if (b.items.contains(st)) return true;
        return false;
    }
    /** Turns an item lying on the ground. */
    public static void turnWorldItem(Object handle, float yawDeg) { if (handle instanceof Inventory.Stack st) st.wyaw = (float) Math.toRadians(yawDeg); }

    // ---- single items, by handle (each thing carried, worn or in a container is one)
    private static Inventory.Stack stack(Object h) { return h instanceof Inventory.Stack s ? s : null; }
    /** Gives one of an item and hands back its handle (null if there's no such item). */
    public static Object giveItem(String item) {
        if (TestArea.inv == null || item == null) return null;
        Inventory.Item it = TestArea.inv.items.get(item);
        if (it == null) it = TestArea.inv.items.get("Base." + item);
        if (it == null) return null;
        Inventory.Stack st = new Inventory.Stack(it);
        TestArea.inv.carried.add(st);
        return st;
    }
    /** Everything the player carries (pockets and hand), as handles. */
    public static java.util.List<Object> carried() {
        java.util.List<Object> l = new java.util.ArrayList<>();
        if (TestArea.inv == null) return l;
        l.addAll(TestArea.inv.carried);
        if (TestArea.inv.equipped != null && !TestArea.inv.carried.contains(TestArea.inv.equipped)) l.add(TestArea.inv.equipped);
        return l;
    }
    /** What the player is wearing, as handles. */
    public static java.util.List<Object> worn() { return TestArea.inv == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(TestArea.inv.worn); }
    public static Object held() { return TestArea.inv == null ? null : TestArea.inv.equipped; }
    public static String itemId(Object h) { return stack(h) == null ? null : stack(h).item.id; }
    public static int itemCondition(Object h) { return stack(h) == null ? 0 : stack(h).cond; }
    public static int itemConditionMax(Object h) { return stack(h) == null ? 0 : stack(h).item.condMax; }
    public static void setItemCondition(Object h, int c) { if (stack(h) != null) stack(h).cond = Math.max(0, Math.min(Math.max(1, stack(h).item.condMax), c)); }
    public static boolean isWorn(Object h) { return TestArea.inv != null && h != null && TestArea.inv.worn.contains(h); }
    public static boolean isHeld(Object h) { return TestArea.inv != null && h != null && TestArea.inv.equipped == h; }
    /** Is this exact item still with the player or in a container? */
    public static boolean itemExistsSomewhere(Object h) {
        if (stack(h) == null || TestArea.inv == null) return false;
        if (TestArea.inv.carried.contains(h) || TestArea.inv.worn.contains(h) || TestArea.inv.equipped == h) return true;
        for (Inventory.Box b : TestArea.inv.boxes.values()) if (b.items.contains(h)) return true;
        return false;
    }
    /** Takes this exact item away, wherever it is. */
    public static boolean removeItem(Object h) {
        Inventory.Stack s = stack(h);
        if (s == null || TestArea.inv == null) return false;
        boolean was = TestArea.inv.carried.remove(s) | TestArea.inv.worn.remove(s);
        if (TestArea.inv.equipped == s) { TestArea.inv.equipped = null; was = true; }
        for (Inventory.Box b : TestArea.inv.boxes.values()) was |= b.items.remove(s);
        return was;
    }
    // ---- containers in the world (a fridge, a crate, a shelf), by handle
    private static Inventory.Box box(Object h) { return h instanceof Inventory.Box b ? b : null; }
    /** The container a sprite on a square is, with the loot the game's own tables put in it; null if it isn't one. */
    public static Object containerAt(int x, int y, int z, String sprite) { return TestArea.inv == null || TestArea.map == null ? null : TestArea.inv.boxFor(x, y, z, sprite); }
    public static String containerName(Object h) { return box(h) == null ? "" : box(h).label; }
    public static float containerCapacity(Object h) { return box(h) == null ? 0f : box(h).capacity; }
    public static java.util.List<Object> containerItems(Object h) { return box(h) == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(box(h).items); }
    /** Puts one of an item into a container; its handle, or null. */
    public static Object containerAdd(Object h, String item) {
        if (box(h) == null || TestArea.inv == null || item == null) return null;
        Inventory.Item it = TestArea.inv.items.get(item);
        if (it == null) it = TestArea.inv.items.get("Base." + item);
        if (it == null) return null;
        Inventory.Stack st = new Inventory.Stack(it);
        box(h).items.add(st);
        return st;
    }
    /** Moves this exact item into a container (from the player or another container). */
    public static boolean containerPut(Object h, Object item) {
        if (box(h) == null || stack(item) == null) return false;
        removeItem(item);
        box(h).items.add(stack(item));
        return true;
    }
    /** The items lying on a tile's floor (none made if there are none). */
    public static java.util.List<Object> floorItems(int x, int y, int z) {
        if (TestArea.inv == null) return new java.util.ArrayList<>();
        Inventory.Box b = TestArea.inv.boxes.get("g" + x + "," + y + (z == 0 ? "" : "," + z));
        return b == null ? new java.util.ArrayList<>() : new java.util.ArrayList<>(b.items);
    }
    /** Is this exact item lying on some floor? */
    public static boolean floorItemThere(Object h) {
        if (stack(h) == null || TestArea.inv == null) return false;
        for (java.util.Map.Entry<String, Inventory.Box> e : TestArea.inv.boxes.entrySet()) if (e.getKey().startsWith("g") && e.getValue().items.contains(h)) return true;
        return false;
    }
    /** The floor of a tile as a container handle (made when something is put there). */
    public static Object floorBox(int x, int y, int z) { return TestArea.inv == null ? null : TestArea.inv.floorBox(x, y, z); }
    /** Moves this exact item onto a tile's floor. */
    public static boolean dropOnFloor(Object item, int x, int y, int z) {
        if (stack(item) == null || TestArea.inv == null) return false;
        removeItem(item);
        TestArea.inv.dropAt(stack(item), x + 0.3f + (float) Math.random() * 0.4f, y + 0.3f + (float) Math.random() * 0.4f, z);
        return true;
    }
    /** Moves this exact item into the player's pockets. */
    public static boolean takeIntoPockets(Object item) {
        if (stack(item) == null || TestArea.inv == null) return false;
        removeItem(item);
        TestArea.inv.carried.add(stack(item));
        return true;
    }
    // ---- the clock, the calendar and the weather
    /** Days since the game began (1 on the first day). */
    public static int dayNumber() { return TestArea.dayNumber; }
    /** {month 0..11, day of the month}. */
    public static int[] date() { return TestArea.world.date(TestArea.dayNumber); }
    /** The air temperature in Celsius. */
    public static float temperature() { return TestArea.world.airTemp(TestArea.dayNumber, TestArea.hour, TestArea.weather); }
    /** 0 clear, 1 rain, 2 storm. */
    public static int weather() { return TestArea.weather; }
    public static boolean snowing() { return Living.snowing(); }
    public static boolean waterOn() { return TestArea.world.waterOn(TestArea.dayNumber); }
    /** Is the player aiming (right mouse held)? */
    public static boolean aiming() { return TestArea.aiming; }
    /** The player's name on this save. */
    public static String playerName() { return TestArea.character == null ? "Player" : String.valueOf(TestArea.character); }

    // ---- crafting: the game's craft recipes (and enabled mods'), as Cairn's crafting list has them
    private static Crafting.Recipe recipe(String id) { return TestArea.crafting.byId(id); }
    public static java.util.List<String> recipes() { java.util.List<String> l = new java.util.ArrayList<>(); for (Crafting.Recipe r : TestArea.crafting.all) l.add(r.id); return l; }
    /** A recipe's label, category, seconds, mustLearn, skill, xp, onCreate, onTest, tags, inputs and outputs (as text); null if unknown. */
    public static java.util.Map<String, Object> recipeInfo(String id) {
        Crafting.Recipe r = recipe(id);
        if (r == null) return null;
        java.util.Map<String, Object> m = new java.util.HashMap<>();
        m.put("id", r.id); m.put("label", r.label); m.put("category", r.category == null ? "" : r.category);
        m.put("seconds", (double) r.seconds); m.put("mustLearn", r.mustLearn); m.put("skill", r.xpSkill); m.put("xp", (double) r.xpAmount);
        m.put("onCreate", r.onCreate); m.put("onTest", r.onTest); m.put("tags", r.tags);
        java.util.List<String> in = new java.util.ArrayList<>(), out = new java.util.ArrayList<>();
        for (Crafting.Input i : r.in) in.add(i.count + " x " + (i.items.isEmpty() ? "tag " + String.join("/", i.tags) : String.join("/", i.items)) + (i.keep ? " (kept)" : ""));
        for (Object[] o : r.out) out.add(o[0] + " x " + o[1]);
        m.put("inputs", in); m.put("outputs", out);
        return m;
    }
    /** A recipe's inputs as the game's InputScripts see them: count, kept, and its item and tag lists, live (a mod
     *  adding an item to one, as the Horse mod does for leathers, changes what the recipe takes). Null if unknown. */
    public static java.util.List<Object[]> recipeInputs(String id) {
        Crafting.Recipe r = recipe(id);
        if (r == null) return null;
        java.util.List<Object[]> l = new java.util.ArrayList<>();
        for (Crafting.Input i : r.in) l.add(new Object[]{i.count, i.keep, setView(i.items), setView(i.tags), i.text});
        return l;
    }
    private static java.util.List<Object> setView(java.util.Set<String> s) {
        return new java.util.AbstractList<Object>() {
            @Override public Object get(int i) { int k = 0; for (String x : s) if (k++ == i) return x; throw new IndexOutOfBoundsException(i); }
            @Override public int size() { return s.size(); }
            @Override public boolean add(Object o) { return s.add(String.valueOf(o)); }
            @Override public Object remove(int i) { Object x = get(i); s.remove(x); return x; }
            @Override public boolean remove(Object o) { return s.remove(String.valueOf(o)); }
            @Override public boolean contains(Object o) { return o != null && s.contains(String.valueOf(o)); }
        };
    }
    /** Does the player know it (always true for recipes that needn't be learned)? */
    public static boolean recipeKnown(String id) { Crafting.Recipe r = recipe(id); return r != null ? !r.mustLearn || TestArea.skills.recipes.contains(r.id) : id != null && TestArea.skills.recipes.contains(id); }
    public static void learnRecipe(String id) { Crafting.Recipe r = recipe(id); if (id != null) TestArea.skills.recipes.add(r != null ? r.id : id); }
    public static java.util.List<String> knownRecipes() { return new java.util.ArrayList<>(TestArea.skills.recipes); }
    /** Has the player what it takes, right now? */
    public static boolean canCraft(String id) { Crafting.Recipe r = recipe(id); return r != null && TestArea.inv != null && TestArea.crafting.canMake(r, TestArea.inv.carried); }
    /** Makes it at once (ingredients used, results given, mods told, practice gained). False if it can't be made. */
    public static boolean craft(String id) {
        Crafting.Recipe r = recipe(id);
        if (r == null || !canCraft(id) || !Mods.recipeTest(r.id, r.onTest)) return false;
        TestArea.crafting.make(r, TestArea.inv);
        Mods.recipeMade(r.id, r.onCreate, new java.util.ArrayList<Object>(TestArea.crafting.lastMade), new java.util.ArrayList<>(TestArea.crafting.lastUsed));
        if (!r.xpSkill.isEmpty()) TestArea.gain(r.xpSkill, r.xpAmount);
        return true;
    }

    // ---- skills, needs and traits
    /** A skill's level, 0..10, by the game's perk name ("Woodwork", "Aiming", "Strength"...). */
    public static int skillLevel(String perk) { return perk == null ? 0 : TestArea.skills.of(perk); }
    /** Practice in a skill; a level gained shows as it does for the player's own. */
    public static void addXp(String perk, float amount) { if (perk != null && amount > 0f) TestArea.gain(perk, amount); }
    public static float skillXp(String perk) { return perk == null ? 0f : TestArea.skills.xp.getOrDefault(perk, 0f); }
    /** hunger, thirst, fatigue, endurance or panic, each 0..1 (endurance: 1 is fresh). */
    public static float need(String name) {
        Needs n = TestArea.needs;
        return switch (String.valueOf(name).toLowerCase(java.util.Locale.ROOT)) {
            case "hunger" -> n.hunger; case "thirst" -> n.thirst; case "fatigue", "tired" -> n.tired;
            case "endurance" -> n.endurance; case "panic" -> n.panic; default -> 0f;
        };
    }
    public static void setNeed(String name, float v0) {
        Needs n = TestArea.needs;
        float v = Math.max(0f, Math.min(1f, v0));
        switch (String.valueOf(name).toLowerCase(java.util.Locale.ROOT)) {
            case "hunger" -> n.hunger = v; case "thirst" -> n.thirst = v; case "fatigue", "tired" -> n.tired = v;
            case "endurance" -> n.endurance = v; case "panic" -> n.panic = v; default -> { }
        }
    }
    /** Does the player have this trait (the game's ids, any case: "Athletic", "fastlearner")? */
    public static boolean hasTrait(String id) {
        if (id == null) return false;
        String want = id.toLowerCase(java.util.Locale.ROOT).replace("base:", "");
        for (String t : traits()) if (t.toLowerCase(java.util.Locale.ROOT).equals(want)) return true;
        return false;
    }
    public static java.util.List<String> traits() { return new java.util.ArrayList<>(TestArea.skills.traits); }

    // ---- vehicles, by handle (what vehicleDriven, vehicles and spawnVehicleHandle give)
    private static Vehicles.Car car(Object h) { return h instanceof Vehicles.Car c ? c : null; }
    /** The vehicle the player is driving or riding, or null. */
    public static Object vehicleDriven() { return TestArea.vehicles == null ? null : TestArea.vehicles.driving; }
    /** Every vehicle in the world right now. */
    public static java.util.List<Object> vehicles() { return TestArea.vehicles == null ? java.util.List.of() : new java.util.ArrayList<>(TestArea.vehicles.cars); }
    /** Like spawnVehicleAt, giving the vehicle's handle (null if it couldn't be put there). */
    public static Object spawnVehicleHandle(String script, int skin, int x, int y, float yawDeg) {
        if (TestArea.vehicles == null || TestArea.map == null) return null;
        return TestArea.vehicles.spawn(script, skin, x + 0.5f, y + 0.5f, (float) Math.toRadians(yawDeg), TestArea.map);
    }
    /** Is it still in the world? */
    public static boolean vehicleExists(Object h) { return car(h) != null && TestArea.vehicles.cars.contains(car(h)); }
    public static String vehicleScript(Object h) { return car(h) == null ? "" : "Base." + car(h).kind.id; }
    public static boolean vehicleIsMod(Object h) { return car(h) != null && car(h).kind.modded; }
    /** The height of one floor in world units (the game's 2.449 metres). */
    public static float levelHeight() { return cairn.view.CameraRig.LEVEL_HEIGHT; }
    /** A vehicle a mod puts up in the air (a helicopter): world height y (world units); null if there's no such vehicle. */
    public static Object spawnVehicleAir(String script, float x, float z, float yawDeg, float y) {
        return TestArea.vehicles == null ? null : TestArea.vehicles.spawnAir(script, x, z, (float) Math.toRadians(yawDeg), y);
    }
    /** Where a vehicle's body is: {x, z, world height of its base, yaw, pitch, roll} (angles in degrees). */
    public static float[] vehiclePose(Object h) {
        Vehicles.Car c = car(h);
        if (c == null) return new float[6];
        return new float[]{c.x, c.z, c.baseY(), (float) Math.toDegrees(c.yaw), (float) Math.toDegrees(c.pitch), (float) Math.toDegrees(c.roll)};
    }
    /** A mod places a vehicle's body: y below zero puts it back on the ground; angles in degrees (NaN keeps one). */
    public static void setVehiclePose(Object h, float x, float z, float y, float yawDeg, float pitchDeg, float rollDeg) {
        Vehicles.Car c = car(h);
        if (c == null) return;
        if (!Float.isNaN(x)) c.x = x;
        if (!Float.isNaN(z)) c.z = z;
        if (!Float.isNaN(y)) c.air = y;
        if (!Float.isNaN(yawDeg)) c.yaw = (float) Math.toRadians(yawDeg);
        if (!Float.isNaN(pitchDeg)) { c.pitch = (float) Math.toRadians(pitchDeg); c.pitchV = 0f; }
        if (!Float.isNaN(rollDeg)) { c.roll = (float) Math.toRadians(rollDeg); c.rollV = 0f; }
    }
    /** Shows or hides one of a vehicle part's models (model null: all of that part's). */
    public static void setVehicleModelVisible(Object h, String part, String model, boolean shown) {
        Vehicles.Car c = car(h);
        if (c == null) return;
        for (Vehicles.PartModel pm : c.kind.partModels) if (pm.part.equals(part) && (model == null || pm.model.equals(model))) c.modelVis.put(pm.part + "/" + pm.model, shown);
    }
    public static boolean vehicleModelVisible(Object h, String part, String model) {
        Vehicles.Car c = car(h);
        if (c == null) return false;
        Boolean v = c.modelVis.get(part + "/" + model);
        return v != null ? v : !c.kind.hiddenParts.contains(part);
    }
    /** A part's animation from the vehicle script: a looping one ("Run") keeps the part turning; a one-off or null leaves it still. */
    public static void playVehiclePartAnim(Object h, String part, String anim) {
        Vehicles.Car c = car(h);
        if (c == null) return;
        String l = anim == null ? "" : anim.toLowerCase(java.util.Locale.ROOT);
        if (l.contains("run") || l.contains("loop")) c.partAnim.put(part, anim); else c.partAnim.remove(part);
    }
    /** The Lua init function each part of a vehicle names in its script: {part id, function name}. */
    public static java.util.List<String[]> vehiclePartInits(Object h) {
        Vehicles.Car c = car(h);
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (c != null) for (var e : c.kind.partInit.entrySet()) out.add(new String[]{e.getKey(), e.getValue()});
        return out;
    }
    /** {x, z, yaw in degrees}. */
    public static float[] vehiclePos(Object h) { Vehicles.Car c = car(h); return c == null ? new float[3] : new float[]{c.x, c.z, (float) Math.toDegrees(c.yaw)}; }
    /** Speed in the game's km/h (negative backwards). */
    public static float vehicleSpeedKmh(Object h) { return car(h) == null ? 0f : car(h).speed / 0.22f; }
    public static boolean vehicleEngineOn(Object h) { return car(h) != null && car(h).engine; }
    public static void setVehicleEngine(Object h, boolean on) { Vehicles.Car c = car(h); if (c != null) c.engine = on && c.fuel > 0f && c.body > 0f; }
    /** How hard the driver presses on, -1..1. */
    public static float vehicleThrottle(Object h) { return car(h) == null ? 0f : car(h).throttle; }
    /** Fuel or charge, 0..1 of the tank. */
    public static float vehicleFuel(Object h) { return car(h) == null ? 0f : car(h).fuel; }
    public static void setVehicleFuel(Object h, float f) { Vehicles.Car c = car(h); if (c != null) { c.fuel = Math.max(0f, Math.min(1f, f)); if (c.fuel <= 0f) c.engine = false; } }
    /** The tank's size from the vehicle's script (the game's GasTank capacity). */
    public static float vehicleTankCapacity(Object h) { return car(h) == null ? 0f : car(h).kind.tankCapacity; }
    /** Body condition 0..100. */
    public static float vehicleBody(Object h) { return car(h) == null ? 0f : car(h).body; }
    public static void setVehicleBody(Object h, float b) { if (car(h) != null) car(h).body = Math.max(0f, Math.min(100f, b)); }
    public static int vehicleSkin(Object h) { return car(h) == null ? 0 : car(h).paint; }
    public static int vehicleSkinCount(Object h) { Vehicles.Car c = car(h); return c == null ? 0 : c.kind.modded ? Math.max(1, c.kind.skins.length) : Vehicles.PAINT.length; }
    public static void setVehicleSkin(Object h, int skin) { Vehicles.Car c = car(h); if (c != null) c.paint = Math.floorMod(skin, Math.max(1, vehicleSkinCount(h))); }
    /** A top speed for this one vehicle, in the game's km/h (what its script's maxSpeed is in); 0 or less puts the script's back. */
    public static void setVehicleMaxSpeed(Object h, float kmh) { Vehicles.Car c = car(h); if (c != null) c.topOverride = kmh <= 0f ? -1f : Math.max(1f, Math.min(30f, kmh * 0.22f)); }
    public static float vehicleMaxSpeed(Object h) { return car(h) == null ? 0f : car(h).top() / 0.22f; }
    public static int vehicleSeats(Object h) { return car(h) == null ? 0 : car(h).kind.seats; }
    /** Takes a vehicle out of the world. */
    public static void removeVehicle(Object h) { Vehicles.Car c = car(h); if (c != null && TestArea.vehicles.driving != c) TestArea.vehicles.cars.remove(c); }
    // ---- sounds by name: the game's files, or names a mod's scripts define
    public static void playSound(String name, float volume) { if (name != null) Sound.play(name, volume); }
    /** A sound that keeps going at this volume until set to 0. */
    /** A sound out in the world at (x, z): it fades with distance (range in tiles). */
    public static void soundAt(String name, float x, float z, float volume, float range) { if (name != null) Sound.at(name, x, z, volume, range); }
    /** A looping sound out in the world, at its volume for where it is now (call again as it moves). */
    public static void loopSoundAt(String name, float x, float z, float volume, float range) {
        if (name == null) return;
        float d = (float) Math.hypot(x - playerX(), z - playerZ());
        float g = d >= range ? 0f : 1f - d / range;
        Sound.loop(name, volume * g * g);
    }
    /** How long a sound lasts in seconds (below zero while it's still being read, or if it can't be). */
    public static float soundLength(String name) { return name == null ? -1f : Sound.length(name); }
    public static boolean soundFailed(String name) { return name != null && Sound.failures().contains(name); }
    /** Sounds that couldn't be found or read (for checks). */
    public static java.util.List<String> soundFailures() { return Sound.failures(); }
    public static void loopSound(String name, float volume) { if (name != null) Sound.loop(name, volume); }
    public static boolean soundLooping(String name) { return name != null && Sound.looping(name); }

    // ---- doors and windows (an edge: the north or west side of a square) and the planks nailed over them
    private static String doorK(int x, int y, int z, boolean north) { return RiverMap.doorKey(x, y, z, north); }
    private static String windowK(int x, int y, int z, boolean north) { return RiverMap.windowKey(x, y, z, north); }
    /** The door sprite on that edge, or null. */
    public static String doorSprite(int x, int y, int z, boolean north) { return TestArea.map == null ? null : TestArea.map.doorSprite(x, y, z, north); }
    public static boolean doorOpen(int x, int y, int z, boolean north) { return TestArea.map != null && TestArea.map.doorOpen(x, y, z, north); }
    /** Opens or shuts a door as the player would (it swings, double doors move together); false if it can't move. */
    public static boolean setDoorOpen(int x, int y, int z, boolean north, boolean open) {
        RiverMap m = TestArea.map;
        if (m == null || doorSprite(x, y, z, north) == null) return false;
        String k = doorK(x, y, z, north);
        if (open == m.openDoors.contains(k)) return true;
        if (open && (m.barricades.containsKey(k) || m.lockedDoors.contains(k))) return false;
        if (m.brokenDoors.contains(k)) return false;
        if (open) m.openDoors.add(k); else m.openDoors.remove(k);
        m.spreadDoor(x, y, z, north, open);
        TestArea.swingDoor(x, y, z, north, open, -1f);
        Sound.play(open ? "dooropen" : "doorclose", 0.6f);
        TestArea.builtLit = -1f;
        return true;
    }
    public static boolean doorLocked(int x, int y, int z, boolean north) { return TestArea.map != null && TestArea.map.lockedDoors.contains(doorK(x, y, z, north)); }
    public static void setDoorLocked(int x, int y, int z, boolean north, boolean locked) {
        if (TestArea.map == null) return;
        if (locked) TestArea.map.lockedDoors.add(doorK(x, y, z, north)); else TestArea.map.lockedDoors.remove(doorK(x, y, z, north));
    }
    public static boolean doorBroken(int x, int y, int z, boolean north) { return TestArea.map != null && TestArea.map.brokenDoors.contains(doorK(x, y, z, north)); }
    /** 0 shut, 1 open, 2 smashed. */
    public static int windowState(int x, int y, int z, boolean north) { return TestArea.map == null ? 0 : TestArea.map.windowState(x, y, z, north); }
    public static void setWindowState(int x, int y, int z, boolean north, int state) {
        if (TestArea.map == null) return;
        String k = windowK(x, y, z, north);
        int was = TestArea.map.windowStates.getOrDefault(k, 0);
        if (was == 2 && state != 2) return;          // smashed glass stays smashed
        if (state <= 0) TestArea.map.windowStates.remove(k); else TestArea.map.windowStates.put(k, Math.min(2, state));
        if (state == 2 && was != 2) Sound.play("smashwindow", 0.6f);
        TestArea.builtLit = -1f;
    }
    /** Planks over a door (window false) or window (true): 0..4. */
    public static int planks(int x, int y, int z, boolean north, boolean window) {
        return TestArea.map == null ? 0 : TestArea.map.barricades.getOrDefault(window ? windowK(x, y, z, north) : doorK(x, y, z, north), 0);
    }
    public static void setPlanks(int x, int y, int z, boolean north, boolean window, int n) {
        if (TestArea.map == null) return;
        String k = window ? windowK(x, y, z, north) : doorK(x, y, z, north);
        n = Math.max(0, Math.min(4, n));
        if (n == 0) TestArea.map.barricades.remove(k); else TestArea.map.barricades.put(k, n);
        if (n > 0 && !window) TestArea.map.openDoors.remove(k);   // a door is nailed shut
        TestArea.builtLit = -1f;
    }

    // ---- tiles: the pictures (sprites) standing on each square, which mods add to and take from
    /** Is there a picture for this sprite name, in the game's packs or an enabled mod's own tile sheets? */
    public static boolean tileKnown(String sprite) {
        // any sprite with a picture in the game's packs or an enabled mod's (its texturepacks/*.pack)
        return TestArea.map != null && sprite != null && !sprite.isEmpty() && TestArea.map.hasArt(sprite);
    }
    /** Adds a sprite to a square (the game's AddTileObject): floors go underneath. Kept in the save. False if unknown. */
    public static boolean addTile(int x, int y, int z, String sprite) {
        if (!tileKnown(sprite) || z < 0 || z >= RiverMap.LEVELS) return false;
        TestArea.map.addSprite(x, y, z, sprite);
        TestArea.builtLit = -1f;
        return true;
    }
    /** Takes a sprite off a square (the game's RemoveTileObject). False if it wasn't there. */
    public static boolean removeTile(int x, int y, int z, String sprite) {
        if (TestArea.map == null || sprite == null || !spritesAt(x, y, z).contains(sprite)) return false;
        TestArea.map.removeSprite(x, y, z, sprite);
        TestArea.builtLit = -1f;
        return true;
    }
    /** What the game calls a sprite's piece of furniture ("Oak Table"), or "" when it has no name. */
    public static String tileName(String sprite) {
        if (TestArea.map == null || sprite == null) return "";
        String g = TestArea.map.groupName.getOrDefault(sprite, ""), c = TestArea.map.customName.getOrDefault(sprite, "");
        return (g.isEmpty() ? "" : g + " ") + c;
    }
    /** Turns the player to look at a point on the map. */
    public static void faceTowards(float x, float z) {
        float dx = x - TestArea.px, dz = z - TestArea.pz, l = (float) Math.hypot(dx, dz);
        if (l > 0.01f) { TestArea.fx = dx / l; TestArea.fz = dz / l; }
    }
    /** Is the town's electricity still on? */
    public static boolean powerOn() { return TestArea.world.powerOn(TestArea.dayNumber); }

    /** Is this square blocked (a wall, a tree, a car...)? x and y are the game's square numbers. */
    public static boolean blocked(int x, int y) {
        if (TestArea.map == null) return true;
        return TestArea.map.blockedAt(x + 0.5f, y + 0.5f, 0.3f, 0) || (TestArea.vehicles != null && TestArea.vehicles.inside(x + 0.5f, y + 0.5f, 0.3f));
    }
    /** A vehicle on a given square (the game's addVehicleDebug), facing yawDeg (0 = south, the game's IsoDirections.S). */
    public static boolean spawnVehicleAt(String script, int skin, int x, int y, float yawDeg) {
        if (TestArea.vehicles == null || TestArea.map == null) return false;
        return TestArea.vehicles.spawn(script, skin, x + 0.5f, y + 0.5f, (float) Math.toRadians(yawDeg), TestArea.map) != null;
    }
    /** Vehicles enabled mods add in their scripts (script names, like "AtomicEBike_Commuter"). */
    public static java.util.List<String> modVehicles() { return TestArea.vehicles == null ? java.util.List.of() : TestArea.vehicles.modKinds(); }
    /** Puts a vehicle (a mod's or the game's, by script name) next to the player, facing the way they face; skin picks its paint.
     *  False when there's no such vehicle or no room nearby. */
    public static boolean spawnVehicle(String script, int skin) {
        if (TestArea.vehicles == null || TestArea.map == null || !TestArea.inWorld) return false;
        float fl = (float) Math.hypot(TestArea.fx, TestArea.fz);
        float dx = fl > 0f ? TestArea.fx / fl : 0f, dz = fl > 0f ? TestArea.fz / fl : 1f;
        float yaw = (float) Math.atan2(dx, dz);
        for (float dist : new float[]{2.5f, 3.5f, 5f}) for (int turn = 0; turn < 8; turn++) {
            double a = Math.atan2(dx, dz) + turn * Math.PI / 4;
            float x = TestArea.px + (float) Math.sin(a) * dist, z = TestArea.pz + (float) Math.cos(a) * dist;
            if (TestArea.vehicles.spawn(script, skin, x, z, yaw, TestArea.map) != null) return true;
        }
        return false;
    }
    /** The display name of an item id (the game's name, else its id). */
    public static String itemName(String id) { Inventory.Item it = TestArea.inv == null ? null : TestArea.inv.items.get(id); return it == null || it.name == null || it.name.isEmpty() ? id : it.name; }
    /** Every vehicle kind the game and enabled mods define, by its script id. */
    public static java.util.List<String> vehicleKinds() { return TestArea.vehicles == null ? java.util.List.of() : new java.util.ArrayList<>(new java.util.TreeSet<>(TestArea.vehicles.kinds.keySet())); }
    /** Every item id from the game's scripts (and enabled mods'). */
    public static java.util.List<String> itemIds() { return TestArea.inv == null ? java.util.List.of() : new java.util.ArrayList<>(TestArea.inv.items.keySet()); }
    private static boolean same(String have, String want) {
        String bare = want.substring(want.indexOf('.') + 1);
        return have.equals(want) || have.equals(bare) || have.endsWith("." + bare) && !want.contains(".");
    }
    /** How many of an item the player carries (in pockets or in hand); "Base.Apple" or "Apple". */
    public static int itemCount(String item) {
        if (TestArea.inv == null || item == null) return 0;
        int n = 0;
        for (Inventory.Stack s : TestArea.inv.carried) if (same(s.item.id, item)) n++;
        if (TestArea.inv.equipped != null && !TestArea.inv.carried.contains(TestArea.inv.equipped) && same(TestArea.inv.equipped.item.id, item)) n++;
        return n;
    }
    /** Takes one of an item from the player (pockets first, then the hand). False if they have none. */
    public static boolean takeItem(String item) {
        if (TestArea.inv == null || item == null) return false;
        for (Inventory.Stack s : TestArea.inv.carried) if (same(s.item.id, item)) {
            TestArea.inv.carried.remove(s);
            if (TestArea.inv.equipped == s) TestArea.inv.equipped = null;
            return true;
        }
        if (TestArea.inv.equipped != null && same(TestArea.inv.equipped.item.id, item)) { TestArea.inv.equipped = null; return true; }
        return false;
    }
    /** The ids of everything the player carries, one entry per item. */
    public static java.util.List<String> carriedItems() {
        java.util.List<String> l = new java.util.ArrayList<>();
        if (TestArea.inv == null) return l;
        for (Inventory.Stack s : TestArea.inv.carried) l.add(s.item.id);
        if (TestArea.inv.equipped != null && !TestArea.inv.carried.contains(TestArea.inv.equipped)) l.add(TestArea.inv.equipped.item.id);
        return l;
    }
    public static boolean itemExists(String item) { return TestArea.inv.items.containsKey(item) || TestArea.inv.items.containsKey("Base." + item); }

    public static int zombies() { return TestArea.zs.length; }

    /** A zombie's animation variables (a mod's setVariable): Crossed's walk/idle styles and the rest. */
    private static final java.util.Map<float[], java.util.Map<String, Object>> zombieVars = new java.util.WeakHashMap<>();
    public static void setZombieVar(Object handle, String key, Object value) {
        if (!(handle instanceof Object[] a) || a.length != 2 || !(a[0] instanceof float[] row)) return;
        java.util.Map<String, Object> m = zombieVars.computeIfAbsent(row, k -> new java.util.HashMap<>());
        if (value == null) m.remove(key); else m.put(key, value);
    }
    /** What a mod last set on this zombie (empty when it set nothing). */
    public static java.util.Map<String, Object> zombieVars(float[] row) {
        java.util.Map<String, Object> m = row == null ? null : zombieVars.get(row);
        return m == null ? java.util.Map.of() : m;
    }

    /** What a mod put in a zombie's hands (setPrimaryHandItem / setSecondaryHandItem): {primary, secondary} full types. */
    private static final java.util.Map<float[], String[]> zombieHands = new java.util.WeakHashMap<>();
    public static void setZombieHand(Object handle, int which, String fullType) {
        if (!(handle instanceof Object[] a) || a.length != 2 || !(a[0] instanceof float[] row)) return;
        String[] h = zombieHands.computeIfAbsent(row, k -> new String[2]);
        h[which] = fullType;
    }
    /** The weapon a zombie is holding (primary first), or null when its hands are empty. */
    public static String zombieHeldItem(float[] row) {
        String[] h = row == null ? null : zombieHands.get(row);
        if (h == null) return null;
        String p = h[0], s = h[1];
        return (p != null && !p.isEmpty()) ? p : (s != null && !s.isEmpty()) ? s : null;
    }

    /** Which zombies are sprinters (Crossed's ZombieLore.SprinterPercentage): getSpeedType answers from this. */
    private static final java.util.Map<float[], Boolean> zombieSprinters = new java.util.WeakHashMap<>();
    public static void setZombieSprinter(float[] row, boolean sprinter) {
        if (row != null) zombieSprinters.put(row, sprinter);
    }
    public static boolean isSprinter(Object handle) {
        if (handle instanceof Object[] a && a.length == 2 && a[0] instanceof float[] row) return Boolean.TRUE.equals(zombieSprinters.get(row));
        return false;
    }

    /** The state a zombie is in this frame, when the engine knows better than idle/walk (attacking a car): mods read it. */
    private static final java.util.Map<float[], String> zombieStateNames = new java.util.WeakHashMap<>();
    public static void setZombieStateName(float[] row, String name) {
        if (row == null) return;
        if (name == null || name.isEmpty()) zombieStateNames.remove(row); else zombieStateNames.put(row, name);
    }
    public static String zombieStateName(float[] row) { return row == null ? null : zombieStateNames.get(row); }

    /** Attack staging: a wind-up pose, then the swing, and a miss pose when the bite is blocked. */
    private static final java.util.Map<float[], Float> attackWindup = new java.util.WeakHashMap<>();
    public static void setAttackWindup(float[] row, float t) { if (row == null) return; if (t <= 0f) attackWindup.remove(row); else attackWindup.put(row, t); }
    public static float attackWindup(float[] row) { Float f = row == null ? null : attackWindup.get(row); return f == null ? 0f : f; }
    private static final java.util.Set<float[]> attackMissed = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    public static void setAttackMiss(float[] row, boolean m) { if (row == null) return; if (m) attackMissed.add(row); else attackMissed.remove(row); }
    public static boolean attackMiss(float[] row) { return row != null && attackMissed.contains(row); }
    private static final java.util.Set<float[]> inAttackRange = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    public static boolean enterAttackRange(float[] row) { return row != null && inAttackRange.add(row); }
    public static void leaveAttackRange(float[] row) { if (row != null) inAttackRange.remove(row); }

    /** The edge a zombie is pressed against (N/S/W/E), so mods' fence climbs and collisions know it is blocked. */
    private static final java.util.Map<float[], String> zombieCollision = new java.util.WeakHashMap<>();
    public static void setZombieCollision(float[] row, String dir) { if (row == null) return; if (dir == null) zombieCollision.remove(row); else zombieCollision.put(row, dir); }
    public static String zombieCollision(float[] row) { return row == null ? null : zombieCollision.get(row); }

    /** The zombie that last hurt the player (Crossed's execution finds it through getAttackedBy). */
    private static volatile float[] playerAttacker;
    public static void setPlayerAttacker(float[] row) { playerAttacker = row; }
    public static float[] playerAttacker() { return playerAttacker; }
    /** Set one of a zombie's animation variables from the engine (the mod's AnimSets read them). */
    public static void setZombieVarRow(float[] row, String key, Object value) {
        if (row == null) return;
        java.util.Map<String, Object> m = zombieVars.computeIfAbsent(row, k -> new java.util.HashMap<>());
        if (value == null) m.remove(key); else m.put(key, value);
    }
    /** The game's animation "Weapon" variable for an item: 1handed, 2handed, knife, spear, heavy, handgun, firearm. */
    public static String weaponVar(String itemId) {
        Inventory.Item it = itemId == null || TestArea.inv == null ? null : TestArea.inv.items.get(itemId);
        if (it == null) return "";
        if (it.ranged) return it.reloadKind != null && it.reloadKind.toLowerCase(java.util.Locale.ROOT).contains("handgun") ? "handgun" : "firearm";
        String s = it.swingAnim == null ? "" : it.swingAnim.toLowerCase(java.util.Locale.ROOT);
        if (s.equals("stab")) return "knife";
        if (s.equals("spear")) return "spear";
        if (s.equals("heavy")) return "heavy";
        return TestArea.twoHanded(it) ? "2handed" : "1handed";
    }
    /** More zombies, placed around you the way the game places them. */
    // ---- zombies, by handle: {row, life}. A row is reused when its zombie dies, so the life tells them apart
    private static float[] zrow(Object h) {
        if (!(h instanceof Object[] a) || a.length != 2 || !(a[0] instanceof float[] q) || !(a[1] instanceof Float life)) return null;
        if (q[17] != life) return null;   // that zombie is dead; this row is someone new
        for (float[] r : TestArea.zs) if (r == q) return q;
        return null;
    }
    private static Object zhandle(float[] q) { return new Object[]{q, q[17]}; }
    /** Zombies within this many tiles of a point (the world's live ones), nearest first. */
    public static java.util.List<Object> zombiesNear(float x, float z, float radius) {
        java.util.List<float[]> l = new java.util.ArrayList<>();
        if (!TestArea.zombiesOn) return new java.util.ArrayList<>();
        for (float[] q : TestArea.zs) if (q[3] > 0f && Math.hypot(q[0] - x, q[1] - z) <= radius) l.add(q);
        l.sort((a, b) -> Double.compare(Math.hypot(a[0] - x, a[1] - z), Math.hypot(b[0] - x, b[1] - z)));
        java.util.List<Object> out = new java.util.ArrayList<>();
        for (float[] q : l) out.add(zhandle(q));
        return out;
    }
    public static boolean zombieAlive(Object h) { float[] q = zrow(h); return q != null && q[3] > 0f; }
    /** {x, z, level, yaw in degrees}; zeros once it's dead. */
    public static float[] zombiePos(Object h) { float[] q = zrow(h); return q == null ? new float[4] : new float[]{q[0], q[1], q[8], (float) Math.toDegrees(q[7])}; }
    public static void setZombiePos(Object h, float x, float z) { float[] q = zrow(h); if (q != null) { q[0] = x; q[1] = z; } }
    /** Health 0..100 (the game's 0..1 times 100). */
    public static float zombieHealth(Object h) { float[] q = zrow(h); return q == null ? 0f : q[3]; }
    public static void setZombieHealth(Object h, float hp) { float[] q = zrow(h); if (q == null) return; q[3] = hp; if (hp <= 0f) TestArea.killZombie(q); }
    public static void killZombie(Object h) { float[] q = zrow(h); if (q != null) { q[3] = 0f; TestArea.killZombie(q); } }
    /** 0 wandering, 1 heard something, 2 chasing. */
    public static int zombieState(Object h) { float[] q = zrow(h); return q == null ? 0 : (int) q[11]; }
    /** Knocks it back for a moment (it flinches and can't attack). */
    public static void stunZombie(Object h, float seconds) { float[] q = zrow(h); if (q != null) { q[4] = 0.2f; q[10] = Math.max(q[10], seconds); } }
    /** Sends it towards a point, as a noise would. */
    public static void zombieGoTo(Object h, float x, float z) { float[] q = zrow(h); if (q != null) { q[11] = 1f; q[12] = x; q[13] = z; q[14] = 30f; } }
    public static float zombieSpeed(Object h) { float[] q = zrow(h); return q == null ? 0f : q[2]; }
    public static void setZombieSpeed(Object h, float s) { float[] q = zrow(h); if (q != null) q[2] = Math.max(0.1f, Math.min(4f, s)); }
    /** A new zombie standing at x, z (ground floor); its handle. */
    public static Object spawnZombieAt(float x, float z) {
        float[][] more = java.util.Arrays.copyOf(TestArea.zs, TestArea.zs.length + 1);
        float[] q = new float[18];
        q[5] = TestArea.rnd.nextInt(24);
        q[2] = 0.8f + TestArea.rnd.nextFloat() * 0.8f;
        q[3] = 100f;
        q[0] = x; q[1] = z; q[7] = TestArea.rnd.nextFloat() * 6.28f;
        more[more.length - 1] = q;
        TestArea.zs = more;
        TestArea.zombiesOn = true;
        return zhandle(q);
    }
    /** A noise the zombies within reach turn towards. */
    public static void makeNoise(float x, float z, float radius) { TestArea.makeNoise(x, z, radius); }

    /** A blood splat on the ground (the game's addBloodSplat): size ~1 is a tile. */
    public static void addBloodSplat(float x, float z, int level, float size) { WorldFx.addBlood(x, z, level, size, 0.55f); }
    public static int bloodSplats() { return WorldFx.bloodCount(); }
    public static void clearBloodSplats() { WorldFx.clearBlood(); }

    /** Light a fire on the ground (the game's IsoFireManager.StartFire): radius in tiles. */
    public static int startFire(float x, float z, int level, int radius) { return Living.startFire(x, z, level, radius); }
    public static int burningFires() { return Living.burning.size(); }

    /** Fire Zomboid's LoadChunk for a map chunk so mods place their world props there (Crossed's decor). */
    public static void fireLoadChunk(int cx, int cz) { if (frontEnd != null) frontEnd.call("eval", "CrossedFireLoadChunk(" + cx + "," + cz + ")"); }

    /** A dead body on the ground (the game's createRandomDeadBody): a corpse with a random look. */
    public static void spawnDeadBody(float x, float z, int level) {
        if (TestArea.inv == null) return;
        if (TestArea.inv.corpses.size() > 120) return;   // a mod's decor pass can't fill the world with bodies
        int look = TestArea.rnd.nextInt(24);
        TestArea.inv.addCorpse(x, z, TestArea.rnd.nextFloat() * 6.28f, look, look % 4 >= 2, Math.max(0, Math.min(3, level)));
    }

    public static void spawnZombies(int count) {
        int n = Math.max(1, Math.min(300, count));
        float[][] more = java.util.Arrays.copyOf(TestArea.zs, TestArea.zs.length + n);
        for (int i = TestArea.zs.length; i < more.length; i++) {
            more[i] = new float[18];
            more[i][5] = TestArea.rnd.nextInt(24);
            more[i][2] = 0.8f + TestArea.rnd.nextFloat() * 0.8f;
            more[i][3] = 100f;
            TestArea.spawn(more[i]);
        }
        TestArea.zs = more;
        TestArea.zombiesOn = true;
    }
    // ---------------------------------------------------------------- people made from zombie bodies (NPC mods)
    /** Makes this zombie a person: it stops hunting, is drawn alive and dressed, and walks where zombieGoTo sends it. */
    /** Is this zombie knocked to the ground? */
    public static boolean zombieOnFloor(Object h) { float[] q = zrow(h); return q != null && ZombieDown.down(q); }
    /** A person body starts climbing ("fence" / "window") to a point; false if it's already climbing or isn't a person. */
    public static boolean npcClimb(Object h, String kind, float tx, float tz) {
        float[] q = zrow(h);
        Npcs.Npc n = q == null ? null : Npcs.of(q);
        if (n == null || !n.climb.isEmpty() || q[3] <= 0f) return false;
        n.climb = kind; n.climbT = 0f; n.climbDur = kind.equals("window") ? 1.8f : 1.5f;
        n.climbFx = q[0]; n.climbFz = q[1]; n.climbTx = tx; n.climbTz = tz;
        return true;
    }
    /** "fence" or "window" while a person body is climbing, else "". */
    public static String npcClimbing(Object h) { float[] q = zrow(h); Npcs.Npc n = q == null ? null : Npcs.of(q); return n == null ? "" : n.climb; }
    /** Can a person stand at this point on its level (no wall or object there)? */
    public static boolean npcCanStand(Object h, float x, float z) { float[] q = zrow(h); return q != null && TestArea.map != null && !TestArea.map.blockedAt(x, z, 0.2f, (int) q[8]); }
    /** The map's rooms touching a box of tiles: {name, level, int[] rects (x, y, w, h)...}. */
    public static java.util.List<Object[]> roomsIn(int x, int y, int w, int h) { return TestArea.map == null ? java.util.List.of() : TestArea.map.roomsIn(x, y, w, h); }
    public static Npcs.Npc npc(Object h) { return Npcs.make(zrow(h)); }
    /** The person this zombie was made into, or null if it's still a zombie. */
    public static Npcs.Npc npcOf(Object h) { float[] q = zrow(h); return q == null ? null : Npcs.of(q); }
    /** Back to being a zombie. */
    public static void unNpc(Object h) { float[] q = zrow(h); if (q != null) Npcs.forget(q); }
    public static int npcCount() { return Npcs.count(); }
    /** Puts a person on your side (a squad member): zombies go for it as they go for you, and your swings pass it by. */
    public static void npcFriend(Object h, boolean friend) { Npcs.Npc n = npcOf(h); if (n != null) n.friend = friend; }
    /** Harm zombies did to a friend since you last asked (0 when none); you decide what it does to them. */
    public static float npcTakeHurt(Object h) { Npcs.Npc n = npcOf(h); if (n == null) return 0f; float v = n.hurt; n.hurt = 0f; return v; }
    /** Plays one of the game's animations on a person (anims_X/Bob, like "Bob_HitReact_01"); hold keeps its last frame (lying down). */
    public static void npcPlay(Object h, String clip, boolean hold) { Npcs.Npc n = npcOf(h); if (n != null) { n.clip = clip == null ? "" : clip; n.clipHold = hold; n.clipT = 0f; } }
    public static void npcStopClip(Object h) { Npcs.Npc n = npcOf(h); if (n != null) n.clip = ""; }
    /** The animation the game swings this weapon with (item id, null for fists), for npcPlay. */
    public static String swingAnimFor(String item) {
        Inventory.Item w = item == null || TestArea.inv == null ? null : TestArea.inv.items.get(item.contains(".") ? item : "Base." + item);
        Characters.Clip c = TestArea.swingClip(w, false);
        if (c == null || c.name == null) return "Bob_AttackBat";
        String nm = c.name.replace('\\', '/');
        nm = nm.substring(nm.lastIndexOf('/') + 1);
        return nm.endsWith(".x") ? nm.substring(0, nm.length() - 2) : nm;
    }
    /** How long one of the game's animations lasts, in seconds (0 if there's no such animation). */
    public static float animLength(String clip) { Characters.Clip c = clip == null ? null : TestArea.bobClip(clip); return c == null ? 0f : c.seconds(); }

    // ---------------------------------------------------------------- strategy camera and mouse (squad mods)
    /** The mod uses the mouse itself (selection boxes, orders): no swings, aiming or right-click menu while it's on. */
    public static void takeMouse(boolean taken) { mouseTaken = taken; }
    /** A labelled place on the world map (M), in a colour; the same id moves it. */
    public static void mapMark(String id, String label, float x, float z, float r, float g, float b) { WorldMap.modMarks.put(id, new float[]{x, z, r, g, b}); WorldMap.modLabels.put(id, label == null ? "" : label); }
    public static void mapUnmark(String id) { WorldMap.modMarks.remove(id); WorldMap.modLabels.remove(id); }
    /** How fast the world runs: 0 paused, 1 normal, 2 or 3 faster. The camera, the UI and mods' realDt() keep real time. */
    public static void setWorldSpeed(float s) { worldSpeed = Math.max(0f, Math.min(4f, s)); }
    public static float worldSpeed() { return worldSpeed; }
    static volatile float worldSpeed = 1f;
    /** This frame's real seconds, whatever the world speed (for cameras and windows that work while the world's paused). */
    public static float realDt() { return TestArea.realDt; }
    /** A mod's window is open: like the game's own panels it frees the mouse (in first person too) and the game's keys wait. */
    public static void modWindow(boolean open) { modWindowOpen = open; }
    static volatile boolean modWindowOpen;
    /** "first", "third", "iso" or "overview": the view you're in. */
    public static String viewName() { return TestArea.viewNow == null ? "" : TestArea.viewNow.name().toLowerCase(java.util.Locale.ROOT); }
    /** Which way you face on the ground {x, z} (where you look, in first person). */
    public static float[] facing() {
        if (TestArea.viewNow == cairn.view.ViewMode.FIRST) return new float[]{cairn.view.MouseLook.forwardX(), cairn.view.MouseLook.forwardY()};
        return new float[]{TestArea.fx, TestArea.fz};
    }
    /** Your limbs: lose one ("LArm", "RArm", "LLeg", "RLeg") and your body is drawn without it; false gives it back (a prosthetic). */
    public static void setLimbLost(String limb, boolean lost) {
        java.util.Set<String> s = new java.util.HashSet<>(Characters.playerLost);
        if (lost) s.add(limb); else s.remove(limb);
        Characters.playerLost = java.util.Set.copyOf(s);
    }
    /** Puts a mod's place piece down ("stall", "palisade"...: places.json) at x, z facing yaw; tag groups pieces to clear. */
    public static void placePiece(String tag, String piece, float x, float z, float yaw) { Places.put(tag, piece, x, z, yaw); }
    /** Takes away every piece whose tag starts so. */
    public static void clearPieces(String tagPrefix) { Places.clear(tagPrefix); }
    /** A trading station outside the shop at x, z (a roadside camp if there's no shop): how many pieces went down. */
    public static int tradeStation(String tag, float x, float z) { return Places.station(tag, x, z); }
    /** An outpost round the house at x, z at a level (1 yard, 2 palisade and gate, 3 tower and sandbags). */
    public static int fortify(String tag, float x, float z, int level) { return Places.fortify(tag, x, z, level); }
    /** Your body's race kit (a mod's races.json: "iron", "swarm"...), or null for a plain human. */
    public static void setPlayerKit(String kit) { Races.playerKit = kit == null || kit.isEmpty() ? null : kit; }
    /** A person's race kit, or null for a plain human. */
    public static void npcSetKit(Object h, String kit) { Npcs.Npc n = npcOf(h); if (n != null) n.kit = kit == null || kit.isEmpty() ? null : kit; }
    /** A prosthetic on one of your limbs ("LArm"...): its grade (a mod's prosthetics.json names them), or null for none. */
    public static void setProsthetic(String limb, String grade) {
        java.util.Map<String, String> m = new java.util.HashMap<>(Prosthetics.fitted);
        if (grade == null || grade.isEmpty()) m.remove(limb); else m.put(limb, grade);
        Prosthetics.fitted = java.util.Map.copyOf(m);
    }
    public static void npcSetLimbLost(Object h, String limb, boolean lost) {
        Npcs.Npc n = npcOf(h);
        if (n == null) return;
        java.util.Set<String> s = new java.util.HashSet<>(n.lost);
        if (lost) s.add(limb); else s.remove(limb);
        n.lost = java.util.Set.copyOf(s);
    }
    static volatile boolean mouseTaken;
    /** The camera looks at this point instead of following you (followPlayerCamera() gives it back). */
    public static void setCameraFocus(float x, float z) { camAt = new float[]{x, z}; }
    public static void followPlayerCamera() { camAt = null; }
    public static float[] cameraFocus() { float[] c = camAt; return c == null ? new float[]{TestArea.px, TestArea.pz} : c.clone(); }
    static volatile float[] camAt;
    /** How far the view is turned (radians), as Q/E and the middle mouse turn it. */
    public static float cameraTurn() { return TestArea.turn; }
    /** Off: the movement keys don't walk you (a mod uses them for the camera). */
    public static void movementKeys(boolean on) { keysOff = !on; }
    static volatile boolean keysOff;
    /** Walks (or runs) you to a point, as if you held the keys; stops there, or at playerStop(). */
    public static void playerWalkTo(float x, float z, boolean run) { walkTo = new float[]{x, z}; walkRun = run; }
    static final Route walkWay = new Route();
    public static void playerStop() { walkTo = null; }
    public static boolean playerWalking() { return walkTo != null; }
    static volatile float[] walkTo;
    static volatile boolean walkRun;
    /** The ground point under a screen spot (layout units, like mouseX/mouseY): {x, z}, or null. */
    public static float[] groundAtScreen(float sx, float sy) { return TestArea.groundUnder(sx, sy); }
    /** Turns you towards a point and swings what you hold (as the attack button does); false while the last swing is still going. */
    public static boolean playerSwingAt(float x, float z) {
        if (!TestArea.inWorld || TestArea.swingCd > 0f) return false;
        float dx = x - TestArea.px, dz = z - TestArea.pz, l = (float) Math.hypot(dx, dz);
        if (l > 0.01f) { TestArea.fx = dx / l; TestArea.fz = dz / l; }
        TestArea.target = TestArea.findTarget(false);
        TestArea.swing();
        return true;
    }
    /** Where a zombie (or person) is walking to. */
    public static float[] zombieTarget(Object h) { float[] q = zrow(h); return q == null ? new float[2] : new float[]{q[12], q[13]}; }
    /** Turns it to face this way (radians, 0 = +z). */
    public static void setZombieYaw(Object h, float yaw) { float[] q = zrow(h); if (q != null) q[7] = yaw; }
    /** Takes it out of the world without a body left behind. */
    public static void removeZombie(Object h) {
        float[] q = zrow(h);
        if (q == null) return;
        Npcs.forget(q);
        java.util.List<float[]> keep = new java.util.ArrayList<>(java.util.Arrays.asList(TestArea.zs));
        keep.remove(q);
        TestArea.zs = keep.toArray(new float[0][]);
    }
    public static void clearZombies() { TestArea.zs = new float[0][18]; }

    // ---------------------------------------------------------------- moving, guns and ammo
    /** Takes you there at once (the map around it is read first). */
    public static void teleport(float x, float z) {
        try { TestArea.zs = new float[0][18]; TestArea.travel(new float[]{x, z}); } catch (Exception e) { System.out.println("mod teleport failed: " + e); }
    }
    /** Puts this in your hands, giving it to you first if you don't have one. */
    public static boolean equip(String item) {
        String id = item.contains(".") ? item : "Base." + item;
        Inventory.Stack have = null;
        for (Inventory.Stack st : TestArea.inv.carried) if (st.item.id.equals(id)) have = st;
        if (have == null) { if (!give(id, 1)) return false; for (Inventory.Stack st : TestArea.inv.carried) if (st.item.id.equals(id)) have = st; }
        if (have == null) return false;
        if (TestArea.inv.equipped != have) TestArea.inv.equip(have);
        if (have.item.ranged) have.ammo = Math.max(have.ammo, Math.max(1, have.item.clip));
        return true;
    }
    public static void setUnlimitedAmmo(boolean on) { Mods.unlimitedAmmo = on; }

    // ---------------------------------------------------------------- the 1v1
    /** A 1v1 with one rifle bot: spawns for you, spawns for it, cover it moves between ({x, z} each). */
    public static void duel(int firstTo, String botName, float[][] youSpawns, float[][] botSpawns, float[][] cover) {
        Duel.youSpawns.clear(); Duel.botSpawns.clear(); Duel.cover.clear();
        for (float[] p : youSpawns) Duel.youSpawns.add(p);
        for (float[] p : botSpawns) Duel.botSpawns.add(p);
        for (float[] p : cover) Duel.cover.add(p);
        Duel.botName = botName == null || botName.isBlank() ? "BOT" : botName;
        Duel.start(firstTo);
    }
    /** How many bots are on the field (1..16); a match in progress restarts with that many. */
    public static void duelBots(int n) { Duel.setBotCount(n); }
    public static int duelBotCount() { return Duel.botCount; }
    /** Paintball: shots are paint, a hit is a splat (not a kill), bots shoot in their own colours. */
    public static void duelPaintball(boolean on, String gunLabel) { Duel.paintball = on; Duel.gunLabel = gunLabel == null ? "" : gunLabel; }
    public static int duelScoreYou() { return Duel.you; }
    public static int duelScoreBots() { return Duel.bot; }
    public static int duelLiveBots() { int n = 0; for (Duel.Bot b : Duel.bots) if (b.deadFor < 0f) n++; return n; }
    public static void endDuel() { Duel.on = false; GunModels.camoOn = false; }
    /** MAGMA, AURORA, NEON GRID or PRISM. */
    public static void setCamo(String name) { Duel.setCamo(name); }

    // ---------------------------------------------------------------- the builder
    /** A parked vehicle of a kind with this word in its name (bus, van, truck, police...). Angle in degrees. */
    public static boolean parkVehicle(String word, float x, float z, float angle, int paint) { return TestArea.vehicles.park(word, x, z, angle, paint) != null; }

    /** Every tree picture the game has, by name. */
    public static java.util.List<String> treeSprites() { return TestArea.map.treeSprites(); }
    /** Object pictures from these sheets (like "furniture_", "industry_") that have a 3D model. */
    public static java.util.List<String> modelSprites(String... sheets) { return TestArea.map.modelSprites(sheets); }
    /** Takes the parked cars a mod put down away again. */
    public static void clearParked() { TestArea.vehicles.cars.removeIf(c -> c.id != null && c.id.startsWith("mod:")); }

    /** Builds a place on the map: clear the ground, lay floors, put up walls and fences, then done(). */
    public static Builder builder() { return new Builder(); }

    // ---- for mods that draw (call these from drawUi only) and read the map
    /** The screen in layout units (always 1600 x 900; Cairn scales it to the window). */
    public static int screenWidth() { return TestArea.W; }
    public static int screenHeight() { return TestArea.H; }
    /** The mouse, in the same layout units. */
    public static float mouseX() { double[] x = new double[1], y = new double[1]; TestArea.cursorAt(TestArea.window, x, y); return (float) x[0]; }
    public static float mouseY() { double[] x = new double[1], y = new double[1]; TestArea.cursorAt(TestArea.window, x, y); return (float) y[0]; }
    public static void drawRect(float x, float y, float w, float h, float r, float g, float b, float a) { TestArea.quad(x, y, x + w, y + h, r, g, b, a); }
    public static void drawText(String text, float x, float y, int size, float r, float g, float b) { if (TestArea.menu != null && text != null) TestArea.menu.text(text, x, y, size, false, r, g, b); }
    /** A picture from the game's media (media/ui/..., or a mod's copy), stretched over x, y, w, h and tinted. False if there is none. */
    public static boolean drawImage(String name, float x, float y, float w, float h, float r, float g, float b, float a) {
        return UiImages.draw(name, x, y, w, h, 0f, 0f, 1f, 1f, r, g, b, a);
    }
    /** Part of a picture: u0, v0, u1, v1 from 0 to 1. */
    public static boolean drawImagePart(String name, float x, float y, float w, float h, float u0, float v0, float u1, float v1, float r, float g, float b, float a) {
        return UiImages.draw(name, x, y, w, h, u0, v0, u1, v1, r, g, b, a);
    }
    /** A picture's size in pixels, or null if there is no such picture. */
    /** A picture's size from its file, without drawing (for laying out before the screen draws). */
    public static int[] imageFileSize(String name) { return UiImages.fileSize(name); }
    public static int[] imageSize(String name) { int[] c = UiImages.get(name); return c[0] == 0 ? null : new int[]{c[1], c[2]}; }
    /** Only draws inside this screen rectangle until unclip(). */
    public static void clip(float x, float y, float w, float h) {
        org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST);
        org.lwjgl.opengl.GL11.glScissor((int) x, (int) (TestArea.H - y - h), Math.max(0, (int) w), Math.max(0, (int) h));
    }
    public static void unclip() { org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_SCISSOR_TEST); }
    public static void drawLine(float x0, float y0, float x1, float y1, float r, float g, float b, float a) {
        org.lwjgl.opengl.GL11.glColor4f(r, g, b, a);
        org.lwjgl.opengl.GL11.glBegin(org.lwjgl.opengl.GL11.GL_LINES);
        org.lwjgl.opengl.GL11.glVertex2f(x0, y0); org.lwjgl.opengl.GL11.glVertex2f(x1, y1);
        org.lwjgl.opengl.GL11.glEnd();
    }
    /** A mod's window is under the mouse: the game leaves clicks to it this frame. */
    public static void holdMouse(boolean held) { mouseHeld = held; }
    public static boolean mouseHeld() { return mouseHeld; }
    static volatile boolean mouseHeld;
    public static void setMouseCursor(boolean shown) { }
    public static float textWidth(String text, int size) { return TestArea.menu == null || text == null ? 0f : TestArea.menu.textWidth(text, size, false); }
    /** The game's sprite names on a tile (x, y in tiles, z the floor), bottom first; empty where nothing is loaded. */
    public static java.util.List<String> spritesAt(int x, int y, int z) {
        java.util.List<String> out = new java.util.ArrayList<>();
        int[] t = TestArea.map == null ? null : TestArea.map.tilesAt(x, y, z);
        if (t != null) for (int id : t) if (id >= 0 && id < TestArea.map.names.size()) out.add(TestArea.map.names.get(id));
        return out;
    }
    /** Does this sprite have one of the game's tile flags (WallN, solid, floor, doorN, windowW...)? */
    public static boolean spriteHas(String sprite, String flag) {
        if (TestArea.map == null || sprite == null) return false;
        Integer id = TestArea.map.nameId.get(sprite);
        int want = RiverMap.propFlag(flag);
        return id != null && want != 0 && (TestArea.map.flagsOf(id) & want) != 0;
    }
    /** A tile property's value (FootstepMaterial, ContainerCapacity, CustomName...): null when the picture hasn't got it. */
    public static String spriteValue(String sprite, String key) {
        if (TestArea.map == null || sprite == null) return null;
        java.util.Map<String, String> m = TestArea.map.tileValues.get(sprite);
        if (m == null) return null;
        String v = m.get(key);
        if (v == null) for (java.util.Map.Entry<String, String> e : m.entrySet()) if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
        return v;
    }
    /** Is this tile inside a room? */
    public static boolean indoors(int x, int y, int z) { return TestArea.map != null && TestArea.map.room(x, y, z); }

    /** Gives the ground a shape: metres up at each world point (null makes it flat again). The world rebuilds around you. */
    public static void setGroundHeight(Ground.Height h) { Ground.height = h; TestArea.builtLit = -1f; }
    /** How high the ground is at a point, in metres (0 unless a mod shaped it). */
    public static float groundHeight(float x, float z) { return Ground.at(x, z); }
    /** Is this key held right now? Use GLFW key numbers (org.lwjgl.glfw.GLFW.GLFW_KEY_...). */
    public static boolean keyDown(int glfwKey) { return TestArea.window != 0 && org.lwjgl.glfw.GLFW.glfwGetKey(TestArea.window, glfwKey) == org.lwjgl.glfw.GLFW.GLFW_PRESS; }
    // ---------------------------------------------------------------- state the game's Java answers for mods
    /** Walls on a tile's edges: 1 north, 2 west, 4 solid (and open doors don't count). */
    public static int edges(int x, int y, int z) { int e = TestArea.map == null ? 0 : TestArea.map.edgesAt(x, y, z); return (e & 8) != 0 ? e | 4 : e; }
    /** Which of the 8 compass ways you face: 0 N (up the map, -y), 1 NE ... 4 S ... 7 NW. */
    public static int facing8() { double d = Math.toDegrees(Math.atan2(TestArea.fx, -TestArea.fz)); return Math.floorMod((int) Math.round(d / 45.0), 8); }
    public static boolean sneaking() { return TestArea.sneaking; }
    public static boolean moving() { return TestArea.moving || TestArea.testMoving; }
    public static boolean running() { return TestArea.running; }
    public static boolean female() { return TestArea.inv != null && TestArea.inv.female; }
    /** The game is paused: a menu open or the director's camera. */
    public static boolean paused() { return (TestArea.menu != null && TestArea.menu.isOpen()) || TestArea.director; }
    /** How light it is outdoors, 0 (night) .. 1 (day), dimmer in bad weather. */
    public static float daylight() {
        float h = TestArea.hour;
        float d = h >= 7f && h < 19f ? 1f : h >= 5f && h < 7f ? (h - 5f) / 2f : h >= 19f && h < 21f ? (21f - h) / 2f : 0.05f;
        return d * (TestArea.weather == 2 ? 0.55f : TestArea.weather == 1 ? 0.8f : 1f);
    }
    /** How light a tile is, 0..1: daylight outdoors; a powered room indoors, else dim. */
    public static float lightAt(int x, int y, int z) {
        float day = daylight();
        if (!indoors(x, y, z)) return Math.max(0.05f, day);
        return Math.max(day * 0.6f, Living.poweredAt(x + 0.5f, y + 0.5f) ? 0.8f : 0.1f);
    }
    /** The room's name the map gives this tile ("kitchen", "bedroom"), or null outdoors. */
    public static String roomName(int x, int y, int z) { if (TestArea.map == null) return null; String n = TestArea.map.roomNameAt(x, y, z); return n == null || n.equals("all") ? null : n; }
    /** A tree on this tile? */
    public static boolean treeAt(int x, int y) {
        if (TestArea.map == null) return false;
        for (String s : spritesAt(x, y, 0)) if ((TestArea.map.classify(s) & RiverMap.TREE) != 0) return true;
        return false;
    }
    /** Stairs on this tile? */
    public static boolean stairsAt(int x, int y, int z) { for (String s : spritesAt(x, y, z)) if (s.contains("stairs")) return true; return false; }
    /** The vehicle within reach of you (the one E would get into), or null. */
    public static Object vehicleNear() { return TestArea.vehicles == null ? null : TestArea.vehicles.near; }
    /** One field of an item's script, by the game's name for it (WeaponSprite, AmmoType, TwoHandWeapon...), or null. */
    public static Object itemField(String full, String key) {
        if (TestArea.inv == null || full == null) return null;
        Inventory.Item it = TestArea.inv.items.get(full);
        if (it == null) return null;
        return switch (key.toLowerCase(java.util.Locale.ROOT)) {
            case "weaponsprite" -> it.weaponSprite.isEmpty() ? null : it.weaponSprite;
            case "ammotype" -> it.ammoType.isEmpty() ? null : it.ammoType;
            case "magazinetype" -> it.gunTypes.isEmpty() ? null : it.gunTypes.get(0);
            case "clip", "maxammo" -> (double) it.clip;
            case "twohandweapon", "requiresequippedbothhands" -> TestArea.twoHanded(it);
            case "worldstaticmodel", "staticmodel" -> it.worldModel.isEmpty() ? null : it.worldModel;
            case "type" -> it.type;
            case "displaycategory", "category" -> it.category;
            case "clothingitem" -> it.clothing.isEmpty() ? null : it.clothing;
            case "bodylocation" -> it.location.isEmpty() ? null : it.location;
            case "ranged" -> it.ranged;
            case "weight" -> (double) it.weight;
            default -> null;
        };
    }
    /** A car's speed, tiles a second. */
    public static float vehicleSpeed(Object h) { return h instanceof Vehicles.Car c ? c.speed : 0f; }
    /** Is the tile at (x, z) on the ground floor indoors, a road, pavement or water? Things that want flat ground. */
    public static boolean builtUp(int x, int z) { return TestArea.map != null && TestArea.map.builtUp(x, z); }
    private static final java.util.List<Builder> built = new java.util.ArrayList<>();
    /** The designer saved: put the mods' builds back over it. */
    static void reapplyBuilds() { for (Builder b : built) b.apply(); }

    public static final class Builder {
        final java.util.List<RiverMap.PlacedFloor> floors = new java.util.ArrayList<>();
        final java.util.List<RiverMap.PlacedWall> walls = new java.util.ArrayList<>();
        final java.util.List<RiverMap.PlacedObject> objects = new java.util.ArrayList<>();
        final java.util.Set<Long> cleared = new java.util.HashSet<>();
        final java.util.List<RiverMap.PlacedBox> boxes = new java.util.ArrayList<>();

        /** Takes away everything the map has in this box (ground, trees, houses), x0..x1 and z0..z1 inclusive. */
        public Builder clear(int x0, int z0, int x1, int z1) {
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) cleared.add(RiverMap.key(x, z));
            return this;
        }
        /** Ground over a box: grass, sand, dirt, road, sidewalk, concrete, wood, tile, roof, or "r,g,b" paint. */
        public Builder ground(int x0, int z0, int x1, int z1, String material) {
            for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); z++) for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); x++) floor(x, z, 0, material);
            return this;
        }
        /** One floor tile on a level (level 1 over a one-storey house is its flat roof). */
        public Builder floor(int x, int z, int level, String material) {
            Object[] m = material(material);
            floors.removeIf(f -> f.x() == x && f.y() == z && f.z() == level);
            floors.add(new RiverMap.PlacedFloor(x, z, level, (String) m[0], (Float) m[1], (Float) m[2], (Float) m[3]));
            return this;
        }
        /** A storey-high wall on the north (true) or west (false) edge of a tile, painted r,g,b (0..1). */
        public Builder wall(int x, int z, int level, boolean north, float r, float g, float b) {
            walls.add(new RiverMap.PlacedWall(x, z, level, north, "paint:" + r + "," + g + "," + b, siding(north)));
            return this;
        }
        private static String sideN, sideW;
        /** Plain wooden siding from the game's own walls, one picture for each way a wall faces. */
        private static String siding(boolean north) {
            if (sideN == null) {
                int skip = RiverMap.DOOR_N | RiverMap.DOOR_W | RiverMap.WINDOW_N | RiverMap.WINDOW_W;
                sideN = TestArea.map.pickTile("walls_exterior_wooden_01_", RiverMap.WALL_N, RiverMap.WALL_W | skip);
                sideW = TestArea.map.pickTile("walls_exterior_wooden_01_", RiverMap.WALL_W, RiverMap.WALL_N | skip);
                System.out.println("builder siding: " + sideN + ", " + sideW);
                if (sideN == null) sideN = ""; if (sideW == null) sideW = "";
            }
            return north ? sideN : sideW;
        }
        /** A waist-high white fence on the north (true) or west (false) edge of a tile. */
        public Builder fence(int x, int z, boolean north) {
            walls.add(new RiverMap.PlacedWall(x, z, 0, north, "fence", ""));
            return this;
        }
        /** Any of the game's object pictures by name, standing on a tile. */
        public Builder object(String sprite, float x, float z, float angle) {
            objects.add(new RiverMap.PlacedObject(sprite, x, z, 0, angle));
            return this;
        }
        /** A solid block over tiles x0..x1, z0..z1, this high in metres (a storey is about 2.4), painted r,g,b. */
        public Builder box(int x0, int z0, int x1, int z1, float height, float r, float g, float b) {
            boxes.add(new RiverMap.PlacedBox(Math.min(x0, x1), Math.min(z0, z1), Math.max(x0, x1), Math.max(z0, z1), height, r, g, b));
            return this;
        }
        /** A tree (any of treeSprites()) standing on a tile. */
        public Builder tree(String sprite, int x, int z) { objects.add(new RiverMap.PlacedObject(sprite, x + 0.5f, z + 0.5f, 0, 0f)); return this; }
        /** Takes this build back out of the world. */
        public void remove() {
            built.remove(this);
            TestArea.map.removeBuilds(floors, walls, objects, cleared, boxes);
            TestArea.builtLit = -1f;
        }
        /** Puts it in the world (and keeps it there when the designer saves). */
        public void done() {
            if (!built.contains(this)) built.add(this);
            apply();
            TestArea.builtLit = -1f;
        }
        void apply() {
            try { TestArea.map.addBuilds(floors, walls, objects, cleared, boxes); } catch (Exception e) { System.out.println("mod build not placed: " + e); }
        }
        private static Object[] material(String m) {
            String k = m.toLowerCase(java.util.Locale.ROOT).trim();
            String tile = switch (k) {
                case "grass" -> "blends_natural_01_16";
                case "sand" -> "blends_natural_01_0";
                case "dirt" -> "blends_natural_01_64";
                default -> "";
            };
            if (!tile.isEmpty() && !TestArea.map.props.containsKey(tile)) tile = "";
            float[] c = switch (k) {
                case "grass" -> new float[]{0.33f, 0.45f, 0.2f};
                case "sand" -> new float[]{0.78f, 0.68f, 0.5f};
                case "dirt" -> new float[]{0.5f, 0.4f, 0.28f};
                case "road" -> new float[]{0.2f, 0.2f, 0.21f};
                case "sidewalk", "concrete" -> new float[]{0.66f, 0.65f, 0.62f};
                case "wood" -> new float[]{0.52f, 0.37f, 0.22f};
                case "tile" -> new float[]{0.82f, 0.82f, 0.78f};
                case "roof" -> new float[]{0.3f, 0.31f, 0.34f};
                default -> {
                    try { String[] p = k.split(","); yield new float[]{Float.parseFloat(p[0].trim()), Float.parseFloat(p[1].trim()), Float.parseFloat(p[2].trim())}; }
                    catch (RuntimeException e) { yield new float[]{0.6f, 0.6f, 0.6f}; }
                }
            };
            return new Object[]{tile, c[0], c[1], c[2]};
        }
    }
}

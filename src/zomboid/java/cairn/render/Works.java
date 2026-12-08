package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Workstations, building and moving furniture. All of it reads the game's own entity scripts and tile data; what you build goes into the map's tiles. */
final class Works {
    static final class Buildable {
        String id, label, category;
        final Map<String, String[][]> faces = new java.util.LinkedHashMap<>();
        Crafting.Recipe recipe;
        String skill = ""; int level;
    }
    final List<Buildable> buildables = new ArrayList<>();
    /** Which sprites are which kinds of workstation. */
    final Map<String, Set<String>> stationOf = new HashMap<>();
    final Map<String, String> stationName = new HashMap<>();

    // ---- something being put down
    Buildable placing; Inventory.Stack placingItem; String[] faceNames = new String[0]; int face;
    float busySeconds;
    int scroll; boolean left;

    void read(Path media, Inventory inv) throws Exception {
        String names = "";
        Path nf = Mods.over(media, "lua/shared/Translate/EN/Recipes.json");
        if (Files.isRegularFile(nf)) names = Files.readString(nf, StandardCharsets.UTF_8);
        List<Path> files;
        try (var st = Files.walk(media.resolve("scripts/generated/entities"))) { files = st.filter(p -> p.toString().endsWith(".txt")).collect(java.util.stream.Collectors.toCollection(ArrayList::new)); } files.addAll(Mods.scriptFiles());
        Pattern head = Pattern.compile("(?m)^\\s*entity\\s+(\\S+)\\s*\\{");
        int skipped = 0;
        for (Path f : files) {
            String t = Files.readString(f, StandardCharsets.ISO_8859_1);
            Matcher m = head.matcher(t);
            while (m.find()) {
                int end = Crafting.block(t, m.end() - 1);
                if (end < 0) continue;
                if (!entity(m.group(1), t.substring(m.end(), end), inv, names)) skipped++;
            }
        }
        buildables.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
        System.out.println("works: " + buildables.size() + " things to build, " + stationOf.size() + " workstation pictures, " + skipped + " need things Cairn doesn't have yet");
    }

    private static String component(String body, String name) {
        Matcher m = Pattern.compile("component\\s+" + name + "\\s*\\{").matcher(body);
        if (!m.find()) return null;
        int end = Crafting.block(body, m.end() - 1);
        return end < 0 ? null : body.substring(m.end(), end);
    }

    private boolean entity(String id, String body, Inventory inv, String names) {
        String sprites = component(body, "SpriteConfig"), bench = component(body, "CraftBench"), craft = component(body, "CraftRecipe");
        if (sprites == null) return false;
        Map<String, String[][]> faces = new java.util.LinkedHashMap<>();
        Matcher fm = Pattern.compile("face\\s+(\\w+)\\s*\\{").matcher(sprites);
        while (fm.find()) {
            int end = Crafting.block(sprites, fm.end() - 1);
            if (end < 0) continue;
            List<String[]> rows = new ArrayList<>();
            Matcher rm = Pattern.compile("row\\s*=\\s*([^,\\r\\n]+)").matcher(sprites.substring(fm.end(), end));
            while (rm.find()) rows.add(rm.group(1).trim().split("\\s+"));
            if (!rows.isEmpty()) faces.put(fm.group(1), rows.toArray(new String[0][]));
        }
        if (faces.isEmpty()) return false;
        Matcher ln = Pattern.compile("\"" + Pattern.quote(id) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(names);
        String label = ln.find() ? ln.group(1) : id.replaceAll("Lvl\\d+$", "").replaceAll("([a-z])([A-Z])", "$1 $2");
        if (bench != null) {
            String tags = Crafting.prop(bench, "Recipes");
            if (!tags.isEmpty()) for (String[][] rows : faces.values()) for (String[] row : rows) for (String sp : row) {
                stationOf.computeIfAbsent(sp, k -> new HashSet<>()).addAll(Arrays.asList(tags.split(";")));
                stationName.put(sp, label);
            }
        }
        if (craft == null) return false;
        String low = id.toLowerCase(Locale.ROOT);
        if (low.contains("stair")) stairIds.add(id);
        Crafting.Recipe r = TestArea.crafting.buildRecipe(id, craft, inv, label);
        if (r == null) return false;
        Buildable b = new Buildable();
        b.id = id; b.label = label; b.category = Crafting.prop(craft, "category"); b.recipe = r; b.faces.putAll(faces);
        String need = Crafting.prop(craft, "SkillRequired");
        if (need.contains(":")) { String[] a = need.split(";")[0].split(":"); b.skill = a[0].trim(); try { b.level = Integer.parseInt(a[1].trim()); } catch (NumberFormatException e) { b.level = 0; } }
        buildables.add(b);
        return true;
    }

    /** Whatever you build that isn't a wall, floor, door or fence is an object you can't walk through. */
    void markSolid() {
        RiverMap m = TestArea.map;
        for (Buildable b : buildables) {
            String low = b.id.toLowerCase(Locale.ROOT);
            if (low.contains("wall") || low.contains("floor") || low.contains("door") || low.contains("fence") || low.contains("window") || low.contains("barricade") || low.contains("gate") || low.contains("road") || low.contains("path") || low.contains("rug")) continue;
            for (String[][] rows : b.faces.values()) for (String[] row : rows) m.solidBuilt.addAll(Arrays.asList(row));
        }
    }

    /** All the sprites building could need, loaded before they're wanted. */
    Set<String> allSprites() {
        Set<String> s = new HashSet<>();
        for (Buildable b : buildables) for (String[][] rows : b.faces.values()) for (String[] row : rows) s.addAll(Arrays.asList(row));
        return s;
    }

    /** The workstation kinds within reach, and what the nearest is called. */
    Set<String> tagsNear(float px, float pz, int level, String[] nameOut) {
        Set<String> tags = new HashSet<>();
        RiverMap m = TestArea.map;
        int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
        for (int y = cz - 2; y <= cz + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            if (Math.hypot(x + 0.5f - px, y + 0.5f - pz) > 2.3f) continue;
            int[] t = m.tilesAt(x, y, level);
            if (t != null) for (int id : t) {
                Set<String> got = stationOf.get(m.names.get(id));
                if (got != null) { tags.addAll(got); if (nameOut != null) nameOut[0] = stationName.get(m.names.get(id)); }
            }
        }
        return tags;
    }

    // ---------------------------------------------------------------- choosing what to build
    boolean skilled(Buildable b) { return b.skill.isEmpty() || TestArea.skills.of(b.skill) >= b.level; }
    boolean canBuild(Buildable b) { return skilled(b) && TestArea.crafting.canMake(b.recipe, TestArea.inv.carried); }

    final java.util.Set<String> stairIds = new java.util.HashSet<>();
    /** A floor to land on at the top of a new staircase, if the game's carpentry has one. */
    private String landingFloor() {
        List<Buildable> order = new ArrayList<>(buildables);
        order.sort((a, c) -> Boolean.compare(!a.id.toLowerCase(Locale.ROOT).contains("wood"), !c.id.toLowerCase(Locale.ROOT).contains("wood")));
        for (Buildable b : order) {
            String low = b.id.toLowerCase(Locale.ROOT);
            if (!low.contains("floor") || low.contains("stair")) continue;
            for (String[][] rows : b.faces.values()) for (String[] row : rows) for (String sp : row) if ((TestArea.map.classify(sp) & RiverMap.FLOOR) != 0) return sp;
        }
        return null;
    }
    /** After a staircase is built: the tile beyond its top gets a floor if it has none, so you can step off. */
    void landing(Buildable b, String[][] rows, int x, int y, int z) {
        if (!stairIds.contains(b.id)) return;
        RiverMap m = TestArea.map;
        int topX = -1, topY = -1, dx = 0, dy = 0;
        for (int r = 0; r < rows.length; r++) for (int c = 0; c < rows[r].length; c++) {
            Byte p = m.stairParts.get(rows[r][c]);
            if (p == null) continue;
            if (p == 3) { topX = x + c; topY = y + r; dx = 0; dy = -1; }
            if (p == 6) { topX = x + c; topY = y + r; dx = -1; dy = 0; }
        }
        if (topX < 0) { System.out.println("stairs: no top part in " + b.id); return; }
        int lx = topX + dx, ly = topY + dy;
        String floor = landingFloor();
        if (floor != null && m.namesAt(lx, ly, z + 1).length == 0) { m.addSprite(lx, ly, z + 1, floor); System.out.println("stairs: landing floor " + floor + " at " + lx + "," + ly + " level " + (z + 1)); }
    }
    void begin(Buildable b) { placing = b; placingItem = null; face = 0; faceNames = b.faces.keySet().toArray(new String[0]); }
    void beginMove(Inventory.Stack s) { placing = null; placingItem = s; face = 0; TestArea.inv.open = false; }
    boolean active() { return placing != null || placingItem != null; }
    void cancel() { placing = null; placingItem = null; }
    void turn() {
        if (placingItem != null) {
            String spec = placingItem.item.id.substring("Moveables.".length());
            if (spec.contains("+")) { TestArea.menu.toast("This one only goes down the way it was."); return; }
            String[] a = spec.split(":");
            String next = TestArea.map.turned(a[0]);
            if (next == null) { TestArea.menu.toast("It only faces one way."); return; }
            Inventory inv = TestArea.inv;
            Inventory.Item it = inv.moveable(next + ":" + a[1]);
            if (it == null) return;
            Inventory.Stack turnedStack = new Inventory.Stack(it);
            int i = inv.carried.indexOf(placingItem);
            if (i >= 0) inv.carried.set(i, turnedStack); else inv.carried.add(turnedStack);
            placingItem = turnedStack;
            TestArea.menu.toast("Facing " + TestArea.map.facing.getOrDefault(next, "?"));
            return;
        }
        if (faceNames.length > 0) face = (face + 1) % faceNames.length;
    }

    /** The tile about to be built on: just in front of you. */
    int[] tile() { return new int[]{(int) Math.floor(TestArea.px + TestArea.fx * 1.25f), (int) Math.floor(TestArea.pz + TestArea.fz * 1.25f), TestArea.level}; }

    private static boolean takes(RiverMap m, String sprite, int x, int y, int z) {
        Integer id = m.nameId.get(sprite);
        if (id != null && m.isFloorSprite(id)) return true;
        if ((int) Math.floor(TestArea.px) == x && (int) Math.floor(TestArea.pz) == y && z == TestArea.level) return false;
        if (m.blockedAt(x + 0.5f, y + 0.5f, 0.05f, z)) return false;
        return z != 0 || !TestArea.vehicles.inside(x + 0.5f, y + 0.5f, 0.1f);
    }

    /** Puts it down, if there's room. Says why not otherwise. */
    void confirm(Land land) {
        RiverMap m = TestArea.map;
        int[] at = tile();
        Inventory inv = TestArea.inv;
        if (placingItem != null) {
            String spec = placingItem.item.id.substring("Moveables.".length());
            String[] parts = spec.split("\\+");
            for (String p : parts) { String[] a = p.split(":"); String[] o = a[1].split(","); if (!takes(m, a[0], at[0] + Integer.parseInt(o[0]), at[1] + Integer.parseInt(o[1]), at[2])) { TestArea.menu.toast("There's no room for it there."); return; } }
            for (String p : parts) { String[] a = p.split(":"); String[] o = a[1].split(","); m.addSprite(at[0] + Integer.parseInt(o[0]), at[1] + Integer.parseInt(o[1]), at[2], a[0]); }
            inv.carried.remove(placingItem);
            placingItem = null;
            Sound.play("PZ_PutInBag", 0.6f);
            TestArea.builtLit = -1f;
            return;
        }
        Buildable b = placing;
        if (b == null) return;
        String[][] rows = b.faces.get(faceNames[face]);
        for (int r = 0; r < rows.length; r++) for (int c = 0; c < rows[r].length; c++) if (!takes(m, rows[r][c], at[0] + c, at[1] + r, at[2])) { TestArea.menu.toast("There's no room for it there."); return; }
        if (!canBuild(b)) { TestArea.menu.toast("You don't have what it takes."); return; }
        final int x = at[0], y = at[1], z = at[2];
        Sound.play("PZ_Hammer", 0.5f);
        placing = null;
        land.busy("Building " + b.label, Math.max(1.5f, Math.min(9f, b.recipe.seconds)), () -> {
            if (!TestArea.crafting.canMake(b.recipe, inv.carried)) return;
            TestArea.crafting.make(b.recipe, inv);
            for (int r = 0; r < rows.length; r++) for (int c = 0; c < rows[r].length; c++) m.addSprite(x + c, y + r, z, rows[r][c]);
            landing(b, rows, x, y, z);
            if (!b.recipe.xpSkill.isEmpty()) TestArea.gain(b.recipe.xpSkill, b.recipe.xpAmount);
            Sound.play("PZ_Hammer", 0.5f);
            TestArea.menu.toast("You built: " + b.label);
            TestArea.builtLit = -1f;
        });
    }

    // ---------------------------------------------------------------- moving furniture
    /** The furniture nearest you that can be picked up: x, y, level, tile id. */
    int[] moveableNear(float px, float pz, int level) {
        RiverMap m = TestArea.map;
        int cx = (int) Math.floor(px), cz = (int) Math.floor(pz);
        int[] best = null; double bd = 1.75;
        for (int y = cz - 2; y <= cz + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            double d = Math.hypot(x + 0.5f - px, y + 0.5f - pz);
            if (d >= bd || !m.reachable(cx, cz, x, y, level)) continue;
            int[] t = m.tilesAt(x, y, level);
            if (t != null) for (int id : t) if (m.isMoveable(id)) { best = new int[]{x, y, level, id}; bd = d; }
        }
        return best;
    }
    private static boolean holds(Inventory inv, String tool) {
        String want = tool.toLowerCase(Locale.ROOT);
        for (Inventory.Stack s : inv.carried) {
            String id = s.item.id.toLowerCase(Locale.ROOT), tags = s.item.tags.toLowerCase(Locale.ROOT);
            switch (want) {
                case "hammer" -> { if (id.contains("hammer") || tags.contains("hammer")) return true; }
                case "wrench" -> { if (id.contains("wrench")) return true; }
                case "screwdriver", "electrician", "metal" -> { if (id.contains("screwdriver") || tags.contains("screwdriver")) return true; }
                case "crowbar" -> { if (id.contains("crowbar") || tags.contains("crowbar")) return true; }
                case "shovel" -> { if (id.contains("shovel") || tags.contains("digplow")) return true; }
                case "cutter" -> { if (tags.contains("sharpknife") || tags.contains("scissors") || id.contains("knife")) return true; }
                default -> { return true; }
            }
        }
        return false;
    }
    /** Picks it up, with the other pieces of it if it comes in several (a bed, a long sofa). */
    void pickUp(int[] at, Land land) {
        RiverMap m = TestArea.map;
        Inventory inv = TestArea.inv;
        String name = m.names.get(at[3]);
        String tool = m.pickTool.get(name);
        if (tool != null && !tool.isEmpty() && !holds(inv, tool)) { TestArea.menu.toast("You need a " + tool.toLowerCase(Locale.ROOT) + " to move that."); return; }
        List<int[]> pieces = new ArrayList<>();
        pieces.add(new int[]{at[0], at[1], at[3]});
        String group = m.moveGroup(name);
        if (m.gridPos.containsKey(name)) {
            for (int dy = -3; dy <= 3; dy++) for (int dx = -3; dx <= 3; dx++) {
                if (dx == 0 && dy == 0) continue;
                int[] t = m.tilesAt(at[0] + dx, at[1] + dy, at[2]);
                if (t != null) for (int id : t) if (m.isMoveable(id) && m.gridPos.containsKey(m.names.get(id)) && m.moveGroup(m.names.get(id)).equals(group) && !m.gridPos.get(m.names.get(id)).equals(m.gridPos.get(name))) pieces.add(new int[]{at[0] + dx, at[1] + dy, id});
            }
        }
        for (int[] p : pieces) {
            if (m.containerOf(p[2]) == null) continue;
            int[] t = m.tilesAt(p[0], p[1], at[2]);
            int n = 0;
            for (int id : t) { String type = m.containerOf(id); if (type == null) continue; if (id == p[2]) { Inventory.Box bx = inv.boxes.get(p[0] + "," + p[1] + "," + at[2] + "," + n); if (bx != null && !bx.items.isEmpty()) { TestArea.menu.toast("Empty it first."); return; } if (bx == null) { bx = inv.boxFor(p[0], p[1], at[2], n, id); if (!bx.items.isEmpty()) { TestArea.menu.toast("Empty it first: there's something inside."); return; } } } n++; }
        }
        float weight = 0f;
        for (int[] p : pieces) weight += m.pickWeight.getOrDefault(m.names.get(p[2]), 5f);
        final float wt = weight / 10f;
        if (inv.carriedWeight() + wt > 60f) { TestArea.menu.toast("That's too much to carry on top of what you have."); return; }
        StringBuilder spec = new StringBuilder();
        for (int[] p : pieces) spec.append(spec.length() == 0 ? "" : "+").append(m.names.get(p[2])).append(':').append(p[0] - at[0]).append(',').append(p[1] - at[1]);
        final String sp = spec.toString();
        land.busy("Picking up " + m.moveName(name), 1.5f, () -> {
            for (int[] p : pieces) m.removeSprite(p[0], p[1], at[2], m.names.get(p[2]));
            inv.carried.add(new Inventory.Stack(inv.moveable(sp)));
            Sound.play("PZ_PutInBag", 0.6f);
            TestArea.builtLit = -1f;
        });
    }
}

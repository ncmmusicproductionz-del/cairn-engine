package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Dishes made from several things, the game's own "evolved recipes" read at run time: take a pot, bowl or pan,
 * choose what to make (stew, soup, salad, stir fry, pie...), add what you've got that goes in it, and it becomes
 * one dish that feeds you by what went into it. Stews, soups and pies then want cooking on a stove or fire, where a
 * poor cook can burn them.
 */
final class Cooking {
    private Cooking() {}

    record Dish(String id, String name, String base, String result, int max, boolean cookable, float water, String template) {}
    static final List<Dish> dishes = new ArrayList<>();

    static void read(Path media) {
        dishes.clear();
        try {
            List<Path> files = new ArrayList<>();
            Path main = media.resolve("scripts/generated/evolvedrecipes.txt");
            if (Files.isRegularFile(main)) files.add(main);
            for (Path f : Mods.scriptFiles()) files.add(f);
            Pattern rp = Pattern.compile("evolvedrecipe\\s+([^{\\n]+?)\\s*\\{(.*?)\\}", Pattern.DOTALL);
            for (Path f : files) {
                String s = Files.readString(f, StandardCharsets.ISO_8859_1);
                if (!s.contains("evolvedrecipe")) continue;
                Matcher m = rp.matcher(s);
                while (m.find()) {
                    String b = m.group(2);
                    String base = field(b, "BaseItem"), result = field(b, "ResultItem");
                    if (base.isEmpty() || result.isEmpty()) continue;
                    if (!base.contains(".")) base = "Base." + base;
                    if (!result.contains(".")) result = "Base." + result;
                    String name = field(b, "Name");
                    String template = field(b, "Template");
                    int max = 6;
                    try { max = Integer.parseInt(field(b, "MaxItems")); } catch (NumberFormatException ignored) { }
                    float water = 0f;
                    try { water = Float.parseFloat(field(b, "MinimumWater")); } catch (NumberFormatException ignored) { }
                    String id = m.group(1).trim();
                    dishes.add(new Dish(id, name.isEmpty() ? "Make " + id : name, base, result, max, field(b, "Cookable").equalsIgnoreCase("true"), water, template.isEmpty() ? id : template));
                }
            }
        } catch (Exception e) { System.out.println("dishes not read: " + e); }
        System.out.println("cooking: " + dishes.size() + " dishes");
    }
    private static String field(String b, String k) {
        Matcher m = Pattern.compile("(?m)^\\s*" + k + "\\s*=\\s*([^,\\n]*)").matcher(b);
        return m.find() ? m.group(1).trim() : "";
    }

    /** The dishes this pot, bowl or pan can start. */
    static List<Dish> forBase(String id) {
        List<Dish> out = new ArrayList<>();
        for (Dish d : dishes) if (d.base.equals(id) && TestArea.inv.items.containsKey(d.result)) out.add(d);
        return out;
    }
    static Dish byName(String name) { for (Dish d : dishes) if (d.name.equals(name)) return d; return null; }
    /** Is this item what some dish makes (so it may need cooking before it's eaten)? */
    static boolean byResult(String id) { for (Dish d : dishes) if (d.result.equals(id) && d.cookable) return true; return false; }
    /** The pot, bowl or pan a dish was made in, left behind once it's eaten. */
    static String baseOf(String result) { for (Dish d : dishes) if (d.result.equals(result)) return d.base; return null; }

    /** Does this go in that kind of dish? The amount it gives (its EvolvedRecipe entry), or -1. */
    static float fits(Inventory.Item i, String template) {
        if (i.evolved == null || i.evolved.isEmpty()) return -1f;
        for (String part : i.evolved.split(";")) {
            String[] kv = part.split(":");
            if (kv.length == 2 && kv[0].trim().equalsIgnoreCase(template)) try { return Float.parseFloat(kv[1].trim()); } catch (NumberFormatException e) { return -1f; }
        }
        return -1f;
    }

    // ---------------------------------------------------------------- making one
    static boolean open;
    static Dish dish;
    static Inventory.Stack base;
    static final List<Inventory.Stack> added = new ArrayList<>();
    static boolean watered;
    static String note = ""; static float noteT;

    static void start(Inventory inv, Inventory.Stack pot, Dish d) {
        // soups and stews start with water in the pot
        watered = d.water <= 0f;
        if (!watered) {
            for (Inventory.Stack s : inv.carried) if (Land.isBottle(s.item) && s.ammo > 0) { s.ammo--; watered = true; break; }
            if (!watered) { TestArea.menu.toast(d.name + " needs water in the pot first: carry a bottle or bucket of water."); return; }
        }
        dish = d; base = pot; added.clear(); open = true;
        inv.open = false;
        inv.menuFor = null;
    }

    /** Hunger the dish gives (negative, like the game's numbers). */
    static float hunger() {
        float h = 0f;
        for (Inventory.Stack s : added) {
            float g = s.item.hunger;
            String st = Land.state(s);
            if (st.equals("stale")) g *= 0.7f; else if (st.equals("rotten")) g *= 0.4f;
            h += g;
        }
        return h;
    }

    static void finish(Inventory inv) {
        if (added.isEmpty()) { tell("Add something to it first."); return; }
        inv.carried.remove(base);
        Inventory.Stack out = new Inventory.Stack(inv.items.get(dish.result));
        out.hungerSet = hunger();
        StringBuilder parts = new StringBuilder();
        for (Inventory.Stack s : added) { if (parts.length() > 0) parts.append(", "); parts.append(s.item.name); }
        out.parts = parts.toString();
        inv.carried.add(out);
        TestArea.gain("Cooking", 4f + added.size());
        Sound.play("PZ_FoodSwoosh", 0.5f);
        TestArea.menu.toast(out.item.name + " made" + (dish.cookable ? ": now cook it on a stove or fire." : "."));
        close(false);
    }
    static void close(boolean giveBack) {
        if (giveBack) for (Inventory.Stack s : added) TestArea.inv.carried.add(s);
        added.clear(); open = false; dish = null; base = null;
    }

    static void frame(double mx, double my, boolean click) {
        GameMenu t = TestArea.menu;
        Inventory inv = TestArea.inv;
        if (dish == null) { open = false; return; }
        float W = TestArea.W, H = TestArea.H, w = 900, h = 600, x0 = W / 2f - w / 2f, y0 = H / 2f - h / 2f;
        TestArea.quad(x0, y0, x0 + w, y0 + h, 0.07f, 0.065f, 0.06f, 0.96f);
        TestArea.quad(x0, y0, x0 + w, y0 + 4, 0.94f, 0.6f, 0.37f, 1f);
        t.text(dish.name, x0 + 24, y0 + 16, 28, true, 0.95f, 0.93f, 0.9f);
        t.text(String.format("In it: %d of %d     Feeds: %.0f     %s", added.size(), dish.max, -hunger(), dish.cookable ? "Needs cooking after" : "Ready to eat"), x0 + 24, y0 + 56, 18, false, 0.8f, 0.75f, 0.68f);
        // what's in it (click to take back out)
        t.text("In the " + inv.items.get(dish.base).name.toLowerCase(), x0 + 24, y0 + 92, 19, true, 0.94f, 0.6f, 0.37f);
        float y = y0 + 122;
        for (Inventory.Stack s : new ArrayList<>(added)) {
            boolean hot = row(t, s.item.name + Land.label(s), String.format("%.0f", -s.item.hunger), x0 + 24, y, w / 2f - 40, mx, my);
            if (hot && click) { added.remove(s); inv.carried.add(s); }
            y += 34;
        }
        if (added.isEmpty()) t.text("Nothing yet.", x0 + 30, y + 4, 17, false, 0.6f, 0.58f, 0.55f);
        // what you've got that goes in it (click to add)
        float rx = x0 + w / 2f + 8;
        t.text("What you've got that goes in", rx, y0 + 92, 19, true, 0.94f, 0.6f, 0.37f);
        y = y0 + 122;
        int shown = 0;
        for (Inventory.Stack s : new ArrayList<>(inv.carried)) {
            if (s == base || fits(s.item, dish.template) < 0f || shown >= 12) continue;
            shown++;
            boolean hot = row(t, s.item.name + Land.label(s), String.format("%.0f", -s.item.hunger), rx, y, w / 2f - 32, mx, my);
            if (hot && click) {
                if (added.size() >= dish.max) tell("It's full.");
                else { inv.carried.remove(s); added.add(s); Sound.play("PZ_PutInBag", 0.3f); }
            }
            y += 34;
        }
        if (shown == 0) t.text("Nothing you carry goes in " + dish.template.toLowerCase() + ".", rx + 6, y + 4, 17, false, 0.6f, 0.58f, 0.55f);
        // done / cancel
        if (button(t, "Done", x0 + w - 260, y0 + h - 60, 110, 40, mx, my) && click) finish(inv);
        if (button(t, "Cancel", x0 + w - 140, y0 + h - 60, 110, 40, mx, my) && click) { close(true); TestArea.menu.toast("You put everything back."); }
        t.text(noteT > 0f ? note : "Click a thing to add it, or to take it back out.", x0 + 24, y0 + h - 50, 17, false, 0.7f, 0.68f, 0.64f);
        if (noteT > 0f) noteT -= TestArea.realDt;
    }
    private static boolean row(GameMenu t, String label, String right, float x, float y, float w, double mx, double my) {
        boolean hot = mx >= x && mx <= x + w && my >= y && my <= y + 30;
        TestArea.quad(x, y, x + w, y + 30, hot ? 0.24f : 0.12f, hot ? 0.19f : 0.11f, hot ? 0.14f : 0.1f, 1f);
        String l = label.length() > 38 ? label.substring(0, 36) + "..." : label;
        t.text(l, x + 10, y + 5, 17, false, 0.92f, 0.9f, 0.86f);
        t.text(right, x + w - t.textWidth(right, 17, false) - 10, y + 5, 17, false, 0.95f, 0.78f, 0.45f);
        return hot;
    }
    private static boolean button(GameMenu t, String label, float x, float y, float w, float h, double mx, double my) {
        boolean hot = mx >= x && mx <= x + w && my >= y && my <= y + h;
        TestArea.quad(x, y, x + w, y + h, hot ? 0.94f : 0.2f, hot ? 0.6f : 0.17f, hot ? 0.37f : 0.15f, 1f);
        t.text(label, x + w / 2f - t.textWidth(label, 19, false) / 2f, y + h / 2f - 12, 19, false, hot ? 0.08f : 0.92f, hot ? 0.07f : 0.9f, hot ? 0.06f : 0.86f);
        return hot;
    }
    static void tell(String s) { note = s; noteT = 2.5f; }

    // ---------------------------------------------------------------- -Dcairn.cookcheck=1 (with quietcheck): cooking and farming, step by step
    static Land.Plot plotA, plotB;
    static void check(int i) {
        Inventory inv = TestArea.inv;
        Land land = TestArea.land;
        if (i == 3) {
            Dish stew = null;
            for (Dish d : dishes) if (d.id.equals("Stew")) stew = d;
            System.out.println("CHECK cooking: " + dishes.size() + " dishes read; stew " + stew);
            Inventory.Stack pot = add(inv, "Base.Pot"), bottle = add(inv, "Base.WaterBottle");
            bottle.ammo = 3;
            add(inv, "Base.Carrots"); add(inv, "Base.Carrots"); add(inv, "Base.Potato");
            start(inv, pot, stew);
            for (Inventory.Stack st : new ArrayList<>(inv.carried)) if (fits(st.item, stew.template) >= 0f && added.size() < 3) { inv.carried.remove(st); added.add(st); }
            StringBuilder b = new StringBuilder();
            for (Inventory.Stack st : added) b.append(st.item.name).append(' ');
            System.out.printf("CHECK cooking: water in the pot %s (bottle %d left), in it: %s, feeds %.0f%n", watered, bottle.ammo, b, -hunger());
            finish(inv);
            Inventory.Stack made = null;
            for (Inventory.Stack st : inv.carried) if (st.item.id.equals(stew.result)) made = st;
            float before = inv.food[0];
            inv.eat(made);
            System.out.println("CHECK cooking: made " + made.item.name + Land.label(made) + "; eating it raw refused " + inv.carried.contains(made) + " (food " + before + " -> " + inv.food[0] + ")");
            made.cooked = true;
            int pots = 0; for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.Pot")) pots++;
            inv.eat(made);
            int pots2 = 0; for (Inventory.Stack st : inv.carried) if (st.item.id.equals("Base.Pot")) pots2++;
            System.out.printf("CHECK cooking: ate the cooked stew: food %.1f -> %.1f, pots %d -> %d%n", before, inv.food[0], pots, pots2);
            // the dish window, left open for a picture
            Dish salad = null;
            for (Dish d : dishes) if (d.id.equals("Salad")) salad = d;
            Inventory.Stack bowl = add(inv, "Base.Bowl");
            add(inv, "Base.Lettuce"); add(inv, "Base.Tomato"); add(inv, "Base.Cabbage");
            if (salad != null) { start(inv, bowl, salad); for (Inventory.Stack st : new ArrayList<>(inv.carried)) if (fits(st.item, salad.template) >= 0f && added.size() < 2) { inv.carried.remove(st); added.add(st); } }
            System.out.println("CHECK cooking: salad window open " + open + " with " + added.size() + " in it");
        }
        if (i == 6) {
            close(true);
            // ---- farming: two carrot plots side by side, one fed
            int x = (int) Math.floor(TestArea.px) + 3, z = (int) Math.floor(TestArea.pz);
            Land.Crop c = land.crops.get("Carrots");
            int month = TestArea.world.date(TestArea.dayNumber)[0] + 1;
            plotA = plot(land, x, z, c, month); plotB = plot(land, x + 1, z, c, month);
            plotB.fert = 1f;
            System.out.println("CHECK farming: " + land.crops.size() + " crops; month " + month + ", carrots sow in " + c.sow() + ", best " + c.best() + ", so out of season " + plotA.offSeason);
            for (int h = 0; h < 48; h++) { plotA.water = 1f; plotB.water = 1f; plotA.pest = 0; plotB.pest = 0; land.tick(1f, false, 15f, month - 1, inv, true, new java.util.Random(h)); }
            System.out.printf("CHECK farming: after 48 h, plain plot grown %.0f h (stage %d), fed plot %.0f h (stage %d), fertiliser left %.2f%n", plotA.grown, plotA.stage, plotB.grown, plotB.stage, plotB.fert);
            plotA.pest = 2;
            add(inv, "Base.GardeningSprayAphids");
            TestArea.px = plotA.x + 0.5f; TestArea.pz = plotA.z + 0.5f;
            System.out.println("CHECK farming: aphids on plot A; the land key says: " + land.prompt(TestArea.map, inv, TestArea.px, TestArea.pz, 0));
            plotB.grown = 99999f; plotB.stage = c.harvest(); plotB.pest = 0;
            for (int h = 0; h < 100; h++) { plotB.water = 1f; land.tick(1f, false, 15f, month - 1, inv, true, new java.util.Random(h)); }
            System.out.println("CHECK farming: plot B left ripe 100 h: rotted " + plotB.dead + " (stood ripe " + Math.round(plotB.over) + " h)");
        }
    }
    private static Land.Plot plot(Land land, int x, int z, Land.Crop c, int month) {
        Land.Plot p = new Land.Plot(); p.x = x; p.z = z; p.crop = c; p.stage = 0; p.water = 1f;
        p.offSeason = !c.sow().isEmpty() && !c.sow().contains(month);
        land.plots.add(p);
        return p;
    }
    private static Inventory.Stack add(Inventory inv, String id) {
        Inventory.Stack s = new Inventory.Stack(inv.items.get(id));
        inv.carried.add(s);
        return s;
    }
}

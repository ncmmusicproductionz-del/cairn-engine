package cairn.render;

import java.util.Map;
import java.util.HashMap;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Hand-made recipes, read from the game's craft scripts at run time. */
final class Crafting {
    static final class Input { int count; final Set<String> items = new HashSet<>(), tags = new HashSet<>(); boolean keep; String text = ""; }
    static final class Recipe {
        String id, label, category, xpSkill = "", autoSkill = "";
        /** The game's Lua callbacks named in the script: run when it's made, and asked whether it may be. */
        String onCreate = "", onTest = "", tags = "";
        float seconds, xpAmount; boolean mustLearn; int autoLevel;
        final Set<String> station = new HashSet<>();
        int water;
        final List<Input> in = new ArrayList<>();
        final List<Object[]> out = new ArrayList<>();
    }

    final List<Recipe> all = new ArrayList<>();
    int skipped;

    void read(Path media, Inventory inv) throws Exception {
        String names = "";
        Path nf = Mods.over(media, "lua/shared/Translate/EN/Recipes.json");
        if (Files.isRegularFile(nf)) names = Files.readString(nf, StandardCharsets.UTF_8);
        List<Path> files;
        try (var st = Files.walk(media.resolve("scripts/generated"))) { files = st.filter(p -> p.toString().endsWith(".txt")).collect(java.util.stream.Collectors.toCollection(ArrayList::new)); } files.addAll(Mods.scriptFiles());
        Pattern head = Pattern.compile("craftRecipe\\s+(\\S+)\\s*\\{");
        for (Path f : files) {
            String t = Files.readString(f, StandardCharsets.ISO_8859_1);
            Matcher m = head.matcher(t);
            while (m.find()) {
                int end = block(t, m.end() - 1);
                if (end < 0) continue;
                Recipe r = parse(m.group(1), t.substring(m.end(), end), inv, names);
                if (r != null) all.add(r); else skipped++;
            }
        }
        all.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
        System.out.println("crafting: " + all.size() + " hand-made recipes, " + skipped + " need things Cairn doesn't have yet");
    }

    static int block(String t, int open) {
        int depth = 0;
        for (int i = open; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return i;
        }
        return -1;
    }

    static String prop(String body, String key) {
        Matcher m = Pattern.compile("(?mi)^\\s*" + key + "\\s*=\\s*([^,\\r\\n]+)").matcher(body);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String section(String body, String name) {
        Matcher m = Pattern.compile("(?m)^\\s*" + name + "\\s*\\R?\\s*\\{").matcher(body);
        if (!m.find()) return null;
        int end = block(body, m.end() - 1);
        return end < 0 ? null : body.substring(m.end(), end);
    }

    private Recipe parse(String id, String body, Inventory inv, String names) {
        String tags = prop(body, "Tags");
        boolean byHand = tags.contains("InHandCraft") || tags.contains("CanBeDoneFromFloor") || tags.contains("AnySurfaceCraft");
        Set<String> station = new HashSet<>();
        if (!byHand) {
            for (String t : tags.split(";")) { String n = t.trim(); if (!n.isEmpty() && !n.equals("CanBeDoneInDark") && !n.equals("RightClickOnly") && !n.equals("CannotBeResearched") && !n.equals("CanAlwaysBeResearched") && !n.equals("RemoveResultItems")) station.add(n); }
            if (station.isEmpty()) return null;
        }
        if (body.contains("+fluid")) return null;
        // item mappers: what comes out depends on what went in ("Base.ShotgunSawnoff = Base.Shotgun")
        Map<String, Map<String, String>> mappers = new HashMap<>();
        Matcher mm = Pattern.compile("itemMapper\\s+(\\w+)\\s*\\{([^}]*)\\}").matcher(body);
        while (mm.find()) {
            Map<String, String> back = new HashMap<>();
            for (String line : mm.group(2).split("[,\\r\\n]+")) {
                int e = line.indexOf('=');
                if (e <= 0) continue;
                String out = line.substring(0, e).trim(), in = line.substring(e + 1).trim();
                for (String one : in.split(";")) if (!one.isBlank()) back.put(one.trim(), out);
            }
            mappers.put(mm.group(1), back);
        }
        int water = 0;
        Matcher fl = Pattern.compile("-fluid\\s+([\\d.]+)\\s+(\\S[^\\r\\n]*)").matcher(body);
        while (fl.find()) { if (!fl.group(2).contains("Water")) return null; water = Math.max(1, (int) Math.ceil(Float.parseFloat(fl.group(1)))); }
        if (byHand && body.contains("energy")) return null;
        String ins = section(body, "inputs"), outs = section(body, "outputs");
        if (ins == null || outs == null) return null;
        Recipe r = new Recipe();
        r.id = id;
        r.station.addAll(station); r.water = Math.min(5, water);
        Matcher n = Pattern.compile("\"" + Pattern.quote(id) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(names);
        r.label = n.find() ? n.group(1) : id.replaceAll("([a-z])([A-Z])", "$1 $2");
        r.category = prop(body, "category");
        try { r.seconds = Math.max(0.5f, Float.parseFloat(prop(body, "time")) / 60f); } catch (NumberFormatException e) { r.seconds = 1f; }
        r.mustLearn = prop(body, "NeedToBeLearn").equalsIgnoreCase("true");
        r.onCreate = prop(body, "OnCreate"); r.onTest = prop(body, "OnTest"); r.tags = tags;
        String xp = prop(body, "xpAward");
        if (xp.contains(":")) { String[] a = xp.split(";")[0].split(":"); r.xpSkill = a[0].trim(); try { r.xpAmount = Float.parseFloat(a[1].trim()); } catch (NumberFormatException e) { r.xpAmount = 0f; } }
        String auto = prop(body, "AutoLearnAny");
        if (auto.contains(":")) { String[] a = auto.split(";")[0].split(":"); r.autoSkill = a[0].trim(); try { r.autoLevel = Integer.parseInt(a[1].trim()); } catch (NumberFormatException e) { r.autoSkill = ""; } }
        Pattern line = Pattern.compile("item\\s+(\\d+)\\s+(?:\\[([^\\]]*)\\]|tags\\[([^\\]]*)\\])([^\\r\\n]*)");
        Matcher im = line.matcher(ins);
        while (im.find()) {
            Input i = new Input();
            i.count = Integer.parseInt(im.group(1));
            if (im.group(2) != null) i.items.addAll(Arrays.asList(im.group(2).split(";")));
            if (im.group(3) != null) i.tags.addAll(Arrays.asList(im.group(3).split(";")));
            i.keep = im.group(4).contains("mode:keep");
            if (i.items.contains("*")) return null;
            boolean any = false;
            StringBuilder said = new StringBuilder();
            for (String s : i.items) if (inv.items.containsKey(s)) { any = true; if (said.length() == 0) said.append(inv.items.get(s).name); }
            if (!i.tags.isEmpty()) { any = true; said.append(i.tags.iterator().next().replace("base:", "")); }
            if (!any) return null;
            i.text = (i.count > 1 ? i.count + " x " : "") + said + (i.keep ? " (kept)" : "");
            r.in.add(i);
        }
        if (r.in.isEmpty()) return null;
        Matcher om = Pattern.compile("item\\s+(\\d+)\\s+(Base\\.\\w+|mapper:\\w+)").matcher(outs);
        while (om.find()) {
            String what = om.group(2);
            if (what.startsWith("mapper:")) {
                Map<String, String> mp = mappers.get(what.substring(7));
                if (mp == null || mp.isEmpty()) return null;
                boolean anyKnown = false;
                for (String o : mp.values()) if (inv.items.containsKey(o)) anyKnown = true;
                if (!anyKnown) return null;
                r.out.add(new Object[]{Integer.parseInt(om.group(1)), what, mp});
                continue;
            }
            if (!inv.items.containsKey(what)) return null;
            r.out.add(new Object[]{Integer.parseInt(om.group(1)), what});
        }
        return r.out.isEmpty() ? null : r;
    }

    /** What it takes to build something, from an entity's craft block. */
    Recipe buildRecipe(String id, String body, Inventory inv, String label) {
        String ins = section(body, "inputs");
        if (ins == null) return null;
        Recipe r = new Recipe();
        r.id = id; r.label = label;
        r.category = prop(body, "category");
        try { r.seconds = Math.max(0.5f, Float.parseFloat(prop(body, "time")) / 60f); } catch (NumberFormatException e) { r.seconds = 1f; }
        String xp = prop(body, "xpAward");
        if (xp.contains(":")) { String[] a = xp.split(";")[0].split(":"); r.xpSkill = a[0].trim(); try { r.xpAmount = Float.parseFloat(a[1].trim()); } catch (NumberFormatException e) { r.xpAmount = 0f; } }
        Pattern line = Pattern.compile("item\\s+(\\d+)\\s+(?:\\[([^\\]]*)\\]|tags\\[([^\\]]*)\\])([^\\r\\n]*)");
        Matcher im = line.matcher(ins);
        while (im.find()) {
            Input i = new Input();
            i.count = Integer.parseInt(im.group(1));
            if (im.group(2) != null) i.items.addAll(Arrays.asList(im.group(2).split(";")));
            if (im.group(3) != null) i.tags.addAll(Arrays.asList(im.group(3).split(";")));
            i.keep = im.group(4).contains("mode:keep");
            StringBuilder said = new StringBuilder();
            boolean any = !i.tags.isEmpty();
            for (String s : i.items) if (inv.items.containsKey(s)) { any = true; if (said.length() == 0) said.append(inv.items.get(s).name); }
            if (!i.tags.isEmpty() && said.length() == 0) said.append(i.tags.iterator().next().replace("base:", ""));
            if (!any) return null;
            i.text = (i.count > 1 ? i.count + " x " : "") + said + (i.keep ? " (kept)" : "");
            r.in.add(i);
        }
        return r.in.isEmpty() ? null : r;
    }

    private static boolean fits(Input i, Inventory.Stack s) {
        if (i.items.contains(s.item.id)) return true;
        if (i.tags.isEmpty() || s.item.tags.isEmpty()) return false;
        for (String t : s.item.tags.split(";")) if (i.tags.contains(t.trim())) return true;
        return false;
    }

    boolean known(Recipe r, Skills sk) {
        if (!r.mustLearn) return true;
        if (sk.recipes.contains(r.id)) return true;
        return !r.autoSkill.isEmpty() && sk.of(r.autoSkill) >= r.autoLevel;
    }

    /** Can it be made from what you're carrying? */
    boolean canMake(Recipe r, List<Inventory.Stack> have) {
        if (r.water > 0) { int w = 0; for (Inventory.Stack s : have) if (Land.isBottle(s.item)) w += s.ammo; if (w < r.water) return false; }
        Set<Inventory.Stack> used = new HashSet<>();
        for (Input i : r.in) {
            int left = i.count;
            for (Inventory.Stack s : have) {
                if (left == 0) break;
                if (used.contains(s) || !fits(i, s)) continue;
                if (!i.keep) used.add(s);
                left--;
            }
            if (left > 0) return false;
        }
        return true;
    }

    /** What the last make() made and used up, for mods' OnCreate. */
    final List<Inventory.Stack> lastMade = new ArrayList<>();
    final List<String> lastUsed = new ArrayList<>();
    Recipe byId(String id) {
        if (id == null) return null;
        String bare = id.substring(id.indexOf('.') + 1);
        for (Recipe r : all) if (r.id.equals(id) || r.id.equals(bare)) return r;
        return null;
    }
    /** Uses the ingredients and hands over the result. */
    void make(Recipe r, Inventory inv) {
        lastMade.clear(); lastUsed.clear();
        List<String> used = lastUsed;
        int needW = r.water;
        for (Inventory.Stack s : inv.carried) { if (needW <= 0) break; if (Land.isBottle(s.item) && s.ammo > 0) { int t = Math.min(needW, s.ammo); s.ammo -= t; needW -= t; } }
        for (Input i : r.in) {
            if (i.keep) continue;
            int left = i.count;
            for (Inventory.Stack s : new ArrayList<>(inv.carried)) {
                if (left == 0) break;
                if (!fits(i, s) || inv.worn.contains(s)) continue;
                inv.carried.remove(s);
                if (inv.equipped == s) inv.equipped = null;
                used.add(s.item.id);
                left--;
            }
        }
        for (Object[] o : r.out) {
            String id = (String) o[1];
            if (id.startsWith("mapper:")) {
                @SuppressWarnings("unchecked") Map<String, String> mp = (Map<String, String>) o[2];
                id = null;
                for (String u : used) if (mp.containsKey(u)) { id = mp.get(u); break; }
                if (id == null) for (Inventory.Stack s : inv.carried) if (mp.containsKey(s.item.id)) { id = mp.get(s.item.id); break; }     // a kept tool decides it
                if (id == null || !inv.items.containsKey(id)) continue;
            }
            for (int k = 0; k < (Integer) o[0]; k++) { Inventory.Stack made = new Inventory.Stack(inv.items.get(id)); inv.carried.add(made); lastMade.add(made); }
        }
    }
}

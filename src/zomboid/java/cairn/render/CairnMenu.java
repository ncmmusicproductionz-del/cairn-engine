package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Cairn menu: hold F7. Lists every setting in the mod's own menu code and saves them in the same
 * files as the editor, so the running game picks them up the way it picks up the editor's changes.
 */
final class CairnMenu {
    static final class Row {
        String kind, store, key, label, tip, def;   // kind: head, bool, num, choice
        float lo, hi, step;
        List<String> items;
    }
    boolean open;
    private final Map<String, List<Row>> tabs = new LinkedHashMap<>();
    private final Map<String, String> s = new java.util.HashMap<>(), ini = new java.util.HashMap<>();
    private String tab;
    private int scroll;
    private Row dragging;
    private Path settings, modIni;
    private long seenA, seenB;

    private static final String Q = "\"((?:[^\"\\\\]|\\\\.)*)\"", N = "\\s*(-?[\\d.]+)\\s*";
    private static final Map<String, String> TAB = Map.ofEntries(Map.entry("homeRows", "Home"), Map.entry("gfxRows", "Graphics"), Map.entry("lookRows", "Look"), Map.entry("perfRows", "Performance"), Map.entry("worldRows", "World"), Map.entry("cameraRows", "Camera"), Map.entry("controlRows", "Camera"), Map.entry("photoRows", "Photo mode"), Map.entry("experimentRows", "Experimental"), Map.entry("engineRows", "Engine"));
    private static String unq(String t) { return t == null ? "" : t.replace("\\\"", "\"").replace("\\n", " "); }
    private record Found(int at, Row r) {}

    void read(Path mod, Path realHome) {
        settings = realHome.resolve("cairn/settings.properties");
        modIni = realHome.resolve("Lua/ModOptions.ini");
        tabs.clear();
        try {
            String src = Files.readString(mod.resolve("media/lua/client/Cairn/PZ3DRenderFrameworkUI.lua"), StandardCharsets.UTF_8);
            List<int[]> tabAt = new ArrayList<>();
            List<String> tabName = new ArrayList<>();
            Matcher m = Pattern.compile("local (?:function )?(\\w+Rows)\\b").matcher(src);
            while (m.find()) if (TAB.containsKey(m.group(1))) { tabAt.add(new int[]{m.start()}); tabName.add(TAB.get(m.group(1))); }
            List<Found> found = new ArrayList<>();
            m = Pattern.compile("\\bsec\\(" + Q + ",\\s*" + Q).matcher(src);
            while (m.find()) { Row r = new Row(); r.kind = "head"; r.label = unq(m.group(2)); found.add(new Found(m.start(), r)); }
            m = Pattern.compile("\\b(xcheck|ccheck)\\(" + Q + ",\\s*" + Q + ",\\s*(true|false)(?:,\\s*" + Q + ")?").matcher(src);
            while (m.find()) {
                Row r = new Row(); r.kind = "bool"; r.store = m.group(1).equals("xcheck") ? "s" : "Cairn3D"; r.label = unq(m.group(2)); r.key = m.group(3); r.def = m.group(4); r.tip = unq(m.group(5));
                found.add(new Found(m.start(), r));
            }
            String[][] sliders = {{"lookSlider", "s", "look."}, {"nslider", "s", ""}, {"cflagSlider", "s", ""}, {"cslider", "Cairn3D", ""}};
            for (String[] k : sliders) {
                m = Pattern.compile("(?<![\\w.])" + k[0] + "\\(" + Q + ",\\s*" + Q + "," + N + "," + N + "," + N + "," + N + "(?:,\\s*" + Q + ")?").matcher(src);
                while (m.find()) {
                    Row r = new Row(); r.kind = "num"; r.store = k[1]; r.label = unq(m.group(1)); r.key = k[2] + m.group(2); r.lo = Float.parseFloat(m.group(3)); r.hi = Float.parseFloat(m.group(4)); r.step = Float.parseFloat(m.group(5)); r.def = m.group(6); r.tip = unq(m.group(7));
                    found.add(new Found(m.start(), r));
                }
            }
            Row q = new Row(); q.kind = "choice"; q.store = "Cairn3D"; q.key = "gfxQuality"; q.label = "Quality preset"; q.def = "3"; q.items = List.of("Low", "Medium", "High", "Ultra"); q.tip = "How much the renderer does: shadows, occlusion, lamps and anti-aliasing.";
            int qAt = src.indexOf("ccombo(\"Quality preset\"");
            found.add(new Found(Math.max(qAt, 0), q));
            found.sort(java.util.Comparator.comparingInt(Found::at));
            for (Found f : found) {
                String name = null;
                for (int i = 0; i < tabAt.size(); i++) if (tabAt.get(i)[0] <= f.at()) name = tabName.get(i);
                if (name == null) name = "Graphics";
                tabs.computeIfAbsent(name, n -> new ArrayList<>()).add(f.r());
            }
            // a heading with nothing under it says nothing
            for (List<Row> l : tabs.values()) for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).kind.equals("head") && (i == l.size() - 1 || l.get(i + 1).kind.equals("head"))) l.remove(i);
            tabs.values().removeIf(List::isEmpty);
            Row d = new Row(); d.kind = "choice"; d.store = "s"; d.key = "dlssMode"; d.label = "DLSS mode"; d.def = "1"; d.items = List.of("Off", "Quality", "Balanced", "Performance", "Ultra Performance"); d.tip = "How far the picture is scaled up from a smaller one, when multi-frame upscaling is on.";
            tabs.computeIfAbsent("Engine", n -> new ArrayList<>()).add(0, d);
            Row fw = new Row(); fw.kind = "bool"; fw.store = "s"; fw.key = "farWorld"; fw.label = "Unlimited render distance"; fw.def = "true";
            fw.tip = "Everything past full detail is drawn as a light model of the whole map, out to the horizon.";
            Row lod = new Row(); lod.kind = "num"; lod.store = "s"; lod.key = "lodDistance"; lod.label = "LOD distance (tiles of full detail)"; lod.lo = 40f; lod.hi = 200f; lod.step = 4f; lod.def = "56";
            lod.tip = "How far the real, full-detail world reaches before the light model takes over. Higher looks better but costs a lot of frame rate: 96 is about half the speed of 56. It also carries the far trees further.";
            tabs.get("Engine").add(0, lod);
            Row vs = new Row(); vs.kind = "bool"; vs.store = "s"; vs.key = "vsync"; vs.label = "VSync"; vs.def = "false"; vs.tip = "Matches the screen's refresh and stops tearing. Off lets the frame rate run free.";
            Row mf = new Row(); mf.kind = "num"; mf.store = "s"; mf.key = "maxFps"; mf.label = "Frame rate limit (0 = no limit)"; mf.lo = 0f; mf.hi = 360f; mf.step = 10f; mf.def = "0"; mf.tip = "0 runs as fast as your PC can. Set one to keep the PC cooler.";
            Row mm = new Row(); mm.kind = "num"; mm.store = "s"; mm.key = "mapMemoryGB"; mm.label = "Map memory (GB, after a restart)"; mm.lo = 4f; mm.hi = 20f; mm.step = 1f; mm.def = "12"; mm.tip = "How much of your RAM the game may use. More keeps more of the map you've been through loaded. Your PC has about 24 GB.";
            tabs.get("Engine").add(0, mm);
            Row sp = new Row(); sp.kind = "bool"; sp.store = "s"; sp.key = "seasonalPacks"; sp.label = "Seasons change the look"; sp.def = "true"; sp.tip = "Autumn Knox in the autumn, Winter Knox in the winter or when deep snow lies: your Cairn360 texture packs.";
            Row tp = new Row(); tp.kind = "choice"; tp.store = "s"; tp.key = "cairnTexturePack"; tp.label = "Texture pack"; tp.def = "0"; tp.items = packNames(); tp.tip = "A Cairn360 texture pack from your mod, your Zomboid/cairn/texturepacks folder, or a mod.";
            tabs.get("Engine").add(0, sp);
            Row mu = new Row(); mu.kind = "num"; mu.store = "s"; mu.key = "musicVolume"; mu.label = "Music volume"; mu.lo = 0f; mu.hi = 1f; mu.step = 0.05f; mu.def = "0.5"; mu.tip = "The game's own music: the theme, quiet pieces now and then, and a chase when they're on you. 0 turns it off.";
            tabs.get("Engine").add(0, mu);
            Row dd = new Row(); dd.kind = "num"; dd.store = "s"; dd.key = "detailDistance"; dd.label = "Detail distance (tiles)"; dd.lo = 24f; dd.hi = 200f; dd.step = 8f; dd.def = "64"; dd.tip = "Inside this, everything is drawn. Beyond it, furniture inside buildings and grass are left out (you can't see them from outside anyway). Lower it if a big LOD distance is slow.";
            tabs.get("Engine").add(0, dd);
            tabs.get("Engine").add(0, tp);
            tabs.get("Engine").add(0, mf);
            tabs.get("Engine").add(0, vs);
            tabs.get("Engine").add(0, fw);
            tab = tabs.keySet().iterator().next();
            int n = 0; for (List<Row> l : tabs.values()) n += l.size();
            System.out.println("cairn menu: " + n + " rows in " + tabs.size() + " tabs");
        } catch (Exception e) { System.out.println("cairn menu not read: " + e); }
    }
    /** For tests: sets a row the way dragging or clicking it does. */
    void setKey(String key, String v) { for (List<Row> l : tabs.values()) for (Row r : l) if (key.equals(r.key)) { set(r, v); return; } System.out.println("no row " + key); }
    void showTab(String name) { if (tabs.containsKey(name)) { tab = name; scroll = 0; } }
    private static List<String> packNames() {
        List<String> l = new ArrayList<>(); l.add("None");
        try {
            java.util.Set<String> seen = new java.util.TreeSet<>();
            for (Path r : new Path[]{TestArea.mod.resolve("media/cairn/texturepacks"), TestArea.realHome.resolve("cairn/texturepacks")}) {
                if (!Files.isDirectory(r)) continue;
                try (var st = Files.list(r)) { st.filter(Files::isDirectory).forEach(d -> seen.add(d.getFileName().toString())); }
            }
            for (Mods.Mod m : Mods.on()) { Path r = m.path.resolve("media/cairn/texturepacks"); if (Files.isDirectory(r)) try (var st = Files.list(r)) { st.filter(Files::isDirectory).forEach(d -> seen.add(d.getFileName().toString())); } }
            l.addAll(seen);
        } catch (Exception e) { System.out.println("texture packs not listed: " + e); }
        return l;
    }
    int rowCount() { int n = 0; for (List<Row> l : tabs.values()) for (Row r : l) if (!r.kind.equals("head")) n++; return n; }

    private void refresh() {
        try {
            long a = Files.isRegularFile(settings) ? Files.getLastModifiedTime(settings).toMillis() : 0, b = Files.isRegularFile(modIni) ? Files.getLastModifiedTime(modIni).toMillis() : 0;
            if (a == seenA && b == seenB) return;
            seenA = a; seenB = b; s.clear(); ini.clear();
            if (a != 0) for (String l : Files.readAllLines(settings, StandardCharsets.ISO_8859_1)) { int e = l.indexOf('='); if (e > 0 && !l.startsWith("#")) s.put(l.substring(0, e).trim(), l.substring(e + 1).trim()); }
            if (b != 0) for (String l : Files.readAllLines(modIni, StandardCharsets.UTF_8)) { String[] c = l.split("\\|", 4); if (c.length == 4 && c[1].equals("Cairn3D")) ini.put(c[2], c[3].trim()); }
        } catch (Exception e) { System.out.println("cairn menu: " + e); }
    }
    private String value(Row r) { String v = (r.store.equals("s") ? s : ini).get(r.key); return v == null || v.isEmpty() ? r.def : v; }

    private void set(Row r, String v) {
        (r.store.equals("s") ? s : ini).put(r.key, v);
        try {
            Path f = r.store.equals("s") ? settings : modIni;
            if (!Files.isRegularFile(f)) { Files.createDirectories(f.getParent()); Files.writeString(f, ""); }
            String nl = "\n";
            List<String> lines = new ArrayList<>(Files.readAllLines(f, StandardCharsets.ISO_8859_1));
            boolean done = false;
            for (int i = 0; i < lines.size() && !done; i++) {
                String l = lines.get(i);
                if (r.store.equals("s")) { if (l.startsWith(r.key + "=")) { lines.set(i, r.key + "=" + v); done = true; } }
                else { String[] c = l.split("\\|", 4); if (c.length == 4 && c[1].equals("Cairn3D") && c[2].equals(r.key)) { lines.set(i, c[0] + "|Cairn3D|" + r.key + "|" + v); done = true; } }
            }
            if (!done) lines.add(r.store.equals("s") ? r.key + "=" + v : (r.kind.equals("bool") ? "tickbox" : r.kind.equals("num") ? "slider" : "combobox") + "|Cairn3D|" + r.key + "|" + v);
            Files.writeString(f, String.join(nl, lines) + nl, StandardCharsets.ISO_8859_1);
            if (r.store.equals("s")) cairn.host.CairnSettings.set(r.key, v);      // the running engine takes it at once
            seenA = Files.isRegularFile(settings) ? Files.getLastModifiedTime(settings).toMillis() : 0;
            seenB = Files.isRegularFile(modIni) ? Files.getLastModifiedTime(modIni).toMillis() : 0;
        } catch (Exception e) { System.out.println("setting not saved: " + e); }
    }

    /** For the real-keys test: turns one row over by name and says what it holds now. */
    String flip(String key) { for (List<Row> l : tabs.values()) for (Row r : l) if (key.equals(r.key) && r.kind.equals("bool")) { refresh(); set(r, value(r).equals("true") ? "false" : "true"); return value(r); } return null; }

    void frame(double mx, double my, boolean click, boolean down, float wheel) {
        refresh();
        GameMenu t = TestArea.menu;
        float W = TestArea.W, H = TestArea.H, x0 = W / 2f - 720f, y0 = H / 2f - 420f, w = 1440f, h = 840f;
        TestArea.quad(x0, y0, x0 + w, y0 + h, 0.07f, 0.07f, 0.08f, 0.97f);
        t.text("Cairn menu", x0 + 26, y0 + 12, 30, false, 0.95f, 0.93f, 0.9f);
        t.text("Hold F7 or Esc: close     Changes are saved at once, in the same place as the editor", x0 + 240, y0 + 22, 18, false, 0.7f, 0.68f, 0.64f);
        float ty = y0 + 66;
        for (String name : tabs.keySet()) {
            boolean hot = mx >= x0 + 14 && mx <= x0 + 214 && my >= ty && my <= ty + 42, on = name.equals(tab);
            TestArea.quad(x0 + 14, ty, x0 + 214, ty + 42, on ? 0.94f : hot ? 0.3f : 0.12f, on ? 0.6f : hot ? 0.21f : 0.12f, on ? 0.37f : hot ? 0.15f : 0.14f, 1f);
            t.text(name, x0 + 26, ty + 8, 20, false, on ? 0.08f : 0.92f, on ? 0.07f : 0.9f, on ? 0.06f : 0.86f);
            if (hot && click) { tab = name; scroll = 0; }
            ty += 48f;
        }
        List<Row> rows = tabs.getOrDefault(tab, List.of());
        int fit = 18;
        scroll = Math.max(0, Math.min(Math.max(0, rows.size() - fit), scroll - Math.round(wheel) * 2));
        float rx = x0 + 232, rw = w - 250, y = y0 + 66;
        Row tipRow = null;
        if (!down) dragging = null;
        for (int i = scroll; i < Math.min(rows.size(), scroll + fit); i++) {
            Row r = rows.get(i);
            if (r.kind.equals("head")) { t.text(r.label, rx + 4, y + 10, 21, true, 0.94f, 0.6f, 0.37f); y += 40f; continue; }
            boolean hot = mx >= rx && mx <= rx + rw && my >= y && my <= y + 37;
            if (hot) tipRow = r;
            TestArea.quad(rx, y, rx + rw, y + 37, hot ? 0.2f : 0.11f, hot ? 0.17f : 0.11f, hot ? 0.15f : 0.13f, 1f);
            String lab = r.label.length() > 62 ? r.label.substring(0, 60) + "..." : r.label;
            t.text(lab, rx + 12, y + 7, 19, false, 0.92f, 0.9f, 0.86f);
            float cx = rx + rw - 420;
            String v = value(r);
            switch (r.kind) {
                case "bool" -> {
                    boolean on = v.equalsIgnoreCase("true") || v.equals("1");
                    TestArea.quad(rx + rw - 54, y + 7, rx + rw - 12, y + 30, on ? 0.94f : 0.26f, on ? 0.6f : 0.26f, on ? 0.37f : 0.28f, 1f);
                    t.text(on ? "On" : "Off", rx + rw - 48, y + 8, 17, false, on ? 0.08f : 0.8f, on ? 0.07f : 0.8f, on ? 0.06f : 0.8f);
                    if (hot && click) set(r, on ? "false" : "true");
                }
                case "num" -> {
                    float bw = 320f, val;
                    try { val = Float.parseFloat(v); } catch (Exception e) { val = r.lo; }
                    float k = Math.max(0f, Math.min(1f, (val - r.lo) / Math.max(1e-4f, r.hi - r.lo)));
                    TestArea.quad(cx, y + 15, cx + bw, y + 23, 0.26f, 0.26f, 0.28f, 1f);
                    TestArea.quad(cx, y + 15, cx + bw * k, y + 23, 0.94f, 0.6f, 0.37f, 1f);
                    TestArea.quad(cx + bw * k - 5, y + 8, cx + bw * k + 5, y + 30, 0.95f, 0.93f, 0.9f, 1f);
                    t.text(trim(val), cx + bw + 14, y + 8, 17, false, 0.85f, 0.83f, 0.8f);
                    if (hot && click && mx >= cx - 8 && mx <= cx + bw + 8) dragging = r;
                    if (dragging == r) {
                        float nv = r.lo + Math.max(0f, Math.min(1f, (float) (mx - cx) / bw)) * (r.hi - r.lo);
                        if (r.step > 0f) nv = Math.round(nv / r.step) * r.step;
                        String ns = trim(Math.max(r.lo, Math.min(r.hi, nv)));
                        if (!ns.equals(v)) set(r, ns);
                    }
                }
                default -> {
                    int idx;
                    try { idx = (int) Float.parseFloat(v); } catch (Exception e) { idx = 1; }
                    String shown = idx >= 1 && idx <= r.items.size() ? r.items.get(idx - 1) : "?";
                    TestArea.quad(cx + 100, y + 5, rx + rw - 12, y + 32, 0.2f, 0.2f, 0.23f, 1f);
                    t.text("<  " + shown + "  >", cx + 112, y + 7, 18, false, 0.92f, 0.9f, 0.86f);
                    if (hot && click) set(r, String.valueOf(idx >= r.items.size() ? 1 : idx + 1));
                }
            }
            y += 40f;
        }
        if (rows.size() > fit) t.text((scroll + 1) + "-" + Math.min(rows.size(), scroll + fit) + " of " + rows.size() + "   (mouse wheel)", rx + rw - 240, y0 + h - 30, 16, false, 0.6f, 0.58f, 0.55f);
        if (tipRow != null && tipRow.tip != null && !tipRow.tip.isEmpty()) {
            String tip = tipRow.tip.length() > 118 ? tipRow.tip.substring(0, 116) + "..." : tipRow.tip;
            t.text(tip, x0 + 26, y0 + h - 32, 16, false, 0.78f, 0.76f, 0.72f);
        }
    }
    private static String trim(float v) { String a = String.format(Locale.ROOT, "%.2f", v); return a.endsWith(".00") ? a.substring(0, a.length() - 3) : a.endsWith("0") ? a.substring(0, a.length() - 1) : a; }
}

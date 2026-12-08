package cairn.render;

import cairn.host.CairnSettings;

import java.util.ArrayList;
import java.util.List;

/**
 * Viewpoint style (-Dcairn.style=viewpoint, chosen in the launcher): Cairn360's first person played the way
 * Project Viewpoint plays. That means its keys, its settings window with look presets, and first person from the
 * start. This is Cairn's own code, our take on how Viewpoint (by ellu and norkus) feels to play; nothing of
 * theirs is used.
 */
final class VpStyle {
    private VpStyle() {}

    static final boolean ON = "viewpoint".equalsIgnoreCase(System.getProperty("cairn.style", ""));
    static boolean open;

    static final String[] PRESETS = {"Vanilla", "Default", "Vivid", "Custom"};
    static final String[] PRESET_ABOUT = {
            "A clean look that's fast on any graphics card.",
            "Cairn's full picture: shadows, ambient light, lamps, light cones and colour.",
            "Warmer and bolder, with Cairn's Vivid shader pack on top.",
            "Your own pick of shader pack, from Cairn's shaderpacks folder."};
    private static Object dragging;

    // ---------------------------------------------------------------- presets
    static String preset() { return CairnSettings.get("vp.preset", "Default"); }
    private static final java.util.Set<String> OWN = java.util.Set.of("gfxQuality", "cinematicColor", "ambientOcclusion", "lightCones", "shadows", "mouseSensitivity", "fov", "invertMouse");
    /** Settings this style sets itself: the game's own settings file doesn't overwrite them here. */
    static boolean owns(String key) { return ON && OWN.contains(key); }

    /** At start: put the chosen preset's picture back (shader packs only run once switched on in this session). */
    static void start() {
        if (!ON) return;
        apply(preset(), false);
        System.out.println("Viewpoint style: preset " + preset() + ", pack " + packLabel());
        if (System.getProperty("cairn.vpopen") != null) open = true;     // checks: show the settings window
    }

    static void apply(String p, boolean say) {
        CairnSettings.set("vp.preset", p);
        switch (p) {
            case "Vanilla" -> { set("gfxQuality", "medium"); set("cinematicColor", "false"); set("ambientOcclusion", "false"); set("lightCones", "false"); set("shadows", "true"); pack(null); }
            case "Vivid" -> { set("gfxQuality", "high"); set("cinematicColor", "true"); set("ambientOcclusion", "true"); set("lightCones", "true"); set("shadows", "true"); pack(findPack("Vivid")); }
            case "Custom" -> { set("gfxQuality", "high"); set("cinematicColor", "true"); set("ambientOcclusion", "true"); set("lightCones", "true"); set("shadows", "true"); pack(CairnSettings.get("vp.pack", firstPack())); }
            default -> { set("gfxQuality", "high"); set("cinematicColor", "true"); set("ambientOcclusion", "true"); set("lightCones", "true"); set("shadows", "true"); pack(null); }
        }
        if (say && TestArea.menu != null) TestArea.menu.toast("Look: " + p + (packLabel().equals("None") ? "" : " (" + packLabel() + ")"));
    }
    private static void set(String k, String v) { CairnSettings.set(k, v); }

    // ---------------------------------------------------------------- shader packs (this mode's own choice)
    static List<String> packs() {
        List<String> out = new ArrayList<>();
        try { for (String e : atomics.shaders.AtomicShaders.entries()) out.add(e.substring(0, e.lastIndexOf('|'))); } catch (Throwable ignored) { }
        return out;
    }
    private static String firstPack() { List<String> l = packs(); return l.isEmpty() ? "" : l.get(0); }
    private static String findPack(String word) {
        for (String p : packs()) if (p.toLowerCase().contains(word.toLowerCase())) return p;
        return firstPack();
    }
    /** Switches to a pack (null: none). */
    static void pack(String name) {
        try {
            if (name == null || name.isEmpty()) atomics.shaders.AtomicShaders.setEnabled(false);
            else { atomics.shaders.AtomicShaders.setEnabled(true); atomics.shaders.AtomicShaders.select(name); }
            atomics.arf.ArfRuntime.reload();
        } catch (Throwable t) { System.out.println("Viewpoint style: pack not switched: " + t); }
    }
    static String packLabel() {
        try { return atomics.shaders.AtomicShaders.isEnabled() ? atomics.shaders.AtomicShaders.selected().replace("ARF-", "") : "None"; }
        catch (Throwable t) { return "None"; }
    }
    private static void stepPack(int by) {
        List<String> l = packs();
        if (l.isEmpty()) return;
        int i = l.indexOf(CairnSettings.get("vp.pack", l.get(0)));
        String next = l.get(Math.floorMod(i + by, l.size()));
        CairnSettings.set("vp.pack", next);
        apply("Custom", false);
    }

    // ---------------------------------------------------------------- what you're looking at: keys by the crosshair
    /**
     * The hint for what you're looking at, under the crosshair: one line per action, each with its key in a little
     * key cap. The first action (the one E does) is brighter. "E: open Dishwasher   |   Tab: inventory" becomes two rows.
     */
    static void prompt(String text) {
        GameMenu t = TestArea.menu;
        if (t == null || text == null || text.isBlank()) return;
        float cx = TestArea.W / 2f + 26f, y = TestArea.H / 2f + 22f;
        String[] parts = text.split("\\s*\\|\\s*");
        for (int i = 0; i < parts.length && i < 4; i++) {
            String part = parts[i].trim();
            if (part.isEmpty()) continue;
            int colon = part.indexOf(": ");
            String key = colon > 0 && colon <= 14 ? part.substring(0, colon) : null;
            String act = key == null ? part : part.substring(colon + 2);
            boolean main = i == 0;
            int size = main ? 20 : 16;
            float x = cx;
            if (key != null) {
                int kw = Math.max(t.textWidth(key, size - 2, true) + 14, size + 8);
                TestArea.quad(x, y, x + kw, y + size + 8, 0.92f, 0.92f, 0.94f, main ? 0.95f : 0.75f);
                TestArea.quad(x, y + size + 6, x + kw, y + size + 8, 0.55f, 0.55f, 0.6f, main ? 0.95f : 0.75f);
                t.text(key, x + 7, y + 3, size - 2, true, 0.06f, 0.07f, 0.09f);
                x += kw + 9;
            }
            int aw = t.textWidth(act, size, false);
            TestArea.quad(x - 4, y + 1, x + aw + 8, y + size + 7, 0f, 0f, 0f, 0.42f);
            t.text(act, x + 2, y + 2, size, false, main ? 0.97f : 0.82f, main ? 0.96f : 0.82f, main ? 0.94f : 0.84f);
            y += size + 14;
        }
    }

    // ---------------------------------------------------------------- the hotbar
    /** Your weapons as the 1-4 keys pick them (sorted by name), the same list pickWeapon uses. */
    static java.util.List<Inventory.Stack> weapons() {
        java.util.List<Inventory.Stack> w = new ArrayList<>();
        for (Inventory.Stack st : TestArea.inv.carried) if (st.item.weapon() || st.item.ranged) w.add(st);
        w.sort(java.util.Comparator.comparing(st -> st.item.name));
        return w;
    }

    /**
     * Along the bottom: slots 1-4 with each weapon's picture, its key, its condition (and rounds left in a gun); the
     * one in your hands lit up. Your load at the end. Returns the slot clicked (when the cursor is free), else -1.
     */
    static int hotbar(double mx, double my, boolean click) {
        GameMenu t = TestArea.menu;
        java.util.List<Inventory.Stack> w = weapons();
        float size = 58f, gap = 8f, n = 4, total = n * size + (n - 1) * gap + 150f;
        float x0 = TestArea.W / 2f - total / 2f, y = TestArea.H - size - 8f;
        TestArea.quad(x0 - 8, y - 8, x0 + total + 8, y + size + 8, 0.03f, 0.035f, 0.045f, 0.55f);
        int clicked = -1;
        for (int i = 0; i < n; i++) {
            float x = x0 + i * (size + gap);
            Inventory.Stack st = i < w.size() ? w.get(i) : null;
            boolean held = st != null && TestArea.inv.equipped == st;
            boolean hot = mx >= x && mx <= x + size && my >= y && my <= y + size;
            TestArea.quad(x, y, x + size, y + size, held ? 0.16f : hot ? 0.14f : 0.09f, held ? 0.24f : hot ? 0.15f : 0.095f, held ? 0.3f : hot ? 0.17f : 0.11f, 0.92f);
            if (held) { TestArea.quad(x, y, x + size, y + 2, 0.42f, 0.66f, 0.82f, 1f); TestArea.quad(x, y + size - 2, x + size, y + size, 0.42f, 0.66f, 0.82f, 1f); }
            t.text(String.valueOf(i + 1), x + 4, y + 2, 14, true, 0.75f, 0.78f, 0.82f);
            if (st == null) continue;
            String icon = st.item.icon == null || st.item.icon.isEmpty() ? null : "Item_" + st.item.icon;
            if (icon == null || !UiImages.draw(icon, x + 9, y + 7, size - 18, size - 18, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f)) {
                String short3 = st.item.name.length() > 7 ? st.item.name.substring(0, 7) : st.item.name;
                t.text(short3, x + 4, y + 22, 13, false, 0.85f, 0.85f, 0.85f);
            }
            if (st.item.condMax > 0) {
                float k = Math.max(0f, Math.min(1f, st.cond / (float) st.item.condMax));
                TestArea.quad(x + 4, y + size - 6, x + size - 4, y + size - 3, 0.2f, 0.12f, 0.1f, 1f);
                TestArea.quad(x + 4, y + size - 6, x + 4 + (size - 8) * k, y + size - 3, 0.95f - k * 0.6f, 0.3f + k * 0.6f, 0.25f, 1f);
            }
            if (st.item.ranged) t.text(String.valueOf(st.ammo), x + size - 18, y + 2, 14, true, 0.95f, 0.85f, 0.5f);
            if (hot) {
                int tw = t.textWidth(st.item.name, 16, false);
                TestArea.quad(x + size / 2f - tw / 2f - 8, y - 34, x + size / 2f + tw / 2f + 8, y - 10, 0f, 0f, 0f, 0.75f);
                t.text(st.item.name, x + size / 2f - tw / 2f, y - 32, 16, false, 0.95f, 0.95f, 0.95f);
                if (click) clicked = i;
            }
        }
        // your load
        float lx = x0 + n * (size + gap) + 6;
        float cw = TestArea.inv.carriedWeight(), cl = TestArea.inv.carryLimit();
        boolean heavy = cw > cl;
        t.text(String.format("%.1f / %.0f", cw, cl), lx, y + 8, 18, false, heavy ? 0.95f : 0.8f, heavy ? 0.4f : 0.82f, heavy ? 0.35f : 0.85f);
        t.text("Tab: inventory", lx, y + 32, 14, false, 0.55f, 0.58f, 0.62f);
        return clicked;
    }

    // ---------------------------------------------------------------- the settings window (Delete)
    static void frame(double mx, double my, boolean click, boolean down) {
        GameMenu t = TestArea.menu;
        float W = TestArea.W, H = TestArea.H, w = 700f, h = 520f, x0 = W / 2f - w / 2f, y0 = H / 2f - h / 2f;
        if (!down) dragging = null;
        TestArea.quad(0, 0, W, H, 0f, 0f, 0f, 0.35f);
        TestArea.quad(x0, y0, x0 + w, y0 + h, 0.06f, 0.065f, 0.075f, 0.96f);
        TestArea.quad(x0, y0, x0 + w, y0 + 3, 0.42f, 0.66f, 0.82f, 1f);
        t.text("Settings", x0 + 28, y0 + 18, 30, false, 0.95f, 0.95f, 0.95f);
        t.text("Viewpoint style", x0 + 170, y0 + 30, 17, false, 0.42f, 0.66f, 0.82f);
        if (button(t, "X", x0 + w - 48, y0 + 16, 32, 30, false, mx, my) && click) open = false;

        float y = y0 + 78;
        t.text("Look", x0 + 28, y, 19, true, 0.85f, 0.85f, 0.85f);
        y += 30;
        float bw = (w - 56 - 30) / 4f;
        String cur = preset();
        for (int i = 0; i < PRESETS.length; i++) {
            float bx = x0 + 28 + i * (bw + 10);
            if (button(t, PRESETS[i], bx, y, bw, 40, PRESETS[i].equals(cur), mx, my) && click) apply(PRESETS[i], true);
        }
        y += 48;
        int pi = java.util.Arrays.asList(PRESETS).indexOf(cur);
        t.text(PRESET_ABOUT[Math.max(0, pi)], x0 + 28, y, 16, false, 0.62f, 0.62f, 0.64f);

        y += 40;
        t.text("Shader pack", x0 + 28, y + 8, 19, false, 0.85f, 0.85f, 0.85f);
        boolean custom = cur.equals("Custom");
        float px0 = x0 + 260;
        if (button(t, "<", px0, y, 40, 36, false, mx, my) && click) stepPack(-1);
        String pl = packLabel();
        TestArea.quad(px0 + 46, y, px0 + 346, y + 36, 0.11f, 0.115f, 0.13f, 1f);
        int tw = t.textWidth(pl, 18, false);
        t.text(pl, px0 + 196 - tw / 2f, y + 7, 18, false, custom ? 0.95f : 0.7f, custom ? 0.95f : 0.7f, custom ? 0.95f : 0.72f);
        if (button(t, ">", px0 + 352, y, 40, 36, false, mx, my) && click) stepPack(1);

        y += 58;
        y = slider(t, "Mouse sensitivity", "mouseSensitivity", 0.1f, 3f, 1f, x0, y, w, mx, my, click);
        y = slider(t, "Field of view", "fov", 50f, 110f, 75f, x0, y, w, mx, my, click);
        boolean inv = CairnSettings.flag("invertMouse", false);
        t.text("Invert mouse", x0 + 28, y + 8, 19, false, 0.85f, 0.85f, 0.85f);
        if (button(t, inv ? "On" : "Off", x0 + w - 28 - 90, y, 90, 34, inv, mx, my) && click) CairnSettings.setFlag("invertMouse", !inv);

        float fy = y0 + h - 64;
        TestArea.quad(x0 + 20, fy - 8, x0 + w - 20, fy - 7, 0.2f, 0.2f, 0.22f, 1f);
        t.text("Delete: close    O: first person    Shift+O: first / third    Insert+O: free camera    Middle mouse: cursor", x0 + 28, fy, 14, false, 0.6f, 0.6f, 0.62f);
        t.text("Cairn360's own take on how Project Viewpoint (by ellu and norkus) plays. None of their code is used.", x0 + 28, fy + 24, 14, false, 0.42f, 0.66f, 0.82f);
    }

    private static float slider(GameMenu t, String label, String key, float lo, float hi, float def, float x0, float y, float w,
                                double mx, double my, boolean click) {
        t.text(label, x0 + 28, y + 6, 19, false, 0.85f, 0.85f, 0.85f);
        float sx = x0 + 260, sw = 320f;
        float v = CairnSettings.number(key, def, lo, hi);
        float k = (v - lo) / (hi - lo);
        TestArea.quad(sx, y + 14, sx + sw, y + 20, 0.22f, 0.22f, 0.24f, 1f);
        TestArea.quad(sx, y + 14, sx + sw * k, y + 20, 0.42f, 0.66f, 0.82f, 1f);
        TestArea.quad(sx + sw * k - 6, y + 6, sx + sw * k + 6, y + 28, 0.95f, 0.95f, 0.95f, 1f);
        t.text(key.equals("fov") ? String.valueOf(Math.round(v)) : String.format("%.2f", v), sx + sw + 18, y + 6, 18, false, 0.8f, 0.8f, 0.82f);
        if (click && mx >= sx - 8 && mx <= sx + sw + 8 && my >= y && my <= y + 34) dragging = key;
        if (key.equals(dragging)) {
            float nv = lo + Math.max(0f, Math.min(1f, (float) (mx - sx) / sw)) * (hi - lo);
            String s = key.equals("fov") ? String.valueOf(Math.round(nv)) : String.format(java.util.Locale.ROOT, "%.2f", nv);
            if (!s.equals(CairnSettings.get(key, ""))) CairnSettings.set(key, s);
        }
        return y + 52;
    }

    private static boolean button(GameMenu t, String label, float x, float y, float w, float h, boolean on, double mx, double my) {
        boolean hot = mx >= x && mx <= x + w && my >= y && my <= y + h;
        float r = on ? 0.42f : hot ? 0.2f : 0.12f, g = on ? 0.66f : hot ? 0.21f : 0.125f, b = on ? 0.82f : hot ? 0.24f : 0.14f;
        TestArea.quad(x, y, x + w, y + h, r, g, b, 1f);
        int tw = t.textWidth(label, 18, false);
        t.text(label, x + w / 2f - tw / 2f, y + h / 2f - 11, 18, false, on ? 0.05f : 0.92f, on ? 0.06f : 0.92f, on ? 0.08f : 0.94f);
        return hot;
    }
}

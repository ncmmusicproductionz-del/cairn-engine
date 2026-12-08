package cairn.render;

import org.lwjgl.BufferUtils;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.lwjgl.opengl.GL11.*;

/**
 * Cairn's own front end: title screen, new-game screens, saves and the pause menu. All the choices
 * come from the player's game files at run time. Drawn over the live 3D world. Render thread.
 */
final class GameMenu {
    record Location(String name, String description, List<int[]> spawns) {}
    record Profession(String name, int cost, String id, String boosts, String traits, String recipes) {}
    record Trait(String id, String name, String description, int cost, String boosts, Set<String> excludes) {}
    record Preset(String name, int zombies, int dayMinutes) {}
    record SaveInfo(Path file, String title, String detail, long time) {}

    enum Screen { TITLE, LOAD, LOCATION, PRESET, SANDBOX, CHARACTER, TRAITS, PAUSE, DEAD, LOADING, CONTROLS, MODS, MODOPTIONS, SPAWN }
    /** The creative spawn menu: search, items or vehicles, click one to get it. */
    String spawnQuery = "";
    boolean spawnVehicles;
    int spawnPage;
    boolean fullscreenShown;
    private int modScroll;
    Screen controlsFrom = Screen.TITLE;
    String waitingFor;     // the action waiting for a key press
    /** A key went down: it may be the one being chosen. */
    void keyDown(int key) {
        if (modOptKey != null) {
            if (key != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) modOptKey.set(ModOptions.keyFromGlfw.apply(key));
            modOptKey = null;
            return;
        }
        if (waitingFor == null) return;
        if (key != org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE) Controls.bind(waitingFor, key);
        waitingFor = null;
    }
    void openControls() { controlsFrom = screen; screen = Screen.CONTROLS; waitingFor = null; }

    final List<Location> locations = new ArrayList<>();
    final List<Profession> professions = new ArrayList<>();
    final List<Preset> presets = new ArrayList<>();
    final List<Trait> traits = new ArrayList<>();
    final Set<String> picked = new HashSet<>();
    // ---- the world you've asked for
    int sbZombies = 4, sbDay = 120, sbMonth = 6, sbPower = 14, sbWater = 14, sbLoot = 1, sbNeeds = 1, sbSpeed = 1;
    boolean sbInfection = true;
    /** The "Project Crossed" box on the world-create screen is open (a mod that changes the world's rules). */
    boolean crossedBoxOpen = true;
    boolean crossedLogged;
    final Path saves;
    List<SaveInfo> saveList = new ArrayList<>();

    Screen screen = Screen.TITLE;
    int location, preset, profession;
    String name = "Survivor";
    boolean female, nameFocus, vanilla;
    // ---- the character creator: looks, voice and clothes (each slot: an item id, "" for nothing)
    int skin, hairColour = 1;
    String hairStyle = "", beard = "", voice = "";
    final java.util.Map<String, String> outfit = new java.util.LinkedHashMap<>();
    float previewYaw = (float) Math.PI;
    int profScroll;
    /** The clothing slots you choose for, and the game's body locations each one covers. */
    static final String[][] SLOTS = {
            {"Hat", "Hat", "FullHat", "Mask", "MaskEyes"}, {"Glasses", "Eyes", "LeftEye", "RightEye"},
            {"Jacket", "Jacket", "JacketHat", "JacketSuit", "Jacket_Bulky", "Jacket_Down", "Sweater", "SweaterHat", "TorsoExtra", "TorsoExtraVest"},
            {"Top", "Tshirt", "ShortSleeveShirt", "Shirt", "TankTop"},
            {"Pants", "Pants", "ShortPants", "ShortsShort", "Skirt", "LongSkirt", "Pants_Skinny", "Legs1"},
            {"Shoes", "Shoes"}, {"Gloves", "Hands"}, {"Bag", "Back"}};
    private final java.util.Map<String, List<String[]>> slotItems = new java.util.HashMap<>();
    /** Which creator slot a body location (the game's or a mod's) belongs to, or null. */
    static String slotOf(String loc) {
        if (loc.startsWith("jacket") || loc.contains("sweater") || loc.startsWith("torsoextra") || loc.contains("boilersuit") || loc.contains("dress") || loc.contains("fullsuit")) return "Jacket";
        if (loc.startsWith("hat") || loc.equals("fullhat") || loc.startsWith("mask") || loc.contains("helmet")) return "Hat";
        if (loc.equals("eyes") || loc.endsWith("eye") || loc.contains("glasses")) return "Glasses";
        if (loc.equals("tshirt") || loc.contains("shirt") || loc.equals("tanktop")) return "Top";
        if (loc.startsWith("pants") || loc.contains("skirt") || loc.contains("shorts") || loc.equals("shortpants") || loc.equals("legs1")) return "Pants";
        if (loc.startsWith("shoes")) return "Shoes";
        if (loc.equals("hands") || loc.contains("gloves")) return "Gloves";
        if (loc.equals("back")) return "Bag";
        return null;
    }
    /** What can go in a slot: {id, name}, everything wearable there (mods' clothes too), sorted by name. */
    List<String[]> slotItems(String[] slot) {
        return slotItems.computeIfAbsent(slot[0], k -> {
            List<String[]> l = new ArrayList<>();
            if (TestArea.inv == null) return l;
            for (Inventory.Item it : TestArea.inv.items.values()) {
                if (!it.wearable()) continue;
                String loc = it.location.toLowerCase(java.util.Locale.ROOT);
                if (loc.contains(":")) loc = loc.substring(loc.indexOf(':') + 1);
                if (slot[0].equals(slotOf(loc))) l.add(new String[]{it.id, it.name});
            }
            l.sort(java.util.Comparator.comparing(a -> a[1]));
            return l;
        });
    }
    String action;       // what the player chose, for the game loop to pick up
    String message = "", toast = "";
    float toastTime;
    private final StringBuilder typed = new StringBuilder();
    private double mx, my;
    private boolean click;

    GameMenu(Path media, Path saves) throws Exception {
        this.saves = saves;
        Files.createDirectories(saves);
        readLocations(media);
        readProfessions(media);
        readTraits(media);
        readPresets(media);
        refreshSaves();
        for (int i = 0; i < locations.size(); i++) if (locations.get(i).name.startsWith("Riverside")) location = i;
        for (int i = 0; i < professions.size(); i++) if (professions.get(i).id.equals("unemployed")) profession = i;
        System.out.printf("menu data: %d locations, %d professions, %d presets, %d saves%n", locations.size(), professions.size(), presets.size(), saveList.size());
    }

    // ---------------------------------------------------------------- what the game files offer
    private void readLocations(Path media) throws Exception {
        List<Path> dirs = new ArrayList<>();
        try (var st = Files.list(media.resolve("maps"))) { st.filter(Files::isDirectory).forEach(dirs::add); }
        Pattern sp = Pattern.compile("posX\\s*=\\s*(\\d+)\\s*,\\s*posY\\s*=\\s*(\\d+)");
        for (Path d : dirs) {
            Path f = d.resolve("spawnpoints.lua");
            if (!Files.isRegularFile(f)) continue;
            List<int[]> spawns = new ArrayList<>();
            Matcher m = sp.matcher(Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1));
            while (m.find()) spawns.add(new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))});
            if (spawns.isEmpty()) continue;
            String name = d.getFileName().toString(), desc = "";
            Path tr = media.resolve("lua/shared/Translate/EN").resolve(name + ".json");
            if (Files.isRegularFile(tr)) {
                String j = Files.readString(tr, java.nio.charset.StandardCharsets.UTF_8);
                Matcher dm = Pattern.compile("\"description\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(j);
                if (dm.find()) desc = dm.group(1).replaceAll("<[^>]*>", " ").replace("\\n", " ").replace("\\\"", "\"").replaceAll("\\s+", " ").trim();
            }
            locations.add(new Location(name, desc, spawns));
        }
        locations.sort(Comparator.comparingInt((Location l) -> -l.spawns.size()).thenComparing(Location::name));
    }

    private void readProfessions(Path media) throws Exception {
        String ui = Files.readString(Mods.over(media, "lua/shared/Translate/EN/UI.json"), java.nio.charset.StandardCharsets.UTF_8);
        String txt = Files.readString(Mods.over(media, "scripts/generated/characters/character_professions.txt"), java.nio.charset.StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("character_profession_definition\\s+\\S+\\s*\\{(.*?)\\}", Pattern.DOTALL).matcher(txt);
        while (m.find()) {
            Matcher c = Pattern.compile("Cost\\s*=\\s*(-?\\d+)").matcher(m.group(1)), n = Pattern.compile("UIName\\s*=\\s*(\\w+)").matcher(m.group(1));
            if (!n.find()) continue;
            int cost = c.find() ? Integer.parseInt(c.group(1)) : 0;
            Matcher t = Pattern.compile("\"" + n.group(1) + "\"\\s*:\\s*\"([^\"]*)\"").matcher(ui);
            Matcher b = Pattern.compile("XPBoosts\\s*=\\s*([^,\\r\\n]*)").matcher(m.group(1)), g = Pattern.compile("GrantedTraits\\s*=\\s*([^,\\r\\n]*)").matcher(m.group(1)), r = Pattern.compile("GrantedRecipes\\s*=\\s*([^,\\r\\n]*)").matcher(m.group(1)), idm = Pattern.compile("CharacterProfession\\s*=\\s*([^,\\r\\n]*)").matcher(m.group(1));
            professions.add(new Profession(t.find() ? t.group(1) : n.group(1).replace("UI_prof_", ""), cost, idm.find() ? idm.group(1).trim().replace("base:", "") : "", b.find() ? b.group(1).trim() : "", g.find() ? g.group(1).trim().replace("base:", "") : "", r.find() ? r.group(1).trim() : ""));
        }
        professions.sort(Comparator.comparing(Profession::name));
    }

    private void readTraits(Path media) throws Exception {
        String ui = Files.readString(Mods.over(media, "lua/shared/Translate/EN/UI.json"), java.nio.charset.StandardCharsets.UTF_8);
        String txt = Files.readString(Mods.over(media, "scripts/generated/characters/character_traits.txt"), java.nio.charset.StandardCharsets.UTF_8);
        Matcher m = Pattern.compile("character_trait_definition\\s+(\\S+)\\s*\\{(.*?)\\}", Pattern.DOTALL).matcher(txt);
        while (m.find()) {
            String b = m.group(2);
            if (prop(b, "IsProfessionTrait").equals("true")) continue;
            String nm = prop(b, "UIName"), ds = prop(b, "UIDescription");
            Set<String> ex = new HashSet<>();
            for (String e : prop(b, "MutuallyExclusiveTraits").split(";")) if (!e.isBlank()) ex.add(e.trim().replace("base:", ""));
            int cost = 0;
            try { cost = Integer.parseInt(prop(b, "Cost")); } catch (NumberFormatException noCost) { continue; }
            traits.add(new Trait(m.group(1).replace("base:", ""), uiText(ui, nm, nm.replace("UI_trait_", "")), uiText(ui, ds, ""), cost, prop(b, "XPBoosts"), ex));
        }
        traits.sort(Comparator.comparingInt((Trait t) -> t.cost < 0 ? 1 : 0).thenComparing(Trait::name));
    }
    private static String prop(String body, String key) {
        Matcher m = Pattern.compile(key + "\\s*=\\s*([^,\\r\\n]*)").matcher(body);
        return m.find() ? m.group(1).trim() : "";
    }
    private static String uiText(String ui, String key, String fallback) {
        Matcher t = Pattern.compile("\"" + Pattern.quote(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(ui);
        return t.find() ? t.group(1).replace("<br>", " ").replace("\\n", " ").replaceAll("<[^>]*>", " ").trim() : fallback;
    }
    int points() {
        int n = professions.isEmpty() ? 0 : professions.get(profession).cost();
        for (Trait t : traits) if (picked.contains(t.id())) n -= t.cost();
        return n;
    }

    private static final int[] DAY_MINUTES = {15, 30, 60, 90, 120, 180, 240, 300, 360, 420, 480, 540, 600, 660, 720, 780, 840, 900, 960, 1020, 1080, 1140, 1200, 1260, 1320, 1380, 1440};

    private void readPresets(Path media) throws Exception {
        for (String[] p : new String[][]{{"Apocalypse", "Apocalypse"}, {"Outbreak", "Outbreak"}, {"Rising", "Rising"}, {"Extinction", "Extinction"}, {"SixMonthsLater", "Six Months Later"}}) {
            Path f = media.resolve("lua/shared/Sandbox").resolve(p[0] + ".lua");
            if (!Files.isRegularFile(f)) continue;
            String s = Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1);
            presetData.put(p[1], new int[]{intOf(s, "StartMonth", 7) - 1, intOf(s, "WaterShutModifier", 14), intOf(s, "ElecShutModifier", 14)});
            presets.add(new Preset(p[1], intOf(s, "Zombies", 4), DAY_MINUTES[Math.max(1, Math.min(DAY_MINUTES.length, intOf(s, "DayLength", 4))) - 1]));
        }
        presets.add(new Preset("Peaceful (no zombies)", 6, 120));
    }

    private final Map<String, int[]> presetData = new HashMap<>();
    /** The chosen preset's numbers, ready for changing. */
    void fromPreset() {
        Preset p = presets.get(preset);
        sbZombies = p.zombies; sbDay = p.dayMinutes;
        int[] d = presetData.getOrDefault(p.name, new int[]{6, 14, 14});
        sbMonth = Math.max(0, Math.min(11, d[0])); sbWater = Math.max(0, Math.min(60, d[1])); sbPower = Math.max(0, Math.min(60, d[2]));
    }

    private static int intOf(String s, String key, int fallback) {
        Matcher m = Pattern.compile("\\b" + key + "\\s*=\\s*(\\d+)").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : fallback;
    }

    /** How many zombies are around you for the game's Zombies setting (1 Insane .. 5 Low, 6 None). */
    static int zombieCount(int setting) {
        return new int[]{60, 48, 36, 24, 12, 0}[Math.max(1, Math.min(6, setting)) - 1];
    }
    static String zombieWord(int setting) {
        return new String[]{"Insane", "Very high", "High", "Normal", "Low", "None"}[Math.max(1, Math.min(6, setting)) - 1];
    }

    void refreshSaves() {
        List<SaveInfo> out = new ArrayList<>();
        try (var st = Files.list(saves)) {
            for (Path f : (Iterable<Path>) st::iterator) {
                if (!f.toString().endsWith(".properties")) continue;
                Properties p = new Properties();
                try (var in = Files.newInputStream(f)) { p.load(in); } catch (Exception e) { continue; }
                out.add(new SaveInfo(f, p.getProperty("character", "Survivor") + ", " + p.getProperty("location", "?"),
                        "Day " + p.getProperty("day", "1") + "  |  " + p.getProperty("profession", "") + "  |  " + p.getProperty("kills", "0") + " kills", Files.getLastModifiedTime(f).toMillis()));
            }
        } catch (Exception e) {
            System.out.println("saves not read: " + e);
        }
        out.sort(Comparator.comparingLong((SaveInfo s) -> -s.time));
        saveList = out;
    }

    // ---------------------------------------------------------------- input
    boolean isOpen() { return screen != null; }
    boolean inWorldNow() { return TestArea.inWorld; }
    boolean joinOpen, joinFocus;
    String joinAddress = cairn.host.CairnSettings.get("ui.lastJoin", "");
    void type(int codepoint) {
        if (screen == Screen.SPAWN && codepoint >= 32 && spawnQuery.length() < 40) { spawnQuery += new String(Character.toChars(codepoint)); spawnPage = 0; return; }
        if (joinFocus && joinAddress.length() < 40 && codepoint >= 32) { joinAddress += new String(Character.toChars(codepoint)); cairn.host.CairnSettings.set("ui.lastJoin", joinAddress); return; }
        if (nameFocus && name.length() < 24 && codepoint >= 32) name += new String(Character.toChars(codepoint)); }
    /** A text box here has the keyboard (a name, an address to join). */
    boolean typing() { return nameFocus || joinFocus || waitingFor != null || screen == Screen.SPAWN; }
    void backspace() { if (screen == Screen.SPAWN) { if (!spawnQuery.isEmpty()) spawnQuery = spawnQuery.substring(0, spawnQuery.length() - 1); spawnPage = 0; return; } if (joinFocus && !joinAddress.isEmpty()) { joinAddress = joinAddress.substring(0, joinAddress.length() - 1); cairn.host.CairnSettings.set("ui.lastJoin", joinAddress); return; } if (nameFocus && !name.isEmpty()) name = name.substring(0, name.length() - 1); }
    void back() {
        screen = switch (screen) {
            case LOAD, LOCATION -> Screen.TITLE;
            case PRESET -> Screen.LOCATION;
            case SANDBOX -> Screen.PRESET;
            case CHARACTER -> Screen.SANDBOX;
            case TRAITS -> Screen.CHARACTER;
            case CONTROLS -> controlsFrom;
            case MODOPTIONS -> modOptFrom;
            case PAUSE -> null;
            case SPAWN -> inWorldNow() ? Screen.PAUSE : null;
            default -> screen;
        };
        nameFocus = false;
        if (screen == null) action = "resume";
    }
    String takeAction() { String a = action; action = null; return a; }
    /** The game's own menus chose a character and place (see FrontEnd.start): start as Cairn's Start button does. */
    void startFromGameMenu() { if (name.isBlank()) name = "Survivor"; screen = null; action = "start"; }
    void toast(String t) { toast = t; toastTime = 3f; }

    // ---------------------------------------------------------------- text
    private final Map<String, int[]> textCache = new HashMap<>();
    private final BufferedImage measure = new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB);

    private Font font(int size, boolean bold) { return new Font("Segoe UI", bold ? Font.BOLD : Font.PLAIN, size); }

    private int[] textTex(String s, int size, boolean bold) {
        String key = (bold ? "b" : "p") + size + ":" + s;
        int[] t = textCache.get(key);
        if (t != null) return t;
        Graphics2D m = measure.createGraphics();
        m.setFont(font(size, bold));
        FontMetrics fm = m.getFontMetrics();
        int w = Math.max(1, fm.stringWidth(s)) + 2, h = fm.getHeight();
        int asc = fm.getAscent();
        m.dispose();
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(font(size, bold));
        g.setColor(Color.WHITE);
        g.drawString(s, 1, asc);
        g.dispose();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        for (int c : px) buf.put((byte) 255).put((byte) 255).put((byte) 255).put((byte) (c >>> 24));
        buf.flip();
        int id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        t = new int[]{id, w, h};
        if (textCache.size() > 900) { for (int[] o : textCache.values()) glDeleteTextures(o[0]); textCache.clear(); }
        textCache.put(key, t);
        return t;
    }

    float textAlpha = 1f;
    void text(String s, float x, float y, int size, boolean bold, float r, float g, float b) {
        if (s == null || s.isEmpty()) return;
        int[] t = textTex(s, size, bold);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glEnable(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, t[0]);
        glColor4f(r, g, b, textAlpha);
        glBegin(GL_QUADS);
        glTexCoord2f(0, 0); glVertex2f(x, y);
        glTexCoord2f(1, 0); glVertex2f(x + t[1], y);
        glTexCoord2f(1, 1); glVertex2f(x + t[1], y + t[2]);
        glTexCoord2f(0, 1); glVertex2f(x, y + t[2]);
        glEnd();
        glBindTexture(GL_TEXTURE_2D, 0);
        glDisable(GL_TEXTURE_2D);
    }

    int textWidth(String s, int size, boolean bold) { return textTex(s, size, bold)[1]; }

    private float wrapped(String s, float x, float y, int maxW, int size, float r, float g, float b, int maxLines) {
        String[] words = s.split(" ");
        StringBuilder line = new StringBuilder();
        int lines = 0;
        for (String w : words) {
            String next = line.length() == 0 ? w : line + " " + w;
            if (measureWidth(next, size) > maxW && line.length() > 0) {
                if (++lines >= maxLines) { text(line + "...", x, y, size, false, r, g, b); return y + size * 1.45f; }
                text(line.toString(), x, y, size, false, r, g, b);
                y += size * 1.45f;
                line = new StringBuilder(w);
            } else line = new StringBuilder(next);
        }
        text(line.toString(), x, y, size, false, r, g, b);
        return y + size * 1.45f;
    }

    private int measureWidth(String s, int size) {
        Graphics2D m = measure.createGraphics();
        m.setFont(font(size, false));
        int w = m.getFontMetrics().stringWidth(s);
        m.dispose();
        return w;
    }

    // ---------------------------------------------------------------- widgets
    private static final float[] COPPER = {0.94f, 0.60f, 0.37f};

    private boolean over(float x, float y, float w, float h) { return mx >= x && my >= y && mx < x + w && my < y + h; }

    private boolean button(String label, float x, float y, float w, float h, boolean primary, boolean selected, boolean enabled) {
        boolean hot = enabled && over(x, y, w, h);
        // a soft shadow under it, a hairline round it, a lighter top edge: one look for every button in the game
        TestArea.quad(x + 2, y + 3, x + w + 2, y + h + 3, 0f, 0f, 0f, 0.28f);
        if (primary) TestArea.quad(x, y, x + w, y + h, hot ? 0.86f : 0.74f, hot ? 0.53f : 0.44f, hot ? 0.31f : 0.25f, 1f);
        else if (selected) TestArea.quad(x, y, x + w, y + h, 0.33f, 0.23f, 0.16f, 0.96f);
        else TestArea.quad(x, y, x + w, y + h, hot ? 0.19f : 0.105f, hot ? 0.19f : 0.105f, hot ? 0.21f : 0.125f, 0.9f);
        TestArea.quad(x, y, x + w, y + 1, 1f, 1f, 1f, primary ? 0.28f : 0.09f);
        float ba = hot ? 0.9f : selected ? 0.55f : 0.16f;
        float br = hot || selected ? COPPER[0] : 1f, bg = hot || selected ? COPPER[1] : 1f, bb = hot || selected ? COPPER[2] : 1f;
        if (!primary) {
            TestArea.quad(x, y + h - 1, x + w, y + h, br, bg, bb, ba);
            TestArea.quad(x, y, x + 1, y + h, br, bg, bb, ba * 0.6f);
            TestArea.quad(x + w - 1, y, x + w, y + h, br, bg, bb, ba * 0.6f);
        }
        if (selected) TestArea.quad(x, y, x + 4, y + h, COPPER[0], COPPER[1], COPPER[2], 1f);
        float c = enabled ? 1f : 0.42f;
        text(label, x + 16 + (hot && !primary ? 3 : 0), y + (h - 24 * 1.33f) / 2f + 3, 22, primary || selected, 0.96f * c, 0.94f * c, 0.9f * c);
        return hot && click;
    }

    private void heading(String s, String sub) {
        // the same header on every screen: a copper bar, the title, what it's for, a rule under it
        TestArea.quad(0, 0, TestArea.W, 150, 0f, 0f, 0f, 0.35f);
        TestArea.quad(48, 58, 54, 138, COPPER[0], COPPER[1], COPPER[2], 1f);
        text(s, 70, 50, 44, true, 0.97f, 0.95f, 0.91f);
        if (sub != null) text(sub, 72, 112, 20, false, 0.76f, 0.74f, 0.7f);
        TestArea.quad(48, 149, TestArea.W - 48, 150, 1f, 1f, 1f, 0.12f);
    }

    private void dim(float a) { TestArea.quad(0, 0, TestArea.W, TestArea.H, 0.03f, 0.03f, 0.04f, a); }

    // ---------------------------------------------------------------- the screens
    void frame(double mouseX, double mouseY, boolean clicked, float dt) {
        mx = mouseX; my = mouseY; click = clicked;
        if (screen != null) switch (screen) {
            case TITLE -> title();
            case LOAD -> load();
            case LOCATION -> locationScreen();
            case PRESET -> presetScreen();
            case SANDBOX -> sandboxScreen();
            case CHARACTER -> characterScreen();
            case TRAITS -> traitsScreen();
            case CONTROLS -> controlsScreen();
            case MODS -> modsScreen();
            case MODOPTIONS -> modOptionsScreen();
            case SPAWN -> spawnScreen();
            case PAUSE -> pause();
            case DEAD -> dead();
            case LOADING -> loading();
        }
        toastFrame(dt);
    }

    /** The current message, if any: drawn over play as well as over the menus. */
    void toastFrame(float dt) {
        if (toastTime <= 0f) return;
        toastTime -= dt;
        // slides down and fades in, fades out at the end; a copper edge so it reads as the game talking to you
        float in = Math.min(1f, (3f - toastTime) / 0.18f), out = Math.min(1f, toastTime / 0.4f), a = Math.max(0f, Math.min(in, out));
        float w = textWidth(toast, 20, false) + 44, x0 = (TestArea.W - w) / 2, y0 = 108 - (1f - Math.min(1f, in)) * 14f;
        TestArea.quad(x0 + 2, y0 + 3, x0 + w + 2, y0 + 47, 0f, 0f, 0f, 0.3f * a);
        TestArea.quad(x0, y0, x0 + w, y0 + 44, 0.05f, 0.05f, 0.06f, 0.88f * a);
        TestArea.quad(x0, y0, x0 + 4, y0 + 44, COPPER[0], COPPER[1], COPPER[2], a);
        TestArea.quad(x0, y0 + 43, x0 + w, y0 + 44, 1f, 1f, 1f, 0.1f * a);
        if (a > 0.35f) text(toast, x0 + 22, y0 + 8, 20, false, 0.96f, 0.94f, 0.9f);
    }

    /** Which group of the title list is folded open: "solo", "options" or nothing. */
    private String openGroup = "solo";
    /** Where the Mods line was last drawn, for the tests that click it. */
    static float modsHitX, modsHitY;

    /** One line of the title list: plain words, no box; it lights up and steps forward under the pointer. */
    private boolean item(String label, float x, float y, int size, boolean enabled, boolean lit) {
        int w = textWidth(label, size, true);
        boolean hot = enabled && over(x - 16, y - 2, Math.max(w, 260) + 40, size * 1.5f);
        float c = enabled ? 1f : 0.42f;
        // under the pointer: a band that fades to the right, a copper edge, the words step forward
        if (hot) for (int i = 0; i < 24; i++) TestArea.quad(x - 22 + i * 20, y + 1, x - 2 + i * 20, y + size * 1.42f, COPPER[0], COPPER[1], COPPER[2], 0.16f * (1f - i / 24f));
        if (hot || lit) TestArea.quad(x - 22, y + 1, x - 18, y + size * 1.42f, COPPER[0], COPPER[1], COPPER[2], hot ? 1f : 0.7f);
        text(label, x + (hot ? 8 : 0), y, size, true, hot ? COPPER[0] : 0.96f * c, hot ? COPPER[1] : 0.94f * c, hot ? COPPER[2] : 0.9f * c);
        return hot && click;
    }

    /** The title screen, laid out the way the game's own is: the name top left, a plain list of words bottom left, the world behind. */
    boolean aboutOpen;
    boolean realSetupOpen;
    private volatile boolean realReady, realBusy;
    private volatile String realMessage = "";
    private List<java.nio.file.Path> realFound = new ArrayList<>();

    /** Choosing the Project Zomboid folder the first time PLAY THE REAL GAME is pressed; Cairn then sets up its offline build. */
    private void realSetupCard() {
        float w = 900, h = 520, x = (TestArea.W - w) / 2f + 150, y = (TestArea.H - h) / 2f;
        TestArea.quad(0, 0, TestArea.W, TestArea.H, 0f, 0f, 0f, 0.45f);
        TestArea.quad(x - 3, y - 3, x + w + 3, y + h + 3, COPPER[0], COPPER[1], COPPER[2], 0.9f);
        TestArea.quad(x, y, x + w, y + h, 0.06f, 0.06f, 0.07f, 0.98f);
        text("Play the real game", x + 36, y + 26, 36, true, 0.96f, 0.94f, 0.9f);
        text("Pick your Project Zomboid folder. Cairn runs the game from it with Steam switched off, inside", x + 36, y + 86, 18, false, 0.84f, 0.82f, 0.78f);
        text("this window. Nothing is copied and your install isn't changed. This mode keeps its own saves,", x + 36, y + 112, 18, false, 0.84f, 0.82f, 0.78f);
        text("apart from your normal ones.", x + 36, y + 138, 18, false, 0.84f, 0.82f, 0.78f);
        float by = y + 186;
        if (realBusy) {
            text(RealGame.installing ? RealGame.installStatus : "Waiting for the folder picker...", x + 36, by, 20, false, COPPER[0], COPPER[1], COPPER[2]);
            return;
        }
        if (realFound.isEmpty()) { text("No Project Zomboid install was found by itself: use Browse.", x + 36, by, 19, false, 0.84f, 0.82f, 0.78f); by += 44; }
        for (int i = 0; i < Math.min(4, realFound.size()); i++) {
            java.nio.file.Path c = realFound.get(i);
            String label = c.toString();
            if (label.length() > 70) label = "..." + label.substring(label.length() - 67);
            if (button(label, x + 36, by, w - 72, 48, i == 0, false, true)) startInstall(c);
            by += 58;
        }
        if (button("Browse...", x + 36, y + h - 82, 220, 52, realFound.isEmpty(), false, true)) {
            realBusy = true;
            Thread t = new Thread(() -> {
                java.nio.file.Path got = RealGame.browse();
                realBusy = false;
                if (got != null) startInstall(got);
            }, "folder picker");
            t.setDaemon(true); t.start();
        }
        if (button("Cancel", x + w - 236, y + h - 82, 200, 52, false, false, true)) realSetupOpen = false;
        if (!realMessage.isEmpty()) text(realMessage, x + 36, y + h - 120, 17, false, 0.95f, 0.45f, 0.35f);
    }

    private void startInstall(java.nio.file.Path from) {
        realBusy = true; realMessage = "";
        Thread t = new Thread(() -> {
            String why = RealGame.install(from);
            realBusy = false;
            if (why == null) { realSetupOpen = false; realReady = true; }
            else realMessage = why;
        }, "offline build");
        t.setDaemon(true); t.start();
    }
    private boolean realCheckFired;
    private boolean aboutSeenChecked;
    /** The card that says what this is: shown the first time, and from ABOUT THIS ENGINE. */
    private void aboutCard() {
        float w = 860, h = 560, x = (TestArea.W - w) / 2f + 150, y = (TestArea.H - h) / 2f;
        TestArea.quad(0, 0, TestArea.W, TestArea.H, 0f, 0f, 0f, 0.45f);
        TestArea.quad(x - 3, y - 3, x + w + 3, y + h + 3, COPPER[0], COPPER[1], COPPER[2], 0.9f);
        TestArea.quad(x, y, x + w, y + h, 0.06f, 0.06f, 0.07f, 0.98f);
        text("What is this?", x + 36, y + 26, 38, true, 0.96f, 0.94f, 0.9f);
        String[][] lines = {
            {"h", "A new engine for Project Zomboid"},
            {"p", "Cairn360 is a from-scratch engine that plays Project Zomboid in full 3D,"},
            {"p", "the way OpenMW plays Morrowind. It reads the maps, tiles, items, sounds and"},
            {"p", "models from your own installed copy of the game while it runs."},
            {"h", "The goal"},
            {"p", "The whole game, rebuilt as original code: first person, third person and the"},
            {"p", "classic isometric view, with every mechanic working. It is not finished:"},
            {"p", "multiplayer, some menus and parts of the simulation are still to come."},
            {"h", "Good to know"},
            {"p", "Unofficial fan project, not made or endorsed by The Indie Stone. You need"},
            {"p", "your own copy of Project Zomboid. No game files are included or shared."},
        };
        float ty = y + 88;
        for (String[] l : lines) {
            if (l[0].equals("h")) { ty += 12; text(l[1], x + 36, ty, 22, true, COPPER[0], COPPER[1], COPPER[2]); ty += 34; }
            else { text(l[1], x + 36, ty, 19, false, 0.84f, 0.82f, 0.78f); ty += 28; }
        }
        if (button("Got it", x + w - 236, y + h - 78, 200, 52, true, false, true)) { aboutOpen = false; cairn.host.CairnSettings.set("ui.aboutSeen", "true"); }
    }

    private void title() {
        // ---- the new main menu: the live world behind, a soft shade on the left, the name, a clean list, a status card
        float W = TestArea.W, H = TestArea.H;
        for (int i = 0; i < 110; i++) { float k = 1f - i / 110f; TestArea.quad(i * 8, 0, (i + 1) * 8, H, 0.015f, 0.018f, 0.025f, 0.9f * k * k); }
        for (int i = 0; i < 40; i++) { float k = i / 40f; TestArea.quad(0, H - 200 + i * 5, W, H - 195 + i * 5, 0f, 0f, 0f, 0.55f * k * k); }
        // the engine's badge, then the name
        TestArea.quad(70, 44, 70 + 178, 72, COPPER[0], COPPER[1], COPPER[2], 0.95f);
        text("CAIRN360 ENGINE", 80, 47, 16, true, 0.08f, 0.06f, 0.05f);
        text(TestArea.og ? "OG MODE" : "3D", 258, 47, 16, true, 0.8f, 0.78f, 0.74f);
        text("PROJECT", 68, 78, 64, true, 0.97f, 0.95f, 0.91f);
        text("ZOMBOID", 68, 138, 64, true, COPPER[0], COPPER[1], COPPER[2]);
        TestArea.quad(70, 214, 70 + 64, 218, COPPER[0], COPPER[1], COPPER[2], 1f);
        TestArea.quad(70 + 70, 215, 70 + 400, 216, 1f, 1f, 1f, 0.18f);
        text(TestArea.og ? "The game's own look, on your files" : "Running on your Project Zomboid files  -  unofficial", 72, 226, 17, false, 0.72f, 0.7f, 0.66f);
        // the status card, bottom right: what's ready to play
        {
            float cw = 380, ch = 148, cx = W - cw - 48, cy = H - ch - 64;
            TestArea.quad(cx + 3, cy + 4, cx + cw + 3, cy + ch + 4, 0f, 0f, 0f, 0.3f);
            TestArea.quad(cx, cy, cx + cw, cy + ch, 0.04f, 0.045f, 0.055f, 0.84f);
            TestArea.quad(cx, cy, cx + cw, cy + 3, COPPER[0], COPPER[1], COPPER[2], 0.95f);
            text("READY TO PLAY", cx + 18, cy + 14, 15, true, COPPER[0], COPPER[1], COPPER[2]);
            int on = Mods.on().size(), sb = 0;
            for (ModOptions.Page pg : SandboxOpts.mods) sb += pg.options.size();
            String save = saveList.isEmpty() ? "No save yet: start a new game" : "Last save: " + saveList.get(0).title();
            if (save.length() > 40) save = save.substring(0, 39) + "...";
            text(save, cx + 18, cy + 40, 18, false, 0.95f, 0.93f, 0.9f);
            text(on == 0 ? "No mods on" : on + (on == 1 ? " mod on" : " mods on") + (sb > 0 ? ",  " + sb + " sandbox options" : ""), cx + 18, cy + 68, 18, false, 0.82f, 0.8f, 0.76f);
            text(Net.hosting ? "Hosting a game" : Net.joined ? "Joined a game" : "Solo  -  offline", cx + 18, cy + 96, 18, false, 0.82f, 0.8f, 0.76f);
            float dot = 0.6f + 0.4f * (float) Math.sin(System.nanoTime() / 4e8);
            TestArea.quad(cx + cw - 30, cy + 18, cx + cw - 20, cy + 28, 0.35f, 0.85f * dot, 0.45f, 1f);
        }
        // the foot: what the keys do
        TestArea.quad(0, H - 40, W, H, 0f, 0f, 0f, 0.6f);
        TestArea.quad(0, H - 40, W, H - 39, 1f, 1f, 1f, 0.1f);
        text("F11 fullscreen     Esc back     drop a mod folder or .zip on the window to add it", 70, H - 31, 15, false, 0.6f, 0.58f, 0.55f);

        boolean hasSave = !saveList.isEmpty();
        int modsOn = Mods.on().size();
        // {words, id, sub line?, can be chosen?}
        List<Object[]> rows = new ArrayList<>();
        rows.add(new Object[]{"SOLO", "solo", false, true});
        if (openGroup.equals("solo")) {
            rows.add(new Object[]{"CONTINUE", "continue", true, hasSave});
            rows.add(new Object[]{"LOAD", "load", true, hasSave});
            rows.add(new Object[]{"NEW GAME", "new", true, true});
        }
        rows.add(new Object[]{Net.hosting ? "HOSTING: " + Net.addresses() : "HOST A GAME", "host", false, !Net.joined});
        rows.add(new Object[]{Net.joined ? "JOINED  (leave)" : "JOIN A GAME", "join", false, !Net.hosting});
        if (joinOpen) {
            rows.add(new Object[]{"ADDRESS:  " + joinAddress + (((int) (System.nanoTime() / 400_000_000L) % 2 == 0) ? "_" : ""), "joinbox", true, false});
            rows.add(new Object[]{"CONNECT", "connect", true, joinAddress.length() > 2});
        }
        rows.add(new Object[]{RealGame.installed() ? "PLAY THE REAL GAME (OFFLINE)" : "PLAY THE REAL GAME (SET UP)", "realgame", false, true});
        rows.add(new Object[]{"MODS" + (modsOn > 0 ? "   (" + modsOn + " on)" : ""), "mods", false, true});
        rows.add(new Object[]{"OPTIONS", "options", false, true});
        if (openGroup.equals("options")) {
            rows.add(new Object[]{"ALL SETTINGS", "settings", true, true});
            rows.add(new Object[]{"CONTROLS", "controls", true, true});
            rows.add(new Object[]{"MOD OPTIONS", "modoptions", true, true});
            rows.add(new Object[]{"WORLD OPTIONS", "worldoptions", true, true});
            rows.add(new Object[]{"SANDBOX OPTIONS", "sandboxoptions", true, true});
            rows.add(new Object[]{"FULLSCREEN: " + (fullscreenShown ? "ON" : "OFF") + "   (F11)", "full", true, true});
        }
        rows.add(new Object[]{"ABOUT THIS ENGINE", "about", false, true});
        rows.add(new Object[]{"QUIT", "quit", false, true});
        float total = 0;
        for (Object[] r : rows) total += (Boolean) r[2] ? 36 : 50;
        float y = Math.max(262, TestArea.H - 62 - total);
        String hit = null;
        for (Object[] r : rows) {
            boolean sub = (Boolean) r[2];
            String id = (String) r[1];
            if (id.equals("mods")) { modsHitX = 110; modsHitY = y + 20; }
            if (item((String) r[0], sub ? 112 : 70, y, sub ? 22 : 32, (Boolean) r[3], !sub && id.equals(openGroup))) hit = id;
            y += sub ? 36 : 50;
        }
        if (hit != null) switch (hit) {
            case "solo", "options" -> openGroup = openGroup.equals(hit) ? "" : hit;
            case "continue" -> action = "load:" + saveList.get(0).file;
            case "load" -> screen = Screen.LOAD;
            case "new" -> screen = Screen.LOCATION;
            case "mods" -> { modScroll = 0; Mods.status = ""; screen = Screen.MODS; }
            case "controls" -> openControls();
            case "modoptions" -> openModOptions();
            case "worldoptions" -> openOptionsOf(1);
            case "sandboxoptions" -> openOptionsOf(2);
            case "host" -> { if (Net.hosting) { Net.stop(); } else { Net.host(); screen = Screen.LOCATION; } }
            case "join" -> { if (Net.joined) Net.stop(); else { joinOpen = !joinOpen; nameFocus = false; joinFocus = joinOpen; } }
            case "connect" -> { String r = Net.join(joinAddress); joinOpen = !Net.joined; joinFocus = joinOpen; if (Net.joined) screen = Screen.LOCATION; else Mods.status = r; }
            case "settings" -> { TestArea.cairnMenu.open = true; }
            case "about" -> aboutOpen = true;
            case "full" -> TestArea.fullscreenWanted = true;
            case "look" -> action = "look";
            case "vanilla" -> action = "vanilla";
            case "realgame" -> {
                if (RealGame.installed()) action = "realgame";
                else { realSetupOpen = true; realFound = RealGame.candidates(); realMessage = ""; }
            }
            case "quit" -> action = "quit";
            default -> { }
        }
        if (!aboutSeenChecked) { aboutSeenChecked = true; if (!cairn.host.CairnSettings.flag("ui.aboutSeen", false) && System.getProperty("cairn.auto") == null) aboutOpen = true; }
        if (aboutOpen) aboutCard();
        if (realSetupOpen) realSetupCard();
        if (realReady) { realReady = false; action = "realgame"; }
        if (System.getProperty("cairn.realgamecheck") != null && !realCheckFired) { realCheckFired = true; action = "realgame"; }
        String foot = "Cairn360 engine";
        text(foot, TestArea.W - textWidth(foot, 16, false) - 24, TestArea.H - 34, 16, false, 0.7f, 0.68f, 0.64f);
        if (hasSave) text("Last played: " + saveList.get(0).title, 24, TestArea.H - 34, 16, false, 0.7f, 0.68f, 0.64f);
    }

    // ---------------------------------------------------------------- mod options
    Screen modOptFrom = Screen.TITLE;
    private int modOptPage, modOptScroll;
    /** The keybind option waiting for a key press. */
    ModOptions.Option modOptKey;
    void openModOptions() { openOptionsOf(0); }
    /** Which list the options screen shows: 0 mod options, 1 world options (the game's sandbox), 2 mods' sandbox options. */
    int optionsOf;
    void openOptionsOf(int which) { optionsOf = which; modOptPage = 0; modOptFrom = screen; screen = Screen.MODOPTIONS; modOptKey = null; modOptScroll = 0; }

    private void modOptionsScreen() {
        dim(0.82f);
        List<ModOptions.Page> pages = optionsOf == 1 ? SandboxOpts.world : optionsOf == 2 ? SandboxOpts.mods : ModOptions.pages;
        if (optionsOf == 1) heading("World options", pages.isEmpty() ? "The game's sandbox settings weren't found." : "The game's sandbox settings, as mods read them (SandboxVars). Changes keep.");
        else if (optionsOf == 2) heading("Sandbox options", pages.isEmpty() ? "None of your enabled mods has sandbox options (media/sandbox-options.txt)." : "Each mod's sandbox settings (SandboxVars). Changes keep.");
        else heading("Mod options", modOptKey != null ? "Press the new key, or Esc to keep the old one"
                : pages.isEmpty() ? "None of your enabled mods has options. Mods add theirs here (a Zomboid mod's Options > Mods page)." : "Each mod's own settings. Changes keep.");
        float x0 = 70, top = 160, bottom = TestArea.H - 110;
        // the mods, down the left
        modOptPage = Math.max(0, Math.min(pages.size() - 1, modOptPage));
        float py = top;
        for (int i = 0; i < pages.size(); i++) {
            String n = pages.get(i).name;
            if (n.length() > 22) n = n.substring(0, 21) + "...";
            if (button(n, x0, py, 300, 50, false, i == modOptPage, true) && i != modOptPage) { modOptPage = i; modOptScroll = 0; modOptKey = null; }
            py += 58;
        }
        String tip = "";
        if (!pages.isEmpty()) {
            ModOptions.Page page = pages.get(modOptPage);
            float x = 400, right = Math.min(TestArea.W - 70, 1530), y = top;
            TestArea.quad(x - 14, top - 10, right + 14, bottom + 6, 0.08f, 0.08f, 0.1f, 0.85f);
            List<ModOptions.Option> opts = page.options;
            modOptScroll = Math.max(0, Math.min(Math.max(0, opts.size() - 1), modOptScroll));
            int i = modOptScroll;
            for (; i < opts.size(); i++) {
                ModOptions.Option o = opts.get(i);
                float h = optionHeight(o, right - x);
                if (y + h > bottom) break;
                if (over(x, y, right - x, h) && !o.tooltip.isEmpty()) tip = o.tooltip;
                drawOption(o, x, y, right - x);
                y += h;
            }
            boolean more = i < opts.size();
            if (modOptScroll > 0 && button("More up", x, bottom + 14, 150, 40, false, false, true)) modOptScroll = Math.max(0, modOptScroll - 5);
            if (more && button("More down", x + 160, bottom + 14, 170, 40, false, false, true)) modOptScroll += 5;
        }
        if (!tip.isEmpty()) text(tip.length() > 130 ? tip.substring(0, 127) + "..." : tip, 400, TestArea.H - 52, 18, false, 0.78f, 0.76f, 0.72f);
        if (!TestArea.inWorld && !pages.isEmpty()) text("Some options (like spawning things) only work once you're in a game: open this from the pause menu.", x0, TestArea.H - 140, 16, false, 0.6f, 0.58f, 0.55f);
        if (button("Back", x0, TestArea.H - 84, 180, 54, false, false, true)) { modOptKey = null; screen = modOptFrom; if (screen == null) action = "resume"; }
    }

    private float optionHeight(ModOptions.Option o, float w) {
        return switch (o.type) {
            case "title" -> 50;
            case "separator", "space" -> 22;
            case "description" -> 26 * Math.max(1, wrap(o.name, w, 18).size()) + 8;
            default -> 56;
        };
    }
    private List<String> wrap(String s, float w, int size) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (line.length() > 0 && textWidth(t, size, false) > w) { out.add(line.toString()); line = new StringBuilder(word); }
            else line = new StringBuilder(t);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private void drawOption(ModOptions.Option o, float x, float y, float w) {
        float c = o.enabled ? 1f : 0.45f;
        float ctl = x + w - 420;           // where the control starts
        switch (o.type) {
            case "title" -> text(o.name, x, y + 12, 26, true, COPPER[0], COPPER[1], COPPER[2]);
            case "description" -> { float ly = y + 2; for (String l : wrap(o.name, w, 18)) { text(l, x, ly, 18, false, 0.74f, 0.72f, 0.68f); ly += 26; } }
            case "separator" -> TestArea.quad(x, y + 10, x + w, y + 11, 0.4f, 0.38f, 0.35f, 0.8f);
            case "space" -> { }
            case "tickbox" -> {
                text(o.name, x, y + 14, 20, false, 0.95f * c, 0.93f * c, 0.9f * c);
                boolean on = Boolean.TRUE.equals(o.value);
                if (button(on ? "On" : "Off", ctl, y + 4, 110, 46, on, false, o.enabled)) o.set(!on);
            }
            case "slider" -> {
                text(o.name, x, y + 14, 20, false, 0.95f * c, 0.93f * c, 0.9f * c);
                double v = o.value instanceof Number n ? n.doubleValue() : o.min, step = o.step > 0 ? o.step : 1;
                if (button("-", ctl, y + 4, 50, 46, false, false, o.enabled && v > o.min)) o.set(Math.max(o.min, snap(v - step, o)));
                float bx = ctl + 60, bw = 240;
                TestArea.quad(bx, y + 22, bx + bw, y + 30, 0.25f, 0.24f, 0.23f, 1f);
                float f = (float) ((v - o.min) / Math.max(1e-9, o.max - o.min));
                TestArea.quad(bx, y + 22, bx + bw * f, y + 30, COPPER[0], COPPER[1], COPPER[2], 1f);
                if (o.enabled && click && over(bx, y + 8, bw, 36)) o.set(snap(o.min + (o.max - o.min) * Math.max(0, Math.min(1, (mx - bx) / bw)), o));
                if (button("+", bx + bw + 10, y + 4, 50, 46, false, false, o.enabled && v < o.max)) o.set(Math.min(o.max, snap(v + step, o)));
                String vs = v == Math.rint(v) ? String.valueOf((long) v) : String.format("%.2f", v);
                text(vs, ctl - textWidth(vs, 20, false) - 16, y + 14, 20, false, COPPER[0], COPPER[1], COPPER[2]);
            }
            case "combo" -> {
                text(o.name, x, y + 14, 20, false, 0.95f * c, 0.93f * c, 0.9f * c);
                int n = o.items.size(), cur = o.value instanceof Number d ? (int) Math.round(d.doubleValue()) : 1;
                cur = Math.max(1, Math.min(Math.max(1, n), cur));
                if (button("<", ctl, y + 4, 50, 46, false, false, o.enabled && n > 1)) o.set((double) (cur <= 1 ? n : cur - 1));
                String label = n == 0 ? "" : o.items.get(cur - 1);
                if (label.length() > 24) label = label.substring(0, 23) + "...";
                TestArea.quad(ctl + 58, y + 4, ctl + 358, y + 50, 0.13f, 0.13f, 0.15f, 1f);
                text(label, ctl + 208 - textWidth(label, 20, false) / 2f, y + 14, 20, false, 0.95f * c, 0.93f * c, 0.9f * c);
                if (button(">", ctl + 366, y + 4, 50, 46, false, false, o.enabled && n > 1)) o.set((double) (cur >= n ? 1 : cur + 1));
            }
            case "keybind" -> {
                text(o.name, x, y + 14, 20, false, 0.95f * c, 0.93f * c, 0.9f * c);
                String label = o == modOptKey ? "Press a key..." : ModOptions.keyLabel.apply(o.value);
                if (button(label, ctl, y + 4, 300, 46, o == modOptKey, false, o.enabled)) modOptKey = o;
            }
            case "button" -> {
                if (button(o.name, x, y + 4, Math.min(w, Math.max(320, textWidth(o.name, 20, false) + 60)), 46, true, false, o.enabled)) ModOptions.run(o.onClick);
            }
            default -> {   // text, color...: shown as they are
                text(o.name, x, y + 14, 20, false, 0.95f * c, 0.93f * c, 0.9f * c);
                String vs = String.valueOf(o.value);
                text(vs, ctl, y + 14, 20, false, 0.74f, 0.72f, 0.68f);
            }
        }
    }
    private static double snap(double v, ModOptions.Option o) {
        double step = o.step > 0 ? o.step : 1;
        return Math.max(o.min, Math.min(o.max, o.min + Math.round((v - o.min) / step) * step));
    }

    /** The spawn menu's rows: the game's items (and enabled mods') by name, or the vehicle kinds, filtered by the search. */
    private java.util.List<String[]> spawnRows() {
        java.util.List<String[]> rows = new java.util.ArrayList<>();
        String q = spawnQuery.trim().toLowerCase(java.util.Locale.ROOT);
        if (spawnVehicles) {
            for (String v : Cairn.vehicleKinds()) if (q.isEmpty() || v.toLowerCase(java.util.Locale.ROOT).contains(q)) rows.add(new String[]{v, v});
        } else {
            for (String id : Cairn.itemIds()) {
                String name = Cairn.itemName(id);
                if (q.isEmpty() || name.toLowerCase(java.util.Locale.ROOT).contains(q) || id.toLowerCase(java.util.Locale.ROOT).contains(q)) rows.add(new String[]{name, id});
            }
            rows.sort(java.util.Comparator.comparing(r -> r[0].toLowerCase(java.util.Locale.ROOT)));
        }
        return rows;
    }

    private void spawnScreen() {
        dim(0.8f);
        heading("Spawn", "Click an item to put it in your pockets, or a vehicle to spawn it in front of you. Type to search.");
        float x = 70, y = 160;
        if (button("Items", x, y, 200, 46, !spawnVehicles, spawnVehicles == false, true)) { spawnVehicles = false; spawnPage = 0; }
        if (button("Vehicles", x + 214, y, 200, 46, spawnVehicles, spawnVehicles, true)) { spawnVehicles = true; spawnPage = 0; }
        text("Search: " + spawnQuery + (((int) (System.nanoTime() / 400_000_000L) % 2 == 0) ? "_" : ""), x + 440, y + 12, 22, false, 0.95f, 0.93f, 0.9f);
        java.util.List<String[]> rows = spawnRows();
        int show = 11, pages = Math.max(1, (rows.size() + show - 1) / show);
        spawnPage = Math.max(0, Math.min(pages - 1, spawnPage));
        float ry = y + 66, rowH = 40;
        for (int i = spawnPage * show; i < Math.min(rows.size(), spawnPage * show + show); i++) {
            String[] r = rows.get(i);
            TestArea.quad(x, ry, 1530, ry + rowH - 4, 0.11f, 0.11f, 0.13f, 0.88f);
            text(r[0], x + 16, ry + 8, 20, false, 0.94f, 0.92f, 0.88f);
            if (!spawnVehicles) text(r[1], 1000, ry + 10, 16, false, 0.6f, 0.58f, 0.55f);
            if (click && mx >= x && mx <= 1530 && my >= ry && my < ry + rowH - 4) {
                if (spawnVehicles) {
                    if (!TestArea.inWorld) toast("Vehicles spawn once you're in the world.");
                    else { screen = null; action = "spawnvehicle:" + r[1]; }
                } else {
                    Cairn.give(r[1], 1);
                    toast("Got " + r[0] + ".");
                }
            }
            ry += rowH;
        }
        if (rows.isEmpty()) text("Nothing matches that.", x, ry + 10, 22, false, 0.7f, 0.68f, 0.64f);
        float by = TestArea.H - 84;
        if (button("Back", 70, by, 180, 54, false, false, true)) back();
        if (button("Prev", 270, by, 160, 54, false, false, spawnPage > 0)) spawnPage--;
        if (button("Next", 450, by, 160, 54, false, false, spawnPage < pages - 1)) spawnPage++;
        text((spawnPage + 1) + " / " + pages + "   (" + rows.size() + ")", 640, by + 14, 22, false, 0.8f, 0.78f, 0.74f);
    }

    private void modsScreen() {
        dim(0.8f);
        heading("Mods", Mods.all.isEmpty() ? "No mods yet. Make your own, add one, or drop a folder or .zip onto this window." : "Later on the list wins. Drop a mod folder or .zip onto this window to add it.");
        float x = 70, y = 160, rowH = 74, gap = 8;
        int show = 7, n = Mods.all.size();
        modScroll = Math.max(0, Math.min(Math.max(0, n - show), modScroll));
        Mods.Mod toToggle = null, moved = null; int by = 0;
        for (int i = modScroll; i < Math.min(n, modScroll + show); i++) {
            Mods.Mod m = Mods.all.get(i);
            TestArea.quad(x, y, 1530, y + rowH, 0.11f, 0.11f, 0.13f, 0.88f);
            if (m.on) TestArea.quad(x, y, x + 4, y + rowH, COPPER[0], COPPER[1], COPPER[2], 1f);
            if (button(m.on ? "On" : "Off", x + 14, y + 13, 90, 48, m.on, false, true)) toToggle = m;
            String head = m.name + (m.version.isEmpty() ? "" : "  v" + m.version) + (m.author.isEmpty() ? "" : "   by " + m.author);
            text(head, x + 122, y + 8, 22, false, 0.95f, 0.93f, 0.9f);
            String line = m.problem != null ? m.problem : (m.about.isEmpty() ? "" : m.about + "   ") + "Changes: " + m.changes();
            if (line.length() > 104) line = line.substring(0, 101) + "...";
            if (m.problem != null) text(line, x + 122, y + 40, 18, false, 0.95f, 0.45f, 0.35f);
            else text(line, x + 122, y + 40, 18, false, 0.72f, 0.7f, 0.66f);
            if (button("Up", 1340, y + 13, 80, 48, false, false, i > 0)) { moved = m; by = -1; }
            if (button("Down", 1430, y + 13, 90, 48, false, false, i < n - 1)) { moved = m; by = 1; }
            y += rowH + gap;
        }
        if (toToggle != null) Mods.toggle(toToggle);
        if (moved != null) Mods.move(moved, by);
        if (n > show) {
            if (button("More up", 70, 734, 150, 40, false, false, modScroll > 0)) modScroll--;
            if (button("More down", 230, 734, 170, 40, false, false, modScroll < n - show)) modScroll++;
        }
        if (!Mods.status.isEmpty()) text(Mods.status.length() > 120 ? Mods.status.substring(0, 117) + "..." : Mods.status, 72, 786, 20, false, COPPER[0], COPPER[1], COPPER[2]);
        float by2 = 822;
        if (button("Add a mod", 70, by2, 200, 56, false, false, true)) Mods.chooseWanted = true;
        if (button("Make a new mod", 280, by2, 260, 56, false, false, true)) Mods.status = Mods.newMod();
        if (button("Open mods folder", 550, by2, 270, 56, false, false, true)) Mods.openFolder(Mods.dir);
        if (button("Look again", 830, by2, 180, 56, false, false, true)) { Mods.scan(); Mods.status = Mods.all.size() + " mods found."; }
        if (Mods.changed) { if (button("Restart to use them", 1160, by2, 370, 56, true, false, true)) action = "modrestart"; }
        else if (button("Back", 1330, by2, 200, 56, false, false, true)) screen = Screen.TITLE;
        if (Mods.changed && button("Later", 1020, by2, 130, 56, false, false, true)) screen = Screen.TITLE;
    }

    private void load() {
        dim(0.72f);
        heading("Load Game", "Your Cairn saves");
        float y = 170;
        for (int i = 0; i < Math.min(9, saveList.size()); i++) {
            SaveInfo s = saveList.get(i);
            if (button(s.title, 70, y, 700, 58, false, false, true)) action = "load:" + s.file;
            text(s.detail, 790, y + 16, 18, false, 0.72f, 0.7f, 0.66f);
            y += 66;
        }
        if (button("Back", 70, TestArea.H - 84, 180, 54, false, false, true)) back();
    }

    private void locationScreen() {
        dim(0.72f);
        heading("Where will you start?", "Step 1 of 3: read from your game's map files");
        float y = 170;
        for (int i = 0; i < locations.size(); i++) {
            String n = locations.get(i).name;
            if (button(n, 70, y, 400, 50, false, i == location, true)) location = i;
            y += 56;
        }
        Location l = locations.get(location);
        text(l.name, 530, 170, 34, true, COPPER[0], COPPER[1], COPPER[2]);
        text(l.spawns.size() + (l.spawns.size() == 1 ? " starting point" : " starting points"), 532, 222, 20, false, 0.72f, 0.7f, 0.66f);
        wrapped(l.description, 532, 268, 900, 21, 0.9f, 0.88f, 0.84f, 16);
        if (button("Back", 70, TestArea.H - 84, 180, 54, false, false, true)) back();
        if (button("Next", TestArea.W - 280, TestArea.H - 84, 210, 54, true, false, true)) screen = Screen.PRESET;
    }

    private void presetScreen() {
        dim(0.72f);
        heading("What kind of world?", "Step 2 of 5: the game's sandbox presets");
        float y = 170;
        for (int i = 0; i < presets.size(); i++) {
            Preset p = presets.get(i);
            if (button(p.name, 70, y, 460, 58, false, i == preset, true)) preset = i;
            y += 66;
        }
        Preset p = presets.get(preset);
        text(p.name, 590, 170, 34, true, COPPER[0], COPPER[1], COPPER[2]);
        text("Zombies:  " + zombieWord(p.zombies) + "  (" + zombieCount(p.zombies) + " around you)", 592, 230, 22, false, 0.9f, 0.88f, 0.84f);
        text("Length of a day:  " + (p.dayMinutes >= 60 ? p.dayMinutes / 60f + " hours" : p.dayMinutes + " minutes"), 592, 268, 22, false, 0.9f, 0.88f, 0.84f);
        if (button("Back", 70, TestArea.H - 84, 180, 54, false, false, true)) back();
        if (button("Next", TestArea.W - 280, TestArea.H - 84, 210, 54, true, false, true)) { fromPreset(); screen = Screen.SANDBOX; }
    }

    private int stepper(String label, String value, float y) {
        text(label, 90, y + 10, 24, false, 0.9f, 0.88f, 0.84f);
        int out = button("<", 640, y, 56, 50, false, false, true) ? -1 : 0;
        int w = textWidth(value, 24, false);
        text(value, 700 + (320 - w) / 2f, y + 10, 24, false, COPPER[0], COPPER[1], COPPER[2]);
        if (button(">", 1024, y, 56, 50, false, false, true)) out = 1;
        return out;
    }
    private static final String[] MONTHS = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};
    private static final int[] DAYS_LIST = {15, 30, 60, 120, 180, 240, 360, 480, 720};
    private static final String[] LOOT = {"Scarce", "Normal", "Plenty"}, RATE = {"Slow", "Normal", "Fast"}, SPEEDS = {"Shamblers", "Normal", "Quick"};

    private void sandboxScreen() {
        dim(0.78f);
        heading("Change the rules", "Step 3 of 5: start from the preset, then make it yours");
        float y = 170, g = 62;
        sbZombies = Math.max(1, Math.min(6, sbZombies - stepper("How many zombies", zombieWord(sbZombies) + " (" + zombieCount(sbZombies) + ")", y))); y += g;
        int di = 0; for (int i = 0; i < DAYS_LIST.length; i++) if (DAYS_LIST[i] <= sbDay) di = i;
        di = Math.max(0, Math.min(DAYS_LIST.length - 1, di + stepper("Length of a day", sbDay >= 60 ? sbDay / 60f + " hours" : sbDay + " minutes", y))); sbDay = DAYS_LIST[di]; y += g;
        sbMonth = Math.floorMod(sbMonth + stepper("Month you start in", MONTHS[sbMonth], y), 12); y += g;
        sbPower = Math.max(0, Math.min(60, sbPower + stepper("Power goes out", sbPower == 0 ? "Never" : "After " + sbPower + " days", y))); y += g;
        sbWater = Math.max(0, Math.min(60, sbWater + stepper("Water stops", sbWater == 0 ? "Never" : "After " + sbWater + " days", y))); y += g;
        sbLoot = Math.max(0, Math.min(2, sbLoot + stepper("Loot", LOOT[sbLoot], y))); y += g;
        sbNeeds = Math.max(0, Math.min(2, sbNeeds + stepper("Hunger and thirst", RATE[sbNeeds], y))); y += g;
        sbSpeed = Math.max(0, Math.min(2, sbSpeed + stepper("Zombie speed", SPEEDS[sbSpeed], y))); y += g;
        if (stepper("Infection from bites", sbInfection ? "On" : "Off", y) != 0) sbInfection = !sbInfection;
        crossedPanel();
        if (button("Back", 70, TestArea.H - 84, 180, 54, false, false, true)) back();
        if (button("Next", TestArea.W - 280, TestArea.H - 84, 210, 54, true, false, true)) screen = Screen.CHARACTER;
    }

    /** A mod that rewrites the world's rules (Crossed): its own buttons, in a box you can close. */
    private void crossedPanel() {
        if (!Mods.isOn("Crossed")) return;
        if (System.getProperty("cairn.sandboxcheck") != null && !crossedLogged) { crossedLogged = true; System.out.println("CHECK crossed box drawn: open=" + crossedBoxOpen); }
        float x = TestArea.W - 440, y = 165, w = 380;
        if (!crossedBoxOpen) {
            if (button("Project Crossed", x, y, w, 46, false, false, true)) crossedBoxOpen = true;
            return;
        }
        float h = 330;
        TestArea.quad(x, y, x + w, y + h, 0.04f, 0.04f, 0.05f, 0.94f);
        TestArea.quad(x, y, x + w, y + 2, COPPER[0], COPPER[1], COPPER[2], 0.9f);
        TestArea.quad(x, y + h - 2, x + w, y + h, COPPER[0], COPPER[1], COPPER[2], 0.35f);
        TestArea.quad(x, y, x + 2, y + h, COPPER[0], COPPER[1], COPPER[2], 0.35f);
        TestArea.quad(x + w - 2, y, x + w, y + h, COPPER[0], COPPER[1], COPPER[2], 0.35f);
        text("Project Crossed", x + 18, y + 14, 26, true, 0.97f, 0.95f, 0.91f);
        text("Its outfits, behaviour and weapons are live.", x + 18, y + 52, 16, false, 0.78f, 0.76f, 0.72f);
        text("Its difficulty cards set the world's rules here,", x + 18, y + 74, 16, false, 0.78f, 0.76f, 0.72f);
        text("so the two screens agree.", x + 18, y + 96, 16, false, 0.78f, 0.76f, 0.72f);
        if (button("Crossed difficulty cards", x + 18, y + 136, w - 36, 46, true, false, true)) TestArea.frontRequested = true;
        if (button("Close", x + 18, y + h - 58, w - 36, 42, false, false, true)) { crossedBoxOpen = false; syncFromSandbox(); }
    }

    /** What the mod's own difficulty cards chose (the game's sandbox), into Cairn's world-create choices. */
    void syncFromSandbox() {
        Object z = SandboxOpts.get("Zombies");
        if (z instanceof Number n && n.doubleValue() >= 1 && n.doubleValue() <= 6) sbZombies = (int) Math.round(n.doubleValue());
    }

    private void controlsScreen() {
        dim(0.86f);
        heading("Controls", waitingFor != null ? "Press the new key, or Esc to keep the old one" : "Click a line, then press the key you want. Left click attacks, right click aims. Wheel zooms.");
        int rows = 16, n = Controls.ALL.length;
        float colW = 720, rowH = 39, x0 = 60, y0 = 160;
        for (int i = 0; i < n; i++) {
            Controls.Action a = Controls.ALL[i];
            float x = x0 + (i / rows) * (colW + 20), y = y0 + (i % rows) * rowH;
            boolean hot = over(x, y, colW, rowH - 4), mine = a.id().equals(waitingFor);
            TestArea.quad(x, y, x + colW, y + rowH - 4, mine ? 0.45f : hot ? 0.2f : 0.11f, mine ? 0.29f : hot ? 0.2f : 0.11f, mine ? 0.17f : hot ? 0.22f : 0.13f, 0.95f);
            text(a.label(), x + 12, y + 5, 20, false, 0.92f, 0.9f, 0.86f);
            String key = mine ? "..." : Controls.of(a.id());
            text(key, x + colW - 14 - textWidth(key, 20, false), y + 5, 20, false, COPPER[0], COPPER[1], COPPER[2]);
            if (hot && click && waitingFor == null) waitingFor = a.id();
        }
        if (button("Back", 60, TestArea.H - 84, 180, 54, false, false, true)) back();
        if (button("Put everything back", 260, TestArea.H - 84, 300, 54, false, false, true)) { Controls.reset(); waitingFor = null; }
    }

    private void traitsScreen() {
        dim(0.82f);
        int pts = points();
        heading("What are you like?", "Step 5 of 5: good traits cost points, bad ones earn them. You can't start below zero.");
        int cols = 4, rows = 20;
        float colW = 300, rowH = 30, x0 = 40, y0 = 150;
        Trait hover = null;
        for (int i = 0; i < traits.size(); i++) {
            Trait t = traits.get(i);
            float x = x0 + (i / rows) * colW, y = y0 + (i % rows) * rowH;
            boolean on = picked.contains(t.id());
            boolean blocked = false;
            for (Trait o : traits) if (picked.contains(o.id()) && (o.excludes().contains(t.id()) || t.excludes().contains(o.id()))) blocked = true;
            boolean hot = over(x, y, colW - 6, rowH - 3);
            if (hot) hover = t;
            TestArea.quad(x, y, x + colW - 6, y + rowH - 3, on ? 0.45f : hot ? 0.2f : 0.11f, on ? 0.29f : hot ? 0.2f : 0.11f, on ? 0.17f : hot ? 0.22f : 0.13f, 0.92f);
            float c = blocked && !on ? 0.4f : Skills.WORKING.contains(t.id()) ? 1f : 0.62f;
            text(t.name(), x + 8, y + 2, 17, false, 0.95f * c, 0.93f * c, 0.9f * c);
            String cost = (t.cost() > 0 ? "-" : "+") + Math.abs(t.cost());
            text(cost, x + colW - 44, y + 2, 17, false, t.cost() > 0 ? 0.9f * c : 0.55f * c, t.cost() > 0 ? 0.55f * c : 0.85f * c, 0.45f * c);
            if (hot && click && (on || !blocked)) { if (on) picked.remove(t.id()); else picked.add(t.id()); }
        }
        float px = x0 + cols * colW + 8;
        text("Points", px, 150, 22, false, 0.72f, 0.7f, 0.66f);
        text(String.valueOf(pts), px, 178, 50, true, pts >= 0 ? 0.6f : 0.95f, pts >= 0 ? 0.85f : 0.4f, 0.45f);
        if (hover != null) {
            float y = wrapped(hover.name(), px, 270, 300, 22, COPPER[0], COPPER[1], COPPER[2], 2);
            y = wrapped(hover.description(), px, y + 6, 300, 18, 0.85f, 0.83f, 0.8f, 7);
            if (!Skills.WORKING.contains(hover.id())) wrapped("This one doesn't do anything in Cairn yet.", px, y + 8, 300, 17, 0.9f, 0.65f, 0.45f, 3);
        }
        if (button("Back", 40, TestArea.H - 66, 180, 54, false, false, true)) back();
        if (button("Start", TestArea.W - 280, TestArea.H - 66, 210, 54, true, false, pts >= 0 && !name.isBlank()) && pts >= 0 && !name.isBlank()) action = "start";
    }

    /** A "<  value  >" chooser row: true if it changed. -1 / +1 in step[0]. */
    private boolean chooser(String label, String value, float x, float y, float w, int[] step) {
        text(label, x, y + 12, 18, false, 0.72f, 0.7f, 0.66f);
        float bx = x + 120, bw = w - 120;
        step[0] = 0;
        if (button("<", bx, y, 44, 40, false, false, true)) step[0] = -1;
        if (button(">", bx + bw - 44, y, 44, 40, false, false, true)) step[0] = 1;
        TestArea.quad(bx + 48, y, bx + bw - 48, y + 40, 0.12f, 0.12f, 0.14f, 0.9f);
        String v = value;
        while (v.length() > 3 && textWidth(v, 18, false) > bw - 110) v = v.substring(0, v.length() - 2);
        if (!v.equals(value)) v = v.substring(0, v.length() - 1) + "...";
        text(v, bx + bw / 2f - textWidth(v, 18, false) / 2f, y + 10, 18, false, 0.95f, 0.93f, 0.9f);
        return step[0] != 0;
    }
    static <T> int cycle(List<T> l, int at, int d) { return l.isEmpty() ? 0 : Math.floorMod(at + d, l.size()); }

    private void characterScreen() {
        dim(0.72f);
        heading("Who are you?", "Step 4 of 5: your look, your voice, your clothes and your occupation");
        Characters people = TestArea.people;
        int[] st = new int[1];
        // ---- left: who you are
        float lx = 50, lw = 430;
        text("Name", lx, 160, 18, false, 0.72f, 0.7f, 0.66f);
        if (over(lx, 184, lw, 46) && click) nameFocus = true; else if (click) nameFocus = false;
        TestArea.quad(lx, 184, lx + lw, 230, 0.14f, 0.14f, 0.16f, 0.95f);
        if (nameFocus) TestArea.quad(lx, 228, lx + lw, 230, COPPER[0], COPPER[1], COPPER[2], 1f);
        text(name + (nameFocus && (System.currentTimeMillis() / 500) % 2 == 0 ? "|" : ""), lx + 12, 192, 22, false, 0.95f, 0.93f, 0.9f);
        if (button("Male", lx, 244, lw / 2 - 5, 44, false, !female, true) && female) { female = false; hairStyle = ""; voice = ""; }
        if (button("Female", lx + lw / 2 + 5, 244, lw / 2 - 5, 44, false, female, true) && !female) { female = true; hairStyle = ""; beard = ""; voice = ""; }
        float y = 304, gap = 50;
        // skin: the game's five body textures, shown as swatches
        text("Skin", lx, y + 12, 18, false, 0.72f, 0.7f, 0.66f);
        float[][] tones = {{0.93f, 0.8f, 0.7f}, {0.85f, 0.68f, 0.55f}, {0.7f, 0.52f, 0.38f}, {0.5f, 0.36f, 0.25f}, {0.34f, 0.24f, 0.17f}};
        for (int i = 0; i < 5; i++) {
            float sx = lx + 120 + i * 62;
            if (over(sx, y, 54, 40) && click) skin = i;
            if (skin == i) TestArea.quad(sx - 3, y - 3, sx + 57, y + 43, COPPER[0], COPPER[1], COPPER[2], 1f);
            TestArea.quad(sx, y, sx + 54, y + 40, tones[i][0], tones[i][1], tones[i][2], 1f);
        }
        y += gap;
        List<String> hairs = people == null ? List.of() : people.hairNames(female);
        if (hairStyle.isEmpty() && !hairs.isEmpty()) hairStyle = hairs.contains(female ? "Long" : "Short") ? (female ? "Long" : "Short") : hairs.get(0);
        if (chooser("Hair", hairStyle.isEmpty() ? "Bald" : hairStyle, lx, y, lw, st)) hairStyle = hairs.isEmpty() ? "" : hairs.get(cycle(hairs, hairs.indexOf(hairStyle), st[0]));
        y += gap;
        text("Colour", lx, y + 12, 18, false, 0.72f, 0.7f, 0.66f);
        for (int i = 0; i < Inventory.HAIR.length; i++) {
            float sx = lx + 120 + i * 38;
            if (over(sx, y, 32, 40) && click) hairColour = i;
            if (hairColour == i) TestArea.quad(sx - 3, y - 3, sx + 35, y + 43, COPPER[0], COPPER[1], COPPER[2], 1f);
            float[] c = Inventory.HAIR[i];
            TestArea.quad(sx, y, sx + 32, y + 40, Math.min(1f, c[0] * 1.6f), Math.min(1f, c[1] * 1.6f), Math.min(1f, c[2] * 1.6f), 1f);
        }
        y += gap;
        if (!female) {
            List<String> bs = new ArrayList<>(); bs.add("");
            if (people != null) bs.addAll(people.beardNames());
            if (chooser("Beard", beard.isEmpty() ? "None" : beard, lx, y, lw, st)) beard = bs.get(cycle(bs, bs.indexOf(beard), st[0]));
            y += gap;
        }
        // voices: the game's and any a mod adds; the ones made for this body first
        List<String[]> vs = people == null ? List.of() : people.voices();
        List<String> vn = new ArrayList<>();
        for (String[] v : vs) if (v[3].equals(female ? "1" : "2")) vn.add(v[0]);
        for (String[] v : vs) if (!vn.contains(v[0])) vn.add(v[0]);
        if (voice.isEmpty() && !vn.isEmpty()) voice = vn.get(0);
        if (chooser("Voice", voice.isEmpty() ? "None" : voice, lx, y, lw, st)) voice = vn.isEmpty() ? "" : vn.get(cycle(vn, vn.indexOf(voice), st[0]));
        y += gap;
        if (button("Random look", lx, y + 6, lw, 44, false, false, true)) randomLook(hairs, vn);
        // ---- middle: the character as they'll be, turning slowly (or turned with the buttons under it)
        float px = 500, pw = 520, py = 150, ph = TestArea.H - 260;
        TestArea.quad(px, py, px + pw, py + ph, 0.07f, 0.07f, 0.08f, 0.85f);
        previewYaw += 0.004f;
        TestArea.drawCreatorPreview(this, px, py, pw, ph, previewYaw);
        if (button("<", px + pw / 2 - 110, py + ph + 8, 100, 40, false, false, true)) previewYaw -= 0.6f;
        if (button(">", px + pw / 2 + 10, py + ph + 8, 100, 40, false, false, true)) previewYaw += 0.6f;
        // ---- right: occupation, then clothes slot by slot
        float rx = 1050, rw = 500;
        text("Occupation", rx, 160, 18, false, 0.72f, 0.7f, 0.66f);
        if (chooser("", professions.isEmpty() ? "" : professions.get(profession).name, rx - 120, 184, rw + 120, st)) profession = cycle(professions, profession, st[0]);
        float cy = 250;
        text("Clothes", rx, cy, 18, false, 0.72f, 0.7f, 0.66f);
        cy += 30;
        for (String[] slot : SLOTS) {
            List<String[]> items = slotItems(slot);
            String cur = outfit.getOrDefault(slot[0], "");
            boolean usual = slot[0].equals("Top") || slot[0].equals("Pants") || slot[0].equals("Shoes");
            String shown = usual ? "Starting clothes" : "None";
            int at = -1;
            for (int i = 0; i < items.size(); i++) if (items.get(i)[0].equals(cur)) { at = i; shown = items.get(i)[1]; }
            if (chooser(slot[0], shown, rx, cy, rw, st)) {
                int n = items.size() + 1;    // "none" is the first choice
                int next = Math.floorMod(at + 1 + st[0], n);
                if (next == 0) outfit.remove(slot[0]); else outfit.put(slot[0], items.get(next - 1)[0]);
            }
            cy += 46;
        }
        if (button("Back", 70, TestArea.H - 84, 180, 54, false, false, true)) back();
        if (button("Next", TestArea.W - 280, TestArea.H - 84, 210, 54, true, false, !name.isBlank()) && !name.isBlank()) screen = Screen.TRAITS;
    }

    private void randomLook(List<String> hairs, List<String> voices) {
        java.util.Random r = new java.util.Random();
        skin = r.nextInt(5);
        hairColour = r.nextInt(Inventory.HAIR.length);
        if (!hairs.isEmpty()) hairStyle = hairs.get(r.nextInt(hairs.size()));
        if (!female && TestArea.people != null) { List<String> b = TestArea.people.beardNames(); beard = b.isEmpty() || r.nextInt(3) == 0 ? "" : b.get(r.nextInt(b.size())); }
        if (!voices.isEmpty()) voice = voices.get(r.nextInt(Math.min(voices.size(), 4)));
        outfit.clear();
        for (String[] slot : SLOTS) {
            List<String[]> items = slotItems(slot);
            boolean wanted = slot[0].equals("Top") || slot[0].equals("Pants") || slot[0].equals("Shoes") || r.nextInt(4) == 0;
            if (wanted && !items.isEmpty()) outfit.put(slot[0], items.get(r.nextInt(items.size()))[0]);
        }
    }

    private void pause() {
        dim(0.5f);
        text("Paused", 70, 96, 60, true, 0.95f, 0.93f, 0.9f);
        float y = 240, w = 400, h = 58, gap = 12;
        if (button("Resume", 70, y, w, h, true, false, true)) { screen = null; action = "resume"; }
        y += h + gap;
        if (button("Save", 70, y, w, h, false, false, true)) action = "save";
        y += h + gap;
        if (button("Controls  (F1)", 70, y, w, h, false, false, true)) openControls();
        y += h + gap;
        if (button("Spawn items & vehicles", 70, y, w, h, false, false, true)) { spawnQuery = ""; spawnPage = 0; screen = Screen.SPAWN; }
        y += h + gap;
        if (button("Mod options", 70, y, w, h, false, false, true)) openModOptions();
        y += h + gap;
        if (button("Sandbox options", 70, y, w, h, false, false, true)) openOptionsOf(2);
        y += h + gap;
        if (button("Save and go to main menu", 70, y, w, h, false, false, true)) action = "menu";
        y += h + gap;
        if (button("Save and quit", 70, y, w, h, false, false, true)) action = "quit";
        y += h + gap;
        if (button("Look: " + (vanilla ? "Vanilla" : "Cairn 3D") + "  (" + Controls.of("look") + ")", 70, y, w, h, false, false, true)) action = "look";
        y += h + gap;
        // the game's own inventory window (mods that change it work) or Cairn's; switching on takes effect when the world is next loaded
        // if no Lua mod is running yet
        boolean gameInv = cairn.host.CairnSettings.flag("luaInventory", true);
        if (button("Inventory: " + (gameInv ? "Game window" : "Cairn window"), 70, y, w, h, false, false, true)) {
            cairn.host.CairnSettings.set("luaInventory", gameInv ? "false" : "true");
            toast(gameInv ? "Inventory: Cairn's own window." : (Cairn.luaInventory != null ? "Inventory: the game's window." : "Inventory: the game's window, from the next load."));
        }
    }

    private void dead() {
        dim(0.62f);
        text("You died", 70, 96, 72, true, 0.86f, 0.25f, 0.2f);
        text(message, 74, 190, 22, false, 0.9f, 0.88f, 0.84f);
        float y = 270, w = 400, h = 58;
        if (button("Load last save", 70, y, w, h, true, false, true)) action = "reload";
        if (button("Main menu", 70, y + 70, w, h, false, false, true)) action = "deadmenu";
    }

    private void loading() {
        dim(0.92f);
        text("CAIRN", 70, 96, 76, true, 0.95f, 0.93f, 0.9f);
        text("360", 70 + textWidth("CAIRN", 76, true), 96, 76, true, COPPER[0], COPPER[1], COPPER[2]);
        text(message, 74, 200, 24, false, 0.9f, 0.88f, 0.84f);
    }
}

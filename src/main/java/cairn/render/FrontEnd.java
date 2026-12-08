package cairn.render;

import java.util.Map;

/**
 * The game's own front end (its main menu, options, new game, character and world creators, sandbox options), run by
 * the Lua side on Cairn's title screen. The Lua runtime fills Cairn.frontEnd; when the game's menus start a game,
 * it calls {@link #start} with what was chosen, and Cairn builds its own world from that.
 */
public interface FrontEnd {
    /** Shows or hides the game's main menu; false if it couldn't be shown (Cairn's own menu is used then). */
    boolean show(boolean on);
    /** Is any of the game's front-end screens still up? */
    boolean visible();
    void frame(float seconds);
    void draw();
    void mouse(int button, boolean down);
    void wheel(float delta);
    void key(int glfwKey, boolean down);
    void typed(int codepoint);
    /** Runs one of the front end's helpers by name (for Cairn's checks: open a screen, report what's showing). */
    default void call(String helper, String arg) { }

    /**
     * The game's menus said "start": world name, game mode, character (forename, surname, female, profession,
     * traits ";"-joined) and where to spawn (map / region name, or cell and position). Cairn's menu takes the parts
     * it knows and starts its world.
     */
    static void start(Map<String, Object> chosen) {
        GameMenu m = TestArea.menu;
        if (m == null) return;
        System.out.println("game menu start: " + chosen);
        String fore = str(chosen.get("forename")), sur = str(chosen.get("surname"));
        String name = (fore + " " + sur).trim();
        if (!name.isEmpty()) m.name = name;
        m.female = Boolean.TRUE.equals(chosen.get("female"));
        String prof = str(chosen.get("profession")).toLowerCase(java.util.Locale.ROOT);
        if (prof.contains(":")) prof = prof.substring(prof.indexOf(':') + 1);
        for (int i = 0; i < m.professions.size(); i++) {
            GameMenu.Profession p = m.professions.get(i);
            String id = p.id() == null ? "" : p.id().toLowerCase(java.util.Locale.ROOT);
            if (id.contains(":")) id = id.substring(id.indexOf(':') + 1);
            if (!prof.isEmpty() && (id.equals(prof) || p.name().equalsIgnoreCase(prof))) { m.profession = i; break; }
        }
        m.picked.clear();
        for (String t : str(chosen.get("traits")).split(";")) {
            String tt = t.trim().toLowerCase(java.util.Locale.ROOT);
            if (tt.contains(":")) tt = tt.substring(tt.indexOf(':') + 1);
            if (tt.isEmpty()) continue;
            for (GameMenu.Trait tr : m.traits) if (tr.id().equalsIgnoreCase(tt) || tr.name().equalsIgnoreCase(tt)) m.picked.add(tr.id());
        }
        String where = str(chosen.get("spawn")).toLowerCase(java.util.Locale.ROOT);
        for (int i = 0; i < m.locations.size(); i++) {
            String ln = m.locations.get(i).name().toLowerCase(java.util.Locale.ROOT);
            String first = ln.split(",")[0].trim();
            if (!where.isEmpty() && (where.contains(first) || ln.contains(where))) { m.location = i; break; }
        }
        // the game's own sandbox the mod's screens wrote (Crossed's difficulty sets "Zombies"): the world follows it
        Object zombs = SandboxOpts.get("Zombies");
        if (zombs instanceof Number zn) m.sbZombies = Math.max(1, Math.min(6, (int) Math.round(zn.doubleValue())));
        // the game's menus close; Cairn has the keyboard and mouse again
        TestArea.frontShown = false;
        TestArea.frontRequested = false;
        try { if (Cairn.frontEnd != null) Cairn.frontEnd.show(false); } catch (RuntimeException e) { System.out.println("game menu not hidden: " + e); }
        m.startFromGameMenu();
    }
    private static String str(Object o) { return o == null ? "" : String.valueOf(o); }
}

package cairn.render;

import static org.lwjgl.glfw.GLFW.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The typing line: T to talk, / for a command, as in Minecraft. */
final class Chat {
    private static final String[][] COMMANDS = {
        {"help", "[command]", "lists the commands"},
        {"tp", "<town> | <x> <y>", "goes somewhere on the map"},
        {"where", "", "says where you are"},
        {"sit", "", "sits you on the chair or bench beside you, against a wall, or on the ground"},
        {"stand", "", "gets you up"},
        {"sleep", "", "lies you down on the ground"},
        {"emote", "<name>", "wave, bye, salute, thumbsup, shrug, clap, follow, stop, surrender... (any of the game's emotes)"},
        {"host", "", "lets other players join you on this network"},
        {"join", "<address>", "joins a game someone is hosting"},
        {"leave", "", "stops hosting or leaves the game you joined"},
        {"players", "", "lists who is in your game"},
        {"give", "<item> [count]", "puts items in your pockets"},
        {"clear", "", "empties your pockets"},
        {"time", "<0-24> | day | noon | night | midnight | add <hours>", "changes the time"},
        {"weather", "clear | rain | storm", "changes the weather"},
        {"heal", "", "mends you and fills your needs"},
        {"god", "[on|off]", "nothing can kill you"},
        {"kill", "", "ends you"},
        {"speed", "<0.1-10>", "how fast you move"},
        {"spawn", "<count>", "brings zombies around you"},
        {"zombies", "on | off | clear", "turns zombies on or off, or removes them"},
        {"xp", "<skill> <amount>", "gives experience"},
        {"grow", "<hours>", "moves crops, traps and food on"},
        {"hair", "<style> [colour 0-7]", "changes your hair"},
        {"look", "", "swaps the Cairn and vanilla looks"},
        {"save", "", "saves the game"},
    };
    private record Line(String text, float born, boolean bad) {}
    private final List<Line> lines = new ArrayList<>();
    private final List<String> history = new ArrayList<>();
    private final StringBuilder buf = new StringBuilder();
    boolean open, swallow, began;
    String queued;
    private int back = -1;
    private List<String> options = List.of();
    private int option;
    private String before;
    float clock;
    static boolean god;
    static float speed = 1f;

    void begin(String with) { open = true; began = true; buf.setLength(0); buf.append(with); back = -1; options = List.of(); swallow = true; }
    void say(String s) { lines.add(new Line(s, clock, false)); if (lines.size() > 100) lines.remove(0); System.out.println("chat: " + s); }
    void bad(String s) { lines.add(new Line(s, clock, true)); System.out.println("chat: " + s); }
    void type(int c) { if (c >= 32 && c != 127) { buf.appendCodePoint(c); options = List.of(); } }

    void key(int key) {
        switch (key) {
            case GLFW_KEY_ESCAPE -> { open = false; TestArea.was[GLFW_KEY_ESCAPE] = true; }
            case GLFW_KEY_ENTER, GLFW_KEY_KP_ENTER -> {
                open = false;
                String t = buf.toString().trim();
                if (t.isEmpty()) return;
                if (history.isEmpty() || !history.get(history.size() - 1).equals(t)) history.add(t);
                queued = t;
            }
            case GLFW_KEY_BACKSPACE -> { if (buf.length() > 0) buf.setLength(buf.length() - 1); options = List.of(); }
            case GLFW_KEY_UP -> { if (!history.isEmpty()) { back = back < 0 ? history.size() - 1 : Math.max(0, back - 1); buf.setLength(0); buf.append(history.get(back)); } }
            case GLFW_KEY_DOWN -> { if (back >= 0) { back++; buf.setLength(0); if (back < history.size()) buf.append(history.get(back)); else back = -1; } }
            case GLFW_KEY_TAB -> complete();
            default -> { }
        }
    }

    // ---------------------------------------------------------------- finishing what you've typed
    private List<String> candidates(String cmd, int word, String sofar) {
        List<String> all = new ArrayList<>();
        Inventory inv = TestArea.inv;
        if (word == 0) for (String[] c : COMMANDS) all.add("/" + c[0]);
        else if (word == 1) switch (cmd) {
            case "give" -> { for (String id : inv.items.keySet()) all.add(id.replace("Base.", "")); }
            case "tp" -> { for (WorldMap.Place p : TestArea.worldMap.towns) all.add(p.name().split(",")[0].replace(' ', '_')); }
            case "xp" -> { for (String k : Skills.SHOWN) all.add(k); }
            case "time" -> all.addAll(List.of("day", "noon", "night", "midnight", "add"));
            case "weather" -> all.addAll(List.of("clear", "rain", "storm", "snow", "blizzard"));
            case "god" -> all.addAll(List.of("on", "off"));
            case "zombies" -> all.addAll(List.of("on", "off", "clear"));
            case "help" -> { for (String[] c : COMMANDS) all.add(c[0]); }
            default -> { }
        }
        List<String> out = new ArrayList<>();
        String low = sofar.toLowerCase(Locale.ROOT);
        for (String a : new java.util.LinkedHashSet<>(all)) if (a.toLowerCase(Locale.ROOT).startsWith(low)) out.add(a);
        out.sort(java.util.Comparator.comparingInt(String::length).thenComparing(java.util.Comparator.naturalOrder()));
        return out;
    }
    private void complete() {
        String t = buf.toString();
        if (!t.startsWith("/")) return;
        if (options.isEmpty()) {
            int sp = t.lastIndexOf(' ');
            String[] words = t.split(" ", -1);
            options = candidates(words[0].substring(1).toLowerCase(Locale.ROOT), words.length - 1, words[words.length - 1]);
            before = sp < 0 ? "" : t.substring(0, sp + 1);
            option = -1;
        }
        if (options.isEmpty()) return;
        option = (option + 1) % options.size();
        buf.setLength(0); buf.append(before).append(options.get(option));
    }

    // ---------------------------------------------------------------- doing it
    /** As if typed and Enter pressed (tests use it). */
    void submit(String line) { queued = line; runQueued(); }
    void runQueued() {
        if (queued == null) return;
        String t = queued; queued = null;
        if (!t.startsWith("/")) { say("<" + TestArea.character + "> " + t); Net.chat(t); Cairn.said(t); return; }
        try { run(t.substring(1).trim().split("\\s+")); }
        catch (NumberFormatException e) { bad("That needs a number."); }
        catch (Exception e) { bad("That didn't work: " + e.getMessage()); }
    }
    private static float num(String s) { return Float.parseFloat(s); }

    private void run(String[] a) throws Exception {
        String c = a[0].toLowerCase(Locale.ROOT);
        Inventory inv = TestArea.inv;
        switch (c) {
            case "help" -> {
                if (a.length > 1) { for (String[] k : COMMANDS) if (k[0].equals(a[1])) { say("/" + k[0] + " " + k[1] + ": " + k[2]); return; } bad("No such command: " + a[1]); return; }
                StringBuilder b = new StringBuilder();
                for (String[] k : COMMANDS) { if (b.length() > 72) { say(b.toString()); b.setLength(0); } b.append('/').append(k[0]).append("  "); }
                say(b.toString());
                say("Tab finishes what you're typing. /help <command> says more.");
            }
            case "host" -> say(Net.host());
            case "join" -> { if (a.length < 2) bad("Usage: /join <address>   (the host's /host says it)"); else say(Net.join(a[1])); }
            case "leave" -> { Net.stop(); say("You're on your own again."); }
            case "players" -> {
                if (!Net.active()) { say("Nobody else: /host or /join first."); return; }
                StringBuilder b = new StringBuilder(TestArea.character + " (you)");
                for (Net.Remote r : Net.others.values()) b.append(", ").append(r.name);
                say(b.toString());
            }
            case "sit" -> { float[] seat = Poses.seatNear(); if (seat != null) { Poses.sitOn(seat); say("You sit down."); } else { Poses.sitHere(); say(Poses.kind.equals("wall") ? "You sit with your back to the wall." : "You sit on the ground."); } }
            case "sleep", "lie" -> { Poses.sleepHere(); say("You lie down. Move to get up."); }
            case "stand", "up" -> { Poses.standUp(); }
            case "emote", "e" -> {
                if (a.length < 2) { bad("Usage: /emote <name>  (wave, bye, salute, thumbsup, shrug, clap, follow, stop, surrender, no, insult, shout, Yawn, Sneeze...)"); return; }
                if (!Poses.emote(a[1])) bad("The game has no emote called " + a[1] + ". Try /emote wave");
            }
            case "where" -> say(String.format(Locale.ROOT, "%s: x %.0f, y %.0f, floor %d", TestArea.locationName, TestArea.px, TestArea.pz, TestArea.level));
            case "tp" -> {
                if (a.length == 3) { float[] to = {num(a[1]), num(a[2])}; TestArea.travel(to); say(String.format(Locale.ROOT, "Went to %.0f, %.0f", TestArea.px, TestArea.pz)); return; }
                if (a.length < 2) { bad("Usage: /tp <town> or /tp <x> <y>"); return; }
                String want = String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)).replace('_', ' ').toLowerCase(Locale.ROOT);
                for (WorldMap.Place p : TestArea.worldMap.places) if (p.name().toLowerCase(Locale.ROOT).startsWith(want)) { TestArea.travel(new float[]{p.x(), p.z()}); say("Went to " + p.name()); return; }
                bad("No place called " + want);
            }
            case "spawnmenu", "creative" -> { TestArea.menu.spawnQuery = a.length > 1 ? String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)) : ""; TestArea.menu.spawnPage = 0; TestArea.menu.screen = GameMenu.Screen.SPAWN; }
            case "give" -> {
                if (a.length < 2) { bad("Usage: /give <item> [count]"); return; }
                Inventory.Item it = findItem(a[1]);
                if (it == null) { bad("No item called " + a[1]); return; }
                int n = a.length > 2 ? (int) num(a[2]) : 1;
                n = Math.max(1, Math.min(200, n));
                for (int i = 0; i < n; i++) inv.carried.add(new Inventory.Stack(it));
                say("Gave you " + n + " " + it.name);
            }
            case "clear" -> { inv.carried.removeIf(st -> !inv.worn.contains(st)); inv.equipped = null; say("Your pockets are empty."); }
            case "time" -> {
                if (a.length < 2) { bad("Usage: /time <0-24>, day, noon, night, midnight or add <hours>"); return; }
                float h = switch (a[1].toLowerCase(Locale.ROOT)) {
                    case "day" -> 9f; case "noon" -> 12f; case "night" -> 22f; case "midnight" -> 0f;
                    case "add" -> (TestArea.hour + num(a[2])) % 24f;
                    default -> num(a[1]);
                };
                if (h < 0f || h > 24f) { bad("The hour is 0 to 24."); return; }
                TestArea.hour = h % 24f;
                TestArea.builtLit = -1f;
                say(String.format(Locale.ROOT, "It's now %02d:%02d", (int) TestArea.hour, (int) ((TestArea.hour % 1f) * 60f)));
            }
            case "weather" -> {
                if (a.length < 2) { bad("Usage: /weather clear, rain or storm"); return; }
                Living.forceSnow = a[1].equalsIgnoreCase("snow") || a[1].equalsIgnoreCase("blizzard");
                int w = switch (a[1].toLowerCase(Locale.ROOT)) { case "clear", "sun" -> 0; case "rain", "snow" -> 1; case "storm", "thunder", "blizzard" -> 2; default -> -1; };
                if (w < 0) { bad("clear, rain, storm, snow or blizzard"); return; }
                TestArea.weather = w; say("Weather: " + a[1]);
            }
            case "heal" -> { TestArea.health.reset(); TestArea.needs.reset(); TestArea.hp = 100f; TestArea.world.bodyTemp = 37f; say("All mended."); }
            case "god" -> { god = a.length > 1 ? a[1].equalsIgnoreCase("on") : !god; say("God mode " + (god ? "on" : "off")); }
            case "kill" -> { god = false; TestArea.hp = 0f; }
            case "speed" -> { if (a.length < 2) { say("Speed: " + speed); return; } speed = Math.max(0.1f, Math.min(10f, num(a[1]))); say("Speed: " + speed); }
            case "spawn" -> {
                int n = a.length > 1 ? Math.max(1, Math.min(300, (int) num(a[1]))) : 5;
                float[][] more = java.util.Arrays.copyOf(TestArea.zs, TestArea.zs.length + n);
                for (int i = TestArea.zs.length; i < more.length; i++) { more[i] = new float[18]; more[i][5] = TestArea.rnd.nextInt(24); more[i][2] = 0.8f + TestArea.rnd.nextFloat() * 0.8f; more[i][3] = 100f; TestArea.spawn(more[i]); }
                TestArea.zs = more; TestArea.zombiesOn = true;
                say("Spawned " + n + " zombies. They're around you now.");
            }
            case "zombies" -> {
                String w = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "";
                switch (w) {
                    case "off" -> { TestArea.zombiesOn = false; say("Zombies off."); }
                    case "on" -> { TestArea.zombiesOn = true; say("Zombies on."); }
                    case "clear" -> { TestArea.zs = new float[0][18]; say("Zombies gone."); }
                    default -> bad("on, off or clear");
                }
            }
            case "xp" -> {
                if (a.length < 3) { bad("Usage: /xp <skill> <amount>"); return; }
                for (String k : Skills.SHOWN) if (k.equalsIgnoreCase(a[1])) { TestArea.gain(k, num(a[2])); say(k + " is level " + TestArea.skills.of(k)); return; }
                bad("No skill called " + a[1]);
            }
            case "grow" -> { float h = a.length > 1 ? num(a[1]) : 24f; TestArea.land.tick(h, false, 25f, 6, inv, TestArea.world.powerOn(TestArea.dayNumber), TestArea.rnd); say("Moved crops, traps and food on " + h + " hours."); }
            case "hair" -> {
                if (a.length < 2) { bad("Usage: /hair <style> [colour 0-7]"); return; }
                if (TestArea.people.hair(inv.female, a[1]) == null) { bad("No hair style called " + a[1]); return; }
                inv.hairStyle = a[1]; if (a.length > 2) inv.hairColour = (int) num(a[2]); inv.lookChanged = true; say("Hair: " + a[1]);
            }
            case "look" -> TestArea.menu.action = "look";
            case "save" -> { TestArea.saveGame(); say("Saved."); }
            case "fire" -> { int n = Living.startFire(TestArea.px + TestArea.fx * 4f, TestArea.pz + TestArea.fz * 4f, TestArea.level, a.length > 1 ? Math.max(0, Math.min(4, (int) num(a[1]))) : 1); say("Started a fire: " + n + " tiles alight."); }
            default -> { if (!Mods.command(c, java.util.Arrays.copyOfRange(a, 1, a.length))) bad("Unknown command: /" + c + ". Try /help"); }
        }
    }
    private Inventory.Item findItem(String w) {
        Inventory inv = TestArea.inv;
        if (inv.items.containsKey(w)) return inv.items.get(w);
        if (inv.items.containsKey("Base." + w)) return inv.items.get("Base." + w);
        String low = w.replace('_', ' ').toLowerCase(Locale.ROOT);
        for (Inventory.Item i : inv.items.values()) if (i.id.toLowerCase(Locale.ROOT).endsWith("." + w.toLowerCase(Locale.ROOT))) return i;
        for (Inventory.Item i : inv.items.values()) if (i.name.toLowerCase(Locale.ROOT).equals(low)) return i;
        for (Inventory.Item i : inv.items.values()) if (i.name.toLowerCase(Locale.ROOT).contains(low)) return i;
        return null;
    }

    // ---------------------------------------------------------------- on screen
    void frame(float dt) {
        clock += dt;
        GameMenu t = TestArea.menu;
        float x = 24f, y = TestArea.H - 118f;
        if (open) {
            TestArea.quad(x - 8, y, TestArea.W * 0.62f, y + 34, 0f, 0f, 0f, 0.72f);
            boolean blink = (clock % 1f) < 0.5f;
            t.text(buf + (blink ? "_" : ""), x, y + 5, 20, false, 0.98f, 0.97f, 0.94f);
            if (options.size() > 1) {
                StringBuilder b = new StringBuilder();
                for (int i = 0; i < Math.min(options.size(), 7); i++) b.append(i == option ? "[" + options.get(i) + "]" : options.get(i)).append("   ");
                if (options.size() > 7) b.append("+").append(options.size() - 7);
                t.text(b.toString(), x, y - 24, 16, false, 0.94f, 0.6f, 0.37f);
                y -= 26f;
            }
        }
        int shown = 0;
        for (int i = lines.size() - 1; i >= 0 && shown < (open ? 14 : 7); i--) {
            Line l = lines.get(i);
            float age = clock - l.born();
            if (!open && age > 10f) break;
            y -= 26f;
            String s = l.text().length() > 110 ? l.text().substring(0, 108) + "..." : l.text();
            TestArea.quad(x - 8, y, x + Math.min(TestArea.W * 0.62f - 16f, t.textWidth(s, 18, false) + 16f), y + 26, 0f, 0f, 0f, 0.5f);
            t.text(s, x, y + 3, 18, false, l.bad() ? 1f : 0.95f, l.bad() ? 0.5f : 0.94f, l.bad() ? 0.45f : 0.9f);
            shown++;
        }
    }
}

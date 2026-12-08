package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game's English text and enabled mods' (media/lua/shared/Translate/EN: build 42 .json, older .txt),
 * for getText("UI_..."). Read from the player's install when first asked; mods' text wins over the game's.
 */
final class Texts {
    private Texts() {}
    private static Map<String, String> table;
    private static final Pattern ENTRY = Pattern.compile("\"?([A-Za-z_][\\w.]*)\"?\\s*[=:]\\s*\"((?:[^\"\\\\]++|\\\\.)*+)\"");

    static synchronized String get(String key) {
        if (table == null) load();
        return table.get(key);
    }
    static synchronized void reset() { table = null; }

    private static void load() {
        table = new HashMap<>();
        String gm = System.getProperty("cairn.gameMedia");
        if (gm != null) read(Path.of(gm).resolve("lua/shared/Translate/EN"));
        else if (TestArea.map != null) read(TestArea.map.media.resolve("lua/shared/Translate/EN"));
        for (Mods.Mod m : Mods.on()) for (Path root : Mods.roots(m)) read(root.resolve("media/lua/shared/Translate/EN"));
        System.out.println("texts: " + table.size() + " lines of English");
    }
    private static void read(Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (var st = Files.list(dir)) {
            for (Path f : st.sorted().toList()) {
                String n = f.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                if (!n.endsWith(".json") && !n.endsWith(".txt")) continue;
                String text = Files.readString(f, n.endsWith(".txt") ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8);
                Matcher m = ENTRY.matcher(text);
                while (m.find()) table.put(m.group(1), unescape(m.group(2)));
            }
        } catch (Exception e) { System.out.println("texts not read in " + dir + ": " + e); }
    }
    private static String unescape(String s) {
        return s.replace("\\n", "\n").replace("\\\"", "\"").replace("\\\\", "\\").replace("<br>", "\n");
    }
}

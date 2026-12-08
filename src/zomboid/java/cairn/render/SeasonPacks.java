package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Cairn360 texture packs in the engine: the folders in your mod's media/cairn/texturepacks (Autumn Knox, Winter Knox
 * and the rest), your own in Zomboid/cairn/texturepacks, and any in an enabled mod. The season's pack comes on by
 * itself: Autumn Knox from September to November, Winter Knox from December to February or when deep snow lies.
 *
 * A pack can hold, as in the mod: tiles/SPRITE.png (a game sprite's picture, whole frame), sky/skybox_NAME.png,
 * and pack.txt rules: "tint PREFIX = r g b" and "floor PREFIX = picture.png N" (a top-down picture over N x N tiles).
 */
final class SeasonPacks {
    private SeasonPacks() {}

    record Pack(String id, String name, Path dir, List<String[]> tints, List<String[]> floors) {}

    static final Map<String, Pack> found = new LinkedHashMap<>();
    static List<Pack> active = List.of();
    private static String activeKey = "";
    private static float wait;
    static String season = "";

    static void find(Path modRoot, Path realHome) {
        found.clear();
        List<Path> roots = new ArrayList<>();
        roots.add(modRoot.resolve("media/cairn/texturepacks"));
        roots.add(realHome.resolve("cairn/texturepacks"));
        for (Mods.Mod m : Mods.on()) roots.add(m.path.resolve("media/cairn/texturepacks"));
        for (Path r : roots) {
            if (!Files.isDirectory(r)) continue;
            try (var st = Files.list(r)) {
                for (Path d : (Iterable<Path>) st::iterator) {
                    if (!Files.isDirectory(d)) continue;
                    Pack p = read(d);
                    found.put(p.id(), p);
                }
            } catch (Exception e) { System.out.println("texture packs not listed in " + r + ": " + e); }
        }
        System.out.println("texture packs: " + found.keySet());
    }

    private static Pack read(Path d) {
        String id = d.getFileName().toString(), name = id.replace('_', ' ');
        List<String[]> tints = new ArrayList<>(), floors = new ArrayList<>();
        Path f = d.resolve("pack.txt");
        if (Files.isRegularFile(f)) try {
            for (String raw : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                String l = raw.trim();
                if (l.isEmpty() || l.startsWith("#")) continue;
                int e = l.indexOf('=');
                if (e <= 0) continue;
                String k = l.substring(0, e).trim(), v = l.substring(e + 1).trim(), lk = k.toLowerCase(Locale.ROOT);
                if (lk.equals("name")) name = v;
                else if (lk.startsWith("tint ")) tints.add(new String[]{k.substring(5).trim(), v});
                else if (lk.startsWith("floor ")) floors.add(new String[]{k.substring(6).trim(), v});
            }
        } catch (Exception e) { System.out.println("pack.txt not read in " + d + ": " + e); }
        return new Pack(id, name, d, tints, floors);
    }

    /** Names for the menu: "None" first, then every pack found. */
    static List<String> choices() { List<String> l = new ArrayList<>(); l.add("None"); l.addAll(found.keySet()); return l; }

    /** Twice a second: which packs should be on now. GL thread, so it can load pictures when they change. */
    static void update(float dt) {
        wait -= dt;
        if (wait > 0f) return;
        wait = 2f;
        List<Pack> want = new ArrayList<>();
        int pick = (int) cairn.host.CairnSettings.number("cairnTexturePack", 0f, 0f, 99f);
        List<String> names = choices();
        if (pick > 0 && pick < names.size()) want.add(found.get(names.get(pick)));
        season = "";
        if (cairn.host.CairnSettings.flag("seasonalPacks", true) && TestArea.inWorld && !TestArea.og) {
            int month = TestArea.world.date(TestArea.dayNumber)[0];
            String s = Living.snowCover >= 0.5f || month == 11 || month <= 1 ? "Winter_Knox" : month >= 8 && month <= 10 ? "Autumn_Knox" : null;
            if (s != null && found.containsKey(s) && !want.contains(found.get(s))) { want.add(found.get(s)); season = s; }
        }
        String key = String.join(",", want.stream().map(Pack::id).toList());
        if (key.equals(activeKey)) return;
        activeKey = key;
        active = want;
        try { TestArea.map.usePacks(want); } catch (Exception e) { System.out.println("texture packs not applied: " + e); }
        TestArea.builtLit = -1f;
        System.out.println("texture packs on: " + (key.isEmpty() ? "none" : key));
    }

    /** A pack's own sky in place of Cairn's, if one is on and has it. */
    static String sky(String fileName, String fallback) {
        for (Pack p : active) {
            if (p.id().equals("Retro_Pixel")) continue;      // its blocky sky is left out: the pack's ground keeps its look, the sky stays Cairn's
            Path s = p.dir().resolve("sky").resolve(fileName); if (Files.isRegularFile(s)) return s.toString(); }
        return fallback;
    }
}

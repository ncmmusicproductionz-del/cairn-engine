package cairn.host;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Other mods that change how grass, bushes or trees look (texture packs or replaced tile art).
 * When one is loaded, Cairn draws the game's own (now modded) pictures for grass and bushes
 * instead of its own foliage cards, so that mod's look wins. Trees always use the game's own
 * pictures. Switch "foliageOverMods" on to keep Cairn's cards anyway.
 */
final class LookMods {
    private LookMods() { }
    private static Boolean found;
    private static String which = "";

    static boolean changesFoliage() {
        if (found == null) found = scan();
        return found && !CairnSettings.flag("foliageOverMods", false);
    }

    static String which() { if (found == null) found = scan(); return which; }

    private static final String[] WORDS = {"grass", "bush", "tree", "vegetation", "foliage", "e_new", "f_bushes", "jumbo", "plants"};

    private static boolean scan() {
        StringBuilder names = new StringBuilder();
        try {
            for (Path dir : ModFolders.loaded()) {
                if (dir.toString().toLowerCase(Locale.ROOT).contains("cairn360")) continue;
                if (looksLikeFoliage(dir)) {
                    if (names.length() > 0) names.append(", ");
                    names.append(dir.getParent() != null ? dir.getParent().getFileName() : dir.getFileName());
                }
            }
        } catch (Throwable t) {
            CairnHost.log("look-mod check skipped: " + t);
        }
        which = names.toString();
        if (!which.isEmpty()) CairnHost.log("look mods found (" + which + "): grass and bushes use their pictures, not Cairn's cards");
        return !which.isEmpty();
    }

    private static boolean looksLikeFoliage(Path modDir) {
        Path media = modDir.resolve("media");
        if (!Files.isDirectory(media)) return false;
        for (String sub : new String[]{"texturepacks", "textures", "tiles"}) {
            Path d = media.resolve(sub);
            if (!Files.isDirectory(d)) continue;
            try (Stream<Path> s = Files.walk(d, 4)) {
                if (s.anyMatch(p -> {
                    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (!(n.endsWith(".pack") || n.endsWith(".png") || n.endsWith(".tiles"))) return false;
                    for (String w : WORDS) if (n.contains(w)) return true;
                    return false;
                })) return true;
            } catch (Exception ignored) { }
        }
        return false;
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds files shipped in loaded mod folders (first match wins, cached). Main thread. */
public final class ModFiles {

    private static List<Path> roots;
    private static final Map<String, Path> cache = new HashMap<>();
    private static final Path MISSING = Path.of("");

    private ModFiles() {}

    /** Resets the cache (mods can change between games). */
    static void reset() {
        roots = null;
        cache.clear();
    }

    static List<Path> roots() {
        if (roots == null) roots = ModFolders.loaded();
        return roots;
    }

    /** @param rel path relative to a mod folder, e.g. "media/cairn/sky/skybox_clear.png" */
    public static Path find(String rel) {
        TexturePacks.generation();   // enabled texture packs changed -> cache reset
        Path hit = cache.get(rel);
        if (hit == null) {
            hit = MISSING;
            // an enabled texture pack wins over the mods' own files
            Path packed = rel.startsWith("media/cairn/") ? TexturePacks.file(rel.substring("media/cairn/".length())) : null;
            if (packed != null) hit = packed;
            else for (Path r : roots()) {
                Path p = r.resolve(rel);
                if (Files.isRegularFile(p)) { hit = p; break; }
            }
            cache.put(rel, hit);
        }
        return hit == MISSING ? null : hit;
    }
}

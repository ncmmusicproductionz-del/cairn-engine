/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import zombie.ZomboidFileSystem;
import zombie.gameStates.ChooseGameInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Root folders of the currently loaded mods (both the version folder and common/). */
final class ModFolders {

    private ModFolders() {}

    static List<Path> loaded() {
        Set<Path> out = new LinkedHashSet<>();
        List<String> ids;
        try {
            ids = ZomboidFileSystem.instance.getModIDs();
        } catch (Throwable t) {
            CairnHost.log("could not list loaded mods: " + t);
            return List.of();
        }
        if (ids == null) return List.of();
        for (String id : ids) {
            try {
                ChooseGameInfo.Mod mod = ChooseGameInfo.getModDetails(id);
                if (mod == null) continue;
                add(out, mod.getVersionDir());
                add(out, mod.getCommonDir());
                add(out, mod.getDir());
            } catch (Throwable t) {
                CairnHost.log("could not resolve folder for mod " + id + ": " + t);
            }
        }
        return new ArrayList<>(out);
    }

    private static void add(Set<Path> out, String dir) {
        if (dir == null || dir.isEmpty()) return;
        Path p = Path.of(dir).toAbsolutePath().normalize();
        if (Files.isDirectory(p)) out.add(p);
    }
}

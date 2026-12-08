/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * The custom maps folder outside the game (user.home points at a scratch folder): the Cairn Maps
 * mod is made around it, a new map comes from the template, and a map is "ready" once it has its
 * cells and spawn points. Usage: java -Duser.home=<scratch> cairn.host.CairnMapsTest
 */
public final class CairnMapsTest {
    static int passed, failed;

    static void check(String what, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
    }

    public static void main(String[] a) throws Exception {
        Path maps = CairnMaps.folder();
        Path mod = maps.getParent().getParent().getParent();
        check("the maps folder is the Cairn Maps mod's media/maps (" + maps + ")", maps.endsWith(Path.of("mods", "CairnMaps", "42", "media", "maps")) && Files.isDirectory(maps));
        String info = Files.readString(mod.resolve("42").resolve("mod.info"));
        check("the mod has a mod.info with its id", info.contains("id=CairnMaps") && info.contains("name=Cairn Maps"));
        check("and a README and a common folder", Files.exists(mod.resolve("README.txt")) && Files.isDirectory(mod.resolve("common")));
        String n1 = CairnMaps.create("My Map"), n2 = CairnMaps.create("My Map");
        check("new maps get their own folders (" + n1 + ", " + n2 + ")", n1.equals("My Map") && n2.equals("My Map 2"));
        check("odd characters leave the name (" + CairnMaps.clean("a:b/c*?") + ")", CairnMaps.clean("a:b/c*?").equals("abc"));
        List<CairnMaps.MapInfo> list = CairnMaps.list();
        check("both are listed", list.size() == 2);
        CairnMaps.MapInfo m = list.get(0);
        check("a template map has its title, a spawnpoints.lua, and needs its cells (" + m.status() + ")",
                m.title().equals("My Map") && m.spawns() && m.status().startsWith("needs its map cells"));
        Files.writeString(maps.resolve("My Map").resolve("0_0.lotheader"), "x");
        Files.writeString(maps.resolve("My Map").resolve("world_0_0.lotpack"), "x");
        m = CairnMaps.list().get(0);
        check("with its cells it is ready (" + m.cells() + " cell)", m.status().equals("ready") && m.cells() == 1);
        Files.createDirectories(maps.resolve("Empty"));
        check("a folder without a map.info says so", CairnMaps.list().stream().anyMatch(x -> x.folder().equals("Empty") && x.status().equals("needs a map.info")));
        check("folder() again keeps everything (no reset)", CairnMaps.list().size() == 3 && Files.readString(mod.resolve("42").resolve("mod.info")).equals(info));

        // KnoxMap: two maps written by KnoxMap's own installer (tools/make_map_mod.py package), copied in
        Path fixture = Path.of(a.length > 0 ? a[0] : "src/gltest/resources/knoxmap/mods");
        Path mods = KnoxMaps.modsFolder();
        check("KnoxMap installs into the game's mods folder, next to Cairn Maps (" + mods + ")", mods.equals(mod.getParent()));
        check("Cairn's own maps mod isn't taken for a KnoxMap map", KnoxMaps.list().isEmpty());
        try (var walk = Files.walk(fixture)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path to = mods.resolve(fixture.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(to); else Files.copy(p, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.createDirectories(mods.resolve("SomeOtherMap/common/media/maps/Other"));
        Files.writeString(mods.resolve("SomeOtherMap/mod.info"), "name=Other\nid=SomeOtherMap\n");
        Files.writeString(mods.resolve("SomeOtherMap/common/media/maps/Other/map.info"), "title=Other\n");
        List<KnoxMaps.Map> knox = KnoxMaps.list();
        check("both KnoxMap maps are found, and only those (" + knox.size() + ")", knox.size() == 2);
        KnoxMaps.Map big = knox.get(0), town = knox.get(1);
        check("the town: mod id, title from map.info, its cells and spawn points (" + town + ")",
                town.modId().equals("selftest_town") && town.title().equals("Selftest: Town") && town.cells() == 2 && town.spawns()
                        && town.status().equals("ready") && !town.big() && town.require().isEmpty());
        check("the city: 41 cells is a big map, and it needs Erika's Tiles", big.cells() == 41 && big.big() && big.require().equals("Erikas_Tiles"));
        check("its map folder is the one the game reads", Files.isRegularFile(big.modRoot().resolve("common/media/maps").resolve(big.mapFolder()).resolve("map.info")));
        check("a big map on 16 GB: 5 GB, at least the normal 4 GB (" + KnoxMaps.bigMapLimit(16301) + ")", KnoxMaps.bigMapLimit(16301) == 5120);
        check("8 GB: the normal 3 GB stays (" + KnoxMaps.bigMapLimit(8 * 1024) + ")", KnoxMaps.bigMapLimit(8 * 1024) == 3072);
        check("32 GB: 10 GB (" + KnoxMaps.bigMapLimit(32 * 1024) + ")", KnoxMaps.bigMapLimit(32 * 1024) == 10240);
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }
}

package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * A piece of the map for Blender: per tile and floor, what the ground is, which walls, doors, windows and fences
 * stand on its north and west edges, and whether it holds a tree or something solid; the ground's height too.
 * One line per tile: "x y z ground flags height". -Dcairn.mapexport=x0,y0,x1,y1,file
 */
final class MapExport {
    private MapExport() {}

    static String ground(RiverMap m, int[] ids) {
        String g = "";
        for (int id : ids) {
            String n = m.names.get(id).toLowerCase(Locale.ROOT);
            if ((m.flagsOf(id) & RiverMap.WATER) != 0 || n.contains("water")) return "water";
            if (n.startsWith("blends_natural") || n.startsWith("floors_exterior_natural")) g = n.contains("dirt") || n.contains("sand") ? "dirt" : "grass";
            else if (n.startsWith("blends_street") || n.contains("street") || n.contains("road") || n.contains("asphalt")) g = "road";
            else if (n.contains("sidewalk") || n.contains("pavement") || n.contains("concrete")) g = g.equals("road") ? g : "pavement";
            else if (n.startsWith("floors_interior") || n.contains("carpet") || n.contains("tile")) g = g.isEmpty() ? "floor" : g;
            else if (n.startsWith("floors_exterior")) g = g.isEmpty() ? "yard" : g;
        }
        return g;
    }

    static void export(String spec) {
        String[] p = spec.split(",");
        int x0 = Integer.parseInt(p[0].trim()), y0 = Integer.parseInt(p[1].trim()), x1 = Integer.parseInt(p[2].trim()), y1 = Integer.parseInt(p[3].trim());
        Path out = Path.of(p[4].trim());
        RiverMap m = TestArea.map;
        StringBuilder b = new StringBuilder("# x y z ground flags height  (flags: RiverMap bits)\n");
        int n = 0;
        for (int z = 0; z < 3; z++)
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    int[] ids = m.tilesAt(x, y, z);
                    if (ids == null || ids.length == 0) continue;
                    int f = 0;
                    for (int id : ids) f |= m.flagsOf(id);
                    String g = ground(m, ids);
                    if (g.isEmpty() && (f & (RiverMap.WALL_N | RiverMap.WALL_W | RiverMap.FENCE_N | RiverMap.FENCE_W | RiverMap.SOLID | RiverMap.TREE | RiverMap.FLOOR)) == 0) continue;
                    float h = z == 0 ? Ground.at(x + 0.5f, y + 0.5f) : 0f;
                    b.append(x).append(' ').append(y).append(' ').append(z).append(' ').append(g.isEmpty() ? "-" : g).append(' ').append(f).append(' ').append(String.format(Locale.ROOT, "%.2f", h)).append('\n');
                    n++;
                }
        try { Files.writeString(out, b.toString()); } catch (Exception e) { System.out.println("map export failed: " + e); return; }
        System.out.println("CHECK map export: " + n + " tiles of " + x0 + "," + y0 + " to " + x1 + "," + y1 + " -> " + out);
    }
}

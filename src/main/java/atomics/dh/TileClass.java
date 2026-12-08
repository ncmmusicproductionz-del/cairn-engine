/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import java.util.Locale;

/** Maps Project Zomboid tile names (from .lotheader dictionaries) to LOD ground classes and flags. */
final class TileClass {
    private TileClass() {}

    // ground classes (low 5 bits)
    static final int G_NONE = 0, G_GRASS_DARK = 1, G_GRASS = 2, G_GRASS_LIGHT = 3, G_SAND = 4, G_DIRT = 5,
            G_GRAVEL = 6, G_ASPHALT = 7, G_CONCRETE = 8, G_PAVING = 9, G_WATER = 10, G_RAIL = 11,
            G_INTERIOR = 12, G_FOREST = 13, G_DIRT_DARK = 14, G_COUNT = 15;

    static final int IS_GROUND = 1 << 5, TREE = 1 << 6, CONIFER = 1 << 7, WALL = 1 << 8, ROOF = 1 << 9,
            RAIL = 1 << 10, WATER = 1 << 11, MARK = 1 << 12;

    /** sRGB-ish base colours per ground class. */
    static final float[][] GROUND_RGB = {
            {0.34f, 0.42f, 0.22f}, // none -> grass
            {0.28f, 0.37f, 0.17f}, // grass dark
            {0.34f, 0.43f, 0.20f}, // grass
            {0.42f, 0.49f, 0.25f}, // grass light
            {0.72f, 0.66f, 0.50f}, // sand
            {0.45f, 0.37f, 0.27f}, // dirt
            {0.50f, 0.47f, 0.42f}, // gravel
            {0.21f, 0.21f, 0.22f}, // asphalt
            {0.52f, 0.52f, 0.50f}, // concrete / sidewalk
            {0.56f, 0.50f, 0.44f}, // paving
            {0.15f, 0.26f, 0.32f}, // water
            {0.32f, 0.28f, 0.24f}, // rail
            {0.58f, 0.54f, 0.48f}, // interior floor
            {0.20f, 0.29f, 0.13f}, // forest floor
            {0.36f, 0.29f, 0.21f}, // dark dirt
    };

    static boolean natural(int g) {
        return g == G_NONE || g == G_GRASS_DARK || g == G_GRASS || g == G_GRASS_LIGHT || g == G_DIRT
                || g == G_DIRT_DARK || g == G_SAND || g == G_FOREST;
    }

    private static int suffix(String s) {
        int u = s.lastIndexOf('_');
        if (u < 0 || u == s.length() - 1) return -1;
        try { return Integer.parseInt(s.substring(u + 1)); } catch (NumberFormatException e) { return -1; }
    }

    static int classify(String name) {
        if (name == null) return 0;
        String s = name.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return 0;
        // painted road lines (white and yellow), parking bays: drawn on the LOD roads
        if (s.startsWith("street_trafficlines")) return MARK;
        if (s.startsWith("blends_natural_02") || s.startsWith("water_")) return IS_GROUND | WATER | G_WATER;
        if (s.startsWith("railroad")) return IS_GROUND | RAIL | G_RAIL;
        if (s.startsWith("blends_street") || s.startsWith("street_")) return IS_GROUND | G_ASPHALT;
        if (s.startsWith("blends_natural_01")) {
            int i = suffix(s);
            int g;
            switch (i < 0 ? 2 : (i >> 4)) {
                case 0: g = G_SAND; break;
                case 1: g = G_GRASS_DARK; break;
                case 2: g = G_GRASS; break;
                case 3: g = G_GRASS_LIGHT; break;
                case 4: g = G_DIRT; break;
                case 5: g = G_GRAVEL; break;
                case 6: g = G_DIRT_DARK; break;
                case 7: g = G_DIRT; break;
                default: g = G_GRASS;
            }
            return IS_GROUND | g;
        }
        if (s.startsWith("blends_grassoverlays") || s.startsWith("floors_exterior_natural")) return IS_GROUND | G_GRASS;
        if (s.startsWith("floors_exterior_street")) return IS_GROUND | G_CONCRETE;
        if (s.startsWith("floors_exterior_tilesandstone")) return IS_GROUND | G_PAVING;
        if (s.startsWith("floors_exterior")) return IS_GROUND | G_CONCRETE;
        if (s.startsWith("floors_")) return IS_GROUND | G_INTERIOR;
        if (s.startsWith("blends_")) return IS_GROUND | G_GRASS;
        if (s.startsWith("walls_")) return WALL;
        if (s.startsWith("roofs_")) return ROOF;
        boolean tree = (s.startsWith("e_") && !s.contains("grass") && !s.contains("snow") && !s.contains("bush")
                && !s.contains("flower") && !s.contains("plant"))
                || s.startsWith("vegetation_trees") || s.startsWith("trees_");
        if (tree) {
            boolean conifer = s.contains("pine") || s.contains("hemlock") || s.contains("spruce") || s.contains("fir")
                    || s.contains("cedar") || s.contains("holly");
            return TREE | (conifer ? CONIFER : 0);
        }
        return 0;
    }
}

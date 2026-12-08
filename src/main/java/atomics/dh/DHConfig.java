/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

/** Live settings, pushed from Lua (PZ3DDistantHorizons.lua) through AtomicsDHAPI. */
public final class DHConfig {
    private DHConfig() {}

    /** Distant LOD world on/off. */
    public static volatile boolean enabled = true;
    /** How far the LOD world reaches, in tiles from the camera. */
    public static volatile int lodDistance = 4096;
    /** 0 Low, 1 Medium, 2 High, 3 Ultra: how far each detail level reaches. */
    public static volatile int quality = 3;
    public static volatile boolean trees = true;
    public static volatile boolean buildings = true;
    /** Real (full detail) 3D world radius in tiles. 0 = whole loaded area (PZ3D default). */
    public static volatile int realRadius = 128;
    /** 0 = clear to the edge, 1 = normal, 2 = heavy haze. */
    public static volatile float haze = 1f;
    public static volatile float brightness = 1f;
    /** Also draw the LOD world while a shaderpack is active. */
    public static volatile boolean withShaders = true;
    public static volatile boolean diskCache = true;
    /**
     * Parsed map cells kept in memory while the LOD world builds (each 448 KB; the disk cache
     * makes a re-read cheap). 48 = 21 MB (Cairn 1.17 default; it was 192 = 86 MB).
     */
    public static volatile int cellCache = 48;
    // ATOMICSTEXTURES3D roof pack (com.pavelvoronin.pz3d.RoofKit) - applies to roofs built after a change
    public static volatile boolean roofKit = true;
    public static volatile boolean kitRidges = true;
    public static volatile boolean kitParapets = true;
    public static volatile boolean kitChimneys = true;
    public static volatile boolean kitHvac = true;
    /** Roof surface detail from the AtomicHD references: 0 off, 1 low, 2 medium, 3 high. */
    public static volatile int kitShingles = 2;
    public static volatile boolean kitDormers = true;
    /** Concrete / tar flat roofs with stains and fan condenser units. */
    public static volatile boolean kitFlatDetail = true;
    /** Ribbed metal roofs + box vents on warehouses and big low-pitched buildings. */
    public static volatile boolean kitMetal = true;

    // ---- Cairn's experimental tab
    /** Windows on distant buildings (some lit at night). Shader only. */
    public static volatile boolean windows = false;
    /** Animated water mirroring the sky, with sun glints. Shader only. */
    public static volatile boolean waterShine = false;
    /** Every tile's own colour, blended smoothly, in the nearer LOD rings (rebuilds the meshes). */
    public static volatile boolean richGround = false;
    /** Every tree in the nearest LOD ring, one by one (rebuilds the meshes). */
    public static volatile boolean denseTrees = false;

    /** Walls and roofs wear the map's real wall and roof sprites (rebuilds the meshes). */
    public static volatile boolean texBuildings = false;
    /** Roofs follow each building's real footprint: hips and ridges, flat on big buildings (rebuilds). */
    public static volatile boolean realRoofs = false;
    /** Painted road lines where the map has them, centre lines worked out where it doesn't (rebuilds). */
    public static volatile boolean roadLines = false;

    /** Sets the experiments; the ones that change meshes rebuild them. */
    public static void setExperiments(boolean win, boolean water, boolean ground, boolean dense) {
        setExperiments(win, water, ground, dense, texBuildings, realRoofs, roadLines);
    }

    public static void setExperiments(boolean win, boolean water, boolean ground, boolean dense,
                                      boolean tex, boolean roofs, boolean roads) {
        windows = win;
        waterShine = water;
        if (ground != richGround || dense != denseTrees || tex != texBuildings || roofs != realRoofs || roads != roadLines) {
            richGround = ground;
            denseTrees = dense;
            texBuildings = tex;
            realRoofs = roofs;
            roadLines = roads;
            meshVersion++;
        }
    }

    /** Bumped whenever a setting that changes mesh content changes. */
    public static volatile int meshVersion = 1;

    static float qualityScale() {
        switch (quality) {
            case 0: return 0.65f;
            case 2: return 1.5f;
            case 3: return 2.2f;
            default: return 1f;
        }
    }

    public static void setMeshSettings(int q, boolean t, boolean b) {
        q = Math.max(0, Math.min(3, q));
        if (q != quality || t != trees || b != buildings) {
            quality = q; trees = t; buildings = b;
            meshVersion++;
        }
    }
}

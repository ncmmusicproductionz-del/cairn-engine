/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.GeometryBuilder;
import cairn.frame.ProceduralTextures;
import cairn.frame.RoofMesh;
import cairn.frame.TexInfo;
import cairn.view.CameraRig;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.RoomDef;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.areas.IsoBuilding;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Whole roofs for the buildings around the player (main thread).
 *
 * The footprint comes from the building's rooms (the map data the LOD world reads too): for each
 * floor, the tiles that have a room on that floor and none on the floor above get a roof at the
 * top of that floor's walls. Only buildings that have pitched roof tiles in the game get a pitched
 * roof (flat-roofed stores keep the game's own roof floor). The game's roof tiles under a Cairn
 * roof are skipped, so the two never overlap.
 */
final class Roofs {

    private static final float H = CameraRig.LEVEL_HEIGHT;
    private static final float[][] PALETTE = {
            {0.30f, 0.30f, 0.32f}, {0.36f, 0.27f, 0.22f}, {0.45f, 0.24f, 0.2f}, {0.24f, 0.28f, 0.33f}, {0.38f, 0.36f, 0.33f}};

    private final LooseTextures loose;
    private final SpriteTints tints;
    private final Set<Long> hidden = new HashSet<>();
    /** Sloped game roof tiles at the rim of a flat-roofed building (ticket 15:43): drawn flat, not as slopes. */
    private final Set<Long> flatRim = new HashSet<>();
    private final Map<Long, String> roofTiles = new HashMap<>();
    private final Map<BuildingDef, String> wallSprite = new IdentityHashMap<>();
    /** Roof shapes by building and floor (footprints don't change while playing). */
    private final Map<Long, RoofMesh.Shape> shapes = new HashMap<>();
    private final Set<BuildingDef> buildings = java.util.Collections.newSetFromMap(new IdentityHashMap<>());

    Roofs(LooseTextures loose, SpriteTints tints) {
        this.loose = loose;
        this.tints = tints;
    }

    /** Cairn's shingle texture, for the Odin pitched roofs (main thread, set each scan). */
    static TexInfo shinglesTex;

    /** What an add-on roof style needs from the world scanner. */
    interface Services {
        float[] light(int x, int y, int z);
        TexInfo art(String sprite);
        boolean opaque(String sprite, int px, int py);
    }

    private Services services;
    /** The add-on style for this scan (null = Cairn's own roofs), and whether Cairn may draw its own. */
    private cairn.api.RoofStyle style;
    private boolean ownRoofs = true, vanillaLook;

    void services(Services s) { services = s; }

    /** The game's roof art on Cairn's roofs (setting gameRoofArt, on by default). */
    private final GameRoofArt gameArt = new GameRoofArt();

    /** Before {@link #prepare}: the add-on style to use, and whether Cairn's own roofs may be drawn. */
    void style(cairn.api.RoofStyle st, boolean own, boolean vanilla) { style = st; ownRoofs = own; vanillaLook = vanilla; }

    /** New world: forget cached roof shapes. */
    void reset() { shapes.clear(); gameArt.reset(); }

    static long key(int x, int y, int z) {
        return (((long) x & 0xFFFFF) << 28) | (((long) y & 0xFFFFF) << 8) | ((long) (z + 32) & 0xFF);
    }

    /** True when the game's roof art on this square is replaced by a Cairn roof. */
    boolean hides(int x, int y, int z) { return hidden.contains(key(x, y, z)); }

    /** True for a sloped game roof tile on the rim of a flat roof: it lies flat with the roof. */
    boolean flatRim(int x, int y, int z) { return flatRim.contains(key(x, y, z)); }

    /**
     * True when the game's roof art here sits on or right beside a square Cairn's roof replaces: the
     * game's eave and edge pieces stand one tile outside the walls, where they showed as a band of
     * stretched slats along every 3D roof's edge.
     */
    boolean hidesNear(int x, int y, int z) {
        // the game's eave and trim pieces (roofs_accents_*) often stand one level below the roof they belong to
        // (on the top floor's edge): look at the level above and below too, or they lay a white stripe across
        // the 3D roof's slope
        for (int dz = -1; dz <= 1; dz++)
            for (int dy = -1; dy <= 1; dy++)
                for (int dx = -1; dx <= 1; dx++)
                    if (hidden.contains(key(x + dx, y + dy, z + dz))) return true;
        return false;
    }

    static boolean isRoofArt(IsoObject o) {
        IsoObjectType t = o.getType();
        if (t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT) return true;
        String n = o.getSprite() == null ? null : o.getSprite().getName();
        // roof tiles, and the triangular gable-end walls that stand on top of the top floor
        return n != null && (n.startsWith("roofs_") || n.startsWith("walls_exterior_roofs"));
    }

    /**
     * Before the scan: find the buildings and the game's pitched roof tiles in the area, then
     * build Cairn's roofs. {@code skip} = the building the player is in, in the iso view (its roof
     * is cut away like the floors above).
     */
    void prepare(IsoCell cell, int tx, int ty, int zMin, int zMax, int radius, BuildingDef skip, int skipAboveLevel,
                 GeometryBuilder geo) {
        hidden.clear();
        flatRim.clear();
        roofTiles.clear();
        buildings.clear();
        wallSprite.clear();
        for (int z = zMin; z <= zMax + 2; z++) {
            for (int y = ty - radius; y <= ty + radius; y++) {
                for (int x = tx - radius; x <= tx + radius; x++) {
                    IsoGridSquare sq = cell.getGridSquare(x, y, z);
                    if (sq == null) continue;
                    IsoBuilding b = sq.getBuilding();
                    if (b != null && b.getDef() != null) {
                        if (buildings.add(b.getDef())) {
                            String w = frontWall(cell, b.getDef());
                            if (w != null) wallSprite.put(b.getDef(), w);
                        }
                        if (!wallSprite.containsKey(b.getDef())) {
                            String w = wallOn(sq);
                            if (w != null) wallSprite.put(b.getDef(), w);
                        }
                    }
                    IsoObject f = sq.getFloor();
                    if (f != null && isPitched(f.getType())) roofTiles.put(key(x, y, z), name(f));
                    List<IsoObject> objs = sq.getObjects();
                    for (int i = 0, n = objs.size(); i < n; i++) {
                        IsoObject o = objs.get(i);
                        if (o != null && o != f && isPitched(o.getType())) roofTiles.put(key(x, y, z), name(o));
                    }
                }
            }
        }
        RoofMesh.detailed = CairnSettings.flag("roofDetail", false);
        RoofMesh.light = CairnSettings.flag("roofLight", false);
        if (RoofMesh.light) RoofMesh.detailed = false;
        // 1.46: the standalone engine's roofs in the game's look too: the game's roof art with shingle rows down the
        // slopes, raised ridge and hip caps, valley flashing and chimneys (players asked for the engine's roofs)
        RoofMesh.remastered = CairnSettings.flag("roofRemaster", true) && !RoofMesh.light;
        TexInfo shingles = loose.generated("shingles", ProceduralTextures::shingles);
        shinglesTex = loose.generated("roofTiles", ProceduralTextures::roofTiles);
        for (BuildingDef b : buildings) {
            try {
                roof(b, b == skip ? skipAboveLevel : Integer.MAX_VALUE, shingles, geo);
            } catch (RuntimeException e) {
                CairnHost.log("roof skipped for a building: " + e);
            }
        }
    }

    private static boolean isPitched(IsoObjectType t) {
        return t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT;
    }

    private static String name(IsoObject o) {
        return o.getSprite() == null ? null : o.getSprite().getName();
    }

    /**
     * The art most used on the building's front (south / east) outside walls, from the top floor
     * down: the gables wear its colour. Any wall on a room tile can be an inside wall with
     * wallpaper (pink or green gables), and map makers often give the north / west outside walls
     * other art too, so only walls standing on an outside tile against the building count.
     */
    private static String frontWall(IsoCell cell, BuildingDef def) {
        List<RoomDef> rooms = def.getRooms();
        if (rooms == null || rooms.isEmpty()) return null;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (RoomDef r : rooms) { minZ = Math.min(minZ, r.getZ()); maxZ = Math.max(maxZ, r.getZ()); }
        for (int z = maxZ; z >= Math.max(0, minZ); z--) {
            Map<String, int[]> count = new HashMap<>();
            for (int y = def.getY() - 1; y <= def.getY2() + 1; y++) {
                for (int x = def.getX() - 1; x <= def.getX2() + 1; x++) {
                    IsoGridSquare sq = cell.getGridSquare(x, y, z);
                    if (sq == null || sq.getRoom() != null) continue;
                    List<IsoObject> objs = sq.getObjects();
                    for (int i = 0, n = objs.size(); i < n; i++) {
                        IsoObject o = objs.get(i);
                        String nm = o == null ? null : name(o);
                        if (nm == null || !nm.startsWith("walls_") || nm.startsWith("walls_interior") || o.getProperties() == null) continue;
                        boolean nw = o.getProperties().has(IsoFlagType.WallNW);
                        boolean north = nw || o.getProperties().has(IsoFlagType.WallN);
                        boolean west = nw || o.getProperties().has(IsoFlagType.WallW);
                        if ((north && inBuilding(cell.getGridSquare(x, y - 1, z), def))
                                || (west && inBuilding(cell.getGridSquare(x - 1, y, z), def))) {
                            count.computeIfAbsent(nm, k -> new int[1])[0]++;
                        }
                    }
                }
            }
            String best = null;
            int most = 0;
            for (Map.Entry<String, int[]> e : count.entrySet()) {
                if (e.getValue()[0] > most) { most = e.getValue()[0]; best = e.getKey(); }
            }
            if (best != null) return best;
        }
        return null;
    }

    private static boolean inBuilding(IsoGridSquare sq, BuildingDef def) {
        if (sq == null || sq.getRoom() == null) return false;
        IsoBuilding b = sq.getBuilding();
        return b != null && b.getDef() == def;
    }

    private static String wallOn(IsoGridSquare sq) {
        List<IsoObject> objs = sq.getObjects();
        for (int i = 0, n = objs.size(); i < n; i++) {
            IsoObject o = objs.get(i);
            if (o == null || o.getProperties() == null) continue;
            if (o.getProperties().has(IsoFlagType.WallN) || o.getProperties().has(IsoFlagType.WallW) || o.getProperties().has(IsoFlagType.WallNW)) {
                return name(o);
            }
        }
        return null;
    }

    private void roof(BuildingDef b, int maxLevel, TexInfo shingles, GeometryBuilder geo) {
        List<RoomDef> rooms = b.getRooms();
        if (rooms == null || rooms.isEmpty()) return;
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (RoomDef r : rooms) {
            for (RoomDef.RoomRect rr : r.getRects()) {
                minX = Math.min(minX, rr.getX()); minY = Math.min(minY, rr.getY());
                maxX = Math.max(maxX, rr.getX2()); maxY = Math.max(maxY, rr.getY2());
            }
            minZ = Math.min(minZ, r.getZ()); maxZ = Math.max(maxZ, r.getZ());
        }
        int w = maxX - minX, d = maxY - minY;
        if (w <= 0 || d <= 0 || w > 64 || d > 64) return;     // big buildings have flat roofs
        int levels = maxZ - minZ + 1;
        boolean[][][] occ = new boolean[levels + 1][d][w];
        for (RoomDef r : rooms) {
            int lz = r.getZ() - minZ;
            for (RoomDef.RoomRect rr : r.getRects()) {
                for (int y = rr.getY(); y < rr.getY2(); y++) for (int x = rr.getX(); x < rr.getX2(); x++) occ[lz][y - minY][x - minX] = true;
            }
        }
        float[] wallCol = tints.of(wallSprite.get(b));
        if (wallCol == null) wallCol = new float[]{0.72f, 0.68f, 0.6f};
        {   // the wall sprite's average is darkened by mortar, outlines and its shaded edges: lift it the way the
            // roof colour is lifted, or brick gables read as a dark maroon hole
            float wl = 0.2126f * wallCol[0] + 0.7152f * wallCol[1] + 0.0722f * wallCol[2];
            if (wl < 0.40f) {
                float k = (0.40f - wl) / Math.max(0.05f, 1f - wl);
                wallCol = new float[]{wallCol[0] + (1 - wallCol[0]) * k * 0.7f, wallCol[1] + (1 - wallCol[1]) * k * 0.7f,
                        wallCol[2] + (1 - wallCol[2]) * k * 0.7f};
            }
        }
        for (int lz = 0; lz < levels; lz++) {
            int z = minZ + lz;
            if (z + 1 > maxLevel) continue;
            if (z < 0) continue;      // basements: the part outside the house is underground, not under a roof
            // with a margin: porches and carports under the same roof are outside the rooms
            final int M = 3;
            int gw = w + 2 * M, gd = d + 2 * M;
            boolean[][] top = new boolean[gd][gw];
            boolean any = false;
            for (int y = 0; y < d; y++) for (int x = 0; x < w; x++) {
                top[y + M][x + M] = occ[lz][y][x] && !occ[lz + 1][y][x];
                any |= top[y + M][x + M];
            }
            if (!any) continue;
            String roofSprite = pitchedTileOver(top, minX - M, minY - M, z);
            if (roofSprite == null) {             // flat roof in the game: keep the game's roof floor, add a parapet and AC units
                try { NativeRoofs.flat(geo, top, minX - M, minY - M, (z + 1) * H, wallCol, b.getID() * 31 + lz); }
                catch (Throwable t) { CairnHost.log("flat roof extras skipped: " + t); }
                geo.layer(0).untextured().color(1, 1, 1).light(1, 1, 1);
                continue;
            }
            // a flat-roofed building with a sloped canopy or awning along its front is still a flat roof: only a
            // building whose top is mostly covered by the game's sloped roof tiles gets Cairn's 3D roof
            if (pitchedShare(top, minX - M, minY - M, z) < CairnSettings.number("pitchedShare", 0.34f, 0f, 1f)) {
                // its few sloped tiles over the rooms (a mansard rim) lie flat; awnings over no room keep their slope
                if (CairnSettings.flag("flatRims", true))
                    for (int y = 0; y < gd; y++) for (int x = 0; x < gw; x++) {
                        if (!top[y][x]) continue;
                        long kk = key(minX - M + x, minY - M + y, z + 1);
                        if (roofTiles.containsKey(kk)) flatRim.add(kk);
                    }
                try { NativeRoofs.flat(geo, top, minX - M, minY - M, (z + 1) * H, wallCol, b.getID() * 31 + lz); }
                catch (Throwable t) { CairnHost.log("flat roof extras skipped: " + t); }
                geo.layer(0).untextured().color(1, 1, 1).light(1, 1, 1);
                continue;
            }
            // ceilings: the rooms under a pitched roof have no floor above to show as a ceiling
            geo.layer(0).untextured().color(0.86f, 0.85f, 0.82f).light(0.8f, 0.8f, 0.8f);
            float ceil = (z + 1) * H - 0.06f;
            for (int y = 0; y < gd; y++) for (int x = 0; x < gw; x++) {
                if (top[y][x]) geo.oneSided(true).horizontal(minX - M + x, minY - M + y, minX - M + x + 1, minY - M + y + 1, ceil, false);
            }
            geo.oneSided(false);
            // grow the footprint over the game's pitched roof tiles that join it (porch roofs)
            for (int round = 0; round < M; round++) {
                boolean[][] next = new boolean[gd][gw];
                for (int y = 0; y < gd; y++) for (int x = 0; x < gw; x++) {
                    next[y][x] = top[y][x];
                    if (top[y][x]) continue;
                    boolean touches = (y > 0 && top[y - 1][x]) || (y < gd - 1 && top[y + 1][x]) || (x > 0 && top[y][x - 1]) || (x < gw - 1 && top[y][x + 1]);
                    if (!touches) continue;
                    int wx = minX - M + x, wy = minY - M + y;
                    if (roofTiles.containsKey(key(wx, wy, z + 1)) && !roomAbove(occ, lz, x - M, y - M, w, d)) next[y][x] = true;
                }
                top = next;
            }
            final int ox = minX - M, oy = minY - M;
            float[] col = tints.of(roofSprite);
            if (col == null) col = PALETTE[Math.floorMod((int) b.getID(), PALETTE.length)];
            // the sprite's average is darkened by its outlines and shading: lift it so the shingles read
            float lum = 0.2126f * col[0] + 0.7152f * col[1] + 0.0722f * col[2];
            if (lum < 0.32f) {
                float k = (0.32f - lum) / Math.max(0.05f, 1f - lum);
                col = new float[]{col[0] + (1 - col[0]) * k * 0.6f + 0.32f * k * 0.4f, col[1] + (1 - col[1]) * k * 0.6f + 0.32f * k * 0.4f,
                        col[2] + (1 - col[2]) * k * 0.6f + 0.32f * k * 0.4f};
            }
            float[] light = {0.95f, 0.95f, 0.95f};
            long ck = ((b.getID() * 64 + lz) * 2 + (RoofMesh.detailed ? 1 : 0)) * 2 + (RoofMesh.light ? 1 : 0);
            final boolean[][] fp = top;
            boolean drawn = false;
            if (style != null && services != null) {
                try {
                    drawn = style.roof(new Job(geo, fp, ox, oy, z, (z + 1) * H, minZ * H, (b.getID() * 64 + lz), wallCol, tints.of(roofSprite)));
                } catch (RuntimeException e) {
                    CairnHost.log("roof style " + style.name() + " failed: " + e);
                }
                geo.layer(0).untextured().color(1, 1, 1).light(1, 1, 1);
            }
            if (!drawn && !ownRoofs) continue;     // vanilla look without the add-on's roof: the game's roof art stays
            if (!drawn) {
            RoofMesh.Shape shape = shapes.computeIfAbsent(ck, k -> RoofMesh.shape(fp, RoofMesh.Style.house()));
            if (shape != null) {
                // the game's own roof tiles on Cairn's roof shape, in every view; Cairn's shingles if none fit
                RoofMesh.Surface art = null;
                if (services != null && CairnSettings.flag("gameRoofArt", true)) {
                    try {
                        art = gameArt.surface(new Job(geo, fp, ox, oy, z, (z + 1) * H, minZ * H, (b.getID() * 64 + lz), wallCol, tints.of(roofSprite)));
                    } catch (RuntimeException e) {
                        CairnHost.log("roof art skipped: " + e);
                    }
                }
                if (art != null) RoofMesh.emit(geo, shape, ox, oy, (z + 1) * H, minZ * H, RoofMesh.Style.house(), art, col, wallCol, light);
                else RoofMesh.emit(geo, shape, ox, oy, (z + 1) * H, minZ * H, RoofMesh.Style.house(), shingles, col, wallCol, light);
                geo.layer(0).untextured().color(1, 1, 1).light(1, 1, 1);
            }
            }
            // hide the game's roof art over this footprint (and its eave tiles)
            for (int y = -1; y <= gd; y++) for (int x = -1; x <= gw; x++) {
                if (!near(top, x, y)) continue;
                for (int k = 1; k <= 3; k++) hidden.add(key(ox + x, oy + y, z + k));
            }
        }
    }

    /** One roof for an add-on style. */
    private final class Job implements cairn.api.RoofJob {
        private final GeometryBuilder geo;
        private final boolean[][] fp;
        private final int ox, oy, z;
        private final float base, ground;
        private final long key;
        private final float[] wall, roof;
        private Set<String> sprites;

        Job(GeometryBuilder geo, boolean[][] fp, int ox, int oy, int z, float base, float ground, long key, float[] wall, float[] roof) {
            this.geo = geo; this.fp = fp; this.ox = ox; this.oy = oy; this.z = z; this.base = base; this.ground = ground;
            this.key = key; this.wall = wall; this.roof = roof;
        }

        public GeometryBuilder geo() { return geo; }
        public boolean[][] footprint() { return fp; }
        public int originX() { return ox; }
        public int originY() { return oy; }
        public int level() { return z; }
        public float base() { return base; }
        public float ground() { return ground; }
        public float levelHeight() { return H; }
        public long key() { return key; }

        public Set<String> roofSprites() {
            if (sprites == null) {
                sprites = new java.util.LinkedHashSet<>();
                for (int y = -1; y <= fp.length; y++) for (int x = -1; x <= fp[0].length; x++) {
                    if (!near(fp, x, y)) continue;
                    for (int k = 1; k <= 3; k++) {
                        String sp = roofTiles.get(Roofs.key(ox + x, oy + y, z + k));
                        if (sp != null) sprites.add(sp);
                    }
                }
            }
            return sprites;
        }

        public String roofSpriteAt(int x, int y, int zz) { return roofTiles.get(Roofs.key(x, y, zz)); }
        public TexInfo art(String sprite) { return services.art(sprite); }
        public boolean opaque(String sprite, int px, int py) { return services.opaque(sprite, px, py); }
        public float[] lightAt(int x, int y, int zz) { return services.light(x, y, zz); }
        public float[] wallColor() { return wall; }
        public float[] roofColor() { return roof; }
        public boolean vanillaLook() { return vanillaLook; }
    }

    private static boolean roomAbove(boolean[][][] occ, int lz, int x, int y, int w, int d) {
        return x >= 0 && y >= 0 && x < w && y < d && occ[lz + 1][y][x];
    }

    /** Sprite name of a game pitched-roof tile above (or just outside) this footprint, or null. */
    private String pitchedTileOver(boolean[][] top, int ox, int oy, int z) {
        for (int y = -1; y <= top.length; y++) for (int x = -1; x <= top[0].length; x++) {
            if (!near(top, x, y)) continue;
            for (int k = 1; k <= 3; k++) {
                String s = roofTiles.get(key(ox + x, oy + y, z + k));
                if (s != null) return s;
            }
        }
        return null;
    }

    /** How much of the top footprint has one of the game's sloped roof tiles over it (0..1). */
    private float pitchedShare(boolean[][] top, int ox, int oy, int z) {
        int all = 0, covered = 0;
        for (int y = 0; y < top.length; y++) for (int x = 0; x < top[0].length; x++) {
            if (!top[y][x]) continue;
            all++;
            for (int k = 1; k <= 3; k++) if (roofTiles.containsKey(key(ox + x, oy + y, z + k))) { covered++; break; }
        }
        return all == 0 ? 0f : covered / (float) all;
    }

    private static boolean near(boolean[][] t, int x, int y) {
        for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
            int yy = y + dy, xx = x + dx;
            if (yy >= 0 && yy < t.length && xx >= 0 && xx < t[0].length && t[yy][xx]) return true;
        }
        return false;
    }
}

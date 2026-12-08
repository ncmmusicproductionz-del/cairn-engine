package cairn.render;

import cairn.asset.AssetRegistry;
import cairn.frame.BoundObject;
import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
import cairn.frame.TexInfo;
import cairn.view.CameraRig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.glGenerateMipmap;

/**
 * Riverside, read from the player's own game files: the map cells (lotheader + lotpack), the tile
 * properties (newtiledefinitions) and the tile art (texture packs). Nothing is copied anywhere.
 * Active Cairn models stand in for their sprites; everything else wears the game's own art,
 * the way Cairn draws the real game world.
 */
final class RiverMap {
    static final float H = CameraRig.LEVEL_HEIGHT;
    /** Material tag for things the wind moves: the world's vertex shader sways them by their height above the ground. */
    static final float MAT_PLANT = 3f;
    static final int LEVELS = 32;      // the game's maps go up to 32 floors: Louisville's towers use 30 of them
    // tile flags
    static final int FLOOR = 1, WATER = 1 << 1, WALL_N = 1 << 2, WALL_W = 1 << 3, DOOR_N = 1 << 4, DOOR_W = 1 << 5, WINDOW_N = 1 << 6, WINDOW_W = 1 << 7,
            SOLID = 1 << 8, FENCE_N = 1 << 9, FENCE_W = 1 << 10, OVERLAY = 1 << 11, ATTACH_N = 1 << 12, ATTACH_W = 1 << 13, ROOF = 1 << 14, TREE = 1 << 15,
            LAMP = 1 << 16, FRAME_N = 1 << 17, FRAME_W = 1 << 18, SKIP = 1 << 19, STAIRS = 1 << 20, CEILING = 1 << 21, GABLE = 1 << 22, FLATROOF = 1 << 23, WFRAME_N = 1 << 24, WFRAME_W = 1 << 25,
            ATTACH_E = 1 << 26, ATTACH_S = 1 << 27, POST = 1 << 28;      // things on a tile's east or south wall; the game's corner post picture

    final Path media;
    final AssetRegistry assets;
    final List<String> names = new ArrayList<>();
    final Map<String, Integer> nameId = new HashMap<>();
    final Map<String, Integer> props = new HashMap<>();
    final Map<String, String> containers = new HashMap<>();
    final Map<String, Float> capacities = new HashMap<>();
    final Map<String, Byte> stairParts = new HashMap<>();
    final Map<String, int[]> windowOffsets = new HashMap<>();     // open, smashed
    volatile boolean powerOn = true;
    volatile List<int[]> glass = new ArrayList<>();
    final Set<String> noWaterLeft = new HashSet<>(), cleanWater = new HashSet<>();
    /** Planks over an opening: door or window key to how many. */
    final Map<String, Integer> barricades = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<String, Float> barricadeDamage = new java.util.concurrent.ConcurrentHashMap<>();
    /** The key of a barricade between two neighbouring tiles, or null. */
    String barricadeBetween(int x, int y, int z, int dx, int dy) {
        if (barricades.isEmpty() || (dx == 0 && dy == 0)) return null;
        int tx = dx == 1 || dy == 1 ? x + dx : x, ty = dx == 1 || dy == 1 ? y + dy : y;
        boolean north = dy != 0;
        String a = doorKey(tx, ty, z, north), b = windowKey(tx, ty, z, north);
        return barricades.containsKey(a) ? a : barricades.containsKey(b) ? b : null;
    }
    final Set<String> wholeDoors = new HashSet<>(), lockedWindows = new HashSet<>(), bedTiles = new HashSet<>(), waterTiles = new HashSet<>(), dirtyWater = new HashSet<>();
    /** Is one of these things in arm's reach? */
    boolean within(float px, float py, int z, float reach, Set<String> kinds, Set<String> not) {
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py);
        for (int y = cy - 2; y <= cy + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            if (Math.hypot(x + 0.5f - px, y + 0.5f - py) > reach) continue;
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) { String n = names.get(id); if (kinds.contains(n) && (not == null || !not.contains(n))) return true; }
        }
        return false;
    }
    /** Windows that have changed: 1 open, 2 smashed. */
    final Map<String, Integer> windowStates = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<String, Float> windowDamage = new java.util.concurrent.ConcurrentHashMap<>();
    static String windowKey(int x, int y, int z, boolean north) { return "w" + x + "," + y + "," + z + (north ? "N" : "W"); }
    int windowState(int x, int y, int z, boolean north) { return windowStates.getOrDefault(windowKey(x, y, z, north), 0); }
    /** Doors that stand open, and how much of a beating each closed door has taken. */
    final Set<String> openDoors = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final Set<String> brokenDoors = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Doors locked shut (a mod's lock, or a key): they won't open until unlocked. */
    final Set<String> lockedDoors = java.util.concurrent.ConcurrentHashMap.newKeySet();
    final Map<String, Float> doorDamage = new java.util.concurrent.ConcurrentHashMap<>();
    static String doorKey(int x, int y, int z, boolean north) { return x + "," + y + "," + z + (north ? "N" : "W"); }
    boolean doorOpen(int x, int y, int z, boolean north) { return openDoors.contains(doorKey(x, y, z, north)); }
    int[] flags;
    TexInfo[] tex;
    AssetRegistry.SpriteModel[] models;
    TexInfo shingles;
    int modelObjects;

    /** Designer builds laid over the map: object key "x,y,z" in world tiles. */
    final List<PlacedObject> placed = Collections.synchronizedList(new ArrayList<>());
    final Set<Long> clearedTiles = Collections.synchronizedSet(new HashSet<>());
    record PlacedObject(String sprite, float x, float y, int z, float yaw) {}
    record PlacedWall(int x, int y, int z, boolean north, String kind, String tile) {}
    /** The wallpaper a built wall shows indoors: the game's house wallpaper in the same shape as the wall's own picture. Empty if none fits. */
    String builtInside(PlacedWall w) {
        if (w.tile.isEmpty() || w.kind.equals("fence") || w.kind.startsWith("paint:") || w.tile.startsWith("walls_interior")) return "";
        int shape = classify(w.tile) & WALL_SHAPE;
        if (shape == 0) shape = w.north ? WALL_N : WALL_W;
        for (String ref : new String[]{"walls_interior_house_01_0", "walls_interior_house_02_0", "walls_interior_house_03_0"}) {
            if (!art.containsKey(ref)) continue;
            String c = sameShape(ref, shape);
            if (!c.isEmpty()) return c;
        }
        return "";
    }
    record PlacedFloor(int x, int y, int z, String tile, float r, float g, float b) {}
    /** A solid block standing on the ground: a platform, a crate stack, cover. Tiles x0..x1, y0..y1. */
    record PlacedBox(int x0, int y0, int x1, int y1, float h, float r, float g, float b) {}
    final List<PlacedBox> placedBoxes = Collections.synchronizedList(new ArrayList<>());
    final List<PlacedWall> placedWalls = Collections.synchronizedList(new ArrayList<>());
    final List<PlacedFloor> placedFloors = Collections.synchronizedList(new ArrayList<>());
    final Map<Long, Integer> blockOverride = new java.util.concurrent.ConcurrentHashMap<>();
    /** Designer doors: per tile, 1 = a door on its north edge, 2 = on its west edge. They block until opened. */
    final Map<Long, Integer> doorBits = new java.util.concurrent.ConcurrentHashMap<>();
    /** Designer walls on upper floors, per tile and level (corner(x, y, z)): 1 = north edge, 2 = west edge; and which of those are doors. */
    final Map<Long, Integer> upOverride = new java.util.concurrent.ConcurrentHashMap<>(), upDoor = new java.util.concurrent.ConcurrentHashMap<>();
    private int upBits(int x, int y, int z) {
        long k = corner(x, y, z);
        Integer o = upOverride.get(k);
        if (o == null) return 0;
        int bits = o;
        Integer d = upDoor.get(k);
        if (d != null) {
            if ((d & 1) != 0 && doorOpen(x, y, z, true)) bits &= ~1;
            if ((d & 2) != 0 && doorOpen(x, y, z, false)) bits &= ~2;
        }
        return bits;
    }
    /** What blocks on a designer-built tile, with any open door's edge let through. Null if the tile isn't overridden. */
    private Integer overrideAt(int x, int y) {
        long k = key(x, y);
        Integer o = blockOverride.get(k);
        if (o == null) return null;
        Integer d = doorBits.get(k);
        if (d == null) return o;
        int bits = o;
        if ((d & 1) != 0 && doorOpen(x, y, 0, true)) bits &= ~1;
        if ((d & 2) != 0 && doorOpen(x, y, 0, false)) bits &= ~2;
        return bits;
    }

    /** Reads what the designer exported. Returns the tile to start on when Play was pressed, or null. GL thread (new art may be needed). */
    private static int k2x(float v) { return (int) Math.floor(v); }
    /** The map's own edges on a tile, leaving builds out. */
    private int mapEdges(int x, int y) {
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || c.blocks[0] == null) return 0;
        int b = c.blocks[0][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
        int out = b & 7;
        if ((b & 64) != 0) out |= 1;
        if ((b & 128) != 0) out |= 2;
        return out;
    }

    int[] loadBuilds(Path file) throws Exception {
        placed.clear(); placedWalls.clear(); placedFloors.clear(); clearedTiles.clear(); blockOverride.clear();
        if (!Files.isRegularFile(file)) return null;
        int[] play = null;
        Set<String> tiles = new HashSet<>();
        for (String line : Files.readAllLines(file, java.nio.charset.StandardCharsets.UTF_8)) {
            String[] c = line.split("\t");
            switch (c[0]) {
                case "O" -> { placed.add(new PlacedObject(c[1], Float.parseFloat(c[2]), Float.parseFloat(c[3]), Integer.parseInt(c[4]), Float.parseFloat(c[5]))); if (art.containsKey(c[1])) tiles.add(c[1]); }
                case "W" -> { placedWalls.add(new PlacedWall(Integer.parseInt(c[1]), Integer.parseInt(c[2]), Integer.parseInt(c[3]), c[4].equals("N"), c[5], c.length > 6 ? c[6] : "")); if (c.length > 6) tiles.add(c[6]); }
                case "F" -> { placedFloors.add(new PlacedFloor(Integer.parseInt(c[1]), Integer.parseInt(c[2]), Integer.parseInt(c[3]), c[4], Float.parseFloat(c[5]), Float.parseFloat(c[6]), Float.parseFloat(c[7]))); tiles.add(c[4]); }
                case "C" -> clearedTiles.add(key(Integer.parseInt(c[1]), Integer.parseInt(c[2])));
                case "P" -> play = new int[]{Integer.parseInt(c[1]), Integer.parseInt(c[2])};
                default -> { }
            }
        }
        for (PlacedWall w : placedWalls) { tiles.add(builtInside(w)); if (w.kind.equals("door") && !w.tile.isEmpty()) { String o = openSprite(w.tile); if (o != null) tiles.add(o); } }
        ensureArt(tiles);
        overrides();
        return play;
    }

    /** What blocks the way on each built tile: the map's own edges where nothing was cleared, plus the builds. */
    private void overrides() {
        blockOverride.clear(); doorBits.clear(); upOverride.clear(); upDoor.clear();
        for (long k : new ArrayList<>(clearedTiles)) blockOverride.put(k, 0);
        for (PlacedWall w : new ArrayList<>(placedWalls)) {
            if (w.z > 0 && w.z < LEVELS) {
                long uk = corner(w.x, w.y, w.z);
                upOverride.merge(uk, w.north ? 1 : 2, (a, b) -> a | b);
                if (w.kind.equals("door") && !w.tile.isEmpty()) upDoor.merge(uk, w.north ? 1 : 2, (a, b) -> a | b);
                continue;
            }
            if (w.z != 0) continue;
            long k = key(w.x, w.y);
            if (w.kind.equals("door") && !w.tile.isEmpty()) doorBits.merge(k, w.north ? 1 : 2, (a, b) -> a | b);
            int under = blockOverride.containsKey(k) ? blockOverride.get(k) : clearedTiles.contains(k) ? 0 : mapEdges(w.x, w.y);
            blockOverride.put(k, under | (w.north ? 1 : 2));
        }
        for (PlacedBox bx : new ArrayList<>(placedBoxes))
            for (int y = bx.y0; y <= bx.y1; y++) for (int x = bx.x0; x <= bx.x1; x++) {
                long k = key(x, y);
                int under = blockOverride.containsKey(k) ? blockOverride.get(k) : clearedTiles.contains(k) ? 0 : mapEdges(x, y);
                blockOverride.put(k, under | 4);
            }
        for (PlacedObject o : new ArrayList<>(placed)) {
            if (o.z != 0) continue;
            int f = classify(o.sprite);
            if ((f & SOLID) != 0) {
                long k = key((int) Math.floor(o.x), (int) Math.floor(o.y));
                int under = blockOverride.containsKey(k) ? blockOverride.get(k) : clearedTiles.contains(k) ? 0 : mapEdges(k2x(o.x), k2x(o.y));
                blockOverride.put(k, under | 4);
            }
        }
    }

    // ---------------------------------------------------------------- the builder, for mods
    /** Laid over the designer's builds: a mod's arena. Kept so it comes back when the designer saves. */
    final List<Object> modBuilds = Collections.synchronizedList(new ArrayList<>());
    void addBuilds(List<PlacedFloor> fl, List<PlacedWall> wl, List<PlacedObject> ob, java.util.Collection<Long> clear, List<PlacedBox> boxes) throws Exception {
        placedFloors.addAll(fl); placedWalls.addAll(wl); placed.addAll(ob); clearedTiles.addAll(clear); placedBoxes.addAll(boxes);
        Set<String> tiles = new HashSet<>();
        for (PlacedFloor f : fl) tiles.add(f.tile);
        for (PlacedWall w : wl) if (!w.tile.isEmpty()) { tiles.add(w.tile); tiles.add(builtInside(w)); if (w.kind.equals("door")) { String o = openSprite(w.tile); if (o != null) tiles.add(o); } }
        for (PlacedObject o : ob) if (art.containsKey(o.sprite)) tiles.add(o.sprite);
        ensureArt(tiles);
        overrides();
    }
    /** Takes a mod's build back out. */
    void removeBuilds(List<PlacedFloor> fl, List<PlacedWall> wl, List<PlacedObject> ob, java.util.Collection<Long> clear, List<PlacedBox> boxes) {
        placedFloors.removeAll(fl); placedWalls.removeAll(wl); placed.removeAll(ob); clearedTiles.removeAll(clear); placedBoxes.removeAll(boxes);
        overrides();
    }
    /** Every tree picture the game has. */
    List<String> treeSprites() {
        List<String> out = new ArrayList<>();
        for (String n : props.keySet()) if ((classify(n) & TREE) != 0 && art.containsKey(n)) out.add(n);
        Collections.sort(out);
        return out;
    }
    /** Object pictures that have a 3D model, from these sheets. */
    List<String> modelSprites(String... sheets) {
        List<String> out = new ArrayList<>();
        if (assets == null) return out;
        for (String n : props.keySet()) {
            boolean want = false;
            for (String p : sheets) if (n.startsWith(p)) { want = true; break; }
            if (want && assets.spriteModel(n) != null) out.add(n);
        }
        Collections.sort(out);
        return out;
    }
    /** A tile picture for the builder: the lowest-numbered one in this sheet that has these flags and none of those. */
    String pickTile(String prefix, int need, int avoid) {
        String best = null; int bestN = Integer.MAX_VALUE;
        for (var e : props.entrySet()) {
            String n = e.getKey();
            if (!n.startsWith(prefix)) continue;
            int f = classify(n);
            if ((f & need) != need || (f & avoid) != 0) continue;
            int i;
            try { i = Integer.parseInt(n.substring(n.lastIndexOf('_') + 1)); } catch (NumberFormatException x) { continue; }
            if (i < bestN) { bestN = i; best = n; }
        }
        return best;
    }

    private void ensureArt(Set<String> wanted) throws Exception {
        List<String> missing = new ArrayList<>();
        for (String n : wanted) { if (n.isEmpty()) continue; Integer id = nameId.get(n); if (id == null || id >= tex.length || tex[id] == null) missing.add(n); }
        if (missing.isEmpty()) return;
        for (String n : missing) id(n);
        flags = Arrays.copyOf(flags, names.size());
        tex = Arrays.copyOf(tex, names.size());
        models = Arrays.copyOf(models, names.size());
        boolean[] want = new boolean[names.size()];
        for (String n : missing) { int i = nameId.get(n); want[i] = true; flags[i] = classify(n); }
        uploadPages(want);
    }

    static final class Cell {
        final int[][][] tiles = new int[LEVELS][][];     // level, index, tile ids
        final boolean[][] room = new boolean[LEVELS][];
        final byte[][] blocks = new byte[LEVELS][];      // per level: 1 north edge, 2 west edge, 4 can't stand here, 16 door north, 32 door west
        final byte[][] stairs = new byte[LEVELS][];      // per level: 1,2,3 bottom/middle/top going north; 4,5,6 going west
        final String[][] roomName = new String[LEVELS][];
        /** The map's rooms in this cell: {name, level, rect x, y, w, h, ...} in cell-local tiles; ox, oy where the cell starts. */
        final List<Object[]> rooms = new ArrayList<>();
        int ox, oy;
    }
    final Map<Long, Cell> cells = new HashMap<>();
    int minCX = Integer.MAX_VALUE, minCY = Integer.MAX_VALUE, maxCX = Integer.MIN_VALUE, maxCY = Integer.MIN_VALUE;

    RiverMap(Path media, AssetRegistry assets) { this.media = media; this.assets = assets; }

    synchronized int id(String n) {
        Integer i = nameId.get(n);
        if (i == null) { i = names.size(); names.add(n); nameId.put(n, i); }
        return i;
    }
    static long key(int x, int y) { return ((long) x << 32) ^ (y & 0xffffffffL); }

    // ---------------------------------------------------------------- tile properties
    void loadTileProperties() throws Exception {
        // the game keeps these in media, or since its update of 9 November 2026 in media/tile_definitions: read wherever they are
        List<Path> files = new ArrayList<>();
        for (String f : List.of("newtiledefinitions.tiles.txt", "tiledefinitions_erosion.tiles.txt", "tiledefinitions_noiseworks.patch.tiles.txt", "jumbo_trees.tiles.txt", "jumbo_trees_big.tiles.txt")) {
            Path a = Mods.over(media, f), b = Mods.over(media, "tile_definitions/" + f);
            files.add(Files.isRegularFile(b) ? b : a);
        }
        Path dir = media.resolve("tile_definitions");
        if (Files.isDirectory(dir)) try (var st = Files.list(dir)) { st.filter(q -> q.toString().endsWith(".tiles.txt") && !files.contains(q)).sorted().forEach(files::add); }
        files.addAll(Mods.tileFiles());   // enabled mods' own tile sheets (their .tiles files)
        for (Path p : files) {
            if (!Files.isRegularFile(p)) continue;
            String cur = null;
            int fl = 0;
            for (String raw : tileLines(p)) {
                String l = raw.trim();
                if (l.startsWith("// ")) {
                    if (cur != null) props.merge(cur, fl, (a, b) -> a | b);
                    cur = l.substring(3).trim();
                    fl = 0;
                } else if (cur != null && l.contains(" = ")) {
                    String pk = l.substring(0, l.indexOf(" = "));
                    fl |= propFlag(pk);
                    String pv = l.substring(l.indexOf(" = ") + 3).trim();
                    if (pk.equals("container")) containers.put(cur, pv);
                    if (pk.equals("PickUpTool")) pickTool.put(cur, pv);
                    if (pk.equals("PickUpWeight")) { try { pickWeight.put(cur, Float.parseFloat(pv)); } catch (NumberFormatException bad) { } }
                    if (pk.equals("CustomName")) customName.put(cur, pv);
                    if (pk.equals("IsoType")) isoType.put(cur, pv);
                    if (pk.equals("Facing")) facing.put(cur, pv);
                    tileValues.computeIfAbsent(cur, k -> new HashMap<>(4)).put(pk, pv == null ? "" : pv);
                    if (pk.equals("GroupName")) groupName.put(cur, pv);
                    if (pk.equals("SpriteGridPos")) gridPos.put(cur, pv);
                    if (pk.equals("BedType")) bedTiles.add(cur);
                    if (pk.equals("DoubleDoor") || pk.equals("GarageDoor")) wholeDoors.add(cur);
                    if (pk.equals("waterPiped") || pk.equals("waterAmount") || pk.equals("IsWaterCollector")) waterTiles.add(cur);
                    if (pk.equals("waterPiped") || pk.equals("IsWaterCollector")) cleanWater.add(cur);
                    if (pk.equals("taintedWater")) { dirtyWater.add(cur); noWaterLeft.add(cur); }
                    if (pk.equals("waterPiped")) noWaterLeft.add(cur);
                    if (pk.equals("OpenTileOffset") || pk.equals("SmashedTileOffset")) {
                        try { windowOffsets.computeIfAbsent(cur, k -> new int[]{0, 0})[pk.startsWith("Open") ? 0 : 1] = Integer.parseInt(pv); } catch (NumberFormatException ignored) { }
                    }
                    if (pk.matches("stairs[BMT][NW]")) stairParts.put(cur, (byte) ("BMT".indexOf(pk.charAt(6)) + 1 + (pk.charAt(7) == 'W' ? 3 : 0)));
                    if (pk.equals("Surface")) { try { surfaces.put(cur, Integer.parseInt(pv)); } catch (NumberFormatException ignored) { } }
                    if (pk.equals("TallHoppableN") || pk.equals("TallHoppableW")) tallFences.add(cur);
                    if (pk.equals("ContainerCapacity")) { try { capacities.put(cur, Float.parseFloat(pv)); } catch (NumberFormatException ignored) { } }
                } else if (cur != null && l.endsWith("=")) {
                    String pk = l.substring(0, l.length() - 1).trim();
                    fl |= propFlag(pk);
                    if (pk.matches("stairs[BMT][NW]")) stairParts.put(cur, (byte) ("BMT".indexOf(pk.charAt(6)) + 1 + (pk.charAt(7) == 'W' ? 3 : 0)));
                    if (pk.equals("WindowLocked")) lockedWindows.add(cur);
                    if (pk.equals("IsMoveAble")) moveables.add(cur);
                    if (pk.equals("waterPiped") || pk.equals("IsWaterCollector")) { waterTiles.add(cur); cleanWater.add(cur); }
                    if (pk.equals("waterPiped")) noWaterLeft.add(cur);
                    if (pk.equals("taintedWater")) { dirtyWater.add(cur); noWaterLeft.add(cur); }
                }
            }
            if (cur != null) props.merge(cur, fl, (a, b) -> a | b);
            System.out.println("tile data: " + p + ", " + props.size() + " pictures so far");
        }
    }

    /** A tile definition file as lines ("// sprite", "Property = value"): the game's text files as they are, and
     *  the binary .tiles files mods ship (TileZed's: "tdef", version, tilesets of name, image, columns, rows, id,
     *  tile count, then each tile's properties) turned into the same lines. */
    static List<String> tileLines(Path p) throws Exception {
        byte[] b = Files.readAllBytes(p);
        if (b.length < 12 || b[0] != 't' || b[1] != 'd' || b[2] != 'e' || b[3] != 'f') return Arrays.asList(new String(b, java.nio.charset.StandardCharsets.ISO_8859_1).split("\\R"));
        List<String> out = new ArrayList<>();
        ByteBuffer in = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        in.position(4);
        int version = in.getInt(), sets = in.getInt();
        try {
            for (int t = 0; t < sets; t++) {
                String name = tdefLine(in);
                tdefLine(in);                                  // the picture's file name
                in.getInt(); in.getInt();                      // columns, rows
                if (version > 0) in.getInt();                  // the sheet's number
                int count = in.getInt();
                for (int i = 0; i < count; i++) {
                    int n = in.getInt();
                    if (n < 0 || n > 4096) throw new IllegalStateException("bad property count " + n);
                    if (n > 0) out.add("// " + name + "_" + i);
                    for (int q = 0; q < n; q++) {
                        String k = tdefLine(in).trim(), v = tdefLine(in).trim();
                        out.add(v.isEmpty() ? k + " =" : k + " = " + v);
                    }
                }
            }
        } catch (RuntimeException e) { System.out.println("tile sheet " + p.getFileName() + " read as far as it goes: " + e); }
        return out;
    }
    private static String tdefLine(ByteBuffer in) {
        int start = in.position();
        while (in.get() != 10) { }
        byte[] s = new byte[in.position() - 1 - start];
        in.position(start); in.get(s); in.get();
        return new String(s, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    static int propFlag(String k) {
        return switch (k) {
            case "solidfloor", "diamondFloor" -> FLOOR;
            case "water" -> WATER;
            case "WallN", "WallNTrans" -> WALL_N;
            case "WallW", "WallWTrans" -> WALL_W;
            case "WallNW", "WallNWTrans" -> WALL_N | WALL_W;
            case "DoorWallN" -> FRAME_N;
            case "DoorWallW" -> FRAME_W;
            case "WindowN" -> FRAME_N | WFRAME_N;
            case "WindowW" -> FRAME_W | WFRAME_W;
            case "doorN" -> DOOR_N;
            case "doorW" -> DOOR_W;
            case "windowN" -> WINDOW_N;
            case "windowW" -> WINDOW_W;
            case "solid", "solidtrans" -> SOLID;
            case "HoppableN", "TallHoppableN" -> FENCE_N;
            case "HoppableW", "TallHoppableW" -> FENCE_W;
            case "FloorOverlay", "attachedFloor", "IsFloorAttached" -> OVERLAY;
            case "attachedN" -> ATTACH_N;
            case "attachedW" -> ATTACH_W;
            case "attachedE" -> ATTACH_E;
            case "attachedS" -> ATTACH_S;
            case "WallSE" -> POST;
            case "streetlight" -> LAMP;
            default -> 0;
        };
    }

    int classify(String n) {
        int f = props.getOrDefault(n, 0);
        String s = n.toLowerCase(Locale.ROOT);
        if (s.startsWith("walls_exterior_roofs")) f = (f & (WALL_N | WALL_W)) | GABLE;
        else if (s.startsWith("roofs_")) f = (f & FLOOR) != 0 ? ROOF | FLOOR | FLATROOF : ROOF;
        if ((f & ROOF) == 0 && (f & GABLE) == 0 && (s.startsWith("floors_") || s.startsWith("blends_natural") || s.startsWith("blends_street") || (f & FLOOR) != 0)) f = (f | FLOOR) & ~OVERLAY;
        if (s.startsWith("ceilings_")) f = CEILING;
        if (s.startsWith("blends_grassoverlays") || s.startsWith("floors_overlay") || s.startsWith("street_trafficlines") || s.startsWith("blends_natural_0") && (f & WATER) == 0 && false) f = (f & ~FLOOR) | OVERLAY;
        if (s.startsWith("vegetation_trees") || s.startsWith("e_") && s.contains("jumbo") || s.contains("_trees_")) f |= TREE | SOLID;
        // only trees stop you: hedges, bushes, flower beds, crops, house plants and ground cover are walked and driven through
        boolean plant = s.startsWith("f_bushes") || s.startsWith("f_flowerbed") || s.startsWith("vegetation_foliage") || s.startsWith("vegetation_ornamental")
                || s.startsWith("vegetation_groundcover") || s.startsWith("vegetation_gardening") || s.startsWith("vegetation_farm") || s.startsWith("vegetation_indoor")
                || s.startsWith("d_plants") || (s.startsWith("e_") && !s.contains("jumbo") && !s.contains("stump"));
        if (plant && (f & TREE) == 0) f &= ~(SOLID | FENCE_N | FENCE_W | WALL_N | WALL_W);
        if (s.contains("lighting_outdoor")) f |= LAMP;
        if (s.contains("stairs")) f |= STAIRS;
        if (s.startsWith("overlay_") || s.startsWith("d_floorleaves") || s.startsWith("d_trash") || s.startsWith("brokenglass") || s.startsWith("blood_")) f = (f & ~FLOOR) | OVERLAY;
        return f;
    }

    // ---------------------------------------------------------------- map cells
    Path mapDir;

    /** Reads any of these cells not read yet; the tiles they bring get their flags, models and art. */
    boolean loadCells(Path dir, int x0, int y0, int x1, int y1) {
        mapDir = dir;
        List<Cell> fresh = new ArrayList<>();
        List<int[]> want = new ArrayList<>();
        for (int cy = y0; cy <= y1; cy++) for (int cx = x0; cx <= x1; cx++) {
            if (cells.containsKey(key(cx, cy)) || missing.contains(key(cx, cy))) continue;
            want.add(new int[]{cx, cy});
        }
        // every core reads its own cells (older CPUs have many slow cores: this is where they help)
        Cell[] got = new Cell[want.size()];
        java.util.stream.IntStream.range(0, want.size()).parallel().forEach(i -> {
            int cx = want.get(i)[0], cy = want.get(i)[1];
            try {
                Path h = dir.resolve(cx + "_" + cy + ".lotheader"), p = dir.resolve("world_" + cx + "_" + cy + ".lotpack");
                if (Files.isRegularFile(h) && Files.isRegularFile(p)) { got[i] = read(h, p); got[i].ox = cx * 256; got[i].oy = cy * 256; }
            } catch (Exception e) {
                System.out.println("map cell " + cx + "," + cy + " not read: " + e);
            }
        });
        for (int i = 0; i < got.length; i++) {
            long k = key(want.get(i)[0], want.get(i)[1]);
            if (got[i] == null) { missing.add(k); continue; }
            cells.put(k, got[i]);
            fresh.add(got[i]);
        }
        if (fresh.isEmpty()) return false;
        int before = flags == null ? 0 : flags.length;
        flags = flags == null ? new int[names.size()] : Arrays.copyOf(flags, names.size());
        tex = tex == null ? new TexInfo[names.size()] : Arrays.copyOf(tex, names.size());
        models = models == null ? new AssetRegistry.SpriteModel[names.size()] : Arrays.copyOf(models, names.size());
        for (int i = before; i < flags.length; i++) {
            flags[i] = classify(names.get(i));
            models[i] = assets == null ? null : assets.spriteModel(names.get(i));
        }
        for (Cell c : fresh) {
            for (int z = 0; z < LEVELS - 1; z++) {
                if (c.tiles[z] == null || c.tiles[z + 1] == null) continue;
                for (int i = 0; i < 65536; i++) {
                    int[] up = c.tiles[z + 1][i];
                    if (up == null || c.tiles[z][i] == null) continue;
                    for (int id : up) if ((flags[id] & (CEILING | ROOF | GABLE)) != 0) { c.room[z][i] = true; break; }
                }
            }
            computeBlocks(c);
            if (!edits.isEmpty()) pendingEdits.add(c);
        }
        for (Map.Entry<Long, Cell> e : cells.entrySet()) if (fresh.contains(e.getValue())) stairRails((int) (e.getKey() >> 32), (int) (long) e.getKey(), e.getValue());
        return true;
    }
    private final Set<Long> missing = new HashSet<>();

    int cellCount() { return cells.size(); }
    /** The model pack's name for a sprite, if it has one. */
    String modelOf(String sprite) { for (int i = 0; i < names.size(); i++) if (names.get(i).equals(sprite)) return models[i] == null ? "-" : String.valueOf(models[i].model()); return "?"; }
    /** What stands around here, by sprite family: tiles, and how many have a 3D model. */
    String tileStats(int px, int py, int r) {
        Map<String, int[]> m = new java.util.TreeMap<>();
        for (int y = py - r; y <= py + r; y++) for (int x = px - r; x <= px + r; x++) {
            int[] t = tilesAt(x, y, 0);
            if (t == null) continue;
            for (int id : t) { if ((flags[id] & (WALL_N | WALL_W | ROOF | GABLE)) != 0) continue; if ((flags[id] & FLOOR) != 0) continue; String n = names.get(id).replaceAll("_[0-9]+$", ""); int[] c = m.computeIfAbsent(n, k -> new int[2]); c[0]++; if (models[id] != null) c[1]++; }
        }
        StringBuilder b = new StringBuilder();
        for (var e : m.entrySet()) b.append(e.getKey()).append('=').append(e.getValue()[0]).append('/').append(e.getValue()[1]).append(' ');
        return b.toString();
    }

    /** Open water close by? */
    boolean waterWithin(float px, float py, int z, float reach) {
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py), r = (int) Math.ceil(reach);
        for (int y = cy - r; y <= cy + r; y++) for (int x = cx - r; x <= cx + r; x++) {
            if (Math.hypot(x + 0.5f - px, y + 0.5f - py) > reach) continue;
            int[] t = tilesAt(x, y, z);
            if (t != null) for (int id : t) if ((flags[id] & WATER) != 0) return true;
        }
        return false;
    }
    /** A stove that works, or something you can burn things in. */
    boolean heatWithin(float px, float py, int z, float reach, boolean powerOn) {
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py);
        for (int y = cy - 2; y <= cy + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            if (Math.hypot(x + 0.5f - px, y + 0.5f - py) > reach) continue;
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                String c = containers.get(names.get(id));
                if (c == null) continue;
                if ((c.equals("stove") || c.equals("microwave")) && (powerOn || Living.poweredAt(px, py))) return true;
                if (c.equals("woodstove") || c.equals("campfire") || c.startsWith("barbecue") || c.equals("fireplace")) return true;
            }
        }
        return false;
    }

    /** Lets go of map cells far from here, so travelling doesn't fill the memory. Not while the world is being built. */
    int forgetFar(float x, float y, int cellsAway) {
        int cx = Math.floorDiv((int) x, 256), cy = Math.floorDiv((int) y, 256), gone = 0;
        for (Long k : new ArrayList<>(cells.keySet())) {
            int kx = (int) (k >> 32), ky = (int) (long) k;
            if (Math.abs(kx - cx) > cellsAway || Math.abs(ky - cy) > cellsAway) { cells.remove(k); gone++; }
        }
        return gone;
    }

    /** Reads the cells within reach of a point, and their art. Returns true if anything new arrived. GL thread. */
    boolean loadAround(float x, float y, int reach) throws Exception {
        int x0 = Math.floorDiv((int) x - reach, 256), x1 = Math.floorDiv((int) x + reach, 256), y0 = Math.floorDiv((int) y - reach, 256), y1 = Math.floorDiv((int) y + reach, 256);
        if (!loadCells(mapDir, x0, y0, x1, y1)) return false;
        loadArt();
        return true;
    }

    private Cell read(Path hp, Path pp) throws Exception {
        ByteBuffer h = ByteBuffer.wrap(Files.readAllBytes(hp)).order(ByteOrder.LITTLE_ENDIAN);
        int a = h.getInt();
        int ver = a == 1213484876 ? h.getInt() : a;
        int n = h.getInt();
        int[] ids = new int[n];
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) {
            sb.setLength(0);
            int b;
            while ((b = h.get()) != 10) sb.append((char) (b & 255));
            ids[i] = id(sb.toString().trim());
        }
        if (ver == 0) h.get();
        h.getInt(); h.getInt();
        int minL = ver == 0 ? 0 : h.getInt();
        int maxL = h.getInt() - (ver == 0 ? 1 : 0);
        List<Object[]> roomRects = new ArrayList<>();
        List<Object[]> roomList = new ArrayList<>();
        try {
            int nRooms = h.getInt();
            for (int r = 0; r < nRooms; r++) {
                sb.setLength(0);
                int b;
                while ((b = h.get()) != 10) sb.append((char) (b & 255));
                String rn = sb.toString().trim();
                int level = h.getInt(), nRects = h.getInt();
                int[] rects = new int[nRects * 4];
                for (int q = 0; q < nRects; q++) {
                    int rx0 = h.getInt(), ry0 = h.getInt(), rw0 = h.getInt(), rh0 = h.getInt();
                    rects[q * 4] = rx0; rects[q * 4 + 1] = ry0; rects[q * 4 + 2] = rw0; rects[q * 4 + 3] = rh0;
                    roomRects.add(new Object[]{rn, level, rx0, ry0, rw0, rh0});
                }
                roomList.add(new Object[]{rn, level, rects});
                int nObj = h.getInt();
                h.position(h.position() + nObj * 12);
            }
        } catch (RuntimeException e) {
            System.out.println("room names not read in " + hp.getFileName() + ": " + e);
        }
        ByteBuffer p = ByteBuffer.wrap(Files.readAllBytes(pp)).order(ByteOrder.LITTLE_ENDIAN);
        int m = p.getInt();
        int tableStart = m == 1347702604 ? 12 : 4;
        Cell c = new Cell();
        for (int chx = 0; chx < 32; chx++) for (int chy = 0; chy < 32; chy++) {
            int off = p.getInt(tableStart + (chx * 32 + chy) * 8);
            if (off < 0) continue;
            p.position(off);
            int skip = 0;
            for (int z = minL; z <= maxL; z++) for (int x = 0; x < 8; x++) for (int y = 0; y < 8; y++) {
                if (skip > 0) { skip--; continue; }
                int cnt = p.getInt();
                if (cnt == -1) { skip = p.getInt() - 1; continue; }
                if (cnt <= 1) continue;
                int room = p.getInt();
                int[] t = new int[cnt - 1];
                for (int k = 1; k < cnt; k++) t[k - 1] = ids[p.getInt()];
                if (z < 0 || z >= LEVELS) continue;
                if (c.tiles[z] == null) { c.tiles[z] = new int[65536][]; c.room[z] = new boolean[65536]; }
                int i = (chy * 8 + y) * 256 + chx * 8 + x;
                c.tiles[z][i] = t;
                c.room[z][i] = room >= 0;
            }
        }
        c.rooms.addAll(roomList);
        for (Object[] rr : roomRects) {
            int z = (Integer) rr[1];
            if (z < 0 || z >= LEVELS) continue;
            if (c.roomName[z] == null) c.roomName[z] = new String[65536];
            int rx = (Integer) rr[2], ry = (Integer) rr[3], rw = (Integer) rr[4], rh = (Integer) rr[5];
            for (int yy = Math.max(0, ry); yy < Math.min(256, ry + rh); yy++) for (int xx = Math.max(0, rx); xx < Math.min(256, rx + rw); xx++) { c.roomName[z][yy * 256 + xx] = (String) rr[0]; if (c.room[z] != null && c.tiles[z][yy * 256 + xx] != null) c.room[z][yy * 256 + xx] = true; }      // a named room is indoors, whatever the tile's own flag says
        }
        return c;
    }

    // ---------------------------------------------------------------- what the player has changed
    private final List<Cell> pendingEdits = new ArrayList<>();
    /** Things you build that stand on the floor: no walking through them, whatever the tile data says. */
    final Set<String> solidBuilt = new HashSet<>();
    final Set<String> moveables = new HashSet<>();
    final Map<String, String> isoType = new HashMap<>(), facing = new HashMap<>();
    /** The same piece of furniture turned a quarter round: the game draws each facing as its own picture. Null if there's no other. */
    String turned(String sprite) {
        String f = facing.get(sprite), cn = customName.get(sprite), gn = groupName.get(sprite);
        if (f == null || cn == null) return null;
        String order = "NESW";
        Map<String, String> byFace = new HashMap<>();
        String sheet = sprite.substring(0, sprite.lastIndexOf('_'));
        for (var e : facing.entrySet()) {
            String n = e.getKey();
            if (!n.startsWith(sheet) || !cn.equals(customName.get(n)) || !java.util.Objects.equals(gn, groupName.get(n)) || gridPos.containsKey(n)) continue;
            byFace.putIfAbsent(e.getValue(), n);
        }
        int at = order.indexOf(f);
        if (at < 0) return null;
        for (int k = 1; k < 4; k++) { String n = byFace.get(String.valueOf(order.charAt((at + k) % 4))); if (n != null) return n; }
        return null;
    }
    final Map<String, String> pickTool = new HashMap<>(), customName = new HashMap<>(), groupName = new HashMap<>(), gridPos = new HashMap<>();
    final Map<String, Float> pickWeight = new HashMap<>();
    private final Map<String, String[]> edits = new HashMap<>();
    private final Map<String, int[]> originals = new HashMap<>();
    /** Furniture you can pick up: not walls, doors or windows, however the data marks them. */
    boolean isMoveable(int id) {
        return moveables.contains(names.get(id)) && !isNature(names.get(id)) && (flags[id] & (WALL_N | WALL_W | DOOR_N | DOOR_W | WINDOW_N | WINDOW_W | FRAME_N | FRAME_W | FLOOR | ROOF | STAIRS | CEILING)) == 0;
    }
    boolean isFloorSprite(int id) { return (flags[id] & FLOOR) != 0; }
    String moveGroup(String n) { return groupName.getOrDefault(n, "") + "/" + customName.getOrDefault(n, ""); }
    String moveName(String n) {
        String g = groupName.getOrDefault(n, ""), c = customName.getOrDefault(n, "Furniture");
        return (g.isEmpty() ? "" : g + " ") + c;
    }
    private void writeTile(int x, int y, int z, int[] t) {
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null) return;
        if (c.tiles[z] == null) c.tiles[z] = new int[65536][];
        int i = Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256);
        c.tiles[z][i] = t;
        if (c.blocks[z] == null) { c.blocks[z] = new byte[65536]; if (z > 0) Arrays.fill(c.blocks[z], (byte) 4); }
        // a staircase built or taken away changes how the levels join
        byte part = 0;
        if (t != null) for (int id : t) { Byte p = stairParts.get(names.get(id)); if (p != null) part = p; }
        if (part != 0 || (c.stairs[z] != null && c.stairs[z][i] != 0)) {
            if (c.stairs[z] == null) c.stairs[z] = new byte[65536];
            c.stairs[z][i] = part;
        }
        c.blocks[z][i] = blockBits(t, z, c, i);
        if (part != 0) {
            if (part <= 3) { addEdge(x, y, z, 2); addEdge(x + 1, y, z, 2); if (part == 3) addEdge(x, y, z, 1); }
            else { addEdge(x, y, z, 1); addEdge(x, y + 1, z, 1); if (part == 6) addEdge(x, y, z, 2); }
        }
    }
    private void applyEdit(int x, int y, int z, String[] list) {
        Set<String> need = new HashSet<>(Arrays.asList(list));
        need.remove("");
        try { ensureArt(need); } catch (Exception e) { System.out.println("art not read: " + e); }
        int[] t = new int[list.length];
        int n = 0;
        for (String s : list) if (!s.isEmpty()) { int id = id(s); if (models != null && id < models.length && models[id] == null && assets != null) models[id] = assets.spriteModel(s); t[n++] = id; }
        writeTile(x, y, z, n == 0 ? null : Arrays.copyOf(t, n));
    }
    String[] namesAt(int x, int y, int z) {
        int[] t = tilesAt(x, y, z);
        if (t == null) return new String[0];
        String[] o = new String[t.length];
        for (int i = 0; i < t.length; i++) o[i] = names.get(t[i]);
        return o;
    }
    private void remember(int x, int y, int z, String[] list) {
        String k = x + "," + y + "," + z;
        if (!originals.containsKey(k)) { int[] was = tilesAt(x, y, z); originals.put(k, was == null ? new int[0] : was.clone()); }
        edits.put(k, list);
        applyEdit(x, y, z, list);
    }
    /** Adds a picture to a tile, floors underneath. */
    void addSprite(int x, int y, int z, String sprite) {
        String[] now = namesAt(x, y, z);
        String[] next = new String[now.length + 1];
        try { ensureArt(Set.of(sprite)); } catch (Exception e) { System.out.println("art not read: " + e); }
        boolean under = (flags[id(sprite)] & FLOOR) != 0;
        if (under) { next[0] = sprite; System.arraycopy(now, 0, next, 1, now.length); }
        else { System.arraycopy(now, 0, next, 0, now.length); next[now.length] = sprite; }
        remember(x, y, z, next);
    }
    void removeSprite(int x, int y, int z, String sprite) {
        List<String> left = new ArrayList<>(Arrays.asList(namesAt(x, y, z)));
        left.remove(sprite);
        remember(x, y, z, left.toArray(new String[0]));
    }
    /** Cells read again after being forgotten get the player's changes back. */
    private void reapplyEdits(Cell c) {
        for (var e : edits.entrySet()) {
            String[] p = e.getKey().split(",");
            int x = Integer.parseInt(p[0]), y = Integer.parseInt(p[1]);
            if (cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256))) == c) applyEdit(x, y, Integer.parseInt(p[2]), e.getValue());
        }
    }
    String editsText() {
        StringBuilder b = new StringBuilder();
        for (var e : edits.entrySet()) b.append(b.length() == 0 ? "" : "|").append(e.getKey()).append('=').append(String.join(";", e.getValue()));
        return b.toString();
    }
    /** Back to the map as it was, then the saved changes (or none, for a new game). */
    void setEdits(String text) {
        for (var e : originals.entrySet()) {
            String[] p = e.getKey().split(",");
            writeTile(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), e.getValue().length == 0 ? null : e.getValue());
        }
        originals.clear(); edits.clear();
        if (text == null || text.isEmpty()) return;
        for (String row : text.split("\\|")) {
            int eq = row.indexOf('=');
            if (eq < 0) continue;
            String[] p = row.substring(0, eq).split(",");
            String v = row.substring(eq + 1);
            remember(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]), v.isEmpty() ? new String[0] : v.split(";"));
        }
    }
    /** What one tile's pictures mean for walking. */
    private byte blockBits(int[] t, int z, Cell c, int i) {
        if (t == null) return (byte) (z > 0 ? 4 : 0);
        byte b = 0;
        boolean floor = z == 0;
        for (int id : t) {
            int f = flags[id];
            if (solidBuilt.contains(names.get(id))) b |= 4;
            if ((f & GABLE) != 0) continue;
            if ((f & FLOOR) != 0) floor = true;
            if ((f & (WALL_N | FENCE_N)) != 0) b |= 1;
            if ((f & (WALL_W | FENCE_W)) != 0) b |= 2;
            // water (the game marks it solid too, so nobody walks on it): you can swim in it
            if ((f & WATER) != 0 && (f & (FRAME_N | FRAME_W)) == 0) b |= 8;
            else if ((f & SOLID) != 0 && (f & (FRAME_N | FRAME_W)) == 0) b |= 4;
            if ((f & FRAME_N) != 0 && (f & WALL_N) == 0) b &= ~1;
            if ((f & (WINDOW_N | WFRAME_N)) != 0) b |= 64;
            if ((f & (WINDOW_W | WFRAME_W)) != 0) b |= (byte) 128;
            if ((f & DOOR_N) != 0) b |= 16;
            if ((f & DOOR_W) != 0) b |= 32;
        }
        if (!floor) b |= 4;
        if (c.stairs[z] != null && c.stairs[z][i] != 0) b &= ~4;
        return b;
    }

    private void computeBlocks(Cell c) {
        for (int z = 0; z < LEVELS; z++) {
            int[][] lv = c.tiles[z];
            if (lv == null) continue;
            byte[] out = c.blocks[z] = new byte[65536];
            for (int i = 0; i < 65536; i++) {
                int[] t = lv[i];
                if (t == null) { if (z > 0) out[i] = 4; continue; }
                byte b = 0;
                boolean floor = z == 0;
                for (int id : t) {
                    int f = flags[id];
                    if ((f & GABLE) != 0) continue;       // the end of a roof isn't a wall you walk into
                    if ((f & FLOOR) != 0) floor = true;
                    if ((f & (WALL_N | FENCE_N)) != 0) b |= 1;
                    if ((f & (WALL_W | FENCE_W)) != 0) b |= 2;
                    if ((f & WATER) != 0 && (f & (FRAME_N | FRAME_W)) == 0) b |= 8;
                    else if ((f & SOLID) != 0 && (f & (FRAME_N | FRAME_W)) == 0) b |= 4;
                    if ((f & FRAME_N) != 0 && (f & WALL_N) == 0) b &= ~1;
                    if ((f & (WINDOW_N | WFRAME_N)) != 0) b |= 64;
                    if ((f & (WINDOW_W | WFRAME_W)) != 0) b |= (byte) 128;
                    if ((f & DOOR_N) != 0) b |= 16;
                    if ((f & DOOR_W) != 0) b |= 32;
                    Byte part = stairParts.get(names.get(id));
                    if (part != null) {
                        if (c.stairs[z] == null) c.stairs[z] = new byte[65536];
                        c.stairs[z][i] = part;
                        floor = true;
                    }
                }
                if (!floor) b |= 4;
                out[i] = b;
            }
            if (c.stairs[z] != null) for (int i = 0; i < 65536; i++) if (c.stairs[z][i] != 0) c.blocks[z][i] &= ~4;
        }
    }

    /** The rails of a staircase: you can't walk onto it from the side, or off the top onto the floor below. */
    private void stairRails(int cx, int cy, Cell c) {
        for (int z = 0; z < LEVELS; z++) {
            if (c.stairs[z] == null) continue;
            for (int i = 0; i < 65536; i++) {
                int part = c.stairs[z][i];
                if (part == 0) continue;
                int x = cx * 256 + i % 256, y = cy * 256 + i / 256;
                if (part <= 3) {
                    addEdge(x, y, z, 2); addEdge(x + 1, y, z, 2);
                    if (part == 3) addEdge(x, y, z, 1);
                } else {
                    addEdge(x, y, z, 1); addEdge(x, y + 1, z, 1);
                    if (part == 6) addEdge(x, y, z, 2);
                }
            }
        }
    }
    private void addEdge(int x, int y, int z, int bit) {
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c != null && c.blocks[z] != null) c.blocks[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)] |= (byte) bit;
    }

    int stairAt(int x, int y, int z) {
        if (z < 0 || z >= LEVELS) return 0;
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || c.stairs[z] == null) return 0;
        return c.stairs[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
    }

    /** How high you stand: the level, plus how far up a staircase you are. */
    float heightAt(float x, float y, int z) {
        int cx = (int) Math.floor(x), cy = (int) Math.floor(y);
        int part = stairAt(cx, cy, z);
        if (part == 0) return z;
        float up;
        if (part <= 3) { int top = cy - (3 - part); up = (top + 3 - y) / 3f; }
        else { int top = cx - (6 - part); up = (top + 3 - x) / 3f; }
        return z + Math.max(0f, Math.min(1f, up));
    }

    /**
     * One move along one axis on a level. Returns {x, y, level}: it may carry you up off the top
     * of a staircase or down onto one. {@code doors}: false lets a mover treat closed doors as walls.
     */
    float[] step(float x, float y, int z, float dx, float dy, float r) {
        int cx = (int) Math.floor(x), cy = (int) Math.floor(y);
        float nx = x + dx, ny = y + dy;
        int here = stairAt(cx, cy, z);
        if (here == 3 && dy < 0 && ny < cy + r + 0.08f && !blockedAt(nx, cy - 0.32f, r, z + 1)) return new float[]{nx, cy - 0.32f, z + 1};
        if (here == 6 && dx < 0 && nx < cx + r + 0.08f && !blockedAt(cx - 0.32f, ny, r, z + 1)) return new float[]{cx - 0.32f, ny, z + 1};
        if (z > 0) {
            float px = dx > 0 ? nx + r : nx, py = dy > 0 ? ny + r : ny;
            int tx = (int) Math.floor(px), ty = (int) Math.floor(py);
            int below = stairAt(tx, ty, z - 1);
            if (dy > 0 && below == 3 && tx == cx && ty == cy + 1) { float[] f = clear(nx, ty + r + 0.14f, r, z - 1, true); if (f != null) return new float[]{f[0], f[1], z - 1}; }
            if (dx > 0 && below == 6 && ty == cy && tx == cx + 1) { float[] f = clear(tx + r + 0.14f, ny, r, z - 1, false); if (f != null) return new float[]{f[0], f[1], z - 1}; }
        }
        if (!blockedAt(nx, ny, r, z)) return new float[]{nx, ny, z};
        // already standing in something (a wall that was built, a landing too close to one): walk out of it, never stay trapped
        if (blockedAt(x, y, r, z)) {
            for (float d = 0.04f; d <= 0.6f; d += 0.04f) for (int a = 0; a < 8; a++) {
                float ox = x + (float) Math.cos(a * Math.PI / 4) * d, oy = y + (float) Math.sin(a * Math.PI / 4) * d;
                if (!blockedAt(ox, oy, r, z)) return new float[]{ox, oy, z};
            }
        }
        return new float[]{x, y, z};
    }

    /** The nearest free place across a staircase's width, so you never land touching its side wall. */
    private float[] clear(float x, float y, float r, int z, boolean acrossX) {
        for (float d = 0f; d <= 0.5f; d += 0.02f) for (int sign = -1; sign <= 1; sign += 2) {
            float ox = acrossX ? x + sign * d : x, oy = acrossX ? y : y + sign * d;
            if (!blockedAt(ox, oy, r, z)) return new float[]{ox, oy};
        }
        return null;
    }

    /** What stops you on a tile right now: closed doors count as walls unless they stand open. */
    int edgesAt(int x, int y, int z) {
        int up = z > 0 && !upOverride.isEmpty() ? upBits(x, y, z) : 0;
        return edgesAt0(x, y, z) | up;
    }
    private int edgesAt0(int x, int y, int z) {
        if (z == 0 && !blockOverride.isEmpty()) { Integer o = overrideAt(x, y); if (o != null) return o; }
        if (z < 0 || z >= LEVELS) return 4;
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || c.blocks[z] == null) return z == 0 && c != null ? 0 : 4;
        int b = c.blocks[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
        int out = b & 7;
        if ((b & 16) != 0 && (!doorOpen(x, y, z, true) || barricades.containsKey(doorKey(x, y, z, true)))) out |= 1;
        if ((b & 32) != 0 && (!doorOpen(x, y, z, false) || barricades.containsKey(doorKey(x, y, z, false)))) out |= 2;
        if ((b & 64) != 0) out |= 1;      // nobody walks through a window: they climb
        if ((b & 128) != 0) out |= 2;
        return out;
    }
    int blockAt(int x, int y) { return edgesAt(x, y, 0); }
    int blockAtMap(int x, int y) { return edgesAt(x, y, 0); }
    boolean inside(float x, float z) { return room((int) Math.floor(x), (int) Math.floor(z), 0); }
    boolean inside(float x, float z, int level) { return room((int) Math.floor(x), (int) Math.floor(z), level); }

    boolean blocked(float x, float z, float r) { return blockedAt(x, z, r, 0); }

    /** A circle of radius r on a level, against walls, doors, fences, windows, solid tiles, water and open air. */
    /** The Surface heights (in the game's tile pixels) of tiles a person can stand on, and fences too tall to hop. */
    final Map<String, Integer> surfaces = new HashMap<>();
    /** Every property each tile picture has, with its value (FootstepMaterial=Wood, ContainerCapacity=50...), for mods. */
    final Map<String, Map<String, String>> tileValues = new HashMap<>();
    /** Is a tree on this tile or right beside it? */
    boolean treeNear(float x, float z) {
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        for (int ty = cz - 1; ty <= cz + 1; ty++) for (int tx = cx - 1; tx <= cx + 1; tx++) {
            int[] t = tilesAt(tx, ty, 0);
            if (t != null) for (int id : t) if ((flags[id] & TREE) != 0 && Math.abs(tx + 0.5f - x) < 1f && Math.abs(ty + 0.5f - z) < 1f) return true;
        }
        return false;
    }
    final Set<String> tallFences = new HashSet<>();
    /** How high the feet of whoever is moving are above the ground (plus a step); 0 outside the player's own move: a body
     *  on the ground is stopped by everything solid, a body in the air clears what is lower than its feet. */
    volatile float vaultFeet;
    /** True while the player moves: water doesn't stop them (they swim); for everyone else it does. */
    volatile boolean swimOK;
    /** Is there water on this tile? */
    boolean waterAt(int x, int y, int z) {
        int[] t = tilesAt(x, y, z);
        if (t != null) for (int id : t) if ((flags[id] & WATER) != 0) return true;
        return false;
    }
    /** The top of what's solid on this tile, in metres: 99 if it can't be stood on (a tree, water, a wall). */
    float tileTop(int tx, int ty, int level) {
        if (level == 0) {
            float boxTop = 0f;
            synchronized (placedBoxes) { for (PlacedBox bx : placedBoxes) if (tx >= bx.x0 && tx <= bx.x1 && ty >= bx.y0 && ty <= bx.y1) boxTop = Math.max(boxTop, bx.h); }
            if (boxTop > 0f) return boxTop;
        }
        int[] t = tilesAt(tx, ty, level);
        if (t == null) return 99f;
        float top = 0f;
        for (int id : t) {
            int f = flags[id];
            String n = names.get(id);
            boolean solid = solidBuilt.contains(n) || (f & (SOLID | WATER)) != 0;
            if (!solid || (f & (FRAME_N | FRAME_W)) != 0) continue;
            if ((f & (TREE | WATER | WALL_N | WALL_W)) != 0) return 99f;
            Integer s = surfaces.get(n);
            float h = s != null ? Math.max(0.3f, Math.min(1.4f, s / 38f)) : solidBuilt.contains(n) ? 1.0f : 1.15f;
            top = Math.max(top, h);
        }
        return top == 0f ? 99f : top;
    }
    /** The top of a fence on a tile's north or west edge, in metres: 1.0 hoppable, 1.9 tall, 99 if anything else stands there. */
    float edgeTop(int tx, int ty, int level, boolean north) {
        int[] t = tilesAt(tx, ty, level);
        if (t == null) return 99f;
        float top = 0f;
        int fence = north ? FENCE_N : FENCE_W, hard = north ? (WALL_N | DOOR_N | WINDOW_N | FRAME_N) : (WALL_W | DOOR_W | WINDOW_W | FRAME_W);
        for (int id : t) {
            int f = flags[id];
            // a fence is marked hoppable and also as a wall; a wall, door or window that isn't hoppable is a real wall
            if ((f & fence) != 0) top = Math.max(top, tallFences.contains(names.get(id)) ? 1.9f : 1.0f);
            else if ((f & hard) != 0) return 99f;
        }
        return top == 0f ? 99f : top;
    }
    /** How high the ground is under a body at x, z whose feet are this high: the top of the highest solid thing it is above. */
    float platformAt(float x, float z, int level, float feet) {
        float best = 0f;
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        for (int ty = cz - 1; ty <= cz + 1; ty++) for (int tx = cx - 1; tx <= cx + 1; tx++) {
            if ((edgesAt(tx, ty, level) & 4) == 0) continue;
            if (x < tx + 0.08f - 0.15f || x > tx + 0.92f + 0.15f || z < ty + 0.08f - 0.15f || z > ty + 0.92f + 0.15f) continue;
            float top = tileTop(tx, ty, level);
            if (top <= feet) best = Math.max(best, top);
        }
        return best;
    }
    boolean blockedAt(float x, float z, float r, int level) { return blockedAt(x, z, r, level, vaultFeet); }

    /** Same test with an explicit feet height. The camera passes 0f: a vault must not make walls look passable. */
    boolean blockedAt(float x, float z, float r, int level, float feet) {
        if (level == 0 && Places.blocks(x, z, r)) return true;      // a mod's stalls, walls and towers
        int cx = (int) Math.floor(x), cz = (int) Math.floor(z);
        float t = 0.06f;
        for (int ty = cz - 1; ty <= cz + 1; ty++) for (int tx = cx - 1; tx <= cx + 1; tx++) {
            int b = edgesAt(tx, ty, level);
            if (((b & 4) != 0 || ((b & 8) != 0 && !swimOK)) && x > tx + 0.08f - r && x < tx + 0.92f + r && z > ty + 0.08f - r && z < ty + 0.92f + r && (feet <= 0f || feet < tileTop(tx, ty, level) - 0.03f)) return true;
            if ((b & 1) != 0 && x > tx - r && x < tx + 1 + r && z > ty - t - r && z < ty + t + r && (feet <= 0f || feet < edgeTop(tx, ty, level, true) - 0.03f)) return true;
            if ((b & 2) != 0 && z > ty - r && z < ty + 1 + r && x > tx - t - r && x < tx + t + r && (feet <= 0f || feet < edgeTop(tx, ty, level, false) - 0.03f)) return true;
        }
        return false;
    }

    /** A low (hoppable) fence on the edge from (x, y) towards (dx, dy): a zombie can vault it, as Crossed's zombies do. */
    boolean hoppableFenceBetween(int x, int y, int z, int dx, int dy) {        int ex, ey;
        boolean north;
        if (dy != 0) { north = true; ex = x; ey = dy > 0 ? y + 1 : y; }
        else if (dx != 0) { north = false; ex = dx > 0 ? x + 1 : x; ey = y; }
        else return false;
        int[] t = tilesAt(ex, ey, z);
        if (t == null) return false;
        int want = north ? FENCE_N : FENCE_W;
        boolean fence = false;
        for (int id : t) {
            if ((flags[id] & want) == 0) continue;
            if (tallFences.contains(names.get(id))) return false;
            fence = true;
        }
        return fence;
    }

    /** A tall (head-high) fence on the edge from (x, y) towards (dx, dy): Crossed's zombies climb these. */
    boolean tallFenceBetween(int x, int y, int z, int dx, int dy) {
        int ex, ey;
        boolean north;
        if (dy != 0) { north = true; ex = x; ey = dy > 0 ? y + 1 : y; }
        else if (dx != 0) { north = false; ex = dx > 0 ? x + 1 : x; ey = y; }
        else return false;
        int[] t = tilesAt(ex, ey, z);
        if (t == null) return false;
        int want = north ? FENCE_N : FENCE_W;
        for (int id : t) if ((flags[id] & want) != 0 && tallFences.contains(names.get(id))) return true;
        return false;
    }

    /** Which level a walker ends up on stepping to the next tile, or -1. Doors don't count: zombies go through them the hard way. */
    int canWalk(int x, int y, int z, int dx, int dy) {
        int part = stairAt(x, y, z);
        if (part == 3 && dy == -1 && z + 1 < LEVELS && (rawEdges(x, y - 1, z + 1) & 4) == 0) return z + 1;
        if (part == 6 && dx == -1 && z + 1 < LEVELS && (rawEdges(x - 1, y, z + 1) & 4) == 0) return z + 1;
        if (z > 0) {
            if (dy == 1 && stairAt(x, y + 1, z - 1) == 3) return z - 1;
            if (dx == 1 && stairAt(x + 1, y, z - 1) == 6) return z - 1;
        }
        int here = rawEdges(x, y, z), there = rawEdges(x + dx, y + dy, z);
        if ((here & 12) != 0 || (there & 12) != 0) return -1;      // walkers don't swim
        boolean open = dx == 1 ? (there & 2) == 0 : dx == -1 ? (here & 2) == 0 : dy == 1 ? (there & 1) == 0 : (here & 1) == 0;
        return open ? z : -1;
    }
    private int rawEdges(int x, int y, int z) {
        int up = z > 0 && !upOverride.isEmpty() ? upBits(x, y, z) : 0;
        return rawEdges0(x, y, z) | up;
    }
    private int rawEdges0(int x, int y, int z) {
        if (z == 0 && !blockOverride.isEmpty()) { Integer o = overrideAt(x, y); if (o != null) return o & 7; }
        if (z < 0 || z >= LEVELS) return 4;
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || c.blocks[z] == null) return z == 0 && c != null ? 0 : 4;
        return c.blocks[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)] & 7;
    }
    /** What a door on this edge is made of, or null. */
    String doorSprite(int x, int y, int z, boolean north) {
        int[] t = tilesAt(x, y, z);
        if (t == null) return null;
        for (int id : t) if ((flags[id] & (north ? DOOR_N : DOOR_W)) != 0) return names.get(id);
        synchronized (placedWalls) { for (PlacedWall w : placedWalls) if (w.z == z && w.x == x && w.y == y && w.north == north && w.kind.equals("door") && !w.tile.isEmpty()) return w.tile; }
        return null;
    }
    /** Double doors and garage doors move as one: the rest of the line follows this piece. */
    void spreadDoor(int x, int y, int z, boolean north, boolean open) {
        if (!wholeDoors.contains(doorSprite(x, y, z, north))) return;
        for (int sign = -1; sign <= 1; sign += 2) for (int k = 1; k < 8; k++) {
            int tx = north ? x + sign * k : x, ty = north ? y : y + sign * k;
            if (!wholeDoors.contains(doorSprite(tx, ty, z, north))) break;
            String key = doorKey(tx, ty, z, north);
            if (open) openDoors.add(key); else openDoors.remove(key);
        }
    }
    /** Walking at a slant past the top of a staircase: you meant to go down it. Null when that isn't what's happening. */
    float[] stairAssist(float x, float y, int z, float dx, float dy, float r) {
        if (z <= 0) return null;
        int cx = (int) Math.floor(x), cy = (int) Math.floor(y);
        if (dy > 0f && dx != 0f && (int) Math.floor(y + dy + r) == cy + 1) {
            int col = cx + (dx > 0f ? 1 : -1);
            float gap = dx > 0f ? col - (x + r) : x - r - (col + 1);
            if (gap < 0.5f && stairAt(col, cy + 1, z - 1) == 3 && !blockedAt(col + 0.5f, cy + 0.65f, r, z))
                return new float[]{col + 0.5f, cy + 1 + r + 0.14f, z - 1};
        }
        if (dx > 0f && dy != 0f && (int) Math.floor(x + dx + r) == cx + 1) {
            int row = cy + (dy > 0f ? 1 : -1);
            float gap = dy > 0f ? row - (y + r) : y - r - (row + 1);
            if (gap < 0.5f && stairAt(cx + 1, row, z - 1) == 6 && !blockedAt(cx + 0.65f, row + 0.5f, r, z))
                return new float[]{cx + 1 + r + 0.14f, row + 0.5f, z - 1};
        }
        return null;
    }
    /** What stops a line of sight on a tile: walls and shut doors, but not windows. */
    private int sightEdges(int x, int y, int z) {
        int up = z > 0 && !upOverride.isEmpty() ? upBits(x, y, z) & 3 : 0;
        return sightEdges0(x, y, z) | up;
    }
    private int sightEdges0(int x, int y, int z) {
        // built walls and cleared ground see the way they're built, not the way the map was
        if (z == 0 && !blockOverride.isEmpty()) { Integer o = overrideAt(x, y); if (o != null) return o & 3; }
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (z < 0 || z >= LEVELS || c == null || c.blocks[z] == null) return 0;
        int b = c.blocks[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
        int out = b & 3;
        if ((b & 16) != 0 && !doorOpen(x, y, z, true)) out |= 1;
        if ((b & 32) != 0 && !doorOpen(x, y, z, false)) out |= 2;
        return out;
    }
    /** Could something at one point see another on the same level? */
    boolean sees(float x0, float y0, float x1, float y1, int z) {
        int steps = (int) (Math.hypot(x1 - x0, y1 - y0) * 3f) + 1;
        if (Ground.on() && z == 0) {
            // shaped ground: a hill between two people blocks the view if it rises above the line between their heads
            float h0 = Ground.at(x0, y0) + 1.6f, h1 = Ground.at(x1, y1) + 1.6f;
            int look = Math.min(steps, 60);
            for (int i = 1; i < look; i++) {
                float t = (float) i / look;
                if (Ground.at(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t) > h0 + (h1 - h0) * t) return false;
            }
        }
        int cx = (int) Math.floor(x0), cy = (int) Math.floor(y0);
        int ex = (int) Math.floor(x1), ey = (int) Math.floor(y1);
        for (int i = 1; i <= steps; i++) {
            int nx = (int) Math.floor(x0 + (x1 - x0) * i / steps), ny = (int) Math.floor(y0 + (y1 - y0) * i / steps);
            if (z == 0 && !blockOverride.isEmpty() && (nx != ex || ny != ey) && (nx != cx || ny != cy)) {
                Integer o = blockOverride.get(key(nx, ny));
                if (o != null && (o & 12) != 0) return false;
            }
            if (nx != cx) { if ((sightEdges(Math.max(nx, cx), cy, z) & 2) != 0) return false; cx = nx; }
            if (ny != cy) { if ((sightEdges(cx, Math.max(ny, cy), z) & 1) != 0) return false; cy = ny; }
        }
        return true;
    }
    /** What's underfoot: 0 grass, 1 wood, 2 concrete, 3 tile. */
    int surfaceAt(int x, int y, int z) {
        int[] t = tilesAt(x, y, z);
        int out = room(x, y, z) ? 1 : 2;
        if (t == null) return out;
        for (int id : t) {
            String n = names.get(id);
            if (n.startsWith("blends_natural") || n.contains("natural")) out = 0;
            else if (n.contains("tile") && !n.contains("wood") && room(x, y, z)) out = 3;
            else if (n.contains("wood")) out = 1;
        }
        return out;
    }

    /** The closed door between two neighbouring tiles, or null. */
    String doorBetween(int x, int y, int z, int dx, int dy) {
        int tx = dx == 1 || dy == 1 ? x + dx : x, ty = dx == 1 || dy == 1 ? y + dy : y;
        boolean north = dy != 0;
        Cell c = cells.get(key(Math.floorDiv(tx, 256), Math.floorDiv(ty, 256)));
        if (z < 0 || z >= LEVELS || c == null || c.blocks[z] == null) return null;
        int b = c.blocks[z][Math.floorMod(ty, 256) * 256 + Math.floorMod(tx, 256)];
        if ((b & (north ? 16 : 32)) == 0 || doorOpen(tx, ty, z, north)) return null;
        return doorKey(tx, ty, z, north);
    }
    /** Whether a window stands on this edge, and what it's made of. Null when there's none. */
    String windowSprite(int x, int y, int z, boolean north) {
        int[] t = tilesAt(x, y, z);
        if (t == null) return null;
        for (int id : t) if ((flags[id] & (north ? WINDOW_N : WINDOW_W)) != 0) return names.get(id);
        return null;
    }
    boolean windowCanOpen(String sprite) {
        int[] o = sprite == null ? null : windowOffsets.get(sprite);
        return o != null && o[0] != 0 && !lockedWindows.contains(sprite);
    }
    /** The window between two neighbouring tiles, as {x, y, north}, or null. */
    int[] windowBetween(int x, int y, int z, int dx, int dy) {
        int tx = dx == 1 || dy == 1 ? x + dx : x, ty = dx == 1 || dy == 1 ? y + dy : y;
        boolean north = dy != 0;
        Cell c = cells.get(key(Math.floorDiv(tx, 256), Math.floorDiv(ty, 256)));
        if (z < 0 || z >= LEVELS || c == null || c.blocks[z] == null) return null;
        int b = c.blocks[z][Math.floorMod(ty, 256) * 256 + Math.floorMod(tx, 256)];
        return (b & (north ? 64 : 128)) == 0 ? null : new int[]{tx, ty, north ? 1 : 0};
    }
    /** The nearest window in reach, as {x, y, north}. */
    int[] nearestWindow(float px, float py, int z, float reach) {
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py);
        float best = reach * reach;
        int[] out = null;
        for (int y = cy - 2; y <= cy + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
            if (c == null || z >= LEVELS || c.blocks[z] == null) continue;
            int b = c.blocks[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
            if ((b & 64) != 0) { float d = (x + 0.5f - px) * (x + 0.5f - px) + (y - py) * (y - py); if (d < best) { best = d; out = new int[]{x, y, 1}; } }
            if ((b & 128) != 0) { float d = (x - px) * (x - px) + (y + 0.5f - py) * (y + 0.5f - py); if (d < best) { best = d; out = new int[]{x, y, 0}; } }
        }
        return out;
    }
    /** Can you stand here, on this level? False with open air under you. */
    boolean hasFloor(int x, int y, int z) { return z == 0 || (rawEdges(x, y, z) & 4) == 0 || stairAt(x, y, z) != 0; }

    /** The nearest door you could reach and work, as {x, y, north}. */
    int[] nearestDoor(float px, float py, int z, float reach) {
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py);
        float best = reach * reach;
        int[] out = null;
        for (int y = cy - 2; y <= cy + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
            if (c == null || z >= LEVELS || c.blocks[z] == null) continue;
            int b = c.blocks[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
            if ((b & 16) != 0) { float d = (x + 0.5f - px) * (x + 0.5f - px) + (y - py) * (y - py); if (d < best) { best = d; out = new int[]{x, y, 1}; } }
            if ((b & 32) != 0) { float d = (x - px) * (x - px) + (y + 0.5f - py) * (y + 0.5f - py); if (d < best) { best = d; out = new int[]{x, y, 0}; } }
        }
        // doors from the designer
        synchronized (placedWalls) {
            for (PlacedWall w : placedWalls) {
                if (w.z != z || !w.kind.equals("door") || w.tile.isEmpty() || Math.abs(w.x - cx) > 3 || Math.abs(w.y - cy) > 3) continue;
                float d = w.north ? (w.x + 0.5f - px) * (w.x + 0.5f - px) + (w.y - py) * (w.y - py) : (w.x - px) * (w.x - px) + (w.y + 0.5f - py) * (w.y + 0.5f - py);
                if (d < best) { best = d; out = new int[]{w.x, w.y, w.north ? 1 : 0}; }
            }
        }
        return out;
    }
    /** The sprite the game shows when a door stands open: two along from its closed one. Loaded on demand. GL thread. */
    void loadOpenDoorArt() throws Exception {
        Set<String> want = new HashSet<>();
        for (int i = 0; i < names.size(); i++) if (i < flags.length && (flags[i] & (DOOR_N | DOOR_W)) != 0) { String o = openSprite(names.get(i)); if (o != null) want.add(o); }
        for (int i = 0; i < names.size(); i++) if (i < flags.length && (flags[i] & (WINDOW_N | WINDOW_W)) != 0) {
            for (int st = 1; st <= 2; st++) { String v = windowVariant(names.get(i), st); if (v != null) want.add(v); }
        }
        if (TestArea.land != null) want.addAll(TestArea.land.allSprites());
        if (TestArea.works != null) want.addAll(TestArea.works.allSprites());
        for (Cell ce : pendingEdits) reapplyEdits(ce);
        pendingEdits.clear();
        {
            Set<String> sheets = new HashSet<>(), numbers = new HashSet<>();
            for (String n : new ArrayList<>(names)) {
                if (n.startsWith("walls_exterior") && !n.startsWith("walls_exterior_roofs") && n.lastIndexOf('_') > 0) sheets.add(n.substring(0, n.lastIndexOf('_')));
                else if (n.startsWith("walls_") && n.lastIndexOf('_') > 0) numbers.add(n.substring(n.lastIndexOf('_')));
            }
            for (String sh : sheets) for (String num : numbers) if (art.containsKey(sh + num)) want.add(sh + num);
            // and every shape of each wallpaper in use, in its own row of the sheet: the hidden inside faces need them
            for (String n : new ArrayList<>(names)) {
                if (!n.startsWith("walls_") || n.startsWith("walls_exterior") || n.lastIndexOf('_') <= 0) continue;
                Integer wid = nameId.get(n);
                if (wid == null || wid >= flags.length || (flags[wid] & (WALL_N | WALL_W)) == 0) continue;
                String sh = n.substring(0, n.lastIndexOf('_') + 1);
                int num;
                try { num = Integer.parseInt(n.substring(n.lastIndexOf('_') + 1)); } catch (NumberFormatException e) { continue; }
                for (int k = num & ~15; k <= (num | 15); k++) if (art.containsKey(sh + k)) want.add(sh + k);
            }
        }
        ensureArt(want);
    }
    /** A window's sprite in a state: 1 open, 2 smashed, by the offsets in the game's tile data. */
    String windowVariant(String closed, int state) {
        int[] o = windowOffsets.get(closed);
        if (o == null || o[state - 1] == 0) return null;
        int u = closed.lastIndexOf('_');
        try { return closed.substring(0, u + 1) + (Integer.parseInt(closed.substring(u + 1)) + o[state - 1]); }
        catch (RuntimeException e) { return null; }
    }
    static String openSprite(String closed) {
        int u = closed.lastIndexOf('_');
        try { return closed.substring(0, u + 1) + (Integer.parseInt(closed.substring(u + 1)) + 2); }
        catch (RuntimeException e) { return null; }
    }

    String containerOf(int id) { return containers.get(names.get(id)); }
    String containerOfName(String sprite) { return containers.get(sprite); }
    float capacityOfName(String sprite) { Integer id = nameId.get(sprite); return id == null ? 20f : capacityOf(id); }
    float capacityOf(int id) { return capacities.getOrDefault(names.get(id), 50f); }
    /** The map's rooms touching a box of tiles: {name, level, int[] world rects (x, y, w, h)...}, as the game's RoomDefs. */
    List<Object[]> roomsIn(int x, int y, int w, int h) {
        List<Object[]> out = new ArrayList<>();
        for (Cell c : cells.values()) {
            if (c == null || c.rooms.isEmpty()) continue;
            if (c.ox + 256 <= x || c.oy + 256 <= y || c.ox >= x + w || c.oy >= y + h) continue;
            for (Object[] r : c.rooms) {
                int[] local = (int[]) r[2];
                int[] world = new int[local.length];
                boolean hit = false;
                for (int q = 0; q < local.length; q += 4) {
                    world[q] = local[q] + c.ox; world[q + 1] = local[q + 1] + c.oy; world[q + 2] = local[q + 2]; world[q + 3] = local[q + 3];
                    if (world[q] < x + w && world[q] + world[q + 2] > x && world[q + 1] < y + h && world[q + 1] + world[q + 3] > y) hit = true;
                }
                if (hit) out.add(new Object[]{r[0], r[1], world});
            }
        }
        return out;
    }
    String roomNameAt(int x, int y, int z) {
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || z < 0 || z >= LEVELS || c.roomName[z] == null) return "all";
        String n = c.roomName[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
        return n == null ? "all" : n;
    }
    /** Can you reach from one tile to a neighbouring one? Walls stop you; furniture doesn't. */
    boolean reachable(int ax, int ay, int bx, int by) { return reachable(ax, ay, bx, by, 0); }
    boolean reachable(int ax, int ay, int bx, int by, int z) {
        if (ax == bx && ay == by) return true;
        int dx = bx - ax, dy = by - ay;
        if (dx != 0 && dy != 0) return (edgeOpen(ax, ay, dx, 0, z) && edgeOpen(ax + dx, ay, 0, dy, z)) || (edgeOpen(ax, ay, 0, dy, z) && edgeOpen(ax, ay + dy, dx, 0, z));
        return edgeOpen(ax, ay, dx, dy, z);
    }
    private boolean edgeOpen(int x, int y, int dx, int dy, int z) {
        if (dx == 1) return (edgesAt(x + 1, y, z) & 2) == 0;
        if (dx == -1) return (edgesAt(x, y, z) & 2) == 0;
        if (dy == 1) return (edgesAt(x, y + 1, z) & 1) == 0;
        return (edgesAt(x, y, z) & 1) == 0;
    }

    private final Map<String, float[]> icons = new HashMap<>();
    /** An item picture: {gl texture, s0, t0, s1, t1}. Its atlas page loads the first time it's needed. GL thread. */
    float[] icon(String name) {
        if (icons.containsKey(name)) return icons.get(name);
        float[] out = null;
        Entry e = art.get(name);
        if (e != null) {
            try {
                long k = ((long) e.pack << 32) | e.page;
                int[] page = uploaded.get(k);
                if (page == null) {
                    long[] loc = packPages.get(e.pack).get(e.page);
                    byte[] png = new byte[(int) loc[1]];
                    ByteBuffer d = packFiles.get(e.pack).duplicate();
                    d.position((int) loc[0]);
                    d.get(png);
                    BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
                    int iw = img.getWidth(), ih = img.getHeight();
                    int[] px = img.getRGB(0, 0, iw, ih, null, 0, iw);
                    ByteBuffer buf = ByteBuffer.allocateDirect(iw * ih * 4);
                    for (int p : px) buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
                    buf.flip();
                    int tid = glGenTextures();
                    glBindTexture(GL_TEXTURE_2D, tid);
                    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, iw, ih, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
                    glGenerateMipmap(GL_TEXTURE_2D);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                    page = new int[]{tid, iw, ih};
                    uploaded.put(k, page);
                }
                out = new float[]{page[0], e.x / (float) page[1], e.y / (float) page[2], (e.x + e.w) / (float) page[1], (e.y + e.h) / (float) page[2]};
            } catch (Exception ex) {
                System.out.println("icon not read: " + name + ": " + ex);
            }
        }
        icons.put(name, out);
        return out;
    }

    int[] tilesAt(int x, int y, int z) {
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || z < 0 || z >= LEVELS || c.tiles[z] == null) return null;
        return c.tiles[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
    }
    /** Ground-floor tiles that want flat ground: indoors, roads, pavements, car parks and water. False where nothing is loaded. */
    boolean builtUp(int x, int y) {
        if (room(x, y, 0)) return true;
        int[] t = tilesAt(x, y, 0);
        if (t == null) return false;
        for (int id : t) {
            if (id < 0 || id >= flags.length) continue;
            if ((flags[id] & WATER) != 0) return true;
            if ((flags[id] & (WALL_N | WALL_W | FENCE_N | FENCE_W | DOOR_N | DOOR_W | WINDOW_N | WINDOW_W)) != 0) return true;
            String n = names.get(id);
            if (n.startsWith("blends_street") || n.startsWith("floors_exterior_street") || n.startsWith("floors_exterior_tilesandstone") || n.startsWith("street_")) return true;
        }
        return false;
    }

    boolean room(int x, int y, int z) {
        Cell c = cells.get(key(Math.floorDiv(x, 256), Math.floorDiv(y, 256)));
        if (c == null || z < 0 || z >= LEVELS || c.room[z] == null) return false;
        return c.room[z][Math.floorMod(y, 256) * 256 + Math.floorMod(x, 256)];
    }


    // ---------------------------------------------------------------- tile art
    record Entry(int pack, int page, int x, int y, int w, int h, int ox, int oy, int fw, int fh) {}
    private final Map<String, Entry> art = new HashMap<>();
    boolean hasArt(String name) { return art.containsKey(name); }
    /** A pack picture's full size {w, h}, or null if there's no such picture. */
    int[] artSize(String name) {
        try { if (!art.containsKey(name)) ensureArtFor(name); } catch (Exception e) { return null; }
        Entry e = art.get(name);
        if (e == null) return null;
        return new int[]{e.fw() > 0 ? e.fw() : e.w(), e.fh() > 0 ? e.fh() : e.h()};
    }
    void ensureArtFor(String name) throws Exception { if (!art.containsKey(name)) ensureArt(Set.of(name)); }
    /** For checks: pictures drawn as standing cards near here, by sheet, with what the tile data says about them. */
    void cardAudit(int px, int py, int R) {
        Map<String, Integer> n = new java.util.TreeMap<>();
        for (int z = 0; z <= scanTop; z++) for (int y = py - R; y <= py + R; y++) for (int x = px - R; x <= px + R; x++) {
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                int f = flags[id];
                String nm = names.get(id);
                boolean edge = (f & (WALL_N | WALL_W | DOOR_N | DOOR_W | WINDOW_N | WINDOW_W | FRAME_N | FRAME_W | FENCE_N | FENCE_W | ATTACH_N | ATTACH_W)) != 0;
                if (edge || (f & (FLOOR | ROOF | CEILING | GABLE | OVERLAY | TREE)) != 0 || models[id] != null) continue;
                String sheet = nm.substring(0, Math.max(0, nm.lastIndexOf('_')));
                n.merge(sheet + (props.containsKey(nm) ? "" : " [no tile data]"), 1, Integer::sum);
            }
        }
        n.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(30).forEach(e -> System.out.println("CARDS " + e.getValue() + " " + e.getKey()));
    }
    int flagsOf(int id) { return id < flags.length ? flags[id] : 0; }
    /** Snow on the ground: how much (0 to 1), and the game's own whole-tile snow pictures. GL thread fills them. */
    volatile float snowNow, snowDepthNow;
    TexInfo[] snowTiles = new TexInfo[0];
    // ---- texture packs: pictures in place of the game's, colour rules, top-down floor pictures
    private final Map<Integer, TexInfo> packOriginal = new HashMap<>();
    private final Map<String, Integer> packGl = new HashMap<>();
    private volatile Map<Integer, float[]> packTint = new HashMap<>();
    private volatile List<Object[]> packFloors = new ArrayList<>();      // prefix, TexInfo of the picture, tiles across
    private final java.util.concurrent.ConcurrentHashMap<Integer, float[]> tintCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final float[] NO_TINT = {1f, 1f, 1f};
    private List<String[]> tintRules = new ArrayList<>();
    float[] tintOf(int id) {
        if (tintRules.isEmpty()) return NO_TINT;
        return tintCache.computeIfAbsent(id, k -> {
            String n = names.get(k); String best = null; float[] c = NO_TINT;
            for (String[] r : tintRules) if (n.startsWith(r[0]) && (best == null || r[0].length() > best.length())) {
                String[] p = r[1].trim().split("\\s+");
                try { c = new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])}; best = r[0]; } catch (Exception e) { }
            }
            return c;
        });
    }
    private int glPicture(Path p) throws Exception {
        Integer have = packGl.get(p.toString());
        if (have != null) return have;
        java.awt.image.BufferedImage im = javax.imageio.ImageIO.read(p.toFile());
        int w = im.getWidth(), h = im.getHeight();
        ByteBuffer px = org.lwjgl.BufferUtils.createByteBuffer(w * h * 4);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) { int c = im.getRGB(x, y); px.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24)); }
        px.flip();
        int gl = org.lwjgl.opengl.GL11.glGenTextures();
        org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, gl);
        org.lwjgl.opengl.GL11.glTexImage2D(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0, org.lwjgl.opengl.GL11.GL_RGBA8, w, h, 0, org.lwjgl.opengl.GL11.GL_RGBA, org.lwjgl.opengl.GL11.GL_UNSIGNED_BYTE, px);
        org.lwjgl.opengl.GL30.glGenerateMipmap(org.lwjgl.opengl.GL11.GL_TEXTURE_2D);
        org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MIN_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR_MIPMAP_LINEAR);
        org.lwjgl.opengl.GL11.glTexParameteri(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, org.lwjgl.opengl.GL11.GL_TEXTURE_MAG_FILTER, org.lwjgl.opengl.GL11.GL_LINEAR);
        org.lwjgl.opengl.GL11.glBindTexture(org.lwjgl.opengl.GL11.GL_TEXTURE_2D, 0);
        packGl.put(p.toString(), gl);
        packGl.put(p + "|size", w * 100000 + h);
        return gl;
    }
    /** Puts these packs on, first one winning, and takes off any that aren't wanted. GL thread. */
    void usePacks(List<SeasonPacks.Pack> packs) throws Exception {
        for (var e : packOriginal.entrySet()) if (e.getKey() < tex.length) tex[e.getKey()] = e.getValue();
        packOriginal.clear();
        List<String[]> tints = new ArrayList<>();
        List<Object[]> floors = new ArrayList<>();
        int swapped = 0;
        for (int pi = packs.size() - 1; pi >= 0; pi--) {        // last first, so the first pack's pictures win
            SeasonPacks.Pack p = packs.get(pi);
            Path tiles = p.dir().resolve("tiles");
            if (Files.isDirectory(tiles)) try (var st = Files.list(tiles)) {
                for (Path f : (Iterable<Path>) st::iterator) {
                    String fn = f.getFileName().toString();
                    if (!fn.endsWith(".png")) continue;
                    Integer id = nameId.get(fn.substring(0, fn.length() - 4));
                    if (id == null || id >= tex.length || tex[id] == null) continue;
                    TexInfo was = packOriginal.containsKey(id) ? packOriginal.get(id) : tex[id];
                    int gl = glPicture(f), size = packGl.get(f + "|size"), w = size / 100000, h = size % 100000;
                    packOriginal.putIfAbsent(id, tex[id]);
                    tex[id] = new TexInfo(gl, 0f, 0f, 1f, 1f, 0f, 0f, w, h, w, h, was.tilePx() * w / Math.max(1f, was.wOrig()));
                    swapped++;
                }
            }
            tints.addAll(0, p.tints());
            for (String[] fl : p.floors()) {
                String[] v = fl[1].trim().split("\\s+");
                Path pic = p.dir().resolve(v[0]);
                if (!Files.isRegularFile(pic)) continue;
                int n = 1; try { n = Math.max(1, Integer.parseInt(v.length > 1 ? v[1] : "1")); } catch (NumberFormatException e) { }
                int gl = glPicture(pic);
                floors.add(0, new Object[]{fl[0], new TexInfo(gl, 0f, 0f, 1f, 1f, 0f, 0f, 1f, 1f, 1f, 1f, 1f), n});
            }
        }
        tintRules = tints; tintCache.clear();
        packFloors = floors;
        System.out.printf("texture packs: %d pictures swapped, %d colour rules, %d floor pictures%n", swapped, tints.size(), floors.size());
    }
    private Object[] floorPicture(String ground) {
        for (Object[] f : packFloors) if (ground.startsWith((String) f[0])) return f;
        return null;
    }
    void loadSnowArt() throws Exception {
        if (snowTiles.length > 0) return;
        Set<String> want = new java.util.TreeSet<>();
        for (int i = 0; i < 8; i++) if (art.containsKey("e_newsnow_ground_1_" + i)) want.add("e_newsnow_ground_1_" + i);
        ensureArt(want);
        List<TexInfo> got = new ArrayList<>();
        for (String n : want) { Integer id = nameId.get(n); if (id != null && id < tex.length && tex[id] != null) got.add(tex[id]); }
        snowTiles = got.toArray(new TexInfo[0]);
        System.out.println("snow tiles: " + snowTiles.length + " of " + want);
    }
    private final List<ByteBuffer> packFiles = new ArrayList<>();
    private final List<List<long[]>> packPages = new ArrayList<>();   // png start, png length

    void indexPack(Path p) throws Exception {
        if (!Files.isRegularFile(p)) return;
        try (RandomAccessFile f = new RandomAccessFile(p.toFile(), "r"); FileChannel ch = f.getChannel()) {
            ByteBuffer b = ch.map(FileChannel.MapMode.READ_ONLY, 0, ch.size()).order(ByteOrder.LITTLE_ENDIAN);
            int packId = packFiles.size();
            packFiles.add(b);
            List<long[]> pages = new ArrayList<>();
            packPages.add(pages);
            boolean pz = b.getInt(0) == 0x4B505A50;
            b.position(pz ? 8 : 0);
            int nPages = b.getInt();
            for (int pg = 0; pg < nPages; pg++) {
                int nameLen = b.getInt(); b.position(b.position() + nameLen);
                int entries = b.getInt();
                b.getInt();                                 // has alpha
                for (int e = 0; e < entries; e++) {
                    byte[] nm = new byte[b.getInt()];
                    b.get(nm);
                    Entry en = new Entry(packId, pg, b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt(), b.getInt());
                    art.putIfAbsent(new String(nm, java.nio.charset.StandardCharsets.ISO_8859_1), en);
                }
                long start;
                long len;
                if (pz) {
                    len = b.getInt() & 0xffffffffL;
                    start = b.position();
                    b.position((int) (start + len));
                } else {
                    start = b.position();
                    int q = (int) start + 8;
                    while (true) {                           // walk the png chunks
                        int l = b.order(ByteOrder.BIG_ENDIAN).getInt(q);
                        int type = b.getInt(q + 4);
                        b.order(ByteOrder.LITTLE_ENDIAN);
                        q += 12 + l;
                        if (type == 0x49454E44) break;
                    }
                    len = q - start;
                    b.position(q);
                    if (b.remaining() >= 4 && b.getInt(q) == 0xDEADBEEF) b.position(q + 4);
                }
                pages.add(new long[]{start, len});
            }
        }
    }

    /** For study: every picture of these sheets on one labelled sheet, saved as a PNG. */
    void dumpSprites(String[] prefixes, Path out) throws Exception {
        List<String> want = new ArrayList<>();
        for (String n : art.keySet()) for (String p : prefixes) if (n.startsWith(p + "_") && n.substring(p.length() + 1).matches("[0-9]+")) want.add(n);
        want.sort(java.util.Comparator.comparing((String n) -> n.substring(0, n.lastIndexOf('_'))).thenComparingInt(n -> Integer.parseInt(n.substring(n.lastIndexOf('_') + 1))));
        int cell = 136, cols = 12, rows = (want.size() + cols - 1) / cols;
        BufferedImage sheet = new BufferedImage(cols * cell, Math.max(1, rows) * (cell + 14), BufferedImage.TYPE_INT_RGB);
        var gr = sheet.createGraphics();
        gr.setColor(new java.awt.Color(70, 70, 80)); gr.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        Map<Long, BufferedImage> pages = new HashMap<>();
        for (int i = 0; i < want.size(); i++) {
            Entry e = art.get(want.get(i));
            long k = ((long) e.pack << 32) | e.page;
            BufferedImage img = pages.get(k);
            if (img == null) {
                long[] loc = packPages.get(e.pack).get(e.page);
                byte[] png = new byte[(int) loc[1]];
                ByteBuffer d = packFiles.get(e.pack).duplicate();
                d.position((int) loc[0]); d.get(png);
                img = ImageIO.read(new ByteArrayInputStream(png));
                pages.put(k, img);
            }
            int cx = (i % cols) * cell, cy = (i / cols) * (cell + 14);
            float sc = Math.min(1f, (cell - 4f) / Math.max(e.fw, e.fh));
            gr.drawImage(img.getSubimage(e.x, e.y, e.w, e.h), cx + 2 + Math.round(e.ox * sc), cy + 2 + Math.round(e.oy * sc), Math.max(1, Math.round(e.w * sc)), Math.max(1, Math.round(e.h * sc)), null);
            gr.setColor(java.awt.Color.WHITE);
            String nm = want.get(i);
            gr.drawString(nm.substring(Math.max(0, nm.length() - 22)), cx + 2, cy + cell + 11);
        }
        ImageIO.write(sheet, "png", out.toFile());
        System.out.println("SPRITES " + want.size() + " pictures to " + out);
    }

    /** Decodes every atlas page the map uses (in parallel) and uploads them. GL thread. */
    void loadArt() throws Exception {
        boolean[] used = new boolean[names.size()];
        for (Cell c : cells.values()) for (int[][] lv : c.tiles) if (lv != null) for (int[] t : lv) if (t != null) for (int id : t) used[id] = true;
        uploadPages(used);
        Set<String> outside = new HashSet<>();
        for (String n : art.keySet()) if (n.startsWith("walls_") && !n.startsWith("walls_interior") && !n.startsWith("walls_exterior_roofs") && (classify(n) & WALL_SHAPE) != 0) outside.add(n);
        ensureArt(outside);
    }

    private final Map<Long, int[]> uploaded = new HashMap<>();     // page -> gl id, width, height

    private void uploadPages(boolean[] used) throws Exception {
        Map<Long, List<Integer>> perPage = new HashMap<>();
        for (int i = 0; i < used.length; i++) {
            if (!used[i]) continue;
            Entry e = art.get(names.get(i));
            if (e != null) perPage.computeIfAbsent(((long) e.pack << 32) | e.page, k -> new ArrayList<>()).add(i);
        }
        System.out.println("art: " + perPage.size() + " atlas pages for " + perPage.values().stream().mapToInt(List::size).sum() + " tiles");
        Map<Long, BufferedImage> images = new java.util.concurrent.ConcurrentHashMap<>();
        perPage.keySet().parallelStream().forEach(k -> {
            if (uploaded.containsKey(k)) return;
            try {
                long[] loc = packPages.get((int) (k >> 32)).get((int) (long) k);
                byte[] png = new byte[(int) loc[1]];
                ByteBuffer d = packFiles.get((int) (k >> 32)).duplicate();
                d.position((int) loc[0]);
                d.get(png);
                images.put(k, ImageIO.read(new ByteArrayInputStream(png)));
            } catch (Exception ex) {
                System.out.println("atlas page not read: " + ex);
            }
        });
        for (var en : perPage.entrySet()) {
            int[] page = uploaded.get(en.getKey());
            if (page == null) {
                BufferedImage img = images.get(en.getKey());
                if (img == null) continue;
                int iw = img.getWidth(), ih = img.getHeight();
                int[] px = img.getRGB(0, 0, iw, ih, null, 0, iw);
                // remember the colour of roof and wall art: Cairn's 3D roofs wear it
                for (int id : en.getValue()) {
                    if ((flags[id] & (ROOF | WALL_N | WALL_W | ATTACH_N | ATTACH_W)) == 0 && !names.get(id).startsWith("fixtures_stairs")) continue;
                    Entry e = art.get(names.get(id));
                    long r = 0, gg = 0, bb = 0, n = 0;
                    for (int yy = e.y; yy < e.y + e.h && yy < ih; yy++) for (int xx = e.x; xx < e.x + e.w && xx < iw; xx++) {
                        int c = px[yy * iw + xx];
                        if ((c >>> 24) < 128) continue;
                        r += c >> 16 & 255; gg += c >> 8 & 255; bb += c & 255; n++;
                    }
                    if (n > 0) artColor.put(names.get(id), new float[]{r / (n * 255f), gg / (n * 255f), bb / (n * 255f)});
                    if ((flags[id] & ROOF) != 0) {
                        boolean[] mk = new boolean[e.w * e.h];
                        for (int yy = 0; yy < e.h && e.y + yy < ih; yy++) for (int xx = 0; xx < e.w && e.x + xx < iw; xx++) mk[yy * e.w + xx] = (px[(e.y + yy) * iw + e.x + xx] >>> 24) >= 128;
                        roofMask.put(names.get(id), new RoofMask(e.w, e.h, mk));
                    }
                }
                ByteBuffer buf = ByteBuffer.allocateDirect(iw * ih * 4);
                for (int p : px) buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
                buf.flip();
                int tid = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, tid);
                glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, iw, ih, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
                glGenerateMipmap(GL_TEXTURE_2D);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
                page = new int[]{tid, iw, ih};
                uploaded.put(en.getKey(), page);
            }
            int gl = page[0], w = page[1], h = page[2];
            for (int id : en.getValue()) {
                Entry e = art.get(names.get(id));
                float scale = e.fw > 200 ? 1f : 2f;   // 1x art is half the size
                tex[id] = new TexInfo(gl, e.x / (float) w, e.y / (float) h, (e.x + e.w) / (float) w, (e.y + e.h) / (float) h, e.ox, e.oy, e.w, e.h, e.fw, e.fh, e.fw >= 384 ? 128f : 64f * scale);
            }
        }
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    // ---------------------------------------------------------------- building the 3D world around a point
    static final float EDGE_INSET = 0.06f;
    private long buildId = 1000;

    /** Vanilla look: the game's own sprites for everything, its roof tiles, and its plants. */
    volatile boolean vanillaLook;
    /** Grass, plants, bushes, trees and power lines in 3D, in both looks. */
    boolean plants3d = true;
    /** The original look: the game's own pictures for absolutely everything. */
    volatile boolean og;
    volatile float[] wireVerts = new float[0];
    /** The crossarm pieces carry the wires; the shafts below them don't. */
    static cairn.host.PoleWires.Kind poleKind(String n) { return cairn.host.PoleWires.of(n); }
    /** Grass, bushes, hedges, flowers and trees. Houseplants count as furniture. */
    static boolean isNature(String n) {
        return n.startsWith("f_bushes") || n.startsWith("f_flowerbed") || n.startsWith("vegetation_foliage") || n.startsWith("vegetation_ornamental") || n.startsWith("vegetation_groundcover") || n.startsWith("vegetation_trees") || n.startsWith("vegetation_gardening") || n.startsWith("e_") || n.startsWith("d_plants") || n.startsWith("d_generic");
    }
    private int[] nextPole(int x, int y, int z, int dx, int dy, cairn.host.PoleWires.Kind k) {
        int misses = 0;
        for (int n = 2; n <= 150; n++) {
            boolean run = false;
            for (int side : new int[]{0, -1, 1}) {
                int qx = x + dx * n + (dx == 0 ? side : 0), qy = y + dy * n + (dy == 0 ? side : 0);
                int[] t = tilesAt(qx, qy, z);
                if (t != null) for (int id : t) if (poleKind(names.get(id)) == k) return new int[]{qx, qy};
                if (t != null) for (int id : t) if (names.get(id).startsWith("appliances_com_01_")) run = true;
            }
            // past a short span, only follow where the game's own wire pictures run
            if (!run && n > 30) return null;
            if (!run && ++misses > 30) return null;
        }
        return null;
    }
    private final List<String> grassArt = new ArrayList<>(), bushArt = new ArrayList<>(), plantArt = new ArrayList<>();

    /** Finds the game's plant sprites and loads their art. GL thread, once. */
    void loadFoliage() throws Exception {
        Set<String> want = new HashSet<>();
        for (String n : art.keySet()) {
            if (n.startsWith("e_newgrass_1_")) { grassArt.add(n); want.add(n); }
            else if (n.startsWith("f_bushes_1_")) { bushArt.add(n); want.add(n); }
            else if (n.startsWith("d_plants_1_")) { plantArt.add(n); want.add(n); }
        }
        Collections.sort(grassArt); Collections.sort(bushArt); Collections.sort(plantArt);
        ensureArt(want);
        System.out.printf("foliage art: %d grass, %d bushes, %d plants%n", grassArt.size(), bushArt.size(), plantArt.size());
    }

    TexInfo texOf(String name) {
        Integer id = nameId.get(name);
        return id == null || id >= tex.length ? null : tex[id];
    }

    /** Scatters the game's plants on open grass. The spread is Cairn's own, and always the same for a tile. */
    private void foliage(GeometryBuilder g, int x, int y, int[] t, float l, int px, int py, int thin) {
        if (t.length == 0 || room(x, y, 0) || blockAt(x, y) != 0) return;
        String ground = names.get(t[0]);
        if (!ground.startsWith("blends_natural_01_")) return;
        int gi;
        try { gi = Integer.parseInt(ground.substring(18)); } catch (NumberFormatException e) { return; }
        if (gi < 16) return;                       // sand and bare dirt
        for (int id : t) { String n = names.get(id); if (!n.startsWith("blends_") && !n.startsWith("floors_")) return; }   // something's already here
        int h = x * 73856093 ^ y * 19349663;
        h ^= h >>> 13; h *= 1274126177; h ^= h >>> 16;
        int roll = Math.floorMod(h, 1000), pick = Math.floorMod(h >>> 10, 100000);
        List<String> from = roll < 340 ? grassArt : roll < 352 ? bushArt : roll < 372 ? plantArt : null;
        if (from == null || from.isEmpty()) return;
        if (from == grassArt && (thin == 2 || thin == 1 && (roll & 1) == 0)) return;
        TexInfo tx = texOf(from.get(pick % from.size()));
        if (tx == null) return;
        // the game's grass art is grey and tinted when it's drawn: a little different on every tile
        if (from == grassArt) {
            float v = 0.85f + Math.floorMod(h >>> 5, 30) / 100f;
            foliageTint = new float[]{0.42f * v, 0.56f * v, 0.2f * v};
        } else foliageTint = null;
        billboard(g, tx, x, y, 0f, 0, l);
        foliageTint = null;
    }

    /** A roof tile's own picture, standing where the game draws it for the iso camera. */
    private void flatSprite(GeometryBuilder g, TexInfo t, int x, int y, float base, float l) {
        float half = t.wOrig() * (float) Math.sqrt(2) / (2f * t.tilePx());
        float topPy = Math.min(t.offY(), t.hOrig());
        float centrePy = t.hOrig() - t.tilePx() * 0.25f;
        float top = (centrePy - topPy) / t.pxPerHeight(H);
        float k = (float) (1 / Math.sqrt(2)), cx = x + 0.5f, cz = y + 0.5f;
        float u0 = t.s(0), u1 = t.s(t.wOrig()), v0 = t.t(centrePy), v1 = t.t(topPy);
        g.texture(t).color(1, 1, 1).light(l, l, l);
        float ax0 = cx - half * k, az0 = cz + half * k, ax1 = cx + half * k, az1 = cz - half * k;
        g.quadUV(ax0, base, az0, u0, v0, ax1, base, az1, u1, v0, ax1, base + top, az1, u1, v1, ax0, base + top, az0, u0, v1, k, 0, k);
        // the part of the sprite below the tile's middle lies flat, out to the tile's front corner
        float vb = t.t(t.hOrig()), lift = base + 0.004f;
        g.quadUV(ax0 + 0.5f, lift, az0 + 0.5f, u0, vb, ax1 + 0.5f, lift, az1 + 0.5f, u1, vb, ax1, lift, az1, u1, v0, ax0, lift, az0, u0, v0, 0, 1, 0);
    }

    /** Builds the world around a point, showing levels up to {@code top} and whole roofs only when nothing is hidden. */
    /** The highest floor any building reaches near here. The scans stop there: most of the map is one or two floors, a few towers are thirty. */
    int highestNear(int px, int py, int R) {
        int hi = 0;
        for (int cy = Math.floorDiv(py - R - 2, 256); cy <= Math.floorDiv(py + R + 2, 256); cy++) for (int cx = Math.floorDiv(px - R - 2, 256); cx <= Math.floorDiv(px + R + 2, 256); cx++) {
            Cell c = cells.get(key(cx, cy));
            if (c == null) continue;
            for (int z = LEVELS - 1; z > hi; z--) if (c.tiles[z] != null) { hi = z; break; }
        }
        return hi;
    }
    /** How high this build looks. Set at the start of each build, on the build thread. */
    private volatile int scanTop = LEVELS - 1;
    StaticBatch build(int px, int py, int R, float lit, int topAsked) {
        boolean hideUpper = topAsked < LEVELS - 1;
        scanTop = Math.min(LEVELS - 1, highestNear(px, py, R) + 1);
        final int top = Math.min(topAsked, scanTop);
        boolean vanilla = vanillaLook;
        List<int[]> newGlass = new ArrayList<>();
        GeometryBuilder g = new GeometryBuilder(H);
        if (Ground.on()) g.lift = Ground::at;
        List<BoundObject> bound = new ArrayList<>();
        List<float[]> lamps = new ArrayList<>();
        long objId = 1;
        int objs = 0;
        List<int[]> poleTops = new ArrayList<>();
        List<int[]> roofTiles = new ArrayList<>();
        Map<Long, float[]> wallEnds = new HashMap<>();
        long tm0 = System.nanoTime();
        Set<Long> whole = og || System.getProperty("cairn.noWholeRoofs") != null ? new HashSet<>() : wholeRoofs(g, px, py, R, lit, top);
        long tm1 = System.nanoTime();
        long treeTile = -1L;
        // full detail out to here; beyond it, rooms under a roof are left empty and the grass thins out
        int near = Math.min(R, Math.max(40, (int) cairn.host.CairnSettings.number("detailDistance", 64f, 24f, 200f)));
        // rooms' contents go in groups of their own, left out when nobody can see into them (RoomSight)
        Map<Long, Integer> groupOfTile = new HashMap<>();
        Map<Long, Integer> boundGroup = new HashMap<>();
        boolean grouping = !og && !vanilla && !hideUpper && RoomSight.enabled();
        RoomSight.Data rooms = grouping ? RoomSight.find(this, px, py, near, top, groupOfTile) : null;
        final int SHELL = WALL_N | WALL_W | DOOR_N | DOOR_W | WINDOW_N | WINDOW_W | FRAME_N | FRAME_W | WFRAME_N | WFRAME_W | ROOF | GABLE | FLATROOF;
        for (int z = 0; z <= top; z++) {
            float base = z * H;
            for (int y = py - R; y <= py + R; y++) for (int x = px - R; x <= px + R; x++) {
                if (cleared(x, y)) continue;
                int[] t = tilesAt(x, y, z);
                if (t == null) continue;
                boolean inRoom = room(x, y, z);
                float l = inRoom ? Math.max(lit, 0.34f) : lit;
                int dist = Math.max(Math.abs(x - px), Math.abs(y - py));
                // far off, a room under a roof only needs its floor and walls: its furniture and ceiling are never seen
                boolean farInside = dist > near && inRoom && !hideUpper;
                int boards = 0, over = 0, roofLayer = 0;
                int grp = grouping && inRoom && !farInside ? groupOfTile.getOrDefault(corner(x, y, z), 0) : 0;
                // a tile of water: the live water shows (waves, the sky in it, swimmers' rings), not art painted over it
                boolean tileWater = false;
                if (!og) for (int id : t) if ((flags[id] & WATER) != 0) { tileWater = true; break; }
                for (int id : t) {
                    int f = flags[id];
                    if (tileWater && (f & WATER) == 0 && (f & (SOLID | WALL_N | WALL_W | FENCE_N | FENCE_W | TREE | LAMP)) == 0) continue;
                    g.group((f & SHELL) == 0 ? grp : 0);
                    TexInfo tx = tex[id];
                    if ((f & ROOF) != 0 && (f & FLATROOF) == 0 && !og) { roofTiles.add(new int[]{x, y, z, id}); continue; }
                    if ((f & ROOF) != 0 && (f & FLATROOF) == 0) {
                        if (vanilla && tx != null) { if (roofLayer > 0) g.layer(Math.min(StaticBatch.MAX_LAYER, roofLayer)); flatSprite(g, tx, x, y, base, lit); g.layer(0); roofLayer++; }
                        continue;
                    }
                    if ((f & CEILING) != 0) {
                        if (farInside) continue;
                        g.layer(0).untextured().color(0.72f, 0.7f, 0.67f).light(Math.max(lit, 0.34f), Math.max(lit, 0.34f), Math.max(lit, 0.34f));
                        g.oneSided(true).horizontal(x, y, x + 1, y + 1, base - 0.006f, false);
                        g.oneSided(false);
                        continue;
                    }
                    var sm = models[id];
                    if ((f & (WINDOW_N | WINDOW_W)) != 0) {
                        int st = windowState(x, y, z, (f & WINDOW_N) != 0);
                        if (st > 0) {
                            String v = windowVariant(names.get(id), st);
                            TexInfo vt = v == null ? null : texOf(v);
                            if (vt != null) tx = vt;
                            sm = null;
                        }
                    }
                    if ((f & FLOOR) != 0 && (f & OVERLAY) == 0) {
                        g.layer(0);
                        boolean water = (f & WATER) != 0;
                        float[] tc = tintOf(id);
                        g.color(tc[0], tc[1], tc[2]).light(l, l, l);
                        if (tx != null) g.projectFloor(tx, x, y, base);
                        else { g.untextured().color(water ? 0.17f : 0.35f, water ? 0.32f : 0.42f, water ? 0.42f : 0.22f); }
                        if (water) g.material(GeometryBuilder.MAT_WATER);
                        g.oneSided(true).horizontal(x, y, x + 1, y + 1, base + (water ? 0.03f : 0.002f), true);
                        g.oneSided(false);
                        g.material(0);
                        if (z > 0) {
                            g.untextured().color(0.62f, 0.6f, 0.58f).light(l, l, l);
                            g.oneSided(true).horizontal(x, y, x + 1, y + 1, base - 0.004f, false);
                            g.oneSided(false);
                        }
                        continue;
                    }
                    if ((f & (WINDOW_N | WINDOW_W)) != 0) {
                        sm = null;      // the sprite's frame, with real glass drawn by the people pass
                        if (!vanilla && windowState(x, y, z, (f & WINDOW_N) != 0) == 0) newGlass.add(new int[]{x, y, z, (f & WINDOW_N) != 0 ? 1 : 0});
                    }
                    if (plants3d && z > 0 && poleKind(names.get(id)) != null) poleTops.add(new int[]{x, y, z, id});
                    if (z >= 2 && sm == null && plants3d && names.get(id).startsWith("appliances_com_01_")) continue;     // the game's wire pictures: whole wires are drawn instead
                    if ((f & TREE) != 0 && System.getProperty("cairn.noTrees") != null) continue;
                    if (isNature(names.get(id))) sm = null;      // plants are always the game's own crossed pictures
                    if (sm != null && (!vanilla || plants3d)) {
                        if (farInside && (f & (LAMP | TREE)) == 0) continue;
                        bound.add(new BoundObject(objId++ ^ ((long) x << 24) ^ ((long) y << 44), names.get(id), sm.model(), sm.yaw(),
                                x + 0.5f + sm.ox(), base + sm.lift() + Ground.at(x + 0.5f, y + 0.5f), y + 0.5f + sm.oz(), l, l, l, sm.scale()));
                        if (g.group() > 0) boundGroup.put(bound.get(bound.size() - 1).hostId(), g.group());
                        objs++;
                        if (!Living.poweredAt(x + 0.5f, y + 0.5f)) { }
                        else if ((f & LAMP) != 0) lamps.add(new float[]{x + 0.5f, base + 4f, y + 0.5f, 12f, 3.2f, 2.7f, 2f, 0});
                        else if (names.get(id).startsWith("lighting_indoor")) lamps.add(new float[]{x + 0.5f, base + 1.8f, y + 0.5f, 6f, 2.2f, 1.8f, 1.3f, 0});
                        continue;
                    }
                    if (!og && isSwitch(names.get(id))) { g.layer(0); drawSwitch(g, names.get(id), tx, x, y, z, base, Math.max(l, 0.3f), lamps); g.color(1, 1, 1); continue; }
                    if ((f & (DOOR_N | DOOR_W)) != 0) {
                        boolean n = (f & DOOR_N) != 0;
                        boolean solid = !og && !wholeDoors.contains(names.get(id)) && (f & (WALL_N | WALL_W)) == 0;
                        if (solid && swingingDoors.contains(doorKey(x, y, z, n))) continue;      // mid-swing: drawn moving, by the game loop
                        if (doorOpen(x, y, z, n)) {
                            String o = wholeDoors.contains(names.get(id)) ? null : openSprite(names.get(id));
                            TexInfo ot = o == null || brokenDoors.contains(doorKey(x, y, z, n)) ? null : texOf(o);
                            // an open door stands along the other edge of its own tile, hinged at the corner
                            if (ot != null && solid) { g.layer(0); doorSlab(g, ot, names.get(id), x, y, base, l, l, !n, 0.058f); g.color(1, 1, 1); }
                            else if (ot != null) { g.layer(0); billboard(g, ot, x, y, base, boards++, l); }
                            continue;
                        }
                        if (solid && tx != null) {
                            float dout = n ? (room(x, y - 1, z) ? Math.max(lit, 0.34f) : lit) : (room(x - 1, y, z) ? Math.max(lit, 0.34f) : lit);
                            g.layer(0); doorSlab(g, tx, names.get(id), x, y, base, l, dout, n, 0f); g.color(1, 1, 1);
                            continue;
                        }
                    }
                    if (tx == null) continue;
                    if ((f & OVERLAY) != 0) {
                        over++;
                        g.layer(Math.min(StaticBatch.MAX_LAYER, over));
                        g.color(1, 1, 1).light(l, l, l).projectFloor(tx, x, y, base);
                        g.horizontal(x, y, x + 1, y + 1, base + 0.003f + over * 0.001f, true);
                        g.layer(0);
                        continue;
                    }
                    if (!og && (f & POST) != 0 && (f & (WALL_N | WALL_W)) == 0) {
                        // the game's corner post is a picture of a pillar: here it's a real post at the tile's north-west corner, the same one walls get where they meet
                        float[] wc = artColor.getOrDefault(names.get(id), new float[]{0.7f, 0.66f, 0.58f});
                        if (!room(x, y, z)) { String twinName = outsideTwinName(names.get(id), x, y, z); String ref = twinName != null ? twinName : sheetNear(x, y, z); if (artColor.containsKey(ref)) wc = artColor.get(ref); }
                        wallEnd(wallEnds, x, y, z, 0, wc); wallEnd(wallEnds, x, y, z, 1, wc);
                        continue;
                    }
                    if (!og && (f & (ATTACH_E | ATTACH_S)) != 0 && (f & (WALL_N | WALL_W | DOOR_N | DOOR_W | WINDOW_N | WINDOW_W | ATTACH_N | ATTACH_W)) == 0) {
                        // curtains, pictures, shelves on the tile's east or south wall: flat against that wall, facing into the tile
                        g.layer(0).color(1, 1, 1);
                        if ((f & ATTACH_E) != 0) { g.project(tx, x, y, base); g.edgeW(y, y + 1, x + 1 - 0.0625f, base, base + H, EDGE_INSET + 0.012f - 0.0625f, l, l, l, l, l, l, GeometryBuilder.BACK); }
                        if ((f & ATTACH_S) != 0) { g.project(tx, x, y, base); g.edgeN(x, x + 1, y + 1 - 0.125f, base, base + H, EDGE_INSET + 0.012f - 0.125f, l, l, l, l, l, l, GeometryBuilder.BACK); }
                        continue;
                    }
                    int north = WALL_N | DOOR_N | WINDOW_N | FRAME_N | FENCE_N | ATTACH_N, west = WALL_W | DOOR_W | WINDOW_W | FRAME_W | FENCE_W | ATTACH_W;
                    if ((f & (north | west)) != 0) {
                        boolean thin = (f & (DOOR_N | DOOR_W | WINDOW_N | WINDOW_W | ATTACH_N | ATTACH_W)) != 0;
                        if ((f & GABLE) != 0 && (whole.contains(corner(x, y, z)) || (z > 0 && whole.contains(corner(x, y, z - 1))))) continue;     // the whole roof has its own gable walls
                        if ((f & GABLE) != 0) g.layer(1);
                        if ((f & (WALL_N | WALL_W)) != 0 && (f & GABLE) == 0) {
                            float[] wc = artColor.getOrDefault(names.get(id), new float[]{0.7f, 0.66f, 0.58f});
                            // a corner post standing outdoors wears the outside colour, never the wallpaper's
                            boolean outdoorEdge = ((f & WALL_N) != 0 && !room(x, y - 1, z)) || ((f & WALL_W) != 0 && !room(x - 1, y, z)) || !room(x, y, z);
                            if (outdoorEdge) { String twinName = outsideTwinName(names.get(id), x, y, z); if (twinName != null) wc = artColor.getOrDefault(twinName, wc); }
                            if ((f & WALL_N) != 0) { wallEnd(wallEnds, x, y, z, 0, wc); wallEnd(wallEnds, x + 1, y, z, 0, wc); }
                            if ((f & WALL_W) != 0) { wallEnd(wallEnds, x, y, z, 1, wc); wallEnd(wallEnds, x, y + 1, z, 1, wc); }
                        }
                        // door and frame jambs get their own posts, even with no wall attached to them
                        float[] jc = artColor.getOrDefault(names.get(id), new float[]{0.9f, 0.87f, 0.78f});
                        if ((f & (DOOR_N | FRAME_N)) != 0 && (f & WALL_N) == 0) {
                            wallEnd(wallEnds, x, y, z, 0, jc, true); wallEnd(wallEnds, x + 1, y, z, 0, jc, true);
                        }
                        if ((f & (DOOR_W | FRAME_W)) != 0 && (f & WALL_W) == 0) {
                            wallEnd(wallEnds, x, y, z, 1, jc, true); wallEnd(wallEnds, x, y + 1, z, 1, jc, true);
                        }
                        float inset = thin ? EDGE_INSET + 0.012f : EDGE_INSET;
                        if ((f & (FENCE_N | FENCE_W)) != 0 && (f & (WALL_N | WALL_W)) == 0) inset = 0f;
                        boolean room = room(x, y, z);
                        float out = (f & north) != 0 ? (room(x, y - 1, z) ? Math.max(lit, 0.34f) : lit) : (room(x - 1, y, z) ? Math.max(lit, 0.34f) : lit);
                        g.color(1, 1, 1);
                        if ((f & north) != 0) wallSide(g, id, tx, f, x, y, z, base, inset, l, out, true);
                        if ((f & west) != 0) wallSide(g, id, tx, f, x, y, z, base, inset, l, room(x - 1, y, z) ? Math.max(lit, 0.34f) : lit, false);
                        if ((f & GABLE) != 0) g.layer(0);
                        continue;
                    }
                    if (farInside) continue;      // indoor things drawn as pictures
                    if (!og && tx != null && names.get(id).startsWith("fixtures_stairs") && post3d(g, tx, names.get(id), x, y, base, l)) continue;
                    if (!og && stairParts.containsKey(names.get(id))) stairRails(g, x, y, base, stairParts.get(names.get(id)), names.get(id), l);
                    float[] tb = tintOf(id);
                    g.color(tb[0], tb[1], tb[2]);
                    boolean blows = z == 0 && !room(x, y, 0) && ((f & TREE) != 0 || isNature(names.get(id)));
                    if (blows) g.material(MAT_PLANT);
                    billboard(g, tx, x, y, base, boards++, l);
                    if (blows) g.material(0);
                    g.color(1, 1, 1);
                }
                // grass cards thin out past the near ring and stop at twice it; bushes and plants keep going
                if (z == 0 && (vanilla || plants3d)) { g.material(MAT_PLANT); foliage(g, x, y, t, l, px, py, dist <= near ? 0 : dist <= near * 2 ? 1 : 2); g.material(0); }
                if (z == 0 && !packFloors.isEmpty() && t.length > 0 && !room(x, y, 0)) {
                    Object[] fp = floorPicture(names.get(t[0]));
                    if (fp != null) {
                        int n = (Integer) fp[2];
                        float u0 = Math.floorMod(x, n) / (float) n, v0 = Math.floorMod(y, n) / (float) n, du = 1f / n;
                        g.layer(StaticBatch.MAX_LAYER).texture((TexInfo) fp[1]).color(1, 1, 1).light(l, l, l);
                        float yy = base + 0.006f;
                        g.quadUV(x, yy, y, u0, v0, x, yy, y + 1, u0, v0 + du, x + 1, yy, y + 1, u0 + du, v0 + du, x + 1, yy, y, u0 + du, v0, 0, 1, 0);
                        g.layer(0);
                    }
                }
                if (z == 0 && snowNow > 0.05f && snowTiles.length > 0 && !room(x, y, 0)) {
                    boolean ground = false, wet = false;
                    for (int id : t) { if ((flags[id] & FLOOR) != 0) ground = true; if ((flags[id] & WATER) != 0) wet = true; }
                    int h = Math.floorMod(x * 73856093 ^ y * 19349663, 1000);
                    if (ground && !wet && h < snowNow * 1150f) {
                        TexInfo st = snowTiles[Math.floorMod(x * 7 + y * 13, snowTiles.length)];
                        g.layer(StaticBatch.MAX_LAYER);
                        g.color(1, 1, 1).light(l, l, l).projectFloor(st, x, y, base);
                        g.horizontal(x, y, x + 1, y + 1, base + 0.009f + snowDepthNow * 0.2f, true);   // deep snow stands a little proud of the ground
                        g.layer(0);
                    }
                }
            }
        }
        g.group(0);
        synchronized (placed) {
            for (PlacedObject o : placed) {
                if (o.x < px - R || o.x > px + R || o.y < py - R || o.y > py + R || o.z > top) continue;
                if (vanilla) {
                    Integer pid = nameId.get(o.sprite);
                    TexInfo ptx = pid == null || pid >= tex.length ? null : tex[pid];
                    if (ptx != null) billboard(g, ptx, (int) o.x, (int) o.y, o.z * H, 0, Math.max(lit, 0.34f));
                    continue;
                }
                var sm = assets.spriteModel(o.sprite);
                if (sm == null) {
                    Integer pid = nameId.get(o.sprite);
                    TexInfo ptx = pid == null || pid >= tex.length ? null : tex[pid];
                    if (ptx != null) billboard(g, ptx, (int) Math.floor(o.x), (int) Math.floor(o.y), o.z * H, 0, lit);
                    continue;
                }
                float l = Math.max(lit, 0.34f);
                bound.add(new BoundObject(900000 + objId++, o.sprite, sm.model(), sm.yaw() + o.yaw, o.x + 0.5f + sm.ox(), o.z * H + sm.lift() + Ground.at(o.x + 0.5f, o.y + 0.5f), o.y + 0.5f + sm.oz(), l, l, l, sm.scale()));
                objs++;
            }
        }
        synchronized (placedBoxes) {
            for (PlacedBox bx : placedBoxes) {
                if (bx.x1 < px - R || bx.x0 > px + R || bx.y1 < py - R || bx.y0 > py + R) continue;
                float hx = (bx.x1 - bx.x0 + 1) / 2f, hz = (bx.y1 - bx.y0 + 1) / 2f;
                g.layer(0).untextured().color(bx.r, bx.g, bx.b).light(lit, lit, lit);
                g.box(bx.x0 + hx, 0f, bx.y0 + hz, hx, bx.h, hz, 0f, false);
                // a pale lip round the top so the edge reads from far off
                g.color(Math.min(1f, bx.r * 1.35f + 0.1f), Math.min(1f, bx.g * 1.35f + 0.1f), Math.min(1f, bx.b * 1.35f + 0.1f));
                g.box(bx.x0 + hx, bx.h, bx.y0 + hz, hx + 0.03f, 0.06f, hz + 0.03f, 0f, false);
            }
        }
        float il = Math.max(lit, 0.34f);
        synchronized (placedFloors) {
            for (PlacedFloor f : placedFloors) {
                if (Math.abs(f.x - px) > R || Math.abs(f.y - py) > R || f.z > top) continue;
                Integer id = nameId.get(f.tile);
                TexInfo tx = id == null || id >= tex.length ? null : tex[id];
                g.layer(0).light(il, il, il);
                if (tx != null) g.color(1, 1, 1).projectFloor(tx, f.x, f.y, f.z * H); else g.untextured().color(f.r, f.g, f.b);
                g.oneSided(true).horizontal(f.x, f.y, f.x + 1, f.y + 1, f.z * H + 0.006f, true);
                g.oneSided(false);
            }
        }
        Set<Long> builtFloors = new HashSet<>();
        synchronized (placedFloors) { for (PlacedFloor f : placedFloors) builtFloors.add(corner(f.x, f.y, f.z)); }
        synchronized (placedWalls) {
            for (PlacedWall w : placedWalls) {
                if (Math.abs(w.x - px) > R || Math.abs(w.y - py) > R || w.z > top) continue;
                Integer id = nameId.get(w.tile);
                TexInfo tx = id == null || id >= tex.length ? null : tex[id];
                float base = w.z * H;
                Integer doorId = !og && w.kind.equals("door") && !w.tile.isEmpty() ? nameId.get(w.tile) : null;
                if (doorId != null && doorId < flags.length && (flags[doorId] & (DOOR_N | DOOR_W)) != 0 && tx != null) {
                    // a real door: a slab that opens and shuts (E), swinging on its hinge
                    String dk = doorKey(w.x, w.y, w.z, w.north);
                    if (swingingDoors.contains(dk)) continue;
                    g.layer(0);
                    if (doorOpen(w.x, w.y, w.z, w.north)) {
                        String o = openSprite(w.tile);
                        TexInfo ot = o == null || brokenDoors.contains(dk) ? null : texOf(o);
                        if (ot != null) doorSlab(g, ot, w.tile, w.x, w.y, base, il, il, !w.north, 0.058f);
                    } else doorSlab(g, tx, w.tile, w.x, w.y, base, il, il, w.north, 0f);
                    g.color(1, 1, 1);
                    continue;
                }
                // a fence is waist high and painted; a wall the full storey
                boolean low = w.kind.equals("fence");
                float hi = base + (low ? H * 0.36f : H);
                float[] c = w.kind.startsWith("paint:") ? paintOf(w.kind) : null;
                g.layer(0).color(1, 1, 1);
                if (low || c != null || tx == null) {
                    g.untextured();
                    if (c != null) g.color(c[0], c[1], c[2]); else if (low) g.color(0.93f, 0.92f, 0.88f); else g.color(0.78f, 0.74f, 0.66f);
                } else {
                    float ins0 = EDGE_INSET;
                    boolean frontIn = builtFloors.contains(corner(w.x, w.y, w.z)), backIn = builtFloors.contains(w.north ? corner(w.x, w.y - 1, w.z) : corner(w.x - 1, w.y, w.z));
                    String inName = frontIn != backIn ? builtInside(w) : "";
                    Integer inId = inName.isEmpty() ? null : nameId.get(inName);
                    TexInfo inside = inId == null || inId >= tex.length ? null : tex[inId];
                    if (inside != null) {
                        // the game's picture outdoors, the room's wallpaper on the side with the floor
                        TexInfo front = frontIn ? inside : tx, back = frontIn ? tx : inside;
                        g.project(front, w.x, w.y, base);
                        if (w.north) g.edgeN(w.x, w.x + 1, w.y, base, hi, ins0, il, il, il, il, il, il, GeometryBuilder.FRONT);
                        else g.edgeW(w.y, w.y + 1, w.x, base, hi, ins0, il, il, il, il, il, il, GeometryBuilder.FRONT);
                        g.project(back, w.x, w.y, base);
                        if (w.north) g.edgeN(w.x, w.x + 1, w.y, base, hi, ins0, il, il, il, il, il, il, GeometryBuilder.BACK);
                        else g.edgeW(w.y, w.y + 1, w.x, base, hi, ins0, il, il, il, il, il, il, GeometryBuilder.BACK);
                        continue;
                    }
                    g.project(tx, w.x, w.y, base);
                }
                float ins = low ? 0.04f : EDGE_INSET;
                // painted walls: a little darker low down and at the top, so they read as solid
                float wl = c != null ? il * 0.86f : il;
                if (w.north) g.edgeN(w.x, w.x + 1, w.y, base, hi, ins, il, il, il, wl, wl, wl);
                else g.edgeW(w.y, w.y + 1, w.x, base, hi, ins, il, il, il, wl, wl, wl);
                if (c != null) {
                    g.color(c[0] * 0.55f, c[1] * 0.55f, c[2] * 0.55f);
                    float bandTop = base + H * 0.12f;
                    if (w.north) g.edgeN(w.x, w.x + 1, w.y, base, bandTop, ins + 0.012f, il, il, il, il, il, il);
                    else g.edgeW(w.y, w.y + 1, w.x, base, bandTop, ins + 0.012f, il, il, il, il, il, il);
                    g.color(0.96f, 0.95f, 0.92f);
                    if (w.north) g.edgeN(w.x, w.x + 1, w.y, hi - H * 0.06f, hi, ins + 0.012f, il, il, il, il, il, il);
                    else g.edgeW(w.y, w.y + 1, w.x, hi - H * 0.06f, hi, ins + 0.012f, il, il, il, il, il, il);
                }
            }
        }
        long tm2 = System.nanoTime();
        // a post wherever two walls meet, so no gap shows at the corner
        if (!og) for (var e : wallEnds.entrySet()) {
            float[] w = e.getValue();
            // normally only a corner where two walls meet; door jambs carry their own marker
            if (!(w[0] != 0f && w[1] != 0f) && w[8] == 0f) continue;
            // no post where a whole roof's own gable wall already closes this level: it would stick out of it as a bar
            int postX = (int) Math.floor(w[5] + 0.5f), postY = (int) Math.floor(w[6] + 0.5f), postZ = (int) w[7];
            boolean underRoof = false;
            for (int a = -1; a <= 0 && !underRoof; a++) for (int b = -1; b <= 0 && !underRoof; b++) if (whole.contains(corner(postX + a, postY + b, postZ)) || whole.contains(corner(postX + a, postY + b, postZ - 1))) underRoof = true;
            if (underRoof && !room(postX, postY, postZ) && !room(postX - 1, postY, postZ) && !room(postX, postY - 1, postZ) && !room(postX - 1, postY - 1, postZ)) continue;
            // a post on the outside of a building wears the outside: an inside wall meeting it must not show through as a stripe
            float pr = w[2], pg = w[3], pb = w[4];
            int[][] four = {{postX, postY}, {postX - 1, postY}, {postX, postY - 1}, {postX - 1, postY - 1}};
            int[] inRoom = null; boolean outdoors = false;
            for (int[] q : four) { if (room(q[0], q[1], postZ)) inRoom = q; else outdoors = true; }
            if (outdoors && inRoom != null) { float[] oc = artColor.get(sheetNear(inRoom[0], inRoom[1], postZ)); if (oc != null) { pr = oc[0]; pg = oc[1]; pb = oc[2]; } }
            g.layer(0).untextured().color(pr, pg, pb).light(lit, lit, lit);
            float postHalf = EDGE_INSET + 0.012f;
            g.box(w[5], w[7] * H, w[6], postHalf, H, postHalf, 0f, false);
            postCap(g, w[5], w[6], (w[7] + 1f) * H, postHalf, new float[]{pr, pg, pb}, lit);
        }
        List<int[]> ownTiles = new ArrayList<>();
        for (int[] t : roofTiles) if (!whole.contains(corner(t[0], t[1], t[2]))) ownTiles.add(t);
        long tm3 = System.nanoTime();
        tileRoofs(g, ownTiles, lit, top);
        farSlopes(g, ownTiles, lit, px, py, R, top);
        // shaped ground: the hills carry on past the detailed world as plain grass, so there's no flat plain at its edge
        if (Ground.on() && !og) {
            // coarser further out: 4-tile squares, then 16, then 64, out to about 2,400 tiles past the detailed world
            int[][] tiers = {{4, R + 160}, {16, R + 800}, {64, R + 2400}};
            int inner = R;
            g.layer(0).untextured().light(lit, lit, lit);
            for (int[] tier : tiers) {
                int step = tier[0], outer = tier[1];
                int x0 = Math.floorDiv(px - outer, step) * step, y0 = Math.floorDiv(py - outer, step) * step;
                for (int qy = y0; qy < py + outer; qy += step) for (int qx = x0; qx < px + outer; qx += step) {
                    if (qx >= px - inner - 1 && qx + step <= px + inner + 1 && qy >= py - inner - 1 && qy + step <= py + inner + 1) continue;     // nearer ground is here
                    // valleys lush, high ground drier and paler
                    float hh = Ground.at(qx + step * 0.5f, qy + step * 0.5f), t = Math.max(0f, Math.min(1f, hh / 40f));
                    float n = ((qx * 73856093) ^ (qy * 19349663)) * 1e-10f % 0.04f;
                    g.color(0.3f + 0.16f * t + n, 0.42f + 0.06f * t + n, 0.19f + 0.08f * t);
                    g.horizontal(qx, qy, qx + step, qy + step, -0.03f, true);
                }
                inner = outer;
            }
            g.color(1, 1, 1);
        }
        long tm4 = System.nanoTime();
        // ---- power lines, pole top to pole top: thin lines drawn with the people, since the shadow map breaks anything this thin into dashes
        List<float[]> wire = new ArrayList<>();
        for (int[] a : poleTops) {
            var k = poleKind(names.get(a[3]));
            int dx = k.alongX() ? 1 : 0, dy = k.alongX() ? 0 : 1;
            int[] nx = nextPole(a[0], a[1], a[2], dx, dy, k);
            if (nx == null) continue;
            float[] p = k.points();
            float b2 = a[2] * H;
            // on shaped ground each pole stands on its own hill: the wire runs from one's height to the other's
            float liftA = Ground.at(a[0] + 0.5f, a[1] + 0.5f), liftB = Ground.at(nx[0] + 0.5f, nx[1] + 0.5f);
            for (int i = 0; i + 2 < p.length; i += 3) {
                float ax = a[0] + 0.5f + p[i], ay = b2 + p[i + 1], az = a[1] + 0.5f + p[i + 2], bx = nx[0] + 0.5f + p[i], bz = nx[1] + 0.5f + p[i + 2];
                float span = (float) Math.hypot(bx - ax, bz - az), sag = 0.022f * span;
                int segs = Math.max(4, Math.min(14, Math.round(span * 1.2f)));
                float qx = ax, qy = ay + liftA, qz = az;
                for (int t2 = 1; t2 <= segs; t2++) {
                    float t3 = (float) t2 / segs;
                    float rx = ax + (bx - ax) * t3, rz = az + (bz - az) * t3, ry = ay + liftA + (liftB - liftA) * t3 - sag * 4f * t3 * (1f - t3);
                    wire.add(new float[]{qx, qy, qz, rx, ry, rz});
                    qx = rx; qy = ry; qz = rz;
                }
            }
        }
        float[] wv = new float[wire.size() * 12 * 7];
        int wo = 0;
        for (float[] w : wire) {
            float dx = w[3] - w[0], dz = w[5] - w[2], l = Math.max(1e-4f, (float) Math.hypot(dx, dz)), sx = -dz / l * 0.014f, sz = dx / l * 0.014f, r = 0.014f;
            float[][] pts = {
                {w[0], w[1] - r, w[2]}, {w[3], w[4] - r, w[5]}, {w[3], w[4] + r, w[5]}, {w[0], w[1] - r, w[2]}, {w[3], w[4] + r, w[5]}, {w[0], w[1] + r, w[2]},
                {w[0] - sx, w[1], w[2] - sz}, {w[3] - sx, w[4], w[5] - sz}, {w[3] + sx, w[4], w[5] + sz}, {w[0] - sx, w[1], w[2] - sz}, {w[3] + sx, w[4], w[5] + sz}, {w[0] + sx, w[1], w[2] + sz}};
            for (float[] q : pts) { wv[wo++] = q[0]; wv[wo++] = q[1]; wv[wo++] = q[2]; wv[wo++] = 0.035f; wv[wo++] = 0.035f; wv[wo++] = 0.04f; wv[wo++] = 1f; }
        }
        wireVerts = wv;
        // ---- the land: dug plots, what's growing, traps, the ashes of a fire
        if (TestArea.land != null) {
            for (Land.Plot p : TestArea.land.plots) {
                if (Math.abs(p.x - px) > R || Math.abs(p.z - py) > R) continue;
                float dark = p.water > 0.25f ? 0.72f : 1f;
                g.layer(0).untextured().color(0.24f * dark, 0.16f * dark, 0.09f * dark).light(lit, lit, lit);
                g.oneSided(true).horizontal(p.x + 0.04f, p.z + 0.04f, p.x + 0.96f, p.z + 0.96f, 0.014f, true);
                g.oneSided(false);
                for (int f2 = 0; f2 < 3; f2++) {
                    g.untextured().color(0.16f * dark, 0.1f * dark, 0.06f * dark);
                    float zz = p.z + 0.22f + f2 * 0.28f;
                    g.oneSided(true).horizontal(p.x + 0.07f, zz, p.x + 0.93f, zz + 0.07f, 0.018f, true);
                    g.oneSided(false);
                }
                String spr = TestArea.land.spriteOf(p);
                TexInfo t = spr == null ? null : texOf(spr);
                if (t != null) { g.layer(0); billboard(g, t, p.x, p.z, 0f, 0, Math.max(lit, 0.2f)); }
            }
            for (Land.Trap tr : TestArea.land.traps) {
                if (Math.abs(tr.x - px) > R || Math.abs(tr.z - py) > R) continue;
                TexInfo t = texOf(TestArea.land.spriteOf(tr));
                if (t != null) { g.layer(0); billboard(g, t, tr.x, tr.z, 0f, 0, Math.max(lit, 0.2f)); }
            }
            for (Land.Fire f : TestArea.land.fires) {
                if (Math.abs(f.x - px) > R || Math.abs(f.z - py) > R) continue;
                TexInfo pit = texOf("camping_01_6");
                if (pit != null) { g.layer(0); billboard(g, pit, (int) Math.floor(f.x), (int) Math.floor(f.z), f.level * H, 0, Math.max(lit, 0.45f)); }
            }
        }
        // ---- planks nailed across doors and windows
        for (var e : barricades.entrySet()) {
            String k = e.getKey();
            boolean north = k.endsWith("N");
            String[] c = (k.startsWith("w") ? k.substring(1, k.length() - 1) : k.substring(0, k.length() - 1)).split(",");
            int bx = Integer.parseInt(c[0]), by = Integer.parseInt(c[1]), bz = Integer.parseInt(c[2]);
            if (Math.abs(bx - px) > R || Math.abs(by - py) > R || bz > top) continue;
            float base = bz * H;
            for (int n = 0; n < e.getValue(); n++) {
                float lo = base + H * (0.30f + 0.13f * n), hi = lo + H * 0.085f, sh = il * (n % 2 == 0 ? 0.9f : 0.75f);
                g.layer(0).untextured().color(0.46f, 0.33f, 0.2f);
                for (float side : new float[]{0.09f, -0.09f}) {
                    if (north) g.edgeN(bx, bx + 1, by + side, lo, hi, 0.03f, sh, sh, sh, sh, sh, sh);
                    else g.edgeW(by, by + 1, bx + side, lo, hi, 0.03f, sh, sh, sh, sh, sh, sh);
                }
            }
        }
        glass = newGlass;
        modelObjects = objs;
        long tm5 = System.nanoTime();
        g.group(0);
        StaticBatch s = g.build(buildId++, bound, px, py, R);
        if (rooms != null) { s.boundGroup = boundGroup; s.roomData = rooms; }
        if (System.getProperty("cairn.far") != null) System.out.printf("BUILD parts ms: whole roofs %d, tiles %d, posts %d, tile roofs %d, rest %d, pack %d; %d verts%n", (tm1 - tm0) / 1000000, (tm2 - tm1) / 1000000, (tm3 - tm2) / 1000000, (tm4 - tm3) / 1000000, (tm5 - tm4) / 1000000, (System.nanoTime() - tm5) / 1000000, g.vertexCount());
        s.lamps = new float[lamps.size() * StaticBatch.LAMP_STRIDE];
        for (int i = 0; i < lamps.size(); i++) System.arraycopy(lamps.get(i), 0, s.lamps, i * 8, 8);
        s.lampCount = lamps.size();
        return s;
    }

    /** "paint:r,g,b" from a builder wall. */
    private static float[] paintOf(String kind) {
        try { String[] p = kind.substring(6).split(","); return new float[]{Float.parseFloat(p[0]), Float.parseFloat(p[1]), Float.parseFloat(p[2])}; }
        catch (RuntimeException e) { return new float[]{0.8f, 0.8f, 0.8f}; }
    }
    private boolean cleared(int x, int y) { return !clearedTiles.isEmpty() && clearedTiles.contains(key(x, y)); }

    private float[] foliageTint;

    /**
     * A door as a real slab: the game's picture on both faces, wooden edges, a handle through it.
     * It runs along the north edge (or the west), from the hinge at the tile's north-west corner; off moves it into the tile.
     */
    private void doorSlab(GeometryBuilder g, TexInfo t, String name, int x, int y, float base, float l, float out, boolean alongNorth, float off) {
        float tp = t.tilePx(), half = t.wOrig() * 0.5f, an = 1f / 16f, aw = 1f / 32f;
        float a = (t.offX() - half) * 2f / tp, b = (t.offX() + t.w() - half) * 2f / tp;
        float s0 = alongNorth ? a + an : aw - b, s1 = alongNorth ? b + an : aw - a;
        s0 = Math.max(0f, Math.min(1f, s0)); s1 = Math.max(0f, Math.min(1f, s1));
        if (s1 - s0 < 0.25f) { s0 = 0.06f; s1 = 0.94f; }
        float mid = (s0 + s1) * 0.5f, uu = alongNorth ? mid : aw, vv = alongNorth ? an : mid;
        float top = (t.hOrig() - (2f - uu - vv) * tp * 0.25f - t.offY()) / t.pxPerHeight(H);
        top = Math.max(0.55f * H, Math.min(H, top));
        float th = 0.04f, y1 = base + top;
        int both = GeometryBuilder.FRONT | GeometryBuilder.BACK;
        float[] c = artColor.getOrDefault(name, new float[]{0.5f, 0.38f, 0.27f});
        float kh = base + top * 0.46f, ks = Math.max(s0 + 0.1f, s1 - 0.11f);
        g.color(1, 1, 1);
        if (alongNorth) {
            float zc = y + off, x0 = x + s0, x1 = x + s1;
            g.project(t, x, y, base);
            g.edgeN(x0, x1, zc, base, y1, th, l, l, l, out, out, out, both);
            g.untextured().color(c[0] * 0.8f, c[1] * 0.8f, c[2] * 0.8f).light(l, l, l);
            g.quad(x0, base, zc - th, x0, base, zc + th, x0, y1, zc + th, x0, y1, zc - th, -1, 0, 0);
            g.quad(x1, base, zc - th, x1, base, zc + th, x1, y1, zc + th, x1, y1, zc - th, 1, 0, 0);
            g.horizontal(x0, zc - th, x1, zc + th, y1, true);
            g.color(0.74f, 0.63f, 0.34f);
            g.box(x + ks, kh, zc, 0.028f, 0.056f, th + 0.045f, 0f, true);
            g.color(0.3f, 0.28f, 0.25f);
            g.box(x + ks, kh - 0.05f, zc, 0.04f, 0.16f, th + 0.008f, 0f, true);
        } else {
            float xc = x + off, z0 = y + s0, z1 = y + s1;
            g.project(t, x, y, base);
            g.edgeW(z0, z1, xc, base, y1, th, l, l, l, out, out, out, both);
            g.untextured().color(c[0] * 0.8f, c[1] * 0.8f, c[2] * 0.8f).light(l, l, l);
            g.quad(xc - th, base, z0, xc + th, base, z0, xc + th, y1, z0, xc - th, y1, z0, 0, 0, -1);
            g.quad(xc - th, base, z1, xc + th, base, z1, xc + th, y1, z1, xc - th, y1, z1, 0, 0, 1);
            g.horizontal(xc - th, z0, xc + th, z1, y1, true);
            g.color(0.74f, 0.63f, 0.34f);
            g.box(xc, kh, y + ks, th + 0.045f, 0.056f, 0.028f, 0f, true);
            g.color(0.3f, 0.28f, 0.25f);
            g.box(xc, kh - 0.05f, y + ks, th + 0.008f, 0.16f, 0.04f, 0f, true);
        }
    }

    // ---------------------------------------------------------------- wall switches and the room lights they work
    /** Rooms whose light has been switched off, by RoomSpot key. Saved with the game. */
    final Set<Long> darkRooms = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** Doors that are swinging right now: left out of the built world and drawn moving instead. */
    final Set<String> swingingDoors = java.util.concurrent.ConcurrentHashMap.newKeySet();
    record RoomSpot(long key, float cx, float cz, float reach) {}
    private final Map<Long, RoomSpot> roomOf = new java.util.concurrent.ConcurrentHashMap<>();
    static long tileKey(int x, int y, int z) { return ((long) z << 56) | ((long) (x & 0xFFFFFFF) << 28) | (y & 0xFFFFFFF); }
    /** The game's wall light switches: lighting_indoor_01_0 to 7. Returns the wall it's on: 0 north, 1 west, 2 east, 3 south; -1 if it isn't one. */
    static int switchSide(String n) {
        if (n == null || !n.startsWith("lighting_indoor_01_")) return -1;
        return switch (n.substring(19)) { case "0", "4" -> 0; case "1", "5" -> 1; case "2", "7" -> 2; case "3", "6" -> 3; default -> -1; };
    }
    static boolean isSwitch(String n) { return switchSide(n) >= 0; }
    /** The whole room a tile is in: its middle and how far a ceiling light has to reach. */
    RoomSpot roomSpot(int x, int y, int z) {
        long k = tileKey(x, y, z);
        RoomSpot r = roomOf.get(k);
        if (r != null) return r;
        String name = roomNameAt(x, y, z);
        List<int[]> seen = new ArrayList<>();
        Set<Long> in = new HashSet<>();
        if (room(x, y, z) && !name.equals("all")) {
            seen.add(new int[]{x, y}); in.add(k);
            for (int i = 0; i < seen.size() && seen.size() < 500; i++) {
                int[] p = seen.get(i);
                for (int d = 0; d < 4; d++) {
                    int nx = p[0] + (d == 0 ? 1 : d == 1 ? -1 : 0), ny = p[1] + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (in.contains(tileKey(nx, ny, z)) || !room(nx, ny, z) || !name.equals(roomNameAt(nx, ny, z))) continue;
                    in.add(tileKey(nx, ny, z)); seen.add(new int[]{nx, ny});
                }
            }
        }
        if (seen.isEmpty()) { r = new RoomSpot(k, x + 0.5f, y + 0.5f, 5f); roomOf.put(k, r); return r; }
        int x0 = x, x1 = x, y0 = y, y1 = y; long low = Long.MAX_VALUE;
        for (int[] p : seen) { x0 = Math.min(x0, p[0]); x1 = Math.max(x1, p[0]); y0 = Math.min(y0, p[1]); y1 = Math.max(y1, p[1]); low = Math.min(low, tileKey(p[0], p[1], z)); }
        r = new RoomSpot(low, (x0 + x1 + 1) * 0.5f, (y0 + y1 + 1) * 0.5f, Math.max(4.5f, Math.min(10f, Math.max(x1 - x0, y1 - y0) * 0.75f + 3f)));
        for (int[] p : seen) roomOf.put(tileKey(p[0], p[1], z), r);
        return r;
    }
    boolean roomLightOn(int x, int y, int z) { return !darkRooms.contains(roomSpot(x, y, z).key()); }
    /** Flick the switch on this tile. Returns whether the light is now on. */
    boolean toggleRoomLight(int x, int y, int z) {
        long k = roomSpot(x, y, z).key();
        if (darkRooms.remove(k)) return true;
        darkRooms.add(k);
        return false;
    }
    /** Where on the wall a switch sits, as {x, z}. */
    static float[] switchPlace(int x, int y, int side) {
        return side == 0 ? new float[]{x + 0.5f, y} : side == 1 ? new float[]{x, y + 0.5f} : side == 2 ? new float[]{x + 1f, y + 0.5f} : new float[]{x + 0.5f, y + 1f};
    }
    /** The nearest wall switch within reach, as {x, y, wall}. */
    int[] nearestSwitch(float px, float py, int z, float reach) {
        int cx = (int) Math.floor(px), cy = (int) Math.floor(py);
        float best = reach * reach;
        int[] out = null;
        for (int y = cy - 2; y <= cy + 2; y++) for (int x = cx - 2; x <= cx + 2; x++) {
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                int side = id >= 0 && id < names.size() ? switchSide(names.get(id)) : -1;
                if (side < 0) continue;
                float[] w = switchPlace(x, y, side);
                float d = (w[0] - px) * (w[0] - px) + (w[1] - py) * (w[1] - py);
                if (d < best) { best = d; out = new int[]{x, y, side}; }
            }
        }
        return out;
    }
    /** A switch as a plate on the wall with a rocker that sits up when the light is on; and the room's ceiling light when it is. */
    private void drawSwitch(GeometryBuilder g, String name, TexInfo t, int x, int y, int z, float base, float l, List<float[]> lamps) {
        int side = switchSide(name);
        float along = 0.5f, hgt = 0.45f * H;
        float d = EDGE_INSET + 0.01f, cx, cz, px = 0.05f, pz = 0.05f, nx = 0, nz = 0;
        if (side == 0) { cx = x + along; cz = y + d; pz = 0.01f; nz = 1; }
        else if (side == 1) { cx = x + d; cz = y + along; px = 0.01f; nx = 1; }
        else if (side == 2) { cx = x + 1 - d; cz = y + along; px = 0.01f; nx = -1; }
        else { cx = x + along; cz = y + 1 - d; pz = 0.01f; nz = -1; }
        boolean on = roomLightOn(x, y, z);
        g.untextured().color(0.9f, 0.88f, 0.82f).light(l, l, l);
        g.box(cx, base + hgt - 0.08f, cz, px, 0.16f, pz, 0f, true);
        g.color(0.98f, 0.97f, 0.93f);
        g.box(cx + nx * 0.014f, base + hgt + (on ? 0.0f : -0.05f), cz + nz * 0.014f, nx != 0 ? 0.012f : 0.018f, 0.05f, nz != 0 ? 0.012f : 0.018f, 0f, true);
        if (on && powerOn && Living.poweredAt(x + 0.5f, y + 0.5f)) {
            RoomSpot r = roomSpot(x, y, z);
            for (float[] q : lamps) if (q[0] == r.cx() && q[2] == r.cz() && q[1] == base + H * 0.9f) return;
            lamps.add(new float[]{r.cx(), base + H * 0.9f, r.cz(), r.reach(), 2.0f, 1.8f, 1.45f, 0});
        }
    }

    private void billboard(GeometryBuilder g, TexInfo t, int x, int y, float base, int nth, float l) {
        int was = g.currentLayer();
        if (nth > 0) g.layer(Math.min(StaticBatch.MAX_LAYER, was + nth));
        float cx = x + 0.5f, cz = y + 0.5f;
        float half = t.wOrig() * (float) Math.sqrt(2) / (2f * t.tilePx());
        float topPy = Math.min(t.offY(), t.hOrig());
        float centrePy = t.hOrig() - t.tilePx() * 0.25f;
        float top = (centrePy - topPy) / t.pxPerHeight(H);
        float k = (float) (1 / Math.sqrt(2));
        float u0 = t.s(0), u1 = t.s(t.wOrig()), v0 = t.t(centrePy), v1 = t.t(topPy);
        float[] ft = foliageTint;
        g.texture(t).color(ft == null ? 1f : ft[0], ft == null ? 1f : ft[1], ft == null ? 1f : ft[2]).light(l, l, l);
        float ax0 = cx - half * k, az0 = cz + half * k, ax1 = cx + half * k, az1 = cz - half * k;
        g.quadUV(ax0, base, az0, u0, v0, ax1, base, az1, u1, v0, ax1, base + top, az1, u1, v1, ax0, base + top, az0, u0, v1, k, 0, k);
        float bx0 = cx - half * k, bz0 = cz - half * k, bx1 = cx + half * k, bz1 = cz + half * k;
        g.quadUV(bx0, base, bz0, u0, v0, bx1, base, bz1, u1, v0, bx1, base + top, bz1, u1, v1, bx0, base + top, bz0, u0, v1, k, 0, -k);
        g.layer(was);
    }

    int roofsDrawn;
    record RoofMask(int w, int h, boolean[] on) {}
    final Map<String, RoofMask> roofMask = new java.util.concurrent.ConcurrentHashMap<>();
    /** How a roof picture lies: rising toward dir, from base (in floors) at its low edge; how well that fits its outline. */
    record RoofFit(char dir, float base, float rise, float score, float inside) {}
    private final Map<String, RoofFit> roofFits = new HashMap<>();
    /** Works out from a roof picture's outline which slope it is drawn as: a third of a floor per tile. */
    RoofFit roofFit(String sprite) {
        RoofFit got = roofFits.get(sprite);
        if (got != null) return got;
        RoofMask m = roofMask.get(sprite);
        Integer id = nameId.get(sprite);
        cairn.frame.TexInfo t = id == null || id >= tex.length ? null : tex[id];
        if (m == null || t == null) return null;
        RoofFit best = null;
        int count = 0;
        for (boolean b : m.on()) if (b) count++;
        if (count < 8) return null;
        float sx = m.w() / Math.max(1f, t.w()), sy = m.h() / Math.max(1f, t.h());
        for (char d : new char[]{'N', 'W', 'S', 'E', 'F'}) for (float rise : new float[]{1f / 3f, 1f / 6f, 1f / 4f, 1f / 2f}) {
            for (int bi = 0; bi <= 12; bi++) {
                float bs = bi / 12f;
                float[][] q = new float[4][];
                float[][] corners = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
                for (int k = 0; k < 4; k++) {
                    float u = corners[k][0], v = corners[k][1];
                    float up = switch (d) { case 'N' -> 1 - v; case 'S' -> v; case 'E' -> u; case 'W' -> 1 - u; default -> 0f; };
                    q[k] = new float[]{t.px(u, v), t.py(u, v, (bs + up * rise) * H, H)};
                }
                int inter = 0, union = 0;
                for (int fy = (int) Math.floor(Math.min(t.offY(), q[0][1])); fy < t.hOrig(); fy += 2) for (int fx = 0; fx < t.wOrig(); fx += 2) {
                    int mx = (int) ((fx - t.offX()) * sx), my = (int) ((fy - t.offY()) * sy);
                    boolean o = mx >= 0 && my >= 0 && mx < m.w() && my < m.h() && m.on()[my * m.w() + mx];
                    boolean in = insideQuad(q, fx + 0.5f, fy + 0.5f);
                    if (in && o) inter++;
                    if (in || o) union++;
                }
                float sc = union == 0 ? 0 : inter / (float) union, ins = inter / Math.max(1f, count / 4f);
                if (best == null || sc > best.score()) best = new RoofFit(d, bs, rise, sc, ins);
            }
        }
        roofFits.put(sprite, best);
        return best;
    }
    private static boolean insideQuad(float[][] q, float x, float y) {
        boolean pos = false, neg = false;
        for (int i = 0; i < 4; i++) {
            float[] a = q[i], b = q[(i + 1) % 4];
            float c = (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]);
            if (c > 0) pos = true; else if (c < 0) neg = true;
            if (pos && neg) return false;
        }
        return true;
    }
    /** For study: the roof tiles over a building, floor by floor. */
    String roofGrid(int x0, int y0, int x1, int y1) {
        StringBuilder b = new StringBuilder();
        Map<String, int[]> seen = new java.util.TreeMap<>();
        for (int z = 1; z <= 4; z++) {
            boolean any = false;
            StringBuilder p = new StringBuilder();
            for (int y = y0 - 2; y <= y1 + 2; y++) {
                p.append(String.format("%5d ", y));
                for (int x = x0 - 2; x <= x1 + 2; x++) {
                    int[] t = tilesAt(x, y, z);
                    String c = " .. ";
                    if (t != null) for (int id : t) if ((flags[id] & CEILING) != 0) c = " __ ";
                    if (t != null) for (int id : t) {
                        String nm = names.get(id);
                        if ((flags[id] & ROOF) != 0) {
                            RoofFit f = roofFit(nm);
                            c = f == null ? " ?? " : (f.score() < 0.7f ? " " + Character.toLowerCase(f.dir()) + (int) Math.round(f.base() * 6) + " " : " " + f.dir() + (int) Math.round(f.base() * 6) + " ");
                            seen.computeIfAbsent(nm, k -> new int[1])[0]++;
                            if (x >= x0 && y >= y0 && x < x0 + 5 && y < y0 + 5) b.append(String.format("AT %d,%d z%d %s %s%n", x, y, z, nm, f == null ? "none" : f.dir() + " base " + f.base() + " rise " + f.rise() + " score " + f.score()));
                            any = true;
                        } else if ((flags[id] & GABLE) != 0) { c = " G" + ((flags[id] & WALL_N) != 0 ? "n " : (flags[id] & WALL_W) != 0 ? "w " : "? "); any = true; }
                    }
                    p.append(c);
                }
                p.append("\n");
            }
            if (any) b.append("level ").append(z).append("\n").append(p);
        }
        int mx = (x0 + x1) / 2, my = (y0 + y1) / 2;
        for (int z = 0; z <= 3; z++) for (int[] off : new int[][]{{0, 0}, {-2, 0}, {0, 2}}) {
            int[] tt = tilesAt(mx + off[0], my + off[1], z);
            b.append("TILE ").append(mx + off[0]).append(',').append(my + off[1]).append(" z").append(z).append(": ");
            if (tt != null) for (int id : tt) b.append(names.get(id)).append(' ');
            b.append("\n");
        }
        for (var e : seen.entrySet()) { RoofFit f = roofFit(e.getKey()); b.append(String.format("  %s x%d %s%n", e.getKey(), e.getValue()[0], f == null ? "none" : String.format("%c base %.2f rise %.2f score %.2f", f.dir(), f.base(), f.rise(), f.score()))); }
        return b.toString();
    }
    final Map<String, float[]> artColor = new java.util.concurrent.ConcurrentHashMap<>();

    private boolean flatRoofOver(int x, int y, int z) {
        int[] t = tilesAt(x, y, z + 1);
        if (t != null) for (int id : t) if ((flags[id] & FLATROOF) != 0) return true;
        return false;
    }

    /** The most used tile of a kind over a building, as its average colour from the game's own art. */
    private float[] commonColor(List<Integer> members, int W, int ox, int oy, int z, int flag, float bright, float[] fallback) {
        Map<String, Integer> count = new HashMap<>();
        for (int c : members) {
            int[] t = tilesAt(ox + c % W, oy + c / W, z);
            if (t != null) for (int id : t) if ((flags[id] & flag) != 0) count.merge(names.get(id), 1, Integer::sum);
        }
        String best = null;
        int most = 0;
        for (var e : count.entrySet()) if (artColor.containsKey(e.getKey()) && e.getValue() > most) { most = e.getValue(); best = e.getKey(); }
        if (best == null) return fallback;
        float[] c = artColor.get(best);
        return new float[]{Math.min(1f, c[0] * bright), Math.min(1f, c[1] * bright), Math.min(1f, c[2] * bright)};
    }

    private static void wallEnd(Map<Long, float[]> ends, int x, int y, int z, int side, float[] c) {
        wallEnd(ends, x, y, z, side, c, false);
    }
    /** w[8] marks a door/frame jamb: it gets a post even without a second wall meeting it. */
    private static void wallEnd(Map<Long, float[]> ends, int x, int y, int z, int side, float[] c, boolean jamb) {
        float[] w = ends.computeIfAbsent(corner(x, y, z), k -> new float[]{0, 0, c[0], c[1], c[2], x, y, z, 0});
        w[side] = 1f;
        if (jamb) w[8] = 1f;
    }
    /** Pointed cream cap on a post. Static geometry, drawn with the same light as the post. */
    private static void postCap(GeometryBuilder g, float cx, float cz, float top, float half, float[] c, float l) {
        float apex = top + 0.19f;
        g.layer(0).untextured().color(c[0] * 0.92f, c[1] * 0.92f, c[2] * 0.92f).light(l, l, l);
        g.quad(cx - half, top, cz - half, cx + half, top, cz - half, cx, apex, cz, cx, apex, cz, 0f, 0f, -1f);
        g.quad(cx + half, top, cz - half, cx + half, top, cz + half, cx, apex, cz, cx, apex, cz, 1f, 0f, 0f);
        g.color(c[0] * 0.78f, c[1] * 0.78f, c[2] * 0.78f);
        g.quad(cx + half, top, cz + half, cx - half, top, cz + half, cx, apex, cz, cx, apex, cz, 0f, 0f, 1f);
        g.quad(cx - half, top, cz + half, cx - half, top, cz - half, cx, apex, cz, cx, apex, cz, -1f, 0f, 0f);
        g.color(1f, 1f, 1f);
    }
    static long cornerKey(int x, int y, int z) { return corner(x, y, z); }
    /** True if the north (or west) edge of tile (x, y) is closed by plain wall: no door, window, frame or gap in it. */
    boolean solidEdge(int x, int y, int z, boolean north) {
        int[] t = tilesAt(x, y, z);
        if (t == null) return false;
        int wall = north ? WALL_N : WALL_W, hole = north ? (DOOR_N | WINDOW_N | FRAME_N | WFRAME_N) : (DOOR_W | WINDOW_W | FRAME_W | WFRAME_W);
        boolean solid = false;
        for (int id : t) {
            int f = flags[id];
            if ((f & hole) != 0) return false;
            if ((f & wall) != 0 && (f & GABLE) == 0) solid = true;
        }
        return solid;
    }
    private static long corner(int x, int y, int z) { return ((long) (x & 0xFFFFF) << 28) | ((long) (y & 0xFFFFF) << 8) | (z & 0xFF); }
    static final float ROOF_GOOD = 0.7f;

    /**
     * Roofs built from the game's own roof tiles: each picture says which slope it is, so the tiles
     * together give the roof's real shape, ridges, hips and valleys. Each is drawn on that slope so
     * that it lands on the screen where the game draws it, with solid roof beneath so nothing
     * between the pictures can show through.
     */
    private void tileRoofs(GeometryBuilder g, List<int[]> tiles, float lit, int top) {
        Map<Long, Float> height = new HashMap<>();
        // what the well-fitting pictures say the roof's height is at each tile corner
        for (int[] t : tiles) {
            RoofFit f = roofFit(names.get(t[3]));
            if (f == null || f.score() < ROOF_GOOD || f.dir() == 'F') continue;
            for (int c = 0; c < 4; c++) {
                int cx = c == 1 || c == 2 ? 1 : 0, cy = c >= 2 ? 1 : 0;
                float h = t[2] * H + planeAt(f, cx, cy) * H + rowShift(t[0], t[1], t[2], f) * H;
                long ck = corner(t[0] + cx, t[1] + cy, t[2]);
                Float was = height.get(ck);
                // where tiles disagree a little, take the lower: a corner must never flick up
                if (was == null || h < was) height.put(ck, h);
            }
        }
        roofHoles(g, tiles, height, lit);
        Map<Long, Integer> perTile = new HashMap<>();
        // the roof's parts, each with one trim colour
        Set<Long> slopes = new HashSet<>();
        Map<Long, Map<String, Integer>> trimNear = new HashMap<>();
        for (int[] t : tiles) if (!names.get(t[3]).startsWith("roofs_accents")) slopes.add(corner(t[0], t[1], t[2]));
        Map<Long, float[]> trimOfTile = new HashMap<>();
        for (int[] t : tiles) {
            long key = corner(t[0], t[1], t[2]);
            if (!slopes.contains(key) || trimOfTile.containsKey(key)) continue;
            List<long[]> part = new ArrayList<>();
            java.util.ArrayDeque<int[]> open = new java.util.ArrayDeque<>();
            Set<Long> seenPart = new HashSet<>();
            open.add(new int[]{t[0], t[1], t[2]}); seenPart.add(key);
            Map<String, Integer> accents = new HashMap<>();
            while (!open.isEmpty()) {
                int[] q = open.poll();
                for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
                    int[] here = tilesAt(q[0] + a, q[1] + b, q[2]);
                    if (here != null) for (int id : here) if (names.get(id).startsWith("roofs_accents")) accents.merge(names.get(id), 1, Integer::sum);
                }
                int[][] nb = {{q[0] + 1, q[1], q[2]}, {q[0] - 1, q[1], q[2]}, {q[0], q[1] + 1, q[2]}, {q[0], q[1] - 1, q[2]}};
                for (int[] w : nb) { long nk = corner(w[0], w[1], w[2]); if (slopes.contains(nk) && seenPart.add(nk)) open.add(w); }
            }
            float[] col = trimFrom(accents);
            for (long k : seenPart) trimOfTile.put(k, col);
        }
        for (int[] t : tiles) {
            String name = names.get(t[3]);
            if (name.startsWith("roofs_accents")) continue;     // real fascia boards take the place of the game's trim pictures
            RoofFit f = roofFit(name);
            cairn.frame.TexInfo tx = tex[t[3]];
            if (tx == null) continue;
            int x = t[0], y = t[1], z = t[2];
            long tk = corner(x, y, z);
            int nth = perTile.merge(tk, 1, Integer::sum) - 1;
            boolean good = f != null && f.score() >= ROOF_GOOD && f.dir() != 'F';
            boolean ownP = f != null && !good && f.dir() != 'F' && f.score() >= 0.5f && f.inside() >= 0.85f;
            float[] known = {height.getOrDefault(corner(x, y, z), Float.NaN), height.getOrDefault(corner(x + 1, y, z), Float.NaN), height.getOrDefault(corner(x + 1, y + 1, z), Float.NaN), height.getOrDefault(corner(x, y + 1, z), Float.NaN)};
            int have = 0; for (float k : known) if (!Float.isNaN(k)) have++;
            boolean ownPlane = !good && f != null && f.dir() != 'F' && f.score() >= 0.5f && f.inside() >= 0.85f;
            // awnings and anything else not on the slope: on the upright side of the tile where its picture lies, else where the game stands it
            boolean awning = name.startsWith("roofs_30_04") || name.startsWith("roofs_shallow");
            if (!good && !ownPlane && have == 0 && !awning) continue;
            if (!good && have < 3 && !ownPlane && awning) {
                g.layer(Math.min(StaticBatch.MAX_LAYER, 1 + nth)).color(1, 1, 1).light(lit, lit, lit);
                float base = z * H + 0.01f, inset = 0f;
                int side = trimSide(name, tx);
                if (side == 0) { g.project(tx, x, y, base); g.edgeN(x, x + 1, y, base, base + H, inset, lit, lit, lit, lit, lit, lit); }
                else if (side == 1) { g.project(tx, x, y, base); g.edgeN(x, x + 1, y + 1, base, base + H, inset, lit, lit, lit, lit, lit, lit); }
                else if (side == 2) { g.project(tx, x, y, base); g.edgeW(y, y + 1, x, base, base + H, inset, lit, lit, lit, lit, lit, lit); }
                else if (side == 3) { g.project(tx, x, y, base); g.edgeW(y, y + 1, x + 1, base, base + H, inset, lit, lit, lit, lit, lit, lit); }
                else flatSprite(g, tx, x, y, base, lit);
                g.layer(0);
                continue;
            }
            float h00, h10, h11, h01;
            float shift = good ? rowShift(x, y, z, f) * H : 0f;
            if (good || (ownP && have < 3) || have == 0) { h00 = z * H + planeAt(f, 0, 0) * H + shift; h10 = z * H + planeAt(f, 1, 0) * H + shift; h11 = z * H + planeAt(f, 1, 1) * H + shift; h01 = z * H + planeAt(f, 0, 1) * H + shift; }
            else {
                float fill = Float.POSITIVE_INFINITY; for (float k : known) if (!Float.isNaN(k)) fill = Math.min(fill, k);
                h00 = Float.isNaN(known[0]) ? fill : known[0]; h10 = Float.isNaN(known[1]) ? fill : known[1]; h11 = Float.isNaN(known[2]) ? fill : known[2]; h01 = Float.isNaN(known[3]) ? fill : known[3];
            }
            // the crease runs along the diagonal whose ends are level
            float hc = Math.abs(h00 - h11) <= Math.abs(h10 - h01) ? (h00 + h11) / 2f : (h10 + h01) / 2f;
            float me = (h00 + h01) / 2f, ms = (h01 + h11) / 2f, mw = (h10 + h11) / 2f, mn = (h00 + h10) / 2f;
            // a ridge tile: all four corners level, with the peak running through its middle
            if (!good && Math.abs(h00 - h11) < 1e-3f && Math.abs(h10 - h01) < 1e-3f && Math.abs(h00 - h10) < 1e-3f) {
                float peak = H / 12f;
                boolean alongX = slopeDir(x, y - 1, z) == 'S' && slopeDir(x, y + 1, z) == 'N';
                boolean alongY = slopeDir(x - 1, y, z) == 'E' && slopeDir(x + 1, y, z) == 'W';
                if (alongX) { hc += peak; me += peak; mw += peak; }
                else if (alongY) { hc += peak; mn += peak; ms += peak; }
            }
            if (nth == 0) {
                roofTop.merge(corner(x, y, 0), (h00 + h10 + h11 + h01) / 4f, Math::max);
                float[] trim = trimOfTile.getOrDefault(tk, new float[]{0.84f, 0.83f, 0.8f});
                if (!slopes.contains(corner(x, y - 1, z))) roofEdge(g, x, h00, y, x + 1, h10, y, x, y, z, true, 0f, -1f, trim, lit);
                if (!slopes.contains(corner(x, y + 1, z))) roofEdge(g, x, h01, y + 1, x + 1, h11, y + 1, x, y + 1, z, true, 0f, 1f, trim, lit);
                if (!slopes.contains(corner(x - 1, y, z))) roofEdge(g, x, h00, y, x, h01, y + 1, x, y, z, false, -1f, 0f, trim, lit);
                if (!slopes.contains(corner(x + 1, y, z))) roofEdge(g, x + 1, h10, y, x + 1, h11, y + 1, x + 1, y, z, false, 1f, 0f, trim, lit);
            }
            float[][] c = {{x, h00, y, 0, 0}, {x + 0.5f, mn, y, 0.5f, 0}, {x + 1, h10, y, 1, 0}, {x + 1, mw, y + 0.5f, 1, 0.5f}, {x + 1, h11, y + 1, 1, 1}, {x + 0.5f, ms, y + 1, 0.5f, 1}, {x, h01, y + 1, 0, 1}, {x, me, y + 0.5f, 0, 0.5f}};
            float[] mid = {x + 0.5f, hc, y + 0.5f, 0.5f, 0.5f};
            float lift = nth * 0.004f;
            float[] tint = artColor.getOrDefault(name, new float[]{0.3f, 0.3f, 0.3f});
            RoofMask m = roofMask.get(name);
            for (int k = 0; k < 8; k++) {
                float[] a = c[k], b = c[(k + 1) % 8];
                float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2], vx = mid[0] - a[0], vy = mid[1] - a[1], vz = mid[2] - a[2];
                float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx, nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (nl < 1e-5f) continue;
                nx /= nl; ny /= nl; nz /= nl;
                if (ny < 0f) { nx = -nx; ny = -ny; nz = -nz; }
                // solid roof under the picture, only where the picture has something
                float cu = (a[3] + b[3] + mid[3]) / 3f, cv = (a[4] + b[4] + mid[4]) / 3f, chr = (a[1] + b[1] + mid[1]) / 3f - z * H;
                if (nth == 0 && (have == 4 || maskAt(m, tx, cu, cv, chr))) {
                    g.layer(0).untextured().color(tint[0] * 0.8f, tint[1] * 0.8f, tint[2] * 0.8f).light(lit, lit, lit);
                    g.quad(a[0], a[1] - 0.05f, a[2], b[0], b[1] - 0.05f, b[2], mid[0], mid[1] - 0.05f, mid[2], mid[0], mid[1] - 0.05f, mid[2], nx, ny, nz);
                }
                g.layer(Math.min(StaticBatch.MAX_LAYER, nth + 1)).texture(tx).color(1, 1, 1).light(lit, lit, lit);
                float[] ua = roofUv(tx, a, z, shift), ub = roofUv(tx, b, z, shift), um = roofUv(tx, mid, z, shift);
                g.triUV(a[0], a[1] + lift, a[2], ua[0], ua[1], b[0], b[1] + lift, b[2], ub[0], ub[1], mid[0], mid[1] + lift, mid[2], um[0], um[1], nx, ny, nz);
                g.layer(0);
            }
        }
    }
    /**
     * The older roof sets only have the slopes the game's camera can see. Where a slope climbs to a
     * ridge with nothing beyond it, the far side is the same slope turned round, running down until
     * it runs out or reaches the building's edge, where a wall closes it.
     */
    private void farSlopes(GeometryBuilder g, List<int[]> tiles, float lit, int px, int py, int R, int topZ) {
        Set<Long> taken = new HashSet<>();
        for (int[] t : tiles) taken.add(corner(t[0], t[1], t[2]));
        List<int[]> start = new ArrayList<>(tiles);
        for (int[] t : start) {
            String name = names.get(t[3]);
            RoofFit f = roofFit(name);
            if (f == null || f.score() < ROOF_GOOD || f.dir() == 'F' || name.startsWith("roofs_accents")) continue;
            int dx = f.dir() == 'E' ? 1 : f.dir() == 'W' ? -1 : 0, dy = f.dir() == 'S' ? 1 : f.dir() == 'N' ? -1 : 0;
            int x = t[0], y = t[1], z = t[2];
            boolean ns = dy != 0;
            if (hasRoof(taken, x + dx, y + dy, z)) continue;
            // the slope below this tile, top first
            List<Integer> chain = new ArrayList<>();
            int back = 0;
            while (back < 12) {
                int id = slopeTile(x - back * dx, y - back * dy, z, f.dir());
                if (id < 0) break;
                chain.add(id);
                back++;
            }
            float top = z * H + (f.base() + f.rise() + rowShift(x, y, z, f)) * H;
            float eave = z * H;
            float wallR = 0.7f, wallG = 0.66f, wallB = 0.58f;
            int[] below = tilesAt(x, y, z - 1);
            if (below != null) for (int id : below) { float[] wc = artColor.get(names.get(id)); if (wc != null && (flags[id] & (WALL_N | WALL_W)) != 0) { wallR = wc[0]; wallG = wc[1]; wallB = wc[2]; } }
            float h = top;
            for (int i = 0; i < chain.size() + 12; i++) {
                int qx = x + (i + 1) * dx, qy = y + (i + 1) * dy;
                if (hasRoof(taken, qx, qy, z) || !room(qx, qy, z - 1)) break;
                int sid = chain.get(Math.min(i, chain.size() - 1));
                RoofFit sf = roofFit(names.get(sid));
                cairn.frame.TexInfo tx = tex[sid];
                if (tx == null) break;
                float r = sf.rise() * H, next = Math.max(eave, h - r);
                // near edge at the ridge, far edge lower: corners in tile order
                float h00, h10, h11, h01;
                if (ns) { h00 = dy < 0 ? next : h; h10 = h00; h01 = dy < 0 ? h : next; h11 = h01; }
                else { h00 = dx < 0 ? next : h; h01 = h00; h10 = dx < 0 ? h : next; h11 = h10; }
                float ny2 = 1f, nx2 = ns ? 0f : (h00 - h10), nz2 = ns ? (h00 - h01) : 0f, nl = (float) Math.sqrt(nx2 * nx2 + ny2 * ny2 + nz2 * nz2);
                nx2 /= nl; ny2 /= nl; nz2 /= nl;
                float[][] c = {{0, 0, h00}, {1, 0, h10}, {1, 1, h11}, {0, 1, h01}};
                float[][] uv = new float[4][];
                for (int k = 0; k < 4; k++) {
                    float u = ns ? c[k][0] : 1f - c[k][0], v = ns ? 1f - c[k][1] : c[k][1];
                    u = Math.max(0.01f, Math.min(0.99f, u)); v = Math.max(0.01f, Math.min(0.99f, v));
                    float up = switch (sf.dir()) { case 'N' -> 1 - v; case 'S' -> v; case 'E' -> u; default -> 1 - u; };
                    uv[k] = new float[]{tx.s(tx.px(u, v)), tx.t(tx.py(u, v, (sf.base() + up * sf.rise()) * H, H))};
                }
                float[] tint = artColor.getOrDefault(names.get(sid), new float[]{0.3f, 0.3f, 0.3f});
                g.layer(0).untextured().color(tint[0] * 0.8f, tint[1] * 0.8f, tint[2] * 0.8f).light(lit, lit, lit);
                g.quad(qx, h00 - 0.05f, qy, qx + 1, h10 - 0.05f, qy, qx + 1, h11 - 0.05f, qy + 1, qx, h01 - 0.05f, qy + 1, nx2, ny2, nz2);
                g.layer(1).texture(tx).color(1, 1, 1).light(lit, lit, lit);
                g.quadUV(qx, h00, qy, uv[0][0], uv[0][1], qx + 1, h10, qy, uv[1][0], uv[1][1], qx + 1, h11, qy + 1, uv[2][0], uv[2][1], qx, h01, qy + 1, uv[3][0], uv[3][1], nx2, ny2, nz2);
                g.layer(0).untextured().color(wallR, wallG, wallB).light(lit, lit, lit);
                // closes each open side with wall, down to the eaves
                if (ns) {
                    if (!hasRoof(taken, qx - 1, qy, z)) g.quad(qx, eave, qy, qx, eave, qy + 1, qx, h01, qy + 1, qx, h00, qy, -1, 0, 0);
                    if (!hasRoof(taken, qx + 1, qy, z)) g.quad(qx + 1, eave, qy, qx + 1, eave, qy + 1, qx + 1, h11, qy + 1, qx + 1, h10, qy, 1, 0, 0);
                } else {
                    if (!hasRoof(taken, qx, qy - 1, z)) g.quad(qx, eave, qy, qx + 1, eave, qy, qx + 1, h10, qy, qx, h00, qy, 0, 0, -1);
                    if (!hasRoof(taken, qx, qy + 1, z)) g.quad(qx, eave, qy + 1, qx + 1, eave, qy + 1, qx + 1, h11, qy + 1, qx, h01, qy + 1, 0, 0, 1);
                }
                taken.add(corner(qx, qy, z));
                h = next;
                if (h <= eave + 1e-3f) break;
            }
            // the roof stops high where the building ends: wall from there down
            if (h > eave + 1e-3f) {
                int ex = x + dx, ey = y + dy;
                while (taken.contains(corner(ex, ey, z)) && !hasOriginal(tiles, ex, ey, z)) { ex += dx; ey += dy; }
                g.layer(0).untextured().color(wallR, wallG, wallB).light(lit, lit, lit);
                if (ns) { float wy = dy < 0 ? ey + 1 : ey; g.quad(x, eave, wy, x + 1, eave, wy, x + 1, h, wy, x, h, wy, 0, 0, dy); }
                else { float wx = dx < 0 ? ex + 1 : ex; g.quad(wx, eave, y, wx, eave, y + 1, wx, h, y + 1, wx, h, y, dx, 0, 0); }
            }
        }
        // anywhere a top-floor room still has nothing over it, a plain roof, so you can never look down into a house
        for (int z = 1; z <= Math.min(topZ, scanTop); z++) for (int y = py - R; y <= py + R; y++) for (int x = px - R; x <= px + R; x++) {
            if (taken.contains(corner(x, y, z)) || !room(x, y, z - 1)) continue;
            int[] up = tilesAt(x, y, z);
            boolean covered = false;
            if (up != null) for (int id : up) if ((flags[id] & (CEILING | FLOOR | ROOF)) != 0) covered = true;
            if (covered) continue;
            int[] lo = tilesAt(x, y, z - 1);
            boolean indoors = false;
            if (lo != null) for (int id : lo) { String n = names.get(id); if (n.startsWith("floors_interior")) indoors = true; }
            if (!indoors) continue;
            g.layer(0).untextured().color(0.2f, 0.19f, 0.19f).light(lit, lit, lit);
            g.horizontal(x, y, x + 1, y + 1, z * H + 0.002f, true);
        }
        g.layer(0).untextured().color(1, 1, 1);
    }
    private boolean hasOriginal(List<int[]> tiles, int x, int y, int z) { int[] t = tilesAt(x, y, z); if (t != null) for (int id : t) if ((flags[id] & ROOF) != 0) return true; return false; }
    private boolean hasRoof(Set<Long> taken, int x, int y, int z) {
        for (int zz = Math.max(0, z - 1); zz <= z + 1; zz++) if (taken.contains(corner(x, y, zz))) return true;
        return false;
    }
    private int slopeTile(int x, int y, int z, char dir) {
        int[] t = tilesAt(x, y, z);
        if (t != null) for (int id : t) if ((flags[id] & ROOF) != 0 && !names.get(id).startsWith("roofs_accents")) {
            RoofFit f = roofFit(names.get(id));
            if (f != null && f.dir() == dir && f.score() >= ROOF_GOOD) return id;
        }
        return -1;
    }
    private final Map<String, Integer> trimSides = new HashMap<>();
    /** Which upright side of its tile a trim picture lies on: 0 north, 1 south, 2 west, 3 east, -1 none does. */
    private int trimSide(String sprite, cairn.frame.TexInfo t) {
        Integer got = trimSides.get(sprite);
        if (got != null) return got;
        RoofMask m = roofMask.get(sprite);
        int best = -1;
        if (m != null) {
            float sx = m.w() / Math.max(1f, t.w()), sy = m.h() / Math.max(1f, t.h()), bestIn = 0.55f;
            for (int d = 0; d < 4; d++) {
                float[][] q = new float[4][];
                float[][] e = d == 0 ? new float[][]{{0, 0}, {1, 0}} : d == 1 ? new float[][]{{0, 1}, {1, 1}} : d == 2 ? new float[][]{{0, 0}, {0, 1}} : new float[][]{{1, 0}, {1, 1}};
                q[0] = new float[]{t.px(e[0][0], e[0][1]), t.py(e[0][0], e[0][1], 0f, H)};
                q[1] = new float[]{t.px(e[1][0], e[1][1]), t.py(e[1][0], e[1][1], 0f, H)};
                q[2] = new float[]{t.px(e[1][0], e[1][1]), t.py(e[1][0], e[1][1], H, H)};
                q[3] = new float[]{t.px(e[0][0], e[0][1]), t.py(e[0][0], e[0][1], H, H)};
                int inside = 0, all = 0;
                for (int my = 0; my < m.h(); my++) for (int mx = 0; mx < m.w(); mx++) {
                    if (!m.on()[my * m.w() + mx]) continue;
                    all++;
                    if (insideQuad(q, mx / sx + t.offX() + 0.5f, my / sy + t.offY() + 0.5f)) inside++;
                }
                float in = all == 0 ? 0f : inside / (float) all;
                if (in > bestIn) { bestIn = in; best = d; }
            }
        }
        trimSides.put(sprite, best);
        return best;
    }
    /** Closes tiles in the middle of a roof that have no roof picture of their own, from the heights around them. */
    private void roofHoles(GeometryBuilder g, List<int[]> tiles, Map<Long, Float> height, float lit) {
        Set<Long> done = new HashSet<>(), roofed = new HashSet<>();
        for (int[] t : tiles) roofed.add(corner(t[0], t[1], t[2]));
        int[][] around = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int[] t : tiles) for (int[] d : around) {
            int x = t[0] + d[0], y = t[1] + d[1], z = t[2];
            long key = corner(x, y, z);
            if (roofed.contains(key) || !done.add(key)) continue;
            int[] here = tilesAt(x, y, z);
            boolean ceiling = false;
            if (here != null) for (int id : here) if ((flags[id] & CEILING) != 0) ceiling = true;
            if (!ceiling) continue;
            float[] h = {height.getOrDefault(corner(x, y, z), Float.NaN), height.getOrDefault(corner(x + 1, y, z), Float.NaN), height.getOrDefault(corner(x + 1, y + 1, z), Float.NaN), height.getOrDefault(corner(x, y + 1, z), Float.NaN)};
            int have = 0; float most = Float.NEGATIVE_INFINITY;
            for (float k : h) if (!Float.isNaN(k)) { have++; most = Math.max(most, k); }
            if (have < 2) continue;
            for (int k = 0; k < 4; k++) if (Float.isNaN(h[k])) h[k] = most;
            float[] tint = artColor.getOrDefault(names.get(t[3]), new float[]{0.3f, 0.3f, 0.3f});
            g.layer(0).untextured().color(tint[0] * 0.8f, tint[1] * 0.8f, tint[2] * 0.8f).light(lit, lit, lit);
            float ax = x + 1 - x, az = 0f, ay = h[1] - h[0], bx = 0f, bz = 1f, by = h[3] - h[0];
            float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx, nl = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (ny < 0f) { nx = -nx; ny = -ny; nz = -nz; }
            g.quad(x, h[0] - 0.05f, y, x + 1, h[1] - 0.05f, y, x + 1, h[2] - 0.05f, y + 1, x, h[3] - 0.05f, y + 1, nx / nl, ny / nl, nz / nl);
        }
    }
    private char slopeDir(int x, int y, int z) {
        int[] t = tilesAt(x, y, z);
        if (t != null) for (int id : t) if ((flags[id] & ROOF) != 0) { RoofFit f = roofFit(names.get(id)); if (f != null && f.score() >= ROOF_GOOD) return f.dir(); }
        return ' ';
    }
    /** For study: how much of each roof family fits a slope, around a point. */
    String roofStats(int px, int py, int r) {
        Map<String, int[]> m = new java.util.TreeMap<>();
        for (int z = 1; z <= scanTop; z++) for (int y = py - r; y <= py + r; y++) for (int x = px - r; x <= px + r; x++) {
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                if ((flags[id] & ROOF) == 0 || (flags[id] & FLATROOF) != 0) continue;
                String nm = names.get(id).replaceAll("_[0-9]+$", "");
                RoofFit f = roofFit(names.get(id));
                int[] c = m.computeIfAbsent(nm, k -> new int[7]);
                c[0]++;
                if (f == null || f.score() < ROOF_GOOD || f.dir() == 'F') c[1]++;
                else c[switch (f.dir()) { case 'N' -> 2; case 'S' -> 3; case 'E' -> 4; default -> 5; }]++;
            }
        }
        int poles = 0, linked = 0, tilesZ2 = 0;
        StringBuilder gaps = new StringBuilder();
        for (int z = 1; z <= 2; z++) for (int y = py - r; y <= py + r; y++) for (int x = px - r; x <= px + r; x++) {
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                var k = poleKind(names.get(id));
                if (names.get(id).startsWith("appliances_com_01_") && z == 2 && models[id] == null) tilesZ2++;
                if (k == null) continue;
                poles++;
                int dx = k.alongX() ? 1 : 0, dy = k.alongX() ? 0 : 1;
                if (nextPole(x, y, z, dx, dy, k) != null || nextPole(x, y, z, -dx, -dy, k) != null) linked++;
                else if (gaps.length() < 300) gaps.append(names.get(id)).append(" z").append(z).append(' ');
            }
        }
        StringBuilder b = new StringBuilder();
        b.append("POLES ").append(poles).append(" linked ").append(linked).append(" wire pictures ").append(tilesZ2).append(" alone: ").append(gaps).append((char) 10);
        for (var e : m.entrySet()) { int[] c = e.getValue(); b.append(String.format("%s tiles %d low %d N %d S %d E %d W %d%n", e.getKey(), c[0], c[1], c[2], c[3], c[4], c[5])); }
        return b.toString();
    }
    private static float planeAt(RoofFit f, int cx, int cy) {
        float up = switch (f.dir()) { case 'N' -> 1 - cy; case 'S' -> cy; case 'E' -> cx; case 'W' -> 1 - cx; default -> 0f; };
        return f.base() + up * f.rise();
    }
    private float[] roofUv(cairn.frame.TexInfo t, float[] p, int z, float shift) {
        float u = Math.max(0.004f, Math.min(0.996f, p[3])), v = Math.max(0.004f, Math.min(0.996f, p[4]));
        return new float[]{t.s(t.px(u, v)), t.t(t.py(u, v, p[1] - z * H - shift, H))};
    }
    /**
     * The older roof sets use one picture for every row of a slope, so the picture can't say how
     * high its row is. Counting rows up from the eave can: how far (in floors) this tile sits above
     * where its picture alone would put it.
     */
    private float rowShift(int x, int y, int z, RoofFit f) {
        if (f == null || f.rise() < 0.25f || f.dir() == 'F') return 0f;
        int dx = f.dir() == 'E' ? 1 : f.dir() == 'W' ? -1 : 0, dy = f.dir() == 'S' ? 1 : f.dir() == 'N' ? -1 : 0, rows = 0;
        while (rows < 12 && slopeTile(x - (rows + 1) * dx, y - (rows + 1) * dy, z, f.dir()) >= 0) rows++;
        return rows * f.rise() - f.base();
    }
    private boolean maskAt(RoofMask m, cairn.frame.TexInfo t, float u, float v, float h) {
        if (m == null) return true;
        float sx = m.w() / Math.max(1f, t.w()), sy = m.h() / Math.max(1f, t.h());
        int mx = (int) ((t.px(u, v) - t.offX()) * sx), my = (int) ((t.py(u, v, h, H) - t.offY()) * sy);
        return mx >= 0 && my >= 0 && mx < m.w() && my < m.h() && m.on()[my * m.w() + mx];
    }

    /**
     * One whole roof over each top floor whose game tiles don't make a complete roof (the older
     * roof sets only have the slopes the game's camera sees). The floor plan gives the footprint;
     * the gables and slopes the game placed give each wing's ridge direction and pitch; the game's
     * roof pictures give its look. Returns the roof tiles it replaces.
     */
    private Set<Long> wholeRoofs(GeometryBuilder g, int px, int py, int R, float lit, int topZ) {
        Set<Long> gone = new HashSet<>();
        int S = R + 14, W = 2 * S + 1, ox = px - S, oy = py - S;
        for (int z = 1; z <= Math.min(topZ, scanTop); z++) {
            boolean[] top = new boolean[W * W];
            for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) top[j * W + i] = roofedFloor(ox + i, oy + j, z);
            boolean[] seen = new boolean[W * W];
            int[] stack = new int[W * W];
            for (int s0 = 0; s0 < W * W; s0++) {
                if (!top[s0] || seen[s0]) continue;
                int sp = 0, minI = W, minJ = W, maxI = 0, maxJ = 0;
                List<Integer> members = new ArrayList<>();
                stack[sp++] = s0; seen[s0] = true;
                while (sp > 0) {
                    int c = stack[--sp];
                    members.add(c);
                    int i = c % W, j = c / W;
                    minI = Math.min(minI, i); maxI = Math.max(maxI, i); minJ = Math.min(minJ, j); maxJ = Math.max(maxJ, j);
                    int[] nb = {i > 0 ? c - 1 : -1, i < W - 1 ? c + 1 : -1, j > 0 ? c - W : -1, j < W - 1 ? c + W : -1};
                    for (int n : nb) if (n >= 0 && top[n] && !seen[n]) { seen[n] = true; stack[sp++] = n; }
                }
                if (members.size() < 6 || minI == 0 || minJ == 0 || maxI == W - 1 || maxJ == W - 1) continue;
                if (ox + minI < px - R || ox + maxI > px + R || oy + minJ < py - R || oy + maxJ > py + R) continue;   // its walls aren't all here: no roof floating over nothing
                // how much of a real roof the game gave it
                int covered = 0, far = 0;
                Map<String, Integer> art = new HashMap<>(), pale = new HashMap<>();
                Map<Float, Integer> rises = new HashMap<>();
                for (int c : members) {
                    int x = ox + c % W, y = oy + c / W;
                    boolean any = false;
                    for (int zz = z; zz <= Math.min(z + 2, LEVELS - 1); zz++) {
                        int[] t = tilesAt(x, y, zz);
                        if (t != null) for (int id : t) {
                            if ((flags[id] & ROOF) == 0 || names.get(id).startsWith("roofs_accents")) continue;
                            any = true;
                            RoofFit f = roofFit(names.get(id));
                            if (f == null || f.score() < ROOF_GOOD || f.dir() == 'F') continue;
                            if (f.dir() == 'S' || f.dir() == 'E') far++;
                            // skylights and other pale pieces aren't what the roof is made of
                            float[] ac = artColor.get(names.get(id));
                            if (ac != null && (ac[0] + ac[1] + ac[2]) / 3f > 0.6f) pale.merge(names.get(id), 1, Integer::sum);
                            else art.merge(names.get(id), 1, Integer::sum);
                            rises.merge(f.rise(), 1, Integer::sum);
                        }
                    }
                    if (any) covered++;
                }
                if (covered == 0) continue;     // no pitched tiles at all: a flat-roofed block keeps its own top
                if (covered >= members.size() * 0.85f && far > 0) continue;     // the game's tiles are the whole roof already
                // nothing but skylights over this part: it wears the roof next to it
                if (art.isEmpty()) {
                    for (int c : members) for (int a2 = -8; a2 <= 8; a2 += 2) for (int b2 = -8; b2 <= 8; b2 += 2) for (int zz = Math.max(1, z - 1); zz <= Math.min(z + 1, LEVELS - 1); zz++) {
                        int[] t = tilesAt(ox + c % W + a2, oy + c / W + b2, zz);
                        if (t != null) for (int id : t) {
                            if ((flags[id] & ROOF) == 0 || names.get(id).startsWith("roofs_accents")) continue;
                            RoofFit f = roofFit(names.get(id));
                            float[] ac = artColor.get(names.get(id));
                            if (f != null && f.score() >= ROOF_GOOD && f.dir() != 'F' && ac != null && (ac[0] + ac[1] + ac[2]) / 3f <= 0.6f) art.merge(names.get(id), 1, Integer::sum);
                        }
                    }
                }
                if (art.isEmpty()) art.putAll(pale);
                float rise = 1f / 3f; int bestRise = 0;
                for (var e : rises.entrySet()) if (e.getValue() > bestRise) { bestRise = e.getValue(); rise = e.getKey(); }
                boolean[][] mask = new boolean[maxJ - minJ + 1][maxI - minI + 1];
                for (int c : members) mask[c / W - minJ][c % W - minI] = true;
                int bx = ox + minI, by = oy + minJ;
                for (int c : members) {
                    int x = ox + c % W, y = oy + c / W;
                    for (int a2 = -1; a2 <= 1; a2++) for (int b2 = -1; b2 <= 1; b2++) gone.add(corner(x + a2, y + b2, z));
                    for (int zz = z + 1; zz <= Math.min(z + 2, LEVELS - 1); zz++) gone.add(corner(x, y, zz));
                }
                cairn.frame.RoofMesh.Style st = new cairn.frame.RoofMesh.Style(rise * H, 9f, 0f, true);
                cairn.frame.RoofMesh.Shape sh = wholeShape(mask, bx, by, z, st);
                if (sh == null) continue;
                int sgw = (sh.w() + 2) * 2 + 1;
                for (int mz = 0; mz < sh.h(); mz++) for (int mx = 0; mx < sh.w(); mx++) {
                    float dv = sh.d()[((mz + 1) * 2 + 1) * sgw + (mx + 1) * 2 + 1];
                    if (!Float.isNaN(dv)) roofTop.merge(corner(bx + mx, by + mz, 0), z * H + Math.min(Math.max(0f, dv) * st.slope(), st.maxRise()), Math::max);
                }
                // the picture for each way a slope can rise
                Map<Character, String> dirArt = new HashMap<>();
                Map<Character, Integer> dirN = new HashMap<>();
                for (var e : art.entrySet()) { char d = roofFit(e.getKey()).dir(); if (e.getValue() > dirN.getOrDefault(d, 0)) { dirN.put(d, e.getValue()); dirArt.put(d, e.getKey()); } }
                String common = null; int most = 0;
                for (var e : art.entrySet()) if (e.getValue() > most) { most = e.getValue(); common = e.getKey(); }
                float[] tint = common == null ? new float[]{0.3f, 0.3f, 0.32f} : artColor.getOrDefault(common, new float[]{0.3f, 0.3f, 0.32f});
                float[] wall = {0.7f, 0.66f, 0.58f};
                int[] lo = tilesAt(ox + (minI + maxI) / 2, oy + maxJ, z - 1);
                if (lo != null) for (int id : lo) { float[] wc = artColor.get(names.get(id)); if (wc != null && (flags[id] & (WALL_N | WALL_W)) != 0) wall = wc; }
                final String anyArt = common;
                float[] trimFor = trimOf(members, W, ox, oy, z);
                float[] boards = {trimFor[0] / 0.75f, trimFor[1] / 0.75f, trimFor[2] / 0.75f};
                g.layer(0);
                try {
                    cairn.frame.RoofMesh.emit(g, sh, bx, by, z * H, (z - 1) * H, st, (gg, ax, ay, az, b2x, b2y, b2z, cx, cy, cz, nx, ny, nz) -> roofTriangle(gg, dirArt, anyArt, tint, lit, ax, ay, az, b2x, b2y, b2z, cx, cy, cz, nx, ny, nz), boards, wall, new float[]{lit, lit, lit});
                } catch (RuntimeException e) { System.out.println("roof skipped: " + e); }
                gableWalls(g, lastGables, bx, by, z, wall, outsideWalls(members, W, ox, oy, z - 1), lit);
                g.layer(0).untextured().color(1, 1, 1);
            }
        }
        return gone;
    }
    /** A floor with nothing built over it, so its top is a roof. */
    private boolean roofedFloor(int x, int y, int z) {
        int[] lo = tilesAt(x, y, z - 1);
        if (lo == null) return false;
        int[] up = tilesAt(x, y, z);
        boolean ceiling = false;
        if (up != null) for (int id : up) {
            if ((flags[id] & FLATROOF) != 0) return false;
            if ((flags[id] & FLOOR) != 0 && (flags[id] & ROOF) == 0) return false;
            if ((flags[id] & CEILING) != 0) ceiling = true;
        }
        if (ceiling) return true;
        if (!room(x, y, z - 1)) return false;
        for (int id : lo) if (names.get(id).startsWith("floors_interior")) return true;
        return false;
    }
    private List<float[]> lastGables = new ArrayList<>();
    private final Map<Long, String> outsideSheet = new HashMap<>();
    /** The sheet of outside wall pictures this building uses on this floor, or "" if none: its own walls, never a neighbour's. */
    private String sheetNear(int x, int y, int z) {
        long key = corner(x, y, z);
        String got = outsideSheet.get(key);
        if (got != null) return got;
        List<int[]> part = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        java.util.ArrayDeque<int[]> open = new java.util.ArrayDeque<>();
        open.add(new int[]{x, y}); seen.add(key);
        Map<String, Integer> count = new HashMap<>();
        while (!open.isEmpty() && part.size() < 3000) {
            int[] c = open.poll();
            part.add(c);
            for (int[] at : new int[][]{c, {c[0] + 1, c[1]}, {c[0], c[1] + 1}}) {
                int[] t = tilesAt(at[0], at[1], z);
                boolean outdoorTile = !room(at[0], at[1], z);
                if (t != null) for (int id : t) if (isOutsideWall(names.get(id), flags[id], outdoorTile)) count.merge(names.get(id), outdoorTile ? 4 : 1, Integer::sum);
            }
            int[][] nb = {{c[0] + 1, c[1]}, {c[0] - 1, c[1]}, {c[0], c[1] + 1}, {c[0], c[1] - 1}};
            for (int[] n : nb) if (room(n[0], n[1], z) && seen.add(corner(n[0], n[1], z))) open.add(n);
        }
        String found = "";
        int most = 0;
        for (var e : count.entrySet()) if (e.getValue() > most) { most = e.getValue(); found = e.getKey(); }
        if (found.isEmpty()) {
            count.clear();
            for (int r = 1; r <= 12; r++) for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) {
                if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
                int[] t = tilesAt(x + a, y + b, z);
                if (t != null) for (int id : t) if (isOutsideWall(names.get(id), flags[id], false)) count.merge(names.get(id), 1, Integer::sum);
            }
            for (var e : count.entrySet()) if (e.getValue() > most) { most = e.getValue(); found = e.getKey(); }
        }
        if (found.isEmpty() && z > 0) found = sheetNear(x, y, z - 1);
        for (int[] c : part) outsideSheet.put(corner(c[0], c[1], z), found);
        return found;
    }
    /** For the walls test: every wall edge that has outdoors on one side, sorted by what its outdoor face would wear. */
    void wallAudit(int px, int py, int R) {
        Map<String, Integer> kinds = new java.util.TreeMap<>(), names2 = new HashMap<>();
        for (int z = 0; z <= scanTop; z++) for (int y = py - R; y <= py + R; y++) for (int x = px - R; x <= px + R; x++) {
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                int f = flags[id];
                if ((f & GABLE) != 0) continue;
                String n = names.get(id);
                for (int side = 0; side < 2; side++) {
                    int wall = side == 0 ? WALL_N : WALL_W, door = side == 0 ? DOOR_N : DOOR_W, win = side == 0 ? WINDOW_N : WINDOW_W, frame = side == 0 ? FRAME_N : FRAME_W, att = side == 0 ? ATTACH_N : ATTACH_W;
                    if ((f & (wall | door | win | frame | att)) == 0) continue;
                    boolean here = room(x, y, z), there = side == 0 ? room(x, y - 1, z) : room(x - 1, y, z);
                    String flag = (f & wall) != 0 ? "wall" : (f & frame) != 0 ? "frame" : (f & win) != 0 ? "window" : (f & door) != 0 ? "door" : "attach";
                    String where = here && !there ? "room-north/west-is-outside" : !here && there ? "tile-outside-room-beyond" : here ? "between-rooms" : "no-room-either-side";
                    boolean ext = n.startsWith("walls_exterior");
                    String twin = ext ? "exterior-art" : !n.startsWith("walls_") ? "other-sheet" : sheetNear(x, y, z).isEmpty() ? "NO-SHEET" : outsideTwin(n, x, y, z) == null ? "NO-TWIN" : "twin";
                    String k = where + " " + flag + " " + twin;
                    kinds.merge(k, 1, Integer::sum);
                    if (!ext && !where.equals("between-rooms")) names2.merge(k + " " + n.substring(0, Math.max(0, n.lastIndexOf('_'))), 1, Integer::sum);
                }
            }
        }
        kinds.forEach((k, v) -> System.out.println("WALLS " + v + " " + k));
        for (String sh : new String[]{"walls_exterior_house_01", "walls_interior_house_01"}) {
            StringBuilder o = new StringBuilder("WALLSHAPES " + sh + ":");
            for (int n = 0; n < 64; n++) { if (art.containsKey(sh + "_" + n)) { int c = classify(sh + "_" + n); o.append(' ').append(n).append('=').append((c & WALL_N) != 0 ? "N" : "").append((c & WALL_W) != 0 ? "W" : "").append((c & FRAME_N) != 0 ? "Fn" : "").append((c & FRAME_W) != 0 ? "Fw" : "").append((c & WFRAME_N) != 0 ? "Wn" : "").append((c & WFRAME_W) != 0 ? "Ww" : ""); } }
            System.out.println(o);
        }
        names2.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(40).forEach(e -> System.out.println("WALLNAME " + e.getValue() + " " + e.getKey()));
    }
    /**
     * One side of a tile's edge. The game paints a wall piece for one viewpoint only: it faces into the tile that owns it,
     * and nobody ever sees its back. So the two faces are chosen here: the back of an inside wall wears the building's
     * outside sheet when outdoors is behind it, and things fixed to a wall (skirting, lights, pictures, grime) exist on their painted side only.
     */
    private void wallSide(GeometryBuilder g, int id, TexInfo tx, int f, int x, int y, int z, float base, float inset, float l, float out, boolean north) {
        String name = names.get(id);
        int wall = north ? WALL_N : WALL_W, door = north ? DOOR_N : DOOR_W, win = north ? WINDOW_N : WINDOW_W, frame = north ? FRAME_N : FRAME_W, fence = north ? FENCE_N : FENCE_W, att = north ? ATTACH_N : ATTACH_W;
        boolean here = room(x, y, z), there = north ? room(x, y - 1, z) : room(x - 1, y, z);
        if (here && there && name.startsWith("walls_exterior")) {
            // an outside wall between a real room and a porch (roofed, but no room of its own): the porch is outdoors
            boolean hn = !"all".equals(roomNameAt(x, y, z)), tn = !"all".equals(roomNameAt(north ? x : x - 1, north ? y - 1 : y, z));
            if (hn != tn) { here = hn; there = tn; }
        }
        TexInfo front = tx, back = tx;
        int faces = GeometryBuilder.FRONT | GeometryBuilder.BACK;
        if (!og) {
            if ((f & att) != 0 && (f & (wall | door | win | frame | fence)) == 0) {
                if (!here && there && name.contains("interior")) return;       // belongs to the room behind: don't hang it outdoors
                faces = GeometryBuilder.FRONT;
            } else if ((f & (wall | frame)) != 0 && (f & GABLE) == 0 && (name.startsWith("walls_") || name.startsWith("location_")) && !name.startsWith("walls_exterior_roofs") && (here || !name.startsWith("walls_exterior"))) {
                TexInfo twin = !there || !here ? outsideTwin(name, x, y, z) : null;
                if (twin != null) {
                    if (!there) back = twin;
                    if (!here && there) front = twin;
                }
                if (!here && there && !name.startsWith("walls_interior")) {
                    String in = insideTwinName(name, north ? x : x - 1, north ? y - 1 : y, z);
                    if (in != null) back = tex[nameId.get(in)];
                }
                if (here && !there && name.startsWith("walls_exterior")) {
                    // outside art on the room's own tile: it keeps its outside, and the room gets its wallpaper
                    back = tx;
                    String in = insideTwinName(name, x, y, z);
                    if (in != null) front = tex[nameId.get(in)];
                }
            } else if ((f & (wall | frame)) != 0 && (f & GABLE) == 0 && !here && there && name.startsWith("walls_exterior") && !name.startsWith("walls_exterior_roofs")) {
                // a south or east wall stands on the tile outside: the game never shows the side that faces into the room
                String in = insideTwinName(name, north ? x : x - 1, north ? y - 1 : y, z);
                if (in != null) back = tex[nameId.get(in)];
            }
        }
        if (DEBUG_TWIN != null && z > 8 && here != there && (here ? back : front) == tx && (f & (wall | frame)) != 0) DEBUG_TWIN.merge((here ? "H" : "h") + (there ? "T" : "t") + (back == tx ? "=" : "x") + " " + name + " f=" + Integer.toHexString(f) + (here ? " in" : " out") + " near=" + sheetNear(x, y, z), 1, Integer::sum);
        if ((faces & GeometryBuilder.FRONT) != 0) {
            g.project(front, x, y, base);
            if (north) g.edgeN(x, x + 1, y, base, base + H, inset, l, l, l, out, out, out, GeometryBuilder.FRONT);
            else g.edgeW(y, y + 1, x, base, base + H, inset, l, l, l, out, out, out, GeometryBuilder.FRONT);
            if (!og && faces == GeometryBuilder.FRONT && front == tx) relief(g, tx, name, x, y, base, inset, l, north);
        }
        if ((faces & GeometryBuilder.BACK) != 0) {
            g.project(back, x, y, base);
            if (north) g.edgeN(x, x + 1, y, base, base + H, inset, l, l, l, out, out, out, GeometryBuilder.BACK);
            else g.edgeW(y, y + 1, x, base, base + H, inset, l, l, l, out, out, out, GeometryBuilder.BACK);
        }
    }
    /**
     * Where a picture painted on a wall lies on it: along the wall (0..1) and up it (metres), from its trimmed
     * bounds and the game's isometric projection. {along0, along1, up0, up1}, or null if it doesn't fit the wall.
     */
    private float[] onWall(TexInfo t, boolean north) {
        float T = t.tilePx(), P = t.pxPerHeight(H), W = t.wOrig(), Ho = t.hOrig();
        float left = t.offX(), right = t.offX() + t.w(), top = t.offY(), bottom = t.offY() + t.h();
        float a0, a1;
        if (north) { a0 = (left - W / 2f) * 2f / T; a1 = (right - W / 2f) * 2f / T; }
        else { a0 = (W / 2f - right) * 2f / T; a1 = (W / 2f - left) * 2f / T; }
        a0 = Math.max(0f, a0); a1 = Math.min(1f, a1);
        if (a1 - a0 < 0.02f) return null;
        // the top edge shows highest at the near end of its run, the bottom edge lowest at the far end
        float up1 = (Ho - (2f - a0) * T / 4f - top) / P, up0 = (Ho - (2f - a1) * T / 4f - bottom) / P;
        up0 = Math.max(0f, up0); up1 = Math.min(H, up1);
        if (up1 - up0 < 0.01f) return null;
        return new float[]{a0, a1, up0, up1};
    }
    /**
     * Skirting, dado rails, panelling and shutters stand out from the wall: the game's picture at the front,
     * solid edges round it in the picture's own colour. Full-height wall pictures stay flat.
     */
    static final boolean RELIEF_DEBUG = System.getProperty("cairn.reliefdebug") != null;
    static int reliefSeen;
    private void relief(GeometryBuilder g, TexInfo tx, String name, int x, int y, float base, float inset, float l, boolean north) {
        // (shutters already stand out from the wall by their own picture: they stay as they are)
        if (!name.startsWith("walls_interior_detailing") && !name.startsWith("walls_detailing")) return;
        float[] b = onWall(tx, north);
        if (RELIEF_DEBUG && reliefSeen++ < 40) System.out.printf("RELIEF %s %s tex off %.0f,%.0f size %.0fx%.0f frame %.0fx%.0f tile %.0f -> %s%n", name, north ? "N" : "W", tx.offX(), tx.offY(), tx.w(), tx.h(), tx.wOrig(), tx.hOrig(), tx.tilePx(), b == null ? "none" : java.util.Arrays.toString(b));
        if (b == null || b[3] - b[2] > H * 0.75f) return;
        float depth = b[3] < 0.35f ? 0.045f : 0.03f;     // skirting stands out most; rails and panels a little less
        float i0 = inset, i1 = inset + depth, y0 = base + b[2], y1 = base + b[3];
        float[] c = artColor.getOrDefault(name, new float[]{0.8f, 0.78f, 0.74f});
        // the face, brought forward (the art is sampled on the wall line, so it doesn't slide)
        g.layer(0).color(1, 1, 1);
        g.project(tx, x, y, base);
        if (north) g.edgeN(x, x + 1, y, base, base + H, i1, l, l, l, l, l, l, GeometryBuilder.FRONT);
        else g.edgeW(y, y + 1, x, base, base + H, i1, l, l, l, l, l, l, GeometryBuilder.FRONT);
        g.untextured().color(Math.min(1f, c[0] * 1.12f), Math.min(1f, c[1] * 1.12f), Math.min(1f, c[2] * 1.12f)).light(l, l, l);
        if (north) {
            float xa = x + b[0], xb = x + b[1], za = y + i0, zb = y + i1;
            g.quad(xa, y1, za, xb, y1, za, xb, y1, zb, xa, y1, zb, 0, 1, 0);
            g.color(c[0] * 0.85f, c[1] * 0.85f, c[2] * 0.85f);
            g.quad(xa, y0, za, xa, y0, zb, xa, y1, zb, xa, y1, za, -1, 0, 0);
            g.quad(xb, y0, za, xb, y0, zb, xb, y1, zb, xb, y1, za, 1, 0, 0);
            if (b[2] > 0.03f) g.quad(xa, y0, za, xb, y0, za, xb, y0, zb, xa, y0, zb, 0, -1, 0);
        } else {
            float za = y + b[0], zb = y + b[1], xa = x + i0, xb = x + i1;
            g.quad(xa, y1, za, xa, y1, zb, xb, y1, zb, xb, y1, za, 0, 1, 0);
            g.color(c[0] * 0.85f, c[1] * 0.85f, c[2] * 0.85f);
            g.quad(xa, y0, za, xb, y0, za, xb, y1, za, xa, y1, za, 0, 0, -1);
            g.quad(xa, y0, zb, xb, y0, zb, xb, y1, zb, xa, y1, zb, 0, 0, 1);
            if (b[2] > 0.03f) g.quad(xa, y0, za, xa, y0, zb, xb, y0, zb, xb, y0, za, 0, -1, 0);
        }
        g.color(1, 1, 1);
    }
    /**
     * Handrails for one stair tile: a rail on each side following the slope, with a baluster every third of a tile.
     * part: 1 to 3 = bottom, middle, top going north; 4 to 6 = the same going west. The tile rises a third of a floor.
     */
    private void stairRails(GeometryBuilder g, int x, int y, float base, byte part, String name, float l) {
        boolean west = part > 3;
        int k = (part - 1) % 3;
        float rise = H / 3f;
        float[] c = artColor.getOrDefault(name, new float[]{0.4f, 0.27f, 0.17f});
        float dark = 0.78f;
        g.layer(0).untextured().light(l, l, l);
        for (int side = 0; side < 2; side++) {
            float lat = side == 0 ? 0.07f : 0.93f;
            float[] a = railPoint(x, y, west, lat, 0f, base + k * rise);
            float[] b = railPoint(x, y, west, lat, 1f, base + (k + 1) * rise);
            float lift = 0.88f;
            g.color(c[0] * dark, c[1] * dark, c[2] * dark);
            railBar(g, a[0], a[1] + lift, a[2], b[0], b[1] + lift, b[2], 0.06f, 0.045f);
            g.color(c[0] * dark * 0.9f, c[1] * dark * 0.9f, c[2] * dark * 0.9f);
            for (int n = 0; n < 3; n++) {
                float t = (n + 0.5f) / 3f;
                float[] q = railPoint(x, y, west, lat, t, base + (k + t) * rise);
                g.box(q[0], q[1], q[2], 0.014f, lift, 0.014f, 0f, false);
            }
        }
        g.color(1, 1, 1);
    }
    /** The point a fraction t of the way up a stair tile, at lateral position lat (0 to 1 across the stair), at height h. */
    private static float[] railPoint(int x, int y, boolean west, float lat, float t, float h) {
        return west ? new float[]{x + 1f - t, h, y + lat} : new float[]{x + lat, h, y + 1f - t};
    }
    /** A thin sloped bar from a to b: width across, thick up. */
    private static void railBar(GeometryBuilder g, float ax, float ay, float az, float bx, float by, float bz, float width, float thick) {
        float dx = bx - ax, dz = bz - az, len = (float) Math.hypot(dx, dz);
        if (len < 1e-4f) return;
        float lx = -dz / len * width / 2f, lz = dx / len * width / 2f;
        float p0x = ax + lx, p0z = az + lz, p1x = ax - lx, p1z = az - lz, p2x = bx - lx, p2z = bz - lz, p3x = bx + lx, p3z = bz + lz;
        g.quad(p0x, ay + thick, p0z, p1x, ay + thick, p1z, p2x, by + thick, p2z, p3x, by + thick, p3z, 0, 1, 0);
        g.quad(p0x, ay, p0z, p3x, by, p3z, p2x, by, p2z, p1x, ay, p1z, 0, -1, 0);
        float nlx = lx / (width / 2f), nlz = lz / (width / 2f);
        g.quad(p0x, ay, p0z, p3x, by, p3z, p3x, by + thick, p3z, p0x, ay + thick, p0z, nlx, 0, nlz);
        g.quad(p1x, ay, p1z, p2x, by, p2z, p2x, by + thick, p2z, p1x, ay + thick, p1z, -nlx, 0, -nlz);
    }
    /** A stair's newel post or baluster picture becomes a real post where the picture stands. False if it isn't a post. */
    private boolean post3d(GeometryBuilder g, TexInfo t, String name, int x, int y, float base, float l) {
        float T = t.tilePx();
        if (t.w() > T * 0.22f || t.h() < t.w() * 3f) return false;
        float P = t.pxPerHeight(H), cx = t.offX() + t.w() / 2f, bottom = t.offY() + t.h(), top = t.offY();
        float d = (cx - t.wOrig() / 2f) * 2f / T, s2 = 2f - (t.hOrig() - bottom) * 4f / T;     // u - v, u + v at the foot
        float u = (s2 + d) / 2f, v = (s2 - d) / 2f;
        if (u < -0.2f || v < -0.2f || u > 1.2f || v > 1.2f) return false;
        float h = (t.hOrig() - (2f - u - v) * T / 4f - top) / P;
        if (h < 0.3f) return false;
        float half = Math.max(0.035f, Math.min(0.09f, t.w() / T * 0.6f));
        if (RELIEF_DEBUG && reliefSeen++ < 80) System.out.printf("POST %s at %.2f,%.2f height %.2f half %.3f%n", name, u, v, h, half);
        float[] c = artColor.getOrDefault(name, new float[]{0.45f, 0.3f, 0.2f});
        g.layer(0).untextured().color(c[0], c[1], c[2]).light(l, l, l);
        g.box(x + u, base, y + v, half, h, half, 0f, false);
        // a cap a little wider than the post
        g.color(c[0] * 0.85f, c[1] * 0.85f, c[2] * 0.85f);
        g.box(x + u, base + h - 0.04f, y + v, half + 0.015f, 0.04f, half + 0.015f, 0f, true);
        g.color(1, 1, 1);
        return true;
    }
    static final Map<String, Integer> DEBUG_TWIN = System.getProperty("cairn.towercheck") != null ? new java.util.concurrent.ConcurrentHashMap<>() : null;
    /**
     * Goes over every wall between indoors and outdoors in a square and says which would show the wrong face outside:
     * the game only paints the side its own camera sees, so the other side has to be found. Prints the worst offenders.
     */
    String auditWalls(int x0, int y0, int x1, int y1) {
        int edges = 0, fine = 0, bad = 0, insideWrong = 0;
        Map<String, Integer> why = new HashMap<>();
        for (int z = 0; z < LEVELS; z++) for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
            int[] t = tilesAt(x, y, z);
            if (t == null) continue;
            for (int id : t) {
                if (id < 0 || id >= flags.length) continue;
                int f = flags[id];
                String name = names.get(id);
                for (int side = 0; side < 2; side++) {
                    int wall = side == 0 ? WALL_N : WALL_W, frame = side == 0 ? FRAME_N : FRAME_W;
                    if ((f & (wall | frame)) == 0 || (f & GABLE) != 0) continue;
                    boolean here = room(x, y, z), there = side == 0 ? room(x, y - 1, z) : room(x - 1, y, z);
                    if (here == there) continue;
                    boolean plain = name.startsWith("walls_") || name.startsWith("location_");
                    if (!plain) continue;      // railings, fences and frames look the same from both sides
                    edges++;
                    boolean outOk = name.startsWith("walls_exterior") || outsideFace(name, f, x, y, z) != null;
                    // the side facing into the room: right if the wall stands on the room's own tile, or its wallpaper twin is found
                    boolean inOk = here || name.startsWith("walls_interior") || insideTwinName(name, side == 0 ? x : x - 1, side == 0 ? y - 1 : y, z) != null;
                    if (!inOk) insideWrong++;
                    if (outOk && inOk) { fine++; continue; }
                    bad++;
                    int cut = name.lastIndexOf('_');
                    why.merge((cut > 0 ? name.substring(0, cut) : name) + " (sheet near: " + sheetNear(here ? x : side == 0 ? x : x - 1, here ? y : side == 0 ? y - 1 : y, z) + ")", 1, Integer::sum);
                }
            }
        }
        StringBuilder sb = new StringBuilder(String.format("walls between indoors and out: %d, right on both sides %d, wrong %d of which the inside face %d (%.1f%% right)", edges, fine, bad, insideWrong, edges == 0 ? 100f : fine * 100f / edges));
        why.entrySet().stream().sorted((p, q) -> q.getValue() - p.getValue()).limit(14).forEach(e -> sb.append("\n    ").append(e.getValue()).append("  ").append(e.getKey()));
        return sb.toString();
    }
    private final Map<Long, String> insideSheet = new java.util.concurrent.ConcurrentHashMap<>();
    /** The wallpaper of the room a tile is in: the plain wall picture most of its own walls wear. Empty if it has none. */
    private String wallpaperNear(int x, int y, int z) {
        long key = corner(x, y, z);
        String got = insideSheet.get(key);
        if (got != null) return got;
        String rn = roomNameAt(x, y, z);
        List<int[]> part = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        java.util.ArrayDeque<int[]> open = new java.util.ArrayDeque<>();
        open.add(new int[]{x, y}); seen.add(key);
        Map<String, Integer> count = new HashMap<>();
        while (!open.isEmpty() && part.size() < 1500) {
            int[] c = open.poll();
            part.add(c);
            int[] t = tilesAt(c[0], c[1], z);
            if (t != null) for (int id : t) {
                if (id < 0 || id >= flags.length) continue;
                String n = names.get(id);
                int f = flags[id];
                if ((f & (WALL_N | WALL_W)) == 0 || (f & (FRAME_N | FRAME_W | WFRAME_N | WFRAME_W | GABLE)) != 0) continue;
                if (!n.startsWith("walls_") || n.startsWith("walls_exterior")) continue;
                // a wall whose far side is outdoors is the true inside face; one between rooms is too
                count.merge(n, n.startsWith("walls_interior") ? 3 : 1, Integer::sum);
            }
            int[][] nb = {{c[0] + 1, c[1]}, {c[0] - 1, c[1]}, {c[0], c[1] + 1}, {c[0], c[1] - 1}};
            for (int[] n : nb) if (room(n[0], n[1], z) && rn.equals(roomNameAt(n[0], n[1], z)) && seen.add(corner(n[0], n[1], z))) open.add(n);
        }
        String found = "";
        int most = 0;
        for (var e : count.entrySet()) if (e.getValue() > most) { most = e.getValue(); found = e.getKey(); }
        for (int[] c : part) insideSheet.put(corner(c[0], c[1], z), found);
        return found;
    }
    /** For a wall painted for outdoors: the same shape in the wallpaper of the room behind it at (rx, ry). Null if there's none loaded. */
    private String insideTwinName(String outside, int rx, int ry, int z) {
        if (og) return null;
        Integer own = nameId.get(outside);
        if (own == null) return null;
        int shape = flags[own] & WALL_SHAPE;
        if (shape == 0) return null;
        String ref = wallpaperNear(rx, ry, z);
        // a room with no wallpaper of its own (a porch-sized entry, a cupboard) borrows the nearest room's in the same building
        for (int r = 1; r <= 6 && ref.isEmpty(); r++) for (int b = -r; b <= r && ref.isEmpty(); b++) for (int a = -r; a <= r && ref.isEmpty(); a++) {
            if (Math.max(Math.abs(a), Math.abs(b)) != r || !room(rx + a, ry + b, z)) continue;
            ref = wallpaperNear(rx + a, ry + b, z);
        }
        if (ref.isEmpty()) return null;
        String c = sameShape(ref, shape);
        if (c.isEmpty()) return null;
        Integer id = nameId.get(c);
        return id != null && id < tex.length && tex[id] != null ? c : null;
    }
    /** The picture a wall shows outdoors, or null if nothing fits. For now: its twin in the building's outside sheet. */
    private String outsideFace(String name, int f, int x, int y, int z) {
        return outsideTwinName(name, x, y, z);
    }
    private static final int WALL_SHAPE = WALL_N | WALL_W | FRAME_N | FRAME_W | WFRAME_N | WFRAME_W;
    /** A plain wall picture that faces outdoors: an exterior sheet anywhere, or any wall sheet on a tile that stands outside its room. */
    private boolean isOutsideWall(String n, int f, boolean outdoorTile) {
        if ((f & (WALL_N | WALL_W)) == 0 || (f & (FRAME_N | FRAME_W | WFRAME_N | WFRAME_W | GABLE)) != 0) return false;
        if (n.startsWith("walls_exterior_roofs")) return false;
        return n.startsWith("walls_exterior") || (outdoorTile && n.startsWith("walls_") && !n.startsWith("walls_interior") && !n.contains("detailing") && !n.contains("decoration"));
    }
    private final Map<String, String> shapeTwin = new java.util.concurrent.ConcurrentHashMap<>();
    /** In the sheet of a building's outside wall, the nearest picture with this shape: same colour block first. The game's sheets don't number their shapes alike. */
    private String sameShape(String ref, int shape) {
        return shapeTwin.computeIfAbsent(ref + "/" + shape, k -> {
            int cut = ref.lastIndexOf('_');
            String sheet = ref.substring(0, cut);
            int r;
            try { r = Integer.parseInt(ref.substring(cut + 1)); } catch (NumberFormatException e) { return ""; }
            String best = "";
            int score = Integer.MAX_VALUE;
            for (int n = 0; n < 256; n++) {
                String c = sheet + "_" + n;
                if (!art.containsKey(c) || (classify(c) & WALL_SHAPE) != shape) continue;
                int d = Math.abs(n - r) + (n / 16 != r / 16 ? 1000 : 0) + (((n % 16) & 7) / 4 != ((r % 16) & 7) / 4 ? 100 : 0);
                if (d < score) { score = d; best = c; }
            }
            return best;
        });
    }
    private String outsideTwinName(String inside, int x, int y, int z) {
        if (og || !(inside.startsWith("walls_") || inside.startsWith("location_"))) return null;
        Integer own = nameId.get(inside);
        if (own == null) return null;
        int shape = flags[own] & WALL_SHAPE;
        if (shape == 0) return null;
        String ref = sheetNear(x, y, z);
        for (String tryIt : new String[]{ref, "walls_exterior_house_01_0"}) {
            if (tryIt.isEmpty()) continue;
            String c = sameShape(tryIt, shape);
            if (c.isEmpty()) continue;
            Integer id = nameId.get(c);
            if (id != null && id < tex.length && tex[id] != null) return c;
        }
        return null;
    }
    /** The outside picture of the same shape of wall (plain, window frame, door frame) as an inside one. The game numbers its wall sheets alike. */
    private TexInfo outsideTwin(String inside, int x, int y, int z) {
        String n = outsideTwinName(inside, x, y, z);
        return n == null ? null : tex[nameId.get(n)];
    }
    /** For tests: a wall with an inside picture and outdoors behind it, near a point. */
    int[] outdoorWallNear(int px, int py, int r, boolean north, int skip) {
        for (int d = 0; d <= r; d++) for (int y = py - d; y <= py + d; y++) for (int x = px - d; x <= px + d; x++) {
            if (Math.max(Math.abs(x - px), Math.abs(y - py)) != d) continue;
            int[] t = tilesAt(x, y, 0);
            if (t == null || !room(x, y, 0) || (north ? room(x, y - 1, 0) : room(x - 1, y, 0))) continue;
            for (int id : t) if ((flags[id] & (north ? WALL_N : WALL_W)) != 0 && names.get(id).startsWith("walls_interior") && skip-- <= 0) return new int[]{x, y};
        }
        return null;
    }
    /** The top of the roof at each tile built so far. */
    final Map<Long, Float> roofTop = new java.util.concurrent.ConcurrentHashMap<>();
    /** The nearest pole top with wires, or null: x, y, level. */
    int[] nearestPole(int px, int py, int r) {
        for (int d = 0; d <= r; d++) for (int y = py - d; y <= py + d; y++) for (int x = px - d; x <= px + d; x++) {
            if (Math.max(Math.abs(x - px), Math.abs(y - py)) != d) continue;
            for (int z = 1; z <= 3; z++) { int[] t = tilesAt(x, y, z); if (t != null) for (int id : t) if (poleKind(names.get(id)) != null) return new int[]{x, y, z}; }
        }
        return null;
    }
    /** The roof's height under a point, for standing on it. */
    float roofAt(float x, float z, float fallback) {
        float gx = x - 0.5f, gz = z - 0.5f;
        int ix = (int) Math.floor(gx), iz = (int) Math.floor(gz);
        float kx = gx - ix, kz = gz - iz, sum = 0f, wt = 0f;
        float[][] c = {{0, 0, (1 - kx) * (1 - kz)}, {1, 0, kx * (1 - kz)}, {0, 1, (1 - kx) * kz}, {1, 1, kx * kz}};
        for (float[] q : c) { Float h = roofTop.get(corner(ix + (int) q[0], iz + (int) q[1], 0)); if (h != null) { sum += h * q[2]; wt += q[2]; } }
        return wt < 0.05f ? fallback : sum / wt;
    }
    /** A building's trim colour: from the game's own trim pictures around it, white if it has none. */
    private float[] trimOf(List<Integer> members, int W, int ox, int oy, int z) {
        Map<String, Integer> n = new HashMap<>();
        for (int c : members) for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) for (int zz = z; zz <= Math.min(z + 2, LEVELS - 1); zz++) {
            int[] t = tilesAt(ox + c % W + a, oy + c / W + b, zz);
            if (t != null) for (int id : t) if (names.get(id).startsWith("roofs_accents")) n.merge(names.get(id), 1, Integer::sum);
        }
        return trimFrom(n);
    }
    private float[] trimFrom(Map<String, Integer> n) {
        String best = null; int most = 0;
        for (var e : n.entrySet()) if (e.getValue() > most && artColor.containsKey(e.getKey())) { most = e.getValue(); best = e.getKey(); }
        return best == null ? new float[]{0.84f, 0.83f, 0.8f} : artColor.get(best);
    }
    private static final float FASCIA = 0.15f;
    /** One edge of a roof tile that nothing carries on from: wall from the eaves up to the slope where it has risen, and a fascia board along it. */
    private void roofEdge(GeometryBuilder g, float ax, float ha, float az, float bx, float hb, float bz, int tileX, int tileY, int z, boolean alongX, float nx, float nz, float[] trim, float lit) {
        float eave = z * H;
        if (Math.max(ha, hb) > eave + 0.02f) {
            cairn.frame.TexInfo wt = wallPicture(tileX, tileY, z - 1, alongX);
            g.layer(0).light(lit, lit, lit);
            if (wt != null) g.color(1, 1, 1).project(wt, tileX, tileY, eave);
            else g.untextured().color(trim[0] * 0.8f, trim[1] * 0.8f, trim[2] * 0.8f);
            g.quad(ax, eave, az, bx, eave, bz, bx, Math.max(hb, eave), bz, ax, Math.max(ha, eave), az, nx, 0, nz);
        }
        float o = 0.025f;
        g.layer(0).untextured().color(trim[0], trim[1], trim[2]).light(lit, lit, lit);
        g.quad(ax + nx * o, ha - FASCIA, az + nz * o, bx + nx * o, hb - FASCIA, bz + nz * o, bx + nx * o, hb + 0.02f, bz + nz * o, ax + nx * o, ha + 0.02f, az + nz * o, nx, 0, nz);
        g.quad(ax - nx * 0.02f, ha + 0.02f, az - nz * 0.02f, bx - nx * 0.02f, hb + 0.02f, bz - nz * 0.02f, bx + nx * o, hb + 0.02f, bz + nz * o, ax + nx * o, ha + 0.02f, az + nz * o, 0, 1, 0);
    }
    /** The outside wall picture nearest a spot on a floor, for walls running along x or along y. */
    private cairn.frame.TexInfo wallPicture(int x, int y, int z, boolean alongX) {
        int want = alongX ? WALL_N : WALL_W;
        for (int r = 0; r <= 4; r++) for (int b = -r; b <= r; b++) for (int a = -r; a <= r; a++) {
            if (Math.max(Math.abs(a), Math.abs(b)) != r) continue;
            int[] t = tilesAt(x + a, y + b, z);
            if (t != null) for (int id : t) if ((flags[id] & want) != 0 && names.get(id).startsWith("walls_exterior") && !names.get(id).startsWith("walls_exterior_roofs") && tex[id] != null) return tex[id];
        }
        return null;
    }
    /** The building's outside wall picture, one for walls along x and one for walls along y. */
    private String[] outsideWalls(List<Integer> members, int W, int ox, int oy, int z) {
        Map<String, Integer> n = new HashMap<>(), w = new HashMap<>();
        for (int c : members) for (int a = 0; a <= 1; a++) for (int b = 0; b <= 1; b++) {
            int[] t = tilesAt(ox + c % W + a, oy + c / W + b, z);
            if (t != null) for (int id : t) {
                String nm = names.get(id);
                if (!nm.startsWith("walls_exterior") || nm.startsWith("walls_exterior_roofs")) continue;
                if ((flags[id] & WALL_N) != 0) n.merge(nm, 1, Integer::sum);
                if ((flags[id] & WALL_W) != 0) w.merge(nm, 1, Integer::sum);
            }
        }
        String[] out = new String[2];
        int bn = 0, bw = 0;
        for (var e : n.entrySet()) if (e.getValue() > bn) { bn = e.getValue(); out[0] = e.getKey(); }
        for (var e : w.entrySet()) if (e.getValue() > bw) { bw = e.getValue(); out[1] = e.getKey(); }
        return out;
    }
    /** The triangular walls at the ends of a whole roof, wearing the building's own wall, a floor's height of picture at a time. */
    private void gableWalls(GeometryBuilder g, List<float[]> gables, int bx, int by, int z, float[] wall, String[] art, float lit) {
        float base = z * H;
        for (float[] gb : gables) {
            boolean alongZ = gb[0] == gb[2];     // this wall runs north-south, across a ridge running east-west
            float a0 = alongZ ? gb[1] : gb[0], a1 = alongZ ? gb[3] : gb[2], fixed = alongZ ? gb[0] : gb[1], span = a1 - a0, slope = gb[4] / Math.max(0.01f, span * 0.5f);
            String sprite = art[alongZ ? 1 : 0];
            Integer sid = sprite == null ? null : nameId.get(sprite);
            cairn.frame.TexInfo tx = sid == null || sid >= tex.length ? null : tex[sid];
            for (float a = a0; a < a1 - 1e-3f; a += 0.5f) {
                float b = a + 0.5f;
                float hA = Math.min(a - a0, a1 - a) * slope, hB = Math.min(b - a0, a1 - b) * slope;
                int tile = (int) Math.floor(a);
                for (int band = 0; band * H < Math.max(hA, hB); band++) {
                    float y0 = base + band * H, topA = Math.min(hA, (band + 1) * H) + base, topB = Math.min(hB, (band + 1) * H) + base;
                    if (topA < y0) topA = y0;
                    if (topB < y0) topB = y0;
                    g.layer(0).light(lit, lit, lit);
                    if (tx != null) { g.color(1, 1, 1); if (alongZ) g.project(tx, bx + (int) fixed, by + tile, y0); else g.project(tx, bx + tile, by + (int) fixed, y0); }
                    else g.untextured().color(wall[0] * 0.8f, wall[1] * 0.8f, wall[2] * 0.8f);
                    if (alongZ) g.quad(bx + fixed, y0, by + a, bx + fixed, y0, by + b, bx + fixed, topB, by + b, bx + fixed, topA, by + a, gb[5], 0, 0);
                    else g.quad(bx + a, y0, by + fixed, bx + b, y0, by + fixed, bx + b, topB, by + fixed, bx + a, topA, by + fixed, 0, 0, gb[6]);
                }
            }
        }
        g.untextured().color(1, 1, 1);
    }
    private static final class RoofWing { int x0, z0, x1, z1; boolean alongX; float extLo, extHi; boolean joinLo, joinHi; }
    /** The roof's height field: wings of the footprint, each with its ridge the way the game's gables and slopes say. */
    private cairn.frame.RoofMesh.Shape wholeShape(boolean[][] t, int bx, int by, int z, cairn.frame.RoofMesh.Style st) {
        int h = t.length, w = t[0].length, filled = 0;
        for (boolean[] row : t) for (boolean b : row) if (b) filled++;
        // a nearly rectangular building is one roof, not a roof for each corner of its floor plan
        if (filled >= w * h * 0.75f) { t = new boolean[h][w]; for (boolean[] row : t) java.util.Arrays.fill(row, true); }
        boolean[][] left = new boolean[h][];
        for (int j = 0; j < h; j++) left[j] = t[j].clone();
        List<RoofWing> wings = new ArrayList<>();
        while (wings.size() < 24) {
            int[] r = biggestRect(left);
            if (r == null) break;
            RoofWing wg = new RoofWing();
            wg.x0 = r[0]; wg.z0 = r[1]; wg.x1 = r[0] + r[2]; wg.z1 = r[1] + r[3];
            for (int y = wg.z0; y < wg.z1; y++) for (int x = wg.x0; x < wg.x1; x++) left[y][x] = false;
            wings.add(wg);
        }
        if (wings.isEmpty()) return null;
        for (RoofWing wg : wings) {
            int wx = wg.x1 - wg.x0, wz = wg.z1 - wg.z0, alongX = 0, alongZ = 0;
            for (int y = wg.z0 - 1; y <= wg.z1; y++) for (int x = wg.x0 - 1; x <= wg.x1; x++) for (int zz = z; zz <= Math.min(z + 2, LEVELS - 1); zz++) {
                int[] tl = tilesAt(bx + x, by + y, zz);
                if (tl == null) continue;
                for (int id : tl) {
                    // a gable wall stands across the ridge: the strongest sign there is
                    if ((flags[id] & GABLE) != 0) { if ((flags[id] & WALL_W) != 0) alongX += 6; if ((flags[id] & WALL_N) != 0) alongZ += 6; continue; }
                    if ((flags[id] & ROOF) == 0 || names.get(id).startsWith("roofs_accents")) continue;
                    RoofFit f = roofFit(names.get(id));
                    if (f == null || f.score() < ROOF_GOOD) continue;
                    if (f.dir() == 'N' || f.dir() == 'S') alongX++;
                    else if (f.dir() == 'E' || f.dir() == 'W') alongZ++;
                }
            }
            wg.alongX = alongX == alongZ ? wx >= wz : alongX > alongZ;
            float half = (wg.alongX ? wz : wx) * 0.5f;
            wg.extLo = wingRun(t, wg, false, half); wg.extHi = wingRun(t, wg, true, half);
            wg.joinLo = wg.extLo > 0; wg.joinHi = wg.extHi > 0;
        }
        int gw = (w + 2) * 2 + 1, gh = (h + 2) * 2 + 1;
        float[] d = new float[gw * gh], centre = new float[(gw - 1) * (gh - 1)];
        for (int j = 0; j < gh; j++) for (int i = 0; i < gw; i++) d[j * gw + i] = wingsAt(wings, i * 0.5f - 1f, j * 0.5f - 1f);
        for (int j = 0; j < gh - 1; j++) for (int i = 0; i < gw - 1; i++) centre[j * (gw - 1) + i] = wingsAt(wings, i * 0.5f - 0.75f, j * 0.5f - 0.75f);
        List<float[]> gables = new ArrayList<>();
        for (RoofWing wg : wings) {
            float span = wg.alongX ? wg.z1 - wg.z0 : wg.x1 - wg.x0, rise = Math.min(span * 0.5f * st.slope(), st.maxRise());
            if (wg.alongX) {
                if (!wg.joinLo) gables.add(new float[]{wg.x0, wg.z0, wg.x0, wg.z1, rise, -1, 0});
                if (!wg.joinHi) gables.add(new float[]{wg.x1, wg.z0, wg.x1, wg.z1, rise, 1, 0});
            } else {
                if (!wg.joinLo) gables.add(new float[]{wg.x0, wg.z0, wg.x1, wg.z0, rise, 0, -1});
                if (!wg.joinHi) gables.add(new float[]{wg.x0, wg.z1, wg.x1, wg.z1, rise, 0, 1});
            }
        }
        lastGables = gables;
        return new cairn.frame.RoofMesh.Shape(w, h, d, centre, new ArrayList<>());
    }
    private static float wingsAt(List<RoofWing> wings, float x, float z) {
        float best = Float.NaN;
        for (RoofWing wg : wings) {
            float a = wg.alongX ? x : z, c = wg.alongX ? z : x;
            float a0 = wg.alongX ? wg.x0 : wg.z0, a1 = wg.alongX ? wg.x1 : wg.z1, c0 = wg.alongX ? wg.z0 : wg.x0, c1 = wg.alongX ? wg.z1 : wg.x1;
            float lo = a0 - (wg.joinLo ? wg.extLo : 0f), hi = a1 + (wg.joinHi ? wg.extHi : 0f);
            if (c < c0 - 1e-4f || c > c1 + 1e-4f || a < lo - 1e-4f || a > hi + 1e-4f) continue;
            float v = Math.min(c - c0, c1 - c);
            if (Float.isNaN(best) || v > best) best = v;
        }
        return best;
    }
    private static float wingRun(boolean[][] t, RoofWing wg, boolean high, float max) {
        int steps = 0;
        for (int k = 0; k < (int) Math.ceil(max); k++) {
            int covered = 0, total = 0;
            if (wg.alongX) { int x = high ? wg.x1 + k : wg.x0 - 1 - k; for (int z = wg.z0; z < wg.z1; z++) { total++; if (z >= 0 && z < t.length && x >= 0 && x < t[0].length && t[z][x]) covered++; } }
            else { int z = high ? wg.z1 + k : wg.z0 - 1 - k; for (int x = wg.x0; x < wg.x1; x++) { total++; if (z >= 0 && z < t.length && x >= 0 && x < t[0].length && t[z][x]) covered++; } }
            if (covered * 2 < total || covered == 0) break;
            steps++;
        }
        return Math.min(steps, max);
    }
    private static int[] biggestRect(boolean[][] t) {
        int h = t.length, w = t[0].length, bestA = 0;
        int[] best = null, run = new int[w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) run[x] = t[y][x] ? run[x] + 1 : 0;
            for (int x = 0; x < w; x++) {
                int m = Integer.MAX_VALUE;
                for (int e = x; e < w && run[e] > 0; e++) {
                    m = Math.min(m, run[e]);
                    int a = m * (e - x + 1);
                    if (a > bestA) { bestA = a; best = new int[]{x, y - m + 1, e - x + 1, m}; }
                }
            }
        }
        return best;
    }
    /** One triangle of a whole roof, wearing the game's picture of the slope that faces the same way. */
    private void roofTriangle(GeometryBuilder g, Map<Character, String> dirArt, String anyArt, float[] tint, float lit, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float nx, float ny, float nz) {
        float hx = -nx, hz = -nz;
        char dir = Math.abs(hx) < 0.05f && Math.abs(hz) < 0.05f ? 'N' : Math.abs(hz) >= Math.abs(hx) ? (hz < 0 ? 'N' : 'S') : (hx > 0 ? 'E' : 'W');
        String sp = dirArt.get(dir);
        if (sp == null) sp = dirArt.get(dir == 'N' ? 'S' : dir == 'S' ? 'N' : dir == 'E' ? 'W' : 'E');
        if (sp == null) sp = dir == 'N' || dir == 'S' ? dirArt.getOrDefault('W', dirArt.get('E')) : dirArt.getOrDefault('N', dirArt.get('S'));
        if (sp == null) sp = anyArt;
        Integer sid = sp == null ? null : nameId.get(sp);
        cairn.frame.TexInfo t = sid == null ? null : tex[sid];
        RoofFit f = sp == null ? null : roofFit(sp);
        if (t == null || f == null) {
            g.untextured().color(tint[0] * 0.9f, tint[1] * 0.9f, tint[2] * 0.9f).light(lit, lit, lit);
            g.triUV(ax, ay, az, 0, 0, bx, by, bz, 0, 0, cx, cy, cz, 0, 0, nx, ny, nz);
            return;
        }
        int tx = (int) Math.floor((ax + bx + cx) / 3f), ty = (int) Math.floor((az + bz + cz) / 3f);
        g.texture(t).color(1, 1, 1).light(lit, lit, lit);
        float[] a = wholeUv(t, f, dir, ax - tx, az - ty), b = wholeUv(t, f, dir, bx - tx, bz - ty), c = wholeUv(t, f, dir, cx - tx, cz - ty);
        g.triUV(ax, ay, az, a[0], a[1], bx, by, bz, b[0], b[1], cx, cy, cz, c[0], c[1], nx, ny, nz);
    }
    /** Where on a slope's picture a point of a tile falls: the same spot along it and up it, whichever way the picture itself faces. */
    private float[] wholeUv(cairn.frame.TexInfo t, RoofFit f, char dir, float lx, float ly) {
        float sd, up;
        switch (dir) {
            case 'S' -> { up = ly; sd = 1 - lx; }
            case 'E' -> { up = lx; sd = ly; }
            case 'W' -> { up = 1 - lx; sd = 1 - ly; }
            default -> { up = 1 - ly; sd = lx; }
        }
        sd = Math.max(0.02f, Math.min(0.98f, sd)); up = Math.max(0.02f, Math.min(0.98f, up));
        float pu, pv;
        switch (f.dir()) {
            case 'S' -> { pu = 1 - sd; pv = up; }
            case 'E' -> { pu = up; pv = sd; }
            case 'W' -> { pu = 1 - up; pv = 1 - sd; }
            default -> { pu = sd; pv = 1 - up; }
        }
        float h = (f.base() + f.rise() * up) * H;
        return new float[]{t.s(t.px(pu, pv)), t.t(t.py(pu, pv, h, H))};
    }

    /** Whole roofs over each connected block of rooms that has nothing above it. */
    private void roofs(GeometryBuilder g, int px, int py, int R, float lit, boolean hideUpper) {
        if (shingles == null || hideUpper) return;
        int margin = 14, S = R + margin, W = 2 * S + 1;
        float[] l = {lit, lit, lit};
        for (int z = 0; z < LEVELS - 1; z++) {
            boolean[] top = new boolean[W * W];
            boolean any = false;
            for (int j = 0; j < W; j++) for (int i = 0; i < W; i++) {
                int x = px - S + i, y = py - S + j;
                if (room(x, y, z) && !room(x, y, z + 1) && !flatRoofOver(x, y, z)) { top[j * W + i] = true; any = true; }
            }
            if (!any) continue;
            boolean[] seen = new boolean[W * W];
            int[] stack = new int[W * W];
            for (int s0 = 0; s0 < W * W; s0++) {
                if (!top[s0] || seen[s0]) continue;
                int sp = 0, minI = W, minJ = W, maxI = 0, maxJ = 0;
                List<Integer> members = new ArrayList<>();
                stack[sp++] = s0; seen[s0] = true;
                while (sp > 0) {
                    int c = stack[--sp];
                    members.add(c);
                    int i = c % W, j = c / W;
                    minI = Math.min(minI, i); maxI = Math.max(maxI, i); minJ = Math.min(minJ, j); maxJ = Math.max(maxJ, j);
                    int[] nb = {i > 0 ? c - 1 : -1, i < W - 1 ? c + 1 : -1, j > 0 ? c - W : -1, j < W - 1 ? c + W : -1};
                    for (int n : nb) if (n >= 0 && top[n] && !seen[n]) { seen[n] = true; stack[sp++] = n; }
                }
                if (members.size() < 4 || minI == 0 || minJ == 0 || maxI == W - 1 || maxJ == W - 1) continue;   // cut off at the edge
                int cx = (minI + maxI) / 2, cy = (minJ + maxJ) / 2;
                if (Math.abs(cx - S) > R + 2 || Math.abs(cy - S) > R + 2) continue;
                boolean[][] mask = new boolean[maxJ - minJ + 1][maxI - minI + 1];
                for (int c : members) mask[c / W - minJ][c % W - minI] = true;
                int h = (px - S + minI) * 31 + (py - S + minJ) * 17;
                float[][] tints = {{0.42f, 0.25f, 0.2f}, {0.3f, 0.3f, 0.33f}, {0.34f, 0.3f, 0.26f}, {0.45f, 0.22f, 0.18f}};
                float[] roofTint = commonColor(members, W, px - S, py - S, z + 1, ROOF, 1.6f, tints[Math.floorMod(h, 4)]);
                float[] wallTint = commonColor(members, W, px - S, py - S, z, WALL_N | WALL_W, 1f, new float[]{0.7f, 0.66f, 0.58f});
                roofsDrawn++;
                try {
                    cairn.frame.RoofMesh.build(g, mask, px - S + minI, py - S + minJ, (z + 1) * H, cairn.frame.RoofMesh.Style.house(), shingles,
                            roofTint, wallTint, l);
                } catch (RuntimeException e) {
                    System.out.println("roof skipped: " + e);
                }
            }
        }
    }
}

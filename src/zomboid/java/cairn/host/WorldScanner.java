/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.asset.AssetRegistry;
import cairn.frame.ActorList;
import cairn.frame.BoundObject;
import cairn.frame.FrameSnapshot;
import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
import cairn.frame.TexInfo;
import cairn.view.CameraRig;
import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.animals.IsoAnimal;
import zombie.core.Core;
import zombie.core.properties.PropertyContainer;
import zombie.core.textures.ColorInfo;
import zombie.core.textures.Texture;
import zombie.iso.IsoCell;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.sprite.IsoSprite;
import zombie.iso.sprite.IsoSpriteInstance;
import zombie.vehicles.BaseVehicle;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads the game world around the camera character into render-ready data. Main thread only;
 * this class (with CairnHost) is the only place that touches game world objects.
 *
 * Every surface is textured with the game's own tile art by iso projection (see
 * {@link GeometryBuilder}). Shapes:
 *  - floors: flat tile quads (+ floor overlays as decals); undersides act as ceilings
 *  - walls, door frames, window frames, fences, doors, windows: two-sided planes on the tile's
 *    north or west edge; door/window holes come from the art's transparency
 *  - roofs: sloped tiles (the game's bottom/middle/top roof pieces), slope direction from neighbours
 *  - stairs: three steps per tile following the game's stair heights
 *  - trees and plants: crossed billboards
 *  - other props: a volume fitted to the sprite's outline (SpriteFit), painted by projection
 *
 * Static geometry is rebuilt when the character changes tile or every few frames, spread over
 * several frames (see {@link #statics}).
 */
public final class WorldScanner {

    private static final float H = CameraRig.LEVEL_HEIGHT;
    private static final float EDGE_INSET = 0.06f;   // half a wall: the frames around doors and windows stand just proud of it
    private static final int REBUILD_EVERY_FRAMES = 12;
    private static final int OUTDOOR_STEP = 3;
    private static final long IDLE_REBUILD_MS = 3000;
    /** The game changed something in the world since the last rebuild began (a door, a smashed window, a light). */
    private static volatile boolean worldChanged = true;
    private long lastBuildMs;
    private float lastBuildTod;

    /** 8 threads or fewer (i7-3770 class): the processor is the limit, so Cairn spends less of each frame rebuilding. */
    static boolean cpuSaver() {
        return CairnSettings.flag("cpuSaver", Runtime.getRuntime().availableProcessors() <= 8);
    }

    private static float timeOfDay() {
        try { zombie.GameTime g = zombie.GameTime.getInstance(); return g == null ? 0f : g.getTimeOfDay(); }
        catch (Throwable t) { return 0f; }
    }

    /** FBORenderLevels: the game's own signal that part of the world must be drawn again. */
    public static void noteWorldChanged() { worldChanged = true; }

    /** A door was opened or shut: for a moment the world rebuilds at once and quicker, so the swing starts soon. */
    private static volatile long urgentUntil;
    static void noteDoorMoved() { urgentUntil = System.nanoTime() + 1_500_000_000L; worldChanged = true; }
    private static boolean urgent() { return System.nanoTime() < urgentUntil; }

    /** Builds (full or patched) finished so far: swinging doors wait for the one with them back in place. */
    private static volatile long builds;
    static long builds() { return builds; }

    // ------------------------------------------------------------------ chunk patches (Phase 2b)

    /** Cairn chunks (16 x 16 tiles, cx << 32 | cz) the game marked as changed since the last build. */
    private static final java.util.Set<Long> dirtyChunks = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static volatile boolean dirtyUnknown;
    /** Roofs and wires: a room group of their own, so a patch never hides them. */
    static final int KEEP_GROUP = 0x3FFFFE;

    /** FBORenderLevels.invalidateLevel / invalidateAll entry: which game chunk changed. */
    public static void noteChunkChanged(Object levels) {
        worldChanged = true;
        try {
            zombie.iso.IsoChunk c = ((zombie.iso.fboRenderChunk.FBORenderLevels) levels).getChunk();
            if (c == null) { dirtyUnknown = true; return; }
            int x0 = c.wx * 8, y0 = c.wy * 8;   // a B42 chunk is 8 x 8 squares
            for (int x = x0; x <= x0 + 7; x += 7)
                for (int y = y0; y <= y0 + 7; y += 7)
                    dirtyChunks.add(((long) Math.floorDiv(x, StaticBatch.CHUNK) << 32) | (Math.floorDiv(y, StaticBatch.CHUNK) & 0xFFFFFFFFL));
        } catch (Throwable t) {
            dirtyUnknown = true;
        }
    }

    // ------------------------------------------------------------------ light grid (light out of rebuilds)

    /**
     * The world's light as it is now against the light it was baked with, per square and level:
     * the world shader multiplies each vertex's baked light by this (setting lightGrid, default off).
     * Day and night, lamps and fog of war then follow without rebuilding the 3D world.
     */
    public record LightGrid(float[] rgb, int x0, int z0, int n, int zMin, int levels, long version) {}
    public static volatile LightGrid lightGrid;
    private static long lightGridVersion;

    public static boolean lightGridOn() { return CairnSettings.flag("lightGrid", false); }

    private float[] lgBase, lgNow;
    private boolean[] lgRebase;
    private int lgN, lgLevels, lgX0, lgY0, lgZ0, lgRow;
    private StaticBatch lgBatch;
    private boolean lgBaseline;
    private final float[] lgTmp = new float[3];

    /** One slice of the light grid pass (main thread, every frame). */
    private void lightGridStep(long budgetNanos) {
        if (!lightGridOn()) { lightGrid = null; lgBatch = null; return; }
        if (current == null || cell == null || jobActive) return;
        if (lgBatch != current) {
            // a new full batch: a new area, and its baseline is the light it was baked with
            lgBatch = current;
            lgN = 2 * jobRadius + 1; lgLevels = jobZMax - jobZMin + 1;
            lgX0 = jobTx - jobRadius; lgY0 = jobTy - jobRadius; lgZ0 = jobZMin;
            int cells = lgN * lgN * lgLevels;
            lgBase = new float[cells * 3]; lgNow = new float[cells * 3]; lgRebase = new boolean[lgN * lgN];
            lgRow = 0; lgBaseline = true;
            lightGrid = null;
        }
        if (lgRow == 0 && noFog) outdoorReference(jobTx, jobTy, jobTz);
        long start = System.nanoTime();
        int rows = lgN * lgLevels;
        while (lgRow < rows) {
            int lev = lgRow / lgN, y = lgRow % lgN;
            for (int x = 0; x < lgN; x++) {
                int i = ((lev * lgN + y) * lgN + x) * 3;
                IsoGridSquare sq = cell.getGridSquare(lgX0 + x, lgY0 + y, lgZ0 + lev);
                if (sq == null) {
                    // no square up here (open air, roofs): the level below's light
                    if (lev > 0) { int b = i - lgN * lgN * 3; lgNow[i] = lgNow[b]; lgNow[i + 1] = lgNow[b + 1]; lgNow[i + 2] = lgNow[b + 2]; }
                    else { lgNow[i] = lgNow[i + 1] = lgNow[i + 2] = 1f; }
                } else {
                    squareLight(sq, playerIndex, lgTmp);
                    lgNow[i] = lgTmp[0]; lgNow[i + 1] = lgTmp[1]; lgNow[i + 2] = lgTmp[2];
                }
                if (lgBaseline || lgRebase[y * lgN + x]) { lgBase[i] = lgNow[i]; lgBase[i + 1] = lgNow[i + 1]; lgBase[i + 2] = lgNow[i + 2]; }
            }
            lgRow++;
            if (System.nanoTime() - start >= budgetNanos) return;
        }
        // a whole pass: publish now / baked
        float[] rgb = new float[lgNow.length];
        for (int i = 0; i < rgb.length; i++) rgb[i] = Math.max(0f, Math.min(4f, (lgNow[i] + 0.05f) / (lgBase[i] + 0.05f)));
        lightGrid = new LightGrid(rgb, lgX0, lgY0, lgN, lgZ0, lgLevels, ++lightGridVersion);
        lgRow = 0;
        lgBaseline = false;
        java.util.Arrays.fill(lgRebase, false);
    }

    /** A patch baked these chunks just now: their baseline is taken again. */
    private void lightGridRebase(long[] keys) {
        if (lgRebase == null || lgBatch != current) return;
        for (long k : keys) {
            int cx = (int) (k >> 32), cz = (int) (long) k;
            for (int y = cz * 16; y < cz * 16 + 16; y++)
                for (int x = cx * 16; x < cx * 16 + 16; x++) {
                    int gx = x - lgX0, gy = y - lgY0;
                    if (gx >= 0 && gy >= 0 && gx < lgN && gy < lgN) lgRebase[gy * lgN + gx] = true;
                }
        }
    }

    /** Patches need the Odin world draw (setting chunkPatch, default off) and no nature add-on. */
    private static boolean patchMode() {
        return CairnSettings.flag("chunkPatch", false) && cairn.render.NativeWorld.wanted() && cairn.api.CairnNature.nature() == null;
    }

    private static int packChunk(int cx, int cz) { return ((cx & 0x7FF) << 11) | (cz & 0x7FF); }

    /**
     * Rescans only the changed chunks (plus every chunk of a room that reaches into them) into a
     * batch of their own for Odin to lay over the full one. False = do a full rebuild instead.
     * Left as they were until the next full rebuild: lamps, pack models, rain cover, wires, roofs.
     */
    private boolean tryPatch(AssetRegistry assets) {
        if (dirtyUnknown || current == null || jobActive || patchActive || cell == null) return false;
        if (cairn.render.NativeWorld.slabs() >= 24) return false;
        java.util.Set<Long> set = new java.util.HashSet<>(dirtyChunks);
        dirtyChunks.removeAll(set);
        if (set.isEmpty()) return false;
        int r = jobRadius;
        int ax0 = jobTx - r, ax1 = jobTx + r, ay0 = jobTy - r, ay1 = jobTy + r;
        set.removeIf(k -> {
            int cx = (int) (k >> 32), cz = (int) (long) k;
            return cx * 16 + 15 < ax0 || cx * 16 > ax1 || cz * 16 + 15 < ay0 || cz * 16 > ay1;
        });
        if (set.isEmpty()) { worldChanged = false; return true; }    // outside the 3D world
        // rooms reaching into a changed chunk: their whole extent, and the room hidden below
        java.util.Set<Integer> groups = new java.util.HashSet<>();
        for (int pass = 0; pass < 3; pass++) {
            boolean grew = false;
            for (StaticBatch.Section sc : current.sections) {
                int ch = sc.chunk();
                if (ch >= 0 || ch == -KEEP_GROUP || groups.contains(-ch) || sc.box() == null) continue;
                float[] b = sc.box();
                int bx0 = Math.floorDiv((int) Math.floor(b[0]), 16), bx1 = Math.floorDiv((int) Math.floor(b[3]), 16);
                int bz0 = Math.floorDiv((int) Math.floor(b[2]), 16), bz1 = Math.floorDiv((int) Math.floor(b[5]), 16);
                boolean touches = false;
                for (int cx = bx0; cx <= bx1 && !touches; cx++)
                    for (int cz = bz0; cz <= bz1 && !touches; cz++)
                        touches = set.contains(((long) cx << 32) | (cz & 0xFFFFFFFFL));
                if (!touches) continue;
                groups.add(-ch);
                for (int cx = bx0; cx <= bx1; cx++)
                    for (int cz = bz0; cz <= bz1; cz++)
                        grew |= set.add(((long) cx << 32) | (cz & 0xFFFFFFFFL));
            }
            if (!grew) break;
        }
        if (set.size() > 12) return false;

        // the scan keeps the full build's settings (startJob ran for it); it runs over frames
        pKeys = set.stream().mapToLong(Long::longValue).toArray();
        pGroups = groups.stream().mapToInt(Integer::intValue).toArray();
        pZ = jobZMin; pK = 0; pY = Integer.MIN_VALUE;
        pBase = current;
        pNs = 0;
        keepBound = new java.util.ArrayList<>(bound);
        keepGroup = new java.util.HashMap<>(boundGroup);
        keepLamps = lampN;
        keepRooms = rooms;
        rooms = null;            // patched rooms go into their chunks (no room groups)
        geo.reset();
        undersides.clear();
        patchActive = true;
        worldChanged = false;
        framesSinceBuild = 0;
        return true;
    }

    // a patch scan in progress
    private boolean patchActive;
    private long[] pKeys;
    private int[] pGroups;
    private int pZ, pK, pY;
    private StaticBatch pBase;
    private long pNs;
    private java.util.List<BoundObject> keepBound;
    private java.util.Map<Long, Integer> keepGroup;
    private int keepLamps;
    private RoomCulling keepRooms;

    /** Drops a patch scan (a full build is starting, which resets the builder anyway). */
    private void abortPatch() {
        if (!patchActive) return;
        patchActive = false;
        endPatchState();
    }

    private void endPatchState() {
        bound.clear(); bound.addAll(keepBound);
        boundGroup.clear(); boundGroup.putAll(keepGroup);
        lampN = keepLamps;
        rooms = keepRooms;
        keepBound = null; keepGroup = null;
    }

    /** Scans patch rows until the time budget is used; queues the patch for Odin when done. */
    private void runPatch(long budgetNanos, AssetRegistry assets) {
        if (!patchActive) return;
        if (current != pBase) { abortPatch(); return; }
        long start = System.nanoTime();
        SpriteFit.beginFrame();
        SpriteCarve.beginFrame();
        cairn.frame.FurnitureShapes.lamps = null;
        int r = jobRadius;
        int ax0 = jobTx - r, ax1 = jobTx + r, ay0 = jobTy - r, ay1 = jobTy + r;
        try {
            while (pZ <= jobZMax) {
                boolean ceilingOnly = pZ > jobTz && jobIndoors;
                long k = pKeys[pK];
                int cx = (int) (k >> 32), cz = (int) (long) k;
                int x0 = Math.max(ax0, cx * 16), x1 = Math.min(ax1, cx * 16 + 15);
                int y0 = Math.max(ay0, cz * 16), y1 = Math.min(ay1, cz * 16 + 15);
                if (pY == Integer.MIN_VALUE) pY = y0;
                if (pY <= y1) {
                    for (int x = x0; x <= x1; x++) {
                        IsoGridSquare sq = cell.getGridSquare(x, pY, pZ);
                        if (sq == null) continue;
                        try { scanSquare(sq, x, pY, pZ, ceilingOnly, assets); }
                        catch (RuntimeException e) { if (++skippedTiles <= 20) CairnHost.log("skipped tile " + x + "," + pY + "," + pZ + ": " + e); }
                    }
                    pY++;
                }
                if (pY > y1) {
                    pY = Integer.MIN_VALUE;
                    if (++pK >= pKeys.length) { pK = 0; pZ++; }
                }
                if (pZ <= jobZMax && System.nanoTime() - start >= budgetNanos) { pNs += System.nanoTime() - start; return; }
            }
            try { undersides.emit(geo, H, 0.62f, 0.6f, 0.58f); } catch (RuntimeException e) { undersides.clear(); }
            geo.group(0);
            StaticBatch part = geo.build(version, new java.util.ArrayList<>(), jobTx + 0.5f, jobTy + 0.5f, jobRadius);
            int[] mask = new int[pKeys.length + pGroups.length];
            int i = 0;
            for (long kk : pKeys) mask[i++] = packChunk((int) (kk >> 32), (int) (long) kk);
            for (int g : pGroups) mask[i++] = -g;
            cairn.render.NativeWorld.queuePatch(current, part, mask);
            builds++;
            lightGridRebase(pKeys);
            patchActive = false;
            endPatchState();
            pNs += System.nanoTime() - start;
            cairn.render.NativeWorld.notePatchScan(pNs, pKeys.length);
        } catch (RuntimeException e) {
            CairnHost.log("chunk patch dropped: " + e);
            abortPatch();
            geo.reset();
            worldChanged = true;
            dirtyUnknown = true;    // the next build is a full one
        }
    }

    private static float buildMs;

    /** Time the main thread spends building the 3D world, smoothed (ms a frame). */
    public static float buildMs() { return buildMs; }

    static void addBuildTime(long nanos) {
        buildMs += (nanos / 1e6f - buildMs) * 0.05f;
    }
    /** ISO cutaway: walls in front of the player (toward the camera) are drawn as low stubs. */
    private static final float CUTAWAY_RADIUS = 14f;
    /** The building the player is in (iso cutaway), the level being scanned, and the cutaway option. */
    private zombie.iso.areas.IsoBuilding insideBuilding;
    private int curZ;
    private boolean cutOff;
    private static final float CUTAWAY_HEIGHT = 0.12f;

    private final GeometryBuilder geo = new GeometryBuilder(H);
    private final List<BoundObject> bound = new ArrayList<>();
    /** Perspective views: each building level's floors and furniture in a group of their own, left out when nobody can see in (RoomCulling). */
    private RoomCulling rooms;
    private final java.util.Map<Long, Integer> boundGroup = new java.util.HashMap<>();
    /** Real door slabs (from the standalone engine): closed doors with thickness and a handle, open ones swung along the other edge. */
    private boolean doorSlabs;
    private final Vector3f tmpVec = new Vector3f();
    private final Map<Texture, TexInfo> texCache = new IdentityHashMap<>();
    private final LooseTextures loose = new LooseTextures();
    private final SpriteTints tints = new SpriteTints();
    private final Furnishing furnishing = new Furnishing(geo, loose, tints);
    private final Roofs roofs = new Roofs(loose, tints);
    {
        roofs.services(new Roofs.Services() {
            public float[] light(int x, int y, int z) { return WorldScanner.this.light(x, y, z); }
            public TexInfo art(String sprite) { return texOf(zombie.iso.sprite.IsoSpriteManager.instance.getSprite(sprite)); }
            public boolean opaque(String sprite, int px, int py) {
                IsoSprite sp = zombie.iso.sprite.IsoSpriteManager.instance.getSprite(sprite);
                Texture t = sp == null ? null : sp.getTextureForCurrentFrame(IsoDirections.N);
                if (t == null) return false;
                try { return t.isMaskSet(px, py); } catch (RuntimeException e) { return false; }
            }
        });
    }
    private static final VanillaRoofs BUILTIN_VANILLA_ROOFS = new VanillaRoofs();
    private boolean furniture3d = true, roofs3d = true, frames3d = true, signs3d = true, fences3d = true, hideUnassigned;
    /** No fog of war (World tab): squares out of the character's sight keep their real light. */
    private boolean noFog = true;
    /** Objects without a model get a shape carved from their picture (else the fitted box). */
    private boolean carve = true;
    private boolean water3d = true;
    /** Tiles around the player within which objects are carved (further ones keep the fitted box). */
    private static final float CARVE_RADIUS = 48f;
    /** The light of open ground the character can see this scan: what unseen open ground gets. */
    private final float[] outRef = new float[3];
    private boolean outRefSet;
    /** The light each square had when it was last in sight (packed RGB, 10 bits each, plus the scan number). */
    private final java.util.HashMap<Long, Long> seenLight = new java.util.HashMap<>();
    private int scanNo;
    /** The water surface sits this far above the floor: over the game's own water art and every decal. */
    static final float WATER_LIFT = 0.03f;

    private StaticBatch current;
    private long version;
    private int lastTileX = Integer.MIN_VALUE, lastTileY, lastTileZ, framesSinceBuild;
    private boolean lastIndoors, lastPerspective, lastCards, lastPhotoLight;
    private int lastSettings = -1;
    /** Perspective views: bushes and grass as upright cards with AtomicHD's foliage pictures. */
    private boolean cards;
    private boolean rugs = true, bushes = true, grass = true;
    private int season;
    private int lastRadius;
    private boolean cutaway;
    private float playerX, playerY;
    private IsoCell cell;
    private int playerIndex;
    private float tilePx;

    private boolean centerSet;
    private int centerX, centerY, centerZ;

    /** Build around this tile instead of the character (photo mode), or around the character again. */
    void center(boolean on, int x, int y, int z) {
        centerSet = on;
        centerX = x; centerY = y; centerZ = z;
    }

    boolean centered() { return centerSet; }
    int centerX() { return centerX; }
    int centerY() { return centerY; }

    /**
     * Photo mode: light as if you were standing there. The game darkens every square your
     * character can't see (rooms you haven't looked into are black); with this, unseen squares
     * get the light they would have: daylight outside, a dim daylight indoors, and a lit room's
     * light where the room's lights are on. Squares the game lights more brightly keep their light.
     */
    private boolean photoLight;
    private float photoDay = 1f;
    private final java.util.Set<Object> litRooms = new java.util.HashSet<>();

    /** The game's own look wanted (set by the host every frame; a change rebuilds the world). */
    private boolean vanillaWanted, vanilla, lastVanilla;
    private long lastRoofStyle;
    private long lastNature = -1;

    void vanilla(boolean on) { vanillaWanted = on; }

    void photoLight(boolean on, float day) {
        photoLight = on;
        photoDay = Math.max(0f, Math.min(1f, day));
    }

    /** A square's light: the game's, or in photo mode at least what it would be if you were there. */
    private void squareLight(IsoGridSquare q, int pi, float[] out) {
        ColorInfo li = q == null ? null : q.getLightInfo(pi);
        float r = li == null ? 0.6f : clampLight(li.r), g = li == null ? 0.6f : clampLight(li.g), b = li == null ? 0.6f : clampLight(li.b);
        if (noFog && q != null && li != null && !photoLight) {
            // The game darkens what the character can't see (the fog of war) and leaves rooms
            // never seen black. A 3D view seen from any side shows those places, and the
            // darkness jumps about as the character turns: give them their real light instead.
            long key = ((long) q.getX() & 0x3FFFFF) << 26 | ((long) q.getY() & 0x3FFFFF) << 4 | ((q.getZ() + 8) & 0xF);
            boolean see;
            try { see = q.isCanSee(pi); } catch (Throwable t) { see = true; }
            if (see) {
                long packed = ((long) scanNo << 32) | ((long) (int) (Math.min(r, 1.25f) * 800f) << 20) | ((long) (int) (Math.min(g, 1.25f) * 800f) << 10) | (int) (Math.min(b, 1.25f) * 800f);
                if (seenLight.size() < 400_000) seenLight.put(key, packed);
            } else {
                float fr = r, fg = g, fb = b;
                Long mem = seenLight.get(key);
                boolean outside = q.isOutside();
                if (outside && outRefSet) {
                    fr = Math.max(fr, outRef[0]); fg = Math.max(fg, outRef[1]); fb = Math.max(fb, outRef[2]);
                } else if (mem != null && scanNo - (int) (mem >>> 32) < 600) {
                    fr = Math.max(fr, ((mem >>> 20) & 0x3FF) / 800f);
                    fg = Math.max(fg, ((mem >>> 10) & 0x3FF) / 800f);
                    fb = Math.max(fb, (mem & 0x3FF) / 800f);
                } else {
                    float dm = 1f;
                    try { dm = q.getDarkMulti(pi); } catch (Throwable t) { }
                    if (dm > 0.05f && dm < 1f) {
                        float k = Math.min(2.5f, 1f / Math.max(dm, 0.25f));
                        fr = Math.min(1f, fr * k); fg = Math.min(1f, fg * k); fb = Math.min(1f, fb * k);
                    }
                    if (outRefSet) {
                        // a room never seen: daylight through its windows, dimmer than outside
                        fr = Math.max(fr, outRef[0] * 0.45f); fg = Math.max(fg, outRef[1] * 0.45f); fb = Math.max(fb, outRef[2] * 0.45f);
                    }
                }
                r = fr; g = fg; b = fb;
            }
        }
        if (photoLight && q != null) {
            float d = photoDay, fr, fg, fb;
            if (q.isOutside()) {
                fr = 0.16f + 0.8f * d; fg = 0.19f + 0.78f * d; fb = 0.28f + 0.68f * d;          // moonlight blue at night
            } else if (q.getRoom() != null && litRooms.contains(q.getRoom())) {
                fr = 0.9f; fg = 0.84f; fb = 0.72f;                                               // the room's lights are on
            } else {
                fr = 0.08f + 0.55f * d; fg = 0.09f + 0.53f * d; fb = 0.12f + 0.5f * d;          // daylight through the windows
            }
            r = Math.max(r, fr); g = Math.max(g, fg); b = Math.max(b, fb);
        }
        out[0] = r; out[1] = g; out[2] = b;
    }

    /** Player's own view turned (split screen): rebuild with the new cutaway at once. */
    void invalidate() { lastSettings = -1; }

    void reset() {
        current = null;
        jobActive = false;
        growPending = false;
        geo.reset();
        undersides.clear();
        lastTileX = Integer.MIN_VALUE;
        texCache.clear();
        loose.reset();
        roofs.reset();
        ModFiles.reset();
        SpriteFit.reset();
        SpriteCarve.reset();
    }

    /**
     * The game left its world (back to the main menu): drop every reference into it, so the old
     * map, its rooms and buildings can be freed before the next save loads.
     */
    void forgetWorld() {
        reset();
        cell = null;
        insideBuilding = null;
        litRooms.clear();
        frontWalls.clear();
        bound.clear();
        boundGroup.clear();
        rooms = null;
        edgeUse.clear();
        seenLight.clear();
        outRefSet = false;
    }

    // ------------------------------------------------------------------ rebuilding, spread over frames

    /** A rebuild in progress: the old batch stays on screen until the new one is complete. */
    private boolean jobActive;
    private int jobTx, jobTy, jobTz, jobRadius, jobZMin, jobZMax, jobZ, jobY;
    private boolean jobIndoors;
    /** Lamps found while building (x, y, z, radius, r, g, b, 0). */
    private float[] lampBuf = new float[64];
    private int lampN;
    private boolean nightLights = true;
    /** Experiments: objects without a model shaped in two parts with their art on every side; wires between pole tops. */
    private boolean artShapes, poleWires;
    private int packGeneration = -1;
    private final cairn.frame.FurnitureShapes.LampSink lampSink = this::addLamp;

    /**
     * Fills the static part of the snapshot, rebuilding it when due.
     *
     * Walking from tile to tile (and the regular refresh) rebuilds in slices of a few milliseconds
     * per frame while the previous world stays on screen, so walking doesn't stutter. Changes that
     * must show at once (first build, changing floor, going in or out, settings) build in one go.
     */
    StaticBatch statics(IsoCell cell, IsoGameCharacter who, int playerIndex, int radius, boolean showUpperFloors,
                        boolean foliageCards, AssetRegistry assets) {
        geo.lift = HillsLook.on() ? HillsLook::at : null;   // experimental hills: raise the drawn ground
        lightGridStep(1_000_000L);
        int tx = (int) Math.floor(who.getX()), ty = (int) Math.floor(who.getY()), tz = (int) Math.floor(who.getZ());
        IsoGridSquare here = who.getCurrentSquare();
        if (centerSet) {
            // photo mode (experimental): the world around the camera instead of the character
            tx = centerX; ty = centerY; tz = centerZ;
            here = cell.getGridSquare(tx, ty, tz);
        }
        boolean indoors = !centerSet && here != null && !here.isOutside();
        boolean structural = current == null || tz != lastTileZ || indoors != lastIndoors || photoLight != lastPhotoLight
                || radius != lastRadius || showUpperFloors != lastPerspective
                || foliageCards != lastCards || CairnSettings.version() != lastSettings || vanillaWanted != lastVanilla || cairn.api.CairnRoofs.version() != lastRoofStyle
                || cairn.api.CairnNature.version() != lastNature;
        boolean smooth = CairnSettings.flag("smoothRebuild", true);
        // CPU saver (4-core / 8-thread processors like the i7-3770, where the processor limits the frame):
        // smaller rebuild slices and fewer outdoor rebuilds by default; your own settings still win
        boolean oldCpu = cpuSaver();
        float budgetMs = CairnSettings.number("rebuildBudgetMs", oldCpu ? 2.5f : 4f, 1f, 20f);
        // adaptive: when the last frame was already slow, give the rebuild less of this one (fewer hitches)
        if (CairnSettings.flag("adaptiveRebuild", true)) {
            float f = FrameStats.lastMs();
            if (f > 25f) budgetMs = Math.min(budgetMs, 1f);
            else if (f > 18f) budgetMs = Math.min(budgetMs, 2f);
        }
        long budget = smooth ? (long) (budgetMs * 1_000_000L) : Long.MAX_VALUE;

        if (patchActive && !structural) {
            runPatch(budget, assets);
            if (patchActive) return current;
        }
        if (structural) {
            cairn.api.CairnNature.clearTrees();
            jobActive = false;
            growing = false;
            boolean first = current == null;
            if (first && smooth && radius > QUICK_RADIUS) {
                // 3D just came on: the area around the player at once, the rest over the next frames
                // (the small world stays on screen until the next ring is complete); everything of
                // a ring, its roofs too, is built to the ring's own radius
                startJob(cell, who, here, indoors, tx, ty, tz, playerIndex, QUICK_RADIUS, showUpperFloors, foliageCards);
                lastRadius = radius;
                runJob(Long.MAX_VALUE, assets);
                growPending = true;
                lastGrown = QUICK_RADIUS;
                return current;
            }
            startJob(cell, who, here, indoors, tx, ty, tz, playerIndex, radius, showUpperFloors, foliageCards);
            growPending = false;
            runJob(Long.MAX_VALUE, assets);
            return current;
        }
        if (growPending && !jobActive) {
            // the world grows ring by ring, each shown as soon as it is complete
            int next = radius;
            for (int g : GROW_STEPS) if (g > lastGrown && g < radius) { next = g; break; }
            growPending = next < radius;
            lastGrown = next;
            startJob(cell, who, here, indoors, tx, ty, tz, playerIndex, next, showUpperFloors, foliageCards);
            lastRadius = radius;
            growing = true;
            runJob(Math.max(budget, GROW_BUDGET), assets);
            return current;
        }
        if (jobActive && growing) {
            runJob(Math.max(budget, GROW_BUDGET), assets);
            if (!jobActive) growing = false;
            return current;
        }
        if (jobActive) {
            runJob(urgent() ? Math.max(budget, GROW_BUDGET) : budget, assets);
            return current;
        }
        // Out of doors the far edge of the world can lag a few tiles; indoors the cut-away follows every step.
        // the iso world is built with a margin past the screen edge (CairnHost "isoFitRadius"), so outdoors it can
        // lag several tiles before anything visible changes: fewer full rebuilds while you run
        int outStep = (int) CairnSettings.number("rebuildStepOutdoor", oldCpu ? 11f : 8f, OUTDOOR_STEP, 16f);
        int step = indoors || !CairnSettings.flag("calmRebuild", true) ? 1 : outStep;
        boolean moved = Math.abs(tx - lastTileX) >= step || Math.abs(ty - lastTileY) >= step;
        int every = smooth ? REBUILD_EVERY_FRAMES * 2 : REBUILD_EVERY_FRAMES;
        framesSinceBuild++;
        if (!moved) {
            if (CairnSettings.flag("calmRebuild", true)) {
                // standing still: only when the game says something changed, and now and then for the light
                boolean changed = worldChanged && (framesSinceBuild >= every || urgent());
                long idle = System.currentTimeMillis() - lastBuildMs;
                if (!changed && idle < (lightGridOn() && lightGrid != null ? 60_000L : IDLE_REBUILD_MS)) return current;
                // CPU saver: standing still, the area is only rebuilt for the light when the day's light has
                // moved (a tenth of a game hour) or every 20 s at most - not every 3 s
                if (!changed && CairnSettings.flag("idleLightOnly", true) && idle < 20_000L
                        && Math.abs(timeOfDay() - lastBuildTod) < 0.1f) return current;
            } else if (framesSinceBuild < every && !(worldChanged && urgent())) {
                return current;
            }
        }
        // only a few chunks changed: rescan just those (Odin lays them over the full batch)
        if (!moved && worldChanged && patchMode() && tryPatch(assets)) { runPatch(budget, assets); return current; }
        startJob(cell, who, here, indoors, tx, ty, tz, playerIndex, radius, showUpperFloors, foliageCards);
        runJob(urgent() ? Math.max(budget, GROW_BUDGET) : budget, assets);
        return current;
    }

    private void startJob(IsoCell cell, IsoGameCharacter who, IsoGridSquare here, boolean indoors, int tx, int ty, int tz,
                          int playerIndex, int radius, boolean showUpperFloors, boolean foliageCards) {
        abortPatch();
        framesSinceBuild = 0;
        worldChanged = false;
        dirtyChunks.clear();
        dirtyUnknown = false;
        lastBuildMs = System.currentTimeMillis();
        lastBuildTod = timeOfDay();
        lastTileX = tx; lastTileY = ty; lastTileZ = tz; lastIndoors = indoors; lastRadius = radius; lastPhotoLight = photoLight;
        lastPerspective = showUpperFloors;
        lastCards = foliageCards;
        lastSettings = CairnSettings.version();
        if (vanillaWanted != lastVanilla) { texCache.clear(); loose.reset(); }   // texture-pack art in or out
        lastVanilla = vanillaWanted;
        lastRoofStyle = cairn.api.CairnRoofs.version();
        if (cairn.api.CairnNature.version() != lastNature) cairn.api.CairnNature.clearTrees();
        lastNature = cairn.api.CairnNature.version();
        vanilla = vanillaWanted;
        cutaway = !showUpperFloors;
        cutOff = "off".equals(CairnSettings.get("isoCutaway", "auto"));
        insideBuilding = indoors && here != null ? here.getBuilding() : null;
        cards = foliageCards;
        // the game's own look: its sprites on every surface, nothing of Cairn's own art
        rugs = !vanilla && CairnSettings.flag("rugs3d", true);
        boolean lookMod = LookMods.changesFoliage();   // another mod re-textures grass/bushes: show its look
        bushes = CairnSettings.flag("bushes3d", true) && !lookMod;
        grass = CairnSettings.flag("grass3d", true) && !lookMod;
        furniture3d = false;   // 1.21: the old built-in furniture is retired; model packs replace it
        // an add-on roof style (Cairn360 Vanilla Roofs) draws the roofs, in the vanilla look too
        cairn.api.RoofStyle roofStyle = CairnSettings.flag("addonRoofs", true) ? cairn.api.CairnRoofs.style() : null;
        if (roofStyle != null && vanilla && !roofStyle.vanillaLook()) roofStyle = null;
        // Cairn's whole 3D roofs in every view, the vanilla look included (wearing the game's roof art)
        roofs3d = CairnSettings.flag("roofs3d", true);
        // 1.45 (roof tickets): in the game's own look the roofs are the game's roofs in 3D - solid, the game's
        // low pitch (a third of a floor per tile), gable ends, and the building's own roof pictures unwarped onto
        // the slopes (the Vanilla Roofs style, built in). An add-on roof style still wins. ("isoGameRoofs")
        if (vanilla && roofStyle == null && CairnSettings.flag("isoGameRoofs", true)) roofStyle = BUILTIN_VANILLA_ROOFS;
        // game-look roofs in every look (one to one with the iso view, meshed in Odin) unless an add-on style is on
        if (roofStyle == null && NativeRoofs.wanted()) roofStyle = BUILTIN_VANILLA_ROOFS;
        roofs.style(roofStyle, true, vanilla);
        frames3d = !vanilla && CairnSettings.flag("frames3d", true);
        // ticket 15:40: shop signs vanished in the game's look (flat pictures inside the wall); boards there too
        signs3d = CairnSettings.flag("signs3d", true) && (!vanilla || CairnSettings.flag("isoSigns", true));
        fences3d = !vanilla && CairnSettings.flag("fences3d", true);
        hideUnassigned = CairnSettings.flag("hideUnassigned", false);
        if (TexturePacks.generation() != packGeneration) {
            // texture packs switched: pick up their files
            packGeneration = TexturePacks.generation();
            texCache.clear();
            loose.reset();
        }
        nightLights = !vanilla && CairnSettings.flag("nightLights", true);
        artShapes = CairnSettings.flag("xArtShapes", true);   // on by default since 1.19
        poleWires = CairnSettings.flag("xPoleWires", false);
        try {
            int month = zombie.GameTime.getInstance().getMonth(); // 0 = January
            season = month == 11 || month <= 1 ? 3 : month <= 4 ? 0 : month <= 7 ? 1 : 2;
        } catch (Throwable t) {
            season = 1;
        }
        playerX = who.getX(); playerY = who.getY();
        this.cell = cell;
        this.playerIndex = playerIndex;
        this.tilePx = 64f * Math.max(1, Core.tileScale);
        geo.reset();
        undersides.clear();
        mergeCeilings = CairnSettings.flag("mergeCeilings", true);
        treeCrowns = !vanilla && CairnSettings.flag("treeCrowns", true);
        // fine meshes (bevelled edges, round parts, tree crowns) near the middle of the 3D world
        if (!vanilla && CairnSettings.flag("fineMeshes", true)) geo.detailAround(tx + 0.5f, ty + 0.5f, centerSet ? 40f : DETAIL_RADIUS);
        else geo.detailNowhere();
        bound.clear();
        boundGroup.clear();
        rooms = showUpperFloors && !centerSet && RoomCulling.enabled() ? new RoomCulling() : null;
        // real door slabs in the game's own look too (1.46: a flat door picture snapping open looked wrong in 3D)
        doorSlabs = CairnSettings.flag("doorSlabs", true);
        edgeUse.clear();
        frontWalls.clear();
        matchWalls = CairnSettings.flag("matchWalls", true);
        bakedAo = CairnSettings.flag("bakedAo", false);
        curbs = CairnSettings.flag("curbs", false);
        if (!curbs || RAISED.size() > 400_000) RAISED.clear();
        lampN = 0;
        scanNo++;
        noFog = CairnSettings.flag("noFogOfWar", true);
        carve = CairnSettings.flag("carveShapes", true);
        water3d = CairnSettings.flag("water3d", true);
        if (noFog) outdoorReference(tx, ty, tz);

        // Levels: one below (basements, stair wells), the current one, and above when it makes
        // sense (outside, or perspective views where the floor above is our ceiling).
        int zMin = tz - 1;
        int zMax = indoors && !showUpperFloors ? tz : tz + (indoors ? 1 : 4);
        if (centerSet) {
            // photo mode: every floor from the basement to the rooftops, wherever the camera is
            zMin = Math.min(zMin, -1);
            zMax = Math.max(zMax, 8);
        }
        litRooms.clear();
        if (photoLight && cell.roomLights != null) {
            for (int i = 0, n = cell.roomLights.size(); i < n; i++) {
                zombie.iso.IsoRoomLight l = cell.roomLights.get(i);
                if (l != null && l.active && l.room != null) litRooms.add(l.room);
            }
        }
        if (roofs3d) {
            // Whole roofs from the buildings' floor plans. In the iso view the roof of the building
            // the player is in is cut away like the floors above.
            zombie.iso.BuildingDef inside = null;
            if (cutaway && indoors && here.getBuilding() != null) inside = here.getBuilding().getDef();
            if (patchMode()) geo.group(KEEP_GROUP);
            try {
                roofs.prepare(cell, tx, ty, zMin, zMax, radius, inside, tz, geo);
            } catch (RuntimeException e) {
                CairnHost.log("roofs skipped: " + e);
            }
            geo.group(0);
            geo.layer(0).untextured().color(1, 1, 1);
        }
        Unassigned.beginScan();
        power.clear();
        poleTops.clear();
        scanX0 = tx - radius; scanX1 = tx + radius; scanY0 = ty - radius; scanY1 = ty + radius;
        jobTx = tx; jobTy = ty; jobTz = tz; jobRadius = radius; jobIndoors = indoors;
        jobZMin = zMin; jobZMax = zMax;
        jobZ = zMin; jobY = ty - radius;
        newCover(radius);
        cairn.api.CairnNature.scanStart();
        jobActive = true;
    }

    /**
     * The light of open ground in the character's sight right now (the brighter half of what is
     * seen around them): unseen open ground gets it, so no fog of war darkens the 3D world.
     */
    private void outdoorReference(int tx, int ty, int tz) {
        float[] l = new float[3];
        java.util.ArrayList<float[]> seen = new java.util.ArrayList<>();
        boolean was = noFog;
        noFog = false;              // the game's own light, not ours
        try {
            for (int z : new int[]{tz, 0}) {
                for (int dy = -18; dy <= 18; dy += 3)
                    for (int dx = -18; dx <= 18; dx += 3) {
                        IsoGridSquare q = cell.getGridSquare(tx + dx, ty + dy, z);
                        if (q == null || !q.isOutside()) continue;
                        boolean see;
                        try { see = q.isCanSee(playerIndex); } catch (Throwable t) { see = false; }
                        if (!see) continue;
                        squareLight(q, playerIndex, l);
                        seen.add(new float[]{l[0], l[1], l[2], l[0] * 0.2126f + l[1] * 0.7152f + l[2] * 0.0722f});
                    }
                if (seen.size() >= 8) break;
            }
        } finally {
            noFog = was;
        }
        if (seen.size() < 3) return;    // keep the last one (indoors, or nothing in sight)
        seen.sort((a, b) -> Float.compare(a[3], b[3]));
        float[] m = seen.get((int) (seen.size() * 0.6f));
        // lamp-lit spots don't make the night bright: no brighter than the median by much
        float[] med = seen.get(seen.size() / 2);
        for (int i = 0; i < 3; i++) {
            float v = Math.min(m[i], med[i] * 1.15f + 0.02f);
            outRef[i] = outRefSet ? outRef[i] * 0.5f + v * 0.5f : v;
        }
        outRefSet = true;
    }

    /** Tiles around the player whose pieces get the fine mesh (bevels, rounder parts, full tree crowns). */
    static final float DETAIL_RADIUS = 20f;

    /** Tiles around the player built at once when 3D comes on (the full area follows over a few frames). */
    static final int QUICK_RADIUS = 12;
    /** The first, small world is on screen; the full-size one is to be built next. */
    private boolean growPending;
    /** While the first world grows: the radius of the ring built last, and a ring is being built. */
    private int lastGrown;
    private boolean growing;
    private static final int[] GROW_STEPS = {28, 48, 80, 120};
    /** Each frame's share while the first world grows (it's loading: the frame rate matters less). */
    private static final long GROW_BUDGET = 12_000_000L;

    /** Scans rows until the time budget is used (at least one row per call). Finishes the batch at the end. */
    private void runJob(long budgetNanos, AssetRegistry assets) {
        if (!jobActive) return;
        SpriteFit.beginFrame();
        SpriteCarve.beginFrame();
        long start = System.nanoTime();
        int r = jobRadius;
        cairn.frame.FurnitureShapes.lamps = lampSink;
        try {
            while (jobZ <= jobZMax) {
                int z = jobZ, y = jobY;
                boolean ceilingOnly = z > jobTz && jobIndoors;
                for (int x = jobTx - r; x <= jobTx + r; x++) {
                    // Square area, so the distant LOD world (which cuts out a square) joins without gaps.
                    IsoGridSquare sq = cell.getGridSquare(x, y, z);
                    if (sq == null) continue;
                    markCover(sq, x, y, z);
                    try {
                        scanSquare(sq, x, y, z, ceilingOnly, assets);
                    } catch (RuntimeException e) {
                        // One odd tile must never take the whole view down.
                        if (++skippedTiles <= 20) CairnHost.log("skipped tile " + x + "," + y + "," + z + ": " + e
                                + (skippedTiles == 20 ? " (no more of these are logged this session)" : ""));
                    }
                }
                if (++jobY > jobTy + r) { jobY = jobTy - r; jobZ++; }
                if (jobZ <= jobZMax && System.nanoTime() - start >= budgetNanos) return;
            }
        } finally {
            cairn.frame.FurnitureShapes.lamps = null;
        }
        if (patchMode()) geo.group(KEEP_GROUP);
        try { powerLines(); } catch (RuntimeException e) { CairnHost.log("power lines skipped: " + e); }
        try { poleWires(); } catch (RuntimeException e) { CairnHost.log("pole wires skipped: " + e); }
        geo.group(0);
        if (nightLights) {
            try { roomLights(); } catch (RuntimeException e) { CairnHost.log("room lights skipped: " + e); }
        }
        Unassigned.endScan();
        try { undersides.emit(geo, H, 0.62f, 0.6f, 0.58f); } catch (RuntimeException e) { CairnHost.log("ceilings skipped: " + e); undersides.clear(); }
        geo.group(0);
        StaticBatch b = geo.build(++version, bound, jobTx + 0.5f, jobTy + 0.5f, jobRadius);
        if (rooms != null && !rooms.isEmpty()) {
            b.boundGroup = new java.util.HashMap<>(boundGroup);
            b.roomData = rooms.finish();
        }
        rooms = null;
        b.dropAfterUpload = CairnSettings.flag("dropWorldCopy", true);
        b.lamps = java.util.Arrays.copyOf(lampBuf, lampN * StaticBatch.LAMP_STRIDE);
        b.cover = coverBuf;
        b.coverX0 = jobTx - jobRadius;
        b.coverZ0 = jobTy - jobRadius;
        b.coverN = 2 * jobRadius + 1;
        b.lampCount = lampN;
        current = b;
        builds++;
        cairn.api.CairnNature.scanDone();
        jobActive = false;
    }

    /** Rain cover of the job being built (see StaticBatch.cover). */
    private float[] coverBuf = new float[0];
    static final float OPEN_SKY = -1e4f;

    private void newCover(int r) {
        int n = 2 * r + 1;
        coverBuf = new float[n * n];
        java.util.Arrays.fill(coverBuf, OPEN_SKY);
    }

    /** A floor stops rain at its level; a room (not outside) has a ceiling or roof one level up. */
    private void markCover(IsoGridSquare sq, int x, int y, int z) {
        int r = jobRadius, n = 2 * r + 1;
        int i = x - (jobTx - r), j = y - (jobTy - r);
        if (i < 0 || j < 0 || i >= n || j >= n) return;
        float h = OPEN_SKY;
        try {
            if (sq.getFloor() != null) h = z * H;
            if (!sq.isOutside()) h = Math.max(h, (z + 1) * H);
        } catch (RuntimeException ignored) {
            return;
        }
        int k = j * n + i;
        if (h > coverBuf[k]) coverBuf[k] = h;
    }

    private void addLamp(float x, float y, float z, float radius, float r, float g, float b) {
        if (!nightLights) return;
        int o = lampN * StaticBatch.LAMP_STRIDE;
        if (o + StaticBatch.LAMP_STRIDE > lampBuf.length) lampBuf = java.util.Arrays.copyOf(lampBuf, lampBuf.length * 2);
        lampBuf[o] = x; lampBuf[o + 1] = y; lampBuf[o + 2] = z; lampBuf[o + 3] = radius;
        lampBuf[o + 4] = r; lampBuf[o + 5] = g; lampBuf[o + 6] = b; lampBuf[o + 7] = 0f;
        lampN++;
    }

    /** Ceiling lights of rooms that are switched on (they have no lamp model of their own). */
    private void roomLights() {
        java.util.ArrayList<zombie.iso.IsoRoomLight> list = cell.roomLights;
        if (list == null) return;
        float r2 = (jobRadius + 4f) * (jobRadius + 4f);
        for (int i = 0, n = list.size(); i < n; i++) {
            zombie.iso.IsoRoomLight l = list.get(i);
            if (l == null || !l.active) continue;
            if (l.z < jobZMin || l.z > jobZMax) continue;
            float cx = l.x + l.width * 0.5f, cy = l.y + l.height * 0.5f;
            float dx = cx - (jobTx + 0.5f), dy = cy - (jobTy + 0.5f);
            if (dx * dx + dy * dy > r2) continue;
            float reach = Math.min(12f, Math.max(l.width, l.height) * 0.6f + 2.5f);
            float lr = Math.max(0.3f, Math.min(1.2f, l.r)), lg = Math.max(0.3f, Math.min(1.2f, l.g)), lb = Math.max(0.3f, Math.min(1.2f, l.b));
            addLamp(cx, l.z * H + H - 0.35f, cy, reach, lr * 0.85f, lg * 0.8f, lb * 0.7f);
        }
    }

    // ------------------------------------------------------------------ per square

    /** Decal stack on the current square (floor overlays, rugs, flat things), 1 = first decal. */
    private int tileDecal;
    /** Upright pictures and foliage cards already on this square (each next one is offset so they never z-fight). */
    private int tileBoards, tileCards;
    /** Volumes already built on the current square. */
    private int tileProps;
    /** How many structural planes each tile edge already has (coplanar walls must not z-fight). */
    private final java.util.HashMap<Long, Integer> edgeUse = new java.util.HashMap<>();
    private static int skippedTiles;
    /** Floor undersides, merged at the end of a scan (Performance: "Merge plain ceilings"). */
    private final cairn.frame.Undersides undersides = new cairn.frame.Undersides();
    private boolean mergeCeilings = true;
    /** Trees get a full crown in the perspective views (World tab: "Full tree crowns"). */
    private boolean treeCrowns = true;

    private void scanSquare(IsoGridSquare sq, int x, int y, int z, boolean ceilingOnly, AssetRegistry assets) {
        curZ = z;
        float[] L = light(x, y, z);
        tileDecal = 1;
        tileBoards = 0;
        tileCards = 0;
        tileProps = 0;
        geo.layer(0);
        float base = z * H;

        int grp = roomGroup(sq, x, y, z);
        IsoObject floor = sq.getFloor();
        if (floor != null) {
            IsoObjectType ft = floor.getType();
            if (isRoof(ft)) {
                if (!(roofs3d && roofs.hides(x, y, z))) roof(sq, floor, x, y, z, L);
            } else {
                if (cairn.api.CairnNature.nature() != null && sq.isOutside())
                    cairn.api.CairnNature.offerGround(floor.getSpriteName(), x, y, z, base);
                // the game's light blended across tile corners (within the same room / outdoors)
                Object room = sq.getRoom();
                float[] c00 = cornerLight(x, y, z, room, L), c10 = cornerLight(x + 1, y, z, room, L);
                float[] c01 = cornerLight(x, y + 1, z, room, L), c11 = cornerLight(x + 1, y + 1, z, room, L);
                if (bakedAo) {   // contact darkening baked into the floor's corners (option bakedAo, no per-frame cost)
                    c00 = ao(c00, x, y, z); c10 = ao(c10, x + 1, y, z); c01 = ao(c01, x, y + 1, z); c11 = ao(c11, x + 1, y + 1, z);
                }
                geo.lightField(x, y, c00, c10, c01, c11);
                if (!ceilingOnly && packFloor(floor.getSpriteName(), x, y, base)) {
                    decals(floor, x, y, base);
                } else if (!ceilingOnly) {
                    TexInfo t = texOf(floor.getSprite());
                    geo.light(L[0], L[1], L[2]);
                    // curbs (option curbs): the road sits a curb's height below everything around it
                    float curb = curbs && raisedPavement(sq) ? -CURB : 0f;
                    if (curb != 0f) RAISED.add(pkey(x, y, z));
                    if (t != null) {
                        float[] tc = vanilla ? null : TexturePacks.tint(floor.getSpriteName());
                        if (tc != null) geo.color(tc[0], tc[1], tc[2]); else geo.color(1, 1, 1);
                        geo.projectFloor(t, x, y, base + curb);
                    } else {
                        geo.untextured();
                        floorColor(floor.getSpriteName(), sq.has(IsoFlagType.water));
                    }
                    boolean water = water3d && sq.has(IsoFlagType.water);
                    if (water) geo.material(GeometryBuilder.MAT_WATER);
                    // Cairn's water replaces the game's: its surface sits a little above the floor,
                    // over every flat piece of the game's water art, which is left out below.
                    geo.group(grp);
                    geo.oneSided(true).horizontal(x, y, x + 1, y + 1, base + curb + (water ? WATER_LIFT : 0.002f), true);
                    geo.oneSided(false);
                    geo.material(0);
                    if (!water) decals(floor, x, y, base + curb);
                    if (curb != 0f) curbFaces(x, y, z, base, curb, L);
                    geo.group(0);
                }
                // Underside, visible from the level below as a ceiling: collected, and merged
                // into large quads where the light is even (see Undersides).
                if (mergeCeilings) {
                    undersides.add(x, y, z, c00, c10, c01, c11);
                } else {
                    geo.untextured().color(0.62f, 0.6f, 0.58f).light(L[0], L[1], L[2]);
                    geo.oneSided(true).horizontal(x, y, x + 1, y + 1, base - 0.004f, false);
                    geo.oneSided(false);
                }
                geo.noLightField();
            }
        }
        if (ceilingOnly) return;
        try {
            // things on a lowered road (manholes, lines, cones) sit on the road
            scanObjects(sq, floor, x, y, z, curbs && raisedPavement(sq) ? base - CURB : base, L, grp, assets);
        } finally {
            geo.group(0);
        }
    }

    /** API 4: offers walls with an outdoor face (vines) and other objects (true = the add-on draws it). */
    private boolean natureObject(IsoGridSquare sq, IsoSprite spr, String name, int x, int y, int z, float base) {
        PropertyContainer pc = spr.getProperties();
        if (pc != null && (pc.has(IsoFlagType.WallN) || pc.has(IsoFlagType.WallW) || pc.has(IsoFlagType.WallNW))) {
            boolean in = !sq.isOutside();
            if (pc.has(IsoFlagType.WallN) || pc.has(IsoFlagType.WallNW)) {
                IsoGridSquare n = sq.getCell().getGridSquare(x, y - 1, z);
                boolean outN = n != null && n.isOutside();
                if (!in || outN) cairn.api.CairnNature.offerWall(name, x, y, z, base, true, !in ? 1 : -1);
            }
            if (pc.has(IsoFlagType.WallW) || pc.has(IsoFlagType.WallNW)) {
                IsoGridSquare w = sq.getCell().getGridSquare(x - 1, y, z);
                boolean outW = w != null && w.isOutside();
                if (!in || outW) cairn.api.CairnNature.offerWall(name, x, y, z, base, false, !in ? 1 : -1);
            }
            return false;                                     // Cairn still builds the wall
        }
        return cairn.api.CairnNature.offerObject(name, x, y, z, base);
    }

    private void scanObjects(IsoGridSquare sq, IsoObject floor, int x, int y, int z, float base, float[] L, int grp, AssetRegistry assets) {
        List<IsoObject> objects = sq.getObjects();
        boolean waterSq = water3d && floor != null && sq.has(IsoFlagType.water);
        for (int i = 0, n = objects.size(); i < n; i++) {
            IsoObject o = objects.get(i);
            if (o == null || o == floor) continue;
            geo.layer(0);
            geo.group(0);
            IsoSprite spr = o.getSprite();
            String name = spr == null ? null : spr.getName();

            // a nature add-on (AtomicsNature) may draw this object itself, or grow something on this wall
            if (name != null && cairn.api.CairnNature.nature() != null && natureObject(sq, spr, name, x, y, z, base)) continue;

            if (poleWires && name != null && PoleWires.of(name) != null) poleTops.add(new int[]{x, y, z, PoleWires.index(name)});
            AssetRegistry.SpriteModel sm = name == null || assets == null ? null : assets.spriteModel(name);   // model packs show in the vanilla look too
            if (sm != null) {
                long hostId = (((long) x & 0xFFFFF) << 44) | (((long) y & 0xFFFFF) << 24) | (((long) (z + 32) & 0x3F) << 18)
                        | (name.hashCode() & 0x3FFFF);
                // things the game set on top of others (on a counter, a table, a shelf) stand on them:
                // one level is 96 art pixels
                float onTop = o.getRenderYOffset() * H / 96f;
                bound.add(new BoundObject(hostId, name, sm.model(), sm.yaw(), x + 0.5f + sm.ox(), base + onTop + sm.lift(), y + 0.5f + sm.oz(), L[0], L[1], L[2], sm.scale()));
                // furniture inside goes with its room; doors, windows, walls and wall pieces stay (they're seen from outside)
                if (grp > 0 && !structural(o)) boundGroup.put(hostId, grp);
                continue;
            }

            IsoObjectType type = o.getType();
            TexInfo t = texOf(spr);
            geo.light(L[0], L[1], L[2]).color(1, 1, 1);
            float[] packTint = vanilla ? null : TexturePacks.tint(name);
            if (packTint != null) geo.color(packTint[0], packTint[1], packTint[2]);

            if (isStairs(type)) { stairs(o, type, t, x, y, base); continue; }
            if (roofs3d && Roofs.isRoofArt(o) && roofs.hidesNear(x, y, z)) continue;
            if (isRoof(type)) { roof(sq, o, x, y, z, L); continue; }
            if (o instanceof IsoTree) {
                // a nature add-on (AtomicsNature) may draw this tree itself
                String leafName = treeLeaves(o);
                if (cairn.api.CairnNature.nature() != null && cairn.api.CairnNature.offerTree(name, leafName, x, y, z, base)) continue;
                // API 5: the add-on may draw the leaf crown in 3D; Cairn then keeps only the trunk picture
                boolean ownCrown = cairn.api.CairnNature.nature() != null && cairn.api.CairnNature.offerTreeCrown(name, leafName, x, y, z, base);
                geo.material(GeometryBuilder.MAT_TREE);
                billboard(t, x, y, base, true);
                if (ownCrown) { geo.material(0); continue; }
                // the game draws a tree's leaves (and its seasonal look) as sprites attached to the trunk
                if (o.overlaySprite != null) crown(texOf(o.overlaySprite), x, y, base);
                ArrayList<IsoSpriteInstance> leaves = o.attachedAnimSprite;
                if (leaves != null)
                    for (IsoSpriteInstance si : leaves)
                        if (si != null && si.parentSprite != null) crown(texOf(si.parentSprite), x, y, base);
                geo.material(0);
                continue;
            }
            if (o instanceof IsoDoor door) {
                boolean dn = door.getNorth();
                if (DoorSwings.hidden(x, y, z, dn)) {
                    // swinging: drawn as a moving slab this frame (DoorSwings); its frame stays
                    if (frames3d && !multiTile(door, name) && inWall(sq, name, dn)) furnishing.frame(false, dn, x, y, base, L);
                    continue;
                }
                boolean cut = cutaway && (dn ? cutN(x, y) : cutW(x, y));
                // a building's door as a real slab (gates in fences keep their flat picture; cut-away walls keep the old plane)
                boolean slab = doorSlabs && !cut && inWall(sq, name, dn);
                boolean garage = isGarage(door, name);
                if (garage && door.IsOpen() && !cut) {
                    // a garage door rolls up: its panel hangs flat under the ceiling, just inside the opening
                    rolledUp(door, t, dn, x, y, base);
                } else if (garage) {
                    if (t != null) edge(t, dn, x, y, z, base, 0.02f, false);
                } else if (!door.IsOpen()) {
                    if (slab && t != null) doorSlab(t, x, y, z, base, dn ? 0 : 1, false);
                    else if (t != null) edge(t, dn, x, y, z, base, 0.012f, false);
                } else if (slab) {
                    // open: the slab stands along the edge the game draws its open picture on, hinged at the corner
                    TexInfo ot = door.getOpenSprite() != null ? texOf(door.getOpenSprite()) : t;
                    if (ot != null) doorSlab(ot, x, y, z, base, openSide(door, dn), true);
                } else if (!cut) {
                    // an open gate (or any door that isn't a slab): its open picture, on the edge the game puts it
                    TexInfo ot = door.getOpenSprite() != null ? texOf(door.getOpenSprite()) : null;
                    if (ot != null) {
                        int side = openSide(door, dn);
                        if (side == 0) edge(ot, true, x, y, z, base, 0.012f, false);
                        else if (side == 1) edge(ot, false, x, y, z, base, 0.012f, false);
                        else if (side == 2) edge(ot, true, x, y + 1, z, base, 0.012f, false);
                        else edge(ot, false, x + 1, y, z, base, 0.012f, false);
                    }
                }
                // a frame only round a single door in a building wall: garage doors, double doors and gates
                // span several tiles (a frame per tile stood posts across the opening)
                if (frames3d && !garage && !multiTile(door, name) && inWall(sq, name, door.getNorth()) && !(cutaway && (door.getNorth() ? cutN(x, y) : cutW(x, y))))
                    furnishing.frame(false, door.getNorth(), x, y, base, L);
                continue;
            }
            if (o instanceof IsoWindow w) {
                // a window goes with its wall: where the cutaway lowers the wall, the window isn't drawn
                // (it stood on its own in the room otherwise)
                if (cutaway && (w.getNorth() ? cutN(x, y) : cutW(x, y))) continue;
                if (t != null) {
                    glass = nightLights;
                    edge(t, w.getNorth(), x, y, z, base, 0.01f, false);
                    glass = false;
                }
                if (frames3d && !(cutaway && (w.getNorth() ? cutN(x, y) : cutW(x, y)))) furnishing.frame(true, w.getNorth(), x, y, base, L);
                continue;
            }

            PropertyContainer pc = o.getProperties();
            if (furniture3d && t != null && furnishing.kindOf(o) == cairn.frame.FurnitureShapes.Kind.PARASOL) {
                // the game hangs a parasol's canopy on a wall-type pole at the tile's corner
                boolean onPole = name != null && name.startsWith("walls_");
                furnishing.parasol(o, onPole ? x : x + 0.5f, onPole ? y : y + 0.5f, base, L);
                continue;
            }
            int edges = edgeMask(pc, type);
            if (edges != 0 && fences3d && t != null && isChainLink(name, pc) && chainLink(edges, t, x, y, base, L)) continue;
            if (edges != 0) {
                if (t == null) {
                    geo.untextured();
                    wallColor(name);
                }
                TexInfo backN = (edges & EDGE_N) != 0 ? outerFace(sq, name, pc, type, true, x, y, z) : null;
                TexInfo backW = (edges & EDGE_W) != 0 ? outerFace(sq, name, pc, type, false, x, y, z) : null;
                wallTint = tints.of(name);
                if ((edges & EDGE_N) != 0) edge(t, backN, true, x, y, z, base, EDGE_INSET + edgeShift(x, y, z, true), true);
                if ((edges & EDGE_W) != 0) edge(t, backW, false, x, y, z, base, EDGE_INSET + edgeShift(x, y, z, false), true);
                overlays(o, edges, x, y, z, base, backN != null, backW != null);
                continue;
            }
            if (signs3d && pc != null && t != null && isSign(spr, pc) && sign(name, pc, t, x, y, base, L)) continue;
            if (furniture3d && pc != null && furnishing.buildWall(o, pc, t, x, y, z, base, L)) continue;
            // a wall piece you gave a model in the Cairn menu goes on to that model below
            if (pc != null && isAttached(pc) && !SpriteModels.isUser(name)) {
                if (furniture3d && t != null && wallItem(name, pc, t, x, y, base, L, sideOf(pc))) continue;
                Unassigned.note(name, pc, "wall");
                if (hideUnassigned || attached(pc, t, x, y, z, base)) continue;
            }
            if (t == null) continue;
            // from here on: things standing in the square (furniture, props, rugs) go with the room
            geo.group(grp);
            SpriteModels.Entry fixed = SpriteModels.of(name);
            if (fixed != null) {
                // exact assignment from sprite_models.txt
                float el = o.getRenderYOffset() * H / 96f;
                switch (fixed.type()) {
                    case KIND -> { if (furniture3d && furnishing.build(cell, sq, o, t, x, y, z, base, el, L)) continue; }
                    case CARD -> { if (cards && bushes && card(fixed, t, x, y, base + el)) continue; }
                    case DECAL -> { decal(spr, name, t, x, y, base); continue; }
                    case BILLBOARD -> { billboard(t, x, y, base + el, false); continue; }
                    default -> { }
                }
            }
            if ((pc != null && pc.has(IsoFlagType.vegitation)) || (plantArt(name) && t.contentHeight(H) >= 0.08f)) {
                if (!(cards && foliage(name, t, x, y, base))) billboard(t, x, y, base, false);
                continue;
            }

            // Raised by the game (things standing on a counter or table): one level is 96 art pixels.
            float elev = o.getRenderYOffset() * H / 96f;
            if (furniture3d && furnishing.build(cell, sq, o, t, x, y, z, base, elev, L)) continue;

            float hgt = t.contentHeight(H);
            if (furniture3d && name != null && looseShape(o, sq, name, pc, t, x, y, base, elev, hgt, L)) continue;
            if (!(hgt < 0.08f && elev < 0.01f)) {
                // no Cairn model for this one: it would be a box painted with the sprite
                Unassigned.note(name, pc, "box");
                if (hideUnassigned) continue;
            }
            if (hgt < 0.08f && elev < 0.01f) {
                // Flat things lying on the floor: rugs, markings, debris, blood (none on water:
                // Cairn's water surface covers the game's water art).
                if (!waterSq) decal(spr, name, t, x, y, base);
            } else if (carve && shaped(spr, t, x, y, z, base, elev, L)) {
                // a shape of its own, worked out from its picture (SpriteCarve)
            } else {
                // A volume the size of the tile and as tall as the art, painted by projection.
                // Several on one tile (counter + sink + items) nest slightly so faces never coincide;
                // later objects are drawn on top in the game, so they get the outer box.
                float inset = 0.008f * Math.max(0, 3 - tileProps++);
                float half = 0.5f - inset;
                geo.project(t, x, y, base + elev);
                SpriteFit.Box fit = spr == null ? null : SpriteFit.of(spr.getTextureForCurrentFrame(IsoDirections.N), t, H);
                if (fit != null) {
                    // fitted to the sprite's own outline (same look in iso, its real size from any other angle)
                    float hx = Math.max(0.04f, (fit.u1() - fit.u0()) * 0.5f - inset), hz = Math.max(0.04f, (fit.v1() - fit.v0()) * 0.5f - inset);
                    float cxL = x + (fit.u0() + fit.u1()) * 0.5f, czL = y + (fit.v0() + fit.v1()) * 0.5f;
                    if (artShapes) {
                        // its back shows its picture: the art of the side facing the camera, turned round
                        float u0 = Math.min(fit.u0(), fit.tu0()), u1 = Math.max(fit.u1(), fit.tu1());
                        float v0 = Math.min(fit.v0(), fit.tv0()), v1 = Math.max(fit.v1(), fit.tv1());
                        geo.turnBacks(x + (u0 + u1) * 0.5f, y + (v0 + v1) * 0.5f);
                    }
                    if (fit.twoPart()) {
                        // two parts, one above the other: a post and the sign on it, a stand and its top
                        geo.box(cxL, base + elev, czL, hx, fit.split(), hz, 0, false);
                        float tx = Math.max(0.03f, (fit.tu1() - fit.tu0()) * 0.5f - inset), tz = Math.max(0.03f, (fit.tv1() - fit.tv0()) * 0.5f - inset);
                        geo.box(x + (fit.tu0() + fit.tu1()) * 0.5f, base + elev + fit.split(), y + (fit.tv0() + fit.tv1()) * 0.5f, tx,
                                Math.max(0.03f, fit.height() - fit.split()) + 0.002f * tileProps, tz, 0, true);
                    } else {
                        geo.box(cxL, base + elev, czL, hx, Math.max(0.05f, fit.height()) + 0.002f * tileProps, hz, 0, false);
                    }
                    geo.noTurn();
                } else {
                    if (artShapes) geo.turnBacks(x + 0.5f, y + 0.5f);
                    geo.box(x + 0.5f, base + elev, y + 0.5f, half, Math.max(0.05f, Math.min(hgt, H * 2.5f)) + 0.002f * tileProps, half, 0, false);
                    geo.noTurn();
                }
            }
        }
    }

    /** The game's plant tilesets that carry no vegetation flag (B42 grass, weeds, ferns, bushes). */
    private static boolean plantArt(String n) {
        return n != null && (n.startsWith("e_newgrass") || n.startsWith("d_generic") || n.startsWith("d_plants")
                || n.startsWith("f_bushes") || n.startsWith("f_flowerbed") || n.startsWith("e_newbush")
                || n.startsWith("vegetation_ornamental") || n.startsWith("vegetation_foliage"));
    }

    /**
     * An object with no model, shaped from its own picture (SpriteCarve): a flat roof piece is a
     * slab at its height, overhead cables are cables, anything else is carved out of its fitted
     * box. False: no shape (yet), the caller draws the fitted box.
     */
    private boolean shaped(IsoSprite spr, TexInfo t, int x, int y, int z, float base, float elev, float[] L) {
        if (spr == null) return false;
        float dx = x + 0.5f - playerX, dy = y + 0.5f - playerY;
        if (!centerSet && dx * dx + dy * dy > CARVE_RADIUS * CARVE_RADIUS) return false;
        Texture tex = spr.getTextureForCurrentFrame(IsoDirections.N);
        SpriteFit.Box fit = SpriteFit.of(tex, t, H);
        if (!SpriteFit.known(tex)) return false;          // its box isn't fitted yet: shape it once it is
        SpriteCarve.Shape sh = SpriteCarve.of(tex, t, H, fit);
        if (sh == null) return false;
        switch (sh.kind()) {
            case FLAT -> {
                // a roof's flat top a third or two thirds of a storey up: level, the picture on top
                // and the roof's underside below
                if (roofs3d && roofs.hides(x, y, z)) return true;
                geo.project(t, x, y, base + elev);
                geo.oneSided(true).horizontal(x, y, x + 1, y + 1, base + elev + sh.lift(), true);
                geo.untextured().color(0.5f, 0.48f, 0.46f);
                geo.horizontal(x, y, x + 1, y + 1, base + elev + sh.lift() - 0.01f, false);
                geo.oneSided(false);
            }
            case WIRES -> {
                geo.untextured().color(0.07f, 0.07f, 0.075f).light(L[0], L[1], L[2]);
                float[] d = sh.data();
                for (int i = 0; i < sh.count(); i++) {
                    int o = i * 6;
                    cable(x + d[o], base + elev + d[o + 1], y + d[o + 2], x + d[o + 3], base + elev + d[o + 4], y + d[o + 5]);
                }
            }
            case CARVED -> {
                geo.project(t, x, y, base + elev);
                if (artShapes) geo.turnBacks(x + 0.5f, y + 0.5f);
                float[] q = sh.data();
                float by = base + elev + 0.002f * tileProps++;
                for (int i = 0; i < sh.count(); i++) {
                    int o = i * 15;
                    geo.quad(x + q[o], by + q[o + 1], y + q[o + 2], x + q[o + 3], by + q[o + 4], y + q[o + 5],
                            x + q[o + 6], by + q[o + 7], y + q[o + 8], x + q[o + 9], by + q[o + 10], y + q[o + 11],
                            q[o + 12], q[o + 13], q[o + 14]);
                }
                geo.noTurn();
            }
        }
        return true;
    }

    /** A thin cable from a to b: two crossed strips, seen edge-on from nowhere. */
    private void cable(float ax, float ay, float az, float bx, float by, float bz) {
        float ex = bx - ax, ez = bz - az;
        float len = (float) Math.sqrt(ex * ex + ez * ez);
        if (len < 1e-4f) return;
        float w = 0.018f;
        float sx = -ez / len * w, sz = ex / len * w;
        geo.quad(ax - sx, ay, az - sz, bx - sx, by, bz - sz, bx + sx, by, bz + sz, ax + sx, ay, az + sz, 0, 1, 0);
        geo.quad(ax, ay - w, az, bx, by - w, bz, bx, by + w, bz, ax, ay + w, az, sx / w, 0, sz / w);
    }

    // ------------------------------------------------------------------ edges (walls, frames, fences, doors, windows)

    private static final int EDGE_N = 1, EDGE_W = 2;

    // ------------------------------------------------------------------ door slabs (from the standalone engine)

    /** Which edge an open door's picture stands on: 0 north, 1 west, 2 south, 3 east (the other edge of its tile if unknown). */
    /** Garage doors: the game marks them GarageDoor (they also open as one piece across the opening). */
    static boolean isGarage(IsoDoor door, String name) {
        try { if (door.getProperties() != null && door.getProperties().has("GarageDoor")) return true; } catch (RuntimeException ignored) { }
        return name != null && name.contains("garage");
    }

    /** An open garage door: the shut panel turned flat and lifted to just under the ceiling, on runners. */
    private void rolledUp(IsoDoor door, TexInfo t, boolean north, int x, int y, float base) {
        float h = base + H * 0.86f, th = 0.035f;
        float x0 = x, x1 = x + 1, z0 = y, z1 = y + 1;
        if (north) { z0 = y + 0.04f; z1 = y + 0.98f; } else { x0 = x + 0.04f; x1 = x + 0.98f; }
        float[] c = {0.82f, 0.8f, 0.74f};
        geo.untextured().color(c[0], c[1], c[2]);
        geo.horizontal(x0, z0, x1, z1, h - th, false);
        geo.horizontal(x0, z0, x1, z1, h + th, true);
        geo.color(c[0] * 0.8f, c[1] * 0.8f, c[2] * 0.8f);
        if (north) {
            geo.quad(x0, h - th, z1, x1, h - th, z1, x1, h + th, z1, x0, h + th, z1, 0, 0, 1);
            geo.quad(x0, h - th, z0, x0, h + th, z0, x1, h + th, z0, x1, h - th, z0, 0, 0, -1);
        } else {
            geo.quad(x1, h - th, z0, x1, h + th, z0, x1, h + th, z1, x1, h - th, z1, 1, 0, 0);
            geo.quad(x0, h - th, z0, x0, h - th, z1, x0, h + th, z1, x0, h + th, z0, -1, 0, 0);
        }
        geo.color(0.35f, 0.35f, 0.36f);
        // the steel runners it rides on, along both sides of the opening
        if (north) { geo.box(x + 0.03f, h + th + 0.02f, y + 0.5f, 0.02f, 0.03f, 0.48f, 0f, true); }
        else { geo.box(x + 0.5f, h + th + 0.02f, y + 0.03f, 0.48f, 0.03f, 0.02f, 0f, true); }
        geo.color(1, 1, 1);
    }

    static int openSide(IsoDoor door, boolean north) {
        try {
            // the edge the door's current picture stands on (true would ignore the open picture and always give the
            // door's own wall); shut, or on its own wall, it opens onto the other edge at its hinge corner
            IsoDirections d = door.getSpriteEdge(false);
            if (d == (north ? IsoDirections.N : IsoDirections.W)) return north ? 1 : 0;
            if (d == IsoDirections.N) return 0;
            if (d == IsoDirections.W) return 1;
            if (d == IsoDirections.S) return 2;
            if (d == IsoDirections.E) return 3;
        } catch (RuntimeException ignored) { }
        return north ? 1 : 0;
    }

    /**
     * A door as a real slab: the game's picture on both faces, plain edges and top, a handle through it.
     * {@code side}: the edge of the tile it stands along (0 north, 1 west, 2 south, 3 east). Closed, it stands
     * in its frame on that edge; open, just inside the tile, clear of the wall there. Its width comes from the art.
     */
    private void doorSlab(TexInfo t, int x, int y, int z, float base, int side, boolean open) {
        boolean alongNorth = side == 0 || side == 2;
        float tp = t.tilePx(), half = t.wOrig() * 0.5f, an = 1f / 16f, aw = 1f / 32f;
        float a = (t.offX() - half) * 2f / tp, b = (t.offX() + t.w() - half) * 2f / tp;
        float s0 = alongNorth ? a + an : aw - b, s1 = alongNorth ? b + an : aw - a;
        s0 = Math.max(0f, Math.min(1f, s0)); s1 = Math.max(0f, Math.min(1f, s1));
        if (s1 - s0 < 0.25f) { s0 = 0.06f; s1 = 0.94f; }
        float mid = (s0 + s1) * 0.5f, uu = alongNorth ? mid : aw, vv = alongNorth ? an : mid;
        float top = (t.hOrig() - (2f - uu - vv) * tp * 0.25f - t.offY()) / t.pxPerHeight(H);
        top = Math.max(0.55f * H, Math.min(H, top));
        float th = 0.04f, y1 = base + top;
        // where it stands across the edge: in its frame on the edge, or (open) just inside the tile
        float off = side <= 1 ? (open ? 0.058f : 0f) : (open ? 1f - 0.058f : 1f);
        float[] in = light(x, y, z);
        float[] out = open ? in : side == 0 ? light(x, y - 1, z) : side == 1 ? light(x - 1, y, z) : in;
        float kh = base + top * 0.46f, ks = Math.max(s0 + 0.1f, s1 - 0.11f);
        int both = GeometryBuilder.FRONT | GeometryBuilder.BACK;
        float lr = (in[0] + out[0]) * 0.5f, lg = (in[1] + out[1]) * 0.5f, lb = (in[2] + out[2]) * 0.5f;
        geo.color(1, 1, 1);
        if (alongNorth) {
            float zc = y + off, x0 = x + s0, x1 = x + s1;
            geo.project(t, x, y, base);
            geo.material(GeometryBuilder.MAT_GLASS);     // a glass door's panes show tinted, as in the game
            geo.edgeN(x0, x1, zc, base, y1, th, in[0], in[1], in[2], out[0], out[1], out[2], both);
            geo.material(0);
            geo.untextured().color(0.42f, 0.37f, 0.32f).light(lr, lg, lb);
            geo.quad(x0, base, zc - th, x0, base, zc + th, x0, y1, zc + th, x0, y1, zc - th, -1, 0, 0);
            geo.quad(x1, base, zc - th, x1, base, zc + th, x1, y1, zc + th, x1, y1, zc - th, 1, 0, 0);
            geo.horizontal(x0, zc - th, x1, zc + th, y1, true);
            geo.color(0.74f, 0.63f, 0.34f);
            geo.box(x + ks, kh, zc, 0.028f, 0.056f, th + 0.045f, 0f, true);
            geo.color(0.3f, 0.28f, 0.25f);
            geo.box(x + ks, kh - 0.05f, zc, 0.04f, 0.16f, th + 0.008f, 0f, true);
        } else {
            float xc = x + off, z0 = y + s0, z1 = y + s1;
            geo.project(t, x, y, base);
            geo.material(GeometryBuilder.MAT_GLASS);
            geo.edgeW(z0, z1, xc, base, y1, th, in[0], in[1], in[2], out[0], out[1], out[2], both);
            geo.material(0);
            geo.untextured().color(0.42f, 0.37f, 0.32f).light(lr, lg, lb);
            geo.quad(xc - th, base, z0, xc + th, base, z0, xc + th, y1, z0, xc - th, y1, z0, 0, 0, -1);
            geo.quad(xc - th, base, z1, xc + th, base, z1, xc + th, y1, z1, xc - th, y1, z1, 0, 0, 1);
            geo.horizontal(xc - th, z0, xc + th, z1, y1, true);
            geo.color(0.74f, 0.63f, 0.34f);
            geo.box(xc, kh, y + ks, th + 0.045f, 0.056f, 0.028f, 0f, true);
            geo.color(0.3f, 0.28f, 0.25f);
            geo.box(xc, kh - 0.05f, y + ks, th + 0.008f, 0.16f, 0.04f, 0f, true);
        }
        geo.color(1, 1, 1).light(in[0], in[1], in[2]);
    }

    // ------------------------------------------------------------------ room groups (RoomCulling)

    /** The room group of a square (its building's level when indoors, else 0); notes the square's bounds and openings. */
    private int roomGroup(IsoGridSquare sq, int x, int y, int z) {
        if (rooms == null || sq.getRoom() == null) return 0;
        zombie.iso.areas.IsoBuilding b = sq.getBuilding();
        if (b == null) return 0;
        int g = rooms.groupOf(b, z);
        RoomCulling.Group gr = rooms.group(g);
        if (gr == null) return 0;
        gr.tile(x, y);
        // openings: every edge to anywhere outside this building level that isn't a solid wall
        opening(gr, sq, b, x, y - 1, z, x + 0.5f, y, 0f, -1f);
        opening(gr, sq, b, x, y + 1, z, x + 0.5f, y + 1, 0f, 1f);
        opening(gr, sq, b, x - 1, y, z, x, y + 0.5f, -1f, 0f);
        opening(gr, sq, b, x + 1, y, z, x + 1, y + 0.5f, 1f, 0f);
        return g;
    }

    private void opening(RoomCulling.Group gr, IsoGridSquare sq, zombie.iso.areas.IsoBuilding b, int nx, int ny, int z,
                         float ox, float oz, float dx, float dz) {
        IsoGridSquare n = cell.getGridSquare(nx, ny, z);
        if (n != null && n.getRoom() != null && n.getBuilding() == b) return;          // the same building level
        if (n != null && sq.isWallTo(n) && !sq.isWindowTo(n) && !sq.isDoorTo(n)) return;  // a solid wall
        gr.add(ox, oz, dx, dz);
    }

    /** Walls, doors, windows, roofs, stairs and things hung on walls: seen from outside, never grouped with a room. */
    private static boolean structural(IsoObject o) {
        if (o instanceof IsoDoor || o instanceof IsoWindow) return true;
        IsoObjectType type = o.getType();
        PropertyContainer pc = o.getProperties();
        return edgeMask(pc, type) != 0 || isRoof(type) || isStairs(type) || (pc != null && isAttached(pc));
    }

    private static int edgeMask(PropertyContainer pc, IsoObjectType type) {
        int m = 0;
        if (type == IsoObjectType.doorFrN || type == IsoObjectType.windowFN) m |= EDGE_N;
        if (type == IsoObjectType.doorFrW || type == IsoObjectType.windowFW) m |= EDGE_W;
        if (pc == null) return m;
        if (pc.has(IsoFlagType.WallNW)) m |= EDGE_N | EDGE_W;
        if (pc.has(IsoFlagType.WallN) || pc.has(IsoFlagType.WallNTrans) || pc.has(IsoFlagType.DoorWallN)
                || pc.has(IsoFlagType.WindowN) || pc.has(IsoFlagType.HoppableN) || pc.has(IsoFlagType.TallHoppableN)) m |= EDGE_N;
        if (pc.has(IsoFlagType.WallW) || pc.has(IsoFlagType.WallWTrans) || pc.has(IsoFlagType.DoorWallW)
                || pc.has(IsoFlagType.WindowW) || pc.has(IsoFlagType.HoppableW) || pc.has(IsoFlagType.TallHoppableW)) m |= EDGE_W;
        if (m == 0 && !pc.has(IsoFlagType.solid) && !pc.has(IsoFlagType.solidtrans)) {
            // Thin blocking things (low walls, railings) only mark the edge they block.
            if (pc.has(IsoFlagType.collideN)) m |= EDGE_N;
            if (pc.has(IsoFlagType.collideW)) m |= EDGE_W;
        }
        return m;
    }

    /**
     * A two-sided plane on the north (plane z = y) or west (plane x = x) edge of the tile.
     * Each side is lit by the tile on that side, so a wall's outer face gets outdoor light and
     * its inner face gets the room's light.
     */
    /** Set while building a window pane (light passes through). */
    private boolean glass;

    private void edge(TexInfo t, boolean north, int x, int y, int z, float base, float inset, boolean cuttable) {
        edge(t, null, north, x, y, z, base, inset, cuttable);
    }

    /** As above; {@code back}, when set, is worn by the back (north / west facing) face instead of {@code t}. */
    private void edge(TexInfo t, TexInfo back, boolean north, int x, int y, int z, float base, float inset, boolean cuttable) {
        float top = H;
        if (cuttable && (north ? cutN(x, y) : cutW(x, y))) top = H * CUTAWAY_HEIGHT;
        float[] in = light(x, y, z);
        float[] out = north ? light(x, y - 1, z) : light(x - 1, y, z);
        if (glass) {
            // light passes through window glass: a lit room's windows glow from outside at night,
            // and daylight reaches the inner face by day
            for (int k = 0; k < 3; k++) {
                float a = in[k], b = out[k];
                in[k] = Math.max(a, b * 0.8f);
                out[k] = Math.max(b, a * 0.92f);
            }
        }
        float i0 = in[0], i1 = in[1], i2 = in[2];
        if (back == null) {
            if (t != null) geo.project(t, x, y, base);
            if (north) geo.edgeN(x, x + 1, y, base, base + top, inset, i0, i1, i2, out[0], out[1], out[2]);
            else geo.edgeW(y, y + 1, x, base, base + top, inset, i0, i1, i2, out[0], out[1], out[2]);
        } else {
            // the room side keeps its own art, the outside wears the building's front wall
            if (t != null) geo.project(t, x, y, base);
            if (north) geo.edgeN(x, x + 1, y, base, base + top, inset, i0, i1, i2, out[0], out[1], out[2], GeometryBuilder.FRONT);
            else geo.edgeW(y, y + 1, x, base, base + top, inset, i0, i1, i2, out[0], out[1], out[2], GeometryBuilder.FRONT);
            geo.project(back, x, y, base);
            if (north) geo.edgeN(x, x + 1, y, base, base + top, inset, i0, i1, i2, out[0], out[1], out[2], GeometryBuilder.BACK);
            else geo.edgeW(y, y + 1, x, base, base + top, inset, i0, i1, i2, out[0], out[1], out[2], GeometryBuilder.BACK);
            if (t == null) geo.untextured();
        }
        if (cuttable && inset >= EDGE_INSET && !vanilla) {
            // the wall's top, so walls (and the cut-away stubs) look solid from above
            geo.light(Math.max(i0, out[0]), Math.max(i1, out[1]), Math.max(i2, out[2]));
            // a full-height wall's top tucks under the floor above (no flicker with it)
            float y1 = base + top - (top >= H - 1e-3f ? 0.012f : 0f);
            if (north) geo.quad(x, y1, y - inset, x + 1, y1, y - inset, x + 1, y1, y + inset, x, y1, y + inset, 0, 1, 0);
            else geo.quad(x - inset, y1, y, x + inset, y1, y, x + inset, y1, y + 1, x - inset, y1, y + 1, 0, 1, 0);
            if (north) {
                wallEnd(true, x, y, z, x, y, x - 1, y, base, top, inset);
                wallEnd(true, x, y, z, x + 1, y, x + 1, y, base, top, inset);
            } else {
                wallEnd(false, x, y, z, x, y, x, y - 1, base, top, inset);
                wallEnd(false, x, y, z, x, y + 1, x, y + 1, base, top, inset);
            }
        }
    }

    private float[] wallTint;

    /** Closes a wall's open end, where no wall carries on in line: a solid corner instead of a gap. */
    private void wallEnd(boolean north, int x, int y, int z, int endX, int endY, int beforeX, int beforeY, float base, float top, float inset) {
        IsoCell cell = zombie.iso.IsoWorld.instance == null ? null : zombie.iso.IsoWorld.instance.currentCell;
        IsoGridSquare next = cell == null ? null : cell.getGridSquare(beforeX, beforeY, z);
        if (next != null && next.getWall(north) != null) return;
        float[] c = wallTint != null ? wallTint : new float[]{0.7f, 0.68f, 0.63f};
        geo.untextured().color(c[0], c[1], c[2]);
        geo.box(endX, base, endY, inset + 0.002f, top - 0.012f, inset + 0.002f, 0, false);
        geo.color(1, 1, 1);
    }

    /** Extra inset for a second (third...) structural plane on the same tile edge. */
    private float edgeShift(int x, int y, int z, boolean north) {
        long key = (((long) x & 0xFFFFF) << 28) | (((long) y & 0xFFFFF) << 8) | (((long) (z + 32) & 0x3F) << 1) | (north ? 1 : 0);
        int n = edgeUse.merge(key, 1, Integer::sum) - 1;
        return 0.0045f * n;
    }

    // ------------------------------------------------------------------ matching outside walls

    /**
     * In the game's own view only the south and east outside walls of a building ever show; map
     * makers often give the north and west ones whatever art (an interior wall, another siding),
     * since nobody sees their outside. With the view turned ([ and ]) those faces show. Each
     * building, level by level, keeps the art of its front walls (by edge and kind: plain wall,
     * window frame, door frame), and the hidden outside faces wear it. Setting "matchWalls".
     */
    private boolean matchWalls = true;
    private record Front(String name, TexInfo tex) {}
    /** building id and level -> front art, indexed (north ? 0 : 3) + kind. */
    private final java.util.HashMap<Long, Front[]> frontWalls = new java.util.HashMap<>();

    private static int wallKind(PropertyContainer pc, IsoObjectType type, boolean north) {
        if (type == (north ? IsoObjectType.doorFrN : IsoObjectType.doorFrW)) return 2;
        if (type == (north ? IsoObjectType.windowFN : IsoObjectType.windowFW)) return 1;
        if (pc != null && pc.has(north ? IsoFlagType.WindowN : IsoFlagType.WindowW)) return 1;
        if (pc != null && pc.has(north ? IsoFlagType.DoorWallN : IsoFlagType.DoorWallW)) return 2;
        return 0;
    }

    private static zombie.iso.areas.IsoBuilding buildingOf(IsoGridSquare sq) {
        if (sq == null || sq.getRoom() == null) return null;
        return sq.getBuilding();
    }

    /**
     * The art the outside face of this wall should wear, or null to keep its own: only for a
     * building's north / west outside walls (room on this tile, none beyond), when the front
     * walls of the same kind look different.
     */
    /** Why outside faces kept their own art in the last builds (dev bridge: CairnAPI.wallStats()). */
    public static final int[] WALL_STATS = new int[8];
    public static String wallStats() {
        int[] s = WALL_STATS;
        return "calls " + s[0] + ", off/not walls_ " + s[1] + ", corner " + s[2] + ", no building " + s[3]
                + ", inside wall " + s[4] + ", no front found " + s[5] + ", same art " + s[6] + ", swapped " + s[7];
    }

    private TexInfo outerFace(IsoGridSquare sq, String name, PropertyContainer pc, IsoObjectType type, boolean north, int x, int y, int z) {
        WALL_STATS[0]++;
        // any wall art (walls_*, location_* house sets ...): what matters is a room on one side, outdoors on the other.
        // Corner pieces (WallNW) are handled per side: each side's outer face wears that direction's siding.
        if (!matchWalls || name == null) { WALL_STATS[1]++; return null; }
        zombie.iso.areas.IsoBuilding b = buildingOf(sq);
        if (b == null) { WALL_STATS[3]++; return null; }
        IsoGridSquare beyond = north ? cell.getGridSquare(x, y - 1, z) : cell.getGridSquare(x - 1, y, z);
        if (beyond != null && beyond.getRoom() != null) { WALL_STATS[4]++; return null; }   // an inside wall
        // the building's outside art for this kind of wall (plain / window / door frame): this level's front first,
        // then the other front direction, then the levels below (upper floors often have no outside tiles to
        // learn from). Without it the room's wallpaper showed on the outside of the house.
        int kind = wallKind(pc, type, north);
        Front want = null;
        for (int lz = z; lz >= Math.max(0, z - 2) && want == null; lz--) {
            final int level = lz;
            Front[] f = frontWalls.computeIfAbsent(((long) b.getID() << 8) | (level + 32), k -> scanFront(b, level));
            if (f == null) continue;
            want = f[(north ? 0 : 3) + kind];
            if (want == null) want = f[(north ? 3 : 0) + kind];
        }
        if (want == null && kind == 0) {
            // last resort: any plain siding the building has, on any level, either direction
            for (int lz = z; lz >= 0 && want == null; lz--) {
                Front[] f = frontWalls.get(((long) b.getID() << 8) | (lz + 32));
                if (f == null) { final int level = lz; f = frontWalls.computeIfAbsent(((long) b.getID() << 8) | (level + 32), k -> scanFront(b, level)); }
                if (f != null) want = f[0] != null ? f[0] : f[3];
            }
        }
        if (want == null) { WALL_STATS[5]++; return null; }
        if (want.name().equals(name)) { WALL_STATS[6]++; return null; }
        WALL_STATS[7]++;
        return want.tex();
    }

    /** The most used art on the building's front (south / east) outside walls of one level. */
    private Front[] scanFront(zombie.iso.areas.IsoBuilding b, int z) {
        zombie.iso.BuildingDef def = b.getDef();
        if (def == null) return null;
        java.util.Map<String, int[]> count = new java.util.HashMap<>();
        java.util.Map<String, TexInfo> tex = new java.util.HashMap<>();
        for (int ty = def.getY() - 1; ty <= def.getY2() + 1; ty++) {
            for (int tx = def.getX() - 1; tx <= def.getX2() + 1; tx++) {
                IsoGridSquare sq = cell.getGridSquare(tx, ty, z);
                if (sq == null || sq.getRoom() != null) continue;   // the front wall stands on an outside tile
                List<IsoObject> objects = sq.getObjects();
                for (int i = 0, n = objects.size(); i < n; i++) {
                    IsoObject o = objects.get(i);
                    if (o == null || o instanceof IsoDoor || o instanceof IsoWindow || o.getSprite() == null) continue;
                    String nm = o.getSprite().getName();
                    if (nm == null || !nm.startsWith("walls_") || nm.startsWith("walls_interior")) continue;
                    PropertyContainer pc = o.getProperties();
                    if (pc == null || pc.has(IsoFlagType.WallNW)) continue;
                    int edges = edgeMask(pc, o.getType());
                    for (int e = 0; e < 2; e++) {
                        boolean north = e == 0;
                        if ((edges & (north ? EDGE_N : EDGE_W)) == 0) continue;
                        IsoGridSquare in = north ? cell.getGridSquare(tx, ty - 1, z) : cell.getGridSquare(tx - 1, ty, z);
                        if (buildingOf(in) != b) continue;
                        TexInfo t = texOf(o.getSprite());
                        if (t == null) continue;
                        String key = ((north ? 0 : 3) + wallKind(pc, o.getType(), north)) + "|" + nm;
                        count.computeIfAbsent(key, k -> new int[1])[0]++;
                        tex.putIfAbsent(key, t);
                    }
                }
            }
        }
        Front[] out = new Front[6];
        int[] best = new int[6];
        for (java.util.Map.Entry<String, int[]> en : count.entrySet()) {
            String key = en.getKey();
            int slot = key.charAt(0) - '0';
            if (en.getValue()[0] > best[slot]) {
                best[slot] = en.getValue()[0];
                out[slot] = new Front(key.substring(2), tex.get(key));
            }
        }
        return out;
    }

    /** Wallpaper, trims and other sprites layered on a wall object. */
    private void overlays(IsoObject o, int edges, int x, int y, int z, float base) {
        overlays(o, edges, x, y, z, base, false, false);
    }

    /** swappedN / W: that edge's outside wears the building's front wall, so plain overlays go indoors. */
    private void overlays(IsoObject o, int edges, int x, int y, int z, float base, boolean swappedN, boolean swappedW) {
        List<IsoSprite> layers = new ArrayList<>(2);
        if (o.overlaySprite != null) layers.add(o.overlaySprite);
        ArrayList<IsoSpriteInstance> att = o.attachedAnimSprite;
        if (att != null) for (IsoSpriteInstance si : att) if (si != null && si.parentSprite != null) layers.add(si.parentSprite);
        int k = 1;
        for (IsoSprite s : layers) {
            TexInfo t = texOf(s);
            if (t == null) continue;
            geo.layer(Math.min(k, StaticBatch.MAX_LAYER));
            float inset = EDGE_INSET + 0.006f * k++;
            String sn = s.getName() == null ? "" : s.getName().toLowerCase(java.util.Locale.ROOT);
            int side = sn.contains("interior") || sn.contains("wallpaper") ? 1 : sn.contains("exterior") ? -1 : 0;
            if ((edges & EDGE_N) != 0) overlayEdge(t, true, x, y, z, base, inset, side == 0 && swappedN ? 1 : side);
            if ((edges & EDGE_W) != 0) overlayEdge(t, false, x, y, z, base, inset, side == 0 && swappedW ? 1 : side);
            geo.layer(0);
        }
    }

    /**
     * A wall's overlay (wallpaper, paint, trim) goes on the room side of the wall only, so the
     * outside of a house keeps its siding when the turned camera looks at it. Walls with rooms on
     * both sides, or none, carry it on both faces as before.
     */
    private void overlayEdge(TexInfo t, boolean north, int x, int y, int z, float base, float inset, int side) {
        IsoGridSquare a = cell.getGridSquare(x, y, z);
        IsoGridSquare b = north ? cell.getGridSquare(x, y - 1, z) : cell.getGridSquare(x - 1, y, z);
        boolean roomA = a != null && a.getRoom() != null, roomB = b != null && b.getRoom() != null;
        // interior wallpaper on a wall with no room on either side (porches, verandas) showed as pink
        // and striped panels outdoors: it has no room to face, so it isn't drawn
        if (side > 0 && !roomA && !roomB) return;
        if (side == 0 || roomA == roomB) { edge(t, north, x, y, z, base, inset, true); return; }
        // inside paint faces the room, outside paint faces away from it
        boolean faceA = side > 0 ? roomA : !roomA;
        roomA = faceA;
        float top = H;
        if (north ? cutN(x, y) : cutW(x, y)) top = H * CUTAWAY_HEIGHT;
        float[] l = roomA ? light(x, y, z) : (north ? light(x, y - 1, z) : light(x - 1, y, z));
        geo.project(t, x, y, base).light(l[0], l[1], l[2]);
        float y0 = base, y1 = base + top;
        if (north) {
            float zz = roomA ? y + inset : y - inset, n = roomA ? 1 : -1;
            geo.quad(x, y0, zz, x + 1, y0, zz, x + 1, y1, zz, x, y1, zz, 0, 0, n);
        } else {
            float xx = roomA ? x + inset : x - inset, n = roomA ? 1 : -1;
            geo.quad(xx, y0, y, xx, y0, y + 1, xx, y1, y + 1, xx, y1, y, n, 0, 0);
        }
    }

    /** Pictures, shelves, curtains etc. hung on a wall: a plane just in front of that wall. */
    /**
     * Sprites with no furniture model that still have a better shape than a painted box: ground
     * clutter and grass (crossed cards), burnt floors (flat), wall pillars and fence / railing posts
     * (a post at the tile's north corner), and wall things the map placed without a wall flag.
     */
    private boolean looseShape(IsoObject o, IsoGridSquare sq, String name, PropertyContainer pc, TexInfo t,
                               int x, int y, float base, float elev, float hgt, float[] L) {
        if (isPowerLine(name, pc)) {
            int[] prev = power.get(pkey(x, y, sq.getZ()));
            boolean pole = isPoleArt(name) || (prev != null && prev[3] == 1);
            power.put(pkey(x, y, sq.getZ()), new int[]{x, y, sq.getZ(), pole ? 1 : 0});
            return true;
        }
        if (name.startsWith("e_") || name.startsWith("d_") || name.startsWith("vegetation_")) {
            if (!(cards && foliage(name, t, x, y, base + elev))) billboard(t, x, y, base + elev, false);
            return true;
        }
        if (name.startsWith("floors_")) { decal(o.getSprite(), name, t, x, y, base); return true; }
        if (name.startsWith("roofs_")) {
            // a roof piece the game places as an object (flat porch roofs, roof trim)
            if (roofs3d && roofs.hides(x, y, sq.getZ())) return true;
            decal(o.getSprite(), name, t, x, y, base);
            return true;
        }
        if (name.startsWith("walls_")) { cornerPost(t, x, y, base, 0.07f, Math.min(H, Math.max(0.1f, hgt))); return true; }
        if (name.startsWith("fixtures_railings") || name.startsWith("fencing_")) {
            cornerPost(t, x, y, base, 0.045f, Math.min(H * 1.2f, Math.max(0.1f, hgt)));
            return true;
        }
        String group = pc != null && pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc != null && pc.has("CustomName") ? pc.get("CustomName") : "";
        String s = (group + " " + custom).toLowerCase(java.util.Locale.ROOT);
        if (s.contains("noteboard") || s.contains("clock") || s.contains("trophy") || s.contains("dartboard") || s.contains("target")
                || s.contains("chalk") || s.contains("whiteboard") || s.contains("board") || s.contains("map of") || s.contains("on a wall")
                || s.contains("exit sign") || s.contains("calendar") || s.contains("frame")
                || s.contains("painting") || s.contains("picture") || s.contains("mirror") || s.contains("poster")) {
            int side = wallSideNear(sq, x, y);
            if (side >= 0) return wallItem(name, pc, t, x, y, base, L, side);
        }
        if (s.contains("curtain") && pc != null) {
            // a free-standing (hospital) curtain: folds on the tile's north edge line, raised off the floor
            float[] r = {0.05f, 0.95f, 0.15f, Math.min(H * 0.9f, Math.max(1.2f, hgt))};
            float[] c = tints.of(name);
            curtain(SIDE_N, r, x, y, base, L, c == null ? new float[]{0.55f, 0.65f, 0.8f} : c);
            return true;
        }
        return false;
    }

    /** The side of this tile that has a wall (its own north / west, or the neighbour's), or -1. */
    private int wallSideNear(IsoGridSquare sq, int x, int y) {
        if (sq.has(IsoFlagType.WallN) || sq.has(IsoFlagType.WallNW)) return SIDE_N;
        if (sq.has(IsoFlagType.WallW)) return SIDE_W;
        IsoGridSquare s = cell.getGridSquare(x, y + 1, sq.getZ());
        if (s != null && (s.has(IsoFlagType.WallN) || s.has(IsoFlagType.WallNW))) return SIDE_S;
        IsoGridSquare e = cell.getGridSquare(x + 1, y, sq.getZ());
        if (e != null && (e.has(IsoFlagType.WallW) || e.has(IsoFlagType.WallNW))) return SIDE_E;
        return -1;
    }

    /** Doors that are part of a wider opening: double doors, garage doors, gates (by the game's properties or the art's name). */
    private static boolean multiTile(IsoDoor door, String name) {
        try {
            zombie.core.properties.PropertyContainer pc = door.getProperties();
            if (pc != null && (pc.has("DoubleDoor") || pc.has("GarageDoor") || pc.has("IsGate") || pc.has("FenceGate"))) return true;
        } catch (RuntimeException ignored) { }
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        return n.contains("double") || n.contains("garage") || n.contains("gate") || n.contains("fenc") || n.contains("barrier");
    }

    /** A door set in a building wall (it gets a frame); gates in fences and hedges don't. */
    private static boolean inWall(IsoGridSquare sq, String name, boolean north) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("gate") || n.contains("fenc") || n.contains("hedge")) return false;
        if (north) return sq.has(IsoFlagType.DoorWallN) || sq.has(IsoFlagType.WallN) || sq.has(IsoFlagType.WallNW);
        return sq.has(IsoFlagType.DoorWallW) || sq.has(IsoFlagType.WallW) || sq.has(IsoFlagType.WallNW);
    }

    // ------------------------------------------------------------------ power lines

    /** Tiles carrying the game's power-line art this scan: key -> {x, y, z, pole?}. */
    private final java.util.HashMap<Long, int[]> power = new java.util.HashMap<>();

    private static long pkey(int x, int y, int z) {
        return (((long) x & 0xFFFFF) << 28) | (((long) y & 0xFFFFF) << 8) | ((long) (z + 32) & 0xFF);
    }

    /** The game's utility pole / wire sprites: Cairn draws the poles and wires itself. */
    private static boolean isPowerLine(String name, PropertyContainer pc) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        if (n.matches("industry_02_(22[4-6]|26[5-8])")) return true;
        String group = pc != null && pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc != null && pc.has("CustomName") ? pc.get("CustomName") : "";
        String s = (group + " " + custom + " " + n).toLowerCase(java.util.Locale.ROOT);
        return s.contains("utility pole") || s.contains("power pole") || s.contains("telephone pole") || s.contains("electric pole")
                || s.contains("power line") || s.contains("powerline") || s.contains("utilities_");
    }

    private static boolean isPoleArt(String name) {
        String n = name.toLowerCase(java.util.Locale.ROOT);
        return n.matches("industry_02_(225|26[5-8])") || n.contains("pole");
    }

    /**
     * Wooden utility poles every few tiles along each run of power-line tiles (and at the ends,
     * corners and wherever the game draws a pole), with a crossarm, insulators and three wires
     * sagging between the poles.
     */
    private void powerLines() {
        if (power.isEmpty()) return;
        final float POLE = 6.4f, ARM = POLE - 0.45f;
        geo.layer(0);
        // 1. each tile's direction: the axis the line actually runs along (the longer run)
        java.util.Map<Long, int[]> line = new java.util.HashMap<>();   // key -> {x, y, z, alongX, merged, gamePole}
        for (int[] p : power.values()) {
            int x = p[0], y = p[1], z = p[2];
            int runX = run(x, y, z, 1, 0) + run(x, y, z, -1, 0), runY = run(x, y, z, 0, 1) + run(x, y, z, 0, -1);
            line.put(pkey(x, y, z), new int[]{x, y, z, runX >= runY ? 1 : 0, 0, p[3]});
        }
        // 2. lines the game draws two tiles wide: fold the second row into the first
        for (int[] t : line.values()) {
            boolean ax = t[3] == 1;
            int[] across = line.get(ax ? pkey(t[0], t[1] - 1, t[2]) : pkey(t[0] - 1, t[1], t[2]));
            if (across != null && across[3] == t[3]) {
                t[4] = -1;                                   // drawn by the row before it
                if (t[5] == 1) across[5] = 1;                // its pole moves over
                across[4] = 1;                               // that row's line sits on the shared edge
            }
        }
        // 3. poles: where the game has them; every 6 tiles only where it has none nearby
        java.util.Set<Long> poles = new java.util.HashSet<>();
        for (int[] t : line.values()) {
            if (t[4] < 0) continue;
            int x = t[0], y = t[1], z = t[2];
            boolean ax = t[3] == 1;
            int dx = ax ? 1 : 0, dy = ax ? 0 : 1;
            boolean fwd = line.containsKey(pkey(x + dx, y + dy, z)), back = line.containsKey(pkey(x - dx, y - dy, z));
            boolean end = fwd != back && inScan(fwd ? x - dx : x + dx, fwd ? y - dy : y + dy);
            boolean gameNear = false;
            for (int k = -10; k <= 10 && !gameNear; k++) {
                int[] o = line.get(pkey(x + dx * k, y + dy * k, z));
                if (o != null && o[4] >= 0 && o[5] == 1) gameNear = true;
            }
            boolean pole = t[5] == 1 || end || (!gameNear && Math.floorMod(ax ? x : y, 6) == 0);
            if (pole) poles.add(pkey(x, y, z));
        }
        // 4. wires sag between the poles on either side; poles with a crossarm and insulators
        for (int[] t : line.values()) {
            if (t[4] < 0) continue;
            int x = t[0], y = t[1], z = t[2];
            boolean ax = t[3] == 1;
            int dx = ax ? 1 : 0, dy = ax ? 0 : 1;
            float shift = t[4] == 1 ? 0.5f : 0f;                // two-wide line: centred on the shared edge
            float base = z * H, cx = x + 0.5f + (ax ? 0 : shift), cz = y + 0.5f + (ax ? shift : 0);
            float[] l = light(x, y, z);
            geo.light(l[0], l[1], l[2]);
            int a = ax ? x : y;
            int prev = a, next = a + 1;
            for (int k = 0; k <= 14; k++) { if (poles.contains(pkey(x - dx * k, y - dy * k, z))) { prev = a - k; break; } if (k == 14) prev = a - 3; }
            for (int k = 1; k <= 14; k++) { if (poles.contains(pkey(x + dx * k, y + dy * k, z))) { next = a + k; break; } if (k == 14) next = a + 3; }
            geo.untextured().color(0.08f, 0.08f, 0.09f);
            float r = 0.012f;
            boolean onward = line.containsKey(pkey(x + dx, y + dy, z));   // the line goes on to the next tile
            for (float off : new float[]{-0.5f, 0f, 0.5f}) {
                if (!onward) break;
                float h0 = base + ARM + 0.06f - sagBetween(a + 0.5f, prev + 0.5f, next + 0.5f);
                float h1 = base + ARM + 0.06f - sagBetween(a + 1.5f, prev + 0.5f, next + 0.5f);
                if (ax) wire(x + 0.5f, cz + off, h0, x + 1.5f, cz + off, h1, r);
                else wire(cx + off, y + 0.5f, h0, cx + off, y + 1.5f, h1, r);
            }
            if (!poles.contains(pkey(x, y, z))) continue;
            geo.color(0.36f, 0.27f, 0.19f);
            rail(cx - 0.11f, cx + 0.11f, base, base + POLE, cz - 0.11f, cz + 0.11f);
            if (ax) rail(cx - 0.05f, cx + 0.05f, base + ARM - 0.1f, base + ARM, cz - 0.65f, cz + 0.65f);
            else rail(cx - 0.65f, cx + 0.65f, base + ARM - 0.1f, base + ARM, cz - 0.05f, cz + 0.05f);
            geo.color(0.85f, 0.85f, 0.8f);
            for (float off : new float[]{-0.5f, 0f, 0.5f}) {
                float ix = ax ? cx : cx + off, iz = ax ? cz + off : cz;
                rail(ix - 0.03f, ix + 0.03f, base + ARM, base + ARM + 0.08f, iz - 0.03f, iz + 0.03f);
            }
            if (Math.floorMod(x * 7 + y * 13, 3) == 0) {
                geo.color(0.55f, 0.57f, 0.58f);
                rail(cx + 0.12f, cx + 0.42f, base + ARM - 1.3f, base + ARM - 0.7f, cz - 0.15f, cz + 0.15f);
            }
        }
        geo.untextured().color(1, 1, 1);
    }

    /** Power-line tiles in a row from (x, y) stepping (dx, dy), not counting the start (at most 12). */
    private int run(int x, int y, int z, int dx, int dy) {
        int n = 0;
        while (n < 12 && power.containsKey(pkey(x + dx * (n + 1), y + dy * (n + 1), z))) n++;
        return n;
    }

    // ------------------------------------------------------------------ wires between pole tops (experiment)

    /** Pole tops with insulators met this scan: {x, y, z, kind}. */
    private final ArrayList<int[]> poleTops = new ArrayList<>();

    /**
     * Wires between the insulators of neighbouring pole tops (PoleWires: the power poles' crossarm
     * tops). Each pole looks along its line (across its crossarm) for the nearest pole top of the
     * same kind within 30 tiles, at most a tile to either side, and hangs one wire from each of its
     * insulators to the same insulator over there, sagging under its weight. Poles outside the
     * scanned area count too (as far as the map is loaded), so lines run on past its edge.
     */
    private void poleWires() {
        if (poleTops.isEmpty()) return;
        geo.layer(0).untextured().color(0.07f, 0.07f, 0.075f);
        for (int[] a : poleTops) {
            int x = a[0], y = a[1], z = a[2];
            PoleWires.Kind k = PoleWires.kind(a[3]);
            int dx = k.alongX() ? 1 : 0, dy = k.alongX() ? 0 : 1;
            int[] fwd = nextPole(x, y, z, dx, dy, k), back = nextPole(x, y, z, -dx, -dy, k);
            float[] l = light(x, y, z);
            geo.light(l[0], l[1], l[2]);
            if (fwd != null) hang(x, y, z, fwd[0], fwd[1], k);
            // a pole outside the scan behind this one: its wire to here is ours to draw
            if (back != null && !(back[0] >= scanX0 && back[0] <= scanX1 && back[1] >= scanY0 && back[1] <= scanY1))
                hang(back[0], back[1], z, x, y, k);
        }
        geo.untextured().color(1, 1, 1);
    }

    /** The nearest pole top of the same kind along (dx, dy), up to 30 tiles, at most one tile aside. */
    private int[] nextPole(int x, int y, int z, int dx, int dy, PoleWires.Kind k) {
        for (int n = 2; n <= 30; n++) {
            for (int side : new int[]{0, -1, 1}) {
                int px = x + dx * n + (dx == 0 ? side : 0), py = y + dy * n + (dy == 0 ? side : 0);
                IsoGridSquare q = cell.getGridSquare(px, py, z);
                if (q == null) continue;
                List<IsoObject> os = q.getObjects();
                for (int i = 0, m = os.size(); i < m; i++) {
                    IsoObject o = os.get(i);
                    String nm = o == null || o.getSprite() == null ? null : o.getSprite().getName();
                    if (nm != null && PoleWires.of(nm) == k) return new int[]{px, py};
                }
            }
        }
        return null;
    }

    /** One wire per insulator from the pole top on (x0, y0) to the one on (x1, y1), level z. */
    private void hang(int x0, int y0, int z, int x1, int y1, PoleWires.Kind k) {
        float base = z * H;
        float[] p = k.points();
        for (int i = 0; i + 2 < p.length; i += 3)
            cairn.frame.Wires.hang(geo, x0 + 0.5f + p[i], base + p[i + 1], y0 + 0.5f + p[i + 2],
                    x1 + 0.5f + p[i], base + p[i + 1], y1 + 0.5f + p[i + 2], 0.011f);
    }

    /** How far a wire hangs at {@code a} between poles at {@code p0} and {@code p1} (a parabola). */
    private static float sagBetween(float a, float p0, float p1) {
        float span = Math.max(1f, p1 - p0);
        float t = Math.max(0f, Math.min(1f, (a - p0) / span));
        return 0.08f * span * 4f * t * (1f - t);
    }

    private int scanX0, scanY0, scanX1, scanY1;

    private boolean inScan(int x, int y) { return x > scanX0 && x < scanX1 && y > scanY0 && y < scanY1; }

    /** How far a wire hangs below the insulators at coordinate {@code a} (poles every 6 tiles). */
    private static float sag(float a) {
        float t = (Math.floorMod((int) Math.floor(a), 6) + (a - (float) Math.floor(a))) / 6f;   // 0..1 between poles
        return 0.45f * 4f * t * (1f - t);
    }

    /** A thin wire from (x0, y0 height h0) to (x1, y1, h1): a narrow box. */
    private void wire(float x0, float z0, float h0, float x1, float z1, float h1, float r) {
        boolean alongX = Math.abs(x1 - x0) > Math.abs(z1 - z0);
        if (alongX) {
            geo.quad(x0, h0 - r, z0, x1, h1 - r, z1, x1, h1 + r, z1, x0, h0 + r, z0, 0, 0, 1);
            geo.quad(x0, h0 + r, z0 - r, x1, h1 + r, z1 - r, x1, h1 + r, z1 + r, x0, h0 + r, z0 + r, 0, 1, 0);
        } else {
            geo.quad(x0, h0 - r, z0, x1, h1 - r, z1, x1, h1 + r, z1, x0, h0 + r, z0, 1, 0, 0);
            geo.quad(x0 - r, h0 + r, z0, x1 - r, h1 + r, z1, x1 + r, h1 + r, z1, x0 + r, h0 + r, z0, 0, 1, 0);
        }
    }

    private static boolean isAttached(PropertyContainer pc) {
        return pc.has(IsoFlagType.attachedN) || pc.has(IsoFlagType.attachedW)
                || pc.has(IsoFlagType.attachedS) || pc.has(IsoFlagType.attachedE);
    }

    private boolean attached(PropertyContainer pc, TexInfo t, int x, int y, int z, float base) {
        if (t == null) return false;
        float d = EDGE_INSET + 0.03f;      // clear of the wall face (it stands EDGE_INSET out)
        float top = H;
        if (pc.has(IsoFlagType.attachedN)) {
            geo.project(t, x, y, base);
            float[] l = light(x, y, z);
            geo.light(l[0], l[1], l[2]);
            geo.quad(x, base, y + d, x + 1, base, y + d, x + 1, base + top, y + d, x, base + top, y + d, 0, 0, 1);
            return true;
        }
        if (pc.has(IsoFlagType.attachedW)) {
            geo.project(t, x, y, base);
            float[] l = light(x, y, z);
            geo.light(l[0], l[1], l[2]);
            geo.quad(x + d, base, y, x + d, base, y + 1, x + d, base + top, y + 1, x + d, base + top, y, 1, 0, 0);
            return true;
        }
        if (pc.has(IsoFlagType.attachedS)) {
            geo.project(t, x, y, base);
            geo.quad(x, base, y + 1 - d, x + 1, base, y + 1 - d, x + 1, base + top, y + 1 - d, x, base + top, y + 1 - d, 0, 0, -1);
            return true;
        }
        if (pc.has(IsoFlagType.attachedE)) {
            geo.project(t, x, y, base);
            geo.quad(x + 1 - d, base, y, x + 1 - d, base, y + 1, x + 1 - d, base + top, y + 1, x + 1 - d, base + top, y, -1, 0, 0);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ chain-link fences

    /** Chain-link by name (and grey, so wooden and painted fences keep their art). */
    private boolean isChainLink(String name, PropertyContainer pc) {
        if (name == null) return false;
        String group = pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc.has("CustomName") ? pc.get("CustomName") : "";
        String s = (group + " " + custom + " " + name).toLowerCase(java.util.Locale.ROOT);
        if (s.contains("chain")) return true;
        if (!s.contains("fenc")) return false;
        if (s.contains("wood") || s.contains("picket") || s.contains("brick") || s.contains("stone")) return false;
        float[] c = tints.of(name);
        if (c == null) return false;
        float mx = Math.max(c[0], Math.max(c[1], c[2])), mn = Math.min(c[0], Math.min(c[1], c[2]));
        return mx - mn < 0.07f && mx > 0.25f;
    }

    /** A chain-link fence along the tile's north and/or west edge: posts, top rail and wire mesh. */
    private boolean chainLink(int edges, TexInfo t, int x, int y, float base, float[] L) {
        TexInfo mesh = loose.generated("chainlink", cairn.frame.ProceduralTextures::chainLink);
        if (mesh == null) return false;             // first frames: the art until the mesh is ready
        float top = Math.max(0.9f, Math.min(H * 0.95f, t.contentHeight(H) - 0.08f));
        geo.light(L[0], L[1], L[2]);
        if ((edges & EDGE_N) != 0) fenceRun(mesh, x, y, x + 1, y, base, top);
        if ((edges & EDGE_W) != 0) fenceRun(mesh, x, y, x, y + 1, base, top);
        geo.untextured().color(1, 1, 1);
        return true;
    }

    private void fenceRun(TexInfo mesh, float x0, float z0, float x1, float z1, float base, float top) {
        boolean alongX = z0 == z1;
        float len = alongX ? x1 - x0 : z1 - z0, k = 2f;            // two textures per unit: fist-sized diamonds
        float y0 = base + 0.04f, y1 = base + top;
        geo.texture(mesh).color(0.82f, 0.83f, 0.85f);
        float nx = alongX ? 0 : 1, nz = alongX ? 1 : 0;
        float u1 = len * k, v1 = (top - 0.04f) * k;
        geo.quadUV(x0, y0, z0, 0, v1, x1, y0, z1, u1, v1, x1, y1, z1, u1, 0, x0, y1, z0, 0, 0, nx, 0, nz);
        geo.quadUV(x1, y0, z1, u1, v1, x0, y0, z0, 0, v1, x0, y1, z0, 0, 0, x1, y1, z1, u1, 0, -nx, 0, -nz);
        geo.untextured().color(0.62f, 0.63f, 0.65f);
        float r = 0.035f;
        post(x0, z0, r, base, base + top + 0.06f);
        post(x1, z1, r, base, base + top + 0.06f);
        // top rail
        float rr = 0.022f;
        if (alongX) rail(x0, x1, base + top - rr, base + top + rr, z0 - rr, z0 + rr);
        else rail(x0 - rr, x0 + rr, base + top - rr, base + top + rr, z0, z1);
    }

    private void post(float cx, float cz, float r, float yb, float yt) {
        rail(cx - r, cx + r, yb, yt, cz - r, cz + r);
        // cap
        geo.color(0.55f, 0.56f, 0.58f);
        rail(cx - r * 1.4f, cx + r * 1.4f, yt, yt + 0.04f, cz - r * 1.4f, cz + r * 1.4f);
        geo.color(0.62f, 0.63f, 0.65f);
    }

    private void rail(float x0, float x1, float y0, float y1, float z0, float z1) {
        geo.quad(x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1);
        geo.quad(x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1);
        geo.quad(x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0);
        geo.quad(x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0);
        geo.quad(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1, 0, 1, 0);
        geo.quad(x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0);
    }

    // ------------------------------------------------------------------ signs

    /** Signage by name: shop signs, street and road signs, billboards, adverts. Stop signs are furniture. */
    private static boolean isSign(IsoSprite spr, PropertyContainer pc) {
        String group = pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc.has("CustomName") ? pc.get("CustomName") : "";
        String n = spr == null || spr.getName() == null ? "" : spr.getName();
        String s = (group + " " + custom + " " + n).toLowerCase(java.util.Locale.ROOT);
        if (s.contains("stop")) return false;
        if (s.contains("design") || s.contains("poster") || s.contains("light")) return false;
        return s.contains("sign") || s.contains("billboard") || s.contains("advert") || s.contains("marquee");
    }

    /**
     * A sign as a solid 3D board carrying the game's sign art. On a wall (attached N or W) it is a
     * board standing off the wall, sized to the art. Free-standing, it is a two-sided panel facing
     * the street diagonal, the art cut out by its own alpha.
     */
    private boolean sign(String name, PropertyContainer pc, TexInfo t, int x, int y, float base, float[] L) {
        float tp = t.tilePx(), pxH = t.pxPerHeight(H), half = t.wOrig() * 0.5f;
        int side = sideOf(pc);
        if (side >= 0) {
            float[] r = wallRect(t, side);
            if (r == null) return false;
            float[] c = tints.of(name);
            float[] back = c == null ? new float[]{0.35f, 0.35f, 0.36f} : new float[]{c[0] * 0.6f, c[1] * 0.6f, c[2] * 0.6f};
            board(side, r, t, x, y, base, L, EDGE_INSET + 0.02f, 0.08f, true, back);   // clear of the wall, thicker
            return true;
        }
        // free-standing: a panel on the tile's street diagonal, both faces carrying the art
        float s0 = (t.offX() - half) / tp, s1 = (t.offX() + t.w() - half) / tp;
        float hTop = (t.hOrig() - tp * 0.25f - t.offY()) / pxH, hBot = (t.hOrig() - tp * 0.25f - t.offY() - t.h()) / pxH;
        hBot = Math.max(0f, hBot);
        if (s1 - s0 < 0.08f || hTop - hBot < 0.08f || hTop > H * 4f) return false;
        float cx = x + 0.5f, cz = y + 0.5f, k = 0.02f;
        float ax = cx + s0, az = cz - s0, bx = cx + s1, bz = cz - s1;
        float y0 = base + hBot, y1 = base + hTop;
        geo.light(L[0], L[1], L[2]).project(t, x, y, base).color(1, 1, 1);
        geo.quad(ax + k, y0, az + k, bx + k, y0, bz + k, bx + k, y1, bz + k, ax + k, y1, az + k, 0.7071f, 0, 0.7071f);
        geo.quad(bx - k, y0, bz - k, ax - k, y0, az - k, ax - k, y1, az - k, bx - k, y1, bz - k, -0.7071f, 0, -0.7071f);
        geo.untextured().color(1, 1, 1);
        return true;
    }

    // Wall sides: 0 = north edge, 1 = west, 2 = south, 3 = east.
    private static final int SIDE_N = 0, SIDE_W = 1, SIDE_S = 2, SIDE_E = 3;

    /** Which tile edge an attached object hangs on, or -1. */
    private static int sideOf(PropertyContainer pc) {
        if (pc == null) return -1;
        if (pc.has(IsoFlagType.attachedN)) return SIDE_N;
        if (pc.has(IsoFlagType.attachedW)) return SIDE_W;
        if (pc.has(IsoFlagType.attachedS)) return SIDE_S;
        if (pc.has(IsoFlagType.attachedE)) return SIDE_E;
        return -1;
    }

    /**
     * Where a wall picture's art sits on the wall plane: {from, to} along the wall (0..1 across the
     * tile, west to east or north to south) and {bottom, top} heights above the floor, un-sheared
     * from the iso art. Null if tiny.
     */
    private float[] wallRect(TexInfo t, int side) {
        float tp = t.tilePx(), pxH = t.pxPerHeight(H), c = t.wOrig() * 0.5f;
        float pL = t.offX(), pR = t.offX() + t.w();
        float a0, a1, k;
        switch (side) {
            case SIDE_N -> { a0 = (pL - c) * 2f / tp; a1 = (pR - c) * 2f / tp; k = 2f; }
            case SIDE_S -> { a0 = (pL - c) * 2f / tp + 1f; a1 = (pR - c) * 2f / tp + 1f; k = 1f; }
            case SIDE_W -> { a0 = -(pR - c) * 2f / tp; a1 = -(pL - c) * 2f / tp; k = 2f; }
            default -> { a0 = 1f - (pR - c) * 2f / tp; a1 = 1f - (pL - c) * 2f / tp; k = 1f; }
        }
        // the art's top-left (N, S) / top-right (W, E) corner is its highest pixel
        float hTop = (t.hOrig() - (k - a0) * tp * 0.25f - t.offY()) / pxH;
        float hBot = (t.hOrig() - (k - a1) * tp * 0.25f - t.offY() - t.h()) / pxH;
        a0 = Math.max(-0.05f, a0); a1 = Math.min(1.05f, a1);
        hBot = Math.max(0.02f, hBot); hTop = Math.min(H * 3f, hTop);
        if (a1 - a0 < 0.06f || hTop - hBot < 0.06f) return null;
        return new float[]{a0, a1, hBot, hTop};
    }

    /** World x, z of a point {@code a} along a tile's wall side and {@code o} out from it into the tile. */
    private static float wx(int side, int x, float a, float o) {
        return switch (side) { case SIDE_N, SIDE_S -> x + a; case SIDE_W -> x + o; default -> x + 1 - o; };
    }

    private static float wz(int side, int y, float a, float o) {
        return switch (side) { case SIDE_W, SIDE_E -> y + a; case SIDE_N -> y + o; default -> y + 1 - o; };
    }

    /** Outward normal (into the tile) of a wall side. */
    private static float nX(int side) { return side == SIDE_W ? 1 : side == SIDE_E ? -1 : 0; }

    private static float nZ(int side) { return side == SIDE_N ? 1 : side == SIDE_S ? -1 : 0; }

    /** A box against a wall side: along [a0, a1], out [o0, o1], heights [y0, y1]. */
    private void wallBox(int side, int x, int y, float a0, float a1, float o0, float o1, float y0, float y1) {
        float xa = wx(side, x, a0, o0), xb = wx(side, x, a1, o1), za = wz(side, y, a0, o0), zb = wz(side, y, a1, o1);
        rail(Math.min(xa, xb), Math.max(xa, xb), y0, y1, Math.min(za, zb), Math.max(za, zb));
    }

    /** A board standing {@code off} out from a wall, {@code th} thick, the art on its face. */
    private void board(int side, float[] r, TexInfo t, int x, int y, float base, float[] L,
                       float off, float th, boolean rimmed, float[] back) {
        float y0 = base + r[2], y1 = base + r[3];
        geo.light(L[0], L[1], L[2]).untextured().color(back[0], back[1], back[2]);
        wallBox(side, x, y, r[0], r[1], off, off + th, y0, y1);
        float f = off + th + 0.004f, nx = nX(side), nz = nZ(side);
        geo.project(t, x, y, base).color(1, 1, 1);
        geo.quad(wx(side, x, r[0], f), y0, wz(side, y, r[0], f), wx(side, x, r[1], f), y0, wz(side, y, r[1], f),
                wx(side, x, r[1], f), y1, wz(side, y, r[1], f), wx(side, x, r[0], f), y1, wz(side, y, r[0], f), nx, 0, nz);
        if (rimmed) {
            float rr = 0.035f, p = off + th, q = p + 0.02f;
            geo.untextured().color(back[0] * 0.8f, back[1] * 0.8f, back[2] * 0.8f);
            wallBox(side, x, y, r[0], r[1], p, q, y1 - rr, y1);
            wallBox(side, x, y, r[0], r[1], p, q, y0, y0 + rr);
            wallBox(side, x, y, r[0], r[0] + rr, p, q, y0, y1);
            wallBox(side, x, y, r[1] - rr, r[1], p, q, y0, y1);
        }
        geo.untextured().color(1, 1, 1);
    }

    /**
     * Anything else fixed to a wall, by name: curtains hang in folds, wall shelves get boards and
     * brackets, cabinets are deep boxes, everything else (boards, clocks, trophies, dartboards,
     * targets, pictures) a thin panel. Grime, graffiti and other overlays stay flat (false).
     */
    private boolean wallItem(String name, PropertyContainer pc, TexInfo t, int x, int y, float base, float[] L, int side) {
        String group = pc != null && pc.has("GroupName") ? pc.get("GroupName") : "";
        String custom = pc != null && pc.has("CustomName") ? pc.get("CustomName") : "";
        String s = (group + " " + custom + " " + name).toLowerCase(java.util.Locale.ROOT);
        if (s.contains("overlay") || s.contains("grime") || s.contains("graffiti") || s.contains("blood")
                || s.contains("crack") || s.contains("dirt") || s.contains("vine")) return false;
        float[] r = wallRect(t, side);
        if (r == null) return false;
        float[] c = tints.of(name);
        if (c == null) c = new float[]{0.6f, 0.6f, 0.6f};
        if (s.contains("curtain") || s.contains("blind")) { curtain(side, r, x, y, base, L, c); return true; }
        if (s.contains("shel")) { wallShelf(side, r, x, y, base, L, c, s.contains("metal")); return true; }
        float[] back = {c[0] * 0.7f, c[1] * 0.7f, c[2] * 0.7f};
        if (s.contains("cabinet")) { board(side, r, t, x, y, base, L, 0.005f, 0.16f, false, back); return true; }
        board(side, r, t, x, y, base, L, 0.008f, 0.025f, false, back);
        return true;
    }

    /** Cloth hanging in folds from a rod, across the art's width and height. */
    private void curtain(int side, float[] r, int x, int y, float base, float[] L, float[] c) {
        float y0 = base + Math.max(r[2], 0.05f), y1 = base + r[3];
        int folds = Math.max(4, Math.round((r[1] - r[0]) * 14f));
        float step = (r[1] - r[0]) / folds, d0 = 0.05f, depth = 0.05f;
        geo.light(L[0], L[1], L[2]).untextured();
        for (int i = 0; i < folds; i++) {
            float a = r[0] + i * step, b = a + step;
            float da = d0 + (i % 2 == 0 ? 0 : depth), db = d0 + (i % 2 == 0 ? depth : 0);
            float shade = i % 2 == 0 ? 1f : 0.82f;
            geo.color(c[0] * shade, c[1] * shade, c[2] * shade);
            float ax = wx(side, x, a, da), az = wz(side, y, a, da), bx = wx(side, x, b, db), bz = wz(side, y, b, db);
            float tx = bx - ax, tz = bz - az;
            float nx = tz, nz = -tx;                                  // perpendicular, then point it into the tile
            if (nx * nX(side) + nz * nZ(side) < 0) { nx = -nx; nz = -nz; }
            float l = (float) Math.sqrt(nx * nx + nz * nz);
            if (l < 1e-6f) continue;
            geo.quad(ax, y0, az, bx, y0, bz, bx, y1, bz, ax, y1, az, nx / l, 0, nz / l);
        }
        geo.color(0.45f, 0.42f, 0.38f);
        float rr = 0.012f, ry = y1 + 0.02f, rz = d0 + depth * 0.5f;
        wallBox(side, x, y, r[0] - 0.05f, r[1] + 0.05f, rz - rr, rz + rr, ry - rr, ry + rr);
        geo.untextured().color(1, 1, 1);
    }

    /** Wall shelves: boards spaced up the art's height, with brackets under the lowest. */
    private void wallShelf(int side, float[] r, int x, int y, float base, float[] L, float[] c, boolean metal) {
        float[] col = metal ? new float[]{0.62f, 0.63f, 0.65f} : c;
        int boards = Math.max(1, Math.round((r[3] - r[2]) / 0.38f));
        float depth = 0.3f, th = 0.03f;
        geo.light(L[0], L[1], L[2]).untextured().color(col[0], col[1], col[2]);
        for (int i = 0; i < boards; i++) {
            float h = base + r[2] + (boards == 1 ? 0 : (r[3] - r[2] - th) * i / (boards - 1));
            wallBox(side, x, y, r[0], r[1], 0.01f, 0.01f + depth, h, h + th);
        }
        geo.color(col[0] * 0.7f, col[1] * 0.7f, col[2] * 0.7f);
        float bh = base + r[2];
        for (float a : new float[]{r[0] + 0.08f, r[1] - 0.1f}) wallBox(side, x, y, a, a + 0.02f, 0.01f, 0.2f, bh - 0.15f, bh);
        geo.untextured().color(1, 1, 1);
    }

    /** A post at the tile's north corner (wall pillars, fence and railing posts), painted with its art. */
    private void cornerPost(TexInfo t, int x, int y, float base, float half, float height) {
        if (cutaway && (cutN(x, y) || cutW(x, y))) height = Math.min(height, H * CUTAWAY_HEIGHT);
        geo.project(t, x, y, base);
        geo.box(x, base, y, half, height, half, 0, false);
        geo.untextured().color(1, 1, 1);
    }

    private void decals(IsoObject floor, int x, int y, float base) {
        ArrayList<IsoSpriteInstance> att = floor.attachedAnimSprite;
        if (floor.overlaySprite != null) {
            TexInfo t = texOf(floor.overlaySprite);
            if (t != null) decal(floor.overlaySprite, floor.overlaySprite.getName(), t, x, y, base);
        }
        if (att == null) return;
        for (IsoSpriteInstance si : att) {
            if (si == null || si.parentSprite == null) continue;
            TexInfo t = texOf(si.parentSprite);
            if (t != null) decal(si.parentSprite, si.parentSprite.getName(), t, x, y, base);
        }
    }

    /**
     * One flat picture on the floor (overlay, rug, marking, blood). Each decal on a tile gets its
     * own height step and its own polygon-offset layer, so stacked decals never flicker.
     */
    private void decal(IsoSprite spr, String name, TexInfo t, int x, int y, float base) {
        int k = tileDecal++;
        float y0 = base + 0.002f + 0.002f * k;
        geo.layer(k);
        // floor decals and rugs are seen from above only (the floor's underside shows from below)
        geo.oneSided(true);
        if (!rug(spr, name, t, x, y, y0)) {
            geo.project(t, x, y, base);
            geo.horizontal(x, y, x + 1, y + 1, y0, true);
        }
        geo.oneSided(false);
        geo.layer(0);
    }

    // ------------------------------------------------------------------ roofs

    private static boolean isRoof(IsoObjectType t) {
        return t == IsoObjectType.WestRoofB || t == IsoObjectType.WestRoofM || t == IsoObjectType.WestRoofT;
    }

    private static int roofRank(IsoObjectType t) {
        return t == IsoObjectType.WestRoofB ? 0 : t == IsoObjectType.WestRoofM ? 1 : t == IsoObjectType.WestRoofT ? 2 : -1;
    }

    private int roofRankAt(int x, int y, int z) {
        IsoGridSquare s = cell.getGridSquare(x, y, z);
        if (s == null) return -1;
        IsoObject f = s.getFloor();
        int r = f == null ? -1 : roofRank(f.getType());
        if (r >= 0) return r;
        List<IsoObject> objs = s.getObjects();
        for (int i = 0; i < objs.size(); i++) {
            IsoObject o = objs.get(i);
            if (o != null && (r = roofRank(o.getType())) >= 0) return r;
        }
        return -1;
    }

    /**
     * A roof tile that is part of a flat patch over no building: no room under it or beside it on the floor below,
     * and every roof tile next to it in the same row (no lower or higher row: nothing slopes). Pergolas, carports
     * and gazebos are built like that.
     */
    /** How many pergola tiles run from here in one direction (both ways): the rafters follow the longer side. */
    private int pergolaRun(int x, int y, int z, int dx, int dy) {
        int n = 1;
        for (int sgn = -1; sgn <= 1; sgn += 2)
            for (int k = 1; k < 16; k++) {
                int r = roofRankAt(x + sgn * k * dx, y + sgn * k * dy, z);
                if (r < 0 || !pergola(x + sgn * k * dx, y + sgn * k * dy, z, r)) break;
                n++;
            }
        return n;
    }

    private boolean pergola(int x, int y, int z, int r) {
        if (z <= 0 || r < 0 || !CairnSettings.flag("pergolaRoofs", true)) return false;
        {   // the square's own roof piece must be a roof tile, not only an edge beam
            IsoGridSquare me = cell.getGridSquare(x, y, z);
            if (me == null) return false;
            boolean tile = false;
            List<IsoObject> mine = me.getObjects();
            for (int i = 0; i < mine.size(); i++) {
                IsoObject m = mine.get(i);
                if (m == null || roofRank(m.getType()) < 0) continue;
                String mn = m.getSprite() == null ? null : m.getSprite().getName();
                if (mn == null || !mn.startsWith("roofs_accents")) tile = true;
            }
            IsoObject f = me.getFloor();
            String fn = f == null || f.getSprite() == null ? null : f.getSprite().getName();
            if (f != null && roofRank(f.getType()) >= 0 && (fn == null || !fn.startsWith("roofs_accents"))) tile = true;
            if (!tile) return false;
        }
        for (int dy = -1; dy <= 1; dy++)
            for (int dx = -1; dx <= 1; dx++) {
                IsoGridSquare b = cell.getGridSquare(x + dx, y + dy, z - 1);
                if (b != null && b.getRoom() != null) return false;
            }
        int[][] dirs = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
        for (int[] d : dirs) {
            IsoGridSquare nb = cell.getGridSquare(x + d[0], y + d[1], z);
            if (nb == null) continue;
            List<IsoObject> objs = nb.getObjects();
            for (int i = 0; i < objs.size(); i++) {
                IsoObject o = objs.get(i);
                int n = o == null ? -1 : roofRank(o.getType());
                if (n < 0 || n == r) continue;
                // the white edge beams (roofs_accents_*) are roof rows to the game too: they don't make it slope
                String nm = o.getSprite() == null ? null : o.getSprite().getName();
                if (nm != null && nm.startsWith("roofs_accents")) continue;
                return false;
            }
        }
        return true;
    }

    /**
     * Roof pieces come in bottom/middle/top rows, each covering a third of a level of rise.
     * The uphill direction is toward the neighbour one row higher (or away from the one lower).
     */
    private void roof(IsoGridSquare sq, IsoObject o, int x, int y, int z, float[] L) {
        if (roofs.flatRim(x, y, z)) {
            // the rim of a flat roof: flat, plain roof grey, under the vents and parapet
            geo.untextured().color(0.4f, 0.4f, 0.41f).light(L[0], L[1], L[2]);
            geo.oneSided(true).horizontal(x, y, x + 1, y + 1, z * H + 0.002f, true);
            geo.oneSided(false);
            geo.color(1, 1, 1);
            return;
        }
        int r = roofRank(o.getType());
        String rn = o.getSprite() == null ? null : o.getSprite().getName();
        if (rn != null && rn.startsWith("roofs_accents") && z > 0 && CairnSettings.flag("pergolaRoofs", true)) {
            // the white edge beam of a pergola: a flat beam along the side that meets the slatted top
            int[][] nd = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}};
            boolean any = false;
            float b = z * H;
            for (int[] d : nd) {
                int nr = roofRankAt(x + d[0], y + d[1], z);
                if (nr < 0 || !pergola(x + d[0], y + d[1], z, nr)) continue;
                if (!any) geo.untextured().light(L[0], L[1], L[2]).color(0.93f, 0.92f, 0.9f);
                any = true;
                if (d[1] != 0) geo.box(x + 0.5f, b - 0.16f, d[1] < 0 ? y + 0.05f : y + 0.95f, 0.5f, 0.2f, 0.05f, 0f, true);
                else geo.box(d[0] < 0 ? x + 0.05f : x + 0.95f, b - 0.16f, y + 0.5f, 0.05f, 0.2f, 0.5f, 0f, true);
            }
            if (any) { geo.color(1, 1, 1); return; }
            // a corner piece between two edge beams: nothing (the beams meet there)
            for (int dy = -1; dy <= 1; dy += 2)
                for (int dx = -1; dx <= 1; dx += 2) {
                    int nr = roofRankAt(x + dx, y + dy, z);
                    if (nr >= 0 && pergola(x + dx, y + dy, z, nr)) return;
                }
        }
        if (pergola(x, y, z, r)) {
            // a pergola, carport or gazebo top (ticket 091821): roof tiles of one row standing over no building. Drawn
            // as the game's flat top on its beams (a light roof wearing the tile's own picture), not a full floor
            // higher like the top of a house roof, where only its shadow showed
            // the game's picture is a slope piece and doesn't lie flat: a slatted top in the posts' white instead,
            // rafters one way and slats across them (light gets through, so the shadow is striped like a real one)
            float b = z * H;
            boolean alongX = pergolaRun(x, y, z, 1, 0) >= pergolaRun(x, y, z, 0, 1);
            geo.untextured().light(L[0], L[1], L[2]).color(0.9f, 0.89f, 0.86f);
            if (alongX) {
                geo.box(x + 0.5f, b - 0.09f, y + 0.5f, 0.5f, 0.09f, 0.035f, 0f, true);          // rafter
                for (int k = 0; k < 4; k++) geo.box(x + 0.125f + k * 0.25f, b, y + 0.5f, 0.03f, 0.05f, 0.5f, 0f, true);
            } else {
                geo.box(x + 0.5f, b - 0.09f, y + 0.5f, 0.035f, 0.09f, 0.5f, 0f, true);
                for (int k = 0; k < 4; k++) geo.box(x + 0.5f, b, y + 0.125f + k * 0.25f, 0.5f, 0.05f, 0.03f, 0f, true);
            }
            geo.color(1, 1, 1);
            return;
        }
        float lo = r / 3f * H, hi = (r + 1) / 3f * H;
        int[][] dirs = {{0, -1}, {0, 1}, {1, 0}, {-1, 0}}; // N, S, E, W
        float b0 = z * H;
        TexInfo tr = texOf(o.getSprite());
        geo.light(L[0], L[1], L[2]).color(1, 1, 1);
        if (tr != null) geo.project(tr, x, y, b0);
        else geo.untextured().color(0.42f, 0.3f, 0.26f);
        // Ridge: lower roof rows on both opposite sides -> two half slopes meeting in the middle.
        boolean lowN = roofRankAt(x, y - 1, z) == r - 1, lowS = roofRankAt(x, y + 1, z) == r - 1;
        boolean lowE = roofRankAt(x + 1, y, z) == r - 1, lowW = roofRankAt(x - 1, y, z) == r - 1;
        if (r > 0 && lowN && lowS) {
            geo.slope(x, y, x + 1, y + 0.5f, b0 + lo, b0 + lo, b0 + hi, b0 + hi);
            geo.slope(x, y + 0.5f, x + 1, y + 1, b0 + hi, b0 + hi, b0 + lo, b0 + lo);
            return;
        }
        if (r > 0 && lowE && lowW) {
            geo.slope(x, y, x + 0.5f, y + 1, b0 + lo, b0 + hi, b0 + hi, b0 + lo);
            geo.slope(x + 0.5f, y, x + 1, y + 1, b0 + hi, b0 + lo, b0 + lo, b0 + hi);
            return;
        }
        int up = -1;
        // an awning or canopy (a bottom row standing outside a building): it always rises toward the building's wall,
        // so the whole row slopes one way (each tile guessing alone stood them up like teeth)
        if (r == 0 && z > 0) {
            IsoGridSquare below = cell.getGridSquare(x, y, z - 1);
            if (below == null || below.getRoom() == null)
                for (int d = 0; d < 4 && up < 0; d++) {
                    IsoGridSquare nb = cell.getGridSquare(x + dirs[d][0], y + dirs[d][1], z - 1);
                    if (nb != null && nb.getRoom() != null) up = d;
                }
        }
        for (int d = 0; d < 4 && up < 0; d++) if (roofRankAt(x + dirs[d][0], y + dirs[d][1], z) == r + 1) up = d;
        for (int d = 0; d < 4 && up < 0; d++) {
            if (roofRankAt(x + dirs[d][0], y + dirs[d][1], z) == r - 1) up = d ^ 1; // opposite direction
        }
        float b = z * H;
        float hNW, hNE, hSE, hSW;
        switch (up) {
            case 0 -> { hNW = hNE = hi; hSE = hSW = lo; }        // rises to the north
            case 1 -> { hNW = hNE = lo; hSE = hSW = hi; }        // rises to the south
            case 2 -> { hNE = hSE = hi; hNW = hSW = lo; }        // rises to the east
            case 3 -> { hNW = hSW = hi; hNE = hSE = lo; }        // rises to the west
            default -> { float f = r == 2 ? hi : lo; hNW = hNE = hSE = hSW = f; }
        }
        geo.slope(x, y, x + 1, y + 1, b + hNW, b + hNE, b + hSE, b + hSW);
    }

    // ------------------------------------------------------------------ stairs

    private static boolean isStairs(IsoObjectType t) {
        return t == IsoObjectType.stairsBN || t == IsoObjectType.stairsMN || t == IsoObjectType.stairsTN
                || t == IsoObjectType.stairsBW || t == IsoObjectType.stairsMW || t == IsoObjectType.stairsTW;
    }

    /** Three steps per tile; the bottom/middle/top stair tiles each climb a third of a level. */
    private void stairs(IsoObject o, IsoObjectType type, TexInfo t, int x, int y, float base) {
        boolean north = type == IsoObjectType.stairsBN || type == IsoObjectType.stairsMN || type == IsoObjectType.stairsTN;
        int part = (type == IsoObjectType.stairsBN || type == IsoObjectType.stairsBW) ? 0
                : (type == IsoObjectType.stairsMN || type == IsoObjectType.stairsMW) ? 1 : 2;
        if (t != null) geo.project(t, x, y, base);
        else geo.untextured().color(0.5f, 0.42f, 0.33f);
        for (int i = 0; i < 3; i++) {
            float h = (part + (i + 1) / 3f) / 3f * H;
            // Steps rise toward the north (v -> 0) or the west (u -> 0).
            float a0 = 1f - (i + 1) / 3f, a1 = 1f - i / 3f;
            if (north) geo.box(x + 0.5f, base, y + (a0 + a1) * 0.5f, 0.5f, h, (a1 - a0) * 0.5f, 0, false);
            else geo.box(x + (a0 + a1) * 0.5f, base, y + 0.5f, (a1 - a0) * 0.5f, h, 0.5f, 0, false);
        }
    }

    // ------------------------------------------------------------------ billboards

    /**
     * Crossed planes for trees and plants. The first plane faces the iso camera, so iso
     * projection reproduces the sprite exactly; the second, perpendicular plane reuses the same
     * image so the plant has volume from every side.
     */
    /** The sprite holding a tree's leaves for a nature add-on: its overlay, else its first attached leaf sprite; null when bare. */
    private static String treeLeaves(IsoObject o) {
        if (o.overlaySprite != null && o.overlaySprite.getName() != null) return o.overlaySprite.getName();
        ArrayList<IsoSpriteInstance> l = o.attachedAnimSprite;
        if (l != null) for (IsoSpriteInstance si : l)
            if (si != null && si.parentSprite != null && si.parentSprite.getName() != null) return si.parentSprite.getName();
        return null;
    }

    private void billboard(TexInfo t, int x, int y, float base, boolean tree) {
        if (t == null) {
            if (tree) {
                geo.untextured().color(0.36f, 0.26f, 0.18f).box(x + 0.5f, base, y + 0.5f, 0.14f, 2.6f, 0.14f, 0, false);
                geo.color(0.22f, 0.36f, 0.16f).box(x + 0.5f, base + 2.0f, y + 0.5f, 1.15f, 2.8f, 1.15f, 0.4f, true);
            }
            return;
        }
        // A tree's trunk and its leaves (and two plants on one square) share the same two planes:
        // each later picture goes on the next polygon-offset layer, so they never flicker.
        int layerWas = geo.currentLayer();
        int nth = tileBoards++;
        if (nth > 0) geo.layer(Math.min(StaticBatch.MAX_LAYER, layerWas + nth));
        float cx = x + 0.5f, cz = y + 0.5f;
        float half = t.wOrig() * (float) Math.sqrt(2) / (2f * t.tilePx()); // half width in units
        float topPy = Math.min(t.offY(), t.hOrig());
        float centrePy = t.hOrig() - t.tilePx() * 0.25f;                   // tile centre on the ground
        float top = (centrePy - topPy) / t.pxPerHeight(H);
        float k = (float) (1 / Math.sqrt(2));
        // Plane A along (1,0,-1): faces the iso camera. UVs from projection.
        float ax0 = cx - half * k, az0 = cz + half * k, ax1 = cx + half * k, az1 = cz - half * k;
        float u0 = t.s(0), u1 = t.s(t.wOrig());
        float v0 = t.t(centrePy), v1 = t.t(topPy);
        geo.texture(t);
        geo.quadUV(ax0, base, az0, u0, v0, ax1, base, az1, u1, v0, ax1, base + top, az1, u1, v1, ax0, base + top, az0, u0, v1,
                k, 0, k);
        // Plane B along (1,0,1), same image.
        float bx0 = cx - half * k, bz0 = cz - half * k, bx1 = cx + half * k, bz1 = cz + half * k;
        geo.quadUV(bx0, base, bz0, u0, v0, bx1, base, bz1, u1, v0, bx1, base + top, bz1, u1, v1, bx0, base + top, bz0, u0, v1,
                k, 0, -k);
        if (geo.currentLayer() != layerWas) geo.layer(layerWas);
    }

    /**
     * A tree's leaves. The two crossed planes of {@link #billboard} as in the iso view; in the
     * views with foliage cards, near the camera, the crown gets volume: two more upright planes
     * between them (four, 45 degrees apart: round from every side) and two leaf layers lying
     * across the crown (from above it reads as a canopy instead of a thin X).
     */
    private void crown(TexInfo t, int x, int y, float base) {
        billboard(t, x, y, base, false);
        if (t == null || !cards || !treeCrowns || !geo.fine(x + 0.5f, y + 0.5f)) return;
        int layerWas = geo.currentLayer();
        geo.layer(Math.min(StaticBatch.MAX_LAYER, layerWas + Math.max(0, tileBoards - 1)));
        cairn.frame.TreeCrown.add(geo, t, x, y, base, H);
        geo.layer(layerWas);
    }

    // ------------------------------------------------------------------ picking (name picker)

    /**
     * Walks a ray (render space: x east, y up, z south) through the world and returns the first
     * object it meets as "kind|label|x|y|level", or null. Kinds: wall, door, fence, painting, piece.
     */
    String pick(IsoCell cell, float ox, float oy, float oz, float dx, float dy, float dz, float maxDist) {
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-6f || cell == null) return null;
        dx /= len; dy /= len; dz /= len;
        for (float t = 0.05f; t < maxDist; t += 0.03f) {
            float px = ox + dx * t, py = oy + dy * t, pz = oz + dz * t;
            int tx = (int) Math.floor(px), ty = (int) Math.floor(pz), lv = (int) Math.floor(py / H);
            float u = px - tx, v = pz - ty, h = py - lv * H;
            IsoGridSquare sq = cell.getGridSquare(tx, ty, lv);
            String hit = pickOn(sq, u, v, h);
            if (hit == null && v > 0.88f) hit = pickEdge(cell.getGridSquare(tx, ty + 1, lv), true);
            if (hit == null && u > 0.88f) hit = pickEdge(cell.getGridSquare(tx + 1, ty, lv), false);
            if (hit != null) return hit;
            // ground: stop at a floor
            if (sq != null && h < 0.02f && sq.getFloor() != null) return null;
        }
        return null;
    }

    private String pickOn(IsoGridSquare sq, float u, float v, float h) {
        if (sq == null) return null;
        IsoObject floor = sq.getFloor();
        List<IsoObject> objects = sq.getObjects();
        for (int i = objects.size() - 1; i >= 0; i--) {
            IsoObject o = objects.get(i);
            if (o == null || o == floor) continue;
            PropertyContainer pc = o.getProperties();
            IsoObjectType type = o.getType();
            String kind = kindOf(o, pc);
            int edges = edgeMask(pc, type);
            if (o instanceof IsoDoor d) edges = d.getNorth() ? EDGE_N : EDGE_W;
            if (o instanceof IsoWindow w) edges = w.getNorth() ? EDGE_N : EDGE_W;
            if (edges != 0) {
                if (((edges & EDGE_N) != 0 && v < 0.12f) || ((edges & EDGE_W) != 0 && u < 0.12f)) return describe(o, kind, sq);
                continue;
            }
            if (pc != null && (pc.has(IsoFlagType.attachedN) && v < 0.15f || pc.has(IsoFlagType.attachedW) && u < 0.15f
                    || pc.has(IsoFlagType.attachedS) && v > 0.85f || pc.has(IsoFlagType.attachedE) && u > 0.85f)) {
                return describe(o, "painting", sq);
            }
            TexInfo t = texOf(o.getSprite());
            float hgt = t == null ? 0.5f : Math.max(0.05f, Math.min(t.contentHeight(H), H * 2.5f));
            if (h <= hgt && u > 0.04f && u < 0.96f && v > 0.04f && v < 0.96f) return describe(o, kind, sq);
        }
        return null;
    }

    private String pickEdge(IsoGridSquare sq, boolean north) {
        if (sq == null) return null;
        List<IsoObject> objects = sq.getObjects();
        for (int i = objects.size() - 1; i >= 0; i--) {
            IsoObject o = objects.get(i);
            if (o == null || o == sq.getFloor()) continue;
            int edges = edgeMask(o.getProperties(), o.getType());
            if (o instanceof IsoDoor d) edges = d.getNorth() ? EDGE_N : EDGE_W;
            if (o instanceof IsoWindow w) edges = w.getNorth() ? EDGE_N : EDGE_W;
            if ((edges & (north ? EDGE_N : EDGE_W)) != 0) return describe(o, kindOf(o, o.getProperties()), sq);
        }
        return null;
    }

    private static String kindOf(IsoObject o, PropertyContainer pc) {
        if (o instanceof IsoDoor) return "door";
        String n = o.getSprite() == null || o.getSprite().getName() == null ? "" : o.getSprite().getName().toLowerCase();
        if (n.contains("fenc") || n.contains("railing")) return "fence";
        if (n.startsWith("walls_") || (pc != null && (pc.has(IsoFlagType.WallN) || pc.has(IsoFlagType.WallW) || pc.has(IsoFlagType.WallNW)))) return "wall";
        return "piece";
    }

    private static String describe(IsoObject o, String kind, IsoGridSquare sq) {
        String label = "";
        try {
            PropertyContainer pc = o.getProperties();
            String group = pc != null && pc.has("GroupName") ? pc.get("GroupName") : "";
            String custom = pc != null && pc.has("CustomName") ? pc.get("CustomName") : "";
            label = (group + " " + custom).trim();
            if (label.isEmpty()) label = o.getObjectName();
        } catch (Throwable ignored) { }
        if (label == null) label = "";
        return kind + "|" + label.replace('|', '/') + "|" + sq.getX() + "|" + sq.getY() + "|" + sq.getZ();
    }

    // ------------------------------------------------------------------ AtomicHD textures: rugs and foliage

    /** A rug tile drawn with its hi-res top-down picture (outline from the game sprite). */
    private boolean rug(IsoSprite spr, String name, TexInfo spriteInfo, int x, int y, float y0) {
        if (!rugs || name == null || !(name.startsWith("floors_rugs") || name.startsWith("rugs_") || name.startsWith("floor_carpet"))) return false;
        Texture tex = spr.getTextureForCurrentFrame(IsoDirections.N);
        TexInfo r = loose.rug(name, tex, spriteInfo, H);
        if (r == null) return false;
        geo.texture(r);
        // u runs east, v south: the picture is the rug seen from straight above, north at the top.
        geo.quadUV(x, y0, y, 0, 0, x + 1, y0, y, 1, 0, x + 1, y0, y + 1, 1, 1, x, y0, y + 1, 0, 1, 0, 1, 0);
        return true;
    }

    private static final String[] BUSHES = {
            "shrub_green", "shrub_dark", "shrub_lime", "shrub_bluegreen", "bush_green", "bush_dark", "shrub_golden",
            "shrub_burgundy", "bush_burgundy", "bush_golden"};
    private static final String[] FLOWERING = {
            "bush_azalea", "bush_hydrangea", "bush_lilac", "bush_white", "shrub_flowering_lilac", "shrub_flowering_blue",
            "shrub_flowering_yellow", "shrub_flowering_red", "shrub_flowering_pink", "shrub_flowering_white"};
    private static final String[] AUTUMN = {"shrub_autumn", "bush_autumn", "shrub_burgundy", "shrub_golden", "bush_golden"};
    private static final String[] WINTER = {"shrub_dark", "bush_dark", "shrub_green"};
    private static final String[] GRASS = {
            "grass_lush", "grass_meadow", "grass_short", "grass_tall_green", "grass_clover", "grass_sparse", "grass_tall"};
    private static final String[] GRASS_DRY = {"grass_dry", "grass_sparse", "grass_short"};

    /**
     * Bushes and grass in the perspective views: crossed upright cards with AtomicHD's foliage
     * pictures, as wide and tall as the game's sprite. Bushes pick by sprite (so a hedge row stays
     * one colour), grass by tile. False = no picture (yet), use the game sprite instead.
     */
    private boolean foliage(String name, TexInfo t, int x, int y, float base) {
        if (name == null) return false;
        String mat;
        boolean bush = name.startsWith("vegetation_ornamental") || name.startsWith("f_bushes");
        boolean grassy = name.startsWith("e_newgrass") || name.startsWith("blends_grassoverlays");
        if (bush && bushes) {
            int h = name.hashCode() & 0x7fffffff;
            String[] set = switch (season) {
                case 0 -> (h % 3 == 0) ? FLOWERING : BUSHES;    // spring: some in flower
                case 1 -> (h % 5 == 0) ? FLOWERING : BUSHES;
                case 2 -> (h % 2 == 0) ? AUTUMN : BUSHES;
                default -> WINTER;
            };
            mat = set[(h / 7) % set.length];
        } else if (grassy && grass) {
            int h = (x * 73856093) ^ (y * 19349663);
            h &= 0x7fffffff;
            String[] set = season == 2 || season == 3 ? GRASS_DRY : GRASS;
            mat = (season <= 1 && h % 23 == 0) ? "wildflowers" : set[h % set.length];
        } else {
            return false;
        }
        TexInfo m = loose.material(mat);
        if (m == null) return false;
        float cx = x + 0.5f, cz = y + 0.5f;
        float half = Math.min(0.75f, t.wOrig() * (float) Math.sqrt(2) / (2f * t.tilePx()) * 0.8f);
        float topPy = Math.min(t.offY(), t.hOrig());
        float centrePy = t.hOrig() - t.tilePx() * 0.25f;
        float top = Math.max(0.25f, (centrePy - topPy) / t.pxPerHeight(H));
        if (bush) top = Math.min(top, 1.9f); else top = Math.min(top, 0.75f);
        int planes = bush ? 3 : 2;
        // vary the card angles per tile, and turn a second plant on the same square so the cards never coincide
        float rot = ((x * 31 + y * 17) & 7) * 0.39f + (tileCards++) * 0.61f;
        geo.texture(m);
        for (int i = 0; i < planes; i++) {
            float a = rot + (float) Math.PI * i / planes;
            float dx = (float) Math.cos(a) * half, dz = (float) Math.sin(a) * half;
            geo.quadUV(cx - dx, base, cz - dz, 0, 1, cx + dx, base, cz + dz, 1, 1,
                    cx + dx, base + top, cz + dz, 1, 0, cx - dx, base + top, cz - dz, 0, 0,
                    dz, 0, -dx);
        }
        return true;
    }

    /** Foliage cards from a sprite_models.txt CARD line: material and height (or the art's). */
    private boolean card(SpriteModels.Entry e, TexInfo t, int x, int y, float base) {
        TexInfo m = loose.material(e.material());
        if (m == null) return false;
        float cx = x + 0.5f, cz = y + 0.5f;
        float top = !Float.isNaN(e.height()) ? e.height() : Math.max(0.25f, Math.min(1.2f, t.contentHeight(H)));
        float half = Math.min(0.6f, Math.max(0.25f, top * 0.75f));
        int planes = top > 0.45f ? 3 : 2;
        float rot = ((x * 31 + y * 17) & 7) * 0.39f + (tileCards++) * 0.61f;
        geo.texture(m).color(1, 1, 1);
        float[] tc = TexturePacks.tint(e.material());
        if (tc != null) geo.color(tc[0], tc[1], tc[2]);
        for (int i = 0; i < planes; i++) {
            float a = rot + (float) Math.PI * i / planes;
            float dx = (float) Math.cos(a) * half, dz = (float) Math.sin(a) * half;
            geo.quadUV(cx - dx, base, cz - dz, 0, 1, cx + dx, base, cz + dz, 1, 1,
                    cx + dx, base + top, cz + dz, 1, 0, cx - dx, base + top, cz - dz, 0, 0, dz, 0, -dx);
        }
        geo.untextured().color(1, 1, 1);
        return true;
    }

    // ------------------------------------------------------------------ cutaway

    /**
     * Which walls the iso view cuts down to stubs (the camera may be turned with [ and ]):
     *  - inside a building: that building's walls on the camera's side of the player;
     *  - anywhere: walls standing between the player and the camera, in a narrow band along
     *    the line of sight, so you are never hidden behind a house.
     * Every other building stays whole from every side ("isoCutaway" = "off" keeps all walls).
     */
    private boolean cutN(int x, int y) { return cutEdge(true, x, y); }

    private boolean cutW(int x, int y) { return cutEdge(false, x, y); }

    private boolean cutEdge(boolean north, int x, int y) {
        if (!cutaway || cutOff) return false;
        float px = north ? x + 0.5f : x, py = north ? y : y + 0.5f;     // the wall's middle
        float rx = px - playerX, ry = py - playerY;
        // the camera's side: the wall line must lie between the player and the camera
        float dx = IsoTurn.camDirX(playerIndex), dy = IsoTurn.camDirY(playerIndex);
        float l = (float) Math.sqrt(dx * dx + dy * dy);
        dx /= l; dy /= l;
        float along = rx * dx + ry * dy;
        if (along <= 0f) return false;
        if (north ? !(dy > 0.01f ? y > playerY : dy < -0.01f && y < playerY)
                  : !(dx > 0.01f ? x > playerX : dx < -0.01f && x < playerX)) return false;
        // in the line of sight to the player (screen-space band), close by
        float lateral = Math.abs(rx * dy - ry * dx);
        if (along < 7f && lateral < 1.6f + along * 0.25f) return true;
        // the building the player is in
        if (insideBuilding != null && along < CUTAWAY_RADIUS) {
            IsoGridSquare a = cell.getGridSquare(x, y, curZ);
            IsoGridSquare b = north ? cell.getGridSquare(x, y - 1, curZ) : cell.getGridSquare(x - 1, y, curZ);
            if ((a != null && a.getBuilding() == insideBuilding) || (b != null && b.getBuilding() == insideBuilding)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ textures & light

    private TexInfo texOf(IsoSprite s) {
        if (s == null) return null;
        Texture tex = s.getTextureForCurrentFrame(IsoDirections.N);
        if (tex == null) return null;
        TexInfo hit = texCache.get(tex);
        if (hit != null) return hit;
        int id = tex.getID();
        if (id <= 0 || tex.getWidth() <= 0 || tex.getHeight() <= 0) return null; // not uploaded yet; try next rebuild
        float wOrig = tex.getWidthOrig(), hOrig = tex.getHeightOrig();
        float tile = wOrig >= tilePx ? tilePx : wOrig; // 1x art in a 2x game keeps its own scale
        java.nio.file.Path art = vanilla ? null : TexturePacks.tile(s.getName());
        if (art != null) {
            // a texture pack's picture of the whole frame (any resolution, same proportions)
            String key = art.toString();
            int pid = cairn.render.gl.FileTextures.INSTANCE.id(key);
            if (pid == 0) {
                cairn.render.gl.FileTextures.INSTANCE.request(key, () -> cairn.asset.image.ImageDecoder.decodeFile(art), false, true);
            } else {
                TexInfo t = new TexInfo(pid, 0f, 0f, 1f, 1f, 0f, 0f, wOrig, hOrig, wOrig, hOrig, tile);
                texCache.put(tex, t);
                return t;
            }
            // still loading: the game's own art this time (not cached, so the pack's shows up later)
            return new TexInfo(id, tex.getXStart(), tex.getYStart(), tex.getXEnd(), tex.getYEnd(),
                    tex.getOffsetX(), tex.getOffsetY(), tex.getWidth(), tex.getHeight(), wOrig, hOrig, tile);
        }
        TexInfo t = new TexInfo(id, tex.getXStart(), tex.getYStart(), tex.getXEnd(), tex.getYEnd(),
                tex.getOffsetX(), tex.getOffsetY(), tex.getWidth(), tex.getHeight(), wOrig, hOrig, tile);
        texCache.put(tex, t);
        return t;
    }

    /**
     * A texture pack's top-down picture for this floor (pack.txt "floor" rule or floors/SPRITE.png):
     * world-aligned, so a picture spanning several tiles continues seamlessly. False = none / loading.
     */
    private boolean packFloor(String sprite, int x, int y, float base) {
        if (vanilla) return false;
        Object[] f = TexturePacks.floor(sprite);
        if (f == null) return false;
        java.nio.file.Path img = (java.nio.file.Path) f[0];
        float n = (Float) f[1];
        String key = img + "#tile";
        int id = cairn.render.gl.FileTextures.INSTANCE.id(key);
        if (id == 0) {
            cairn.render.gl.FileTextures.INSTANCE.request(key, () -> cairn.asset.image.ImageDecoder.decodeFile(img), true, true);
            return false;
        }
        float[] tc = TexturePacks.tint(sprite);
        geo.texture(new TexInfo(id, -1e4f, -1e4f, 1e4f, 1e4f, 0, 0, 1, 1, 1, 1, 1));
        if (tc != null) geo.color(tc[0], tc[1], tc[2]); else geo.color(1, 1, 1);
        // keep the numbers small far from the map origin
        float ox = (float) Math.floorMod(x, (int) Math.ceil(n * 64)), oz = (float) Math.floorMod(y, (int) Math.ceil(n * 64));
        float u0 = ox / n, v0 = oz / n, u1 = (ox + 1) / n, v1 = (oz + 1) / n;
        float h = base + 0.002f;
        geo.oneSided(true);
        geo.quadUV(x, h, y, u0, v0, x + 1, h, y, u1, v0, x + 1, h, y + 1, u1, v1, x, h, y + 1, u0, v1, 0, 1, 0);
        geo.oneSided(false);
        geo.untextured().color(1, 1, 1);
        return true;
    }

    private final float[] cornerTmp = new float[3];

    /** Average light of the (up to four) tiles meeting at corner (cx, cy) that share {@code room}. */
    private boolean bakedAo, curbs;

    /** Height of a raised sidewalk, world units (about 12 cm). */
    static final float CURB = 0.12f;
    /** Tiles drawn raised (game x, y, z keys): the game's models standing on them are lifted too (ModelBridge). */
    static final java.util.Set<Long> RAISED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** The world height a model on this tile should stand at, above the floor (0 unless it's a raised sidewalk). */
    public static float raisedAt(float x, float y, float z) {
        if (RAISED.isEmpty() || z >= 0.5f) return 0f;
        return RAISED.contains(pkey((int) Math.floor(x), (int) Math.floor(y), 0)) ? -CURB : 0f;
    }

    /** Outdoor ground-floor road and car park: the game's asphalt street tileset (sits lower when curbs are on). */
    private static boolean raisedPavement(IsoGridSquare q) {
        if (q == null || q.getZ() != 0 || !q.isOutside() || q.has(IsoFlagType.water)) return false;
        IsoObject f = q.getFloor();
        String n = f == null ? null : f.getSpriteName();
        if (n == null || !n.startsWith("blends_street_01")) return false;
        // tickets 15:42-15:50: a road tile wearing a grass/dirt blend (verges, corner islands, diagonal road
        // edges) stays up with the grass instead of sinking with the road
        List<IsoObject> objs = q.getObjects();
        for (int i = 0, c = objs.size(); i < c; i++) {
            IsoObject o = objs.get(i);
            if (o == null || o == f) continue;
            String s = o.getSpriteName();
            if (s != null && (s.startsWith("blends_natural") || s.startsWith("blends_grassoverlays")
                    || s.startsWith("e_newgrass") || s.startsWith("d_generic"))) return false;
        }
        return true;
    }

    /** The curb: a concrete face on each side of a lowered road tile that meets the ground beside it. */
    private void curbFaces(int x, int y, int z, float base, float h, float[] L) {
        geo.untextured().color(0.66f, 0.65f, 0.62f);
        float top = base + 0.002f;
        base = base + h;                      // h is negative: the face runs from the road down below up to the ground
        if (!raisedPavement(cell.getGridSquare(x, y - 1, z))) { geo.light(L[0] * 0.95f, L[1] * 0.95f, L[2] * 0.95f); geo.quad(x + 1, base, y, x, base, y, x, top, y, x + 1, top, y, 0, 0, 1); }
        if (!raisedPavement(cell.getGridSquare(x, y + 1, z))) { geo.light(L[0], L[1], L[2]); geo.quad(x, base, y + 1, x + 1, base, y + 1, x + 1, top, y + 1, x, top, y + 1, 0, 0, -1); }
        if (!raisedPavement(cell.getGridSquare(x - 1, y, z))) { geo.light(L[0] * 0.9f, L[1] * 0.9f, L[2] * 0.9f); geo.quad(x, base, y, x, base, y + 1, x, top, y + 1, x, top, y, 1, 0, 0); }
        if (!raisedPavement(cell.getGridSquare(x + 1, y, z))) { geo.light(L[0] * 0.92f, L[1] * 0.92f, L[2] * 0.92f); geo.quad(x + 1, base, y + 1, x + 1, base, y, x + 1, top, y, x + 1, top, y + 1, -1, 0, 0); }
    }

    /** A floor corner a wall, fence or door frame runs through gets darker: soft shade where walls meet the ground. */
    private float[] ao(float[] c, int cx, int cy, int z) {
        int hits = 0;
        IsoGridSquare a = cell.getGridSquare(cx, cy, z), w = cell.getGridSquare(cx - 1, cy, z), n = cell.getGridSquare(cx, cy - 1, z);
        if (a != null && (a.has(IsoFlagType.WallN) || a.has(IsoFlagType.WallNW) || a.has(IsoFlagType.collideN))) hits++;
        if (a != null && (a.has(IsoFlagType.WallW) || a.has(IsoFlagType.WallNW) || a.has(IsoFlagType.collideW))) hits++;
        if (w != null && (w.has(IsoFlagType.WallN) || w.has(IsoFlagType.collideN))) hits++;
        if (n != null && (n.has(IsoFlagType.WallW) || n.has(IsoFlagType.collideW))) hits++;
        if (hits == 0) return c;
        float k = hits >= 2 ? 0.66f : 0.78f;     // an inside corner is darker than a straight wall
        return new float[]{c[0] * k, c[1] * k, c[2] * k};
    }

    private float[] cornerLight(int cx, int cy, int z, Object room, float[] own) {
        float r = 0, g = 0, b = 0;
        int n = 0;
        for (int dy = -1; dy <= 0; dy++) {
            for (int dx = -1; dx <= 0; dx++) {
                IsoGridSquare q = cell.getGridSquare(cx + dx, cy + dy, z);
                if (q == null || q.getRoom() != room) continue;
                if (q.getLightInfo(playerIndex) == null) continue;
                squareLight(q, playerIndex, cornerTmp);
                r += cornerTmp[0]; g += cornerTmp[1]; b += cornerTmp[2];
                n++;
            }
        }
        if (n == 0) return own;
        return new float[]{r / n, g / n, b / n};
    }

    private float[] light(int x, int y, int z) {
        IsoGridSquare sq = cell.getGridSquare(x, y, z);
        float[] l = new float[3];
        squareLight(sq, playerIndex, l);
        return l;
    }

    // ------------------------------------------------------------------ actors (every frame)

    void actors(IsoCell cell, IsoGameCharacter cameraChar, int playerIndex, float radius, FrameSnapshot out) {
        ActorList a = out.actors;
        float cx = cameraChar.getX(), cy = cameraChar.getY();
        if (centerSet) { cx = centerX + 0.5f; cy = centerY + 0.5f; }        // photo mode: around the camera
        float r2 = radius * radius;
        for (IsoMovingObject m : cell.getObjectList()) {
            if (!(m instanceof IsoGameCharacter c)) continue;
            if (c.isDead() || c.isInvisible()) continue;
            // the game hides what this player can't see (behind walls, outside the view cone): so does Cairn.
            // Its stand-in box showed every zombie in the dark as a green block
            if (c != cameraChar && !(c instanceof IsoPlayer) && c.isAlphaAndTargetZero(playerIndex)) continue;
            float dx = c.getX() - cx, dy = c.getY() - cy;
            if (dx * dx + dy * dy > r2) continue;
            float yaw = (float) Math.atan2(c.getForwardDirectionX(), c.getForwardDirectionY());
            float[] l = lightAt(c.getCurrentSquare(), playerIndex);
            int idx;
            if (c instanceof IsoAnimal) {
                idx = a.add(ActorList.CHARACTER, c.getX(), c.getZ() * H, c.getY(), yaw, 0.3f, 0.8f, 0.6f, 0.55f, 0.42f, 0.3f, l[0], l[1], l[2]);
            } else if (c instanceof IsoZombie) {
                idx = a.add(ActorList.CHARACTER, c.getX(), c.getZ() * H, c.getY(), yaw, 0.26f, 1.72f, 0.16f, 0.45f, 0.5f, 0.4f, l[0], l[1], l[2]);
                // native zombies: clip from what it is doing, a steady phase per zombie
                // Odin draws the far, idle ones; near or hunting zombies keep the game's own model (real clothes, attacks)
                if (cairn.render.NativeCrowd.odinZombie((IsoZombie) c)) {
                    int clip = c.isOnFloor() ? 2 : c.isMoving() ? 0 : 1;
                    a.anim[idx] = clip + ((System.identityHashCode(c) * 0x9E3779B1) >>> 8) / 16777216f * 0.999f;
                }
            } else if (c instanceof IsoPlayer) {
                idx = a.add(ActorList.CHARACTER, c.getX(), c.getZ() * H, c.getY(), yaw, 0.26f, 1.76f, 0.16f, 0.25f, 0.42f, 0.7f, l[0], l[1], l[2]);
            } else {
                idx = a.add(ActorList.CHARACTER, c.getX(), c.getZ() * H, c.getY(), yaw, 0.26f, 1.72f, 0.16f, 0.6f, 0.6f, 0.6f, l[0], l[1], l[2]);
            }
            if (c == cameraChar) a.self = idx;
        }
        doors(out);
        for (BaseVehicle v : cell.getVehicles()) {
            float dx = v.getX() - cx, dy = v.getY() - cy;
            if (dx * dx + dy * dy > r2) continue;
            Vector3f f = v.getForwardVector(tmpVec);
            float yaw = (float) Math.atan2(f.x, f.z);  // physics (x, up, z) == world (x, height, y)
            Vector3f ext = v.getScript() == null ? null : v.getScript().getExtents();
            float w = ext == null ? 1.8f : ext.x, h = ext == null ? 1.5f : ext.y, len = ext == null ? 4.5f : ext.z;
            float[] l = lightAt(v.getCurrentSquare(), playerIndex);
            a.add(ActorList.VEHICLE, v.getX(), v.getZ() * H, v.getY(), yaw, w * 0.5f, h, len * 0.5f, 0.62f, 0.2f, 0.18f, l[0], l[1], l[2]);
        }
    }

    /** The doors swinging this frame, as slabs turning about their hinges (DoorSwings). */
    private void doors(FrameSnapshot out) {
        if (!DoorSwings.any()) return;
        long now = System.nanoTime();
        DoorSwings.each(jobActive || patchActive, s -> {
            float a = DoorSwings.openness(s, now) * (float) (Math.PI / 2);
            // hinge corner, the way the shut door runs from it, and the way it runs once open
            float hx, hz, cx, cz, ox, oz;
            if (s.north) {
                if (s.side == 3) { hx = s.x + 1; hz = s.y; cx = -1; cz = 0; } else { hx = s.x; hz = s.y; cx = 1; cz = 0; }
                ox = 0; oz = 1;
            } else {
                if (s.side == 2) { hx = s.x; hz = s.y + 1; cx = 0; cz = -1; } else { hx = s.x; hz = s.y; cx = 0; cz = 1; }
                ox = 1; oz = 0;
            }
            float c = (float) Math.cos(a), sn = (float) Math.sin(a);
            float dx = c * cx + sn * ox, dz = c * cz + sn * oz;
            // in from the corner as far as the door's frame post, standing a hair inside the tile once open
            float px = hx + dx * 0.06f + ox * 0.058f * sn, pz = hz + dz * 0.06f + oz * 0.058f * sn;
            float[] col = s.sprite == null ? null : tints.of(s.sprite);
            if (col == null) col = new float[]{0.62f, 0.5f, 0.38f};
            float[] l = light(s.x, s.y, s.z);
            out.addDoor(px, s.z * H + 0.005f, pz, dx, dz, 0.88f, H * 0.82f, 0.04f, col[0], col[1], col[2], l[0], l[1], l[2]);
        });
    }

    private final float[] lightTmp = new float[3];

    private float[] lightAt(IsoGridSquare sq, int playerIndex) {
        if (sq == null) { lightTmp[0] = lightTmp[1] = lightTmp[2] = 1f; return lightTmp; }
        squareLight(sq, playerIndex, lightTmp);
        return lightTmp;
    }

    // ------------------------------------------------------------------ untextured fallback colours (sRGB)

    private void floorColor(String n, boolean water) {
        if (water) { geo.color(0.17f, 0.32f, 0.42f); return; }
        if (n == null) { geo.color(0.5f, 0.48f, 0.45f); return; }
        if (n.startsWith("blends_natural_01")) geo.color(0.34f, 0.45f, 0.22f);
        else if (n.startsWith("blends_natural")) geo.color(0.47f, 0.4f, 0.29f);
        else if (n.startsWith("blends_street") || n.contains("street")) geo.color(0.3f, 0.3f, 0.31f);
        else if (n.contains("wood")) geo.color(0.55f, 0.43f, 0.31f);
        else geo.color(0.58f, 0.55f, 0.5f);
    }

    private void wallColor(String n) {
        if (n != null && n.startsWith("walls_interior")) geo.color(0.76f, 0.74f, 0.69f);
        else geo.color(0.68f, 0.66f, 0.61f);
    }

    private static float clampLight(float v) {
        return Math.max(0.03f, Math.min(1.25f, v));
    }
}

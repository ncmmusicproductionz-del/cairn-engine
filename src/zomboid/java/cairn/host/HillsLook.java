package cairn.host;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Experimental, visual only: rolling hills in the 3D view (port of the Cairn360 engine's Hills mod).
 * The game's own world stays flat - movement, zombies, cars and line of sight follow flat ground; Cairn
 * raises the drawn ground (GeometryBuilder.lift) and draws every game model and the camera on top of it.
 * Towns stay level: indoors, roads and pavements, water and squares that aren't loaded count as built up,
 * and the land rises from 3 tiles away from them. Setting "xHills" (Experimental tab), height "hillsTall".
 */
public final class HillsLook {
    private HillsLook() { }

    static float TALL = 32f;
    static final float SPAN = 110f, RIDGES = 0.45f, PEAKS = 0.9f;
    static final float LEVEL_NEAR = 3f, LEVEL_FAR = 18f, MAX_RISE = 1.0f;
    static final int BLOCK = 32, MARGIN = 60, REACH = 60;
    static final long SEED = 42_1955L;
    static final ConcurrentHashMap<Long, byte[]> blocks = new ConcurrentHashMap<>();
    static final ConcurrentHashMap<Long, Float> corners = new ConcurrentHashMap<>();
    static volatile float px, pz;
    private static float clearX = Float.NaN, clearZ;
    private static float lastTall = -1f;

    public static boolean on() { return CairnSettings.flag("xHills", false); }

    /** Main thread, each frame: where the player is; forgets the cache when far moved or the height changed. */
    static void update(float x, float z) {
        px = x; pz = z;
        float tall = CairnSettings.number("hillsTall", 32f, 3f, 90f);
        if (tall != lastTall) { TALL = tall; lastTall = tall; forget(); }
        if (Float.isNaN(clearX) || Math.abs(x - clearX) > 100f || Math.abs(z - clearZ) > 100f) { clearX = x; clearZ = z; blocks.clear(); corners.clear(); }
    }

    static void forget() { blocks.clear(); corners.clear(); }

    /** Main thread (world building): metres up at a point; computes what it needs. */
    public static float at(float x, float z) { return heightCalc(x, z); }   // only installed while hills are on

    /** Any thread (models, camera): only what's already worked out; 0 where nothing is. */
    public static float cached(float x, float z) {
        if (!on()) return 0f;
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        float fx = x - ix, fz = z - iz;
        Float a = corners.get(mix(((long) ix << 32) ^ (iz & 0xffffffffL))), b = corners.get(mix(((long) (ix + 1) << 32) ^ (iz & 0xffffffffL)));
        Float c = corners.get(mix(((long) ix << 32) ^ ((iz + 1) & 0xffffffffL))), d = corners.get(mix(((long) (ix + 1) << 32) ^ ((iz + 1) & 0xffffffffL)));
        if (a == null || b == null || c == null || d == null) return 0f;
        return (a * (1 - fx) + b * fx) * (1 - fz) + (c * (1 - fx) + d * fx) * fz;
    }

    /** Built up (stays level): indoors, roads/pavements/car parks, water, or not loaded. */
    static boolean builtUp(int x, int y) {
        try {
            zombie.iso.IsoCell cell = zombie.iso.IsoWorld.instance.currentCell;
            zombie.iso.IsoGridSquare sq = cell == null ? null : cell.getGridSquare(x, y, 0);
            if (sq == null) return true;
            if (!sq.isOutside() || sq.getRoom() != null || sq.getBuilding() != null) return true;
            if (sq.has(zombie.iso.SpriteDetails.IsoFlagType.water)) return true;
            zombie.iso.IsoObject floor = sq.getFloor();
            String n = floor == null || floor.getSprite() == null ? null : floor.getSprite().getName();
            if (n != null && (n.startsWith("blends_street") || n.startsWith("floors_exterior_street") || n.contains("street")
                    || n.startsWith("floors_exterior_tilesandstone") || n.contains("parking") || n.contains("water"))) return true;
            return false;
        } catch (Throwable t) {
            return true;
        }
    }

    // ------------------------------------------------------------------ the shape

    /** Metres up at a world point: the tile corners around it, blended. */
    static float heightCalc(float x, float z) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        float fx = x - ix, fz = z - iz;
        float a = corner(ix, iz), b = corner(ix + 1, iz), c = corner(ix, iz + 1), d = corner(ix + 1, iz + 1);
        return (a * (1 - fx) + b * fx) * (1 - fz) + (c * (1 - fx) + d * fx) * fz;
    }

    static float corner(int x, int z) {
        // far off (the distant ground, nothing built is loaded there): just the land's shape, worked out fresh
        if (Math.abs(x - px) > 320 || Math.abs(z - pz) > 320) return TALL * shape(x, z);
        long k = mix(((long) x << 32) ^ (z & 0xffffffffL));
        Float got = corners.get(k);
        if (got != null) return got;
        // a corner is as level as the most built-up of the four tiles that meet there
        float near = Math.min(Math.min(dist(x, z), dist(x - 1, z)), Math.min(dist(x, z - 1), dist(x - 1, z - 1)));
        float t = Math.max(0f, Math.min(1f, (near - LEVEL_NEAR) / (LEVEL_FAR - LEVEL_NEAR)));
        float w = t * t * (3 - 2 * t);
        float h = Math.min(TALL * w * shape(x, z), Math.max(0f, near - LEVEL_NEAR) * MAX_RISE);
        if (corners.size() > 3_000_000) corners.clear();
        corners.put(k, h);
        return h;
    }

    /** Scrambles a packed (x, z) so neighbouring corners land far apart in the cache (still one number per corner: the
     *  steps are reversible). Packed as it was, Java hashed it to x ^ z, so every corner on a diagonal collided. */
    static long mix(long v) {
        v ^= v >>> 33; v *= 0xff51afd7ed558ccdL;
        v ^= v >>> 33; v *= 0xc4ceb9fe1a85ec53L;
        v ^= v >>> 33;
        return v;
    }

    /** Tiles from (x, z) to the nearest built-up tile, up to REACH. */
    static float dist(int x, int z) {
        int bx = Math.floorDiv(x, BLOCK), bz = Math.floorDiv(z, BLOCK);
        long k = ((long) bx << 32) ^ (bz & 0xffffffffL);
        byte[] d = blocks.get(k);
        if (d == null) {
            d = block(bx, bz);
            if (blocks.size() > 4000) blocks.clear();
            blocks.put(k, d);
        }
        return d[Math.floorMod(z, BLOCK) * BLOCK + Math.floorMod(x, BLOCK)];
    }

    /** One block's distances: built-up tiles in the block and a margin round it, then a two-pass chamfer. */
    static byte[] block(int bx, int bz) {
        int n = BLOCK + 2 * MARGIN, x0 = bx * BLOCK - MARGIN, z0 = bz * BLOCK - MARGIN;
        int cap = REACH;
        int[] d = new int[n * n];
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) d[j * n + i] = builtUp(x0 + i, z0 + j) ? 0 : cap * 3;
        // 3 along a side, 4 across a corner: close to real distance, in thirds of a tile
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            int v = d[j * n + i];
            if (i > 0) v = Math.min(v, d[j * n + i - 1] + 3);
            if (j > 0) v = Math.min(v, d[(j - 1) * n + i] + 3);
            if (i > 0 && j > 0) v = Math.min(v, d[(j - 1) * n + i - 1] + 4);
            if (i < n - 1 && j > 0) v = Math.min(v, d[(j - 1) * n + i + 1] + 4);
            d[j * n + i] = v;
        }
        for (int j = n - 1; j >= 0; j--) for (int i = n - 1; i >= 0; i--) {
            int v = d[j * n + i];
            if (i < n - 1) v = Math.min(v, d[j * n + i + 1] + 3);
            if (j < n - 1) v = Math.min(v, d[(j + 1) * n + i] + 3);
            if (i < n - 1 && j < n - 1) v = Math.min(v, d[(j + 1) * n + i + 1] + 4);
            if (i > 0 && j < n - 1) v = Math.min(v, d[(j + 1) * n + i - 1] + 4);
            d[j * n + i] = v;
        }
        byte[] out = new byte[BLOCK * BLOCK];
        for (int j = 0; j < BLOCK; j++) for (int i = 0; i < BLOCK; i++) out[j * BLOCK + i] = (byte) Math.min(cap, d[(j + MARGIN) * n + i + MARGIN] / 3);
        return out;
    }

    /** The land's shape at a tile corner, 0 (valley floor) to about 1 + PEAKS (top of a big peak). */
    static float shape(float x, float z) {
        float u = x / SPAN, v = z / SPAN;
        // warp the coordinates a little so ridges wind instead of running in straight lines
        float wu = u + 0.6f * (noise(u * 0.7f + 11.3f, v * 0.7f, 7) - 0.5f), wv = v + 0.6f * (noise(u * 0.7f, v * 0.7f + 5.1f, 8) - 0.5f);
        float rolling = fbm(wu, wv);
        // ridges: the fold of a second noise, sharp at the top
        float r = 1f - Math.abs(2f * fbm(wu * 1.3f + 3.7f, wv * 1.3f + 9.2f) - 1f);
        float ridge = r * r * r;
        float land = (1f - RIDGES) * Math.max(0f, (rolling - 0.28f) / 0.72f) + RIDGES * ridge * Math.min(1f, rolling * 1.6f);
        // valleys: low ground cuts down to nothing
        land = Math.max(0f, land * 1.25f - 0.08f);
        // now and then a big lone peak, rising out of the rest
        float p = noise(u * 0.35f + 21.7f, v * 0.35f + 4.4f, 9);
        float peak = Math.max(0f, (p - 0.72f) / 0.28f);
        land += PEAKS * peak * peak * (0.5f + 0.5f * rolling);
        return land;
    }

    // ------------------------------------------------------------------ smooth noise, 0..1

    static float fbm(float x, float z) {
        float sum = 0f, amp = 0.55f, norm = 0f;
        for (int o = 0; o < 4; o++) {
            sum += amp * noise(x, z, o);
            norm += amp;
            x *= 2.03f; z *= 2.03f; amp *= 0.45f;
        }
        return sum / norm;
    }

    static float noise(float x, float z, int octave) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        float fx = x - ix, fz = z - iz;
        fx = fx * fx * fx * (fx * (fx * 6 - 15) + 10);
        fz = fz * fz * fz * (fz * (fz * 6 - 15) + 10);
        float a = hash(ix, iz, octave), b = hash(ix + 1, iz, octave), c = hash(ix, iz + 1, octave), d = hash(ix + 1, iz + 1, octave);
        return (a * (1 - fx) + b * fx) * (1 - fz) + (c * (1 - fx) + d * fx) * fz;
    }

    static float hash(int x, int z, int o) {
        long h = SEED + x * 0x9E3779B97F4A7C15L + z * 0xC2B2AE3D27D4EB4FL + o * 0x165667B19E3779F9L;
        h ^= h >>> 33; h *= 0xff51afd7ed558ccdL; h ^= h >>> 33; h *= 0xc4ceb9fe1a85ec53L; h ^= h >>> 33;
        return (h >>> 40) / (float) (1L << 24);
    }
}

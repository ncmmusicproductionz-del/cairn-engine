/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the static batch (layout in {@link StaticBatch}). Geometry is bucketed by GL texture
 * so each atlas page is one draw call.
 *
 * Texturing modes:
 *  - untextured: plain vertex colour.
 *  - iso projection ({@link #project}): every vertex samples the game sprite at the pixel where
 *    the game's isometric view would draw that 3D point. Seen from the iso camera the result
 *    is exactly the 2D art; from other angles the art wraps onto the 3D shape.
 *  - explicit UVs ({@link #quadUV}), for billboards.
 *
 * Faces are given as four corners plus an outward normal; winding is fixed automatically.
 */
public final class GeometryBuilder {

    private final float levelHeight;
    private final Map<Long, Bucket> buckets = new LinkedHashMap<>();
    private int layer;
    private boolean oneSided;
    private Bucket cur;
    /** While drawing a wall face: sample the art on the wall's own plane (see {@link #edgeN}). */
    private int snapAxis;          // 0 none, 1 = v (north edge), 2 = u (west edge)
    private float snapValue;
    /** Where the game's wall art stands relative to its tile edge (measured on the 2x wall sprites). */
    static final float ART_N = 1f / 16f, ART_W = 1f / 32f;

    private float cr = 1, cg = 1, cb = 1, lr = 1, lg = 1, lb = 1;
    /** Material tag in the light's fourth channel: 0 = plain, 2 = water (models read 1, GL's default). */
    private float mat;
    public static final float MAT_WATER = 2f;
    /** Trees (trunk and crown): thinned out around the player when they stand behind them (see-through, like the game). */
    public static final float MAT_TREE = 3f;
    /** Door slabs: see-through art (glass panes) is dithered by its alpha instead of cut away. */
    public static final float MAT_GLASS = 4f;
    private TexInfo tex = TexInfo.NONE;
    private boolean projecting;
    /** Floors: sample this far (tiles) inside the tile's diamond, so its soft edge never shows as a seam. */
    private float inset;
    private float projX, projZ, projBase;
    /** Faces turned away from the iso camera sample the art of the shape turned half round (see {@link #turnBacks}). */
    private boolean turn;
    private float turnX, turnZ;

    /** One section's vertices while building: packed (StaticBatch layout), grown as needed, kept for the next build. */
    private static final class Bucket {
        java.nio.ByteBuffer v = java.nio.ByteBuffer.allocate(StaticBatch.STRIDE * 6 * 64).order(java.nio.ByteOrder.nativeOrder());
        int count;
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, z0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE, z1 = -Float.MAX_VALUE;

        void clear() {
            v.clear();
            count = 0;
            x0 = y0 = z0 = Float.MAX_VALUE;
            x1 = y1 = z1 = -Float.MAX_VALUE;
        }
    }

    /**
     * Buckets from the last build, emptied and reused (less garbage on every rebuild). Capped at
     * {@link #SPARE_BYTES} in all: the builder must not keep a second copy of the world around.
     */
    private final java.util.ArrayDeque<Bucket> spare = new java.util.ArrayDeque<>();
    private long spareBytes;
    static final long SPARE_BYTES = 12L << 20;
    /** Chunk of the face being written (see {@link StaticBatch#CHUNK}). */
    private int chunk;
    /** Room group of the faces being written (0: none). Grouped faces form sections of their own, with chunk id -group, that the renderer can leave out when nobody can see into the room. */
    private int group;
    public GeometryBuilder group(int g) { group = Math.max(0, Math.min(0x3FFFFF, g)); return this; }
    public int group() { return group; }
    /** Ground shape: metres added to every vertex at world (x, z). Null keeps the world flat. */
    public interface Lift { float at(float x, float z); }
    public Lift lift;

    public GeometryBuilder(float levelHeight) {
        this.levelHeight = levelHeight;
        untextured();
    }

    public void reset() {
        field = false;
        turn = false;
        for (Bucket b : buckets.values()) {
            // keep small buffers for the next build (big ones go: they'd hold the world twice)
            int cap = b.v.capacity();
            if (cap <= (1 << 20) && spareBytes + cap <= SPARE_BYTES) { b.clear(); spare.add(b); spareBytes += cap; }
        }
        buckets.clear();
        layer = 0;
        oneSided = false;
        snapAxis = 0;
        mat = 0;
        untextured();
    }

    /**
     * Decal layer for following faces (0 = surface). Layered faces lie on a surface (floor
     * overlays, rugs, wallpaper) and are drawn with polygon offset, so they never flicker.
     */
    public GeometryBuilder layer(int l) {
        layer = Math.max(0, Math.min(StaticBatch.MAX_LAYER, l));
        cur = bucket(tex.glId());
        return this;
    }

    /**
     * One-sided mode for following faces: they are drawn with back-face culling. For surfaces
     * that come with their own back (a floor and its underside, the two faces of a wall), so the
     * hidden one can never fight its way through the visible one.
     */
    public GeometryBuilder oneSided(boolean on) {
        if (oneSided != on) { oneSided = on; cur = bucket(tex.glId()); }
        return this;
    }

    public boolean isOneSided() { return oneSided; }

    /** The current decal layer. */
    public int currentLayer() { return layer; }

    public int vertexCount() {
        int n = 0;
        for (Bucket b : buckets.values()) n += b.count;
        return n;
    }

    // ------------------------------------------------------------------ state

    public GeometryBuilder color(float r, float g, float b) { cr = r; cg = g; cb = b; return this; }

    public GeometryBuilder light(float r, float g, float b) { lr = r; lg = g; lb = b; return this; }

    /** Material tag for following faces (0 = plain, {@link #MAT_WATER}). */
    public GeometryBuilder material(float m) { mat = m; return this; }

    private boolean field;
    private float fieldX, fieldZ;
    private final float[] fieldC = new float[12];

    /**
     * Smooth light over one tile: following vertices take their light from the four corner
     * colours (c00 at (x0, z0), c10 at x0 + 1, c01 at z0 + 1, c11 at both), so the game's per-tile
     * light blends across tiles instead of showing squares. Until {@link #noLightField()}.
     */
    public GeometryBuilder lightField(float x0, float z0, float[] c00, float[] c10, float[] c01, float[] c11) {
        field = true;
        fieldX = x0;
        fieldZ = z0;
        System.arraycopy(c00, 0, fieldC, 0, 3);
        System.arraycopy(c10, 0, fieldC, 3, 3);
        System.arraycopy(c01, 0, fieldC, 6, 3);
        System.arraycopy(c11, 0, fieldC, 9, 3);
        return this;
    }

    public GeometryBuilder noLightField() { field = false; return this; }

    public GeometryBuilder untextured() {
        tex = TexInfo.NONE;
        projecting = false;
        cur = bucket(0);
        return this;
    }

    /** Explicit-UV mode with this texture (use {@link #quadUV}). */
    public GeometryBuilder texture(TexInfo t) {
        tex = t;
        projecting = false;
        cur = bucket(t.glId());
        return this;
    }

    /** Iso projection of {@code t} for the tile at (tileX, tileY) whose floor is at height baseY. */
    public GeometryBuilder project(TexInfo t, float tileX, float tileY, float baseY) {
        tex = t;
        projecting = true;
        inset = 0f;
        projX = tileX;
        projZ = tileY;
        projBase = baseY;
        cur = bucket(t.glId());
        return this;
    }

    /**
     * Projection for a floor tile: like {@link #project}, but the picture is sampled slightly inside
     * the tile's diamond. The game's floor art fades out over its last pixels (the tiles overlap
     * on screen); stretched over a square tile that fade shows as thin seams between tiles that
     * shimmer as the camera moves.
     */
    public GeometryBuilder projectFloor(TexInfo t, float tileX, float tileY, float baseY) {
        project(t, tileX, tileY, baseY);
        inset = 0.03f;
        return this;
    }

    /**
     * While projecting: faces the iso camera never sees (turned north or west) take the art of the
     * shape turned half round about the upright axis through (cx, cz), i.e. the art of the side
     * that faces the camera. A shape seen from behind then shows its picture the right way round
     * instead of the smear of whatever the iso view draws in front of it. Until {@link #noTurn()}.
     */
    public GeometryBuilder turnBacks(float cx, float cz) {
        turn = true;
        turnX = cx;
        turnZ = cz;
        return this;
    }

    public GeometryBuilder noTurn() { turn = false; return this; }

    private Bucket bucket(int id) {
        long k = ((long) layer << 32) | (oneSided ? 1L << 40 : 0L) | ((long) (chunk & 0x3FFFFF) << 41) | (chunk < 0 ? 1L << 63 : 0L) | (id & 0xFFFFFFFFL);
        Bucket b = buckets.get(k);
        if (b == null) {
            if (spare.isEmpty()) {
                b = new Bucket();
            } else {
                b = spare.poll();
                spareBytes -= b.v.capacity();
            }
            buckets.put(k, b);
        }
        return b;
    }

    /** The chunk a point lies in (16 x 16 tiles), packed as 11 + 11 bits. */
    private static int chunkOf(float x, float z) {
        int cx = (int) Math.floor(x / StaticBatch.CHUNK), cz = (int) Math.floor(z / StaticBatch.CHUNK);
        return ((cx & 0x7FF) << 11) | (cz & 0x7FF);
    }

    /** Puts the next face in the chunk of (x, z): the bucket follows. */
    private void faceAt(float x, float z) {
        int c = group > 0 ? (group & 0x3FFFFF) | 0x80000000 : chunkOf(x, z);
        if (c != chunk) { chunk = c; cur = bucket(tex.glId()); }
    }

    // ------------------------------------------------------------------ primitives

    /** Quad from four corners (any winding) facing along normal n. */
    public void quad(float ax, float ay, float az, float bx, float by, float bz,
                     float cx, float cy, float cz, float dx, float dy, float dz,
                     float nx, float ny, float nz) {
        quadUV(ax, ay, az, 0, 0, bx, by, bz, 0, 0, cx, cy, cz, 0, 0, dx, dy, dz, 0, 0, nx, ny, nz);
    }

    /** Quad with explicit UVs per corner (ignored while projecting). */
    public void quadUV(float ax, float ay, float az, float au, float av,
                       float bx, float by, float bz, float bu, float bv,
                       float cx, float cy, float cz, float cu, float cv,
                       float dx, float dy, float dz, float du, float dv,
                       float nx, float ny, float nz) {
        faceAt((ax + cx) * 0.5f, (az + cz) * 0.5f);
        float ux = bx - ax, uy = by - ay, uz = bz - az;
        float wx = cx - ax, wy = cy - ay, wz = cz - az;
        float px = uy * wz - uz * wy, py = uz * wx - ux * wz, pz = ux * wy - uy * wx;
        if (px * nx + py * ny + pz * nz >= 0) {
            vert(ax, ay, az, au, av, nx, ny, nz); vert(bx, by, bz, bu, bv, nx, ny, nz); vert(cx, cy, cz, cu, cv, nx, ny, nz);
            vert(ax, ay, az, au, av, nx, ny, nz); vert(cx, cy, cz, cu, cv, nx, ny, nz); vert(dx, dy, dz, du, dv, nx, ny, nz);
        } else {
            vert(ax, ay, az, au, av, nx, ny, nz); vert(cx, cy, cz, cu, cv, nx, ny, nz); vert(bx, by, bz, bu, bv, nx, ny, nz);
            vert(ax, ay, az, au, av, nx, ny, nz); vert(dx, dy, dz, du, dv, nx, ny, nz); vert(cx, cy, cz, cu, cv, nx, ny, nz);
        }
    }

    /**
     * Quad with explicit UVs and a normal per corner (smooth shading: round parts, bevels).
     * The face normal (fn) decides the winding; each corner is lit with its own normal.
     */
    public void quadUVN(float ax, float ay, float az, float au, float av, float[] na,
                        float bx, float by, float bz, float bu, float bv, float[] nb,
                        float cx, float cy, float cz, float cu, float cv, float[] nc,
                        float dx, float dy, float dz, float du, float dv, float[] nd,
                        float fnx, float fny, float fnz) {
        faceAt((ax + cx) * 0.5f, (az + cz) * 0.5f);
        float ux = bx - ax, uy = by - ay, uz = bz - az;
        float wx = cx - ax, wy = cy - ay, wz = cz - az;
        float px = uy * wz - uz * wy, py = uz * wx - ux * wz, pz = ux * wy - uy * wx;
        if (px * fnx + py * fny + pz * fnz >= 0) {
            vert(ax, ay, az, au, av, na[0], na[1], na[2]); vert(bx, by, bz, bu, bv, nb[0], nb[1], nb[2]); vert(cx, cy, cz, cu, cv, nc[0], nc[1], nc[2]);
            vert(ax, ay, az, au, av, na[0], na[1], na[2]); vert(cx, cy, cz, cu, cv, nc[0], nc[1], nc[2]); vert(dx, dy, dz, du, dv, nd[0], nd[1], nd[2]);
        } else {
            vert(ax, ay, az, au, av, na[0], na[1], na[2]); vert(cx, cy, cz, cu, cv, nc[0], nc[1], nc[2]); vert(bx, by, bz, bu, bv, nb[0], nb[1], nb[2]);
            vert(ax, ay, az, au, av, na[0], na[1], na[2]); vert(dx, dy, dz, du, dv, nd[0], nd[1], nd[2]); vert(cx, cy, cz, cu, cv, nc[0], nc[1], nc[2]);
        }
    }

    // ------------------------------------------------------------------ detail by distance

    private float detailX = Float.NaN, detailZ, detailR2;
    private Shaper bevels;

    /** Pieces within r tiles of (x, z) get the fine mesh (bevelled edges, rounder parts); further ones the plain one. */
    public GeometryBuilder detailAround(float x, float z, float r) {
        detailX = x; detailZ = z; detailR2 = r * r;
        return this;
    }

    /** No distance limit: everything gets the fine mesh (tests, photo mode). */
    public GeometryBuilder detailEverywhere() { detailX = Float.NaN; detailR2 = Float.MAX_VALUE; return this; }

    /** Fine meshes off everywhere (the "Detailed 3D shapes" setting off). */
    public GeometryBuilder detailNowhere() { detailX = Float.NaN; detailR2 = -1; return this; }

    /** Whether a piece at (x, z) gets the fine mesh. */
    public boolean fine(float x, float z) {
        if (detailR2 < 0) return false;
        if (Float.isNaN(detailX)) return true;
        float dx = x - detailX, dz = z - detailZ;
        return dx * dx + dz * dz <= detailR2;
    }

    /** Triangle with explicit UVs (ignored while projecting), facing along normal n. */
    public void triUV(float ax, float ay, float az, float au, float av,
                      float bx, float by, float bz, float bu, float bv,
                      float cx, float cy, float cz, float cu, float cv,
                      float nx, float ny, float nz) {
        faceAt((ax + bx + cx) / 3f, (az + bz + cz) / 3f);
        float ux = bx - ax, uy = by - ay, uz = bz - az;
        float wx = cx - ax, wy = cy - ay, wz = cz - az;
        float px = uy * wz - uz * wy, py = uz * wx - ux * wz, pz = ux * wy - uy * wx;
        if (px * nx + py * ny + pz * nz >= 0) {
            vert(ax, ay, az, au, av, nx, ny, nz); vert(bx, by, bz, bu, bv, nx, ny, nz); vert(cx, cy, cz, cu, cv, nx, ny, nz);
        } else {
            vert(ax, ay, az, au, av, nx, ny, nz); vert(cx, cy, cz, cu, cv, nx, ny, nz); vert(bx, by, bz, bu, bv, nx, ny, nz);
        }
    }

    /** Current vertex colour (sRGB). */
    public float[] colorNow() { return new float[]{cr, cg, cb}; }

    /** Current light. */
    public float[] lightNow() { return new float[]{lr, lg, lb}; }

    /** Horizontal tile-sized quad at height y, facing up (or down). */
    public void horizontal(float x0, float z0, float x1, float z1, float y, boolean up) {
        quad(x0, y, z0, x0, y, z1, x1, y, z1, x1, y, z0, 0, up ? 1 : -1, 0);
    }

    /**
     * A sloped surface over [x0,x1] x [z0,z1] with a height per corner
     * (hNW = at (x0,z0), hNE = (x1,z0), hSE = (x1,z1), hSW = (x0,z1)), facing up.
     */
    public void slope(float x0, float z0, float x1, float z1, float hNW, float hNE, float hSE, float hSW) {
        // Upward normal of the plane through three corners.
        float ax = x1 - x0, ay = hNE - hNW, az = 0;
        float bx = 0, by = hSW - hNW, bz = z1 - z0;
        float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        if (ny < 0) { nx = -nx; ny = -ny; nz = -nz; }
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        quad(x0, hNW, z0, x1, hNE, z0, x1, hSE, z1, x0, hSW, z1, nx / len, ny / len, nz / len);
    }

    /**
     * Vertical quad along the north edge of a tile (plane z = const), both faces, one-sided each.
     * The two faces stand {@code inset} either side of the edge, but the art is sampled on the
     * edge itself, where the game draws it: sampled at the offset faces it would slide sideways
     * by a few pixels, leaving see-through slits at every wall seam that crawl as the camera moves.
     */
    public void edgeN(float x0, float x1, float z, float y0, float y1, float inset,
                      float frontR, float frontG, float frontB, float backR, float backG, float backB) {
        edgeN(x0, x1, z, y0, y1, inset, frontR, frontG, frontB, backR, backG, backB, FRONT | BACK);
    }

    /** Faces of an edge plane: FRONT = south / east facing, BACK = north / west facing. */
    public static final int FRONT = 1, BACK = 2;

    /** Vertical quad along the north edge, only the faces asked for (each may wear its own texture). */
    public void edgeN(float x0, float x1, float z, float y0, float y1, float inset,
                      float frontR, float frontG, float frontB, float backR, float backG, float backB, int faces) {
        // Front = the south-facing side (+z), back = north-facing (-z).
        boolean was = oneSided;
        oneSided(true);
        snapAxis = 1; snapValue = z;
        if ((faces & FRONT) != 0) {
            light(frontR, frontG, frontB);
            quad(x0, y0, z + inset, x1, y0, z + inset, x1, y1, z + inset, x0, y1, z + inset, 0, 0, 1);
        }
        if ((faces & BACK) != 0) {
            light(backR, backG, backB);
            quad(x0, y0, z - inset, x1, y0, z - inset, x1, y1, z - inset, x0, y1, z - inset, 0, 0, -1);
        }
        snapAxis = 0;
        oneSided(was);
    }

    /** Vertical quad along the west edge of a tile (plane x = const), both faces. */
    public void edgeW(float z0, float z1, float x, float y0, float y1, float inset,
                      float frontR, float frontG, float frontB, float backR, float backG, float backB) {
        edgeW(z0, z1, x, y0, y1, inset, frontR, frontG, frontB, backR, backG, backB, FRONT | BACK);
    }

    /** Vertical quad along the west edge, only the faces asked for. */
    public void edgeW(float z0, float z1, float x, float y0, float y1, float inset,
                      float frontR, float frontG, float frontB, float backR, float backG, float backB, int faces) {
        // Front = the east-facing side (+x), back = west-facing (-x).
        boolean was = oneSided;
        oneSided(true);
        snapAxis = 2; snapValue = x;
        if ((faces & FRONT) != 0) {
            light(frontR, frontG, frontB);
            quad(x + inset, y0, z0, x + inset, y0, z1, x + inset, y1, z1, x + inset, y1, z0, 1, 0, 0);
        }
        if ((faces & BACK) != 0) {
            light(backR, backG, backB);
            quad(x - inset, y0, z0, x - inset, y0, z1, x - inset, y1, z1, x - inset, y1, z0, -1, 0, 0);
        }
        snapAxis = 0;
        oneSided(was);
    }

    /**
     * Box with its base centered at (cx, y0, cz), half extents hx/hz, height h, rotated by yaw
     * (radians, counter-clockwise seen from above). Bottom face is skipped when {@code bottom} is false.
     */
    public void box(float cx, float y0, float cz, float hx, float h, float hz, float yaw, boolean bottom) {
        if (fine(cx, cz) && Math.min(hx, hz) * 2f >= 0.04f && h >= 0.04f) {
            // near the camera: the same box with bevelled edges (the art is projected as before,
            // so the iso view looks the same)
            if (bevels == null) bevels = new Shaper(this);
            boolean was = projecting;
            bevels.place(cx, y0, cz, yaw).box(Shaper.KEEP, -hx, hx, 0f, h, -hz, hz,
                    bottom ? Shaper.ALL : Shaper.ALL & ~Shaper.BOTTOM, null);
            projecting = was;
            return;
        }
        float c = (float) Math.cos(yaw), s = (float) Math.sin(yaw);
        float[] lx = {-hx, hx, hx, -hx};
        float[] lz = {-hz, -hz, hz, hz};
        float[] wx = new float[4], wz = new float[4];
        for (int i = 0; i < 4; i++) {
            wx[i] = cx + lx[i] * c + lz[i] * s;
            wz[i] = cz - lx[i] * s + lz[i] * c;
        }
        float y1 = y0 + h;
        quad(wx[0], y1, wz[0], wx[1], y1, wz[1], wx[2], y1, wz[2], wx[3], y1, wz[3], 0, 1, 0);
        if (bottom) quad(wx[0], y0, wz[0], wx[1], y0, wz[1], wx[2], y0, wz[2], wx[3], y0, wz[3], 0, -1, 0);
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) & 3;
            float ex = wx[j] - wx[i], ez = wz[j] - wz[i];
            float len = (float) Math.sqrt(ex * ex + ez * ez);
            float nx = ez / len, nz = -ex / len;
            float mx = (wx[i] + wx[j]) * 0.5f - cx, mz = (wz[i] + wz[j]) * 0.5f - cz;
            if (nx * mx + nz * mz < 0) { nx = -nx; nz = -nz; }
            quad(wx[i], y0, wz[i], wx[j], y0, wz[j], wx[j], y1, wz[j], wx[i], y1, wz[i], nx, 0, nz);
        }
    }

    // ------------------------------------------------------------------ output

    public StaticBatch build(long version, List<BoundObject> bound, float centerX, float centerZ, float radius) {
        int total = 0;
        for (Bucket b : buckets.values()) total += b.count;
        java.nio.ByteBuffer all = java.nio.ByteBuffer.allocateDirect(Math.max(1, total) * StaticBatch.STRIDE).order(java.nio.ByteOrder.nativeOrder());
        List<StaticBatch.Section> sections = new ArrayList<>();
        int off = 0;
        for (int l = 0; l <= StaticBatch.MAX_LAYER; l++) {
            for (Map.Entry<Long, Bucket> e : buckets.entrySet()) {
                if ((int) ((e.getKey() >>> 32) & 0xFF) != l) continue;
                Bucket b = e.getValue();
                if (b.count == 0) continue;
                java.nio.ByteBuffer src = b.v.duplicate();
                src.flip();
                all.put(src);
                boolean one = (e.getKey() & (1L << 40)) != 0;
                int ch = (int) ((e.getKey() >>> 41) & 0x3FFFFF);
                if (e.getKey() < 0) ch = -ch;      // a room group, not a chunk
                sections.add(new StaticBatch.Section((int) (long) e.getKey(), off, b.count, l, one, ch,
                        new float[]{b.x0, b.y0, b.z0, b.x1, b.y1, b.z1}));
                off += b.count;
            }
        }
        all.flip();
        reset();   // the buckets' data is in the batch now: let it go (small buffers are kept for reuse)
        return new StaticBatch(version, all, total, sections, bound, centerX, centerZ, radius);
    }

    /** float -> IEEE half (normal range; tiny values become 0). Java 17 has no Float.floatToFloat16. */
    static short half(float f) {
        int bits = Float.floatToRawIntBits(f);
        int sign = (bits >>> 16) & 0x8000;
        int exp = ((bits >>> 23) & 0xFF) - 127 + 15;
        int mant = bits & 0x7FFFFF;
        if (exp <= 0) return (short) sign;
        if (exp >= 31) return (short) (sign | 0x7BFF);                      // clamp to the largest half
        int h = sign | (exp << 10) | (mant >>> 13);
        if ((mant & 0x1000) != 0) h++;                                       // round
        return (short) h;
    }

    private static byte snorm(float v) { return (byte) Math.round(Math.max(-1f, Math.min(1f, v)) * 127f); }

    /**
     * The art rect is packed to 16 bits rounded outward: the shader discards pixels outside it,
     * and faces whose uv lies exactly on the rect's edge (sides seen edge-on in the sprite) would
     * vanish if it were rounded inward.
     */
    static short unormDown(float v) { return (short) Math.floor(Math.max(0f, Math.min(1f, v)) * 65535f); }

    static short unormUp(float v) { return (short) Math.ceil(Math.max(0f, Math.min(1f, v)) * 65535f); }

    private void vert(float x, float y, float z, float eu, float ev, float nx, float ny, float nz) {
        Bucket b = cur;
        float u, v;
        TexInfo t = tex;
        if (projecting) {
            float lu = x - projX, lv = z - projZ, lh = y - projBase;
            if (turn && nx + nz < -0.05f) {
                lu = 2f * turnX - x - projX;
                lv = 2f * turnZ - z - projZ;
            }
            if (snapAxis == 1) {
                // Wall face on a north edge: sample on the plane the game's art is drawn on (its
                // front face stands 1/16 tile south of the edge), half a texel inside its ends.
                lv = snapValue - projZ + ART_N;
                float e = 1f / t.tilePx();
                lu = e + lu * (1f - 2f * e);
            } else if (snapAxis == 2) {
                lu = snapValue - projX + ART_W;   // west walls: 1/32 tile east of the edge
                float e = 1f / t.tilePx();
                lv = e + lv * (1f - 2f * e);
            }
            if (inset > 0f) {
                float k = 1f - 2f * inset;
                lu = 0.5f + (lu - 0.5f) * k;
                lv = 0.5f + (lv - 0.5f) * k;
            }
            u = t.s(t.px(lu, lv));
            v = t.t(t.py(lu, lv, lh, levelHeight));
        } else {
            u = eu;
            v = ev;
        }
        float lr0, lg0, lb0;
        if (field) {
            float fu = Math.max(0f, Math.min(1f, x - fieldX)), fv = Math.max(0f, Math.min(1f, z - fieldZ));
            float w00 = (1 - fu) * (1 - fv), w10 = fu * (1 - fv), w01 = (1 - fu) * fv, w11 = fu * fv;
            float[] c = fieldC;
            lr0 = c[0] * w00 + c[3] * w10 + c[6] * w01 + c[9] * w11;
            lg0 = c[1] * w00 + c[4] * w10 + c[7] * w01 + c[10] * w11;
            lb0 = c[2] * w00 + c[5] * w10 + c[8] * w01 + c[11] * w11;
        } else {
            lr0 = lr; lg0 = lg; lb0 = lb;
        }
        float s0, t0, s1, t1;
        if (t.glId() == 0) {
            s0 = t0 = s1 = t1 = 0;                                           // empty rect: never clip
        } else {
            s0 = Math.min(t.s0(), t.s1()); t0 = Math.min(t.t0(), t.t1());
            s1 = Math.max(t.s0(), t.s1()); t1 = Math.max(t.t0(), t.t1());
            // A rect that isn't a part of the atlas (tiling materials, pack floors: +-1e4) can't be
            // packed in 16 bits; it means "the whole texture, repeated": never clip.
            if (s0 < 0f || t0 < 0f || s1 > 1f || t1 > 1f) s0 = t0 = s1 = t1 = 0;
        }
        java.nio.ByteBuffer a = b.v;
        if (a.remaining() < StaticBatch.STRIDE) {
            java.nio.ByteBuffer g = java.nio.ByteBuffer.allocate(a.capacity() * 2).order(java.nio.ByteOrder.nativeOrder());
            a.flip();
            g.put(a);
            b.v = a = g;
        }
        if (lift != null) y += lift.at(x, z);
        a.putFloat(x).putFloat(y).putFloat(z);
        a.put(snorm(nx)).put(snorm(ny)).put(snorm(nz)).put((byte) 0);
        a.putShort(half(cr)).putShort(half(cg)).putShort(half(cb)).putShort(half(1f));
        a.putShort(half(lr0)).putShort(half(lg0)).putShort(half(lb0)).putShort(half(mat));
        a.putFloat(u).putFloat(v);
        a.putShort(unormDown(s0)).putShort(unormDown(t0)).putShort(unormUp(s1)).putShort(unormUp(t1));
        b.count++;
        if (x < b.x0) b.x0 = x; if (x > b.x1) b.x1 = x;
        if (y < b.y0) b.y0 = y; if (y > b.y1) b.y1 = y;
        if (z < b.z0) b.z0 = z; if (z > b.z1) b.z1 = z;
    }
}

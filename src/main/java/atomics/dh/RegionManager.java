/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Decides which 128x128-tile regions are needed at which detail level, builds their meshes on
 * background threads and uploads finished meshes on the render thread within a per-frame budget.
 * update()/draw state is render-thread only.
 */
final class RegionManager {
    static final int RS = 128;
    private static final int UPLOAD_BUDGET = 3 << 20; // bytes per frame
    private static final int HYSTERESIS = 24;

    /**
     * The far ring (view distance past {@link #NEAR}, up to the whole map): 512x512-tile blocks of
     * 4 x 4 regions merged into one mesh at the coarsest level (16x16-tile cells, no trees), so
     * the whole map is a few thousand draws and a few tens of MB at most.
     */
    static final int NEAR = 4096, FB = 4, FAR_LEVEL = 4;

    static final class Region {
        final int rx, ry; final long key;
        /** Side in tiles: RS, or RS * FB for a far block. */
        int size = RS;
        int level = -1, version = -1, vao, vbo, ibo, count, bytes;
        int pending = -1;
        long seen; float dist;
        Region(int rx, int ry, long key) { this.rx = rx; this.ry = ry; this.key = key; }
    }

    private final HashMap<Long, Region> regions = new HashMap<>();
    private final ConcurrentHashMap<Long, Integer> wanted = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<MeshBuilder.Mesh> ready = new ConcurrentLinkedQueue<>();
    final ArrayList<Region> drawList = new ArrayList<>();
    final CellCache cells = new CellCache();
    private final AtomicLong generation = new AtomicLong(1);
    private final AtomicInteger queued = new AtomicInteger();
    private final ThreadPoolExecutor pool;
    private final ThreadLocal<MeshBuilder> builders = ThreadLocal.withInitial(MeshBuilder::new);
    long gpuBytes; int triangles;

    RegionManager() {
        int threads = Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 3));
        pool = new ThreadPoolExecutor(threads, threads, 30, TimeUnit.SECONDS, new PriorityBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "AtomicsDH-LOD");
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            return t;
        });
        pool.allowCoreThreadTimeOut(true);
    }

    int regionCount() { return regions.size(); }

    /** Far blocks with a mesh on the GPU (the unlimited view's far ring). */
    int farDrawn() { int n = 0; for (Region r : drawList) if (r.size > RS) n++; return n; }
    int queued() { return queued.get(); }

    private final class Job implements Runnable, Comparable<Job> {
        final long key, gen; final int rx, ry, level, version; final float prio;
        final boolean far;
        Job(long key, int rx, int ry, int level, int version, float prio, long gen) { this(key, rx, ry, level, version, prio, gen, false); }
        Job(long key, int rx, int ry, int level, int version, float prio, long gen, boolean far) {
            this.key = key; this.rx = rx; this.ry = ry; this.level = level; this.version = version; this.prio = prio; this.gen = gen; this.far = far;
        }
        public int compareTo(Job o) { return Float.compare(prio, o.prio); }
        public void run() {
            queued.decrementAndGet();
            MeshBuilder.Mesh m;
            Integer w = wanted.get(key);
            if (gen != generation.get() || w == null || w != level) {
                m = new MeshBuilder.Mesh();
                m.level = -1; // cancelled
            } else {
                try {
                    if (far) {
                        m = farBlock(rx, ry, level);
                    } else {
                        CellData cell = cells.get(Math.floorDiv(rx * RS, 256), Math.floorDiv(ry * RS, 256));
                        m = builders.get().build(cell, rx, ry, level, DHConfig.trees, DHConfig.buildings);
                    }
                } catch (Throwable t) {
                    DHLog.error("LOD mesh build failed for region " + rx + "," + ry, t);
                    m = new MeshBuilder.Mesh();
                    m.level = -1;
                }
            }
            m.key = key; m.rx = rx; m.ry = ry; m.generation = gen; m.version = version;
            ready.add(m);
        }
    }

    private static long key(int rx, int ry) { return ((long) rx << 32) ^ (ry & 0xffffffffL); }

    private static long farKey(int bx, int by) { return (((long) bx << 32) ^ (by & 0xffffffffL)) ^ 0x4000_0000_0000_0000L; }

    /**
     * One far block: its 4 x 4 regions at the coarsest level, merged into one mesh (positions from
     * the block's corner). Regions over cells the map doesn't have are skipped.
     */
    private MeshBuilder.Mesh farBlock(int rx0, int ry0, int level) {
        List<MeshBuilder.Mesh> parts = new ArrayList<>();
        List<int[]> at = new ArrayList<>();
        int verts = 0, inds = 0;
        for (int j = 0; j < FB; j++) {
            for (int i = 0; i < FB; i++) {
                int rx = rx0 + i, ry = ry0 + j;
                int cx = Math.floorDiv(rx * RS, 256), cy = Math.floorDiv(ry * RS, 256);
                if (!cells.exists(cx, cy)) continue;
                MeshBuilder.Mesh p = builders.get().build(cells.get(cx, cy), rx, ry, level, false, DHConfig.buildings);
                if (p.indexCount == 0) continue;
                parts.add(p); at.add(new int[]{i * RS, j * RS});
                verts += p.vertexCount; inds += p.indexCount;
            }
        }
        MeshBuilder.Mesh m = new MeshBuilder.Mesh();
        m.rx = rx0; m.ry = ry0; m.level = level;
        if (inds == 0) return m;
        java.nio.ByteBuffer vb = java.nio.ByteBuffer.allocateDirect(verts * 16).order(java.nio.ByteOrder.nativeOrder());
        java.nio.ByteBuffer ib = java.nio.ByteBuffer.allocateDirect(inds * 4).order(java.nio.ByteOrder.nativeOrder());
        int base = 0;
        for (int k = 0; k < parts.size(); k++) {
            MeshBuilder.Mesh p = parts.get(k);
            float ox = at.get(k)[0], oy = at.get(k)[1];
            java.nio.ByteBuffer pv = p.vertices.duplicate().order(java.nio.ByteOrder.nativeOrder());
            pv.rewind();
            for (int v = 0; v < p.vertexCount; v++) {
                vb.putFloat(pv.getFloat() + ox).putFloat(pv.getFloat() + oy).putFloat(pv.getFloat()).putInt(pv.getInt());
            }
            java.nio.ByteBuffer pi = p.indices.duplicate().order(java.nio.ByteOrder.nativeOrder());
            pi.rewind();
            for (int q = 0; q < p.indexCount; q++) ib.putInt(pi.getInt() + base);
            base += p.vertexCount;
        }
        vb.flip(); ib.flip();
        m.vertices = vb; m.indices = ib; m.vertexCount = verts; m.indexCount = inds;
        return m;
    }

    private static int levelFor(float d, float q) {
        if (d < 170 * q) return 0;
        if (d < 420 * q) return 1;
        if (d < 950 * q) return 2;
        return 3;
    }

    private static float blockDist(int bx, int by, double camX, double camY) {
        int B = RS * FB;
        double nx = Math.max(bx * B, Math.min(camX, bx * B + B)), ny = Math.max(by * B, Math.min(camY, by * B + B));
        return (float) Math.hypot(nx - camX, ny - camY);
    }

    /** Keep the current level while close to a boundary, so regions don't flip back and forth. */
    private static int stable(int cur, float d, float q) {
        int want = levelFor(d, q);
        if (cur < 0 || want == cur) return want;
        int alt = levelFor(want > cur ? d - HYSTERESIS : d + HYSTERESIS, q);
        return alt == want ? want : cur;
    }

    void update(double camX, double camY) {
        long now = System.nanoTime();
        int R = Math.max(256, DHConfig.lodDistance);
        float q = DHConfig.qualityScale();
        int version = DHConfig.meshVersion;
        long gen = generation.get();
        int rx0 = (int) Math.floor((camX - R) / RS), rx1 = (int) Math.floor((camX + R) / RS);
        int ry0 = (int) Math.floor((camY - R) / RS), ry1 = (int) Math.floor((camY + R) / RS);
        boolean farRing = R > NEAR;
        int B = RS * FB;
        if (farRing) {
            // the near ring stops at NEAR: regions in blocks wholly beyond it belong to the far ring
            rx0 = (int) Math.floor((camX - NEAR - B) / RS); rx1 = (int) Math.floor((camX + NEAR + B) / RS);
            ry0 = (int) Math.floor((camY - NEAR - B) / RS); ry1 = (int) Math.floor((camY + NEAR + B) / RS);
        }
        for (int ry = ry0; ry <= ry1; ry++) {
            for (int rx = rx0; rx <= rx1; rx++) {
                double nx = Math.max(rx * RS, Math.min(camX, rx * RS + RS)), ny = Math.max(ry * RS, Math.min(camY, ry * RS + RS));
                float d = (float) Math.hypot(nx - camX, ny - camY);
                if (d > R) continue;
                if (farRing && blockDist(Math.floorDiv(rx, FB), Math.floorDiv(ry, FB), camX, camY) > NEAR) continue;
                long k = key(rx, ry);
                Region r = regions.get(k);
                if (r == null) { r = new Region(rx, ry, k); regions.put(k, r); }
                r.seen = now; r.dist = d;
                int lvl = stable(r.level, d, q);
                wanted.put(k, lvl);
                boolean stale = r.level != lvl || r.version != version;
                if (stale && r.pending != lvl) {
                    r.pending = lvl;
                    queued.incrementAndGet();
                    pool.execute(new Job(k, rx, ry, lvl, version, d + (r.level < 0 ? 0 : 600), gen));
                }
            }
        }
        if (farRing) {
            int bx0 = (int) Math.floor((camX - R) / B), bx1 = (int) Math.floor((camX + R) / B);
            int by0 = (int) Math.floor((camY - R) / B), by1 = (int) Math.floor((camY + R) / B);
            for (int by = by0; by <= by1; by++) {
                for (int bx = bx0; bx <= bx1; bx++) {
                    float d = blockDist(bx, by, camX, camY);
                    if (d <= NEAR || d > R) continue;
                    long k = farKey(bx, by);
                    Region r = regions.get(k);
                    if (r == null) { r = new Region(bx * FB, by * FB, k); r.size = B; regions.put(k, r); }
                    r.seen = now; r.dist = d;
                    wanted.put(k, FAR_LEVEL);
                    boolean stale = r.level != FAR_LEVEL || r.version != version;
                    if (stale && r.pending != FAR_LEVEL) {
                        r.pending = FAR_LEVEL;
                        queued.incrementAndGet();
                        pool.execute(new Job(k, bx * FB, by * FB, FAR_LEVEL, version, d + 2000f, gen, true));
                    }
                }
            }
        }
        // forget regions that left the LOD distance
        for (Iterator<Region> it = regions.values().iterator(); it.hasNext(); ) {
            Region r = it.next();
            if (now - r.seen > 2_000_000_000L) {
                free(r);
                wanted.remove(r.key);
                it.remove();
            }
        }
        // upload finished meshes
        int budget = UPLOAD_BUDGET;
        MeshBuilder.Mesh m;
        while (budget > 0 && (m = ready.poll()) != null) {
            Region r = regions.get(m.key);
            if (r == null || m.generation != gen) continue;
            if (r.pending == m.level || m.level < 0) r.pending = -1;
            if (m.level < 0) continue;
            free(r);
            r.level = m.level; r.version = m.version;
            if (m.indexCount > 0) {
                upload(r, m);
                budget -= m.bytes();
            }
        }
        drawList.clear();
        long bytes = 0; int tris = 0;
        for (Region r : regions.values()) {
            if (r.count > 0) { drawList.add(r); bytes += r.bytes; tris += r.count / 3; }
        }
        drawList.sort((a, b) -> Float.compare(a.dist, b.dist));
        gpuBytes = bytes; triangles = tris;
    }

    private static void upload(Region r, MeshBuilder.Mesh m) {
        r.vao = GL30.glGenVertexArrays();
        GL30.glBindVertexArray(r.vao);
        r.vbo = GL15.glGenBuffers();
        GL15.glBindBuffer(34962, r.vbo);
        GL15.glBufferData(34962, m.vertices, 35044);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 3, 5126, false, 16, 0L);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 4, 5121, true, 16, 12L);
        r.ibo = GL15.glGenBuffers();
        GL15.glBindBuffer(34963, r.ibo);
        GL15.glBufferData(34963, m.indices, 35044);
        GL30.glBindVertexArray(0);
        r.count = m.indexCount;
        r.bytes = m.bytes();
    }

    private static void free(Region r) {
        if (r.vao != 0) GL30.glDeleteVertexArrays(r.vao);
        if (r.vbo != 0) GL15.glDeleteBuffers(r.vbo);
        if (r.ibo != 0) GL15.glDeleteBuffers(r.ibo);
        r.vao = r.vbo = r.ibo = r.count = r.bytes = 0;
    }

    /** Drops all GPU meshes (render thread). keepCells=false also forgets parsed map cells. */
    void releaseAll(boolean keepCells) {
        generation.incrementAndGet();
        for (Region r : regions.values()) free(r);
        regions.clear();
        wanted.clear();
        ready.clear();
        drawList.clear();
        pool.getQueue().clear();
        queued.set(0);
        if (!keepCells) cells.clear();
        gpuBytes = 0; triangles = 0;
    }
}

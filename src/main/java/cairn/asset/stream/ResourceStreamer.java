/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.stream;

import cairn.asset.AssetConfig;
import cairn.asset.AssetKey;
import cairn.asset.AssetKind;
import cairn.asset.CairnAssetException;
import cairn.asset.GpuBackend;
import cairn.asset.Handle;
import cairn.asset.LoadState;
import cairn.asset.data.MeshData;
import cairn.asset.data.TextureData;
import cairn.asset.def.MeshDef;
import cairn.asset.def.TextureDef;
import cairn.asset.def.TextureSource;
import cairn.asset.gltf.GltfLoader;
import cairn.asset.image.ImageDecoder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Streams textures and meshes: reference counting, prioritized async decode, budgeted
 * render-thread upload, and LRU eviction against a VRAM budget.
 *
 * Threading: every public method is render-thread only. Worker threads touch nothing but the
 * job queue and the completion queue.
 *
 * Lifecycle per resource:
 *   DECLARED --acquire--> QUEUED --decode--> STAGED --upload--> READY
 *                                   \--error--> FAILED (fallback used, not retried until reload)
 *   READY with 0 refs sits in the LRU and is destroyed when over budget (back to DECLARED).
 */
public final class ResourceStreamer implements AutoCloseable {

    /** Bounds and draw ranges kept after a mesh's vertex data is uploaded and dropped. */
    public record MeshInfo(List<MeshData.SubMesh> subMeshes, float[] boundsMin, float[] boundsMax, int vertexCount, int indexCount) {}

    static final class Entry {
        final AssetKind kind;
        final int index;
        int gen;
        AssetKey key;
        Object def;
        LoadState state = LoadState.DECLARED;
        int refs;
        int priority = Integer.MAX_VALUE;
        Object staged;
        Object gpu;
        long bytes;
        long releasedFrame;
        String error;
        MeshInfo meshInfo;
        long requestSeq; // detects stale completions after evict/re-request

        Entry(AssetKind kind, int index) { this.kind = kind; this.index = index; }
    }

    private record Job(Entry entry, long seq, int priority, long order) {}
    private record Done(Entry entry, long seq, Object data, String error) {}

    private final GpuBackend gpu;
    private final AssetConfig config;
    private final Map<AssetKind, List<Entry>> tables = new HashMap<>();
    /** The same tables by the kind's number: the lookup every draw makes, with no hashing. */
    @SuppressWarnings("unchecked")
    private final List<Entry>[] byKind = new List[AssetKind.values().length];
    private final Map<AssetKind, Map<AssetKey, Integer>> lookup = new HashMap<>();
    private final Map<AssetKind, ArrayList<Integer>> freeSlots = new HashMap<>();
    private final LinkedHashMap<Entry, Boolean> lru = new LinkedHashMap<>(); // insertion order = release order
    private final List<Entry> staged = new ArrayList<>();
    private final PriorityBlockingQueue<Job> jobs = new PriorityBlockingQueue<>(64,
            (a, b) -> a.priority != b.priority ? Integer.compare(a.priority, b.priority) : Long.compare(a.order, b.order));
    private final ConcurrentLinkedQueue<Done> done = new ConcurrentLinkedQueue<>();
    private final AtomicLong order = new AtomicLong();
    private final List<Thread> workers = new ArrayList<>();
    private volatile boolean running = true;
    private long residentBytes;
    private long frame;
    private Consumer<String> errorSink = System.err::println;

    public ResourceStreamer(GpuBackend gpu, AssetConfig config) {
        this.gpu = gpu;
        this.config = config;
        for (AssetKind k : new AssetKind[]{AssetKind.TEXTURE, AssetKind.MESH}) {
            tables.put(k, new ArrayList<>());
            byKind[k.ordinal()] = tables.get(k);
            lookup.put(k, new HashMap<>());
            freeSlots.put(k, new ArrayList<>());
        }
        for (int i = 0; i < config.workerThreads(); i++) {
            Thread t = new Thread(this::workerLoop, "cairn-asset-" + i);
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            t.start();
            workers.add(t);
        }
    }

    public void setErrorSink(Consumer<String> sink) { this.errorSink = sink; }

    private volatile long uploadOverride = -1, budgetOverride = -1;

    /**
     * Render thread: limits other than the config's (-1 = the config's). The host raises the
     * upload budget while the world first loads, and the residency budget to suit the card.
     */
    public void limits(long uploadBytesPerFrame, long gpuBudgetBytes) {
        uploadOverride = uploadBytesPerFrame;
        budgetOverride = gpuBudgetBytes;
    }

    private long uploadBytes() { long o = uploadOverride; return o > 0 ? o : config.uploadBytesPerFrame(); }

    private long gpuBudget() { long o = budgetOverride; return o > 0 ? o : config.gpuBudgetBytes(); }

    /** Waiting to be decoded or uploaded. */
    public int pending() { return jobs.size() + staged.size(); }

    // ------------------------------------------------------------------ declaration

    @SuppressWarnings("unchecked")
    public <T> Handle<T> declare(AssetKind kind, AssetKey key, Object def) {
        Map<AssetKey, Integer> map = lookup.get(kind);
        if (map.containsKey(key)) throw new CairnAssetException("Duplicate " + kind + " " + key);
        List<Entry> table = tables.get(kind);
        ArrayList<Integer> free = freeSlots.get(kind);
        Entry e;
        if (!free.isEmpty()) {
            e = table.get(free.remove(free.size() - 1));
        } else {
            e = new Entry(kind, table.size());
            table.add(e);
        }
        e.key = key;
        e.def = def;
        e.state = LoadState.DECLARED;
        e.refs = 0;
        e.priority = Integer.MAX_VALUE;
        e.error = null;
        map.put(key, e.index);
        return (Handle<T>) new Handle<>(kind, e.index, e.gen);
    }

    /** Removes a resource: destroys GPU data and invalidates outstanding handles. */
    public void undeclare(Handle<?> h) {
        Entry e = entry(h);
        if (e == null) return;
        dropGpu(e);
        e.staged = null;
        staged.remove(e);
        lru.remove(e);
        lookup.get(e.kind).remove(e.key);
        e.gen++;
        e.requestSeq++;
        e.key = null;
        e.def = null;
        e.state = LoadState.DECLARED;
        e.meshInfo = null;
        freeSlots.get(e.kind).add(e.index);
    }

    public <T> Handle<T> find(AssetKind kind, AssetKey key) {
        Integer idx = lookup.get(kind).get(key);
        if (idx == null) return null;
        return new Handle<>(kind, idx, tables.get(kind).get(idx).gen);
    }

    // ------------------------------------------------------------------ references

    /** Adds a reference and starts loading if needed. Lower priority value = sooner. */
    public void acquire(Handle<?> h, int priority) {
        Entry e = require(h);
        e.refs++;
        e.priority = Math.min(e.priority, priority);
        lru.remove(e);
        if (e.state == LoadState.DECLARED) enqueue(e);
    }

    public void release(Handle<?> h) {
        Entry e = entry(h);
        if (e == null) return; // asset already undeclared (e.g. pack reload); nothing to release
        if (e.refs <= 0) throw new IllegalStateException("release without acquire: " + e.key);
        e.refs--;
        if (e.refs == 0) {
            e.priority = Integer.MAX_VALUE;
            if (e.state == LoadState.READY) {
                e.releasedFrame = frame;
                lru.put(e, Boolean.TRUE);
            }
        }
    }

    public int refs(Handle<?> h) { Entry e = entry(h); return e == null ? 0 : e.refs; }

    public LoadState state(Handle<?> h) { Entry e = entry(h); return e == null ? LoadState.FAILED : e.state; }

    public String error(Handle<?> h) { Entry e = entry(h); return e == null ? "stale handle" : e.error; }

    /** GPU object if READY, else null. */
    public Object gpu(Handle<?> h) {
        Entry e = entry(h);
        return e != null && e.state == LoadState.READY ? e.gpu : null;
    }

    public MeshInfo meshInfo(Handle<?> h) {
        Entry e = entry(h);
        return e == null ? null : e.meshInfo;
    }

    public AssetKey key(Handle<?> h) { Entry e = entry(h); return e == null ? null : e.key; }

    public Object def(Handle<?> h) { Entry e = entry(h); return e == null ? null : e.def; }

    // ------------------------------------------------------------------ per-frame work

    /** Call once per frame on the render thread. */
    public void update(long frameIndex) {
        this.frame = frameIndex;

        if (workers.isEmpty()) {
            // Synchronous mode: decode up to the upload budget right here.
            long decoded = 0;
            Job j;
            while (decoded < uploadBytes() && (j = jobs.poll()) != null) {
                Done d = decode(j);
                done.add(d);
                if (d.data instanceof TextureData td) decoded += td.gpuBytes(false);
                else if (d.data instanceof MeshData md) decoded += md.gpuBytes();
            }
        }

        // 1. Collect decode results.
        Done d;
        while ((d = done.poll()) != null) {
            Entry e = d.entry;
            if (e.requestSeq != d.seq || e.state != LoadState.QUEUED) continue; // stale
            if (d.error != null) {
                e.state = LoadState.FAILED;
                e.error = d.error;
                errorSink.accept("[cairn] failed to load " + e.kind.name().toLowerCase() + " " + e.key + ": " + d.error);
                continue;
            }
            if (e.refs == 0) { e.state = LoadState.DECLARED; continue; } // nobody wants it anymore
            e.staged = d.data;
            e.state = LoadState.STAGED;
            staged.add(e);
        }

        // 2. Upload staged data, most urgent first, within the per-frame byte budget.
        if (!staged.isEmpty()) {
            staged.sort((a, b) -> Integer.compare(a.priority, b.priority));
            long budget = uploadBytes();
            Iterator<Entry> it = staged.iterator();
            boolean first = true;
            while (it.hasNext()) {
                Entry e = it.next();
                if (e.refs == 0) { e.staged = null; e.state = LoadState.DECLARED; it.remove(); continue; }
                long size = stagedBytes(e);
                if (!first && size > budget) break; // always upload at least one item per frame
                upload(e);
                it.remove();
                budget -= size;
                first = false;
            }
        }

        // 3. Evict unreferenced resources while over budget.
        if (residentBytes > gpuBudget()) {
            Iterator<Entry> it = lru.keySet().iterator();
            while (residentBytes > gpuBudget() && it.hasNext()) {
                Entry e = it.next();
                if (frame - e.releasedFrame < config.keepAliveFrames()) break; // LRU is release-ordered
                it.remove();
                dropGpu(e);
                e.state = LoadState.DECLARED;
            }
        }
    }

    /** Destroy everything; handles become stale. */
    public void clear() {
        for (List<Entry> table : tables.values()) {
            for (Entry e : table) {
                if (e.key != null) undeclare(new Handle<>(e.kind, e.index, e.gen));
            }
        }
        jobs.clear();
        done.clear();
    }

    @Override public void close() {
        running = false;
        for (Thread t : workers) t.interrupt();
        clear();
    }

    public Stats stats() {
        int[] counts = new int[LoadState.values().length];
        for (List<Entry> table : tables.values()) {
            for (Entry e : table) if (e.key != null) counts[e.state.ordinal()]++;
        }
        return new Stats(residentBytes, counts[LoadState.READY.ordinal()], counts[LoadState.QUEUED.ordinal()],
                counts[LoadState.STAGED.ordinal()], counts[LoadState.FAILED.ordinal()], lru.size());
    }

    public record Stats(long residentBytes, int ready, int queued, int staged, int failed, int evictable) {}

    // ------------------------------------------------------------------ internals

    private void enqueue(Entry e) {
        e.state = LoadState.QUEUED;
        e.error = null;
        e.requestSeq++;
        jobs.add(new Job(e, e.requestSeq, e.priority, order.incrementAndGet()));
    }

    private void workerLoop() {
        while (running) {
            try {
                Job j = jobs.poll(250, TimeUnit.MILLISECONDS);
                if (j != null) done.add(decode(j));
            } catch (InterruptedException ie) {
                return;
            } catch (Throwable t) {
                // decode() already catches; this guards against Errors killing the thread silently.
                errorSink.accept("[cairn] asset worker error: " + t);
            }
        }
    }

    /** Runs on a worker thread: reads only the immutable def captured in the job. */
    private Done decode(Job j) {
        Object def = j.entry.def;
        try {
            Object data;
            if (def instanceof TextureDef td) {
                TextureSource src = td.source();
                if (src instanceof TextureSource.File f) data = ImageDecoder.decodeFile(f.path());
                else if (src instanceof TextureSource.GltfImage g) data = GltfLoader.loadImage(g.gltfPath(), g.imageIndex());
                else if (src instanceof TextureSource.Generated g) data = g.generator().get();
                else throw new CairnAssetException("unknown texture source " + src);
                if (data == null) throw new CairnAssetException("texture generator returned nothing");
            } else if (def instanceof MeshDef md) {
                MeshData mesh = cairn.asset.gltf.ObjLoader.isObj(md.file()) ? cairn.asset.gltf.ObjLoader.loadMesh(md.file()) : GltfLoader.loadMesh(md.file());
                for (MeshData.SubMesh s : mesh.subMeshes) {
                    if (s.slot() >= md.slotNames().size()) {
                        throw new CairnAssetException("mesh changed on disk since pack load (slot count differs); reload packs");
                    }
                }
                data = mesh;
            } else {
                throw new CairnAssetException("nothing to stream for " + def);
            }
            return new Done(j.entry, j.seq, data, null);
        } catch (Throwable t) {
            String msg = t.getMessage() == null ? t.toString() : t.getMessage();
            return new Done(j.entry, j.seq, null, msg);
        }
    }

    private void upload(Entry e) {
        try {
            if (e.staged instanceof TextureData td) {
                TextureDef def = (TextureDef) e.def;
                e.gpu = gpu.createTexture(td, def);
                e.bytes = td.gpuBytes(def.mipmaps());
            } else if (e.staged instanceof MeshData md) {
                e.gpu = gpu.createMesh(md);
                e.bytes = md.gpuBytes();
                e.meshInfo = new MeshInfo(md.subMeshes, md.boundsMin, md.boundsMax, md.vertexCount(), md.indices.length);
            }
            residentBytes += e.bytes;
            e.state = LoadState.READY;
        } catch (RuntimeException ex) {
            e.state = LoadState.FAILED;
            e.error = "GPU upload failed: " + ex.getMessage();
            errorSink.accept("[cairn] " + e.key + ": " + e.error);
        } finally {
            e.staged = null; // CPU copy is no longer needed
        }
    }

    private static long stagedBytes(Entry e) {
        if (e.staged instanceof TextureData td) return td.gpuBytes(((TextureDef) e.def).mipmaps());
        if (e.staged instanceof MeshData md) return md.gpuBytes();
        return 0;
    }

    private void dropGpu(Entry e) {
        if (e.gpu != null) {
            gpu.destroy(e.gpu);
            residentBytes -= e.bytes;
            e.gpu = null;
            e.bytes = 0;
        }
    }

    private Entry entry(Handle<?> h) {
        if (h == null || h.isNone()) return null;
        List<Entry> table = byKind[h.kind().ordinal()];
        if (table == null || h.index() >= table.size()) return null;
        Entry e = table.get(h.index());
        return e.gen == h.generation() && e.key != null ? e : null;
    }

    private Entry require(Handle<?> h) {
        Entry e = entry(h);
        if (e == null) throw new CairnAssetException("Stale or invalid handle " + h);
        return e;
    }
}

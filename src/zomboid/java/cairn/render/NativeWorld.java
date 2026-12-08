package cairn.render;

import cairn.frame.StaticBatch;
import cairn.host.CairnHost;
import cairn.host.CairnSettings;
import cairn.render.gl.GlBackend;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * Phase 2a: the static world drawn by cairn_gl.dll (source/native/world.odin). The batch is
 * handed over once per rebuild; each frame Odin culls it per chunk and multi-draws it per draw
 * state, with the mod's world shader still bound. Setting "nativeWorld" (default off).
 */
public final class NativeWorld {
    private NativeWorld() {}

    private static native int nUpload(long verts, int vertexCount, long sections, int sectionCount, long locs);
    private static native int nDraw(long viewProj, float ex, float ez, int cull, long hidden, int hiddenN,
                                    long texs, int texN, int locPremul, int locSsaa);
    private static native int nPatch(long verts, int vertexCount, long sections, int sectionCount, long mask, int maskN);
    private static native long nStats();
    private static native void nRelease();

    private static StaticBatch uploaded;
    private static int[] textures = new int[0];
    private static ByteBuffer texTable;
    private static IntBuffer hiddenBuf;
    private static FloatBuffer mat;
    private static boolean failed;
    private static long sumNs, maxNs;
    private static int frames;

    /** The native world draw needs cairn_gl.dll, which the Workshop build does not ship: the Java draw is used. */
    public static boolean wanted() { return false; }

    /** Render thread: hand a new batch to Odin (before its CPU copy is dropped). False = not taken. */
    static boolean upload(StaticBatch b) {
        if (b == uploaded) return true;
        if (b.vertices == null) return false;
        int n = b.sections.size();
        ByteBuffer secs = MemoryUtil.memAlloc(Math.max(1, n) * 48);
        IntBuffer locs = MemoryUtil.memAllocInt(6);
        try {
            java.util.LinkedHashSet<Integer> tex = new java.util.LinkedHashSet<>();
            for (StaticBatch.Section s : b.sections) {
                secs.putInt(s.glTexture()).putInt(s.firstVertex()).putInt(s.vertexCount()).putInt(s.layer())
                        .putInt(s.oneSided() ? 1 : 0).putInt(s.chunk());
                float[] bx = s.box() != null ? s.box() : new float[]{-1e6f, -1e6f, -1e6f, 1e6f, 1e6f, 1e6f};
                for (int k = 0; k < 6; k++) secs.putFloat(bx[k]);
                tex.add(s.glTexture());
            }
            locs.put(GlBackend.A_POS).put(GlBackend.A_NRM).put(GlBackend.A_COL).put(GlBackend.A_LIGHT)
                    .put(GlBackend.A_UV).put(GlBackend.A_RECT);
            int r = nUpload(MemoryUtil.memAddress0(b.vertices), b.vertexCount, MemoryUtil.memAddress0(secs), n,
                    MemoryUtil.memAddress0(locs));
            if (r != 0) { CairnHost.log("nativeWorld: upload failed (" + r + "): Java draw kept"); failed = true; return false; }
            textures = tex.stream().mapToInt(Integer::intValue).toArray();
            if (texTable != null) MemoryUtil.memFree(texTable);
            texTable = MemoryUtil.memAlloc(Math.max(1, textures.length) * 20);
            uploaded = b;
            slabs = 1;
            return true;
        } finally {
            MemoryUtil.memFree(secs);
            MemoryUtil.memFree(locs);
        }
    }

    /** A rescan of a few chunks over a full batch (WorldScanner, main thread -> render thread). */
    public record Patch(StaticBatch base, StaticBatch part, int[] mask) {}
    private static final java.util.concurrent.ConcurrentLinkedQueue<Patch> patches = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static int slabs = 1;
    private static long patchNs;
    private static int patchCount;

    public static void queuePatch(StaticBatch base, StaticBatch part, int[] mask) { patches.add(new Patch(base, part, mask)); }

    /** Patches on top of the full batch now (the scanner does a full rebuild past a limit). */
    public static int slabs() { return slabs; }

    private static void applyPatches() {
        for (Patch p; (p = patches.poll()) != null; ) {
            if (p.base() != uploaded || p.part().vertices == null) continue;   // for an older batch
            StaticBatch b = p.part();
            int n = b.sections.size();
            ByteBuffer secs = MemoryUtil.memAlloc(Math.max(1, n) * 48);
            IntBuffer mask = MemoryUtil.memAllocInt(Math.max(1, p.mask().length));
            try {
                java.util.LinkedHashSet<Integer> tex = new java.util.LinkedHashSet<>();
                for (int t : textures) tex.add(t);
                for (StaticBatch.Section sc : b.sections) {
                    secs.putInt(sc.glTexture()).putInt(sc.firstVertex()).putInt(sc.vertexCount()).putInt(sc.layer())
                            .putInt(sc.oneSided() ? 1 : 0).putInt(sc.chunk());
                    float[] bx = sc.box() != null ? sc.box() : new float[]{-1e6f, -1e6f, -1e6f, 1e6f, 1e6f, 1e6f};
                    for (int k = 0; k < 6; k++) secs.putFloat(bx[k]);
                    tex.add(sc.glTexture());
                }
                mask.put(p.mask());
                int r = nPatch(MemoryUtil.memAddress0(b.vertices), b.vertexCount, MemoryUtil.memAddress0(secs), n,
                        MemoryUtil.memAddress0(mask), p.mask().length);
                b.vertices = null;
                if (r < 0) { CairnHost.log("nativeWorld: patch failed (" + r + ")"); continue; }
                slabs = r;
                if (tex.size() != textures.length) {
                    textures = tex.stream().mapToInt(Integer::intValue).toArray();
                    MemoryUtil.memFree(texTable);
                    texTable = MemoryUtil.memAlloc(Math.max(1, textures.length) * 20);
                }
            } finally {
                MemoryUtil.memFree(secs);
                MemoryUtil.memFree(mask);
            }
        }
    }

    /** Main thread: a patch's scan time, for the log. */
    public static void notePatchScan(long ns, int chunks) {
        patchNs += ns;
        if (++patchCount % 20 == 0 && NativeCrowd.stats()) {
            CairnHost.log(String.format("chunkPatch: 20 patches, scan avg %.3f ms (last: %d chunks), slabs %d", patchNs / 20 / 1e6, chunks, slabs));
            patchNs = 0;
        }
    }

    /** What CairnRenderer.sectionState would bind for a texture: bind, sampler, premul, ssaa. */
    interface TexResolver { void resolve(int glTex, int[] out4); }

    /** Render thread, the world shader bound and its per-frame uniforms set. */
    static void draw(Matrix4f viewProj, float ex, float ez, boolean cull, java.util.BitSet hidden,
                     TexResolver res, int locPremul, int locSsaa) {
        applyPatches();
        long t0 = System.nanoTime();
        if (mat == null) mat = MemoryUtil.memAllocFloat(16);
        viewProj.get(mat);
        texTable.clear();
        int[] o = new int[4];
        for (int t : textures) {
            res.resolve(t, o);
            texTable.putInt(t).putInt(o[0]).putInt(o[1]).putFloat(Float.intBitsToFloat(o[2])).putFloat(Float.intBitsToFloat(o[3]));
        }
        int hn = hidden == null ? 0 : hidden.cardinality();
        if (hiddenBuf == null || hiddenBuf.capacity() < hn) {
            if (hiddenBuf != null) MemoryUtil.memFree(hiddenBuf);
            hiddenBuf = MemoryUtil.memAllocInt(Math.max(64, hn * 2));
        }
        hiddenBuf.clear();
        if (hn > 0) for (int i = hidden.nextSetBit(0); i >= 0; i = hidden.nextSetBit(i + 1)) hiddenBuf.put(i);
        nDraw(MemoryUtil.memAddress0(mat), ex, ez, cull ? 1 : 0, MemoryUtil.memAddress0(hiddenBuf), hn,
                MemoryUtil.memAddress0(texTable), textures.length, locPremul, locSsaa);
        long dt = System.nanoTime() - t0;
        sumNs += dt; maxNs = Math.max(maxNs, dt);
        if (++frames % 300 == 0 && NativeCrowd.stats()) {
            long st = nStats();
            CairnHost.log(String.format("nativeWorld: draw avg %.3f ms max %.3f ms; chunks drawn %d, out of view %d, calls %d, textures %d",
                    sumNs / 300 / 1e6, maxNs / 1e6, st & 0xFFFFF, (st >> 20) & 0xFFFFF, st >> 40, textures.length));
            sumNs = maxNs = 0;
        }
    }

    static String status() {
        long st = nStats();
        return "native: " + (st & 0xFFFFF) + " chunks drawn, " + ((st >> 20) & 0xFFFFF) + " out of view, " + (st >> 40) + " draw calls";
    }
}

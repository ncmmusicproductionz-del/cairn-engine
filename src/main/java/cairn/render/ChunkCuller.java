/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.frame.StaticBatch;
import cairn.render.gl.ShaderProgram;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;
import static org.lwjgl.opengl.GL33.GL_ANY_SAMPLES_PASSED;

/**
 * Draws only the parts of the 3D world the camera can see. The world batch comes in chunks of
 * 16 x 16 tiles (each section is one chunk's faces of one texture, with its bounds):
 *
 *  - Frustum culling: chunks outside the view are skipped (third person looks one way: about half
 *    the world is behind the camera). No memory, almost no CPU.
 *  - Occlusion culling (setting, perspective views only): chunks hidden behind buildings and hills
 *    are skipped. Each chunk drawn is wrapped in a GPU occlusion query; a chunk whose last two
 *    queries saw nothing is skipped, and only its bounding box is tested (with colour and depth
 *    writes off) until it shows again. Results are read a frame or more late and never waited
 *    for, so it costs no stalls; a chunk near the camera is always drawn, so nothing pops in at
 *    your feet. Each chunk keeps a ring of QUERIES queries: the GPU often runs a frame or two
 *    behind, and with one query per chunk the newest result was never ready when asked for.
 *
 * Chunks are drawn front to back (the GPU throws away hidden pixels early). Render thread only.
 */
final class ChunkCuller {

    /** Queries in flight per chunk at most (the GPU may be this many frames behind). */
    static final int QUERIES = 3;

    /** One chunk of the current batch: its sections (in layer order), bounds and query state. */
    static final class Chunk {
        final int id;
        final List<StaticBatch.Section> sections = new ArrayList<>();
        float x0 = Float.MAX_VALUE, y0 = Float.MAX_VALUE, z0 = Float.MAX_VALUE, x1 = -Float.MAX_VALUE, y1 = -Float.MAX_VALUE, z1 = -Float.MAX_VALUE;
        final int[] query = new int[QUERIES];
        int oldest, pending;   // the ring: index of the oldest query in flight, how many are in flight
        int stale;             // in-flight answers from before a camera cut, to be thrown away
        boolean testedBox;
        int hiddenFrames;
        float dist;
        Chunk(int id) { this.id = id; }
    }

    private long version = Long.MIN_VALUE;
    private StaticBatch batch;
    private final List<Chunk> chunks = new ArrayList<>();
    private final List<StaticBatch.Section> loose = new ArrayList<>();
    private final FrustumIntersection frustum = new FrustumIntersection();
    private ShaderProgram boxProgram;
    private int boxVao, boxVbo;
    private boolean boxFailed;
    /** Last frame: chunks drawn / skipped outside the view / skipped as hidden. */
    int drawn, outside, hidden, roomsSkipped;
    /** Room groups to leave out this frame (chunks with negative ids); null draws them all. */
    java.util.BitSet hiddenRooms;
    private boolean roomHidden(Chunk c) {
        if (c.id >= 0 || hiddenRooms == null || !hiddenRooms.get(-c.id)) return false;
        roomsSkipped++;
        return true;
    }

    /** Groups the batch's sections by chunk (once per batch). */
    void prepare(StaticBatch b) {
        if (b.version == version && b == batch) return;
        releaseQueries();
        version = b.version;
        batch = b;
        chunks.clear();
        loose.clear();
        Map<Integer, Chunk> byId = new HashMap<>();
        for (StaticBatch.Section s : b.sections) {
            if (s.box() == null) { loose.add(s); continue; }
            Chunk c = byId.computeIfAbsent(s.chunk(), Chunk::new);
            if (c.sections.isEmpty()) chunks.add(c);
            c.sections.add(s);
            float[] q = s.box();
            c.x0 = Math.min(c.x0, q[0]); c.y0 = Math.min(c.y0, q[1]); c.z0 = Math.min(c.z0, q[2]);
            c.x1 = Math.max(c.x1, q[3]); c.y1 = Math.max(c.y1, q[4]); c.z1 = Math.max(c.z1, q[5]);
        }
        // a chunk's decals after its surfaces (sections come in layer order already; keep it stable)
        for (Chunk c : chunks) c.sections.sort((p, q) -> Integer.compare(p.layer(), q.layer()));
    }

    /**
     * The order to draw this frame. occlusion: use the occlusion queries (perspective views).
     * The draw callback draws one section.
     */
    void draw(Matrix4f viewProj, float ex, float ey, float ez, boolean occlusion, java.util.function.Consumer<StaticBatch.Section> drawSection) {
        frustum.set(viewProj);
        drawn = outside = hidden = calls = roomsSkipped = 0;
        for (StaticBatch.Section s : loose) drawSection.accept(s);
        List<Chunk> visible = new ArrayList<>(chunks.size());
        for (Chunk c : chunks) {
            if (roomHidden(c)) continue;
            if (!frustum.testAab(c.x0 - 0.5f, c.y0 - 0.5f, c.z0 - 0.5f, c.x1 + 0.5f, c.y1 + 3f, c.z1 + 0.5f)) { outside++; continue; }
            float cx = (c.x0 + c.x1) * 0.5f, cz = (c.z0 + c.z1) * 0.5f;
            c.dist = (cx - ex) * (cx - ex) + (cz - ez) * (cz - ez);
            visible.add(c);
        }
        visible.sort((p, q) -> Float.compare(p.dist, q.dist));
        boolean occl = occlusion && boxReady();
        if (occl && cameraCut(viewProj, ex, ey, ez)) {
            // the view jumped or turned sharply: what was hidden from the old view says nothing about
            // the new one. Draw everything, and ignore the answers still in flight from the old view.
            for (Chunk c : chunks) { c.hiddenFrames = 0; c.stale = c.pending; }
        }
        List<Chunk> boxes = new ArrayList<>();
        for (Chunk c : visible) {
            if (occl) readResult(c);
            boolean near = c.dist < (StaticBatch.CHUNK * 1.6f) * (StaticBatch.CHUNK * 1.6f)
                    || (ex > c.x0 - 2 && ex < c.x1 + 2 && ez > c.z0 - 2 && ez < c.z1 + 2);
            if (occl && !near && c.hiddenFrames >= 2) {
                hidden++;
                boxes.add(c);
                continue;
            }
            boolean q = occl && beginQuery(c, false);
            for (StaticBatch.Section s : c.sections) drawSection.accept(s);
            calls += c.sections.size();
            if (q) glEndQuery(GL_ANY_SAMPLES_PASSED);
            drawn++;
        }
        if (!boxes.isEmpty()) testBoxes(viewProj, boxes);
    }

    /** The sections of one draw state (texture, decal layer, sidedness) across every visible chunk. */
    private static final class Bucket {
        StaticBatch.Section first;
        int n;
        java.nio.IntBuffer firsts = org.lwjgl.BufferUtils.createIntBuffer(64), counts = org.lwjgl.BufferUtils.createIntBuffer(64);
        void add(StaticBatch.Section s) {
            if (n == firsts.capacity()) {
                java.nio.IntBuffer f = org.lwjgl.BufferUtils.createIntBuffer(n * 2), c = org.lwjgl.BufferUtils.createIntBuffer(n * 2);
                firsts.clear(); counts.clear();
                f.put(firsts); c.put(counts);
                firsts = f; counts = c;
            }
            if (n == 0) first = s;
            firsts.put(n, s.firstVertex());
            counts.put(n, s.vertexCount());
            n++;
        }
    }
    private final Map<Long, Bucket> buckets = new HashMap<>();
    private final List<Bucket> order = new ArrayList<>();
    private final List<Chunk> visibleScratch = new ArrayList<>();
    /** Last frame's draw calls (batched path). */
    int calls;

    /**
     * Sodium-style drawing: frustum culling, then every visible chunk's sections with the same
     * draw state go out in one glMultiDrawArrays call, surfaces before decals, nearest chunk's
     * state first. State is set once per call instead of once per chunk section. Draw order
     * inside the main pass doesn't change the picture: it has no blending (cut-outs discard)
     * and decals win by polygon offset, not by order. No occlusion queries on this path.
     */
    private static final boolean SORT_CACHE = !"false".equals(System.getProperty("cairn.sortCache"));
    private float sortX = Float.NaN, sortZ;
    private int sortedCount = -1;

    /**
     * Room occlusion in the iso view (Sodium-style occlusion culling for building insides): room groups
     * (negative chunk ids) are drawn after everything else, each inside a GPU occlusion query; a room
     * whose last queries saw nothing (under its roof, behind its walls) is skipped and only its box is
     * tested until it shows again. Results are read late and never waited for.
     */
    boolean roomOcclusion;
    private final List<Chunk> roomScratch = new ArrayList<>(), roomBoxes = new ArrayList<>();
    /** Rooms left out last frame because nothing of them showed. */
    int roomsOccluded;

    void drawBatched(Matrix4f viewProj, float ex, float ez, boolean cull, java.util.function.Consumer<StaticBatch.Section> drawSection,
                     java.util.function.Consumer<StaticBatch.Section> applyState) {
        boolean occl = roomOcclusion && boxReady();
        roomsOccluded = 0;
        roomScratch.clear();
        roomBoxes.clear();
        if (occl && cameraCut(viewProj, ex, 0f, ez)) for (Chunk c : chunks) { c.hiddenFrames = 0; c.stale = c.pending; }
        frustum.set(viewProj);
        drawn = outside = hidden = calls = roomsSkipped = 0;
        for (StaticBatch.Section s : loose) { drawSection.accept(s); calls++; }
        List<Chunk> visible = visibleScratch;
        visible.clear();
        if (!SORT_CACHE || Float.isNaN(sortX) || (ex - sortX) * (ex - sortX) + (ez - sortZ) * (ez - sortZ) > 4f || chunks.size() != sortedCount) {
            // nearest first (the GPU skips what's hidden behind it): sorted again after two tiles of walking
            for (Chunk c : chunks) { float cx = (c.x0 + c.x1) * 0.5f, cz = (c.z0 + c.z1) * 0.5f; c.dist = (cx - ex) * (cx - ex) + (cz - ez) * (cz - ez); }
            chunks.sort((p, q) -> Float.compare(p.dist, q.dist));
            sortX = ex; sortZ = ez; sortedCount = chunks.size();
        }
        for (Chunk c : chunks) {
            if (roomHidden(c)) continue;
            if (cull && !frustum.testAab(c.x0 - 0.5f, c.y0 - 0.5f, c.z0 - 0.5f, c.x1 + 0.5f, c.y1 + 3f, c.z1 + 0.5f)) {
                outside++;
                c.hiddenFrames = 0;     // back in view later: drawn at once, never popping in a frame late
                continue;
            }
            if (occl && c.id < 0) {
                readResult(c);
                if (c.hiddenFrames >= 3) { roomsOccluded++; hidden++; roomBoxes.add(c); }
                else roomScratch.add(c);
                continue;
            }
            visible.add(c);      // already nearest first: the list is sorted when the camera has moved
        }
        for (Bucket b : order) b.n = 0;
        order.clear();
        for (Chunk c : visible) {
            for (StaticBatch.Section s : c.sections) {
                long key = ((long) s.glTexture() << 8) | ((long) s.layer() << 1) | (s.oneSided() ? 1L : 0L);
                Bucket b = buckets.computeIfAbsent(key, k -> new Bucket());
                if (b.n == 0) order.add(b);
                b.add(s);
            }
            drawn++;
        }
        // surfaces first, then each decal layer; within a layer, the nearest chunk's state first
        order.sort((p, q) -> Integer.compare(p.first.layer(), q.first.layer()));
        for (Bucket b : order) {
            applyState.accept(b.first);
            b.firsts.position(0).limit(b.n);
            b.counts.position(0).limit(b.n);
            org.lwjgl.opengl.GL14.glMultiDrawArrays(GL_TRIANGLES, b.firsts, b.counts);
            b.firsts.clear();
            b.counts.clear();
            calls++;
        }
        // the rooms last, against the depth of the roofs and walls drawn above
        for (Chunk c : roomScratch) {
            boolean q = beginQuery(c, false);
            for (StaticBatch.Section s : c.sections) { drawSection.accept(s); calls++; }
            if (q) glEndQuery(GL_ANY_SAMPLES_PASSED);
            drawn++;
        }
        if (!roomBoxes.isEmpty()) testBoxes(viewProj, roomBoxes);
        if (buckets.size() > 4096) buckets.clear();   // textures come and go: don't keep stale states forever
    }

    private final org.joml.Vector3f lastDir = new org.joml.Vector3f(), dirScratch = new org.joml.Vector3f();
    private float lastEx = Float.NaN, lastEy, lastEz;

    /** Did the camera turn more than ~25 degrees or move more than 4 tiles since the last occlusion frame? */
    private boolean cameraCut(Matrix4f viewProj, float ex, float ey, float ez) {
        viewProj.positiveZ(dirScratch).normalize();
        boolean cut = Float.isNaN(lastEx)
                || dirScratch.dot(lastDir) < 0.9f
                || (ex - lastEx) * (ex - lastEx) + (ey - lastEy) * (ey - lastEy) + (ez - lastEz) * (ez - lastEz) > 16f;
        lastDir.set(dirScratch);
        lastEx = ex; lastEy = ey; lastEz = ez;
        return cut;
    }

    /** Takes every finished result, oldest first; stops at the first one still in flight. */
    private void readResult(Chunk c) {
        while (c.pending > 0) {
            int q = c.query[c.oldest];
            if (glGetQueryObjecti(q, GL_QUERY_RESULT_AVAILABLE) == 0) return;   // not ready: keep the last answer
            boolean seen = glGetQueryObjecti(q, GL_QUERY_RESULT) != 0;
            c.oldest = (c.oldest + 1) % QUERIES;
            c.pending--;
            if (c.stale > 0) { c.stale--; continue; }   // asked from a view the camera has left
            c.hiddenFrames = seen ? 0 : Math.min(1000, c.hiddenFrames + 1);
        }
    }

    /** Starts a query on the chunk's next free slot; false if all are still in flight (none started). */
    private boolean beginQuery(Chunk c, boolean box) {
        if (c.pending >= QUERIES) return false;
        int slot = (c.oldest + c.pending) % QUERIES;
        if (c.query[slot] == 0) c.query[slot] = glGenQueries();
        glBeginQuery(GL_ANY_SAMPLES_PASSED, c.query[slot]);
        c.pending++;
        c.testedBox = box;
        return true;
    }

    /** The hidden chunks' bounding boxes against the depth drawn so far: does any of it show? */
    private void testBoxes(Matrix4f viewProj, List<Chunk> boxes) {
        int prog = glGetInteger(GL_CURRENT_PROGRAM), vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        boolean cull = glIsEnabled(GL_CULL_FACE);
        glUseProgram(boxProgram.id);
        float[] m = new float[16];
        boxProgram.mat4("u_vp", viewProj.get(m));
        glColorMask(false, false, false, false);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glBindVertexArray(boxVao);
        for (Chunk c : boxes) {
            boxProgram.vec3("u_min", c.x0 - 0.1f, c.y0 - 0.1f, c.z0 - 0.1f);
            boxProgram.vec3("u_max", c.x1 + 0.1f, c.y1 + 0.1f, c.z1 + 0.1f);
            if (!beginQuery(c, true)) continue;
            glDrawArrays(GL_TRIANGLES, 0, 36);
            glEndQuery(GL_ANY_SAMPLES_PASSED);
        }
        glColorMask(true, true, true, true);
        glDepthMask(true);
        if (cull) glEnable(GL_CULL_FACE);
        glBindVertexArray(vao);
        glUseProgram(prog);
    }

    private boolean boxReady() {
        if (boxProgram != null) return true;
        if (boxFailed) return false;
        try {
            boxProgram = new ShaderProgram("cairn_chunk_box", """
                    #version 330
                    in vec3 a_pos;
                    uniform mat4 u_vp;
                    uniform vec3 u_min, u_max;
                    void main() { gl_Position = u_vp * vec4(mix(u_min, u_max, a_pos), 1.0); }
                    """, """
                    #version 330
                    out vec4 o;
                    void main() { o = vec4(0.0); }
                    """);
            float[] v = new float[36 * 3];
            int[][] f = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};
            int n = 0;
            for (int[] q : f) {
                for (int k : new int[]{q[0], q[1], q[2], q[0], q[2], q[3]}) {
                    v[n++] = (k >> 2) & 1; v[n++] = (k >> 1) & 1; v[n++] = k & 1;
                }
            }
            int prevVao = glGetInteger(GL_VERTEX_ARRAY_BINDING), prevBuf = glGetInteger(GL_ARRAY_BUFFER_BINDING);
            boxVao = glGenVertexArrays();
            glBindVertexArray(boxVao);
            boxVbo = glGenBuffers();
            glBindBuffer(GL_ARRAY_BUFFER, boxVbo);
            FloatBuffer fb = org.lwjgl.BufferUtils.createFloatBuffer(v.length).put(v);
            fb.flip();
            glBufferData(GL_ARRAY_BUFFER, fb, GL_STATIC_DRAW);
            glEnableVertexAttribArray(cairn.render.gl.GlBackend.A_POS);
            glVertexAttribPointer(cairn.render.gl.GlBackend.A_POS, 3, GL_FLOAT, false, 12, 0L);
            glBindVertexArray(prevVao);
            glBindBuffer(GL_ARRAY_BUFFER, prevBuf);
            return true;
        } catch (Throwable t) {
            boxFailed = true;
            RenderStatus.log("occlusion culling unavailable: " + t);
            return false;
        }
    }

    private void releaseQueries() {
        for (Chunk c : chunks) {
            for (int i = 0; i < QUERIES; i++) if (c.query[i] != 0) { glDeleteQueries(c.query[i]); c.query[i] = 0; }
            c.oldest = c.pending = c.stale = 0;
        }
        lastEx = Float.NaN;
    }

    /** Frees the queries and the box (GPU released). */
    void release() {
        releaseQueries();
        chunks.clear();
        loose.clear();
        version = Long.MIN_VALUE;
        batch = null;
        if (boxVao != 0) { glDeleteVertexArrays(boxVao); boxVao = 0; }
        if (boxVbo != 0) { glDeleteBuffers(boxVbo); boxVbo = 0; }
        if (boxProgram != null) { glDeleteProgram(boxProgram.id); boxProgram = null; }
    }

    String status() { return drawn + " chunks drawn, " + outside + " out of view, " + hidden + " hidden (" + roomsOccluded + " rooms under roofs), " + roomsSkipped + " rooms left out" + (calls > 0 ? ", " + calls + " draw calls" : ""); }
}

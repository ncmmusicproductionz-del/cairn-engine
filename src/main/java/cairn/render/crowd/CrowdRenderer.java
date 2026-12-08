package cairn.render.crowd;

import org.lwjgl.system.MemoryUtil;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.lwjgl.opengl.GL43.*;

/**
 * The crowd and the game's far zombies, GPU-skinned and dressed in the game's own outfits, hair and hats
 * (Java + LWJGL port of the mod's Odin renderer, so the mod ships without native code). Clips are baked once
 * into palette frames per mesh; a compute pass culls to the screen and fills one indirect draw per look piece.
 * Every bit of GL state touched is saved and put back.
 */
public final class CrowdRenderer {

    static final int BAKE_FRAMES = 48, CLIP_N = 3;
    private static final String[] CLIPS = {"Zombie/Zombie_Walk", "Zombie/Zombie_Idle", "Zombie/Zombie_Idle_FloorOnBack"};

    private record GMesh(int baseVertex, int firstIndex, int indexCount, int palBase, int bones) {}
    private record GPiece(int mesh, int tex, float[] tint) {}

    private boolean ready;
    private String log = "";
    private int prog, cull, fill, vao, vbuf, ibuf, pbuf, instBuf, idBuf, cntBuf, cmdBuf, cmdLook;
    private int instCap, idCap, nCmds;
    private final float[] clipFps = new float[4];
    private final List<GMesh> meshes = new ArrayList<>();
    @SuppressWarnings("unchecked")
    private final List<GPiece>[] looks = new List[Wardrobe.N_LOOKS];
    private final Map<String, Integer> textures = new HashMap<>();
    private int missing;
    private final Map<String, Integer> loc = new HashMap<>();

    public boolean ready() { return ready; }
    public String log() { return log; }

    /** One placement function shared by the vertex and culling shaders, so they cannot drift. */
    private static final String HORDE_PLACE = """
            vec3 horde_base; float horde_yaw;
            void horde_place(uint id) {
                float k = float(id) + 6.0;
                float ang = k * 2.3999632;
                vec2 dir = vec2(cos(ang), sin(ang));
                float maxR = u_spacing * sqrt(k);
                float travel = 0.0;
                if (u_walk > 0.0) travel = u_time * u_walk * (0.85 + 0.3 * rnd(id, 3u)) + rnd(id, 6u) * maxR;
                float r = travel - maxR * floor(travel / maxR);
                float radius = maxR - r + u_center.w;
                vec2 off = dir * radius + (vec2(rnd(id, 0u), rnd(id, 1u)) - 0.5) * 0.5;
                horde_base = vec3(u_center.x + off.x, u_center.y, u_center.z + off.y);
                vec2 d = u_target.xz - horde_base.xz;
                horde_yaw = atan(-d.y, d.x);
            }
            """;

    private static final String VS = """
            #version 430
            struct V { vec4 p; vec4 n; uint j; uint w; uint pad0; uint pad1; };
            layout(std430, binding = 0) readonly buffer Verts { V vs[]; };
            layout(std430, binding = 1) readonly buffer Pal { vec4 rows[]; };
            struct I { vec4 a; vec4 b; };
            layout(std430, binding = 2) readonly buffer Insts { I inst[]; };
            layout(std430, binding = 3) readonly buffer Ids { uint ids[]; };
            uniform int u_cap, u_list, u_look, u_nlooks, u_palBase, u_bones, u_frames;
            uniform float u_fpsc[4];
            uniform mat4 u_vp;
            uniform vec4 u_center;
            uniform vec4 u_target;
            uniform float u_time;
            uniform float u_spacing, u_walk;
            uniform vec3 u_light, u_tint;
            out vec2 o_uv;
            out vec3 o_col;
            uint hash(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return x; }
            float rnd(uint i, uint s) { return float(hash(i * 4u + s) & 0xffffffu) / 16777216.0; }
            """ + HORDE_PLACE + """
            void main() {
                V v = vs[gl_VertexID];
                uint id = ids[u_look * u_cap + gl_InstanceID];
                horde_place(id);
                vec3 base = horde_base;
                float yaw = horde_yaw;
                vec3 lit = u_light;
                int clip = 0;
                float phase = rnd(id, 4u), speed = 0.85 + 0.3 * rnd(id, 3u);
                if (u_list != 0) {
                    I d = inst[id];
                    base = d.a.xyz; yaw = d.a.w; lit = d.b.rgb;
                    clip = int(d.b.w); phase = fract(d.b.w); speed = 1.0;
                }
                float fr = u_time * u_fpsc[clip] * speed + phase * float(u_frames);
                float fl = floor(fr);
                int f0 = int(mod(fl, float(u_frames))) + clip * u_frames;
                int f1 = (f0 - clip * u_frames + 1) % u_frames + clip * u_frames;
                float a = fr - fl;
                vec4 w = unpackUnorm4x8(v.w);
                uvec4 j = uvec4(v.j & 255u, (v.j >> 8) & 255u, (v.j >> 16) & 255u, v.j >> 24);
                vec4 r0 = vec4(0), r1 = vec4(0), r2 = vec4(0);
                for (int q = 0; q < 4; q++) {
                    if (w[q] <= 0.0) continue;
                    int b0 = u_palBase + (f0 * u_bones + int(j[q])) * 3;
                    int b1 = u_palBase + (f1 * u_bones + int(j[q])) * 3;
                    r0 += mix(rows[b0], rows[b1], a) * w[q];
                    r1 += mix(rows[b0 + 1], rows[b1 + 1], a) * w[q];
                    r2 += mix(rows[b0 + 2], rows[b1 + 2], a) * w[q];
                }
                vec4 p4 = vec4(v.p.xyz, 1.0), n4 = vec4(v.n.xyz, 0.0);
                vec3 p = vec3(dot(r0, p4), dot(r1, p4), dot(r2, p4));
                vec3 n = normalize(vec3(dot(r0, n4), dot(r1, n4), dot(r2, n4)) + 1e-6);
                float c = cos(yaw), s = sin(yaw);
                p = vec3(c * p.x + s * p.z, p.y, -s * p.x + c * p.z);
                n = vec3(c * n.x + s * n.z, n.y, -s * n.x + c * n.z);
                gl_Position = u_vp * vec4(base + p, 1.0);
                o_uv = vec2(v.p.w, v.n.w);
                float sun = 0.55 + 0.45 * max(dot(n, normalize(vec3(-0.4, 0.85, 0.3))), 0.0);
                o_col = lit * sun * u_tint * (0.92 + 0.16 * rnd(id, 5u));
            }
            """;

    private static final String FS = """
            #version 430
            in vec2 o_uv;
            in vec3 o_col;
            uniform sampler2D u_tex;
            layout(location = 0) out vec4 o;
            void main() {
                vec4 t = texture(u_tex, o_uv);
                if (t.a < 0.3) discard;
                o = vec4(t.rgb * o_col, 1.0);
            }
            """;

    private static final String CS = """
            #version 430
            layout(local_size_x = 64) in;
            struct I { vec4 a; vec4 b; };
            layout(std430, binding = 2) readonly buffer Insts { I inst[]; };
            layout(std430, binding = 3) writeonly buffer Ids { uint ids[]; };
            layout(std430, binding = 4) buffer Counts { uint counts[]; };
            uniform int u_list, u_count, u_cap, u_nlooks;
            uniform vec4 u_center;
            uniform vec4 u_target;
            uniform float u_time;
            uniform float u_spacing, u_walk;
            uniform mat4 u_vp;
            uint hash(uint x) { x ^= x >> 16; x *= 0x7feb352du; x ^= x >> 15; x *= 0x846ca68bu; x ^= x >> 16; return x; }
            float rnd(uint i, uint s) { return float(hash(i * 4u + s) & 0xffffffu) / 16777216.0; }
            """ + HORDE_PLACE + """
            void main() {
                uint i = gl_GlobalInvocationID.x;
                if (i >= uint(u_count)) return;
                vec3 base;
                uint look;
                if (u_list != 0) {
                    base = inst[i].a.xyz;
                    look = uint(int(fract(inst[i].b.w) * 9973.0) % u_nlooks);
                } else {
                    horde_place(uint(i));
                    base = horde_base;
                    look = i % uint(u_nlooks);
                }
                vec4 c = u_vp * vec4(base + vec3(0.0, 0.9, 0.0), 1.0);
                float m = 0.15 * abs(c.w) + 0.25;
                if (c.x < -c.w - m || c.x > c.w + m || c.y < -c.w - m || c.y > c.w + m || c.z < -c.w - m || c.z > c.w + m) return;
                uint slot = atomicAdd(counts[look], 1u);
                if (slot < uint(u_cap)) ids[look * uint(u_cap) + slot] = i;
            }
            """;

    private static final String FILL = """
            #version 430
            layout(local_size_x = 64) in;
            struct Cmd { uint count; uint instances; uint first; int baseVertex; uint baseInstance; };
            layout(std430, binding = 4) readonly buffer Counts { uint counts[]; };
            layout(std430, binding = 5) buffer Cmds { Cmd cmds[]; };
            layout(std430, binding = 6) readonly buffer CmdLook { uint cmd_look[]; };
            uniform int u_cmds, u_cap;
            void main() {
                uint k = gl_GlobalInvocationID.x;
                if (k >= uint(u_cmds)) return;
                cmds[k].instances = min(counts[cmd_look[k]], uint(u_cap));
            }
            """;

    // ---------------------------------------------------------------- build

    private int shader(int kind, String src) {
        int s = glCreateShader(kind);
        glShaderSource(s, src);
        glCompileShader(s);
        if (glGetShaderi(s, GL_COMPILE_STATUS) == 0) {
            log = "shader: " + glGetShaderInfoLog(s);
            glDeleteShader(s);
            return 0;
        }
        return s;
    }

    private int program(String... vsfsOrCs) {
        int p = glCreateProgram();
        int[] kinds = vsfsOrCs.length == 1 ? new int[]{GL_COMPUTE_SHADER} : new int[]{GL_VERTEX_SHADER, GL_FRAGMENT_SHADER};
        for (int i = 0; i < vsfsOrCs.length; i++) {
            int s = shader(kinds[i], vsfsOrCs[i]);
            if (s == 0) return 0;
            glAttachShader(p, s);
            glDeleteShader(s);
        }
        glLinkProgram(p);
        if (glGetProgrami(p, GL_LINK_STATUS) == 0) { log = "link: " + glGetProgramInfoLog(p); return 0; }
        return p;
    }

    private int u(int p, String n) { return loc.computeIfAbsent(p + ":" + n, k -> glGetUniformLocation(p, n)); }

    /** Render thread, the game's GL context current. media = the game's media folder. 0 = ok. */
    public int init(Path media) {
        long t0 = System.nanoTime();
        Skel.Body male = Skel.bodyLoad(media.resolve("models_X/Skinned/MaleBody.x"));
        if (!male.ok) { log = "MaleBody.x not loaded"; return -2; }
        Skel.Anim walk = Skel.animLoad(media.resolve("anims_X/Zombie/Zombie_Walk.x"), male.rig);
        if (!walk.ok) { log = "Zombie_Walk.x not loaded"; return -2; }
        Skel.quatConj = Skel.detectQuatConvention(male, walk);
        Skel.calibrate(male, walk);
        Skel.Anim[] clips = new Skel.Anim[CLIP_N];
        for (int c = 0; c < CLIP_N; c++) {
            clips[c] = walk;
            if (c > 0) {
                Skel.Anim x = Skel.animLoad(media.resolve("anims_X/" + CLIPS[c] + ".x"), male.rig);
                if (x.ok) clips[c] = x;
            }
            clipFps[c] = BAKE_FRAMES / Math.max(clips[c].seconds, 0.1f);
        }
        float[] side = M.cross(male.bu, male.bf);
        float[] basis = {side[0], side[1], side[2], 0, male.bu[0], male.bu[1], male.bu[2], 0, male.bf[0], male.bf[1], male.bf[2], 0, 0, 0, 0, 1};
        float[] world = M.mul(M.mul(M.translate(0, -male.ground, 0), M.scale(male.scale, male.scale, male.scale)), basis);

        Wardrobe wd = new Wardrobe(media);
        wd.loadTables();
        wd.meshes.add(male);
        int female = wd.mesh("Skinned/FemaleBody", male);
        wd.roll(male, 0, female);

        // the rig's posed frames per clip frame (shared by every mesh), world-placed
        int nf = male.rig.frames.size();
        float[][][] glob = new float[CLIP_N * BAKE_FRAMES][][];
        float[][] locs = new float[nf][];
        for (int c = 0; c < CLIP_N; c++)
            for (int f = 0; f < BAKE_FRAMES; f++) {
                Skel.poseLocals(male, clips[c], clips[c].seconds * f / BAKE_FRAMES, true, locs);
                float[][] g = new float[nf][];
                for (int i = 0; i < nf; i++) { int p = male.rig.frames.get(i).parent; g[i] = p >= 0 ? M.mul(g[p], locs[i]) : locs[i]; }
                for (int i = 0; i < nf; i++) g[i] = M.mul(world, g[i]);
                glob[c * BAKE_FRAMES + f] = g;
            }

        int vertTotal = 0, idxTotal = 0, palTotal = 0;
        for (Skel.Body b : wd.meshes) { vertTotal += b.verts.length; idxTotal += b.tris.length; palTotal += CLIP_N * BAKE_FRAMES * b.offset.length * 3; }
        ByteBuffer verts = MemoryUtil.memAlloc(vertTotal * 48);
        IntBuffer idx = MemoryUtil.memAllocInt(Math.max(1, idxTotal));
        FloatBuffer pal = MemoryUtil.memAllocFloat(Math.max(4, palTotal * 4));
        try {
            int bv = 0, fi = 0, pb = 0;
            for (Skel.Body b : wd.meshes) {
                meshes.add(new GMesh(bv, fi, b.tris.length, pb / 4, b.offset.length));
                for (int fr = 0; fr < CLIP_N * BAKE_FRAMES; fr++)
                    for (int s = 0; s < b.offset.length; s++) {
                        float[] m = M.mul(glob[fr][b.skinFrame[s]], b.offset[s]);
                        for (int r = 0; r < 3; r++) { pal.put(m[r * 4]).put(m[r * 4 + 1]).put(m[r * 4 + 2]).put(m[r * 4 + 3]); pb += 4; }
                    }
                for (int i = 0; i < b.verts.length; i++) {
                    float[] p = b.verts[i];
                    float[] uv = b.uvs != null && i < b.uvs.length ? b.uvs[i] : new float[2];
                    float[] n = b.normals != null && i < b.normals.length ? b.normals[i] : new float[]{0, 1, 0};
                    int[] jj = b.joint[i];
                    float[] ww = b.weight[i];
                    verts.putFloat(p[0]).putFloat(p[1]).putFloat(p[2]).putFloat(uv[0]);
                    verts.putFloat(n[0]).putFloat(n[1]).putFloat(n[2]).putFloat(uv[1]);
                    verts.putInt((jj[0] & 255) | (jj[1] & 255) << 8 | (jj[2] & 255) << 16 | (jj[3] & 255) << 24);
                    verts.putInt(Math.round(ww[0] * 255) | Math.round(ww[1] * 255) << 8 | Math.round(ww[2] * 255) << 16 | Math.round(ww[3] * 255) << 24);
                    verts.putInt(0).putInt(0);
                }
                idx.put(b.tris);
                bv += b.verts.length;
                fi += b.tris.length;
            }
            verts.flip(); idx.flip(); pal.flip();

            GlSaved saved = GlSaved.save();
            try {
                prog = program(VS, FS);
                cull = program(CS);
                fill = program(FILL);
                if (prog == 0 || cull == 0 || fill == 0) return -3;
                vao = glGenVertexArrays();
                glBindVertexArray(vao);
                ibuf = glGenBuffers();
                glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ibuf);
                glBufferData(GL_ELEMENT_ARRAY_BUFFER, idx, GL_STATIC_DRAW);
                vbuf = buffer(verts);
                pbuf = buffer(pal);
                instBuf = glGenBuffers(); idBuf = glGenBuffers(); cntBuf = glGenBuffers(); cmdBuf = glGenBuffers(); cmdLook = glGenBuffers();
                glActiveTexture(GL_TEXTURE0);
                int pieces = 0;
                IntBuffer cmds = MemoryUtil.memAllocInt(400 * 5);
                IntBuffer lk = MemoryUtil.memAllocInt(400);
                try {
                    for (int li = 0; li < Wardrobe.N_LOOKS; li++) {
                        looks[li] = new ArrayList<>();
                        for (Wardrobe.Piece pc : wd.looks[li].pieces) {
                            if (pieces >= 400) break;
                            looks[li].add(new GPiece(pc.mesh, texture(media, pc.tex), pc.tint));
                            GMesh m = meshes.get(pc.mesh);
                            cmds.put(m.indexCount).put(0).put(m.firstIndex).put(m.baseVertex).put(0);
                            lk.put(li);
                            pieces++;
                        }
                    }
                    nCmds = pieces;
                    cmds.flip(); lk.flip();
                    glBindBuffer(GL_SHADER_STORAGE_BUFFER, cmdBuf);
                    glBufferData(GL_SHADER_STORAGE_BUFFER, cmds, GL_DYNAMIC_DRAW);
                    glBindBuffer(GL_SHADER_STORAGE_BUFFER, cmdLook);
                    glBufferData(GL_SHADER_STORAGE_BUFFER, lk, GL_STATIC_DRAW);
                    glBindBuffer(GL_SHADER_STORAGE_BUFFER, cntBuf);
                    glBufferData(GL_SHADER_STORAGE_BUFFER, Wardrobe.N_LOOKS * 4L, GL_DYNAMIC_DRAW);
                } finally {
                    MemoryUtil.memFree(cmds);
                    MemoryUtil.memFree(lk);
                }
                ready = true;
                log = String.format(Locale.ROOT, "ok (Java): %d meshes, %d verts, %d looks / %d pieces (%d rigid items could not load), %d textures (%d missing), built in %.0f ms",
                        meshes.size(), vertTotal, Wardrobe.N_LOOKS, pieces, wd.rigidFailed, textures.size(), missing, (System.nanoTime() - t0) / 1e6);
                return 0;
            } finally {
                saved.restore();
            }
        } finally {
            MemoryUtil.memFree(verts);
            MemoryUtil.memFree(idx);
            MemoryUtil.memFree(pal);
        }
    }

    private static int buffer(java.nio.Buffer data) {
        int b = glGenBuffers();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER, b);
        if (data instanceof ByteBuffer bb) glBufferData(GL_SHADER_STORAGE_BUFFER, bb, GL_STATIC_DRAW);
        else glBufferData(GL_SHADER_STORAGE_BUFFER, (FloatBuffer) data, GL_STATIC_DRAW);
        return b;
    }

    /** A texture from media/textures (cached; grey when missing). */
    private int texture(Path media, String rel) {
        String key = rel.toLowerCase(Locale.ROOT);
        Integer t = textures.get(key);
        if (t != null) return t;
        int w = 1, h = 1;
        ByteBuffer px = MemoryUtil.memAlloc(4);
        px.put((byte) 150).put((byte) 140).put((byte) 125).put((byte) 255).flip();
        try {
            Path p = media.resolve("textures/" + rel.replace('\\', '/') + ".png");
            BufferedImage img = Files.isRegularFile(p) ? ImageIO.read(p.toFile()) : null;
            if (img != null) {
                w = img.getWidth(); h = img.getHeight();
                int[] argb = img.getRGB(0, 0, w, h, null, 0, w);
                MemoryUtil.memFree(px);
                px = MemoryUtil.memAlloc(w * h * 4);
                for (int c : argb) px.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
                px.flip();
            } else missing++;
        } catch (Exception e) {
            missing++;
        }
        int id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, px);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        MemoryUtil.memFree(px);
        textures.put(key, id);
        return id;
    }

    // ---------------------------------------------------------------- frame

    /**
     * Render thread. list = null: the crowd of count around (cx, cy, cz); else count x 8 floats
     * (x, up, z, yaw, light r g b, clip + phase) of real zombies.
     */
    public void render(FloatBuffer vp, int count, float time, float cx, float cy, float cz, float light,
                       FloatBuffer list, HordeLayout.Params layout) {
        if (!ready || count <= 0) return;
        GlSaved s = GlSaved.save();
        try {
            glUseProgram(prog);
            glBindVertexArray(vao);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, vbuf);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 1, pbuf);
            if (list != null) {
                long bytes = count * 32L;
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, instBuf);
                if (bytes > instCap) instCap = (int) Math.max(bytes, Math.max(instCap * 2L, 64 * 1024));
                glBufferData(GL_SHADER_STORAGE_BUFFER, instCap, GL_STREAM_DRAW);
                FloatBuffer view = list.duplicate();
                view.position(0).limit(count * 8);
                glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, view);
            }
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 2, instBuf);
            int cap = count;
            long need = (long) cap * Wardrobe.N_LOOKS * 4;
            if (need > idCap) {
                idCap = (int) Math.max(need, Math.max(idCap * 2L, 1 << 20));
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, idBuf);
                glBufferData(GL_SHADER_STORAGE_BUFFER, idCap, GL_DYNAMIC_DRAW);
            }
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, cntBuf);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER, 0, new int[Wardrobe.N_LOOKS]);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, idBuf);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, cntBuf);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 5, cmdBuf);
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 6, cmdLook);

            glUseProgram(cull);
            glUniform1i(u(cull, "u_list"), list != null ? 1 : 0);
            glUniform1i(u(cull, "u_count"), count);
            glUniform1i(u(cull, "u_cap"), cap);
            glUniform1i(u(cull, "u_nlooks"), Wardrobe.N_LOOKS);
            glUniform4f(u(cull, "u_center"), cx, cy, cz, 1.5f);
            glUniform4f(u(cull, "u_target"), layout.targetX(), layout.targetY(), layout.targetZ(), 0f);
            glUniform1f(u(cull, "u_spacing"), layout.spacing());
            glUniform1f(u(cull, "u_walk"), layout.walk());
            glUniform1f(u(cull, "u_time"), time);
            glUniformMatrix4fv(u(cull, "u_vp"), false, vp);
            glDispatchCompute((count + 63) / 64, 1, 1);
            glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
            glUseProgram(fill);
            glUniform1i(u(fill, "u_cmds"), nCmds);
            glUniform1i(u(fill, "u_cap"), cap);
            glDispatchCompute((nCmds + 63) / 64, 1, 1);
            glMemoryBarrier(GL_COMMAND_BARRIER_BIT | GL_SHADER_STORAGE_BARRIER_BIT);

            glUseProgram(prog);
            glUniform1i(u(prog, "u_list"), list != null ? 1 : 0);
            glUniform1i(u(prog, "u_nlooks"), Wardrobe.N_LOOKS);
            glUniform1i(u(prog, "u_cap"), cap);
            glUniform1fv(u(prog, "u_fpsc"), clipFps);
            glActiveTexture(GL_TEXTURE0);
            glBindSampler(0, 0);
            glUniformMatrix4fv(u(prog, "u_vp"), false, vp);
            glUniform4f(u(prog, "u_center"), cx, cy, cz, 1.5f);
            glUniform4f(u(prog, "u_target"), layout.targetX(), layout.targetY(), layout.targetZ(), 0f);
            glUniform1f(u(prog, "u_spacing"), layout.spacing());
            glUniform1f(u(prog, "u_walk"), layout.walk());
            glUniform1f(u(prog, "u_time"), time);
            glUniform1i(u(prog, "u_frames"), BAKE_FRAMES);
            glUniform3f(u(prog, "u_light"), light, light, light);
            glUniform1i(u(prog, "u_tex"), 0);
            glDisable(GL_BLEND);
            glDisable(GL_CULL_FACE);
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_STENCIL_TEST);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(true);
            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, cmdBuf);
            int lookLoc = u(prog, "u_look"), palLoc = u(prog, "u_palBase"), bonesLoc = u(prog, "u_bones"), tintLoc = u(prog, "u_tint");
            long cmd = 0;
            for (int li = 0; li < Wardrobe.N_LOOKS; li++) {
                glUniform1i(lookLoc, li);
                for (GPiece pc : looks[li]) {
                    GMesh m = meshes.get(pc.mesh);
                    glBindTexture(GL_TEXTURE_2D, pc.tex);
                    glUniform1i(palLoc, m.palBase);
                    glUniform1i(bonesLoc, m.bones);
                    glUniform3f(tintLoc, pc.tint[0], pc.tint[1], pc.tint[2]);
                    glDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, cmd * 20);
                    cmd++;
                }
            }
            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
        } finally {
            s.restore();
        }
    }

    public void shutdown() {
        if (!ready) return;
        glDeleteProgram(prog); glDeleteProgram(cull); glDeleteProgram(fill);
        glDeleteVertexArrays(vao);
        for (int b : new int[]{vbuf, ibuf, pbuf, instBuf, idBuf, cntBuf, cmdBuf, cmdLook}) glDeleteBuffers(b);
        for (int t : textures.values()) glDeleteTextures(t);
        textures.clear();
        ready = false;
    }

    // ---------------------------------------------------------------- GL state

    /** Everything the crowd changes, put back afterwards. */
    static final class GlSaved {
        int program, vao, arrayBuf, ssboGeneric, activeTex, tex0, sampler0, indirect, depthFunc;
        final int[] ssbo = new int[7];
        final long[] off = new long[7], size = new long[7];
        boolean blend, depth, cull, scissor, stencil, depthMask;

        static GlSaved save() {
            GlSaved s = new GlSaved();
            s.program = glGetInteger(GL_CURRENT_PROGRAM);
            s.vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
            s.arrayBuf = glGetInteger(GL_ARRAY_BUFFER_BINDING);
            s.ssboGeneric = glGetInteger(GL_SHADER_STORAGE_BUFFER_BINDING);
            s.indirect = glGetInteger(GL_DRAW_INDIRECT_BUFFER_BINDING);
            for (int i = 0; i < 7; i++) {
                s.ssbo[i] = glGetIntegeri(GL_SHADER_STORAGE_BUFFER_BINDING, i);
                s.off[i] = glGetInteger64i(GL_SHADER_STORAGE_BUFFER_START, i);
                s.size[i] = glGetInteger64i(GL_SHADER_STORAGE_BUFFER_SIZE, i);
            }
            s.activeTex = glGetInteger(GL_ACTIVE_TEXTURE);
            glActiveTexture(GL_TEXTURE0);
            s.tex0 = glGetInteger(GL_TEXTURE_BINDING_2D);
            s.sampler0 = glGetInteger(GL_SAMPLER_BINDING);
            s.blend = glIsEnabled(GL_BLEND);
            s.depth = glIsEnabled(GL_DEPTH_TEST);
            s.cull = glIsEnabled(GL_CULL_FACE);
            s.scissor = glIsEnabled(GL_SCISSOR_TEST);
            s.stencil = glIsEnabled(GL_STENCIL_TEST);
            s.depthMask = glGetBoolean(GL_DEPTH_WRITEMASK);
            s.depthFunc = glGetInteger(GL_DEPTH_FUNC);
            return s;
        }

        private static void on(int cap, boolean v) { if (v) glEnable(cap); else glDisable(cap); }

        void restore() {
            glUseProgram(program);
            glBindVertexArray(vao);
            glBindBuffer(GL_ARRAY_BUFFER, arrayBuf);
            for (int i = 0; i < 7; i++) {
                if (ssbo[i] != 0 && size[i] > 0) glBindBufferRange(GL_SHADER_STORAGE_BUFFER, i, ssbo[i], off[i], size[i]);
                else glBindBufferBase(GL_SHADER_STORAGE_BUFFER, i, ssbo[i]);
            }
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, ssboGeneric);
            glBindBuffer(GL_DRAW_INDIRECT_BUFFER, indirect);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, tex0);
            glBindSampler(0, sampler0);
            glActiveTexture(activeTex);
            on(GL_BLEND, blend);
            on(GL_DEPTH_TEST, depth);
            on(GL_CULL_FACE, cull);
            on(GL_SCISSOR_TEST, scissor);
            on(GL_STENCIL_TEST, stencil);
            glDepthMask(depthMask);
            glDepthFunc(depthFunc);
        }
    }
}

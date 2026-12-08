/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.frame.FrameSnapshot;
import cairn.frame.StaticBatch;
import cairn.render.gl.GlBackend;
import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;

import java.nio.FloatBuffer;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Rain and snow falling in the 3D view, and autumn leaves blowing in the wind.
 *
 * One fixed buffer of seeded particles; the vertex shader moves them (falling, wind, snow's
 * sway) and wraps them around the camera's subject in world-locked cells, so walking through the
 * rain doesn't drag it along. Each particle is a streak along its velocity (rain) or a soft dot
 * facing the camera (snow). Drops are hidden below the rain cover the scanner records (roofs,
 * rooms, floors above) and behind anything solid (depth test), so it never rains indoors, even
 * in the iso cutaway where the roof itself isn't drawn.
 *
 * Costs: about 1 MB of video memory for the buffer, a tiny cover texture, one draw call. Nothing
 * is made until it first rains in the 3D view; everything is released with the 3D view.
 *
 * Render thread.
 */
final class WeatherPass {

    static final int MAX = 8000;

    private static final String VERTEX = """
            #version 330
            in vec4 a_col;       // seed: x, z (0..1 across the box), phase, random
            in vec2 a_uv;        // corner of the particle's quad (-1..1)
            uniform mat4 u_viewProj;
            uniform vec3 u_center;
            uniform vec2 u_box;          // half width, height
            uniform float u_time;
            uniform float u_fall;        // units per second
            uniform vec2 u_wind;         // units per second (x, z)
            uniform vec2 u_size;         // width, length
            uniform vec3 u_right, u_up, u_view;
            uniform float u_snow;
            uniform float u_leaf;        // 1 = autumn leaves: slow, fluttering, spinning
            uniform sampler2D u_cover;
            uniform vec3 u_coverOrigin;  // first tile x, z, tiles across
            uniform float u_coverOn;
            out vec2 v_corner;
            out float v_alpha;
            out float v_rnd;
            void main() {
                float B = u_box.x * 2.0, H = u_box.y;
                float speed = 0.8 + 0.4 * a_col.w;
                float fallDist = u_fall * u_time * speed + a_col.z * H;
                float top = u_center.y + H * 0.7;
                vec3 p;
                p.y = top - mod(fallDist, H);
                float secs = fallDist / max(u_fall * speed, 0.01);
                vec2 base = a_col.xy * B + u_wind * secs;
                if (u_snow > 0.5) base += vec2(sin(secs * 1.3 + a_col.w * 6.283), cos(secs * 1.1 + a_col.w * 4.0)) * 0.35;
                if (u_leaf > 0.5) base += vec2(sin(secs * 2.3 + a_col.w * 6.283), cos(secs * 1.7 + a_col.z * 9.0)) * 0.6;
                vec2 lo = u_center.xz - u_box.x;
                p.xz = lo + mod(base - lo, B);
                float a = 1.0;
                if (u_coverOn > 0.5) {
                    vec2 t = floor(p.xz) - u_coverOrigin.xy;
                    if (t.x >= 0.0 && t.y >= 0.0 && t.x < u_coverOrigin.z && t.y < u_coverOrigin.z) {
                        if (p.y < texelFetch(u_cover, ivec2(t), 0).r) a = 0.0;
                    }
                }
                float edge = max(abs(p.x - u_center.x), abs(p.z - u_center.z)) / u_box.x;
                a *= 1.0 - smoothstep(0.75, 1.0, edge);
                a *= smoothstep(0.0, 1.2, top - p.y);
                vec3 axis, side;
                if (u_leaf > 0.5) {
                    // spin in the picture and tumble (the leaf turns edge-on now and then)
                    float ang = secs * (1.5 + 3.0 * a_col.w) + a_col.z * 6.283;
                    float flip = cos(secs * (2.0 + 2.5 * a_col.z));
                    flip = sign(flip) * max(abs(flip), 0.25);
                    side = (cos(ang) * u_right + sin(ang) * u_up) * flip;
                    axis = -sin(ang) * u_right + cos(ang) * u_up;
                } else if (u_snow > 0.5) {
                    axis = u_up; side = u_right;
                } else {
                    axis = normalize(vec3(u_wind.x, -u_fall, u_wind.y));
                    vec3 c = cross(axis, u_view);
                    side = dot(c, c) > 1e-6 ? normalize(c) : u_right;
                }
                vec3 w = p + side * (a_uv.x * u_size.x * 0.5) + axis * (a_uv.y * u_size.y * 0.5);
                v_corner = a_uv;
                v_alpha = a;
                v_rnd = a_col.w;
                gl_Position = a > 0.0 ? u_viewProj * vec4(w, 1.0) : vec4(2.0, 2.0, 2.0, 1.0);
            }
            """;

    private static final String FRAGMENT = """
            #version 330
            in vec2 v_corner;
            in float v_alpha;
            in float v_rnd;
            uniform vec4 u_color;
            uniform float u_snow;
            uniform float u_leaf;
            out vec4 o_color;
            void main() {
                if (u_leaf > 0.5) {
                    // a pointed leaf with a darker midrib, in one of four autumn colours
                    vec2 c = v_corner;
                    float d = length(vec2(c.x * (1.0 + 0.6 * abs(c.y)), c.y * 0.95));
                    float la = (1.0 - smoothstep(0.62, 0.8, d)) * v_alpha;
                    if (la < 0.3) discard;
                    vec3 col = v_rnd < 0.3 ? vec3(0.86, 0.40, 0.09) : v_rnd < 0.55 ? vec3(0.70, 0.17, 0.07)
                             : v_rnd < 0.8 ? vec3(0.90, 0.66, 0.16) : vec3(0.47, 0.29, 0.12);
                    col *= 1.0 - 0.35 * (1.0 - smoothstep(0.0, 0.08, abs(c.x)));
                    col *= 0.85 + 0.3 * fract(v_rnd * 17.0);
                    o_color = vec4(col * u_color.rgb, 1.0);
                    return;
                }
                float a;
                if (u_snow > 0.5) a = 1.0 - smoothstep(0.35, 1.0, length(v_corner));
                else a = (1.0 - abs(v_corner.x)) * smoothstep(-1.0, -0.2, v_corner.y) * (1.0 - smoothstep(0.5, 1.0, v_corner.y));
                a *= v_alpha * u_color.a;
                if (a < 0.004) discard;
                o_color = vec4(u_color.rgb, a);
            }
            """;

    private ShaderProgram program;
    private boolean failed;
    private int vao, vbo, coverTex, coverN;
    private long coverVersion = Long.MIN_VALUE;
    private final float[] m16 = new float[16];

    boolean failed() { return failed; }

    /** True while something was drawn last frame (tests). */
    int lastDrawn;

    /**
     * Draws this frame's rain or snow into the bound target (depth already holds the world).
     * {@code dir} is the camera's view direction, {@code eye} its position (render space).
     */
    void draw(FrameSnapshot s, Matrix4f viewProj, float[] eye, float[] dir, boolean ortho) {
        lastDrawn = 0;
        lastLeaves = 0;
        if (failed || !s.weatherFx || s.statics == null || s.particleBudget <= 0) return;
        float amount = Math.max(s.rain, s.snow);
        if (amount >= 0.03f) drawFalling(s, viewProj, eye, dir, ortho, amount);
        if (s.leaves > 0.01f && s.snow < 0.05f) drawLeaves(s, viewProj, eye, dir, ortho);
    }

    /** Leaves drawn last frame (tests). */
    int lastLeaves;

    private void drawLeaves(FrameSnapshot s, Matrix4f viewProj, float[] eye, float[] dir, boolean ortho) {
        if (!ready()) return;
        int n = Math.min(1200, Math.max(60, (int) (s.particleBudget * 0.16f * s.leaves)));
        uploadCover(s.statics);
        setCommon(s, viewProj, dir, 7f);
        program.f("u_snow", 0f);
        program.f("u_leaf", 1f);
        program.f("u_fall", 0.55f);
        // leaves drift even in a still breeze, and fly with a strong wind
        float wl = (float) Math.sqrt(s.windX * s.windX + s.windZ * s.windZ);
        float wx = wl > 0.05f ? s.windX / wl : 0.8f, wz = wl > 0.05f ? s.windZ / wl : 0.6f;
        float speed = 0.35f + wl * 0.9f;
        program.vec2("u_wind", wx * speed, wz * speed);
        program.vec2("u_size", ortho ? 0.16f : 0.11f, ortho ? 0.16f : 0.11f);
        float daylight = Math.max(0f, Math.min(1f, s.daylight));
        float b = 0.3f + 0.7f * daylight;
        program.vec4("u_color", b, b, b, 1f);
        glDepthMask(true);   // solid leaves: they hide what's behind them
        drawParticles(n, false);
        lastLeaves = n;
    }

    private void setCommon(FrameSnapshot s, Matrix4f viewProj, float[] dir, float height) {
        float dl = (float) Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
        float vx = dir[0] / dl, vy = dir[1] / dl, vz = dir[2] / dl;
        float rx = -vz, ry = 0f, rz = vx;
        float rl = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
        if (rl < 1e-4f) { rx = 1; ry = 0; rz = 0; rl = 1; }
        rx /= rl; ry /= rl; rz /= rl;
        float ux = ry * vz - rz * vy, uy = rz * vx - rx * vz, uz = rx * vy - ry * vx;
        float half = Math.max(8f, Math.min(22f, s.viewRadius - 2f));
        glUseProgram(program.id);
        program.mat4("u_viewProj", viewProj.get(m16));
        program.vec3("u_center", s.weatherX, s.weatherY, s.weatherZ);
        program.vec2("u_box", half, height);
        program.f("u_time", s.time);
        program.vec3("u_right", rx, ry, rz);
        program.vec3("u_up", ux, uy, uz);
        program.vec3("u_view", vx, vy, vz);
        program.i("u_cover", 0);
        program.vec3("u_coverOrigin", s.statics.coverX0, s.statics.coverZ0, coverN);
        program.f("u_coverOn", coverTex != 0 && coverN > 0 ? 1f : 0f);
    }

    private void drawParticles(int n, boolean blend) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, coverTex);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        if (blend) {
            glEnable(GL_BLEND);
            org.lwjgl.opengl.GL14.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
            glDepthMask(false);
        } else {
            glDisable(GL_BLEND);
        }
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDisable(GL_CULL_FACE);
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, n * 6);
        glBindVertexArray(0);
        glBindTexture(GL_TEXTURE_2D, 0);
        glDepthMask(true);
        glDisable(GL_BLEND);
        glEnable(GL_CULL_FACE);
    }

    private void drawFalling(FrameSnapshot s, Matrix4f viewProj, float[] eye, float[] dir, boolean ortho, float amount) {
        boolean snow = s.snow > s.rain;
        if (!ready()) return;
        int n = Math.min(MAX, Math.max(200, (int) (Math.max(0, s.particleBudget) * Math.min(1f, 0.2f + amount))));
        uploadCover(s.statics);

        // camera right = view x up(0,1,0), camera up = right x view
        setCommon(s, viewProj, dir, 12f);
        float daylight = Math.max(0f, Math.min(1f, s.daylight));
        program.f("u_leaf", 0f);
        if (snow) {
            program.f("u_snow", 1f);
            program.f("u_fall", 1.1f);
            program.vec2("u_wind", s.windX * 0.6f, s.windZ * 0.6f);
            program.vec2("u_size", ortho ? 0.075f : 0.055f, ortho ? 0.075f : 0.055f);
            float b = 0.45f + 0.55f * daylight;
            program.vec4("u_color", 0.93f * b, 0.95f * b, 0.98f * b, 0.85f);
        } else {
            program.f("u_snow", 0f);
            program.f("u_fall", 9.5f);
            program.vec2("u_wind", s.windX, s.windZ);
            program.vec2("u_size", ortho ? 0.03f : 0.016f, 0.6f);
            float b = 0.4f + 0.45f * daylight;
            program.vec4("u_color", 0.78f * b + 0.08f, 0.82f * b + 0.08f, 0.88f * b + 0.1f, 0.22f + 0.2f * amount);
        }
        drawParticles(n, true);
        lastDrawn = n;
    }

    private boolean ready() {
        if (program != null) return vao != 0;
        try {
            program = new ShaderProgram("cairn_weather", VERTEX, FRAGMENT);
        } catch (RuntimeException e) {
            failed = true;
            RenderStatus.log("rain and snow unavailable: " + e.getMessage());
            return false;
        }
        makeBuffer();
        return vao != 0;
    }

    private void makeBuffer() {
        float[] v = new float[MAX * 6 * 6];
        java.util.Random r = new java.util.Random(0xCA1A5L);
        float[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, -1}, {1, 1}, {-1, 1}};
        int k = 0;
        for (int i = 0; i < MAX; i++) {
            float sx = r.nextFloat(), sz = r.nextFloat(), ph = r.nextFloat(), rnd = r.nextFloat();
            for (float[] c : corners) {
                v[k++] = sx; v[k++] = sz; v[k++] = ph; v[k++] = rnd;
                v[k++] = c[0]; v[k++] = c[1];
            }
        }
        vao = glGenVertexArrays();
        glBindVertexArray(vao);
        vbo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, v, GL_STATIC_DRAW);
        glEnableVertexAttribArray(GlBackend.A_COL);
        glVertexAttribPointer(GlBackend.A_COL, 4, GL_FLOAT, false, 24, 0L);
        glEnableVertexAttribArray(GlBackend.A_UV);
        glVertexAttribPointer(GlBackend.A_UV, 2, GL_FLOAT, false, 24, 16L);
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }

    private void uploadCover(StaticBatch b) {
        if (b.version == coverVersion && coverTex != 0) return;
        coverVersion = b.version;
        int n = b.coverN;
        if (n <= 0 || b.cover.length < n * n) { coverN = 0; return; }
        if (coverTex == 0) {
            coverTex = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, coverTex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        } else {
            glBindTexture(GL_TEXTURE_2D, coverTex);
        }
        FloatBuffer fb = org.lwjgl.BufferUtils.createFloatBuffer(n * n);
        fb.put(b.cover, 0, n * n).flip();
        int align = glGetInteger(GL_UNPACK_ALIGNMENT), rowLen = glGetInteger(GL_UNPACK_ROW_LENGTH);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R32F, n, n, 0, GL_RED, GL_FLOAT, fb);
        glPixelStorei(GL_UNPACK_ALIGNMENT, align);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, rowLen);
        glBindTexture(GL_TEXTURE_2D, 0);
        coverN = n;
    }

    /** The 3D view went off: give the buffer and the cover texture back. */
    void release() {
        if (vbo != 0) glDeleteBuffers(vbo);
        if (vao != 0) glDeleteVertexArrays(vao);
        if (coverTex != 0) glDeleteTextures(coverTex);
        vbo = vao = coverTex = 0;
        coverN = 0;
        coverVersion = Long.MIN_VALUE;
        if (program != null) {
            glDeleteProgram(program.id);
            program = null;
        }
    }
}

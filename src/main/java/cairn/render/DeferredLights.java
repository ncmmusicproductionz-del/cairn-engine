/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;
import org.joml.Vector4f;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * Deferred lamps: every lit lamp is drawn on its own, over only the part of the screen it can
 * reach, from what the world wrote into the G-buffer (surface colour and direction) and the depth
 * buffer. So there is no limit of lamps in a shader, and each lamp can look for what stands between
 * it and a surface: lamp shadows, marched through the depth buffer.
 *
 * The result is a light picture the finishing pass adds to the frame. Render thread.
 */
final class DeferredLights {

    static final int MAX = 256;
    private static final String VERT = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String FRAG = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_albedo, u_normal, u_depth;
            uniform mat4 u_inv, u_vp;
            uniform vec4 u_lamp;     // position, reach
            uniform vec3 u_colour;
            uniform float u_shadow;
            void main() {
                vec4 alb = texture(u_albedo, v_uv);
                if (alb.a <= 0.0) discard;
                float dz = textureLod(u_depth, v_uv, 0.0).r;
                vec4 w = u_inv * vec4(v_uv * 2.0 - 1.0, dz * 2.0 - 1.0, 1.0);
                vec3 P = w.xyz / w.w;
                vec3 d = u_lamp.xyz - P;
                float dist = length(d);
                if (dist >= u_lamp.w) discard;
                vec3 L = d / max(dist, 1e-3);
                vec3 N = normalize(texture(u_normal, v_uv).xyz * 2.0 - 1.0);
                float f = 1.0 - dist / u_lamp.w;
                float lit = 1.0;
                if (u_shadow > 0.5 && dist > 0.3) {
                    // walk toward the lamp: anything nearer the camera than the ray, and close to it, blocks
                    vec3 from = P + N * 0.04;
                    float blocked = 0.0;
                    for (int i = 1; i <= 12; i++) {
                        vec3 q = from + L * max(dist - 0.25, 0.0) * float(i) / 13.0;
                        vec4 c = u_vp * vec4(q, 1.0);
                        vec3 s = c.xyz / c.w * 0.5 + 0.5;
                        if (s.x < 0.0 || s.y < 0.0 || s.x > 1.0 || s.y > 1.0) continue;
                        vec4 back = u_inv * vec4(s.xy * 2.0 - 1.0, textureLod(u_depth, s.xy, 0.0).r * 2.0 - 1.0, 1.0);
                        vec4 eyeRay = u_inv * vec4(s.xy * 2.0 - 1.0, -1.0, 1.0);
                        vec3 surf = back.xyz / back.w, cam = eyeRay.xyz / eyeRay.w;
                        float behind = length(q - cam) - length(surf - cam);
                        // soft: a thin blocker, or a ray only just behind one, shades partly
                        blocked = max(blocked, smoothstep(0.05, 0.16, behind) * (1.0 - smoothstep(0.9, 1.4, behind)));
                    }
                    lit = 1.0 - blocked;
                }
                vec3 albedo = alb.rgb * alb.rgb;
                vec3 sum = u_colour * (f * f) * (0.25 + 0.75 * max(dot(N, L), 0.0)) * lit * alb.a;
                o = vec4(albedo * sum, 1.0);
            }
            """;

    private ShaderProgram program;
    private boolean failed;
    private int vao, fbo, tex, w, h;
    private final Matrix4f inv = new Matrix4f();
    private final float[] m16 = new float[16];
    private final Vector4f p = new Vector4f();

    boolean failed() { return failed; }

    private boolean ensure(int width, int height) {
        if (failed) return false;
        try {
            if (program == null) {
                program = new ShaderProgram("cairn_lamps", VERT, FRAG);
                vao = glGenVertexArrays();
            }
            if (fbo == 0 || width != w || height != h) {
                release();
                w = width; h = height;
                tex = glGenTextures();
                glBindTexture(GL_TEXTURE_2D, tex);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_R11F_G11F_B10F, w, h, 0, GL_RGB, GL_FLOAT, (java.nio.ByteBuffer) null);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                fbo = glGenFramebuffers();
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
                if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("lamp buffer incomplete");
            }
            return true;
        } catch (RuntimeException e) {
            failed = true;
            RenderStatus.log("deferred lamps unavailable: " + e.getMessage());
            return false;
        }
    }

    /**
     * Draws the lamps; returns the light picture, or 0 if the pass can't run.
     *
     * @param lamps stride floats a lamp: x, y, z, reach, ?, r, g, b at {@code colourAt}
     */
    int run(int albedo, int normal, int depth, int width, int height, Matrix4f viewProj,
            float[] lamps, int count, int stride, int colourAt, float gain, boolean shadows) {
        if (!ensure(width, height)) return 0;
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, w, h);
        glDisable(GL_DEPTH_TEST);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glDisable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
        glDisable(GL_SCISSOR_TEST);
        glColorMask(true, true, true, true);
        glClearColor(0f, 0f, 0f, 1f);
        glClear(GL_COLOR_BUFFER_BIT);
        glEnable(GL_BLEND);
        glBlendFunc(GL_ONE, GL_ONE);
        glEnable(GL_SCISSOR_TEST);
        glBindVertexArray(vao);
        for (int u = 0; u < 3; u++) org.lwjgl.opengl.GL33.glBindSampler(u, 0);
        glUseProgram(program.id);
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, albedo);
        glActiveTexture(GL_TEXTURE0 + 1); glBindTexture(GL_TEXTURE_2D, normal);
        glActiveTexture(GL_TEXTURE0 + 2); glBindTexture(GL_TEXTURE_2D, depth);
        program.i("u_albedo", 0);
        program.i("u_normal", 1);
        program.i("u_depth", 2);
        viewProj.invert(inv);
        program.mat4("u_inv", inv.get(m16));
        program.mat4("u_vp", viewProj.get(m16));
        program.f("u_shadow", shadows ? 1f : 0f);
        int drawn = Math.min(count, MAX);
        for (int i = 0; i < drawn; i++) {
            int o = i * stride;
            float x = lamps[o], y = lamps[o + 1], z = lamps[o + 2], r = lamps[o + 3];
            if (!scissor(viewProj, x, y, z, r)) continue;
            program.vec4("u_lamp", x, y, z, r);
            program.vec3("u_colour", lamps[o + colourAt] * gain, lamps[o + colourAt + 1] * gain, lamps[o + colourAt + 2] * gain);
            glDrawArrays(GL_TRIANGLES, 0, 3);
        }
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        for (int u = 2; u >= 0; u--) { glActiveTexture(GL_TEXTURE0 + u); glBindTexture(GL_TEXTURE_2D, 0); }
        glBindVertexArray(0);
        glDepthMask(true);
        return tex;
    }

    /** Limits drawing to the lamp's reach on screen; false when it can't be seen. */
    private boolean scissor(Matrix4f vp, float x, float y, float z, float r) {
        float x0 = 2f, y0 = 2f, x1 = -2f, y1 = -2f;
        for (int c = 0; c < 8; c++) {
            p.set(x + ((c & 1) == 0 ? -r : r), y + ((c & 2) == 0 ? -r : r), z + ((c & 4) == 0 ? -r : r), 1f);
            vp.transform(p);
            if (p.w <= 1e-3f) { glScissor(0, 0, w, h); return true; }   // around the camera: the whole screen
            float nx = p.x / p.w, ny = p.y / p.w;
            x0 = Math.min(x0, nx); x1 = Math.max(x1, nx);
            y0 = Math.min(y0, ny); y1 = Math.max(y1, ny);
        }
        x0 = Math.max(x0, -1f); y0 = Math.max(y0, -1f); x1 = Math.min(x1, 1f); y1 = Math.min(y1, 1f);
        if (x0 >= x1 || y0 >= y1) return false;
        int px = (int) Math.floor((x0 * 0.5f + 0.5f) * w), py = (int) Math.floor((y0 * 0.5f + 0.5f) * h);
        glScissor(px, py, (int) Math.ceil((x1 * 0.5f + 0.5f) * w) - px, (int) Math.ceil((y1 * 0.5f + 0.5f) * h) - py);
        return true;
    }

    void release() {
        if (fbo != 0) glDeleteFramebuffers(fbo);
        if (tex != 0) glDeleteTextures(tex);
        fbo = tex = w = h = 0;
    }
}

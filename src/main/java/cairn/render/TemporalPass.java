/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.GL_TEXTURE1;
import static org.lwjgl.opengl.GL13.GL_TEXTURE2;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * Temporal smoothing (third and first person): the shimmer killer.
 *
 * Every frame the camera is nudged by a fraction of a pixel (a fixed 8-step pattern), so over a
 * few frames each pixel sees several points inside itself. This pass keeps a history picture,
 * moves it to where the camera is now (using the depth buffer), and blends a little of each new
 * frame into it. Thin grass blades, leaves, wire fences and distant ground detail that would land
 * on a pixel in one frame and miss it in the next settle into a steady, supersampled picture.
 *
 * Moving things (zombies, cars, a camera turn) can't leave trails: the history is clamped to the
 * colours around each pixel in the new frame before it is blended, and a pixel whose history
 * falls off screen starts fresh.
 *
 * Memory: two RGBA8 pictures at the view size (16 MB at 1920x1080). Render thread.
 */
final class TemporalPass {

    private ShaderProgram program;
    private boolean failed;
    private int vao;
    private final int[] fbo = new int[2], tex = new int[2];
    private int w, h, cur;
    private boolean valid;
    private final Matrix4f prevViewProj = new Matrix4f(), invCur = new Matrix4f(), reproj = new Matrix4f();
    private final float[] m16 = new float[16];
    private int frame;

    /** The 8-step sub-pixel pattern (Halton 2, 3), in pixels around the centre. */
    private static final float[][] JITTER = new float[8][2];

    static {
        for (int i = 0; i < 8; i++) {
            JITTER[i][0] = halton(i + 1, 2) - 0.5f;
            JITTER[i][1] = halton(i + 1, 3) - 0.5f;
        }
    }

    private static float halton(int i, int b) {
        float f = 1f, r = 0f;
        while (i > 0) { f /= b; r += f * (i % b); i /= b; }
        return r;
    }

    boolean failed() { return failed; }

    /** This frame's sub-pixel offset in pixels (x, y). */
    float[] jitter() { return JITTER[frame & 7]; }

    /** Moves to the next sub-pixel step without blending (DLSS keeps its own history). */
    void nextJitter() { frame++; }

    /** Start over (camera cut, view change, world reset). */
    void invalidate() { valid = false; }

    private static final String FULLSCREEN = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String RESOLVE = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_cur;
            uniform sampler2D u_hist;
            uniform sampler2D u_depth;
            uniform mat4 u_reproj;       // current clip (jittered) -> previous frame's clip (unjittered)
            uniform vec2 u_texel;        // the history's pixel (screen size)
            uniform vec2 u_curTexel;     // this frame's pixel (the render size, smaller when upscaling)
            uniform vec2 u_jitter;       // this frame's offset, in uv
            uniform float u_valid;
            uniform float u_blend;       // weight of the new frame

            vec3 toYCoCg(vec3 c) { return vec3(c.r * 0.25 + c.g * 0.5 + c.b * 0.25, c.r * 0.5 - c.b * 0.5, -c.r * 0.25 + c.g * 0.5 - c.b * 0.25); }
            vec3 fromYCoCg(vec3 c) { return vec3(c.x + c.y - c.z, c.x + c.z, c.x - c.y - c.z); }

            // Catmull-Rom history sample with 5 bilinear taps: stays sharp as it is resampled every frame
            vec3 history(vec2 uv) {
                vec2 size = 1.0 / u_texel;
                vec2 p = uv * size - 0.5;
                vec2 f = fract(p);
                vec2 c = (floor(p) + 0.5) * u_texel;
                vec2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
                vec2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
                vec2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
                vec2 w3 = f * f * (-0.5 + 0.5 * f);
                vec2 w12 = w1 + w2;
                vec2 o12 = w2 / max(w12, vec2(1e-5));
                vec2 t0 = c - u_texel, t3 = c + 2.0 * u_texel, t12 = c + o12 * u_texel;
                vec3 r = texture(u_hist, vec2(t12.x, t0.y)).rgb * (w12.x * w0.y)
                       + texture(u_hist, vec2(t0.x, t12.y)).rgb * (w0.x * w12.y)
                       + texture(u_hist, t12).rgb * (w12.x * w12.y)
                       + texture(u_hist, vec2(t3.x, t12.y)).rgb * (w3.x * w12.y)
                       + texture(u_hist, vec2(t12.x, t3.y)).rgb * (w12.x * w3.y);
                float ws = w12.x * w0.y + w0.x * w12.y + w12.x * w12.y + w3.x * w12.y + w12.x * w3.y;
                return max(r / ws, vec3(0.0));
            }

            void main() {
                // this frame, taken back to the pixel centre (undoes the sub-pixel nudge)
                vec2 uv = v_uv;
                vec3 c = texture(u_cur, uv + u_jitter).rgb;
                // the colours around this pixel now (3x3), for clamping the history
                vec3 m1 = vec3(0.0), m2 = vec3(0.0);
                vec3 lo = vec3(1e3), hi = vec3(-1e3);
                float closest = 1.0;
                vec2 closestUv = uv;
                for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) {
                    vec2 q = uv + vec2(x, y) * u_curTexel;
                    vec3 s = toYCoCg(texture(u_cur, q).rgb);
                    m1 += s; m2 += s * s;
                    lo = min(lo, s); hi = max(hi, s);
                    // the nearest surface in the 3x3 decides the motion (edges move with the front object)
                    float d = texture(u_depth, q).r;
                    if (d < closest) { closest = d; closestUv = q; }
                }
                if (u_valid < 0.5) { o = vec4(c, 1.0); return; }
                vec4 clip = u_reproj * vec4(closestUv * 2.0 - 1.0, closest * 2.0 - 1.0, 1.0);
                vec2 prev = clip.xy / clip.w * 0.5 + 0.5 + (uv - closestUv);
                if (clip.w <= 0.0 || prev.x < 0.0 || prev.y < 0.0 || prev.x > 1.0 || prev.y > 1.0) { o = vec4(c, 1.0); return; }
                vec3 mean = m1 / 9.0;
                vec3 sigma = sqrt(max(m2 / 9.0 - mean * mean, vec3(0.0)));
                vec3 bmin = max(lo, mean - sigma * 1.25), bmax = min(hi, mean + sigma * 1.25);
                vec3 h = toYCoCg(history(prev));
                // clip the history toward the box centre (keeps its hue, no colour trails)
                vec3 centre = 0.5 * (bmax + bmin), ext = 0.5 * (bmax - bmin) + 1e-4;
                vec3 v = h - centre;
                vec3 a = abs(v / ext);
                float ma = max(a.x, max(a.y, a.z));
                if (ma > 1.0) h = centre + v / ma;
                // motion in pixels: quick moves lean on the new frame (no smearing)
                float speed = length((prev - uv) / u_texel);
                float k = clamp(u_blend + speed * 0.02, u_blend, 0.5);
                vec3 r = fromYCoCg(mix(h, toYCoCg(c), k));
                o = vec4(r, 1.0);
            }
            """;

    private boolean ensure(int width, int height) {
        if (failed) return false;
        try {
            if (program == null) {
                program = new ShaderProgram("cairn_temporal", FULLSCREEN, RESOLVE);
                vao = glGenVertexArrays();
            }
            if (width != w || height != h || fbo[0] == 0) {
                release();
                w = width; h = height;
                for (int i = 0; i < 2; i++) {
                    tex[i] = glGenTextures();
                    glBindTexture(GL_TEXTURE_2D, tex[i]);
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                    fbo[i] = glGenFramebuffers();
                    glBindFramebuffer(GL_FRAMEBUFFER, fbo[i]);
                    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex[i], 0);
                    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                        throw new IllegalStateException("history buffer incomplete");
                }
                glBindTexture(GL_TEXTURE_2D, 0);
                valid = false;
            }
            return true;
        } catch (RuntimeException e) {
            failed = true;
            release();
            RenderStatus.log("temporal smoothing unavailable: " + e.getMessage());
            return false;
        }
    }

    /**
     * Blends this frame (resolved colour + depth, drawn with {@link #jitter()}) into the history.
     * Returns the texture holding the result, or 0 if the pass can't run.
     *
     * The history is {@code outWidth x outHeight}: with a smaller frame, the sub-pixel nudges build
     * up detail finer than the frame's own pixels (temporal upscaling).
     *
     * @param viewProjJittered the matrix the frame was drawn with
     * @param viewProj         the same without the sub-pixel nudge
     */
    int run(int colorTex, int depthTex, int width, int height, int outWidth, int outHeight, Matrix4f viewProjJittered, Matrix4f viewProj) {
        if (!ensure(outWidth, outHeight)) return 0;
        int next = 1 - cur;
        float[] j = jitter();
        viewProjJittered.invert(invCur);
        prevViewProj.mul(invCur, reproj);

        glDisable(GL_DEPTH_TEST);
        glDepthMask(false);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glDisable(org.lwjgl.opengl.GL13.GL_SAMPLE_ALPHA_TO_COVERAGE);
        glColorMask(true, true, true, true);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo[next]);
        glViewport(0, 0, w, h);
        glBindVertexArray(vao);
        for (int u = 0; u < 3; u++) org.lwjgl.opengl.GL33.glBindSampler(u, 0);
        glUseProgram(program.id);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, colorTex);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, tex[cur]);
        glActiveTexture(GL_TEXTURE2);
        glBindTexture(GL_TEXTURE_2D, depthTex);
        program.i("u_cur", 0);
        program.i("u_hist", 1);
        program.i("u_depth", 2);
        program.mat4("u_reproj", reproj.get(m16));
        program.vec2("u_texel", 1f / w, 1f / h);
        program.vec2("u_curTexel", 1f / width, 1f / height);
        program.vec2("u_jitter", j[0] / width, j[1] / height);
        program.f("u_valid", valid ? 1f : 0f);
        program.f("u_blend", 0.1f);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        for (int u = 2; u >= 0; u--) {
            glActiveTexture(GL_TEXTURE0 + u);
            glBindTexture(GL_TEXTURE_2D, 0);
        }
        glActiveTexture(GL_TEXTURE0);
        glBindVertexArray(0);
        glDepthMask(true);

        cur = next;
        valid = true;
        prevViewProj.set(viewProj);
        frame++;
        return tex[cur];
    }

    /** The texture holding the latest result. */
    int result() { return tex[cur]; }

    /** Copies the latest result into {@code destFbo} at the given rectangle. */
    void present(int destFbo, int dx, int dy, int dw, int dh) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo[cur]);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destFbo);
        glBlitFramebuffer(0, 0, w, h, dx, dy, dx + dw, dy + dh, GL_COLOR_BUFFER_BIT, dw == w && dh == h ? GL_NEAREST : GL_LINEAR);
    }

    /** Frees the history pictures (made again when next needed). */
    void release() {
        for (int i = 0; i < 2; i++) {
            if (fbo[i] != 0) glDeleteFramebuffers(fbo[i]);
            if (tex[i] != 0) glDeleteTextures(tex[i]);
            fbo[i] = tex[i] = 0;
        }
        w = h = 0;
        valid = false;
    }
}

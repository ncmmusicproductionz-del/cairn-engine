/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.glBindVertexArray;
import static org.lwjgl.opengl.GL30.glGenVertexArrays;

/**
 * A small, minimal compass in a top corner of the view. It turns with the camera: the iso view's
 * [ / ] turns (90 or 45 degrees, eased), the overview, and third / first person mouse look.
 * N and its tick are red; the small mark at the top of the ring is the way the screen faces.
 *
 * Drawn in one pass: a square viewport and a fragment shader that builds the dial from distance
 * fields, so it is smooth at any size with no textures or fonts. Render thread.
 */
final class Compass {

    private ShaderProgram program;
    private int vao;
    private boolean failed;

    private static final String VERTEX = """
            #version 330
            out vec2 v_p;
            void main() {
                vec2 q = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_p = q * 2.0 - 1.0;
                gl_Position = vec4(q * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT = """
            #version 330
            in vec2 v_p;
            out vec4 o;
            uniform vec2 u_north;     // where north points on screen (unit, y up)
            uniform float u_px;       // one pixel in dial units
            uniform float u_alpha;

            float seg(vec2 p, vec2 a, vec2 b) {
                vec2 pa = p - a, ba = b - a;
                float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);
                return length(pa - ba * h);
            }
            // stroke letters in a box about 0.7 wide and 1 tall, centred on 0
            float letterN(vec2 p) {
                return min(seg(p, vec2(-0.32, -0.5), vec2(-0.32, 0.5)),
                       min(seg(p, vec2(-0.32, 0.5), vec2(0.32, -0.5)), seg(p, vec2(0.32, -0.5), vec2(0.32, 0.5))));
            }
            float letterE(vec2 p) {
                float d = seg(p, vec2(-0.28, -0.5), vec2(-0.28, 0.5));
                d = min(d, seg(p, vec2(-0.28, 0.5), vec2(0.3, 0.5)));
                d = min(d, seg(p, vec2(-0.28, 0.0), vec2(0.18, 0.0)));
                return min(d, seg(p, vec2(-0.28, -0.5), vec2(0.3, -0.5)));
            }
            float letterW(vec2 p) {
                float d = seg(p, vec2(-0.42, 0.5), vec2(-0.21, -0.5));
                d = min(d, seg(p, vec2(-0.21, -0.5), vec2(0.0, 0.18)));
                d = min(d, seg(p, vec2(0.0, 0.18), vec2(0.21, -0.5)));
                return min(d, seg(p, vec2(0.21, -0.5), vec2(0.42, 0.5)));
            }
            float letterS(vec2 p) {
                const vec2 P[10] = vec2[](vec2(0.3, 0.38), vec2(0.12, 0.5), vec2(-0.14, 0.5), vec2(-0.3, 0.36),
                        vec2(-0.26, 0.1), vec2(0.26, -0.1), vec2(0.3, -0.36), vec2(0.14, -0.5),
                        vec2(-0.12, -0.5), vec2(-0.3, -0.38));
                float d = 1e9;
                for (int i = 0; i < 9; i++) d = min(d, seg(p, P[i], P[i + 1]));
                return d;
            }
            vec2 bearing(float deg) {
                float a = radians(deg);
                vec2 east = vec2(u_north.y, -u_north.x);   // 90 degrees clockwise on screen
                return u_north * cos(a) + east * sin(a);
            }
            // paint `c` over `acc` with coverage `k`
            void over(inout vec4 acc, vec3 c, float k) { acc.rgb = mix(acc.rgb, c, k); acc.a = max(acc.a, k); }
            float fill(float d) { return clamp(0.5 - d / u_px, 0.0, 1.0); }

            void main() {
                vec2 p = v_p;
                float r = length(p);
                vec4 acc = vec4(0.0);
                // backing disc
                float disc = fill(r - 0.94);
                acc = vec4(vec3(0.04, 0.05, 0.06), disc * 0.42);
                // ring
                over(acc, vec3(0.92), fill(abs(r - 0.8) - 0.018) * 0.75);
                // ticks: 8 directions, cardinals longer
                for (int i = 0; i < 8; i++) {
                    vec2 d = bearing(float(i) * 45.0);
                    bool card = (i % 2) == 0;
                    float inner = card ? 0.64 : 0.7;
                    float w = card ? 0.03 : 0.02;
                    vec3 col = i == 0 ? vec3(0.95, 0.24, 0.2) : vec3(0.92);
                    over(acc, col, fill(seg(p, d * inner, d * 0.8) - w) * 0.9);
                }
                // letters, upright, just inside the ticks
                float ls = 0.2, sw = 0.11;
                vec2 cN = bearing(0.0) * 0.47, cE = bearing(90.0) * 0.47, cS = bearing(180.0) * 0.47, cW = bearing(270.0) * 0.47;
                float dN = letterN((p - cN) / ls) * ls, dE = letterE((p - cE) / ls) * ls;
                float dS = letterS((p - cS) / ls) * ls, dW = letterW((p - cW) / ls) * ls;
                over(acc, vec3(0.95, 0.27, 0.22), fill(dN - sw * ls));
                over(acc, vec3(0.94), fill(dE - sw * ls));
                over(acc, vec3(0.94), fill(dS - sw * ls));
                over(acc, vec3(0.94), fill(dW - sw * ls));
                // centre dot and the "facing" mark at the top of the ring
                over(acc, vec3(0.94), fill(r - 0.05));
                over(acc, vec3(0.94), fill(seg(p, vec2(-0.07, 0.99), vec2(0.0, 0.88)) - 0.022));
                over(acc, vec3(0.94), fill(seg(p, vec2(0.07, 0.99), vec2(0.0, 0.88)) - 0.022));
                o = vec4(acc.rgb, acc.a * u_alpha);
            }
            """;

    /**
     * Draws the compass into the currently bound framebuffer.
     *
     * @param fx,fz camera forward direction on the ground (render space: x east, z south)
     * @param corner 0 = top right, 1 = top left
     * @param scale  1 = default size
     */
    void draw(int vx, int vy, int vw, int vh, float fx, float fz, int corner, float scale) {
        if (failed) return;
        if (program == null) {
            try {
                program = new ShaderProgram("cairn_compass", VERTEX, FRAGMENT);
                vao = glGenVertexArrays();
            } catch (RuntimeException e) {
                failed = true;
                RenderStatus.log("compass unavailable: " + e.getMessage());
                return;
            }
        }
        float fl = (float) Math.sqrt(fx * fx + fz * fz);
        if (fl < 1e-5f) return;
        fx /= fl;
        fz /= fl;
        // north (render -z) on screen: x along the camera's right (-fz, fx), y along forward
        float nx = -fx, ny = -fz;

        int size = Math.max(48, Math.round(vh / 1080f * 104f * scale));
        int marginX = Math.round(vh / 1080f * 22f), marginTop = Math.round(vh / 1080f * 64f);
        int x = corner == 1 ? vx + marginX : vx + vw - marginX - size;
        int y = vy + vh - marginTop - size;

        glViewport(x, y, size, size);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_STENCIL_TEST);
        glColorMask(true, true, true, true);
        glEnable(GL_BLEND);
        org.lwjgl.opengl.GL14.glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ZERO, GL_ONE);
        glUseProgram(program.id);
        program.vec2("u_north", nx, ny);
        program.f("u_px", 2f / size);
        program.f("u_alpha", 1f);
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glBindVertexArray(0);
        glDisable(GL_BLEND);
        glViewport(vx, vy, vw, vh);
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glGetUniformLocation;
import static org.lwjgl.opengl.GL20.glUniform1i;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * The Experimental tab's screen effects: one full-screen pass over the finished 3D picture.
 * The picture is copied out of the screen, then drawn back through a shader that applies the
 * switched-on effects in order (bits of {@code mask}, see {@link #NAMES}). Off (mask 0) costs
 * nothing. Render thread.
 */
public final class ExtraFx {

    /** Setting ids, in bit order. Shared with the host and the menu. */
    public static final String[] NAMES = {
            "xFxVignette", "xFxGrain", "xFxChroma", "xFxScanlines", "xFxSepia",
            "xFxNoir", "xFxNightVision", "xFxThermal", "xFxPosterize", "xFxInk",
            "xFxSharpen", "xFxPixelate", "xFxGlow", "xFxTiltShift", "xFxVibrance",
            "xFxLetterbox", "xFxHeatHaze", "xFxFisheye", "xFxLowHealth", "xFxDanger" };

    private ShaderProgram program;
    private int vao, tex, texW, texH, locMask;
    private boolean failed;

    private static final String VERTEX = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 q = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_uv = q;
                gl_Position = vec4(q * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_img;
            uniform int u_mask;
            uniform vec2 u_px;        // one pixel in uv
            uniform float u_time, u_health, u_danger;
            bool on(int b) { return (u_mask & (1 << b)) != 0; }
            float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }
            float hash(vec2 p) { return fract(sin(dot(p, vec2(12.9898, 78.233))) * 43758.5453); }
            vec3 img(vec2 uv) { return texture(u_img, clamp(uv, vec2(0.0), vec2(1.0))).rgb; }
            vec3 blur(vec2 uv, float r) {
                vec3 s = vec3(0.0);
                for (int y = -2; y <= 2; y++) for (int x = -2; x <= 2; x++) s += img(uv + vec2(x, y) * u_px * r);
                return s / 25.0;
            }
            void main() {
                vec2 uv = v_uv;
                // ---- where to read from (distortions)
                if (on(17)) { vec2 d = uv - 0.5; uv = 0.5 + d * (1.0 + 0.28 * dot(d, d)); }            // fisheye
                if (on(16)) uv.x += sin(uv.y * 60.0 + u_time * 3.0) * 0.0015;                         // heat haze
                if (on(11)) { vec2 cell = u_px * 6.0; uv = (floor(uv / cell) + 0.5) * cell; }       // pixelate
                vec3 c = img(uv);
                if (on(2)) { vec2 d = (uv - 0.5) * u_px * 6.0; c.r = img(uv + d).r; c.b = img(uv - d).b; } // chromatic
                if (on(10)) c += (c - blur(uv, 0.6)) * 1.2;                                           // sharpen
                if (on(12)) c += max(blur(uv, 3.0) - 0.55, 0.0) * 1.4;                               // glow
                if (on(13)) { float t = abs(uv.y - 0.5) * 2.0; c = mix(c, blur(uv, 2.5), smoothstep(0.35, 0.9, t)); } // tilt-shift
                if (on(9)) {                                                                          // ink edges
                    float gx = luma(img(uv + vec2(u_px.x, 0.0))) - luma(img(uv - vec2(u_px.x, 0.0)));
                    float gy = luma(img(uv + vec2(0.0, u_px.y))) - luma(img(uv - vec2(0.0, u_px.y)));
                    c *= 1.0 - smoothstep(0.08, 0.25, length(vec2(gx, gy)));
                }
                // ---- colour
                if (on(14)) { float l = luma(c); c = mix(vec3(l), c, 1.35); }                        // vibrance
                if (on(8)) c = floor(c * 5.0 + 0.5) / 5.0;                                           // posterize
                if (on(5)) c = vec3(luma(c)) * vec3(1.05, 1.0, 0.95);                                // noir
                if (on(4)) { float l = luma(c); c = vec3(l * 1.07, l * 0.88, l * 0.66) + 0.04; }      // sepia
                if (on(6)) { float l = luma(c) * 2.2; c = vec3(0.12, 1.0, 0.25) * l; }               // night vision
                if (on(7)) { float l = luma(c); c = l < 0.5 ? mix(vec3(0.05, 0.0, 0.35), vec3(0.9, 0.1, 0.1), l * 2.0)
                                                            : mix(vec3(0.9, 0.1, 0.1), vec3(1.0, 1.0, 0.3), l * 2.0 - 1.0); } // thermal
                // ---- overlays
                if (on(3)) c *= 0.85 + 0.15 * sin(gl_FragCoord.y * 3.14159);                        // scanlines
                if (on(1)) c += (hash(gl_FragCoord.xy + fract(u_time) * 100.0) - 0.5) * 0.07;       // grain
                vec2 e = v_uv - 0.5;
                float edge = smoothstep(0.25, 0.75, length(e));
                if (on(0)) c *= 1.0 - edge * 0.55;                                                   // vignette
                if (on(18) && u_health < 0.5) {                                                       // low health pulse
                    float p = (0.5 - u_health) * 2.0 * (0.6 + 0.4 * sin(u_time * 6.0));
                    c = mix(c, vec3(0.6, 0.0, 0.0), edge * p * 0.8);
                }
                if (on(19) && u_danger > 0.0) c = mix(c, vec3(0.45, 0.0, 0.05), edge * u_danger * 0.6); // danger
                if (on(15) && abs(v_uv.y - 0.5) > 0.39) c = vec3(0.0);                               // letterbox
                o = vec4(clamp(c, 0.0, 1.0), 1.0);
            }
            """;

    /**
     * Runs the effects over the picture already in framebuffer {@code dest} at the viewport.
     * Leaves {@code dest} bound for drawing.
     */
    void run(int mask, int dest, int vx, int vy, int vw, int vh, float time, float health, float danger) {
        if (failed || mask == 0 || vw <= 0 || vh <= 0) return;
        if (program == null) {
            try {
                program = new ShaderProgram("cairn_extrafx", VERTEX, FRAGMENT);
                vao = glGenVertexArrays();
                tex = glGenTextures();
                locMask = glGetUniformLocation(program.id, "u_mask");
            } catch (RuntimeException e) {
                failed = true;
                RenderStatus.log("experimental effects unavailable: " + e.getMessage());
                return;
            }
        }
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, tex);
        if (texW != vw || texH != vh) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, vw, vh, 0, GL_RGBA, GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            texW = vw; texH = vh;
        }
        glBindFramebuffer(GL_READ_FRAMEBUFFER, dest);
        glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, vx, vy, vw, vh);
        glBindFramebuffer(GL_FRAMEBUFFER, dest);
        glViewport(vx, vy, vw, vh);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_STENCIL_TEST);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glUseProgram(program.id);
        glUniform1i(locMask, mask);
        program.vec2("u_px", 1f / vw, 1f / vh);
        program.f("u_time", time);
        program.f("u_health", health);
        program.f("u_danger", danger);
        glUniform1i(glGetUniformLocation(program.id, "u_img"), 0);
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glBindVertexArray(0);
        glBindTexture(GL_TEXTURE_2D, 0);
    }
}

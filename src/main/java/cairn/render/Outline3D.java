/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Outlines that follow what you see. The depth buffer says which pixels of the finished frame lie
 * inside a highlighted object's volume; the outline is drawn along the edge of those pixels, so it
 * hugs the door, table or item itself, and stops at whatever stands in front. Render thread.
 */
final class Outline3D {

    private static final int MAX = 16;

    private ShaderProgram program;
    private int vao, locMin, locMax, locCol;
    private boolean failed;
    private final Matrix4f inv = new Matrix4f();
    private final float[] m16 = new float[16];
    private final float[] mins = new float[MAX * 3], maxs = new float[MAX * 3], cols = new float[MAX * 3];

    private static final String VERTEX = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
                v_uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAGMENT = """
            #version 330
            in vec2 v_uv;
            out vec4 o;
            uniform sampler2D u_depth;
            uniform mat4 u_inv;
            uniform vec2 u_px;
            uniform int u_count;
            uniform vec3 u_min[%d];
            uniform vec3 u_max[%d];
            uniform vec3 u_col[%d];
            int boxAt(vec2 uv) {
                float d = textureLod(u_depth, uv, 0.0).r;
                if (d >= 0.99999) return -1;
                vec4 w = u_inv * vec4(uv * 2.0 - 1.0, d * 2.0 - 1.0, 1.0);
                vec3 p = w.xyz / w.w;
                for (int i = 0; i < u_count; i++)
                    if (all(greaterThanEqual(p, u_min[i])) && all(lessThanEqual(p, u_max[i]))) return i;
                return -1;
            }
            void main() {
                int here = boxAt(v_uv);
                const vec2 OFF[8] = vec2[](vec2(2,0), vec2(-2,0), vec2(0,2), vec2(0,-2), vec2(1.5,1.5), vec2(-1.5,1.5), vec2(1.5,-1.5), vec2(-1.5,-1.5));
                for (int i = 0; i < 8; i++) {
                    int other = boxAt(v_uv + OFF[i] * u_px);
                    // drawn just outside the object, in the colour of the object it belongs to
                    if (other >= 0 && other != here) { o = vec4(u_col[other], 1.0); return; }
                }
                discard;
            }
            """.formatted(MAX, MAX, MAX);

    /** Over the finished picture in {@code destFbo}. */
    void draw(int depthTex, Matrix4f viewProj, float[] boxes, int count, int destFbo, int vx, int vy, int vw, int vh) {
        if (failed || count <= 0 || depthTex == 0) return;
        if (program == null) {
            try {
                program = new ShaderProgram("cairn_outline3d", VERTEX, FRAGMENT);
                vao = glGenVertexArrays();
                locMin = glGetUniformLocation(program.id, "u_min");
                locMax = glGetUniformLocation(program.id, "u_max");
                locCol = glGetUniformLocation(program.id, "u_col");
            } catch (RuntimeException e) {
                failed = true;
                RenderStatus.log("3D outlines unavailable: " + e.getMessage());
                return;
            }
        }
        int n = Math.min(count, MAX);
        for (int i = 0; i < n; i++) {
            int k = i * 9;
            mins[i * 3] = boxes[k]; mins[i * 3 + 1] = boxes[k + 1]; mins[i * 3 + 2] = boxes[k + 2];
            maxs[i * 3] = boxes[k + 3]; maxs[i * 3 + 1] = boxes[k + 4]; maxs[i * 3 + 2] = boxes[k + 5];
            cols[i * 3] = boxes[k + 6]; cols[i * 3 + 1] = boxes[k + 7]; cols[i * 3 + 2] = boxes[k + 8];
        }
        glBindFramebuffer(GL_FRAMEBUFFER, destFbo);
        glViewport(vx, vy, vw, vh);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        glDepthMask(false);
        glBindVertexArray(vao);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glUseProgram(program.id);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, depthTex);
        program.i("u_depth", 0);
        viewProj.invert(inv);
        program.mat4("u_inv", inv.get(m16));
        program.vec2("u_px", 1f / vw, 1f / vh);
        program.i("u_count", n);
        glUniform3fv(locMin, java.util.Arrays.copyOf(mins, n * 3));
        glUniform3fv(locMax, java.util.Arrays.copyOf(maxs, n * 3));
        glUniform3fv(locCol, java.util.Arrays.copyOf(cols, n * 3));
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glBindTexture(GL_TEXTURE_2D, 0);
        glBindVertexArray(0);
        glDepthMask(true);
        glEnable(GL_CULL_FACE);
    }
}

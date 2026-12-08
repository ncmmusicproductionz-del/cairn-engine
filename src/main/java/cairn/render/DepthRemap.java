/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * Re-encodes the scene's depth for ARF. Cairn renders with a near plane that gives the depth
 * buffer enough precision (no flickering floors and decals), while ARF reconstructs positions with
 * its own fixed near plane (0.02). This pass converts each depth value: linear distance is kept,
 * only the encoding changes. Sky (depth 1.0) stays 1.0.
 */
final class DepthRemap {

    private static final String VERT = """
            #version 330
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2) * 2.0 - 1.0;
                gl_Position = vec4(p, 0.0, 1.0);
            }
            """;

    private static final String FRAG = """
            #version 330
            uniform sampler2D u_depth;
            uniform float u_nearIn, u_nearOut, u_far;
            void main() {
                float d = texelFetch(u_depth, ivec2(gl_FragCoord.xy), 0).r;
                if (d >= 1.0) { gl_FragDepth = 1.0; return; }
                float z = d * 2.0 - 1.0;
                float lin = 2.0 * u_nearIn * u_far / (u_far + u_nearIn - z * (u_far - u_nearIn));
                float zo = (u_far + u_nearOut - 2.0 * u_nearOut * u_far / lin) / (u_far - u_nearOut);
                gl_FragDepth = clamp(zo * 0.5 + 0.5, 0.0, 1.0);
            }
            """;

    private ShaderProgram program;
    private int vao;

    /** Render thread: reads {@code depthTex}, writes the depth of the currently bound framebuffer. */
    void run(int depthTex, float nearIn, float nearOut, float far) {
        if (program == null) {
            program = new ShaderProgram("cairn_depth_remap", VERT, FRAG);
            vao = glGenVertexArrays();
        }
        boolean cull = glIsEnabled(GL_CULL_FACE);
        glDisable(GL_CULL_FACE);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_ALWAYS);
        glDepthMask(true);
        glColorMask(false, false, false, false);
        glUseProgram(program.id);
        program.i("u_depth", 0);
        program.f("u_nearIn", nearIn);
        program.f("u_nearOut", nearOut);
        program.f("u_far", far);
        glActiveTexture(GL_TEXTURE0);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glBindTexture(GL_TEXTURE_2D, depthTex);
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glBindTexture(GL_TEXTURE_2D, 0);
        glColorMask(true, true, true, true);
        glDepthFunc(GL_LEQUAL);
        if (cull) glEnable(GL_CULL_FACE);
    }
}

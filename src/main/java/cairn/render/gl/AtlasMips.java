/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import cairn.render.RenderStatus;

import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * Mipmapped copies of the game's sprite atlases. The game's own atlas pages have no mipmaps
 * (its 2D view never shrinks them much), so seen at a distance or a low angle in 3D their texels
 * sparkle and crawl as the camera moves. Cairn draws from a copy with mipmaps instead.
 *
 * The copy is premultiplied by alpha before the mip levels are built, so transparent texels never
 * bleed dark fringes into the smaller levels; the scene shader divides it back out and takes the
 * cut-out shape from the full-size level. Copies are made a couple per frame, within a memory
 * budget; anything over budget keeps using the original atlas.
 */
public final class AtlasMips {

    private static final long BUDGET_BYTES = 384L << 20;
    private static final int PER_FRAME = 2;

    private static final String VERT = """
            #version 330
            out vec2 v_uv;
            void main() {
                vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                v_uv = p;
                gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
            }
            """;

    private static final String FRAG = """
            #version 330
            in vec2 v_uv;
            uniform sampler2D u_src;
            out vec4 o_color;
            void main() {
                vec4 c = texelFetch(u_src, ivec2(gl_FragCoord.xy), 0);
                o_color = vec4(c.rgb * c.a, c.a);
            }
            """;

    private final Map<Integer, Integer> copies = new HashMap<>();
    private final Map<Integer, Long> sizes = new HashMap<>();
    private long used;
    private int madeThisFrame;
    private ShaderProgram program;
    private int vao, fbo;
    private int sampler, samplerGeneration;
    private boolean failed;

    /** Render thread, once per frame. */
    public void beginFrame() { madeThisFrame = 0; }

    /** Sampler for the copies: trilinear, clamped, anisotropic where available. */
    public int sampler() {
        if (sampler == 0) {
            sampler = org.lwjgl.opengl.GL33.glGenSamplers();
            org.lwjgl.opengl.GL33.glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            org.lwjgl.opengl.GL33.glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            org.lwjgl.opengl.GL33.glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            org.lwjgl.opengl.GL33.glSamplerParameteri(sampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        }
        if (samplerGeneration != Anisotropy.generation() + 1) {
            samplerGeneration = Anisotropy.generation() + 1;
            try { Anisotropy.applySampler(sampler); } catch (Throwable ignored) { }
        }
        return sampler;
    }

    /**
     * The mipmapped copy of atlas {@code src}, or 0 when there is none (yet / over budget):
     * then draw with the original. Leaves texture unit 0 unbound and the draw framebuffer as it was.
     */
    public int copyOf(int src) {
        Integer c = copies.get(src);
        if (c != null) return c;
        if (failed || madeThisFrame >= PER_FRAME) return 0;
        madeThisFrame++;
        try {
            int made = make(src);
            copies.put(src, made);
            return made;
        } catch (Throwable t) {
            failed = true;
            RenderStatus.log("smooth distant textures unavailable, using the game's atlases directly: " + t);
            return 0;
        }
    }

    private int make(int src) {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, src);
        int w = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH);
        int h = glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_HEIGHT);
        long bytes = (long) w * h * 4 * 4 / 3;
        if (w <= 0 || h <= 0 || w > 8192 || h > 8192 || used + bytes > BUDGET_BYTES) {
            glBindTexture(GL_TEXTURE_2D, 0);
            return 0;
        }
        if (program == null) {
            program = new ShaderProgram("cairn_atlas_premultiply", VERT, FRAG);
            vao = glGenVertexArrays();
            fbo = glGenFramebuffers();
        }
        int dst = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, dst);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (java.nio.ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

        int prevDraw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        int[] vp = new int[4];
        glGetIntegerv(GL_VIEWPORT, vp);
        boolean depth = glIsEnabled(GL_DEPTH_TEST), blend = glIsEnabled(GL_BLEND), cull = glIsEnabled(GL_CULL_FACE);
        int prevProgram = glGetInteger(org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM);
        int prevVao = glGetInteger(GL_VERTEX_ARRAY_BINDING);

        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, dst, 0);
        glViewport(0, 0, w, h);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);
        glUseProgram(program.id);
        program.i("u_src", 0);
        glBindTexture(GL_TEXTURE_2D, src);
        org.lwjgl.opengl.GL33.glBindSampler(0, 0);
        glBindVertexArray(vao);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);

        glBindTexture(GL_TEXTURE_2D, dst);
        glGenerateMipmap(GL_TEXTURE_2D);
        glBindTexture(GL_TEXTURE_2D, 0);

        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, prevDraw);
        glViewport(vp[0], vp[1], vp[2], vp[3]);
        if (depth) glEnable(GL_DEPTH_TEST);
        if (blend) glEnable(GL_BLEND);
        if (cull) glEnable(GL_CULL_FACE);
        glUseProgram(prevProgram);
        glBindVertexArray(prevVao);
        used += bytes;
        sizes.put(dst, bytes);
        return dst;
    }

    /** Render thread: drop every copy (world change: the game may reuse texture names). */
    public void clear() {
        for (int id : copies.values()) if (id != 0) glDeleteTextures(id);
        copies.clear();
        sizes.clear();
        used = 0;
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.render.gl.ShaderProgram;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE;
import static org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24;
import static org.lwjgl.opengl.GL14.GL_TEXTURE_COMPARE_FUNC;
import static org.lwjgl.opengl.GL14.GL_TEXTURE_COMPARE_MODE;
import static org.lwjgl.opengl.GL30.*;

/**
 * The sun's shadow map: an orthographic depth picture of the static world as the sun sees it,
 * over a square around the player.
 *
 * It is cached. The world is only drawn again when the world batch changes, the sun has moved a
 * little, the area has moved, or the quality changed, so most frames cost nothing. The area is
 * snapped to whole shadow-map texels, so shadow edges stay still while the player walks.
 *
 * Render thread.
 */
final class ShadowPass {

    private ShaderProgram program;
    private boolean failed;
    private int fbo, depth, size;

    private final Matrix4f lightView = new Matrix4f(), lightProj = new Matrix4f();
    /** render space -> light clip space. */
    final Matrix4f lightViewProj = new Matrix4f();
    /** render space -> shadow map texture coordinates and depth (0..1). */
    final Matrix4f shadowMat = new Matrix4f();
    private final Vector3f tmp = new Vector3f();

    private long drawnVersion = Long.MIN_VALUE;
    private float sunX, sunY, sunZ, areaX = Float.NaN, areaY = Float.NaN, areaZ = Float.NaN, drawnRange;
    private int drawnSize;
    /** World size of one shadow-map texel, and the shadowed area's centre and radius (render x, z). */
    float texelWorld;
    float centerX, centerZ, radius;

    boolean failed() { return failed; }

    int texture() { return depth; }

    ShaderProgram program() {
        if (program == null && !failed) {
            try {
                program = new ShaderProgram("cairn_shadow", Shaders.SHADOW_VERTEX, Shaders.SHADOW_FRAGMENT);
            } catch (RuntimeException e) {
                failed = true;
                RenderStatus.log("sun shadows unavailable: " + e.getMessage());
            }
        }
        return program;
    }

    /**
     * Prepares the light camera for this frame. Returns true when the map must be drawn again
     * (then the caller binds {@link #beginDraw()}, draws casters with {@link #program()}, and calls
     * {@link #endDraw()}).
     */
    boolean prepare(int wantSize, float range, float cx, float cz, float[] sun, long worldVersion) {
        if (failed) return false;
        if (wantSize != size) allocate(wantSize);
        if (fbo == 0) return false;

        // The sun only counts as moved after about a quarter of a degree; until then the map and
        // its matrices stay exactly as drawn.
        boolean sunMoved = drawnVersion == Long.MIN_VALUE || sun[0] * sunX + sun[1] * sunY + sun[2] * sunZ < 0.99999f;
        float sx = sunMoved ? sun[0] : sunX, sy = sunMoved ? sun[1] : sunY, sz = sunMoved ? sun[2] : sunZ;

        // Light orientation: looking down the sun's rays. The view is a pure rotation, so snapping
        // the area centre in light space keeps texels fixed to the world.
        float upX = 0f, upY = 1f, upZ = 0f;
        if (Math.abs(sy) > 0.97f) { upY = 0f; upZ = -1f; }
        lightView.setLookAt(0f, 0f, 0f, -sx, -sy, -sz, upX, upY, upZ);

        float half = range + 3f;                 // tall things at the edge still cast inward
        float texel = 2f * half / size;
        lightView.transformPosition(tmp.set(cx, 0f, cz));
        float lx = (float) Math.floor(tmp.x / texel) * texel;
        float ly = (float) Math.floor(tmp.y / texel) * texel;
        // depth range: whole metres, so a small move doesn't change the depth encoding
        float lz = (float) Math.floor(tmp.z);
        float depthHalf = range + 60f;
        lightProj.setOrtho(lx - half, lx + half, ly - half, ly + half, -(lz + depthHalf), -(lz - depthHalf));
        lightProj.mul(lightView, lightViewProj);
        shadowMat.identity().translate(0.5f, 0.5f, 0.5f).scale(0.5f).mul(lightViewProj);
        texelWorld = texel;
        centerX = cx;
        centerZ = cz;
        radius = range;

        boolean redraw = sunMoved || worldVersion != drawnVersion || lx != areaX || ly != areaY || lz != areaZ
                || size != drawnSize || range != drawnRange;
        if (!redraw) return false;
        drawnVersion = worldVersion;
        sunX = sx; sunY = sy; sunZ = sz;
        areaX = lx; areaY = ly; areaZ = lz;
        drawnSize = size;
        drawnRange = range;
        return true;
    }

    /** Forget the cached map (world reset, context loss). */
    void invalidate() { drawnVersion = Long.MIN_VALUE; }

    void beginDraw() {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, size, size);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_STENCIL_TEST);
        glDisable(GL_ALPHA_TEST);
        glDepthMask(true);
        glClear(GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDisable(GL_CULL_FACE);           // sprite planes and thin walls cast from both sides
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(1.6f, 3f);
        glColorMask(false, false, false, false);
    }

    void endDraw() {
        glDisable(GL_POLYGON_OFFSET_FILL);
        glColorMask(true, true, true, true);
        glEnable(GL_CULL_FACE);
    }

    private void allocate(int s) {
        destroy();
        size = s;
        if (s <= 0) return;
        try {
            depth = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, depth);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, s, s, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, (java.nio.ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
            glBindTexture(GL_TEXTURE_2D, 0);
            fbo = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depth, 0);
            glDrawBuffer(GL_NONE);
            glReadBuffer(GL_NONE);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                RenderStatus.log("sun shadows unavailable: shadow map " + s + " not supported");
                destroy();
                size = s;
            }
        } catch (RuntimeException e) {
            RenderStatus.log("sun shadows unavailable: " + e);
            destroy();
            size = s;
        }
        drawnVersion = Long.MIN_VALUE;
    }

    /** Frees the shadow map (the 3D view was turned off); the next frame that needs it makes it again. */
    void release() {
        destroy();
        size = 0;
        drawnVersion = Long.MIN_VALUE;
    }

    void destroy() {
        if (fbo != 0) glDeleteFramebuffers(fbo);
        if (depth != 0) glDeleteTextures(depth);
        fbo = depth = 0;
    }
}

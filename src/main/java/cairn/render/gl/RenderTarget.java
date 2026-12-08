/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL14.GL_DEPTH_COMPONENT24;
import static org.lwjgl.opengl.GL30.*;

/**
 * Cairn's own offscreen target: a multisampled color+depth framebuffer, resolved into a
 * single-sample one of the same format, which is then blitted into whatever the game had
 * bound. Rendering into our own target means we never depend on the game's buffer having a
 * depth attachment or a particular format.
 */
public final class RenderTarget {

    private int width, height, samples, wanted = -1;
    private int msaaFbo, msaaColor, msaaDepth;
    private int resolveFbo, resolveColor, resolveDepth;
    /** G-buffer, made when first asked for: surface colour and surface direction. */
    private int msaaAlbedo, msaaNormal, resolveAlbedo, resolveNormal;

    public int width() { return width; }
    public int height() { return height; }
    /** Samples actually in use (0 = no multisampling). */
    public int samples() { return samples; }
    /** Resolved colour (after {@link #resolve()}). */
    public int colorTexture() { return resolveColor; }
    /** Resolved depth (after {@link #resolve()}). */
    public int depthTexture() { return resolveDepth; }

    /** (Re)creates buffers when the size or sample count changes. Falls back to no MSAA if the driver refuses. */
    public void ensure(int w, int h, int wantSamples) {
        if (w == width && h == height && wantSamples == wanted && msaaFbo != 0) return;
        destroy();
        wanted = wantSamples;
        width = w;
        height = h;
        int max = glGetInteger(GL_MAX_SAMPLES);
        samples = Math.max(0, Math.min(wantSamples, max));
        if (!create(samples)) {
            destroy();
            width = w; height = h;
            samples = 0;
            if (!create(0)) throw new IllegalStateException("cannot create Cairn render target " + w + "x" + h);
        }
    }

    private boolean create(int s) {
        msaaFbo = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, msaaFbo);
        msaaColor = glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER, msaaColor);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, s, GL_RGBA8, width, height);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, msaaColor);
        msaaDepth = glGenRenderbuffers();
        glBindRenderbuffer(GL_RENDERBUFFER, msaaDepth);
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, s, GL_DEPTH_COMPONENT24, width, height);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, msaaDepth);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return false;

        resolveFbo = glGenFramebuffers();
        glBindFramebuffer(GL_FRAMEBUFFER, resolveFbo);
        resolveColor = texture(GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE, GL_LINEAR);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, resolveColor, 0);
        resolveDepth = texture(GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, GL_NEAREST);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, resolveDepth, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        return glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    }

    private int texture(int internal, int format, int type, int filter) {
        int t = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, t);
        glTexImage2D(GL_TEXTURE_2D, 0, internal, width, height, 0, format, type, (java.nio.ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        return t;
    }

    /** Makes the G-buffer if it isn't there, and turns writing to it on or off (cleared when turned on). */
    public void gbuffer(boolean on) {
        if (on && msaaAlbedo == 0) {
            glBindFramebuffer(GL_FRAMEBUFFER, msaaFbo);
            msaaAlbedo = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, msaaAlbedo);
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_RGBA8, width, height);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_RENDERBUFFER, msaaAlbedo);
            msaaNormal = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, msaaNormal);
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, GL_RGBA8, width, height);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT2, GL_RENDERBUFFER, msaaNormal);
            glBindFramebuffer(GL_FRAMEBUFFER, resolveFbo);
            resolveAlbedo = texture(GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE, GL_NEAREST);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, resolveAlbedo, 0);
            resolveNormal = texture(GL_RGBA8, GL_RGBA, GL_UNSIGNED_BYTE, GL_NEAREST);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT2, GL_TEXTURE_2D, resolveNormal, 0);
            glBindTexture(GL_TEXTURE_2D, 0);
        }
        glBindFramebuffer(GL_FRAMEBUFFER, msaaFbo);
        GBufferState.write(on);
    }

    public int albedoTexture() { return resolveAlbedo; }
    public int normalTexture() { return resolveNormal; }

    /** Resolves the G-buffer into its textures. */
    public void resolveGBuffer() {
        if (msaaAlbedo == 0) return;
        for (int i = 1; i <= 2; i++) {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo);
            glReadBuffer(GL_COLOR_ATTACHMENT0 + i);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo);
            glDrawBuffer(GL_COLOR_ATTACHMENT0 + i);
            glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        }
        glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo);
        glReadBuffer(GL_COLOR_ATTACHMENT0);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo);
        glDrawBuffer(GL_COLOR_ATTACHMENT0);
    }

    /** The multisampled framebuffer Cairn draws into. */
    public int drawFbo() { return msaaFbo; }

    public void bindForDrawing() {
        glBindFramebuffer(GL_FRAMEBUFFER, msaaFbo);
        glViewport(0, 0, width, height);
    }

    /** Resolve MSAA colour and depth into the textures (for post-processing). */
    public void resolve() {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo);
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT, GL_NEAREST);
    }

    /**
     * Leaves the depth of one pixel resolved and the resolve framebuffer bound for reading (the
     * pointer pick reads it). The rest of the resolved textures are left as they were.
     */
    public void bindDepthPixel(int x, int y) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo);
        glBlitFramebuffer(x, y, x + 1, y + 1, x, y, x + 1, y + 1, GL_DEPTH_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, resolveFbo);
    }

    /** Resolve MSAA and copy the result into {@code destFbo} at the given rectangle. */
    public void present(int destFbo, int dx, int dy, int dw, int dh) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, msaaFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, resolveFbo);
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, resolveFbo);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destFbo);
        glBlitFramebuffer(0, 0, width, height, dx, dy, dx + dw, dy + dh, GL_COLOR_BUFFER_BIT,
                dw == width && dh == height ? GL_NEAREST : GL_LINEAR);
    }

    public void destroy() {
        if (msaaAlbedo != 0) { glDeleteRenderbuffers(msaaAlbedo); glDeleteRenderbuffers(msaaNormal); glDeleteTextures(resolveAlbedo); glDeleteTextures(resolveNormal); }
        msaaAlbedo = msaaNormal = resolveAlbedo = resolveNormal = 0;
        if (msaaFbo != 0) glDeleteFramebuffers(msaaFbo);
        if (resolveFbo != 0) glDeleteFramebuffers(resolveFbo);
        if (msaaColor != 0) glDeleteRenderbuffers(msaaColor);
        if (msaaDepth != 0) glDeleteRenderbuffers(msaaDepth);
        if (resolveColor != 0) glDeleteTextures(resolveColor);
        if (resolveDepth != 0) glDeleteTextures(resolveDepth);
        msaaFbo = resolveFbo = msaaColor = msaaDepth = resolveColor = resolveDepth = 0;
        width = height = 0;
    }
}

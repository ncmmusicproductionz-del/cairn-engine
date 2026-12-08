/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE;
import static org.lwjgl.opengl.GL13.GL_TEXTURE0;
import static org.lwjgl.opengl.GL13.glActiveTexture;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING;
import static org.lwjgl.opengl.GL15.glBindBuffer;
import static org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM;
import static org.lwjgl.opengl.GL20.glUseProgram;
import static org.lwjgl.opengl.GL30.*;

/**
 * Saves and restores the game's OpenGL state around Cairn's drawing, using the same
 * push/pop + state-cache reset pattern the game uses for its own 3D model drawing, plus the
 * bindings glPushAttrib doesn't cover (program, VAO, buffers, framebuffers).
 */
public final class GlStateGuard {

    /**
     * Runs after every restore to invalidate the host's own GL state caches.
     * In game this resets the game's render-thread state cache (set by CairnHost).
     */
    public static volatile Runnable afterRestore = () -> {};

    private int program, vao, arrayBuffer, drawFbo, readFbo, renderbuffer, activeTexture, sampler0;
    public final int[] viewport = new int[4];
    private boolean saved;

    public void save() {
        program = glGetInteger(GL_CURRENT_PROGRAM);
        vao = glGetInteger(GL_VERTEX_ARRAY_BINDING);
        arrayBuffer = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        drawFbo = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        readFbo = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        renderbuffer = glGetInteger(GL_RENDERBUFFER_BINDING);
        activeTexture = glGetInteger(GL_ACTIVE_TEXTURE);
        glActiveTexture(GL_TEXTURE0);
        sampler0 = glGetInteger(org.lwjgl.opengl.GL33.GL_SAMPLER_BINDING);
        glActiveTexture(activeTexture);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glPushAttrib(GL_ALL_ATTRIB_BITS);
        glPushClientAttrib(-1);
        saved = true;
    }

    public int previousDrawFramebuffer() { return drawFbo; }

    public void restore() {
        if (!saved) return;
        saved = false;
        // Bind the game's vertex array BEFORE popping the client state: glPopClientAttrib writes the
        // saved vertex-attribute pointers into whichever VAO is bound. Popping while one of Cairn's
        // VAOs was still bound copied the game's attribute pointers (including client-memory arrays)
        // into Cairn's world VAO, and NVIDIA drivers then crashed reading vertex data from address 0.
        glBindVertexArray(vao);           // also restores that VAO's element buffer binding
        glPopClientAttrib();
        glPopAttrib();
        glUseProgram(program);
        glBindBuffer(GL_ARRAY_BUFFER, arrayBuffer);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, drawFbo);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, readFbo);
        glBindRenderbuffer(GL_RENDERBUFFER, renderbuffer);
        org.lwjgl.opengl.GL33.glBindSampler(0, sampler0);
        glActiveTexture(activeTexture);
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        // Tell the game's GL state caches that state changed behind their back.
        afterRestore.run();
    }
}

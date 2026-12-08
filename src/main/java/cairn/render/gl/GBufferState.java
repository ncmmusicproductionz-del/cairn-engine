/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import static org.lwjgl.opengl.GL11.GL_BLEND;
import static org.lwjgl.opengl.GL20.glDrawBuffers;
import static org.lwjgl.opengl.GL30.*;

/** Turns writing to the bound framebuffer's G-buffer attachments on or off. */
final class GBufferState {

    private GBufferState() {}

    static void write(boolean on) {
        if (on) {
            glDrawBuffers(new int[]{GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1, GL_COLOR_ATTACHMENT2});
            float[] none = {0f, 0f, 0f, 0f};
            glClearBufferfv(GL_COLOR, 1, none);
            glClearBufferfv(GL_COLOR, 2, none);
            // what was written last wins, with no blending, whatever the colour does
            glDisablei(GL_BLEND, 1);
            glDisablei(GL_BLEND, 2);
        } else {
            glDrawBuffers(new int[]{GL_COLOR_ATTACHMENT0});
        }
    }
}

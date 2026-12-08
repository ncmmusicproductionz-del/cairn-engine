/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import org.lwjgl.opengl.EXTTextureFilterAnisotropic;
import org.lwjgl.opengl.GL;

import static org.lwjgl.opengl.GL11.*;

/**
 * Anisotropic filtering: floors, roads and roofs seen at a slant stay sharp instead of going
 * blurry a few metres away. The level follows the graphics quality. Render thread.
 */
public final class Anisotropy {

    private Anisotropy() {}

    private static float max = -1f;
    private static float level = 8f;
    private static int generation;

    /** Highest level the GPU supports (1 = none). */
    public static float supported() {
        if (max < 0f) {
            max = 1f;
            try {
                if (GL.getCapabilities().GL_EXT_texture_filter_anisotropic)
                    max = glGetFloat(EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT);
            } catch (Throwable ignored) { }
        }
        return max;
    }

    /** Level in use (clamped to what the GPU supports). */
    public static float level() { return Math.max(1f, Math.min(level, supported())); }

    /** Changes the level; textures and samplers pick it up as they are next used. */
    public static void setLevel(float want) {
        if (want != level) {
            level = want;
            generation++;
        }
    }

    /** Bumps whenever the level changes. */
    public static int generation() { return generation; }

    public static void applySampler(int sampler) {
        if (supported() <= 1f) return;
        org.lwjgl.opengl.GL33.glSamplerParameterf(sampler, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, level());
    }

    /** For the texture bound to GL_TEXTURE_2D on the active unit. */
    public static void applyBound() {
        if (supported() <= 1f) return;
        glTexParameterf(GL_TEXTURE_2D, EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT, level());
    }
}

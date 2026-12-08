/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.gl;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;

import static org.lwjgl.opengl.GL11.GL_RGBA8;
import static org.lwjgl.opengl.GL21.GL_SRGB8_ALPHA8;

/**
 * "Compressed textures" (Performance setting, off by default): Cairn's own textures - model
 * packs, materials, texture packs - are kept in video memory as DXT5 (S3TC), a quarter of the
 * size of plain RGBA. The graphics driver compresses them as they load, which costs a little
 * loading time and a little sharpness on fine detail. The game's own sprite atlases are not
 * touched. Textures smaller than 64 x 64, or not a multiple of 4 wide and high, stay as they are.
 * Takes effect for textures loaded after it is switched (reload the packs to apply it to all).
 */
public final class TextureCompression {

    private TextureCompression() {}

    static final int DXT5 = 0x83F3;        // GL_COMPRESSED_RGBA_S3TC_DXT5_EXT
    static final int DXT5_SRGB = 0x8C4F;   // GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT5_EXT

    /** The setting (the host sets it from "compressTextures"). */
    public static volatile boolean enabled;
    private static int support = -1;       // -1 unknown, 0 no, 1 DXT5, 2 DXT5 + sRGB
    /** Textures stored compressed so far, and the video memory that saved (bytes). */
    public static volatile int compressed;
    public static volatile long saved;

    /** Render thread: the internal format for an RGBA texture of this size. */
    public static int format(boolean srgb, int w, int h) {
        int plain = srgb ? GL_SRGB8_ALPHA8 : GL_RGBA8;
        if (!enabled || w < 64 || h < 64 || (w & 3) != 0 || (h & 3) != 0) return plain;
        if (support < 0) {
            try {
                GLCapabilities c = GL.getCapabilities();
                boolean s3tc = c.GL_EXT_texture_compression_s3tc;
                support = !s3tc ? 0 : c.GL_EXT_texture_sRGB ? 2 : 1;
            } catch (Throwable t) {
                support = 0;
            }
        }
        if (support == 0 || (srgb && support < 2)) return plain;
        compressed++;
        saved += (long) w * h * 3;        // 4 bytes a pixel -> 1, plus the mip chain alike
        return srgb ? DXT5_SRGB : DXT5;
    }

    /** "n textures compressed, n MB saved" or "off" / "not supported". */
    public static String status() {
        if (!enabled) return "off";
        if (support == 0) return "not supported by this graphics driver";
        return compressed + " textures compressed, " + (saved * 4 / 3 >> 20) + " MB of video memory saved";
    }
}

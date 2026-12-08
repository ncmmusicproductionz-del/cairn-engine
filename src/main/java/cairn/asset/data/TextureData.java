/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.data;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Decoded CPU-side texture: tightly packed RGBA8, rows top-to-bottom.
 * The buffer is direct so it can be handed straight to glTexImage2D.
 */
public final class TextureData {

    public final int width;
    public final int height;
    public final ByteBuffer rgba;

    public TextureData(int width, int height, ByteBuffer rgba) {
        if (width <= 0 || height <= 0) throw new IllegalArgumentException("bad size " + width + "x" + height);
        if (rgba.remaining() != width * height * 4) throw new IllegalArgumentException("buffer size mismatch");
        this.width = width;
        this.height = height;
        this.rgba = rgba;
    }

    public static TextureData solid(int r, int g, int b, int a) {
        ByteBuffer buf = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
        buf.put((byte) r).put((byte) g).put((byte) b).put((byte) a).flip();
        return new TextureData(1, 1, buf);
    }

    /** Magenta/black checker used for missing textures so problems are obvious in game. */
    public static TextureData missing() {
        int s = 8;
        ByteBuffer buf = ByteBuffer.allocateDirect(s * s * 4).order(ByteOrder.nativeOrder());
        for (int y = 0; y < s; y++) {
            for (int x = 0; x < s; x++) {
                boolean on = ((x / 2) + (y / 2)) % 2 == 0;
                buf.put((byte) (on ? 255 : 0)).put((byte) 0).put((byte) (on ? 255 : 0)).put((byte) 255);
            }
        }
        buf.flip();
        return new TextureData(s, s, buf);
    }

    /** Estimated GPU footprint in bytes, including a full mip chain if requested. */
    public long gpuBytes(boolean mipmaps) {
        long base = (long) width * height * 4;
        return mipmaps ? base * 4 / 3 : base;
    }
}

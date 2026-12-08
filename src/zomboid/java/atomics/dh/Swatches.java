/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * The real look of distant buildings: a small square of each wall and roof sprite the map uses,
 * packed into one texture the LOD shader repeats over walls (one square per tile across, one per
 * floor up) and roofs (one per tile).
 *
 * Walls: the game draws a wall as a slanted iso picture on the west or north edge of its tile;
 * the square is that picture straightened out (each texel is read where the iso view draws that
 * spot of the wall), so siding, bricks, colours and window holes come out as they are in the game.
 * Roofs: the middle of the roof picture.
 *
 * 1024 x 1024 RGBA (32 x 32 per sprite with a 2-texel border, 3 mip levels): about 5 MB of video
 * memory for up to 1023 different sprites. Swatches are cut on the LOD worker threads the first
 * time a sprite is met and uploaded on the render thread.
 */
public final class Swatches {
    private Swatches() {}

    static final int SIZE = 1024, SLOT = 32, PAD = 2, IN = SLOT - 2 * PAD, PER_ROW = SIZE / SLOT, MAX = PER_ROW * PER_ROW;
    static final int WALL = 0, ROOF = 1;

    private static final HashMap<Long, Integer> slots = new HashMap<>();
    private static final int[][] pixels = new int[MAX][];
    private static int next = 1;
    private static final ConcurrentLinkedQueue<Integer> pending = new ConcurrentLinkedQueue<>();
    private static int tex;
    static volatile int made, failedCount;

    /** Slot of a wall sprite's swatch (0 = none: plain colour). Worker threads. */
    static int wall(int globalId) { return get(WALL, globalId); }

    /** Slot of a roof sprite's swatch (0 = none). */
    static int roof(int globalId) { return get(ROOF, globalId); }

    static synchronized int get(int kind, int gid) {
        if (gid <= 0) return 0;
        long k = ((long) kind << 32) | gid;
        Integer s = slots.get(k);
        if (s != null) return s;
        int slot = 0;
        if (next < MAX) {
            int[] px = null;
            try {
                SpriteArt.Frame f = SpriteArt.frame(TileColors.name(gid));
                if (f != null) px = kind == WALL ? wallSwatch(f) : roofSwatch(f);
            } catch (Throwable t) {
                px = null;
            }
            if (px != null) {
                slot = next++;
                pixels[slot] = px;
                pending.add(slot);
                made++;
            } else {
                failedCount++;
            }
        }
        slots.put(k, slot);
        return slot;
    }

    // ------------------------------------------------------------------ cutting the squares

    /** Frame pixel of a point on a tile's west (u = 0) or north (v = 0) wall: along 0..1, up 0..1 (one floor). */
    private static float[] wallPixel(SpriteArt.Frame f, boolean west, float along, float up) {
        float t = f.w;                                   // a wall frame is one tile wide
        float u = west ? 0f : along, v = west ? along : 0f;
        float px = f.w * 0.5f + (u - v) * t * 0.5f;
        float py = f.h - (2f - u - v) * t * 0.25f - up * 1.5f * t;
        return new float[]{px, py};
    }

    static int[] wallSwatch(SpriteArt.Frame f) {
        // which face the picture covers: count opaque samples on each
        int west = 0, north = 0;
        for (int j = 0; j < 8; j++) for (int i = 0; i < 8; i++) {
            float a = (i + 0.5f) / 8f, b = 0.05f + 0.9f * (j + 0.5f) / 8f;
            float[] p = wallPixel(f, true, a, b), q = wallPixel(f, false, a, b);
            if ((f.at(p[0], p[1]) >>> 24) > 128) west++;
            if ((f.at(q[0], q[1]) >>> 24) > 128) north++;
        }
        if (Math.max(west, north) < 32) return null;     // not a wall picture we can read
        boolean w = west >= north;
        int[] c = new int[IN * IN];
        long r = 0, g = 0, bl = 0, n = 0;
        for (int j = 0; j < IN; j++) {
            float up = 1f - (j + 0.5f) / IN;
            for (int i = 0; i < IN; i++) {
                float along = 0.05f + 0.9f * (i + 0.5f) / IN;     // inside the trim at the wall's ends
                float[] p = wallPixel(f, w, along, up * 0.98f + 0.01f);
                int col = f.at(p[0], p[1]);
                c[j * IN + i] = col;
                if ((col >>> 24) > 128) { r += (col >> 16) & 255; g += (col >> 8) & 255; bl += col & 255; n++; }
            }
        }
        if (n == 0) return null;
        // holes in the picture (windows, door gaps): dark glass, tinted by the wall
        int glass = 0xFF000000 | (int) (r / n * 0.25 + 22) << 16 | (int) (g / n * 0.25 + 28) << 8 | (int) (bl / n * 0.25 + 36);
        for (int k = 0; k < c.length; k++) if ((c[k] >>> 24) <= 128) c[k] = glass; else c[k] |= 0xFF000000;
        return pad(c);
    }

    static int[] roofSwatch(SpriteArt.Frame f) {
        int x0 = f.w, y0 = f.h, x1 = -1, y1 = -1;
        for (int y = 0; y < f.h; y++) for (int x = 0; x < f.w; x++) if ((f.argb[y * f.w + x] >>> 24) > 128) {
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
        }
        if (x1 < 0 || x1 - x0 < 6 || y1 - y0 < 4) return null;
        // the middle of the picture, where it is roof and nothing else
        float cx = (x0 + x1) * 0.5f, cy = (y0 + y1) * 0.5f, hw = (x1 - x0) * 0.25f, hh = (y1 - y0) * 0.25f;
        int[] c = new int[IN * IN];
        long r = 0, g = 0, b = 0, n = 0;
        for (int j = 0; j < IN; j++) for (int i = 0; i < IN; i++) {
            int col = f.at(cx - hw + (i + 0.5f) / IN * 2 * hw, cy - hh + (j + 0.5f) / IN * 2 * hh);
            c[j * IN + i] = col;
            if ((col >>> 24) > 128) { r += (col >> 16) & 255; g += (col >> 8) & 255; b += col & 255; n++; }
        }
        if (n < IN * IN / 3) return null;
        int avg = 0xFF000000 | (int) (r / n) << 16 | (int) (g / n) << 8 | (int) (b / n);
        for (int k = 0; k < c.length; k++) if ((c[k] >>> 24) <= 128) c[k] = avg; else c[k] |= 0xFF000000;
        return pad(c);
    }

    /** The square with a border that repeats its edges (so filtering doesn't pick up the neighbours). */
    private static int[] pad(int[] c) {
        int[] out = new int[SLOT * SLOT];
        for (int y = 0; y < SLOT; y++) for (int x = 0; x < SLOT; x++) {
            int sx = Math.floorMod(x - PAD, IN), sy = Math.floorMod(y - PAD, IN);   // wraps: the swatch tiles
            out[y * SLOT + x] = c[sy * IN + sx];
        }
        return out;
    }

    // ------------------------------------------------------------------ GPU (render thread)

    /** Uploads new swatches; returns the texture (0 if there is none yet). */
    static int upload() {
        if (tex == 0) {
            if (next <= 1) return 0;
            int prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            tex = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
            GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA8, SIZE, SIZE, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR_MIPMAP_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL, 3);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev);
            // everything made so far goes up
            pending.clear();
            synchronized (Swatches.class) { for (int s = 1; s < next; s++) pending.add(s); }
        }
        if (pending.isEmpty()) return tex;
        int prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int align = GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT), rowLen = GL11.glGetInteger(GL12.GL_UNPACK_ROW_LENGTH);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 4);
        GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH, 0);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, tex);
        ByteBuffer buf = org.lwjgl.BufferUtils.createByteBuffer(SLOT * SLOT * 4);
        int done = 0;
        for (Integer s; done < 64 && (s = pending.poll()) != null; done++) {
            int[] px = pixels[s];
            if (px == null) continue;
            buf.clear();
            for (int c : px) buf.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) 255);
            buf.flip();
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, (s % PER_ROW) * SLOT, (s / PER_ROW) * SLOT, SLOT, SLOT, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
        }
        GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev);
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, align);
        GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH, rowLen);
        return tex;
    }

    /** Frees the texture (the squares stay in memory and go up again when needed). Render thread. */
    static void release() {
        if (tex != 0) GL11.glDeleteTextures(tex);
        tex = 0;
    }

    static String status() { return made + " building swatches" + (failedCount > 0 ? " (" + failedCount + " sprites unreadable)" : ""); }
}

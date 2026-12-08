/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import cairn.asset.data.TextureData;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Random;

/** Textures Cairn draws itself (light grey, so a vertex colour tints them to the real colour). */
public final class ProceduralTextures {

    private ProceduralTextures() {}

    /**
     * Asphalt shingles: rows with staggered tabs, dark gaps between tabs and under each row,
     * grain noise. Tiles seamlessly; one texture height = 4 rows.
     */
    /**
     * Bold roof tiles for the Odin pitched roofs (reference look): 4 rows of 4 tiles, deep shadow under
     * each row, clear gaps between tiles, a little colour play per tile. Seen at 3 rows per tile.
     */
    public static TextureData roofTiles() {
        int w = 256, h = 256, rows = 4, tabs = 4;
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        Random rnd = new Random(7);
        float[] tabShade = new float[rows * tabs];
        for (int i = 0; i < tabShade.length; i++) tabShade[i] = 0.78f + rnd.nextFloat() * 0.3f;
        int rowH = h / rows, tabW = w / tabs;
        for (int y = 0; y < h; y++) {
            int row = y / rowH, ry = y % rowH;
            int shift = (row % 2) * tabW / 2;
            for (int x = 0; x < w; x++) {
                int xx = (x + shift) % w;
                int tab = xx / tabW, tx = xx % tabW;
                float v = tabShade[row * tabs + tab];
                v *= 0.8f + 0.3f * (float) ry / rowH;                  // each tile lighter toward its lower edge
                if (ry > rowH - 9) v *= 0.32f;                         // the row above's shadow line
                else if (ry > rowH - 13) v *= 0.7f;
                if (tx < 4) v *= 0.42f;                                // gap between tiles
                v *= 0.94f + 0.12f * rnd.nextFloat();                  // granules
                int c = Math.max(0, Math.min(255, Math.round(v * 215)));
                b.put((byte) c).put((byte) c).put((byte) c).put((byte) 255);
            }
        }
        b.flip();
        return new TextureData(w, h, b);
    }

    public static TextureData shingles() {
        int w = 256, h = 256, rows = 4, tabs = 4;
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        Random rnd = new Random(42);
        float[] tabShade = new float[rows * tabs];
        for (int i = 0; i < tabShade.length; i++) tabShade[i] = 0.86f + rnd.nextFloat() * 0.16f;
        int rowH = h / rows, tabW = w / tabs;
        for (int y = 0; y < h; y++) {
            int row = y / rowH, ry = y % rowH;
            int shift = (row % 2) * tabW / 2;
            for (int x = 0; x < w; x++) {
                int xx = (x + shift) % w;
                int tab = xx / tabW, tx = xx % tabW;
                float v = tabShade[row * tabs + tab];
                v *= 0.9f + 0.1f * (float) ry / rowH;                 // lighter toward the lower edge
                if (ry > rowH - 5) v *= 0.45f;                         // shadow under the row above
                if (tx < 3) v *= 0.55f;                                // gap between tabs
                v *= 0.9f + 0.2f * rnd.nextFloat();                    // granules
                int c = Math.max(0, Math.min(255, Math.round(v * 225)));
                b.put((byte) c).put((byte) c).put((byte) c).put((byte) 255);
            }
        }
        b.flip();
        return new TextureData(w, h, b);
    }

    /**
     * Chain-link mesh: galvanised wire on both diagonals, transparent between. Tiles seamlessly;
     * one texture width = 4 diamonds.
     */
    public static TextureData chainLink() {
        int w = 128, h = 128, period = 32;
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                // distance to the nearest wire on each diagonal family
                int d1 = Math.floorMod(x + y, period), d2 = Math.floorMod(x - y, period);
                float a1 = Math.min(d1, period - d1), a2 = Math.min(d2, period - d2);
                float dist = Math.min(a1, a2);
                float cover = Math.max(0f, Math.min(1f, 2.6f - dist));
                // the wires twist where they cross: a little brighter there
                float shine = 0.78f + 0.18f * (1f - Math.min(1f, Math.max(a1, a2) / 4f)) - 0.1f * (dist / 2.6f);
                int c = Math.max(0, Math.min(255, Math.round(shine * 235)));
                int a = Math.round(cover * 255);
                b.put((byte) c).put((byte) c).put((byte) Math.min(255, c + 6)).put((byte) a);
            }
        }
        b.flip();
        return new TextureData(w, h, b);
    }
}

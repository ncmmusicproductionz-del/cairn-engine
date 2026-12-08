/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

import java.util.Arrays;

/**
 * The plain undersides of floors (the ceilings seen from the level below), merged.
 *
 * Every floor tile used to bring its own underside: two triangles, the same colour everywhere.
 * Collected here instead, they go out as few large rectangles: neighbouring tiles of one level
 * whose light is the same (to 1/256) become one quad, so a lit room's whole ceiling is two
 * triangles instead of two per tile. Tiles with a light gradient across them (near a lamp, a
 * window, a room's edge) keep their own quad and their corner light, so the picture doesn't
 * change. Rectangles never cross a 16-tile chunk line, so chunk culling keeps working.
 */
public final class Undersides {

    private int[] tx = new int[1024], ty = new int[1024], tz = new int[1024];
    private float[] light = new float[1024 * 12];
    private int n;
    /** Tiles collected / quads emitted by the last {@link #emit} (for the tests and the readout). */
    public int lastTiles, lastQuads;

    public void clear() { n = 0; }

    /** One floor tile's underside: its corners' light (c00 = (x, y), c10 = (x+1, y), c01, c11). */
    public void add(int x, int y, int z, float[] c00, float[] c10, float[] c01, float[] c11) {
        if (n == tx.length) {
            int m = n * 2;
            tx = Arrays.copyOf(tx, m); ty = Arrays.copyOf(ty, m); tz = Arrays.copyOf(tz, m);
            light = Arrays.copyOf(light, m * 12);
        }
        tx[n] = x; ty[n] = y; tz[n] = z;
        int o = n * 12;
        for (int k = 0; k < 3; k++) {
            light[o + k] = c00[k]; light[o + 3 + k] = c10[k]; light[o + 6 + k] = c01[k]; light[o + 9 + k] = c11[k];
        }
        n++;
    }

    /** Light quantised to 1/256, packed (r, g, b to 0..2047 each); -1 if the four corners differ. */
    private long flat(int i) {
        int o = i * 12;
        long k = 0;
        for (int c = 0; c < 3; c++) {
            int q = Math.round(light[o + c] * 256f);
            for (int corner = 1; corner < 4; corner++) if (Math.round(light[o + corner * 3 + c] * 256f) != q) return -1;
            k = (k << 21) | (Math.max(0, Math.min(0x1FFFFF, q)));
        }
        return k;
    }

    /**
     * Writes the undersides into g (layer 0, untextured, one-sided, facing down at each level's
     * height minus 0.004), merged where they can be.
     */
    public void emit(GeometryBuilder g, float levelHeight, float r, float gr, float b) {
        lastTiles = n;
        lastQuads = 0;
        if (n == 0) return;
        // sort by level, row, column
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (p, q) -> tz[p] != tz[q] ? Integer.compare(tz[p], tz[q]) : ty[p] != ty[q] ? Integer.compare(ty[p], ty[q]) : Integer.compare(tx[p], tx[q]));
        g.layer(0).untextured().color(r, gr, b).oneSided(true);
        int i = 0;
        while (i < n) {
            int z = tz[order[i]], j = i;
            while (j < n && tz[order[j]] == z) j++;
            emitLevel(g, order, i, j, z * levelHeight - 0.004f);
            i = j;
        }
        g.noLightField();
        g.oneSided(false);
        n = 0;
    }

    private void emitLevel(GeometryBuilder g, Integer[] order, int from, int to, float y) {
        int x0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE;
        for (int k = from; k < to; k++) {
            int i = order[k];
            x0 = Math.min(x0, tx[i]); x1 = Math.max(x1, tx[i]);
            y0 = Math.min(y0, ty[i]); y1 = Math.max(y1, ty[i]);
        }
        int w = x1 - x0 + 1, h = y1 - y0 + 1;
        long[] key = new long[w * h];
        int[] idx = new int[w * h];
        Arrays.fill(key, -2);                              // -2 = no tile, -1 = its own quad
        for (int k = from; k < to; k++) {
            int i = order[k], c = (ty[i] - y0) * w + (tx[i] - x0);
            key[c] = flat(i);
            idx[c] = i;
        }
        boolean[] done = new boolean[w * h];
        for (int row = 0; row < h; row++) {
            for (int col = 0; col < w; col++) {
                int c = row * w + col;
                if (done[c] || key[c] == -2) continue;
                int i = idx[c];
                if (key[c] == -1) {
                    // a light gradient across the tile: its own quad with its corner light
                    int o = i * 12;
                    g.lightField(tx[i], ty[i], Arrays.copyOfRange(light, o, o + 3), Arrays.copyOfRange(light, o + 3, o + 6),
                            Arrays.copyOfRange(light, o + 6, o + 9), Arrays.copyOfRange(light, o + 9, o + 12));
                    g.horizontal(tx[i], ty[i], tx[i] + 1, ty[i] + 1, y, false);
                    done[c] = true;
                    lastQuads++;
                    continue;
                }
                long k = key[c];
                int ax = tx[i], ay = ty[i];
                // grow right while the light matches, up to the chunk line
                int cw = 1;
                while (col + cw < w && !done[c + cw] && key[c + cw] == k && (ax + cw) % StaticBatch.CHUNK != 0) cw++;
                // then down while whole rows match
                int ch = 1;
                grow:
                while (row + ch < h && (ay + ch) % StaticBatch.CHUNK != 0) {
                    for (int d = 0; d < cw; d++) {
                        int e = (row + ch) * w + col + d;
                        if (done[e] || key[e] != k) break grow;
                    }
                    ch++;
                }
                for (int r = 0; r < ch; r++) for (int d = 0; d < cw; d++) done[(row + r) * w + col + d] = true;
                int o = i * 12;
                g.noLightField().light(light[o], light[o + 1], light[o + 2]);
                g.horizontal(ax, ay, ax + cw, ay + ch, y, false);
                lastQuads++;
            }
        }
    }
}

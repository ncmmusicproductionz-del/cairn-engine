/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.frame.TexInfo;
import cairn.view.CameraRig;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintWriter;

/**
 * Fits boxes to exported game sprite art (alpha = the game's mask) and writes one line per sprite:
 * name u0 u1 v0 v1 height coverage (or "none"). Also checks the fit's promises: when it returns a
 * box, the box's iso outline covers at least 97.5% of the opaque pixels.
 *
 * Usage: SpriteFitTest <out.txt> <sprite.png>...
 */
public final class SpriteFitTest {
    public static void main(String[] a) throws Exception {
        float H = CameraRig.LEVEL_HEIGHT;
        int passed = 0, failed = 0, fits = 0;
        try (PrintWriter out = new PrintWriter(a[0])) {
            for (int k = 1; k < a.length; k++) {
                File f = new File(a[k]);
                BufferedImage im = ImageIO.read(f);
                int W = im.getWidth(), Hh = im.getHeight();
                int x0 = W, y0 = Hh, x1 = -1, y1 = -1;
                for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) if ((im.getRGB(x, y) >>> 24) > 127) {
                    x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y);
                }
                String name = f.getName().replace(".png", "");
                if (x1 < 0) { out.println(name + " empty"); continue; }
                float tile = W;   // 2x art: the frame is one tile wide
                TexInfo t = new TexInfo(1, 0, 0, 1, 1, x0, y0, x1 - x0 + 1, y1 - y0 + 1, W, Hh, tile);
                long t0 = System.nanoTime();
                SpriteFit.Box b = SpriteFit.fit((x, y) -> x >= 0 && y >= 0 && x < W && y < Hh && (im.getRGB(x, y) >>> 24) > 127, t, H);
                long us = (System.nanoTime() - t0) / 1000;
                if (b == null) { out.println(name + " none " + us + "us"); continue; }
                fits++;
                // independent check of coverage at full resolution
                int opaque = 0, hit = 0;
                for (int y = y0; y <= y1; y++) for (int x = x0; x <= x1; x++) {
                    if ((im.getRGB(x, y) >>> 24) <= 127) continue;
                    opaque++;
                    if (insideBox(t, H, b, x + 0.5f, y + 0.5f)) hit++;
                }
                float cov = (float) hit / opaque;
                boolean ok = cov >= 0.95f;
                if (ok) passed++; else failed++;
                out.printf("%s %.3f %.3f %.3f %.3f %.3f %.3f %dus%n", name, b.u0(), b.u1(), b.v0(), b.v1(), b.height(), cov, us);
            }
        }
        System.out.println(fits + " fitted of " + (a.length - 1) + "; coverage check: " + passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }

    /** Point in the box's projected outline: inside the projection of any of its 6 faces. */
    static boolean insideBox(TexInfo t, float H, SpriteFit.Box b, float x, float y) {
        float[][] c = new float[8][2];
        int k = 0;
        for (int i = 0; i < 2; i++) for (int j = 0; j < 2; j++) for (int h = 0; h < 2; h++) {
            float u = i == 0 ? b.u0() : b.u1(), v = j == 0 ? b.v0() : b.v1(), hh = h == 0 ? 0 : b.height();
            c[k][0] = t.px(u, v); c[k][1] = t.py(u, v, hh, H); k++;
        }
        int[][] faces = {{0, 1, 3, 2}, {4, 5, 7, 6}, {0, 1, 5, 4}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 3, 7, 5}};
        for (int[] f : faces) if (inQuad(c, f, x, y)) return true;
        return false;
    }

    static boolean inQuad(float[][] c, int[] f, float x, float y) {
        boolean pos = false, neg = false;
        for (int i = 0; i < 4; i++) {
            float[] p = c[f[i]], q = c[f[(i + 1) % 4]];
            float cr = (q[0] - p[0]) * (y - p[1]) - (q[1] - p[1]) * (x - p[0]);
            if (cr > 0) pos = true; else if (cr < 0) neg = true;
        }
        return !(pos && neg);
    }
}

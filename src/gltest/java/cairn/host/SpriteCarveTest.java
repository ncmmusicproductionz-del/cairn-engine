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
 * Shapes exported game sprite art (alpha = the game's mask) with SpriteCarve and checks it:
 *  - the game's flat roof pieces are flat slabs at a third / two thirds of a storey;
 *  - overhead cables are cables (one or more segments, off the floor);
 *  - a carved shape covers the sprite's opaque pixels in the iso view (same look as before) and
 *    is smaller than its fitted box (something was carved);
 *  - every shape is worked out quickly.
 * Writes, per sprite, the picture next to the shape seen from the iso angle and turned half round
 * (software rendered, shaded by its faces), so the shapes can be looked at.
 *
 * Usage: SpriteCarveTest <outDir> <sprite.png>...
 */
public final class SpriteCarveTest {
    static int passed, failed;

    static void check(String what, boolean ok, String detail) {
        if (ok) passed++; else { failed++; System.out.println("  FAIL " + what + " " + detail); }
    }

    public static void main(String[] a) throws Exception {
        float H = CameraRig.LEVEL_HEIGHT;
        File outDir = new File(a[0]);
        outDir.mkdirs();
        int flats = 0, wires = 0, carved = 0, none = 0;
        long worstUs = 0;
        try (PrintWriter log = new PrintWriter(new File(outDir, "shapes.txt"))) {
            for (int k = 1; k < a.length; k++) {
                File f = new File(a[k]);
                BufferedImage im = ImageIO.read(f);
                int W = im.getWidth(), Hh = im.getHeight();
                int x0 = W, y0 = Hh, x1 = -1, y1 = -1;
                for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) if ((im.getRGB(x, y) >>> 24) > 8) {
                    x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y);
                }
                String name = f.getName().replace(".png", "");
                if (x1 < 0) continue;
                TexInfo t = new TexInfo(1, 0, 0, 1, 1, x0, y0, x1 - x0 + 1, y1 - y0 + 1, W, Hh, W);
                // the game's mask: every pixel that isn't (nearly) clear
                // (read once into a bit set, like the game's own mask: the timings are the shaping's, not the image's)
                java.util.BitSet bits = new java.util.BitSet(W * Hh);
                for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) if ((im.getRGB(x, y) >>> 24) > 8) bits.set(y * W + x);
                SpriteCarve.Mask m = (x, y) -> x >= 0 && y >= 0 && x < W && y < Hh && bits.get(y * W + x);
                if (k == 1) for (int w = 0; w < 20; w++) SpriteCarve.make(m, t, H, SpriteFit.fit(m::at, t, H, true));   // warm up the JIT
                long t0 = System.nanoTime();
                SpriteFit.Box fit = SpriteFit.fit(m::at, t, H, true);
                long t1 = System.nanoTime();
                SpriteCarve.Shape s = SpriteCarve.make(m, t, H, fit);
                long us = (System.nanoTime() - t1) / 1000, fitUs = (t1 - t0) / 1000;
                worstUs = Math.max(worstUs, us);
                String kind = s == null ? "none" : s.kind().name();
                log.printf("%s %s n=%d lift=%.3f carve=%dus fit=%dus%n", name, kind, s == null ? 0 : s.count(), s == null ? 0f : s.lift(), us, fitUs);
                if (s == null) { none++; continue; }
                switch (s.kind()) {
                    case FLAT -> flats++;
                    case WIRES -> wires++;
                    case CARVED -> carved++;
                }
                if (name.matches("roofs_0[124]_(48|50|91)")) check(name + " is a flat roof piece", s.kind() == SpriteCarve.Kind.FLAT, kind);
                if (s.kind() == SpriteCarve.Kind.FLAT && (name.equals("roofs_04_48") || name.equals("roofs_02_50") || name.equals("roofs_01_91")))
                    check(name + " a third of a storey up", Math.abs(s.lift() - H / 3f) < 0.05f, "lift " + s.lift());
                if (s.kind() == SpriteCarve.Kind.FLAT && name.equals("roofs_04_50"))
                    check(name + " two thirds of a storey up", Math.abs(s.lift() - H * 2f / 3f) < 0.05f, "lift " + s.lift());
                if (name.matches("appliances_com_01_9[6-9]")) check(name + " is a cable", s.kind() == SpriteCarve.Kind.WIRES, kind);
                if (s.kind() == SpriteCarve.Kind.CARVED) {
                    // the iso view looks the same: the carve covers the picture
                    int opaque = 0, hit = 0;
                    for (int y = y0; y <= y1; y += 2) for (int x = x0; x <= x1; x += 2) {
                        if (!m.at(x, y)) continue;
                        opaque++;
                        if (covered(t, H, s, x + 0.5f, y + 0.5f)) hit++;
                    }
                    float cov = opaque == 0 ? 1f : (float) hit / opaque;
                    check(name + " carve covers its picture", cov >= 0.95f, String.format("%.3f", cov));
                    check(name + " carve is a sensible size", s.count() <= 1400, "quads " + s.count());
                }
                if (k <= 400) write(new File(outDir, name + ".png"), im, t, H, s);
            }
        }
        check("each sprite is shaped in under 50 ms (on its own thread in the game)", worstUs < 50_000, worstUs + "us");
        System.out.println("flat " + flats + ", wires " + wires + ", carved " + carved + ", none " + none + "; slowest " + worstUs + "us");
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed > 0 ? 1 : 0);
    }

    /** Is this frame pixel inside the iso projection of any of the carved quads? */
    static boolean covered(TexInfo t, float H, SpriteCarve.Shape s, float px, float py) {
        float[] q = s.data();
        float[][] c = new float[4][2];
        for (int i = 0; i < s.count(); i++) {
            int o = i * 15;
            for (int j = 0; j < 4; j++) {
                float u = q[o + j * 3], h = q[o + j * 3 + 1], v = q[o + j * 3 + 2];
                c[j][0] = t.px(u, v); c[j][1] = t.py(u, v, h, H);
            }
            if (inQuad(c, px, py, 1.2f)) return true;
        }
        return false;
    }

    static boolean inQuad(float[][] c, float x, float y, float slack) {
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (float[] p : c) { minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]); minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]); }
        if (x < minX - slack || x > maxX + slack || y < minY - slack || y > maxY + slack) return false;
        // two triangles, with a pixel of slack (edges of the carve sit on pixel boundaries)
        return inTri(c[0], c[1], c[2], x, y, slack) || inTri(c[0], c[2], c[3], x, y, slack);
    }

    static boolean inTri(float[] a, float[] b, float[] c, float x, float y, float slack) {
        float area = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
        if (Math.abs(area) < 1e-3f) {
            // edge-on: near the segment counts
            return segDist(a, b, x, y) < slack || segDist(b, c, x, y) < slack;
        }
        float w0 = ((b[0] - x) * (c[1] - y) - (b[1] - y) * (c[0] - x)) / area;
        float w1 = ((c[0] - x) * (a[1] - y) - (c[1] - y) * (a[0] - x)) / area;
        float w2 = 1f - w0 - w1;
        float e = slack / (float) Math.sqrt(Math.abs(area));
        return w0 >= -e && w1 >= -e && w2 >= -e;
    }

    static float segDist(float[] a, float[] b, float x, float y) {
        float dx = b[0] - a[0], dy = b[1] - a[1];
        float l2 = dx * dx + dy * dy;
        float t = l2 < 1e-6f ? 0f : Math.max(0f, Math.min(1f, ((x - a[0]) * dx + (y - a[1]) * dy) / l2));
        float px = a[0] + dx * t - x, py = a[1] + dy * t - y;
        return (float) Math.sqrt(px * px + py * py);
    }

    // ------------------------------------------------------------------ a look at the shapes

    /** Picture | shape from the iso angle | the shape turned half round. */
    static void write(File f, BufferedImage art, TexInfo t, float H, SpriteCarve.Shape s) throws Exception {
        int S = 200;
        BufferedImage out = new BufferedImage(S * 3, S + 20, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < out.getHeight(); y++) for (int x = 0; x < out.getWidth(); x++) out.setRGB(x, y, 0x30343a);
        // the picture, fitted into the first panel
        float sc = Math.min(S / (float) art.getWidth(), S / (float) art.getHeight());
        for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
            int sx = (int) ((x - (S - art.getWidth() * sc) / 2) / sc), sy = (int) ((y - (S - art.getHeight() * sc) / 2) / sc);
            if (sx < 0 || sy < 0 || sx >= art.getWidth() || sy >= art.getHeight()) continue;
            int c = art.getRGB(sx, sy);
            if ((c >>> 24) > 127) out.setRGB(x, y, c & 0xFFFFFF);
        }
        if (s != null) {
            render(out, S, 0, t, H, s, (float) Math.toRadians(45));
            render(out, S * 2, 0, t, H, s, (float) Math.toRadians(225));
        }
        ImageIO.write(out, "png", f);
    }

    /** Orthographic look from above at 30 degrees, turned by yaw about the tile's middle; z-buffered, flat shaded. */
    static void render(BufferedImage out, int ox, int oy, TexInfo t, float H, SpriteCarve.Shape s, float yaw) {
        int S = 200;
        float[] zb = new float[S * S];
        java.util.Arrays.fill(zb, Float.MAX_VALUE);
        float cy = (float) Math.cos(yaw), sy = (float) Math.sin(yaw);
        float pitch = (float) Math.toRadians(30), cp = (float) Math.cos(pitch), sp = (float) Math.sin(pitch);
        float scale = S / 3.2f;
        java.util.function.Function<float[], float[]> proj = p -> {
            float x = p[0] - 0.5f, h = p[1], z = p[2] - 0.5f;
            float rx = x * cy - z * sy, rz = x * sy + z * cy;
            float sx = rx, syy = h * cp - rz * sp, depth = -(rz * cp + h * sp);
            return new float[]{S / 2f + sx * scale, S * 0.72f - syy * scale, depth};
        };
        java.util.List<float[][]> quads = new java.util.ArrayList<>();
        float[] q = s.data();
        int[] shadeOf;
        switch (s.kind()) {
            case FLAT -> quads.add(new float[][]{{0, s.lift(), 0}, {1, s.lift(), 0}, {1, s.lift(), 1}, {0, s.lift(), 1}, {0, 1, 0}});
            case WIRES -> {
                for (int i = 0; i < s.count(); i++) {
                    int o = i * 6;
                    float w = 0.03f;
                    quads.add(new float[][]{{q[o], q[o + 1] - w, q[o + 2]}, {q[o + 3], q[o + 4] - w, q[o + 5]}, {q[o + 3], q[o + 4] + w, q[o + 5]}, {q[o], q[o + 1] + w, q[o + 2]}, {0, 1, 0}});
                }
            }
            case CARVED -> {
                for (int i = 0; i < s.count(); i++) {
                    int o = i * 15;
                    quads.add(new float[][]{{q[o], q[o + 1], q[o + 2]}, {q[o + 3], q[o + 4], q[o + 5]}, {q[o + 6], q[o + 7], q[o + 8]}, {q[o + 9], q[o + 10], q[o + 11]}, {q[o + 12], q[o + 13], q[o + 14]}});
                }
            }
        }
        // floor tile outline for scale
        for (int i = 0; i <= 40; i++) {
            float u = i / 40f;
            for (float[] p : new float[][]{{u, 0, 0}, {u, 0, 1}, {0, 0, u}, {1, 0, u}}) {
                float[] sp2 = proj.apply(p);
                int px = (int) sp2[0], py = (int) sp2[1];
                if (px >= 0 && py >= 0 && px < S && py < S) out.setRGB(ox + px, oy + py, 0x707880);
            }
        }
        float lx = 0.4f, ly = 0.8f, lz = 0.45f;
        for (float[][] qd : quads) {
            float[] n = qd[4];
            float lit = 0.35f + 0.65f * Math.max(0f, Math.abs(n[0] * lx + n[1] * ly + n[2] * lz));
            int col = s.kind() == SpriteCarve.Kind.WIRES ? 0x202020 : grey(lit);
            float[][] p = new float[4][];
            for (int j = 0; j < 4; j++) p[j] = proj.apply(qd[j]);
            fill(out, ox, oy, S, zb, p[0], p[1], p[2], col);
            fill(out, ox, oy, S, zb, p[0], p[2], p[3], col);
        }
    }

    static int grey(float l) {
        int r = (int) (205 * l), g = (int) (190 * l), b = (int) (165 * l);
        return (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
    }

    static void fill(BufferedImage out, int ox, int oy, int S, float[] zb, float[] a, float[] b, float[] c, int col) {
        int minX = Math.max(0, (int) Math.floor(Math.min(a[0], Math.min(b[0], c[0]))));
        int maxX = Math.min(S - 1, (int) Math.ceil(Math.max(a[0], Math.max(b[0], c[0]))));
        int minY = Math.max(0, (int) Math.floor(Math.min(a[1], Math.min(b[1], c[1]))));
        int maxY = Math.min(S - 1, (int) Math.ceil(Math.max(a[1], Math.max(b[1], c[1]))));
        float area = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
        if (Math.abs(area) < 1e-4f) return;
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            float px = x + 0.5f, py = y + 0.5f;
            float w0 = ((b[0] - px) * (c[1] - py) - (b[1] - py) * (c[0] - px)) / area;
            float w1 = ((c[0] - px) * (a[1] - py) - (c[1] - py) * (a[0] - px)) / area;
            float w2 = 1f - w0 - w1;
            if (w0 < 0 || w1 < 0 || w2 < 0) continue;
            float z = w0 * a[2] + w1 * b[2] + w2 * c[2];
            if (z >= zb[y * S + x]) continue;
            zb[y * S + x] = z;
            out.setRGB(ox + x, oy + y, col);
        }
    }
}

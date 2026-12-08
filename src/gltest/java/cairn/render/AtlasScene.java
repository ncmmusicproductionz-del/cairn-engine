/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
import cairn.frame.TexInfo;
import cairn.view.CameraRig;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;

/**
 * A synthetic tile atlas drawn in the game's sprite format (128x256 frames, 2x tiles) and a
 * small scene that uses it exactly like WorldScanner does. Viewed from the iso camera the 3D
 * result must look like a correctly assembled 2D iso picture; from other cameras the art
 * should sit on the right surfaces (door hole in the wall, roof on the slopes).
 */
final class AtlasScene {

    static final float T = 128, FW = 128, FH = 256, H = CameraRig.LEVEL_HEIGHT;
    static final int ATLAS = 1024;

    TexInfo floor, wallN, wallW, roof, tree, crate;
    int glTex;

    void upload() {
        BufferedImage img = new BufferedImage(ATLAS, ATLAS, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        drawFloor(g, 0, 0);
        drawWallN(g, 128, 0);
        drawWallW(g, 256, 0);
        drawRoof(g, 384, 0);
        drawTree(g, 512, 0);
        drawCrate(g, 640, 0);
        g.dispose();

        ByteBuffer buf = ByteBuffer.allocateDirect(ATLAS * ATLAS * 4);
        for (int y = 0; y < ATLAS; y++) {
            for (int x = 0; x < ATLAS; x++) {
                int p = img.getRGB(x, y);
                buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
            }
        }
        buf.flip();
        glTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, glTex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, ATLAS, ATLAS, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST); // the game's own state; Cairn overrides with a sampler
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);

        floor = frame(0); wallN = frame(1); wallW = frame(2); roof = frame(3); tree = frame(4); crate = frame(5);
    }

    private TexInfo frame(int i) {
        float s0 = i * FW / ATLAS, t0 = 0, s1 = s0 + FW / ATLAS, t1 = FH / ATLAS;
        return new TexInfo(glTex, s0, t0, s1, t1, 0, 0, FW, FH, FW, FH, T);
    }

    // --- sprite painting helpers (frame-local pixel coords)
    static int px(float u, float v) { return Math.round(FW / 2 + (u - v) * T / 2); }
    static int py(float u, float v, float h) { return Math.round(FH - (2 - u - v) * T / 4 - h * (1.5f * T / H)); }

    private static Polygon poly(int ox, int oy, float[][] pts) {
        Polygon p = new Polygon();
        for (float[] q : pts) p.addPoint(ox + px(q[0], q[1]), oy + py(q[0], q[1], q[2]));
        return p;
    }

    private void drawFloor(Graphics2D g, int ox, int oy) {
        // 4x4 checker inside the diamond
        for (int i = 0; i < 4; i++) for (int j = 0; j < 4; j++) {
            float u0 = i / 4f, u1 = (i + 1) / 4f, v0 = j / 4f, v1 = (j + 1) / 4f;
            g.setColor(((i + j) & 1) == 0 ? new Color(120, 150, 70) : new Color(95, 125, 55));
            g.fillPolygon(poly(ox, oy, new float[][]{{u0, v0, 0}, {u1, v0, 0}, {u1, v1, 0}, {u0, v1, 0}}));
        }
    }

    // The game draws a wall's art a little in front of its tile edge: north walls 1/16 tile south of
    // it, west walls 1/32 tile east (measured on the game's 2x wall sprites). The test art does too.
    static final float WN = 1f / 16f, WW = 1f / 32f;

    private void drawWallN(Graphics2D g, int ox, int oy) {
        g.setColor(new Color(170, 80, 60));
        g.fillPolygon(poly(ox, oy, new float[][]{{0, WN, 0}, {1, WN, 0}, {1, WN, H}, {0, WN, H}}));
        g.setColor(new Color(220, 210, 190));
        g.setStroke(new BasicStroke(2));
        for (int r = 1; r < 8; r++) {   // mortar lines
            float h = r * H / 8;
            g.drawLine(ox + px(0, WN), oy + py(0, WN, h), ox + px(1, WN), oy + py(1, WN, h));
        }
        // door hole: clear to transparent
        g.setComposite(java.awt.AlphaComposite.Clear);
        g.fillPolygon(poly(ox, oy, new float[][]{{0.33f, WN, 0}, {0.67f, WN, 0}, {0.67f, WN, H * 0.8f}, {0.33f, WN, H * 0.8f}}));
        g.setComposite(java.awt.AlphaComposite.SrcOver);
    }

    private void drawWallW(Graphics2D g, int ox, int oy) {
        g.setColor(new Color(150, 140, 120));
        g.fillPolygon(poly(ox, oy, new float[][]{{WW, 0, 0}, {WW, 1, 0}, {WW, 1, H}, {WW, 0, H}}));
        // window: transparent square
        g.setComposite(java.awt.AlphaComposite.Clear);
        g.fillPolygon(poly(ox, oy, new float[][]{{WW, 0.3f, H * 0.35f}, {WW, 0.7f, H * 0.35f}, {WW, 0.7f, H * 0.8f}, {WW, 0.3f, H * 0.8f}}));
        g.setComposite(java.awt.AlphaComposite.SrcOver);
    }

    private void drawRoof(Graphics2D g, int ox, int oy) {
        // Whole frame as roof shingles; projection picks the part each slope needs.
        for (int y = 0; y < FH; y += 8) {
            g.setColor(((y / 8) & 1) == 0 ? new Color(110, 50, 40) : new Color(90, 40, 34));
            g.fillRect(ox, oy + y, (int) FW, 8);
        }
    }

    private void drawTree(Graphics2D g, int ox, int oy) {
        int cx = ox + (int) FW / 2, groundY = oy + (int) (FH - T / 4);
        g.setColor(new Color(90, 60, 35));
        g.fillRect(cx - 5, groundY - 120, 10, 120);
        g.setColor(new Color(50, 110, 45));
        g.fillOval(cx - 55, groundY - 230, 110, 140);
    }

    private void drawCrate(Graphics2D g, int ox, int oy) {
        float h = H * 0.4f, a = 0.2f, b = 0.8f;
        g.setColor(new Color(180, 140, 80));   // top
        g.fillPolygon(poly(ox, oy, new float[][]{{a, a, h}, {b, a, h}, {b, b, h}, {a, b, h}}));
        g.setColor(new Color(150, 110, 60));   // south face
        g.fillPolygon(poly(ox, oy, new float[][]{{a, b, 0}, {b, b, 0}, {b, b, h}, {a, b, h}}));
        g.setColor(new Color(120, 85, 45));    // east face
        g.fillPolygon(poly(ox, oy, new float[][]{{b, a, 0}, {b, b, 0}, {b, b, h}, {b, a, h}}));
    }

    /** House 6x5 with a door (north wall art) and window (west wall art), gable roof rising north/south. */
    StaticBatch build(List<cairn.frame.BoundObject> bound) {
        GeometryBuilder g = new GeometryBuilder(H);
        g.light(1, 1, 1).color(1, 1, 1);
        for (int y = -10; y <= 16; y++) for (int x = -12; x <= 16; x++) {
            g.project(floor, x, y, 0);
            g.horizontal(x, y, x + 1, y + 1, 0.002f, true);
        }
        // walls: north edges at y=0 and y=5 (x 0..5), west edges at x=0 and x=6 (y 0..4)
        for (int x = 0; x < 6; x++) {
            g.project(wallN, x, 0, 0);
            g.edgeN(x, x + 1, 0, 0, H, 0.03f, 1, 1, 1, 1, 1, 1);
            g.project(wallN, x, 5, 0);
            g.edgeN(x, x + 1, 5, 0, H, 0.03f, 1, 1, 1, 1, 1, 1);
        }
        for (int y = 0; y < 5; y++) {
            g.project(wallW, 0, y, 0);
            g.edgeW(y, y + 1, 0, 0, H, 0.03f, 1, 1, 1, 1, 1, 1);
            g.project(wallW, 6, y, 0);
            g.edgeW(y, y + 1, 6, 0, H, 0.03f, 1, 1, 1, 1, 1, 1);
        }
        // roof on level 1: rows y=0..4; B at edges, M, T at middle (rises toward y=2)
        int[] rank = {0, 1, 2, 1, 0};
        for (int y = 0; y < 5; y++) for (int x = 0; x < 6; x++) {
            int r = rank[y];
            float lo = r / 3f * H, hi = (r + 1) / 3f * H, b = H;
            g.project(roof, x, y, b);
            if (y == 2) { // ridge, as WorldScanner draws it
                g.slope(x, y, x + 1, y + 0.5f, b + lo, b + lo, b + hi, b + hi);
                g.slope(x, y + 0.5f, x + 1, y + 1, b + hi, b + hi, b + lo, b + lo);
                continue;
            }
            boolean risesSouth = y < 2;
            float hn = risesSouth ? lo : hi, hs = risesSouth ? hi : lo;
            g.slope(x, y, x + 1, y + 1, b + hn, b + hn, b + hs, b + hs);
        }
        // crates (volumes) and a tree (billboard), as WorldScanner draws them
        for (int[] c : new int[][]{{8, 2}, {9, 2}, {8, 3}}) {
            g.project(crate, c[0], c[1], 0);
            g.box(c[0] + 0.5f, 0, c[1] + 0.5f, 0.5f, crate.contentHeight(H), 0.5f, 0, false);
        }
        treeBillboard(g, -3, 4);
        treeBillboard(g, -4, 1);
        return g.build(7, bound, 3f, 7f, 22);
    }

    private void treeBillboard(GeometryBuilder g, int x, int y) {
        TexInfo t = tree;
        float cx = x + 0.5f, cz = y + 0.5f;
        float half = t.wOrig() * (float) Math.sqrt(2) / (2f * t.tilePx());
        float centrePy = t.hOrig() - t.tilePx() * 0.25f;
        float top = (centrePy - t.offY()) / t.pxPerHeight(H);
        float k = (float) (1 / Math.sqrt(2));
        float u0 = t.s(0), u1 = t.s(t.wOrig()), v0 = t.t(centrePy), v1 = t.t(t.offY());
        g.texture(t);
        g.quadUV(cx - half * k, 0, cz + half * k, u0, v0, cx + half * k, 0, cz - half * k, u1, v0,
                cx + half * k, top, cz - half * k, u1, v1, cx - half * k, top, cz + half * k, u0, v1, k, 0, k);
        g.quadUV(cx - half * k, 0, cz - half * k, u0, v0, cx + half * k, 0, cz + half * k, u1, v0,
                cx + half * k, top, cz + half * k, u1, v1, cx - half * k, top, cz - half * k, u0, v1, k, 0, -k);
    }
}

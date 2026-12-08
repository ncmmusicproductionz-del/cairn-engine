/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

/**
 * A tree's crown with volume, from the game's leaf picture. The two crossed planes on the iso
 * diagonals (WorldScanner.billboard) keep the iso view exactly the game's; this adds two more
 * upright planes between them (four, 45 degrees apart: round from every side) and two leaf
 * layers lying across the crown (from above it reads as a canopy instead of a thin X).
 */
public final class TreeCrown {

    private TreeCrown() {}

    /** Adds the crown of the leaf picture t standing on tile (x, y) at height base, in the builder's current layer. */
    public static void add(GeometryBuilder geo, TexInfo t, int x, int y, float base, float H) {
        float cx = x + 0.5f, cz = y + 0.5f;
        float half = t.wOrig() * (float) Math.sqrt(2) / (2f * t.tilePx());
        float topPy = Math.min(t.offY(), t.hOrig());
        float centrePy = t.hOrig() - t.tilePx() * 0.25f;
        float pxH = t.pxPerHeight(H);
        float top = (centrePy - topPy) / pxH;
        if (top < 0.6f) return;
        float u0 = t.s(0), u1 = t.s(t.wOrig()), v0 = t.t(centrePy), v1 = t.t(topPy);
        geo.texture(t);
        // upright planes along x and along z (the iso planes run along the diagonals)
        float h2 = half * 0.86f;
        geo.quadUV(cx - h2, base, cz, u0, v0, cx + h2, base, cz, u1, v0, cx + h2, base + top, cz, u1, v1, cx - h2, base + top, cz, u0, v1, 0, 0, 1);
        geo.quadUV(cx, base, cz - h2, u0, v0, cx, base, cz + h2, u1, v0, cx, base + top, cz + h2, u1, v1, cx, base + top, cz - h2, u0, v1, 1, 0, 0);
        // leaf layers across the crown: the picture's leafy middle, turned so the two layers differ
        float cTop = t.offY(), cBot = t.offY() + t.h();
        float cw = t.w() * (float) Math.sqrt(2) / (2f * t.tilePx()) * 0.5f;   // well inside the crown: no plate edges sticking out
        float lu0 = t.s(t.offX() + t.w() * 0.12f), lu1 = t.s(t.offX() + t.w() * 0.88f);
        float lv0 = t.t(cTop + t.h() * 0.15f), lv1 = t.t(cTop + t.h() * 0.6f);
        for (int k = 0; k < 2; k++) {
            float py = cTop + (cBot - cTop) * (k == 0 ? 0.5f : 0.32f);
            float yy = base + (centrePy - py) / pxH;
            float r = cw * (k == 0 ? 1f : 0.7f);
            double a = (k == 0 ? 0.2 : 1.0) + ((x * 13 + y * 7) & 3) * 0.4;
            float ex = (float) Math.cos(a) * r, ez = (float) Math.sin(a) * r;
            // corners of a square turned by a, slightly domed toward the middle
            geo.quadUV(cx - ex + ez, yy - 0.06f, cz - ez - ex, lu0, lv0,
                    cx + ex + ez, yy - 0.06f, cz + ez - ex, lu1, lv0,
                    cx + ex - ez, yy - 0.06f, cz + ez + ex, lu1, lv1,
                    cx - ex - ez, yy - 0.06f, cz - ez + ex, lu0, lv1, 0, 1, 0);
        }
    }
}

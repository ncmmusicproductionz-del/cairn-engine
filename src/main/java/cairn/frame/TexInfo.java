/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.frame;

/**
 * Where one game sprite frame lives in a GL texture atlas, captured on the main thread.
 *
 * Game sprites are trimmed: the opaque {@code w x h} pixel region sits at
 * ({@code offX}, {@code offY}) inside a full {@code wOrig x hOrig} frame. The frame's
 * bottom-centre is drawn at the tile's south corner, and one tile is {@code tilePx} pixels wide.
 *
 * @param glId GL texture name of the atlas page (0 = untextured)
 */
public record TexInfo(int glId, float s0, float t0, float s1, float t1,
                      float offX, float offY, float w, float h, float wOrig, float hOrig, float tilePx) {

    public static final TexInfo NONE = new TexInfo(0, 0, 0, 1, 1, 0, 0, 1, 1, 1, 1, 1);

    /** Pixels per render unit of height (one level = 1.5 tile widths on screen). */
    public float pxPerHeight(float levelHeight) { return 1.5f * tilePx / levelHeight; }

    /** Frame pixel x of a point at tile-local (u, v). */
    public float px(float u, float v) {
        return wOrig * 0.5f + (u - v) * tilePx * 0.5f;
    }

    /** Frame pixel y of a point at tile-local (u, v) and height hUnits above the tile's floor. */
    public float py(float u, float v, float hUnits, float levelHeight) {
        return hOrig - (2f - u - v) * tilePx * 0.25f - hUnits * pxPerHeight(levelHeight);
    }

    /** Atlas s for a frame pixel x. */
    public float s(float framePx) { return s0 + (framePx - offX) / w * (s1 - s0); }

    /** Atlas t for a frame pixel y. */
    public float t(float framePy) { return t0 + (framePy - offY) / h * (t1 - t0); }

    /**
     * Height (render units) of the tallest opaque pixel, measured at the tile's north corner,
     * i.e. how tall a box must be for its iso projection to cover the whole sprite.
     */
    public float contentHeight(float levelHeight) {
        float northCornerPy = hOrig - tilePx * 0.5f;
        return Math.max(0f, (northCornerPy - offY) / pxPerHeight(levelHeight));
    }

    /** Frame pixel y of the lowest opaque row. */
    public float contentBottom() { return offY + h; }
}

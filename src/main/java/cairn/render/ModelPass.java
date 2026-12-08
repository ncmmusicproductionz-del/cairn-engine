/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import org.joml.Matrix4f;

/**
 * The window between Cairn's two frame phases in which the game's own 3D models (characters,
 * zombies, vehicles, items on the ground) are drawn into Cairn's picture with Cairn's camera.
 * Written by the renderer, read by the model bridge; render thread only.
 */
public final class ModelPass {

    private ModelPass() {}

    /** True between {@link CairnRenderer#begin} and {@link CairnRenderer#end}. */
    public static boolean open;
    /** Cairn's framebuffer for this frame, and the game's world framebuffer it replaces. */
    public static int fbo, gameFbo;
    public static int width, height;
    /** Cairn's camera (render space: x east, y up, z south). */
    public static final Matrix4f view = new Matrix4f(), proj = new Matrix4f();
    /** First person: the model standing here is the player's own body and is not drawn. */
    public static float hideX = Float.NaN, hideY, hideZ;

    /** Ground positions (game x, y) of the models drawn this frame: their stand-in boxes are skipped. */
    public static float[] drawn = new float[2 * 1024];
    public static int drawnCount;

    /** Counts frames, so the bridge can drop state left over from a frame the game aborted. */
    public static int frame;

    static void reset() {
        open = false;
        drawnCount = 0;
        frame++;
    }

    public static void recordDrawn(float x, float y) {
        if (drawnCount * 2 + 2 > drawn.length) return;
        drawn[drawnCount * 2] = x;
        drawn[drawnCount * 2 + 1] = y;
        drawnCount++;
    }

    static boolean wasDrawnNear(float x, float y, float r) {
        float r2 = r * r;
        for (int i = 0; i < drawnCount; i++) {
            float dx = drawn[i * 2] - x, dy = drawn[i * 2 + 1] - y;
            if (dx * dx + dy * dy < r2) return true;
        }
        return false;
    }
}

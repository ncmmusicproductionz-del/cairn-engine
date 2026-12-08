/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

/** Frames per second of Cairn's 3D view, counted on the render thread. */
public final class FrameRate {

    private static long windowStart;
    private static int frames;
    private static volatile int fps;
    private static long lastDrawn;
    private static volatile float frameMs;
    private static volatile float gpuMs;
    private static final int[] queries = new int[3];
    private static int querySlot;
    private static boolean queryOpen;
    private static boolean[] queryUsed = new boolean[3];

    /** How long the last frame took, start to start (ms). */
    public static float frameMs() { return frameMs; }

    /** The graphics card's time for Cairn's last finished frame (ms), a few frames late. */
    public static float gpuMs() { return gpuMs; }

    static void gpuBegin() {
        if (queryOpen) return;
        if (queries[0] == 0) org.lwjgl.opengl.GL15.glGenQueries(queries);
        int q = queries[querySlot];
        int oldest = queries[(querySlot + 1) % 3];
        if (queryUsed[(querySlot + 1) % 3] && org.lwjgl.opengl.GL15.glGetQueryObjecti(oldest, org.lwjgl.opengl.GL15.GL_QUERY_RESULT_AVAILABLE) != 0) {
            gpuMs = org.lwjgl.opengl.GL33.glGetQueryObjecti64(oldest, org.lwjgl.opengl.GL15.GL_QUERY_RESULT) / 1e6f;
        }
        org.lwjgl.opengl.GL15.glBeginQuery(org.lwjgl.opengl.GL33.GL_TIME_ELAPSED, q);
        queryOpen = true;
    }

    static void gpuEnd() {
        if (!queryOpen) return;
        org.lwjgl.opengl.GL15.glEndQuery(org.lwjgl.opengl.GL33.GL_TIME_ELAPSED);
        queryOpen = false;
        queryUsed[querySlot] = true;
        querySlot = (querySlot + 1) % 3;
    }

    private FrameRate() {}

    static void frameDrawn() {
        long now = System.nanoTime();
        if (lastDrawn != 0) frameMs = (now - lastDrawn) / 1e6f;
        lastDrawn = now;
        if (windowStart == 0) windowStart = now;
        frames++;
        if (now - windowStart >= 1_000_000_000L) {
            fps = Math.round(frames * 1e9f / (now - windowStart));
            frames = 0;
            windowStart = now;
        }
    }

    public static int fps() { return fps; }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render.ext;

import atomics.arf.Arf;
import atomics.shaders.AtomicShaders;
import cairn.render.RenderStatus;

import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL33.GL_TIMESTAMP;
import static org.lwjgl.opengl.GL33.glGetQueryObjectui64;
import static org.lwjgl.opengl.GL33.glQueryCounter;

/**
 * Keeps ARF from overloading the GPU. Measures how long ARF's post-processing takes on the GPU
 * (timestamp queries, read a few frames later so nothing stalls). When a pack is too heavy for
 * the card it steps down: first screen-space reflections and volumetric light go off, then, if
 * it is still far too slow, the shader pack is switched off. A GPU that takes seconds per frame
 * makes Windows reset the driver, which crashes the game, so this reacts well before that.
 */
public final class ArfGuard {

    private static final int RING = 4;
    /** GPU milliseconds for ARF's passes that count as too heavy (averaged). */
    private static final float HEAVY_MS = 45f;
    /** A single frame this slow steps down at once. */
    private static final float SPIKE_MS = 400f;

    private final int[] begin = new int[RING], end = new int[RING];
    private final boolean[] pending = new boolean[RING];
    private int slot;
    private float avgMs = -1f;
    private int heavyFrames;
    private int step;   // 0 = as configured, 1 = SSR + volumetrics off, 2 = ARF off
    private boolean failed;

    public float averageMs() { return avgMs; }

    /** Render thread, just before ARF's post-processing. */
    public void begin() {
        if (failed) return;
        try {
            if (begin[0] == 0) {
                for (int i = 0; i < RING; i++) { begin[i] = glGenQueries(); end[i] = glGenQueries(); }
            }
            collect();
            if (pending[slot]) return; // still waiting for an old result; skip measuring this frame
            glQueryCounter(begin[slot], GL_TIMESTAMP);
        } catch (Throwable t) {
            failed = true;
        }
    }

    /** Render thread, right after ARF's post-processing. */
    public void end() {
        if (failed || begin[0] == 0 || pending[slot]) return;
        try {
            glQueryCounter(end[slot], GL_TIMESTAMP);
            pending[slot] = true;
            slot = (slot + 1) % RING;
        } catch (Throwable t) {
            failed = true;
        }
    }

    private void collect() {
        for (int i = 0; i < RING; i++) {
            if (!pending[i]) continue;
            if (glGetQueryObjecti(end[i], GL_QUERY_RESULT_AVAILABLE) == 0) continue;
            long t0 = glGetQueryObjectui64(begin[i], GL_QUERY_RESULT);
            long t1 = glGetQueryObjectui64(end[i], GL_QUERY_RESULT);
            pending[i] = false;
            float ms = (t1 - t0) / 1e6f;
            if (ms < 0 || ms > 60000) continue;
            avgMs = avgMs < 0 ? ms : avgMs * 0.9f + ms * 0.1f;
            judge(ms);
        }
    }

    private void judge(float ms) {
        if (ms > SPIKE_MS) heavyFrames += 30;
        else if (avgMs > HEAVY_MS) heavyFrames++;
        else heavyFrames = Math.max(0, heavyFrames - 1);
        if (heavyFrames < 30) return;
        heavyFrames = 0;
        avgMs = -1f;
        if (step == 0 && (Arf.ssr || Arf.volumetrics)) {
            step = 1;
            Arf.ssr = false;
            Arf.volumetrics = false;
            RenderStatus.log("ARF is too heavy for this GPU (" + Math.round(ms) + " ms): reflections and volumetric light turned off");
        } else {
            step = 2;
            AtomicShaders.setEnabled(false);
            atomics.arf.ArfRuntime.reload();
            RenderStatus.log("ARF shader pack still too heavy (" + Math.round(ms) + " ms per frame): shader pack turned off. Pick a lighter pack or lower Render scale in the ARF window.");
        }
    }

    /** A new pack or new settings: measure again from scratch. */
    public void reset() {
        step = 0;
        heavyFrames = 0;
        avgMs = -1f;
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.frame.FrameSnapshot;
import cairn.frame.StaticBatch;
import cairn.view.CameraState;

import java.nio.file.Path;

/** GlSmokeTest's helpers for tests in other packages. */
public final class GlSmokeTestAccess {
    private GlSmokeTestAccess() {}
    public static void check(String what, boolean ok) { GlSmokeTest.check(what, ok, null); }
    public static int passed() { return GlSmokeTest.passed; }
    public static int failed() { return GlSmokeTest.failed; }
    public static void tweak(java.util.function.Consumer<FrameSnapshot> t) { GlSmokeTest.tweak = t; }
    public static void write(Path file, int fbo, int w, int h) throws Exception { GlSmokeTest.write(file, fbo, w, h); }
    public static void frame(CairnRenderer r, StaticBatch s, CameraState cam, int w, int h, int fbo) throws Exception {
        GlSmokeTest.renderFrame(r, s, cam, cam, 1f, -60f, -60f, 0f, 1f, w, h, fbo, null);
    }
}

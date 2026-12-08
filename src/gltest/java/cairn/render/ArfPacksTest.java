/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.swap.SwapService;
import cairn.frame.FrameSnapshot;
import cairn.frame.StaticBatch;
import cairn.render.gl.GlBackend;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import cairn.view.ViewMode;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Every bundled ARF shader pack compiles and runs on Cairn's world, in third person and in the
 * 3D iso view, in dry, wet and snowy weather: ARF says it is on with no error, and the picture is
 * a picture (not the clear colour, not black, not blown out). Writes one PNG per pack and view.
 *
 * Usage: ArfPacksTest <outDir> [pack,pack,...]   (default: every bundled pack)
 */
public final class ArfPacksTest {
    static int passed, failed;

    static void check(String what, boolean ok, Object detail) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + what + (ok || detail == null ? "" : "  -> " + detail));
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        Files.createDirectories(out);
        String[] packs = args.length > 1 ? args[1].split(",") : bundled();
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "cairn-arf", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = WaterTest.W, Hh = WaterTest.Hh;
        int fbo = glGenFramebuffers(), tex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, tex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, Hh, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, tex, 0);
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();
        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        assets.install(List.of());
        CairnRenderer r = new CairnRenderer(assets, new SwapService(assets));
        StaticBatch world = WaterTest.scene();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f * 2.2f;
        CameraRig rig = new CameraRig();
        CameraState third = rig.pose(ViewMode.THIRD, 10, 12, 0, 0, -1, orthoHalf, 22, 0.016f);
        rig.setIsoYaw((float) (Math.PI / 2));
        CameraState iso = rig.pose(ViewMode.ISO, 10, 10, 0, 0, -1, orthoHalf, 22, 0.016f);

        for (String p : packs) {
            atomics.shaders.AtomicShaders.setEnabled(true);
            atomics.shaders.AtomicShaders.select(p);
            atomics.arf.ArfRuntime.reload();
            String[][] runs = {{"third", "dry"}, {"iso", "dry"}, {"iso", "wet"}, {"third", "snow"}};
            for (String[] run : runs) {
                CameraState cam = run[0].equals("iso") ? iso : third;
                float wet = run[1].equals("wet") ? 1f : 0f, snow = run[1].equals("snow") ? 1f : 0f;
                int[] px = null;
                for (int f = 0; f < 4; f++) {
                    FrameSnapshot s = WaterTest.snap(world, cam, false, wet, snow, 1f + f * 0.016f);
                    s.snow = snow;
                    s.extras = true;
                    px = WaterTest.frame(r, s, fbo, out, f == 3 ? (p.toLowerCase() + "_" + run[0] + "_" + run[1]) : null);
                }
                String what = p + " " + run[0] + " " + run[1];
                String status = atomics.arf.Arf.status(), err = atomics.arf.ArfRuntime.lastError();
                check(what + ": ARF is on with no error", status.startsWith("on") && (err == null || err.isEmpty()), status + " | " + err);
                long sum = 0;
                int magenta = 0, n = 0;
                for (int i = 0; i < px.length; i += 7) {
                    int c = px[i], R = (c >> 16) & 255, G = (c >> 8) & 255, B = c & 255;
                    if (R > 245 && B > 245 && G < 10) magenta++;
                    sum += (R + G + B) / 3;
                    n++;
                }
                float mean = sum / (float) n;
                check(what + ": the frame is drawn (" + magenta + " clear pixels of " + n + ")", magenta < n / 50, magenta);
                check(what + ": a picture, not black or blown out (mean " + String.format("%.0f", mean) + ")", mean > 18 && mean < 240, mean);
            }
        }
        atomics.shaders.AtomicShaders.setEnabled(false);
        check("renderer still enabled", !RenderStatus.isDisabled(), RenderStatus.reason());
        System.out.println(passed + " passed, " + failed + " failed");
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static String[] bundled() throws Exception {
        try (var in = ArfPacksTest.class.getResourceAsStream("/arf/bundled/index.txt")) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).lines()
                    .map(l -> l.contains("/") ? l.substring(0, l.indexOf('/')) : "").filter(s -> !s.isEmpty()).distinct().toArray(String[]::new);
        }
    }
}

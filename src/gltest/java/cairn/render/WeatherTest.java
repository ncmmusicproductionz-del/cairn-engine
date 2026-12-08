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

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING;
import static org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM;
import static org.lwjgl.opengl.GL30.*;

/**
 * Cairn 1.10's weather and lights, in the test house scene (game art):
 *  - rain falls (drops drawn, the picture changes, the drops move from frame to frame);
 *  - wet ground is darker, with reflections;
 *  - the rain cover: no drops at all where everything is roofed over;
 *  - snow falls and settles on the roof;
 *  - a flashlight cone lights the ground at night only inside its cone;
 *  - 3D off releases it all, 3D on draws it all again; no GL errors; the game's state restored.
 *
 * Usage: WeatherTest <atlasDir> <outDir>
 */
public final class WeatherTest {
    static int passed, failed;
    static final float H = CameraRig.LEVEL_HEIGHT;
    static int W = 960, Hh = 540, gameFbo;
    static CairnRenderer r;
    static StaticBatch world;

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[1]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(640, 360, "cairn-weather", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        gameFbo = glGenFramebuffers();
        int gameTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, Hh, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gameTex, 0);
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();
        FlickerTest.loadAtlas(Path.of(args[0]));

        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        r = new CairnRenderer(assets, new SwapService(assets));
        world = FlickerTest.build(301);
        // the rain cover the scanner would record: the house (x 2..9, y 2..7) roofed at its roof's
        // base, the ground everywhere else
        int n = 2 * 22 + 1;
        world.cover = new float[n * n];
        world.coverX0 = 6 - 22;
        world.coverZ0 = 12 - 22;
        world.coverN = n;
        for (int j = 0; j < n; j++) for (int i = 0; i < n; i++) {
            int x = world.coverX0 + i, y = world.coverZ0 + j;
            world.cover[j * n + i] = (x >= 2 && x < 10 && y >= 2 && y < 8) ? 2 * H : 0f;
        }

        // ---- rain, iso view
        int[] dry = frame(iso(), 0, 0, 0, 0, 1f, 3f, 0, out, "w_dry");
        int dryDrawn = r.weatherDrawn();
        check("dry: nothing falls", dryDrawn == 0, dryDrawn);
        int[] wetNoRain = frame(iso(), 0, 0, 1f, 0, 1f, 3f, 0, out, "w_wet");
        check("wet ground is darker than dry ground", meanLuma(wetNoRain, region(0.15f, 0.75f, 0.55f, 0.95f)) < meanLuma(dry, region(0.15f, 0.75f, 0.55f, 0.95f)) - 3,
                meanLuma(wetNoRain, region(0.15f, 0.75f, 0.55f, 0.95f)) + " vs " + meanLuma(dry, region(0.15f, 0.75f, 0.55f, 0.95f)));
        int[] rain1 = frame(iso(), 1f, 0, 1f, 0, 1f, 3f, 0, out, "w_rain");
        int drops = r.weatherDrawn();
        check("rain: drops drawn", drops > 1000, drops);
        int[] rain2 = frame(iso(), 1f, 0, 1f, 0, 1f, 3.2f, 0, out, "w_rain_later");
        check("rain changes the picture", diff(rain1, wetNoRain) > W * Hh / 200, diff(rain1, wetNoRain));
        check("the drops fall (frame to frame)", diff(rain1, rain2) > W * Hh / 400, diff(rain1, rain2));

        // ---- the cover: roof over everything = not a single drop shows
        float[] keep = world.cover;
        float[] all = new float[keep.length];
        java.util.Arrays.fill(all, 100f);
        world.cover = all;
        StaticBatch saved = world;
        world = withCover(saved, all);
        int[] covered = frame(iso(), 1f, 0, 1f, 0, 1f, 3f, 0, out, "w_covered");
        check("roofed over: no rain shows at all", diff(covered, frame(iso(), 0, 0, 1f, 0, 1f, 3f, 0, null, null)) == 0,
                diff(covered, frame(iso(), 0, 0, 1f, 0, 1f, 3f, 0, null, null)));
        world = saved;
        world.cover = keep;

        // ---- third person in the rain (streaks along the fall), and snow
        frame(third(), 1f, 0, 1f, 0, 1f, 3f, 0, out, "w_rain_third");
        check("third person: drops drawn", r.weatherDrawn() > 1000, r.weatherDrawn());
        int[] snowNone = frame(wide(), 0, 0, 0, 0, 0.8f, 3f, 0, out, "w_wide");
        int[] snow = frame(wide(), 0, 1f, 0, 1f, 0.8f, 3f, 0, out, "w_snow");
        check("snow: flakes drawn", r.weatherDrawn() > 1000, r.weatherDrawn());
        float roofBefore = meanLuma(snowNone, roofRegion()), roofAfter = meanLuma(snow, roofRegion());
        check("snow settles on the roof (it gets lighter)", roofAfter > roofBefore + 8, roofBefore + " -> " + roofAfter);
        frame(third(), 0, 1f, 0, 1f, 0.8f, 3f, 0, out, "w_snow_third");

        // ---- a flashlight at night: lights its cone, not behind it
        int[] dark = frame(third(), 0, 0, 0, 0, 0f, 3f, 0, out, "w_night");
        int[] torch = frame(third(), 0, 0, 0, 0, 0f, 3f, 1, out, "w_night_torch");
        long brighter = 0, total = 0;
        for (int i = 0; i < dark.length; i++) { int d = luma(torch[i]) - luma(dark[i]); total++; if (d > 6) brighter++; }
        check("flashlight: a patch of the view gets lighter", brighter > total / 100, brighter);
        check("flashlight: but not the whole view", brighter < total / 2, brighter);
        frame(iso(), 1f, 0, 1f, 0, 0f, 3f, 2, out, "w_night_rain_headlights");

        check("no GL errors", glGetError() == GL_NO_ERROR, null);
        check("game state restored", glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) == gameFbo && glGetInteger(GL_CURRENT_PROGRAM) == 0
                && glGetInteger(GL_ARRAY_BUFFER_BINDING) == 0, null);

        // ---- 3D off and on again
        r.releaseGpu();
        int[] again = frame(iso(), 1f, 0, 1f, 0, 1f, 3f, 0, out, "w_again");
        check("after 3D off/on: rain drawn again", r.weatherDrawn() > 1000, r.weatherDrawn());
        check("after 3D off/on: same picture", diff(again, rain1) < W * Hh / 1000, diff(again, rain1));
        check("still no GL errors", glGetError() == GL_NO_ERROR, null);
        check("renderer still enabled", !RenderStatus.isDisabled(), RenderStatus.reason());

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static StaticBatch withCover(StaticBatch b, float[] cover) {
        // same world, new version (so the cover is uploaded again)
        StaticBatch c = new StaticBatch(b.version + 1000, b.vertices, b.vertexCount, b.sections, b.bound, b.centerX, b.centerZ, b.radius);
        c.cover = cover;
        c.coverX0 = b.coverX0; c.coverZ0 = b.coverZ0; c.coverN = b.coverN;
        c.lamps = b.lamps; c.lampCount = b.lampCount;
        return c;
    }

    static CameraState iso() {
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        return new CameraRig().pose(ViewMode.ISO, 6, 9, 0, 0, -1, orthoHalf, 22, 0.016f);
    }

    /** The whole house, roof and all. */
    static CameraState wide() {
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f * 2.4f;
        return new CameraRig().pose(ViewMode.ISO, 6, 6, 0, 0, -1, orthoHalf, 22, 0.016f);
    }

    static CameraState third() {
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        return new CameraRig().pose(ViewMode.THIRD, 6, 12, 0, 0, -1, orthoHalf, 22, 0.016f);
    }

    /**
     * One finished frame. {@code spot}: 0 none, 1 a flashlight held by someone at (6, 12) facing
     * north, 2 a car's two headlights at (11, 14) facing west.
     */
    static int[] frame(CameraState cam, float rain, float snow, float wet, float snowCover, float day, float time, int spot,
                       Path out, String name) throws Exception {
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glViewport(0, 0, W, Hh);
        glClearColor(1, 0, 1, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        glEnable(GL_BLEND);
        glDisable(GL_DEPTH_TEST);
        GlSmokeTest.glUseProgram0();
        glBindVertexArray(0);
        FrameSnapshot s = new FrameSnapshot();
        s.camFrom = cam; s.camTo = cam; s.camBlend = 1f;
        s.statics = world;
        GlSmokeTest.sun(s, 0.45f, 0.62f, 0.35f);
        s.daylight = day;
        float k = 0.06f + 0.94f * day;
        s.sky[0] = 0.32f * k; s.sky[1] = 0.46f * k; s.sky[2] = 0.72f * k;
        s.fogStart = 18; s.fogEnd = 26f;
        GlSmokeTest.preset(s, 2);
        s.temporalAA = false;
        s.rain = rain; s.snow = snow; s.wetness = wet; s.snowCover = snowCover;
        s.time = time;
        s.windX = 1.2f; s.windZ = 0.4f;
        s.weatherX = 6; s.weatherY = 0; s.weatherZ = 10;
        s.particleBudget = 6000;
        if (spot == 1) s.addSpot(6f, 1.25f, 12f, 16f, 0f, -0.18f, -1f, 0.88f, 1.4f, 1.33f, 1.15f, 0.95f);
        if (spot == 2) {
            s.addSpot(10.4f, 0.7f, 13.6f, 20f, -1f, -0.07f, 0f, 0.86f, 1.6f, 1.5f, 1.4f, 0.95f);
            s.addSpot(10.4f, 0.7f, 14.4f, 20f, -1f, -0.07f, 0f, 0.86f, 1.6f, 1.5f, 1.4f, 0.95f);
        }
        r.render(s);
        int[] px = FlickerTest.read(gameFbo, W, Hh);
        if (out != null && name != null)
            javax.imageio.ImageIO.write(FlickerTest.toImage(px, W, Hh), "png", out.resolve(name + ".png").toFile());
        return px;
    }

    static int[] region(float x0, float x1, float y0, float y1) {
        return new int[]{(int) (x0 * W), (int) (x1 * W), (int) (y0 * Hh), (int) (y1 * Hh)};
    }

    /** Where the house's roof is in the iso picture (found from the picture: its top middle part). */
    static int[] roofRegion() { return region(0.30f, 0.55f, 0.05f, 0.35f); }

    static float meanLuma(int[] px, int[] r) {
        long sum = 0, n = 0;
        for (int y = r[2]; y < r[3]; y++) for (int x = r[0]; x < r[1]; x++) { sum += luma(px[y * W + x]); n++; }
        return n == 0 ? 0 : (float) sum / n;
    }

    static long diff(int[] a, int[] b) {
        long d = 0;
        for (int i = 0; i < a.length; i++) if (Math.abs(luma(a[i]) - luma(b[i])) > 3) d++;
        return d;
    }

    static int luma(int c) { return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8; }

    static void check(String name, boolean ok, Object detail) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok || detail == null ? "" : " (" + detail + ")"));
    }
}

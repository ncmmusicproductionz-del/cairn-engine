/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.swap.SwapService;
import cairn.frame.FrameSnapshot;
import cairn.frame.GeometryBuilder;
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
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Water and the weather on the world, in Cairn's look and the vanilla look, in the iso view at
 * every turn and in perspective: a pond (tagged water) beside a street, a pitched roof shape and
 * a wall. Water must move over time and mirror the sky; wet streets must darken; snow must settle
 * on the roof in both looks, and stay off the street.
 */
public final class WaterTest {

    static final int W = 960, Hh = 540;
    static int passed, failed;

    static void check(String what, boolean ok, Object detail) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + what + (ok || detail == null ? "" : "  -> " + detail));
    }

    static StaticBatch scene() {
        float H = CameraRig.LEVEL_HEIGHT;
        GeometryBuilder g = new GeometryBuilder(H);
        for (int z = 0; z < 20; z++) for (int x = 0; x < 20; x++) {
            boolean pond = x >= 2 && x < 9 && z >= 2 && z < 9;
            boolean street = x >= 11 && x < 14;
            g.untextured().light(1, 1, 1);
            if (pond) g.color(0.17f, 0.32f, 0.42f).material(GeometryBuilder.MAT_WATER);
            else if (street) g.color(0.32f, 0.32f, 0.33f);
            else g.color(0.34f, 0.45f, 0.22f);
            g.horizontal(x, z, x + 1, z + 1, 0f, true);
            g.material(0);
        }
        // a pitched roof over a 4 x 4 house at (15..19, 3..7), its ridge along x
        g.untextured().color(0.45f, 0.22f, 0.18f).light(1, 1, 1);
        g.slope(15, 3, 19, 5, H, H, H + 1.3f, H + 1.3f);
        g.slope(15, 5, 19, 7, H + 1.3f, H + 1.3f, H, H);
        g.color(0.7f, 0.68f, 0.62f);
        for (int x = 15; x < 19; x++) g.edgeN(x, x + 1, 7, 0f, H, 0.04f, 1, 1, 1, 1, 1, 1);
        return g.build(9001, new ArrayList<>(), 10, 10, 20);
    }

    static FrameSnapshot snap(StaticBatch world, CameraState cam, boolean vanilla, float wet, float snow, float time) {
        FrameSnapshot s = new FrameSnapshot();
        s.camFrom = cam; s.camTo = cam; s.camBlend = 1f;
        s.statics = world;
        GlSmokeTest.sun(s, 0.45f, 0.62f, 0.35f);
        s.daylight = 1f;
        s.sky[0] = 0.32f; s.sky[1] = 0.46f; s.sky[2] = 0.72f;
        s.fogStart = 60; s.fogEnd = 80f;
        GlSmokeTest.preset(s, 2);
        s.temporalAA = false;
        s.vanilla = vanilla;
        s.rain = wet > 0 ? 0.8f : 0f; s.snow = 0f;
        s.wetness = wet; s.snowCover = snow;
        s.time = time;
        s.weatherFx = true;
        s.particleBudget = 0;    // the surfaces only, no falling drops in the picture
        s.weatherX = 10; s.weatherY = 0; s.weatherZ = 10;
        return s;
    }

    static int[] frame(CairnRenderer r, FrameSnapshot s, int fbo, Path out, String name) throws Exception {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, W, Hh);
        glClearColor(1, 0, 1, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        GlSmokeTest.glUseProgram0();
        glBindVertexArray(0);
        r.render(s);
        try {
            java.lang.reflect.Field f = CairnRenderer.class.getDeclaredField("viewProj");
            f.setAccessible(true);
            lastVp = new org.joml.Matrix4f((org.joml.Matrix4f) f.get(r));
        } catch (ReflectiveOperationException e) { throw new RuntimeException(e); }
        int[] px = FlickerTest.read(fbo, W, Hh);
        if (name != null) javax.imageio.ImageIO.write(FlickerTest.toImage(px, W, Hh), "png", out.resolve(name + ".png").toFile());
        return px;
    }

    /** Average colour of the pixels nearest a world point (projected with the frame's camera). */
    static org.joml.Matrix4f lastVp = new org.joml.Matrix4f();

    static float[] at(int[] px, CameraState cam, float wx, float wy, float wz) {
        org.joml.Matrix4f vp = lastVp;
        org.joml.Vector4f p = new org.joml.Vector4f(wx, wy, wz, 1f);
        vp.transform(p);
        int sx = (int) ((p.x / p.w * 0.5f + 0.5f) * W), sy = (int) ((1f - (p.y / p.w * 0.5f + 0.5f)) * Hh);
        float[] sum = new float[3];
        int n = 0;
        for (int y = sy - 3; y <= sy + 3; y++) for (int x = sx - 3; x <= sx + 3; x++) {
            if (x < 0 || y < 0 || x >= W || y >= Hh) continue;
            int c = px[y * W + x];
            sum[0] += (c >> 16) & 255; sum[1] += (c >> 8) & 255; sum[2] += c & 255;
            n++;
        }
        for (int k = 0; k < 3; k++) sum[k] /= Math.max(1, n);
        return sum;
    }

    static float lum(float[] c) { return 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]; }

    static float changed(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (Math.abs(((a[i] >> 8) & 255) - ((b[i] >> 8) & 255)) > 6) n++;
        return n * 1000f / a.length;
    }

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "cairn-water", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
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
        StaticBatch world = scene();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f * 2.2f;
        float H = CameraRig.LEVEL_HEIGHT;

        for (boolean vanilla : new boolean[]{false, true}) {
            String look = vanilla ? "vanilla" : "cairn";
            for (int turn = 0; turn < 4; turn++) {
                CameraRig rig = new CameraRig();
                rig.setIsoYaw((float) (turn * Math.PI / 2));
                CameraState iso = rig.pose(ViewMode.ISO, 10, 10, 0, 0, -1, orthoHalf, 22, 0.016f);
                int[] t0 = frame(r, snap(world, iso, vanilla, 0f, 0f, 1f), fbo, out, look + "_iso" + turn + "_dry");
                int[] t1 = frame(r, snap(world, iso, vanilla, 0f, 0f, 3.5f), fbo, out, null);
                float[] pond = at(t0, iso, 5.5f, 0f, 5.5f), grass = at(t0, iso, 9.8f, 0f, 15f);
                check(look + " iso turn " + turn + ": the water is drawn and is water-coloured (" + fmt(pond) + ")",
                        pond[2] > pond[0] + 10 && !(pond[0] > 240 && pond[2] > 240 && pond[1] < 20), fmt(pond));
                check(look + " iso turn " + turn + ": the water moves (" + String.format("%.1f", changed(t0, t1)) + " per mille changed)",
                        changed(t0, t1) > 2f, null);
                check(look + " iso turn " + turn + ": the grass beside it is not water (" + fmt(grass) + ")", grass[1] > grass[2], fmt(grass));
                int[] wet = frame(r, snap(world, iso, vanilla, 1f, 0f, 1f), fbo, out, look + "_iso" + turn + "_wet");
                float[] dryStreet = at(t0, iso, 12.5f, 0f, 14f), wetStreet = at(wet, iso, 12.5f, 0f, 14f);
                check(look + " iso turn " + turn + ": the street changes in the rain (" + fmt(dryStreet) + " -> " + fmt(wetStreet) + ")",
                        Math.abs(lum(dryStreet) - lum(wetStreet)) > 3f, null);
                int[] snow = frame(r, snap(world, iso, vanilla, 0f, 1f, 1f), fbo, out, look + "_iso" + turn + "_snow");
                float[] roofDry = at(t0, iso, 17f, H + 0.65f, 4f), roofSnow = at(snow, iso, 17f, H + 0.65f, 4f);
                float[] roofDry2 = at(t0, iso, 17f, H + 0.65f, 6f), roofSnow2 = at(snow, iso, 17f, H + 0.65f, 6f);
                float gain = Math.max(lum(roofSnow) - lum(roofDry), lum(roofSnow2) - lum(roofDry2));
                check(look + " iso turn " + turn + ": snow settles on the roof (+" + String.format("%.0f", gain) + ")", gain > 25f, null);
                float[] streetSnow = at(snow, iso, 12.5f, 0f, 14f);
                check(look + " iso turn " + turn + ": the street keeps the game's own snow (Cairn adds none on the ground)",
                        Math.abs(lum(streetSnow) - lum(dryStreet)) < 6f, fmt(streetSnow));
            }
            // perspective: looking across the pond
            CameraState persp = new CameraState(false, 5.5f, 2.2f, 13f, 5.5f, 0f, 4f, 60f, 0, 0.05f, 200f);
            int[] p0 = frame(r, snap(world, persp, vanilla, 0f, 0f, 1f), fbo, out, look + "_persp_dry");
            int[] p1 = frame(r, snap(world, persp, vanilla, 1f, 0f, 1f), fbo, out, look + "_persp_rain");
            float[] near = at(p0, persp, 5.5f, 0f, 8.5f), far = at(p0, persp, 5.5f, 0f, 2.5f);
            check(look + " perspective: far water mirrors more sky than near water (" + fmt(near) + " / " + fmt(far) + ")",
                    lum(far) > lum(near) + 4, null);
            check(look + " perspective: rain rings move the water (" + String.format("%.1f", changed(p0, p1)) + " per mille)", changed(p0, p1) > 2f, null);
        }
        // autumn leaves: drawn in every view, moving, and never under a roof
        for (int turn = 0; turn < 4; turn++) {
            CameraRig rig = new CameraRig();
            rig.setIsoYaw((float) (turn * Math.PI / 2));
            CameraState iso = rig.pose(ViewMode.ISO, 10, 10, 0, 0, -1, orthoHalf, 22, 0.016f);
            FrameSnapshot a = snap(world, iso, true, 0f, 0f, 2f);
            a.particleBudget = 5000; a.leaves = 1f; a.windX = 2f; a.windZ = 0.5f;
            int[] l0 = frame(r, a, fbo, out, "leaves_iso" + turn);
            int drawn = r.weatherLeaves();
            FrameSnapshot b2 = snap(world, iso, true, 0f, 0f, 2.6f);
            b2.particleBudget = 5000; b2.leaves = 1f; b2.windX = 2f; b2.windZ = 0.5f;
            int[] l1 = frame(r, b2, fbo, out, null);
            int orange = 0;
            for (int c : l0) { int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255; if (cr > 120 && cr > cg + 40 && cr > cb + 70) orange++; }
            check("autumn leaves in the iso view, turn " + turn + " (" + drawn + " leaves, " + orange + " leaf pixels)", drawn > 300 && orange > 300, orange);
            check("the leaves blow and fall, turn " + turn + " (" + String.format("%.1f", changed(l0, l1)) + " per mille)", changed(l0, l1) > 1f, null);
        }
        CameraState persp2 = new CameraState(false, 10f, 1.7f, 18f, 10f, 1.2f, 8f, 60f, 0, 0.05f, 200f);
        FrameSnapshot lp = snap(world, persp2, false, 0f, 0f, 2f);
        lp.particleBudget = 5000; lp.leaves = 1f; lp.windX = 2f;
        frame(r, lp, fbo, out, "leaves_persp");
        check("autumn leaves in perspective (" + r.weatherLeaves() + ")", r.weatherLeaves() > 300, null);
        FrameSnapshot ls = snap(world, persp2, false, 0f, 0f, 2f);
        ls.particleBudget = 5000; ls.leaves = 1f; ls.snow = 0.8f;
        frame(r, ls, fbo, out, null);
        check("no leaves while it snows", r.weatherLeaves() == 0, r.weatherLeaves());
        int err = glGetError();
        check("no GL errors", err == GL_NO_ERROR, "0x" + Integer.toHexString(err));
        check("the renderer kept working", !RenderStatus.isDisabled(), RenderStatus.reason());
        System.out.println(passed + " passed, " + failed + " failed");
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static String fmt(float[] c) { return String.format("%.0f,%.0f,%.0f", c[0], c[1], c[2]); }
}

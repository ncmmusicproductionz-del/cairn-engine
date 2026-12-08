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
import cairn.frame.TexInfo;
import cairn.render.gl.GlBackend;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import cairn.view.ViewMode;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Makes flicker visible and measurable. A small town block is built from real game sprites the
 * same way WorldScanner builds the world (floors with their undersides, two-faced walls with
 * overlays, decals, fences, roofs, trees and grass cards). The camera then moves very slowly along
 * third person, first person, overview and iso paths. A stable picture changes smoothly from frame
 * to frame; flicker (z-fighting, texture sparkle, swimming shadows, crawling cut-outs) shows up as
 * pixels that jump and jump back: a large temporal second difference |f(i+1) - 2 f(i) + f(i-1)|.
 *
 * Writes, per path: a frame, a heatmap of where flicker happened, and a score (flickering pixels
 * per thousand, per frame). A second "bleed" run paints every floor underside magenta: any magenta
 * seen from above means a hidden face fought its way through the floor.
 *
 * Usage: FlickerTest <atlasDir> <outDir> [label]   (atlasDir: made by src/tools/make_flicker_atlas.py from the game's sprites)
 */
public final class FlickerTest {

    static final float H = CameraRig.LEVEL_HEIGHT;
    static final int THRESHOLD = 56;   // luma jump (0..255) that counts as a flicker event
    static Map<String, TexInfo> tex = new HashMap<>();
    static volatile boolean taaOn = true;
    static volatile float walkerX = Float.NaN;

    /**
     * Trails test: a zombie walks across a still first-person view. The same frames are drawn with
     * and without temporal smoothing; pixels that differ a lot (beyond edge smoothing) are trails.
     */
    static void ghostTest(CairnRenderer renderer, int W, int Hh, int RW, int RH, int SS, int gameFbo, Path out, String label) throws Exception {
        StaticBatch scene = build(77);
        CameraState cam = new CameraState(false, 6.5f, 1.55f, 18f, 6.5f, 1.2f, 12f, 70f, 0f, 0.08f, 35f);
        int[][] last = new int[2][];
        for (int pass = 0; pass < 2; pass++) {
            taaOn = pass == 0;
            for (int f = 0; f < 60; f++) {
                walkerX = 3f + f * 0.06f;
                GlSmokeTest.renderFrame(renderer, scene, cam, cam, 1f, 6.5f, 19f, 0, -1, RW, RH, gameFbo, null);
            }
            last[pass] = down(read(gameFbo, RW, RH), RW, RH, SS);
            ImageIO.write(toImage(last[pass], W, Hh), "png", out.resolve(label + (pass == 0 ? "_walker_taa.png" : "_walker_plain.png")).toFile());
        }
        int bad = 0;
        int[] heat = new int[W * Hh];
        for (int i = 0; i < W * Hh; i++) {
            int a = last[0][i], b = last[1][i];
            int la = (((a >> 16) & 255) * 77 + ((a >> 8) & 255) * 150 + (a & 255) * 29) >> 8;
            int lb = (((b >> 16) & 255) * 77 + ((b >> 8) & 255) * 150 + (b & 255) * 29) >> 8;
            if (Math.abs(la - lb) > 48) { bad++; heat[i] = 8; }
        }
        ImageIO.write(heatmap(toImage(last[0], W, Hh), heat, W, Hh), "png", out.resolve(label + "_walker_diff.png").toFile());
        System.out.printf(Locale.ROOT, "walker trails: %d pixels differ strongly (%.3f%% of the view)%n", bad, bad * 100.0 / (W * Hh));
        walkerX = Float.NaN;
        taaOn = true;
    }
    static boolean bleed;

    public static void main(String[] args) throws Exception {
        Path atlasDir = Path.of(args[0]);
        Path out = Path.of(args[1]);
        String label = args.length > 2 ? args[2] : "run";
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(640, 360, "cairn-flicker", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = Integer.getInteger("cairn.w", 960), Hh = Integer.getInteger("cairn.h", 540);
        // -Dcairn.ss=N renders N x N times the pixels and averages them down: a reference for how
        // much frame-to-frame change is just the scene moving (what no renderer can remove).
        final int SS = Integer.getInteger("cairn.ss", 1), RW = W * SS, RH = Hh * SS;
        int gameFbo = glGenFramebuffers(), gameTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, RW, RH, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gameTex, 0);
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();
        loadAtlas(atlasDir);

        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        CairnRenderer renderer = new CairnRenderer(assets, new SwapService(assets));
        int quality = Integer.getInteger("cairn.quality", 2);
        boolean smooth = Boolean.getBoolean("cairn.smooth");
        GlSmokeTest.tweak = s -> {
            GlSmokeTest.preset(s, quality);
            s.smoothTextures = smooth;
            s.alphaToCoverage = true;
            GlSmokeTest.sun(s, 0.45f, 0.62f, 0.35f);
            s.fogStart = 18; s.fogEnd = 26f;
            s.temporalAA = taaOn;
            // a zombie walking across the view (checks that moving things leave no trails)
            if (!Float.isNaN(walkerX))
                s.actors.add(cairn.frame.ActorList.CHARACTER, walkerX, 0, 13.5f, 1.57f, 0.26f, 1.72f, 0.16f, 0.45f, 0.62f, 0.38f, 1, 1, 1);
        };
        if (Boolean.getBoolean("cairn.ghost")) { ghostTest(renderer, W, Hh, RW, RH, SS, gameFbo, out, label); GLFW.glfwTerminate(); System.exit(0); }
        CameraRig rig = new CameraRig();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        StringBuilder report = new StringBuilder();

        int passes = Boolean.parseBoolean(System.getProperty("cairn.bleed", "true")) ? 2 : 1;
        java.util.Set<String> only = System.getProperty("cairn.paths") == null ? null
                : java.util.Set.of(System.getProperty("cairn.paths").split(","));
        for (int pass = 0; pass < passes; pass++) {
            bleed = pass == 1;
            StaticBatch scene = build(pass + 10);
            // warm up: mips, shadows
            CameraState w0 = rig.pose(ViewMode.THIRD, 6, 16, 0, 0, -1, orthoHalf, 22, 0.016f);
            for (int f = 0; f < 30; f++) GlSmokeTest.renderFrame(renderer, scene, w0, w0, 1f, 6, 16, 0, -1, RW, RH, gameFbo, null);

            String[] paths = {"third_walk", "third_strafe", "first_turn", "first_walk", "first_look_down", "overview_pan", "iso_pan"};
            for (String path : paths) {
                if (only != null && !only.contains(path)) continue;
                int frames = Integer.getInteger("cairn.frames", 72);
                int[] heat = new int[W * Hh];
                int[] l0 = null, l1 = null;
                long events = 0, magenta = 0;
                BufferedImage mid = null;
                CameraRig r2 = new CameraRig();
                for (int f = -12; f < frames; f++) {
                    float t = Math.max(0, f);
                    float px = 6, pz = 17, fx = 0, fz = -1;
                    CameraState cam;
                    switch (path) {
                        case "third_walk" -> { pz = 17 - t * 0.0025f; cam = r2.pose(ViewMode.THIRD, px, pz, 0, fx, fz, orthoHalf, 22, 0.016f); }
                        case "third_strafe" -> { px = 4 + t * 0.0025f; pz = 15; fx = 0.5f; fz = -0.866f; cam = r2.pose(ViewMode.THIRD, px, pz, 0, fx, fz, orthoHalf, 22, 0.016f); }
                        case "first_turn" -> {
                            double a = Math.toRadians(160 + t * 0.02);
                            fx = (float) Math.sin(a); fz = (float) Math.cos(a);
                            cam = r2.pose(ViewMode.FIRST, px, pz, 0, fx, fz, orthoHalf, 22, 0.016f);
                        }
                        case "first_walk" -> { pz = 17 - t * 0.002f; px = 9; cam = r2.pose(ViewMode.FIRST, px, pz, 0, -0.3f, -0.95f, orthoHalf, 22, 0.016f); }
                        case "first_look_down" -> {
                            double a = Math.toRadians(-14 - t * 0.01);
                            float ex = 7.5f, ey = 1.55f, ez = 16f;
                            cam = new CameraState(false, ex, ey, ez, ex - 0.2f, ey + (float) Math.sin(a), ez - (float) Math.cos(a), 70f, 0f, 0.08f, 35f);
                        }
                        case "overview_pan" -> { px = 6 + t * 0.003f; pz = 12; cam = r2.pose(ViewMode.OVERVIEW, px, pz, 0, fx, fz, orthoHalf, 22, 0.016f); }
                        default -> { px = 6 + t * 0.002f; pz = 10 + t * 0.001f; cam = r2.pose(ViewMode.ISO, px, pz, 0, fx, fz, orthoHalf * 1.3f, 22, 0.016f); }
                    }
                    GlSmokeTest.renderFrame(renderer, scene, cam, cam, 1f, px, pz, fx, fz, RW, RH, gameFbo, null);
                    if (f < 0) continue;
                    int[] rgb = down(read(gameFbo, RW, RH), RW, RH, SS);
                    int[] l2 = new int[W * Hh];
                    for (int i = 0; i < rgb.length; i++) {
                        int c = rgb[i], r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                        l2[i] = (r * 77 + g * 150 + b * 29) >> 8;
                        if (bleed && r > 200 && g < 70 && b > 200) magenta++;
                    }
                    if (l0 != null) {
                        for (int i = 0; i < l2.length; i++) {
                            int d2 = Math.abs(l2[i] - 2 * l1[i] + l0[i]);
                            if (d2 > THRESHOLD) { heat[i]++; events++; }
                        }
                    }
                    l0 = l1; l1 = l2;
                    if (f == frames / 2) mid = toImage(rgb, W, Hh);
                }
                double score = events * 1000.0 / ((double) W * Hh * Math.max(1, frames - 2));
                String line = String.format(Locale.ROOT, "%-6s %-16s flicker %.3f per-mille/frame%s", bleed ? "BLEED" : "", path, score,
                        bleed ? String.format(Locale.ROOT, "   magenta %.1f px/frame", magenta / (double) frames) : "");
                System.out.println(line);
                report.append(line).append('\n');
                String tag = (bleed ? "bleed_" : "") + path;
                if (mid != null) {
                    ImageIO.write(mid, "png", out.resolve(label + "_" + tag + ".png").toFile());
                    ImageIO.write(heatmap(mid, heat, W, Hh), "png", out.resolve(label + "_" + tag + "_heat.png").toFile());
                }
            }
        }
        Files.writeString(out.resolve(label + "_report.txt"), report.toString());
        System.out.println("GL error " + glGetError() + ", renderer " + (RenderStatus.isDisabled() ? "DISABLED " + RenderStatus.reason() : "ok"));
        GLFW.glfwTerminate();
        System.exit(0);
    }

    // ------------------------------------------------------------------ scene

    static void loadAtlas(Path dir) throws Exception {
        BufferedImage img = ImageIO.read(dir.resolve("atlas.png").toFile());
        int AW = img.getWidth(), AH = img.getHeight();
        ByteBuffer buf = ByteBuffer.allocateDirect(AW * AH * 4);
        for (int y = 0; y < AH; y++) for (int x = 0; x < AW; x++) {
            int p = img.getRGB(x, y);
            buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
        }
        buf.flip();
        int id = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, id);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, AW, AH, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);   // the game's own state
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        String json = Files.readString(dir.resolve("atlas.json"));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([^\"]+)\":\\s*\\[(\\d+),\\s*(\\d+),\\s*(\\d+),\\s*(\\d+)\\]").matcher(json);
        while (m.find()) {
            float x = Integer.parseInt(m.group(2)), y = Integer.parseInt(m.group(3)), w = Integer.parseInt(m.group(4)), h = Integer.parseInt(m.group(5));
            tex.put(m.group(1), new TexInfo(id, x / AW, y / AH, (x + w) / AW, (y + h) / AH, 0, 0, w, h, w, h, 128));
        }
    }

    static TexInfo t(String n) { TexInfo r = tex.get(n); if (r == null) throw new IllegalStateException("no sprite " + n); return r; }

    /** A floor exactly as WorldScanner draws it: the top, its decals, and the underside (a ceiling from below). */
    static void floor(GeometryBuilder g, String sprite, int x, int y, int z, String decal) {
        float base = z * H;
        g.layer(0).light(1, 1, 1).color(1, 1, 1);
        boolean one = !Boolean.getBoolean("cairn.twoSided");
        g.projectFloor(t(sprite), x, y, base);
        g.oneSided(one).horizontal(x, y, x + 1, y + 1, base + 0.002f, true);
        if (decal != null) {
            g.layer(1);
            g.project(t(decal), x, y, base);
            g.horizontal(x, y, x + 1, y + 1, base + 0.004f, true);
            g.layer(0);
        }
        g.untextured();
        if (bleed) g.color(1f, 0f, 1f); else g.color(0.62f, 0.6f, 0.58f);
        g.light(1, 1, 1);
        g.horizontal(x, y, x + 1, y + 1, base - 0.004f, false);
        g.oneSided(false);
    }

    /** A wall with its interior overlay, as WorldScanner's edge() + overlays(). */
    static void wall(GeometryBuilder g, boolean north, int x, int y, int z, String sprite, String overlay, float shift) {
        float base = z * H, inset = 0.03f + shift;
        g.layer(0).color(1, 1, 1);
        g.project(t(sprite), x, y, base);
        if (north) g.edgeN(x, x + 1, y, base, base + H, inset, 1, 1, 1, 0.9f, 0.9f, 0.9f);
        else g.edgeW(y, y + 1, x, base, base + H, inset, 1, 1, 1, 0.9f, 0.9f, 0.9f);
        if (overlay != null) {
            g.layer(1);
            g.project(t(overlay), x, y, base);
            float in2 = inset + 0.006f;
            if (north) g.edgeN(x, x + 1, y, base, base + H, in2, 1, 1, 1, 1, 1, 1);
            else g.edgeW(y, y + 1, x, base, base + H, in2, 1, 1, 1, 1, 1, 1);
            g.layer(0);
        }
    }

    static int boards;

    /** Crossed picture cards (trees, grass), as WorldScanner's billboard(). */
    static void billboard(GeometryBuilder g, TexInfo tt, int x, int y, float base) {
        int layerWas = g.currentLayer();
        int nth = boards++;
        if (nth > 0) g.layer(Math.min(StaticBatch.MAX_LAYER, layerWas + nth));
        float cx = x + 0.5f, cz = y + 0.5f;
        float half = tt.wOrig() * (float) Math.sqrt(2) / (2f * tt.tilePx());
        float topPy = Math.min(tt.offY(), tt.hOrig());
        float centrePy = tt.hOrig() - tt.tilePx() * 0.25f;
        float top = (centrePy - topPy) / tt.pxPerHeight(H);
        float k = (float) (1 / Math.sqrt(2));
        float ax0 = cx - half * k, az0 = cz + half * k, ax1 = cx + half * k, az1 = cz - half * k;
        float u0 = tt.s(0), u1 = tt.s(tt.wOrig()), v0 = tt.t(centrePy), v1 = tt.t(topPy);
        g.texture(tt).color(1, 1, 1).light(1, 1, 1);
        g.quadUV(ax0, base, az0, u0, v0, ax1, base, az1, u1, v0, ax1, base + top, az1, u1, v1, ax0, base + top, az0, u0, v1, k, 0, k);
        float bx0 = cx - half * k, bz0 = cz - half * k, bx1 = cx + half * k, bz1 = cz + half * k;
        g.quadUV(bx0, base, bz0, u0, v0, bx1, base, bz1, u1, v0, bx1, base + top, bz1, u1, v1, bx0, base + top, bz0, u0, v1, k, 0, -k);
        if (g.currentLayer() != layerWas) g.layer(layerWas);
    }

    static StaticBatch build(long version) {
        GeometryBuilder g = new GeometryBuilder(H);
        String[] grass = {"blends_natural_01_16", "blends_natural_01_21", "blends_natural_01_32"};
        // House: x 2..9, y 2..7, two storeys, roof on top.
        int hx0 = 2, hx1 = 10, hy0 = 2, hy1 = 8;
        for (int y = -14; y < 34; y++) for (int x = -14; x < 30; x++) {
            boolean inHouse = x >= hx0 && x < hx1 && y >= hy0 && y < hy1;
            boolean street = y >= 20 && y < 23;
            boolean path = x == 6 && y >= hy1 && y < 20;
            int hsh = (x * 73856093 ^ y * 19349663) & 0x7fffffff;
            String spr = inHouse ? "floors_interior_tilesandwood_01_6" : street ? "floors_exterior_street_01_16"
                    : path ? "floors_exterior_tilesandstone_01_3" : grass[hsh % 3];
            String decal = !inHouse && !street && !path && hsh % 7 == 0 ? "blends_natural_01_24" : null;
            floor(g, spr, x, y, 0, decal);
            if (inHouse) floor(g, "floors_interior_carpet_01_8", x, y, 1, null);
        }
        for (int z = 0; z < 2; z++) {
            for (int x = hx0; x < hx1; x++) {
                if (!(z == 0 && x == 6)) wall(g, true, x, hy0, z, "walls_exterior_house_01_17", "walls_interior_house_01_17", 0);
                if (!(z == 0 && x == 6)) wall(g, true, x, hy1, z, "walls_exterior_house_01_17", "walls_interior_house_01_17", 0);
            }
            for (int y = hy0; y < hy1; y++) {
                wall(g, false, hx0, y, z, "walls_exterior_house_01_16", "walls_interior_house_01_16", 0);
                wall(g, false, hx1, y, z, "walls_exterior_house_01_16", "walls_interior_house_01_16", 0);
            }
            // an inner wall sharing an edge with a second plane (as two objects on one edge)
            for (int y = hy0; y < hy1 - 2; y++) {
                wall(g, false, 5, y, z, "walls_interior_house_01_16", null, 0);
                wall(g, false, 5, y, z, "walls_interior_house_01_16", null, 0.0045f);
            }
        }
        // Gable roof over level 2.
        float rb = 2 * H;
        int depth = hy1 - hy0;
        for (int y = hy0; y < hy1; y++) for (int x = hx0; x < hx1; x++) {
            int i = y - hy0;
            float hn = Math.min(i, depth - i) * 0.55f, hs = Math.min(i + 1, depth - i - 1) * 0.55f;
            if (i == depth / 2 - 1 || i == depth / 2) { hn = Math.min(i, depth - i) * 0.55f; hs = Math.min(i + 1, depth - (i + 1)) * 0.55f; }
            g.layer(0).color(1, 1, 1).light(1, 1, 1);
            g.project(t(i < depth / 2 ? "roofs_02_4" : "roofs_02_3"), x, y, rb);
            g.slope(x, y, x + 1, y + 1, rb + hn, rb + hn, rb + hs, rb + hs);
        }
        // Chain-link fence along y = 12 and x = 14 (two faces, like any wall object)
        for (int x = 10; x < 20; x++) wall(g, true, x, 12, 0, "fencing_01_57", null, 0);
        for (int y = 12; y < 19; y++) wall(g, false, 20, y, 0, "fencing_01_56", null, 0);
        // Trees and grass cards
        int[][] trees = {{-3, 4}, {-5, 12}, {14, 4}, {17, 7}, {12, 16}, {-2, 17}, {22, 13}, {0, 9}};
        for (int[] tr : trees) { boards = 0; billboard(g, t("e_redmapleJUMBO_1_8"), tr[0], tr[1], 0); }
        for (int y = 9; y < 19; y++) for (int x = -2; x < 16; x++) {
            int hsh = (x * 92837111 ^ y * 689287499) & 0x7fffffff;
            if (hsh % 5 != 0 || x == 6) continue;
            boards = 0;
            billboard(g, t(hsh % 2 == 0 ? "e_newgrass_1_44" : "e_newgrass_1_89"), x, y, 0);
        }
        // Crates (boxes)
        g.layer(0).untextured().color(0.55f, 0.42f, 0.28f).light(1, 1, 1);
        g.box(3.5f, 0, 4.5f, 0.35f, 0.7f, 0.35f, 0.2f, false);
        g.box(12.5f, 0, 10.5f, 0.4f, 0.8f, 0.4f, 0f, false);
        return g.build(version, List.of(), 6f, 12f, 22);
    }

    // ------------------------------------------------------------------ images

    static int[] read(int fbo, int w, int h) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4);
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, b);
        int[] o = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = ((h - 1 - y) * w + x) * 4;
            o[y * w + x] = ((b.get(i) & 255) << 16) | ((b.get(i + 1) & 255) << 8) | (b.get(i + 2) & 255);
        }
        return o;
    }

    static int[] down(int[] src, int w, int h, int k) {
        if (k == 1) return src;
        int ow = w / k, oh = h / k;
        int[] o = new int[ow * oh];
        for (int y = 0; y < oh; y++) for (int x = 0; x < ow; x++) {
            int r = 0, g = 0, b = 0;
            for (int j = 0; j < k; j++) for (int i = 0; i < k; i++) {
                int c = src[(y * k + j) * w + x * k + i];
                r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
            }
            int n = k * k;
            o[y * ow + x] = ((r / n) << 16) | ((g / n) << 8) | (b / n);
        }
        return o;
    }

    static BufferedImage toImage(int[] rgb, int w, int h) {
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        im.setRGB(0, 0, w, h, rgb, 0, w);
        return im;
    }

    static BufferedImage heatmap(BufferedImage base, int[] heat, int w, int h) {
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = base.getRGB(x, y);
            int l = ((((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8) / 3;
            int k = heat[y * w + x];
            if (k == 0) im.setRGB(x, y, (l << 16) | (l << 8) | l);
            else {
                int r = Math.min(255, 120 + k * 20), g2 = k >= 6 ? Math.min(255, (k - 6) * 25) : 0;
                im.setRGB(x, y, (r << 16) | (g2 << 8));
            }
        }
        return im;
    }
}

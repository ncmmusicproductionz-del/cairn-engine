/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.render.CairnRenderer;

import cairn.api.RoofJob;
import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.swap.SwapService;
import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
import cairn.frame.TexInfo;
import cairn.render.gl.FileTextures;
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
import java.util.*;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Cairn's own 3D roofs wearing the game's roof art (GameRoofArt), against the game's own roof: a 6 x 4 house with a gable roof. The game's
 * picture of its front slope is put together from the game's roof tiles (the two rows of slope
 * tiles, at the heights the game draws them); Cairn's iso view in the vanilla look must match it.
 * Also: every roof picture reads as the slope it is; turned views are saved for a look.
 *
 * Usage: VanillaRoofsTest <spritePngDir> <outDir>
 */
public final class GameRoofsTest {

    static void check(String what, boolean ok) { cairn.render.GlSmokeTestAccess.check(what, ok); }
    static final float H = CameraRig.LEVEL_HEIGHT;

    public static void main(String[] a) throws Exception {
        Path sprites = Path.of(a[0]), out = Path.of(a[1]);
        Files.createDirectories(out);
        Map<String, BufferedImage> img = new HashMap<>();
        for (String n : new String[]{"roofs_05_0", "roofs_05_1", "roofs_05_2", "roofs_05_35", "roofs_05_36", "roofs_05_37",
                "roofs_02_3", "roofs_02_4", "roofs_02_5", "roofs_01_54", "roofs_05_114"})
            img.put(n, ImageIO.read(sprites.resolve(n + ".png").toFile()));

        // 1. the outline reader: the slope tiles read as slopes rising N or W, in their rows
        String[][] want = {{"roofs_05_0", "N", "0"}, {"roofs_05_1", "N", "2"}, {"roofs_05_2", "N", "4"},
                {"roofs_05_35", "W", "4"}, {"roofs_05_36", "W", "2"}, {"roofs_05_37", "W", "0"},
                {"roofs_02_3", "W", "4"}, {"roofs_02_4", "W", "2"}, {"roofs_02_5", "W", "0"}};
        int ok = 0;
        for (String[] w : want) {
            BufferedImage b = img.get(w[0]);
            var f = GameRoofArt.fitImage(new TexInfo(1, 0, 0, 1, 1, 0, 0, b.getWidth(), b.getHeight(), b.getWidth(), b.getHeight(), 128),
                    (x, y) -> x >= 0 && y >= 0 && x < b.getWidth() && y < b.getHeight() && (b.getRGB(x, y) >>> 24) > 40, H);
            boolean good = f != null && f.dir() == w[1].charAt(0) && Math.round(f.base() * 6) == Integer.parseInt(w[2]) && f.score() > 0.85f;
            System.out.printf("    %-14s %s%n", w[0], f);
            if (good) ok++;
        }
        check("the game's roof slope pictures read as slopes rising N or W, in their rows (" + ok + " of " + want.length + ")", ok == want.length);
        int notSlope = 0;
        for (String n : new String[]{"roofs_01_54", "roofs_05_114"}) {
            BufferedImage b = img.get(n);
            var f = GameRoofArt.fitImage(new TexInfo(1, 0, 0, 1, 1, 0, 0, 128, 256, 128, 256, 128),
                    (x, y) -> x >= 0 && y >= 0 && x < 128 && y < 256 && (b.getRGB(x, y) >>> 24) > 40, H);
            if (f == null || f.score() < 0.8f) notSlope++;
        }
        check("flat and edge pieces are not taken for slopes", notSlope == 2);

        // 2. a house with the add-on's roof in Cairn's iso view (vanilla look)
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "roofs", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = 1280, Hh = 800;
        int fbo = glGenFramebuffers(), ftex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, ftex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, Hh, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, ftex, 0);
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();
        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        CairnRenderer renderer = new CairnRenderer(assets, new SwapService(assets));
        CameraRig rig = new CameraRig();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        cairn.render.GlSmokeTestAccess.tweak(f -> { f.vanilla = true; f.actors.clear(); f.shadowSize = 0; f.aoLevel = 0; f.grading = false; f.contactShadows = false; f.fogStart = 300; f.fogEnd = 400; });

        Map<String, String> keys = new HashMap<>();
        for (String n : List.of("roofs_05_0", "roofs_05_1", "roofs_05_2")) {
            Path p = sprites.resolve(n + ".png");
            keys.put(n, p.toString());
            FileTextures.INSTANCE.request(p.toString(), () -> cairn.asset.image.ImageDecoder.decodeFile(p), false, false);
        }
        int tx = 50, ty = 50;
        CameraState iso = rig.pose(ViewMode.ISO, tx + 3f, ty + 2f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.016f);
        for (int i = 0; i < 100 && keys.values().stream().anyMatch(k -> FileTextures.INSTANCE.id(k) == 0); i++) {
            cairn.render.GlSmokeTestAccess.frame(renderer, scene(null, tx, ty, 1), iso, W, Hh, fbo);
            Thread.sleep(10);
        }
        GameRoofArt roofs = new GameRoofArt();
        boolean[] drew = new boolean[1];
        StaticBatch house = scene(g -> {
            RoofJob j = job(g, tx, ty, keys, img);
            cairn.frame.RoofMesh.Surface surf = roofs.surface(j);
            drew[0] = surf != null;
            cairn.frame.RoofMesh.Shape sh = cairn.frame.RoofMesh.shape(j.footprint(), cairn.frame.RoofMesh.Style.house());
            cairn.frame.RoofMesh.emit(g, sh, tx, ty, H, 0f, cairn.frame.RoofMesh.Style.house(), surf, new float[]{0.3f, 0.36f, 0.3f}, new float[]{0.7f, 0.66f, 0.58f}, new float[]{1, 1, 1});
        }, tx, ty, 2);
        check("Cairn's roof wears the game's roof art", drew[0]);
        int[] shot = shot(renderer, house, iso, W, Hh, fbo, 30, out.resolve("roof_iso.png"));

        // the game's picture of the front (south) slope: its two rows of tiles, one floor up
        float cxs = W / 2f, cys = Hh / 2f;
        double sum = 0;
        int n = 0, close = 0;
        BufferedImage ref = new BufferedImage(W, Hh, BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D gr = ref.createGraphics();
        for (int y = ty + 2; y <= ty + 3; y++) for (int x = tx; x < tx + 6; x++) {
            BufferedImage s = img.get(y == ty + 3 ? "roofs_05_0" : "roofs_05_1");
            // tile (x, y)'s frame relative to the camera's centre (tile tx+3, ty+2 at the ground)
            float dx = (x + 0.5f) - (tx + 3f), dy = (y + 0.5f) - (ty + 2f);
            int left = Math.round(cxs + (dx - dy) * 64 - 64), top = Math.round(cys + (dx + dy) * 32 + 32 - 256 - 192);
            gr.drawImage(s, left, top, null);
        }
        gr.dispose();
        ImageIO.write(ref, "png", out.resolve("roof_game.png").toFile());
        // Cairn's roof is a hip roof with eaves, the game's picture a plain slope: compare the look of
        // the roof surface (average colour and contrast of the roof pixels), not pixel for pixel
        double[] mr = new double[3], mc = new double[3];
        double vr = 0, vc = 0;
        int nr = 0, nc = 0;
        for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) {
            int r = ref.getRGB(x, y);
            if ((r >>> 24) < 250) continue;
            int m = shot[y * W + x];
            int[] cr = {(r >> 16) & 255, (r >> 8) & 255, r & 255}, cm = {(m >> 16) & 255, (m >> 8) & 255, m & 255};
            for (int k = 0; k < 3; k++) { mr[k] += cr[k]; mc[k] += cm[k]; }
            vr += (cr[0] + cr[1] + cr[2]) / 3.0 * (cr[0] + cr[1] + cr[2]) / 3.0;
            vc += (cm[0] + cm[1] + cm[2]) / 3.0 * (cm[0] + cm[1] + cm[2]) / 3.0;
            nr++;
        }
        double dmean = 0, lr = 0, lc = 0;
        for (int k = 0; k < 3; k++) { mr[k] /= nr; mc[k] /= nr; dmean += Math.abs(mr[k] - mc[k]) / 3; lr += mr[k] / 3; lc += mc[k] / 3; }
        double sr = Math.sqrt(vr / nr - lr * lr), sc = Math.sqrt(vc / nr - lc * lc);
        System.out.printf("  roof: average colour off by %.1f / 255; contrast %.1f (game %.1f)%n", dmean, sc, sr);
        check(String.format("Cairn's roof wears the game's tiles in the iso view (average colour off by %.1f / 255, contrast %.1f vs the game's %.1f)", dmean, sc, sr),
                nr > 2000 && dmean < 12 && Math.abs(sc - sr) < sr * 0.35);

        // turned views and a third-person look, for the eye
        for (int k = 1; k <= 3; k++) {
            rig.setIsoYaw((float) (k * Math.PI / 2));
            CameraState t = rig.pose(ViewMode.ISO, tx + 3f, ty + 2f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.016f);
            shot(renderer, house, t, W, Hh, fbo, 20, out.resolve("roof_turned_" + (k * 90) + ".png"));
        }
        rig.setIsoYaw((float) (Math.PI / 4));
        CameraState t45 = rig.pose(ViewMode.ISO, tx + 3f, ty + 2f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.016f);
        shot(renderer, house, t45, W, Hh, fbo, 20, out.resolve("roof_turned_45.png"));
        System.out.println(cairn.render.GlSmokeTestAccess.passed() + " passed, " + cairn.render.GlSmokeTestAccess.failed() + " failed");
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(cairn.render.GlSmokeTestAccess.failed() > 0 ? 1 : 0);
    }

    static RoofJob job(GeometryBuilder g, int tx, int ty, Map<String, String> keys, Map<String, BufferedImage> img) {
        boolean[][] fp = new boolean[4][6];
        for (boolean[] r : fp) Arrays.fill(r, true);
        return new RoofJob() {
            public GeometryBuilder geo() { return g; }
            public boolean[][] footprint() { return fp; }
            public int originX() { return tx; }
            public int originY() { return ty; }
            public int level() { return 0; }
            public float base() { return H; }
            public float ground() { return 0; }
            public float levelHeight() { return H; }
            public long key() { return 1; }
            public Set<String> roofSprites() { return new LinkedHashSet<>(keys.keySet()); }
            public String roofSpriteAt(int x, int y, int z) { return null; }
            public TexInfo art(String s) {
                int id = FileTextures.INSTANCE.id(keys.get(s));
                return id == 0 ? null : new TexInfo(id, 0, 0, 1, 1, 0, 0, 128, 256, 128, 256, 128);
            }
            public boolean opaque(String s, int x, int y) {
                BufferedImage b = img.get(s);
                return b != null && x >= 0 && y >= 0 && x < b.getWidth() && y < b.getHeight() && (b.getRGB(x, y) >>> 24) > 40;
            }
            public float[] lightAt(int x, int y, int z) { return new float[]{1, 1, 1}; }
            public float[] wallColor() { return new float[]{0.7f, 0.66f, 0.58f}; }
            public float[] roofColor() { return new float[]{0.3f, 0.36f, 0.3f}; }
            public boolean vanillaLook() { return true; }
        };
    }

    /** Ground, the house's walls (one floor) and, if given, the roof. */
    static StaticBatch scene(java.util.function.Consumer<GeometryBuilder> roof, int tx, int ty, long version) {
        GeometryBuilder g = new GeometryBuilder(H);
        for (int y = ty - 6; y <= ty + 10; y++) for (int x = tx - 6; x <= tx + 12; x++)
            g.color(0.36f, 0.45f, 0.24f).light(1f, 1f, 1f).horizontal(x, y, x + 1, y + 1, 0.002f, true);
        g.untextured().color(0.75f, 0.72f, 0.65f).light(1, 1, 1);
        g.box(tx + 3f, 0, ty + 2f, 3f, H, 2f, 0, false);
        if (roof != null) roof.accept(g);
        return g.build(version, new ArrayList<>(), tx + 3f, ty + 2f, 30f);
    }

    static int[] shot(CairnRenderer r, StaticBatch s, CameraState cam, int W, int H, int fbo, int frames, Path file) throws Exception {
        for (int f = 0; f < frames; f++) { cairn.render.GlSmokeTestAccess.frame(r, s, cam, W, H, fbo); Thread.sleep(3); }
        if (file != null) cairn.render.GlSmokeTestAccess.write(file, fbo, W, H);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        int[] px = new int[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int i = ((H - 1 - y) * W + x) * 4;
            px[y * W + x] = ((b.get(i) & 0xFF) << 16) | ((b.get(i + 1) & 0xFF) << 8) | (b.get(i + 2) & 0xFF);
        }
        return px;
    }
}

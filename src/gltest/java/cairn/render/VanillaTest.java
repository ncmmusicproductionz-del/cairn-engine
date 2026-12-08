/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.swap.SwapService;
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
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * "Vanilla look": the 3D iso view against the game's own 2D picture of the same scene.
 *
 * The reference is put together exactly as the game draws a scene: every square's sprite frames
 * (the real game sprites of the flicker atlas) blitted at their iso positions, floors first,
 * then the squares' objects in drawing order, each multiplied by the light the game gives that
 * square. Cairn renders the same scene from its iso camera, once with its own look and once with
 * the vanilla look, and both are compared with the reference after lining the pictures up.
 *
 * Usage: VanillaTest <atlasDir> <outDir>
 */
public final class VanillaTest {

    static final float H = CameraRig.LEVEL_HEIGHT;
    static final int OX = 20, OY = 20;           // the scene's corner (away from the test actors)

    static void check(String what, boolean ok) { GlSmokeTest.check(what, ok, null); }

    /** One sprite on a square: a floor, a north / west wall, or a plant (crossed planes). */
    record Put(String sprite, int x, int y, char kind) {}

    static final List<Put> SCENE = new ArrayList<>();

    static float[] light(int x, int y) {
        // daylight outside, a dimmer warm room inside the house, a little variety
        boolean inside = x >= 2 && x < 6 && y >= 2 && y < 6;
        if (inside) return new float[]{0.78f, 0.7f, 0.58f};
        float k = 0.86f + 0.1f * (((x * 7 + y * 3) % 5) / 4f);
        return new float[]{k, k * 0.97f, k * 0.9f};
    }

    static void scene() {
        String[] grass = {"blends_natural_01_16", "blends_natural_01_21", "blends_natural_01_32"};
        for (int y = 0; y < 10; y++) for (int x = 0; x < 10; x++) {
            boolean inside = x >= 2 && x < 6 && y >= 2 && y < 6;
            String f = inside ? (x < 4 ? "floors_interior_carpet_01_8" : "floors_interior_tilesandwood_01_6")
                    : y == 8 ? "floors_exterior_street_01_16" : (x == 7 && y < 7) ? "floors_exterior_tilesandstone_01_3"
                    : grass[(x * 5 + y * 3) % 3];
            SCENE.add(new Put(f, x, y, 'f'));
        }
        for (int x = 2; x < 6; x++) { SCENE.add(new Put("walls_exterior_house_01_17", x, 2, 'n')); }
        for (int y = 2; y < 6; y++) { SCENE.add(new Put("walls_exterior_house_01_16", 2, y, 'w')); }
        for (int x = 0; x < 7; x++) SCENE.add(new Put("fencing_01_57", x, 7, 'n'));
        for (int x = 6; x < 10; x++) SCENE.add(new Put("fencing_01_56", x, 5, 'n'));   // both fence sprites are north-edge art
        int[][] tufts = {{1, 1}, {7, 1}, {0, 4}, {8, 5}, {6, 9}, {1, 9}, {4, 7}};
        for (int[] p : tufts) SCENE.add(new Put(p[0] % 2 == 0 ? "e_newgrass_1_44" : "e_newgrass_1_89", p[0], p[1], 'p'));
        SCENE.add(new Put("e_redmapleJUMBO_1_8", 8, 2, 'p'));
    }

    /** The scene as WorldScanner builds it. */
    static StaticBatch build(long version) {
        GeometryBuilder g = new GeometryBuilder(H);
        for (Put p : SCENE) {
            int x = OX + p.x(), y = OY + p.y();
            float[] L = light(p.x(), p.y());
            g.layer(0).color(1, 1, 1).light(L[0], L[1], L[2]);
            TexInfo t = FlickerTest.t(p.sprite());
            switch (p.kind()) {
                case 'f' -> { g.projectFloor(t, x, y, 0f); g.oneSided(true).horizontal(x, y, x + 1, y + 1, 0.002f, true); g.oneSided(false); }
                case 'n' -> { g.project(t, x, y, 0f); g.edgeN(x, x + 1, y, 0f, H, 0.03f, L[0], L[1], L[2], L[0], L[1], L[2]); }
                case 'w' -> { g.project(t, x, y, 0f); g.edgeW(y, y + 1, x, 0f, H, 0.03f, L[0], L[1], L[2], L[0], L[1], L[2]); }
                default -> { FlickerTest.boards = 0; FlickerTest.billboard(g, t, x, y, 0f); }
            }
        }
        return g.build(version, new ArrayList<>(), OX + 5f, OY + 5f, 14f);
    }

    /** The game's own picture of the scene: 1 frame pixel = 1 screen pixel; (cx, cy) = screen of the scene's middle. */
    static int[] reference(BufferedImage atlas, java.util.Map<String, int[]> rects, int W, int Hh) {
        int[] out = new int[W * Hh];
        float cu = 5f, cv = 5f;
        int cx = W / 2, cy = Hh / 2;
        // floors first, then the objects; squares in the game's order (by x + y, then x)
        for (int pass = 0; pass < 2; pass++) {
            List<Put> list = new ArrayList<>();
            for (Put p : SCENE) if ((p.kind() == 'f') == (pass == 0)) list.add(p);
            list.sort((a, b) -> a.x() + a.y() != b.x() + b.y() ? Integer.compare(a.x() + a.y(), b.x() + b.y()) : Integer.compare(a.x(), b.x()));
            for (Put p : list) {
                int[] r = rects.get(p.sprite());
                float[] L = light(p.x(), p.y());
                // the square's north corner on screen; a frame's bottom centre sits 64 px below it
                int sx = cx + Math.round((p.x() - cu - (p.y() - cv)) * 64f), sy = cy + Math.round((p.x() - cu + p.y() - cv) * 32f);
                int left = sx - r[2] / 2, top = sy + 64 - r[3];
                for (int j = 0; j < r[3]; j++) for (int i = 0; i < r[2]; i++) {
                    int X = left + i, Y = top + j;
                    if (X < 0 || Y < 0 || X >= W || Y >= Hh) continue;
                    int c = atlas.getRGB(r[0] + i, r[1] + j), a = c >>> 24;
                    if (a == 0) continue;
                    float al = a / 255f;
                    int d = out[Y * W + X];
                    int nr = Math.round(((c >> 16) & 255) * L[0] * al + ((d >> 16) & 255) * (1 - al));
                    int ng = Math.round(((c >> 8) & 255) * L[1] * al + ((d >> 8) & 255) * (1 - al));
                    int nb = Math.round((c & 255) * L[2] * al + (d & 255) * (1 - al));
                    out[Y * W + X] = (Math.min(255, nr) << 16) | (Math.min(255, ng) << 8) | Math.min(255, nb);
                }
            }
        }
        return out;
    }

    /** Mean difference (0..255) over the reference's drawn pixels, with b shifted by (dx, dy). */
    static double diff(int[] ref, int[] b, int W, int Hh, int dx, int dy, int step) {
        long s = 0, n = 0;
        for (int y = 40; y < Hh - 40; y += step) for (int x = 40; x < W - 40; x += step) {
            int r = ref[y * W + x];
            if (r == 0) continue;
            int X = x + dx, Y = y + dy;
            if (X < 0 || Y < 0 || X >= W || Y >= Hh) continue;
            int c = b[Y * W + X];
            s += Math.abs(((r >> 16) & 255) - ((c >> 16) & 255)) + Math.abs(((r >> 8) & 255) - ((c >> 8) & 255)) + Math.abs((r & 255) - (c & 255));
            n += 3;
        }
        return n == 0 ? 255 : s / (double) n;
    }

    /** The shift lining b up with the reference, and the difference there. */
    static double[] align(int[] ref, int[] b, int W, int Hh) {
        int bx = 0, by = 0;
        double best = 1e9;
        for (int dy = -48; dy <= 48; dy += 4) for (int dx = -48; dx <= 48; dx += 4) {
            double d = diff(ref, b, W, Hh, dx, dy, 6);
            if (d < best) { best = d; bx = dx; by = dy; }
        }
        int cx = bx, cy = by;
        for (int dy = cy - 4; dy <= cy + 4; dy++) for (int dx = cx - 4; dx <= cx + 4; dx++) {
            double d = diff(ref, b, W, Hh, dx, dy, 3);
            if (d < best) { best = d; bx = dx; by = dy; }
        }
        return new double[]{diff(ref, b, W, Hh, bx, by, 1), bx, by};
    }

    public static void main(String[] a) throws Exception {
        Path atlasDir = Path.of(a[0]), out = Path.of(a[1]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "cairn-vanilla", 0, 0);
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
        assets.install(List.of());
        CairnRenderer renderer = new CairnRenderer(assets, new SwapService(assets));
        FlickerTest.loadAtlas(atlasDir);
        BufferedImage atlas = ImageIO.read(atlasDir.resolve("atlas.png").toFile());
        java.util.Map<String, int[]> rects = new java.util.HashMap<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([^\"]+)\":\\s*\\[(\\d+),\\s*(\\d+),\\s*(\\d+),\\s*(\\d+)\\]")
                .matcher(Files.readString(atlasDir.resolve("atlas.json")));
        while (m.find()) rects.put(m.group(1), new int[]{Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5))});

        scene();
        StaticBatch world = build(1);
        int[] ref = reference(atlas, rects, W, Hh);
        save(out.resolve("vanilla_reference.png"), ref, W, Hh);

        CameraRig rig = new CameraRig();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        CameraState iso = rig.pose(ViewMode.ISO, OX + 5f, OY + 5f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.016f);
        double[] own = render(renderer, world, iso, false, ref, W, Hh, fbo, out.resolve("iso_cairn_look.png"));
        double[] van = render(renderer, world, iso, true, ref, W, Hh, fbo, out.resolve("iso_vanilla_look.png"));
        System.out.printf("  pixel for pixel: Cairn look %.1f / 255 from the game's picture, vanilla look %.1f (shift %d,%d)%n", own[0], van[0], (int) van[1], (int) van[2]);
        // colour and light (5 x 5 average: a texel landing one pixel over doesn't count)
        double ownTone = tone(ref, out.resolve("iso_cairn_look.png"), W, Hh, (int) own[1], (int) own[2]);
        double vanTone = tone(ref, out.resolve("iso_vanilla_look.png"), W, Hh, (int) van[1], (int) van[2]);
        check(String.format("vanilla look: the game's own colours and light (difference %.1f / 255)", vanTone), vanTone < 5);
        check(String.format("Cairn's own look differs clearly (%.1f), the vanilla look doesn't (%.1f)", ownTone, vanTone), vanTone < ownTone * 0.5);
        check(String.format("vanilla look pixel for pixel: within one texel of the game's (%.1f / 255)", van[0]), van[0] < 12);
        // the picture side by side: the game's, the vanilla look, Cairn's look
        BufferedImage cmp = new BufferedImage(W * 3 / 2, Hh / 2, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g2 = cmp.createGraphics();
        g2.drawImage(ImageIO.read(out.resolve("vanilla_reference.png").toFile()), 0, 0, W / 2, Hh / 2, null);
        g2.drawImage(ImageIO.read(out.resolve("iso_vanilla_look.png").toFile()), W / 2, 0, W / 2, Hh / 2, null);
        g2.drawImage(ImageIO.read(out.resolve("iso_cairn_look.png").toFile()), W, 0, W / 2, Hh / 2, null);
        g2.dispose();
        ImageIO.write(cmp, "png", out.resolve("compare_game_vanilla_cairn.png").toFile());

        // turned: no reference (the game can't turn), a picture to look at
        rig.setIsoYaw((float) Math.toRadians(90));
        for (int f = 0; f < 60; f++) rig.pose(ViewMode.ISO, OX + 5f, OY + 5f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.05f);
        CameraState turned = rig.pose(ViewMode.ISO, OX + 5f, OY + 5f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.05f);
        render(renderer, world, turned, true, null, W, Hh, fbo, out.resolve("iso_vanilla_turned.png"));

        System.out.println(GlSmokeTest.passed + " passed, " + GlSmokeTest.failed + " failed");
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(GlSmokeTest.failed > 0 ? 1 : 0);
    }

    static double[] render(CairnRenderer r, StaticBatch s, CameraState cam, boolean vanilla, int[] ref, int W, int Hh, int fbo, Path file) throws Exception {
        GlSmokeTest.tweak = f -> {
            f.vanilla = vanilla;
            f.actors.clear();
            f.fogStart = 300; f.fogEnd = 400;
            if (vanilla) { f.shadowSize = 0; f.aoLevel = 0; f.grading = false; f.lampLimit = 0; f.contactShadows = false; f.arfInIso = false; }
        };
        for (int f = 0; f < 8; f++) GlSmokeTest.renderFrame(r, s, cam, cam, 1f, -60f, -60f, 0f, 1f, W, Hh, fbo, null);
        GlSmokeTest.tweak = null;
        GlSmokeTest.write(file, fbo, W, Hh);
        if (ref == null) return null;
        int[] img = toRgb(ImageIO.read(file.toFile()), W, Hh);
        return align(ref, img, W, Hh);
    }

    /** Mean difference of the 5 x 5 averages over the reference's drawn pixels. */
    static double tone(int[] ref, Path file, int W, int Hh, int dx, int dy) throws Exception {
        int[] b = toRgb(ImageIO.read(file.toFile()), W, Hh);
        long s = 0, n = 0;
        for (int y = 44; y < Hh - 44; y += 2) for (int x = 44; x < W - 44; x += 2) {
            if (ref[y * W + x] == 0) continue;
            for (int ch = 0; ch < 24; ch += 8) {
                int a = 0, c = 0;
                for (int j = -2; j <= 2; j++) for (int i = -2; i <= 2; i++) {
                    a += (ref[(y + j) * W + x + i] >> ch) & 255;
                    c += (b[(y + j + dy) * W + x + i + dx] >> ch) & 255;
                }
                s += Math.abs(a - c);
                n += 25;
            }
        }
        return s / (double) n;
    }

    static int[] toRgb(BufferedImage im, int W, int Hh) {
        int[] p = new int[W * Hh];
        for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) p[y * W + x] = im.getRGB(x, y) & 0xFFFFFF;
        return p;
    }

    static void save(Path file, int[] px, int W, int Hh) throws Exception {
        BufferedImage im = new BufferedImage(W, Hh, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < Hh; y++) for (int x = 0; x < W; x++) im.setRGB(x, y, px[y * W + x]);
        ImageIO.write(im, "png", file.toFile());
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.pack.SimplePack;
import cairn.asset.swap.SwapService;
import cairn.frame.BoundObject;
import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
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
 * A PZ Voxel Studio / Project Viewpoint model package, read as a Cairn model pack: it loads,
 * and every model stands where its game sprite is drawn. Each bound sprite that has an exported
 * picture is placed on its own tile and rendered in the 3D iso view (vanilla look, 1:1 pixels);
 * the model's outline is compared with the sprite's (turned models included, so the turning
 * direction and the offsets are checked too).
 *
 * Usage: VoxelPackTest <packDir> <spritePngDir> <outDir> [count]
 */
public final class VoxelPackTest {

    static void check(String what, boolean ok) { GlSmokeTest.check(what, ok, null); }

    public static void main(String[] a) throws Exception {
        Path pack = Path.of(a[0]), sprites = Path.of(a[1]), out = Path.of(a[2]);
        int count = a.length > 3 ? Integer.parseInt(a[3]) : 24;
        Files.createDirectories(out);

        long t0 = System.nanoTime();
        Object[] built = SimplePack.build(pack);
        SimplePack.Info info = (SimplePack.Info) built[1];
        long t1 = System.nanoTime();
        var manifest = cairn.asset.pack.PackParser.parse(pack, (String) built[0]);
        long t2 = System.nanoTime();
        System.out.printf("  %s: %d models, %d sprites; read in %.1f s, checked in %.1f s%n", info.name(), info.models(), info.bindings(),
                (t1 - t0) / 1e9, (t2 - t1) / 1e9);
        check("the package reads as a Cairn model pack (" + info.models() + " models, " + info.bindings() + " sprites)", info.models() > 0 && info.bindings() > 0);
        check(String.format("it loads quickly enough (%.1f s)", (t2 - t0) / 1e9), (t2 - t0) / 1e9 < 60);

        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "cairn-voxel", 0, 0);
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
        var rep = assets.install(List.of(manifest));
        check("installs without errors (" + rep.errors().size() + ")", rep.errors().isEmpty());
        CairnRenderer renderer = new CairnRenderer(assets, new SwapService(assets));

        // sprites with a picture and a model, turned ones first (they check the most)
        List<String> turned = new ArrayList<>(), straight = new ArrayList<>();
        try (var s = Files.list(sprites)) {
            for (Path p : (Iterable<Path>) s.sorted()::iterator) {
                String n = p.getFileName().toString().replace(".png", "");
                var sm = assets.spriteModel(n);
                if (sm == null) continue;
                (Math.abs(sm.yaw()) > 1 ? turned : straight).add(n);
            }
        }
        List<String> pick = new ArrayList<>();
        for (int i = 0; pick.size() < count && (i < turned.size() || i < straight.size()); i++) {
            if (i < turned.size() && pick.size() < count) pick.add(turned.get(i));
            if (i < straight.size() && pick.size() < count) pick.add(straight.get(i));
        }
        System.out.println("  testing " + pick.size() + " sprites (" + Math.min(turned.size(), count / 2) + " turned)");

        // one per tile, 3 tiles apart, in rows of 6, rendered a row at a time
        CameraRig rig = new CameraRig();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        GlSmokeTest.tweak = f -> { f.vanilla = true; f.actors.clear(); f.shadowSize = 0; f.aoLevel = 0; f.grading = false; f.contactShadows = false; f.fogStart = 300; f.fogEnd = 400; };
        double sum = 0;
        int n = 0, good = 0;
        List<String> report = new ArrayList<>();
        int ver = 10;
        for (int i = 0; i < pick.size(); i++) {
            String name = pick.get(i);
            var sm = assets.spriteModel(name);
            int tx = 50, tz = 50;
            StaticBatch ground = scene(tx, tz, null, ver++);
            List<BoundObject> one = List.of(new BoundObject(i + 1, name, sm.model(), sm.yaw(), tx + 0.5f + sm.ox(), sm.lift(), tz + 0.5f + sm.oz(), 1f, 1f, 1f, sm.scale()));
            StaticBatch with = scene(tx, tz, one, ver++);
            CameraState iso = rig.pose(ViewMode.ISO, tx + 0.5f, tz + 0.5f, 0, 0.6f, -0.8f, orthoHalf, 22, 0.016f);
            int[] g = shot(renderer, ground, iso, W, Hh, fbo, 4, null);
            int[] m = shot(renderer, with, iso, W, Hh, fbo, 40, i < 12 ? out.resolve(name + ".png") : null);
            BufferedImage sp = ImageIO.read(sprites.resolve(name + ".png").toFile());
            // the sprite's frame: tile centre at the screen centre, the frame's bottom 32 px below it
            int left = W / 2 - sp.getWidth() / 2, top = Hh / 2 + 32 - sp.getHeight();
            double best = 0;
            for (int dy = -8; dy <= 8; dy++) for (int dx = -8; dx <= 8; dx++) {
                int inter = 0, uni = 0;
                for (int y = 0; y < sp.getHeight(); y++) for (int x = 0; x < sp.getWidth(); x++) {
                    boolean s = (sp.getRGB(x, y) >>> 24) > 40;
                    int X = left + x + dx, Y = top + y + dy;
                    boolean mm = X >= 0 && Y >= 0 && X < W && Y < Hh && differs(g[Y * W + X], m[Y * W + X]);
                    if (s && mm) inter++;
                    if (s || mm) uni++;
                }
                best = Math.max(best, uni == 0 ? 0 : inter / (double) uni);
            }
            sum += best;
            n++;
            if (best > 0.5) good++;
            report.add(String.format("%-40s yaw %6.1f  overlap %.2f", name, sm.yaw(), best));
        }
        report.forEach(r -> System.out.println("    " + r));
        double mean = n == 0 ? 0 : sum / n;
        check(String.format("the models stand where their sprites are drawn (mean outline overlap %.2f; %d of %d over 0.5)", mean, good, n),
                n > 0 && mean > 0.55 && good >= n * 0.8);

        System.out.println(GlSmokeTest.passed + " passed, " + GlSmokeTest.failed + " failed");
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(GlSmokeTest.failed > 0 ? 1 : 0);
    }

    static boolean differs(int a, int b) {
        int d = Math.abs(((a >> 16) & 255) - ((b >> 16) & 255)) + Math.abs(((a >> 8) & 255) - ((b >> 8) & 255)) + Math.abs((a & 255) - (b & 255));
        return d > 24;
    }

    static StaticBatch scene(int tx, int tz, List<BoundObject> bound, long version) {
        GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        for (int y = tz - 6; y <= tz + 6; y++) for (int x = tx - 6; x <= tx + 6; x++)
            g.color(0.36f, 0.45f, 0.24f).light(1f, 1f, 1f).horizontal(x, y, x + 1, y + 1, 0.002f, true);
        return g.build(version, bound == null ? new ArrayList<>() : bound, tx + 0.5f, tz + 0.5f, 10f);
    }

    static int[] shot(CairnRenderer r, StaticBatch s, CameraState cam, int W, int H, int fbo, int frames, Path file) throws Exception {
        for (int f = 0; f < frames; f++) { GlSmokeTest.renderFrame(r, s, cam, cam, 1f, -60f, -60f, 0f, 1f, W, H, fbo, null); Thread.sleep(3); }
        if (file != null) GlSmokeTest.write(file, fbo, W, H);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        int[] px = new int[W * H];
        // glReadPixels is bottom-up; the sprite maths is top-down
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int i = ((H - 1 - y) * W + x) * 4;
            px[y * W + x] = ((b.get(i) & 0xFF) << 16) | ((b.get(i + 1) & 0xFF) << 8) | (b.get(i + 2) & 0xFF);
        }
        return px;
    }
}

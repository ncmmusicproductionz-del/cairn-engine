/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.swap.SwapService;
import cairn.frame.FurnitureShapes;
import cairn.frame.GeometryBuilder;
import cairn.frame.Shaper;
import cairn.frame.StaticBatch;
import cairn.render.gl.GlBackend;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Every furniture kind, close up, with the plain meshes and with the fine ones (bevelled edges,
 * smooth round parts), textured with the material library: pictures for looking at, and checks
 * that the fine meshes are whole (no holes, no NaN), stay within a sensible triangle budget, and
 * look the same from afar.
 *
 * Usage: ShowroomTest <outDir> <mod 42 folder>
 */
public final class ShowroomTest {

    static final float H = CameraRig.LEVEL_HEIGHT;

    static void check(String what, boolean ok) { GlSmokeTest.check(what, ok, null); }

    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[0]), mod = Path.of(a[1]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "cairn-showroom", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = 1280, Hh = 720;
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

        // the material library
        cairn.render.gl.FileTextures ft = cairn.render.gl.FileTextures.INSTANCE;
        Map<String, String> want = new LinkedHashMap<>();
        try (var s = Files.list(mod.resolve("media/cairn/materials"))) {
            for (Path p : (Iterable<Path>) s::iterator) {
                String n = p.getFileName().toString();
                if (!n.endsWith(".png")) continue;
                String f = p.toString();
                ft.request(f + "#tile", () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), true, true);
                ft.request(f, () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), false, true);
                want.put(n.substring(0, n.length() - 4), f);
            }
        }
        StaticBatch empty = new GeometryBuilder(H).build(1, new ArrayList<>(), 0, 0, 10);
        CameraState c0 = cam(5, 1, 0);
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; if (System.getenv("NOCULL") != null) s.frustumCulling = false; };
        for (int i = 0; i < 400; i++) {
            boolean all = true;
            for (String f : want.values()) all &= ft.id(f) != 0 && ft.id(f + "#tile") != 0;
            if (all) break;
            GlSmokeTest.renderFrame(renderer, empty, c0, c0, 1f, 0, 0, 0f, -1f, W, Hh, fbo, null);
            Thread.sleep(10);
        }
        FurnitureShapes.Materials mats0 = new FurnitureShapes.Materials() {
            public cairn.frame.TexInfo tiling(String n) { String f = want.get(n); return f == null || ft.id(f + "#tile") == 0 ? null : GlSmokeTest.open(ft.id(f + "#tile")); }
            public cairn.frame.TexInfo picture(String n) { String f = want.get(n); return f == null || ft.id(f) == 0 ? null : GlSmokeTest.open(ft.id(f)); }
        };

        FurnitureShapes.Materials mats = mats0;
        if (System.getenv("NOMATS") != null) mats = new FurnitureShapes.Materials() {
            public cairn.frame.TexInfo tiling(String n) { return null; }
            public cairn.frame.TexInfo picture(String n) { return null; }
        };
        StaticBatch plain = scene(mats, false, 10), fine = scene(mats, true, 11);
        check("every furniture kind built, plain " + plain.vertexCount / 3 + " / fine " + fine.vertexCount / 3 + " triangles",
                plain.vertexCount > 0 && fine.vertexCount > plain.vertexCount);
        float ratio = fine.vertexCount / (float) plain.vertexCount;
        check(String.format("fine meshes cost %.1fx the triangles (at most 5x, near the camera only)", ratio), ratio < 5f);
        boolean finite = true;
        ByteBuffer v = fine.vertices;
        for (int i = 0; i < fine.vertexCount && finite; i++) {
            for (int k = 0; k < 3; k++) finite &= Float.isFinite(v.getFloat(i * 48 + k * 4));
            float nx = v.get(i * 48 + 12) / 127f, ny = v.get(i * 48 + 13) / 127f, nz = v.get(i * 48 + 14) / 127f;
            float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            finite &= l > 0.9f && l < 1.1f;
        }
        check("every fine vertex has a real position and a unit normal", finite);

        // every kind on its own, close up, from the front-right a little above
        FurnitureShapes.Kind[] kinds = FurnitureShapes.Kind.values();
        int rows = (kinds.length + 9) / 10;
        double far, near = 0;
        shot(renderer, plain, cam(0, 0, 0), W / 2, Hh / 2, fbo, null);   // warm up (shaders, shadow map)
        for (int i = 0; i < kinds.length; i++) {
            float cx = (i % 10) * 4f + 0.5f, cz = (i / 10) * 4f + 0.5f, h = Math.min(2.2f, height(kinds[i]));
            float d = 1.4f + h * 0.9f;
            CameraState cam = new CameraState(false, cx + d * 0.55f, h * 0.75f + 0.7f, cz + d, cx, h * 0.42f, cz, 55f, 0, 0.05f, 60f);
            String n = kinds[i].name().toLowerCase();
            int[] p = shot(renderer, plain, cam, W / 2, Hh / 2, fbo, out.resolve(n + "_plain.png"));
            int[] f = shot(renderer, fine, cam, W / 2, Hh / 2, fbo, out.resolve(n + "_fine.png"));
            near += PackingTest.diff(p, f);
        }
        near /= kinds.length;
        // from far away (the overview), they look the same
        CameraState high = new CameraState(false, 20f, 70f, rows * 4 + 50f, 20f, 0f, rows * 2f, 50f, 0, 0.1f, 400f);
        int[] p = shot(renderer, plain, high, W, Hh, fbo, out.resolve("far_plain.png"));
        int[] f = shot(renderer, fine, high, W, Hh, fbo, out.resolve("far_fine.png"));
        far = PackingTest.diff(p, f);
        check(String.format("close up the fine meshes show (%.1f per mille of pixels clearly changed)", near), near > 1.0);
        check(String.format("from far away the shapes stay the same (%.2f per mille)", far), far < 15.0);

        // trees: the game's picture on two crossed planes, and with a full crown
        if (a.length > 2) {
            FlickerTest.loadAtlas(Path.of(a[2]));
            cairn.frame.TexInfo maple = FlickerTest.t("e_redmapleJUMBO_1_8");
            StaticBatch flat = trees(maple, false, 20), full = trees(maple, true, 21);
            check("tree crowns add a few planes per tree (" + (full.vertexCount - flat.vertexCount) / 6 / 6 + " quads each)",
                    full.vertexCount > flat.vertexCount && full.vertexCount - flat.vertexCount <= 6 * 6 * 6);
            CameraState side = new CameraState(false, 9f, 1.8f, 12f, 3.5f, 2.6f, 3.5f, 60f, 0, 0.05f, 80f);
            CameraState top = new CameraState(false, 3.6f, 16f, 9.5f, 3.5f, 0f, 3.6f, 55f, 0, 0.05f, 80f);
            int[] s1 = shot(renderer, flat, side, W, Hh, fbo, out.resolve("trees_side_plain.png"));
            int[] s2 = shot(renderer, full, side, W, Hh, fbo, out.resolve("trees_side_crown.png"));
            int[] t1 = shot(renderer, flat, top, W, Hh, fbo, out.resolve("trees_top_plain.png"));
            int[] t2 = shot(renderer, full, top, W, Hh, fbo, out.resolve("trees_top_crown.png"));
            int leafFlat = leafy(t1), leafFull = leafy(t2);
            check("from above, the crowns cover more ground with leaves (" + leafFlat + " -> " + leafFull + " pixels)", leafFull > leafFlat * 1.3);
            check("from the side they look fuller too (" + leafy(s1) + " -> " + leafy(s2) + ")", leafy(s2) > leafy(s1));
        }

        // the detail area: pieces far from the middle get the plain mesh
        GeometryBuilder g = new GeometryBuilder(H).detailAround(0, 0, 20);
        check("detail area: near is fine, far is plain", g.fine(5, 5) && !g.fine(30, 0));
        check("fine meshes off: plain everywhere", !new GeometryBuilder(H).detailNowhere().fine(0, 0));

        System.out.println(GlSmokeTest.passed + " passed, " + GlSmokeTest.failed + " failed");
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(GlSmokeTest.failed > 0 ? 1 : 0);
    }

    /** A camera at the front of row r, looking at it from a little above. */
    static CameraState cam(float x, float z, int unused) {
        return new CameraState(false, x, 2.6f, z + 5.6f, x, 0.5f, z, 60f, 0, 0.05f, 100f);
    }

    /** Six maples, as WorldScanner draws them (crown: the leaves' extra planes). */
    static StaticBatch trees(cairn.frame.TexInfo t, boolean crown, long version) {
        GeometryBuilder g = new GeometryBuilder(H);
        for (int y = -6; y <= 12; y++) for (int x = -6; x <= 14; x++) g.color(0.4f, 0.5f, 0.3f).light(1, 1, 1).horizontal(x, y, x + 1, y + 1, 0.002f, true);
        int[][] at = {{1, 1}, {4, 1}, {2, 4}, {6, 3}, {5, 6}, {1, 6}};
        for (int[] p : at) {
            FlickerTest.boards = 0;
            FlickerTest.billboard(g, t, p[0], p[1], 0);
            if (crown) cairn.frame.TreeCrown.add(g, t, p[0], p[1], 0, H);
        }
        return g.build(version, new ArrayList<>(), 3.5f, 3.5f, 20f);
    }

    /** Pixels that look like red leaves. */
    static int leafy(int[] img) {
        int n = 0;
        for (int c : img) { int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255; if (r > g + 50 && r > b + 50) n++; }
        return n;
    }

    static float height(FurnitureShapes.Kind k) {
        return switch (k) {
            case FRIDGE, WARDROBE -> 1.8f; case BOOKCASE, SHELF -> 1.7f; case LAMP -> 1.5f; case STREET_LIGHT, UTILITY_POLE -> 4.5f;
            case VENDING -> 1.9f; case DUMPSTER, GENERATOR -> 1.2f; case STOP_SIGN -> 2.2f;
            case MAILBOX, POSTBOX, HYDRANT, PARKING_METER, TRASH_BIN, BARREL, PLANT_POT -> 1.0f;
            case LIGHT_SWITCH, WALL_PHONE, WALL_LAMP -> 2.4f; default -> 0.9f;
        };
    }

    static StaticBatch scene(FurnitureShapes.Materials mats, boolean fine, long version) {
        GeometryBuilder g = new GeometryBuilder(H);
        if (fine) g.detailEverywhere(); else g.detailNowhere();
        FurnitureShapes.Kind[] kinds = FurnitureShapes.Kind.values();
        int rows = (kinds.length + 9) / 10;
        for (int y = -4; y <= rows * 4 + 4; y++)
            for (int x = -4; x <= 44; x++) g.color(0.55f, 0.52f, 0.47f).light(1, 1, 1).horizontal(x, y, x + 1, y + 1, 0.002f, true);
        Shaper sh = new Shaper(g);
        float[] l = {1, 1, 1};
        float[][] tints = {{0.85f, 0.85f, 0.82f}, {0.6f, 0.2f, 0.18f}, {0.25f, 0.35f, 0.55f}, {0.45f, 0.32f, 0.2f}};
        for (int i = 0; i < kinds.length; i++) {
            float gx = (i % 10) * 4f, gy = (i / 10) * 4f;
            var k = kinds[i];
            float h = height(k);
            if (k.name().startsWith("WALL_") || k == FurnitureShapes.Kind.LIGHT_SWITCH) {
                sh.place(gx + 0.5f, 0, gy + 0.5f, 0).light(l).color(0.8f, 0.76f, 0.68f);
                sh.box(null, -0.5f, 0.5f, 0, 1.6f, -0.6f, -0.5f);
            }
            FurnitureShapes.build(sh, new FurnitureShapes.Piece(k, gx + 0.5f, gy + 0.5f, 0, 0, h, tints[i % tints.length],
                    k == FurnitureShapes.Kind.LAMP, false, false, false, false), mats, l);
        }
        FurnitureShapes.lamps = null;
        return g.build(version, new ArrayList<>(), 20f, rows * 2f, 60f);
    }

    static int[] shot(CairnRenderer r, StaticBatch s, CameraState cam, int W, int H, int fbo, Path file) throws Exception {
        for (int f = 0; f < 6; f++) GlSmokeTest.renderFrame(r, s, cam, cam, 1f, -50f, -50f, 0f, 1f, W, H, fbo, null);
        if (file != null) GlSmokeTest.write(file, fbo, W, H);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        int[] px = new int[W * H];
        for (int i = 0; i < W * H; i++) px[i] = ((b.get(i * 4) & 0xFF) << 16) | ((b.get(i * 4 + 1) & 0xFF) << 8) | (b.get(i * 4 + 2) & 0xFF);
        return px;
    }
}

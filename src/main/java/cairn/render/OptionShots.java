package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.pack.PackDiscovery;
import cairn.asset.swap.SwapService;
import cairn.frame.FrameSnapshot;
import cairn.frame.GeometryBuilder;
import cairn.frame.StaticBatch;
import cairn.host.CairnSettings;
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
import java.util.function.Consumer;

import static cairn.render.GlSmokeTest.*;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * The Cairn360 Editor's option pictures: each option that can show in Cairn's test scene, drawn by
 * the real renderer at several values. Each is compared with the option's first picture so a
 * setting that changes nothing here is reported, not shown.
 * Run with -Duser.home=<an empty folder>, so the player's own settings are never touched.
 */
public final class OptionShots {
    static final int W = 960, H = 540;
    static CairnRenderer renderer;
    static int fbo;
    static Path out;
    static final StringBuilder json = new StringBuilder("{\n");
    static boolean firstKey = true;

    record View(String name, StaticBatch scene, CameraState cam, Consumer<FrameSnapshot> base, boolean mouse) {}

    static BufferedImage grab(View v, Consumer<FrameSnapshot> t, int frames) throws Exception {
        tweak = s -> {
            s.fogStart = 45; s.fogEnd = 78; s.viewRadius = 30; s.hour = 14f;
            s.compass = false;
            sun(s, -0.7f, 0.5f, 0.45f);
            if (v.base() != null) v.base().accept(s);
            if (t != null) t.accept(s);
        };
        mouseLook = v.mouse();
        for (int f = 0; f < frames; f++) renderFrame(renderer, v.scene(), v.cam(), v.cam(), 1f, 30f, 30f, 0f, -1f, W, H, fbo, null);
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glPixelStorei(GL_PACK_ALIGNMENT, 1);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        BufferedImage im = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int i = (x + (H - 1 - y) * W) * 4;
            im.setRGB(x, y, (b.get(i) & 255) << 16 | (b.get(i + 1) & 255) << 8 | (b.get(i + 2) & 255));
        }
        return im;
    }

    static float diff(BufferedImage a, BufferedImage b) {
        long sum = 0;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            int p = a.getRGB(x, y), q = b.getRGB(x, y);
            sum += Math.abs((p >> 16 & 255) - (q >> 16 & 255)) + Math.abs((p >> 8 & 255) - (q >> 8 & 255)) + Math.abs((p & 255) - (q & 255));
        }
        return sum / (float) (W * H * 3);
    }

    /** One picture of a variant: caption, the settings it needs, and any change to the frame. */
    record Var(String caption, String[] settings, Consumer<FrameSnapshot> t) {}
    static Var v(String caption, String key, String value) { return new Var(caption, new String[]{key, value}, null); }
    static Var v(String caption, Consumer<FrameSnapshot> t) { return new Var(caption, new String[0], t); }

    static void option(String key, View view, Var... vars) throws Exception {
        option(key, view, 8, vars);
    }

    static void option(String key, View view, int frames, Var... vars) throws Exception {
        StringBuilder rows = new StringBuilder();
        BufferedImage first = null;
        float most = 0;
        for (int i = 0; i < vars.length; i++) {
            Var var = vars[i];
            for (int k = 0; k + 1 < var.settings().length; k += 2) CairnSettings.set(var.settings()[k], var.settings()[k + 1]);
            BufferedImage im = grab(view, var.t(), frames);
            for (int k = 0; k + 1 < var.settings().length; k += 2) CairnSettings.set(var.settings()[k], "");
            float d = first == null ? 0 : diff(first, im);
            if (first == null) first = im;
            most = Math.max(most, d);
            String file = key.replace('.', '_') + "_" + i + ".jpg";
            ImageIO.write(im, "jpg", out.resolve(file).toFile());
            rows.append(i == 0 ? "" : ",").append("{\"file\":\"").append(file).append("\",\"cap\":\"").append(var.caption().replace("\"", "'"))
                    .append("\",\"diff\":").append(String.format(java.util.Locale.ROOT, "%.3f", d)).append("}");
        }
        json.append(firstKey ? "" : ",\n").append("\"").append(key).append("\":{\"view\":\"").append(view.name()).append("\",\"most\":")
                .append(String.format(java.util.Locale.ROOT, "%.3f", most)).append(",\"shots\":[").append(rows).append("]}");
        firstKey = false;
        System.out.printf("%-22s %-10s most changed %.3f%n", key, view.name(), most);
    }

    static void slider(String key, View view, String... valueCaption) throws Exception {
        Var[] vars = new Var[valueCaption.length / 2];
        for (int i = 0; i < vars.length; i++) vars[i] = v(valueCaption[i * 2 + 1], key, valueCaption[i * 2]);
        option(key, view, vars);
    }

    public static void main(String[] args) throws Exception {
        out = Path.of(args[0]);
        Path mod = Path.of(args[1]);
        Path packs = Path.of(args[2]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(W, H, "cairn-shots", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        System.out.println("GL: " + glGetString(GL_RENDERER));
        int gameFbo = glGenFramebuffers();
        int gameTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gameTex, 0);
        fbo = gameFbo;

        atomics.shaders.AtomicShaders.setRoot(out.resolve("../zomboid"));
        cairn.render.ext.ArfLink.init();
        AssetRegistry assets = new AssetRegistry(cairn.render.gl.GlBackend.INSTANCE, AssetConfig.defaults());
        SwapService swaps = new SwapService(assets);
        var found0 = PackDiscovery.discover(List.of(packs, mod));
        var rep = assets.install(found0.packs());
        swaps.installPackLayers(rep.swapLayers());
        renderer = new CairnRenderer(assets, swaps);
        CameraRig rig = new CameraRig();
        float orthoHalf = H * 0.5f * (float) Math.sqrt(2) / 128f;
        skyPath = mod.resolve("media/cairn/sky/skybox_clear.png").toString();

        cairn.render.gl.FileTextures ft = cairn.render.gl.FileTextures.INSTANCE;
        java.util.Map<String, String> want = new java.util.LinkedHashMap<>();
        String[] names = {"cabinet_shaker_white", "cabinet_oak_panel", "wood_painted_white", "wood_oak", "wood_walnut", "stone_countertop",
                "metal_brushed", "enamel_white", "fridge_front", "stove_front", "microwave_front", "plastic_black", "plastic_white",
                "glass_frosted", "fabric_grey", "fabric_beige", "bedding_white", "drawers_white", "drawers_oak", "drawers_walnut",
                "books_row", "porcelain", "tv_screen", "metal_painted_grey"};
        for (String n : names) {
            String f = mod.resolve("media/cairn/materials/" + n + ".png").toString();
            ft.request(f + "#tile", () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), true, true);
            ft.request(f, () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), false, true);
            want.put(n, f);
        }
        ft.request("gen:shingles", cairn.frame.ProceduralTextures::shingles, true, true);
        ft.request("gen:chainlink", cairn.frame.ProceduralTextures::chainLink, true, true);
        StaticBatch empty = new GeometryBuilder(CameraRig.LEVEL_HEIGHT).build(60, List.of(), 3f, 5f, 22);
        CameraState cam0 = rig.pose(ViewMode.THIRD, 3f, 7.5f, 0, 0f, -1f, orthoHalf, 22, 0.016f);
        for (int i = 0; i < 200; i++) {
            boolean all = ft.id("gen:shingles") != 0 && ft.id("gen:chainlink") != 0;
            for (String f : want.values()) all &= ft.id(f) != 0 && ft.id(f + "#tile") != 0;
            if (all) break;
            renderFrame(renderer, empty, cam0, cam0, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, null);
            Thread.sleep(20);
        }
        cairn.frame.FurnitureShapes.Materials mats = new cairn.frame.FurnitureShapes.Materials() {
            public cairn.frame.TexInfo tiling(String n) { String f = want.get(n); return f == null || ft.id(f + "#tile") == 0 ? null : open(ft.id(f + "#tile")); }
            public cairn.frame.TexInfo picture(String n) { String f = want.get(n); return f == null || ft.id(f) == 0 ? null : open(ft.id(f)); }
        };
        GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        for (int y = -12; y <= 16; y++)
            for (int x = -12; x <= 20; x++) g.color(0.55f, 0.5f, 0.44f).light(1, 1, 1).horizontal(x, y, x + 1, y + 1, 0.002f, true);
        cairn.frame.Shaper sh = new cairn.frame.Shaper(g);
        cairn.frame.FurnitureShapes.Kind[] kinds = cairn.frame.FurnitureShapes.Kind.values();
        float[] l = {1, 1, 1};
        float[][] tints = {{0.85f, 0.85f, 0.82f}, {0.6f, 0.2f, 0.18f}, {0.25f, 0.35f, 0.55f}, {0.45f, 0.32f, 0.2f}};
        for (int i = 0; i < kinds.length; i++) {
            int gx = (i % 10) * 2, gy = (i / 10) * 2;
            var k = kinds[i];
            if (System.getenv("SKIP") != null && k.name().matches(System.getenv("SKIP"))) continue;
            float h = switch (k) { case FRIDGE, WARDROBE -> 1.8f; case BOOKCASE, SHELF -> 1.7f; case LAMP -> 1.5f; case STREET_LIGHT -> 4.5f; case VENDING -> 1.9f; case DUMPSTER, GENERATOR -> 1.2f; case STOP_SIGN -> 2.2f; case MAILBOX, POSTBOX, HYDRANT, PARKING_METER, TRASH_BIN, BARREL, PLANT_POT -> 1.0f; case LIGHT_SWITCH, WALL_PHONE, WALL_LAMP -> 2.4f; default -> 0.9f; };
            if (k.name().startsWith("WALL_") || k == cairn.frame.FurnitureShapes.Kind.LIGHT_SWITCH) {
                sh.place(gx + 0.5f, 0, gy + 0.5f, 0).light(l).color(0.8f, 0.76f, 0.68f);
                sh.box(null, -0.5f, 0.5f, 0, 1.6f, -0.6f, -0.5f);
            }
            cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(k, gx + 0.5f, gy + 0.5f, 0, 0, h, tints[i % tints.length],
                    k == cairn.frame.FurnitureShapes.Kind.LAMP || k == cairn.frame.FurnitureShapes.Kind.STREET_LIGHT, false, false, false, false), mats, l);
        }
        // a 3-tile sofa and a 2-tile bed made of joined pieces
        for (int i = 0; i < 3; i++) cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.SOFA,
                0.5f + i, 13.5f, 0, 0, 0.9f, tints[2], false, i > 0, i < 2, false, false), mats, l);
        for (int i = 0; i < 2; i++) cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.BED,
                12.5f, 10.5f + i, 0, 0, 0.9f, tints[1], false, false, false, i == 1, i == 0), mats, l);
        // a wall with a framed window and a framed door
        sh.place(0, 0, 0, 0).light(l).color(0.8f, 0.76f, 0.68f);
        float lh0 = CameraRig.LEVEL_HEIGHT;
        sh.place(2.5f, 0, 14.5f, 0).light(l).color(0.8f, 0.76f, 0.68f);
        sh.box(null, -1.5f, -0.4f, 0, lh0 * 0.98f, -0.05f, 0.05f);
        sh.box(null, -0.4f, 0.4f, 0, lh0 * 0.33f, -0.05f, 0.05f);
        sh.box(null, -0.4f, 0.4f, lh0 * 0.8f, lh0 * 0.98f, -0.05f, 0.05f);
        sh.box(null, 0.4f, 0.6f, 0, lh0 * 0.98f, -0.05f, 0.05f);
        sh.box(null, 0.6f, 1.4f, lh0 * 0.84f, lh0 * 0.98f, -0.05f, 0.05f);
        sh.box(null, 1.4f, 2.5f, 0, lh0 * 0.98f, -0.05f, 0.05f);
        sh.place(2.5f, 0, 14.5f, 0);
        cairn.frame.FurnitureShapes.windowFrame(sh, mats, lh0, l);
        sh.place(3.5f, 0, 14.5f, 0);
        cairn.frame.FurnitureShapes.doorFrame(sh, mats, lh0, l);
        // a chain-link fence run (same mesh as the scanner's)
        cairn.frame.TexInfo mesh = open(ft.id("gen:chainlink"));
        for (int i = 0; i < 4; i++) {
            float fx = 6f + i, fz = 15.5f;
            g.texture(mesh).color(0.82f, 0.83f, 0.85f).light(1, 1, 1);
            float top = 1.5f, kk = 2f;
            g.quadUV(fx, 0.04f, fz, 0, (top - 0.04f) * kk, fx + 1, 0.04f, fz, kk, (top - 0.04f) * kk, fx + 1, top, fz, kk, 0, fx, top, fz, 0, 0, 0, 0, 1);
            g.quadUV(fx + 1, 0.04f, fz, kk, (top - 0.04f) * kk, fx, 0.04f, fz, 0, (top - 0.04f) * kk, fx, top, fz, 0, 0, fx + 1, top, fz, kk, 0, 0, 0, -1);
            g.untextured().color(0.62f, 0.63f, 0.65f).box(fx, 0, fz, 0.035f, top + 0.06f, 0.035f, 0, false);
        }
        // roofs: an L-shaped hip roof and a gable roof, on walls one floor high
        boolean[][] L = new boolean[7][8];
        for (int y = 0; y < 7; y++) for (int x = 0; x < 8; x++) L[y][x] = x < 4 || y < 3;
        boolean[][] R = new boolean[5][8];
        for (boolean[] row : R) java.util.Arrays.fill(row, true);
        cairn.frame.TexInfo sh2 = open(ft.id("gen:shingles"));
        float lh = CameraRig.LEVEL_HEIGHT;
        roofWalls(g, L, -10, 0, lh);
        roofWalls(g, R, 8, 12, lh);
        cairn.frame.RoofMesh.build(g, L, -10, 0, lh, cairn.frame.RoofMesh.Style.house(), sh2, new float[]{0.42f, 0.25f, 0.2f}, new float[]{0.75f, 0.7f, 0.6f}, l);
        cairn.frame.RoofMesh.build(g, R, 8, 12, lh, cairn.frame.RoofMesh.Style.house(), sh2, new float[]{0.3f, 0.3f, 0.33f}, new float[]{0.75f, 0.7f, 0.6f}, l);
        // a stand-in character for the third-person camera shots
        g.layer(0).untextured().color(0.75f, 0.2f, 0.18f).box(9f, 0f, 13f, 0.22f, 1.75f, 0.14f, 0, false);
        StaticBatch scene = g.build(61, List.of(), 6f, 4f, 30);

        float[][] lamps = {{2.5f, 2.5f}, {7.5f, 3.5f}, {5.5f, 6.4f}};
        GeometryBuilder n = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        List<float[]> found = new ArrayList<>();
        cairn.frame.FurnitureShapes.lamps = (x, y, z, rad, r, gg, b) -> found.add(new float[]{x, y, z, rad, r, gg, b, 0});
        for (int y = -6; y <= 14; y++)
            for (int x = -6; x <= 16; x++) {
                float lit = 0.07f;
                for (float[] lp : lamps) {
                    float d = (float) Math.hypot(x + 0.5f - lp[0], y + 0.5f - lp[1]);
                    lit = Math.max(lit, 0.85f * Math.max(0f, 1f - d / 6f));
                }
                boolean road = y >= 0 && y <= 1;
                n.color(road ? 0.3f : 0.45f, road ? 0.3f : 0.52f, road ? 0.31f : 0.33f).light(lit, lit * 0.92f, lit * 0.8f)
                        .horizontal(x, y, x + 1, y + 1, 0.002f, true);
            }
        cairn.frame.Shaper sn = new cairn.frame.Shaper(n);
        float[] dark2 = {0.12f, 0.12f, 0.14f}, warm = {0.8f, 0.72f, 0.6f};
        cairn.frame.FurnitureShapes.build(sn, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.STREET_LIGHT,
                2.5f, 2.5f, 0, (float) Math.PI, 4.5f, new float[]{0.5f, 0.5f, 0.5f}, true, false, false, false, false), mats, dark2);
        cairn.frame.FurnitureShapes.build(sn, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.LAMP,
                7.5f, 3.5f, 0, 0, 1.5f, new float[]{0.85f, 0.8f, 0.7f}, true, false, false, false, false), mats, warm);
        // a house front with the wall lamp and a lit window
        float lhN = CameraRig.LEVEL_HEIGHT;
        sn.place(5.5f, 0, 7f, 0).light(dark2).color(0.75f, 0.7f, 0.62f);
        sn.box(null, -3.5f, -0.4f, 0, lhN, -0.05f, 0.05f);
        sn.box(null, -0.4f, 0.4f, 0, lhN * 0.33f, -0.05f, 0.05f);
        sn.box(null, -0.4f, 0.4f, lhN * 0.8f, lhN, -0.05f, 0.05f);
        sn.box(null, 0.4f, 3.5f, 0, lhN, -0.05f, 0.05f);
        sn.light(new float[]{1.1f, 0.95f, 0.7f}).color(0.9f, 0.85f, 0.7f).box(null, -0.4f, 0.4f, lhN * 0.33f, lhN * 0.8f, -0.01f, 0.01f);
        cairn.frame.FurnitureShapes.build(sn, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.WALL_LAMP,
                4.0f, 6.55f, 0, (float) Math.PI, 2.4f, new float[]{0.85f, 0.8f, 0.7f}, true, false, false, false, false), mats, dark2);
        cairn.frame.FurnitureShapes.lamps = null;
        StaticBatch night = n.build(70, List.of(), 5f, 4f, 30);
        night.lamps = new float[found.size() * StaticBatch.LAMP_STRIDE];
        for (int i = 0; i < found.size(); i++) System.arraycopy(found.get(i), 0, night.lamps, i * 8, 8);
        night.lampCount = found.size();

        // ---------------------------------------------------------------- views
        CameraState overCam = new CameraState(false, 9f, 9f, 17f, 9f, 0.6f, 4.5f, 60f, 0, 0.1f, 80f);
        CameraState closeCam = new CameraState(false, 3.5f, 2.2f, 5.5f, 3.5f, 0.6f, 0.5f, 60f, 0, 0.1f, 80f);
        CameraState isoCam = rig.pose(ViewMode.ISO, 2f, 6f, 0, 0f, -1f, orthoHalf * 2.4f, 30, 0.016f);
        CameraState sunCam = new CameraState(false, 18f, 1.7f, 3f, 11f, 6f, 7.5f, 70f, 0, 0.1f, 80f);
        CameraState firstCam = new CameraState(false, 9f, 1.6f, 11.5f, 9f, 1.3f, 3f, 90f, 0, 0.05f, 80f);
        CameraState streetCam = new CameraState(false, 5f, 2.6f, -4.5f, 5f, 1.0f, 4f, 60f, 0, 0.1f, 80f);
        CameraState pondCam = new CameraState(false, 5.5f, 5f, -4f, 5.5f, 0f, 5f, 60f, 0, 0.1f, 80f);
        CameraState roofCam = new CameraState(false, 1f, 7f, 13f, -6f, 2.5f, 3.5f, 60f, 0, 0.1f, 80f);

        Consumer<FrameSnapshot> nightSky = s -> {
            sun(s, 0.3f, 0.08f, 0.35f);
            s.daylight = 0.03f;
            s.sky[0] = 0.006f; s.sky[1] = 0.008f; s.sky[2] = 0.016f;
            s.skyBrightness = 0.1f;
            for (int i = 0; i < s.actors.count; i++) { s.actors.lr[i] = 0.3f; s.actors.lg[i] = 0.3f; s.actors.lb[i] = 0.3f; }
        };
        Consumer<FrameSnapshot> rainy = s -> {
            s.rain = 0.8f; s.wetness = 0.9f; s.weatherFx = true; s.particleBudget = 5000; s.time = 2f;
            s.weatherX = 9f; s.weatherY = 0f; s.weatherZ = 5f; s.windSpeed = 0.3f;
            s.sky[0] = 0.28f; s.sky[1] = 0.3f; s.sky[2] = 0.34f;
        };
        View over = new View("overview", scene, overCam, null, false);
        View close = new View("close", scene, closeCam, null, false);
        View iso = new View("iso", scene, isoCam, null, false);
        View sunV = new View("toward the sun", scene, sunCam, null, false);
        View first = new View("first person", scene, firstCam, null, true);
        View night2 = new View("night", night, streetCam, nightSky, false);
        View rain = new View("rain", scene, overCam, rainy, false);
        View rainIso = new View("rain, iso", scene, isoCam, s -> { rainy.accept(s); s.particleBudget = 0; }, false);
        View pond = new View("water", WaterTest.scene(), pondCam, s -> { s.time = 3f; s.windSpeed = 0.7f; s.fogStart = 60; s.fogEnd = 90; }, false);
        View roofs = new View("roofs", scene, roofCam, null, false);

        // let the textures and the sky finish loading
        for (int i = 0; i < 60; i++) { grab(over, null, 1); Thread.sleep(20); }

        // how much two identical frames differ: anything near this means no real change
        System.out.printf("noise floor %.3f%n", diff(grab(over, null, 8), grab(over, null, 8)));

        // ---------------------------------------------------------------- Look tab
        slider("look.exposure", over, "-1.5", "-1.5 EV", "0", "0 (default)", "1.5", "+1.5 EV");
        slider("look.contrast", over, "0.6", "0.6", "1", "1 (default)", "1.5", "1.5");
        slider("look.saturation", over, "0", "0", "1", "1 (default)", "2", "2");
        slider("look.warmth", over, "-1", "Cool", "0", "0 (default)", "1", "Warm");
        slider("look.tint", over, "-1", "Green", "0", "0 (default)", "1", "Magenta");
        slider("look.tonemap", over, "1", "Cairn", "2", "Filmic", "3", "Neutral");
        slider("look.bloom", sunV, "0", "0", "0.5", "0.5 (default)", "2", "2");
        slider("look.sharpen", close, "0", "0", "0.3", "0.3 (default)", "1", "1");
        slider("look.vignette", over, "0", "0", "1", "1 (default)", "2", "2");
        slider("look.grain", close, "0", "0 (default)", "1", "1");
        slider("look.fringe", over, "0", "0 (default)", "1", "1");
        slider("look.shafts", sunV, "0", "0", "0.4", "0.4 (default)", "1.5", "1.5");
        slider("look.volumetric", sunV, "0", "0", "0.5", "0.5 (default)", "1.5", "1.5");
        slider("look.mist", over, "0", "0", "0.25", "0.25 (default)", "1", "1");
        slider("look.dof", iso, "0", "0 (default)", "1", "1");
        slider("look.aoStrength", close, "0", "0", "1", "1 (default)", "2", "2");
        slider("look.bounce", close, "0", "0", "0.6", "0.6 (default)", "1.5", "1.5");
        slider("look.lampHaze", night2, "0", "0", "0.6", "0.6 (default)", "1.5", "1.5");
        View cloudy = new View("iso with clouds", scene, isoCam, s -> { s.cloudCover = 0.8f; s.windSpeed = 0.5f; }, false);
        slider("look.cloudShadow", cloudy, "0", "0", "0.5", "0.5 (default)", "1", "1");
        slider("look.wet", rainIso, "0", "0", "0.7", "0.7 (default)", "1", "1");
        slider("look.panini", first, "0", "0", "0.5", "0.5 (default)", "1", "1");

        // ---------------------------------------------------------------- Graphics and Engine switches
        option("ambientOcclusion", close, v("On", s -> s.aoLevel = 1), v("Off", s -> s.aoLevel = 0));
        option("antiAliasing", roofs, v("On", s -> { s.msaa = 4; s.alphaToCoverage = true; }), v("Off", s -> { s.msaa = 0; s.alphaToCoverage = false; }));
        option("textureFilter", over, v("On", s -> s.footprintFilter = true), v("Off", s -> s.footprintFilter = false));
        option("smoothMips", over, v("Off", s -> s.smoothTextures = false), v("On", s -> s.smoothTextures = true));
        option("cinematicColor", over, v("On", s -> s.grading = true), v("Off", s -> s.grading = false));
        option("surfaceDetail", close, v("On", s -> s.surfaceDetail = true), v("Off", s -> s.surfaceDetail = false));
        option("weather3d", rain, v("On", s -> s.weatherFx = true), v("Off", s -> s.weatherFx = false));
        option("rainParticles", rain, v("1,000 drops", s -> s.particleBudget = 1000), v("8,000 drops", s -> s.particleBudget = 8000));
        option("autumnLeaves", over, v("Off", s -> s.leaves = 0f), v("On", s -> { s.leaves = 1f; s.time = 2f; s.weatherX = 9f; s.weatherZ = 5f; s.windSpeed = 0.5f; }));
        option("lightCones", night2,
                v("On", s -> s.addSpot(5f, 1.5f, -3f, 12f, 0f, -0.15f, 1f, 0.92f, 1f, 0.95f, 0.8f, 0.97f)),
                v("Off", s -> { s.lightCones = false; s.addSpot(5f, 1.5f, -3f, 12f, 0f, -0.15f, 1f, 0.92f, 1f, 0.95f, 0.8f, 0.97f); }));
        slider("lampShadows", night2, "true", "On", "false", "Off");
        option("skyClouds", new View("sky", scene, sunCam, s -> { s.cloudCover = 0.7f; s.windSpeed = 0.4f; s.time = 5f; }, false),
                v("On", "skyClouds", "true"), v("Off", "skyClouds", "false"));
        slider("fftWater", pond, "true", "On", "false", "Off");
        option("temporalUpscale", over, 14, v("Off, at 60% scale", new Consumer<FrameSnapshot>() { public void accept(FrameSnapshot s) { s.renderScale = 0.6f; s.temporalUpscale = false; } }),
                v("On, at 60% scale", s -> { s.renderScale = 0.6f; s.temporalUpscale = true; }));
        option("compass", over, v("On", s -> s.compass = true), v("Off", s -> s.compass = false));
        option("compassCorner", over, v("Top right", s -> { s.compass = true; s.compassCorner = 0; }), v("Top left", s -> { s.compass = true; s.compassCorner = 1; }));
        option("compassSize", over, v("0.5", s -> { s.compass = true; s.compassScale = 0.5f; }), v("2", s -> { s.compass = true; s.compassScale = 2f; }));
        option("crosshair", first, v("On", s -> s.crosshair = true), v("Off", s -> s.crosshair = false));
        for (int[] fov : new int[][]{{0}}) {
            View a = new View("first person", scene, new CameraState(false, 9f, 1.6f, 11.5f, 9f, 1.3f, 3f, 50f, 0, 0.05f, 80f), null, false);
            View b = new View("first person", scene, new CameraState(false, 9f, 1.6f, 11.5f, 9f, 1.3f, 3f, 75f, 0, 0.05f, 80f), null, false);
            View c = new View("first person", scene, new CameraState(false, 9f, 1.6f, 11.5f, 9f, 1.3f, 3f, 110f, 0, 0.05f, 80f), null, false);
            // three different cameras, so saved by hand into one option
            ImageIO.write(grab(a, null, 8), "jpg", out.resolve("fov_0.jpg").toFile());
            ImageIO.write(grab(b, null, 8), "jpg", out.resolve("fov_1.jpg").toFile());
            ImageIO.write(grab(c, null, 8), "jpg", out.resolve("fov_2.jpg").toFile());
            json.append(",\n\"fov\":{\"view\":\"first person\",\"most\":9,\"shots\":[{\"file\":\"fov_0.jpg\",\"cap\":\"50\",\"diff\":9},{\"file\":\"fov_1.jpg\",\"cap\":\"75\",\"diff\":9},{\"file\":\"fov_2.jpg\",\"cap\":\"110\",\"diff\":9}]}");
        }

        // ---------------------------------------------------------------- Experimental screen effects
        String[] fxNames = ExtraFx.NAMES;
        for (int i = 0; i < fxNames.length; i++) {
            int bit = 1 << i;
            option(fxNames[i], over, v("Off", s -> s.fxMask = 0), v("On", s -> { s.fxMask = bit; s.fxHealth = 0.2f; s.fxDanger = 0.8f; s.time = 3f; }));
        }

        // ---------------------------------------------------------------- shader framework, with a pack on
        atomics.shaders.AtomicShaders.setEnabled(true);
        atomics.shaders.AtomicShaders.select("ARF-Cinematic");
        atomics.arf.ArfRuntime.reload();
        System.out.println("shader status: " + atomics.arf.Arf.status() + " | " + atomics.arf.ArfRuntime.lastError());
        for (int i = 0; i < 6; i++) grab(over, null, 1);
        View arf = new View("overview, ARF-Cinematic pack", scene, overCam, null, false);
        View arfRain = new View("rain, ARF-Cinematic pack", scene, overCam, s -> { rainy.accept(s); s.particleBudget = 0; }, false);
        arfSwitch("pbr", arf, b -> atomics.arf.Arf.pbr = b);
        arfSwitch("wet", arfRain, b -> atomics.arf.Arf.wetSurfaces = b);
        arfSwitch("hdr", arf, b -> atomics.arf.Arf.hdr = b);
        arfSwitch("post", arf, b -> atomics.arf.Arf.post = b);
        arfSwitch("reflections", arfRain, b -> atomics.arf.Arf.ssr = b);
        arfSwitch("volumetricLight", new View("toward the sun, ARF-Cinematic pack", scene, sunCam, null, false), b -> atomics.arf.Arf.volumetrics = b);
        option("specular", arf, new Var("0", new String[0], s -> atomics.arf.Arf.specular = 0), new Var("2", new String[0], s -> atomics.arf.Arf.specular = 2));
        atomics.arf.Arf.specular = 1;
        option("sharpen", arf, new Var("0", new String[0], s -> atomics.arf.Arf.sharpen = 0), new Var("1", new String[0], s -> atomics.arf.Arf.sharpen = 1));
        atomics.arf.Arf.sharpen = 0.35f;
        option("arfIso", new View("iso, ARF-Cinematic pack", scene, isoCam, null, false), v("On", s -> s.arfInIso = true), v("Off", s -> s.arfInIso = false));

        json.append("\n}\n");
        Files.writeString(out.resolve("manifest.json"), json.toString());
        System.out.println("finished");
        CairnSettings.flush();
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(0);
    }

    static void arfSwitch(String key, View view, java.util.function.Consumer<Boolean> set) throws Exception {
        option(key, view, new Var("On", new String[0], s -> set.accept(true)), new Var("Off", new String[0], s -> set.accept(false)));
        set.accept(true);
    }
}

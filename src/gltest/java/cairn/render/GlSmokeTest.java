/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetKey;
import cairn.asset.AssetRegistry;
import cairn.asset.def.TextureChannel;
import cairn.asset.pack.PackDiscovery;
import cairn.asset.swap.MaterialOverride;
import cairn.asset.swap.Selector;
import cairn.asset.swap.SwapLayer;
import cairn.asset.swap.SwapRule;
import cairn.asset.swap.SwapService;
import cairn.frame.ActorList;
import cairn.frame.BoundObject;
import cairn.frame.FrameSnapshot;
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
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING;
import static org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM;
import static org.lwjgl.opengl.GL30.*;

/**
 * Runs the real renderer against a GL context outside the game (Xvfb + Mesa in CI):
 * a fake "game" framebuffer is bound with game-like state, Cairn renders into it, and we check
 * (1) no GL errors, (2) the game's state is restored exactly, (3) the image looks right (PNGs).
 *
 * Usage: GlSmokeTest <packModFolder> <outDir>
 */
public final class GlSmokeTest {

    static int passed, failed;

    public static void main(String[] args) throws Exception {
        Path packs = Path.of(args[0]);
        Path out = Path.of(args[1]);
        Path mod = args.length > 2 ? Path.of(args[2]) : null;   // Cairn's mod folder (42/): skyboxes, rugs, materials
        Files.createDirectories(out);

        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        // Same context request as the game: no version/profile hints -> compatibility context.
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(960, 540, "cairn-test", 0, 0);
        if (win == 0) throw new IllegalStateException("window failed");
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        System.out.println("GL: " + glGetString(GL_RENDERER) + " / " + glGetString(GL_VERSION));

        int W = 960, H = 540;
        // The "game" offscreen buffer: color only, like a buffer we must not assume has depth.
        int gameFbo = glGenFramebuffers();
        int gameTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gameTex, 0);
        check("game fbo complete", glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE, null);

        // ARF: packs go to a temp "Zomboid" folder for the test.
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();
        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        SwapService swaps = new SwapService(assets);
        var found = PackDiscovery.discover(mod == null ? List.of(packs) : List.of(packs, mod));
        var rep = assets.install(found.packs());
        swaps.installPackLayers(rep.swapLayers());
        check("packs installed cleanly", found.errors().isEmpty() && rep.errors().isEmpty(), found.errors() + " " + rep.errors());

        // A drop-in model pack (Zomboid/cairn/modelpacks): plain .obj files and a pack.txt.
        String mp = System.getProperty("cairn.modelPack");
        if (mp != null && java.nio.file.Files.isDirectory(Path.of(mp))) {
            var simple = cairn.asset.pack.SimplePack.parse(Path.of(mp));
            var mrep = assets.install(List.of(simple));
            check("model pack installs", mrep.errors().isEmpty(), String.valueOf(mrep.errors()));
            var crate = assets.spriteModel("carpentry_01_16");
            var drum = assets.spriteModel("industry_01_22");
            check("model pack: crate bound by its file name", crate != null, null);
            check("model pack: drum bound by pack.txt", drum != null, null);
            SCENE_ASSETS = assets;
        }

        // A runtime swap from "another mod": the sofa at (6,4) gets blue fabric.
        AssetKey sofa = AssetKey.parse("demo-furniture:sofa");
        SwapLayer layer = swaps.createLayer("smoketest:paint", "smoketest", 300);
        long hostBlue = hostId(6, 4);
        layer.add(new SwapRule(Selector.instance(hostBlue), "Fabric",
                MaterialOverride.texture(TextureChannel.ALBEDO, AssetKey.parse("demo-furniture:sofa_blue"))));

        CairnRenderer renderer = new CairnRenderer(assets, swaps);
        StaticBatch statics = buildScene(sofa);
        CameraRig rig = new CameraRig();

        float px = 3.5f, py = 5.5f, fx = 0.6f, fy = -0.8f; // player facing north-east-ish
        float orthoHalf = H * 0.5f * 1.0f * (float) Math.sqrt(2) / 128f;
        ViewMode[] modes = {ViewMode.ISO, ViewMode.OVERVIEW, ViewMode.THIRD, ViewMode.FIRST};
        CameraState prev = null;
        for (ViewMode m : modes) {
            CameraState cam = rig.pose(m, px, py, 0, fx, fy, orthoHalf, 22, 0.016f);
            // several frames so textures and meshes stream in
            for (int f = 0; f < 40; f++) {
                renderFrame(renderer, statics, cam, cam, 1f, px, py, fx, fy, W, H, gameFbo, f == 39 ? m.name() : null);
                Thread.sleep(10);
            }
            write(out.resolve("view_" + m.name().toLowerCase() + ".png"), gameFbo, W, H);
            if (prev != null && m == ViewMode.THIRD) {
                renderFrame(renderer, statics, prev, cam, 0.5f, px, py, fx, fy, W, H, gameFbo, "ISO->THIRD 50%");
                write(out.resolve("transition_iso_to_third.png"), gameFbo, W, H);
            }
            prev = cam;
        }

        if (SCENE_ASSETS != null) {
            CameraState close = new CameraState(false, 4.6f, 1.6f, 11.6f, 3.3f, 0.4f, 9.5f, 50f, 0, 0.05f, 60f);
            for (int f = 0; f < 40; f++) { renderFrame(renderer, statics, close, close, 1f, px, py, fx, fy, W, H, gameFbo, f == 39 ? "MODEL PACK" : null); Thread.sleep(10); }
            write(out.resolve("model_pack.png"), gameFbo, W, H);
        }

        // Textured scene from a synthetic game-format atlas.
        AtlasScene atlas = new AtlasScene();
        atlas.upload();
        StaticBatch tex = atlas.build(List.of());
        float qx = 3f, qy = 7.5f, gx = 0.0f, gy = -1f; // standing south of the house, facing north
        String[] names = {"iso", "overview", "third", "first"};
        for (int i = 0; i < 4; i++) {
            CameraState cam = rig.pose(modes[i], qx, qy, 0, gx, gy, orthoHalf * 1.4f, 22, 0.016f);
            for (int f = 0; f < 3; f++) renderFrame(renderer, tex, cam, cam, 1f, qx, qy, gx, gy, W, H, gameFbo, f == 2 ? "TEXTURED " + names[i] : null);
            write(out.resolve("textured_" + names[i] + ".png"), gameFbo, W, H);
        }
        // Look at the roof from the side to check slopes.
        CameraState side = new CameraState(false, 12f, 5.5f, 9f, 3f, 2.6f, 2.5f, 60f, 0, 0.05f, 60f);
        renderFrame(renderer, tex, side, side, 1f, qx, qy, gx, gy, W, H, gameFbo, "TEXTURED roof side");
        write(out.resolve("textured_roof_side.png"), gameFbo, W, H);

        // ARF packs on the textured scene, third person (ARF runs in perspective views only).
        CameraState third = rig.pose(ViewMode.THIRD, qx, qy, 0, gx, gy, orthoHalf, 22, 0.016f);
        String[] arfPacks = System.getProperty("cairn.arfPacks", "ARF-Example,ARF-Noir,ARF-GoldenHour,ARF-Cinematic").split(",");
        for (String p : arfPacks) {
            atomics.shaders.AtomicShaders.setEnabled(true);
            atomics.shaders.AtomicShaders.select(p);
            atomics.arf.ArfRuntime.reload();
            for (int f = 0; f < 4; f++) renderFrame(renderer, tex, third, third, 1f, qx, qy, gx, gy, W, H, gameFbo, f == 3 ? "ARF " + p : null);
            write(out.resolve("arf_" + p.toLowerCase() + ".png"), gameFbo, W, H);
            CameraState isoCam = rig.pose(ViewMode.ISO, qx, qy, 0, gx, gy, orthoHalf * 1.4f, 22, 0.016f);
            for (int f = 0; f < 3; f++) renderFrame(renderer, tex, isoCam, isoCam, 1f, qx, qy, gx, gy, W, H, gameFbo, f == 2 ? "ARF ISO " + p : null);
            write(out.resolve("arf_iso_" + p.toLowerCase() + ".png"), gameFbo, W, H);
            check("ARF " + p + " active", atomics.arf.Arf.status().startsWith("on"), atomics.arf.Arf.status() + " | " + atomics.arf.ArfRuntime.lastError());
        }
        System.out.println("  " + cairn.render.ext.ArfLink.status());
        atomics.shaders.AtomicShaders.setEnabled(false);
        for (int f = 0; f < 2; f++) renderFrame(renderer, tex, third, third, 1f, qx, qy, gx, gy, W, H, gameFbo, f == 1 ? "ARF off again" : null);
        write(out.resolve("arf_off.png"), gameFbo, W, H);

        // First person with mouse look: the renderer re-aims with the newest angles and draws a crosshair.
        CameraState fp = rig.pose(ViewMode.FIRST, qx, qy, 0, gx, gy, orthoHalf, 22, 0.016f);
        mouseLook = true;
        cairn.view.MouseLook.reset((float) Math.PI * 0.75f, 0f);
        cairn.view.MouseLook.addMouse(0, -120);   // look up a little
        renderFrame(renderer, tex, fp, fp, 1f, qx, qy, gx, gy, W, H, gameFbo, "MOUSE LOOK first person");
        write(out.resolve("mouselook_first.png"), gameFbo, W, H);
        mouseLook = false;

        if (mod != null) showroom(renderer, rig, mod, out, W, H, gameFbo, orthoHalf);
        if (mod != null) atomicTextures(renderer, rig, mod, out, W, H, gameFbo, orthoHalf);
        if (mod != null) texturePacks(renderer, rig, mod, out, W, H, gameFbo, orthoHalf);
        if (mod != null && System.getProperty("cairn.sprites") != null)
            spriteShowcase(renderer, rig, mod, Path.of(System.getProperty("cairn.sprites")), out, W, H, gameFbo, orthoHalf);

        // Image sanity: sky at the top of the first-person view, something non-sky in the middle.
        check("renderer still enabled", !RenderStatus.isDisabled(), RenderStatus.reason());
        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        renderer = null;
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static void renderFrame(CairnRenderer r, StaticBatch statics, CameraState from, CameraState to, float blend,
                            float px, float py, float fx, float fy, int W, int H, int gameFbo, String label) {
        // Game-like state that Cairn must leave untouched.
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glViewport(0, 0, W, H);
        glClearColor(1, 0, 1, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glUseProgram0();
        glBindVertexArray(0);

        FrameSnapshot s = new FrameSnapshot();
        s.camFrom = from; s.camTo = to; s.camBlend = blend;
        s.statics = statics;
        s.sunDir[0] = 0.5f; s.sunDir[1] = 0.75f; s.sunDir[2] = 0.43f;
        s.daylight = 1f;
        s.sky[0] = 0.32f; s.sky[1] = 0.46f; s.sky[2] = 0.72f;
        s.fogStart = 12; s.fogEnd = 21.5f;
        s.skybox = skyPath;
        s.mouseLook = mouseLook;
        s.crosshair = mouseLook;
        s.skyBrightness = 1f;
        ActorList a = s.actors;
        int self = a.add(ActorList.CHARACTER, px, 0, py, (float) Math.atan2(fx, fy), 0.26f, 1.76f, 0.16f, 0.25f, 0.42f, 0.7f, 1, 1, 1);
        a.self = to.fovYDeg() == 75f ? self : -1;
        a.add(ActorList.CHARACTER, 8.5f, 0, 1.5f, 2.5f, 0.26f, 1.72f, 0.16f, 0.45f, 0.5f, 0.4f, 1, 1, 1);
        a.add(ActorList.CHARACTER, 9.3f, 0, 2.7f, 2.2f, 0.26f, 1.72f, 0.16f, 0.45f, 0.5f, 0.4f, 1, 1, 1);
        a.add(ActorList.VEHICLE, 11f, 0, 7f, 0.3f, 0.95f, 1.5f, 2.3f, 0.62f, 0.2f, 0.18f, 1, 1, 1);
        if (tweak != null) tweak.accept(s);

        r.render(s);

        int err = glGetError();
        if (label != null) {
            check(label + ": no GL errors", err == GL_NO_ERROR, "0x" + Integer.toHexString(err));
            check(label + ": game framebuffer still bound", glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) == gameFbo, glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
            check(label + ": blend state restored", glIsEnabled(GL_BLEND) && !glIsEnabled(GL_DEPTH_TEST) && !glIsEnabled(GL_CULL_FACE), null);
            check(label + ": program/VAO/buffer restored", glGetInteger(GL_CURRENT_PROGRAM) == 0 && glGetInteger(GL_VERTEX_ARRAY_BINDING) == 0
                    && glGetInteger(GL_ARRAY_BUFFER_BINDING) == 0, null);
            int[] vp = new int[4];
            glGetIntegerv(GL_VIEWPORT, vp);
            check(label + ": viewport restored", vp[2] == W && vp[3] == H, vp[2] + "x" + vp[3]);
            // The magenta "game" clear must be fully covered by Cairn's frame.
            ByteBuffer px1 = ByteBuffer.allocateDirect(4);
            glReadPixels(W / 2, H - 5, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, px1);
            int rr = px1.get(0) & 0xFF, gg = px1.get(1) & 0xFF, bb = px1.get(2) & 0xFF;
            check(label + ": frame covers the game view", !(rr > 240 && gg < 15 && bb > 240), rr + "," + gg + "," + bb);
        }
    }

    static String skyPath;
    static boolean mouseLook;
    /** Per-shot changes to the snapshot (sun, time of day, quality). */
    static java.util.function.Consumer<FrameSnapshot> tweak;

    static void sun(FrameSnapshot s, float x, float y, float z) {
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        s.sunDir[0] = x / l; s.sunDir[1] = y / l; s.sunDir[2] = z / l;
    }

    static void preset(FrameSnapshot s, int q) {
        s.shadowSize = new int[]{0, 1024, 2048, 4096}[q];
        s.shadowTaps = new int[]{4, 8, 12, 16}[q];
        s.shadowRange = new float[]{20f, 26f, 34f, 44f}[q];
        s.shadowSoftness = new float[]{1.2f, 1.4f, 1.6f, 2.0f}[q];
        s.aoLevel = new int[]{0, 1, 1, 2}[q];
        s.msaa = new int[]{2, 4, 4, 8}[q];
        s.anisotropy = new float[]{2f, 4f, 8f, 16f}[q];
        s.lampLimit = new int[]{8, 16, 24, 32}[q];
        s.surfaceDetail = q >= 1;
    }

    /** Sun shadows from a low afternoon sun, quality presets side by side, and a night street. */
    static void lighting(CairnRenderer renderer, CameraRig rig, StaticBatch scene, cairn.frame.FurnitureShapes.Materials mats,
                         Path out, int W, int H, int gameFbo, float orthoHalf) throws Exception {
        tweak = s -> sun(s, -0.7f, 0.5f, 0.45f);
        CameraState over = new CameraState(false, 9f, 9f, 17f, 9f, 0.6f, 4.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, over, over, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "LIGHT sun shadows");
        write(out.resolve("light_sun_furniture.png"), gameFbo, W, H);
        CameraState iso = rig.pose(ViewMode.ISO, 2f, 6f, 0, 0f, -1f, orthoHalf * 2.4f, 30, 0.016f);
        renderFrame(renderer, scene, iso, iso, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "LIGHT sun shadows iso");
        write(out.resolve("light_sun_iso.png"), gameFbo, W, H);
        tweak = s -> { sun(s, -0.7f, 0.5f, 0.45f); s.renderScale = 0.6f; };
        for (int f = 0; f < 8; f++) renderFrame(renderer, scene, iso, iso, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "UPSCALE iso at 60%");
        write(out.resolve("upscale_iso_60.png"), gameFbo, W, H);
        renderFrame(renderer, scene, over, over, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "UPSCALE perspective at 60%");
        write(out.resolve("upscale_over_60.png"), gameFbo, W, H);
        tweak = s -> {
            sun(s, -0.7f, 0.5f, 0.45f);
            float[] b = {3f, 0.05f, 2f, 9f, 2.2f, 9f, 0.95f, 0.6f, 0.37f};
            System.arraycopy(b, 0, s.outlineBoxes, 0, 9);
            s.outlineCount = 1;
        };
        renderFrame(renderer, scene, over, over, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "OUTLINE follows the shapes");
        write(out.resolve("outline_mesh.png"), gameFbo, W, H);
        System.setProperty("cairn.dlssDir", "F:/cairn-build/staged/sl/fetched");
        tweak = s -> { sun(s, -0.7f, 0.5f, 0.45f); s.dlssMode = 2; };
        for (int f = 0; f < 12; f++) renderFrame(renderer, scene, iso, iso, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "DLSS quality iso");
        write(out.resolve("dlss_iso_quality.png"), gameFbo, W, H);
        for (int f = 0; f < 12; f++) renderFrame(renderer, scene, over, over, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "DLSS quality perspective");
        write(out.resolve("dlss_over_quality.png"), gameFbo, W, H);
        tweak = s -> { sun(s, -0.7f, 0.5f, 0.45f); s.cloudCover = 0.8f; s.windSpeed = 0.5f; };
        renderFrame(renderer, scene, iso, iso, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "CLOUD SHADOWS iso");
        write(out.resolve("clouds_iso.png"), gameFbo, W, H);
        tweak = s -> sun(s, -0.7f, 0.5f, 0.45f);
        CameraState roofCam = new CameraState(false, 1f, 7f, 13f, -6f, 2.5f, 3.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, roofCam, roofCam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "LIGHT sun roofs");
        write(out.resolve("light_sun_roofs.png"), gameFbo, W, H);

        CameraState close = new CameraState(false, 3.5f, 2.2f, 5.5f, 3.5f, 0.6f, 0.5f, 60f, 0, 0.1f, 80f);
        String[] q = {"low", "medium", "high", "ultra"};
        for (int i = 0; i < 4; i++) {
            int qi = i;
            tweak = s -> { sun(s, -0.7f, 0.5f, 0.45f); preset(s, qi); };
            renderFrame(renderer, scene, close, close, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "QUALITY " + q[i]);
            write(out.resolve("quality_" + q[i] + ".png"), gameFbo, W, H);
        }
        tweak = s -> {
            sun(s, -0.7f, 0.5f, 0.45f);
            s.shadowSize = 0; s.contactShadows = false; s.aoLevel = 0; s.msaa = 4; s.alphaToCoverage = false;
            s.grading = false; s.lampLimit = 0; s.surfaceDetail = false;
        };
        renderFrame(renderer, scene, close, close, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "QUALITY effects off");
        write(out.resolve("quality_effects_off.png"), gameFbo, W, H);
        tweak = s -> {
            sun(s, -0.7f, 0.5f, 0.45f);
            s.shadowSize = 0; s.contactShadows = false; s.aoLevel = 0; s.msaa = 4; s.alphaToCoverage = false;
            s.grading = false; s.lampLimit = 0; s.surfaceDetail = false;
        };
        renderFrame(renderer, scene, over, over, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "LIGHT effects off");
        write(out.resolve("light_effects_off.png"), gameFbo, W, H);

        // Night street: a lit street light, floor lamp and wall lamp; the game's light is bright
        // only near them (as the game lights tiles), dark elsewhere.
        float[][] lamps = {{2.5f, 2.5f}, {7.5f, 3.5f}, {5.5f, 6.4f}};
        GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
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
                g.color(road ? 0.3f : 0.45f, road ? 0.3f : 0.52f, road ? 0.31f : 0.33f).light(lit, lit * 0.92f, lit * 0.8f)
                        .horizontal(x, y, x + 1, y + 1, 0.002f, true);
            }
        cairn.frame.Shaper sh = new cairn.frame.Shaper(g);
        float[] dark = {0.12f, 0.12f, 0.14f}, warm = {0.8f, 0.72f, 0.6f};
        cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.STREET_LIGHT,
                2.5f, 2.5f, 0, (float) Math.PI, 4.5f, new float[]{0.5f, 0.5f, 0.5f}, true, false, false, false, false), mats, dark);
        cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.LAMP,
                7.5f, 3.5f, 0, 0, 1.5f, new float[]{0.85f, 0.8f, 0.7f}, true, false, false, false, false), mats, warm);
        // a house front with the wall lamp and a lit window
        float lh = CameraRig.LEVEL_HEIGHT;
        sh.place(5.5f, 0, 7f, 0).light(dark).color(0.75f, 0.7f, 0.62f);
        sh.box(null, -3.5f, -0.4f, 0, lh, -0.05f, 0.05f);
        sh.box(null, -0.4f, 0.4f, 0, lh * 0.33f, -0.05f, 0.05f);
        sh.box(null, -0.4f, 0.4f, lh * 0.8f, lh, -0.05f, 0.05f);
        sh.box(null, 0.4f, 3.5f, 0, lh, -0.05f, 0.05f);
        sh.light(new float[]{1.1f, 0.95f, 0.7f}).color(0.9f, 0.85f, 0.7f).box(null, -0.4f, 0.4f, lh * 0.33f, lh * 0.8f, -0.01f, 0.01f);
        cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.WALL_LAMP,
                4.0f, 6.55f, 0, (float) Math.PI, 2.4f, new float[]{0.85f, 0.8f, 0.7f}, true, false, false, false, false), mats, dark);
        cairn.frame.FurnitureShapes.lamps = null;
        StaticBatch night = g.build(70, List.of(), 5f, 4f, 30);
        night.lamps = new float[found.size() * StaticBatch.LAMP_STRIDE];
        for (int i = 0; i < found.size(); i++) System.arraycopy(found.get(i), 0, night.lamps, i * 8, 8);
        night.lampCount = found.size();
        check("lit lamps report their bulbs", found.size() == 3, found.size());
        java.util.function.Consumer<FrameSnapshot> nightSky = s -> {
            sun(s, 0.3f, 0.08f, 0.35f);
            s.daylight = 0.03f;
            s.sky[0] = 0.006f; s.sky[1] = 0.008f; s.sky[2] = 0.016f;
            s.skyBrightness = 0.1f;
            for (int i = 0; i < s.actors.count; i++) { s.actors.lr[i] = 0.3f; s.actors.lg[i] = 0.3f; s.actors.lb[i] = 0.3f; }
        };
        CameraState street = new CameraState(false, 5f, 2.6f, -4.5f, 5f, 1.0f, 4f, 60f, 0, 0.1f, 80f);
        tweak = nightSky;
        renderFrame(renderer, night, street, street, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "NIGHT lamps");
        write(out.resolve("night_lamps.png"), gameFbo, W, H);
        CameraState nIso = rig.pose(ViewMode.ISO, 5f, 3f, 0, 0f, -1f, orthoHalf * 1.6f, 30, 0.016f);
        renderFrame(renderer, night, nIso, nIso, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "NIGHT lamps iso");
        write(out.resolve("night_lamps_iso.png"), gameFbo, W, H);
        tweak = s -> { nightSky.accept(s); s.lampLimit = 0; s.grading = false; };
        renderFrame(renderer, night, street, street, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "NIGHT lamps off");
        write(out.resolve("night_lamps_off.png"), gameFbo, W, H);
        tweak = null;
    }

    /** AtomicHD skyboxes, a hi-res rug and foliage cards (Cairn's own loose textures). */
    static void atomicTextures(CairnRenderer renderer, CameraRig rig, Path mod, Path out, int W, int H, int gameFbo, float orthoHalf)
            throws Exception {
        String rug = mod.resolve("media/cairn/rugs/rug_floors_rugs_01_37.png").toString();
        String bush = mod.resolve("media/cairn/materials/shrub_flowering_lilac.png").toString();
        String grass = mod.resolve("media/cairn/materials/grass_lush.png").toString();
        cairn.render.gl.FileTextures ft = cairn.render.gl.FileTextures.INSTANCE;
        for (String f : new String[]{rug, bush, grass}) {
            ft.request(f, () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), false, true);
        }
        StaticBatch empty = new GeometryBuilder(CameraRig.LEVEL_HEIGHT).build(50, List.of(), 3f, 5f, 22);
        CameraState third = rig.pose(ViewMode.THIRD, 3f, 7.5f, 0, 0f, -1f, orthoHalf, 22, 0.016f);
        // pump frames so the worker decodes and the renderer uploads
        for (int i = 0; i < 100 && (ft.id(rug) == 0 || ft.id(bush) == 0 || ft.id(grass) == 0); i++) {
            renderFrame(renderer, empty, third, third, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, null);
            Thread.sleep(20);
        }
        check("loose textures loaded", ft.id(rug) != 0 && ft.id(bush) != 0 && ft.id(grass) != 0, ft.id(rug) + "," + ft.id(bush) + "," + ft.id(grass));

        GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        for (int y = -10; y <= 14; y++)
            for (int x = -10; x <= 16; x++) g.color(0.34f, 0.45f, 0.22f).light(1, 1, 1).horizontal(x, y, x + 1, y + 1, 0.002f, true);
        cairn.frame.TexInfo rt = open(ft.id(rug)), bt = open(ft.id(bush)), gt = open(ft.id(grass));
        g.color(1, 1, 1);
        for (int y = 2; y <= 3; y++)
            for (int x = 2; x <= 4; x++) {
                g.texture(rt);
                g.quadUV(x, 0.004f, y, 0, 0, x + 1, 0.004f, y, 1, 0, x + 1, 0.004f, y + 1, 1, 1, x, 0.004f, y + 1, 0, 1, 0, 1, 0);
            }
        for (int i = 0; i < 5; i++) card(g, bt, 6.5f + i * 1.1f, 1.5f, 0.6f, 1.3f, 3);
        for (int i = 0; i < 12; i++) card(g, gt, 0.5f + (i % 6), 5.5f + (i / 6), 0.5f, 0.5f, 2);
        StaticBatch scene = g.build(51, List.of(), 3f, 5f, 22);

        CameraState over = rig.pose(ViewMode.OVERVIEW, 3f, 7.5f, 0, 0f, -1f, orthoHalf, 22, 0.016f);
        for (String sky : new String[]{"clear", "sunset", "storm"}) {
            skyPath = mod.resolve("media/cairn/sky/skybox_" + sky + ".png").toString();
            for (int f = 0; f < 60; f++) {
                renderFrame(renderer, scene, third, third, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, f == 59 ? "SKY " + sky : null);
                if (ft.id(skyPath) != 0 && f > 3) { renderFrame(renderer, scene, third, third, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, "SKY " + sky); break; }
                Thread.sleep(20);
            }
            check("skybox " + sky + " loaded", ft.id(skyPath) != 0, skyPath);
            write(out.resolve("sky_" + sky + "_third.png"), gameFbo, W, H);
        }
        renderFrame(renderer, scene, over, over, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, "SKY overview");
        write(out.resolve("sky_overview.png"), gameFbo, W, H);
        skyPath = null;
    }

    /** Every furniture kind and two roofs (hip over an L, gable over a rectangle), textured with the library. */
    static void showroom(CairnRenderer renderer, CameraRig rig, Path mod, Path out, int W, int H, int gameFbo, float orthoHalf)
            throws Exception {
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

        // third person on the mouse: looking north at the furniture, over the right shoulder, then aiming
        float north = (float) Math.PI;
        CameraState tps = cairn.view.OrbitCamera.pose(9f, 1.52f, 13f, north, (float) Math.toRadians(-14), 3f, 0.48f, 0.3f, 50f, 72f, 0.1f, 80f);
        renderFrame(renderer, scene, tps, tps, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "THIRD PERSON over the shoulder");
        write(out.resolve("third_person.png"), gameFbo, W, H);
        CameraState aim = cairn.view.OrbitCamera.pose(9f, 1.52f, 13f, north, (float) Math.toRadians(-8), 1.44f, 0.64f, 0.3f, 50f, 62f, 0.1f, 80f);
        renderFrame(renderer, scene, aim, aim, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "THIRD PERSON aiming");
        write(out.resolve("third_person_aim.png"), gameFbo, W, H);

        // A broken world vertex array (an attribute switched to client memory at address 0, as on the
        // crashing NVIDIA PCs) must be found and rebuilt, not drawn.
        {
            java.lang.reflect.Field fv = CairnRenderer.class.getDeclaredField("staticVao"); fv.setAccessible(true);
            java.lang.reflect.Field fc = CairnRenderer.class.getDeclaredField("vaoChecks"); fc.setAccessible(true);
            int vao = fv.getInt(renderer);
            org.lwjgl.opengl.GL30.glBindVertexArray(vao);
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, 0);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(0, 3, org.lwjgl.opengl.GL11.GL_FLOAT, false, 72, 0L);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(9);
            org.lwjgl.opengl.GL30.glBindVertexArray(0);
            fc.setInt(renderer, 3);
            renderFrame(renderer, scene, aim, aim, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "VAO repaired");
            check("broken world vertex array rebuilt", fv.getInt(renderer) != vao, "vao " + vao + " -> " + fv.getInt(renderer));
        }
        // The game's own vertex state (VAO 0 with client-memory arrays, as Project Zomboid draws) must
        // never end up inside Cairn's world VAO after Cairn restores the game's state.
        {
            java.lang.reflect.Field fv = CairnRenderer.class.getDeclaredField("staticVao"); fv.setAccessible(true);
            org.lwjgl.opengl.GL30.glBindVertexArray(0);
            org.lwjgl.opengl.GL15.glBindBuffer(org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER, 0);
            java.nio.FloatBuffer client = org.lwjgl.BufferUtils.createFloatBuffer(64);
            org.lwjgl.opengl.GL20.glVertexAttribPointer(5, 3, org.lwjgl.opengl.GL11.GL_FLOAT, false, 0, client);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(5);
            org.lwjgl.opengl.GL20.glEnableVertexAttribArray(11);
            for (int f = 0; f < 3; f++) renderFrame(renderer, scene, aim, aim, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, f == 2 ? "game client arrays around Cairn" : null);
            int vao = fv.getInt(renderer);
            org.lwjgl.opengl.GL30.glBindVertexArray(vao);
            int buf5 = org.lwjgl.opengl.GL20.glGetVertexAttribi(5, org.lwjgl.opengl.GL15.GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING);
            boolean on11 = org.lwjgl.opengl.GL20.glGetVertexAttribi(11, org.lwjgl.opengl.GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED) != 0;
            org.lwjgl.opengl.GL30.glBindVertexArray(0);
            check("game's vertex state stays out of Cairn's world VAO", buf5 != 0 && !on11, "attribute 5 buffer " + buf5 + ", attribute 11 on " + on11);
            boolean gameKept = org.lwjgl.opengl.GL20.glGetVertexAttribi(11, org.lwjgl.opengl.GL20.GL_VERTEX_ATTRIB_ARRAY_ENABLED) != 0;
            check("game's own vertex state kept", gameKept, "attribute 11 on VAO 0: " + gameKept);
            org.lwjgl.opengl.GL20.glDisableVertexAttribArray(5);
            org.lwjgl.opengl.GL20.glDisableVertexAttribArray(11);
        }

        CameraState over = new CameraState(false, 9f, 9f, 17f, 9f, 0.6f, 4.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, over, over, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM furniture");
        write(out.resolve("showroom_furniture.png"), gameFbo, W, H);
        CameraState close = new CameraState(false, 3.5f, 2.2f, 5.5f, 3.5f, 0.6f, 0.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, close, close, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM close");
        write(out.resolve("showroom_close.png"), gameFbo, W, H);
        CameraState props = new CameraState(false, 10.5f, 2.6f, 9.6f, 10.5f, 0.2f, 3.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, props, props, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM props");
        write(out.resolve("showroom_props.png"), gameFbo, W, H);
        CameraState yard = new CameraState(false, 7f, 1.9f, 7.2f, 6f, 0.3f, 11f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, yard, yard, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM yard");
        CameraState frames = new CameraState(false, 3.2f, 1.5f, 17.3f, 3f, 1.0f, 14.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, frames, frames, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM frames");
        write(out.resolve("showroom_frames.png"), gameFbo, W, H);
        CameraState fence = new CameraState(false, 7f, 1.3f, 17.2f, 8.5f, 0.8f, 15.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, fence, fence, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM fence");
        write(out.resolve("showroom_fence.png"), gameFbo, W, H);
        CameraState roofCam = new CameraState(false, 1f, 7f, 13f, -6f, 2.5f, 3.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, roofCam, roofCam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM roofs");
        write(out.resolve("showroom_roofs.png"), gameFbo, W, H);
        CameraState gableCam = new CameraState(false, 20f, 6f, 23f, 12f, 2.5f, 14.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, scene, gableCam, gableCam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM gable");
        write(out.resolve("showroom_gable.png"), gameFbo, W, H);
        CameraState iso = rig.pose(ViewMode.ISO, 2f, 6f, 0, 0f, -1f, orthoHalf * 2.4f, 30, 0.016f);
        renderFrame(renderer, scene, iso, iso, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM iso");
        write(out.resolve("showroom_iso.png"), gameFbo, W, H);
        // the yard / park kinds on their own
        GeometryBuilder gY = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        for (int yy = 30; yy <= 36; yy++) for (int xx = -1; xx <= 9; xx++) gY.color(0.45f, 0.55f, 0.35f).light(1, 1, 1).horizontal(xx, yy, xx + 1, yy + 1, 0.002f, true);
        cairn.frame.Shaper shY = new cairn.frame.Shaper(gY);
        String[] yk = {"ANTENNA", "PARASOL", "CLOTHESLINE", "TRASH_BIN", "PLANTER", "LOG_STACK", "WATER_DISPENSER", "SLIDE"};
        for (int i = 0; i < yk.length; i++) {
            var k = cairn.frame.FurnitureShapes.Kind.valueOf(yk[i]);
            cairn.frame.FurnitureShapes.build(shY, new cairn.frame.FurnitureShapes.Piece(k, i + 0.5f, 31.5f, 0, 0, i == 2 ? 0.9f : 0.9f,
                    new float[]{0.3f, 0.5f, 0.25f}, false, false, false, false, false), mats, l);
        }
        StaticBatch yScene = gY.build(63, List.of(), 4f, 32f, 30);
        CameraState yCam = new CameraState(false, 4.5f, 3.0f, 38.5f, 4.5f, 1.4f, 31.5f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, yScene, yCam, yCam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM yard kinds");
        write(out.resolve("showroom_yard.png"), gameFbo, W, H);
        // far from the origin, like a real map (Muldraugh is near x 10600, y 9300): roofs must stay solid
        GeometryBuilder gFar = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        roofWalls(gFar, R, 10600, 9300, lh);
        cairn.frame.RoofMesh.build(gFar, R, 10600, 9300, lh, cairn.frame.RoofMesh.Style.house(), sh2, new float[]{0.3f, 0.3f, 0.33f}, new float[]{0.75f, 0.7f, 0.6f}, l);
        StaticBatch farScene = gFar.build(62, List.of(), 10604f, 9302f, 30);
        CameraState farCam = new CameraState(false, 10604f, 1.6f, 9311f, 10604f, 2.6f, 9302f, 60f, 0, 0.1f, 80f);
        renderFrame(renderer, farScene, farCam, farCam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM far roof");
        write(out.resolve("showroom_far_roof.png"), gameFbo, W, H);
        rig.setIsoYaw((float) (Math.PI / 2));
        CameraState isoTurned = rig.pose(ViewMode.ISO, 2f, 6f, 0, 0f, -1f, orthoHalf * 2.4f, 30, 0.016f);
        rig.setIsoYaw(0f);
        renderFrame(renderer, scene, isoTurned, isoTurned, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "SHOWROOM iso turned");
        write(out.resolve("showroom_iso_turned.png"), gameFbo, W, H);
        lighting(renderer, rig, scene, mats, out, W, H, gameFbo, orthoHalf);
    }

    /** Each example texture pack on a small yard: ground, bushes, grass, furniture, sky. */
    static void texturePacks(CairnRenderer renderer, CameraRig rig, Path mod, Path out, int W, int H, int gameFbo, float orthoHalf)
            throws Exception {
        cairn.render.gl.FileTextures ft = cairn.render.gl.FileTextures.INSTANCE;
        Path packs = mod.resolve("media/cairn/texturepacks");
        List<String> ids = new ArrayList<>();
        ids.add("");
        try (var st = Files.list(packs)) { st.sorted().forEach(d -> ids.add(d.getFileName().toString())); }
        String extra = System.getProperty("cairn.extraPacks");
        if (extra != null) { packs = Path.of(extra); ids.clear(); ids.add(""); try (var st = Files.list(packs)) { st.filter(Files::isDirectory).sorted().forEach(d -> ids.add(d.getFileName().toString())); } }
        final Path packsDir = packs;
        String[] matNames = {"bush_green", "shrub_flowering_red", "grass_lush", "grass_tall", "wood_oak", "fabric_plaid_red", "fabric_grey",
                "wood_painted_white", "metal_brushed", "fabric_beige", "bedding_white", "cabinet_shaker_white", "stone_countertop", "drawers_oak", "paint_line_white", "road_asphalt"};
        for (String id : ids) {
            Path dir = id.isEmpty() ? null : packsDir.resolve(id);
            cairn.host.TexturePacks.Pack pack = dir == null ? null : cairn.host.TexturePacks.load(id, dir);
            java.util.function.Function<String, String> file = rel -> {
                if (dir != null && Files.isRegularFile(dir.resolve(rel))) return dir.resolve(rel).toString();
                return mod.resolve("media/cairn/" + rel).toString();
            };
            java.util.Map<String, String> want = new java.util.LinkedHashMap<>();
            for (String n : matNames) {
                String f = file.apply("materials/" + n + ".png");
                ft.request(f + "#tile", () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), true, true);
                ft.request(f, () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(f)), false, true);
                want.put(n, f);
            }
            String floorFile = null;
            float floorTiles = 1f;
            float[] grassTint = {1, 1, 1}, treeTint = {1, 1, 1}, roadTint = {1, 1, 1};
            if (pack != null) {
                for (String[] r : pack.floors()) if ("blends_natural_01".startsWith(r[0]) || r[0].startsWith("blends_natural")) {
                    String[] v = r[1].split("\\s+");
                    floorFile = dir.resolve(v[0]).toString();
                    if (v.length > 1) floorTiles = Float.parseFloat(v[1]);
                }
                for (String[] r : pack.tints()) {
                    String[] v = r[1].split("\\s+");
                    float[] c = {Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])};
                    if ("blends_natural_01_16".startsWith(r[0]) || r[0].equals("blends_natural_01")) grassTint = c;
                    if (r[0].equals("e_")) treeTint = c;
                    if (r[0].equals("blends_street")) roadTint = c;
                }
            }
            String ff = floorFile;
            if (ff != null) ft.request(ff + "#tile", () -> cairn.asset.image.ImageDecoder.decodeFile(Path.of(ff)), true, true);
            String skyFile = file.apply("sky/skybox_cumulus.png");
            StaticBatch empty = new GeometryBuilder(CameraRig.LEVEL_HEIGHT).build(80, List.of(), 3f, 5f, 22);
            CameraState cam = new CameraState(false, 4f, 2.3f, 9.5f, 4f, 0.7f, 2.5f, 60f, 0, 0.1f, 80f);
            skyPath = skyFile;
            for (int i = 0; i < 200; i++) {
                boolean all = ft.id(skyFile) != 0 && (ff == null || ft.id(ff + "#tile") != 0);
                for (String f : want.values()) all &= ft.id(f) != 0 && ft.id(f + "#tile") != 0;
                if (all) break;
                renderFrame(renderer, empty, cam, cam, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, null);
                Thread.sleep(15);
            }
            cairn.frame.FurnitureShapes.Materials mats = new cairn.frame.FurnitureShapes.Materials() {
                public cairn.frame.TexInfo tiling(String n) { String f = want.get(n); return f == null || ft.id(f + "#tile") == 0 ? null : open(ft.id(f + "#tile")); }
                public cairn.frame.TexInfo picture(String n) { String f = want.get(n); return f == null || ft.id(f) == 0 ? null : open(ft.id(f)); }
            };
            GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
            for (int y = -14; y <= 14; y++)
                for (int x = -14; x <= 20; x++) {
                    boolean road = x >= 7 && x <= 9;
                    g.light(1, 1, 1);
                    if (road) {
                        g.texture(open(ft.id(want.get("road_asphalt") + "#tile"))).color(roadTint[0], roadTint[1], roadTint[2]);
                        g.quadUV(x, 0.002f, y, 0, 0, x + 1, 0.002f, y, 1, 0, x + 1, 0.002f, y + 1, 1, 1, x, 0.002f, y + 1, 0, 1, 0, 1, 0);
                    } else if (ff != null) {
                        float n = floorTiles, u0 = Math.floorMod(x, 64) / n, v0 = Math.floorMod(y, 64) / n;
                        g.texture(open(ft.id(ff + "#tile"))).color(1, 1, 1);
                        g.quadUV(x, 0.002f, y, u0, v0, x + 1, 0.002f, y, u0 + 1 / n, v0, x + 1, 0.002f, y + 1, u0 + 1 / n, v0 + 1 / n, x, 0.002f, y + 1, u0, v0 + 1 / n, 0, 1, 0);
                    } else {
                        g.untextured().color(0.36f * grassTint[0], 0.5f * grassTint[1], 0.24f * grassTint[2]).horizontal(x, y, x + 1, y + 1, 0.002f, true);
                    }
                }
            g.untextured();
            cairn.frame.TexInfo bush = mats.picture("bush_green"), red = mats.picture("shrub_flowering_red"), gr = mats.picture("grass_lush"), gt = mats.picture("grass_tall");
            g.color(1, 1, 1).light(1, 1, 1);
            for (int i = 0; i < 4; i++) card(g, bush, 0.5f + i * 1.2f, 0.2f, 0.7f, 1.3f, 3);
            card(g, red, 5.6f, 0.4f, 0.6f, 1.1f, 3);
            for (int i = 0; i < 10; i++) card(g, i % 2 == 0 ? gr : gt, 0.4f + i * 0.6f, 4.6f + (i % 3) * 0.3f, 0.35f, 0.45f, 2);
            // a "game tree" (sprite tinted by the pack's tree rule)
            g.untextured().color(0.36f * treeTint[0], 0.26f * treeTint[1], 0.18f * treeTint[2]).box(-1.5f, 0, 2.5f, 0.14f, 2.6f, 0.14f, 0, false);
            g.color(0.24f * treeTint[0], 0.42f * treeTint[1], 0.18f * treeTint[2]).box(-1.5f, 2.0f, 2.5f, 1.2f, 2.6f, 1.2f, 0.45f, true);
            cairn.frame.Shaper sh = new cairn.frame.Shaper(g);
            float[] l = {1, 1, 1};
            for (int i = 0; i < 3; i++) cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.SOFA,
                    1.5f + i, 2.6f, 0, 0, 0.9f, new float[]{0.6f, 0.2f, 0.18f}, false, i > 0, i < 2, false, false), mats, l);
            cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.TABLE,
                    5.5f, 2.6f, 0, 0, 0.8f, new float[]{0.5f, 0.35f, 0.2f}, false, false, false, false, false), mats, l);
            cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.BED,
                    2.5f, 0.9f, 0, 0, 0.9f, new float[]{0.25f, 0.35f, 0.55f}, false, false, false, false, false), mats, l);
            cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(cairn.frame.FurnitureShapes.Kind.COUNTER,
                    6.5f, 1.0f, 0, 0, 0.9f, new float[]{0.85f, 0.85f, 0.82f}, false, false, false, false, false), mats, l);
            StaticBatch scene = g.build(81 + ids.indexOf(id), List.of(), 4f, 2f, 22);
            String label = id.isEmpty() ? "default" : id.toLowerCase();
            for (int f = 0; f < 40; f++) { renderFrame(renderer, scene, cam, cam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, null); Thread.sleep(15); }
            renderFrame(renderer, scene, cam, cam, 1f, 30f, 30f, 0f, -1f, W, H, gameFbo, "PACK " + label);
            write(out.resolve("pack_" + label + ".png"), gameFbo, W, H);
        }
        skyPath = null;
    }

    /** Each exported game sprite that sprite_models.txt gives a 3D model, next to Cairn's model (iso). */
    static void spriteShowcase(CairnRenderer renderer, CameraRig rig, Path mod, Path sprites, Path out, int W, int H, int gameFbo, float orthoHalf)
            throws Exception {
        java.util.Map<String, String> exact = new java.util.HashMap<>();
        List<String[]> pre = new ArrayList<>();
        for (String raw : Files.readAllLines(mod.resolve("media/cairn/models/sprite_models.txt"))) {
            String l = raw.contains("#") ? raw.substring(0, raw.indexOf('#')) : raw;
            int eq = l.indexOf('=');
            if (eq < 0) continue;
            String v = l.substring(eq + 1).trim();
            for (String k : l.substring(0, eq).split(",")) {
                k = k.trim();
                if (k.endsWith("*")) pre.add(new String[]{k.substring(0, k.length() - 1), v}); else if (!k.isEmpty()) exact.put(k, v);
            }
        }
        cairn.render.gl.FileTextures ft = cairn.render.gl.FileTextures.INSTANCE;
        java.util.Map<String, String> want = new java.util.LinkedHashMap<>();
        try (var st = Files.list(mod.resolve("media/cairn/materials"))) {
            st.filter(f -> f.toString().endsWith(".png")).forEach(f -> {
                String n = f.getFileName().toString().replace(".png", "");
                ft.request(f + "#tile", () -> cairn.asset.image.ImageDecoder.decodeFile(f), true, true);
                ft.request(f.toString(), () -> cairn.asset.image.ImageDecoder.decodeFile(f), false, true);
                want.put(n, f.toString());
            });
        }
        StaticBatch empty = new GeometryBuilder(CameraRig.LEVEL_HEIGHT).build(90, List.of(), 3f, 5f, 22);
        CameraState cam0 = rig.pose(ViewMode.THIRD, 3f, 7.5f, 0, 0f, -1f, orthoHalf, 22, 0.016f);
        for (int i = 0; i < 300; i++) {
            boolean all = true;
            for (String f : want.values()) all &= ft.id(f) != 0 && ft.id(f + "#tile") != 0;
            if (all) break;
            renderFrame(renderer, empty, cam0, cam0, 1f, 3f, 7.5f, 0f, -1f, W, H, gameFbo, null);
            Thread.sleep(10);
        }
        cairn.frame.FurnitureShapes.Materials mats = new cairn.frame.FurnitureShapes.Materials() {
            public cairn.frame.TexInfo tiling(String n) { String f = want.get(n); return f == null || ft.id(f + "#tile") == 0 ? null : open(ft.id(f + "#tile")); }
            public cairn.frame.TexInfo picture(String n) { String f = want.get(n); return f == null || ft.id(f) == 0 ? null : open(ft.id(f)); }
        };
        List<Path> files = new ArrayList<>();
        try (var st = Files.list(sprites)) { st.filter(f -> f.toString().endsWith(".png")).sorted().forEach(files::add); }
        float LH = CameraRig.LEVEL_HEIGHT;
        List<Object[]> shots = new ArrayList<>();
        GeometryBuilder g = new GeometryBuilder(LH);
        cairn.frame.Shaper sh = new cairn.frame.Shaper(g);
        int idx = 0;
        List<StaticBatch> pagesBuilt = new ArrayList<>();
        for (Path f : files) {
            String name = f.getFileName().toString().replace(".png", "");
            String v = exact.get(name);
            if (v == null) { int best = -1; for (String[] p : pre) if (name.startsWith(p[0]) && p[0].length() > best) { best = p[0].length(); v = p[1]; } }
            if (v == null) continue;
            String[] w = v.split("\\s+");
            BufferedImage img = ImageIO.read(f.toFile());
            int iw = img.getWidth(), ih = img.getHeight(), top = ih, bottom = 0;
            double r = 0, gg = 0, b = 0; int n = 0;
            for (int y = 0; y < ih; y++) for (int x = 0; x < iw; x++) {
                int c = img.getRGB(x, y);
                if ((c >>> 24) < 128) continue;
                top = Math.min(top, y); bottom = Math.max(bottom, y);
                r += (c >> 16) & 255; gg += (c >> 8) & 255; b += c & 255; n++;
            }
            if (n == 0) continue;
            float[] tint = {(float) (r / n / 255), (float) (gg / n / 255), (float) (b / n / 255)};
            float tilePx = iw >= 128 ? 128 : iw, pxH = 1.5f * tilePx / LH;
            float contentH = Math.max(0.1f, (ih - tilePx * 0.5f - top) / pxH);
            if (idx > 0 && idx % 36 == 0) {
                pagesBuilt.add(g.build(91 + pagesBuilt.size(), List.of(), 12f, 12f, 40));
                g = new GeometryBuilder(LH);
                sh = new cairn.frame.Shaper(g);
            }
            int li = idx % 36;
            float gx = (li % 6) * 4f + 2f, gz = (li / 6) * 4f + 2f;
            for (int yy = -1; yy <= 1; yy++) for (int xx = -1; xx <= 1; xx++)
                g.untextured().color(0.5f, 0.52f, 0.48f).light(1, 1, 1).horizontal(gx + xx, gz + yy, gx + xx + 1, gz + yy + 1, 0.002f, true);
            String kind = w[0];
            if (kind.equals("CARD")) {
                String fm = want.get(w[1]);
                float hh = w.length > 2 ? Float.parseFloat(w[2]) : 0.6f;
                if (fm != null) card(g, open(ft.id(fm)), gx + 0.5f, gz + 0.5f, Math.min(0.6f, hh * 0.75f), hh, hh > 0.45f ? 3 : 2);
            } else if (!kind.equals("DECAL") && !kind.equals("BILLBOARD") && !kind.equals("NONE")) {
                var k = cairn.frame.FurnitureShapes.Kind.valueOf(kind);
                float hh = w.length > 1 ? Float.parseFloat(w[1]) : contentH;
                if (k == cairn.frame.FurnitureShapes.Kind.CEILING_LIGHT || k == cairn.frame.FurnitureShapes.Kind.TUBE_LIGHT) hh = 1.2f;
                cairn.frame.FurnitureShapes.build(sh, new cairn.frame.FurnitureShapes.Piece(k, gx + 0.5f, gz + 0.5f, 0, 0, hh, tint, true,
                        false, false, false, false), mats, new float[]{1, 1, 1});
            } else continue;
            g.untextured().color(1, 1, 1);
            shots.add(new Object[]{name, v, img, gx + 0.5f, gz + 0.5f});
            idx++;
        }
        pagesBuilt.add(g.build(91 + pagesBuilt.size(), List.of(), 12f, 12f, 40));
        System.out.println("  sprite showcase: " + shots.size() + " models");
        int cols = 6, cw = 300, ch = 170;
        int pages = (shots.size() + 35) / 36;
        for (int pg = 0; pg < pages; pg++) {
            BufferedImage sheet = new BufferedImage(cols * cw, 6 * ch, BufferedImage.TYPE_INT_RGB);
            java.awt.Graphics2D gr = sheet.createGraphics();
            gr.setColor(new java.awt.Color(60, 62, 68)); gr.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
            for (int i = pg * 36; i < Math.min(shots.size(), pg * 36 + 36); i++) {
                Object[] sh2 = shots.get(i);
                float cx = (Float) sh2[3], cz = (Float) sh2[4];
                CameraState iso = rig.pose(ViewMode.ISO, cx, cz, 0.12f, 0f, -1f, orthoHalf * 0.55f, 40, 0.016f);
                tweak = s -> { s.actors.count = 0; s.compass = false; s.fogStart = 1e5f; s.fogEnd = 2e5f; };
                StaticBatch scene = pagesBuilt.get(pg);
                renderFrame(renderer, scene, iso, iso, 1f, cx, cz, 0f, -1f, W, H, gameFbo, null);
                renderFrame(renderer, scene, iso, iso, 1f, cx, cz, 0f, -1f, W, H, gameFbo, null);
                tweak = null;
                glBindFramebuffer(GL_READ_FRAMEBUFFER, gameFbo);
                int rw = 300, rh = 300;
                ByteBuffer buf = ByteBuffer.allocateDirect(rw * rh * 4);
                glReadPixels(W / 2 - rw / 2, H / 2 - rh / 2 + 20, rw, rh, GL_RGBA, GL_UNSIGNED_BYTE, buf);
                BufferedImage crop = new BufferedImage(rw, rh, BufferedImage.TYPE_INT_RGB);
                for (int y = 0; y < rh; y++) for (int x = 0; x < rw; x++) {
                    int k2 = ((rh - 1 - y) * rw + x) * 4;
                    crop.setRGB(x, y, ((buf.get(k2) & 0xFF) << 16) | ((buf.get(k2 + 1) & 0xFF) << 8) | (buf.get(k2 + 2) & 0xFF));
                }
                int j = i - pg * 36, ox = (j % cols) * cw, oy = (j / cols) * ch;
                BufferedImage sp = (BufferedImage) sh2[2];
                float sc = Math.min(140f / sp.getWidth(), 150f / sp.getHeight());
                gr.drawImage(sp, ox + 2, oy + 2, (int) (sp.getWidth() * sc), (int) (sp.getHeight() * sc), null);
                gr.drawImage(crop, ox + 145, oy + 2, 150, 150, null);
                gr.setColor(java.awt.Color.YELLOW);
                gr.drawString(((String) sh2[0]).replaceFirst("^(furniture_|fixtures_|appliances_|location_)", "") + " = " + sh2[1], ox + 3, oy + ch - 6);
            }
            ImageIO.write(sheet, "png", out.resolve("sprites_" + pg + ".png").toFile());
        }
    }

    static void roofWalls(GeometryBuilder g, boolean[][] t, int ox, int oz, float h) {
        g.untextured().color(0.75f, 0.7f, 0.6f).light(1, 1, 1);
        for (int y = 0; y < t.length; y++) for (int x = 0; x < t[0].length; x++) {
            if (!t[y][x]) continue;
            boolean n = y == 0 || !t[y - 1][x], s = y == t.length - 1 || !t[y + 1][x], w = x == 0 || !t[y][x - 1], e = x == t[0].length - 1 || !t[y][x + 1];
            float X = ox + x, Z = oz + y;
            if (n) g.quad(X, 0, Z, X + 1, 0, Z, X + 1, h, Z, X, h, Z, 0, 0, -1);
            if (s) g.quad(X, 0, Z + 1, X + 1, 0, Z + 1, X + 1, h, Z + 1, X, h, Z + 1, 0, 0, 1);
            if (w) g.quad(X, 0, Z, X, 0, Z + 1, X, h, Z + 1, X, h, Z, -1, 0, 0);
            if (e) g.quad(X + 1, 0, Z, X + 1, 0, Z + 1, X + 1, h, Z + 1, X + 1, h, Z, 1, 0, 0);
        }
    }

    static cairn.frame.TexInfo open(int id) {
        return new cairn.frame.TexInfo(id, -1e4f, -1e4f, 1e4f, 1e4f, 0, 0, 1, 1, 1, 1, 1);
    }

    static void card(GeometryBuilder g, cairn.frame.TexInfo t, float cx, float cz, float half, float top, int planes) {
        g.texture(t);
        for (int i = 0; i < planes; i++) {
            float a = 0.3f + (float) Math.PI * i / planes;
            float dx = (float) Math.cos(a) * half, dz = (float) Math.sin(a) * half;
            g.quadUV(cx - dx, 0, cz - dz, 0, 1, cx + dx, 0, cz + dz, 1, 1, cx + dx, top, cz + dz, 1, 0, cx - dx, top, cz - dz, 0, 0, dz, 0, -dx);
        }
    }

    static void glUseProgram0() { org.lwjgl.opengl.GL20.glUseProgram(0); }

    static long hostId(int x, int y) { return ((long) x << 32) | y; }

    /** A small test lot: grass + road, a room with a door and a window, props, a tree, three sofas. */
    static AssetRegistry SCENE_ASSETS;

    static StaticBatch buildScene(AssetKey sofa) {
        GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
        float Hh = CameraRig.LEVEL_HEIGHT;
        for (int y = -16; y <= 22; y++) {
            for (int x = -16; x <= 24; x++) {
                boolean road = x >= 13 && x <= 16;
                boolean room = x >= 2 && x <= 8 && y >= 0 && y <= 6;
                if (road) g.color(0.3f, 0.3f, 0.31f);
                else if (room) g.color(0.55f, 0.43f, 0.31f);
                else g.color(0.34f, 0.45f, 0.22f);
                g.light(room ? 0.85f : 1f, room ? 0.82f : 1f, room ? 0.78f : 1f);
                g.horizontal(x, y, x + 1, y + 1, 0.002f, true);
            }
        }
        g.light(1, 1, 1).color(0.68f, 0.66f, 0.61f);
        float t = 0.045f;
        for (int x = 2; x <= 8; x++) {
            if (x == 5) { // door frame: lintel + posts
                g.box(x + 0.5f, 0.82f * Hh, 0, 0.5f + t, 0.18f * Hh, t, 0, true);
                continue;
            }
            g.box(x + 0.5f, 0, 0, 0.5f + t, Hh, t, 0, false);        // north wall
            if (x == 3) { // window in the south wall
                g.box(x + 0.5f, 0, 7, 0.5f + t, 0.36f * Hh, t, 0, false);
                g.box(x + 0.5f, 0.8f * Hh, 7, 0.5f + t, 0.2f * Hh, t, 0, true);
            } else {
                g.box(x + 0.5f, 0, 7, 0.5f + t, Hh, t, 0, false);
            }
        }
        for (int y = 0; y <= 6; y++) {
            g.box(2, 0, y + 0.5f, t, Hh, 0.5f + t, 0, false);
            g.box(9, 0, y + 0.5f, t, Hh, 0.5f + t, 0, false);
        }
        g.color(0.58f, 0.57f, 0.55f).box(8.5f, 0, 5.5f, 0.4f, 1.7f, 0.4f, 0, false);   // fridge
        g.color(0.5f, 0.46f, 0.4f).box(7.5f, 0, 0.5f, 0.4f, 0.88f, 0.4f, 0, false);   // counter
        g.color(0.36f, 0.26f, 0.18f).box(0.5f, 0, 10.5f, 0.14f, 2.6f, 0.14f, 0, false); // tree
        g.color(0.22f, 0.36f, 0.16f).box(0.5f, 2.0f, 10.5f, 1.15f, 2.8f, 1.15f, 0.4f, true);

        List<BoundObject> bound = new ArrayList<>();
        bound.add(new BoundObject(hostId(4, 4), "furniture_seating_indoor_01_0", sofa, 0, 4.5f, 0, 4.5f, 0.85f, 0.82f, 0.78f));
        bound.add(new BoundObject(hostId(6, 4), "furniture_seating_indoor_01_1", sofa, 90, 6.5f, 0, 4.5f, 0.85f, 0.82f, 0.78f));
        bound.add(new BoundObject(hostId(5, 2), "furniture_seating_indoor_01_4", sofa, 0, 5.5f, 0, 2.5f, 0.85f, 0.82f, 0.78f));
        if (SCENE_ASSETS != null) {                 // model pack objects, placed like WorldScanner does
            String[][] put = {{"carpentry_01_16", "2", "9"}, {"industry_01_22", "3", "9"}, {"carpentry_02_122", "4", "9"}};
            for (String[] o : put) {
                var sm = SCENE_ASSETS.spriteModel(o[0]);
                int x = Integer.parseInt(o[1]), y = Integer.parseInt(o[2]);
                bound.add(new BoundObject(hostId(x, y), o[0], sm.model(), sm.yaw(), x + 0.5f, sm.lift(), y + 0.5f, 0.9f, 0.88f, 0.84f, sm.scale()));
            }
        }
        return g.build(1, bound, 3.5f, 5.5f, 22);
    }

    static void write(Path file, int fbo, int w, int h) throws Exception {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4);
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = ((h - 1 - y) * w + x) * 4;
                img.setRGB(x, y, ((buf.get(i) & 0xFF) << 16) | ((buf.get(i + 1) & 0xFF) << 8) | (buf.get(i + 2) & 0xFF));
            }
        }
        ImageIO.write(img, "png", file.toFile());
    }

    static void check(String name, boolean ok, Object detail) {
        if (ok) { passed++; System.out.println("  ok   " + name); }
        else { failed++; System.out.println("  FAIL " + name + "  -> " + detail); }
    }
}

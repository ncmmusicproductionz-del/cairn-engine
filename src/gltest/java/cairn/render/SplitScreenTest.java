/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.render;

import cairn.asset.AssetConfig;
import cairn.asset.AssetRegistry;
import cairn.asset.swap.SwapService;
import cairn.frame.ActorList;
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
import static org.lwjgl.opengl.GL15.GL_ARRAY_BUFFER_BINDING;
import static org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM;
import static org.lwjgl.opengl.GL30.*;

/**
 * Split screen, the way the game draws it: the world is drawn once per local player, each into
 * its own part of the screen, one after the other. Player 1 (top) and player 2 (bottom, a
 * controller player) each get their own Cairn renderer, 3D world and camera. Checks that both
 * halves are drawn, neither spills into the other, the game's GL state is left as it was, the
 * views stay steady frame to frame (no thrashing between the two players' worlds), and that
 * player 2 leaving and coming back works.
 *
 * Usage: SplitScreenTest <atlasDir> <outDir>
 */
public final class SplitScreenTest {
    static int passed, failed;

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[1]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(640, 360, "cairn-split", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = 960, H = 540;
        int gameFbo = glGenFramebuffers(), gameTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gameTex, 0);
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();
        FlickerTest.loadAtlas(Path.of(args[0]));

        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        SwapService swaps = new SwapService(assets);
        CairnRenderer p1 = new CairnRenderer(assets, swaps), p2 = new CairnRenderer(assets, swaps);
        StaticBatch world1 = FlickerTest.build(201), world2 = FlickerTest.build(202);
        CameraRig rig1 = new CameraRig(), rig2 = new CameraRig();
        int half = H / 2;
        float orthoHalf = half * 0.5f * (float) Math.sqrt(2) / 128f;

        int[] a = null, b = null;
        long diff1 = 0, diff2 = 0;
        for (int f = 0; f < 80; f++) {
            // the game's frame: clear to magenta, then each player's world into their half
            glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
            glViewport(0, 0, W, H);
            glClearColor(1, 0, 1, 1);
            glClear(GL_COLOR_BUFFER_BIT);
            CameraState c1 = rig1.pose(ViewMode.THIRD, 6, 16, 0, 0, -1, orthoHalf, 22, 0.016f);
            CameraState c2 = rig2.pose(ViewMode.ISO, 12, 14, 0, -1, 0, orthoHalf, 22, 0.016f);
            draw(p1, world1, c1, 0, 0, half, W, half, gameFbo);       // player 1: top half (GL y up)
            draw(p2, world2, c2, 1, 0, 0, W, half, gameFbo);         // player 2: bottom half
            int[] px = FlickerTest.read(gameFbo, W, H);
            if (f >= 60) {
                // still cameras: after settling, each half must be steady
                if (a != null) for (int i = 0; i < px.length; i++) {
                    if (luma(px[i]) - luma(a[i]) > 60 || luma(a[i]) - luma(px[i]) > 60) { if (i / W < half) diff1++; else diff2++; }
                }
                a = px;
            }
            b = px;
            if (f == 0) {
                check("frame 1: no GL errors", glGetError() == GL_NO_ERROR, null);
            }
        }
        javax.imageio.ImageIO.write(FlickerTest.toImage(b, W, H), "png", out.resolve("split_screen.png").toFile());
        int magentaTop = 0, magentaBottom = 0;
        for (int i = 0; i < b.length; i++) {
            int c = b[i];
            boolean m = ((c >> 16) & 255) > 240 && ((c >> 8) & 255) < 20 && (c & 255) > 240;
            if (m) { if (i / W < half) magentaTop++; else magentaBottom++; }
        }
        check("player 1's half is fully drawn", magentaTop == 0, magentaTop + " magenta px");
        check("player 2's half is fully drawn", magentaBottom == 0, magentaBottom + " magenta px");
        check("player 1's view is steady (no thrashing between the two worlds)", diff1 < W * half / 500, diff1);
        check("player 2's view is steady", diff2 < W * half / 500, diff2);
        check("the halves show different places", differs(b, W, half), null);
        check("no GL errors", glGetError() == GL_NO_ERROR, null);
        check("game state restored", glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) == gameFbo && glGetInteger(GL_CURRENT_PROGRAM) == 0
                && glGetInteger(GL_ARRAY_BUFFER_BINDING) == 0, null);

        // player 2 leaves: their renderer gives its memory back; player 1 goes on; player 2 returns
        p2.releaseGpu();
        for (int f = 0; f < 5; f++) {
            glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
            glViewport(0, 0, W, H);
            glClear(GL_COLOR_BUFFER_BIT);
            draw(p1, world1, rig1.pose(ViewMode.THIRD, 6, 16, 0, 0, -1, orthoHalf * 2, 22, 0.016f), 0, 0, 0, W, H, gameFbo);
        }
        int[] solo = FlickerTest.read(gameFbo, W, H);
        int mag = 0;
        for (int c : solo) if (((c >> 16) & 255) > 240 && ((c >> 8) & 255) < 20 && (c & 255) > 240) mag++;
        check("player 1 alone again: full screen drawn", mag == 0, mag);
        javax.imageio.ImageIO.write(FlickerTest.toImage(solo, W, H), "png", out.resolve("split_solo.png").toFile());
        for (int f = 0; f < 20; f++) {
            glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
            glViewport(0, 0, W, H);
            glClear(GL_COLOR_BUFFER_BIT);
            draw(p1, world1, rig1.pose(ViewMode.THIRD, 6, 16, 0, 0, -1, orthoHalf, 22, 0.016f), 0, 0, half, W, half, gameFbo);
            draw(p2, world2, rig2.pose(ViewMode.ISO, 12, 14, 0, -1, 0, orthoHalf, 22, 0.016f), 1, 0, 0, W, half, gameFbo);
        }
        int[] back = FlickerTest.read(gameFbo, W, H);
        mag = 0;
        for (int i = 0; i < back.length; i++) { int c = back[i]; if (((c >> 16) & 255) > 240 && ((c >> 8) & 255) < 20 && (c & 255) > 240) mag++; }
        check("player 2 joins again: both halves drawn", mag == 0, mag);
        check("still no GL errors", glGetError() == GL_NO_ERROR, null);
        check("renderer still enabled", !RenderStatus.isDisabled(), RenderStatus.reason());
        javax.imageio.ImageIO.write(FlickerTest.toImage(back, W, H), "png", out.resolve("split_rejoin.png").toFile());

        // 3D off: both players give everything back (3D world, models, buffers), then 3D on again
        int bound = glGetInteger(GL_ARRAY_BUFFER_BINDING);
        p1.releaseGpu();
        p2.releaseGpu();
        check("3D off: memory released, game state untouched", glGetError() == GL_NO_ERROR && glGetInteger(GL_ARRAY_BUFFER_BINDING) == bound, null);
        for (int f = 0; f < 20; f++) {
            glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
            glViewport(0, 0, W, H);
            glClear(GL_COLOR_BUFFER_BIT);
            draw(p1, world1, rig1.pose(ViewMode.ISO, 6, 16, 0, 0, -1, orthoHalf, 22, 0.016f), 0, 0, half, W, half, gameFbo);
            draw(p2, world2, rig2.pose(ViewMode.ISO, 12, 14, 0, -1, 0, orthoHalf, 22, 0.016f), 1, 0, 0, W, half, gameFbo);
        }
        int[] again = FlickerTest.read(gameFbo, W, H);
        mag = 0;
        for (int c : again) if (((c >> 16) & 255) > 240 && ((c >> 8) & 255) < 20 && (c & 255) > 240) mag++;
        check("3D on again: both worlds rebuilt and drawn", mag == 0 && differs(again, W, half), mag);
        check("no GL errors after 3D comes back", glGetError() == GL_NO_ERROR, null);

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static void draw(CairnRenderer r, StaticBatch world, CameraState cam, int player, int vx, int vy, int vw, int vh, int gameFbo) {
        // game-like state Cairn must leave alone
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glViewport(vx, vy, vw, vh);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        GlSmokeTest.glUseProgram0();
        glBindVertexArray(0);
        FrameSnapshot s = new FrameSnapshot();
        s.playerIndex = player;
        s.extras = player == 0;
        s.camFrom = cam; s.camTo = cam; s.camBlend = 1f;
        s.statics = world;
        GlSmokeTest.sun(s, 0.45f, 0.62f, 0.35f);
        s.daylight = 1f;
        s.sky[0] = 0.32f; s.sky[1] = 0.46f; s.sky[2] = 0.72f;
        s.fogStart = 18; s.fogEnd = 26f;
        s.skyBrightness = 1f;
        GlSmokeTest.preset(s, 2);
        s.alphaToCoverage = true;
        ActorList al = s.actors;
        al.add(ActorList.CHARACTER, 6, 0, 16, 0, 0.26f, 1.76f, 0.16f, 0.25f, 0.42f, 0.7f, 1, 1, 1);
        al.add(ActorList.CHARACTER, 12, 0, 14, 0, 0.26f, 1.76f, 0.16f, 0.7f, 0.3f, 0.25f, 1, 1, 1);
        r.render(s);
    }

    static int luma(int c) { return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8; }

    static boolean differs(int[] px, int w, int half) {
        long d = 0;
        for (int y = 0; y < half; y++) for (int x = 0; x < w; x++) d += Math.abs(luma(px[y * w + x]) - luma(px[(y + half) * w + x]));
        return d > (long) w * half * 10;
    }

    static void check(String name, boolean ok, Object detail) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok || detail == null ? "" : " (" + detail + ")"));
    }
}

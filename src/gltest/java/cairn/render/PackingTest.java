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
import cairn.render.gl.GlBackend;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static cairn.render.GlSmokeTest.check;
import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * The lean world batch (1.17): the packed 48-byte vertex, the 16 x 16 chunks, frustum and
 * occlusion culling (the picture must not change, only the work), and the Java copy let go after
 * upload (with a rebuild asked for when the video memory copy is lost).
 *
 * Usage: PackingTest <outDir>
 */
public final class PackingTest {

    static final float H = CameraRig.LEVEL_HEIGHT;

    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[0]);
        Files.createDirectories(out);

        // ---- the packed vertex, read back
        GeometryBuilder g = new GeometryBuilder(H);
        g.color(0.62f, 0.6f, 0.58f).light(1.75f, 0.5f, 0.125f);
        g.horizontal(3, 4, 4, 5, 0.5f, true);
        StaticBatch one = g.build(1, new ArrayList<>(), 0, 0, 8);
        check("48 bytes a vertex (was 72)", StaticBatch.STRIDE == 48 && one.vertices.capacity() == one.vertexCount * 48, one.vertices.capacity());
        ByteBuffer v = one.vertices;
        check("position kept exactly", v.getFloat(0) >= 3f && v.getFloat(0) <= 4f && v.getFloat(4) == 0.5f, v.getFloat(4));
        check("normal packed (up)", v.get(StaticBatch.OFF_NRM + 1) == 127 && v.get(StaticBatch.OFF_NRM) == 0, v.get(StaticBatch.OFF_NRM + 1));
        float r = half(v.getShort(StaticBatch.OFF_COL)), lr = half(v.getShort(StaticBatch.OFF_LIGHT)), lb = half(v.getShort(StaticBatch.OFF_LIGHT + 4));
        check("colour within half-float precision", Math.abs(r - 0.62f) < 0.001f, r);
        check("light above 1 kept (lamps brighten)", Math.abs(lr - 1.75f) < 0.002f && Math.abs(lb - 0.125f) < 0.0005f, lr + " " + lb);
        int rs = v.getShort(StaticBatch.OFF_RECT) & 0xFFFF, re = v.getShort(StaticBatch.OFF_RECT + 4) & 0xFFFF;
        check("untextured faces: empty rect = never clipped", rs == 0 && re == 0, rs + ".." + re);

        // ---- chunks
        StaticBatch world = scene(1);
        Set<Integer> chunks = new HashSet<>();
        boolean boxes = true;
        for (StaticBatch.Section s : world.sections) {
            chunks.add(s.chunk());
            float[] b = s.box();
            boxes &= b != null && b[3] - b[0] <= StaticBatch.CHUNK + 1 && b[5] - b[2] <= StaticBatch.CHUNK + 1;
        }
        check("the world comes in 16 x 16 tile chunks (" + chunks.size() + ")", chunks.size() >= 36, chunks.size());
        check("each part knows its bounds", boxes, null);

        // ---- plain ceilings merged
        cairn.frame.Undersides u = new cairn.frame.Undersides();
        float[] even = {0.8f, 0.8f, 0.75f}, bright = {1.4f, 1.2f, 0.9f};
        for (int y = 0; y < 20; y++) for (int x = 0; x < 20; x++) {
            boolean lamp = x == 5 && y == 5;
            u.add(x, y, 1, even, lamp ? bright : even, even, even);
        }
        GeometryBuilder gc = new GeometryBuilder(H);
        u.emit(gc, H, 0.62f, 0.6f, 0.58f);
        StaticBatch ceil = gc.build(3, new ArrayList<>(), 0, 0, 30);
        double area = 0;
        for (int q = 0; q < ceil.vertexCount; q += 3) {
            ByteBuffer cv = ceil.vertices;
            float ax = cv.getFloat(q * 48), az = cv.getFloat(q * 48 + 8), bx = cv.getFloat((q + 1) * 48), bz = cv.getFloat((q + 1) * 48 + 8);
            float cx = cv.getFloat((q + 2) * 48), cz = cv.getFloat((q + 2) * 48 + 8);
            area += Math.abs((bx - ax) * (cz - az) - (cx - ax) * (bz - az)) * 0.5;
        }
        check("ceilings merged: 400 tiles in " + u.lastQuads + " quads (was 400)", u.lastTiles == 400 && u.lastQuads <= 12, u.lastQuads);
        check("the merged ceiling covers exactly the same tiles", Math.abs(area - 400) < 1e-3, area);
        float yy = ceil.vertices.getFloat(4);
        check("at the underside's height, facing down", Math.abs(yy - (H - 0.004f)) < 1e-5 && ceil.vertices.get(StaticBatch.OFF_NRM + 1) == -127, yy);
        Set<Integer> cc = new HashSet<>();
        for (StaticBatch.Section s : ceil.sections) { cc.add(s.chunk()); float[] b = s.box(); boxes &= b[3] - b[0] <= 16 && b[5] - b[2] <= 16; }
        check("merged quads stay inside their chunk (" + cc.size() + " chunks)", boxes && cc.size() == 4, cc.size());

        // ---- GL
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "cairn-packing", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = 960, Hh = 540;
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

        // standing in front of a long high wall, looking at it: the far side is hidden behind it
        CameraState cam = new CameraState(false, 48f, 1.7f, 20f, 48f, 1.9f, 32f, 60f, 0, 0.05f, 200f);
        float[] p = new float[3];
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; s.frustumCulling = false; s.occlusionCulling = false; };
        int[] all = shot(renderer, world, cam, W, Hh, fbo, out.resolve("cull_off.png"));
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; s.frustumCulling = true; s.occlusionCulling = false; };
        int[] fr = shot(renderer, world, cam, W, Hh, fbo, out.resolve("cull_frustum.png"));
        String fs = CairnRenderer.cullStatus;
        check("frustum culling: same picture (" + String.format("%.3f", diff(all, fr)) + ")", diff(all, fr) < 0.2, null);
        check("frustum culling skips what's behind the camera (" + fs + ")", outOfView(fs) >= 10, fs);
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; s.frustumCulling = true; s.occlusionCulling = true; };
        int[] oc = shot(renderer, world, cam, W, Hh, fbo, out.resolve("cull_occlusion.png"));
        String os = CairnRenderer.cullStatus;
        check("occlusion culling: same picture (" + String.format("%.3f", diff(all, oc)) + ")", diff(all, oc) < 0.2, null);
        check("occlusion culling skips the chunks behind the wall (" + os + ")", hidden(os) >= 8, os);
        // turn round: the hidden chunks come straight back
        CameraState back = new CameraState(false, 48f, 6f, 60f, 48f, 1f, 40f, 60f, 0, 0.05f, 200f);
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; s.frustumCulling = false; s.occlusionCulling = false; };
        int[] bAll = shot(renderer, world, back, W, Hh, fbo, out.resolve("back_off.png"));
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; s.frustumCulling = true; s.occlusionCulling = true; };
        int[] bOc = shot(renderer, world, back, W, Hh, fbo, out.resolve("back_occlusion.png"));
        check("seen from the other side, nothing is missing (" + String.format("%.3f", diff(bAll, bOc)) + ")", diff(bAll, bOc) < 0.2, CairnRenderer.cullStatus);

        // ---- faces whose UVs run far past 1 (tiled materials, furniture far from the map origin) are
        // drawn whole: 1.17 packed the "never clip" rect into 0..1 and the shader cut them away
        {
            int white = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, white);
            ByteBuffer px = org.lwjgl.BufferUtils.createByteBuffer(4 * 4 * 4);
            for (int i = 0; i < 16; i++) px.put((byte) 200).put((byte) 60).put((byte) 60).put((byte) 255);
            px.flip();
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 4, 4, 0, GL_RGBA, GL_UNSIGNED_BYTE, px);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            GeometryBuilder gb = new GeometryBuilder(H);
            for (int z = 0; z < 12; z++) for (int x = 0; x < 12; x++) gb.color(0.3f, 0.5f, 0.3f).light(1, 1, 1).horizontal(x + 40, z + 40, x + 41, z + 41, 0f, true);
            cairn.frame.Shaper sh = new cairn.frame.Shaper(gb);
            sh.place(44.5f, 0, 46f, 0).light(new float[]{1, 1, 1}).color(0.2f, 0.3f, 0.9f);
            sh.box(null, -1.2f, 1.2f, 0f, 2f, -0.4f, 0.4f);                                   // untextured, tiled UVs 43..46
            sh.place(48.5f, 0, 46f, 0).color(1, 1, 1);
            sh.box(cairn.frame.Shaper.Mat.tiled(GlSmokeTest.open(white), 1.5f), -1.2f, 1.2f, 0f, 2f, -0.4f, 0.4f);   // a tiling material
            StaticBatch tb = gb.build(77, new ArrayList<>(), 46f, 46f, 12f);
            CameraState see = new CameraState(false, 46.5f, 1.2f, 52f, 46.5f, 1f, 46f, 50f, 0, 0.05f, 60f);
            GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; };
            int[] img = shot(renderer, tb, see, W, Hh, fbo, out.resolve("tiled_uvs.png"));
            int blue = 0, red = 0;
            for (int py = Hh / 2 - 40; py < Hh / 2 + 40; py++) for (int pxl = 0; pxl < W; pxl++) {
                int c = img[py * W + pxl], cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
                if (cb > cr + 40 && cb > cg + 20) blue++;
                if (cr > cg + 60 && cr > cb + 60) red++;
            }
            check("an untextured box with tiled UVs is drawn whole (" + blue + " pixels)", blue > 12000, blue);
            check("a box with a tiling material is drawn whole (" + red + " pixels)", red > 12000, red);
        }

        // ---- the Java copy let go after upload
        StaticBatch lean = scene(2);
        lean.dropAfterUpload = true;
        long heapBefore = lean.vertices.capacity();
        GlSmokeTest.tweak = s -> { s.fogStart = 300; s.fogEnd = 400; s.temporalAA = false; };
        int[] l = shot(renderer, lean, cam, W, Hh, fbo, out.resolve("lean.png"));
        check("the Java copy is let go once uploaded (" + heapBefore / 1024 + " KB freed)", lean.vertices == null, null);
        check("and the world still draws", diff(all, l) < 0.2, String.format("%.3f", diff(all, l)));
        check("no rebuild asked for", !CairnRenderer.takeWorldLost(), null);
        renderer.releaseGpu();
        shot(renderer, lean, cam, W, Hh, fbo, null);
        check("video memory released: the host is asked to build the world again", CairnRenderer.takeWorldLost(), null);
        check("the memory readout knows the world's size", CairnRenderer.worldBytes() == (long) lean.vertexCount * 48, CairnRenderer.worldBytes());

        System.out.println(GlSmokeTest.passed + " passed, " + GlSmokeTest.failed + " failed");
        GLFW.glfwDestroyWindow(win);
        GLFW.glfwTerminate();
        System.exit(GlSmokeTest.failed > 0 ? 1 : 0);
    }

    /** 96 x 96 tiles of ground, a long wall across it at z = 30, blocks dotted about on both sides. */
    static StaticBatch scene(long version) {
        GeometryBuilder g = new GeometryBuilder(H);
        for (int z = 0; z < 96; z++) for (int x = 0; x < 96; x++) {
            g.color(((x + z) & 1) == 0 ? 0.36f : 0.33f, 0.45f, 0.24f).light(1f, 1f, 1f);
            g.horizontal(x, z, x + 1, z + 1, 0f, true);
        }
        g.color(0.7f, 0.66f, 0.6f);
        for (int x = 0; x < 96; x += 2) g.box(x + 1f, 0f, 30.5f, 1f, 14f, 0.5f, 0, false);
        for (int i = 0; i < 60; i++) {
            float x = 4 + (i * 37) % 88, z = 4 + (i * 53) % 88;
            g.color(0.3f + (i % 5) * 0.12f, 0.3f, 0.5f - (i % 3) * 0.1f);
            g.box(x, 0f, z, 0.6f, 1f + (i % 4), 0.6f, i * 0.4f, false);
        }
        return g.build(version, new ArrayList<>(), 48f, 48f, 48f);
    }

    static int[] shot(CairnRenderer r, StaticBatch s, CameraState cam, int W, int H, int fbo, Path file) throws Exception {
        for (int f = 0; f < 12; f++) GlSmokeTest.renderFrame(r, s, cam, cam, 1f, cam.eyeX(), cam.eyeZ(), 0f, 1f, W, H, fbo, null);
        if (file != null) GlSmokeTest.write(file, fbo, W, H);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        int[] px = new int[W * H];
        for (int i = 0; i < W * H; i++) px[i] = ((b.get(i * 4) & 0xFF) << 16) | ((b.get(i * 4 + 1) & 0xFF) << 8) | (b.get(i * 4 + 2) & 0xFF);
        return px;
    }

    /** Pixels that differ clearly (a missing or extra surface, not filtering noise), per mille. */
    static double diff(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            int d = 0;
            for (int k = 0; k < 24; k += 8) d = Math.max(d, Math.abs(((a[i] >> k) & 0xFF) - ((b[i] >> k) & 0xFF)));
            if (d > 40) n++;
        }
        return n * 1000.0 / a.length;
    }

    static int outOfView(String s) { return number(s, " out of view"); }

    static int hidden(String s) { return number(s, " hidden"); }

    static int number(String s, String after) {
        int i = s.indexOf(after);
        if (i < 0) return -1;
        int j = s.lastIndexOf(' ', i - 1);
        return Integer.parseInt(s.substring(j + 1, i));
    }

    /** IEEE half -> float. */
    static float half(short h) {
        int e = (h >> 10) & 0x1F, m = h & 0x3FF;
        float f = e == 0 ? m / 1024f / 16384f : (float) ((1 + m / 1024.0) * Math.pow(2, e - 15));
        return (h & 0x8000) != 0 ? -f : f;
    }
}

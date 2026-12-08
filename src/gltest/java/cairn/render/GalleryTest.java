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

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * Loads a model pack the way the game does (pack.txt + named files), lays every model out on a
 * grass field and renders it with the real renderer: iso views across the field plus a few
 * close-ups. Usage: GalleryTest <packDir> <layout.json> <outDir> [modFolder]
 */
public final class GalleryTest {
    public static void main(String[] args) throws Exception {
        Path pack = Path.of(args[0]);
        String layoutJson = Files.readString(Path.of(args[1]));
        Path out = Path.of(args[2]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(960, 540, "cairn-gallery", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        int W = 1280, H = 720;
        int gameFbo = glGenFramebuffers(), gameTex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gameTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glBindFramebuffer(GL_FRAMEBUFFER, gameFbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, gameTex, 0);
        atomics.shaders.AtomicShaders.setRoot(out.resolve("zomboid"));
        cairn.render.ext.ArfLink.init();

        AssetRegistry assets = new AssetRegistry(GlBackend.INSTANCE, AssetConfig.defaults());
        var rep = assets.install(List.of(SimplePack.parse(pack)));
        System.out.println("install errors: " + rep.errors().size());
        for (var e : rep.errors()) System.out.println("  " + e);
        SwapService swaps = new SwapService(assets);
        CairnRenderer renderer = new CairnRenderer(assets, swaps);

        // layout: [["sprite", x, z], ...] or [["sprite", x, z, floor], ...] (floor: the level above the ground it stands on)
        List<BoundObject> bound = new ArrayList<>();
        int missing = 0, maxX = 0, maxZ = 0;
        String body = layoutJson.trim();
        body = body.substring(1, body.length() - 1);
        for (String item : body.split("\\]\\s*,\\s*\\[")) {
            String s = item.replace("[", "").replace("]", "").replace("\"", "");
            String[] f = s.split(",");
            String name = f[0].trim();
            int x = Integer.parseInt(f[1].trim()), z = Integer.parseInt(f[2].trim());
            int floor = f.length > 3 ? Integer.parseInt(f[3].trim()) : 0;
            var sm = assets.spriteModel(name);
            if (sm == null) { missing++; System.out.println("NOT BOUND: " + name); continue; }
            long id = (((long) x & 0xFFFFF) << 44) | (((long) z & 0xFFFFF) << 24) | ((name.hashCode() + floor * 7919) & 0x3FFFF);
            bound.add(new BoundObject(id, name, sm.model(), sm.yaw(), x + 0.5f, floor * CameraRig.LEVEL_HEIGHT + sm.lift(), z + 0.5f, 1f, 1f, 1f, sm.scale()));
            maxX = Math.max(maxX, x); maxZ = Math.max(maxZ, z);
        }
        System.out.println("bound " + bound.size() + ", missing " + missing);
        final int MX = maxX, MZ = maxZ;
        final int[] ver = {100};
        java.util.function.BiFunction<Float, Float, StaticBatch> sceneAt = (cx, cz) -> {
            GeometryBuilder g = new GeometryBuilder(CameraRig.LEVEL_HEIGHT);
            for (int y = -4; y <= MZ + 4; y++) for (int x = -4; x <= MX + 4; x++) {
                if (Math.abs(x - cx) > 20 || Math.abs(y - cz) > 20) continue;
                g.color(((x + y) & 1) == 0 ? 0.36f : 0.33f, 0.45f, 0.24f).light(1f, 1f, 1f);
                g.horizontal(x, y, x + 1, y + 1, 0.002f, true);
            }
            List<BoundObject> near = new ArrayList<>();
            for (BoundObject o : bound) if (Math.abs(o.x() - cx) < 20 && Math.abs(o.z() - cz) < 20) near.add(o);
            return g.build(ver[0]++, near, cx, cz, 22);
        };
        StaticBatch scene = sceneAt.apply(4.5f, 3f);
        CameraRig rig = new CameraRig();
        float orthoHalf = H * 0.5f * (float) Math.sqrt(2) / 128f;
        int n = 0;
        // iso views marching over the field, 9 x 6 tiles at a time
        for (float pz = 3; pz <= maxZ + 1; pz += 6) {
            for (float px = 4.5f; px <= maxX + 1; px += 9) {
                CameraState cam = rig.pose(ViewMode.ISO, px, pz, 0, 0.6f, -0.8f, orthoHalf * 1.25f, 22, 0.016f);
                scene = sceneAt.apply(px, pz);
                int frames = n == 0 ? 400 : 60;
                for (int f = 0; f < frames; f++) {
                    GlSmokeTest.renderFrame(renderer, scene, cam, cam, 1f, px, pz, 0.6f, -0.8f, W, H, gameFbo, null);
                    Thread.sleep(5);
                }
                GlSmokeTest.write(out.resolve(String.format("iso_%02d.png", n++)), gameFbo, W, H);
            }
        }
        // close-ups in third person over the first rows
        String[] spots = System.getProperty("cairn.closeups", "2,2;5,2;8,2;11,2").split(";");
        int k = 0;
        for (String sp : spots) {
            String[] q = sp.split(",");
            float px = Float.parseFloat(q[0]), pz = Float.parseFloat(q[1]);
            float up = q.length > 2 ? Float.parseFloat(q[2]) : 0f;          // look higher (things on poles)
            CameraState cam = new CameraState(false, px + 2.2f, 1.9f + up, pz + 3.4f, px + 0.4f, 0.6f + up, pz + 0.4f, 55f, 0, 0.05f, 60f);
            scene = sceneAt.apply(px, pz);
            for (int f = 0; f < 30; f++) { GlSmokeTest.renderFrame(renderer, scene, cam, cam, 1f, px, pz, 0.6f, -0.8f, W, H, gameFbo, null); Thread.sleep(5); }
            GlSmokeTest.write(out.resolve(String.format("close_%02d.png", k++)), gameFbo, W, H);
        }
        System.out.println("gallery views: " + n + " iso, " + k + " close-ups; GL error " + glGetError());
        GLFW.glfwTerminate();
    }
}

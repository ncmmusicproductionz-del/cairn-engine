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
import cairn.frame.TexInfo;
import cairn.frame.Wires;
import cairn.host.PoleWires;
import cairn.host.SpriteFit;
import cairn.render.gl.GlBackend;
import cairn.view.CameraRig;
import cairn.view.CameraState;
import cairn.view.ViewMode;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * The two street experiments, outside the game:
 *  - "Objects wear their art all round": exported sprites are laid out the way WorldScanner lays
 *    out objects with no model (projected art on fitted boxes), once as before (one box) and once
 *    with the experiment (two-part shapes, backs turned round). In the iso view both must look
 *    the same (the art is the art); from behind, the experiment must show more of the picture.
 *  - "Wires between power poles": the Atomic Town Props pole models stand two floors high in two
 *    lines, and wires hang between the insulators where PoleWires says they are.
 *
 * Usage: ArtShapeTest <outDir> <packDir> <sprite.png>...
 */
public final class ArtShapeTest {
    static int passed, failed;
    static final float H = CameraRig.LEVEL_HEIGHT;

    static void check(String what, boolean ok) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
    }

    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[0]);
        Path pack = Path.of(a[1]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(960, 540, "cairn-artshape", 0, 0);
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
        assets.install(List.of(SimplePack.parse(pack)));
        CairnRenderer renderer = new CairnRenderer(assets, new SwapService(assets));

        // ---- the sprites, into one atlas (8 x 4 frames of 128 x 256)
        int ATL = 1024, n = Math.min(32, a.length - 2);
        BufferedImage atlas = new BufferedImage(ATL, ATL, BufferedImage.TYPE_INT_ARGB);
        BufferedImage[] spr = new BufferedImage[n];
        String[] names = new String[n];
        for (int i = 0; i < n; i++) {
            File f = new File(a[i + 2]);
            spr[i] = ImageIO.read(f);
            names[i] = f.getName().replace(".png", "");
            atlas.createGraphics().drawImage(spr[i], (i % 8) * 128, (i / 8) * 256, null);
        }
        ByteBuffer buf = ByteBuffer.allocateDirect(ATL * ATL * 4);
        for (int y = 0; y < ATL; y++) for (int x = 0; x < ATL; x++) {
            int p = atlas.getRGB(x, y);
            buf.put((byte) (p >> 16)).put((byte) (p >> 8)).put((byte) p).put((byte) (p >>> 24));
        }
        buf.flip();
        int tex = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, ATL, ATL, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);

        TexInfo[] ti = new TexInfo[n];
        SpriteFit.Box[] one = new SpriteFit.Box[n], two = new SpriteFit.Box[n];
        int twoParts = 0;
        for (int i = 0; i < n; i++) {
            BufferedImage im = spr[i];
            int x0 = 128, y0 = 256, x1 = -1, y1 = -1;
            for (int y = 0; y < 256; y++) for (int x = 0; x < 128; x++) if ((im.getRGB(x, y) >>> 24) > 127) {
                x0 = Math.min(x0, x); y0 = Math.min(y0, y); x1 = Math.max(x1, x); y1 = Math.max(y1, y);
            }
            float s0 = (i % 8) * 128f / ATL, t0 = (i / 8) * 256f / ATL;
            // trimmed like the game's frames: the opaque rectangle inside the full frame
            ti[i] = new TexInfo(tex, s0 + x0 / (float) ATL, t0 + y0 / (float) ATL, s0 + (x1 + 1) / (float) ATL, t0 + (y1 + 1) / (float) ATL,
                    x0, y0, x1 - x0 + 1, y1 - y0 + 1, 128, 256, 128);
            final BufferedImage m = im;
            SpriteFit.Mask mask = (x, y) -> x >= 0 && y >= 0 && x < 128 && y < 256 && (m.getRGB(x, y) >>> 24) > 127;
            one[i] = SpriteFit.fit(mask, ti[i], H, false);
            two[i] = SpriteFit.fit(mask, ti[i], H, true);
            if (two[i] != null && two[i].twoPart()) twoParts++;
            System.out.printf("  %-36s one %s  two %s%n", names[i], desc(one[i]), desc(two[i]));
        }
        check("some objects get a shape in two parts (" + twoParts + " of " + n + ")", twoParts >= Math.min(3, n / 3));

        StaticBatch before = scene(ti, one, false), after = scene(ti, two, true);
        CameraRig rig = new CameraRig();
        float orthoHalf = Hh * 0.5f * (float) Math.sqrt(2) / 128f;
        float cxs = 7.5f, czs = 3.5f;
        CameraState iso = rig.pose(ViewMode.ISO, cxs, czs, 0, 0.6f, -0.8f, orthoHalf * 1.3f, 22, 0.016f);
        // from behind (north-west, the sides the game never shows), a little above
        CameraState back = new CameraState(false, cxs - 7f, 4.5f, czs - 7f, cxs, 0.8f, czs, 50f, 0, 0.05f, 80f);
        int[] isoA = shot(renderer, before, iso, cxs, czs, W, Hh, fbo, out.resolve("shapes_iso_before.png"));
        int[] isoB = shot(renderer, after, iso, cxs, czs, W, Hh, fbo, out.resolve("shapes_iso_after.png"));
        int[] backA = shot(renderer, before, back, cxs, czs, W, Hh, fbo, out.resolve("shapes_back_before.png"));
        int[] backB = shot(renderer, after, back, cxs, czs, W, Hh, fbo, out.resolve("shapes_back_after.png"));
        int[] empty = shot(renderer, scene(ti, new SpriteFit.Box[0], false), back, cxs, czs, W, Hh, fbo, out.resolve("shapes_empty.png"));
        double isoDiff = meanDiff(isoA, isoB);
        check(String.format("the iso view looks the same with the experiment (mean difference %.2f / 255)", isoDiff), isoDiff < 3.0);
        int artA = changed(backA, empty), artB = changed(backB, empty);
        check("seen from behind, the objects show their picture (" + artB + " art pixels, before " + artA + ")", artB >= artA * 0.9 && artB > 2000);

        // ---- wires between pole tops: two lines (north-south and east-west), poles 8 tiles apart
        List<BoundObject> bound = new ArrayList<>();
        int[][] ns = {{2, 2}, {2, 10}, {2, 18}};        // crossarm along x: line runs north-south
        int[][] ew = {{6, 6}, {14, 6}, {22, 6}};       // crossarm along z: line runs east-west
        for (int[] p : ns) { pole(assets, bound, "appliances_com_01_88", p, 0); pole(assets, bound, "appliances_com_01_93", p, 1); }
        for (int[] p : ew) { pole(assets, bound, "appliances_com_01_94", p, 0); pole(assets, bound, "appliances_com_01_92", p, 1); }
        check("the pole models bind (" + bound.size() + " of 12)", bound.size() == 12);
        GeometryBuilder g = ground(-4, -4, 28, 24);
        GeometryBuilder gw = ground(-4, -4, 28, 24);
        gw.layer(0).untextured().color(0.07f, 0.07f, 0.075f).light(1, 1, 1);
        int wiresHung = 0;
        for (int[][] line : new int[][][]{ns, ew}) {
            PoleWires.Kind k = PoleWires.of(line == ns ? "appliances_com_01_93" : "appliances_com_01_92");
            check(k.sprite() + ": its line runs across its crossarm", k.alongX() == (line == ew));
            for (int i = 0; i + 1 < line.length; i++) {
                float[] p = k.points();
                for (int j = 0; j + 2 < p.length; j += 3) {
                    Wires.hang(gw, line[i][0] + 0.5f + p[j], H + p[j + 1], line[i][1] + 0.5f + p[j + 2],
                            line[i + 1][0] + 0.5f + p[j], H + p[j + 1], line[i + 1][1] + 0.5f + p[j + 2], 0.011f);
                    wiresHung++;
                }
            }
        }
        check("three wires between each pair of poles (" + wiresHung + ")", wiresHung == 12);
        StaticBatch noWires = g.build(10, bound, 10f, 8f, 30), withWires = gw.build(11, bound, 10f, 8f, 30);
        CameraState isoP = rig.pose(ViewMode.ISO, 10f, 9f, 0, 0.6f, -0.8f, orthoHalf * 1.6f, 22, 0.016f);
        int[] pIso0 = shot(renderer, noWires, isoP, 10f, 9f, W, Hh, fbo, out.resolve("wires_iso_off.png"));
        int[] pIso1 = shot(renderer, withWires, isoP, 10f, 9f, W, Hh, fbo, out.resolve("wires_iso_on.png"));
        check("the wires show in the iso view (" + changed(pIso1, pIso0) + " pixels)", changed(pIso1, pIso0) > 1500);
        // close-ups: a crossarm with its wires leaving it, and a line seen along its length
        CameraState up = new CameraState(false, 5.2f, 4.6f, 13.5f, 2.5f, 3.6f, 10.5f, 55f, 0, 0.05f, 80f);
        shot(renderer, withWires, up, 3f, 10f, W, Hh, fbo, out.resolve("wires_close_ns.png"));
        CameraState along = new CameraState(false, 26f, 3.2f, 9.5f, 6.5f, 3.4f, 6.5f, 45f, 0, 0.05f, 80f);
        shot(renderer, withWires, along, 14f, 6f, W, Hh, fbo, out.resolve("wires_along_ew.png"));
        CameraState under = new CameraState(false, 9.5f, 1.6f, 8.8f, 7.0f, 3.6f, 6.5f, 60f, 0, 0.05f, 80f);
        shot(renderer, withWires, under, 7f, 6f, W, Hh, fbo, out.resolve("wires_close_ew.png"));

        System.out.println(passed + " passed, " + failed + " failed");
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static String desc(SpriteFit.Box b) {
        if (b == null) return "-";
        if (!b.twoPart()) return String.format("box %.2f..%.2f x %.2f..%.2f h %.2f", b.u0(), b.u1(), b.v0(), b.v1(), b.height());
        return String.format("two: low %.2f..%.2f x %.2f..%.2f to %.2f, top %.2f..%.2f x %.2f..%.2f to %.2f",
                b.u0(), b.u1(), b.v0(), b.v1(), b.split(), b.tu0(), b.tu1(), b.tv0(), b.tv1(), b.height());
    }

    static GeometryBuilder ground(int x0, int z0, int x1, int z1) {
        GeometryBuilder g = new GeometryBuilder(H);
        for (int y = z0; y <= z1; y++) for (int x = x0; x <= x1; x++) {
            g.color(((x + y) & 1) == 0 ? 0.36f : 0.33f, 0.45f, 0.24f).light(1f, 1f, 1f);
            g.horizontal(x, y, x + 1, y + 1, 0.002f, true);
        }
        return g;
    }

    static void pole(AssetRegistry assets, List<BoundObject> bound, String name, int[] p, int floor) {
        var sm = assets.spriteModel(name);
        if (sm == null) return;
        long id = ((long) p[0] << 40) | ((long) p[1] << 20) | (floor * 7919L + name.hashCode() & 0xFFFFF);
        bound.add(new BoundObject(id, name, sm.model(), sm.yaw(), p[0] + 0.5f, floor * H + sm.lift(), p[1] + 0.5f, 1f, 1f, 1f, sm.scale()));
    }

    /** Each scene a new batch version (the renderer uploads a batch when its version changes). */
    static long sceneVersion;

    /** The objects laid out as WorldScanner lays out objects with no model. */
    static StaticBatch scene(TexInfo[] ti, SpriteFit.Box[] fits, boolean experiment) {
        GeometryBuilder g = ground(-2, -2, 18, 10);
        for (int i = 0; i < fits.length; i++) {
            int x = (i % 8) * 2, y = (i / 8) * 3;
            SpriteFit.Box fit = fits[i];
            g.layer(0).color(1, 1, 1).light(1, 1, 1);
            g.project(ti[i], x, y, 0f);
            if (fit == null) {
                if (experiment) g.turnBacks(x + 0.5f, y + 0.5f);
                g.box(x + 0.5f, 0f, y + 0.5f, 0.5f, Math.max(0.05f, Math.min(ti[i].contentHeight(H), H * 2.5f)), 0.5f, 0, false);
                g.noTurn();
                continue;
            }
            float hx = Math.max(0.04f, (fit.u1() - fit.u0()) * 0.5f), hz = Math.max(0.04f, (fit.v1() - fit.v0()) * 0.5f);
            float cx = x + (fit.u0() + fit.u1()) * 0.5f, cz = y + (fit.v0() + fit.v1()) * 0.5f;
            if (experiment) {
                float u0 = Math.min(fit.u0(), fit.tu0()), u1 = Math.max(fit.u1(), fit.tu1());
                float v0 = Math.min(fit.v0(), fit.tv0()), v1 = Math.max(fit.v1(), fit.tv1());
                g.turnBacks(x + (u0 + u1) * 0.5f, y + (v0 + v1) * 0.5f);
            }
            if (fit.twoPart()) {
                g.box(cx, 0f, cz, hx, fit.split(), hz, 0, false);
                float tx = Math.max(0.03f, (fit.tu1() - fit.tu0()) * 0.5f), tz = Math.max(0.03f, (fit.tv1() - fit.tv0()) * 0.5f);
                g.box(x + (fit.tu0() + fit.tu1()) * 0.5f, fit.split(), y + (fit.tv0() + fit.tv1()) * 0.5f, tx, Math.max(0.03f, fit.height() - fit.split()), tz, 0, true);
            } else {
                g.box(cx, 0f, cz, hx, Math.max(0.05f, fit.height()), hz, 0, false);
            }
            g.noTurn();
        }
        return g.build(++sceneVersion, new ArrayList<>(), 7.5f, 4f, 22);
    }

    static int[] shot(CairnRenderer r, StaticBatch s, CameraState cam, float px, float pz, int W, int H, int fbo, Path file) throws Exception {
        for (int f = 0; f < 40; f++) {
            GlSmokeTest.renderFrame(r, s, cam, cam, 1f, px, pz, 0.6f, -0.8f, W, H, fbo, null);
            Thread.sleep(3);
        }
        GlSmokeTest.write(file, fbo, W, H);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        ByteBuffer b = ByteBuffer.allocateDirect(W * H * 4);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        int[] px2 = new int[W * H];
        for (int i = 0; i < W * H; i++) px2[i] = ((b.get(i * 4) & 0xFF) << 16) | ((b.get(i * 4 + 1) & 0xFF) << 8) | (b.get(i * 4 + 2) & 0xFF);
        return px2;
    }

    static double meanDiff(int[] a, int[] b) {
        long s = 0;
        for (int i = 0; i < a.length; i++)
            for (int k = 0; k < 24; k += 8) s += Math.abs(((a[i] >> k) & 0xFF) - ((b[i] >> k) & 0xFF));
        return s / (3.0 * a.length);
    }

    static int changed(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            int d = 0;
            for (int k = 0; k < 24; k += 8) d += Math.abs(((a[i] >> k) & 0xFF) - ((b[i] >> k) & 0xFF));
            if (d > 30) n++;
        }
        return n;
    }
}

/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package atomics.dh;

import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL20.GL_CURRENT_PROGRAM;
import static org.lwjgl.opengl.GL30.*;

/**
 * The distant LOD world on a made-up map (fields with real tile colours, paths, a river, woods, a
 * road with houses), drawn the way Cairn draws it (into the scene's colour, behind its depth):
 *  - the hole left for the real world sits where the real world is, not under the camera;
 *  - each experiment (detailed ground, windows, shiny water, every tree) changes the picture
 *    where it should and nowhere near as much elsewhere;
 *  - no GL errors, the GL state handed back.
 *
 * Usage: LodTest <outDir> [spriteArtDir]   (exported whole sprite frames, for the real-sprite checks)
 */
public final class LodTest {
    static int passed, failed;
    static final int W = 960, H = 540;
    static int fbo, color, depth;

    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[0]);
        Files.createDirectories(out);
        if (!GLFW.glfwInit()) throw new IllegalStateException("glfwInit failed");
        GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
        long win = GLFW.glfwCreateWindow(320, 200, "lod", 0, 0);
        GLFW.glfwMakeContextCurrent(win);
        GL.createCapabilities();
        // the scene: a colour texture and a depth texture (all sky: depth 1)
        fbo = glGenFramebuffers();
        color = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, color);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, W, H, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        depth = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, depth);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, W, H, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, color, 0);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depth, 0);

        Synth.colours();
        CellCache.testSource = Synth::cell;
        DHConfig.lodDistance = 700;
        DHConfig.quality = 1;
        DHRenderer.treeAtlasPath = null;

        // camera over the woods south of the road, looking steeply down: its look point is inside
        // a hole around the camera, far from a hole around a real world elsewhere
        float[] down = {0f, -0.35f, -0.94f};
        int[][] probe = {{W / 2 - 160, W / 2 + 160, H / 2 - 90, H / 2 + 90}};
        DHConfig.setMeshSettings(1, false, true);
        int[] bare = frame(1000, 1110, 40, down, 1000, 1400, 40, out, "lod_woods_no_trees");
        DHConfig.setMeshSettings(1, true, true);
        int[] cutCam = frame(1000, 1110, 40, down, Double.NaN, Double.NaN, 40, out, "lod_cut_camera");
        int[] cutReal = frame(1000, 1110, 40, down, 1000, 1400, 40, out, "lod_cut_real_world");
        int treesCam = diffIn(cutCam, bare, probe[0]), treesReal = diffIn(cutReal, bare, probe[0]);
        System.out.println("tree pixels at the look point: hole around the camera " + treesCam + ", hole around the real world " + treesReal);
        check("the hole is where the real world is, not under the camera", treesReal > treesCam * 3 + 2000, treesCam + " vs " + treesReal);

        // fields, the path and the houses, for the experiments
        float[] look = {0.15f, 0.75f, -0.64f};
        int[] base = frame(1010, 960, 26, look, 1010, 1400, 20, out, "lod_base");
        DHConfig.setExperiments(false, false, true, false);
        int[] ground = frame(1010, 960, 26, look, 1010, 1400, 20, out, "lod_ground");
        check("detailed ground changes the ground", diff(base, ground) > W * H / 20, diff(base, ground));
        check("detailed ground: no single-colour tiles (smooth)", blockiness(ground) < blockiness(base) / 2, blockiness(ground) + " vs " + blockiness(base));
        DHConfig.setExperiments(true, false, true, false);
        int[] windows = frame(1010, 960, 26, look, 1010, 1400, 20, out, "lod_windows");
        check("windows on the buildings", diff(ground, windows) > 300, diff(ground, windows));
        int[] night = frameNight(1010, 960, 26, look, out, "lod_windows_night");
        check("lit windows at night (bright warm dots)", count(night, new int[]{0, W, 0, H}, LodTest::warm) > 30, count(night, new int[]{0, W, 0, H}, LodTest::warm));

        // the river
        float[] river = {0f, -0.8f, -0.6f};
        DHConfig.setExperiments(false, false, false, false);
        int[] dull = frame(1000, 990, 18, river, 1000, 1400, 20, out, "lod_river");
        DHConfig.setExperiments(false, true, false, false);
        int[] shiny = frame(1000, 990, 18, river, 1000, 1400, 20, out, "lod_river_shiny");
        check("shiny water changes the river", diff(dull, shiny) > 1500, diff(dull, shiny));
        int[] shinyLater = frame(1000, 990, 18, river, 1000, 1400, 20, null, null);
        check("the water moves", diff(shiny, shinyLater) > 50, diff(shiny, shinyLater));

        // every tree
        DHConfig.setExperiments(false, false, false, true);
        int[] dense = frame(1000, 1110, 40, down, 1000, 1400, 40, out, "lod_dense_trees");
        CellData woods = Synth.cell(Math.floorDiv(7 * 128, 256), Math.floorDiv(8 * 128, 256));
        DHConfig.denseTrees = false;
        int few = treeVerts(new MeshBuilder().build(woods, 7, 8, 0, true, true));
        DHConfig.denseTrees = true;
        int many = treeVerts(new MeshBuilder().build(woods, 7, 8, 0, true, true));
        check("every tree: the nearest ring has every tree (about 4x as many)", many > few * 3, few / 12 + " -> " + many / 12 + " trees");
        DHConfig.setExperiments(false, false, false, false);
        int[] back = frame(1010, 960, 26, look, 1010, 1400, 20, null, null);
        check("all experiments off: the picture is the old one again", diff(back, base) < W * H / 500, diff(back, base));

        // ---- 1.12: textured buildings, real roof shapes, road lines
        boolean art = a.length > 1;
        if (art) SpriteArt.testDir = Path.of(a[1]);
        float[] houses = {0.1f, 0.8f, -0.55f};
        DHConfig.setExperiments(false, false, true, false, false, false, false);
        int[] plainHouses = frame(1008, 984, 16, houses, 1010, 1400, 10, out, "lod_houses_plain");
        DHConfig.setExperiments(false, false, true, false, false, true, false);
        int[] roofHouses = frame(1008, 984, 16, houses, 1010, 1400, 10, out, "lod_houses_roofs");
        check("real roofs change the houses", diff(plainHouses, roofHouses) > 2000, diff(plainHouses, roofHouses));
        if (art) {
            DHConfig.setExperiments(false, false, true, false, true, true, false);
            int[] texHouses = frame(1008, 984, 16, houses, 1010, 1400, 10, out, "lod_houses_textured");
            check("the real wall and roof sprites were read", Swatches.made >= 3, Swatches.status());
            check("textured buildings change the houses", diff(roofHouses, texHouses) > 2000, diff(roofHouses, texHouses));
            DHConfig.setExperiments(true, false, true, false, true, true, false);
            frameNight(1008, 984, 16, houses, out, "lod_houses_textured_night");
            float[] wh = {0.45f, 0.65f, -0.6f};
            frame(1040, 930, 26, wh, 1010, 1400, 10, out, "lod_warehouse");
        }
        // the roof shapes themselves (mesh): ridges on the houses, flat on the warehouse
        DHConfig.setExperiments(false, false, false, false, false, true, false);
        CellData c = Synth.cell(3, 3);
        MeshBuilder.Mesh hm = new MeshBuilder().build(c, 7, 7, 0, false, true);
        float top = 0;
        int ridgeVerts = 0;
        for (int i = 0; i < hm.vertexCount; i++) {
            float z = hm.vertices.getFloat(i * 16 + 8);
            int k = hm.vertices.get(i * 16 + 15) & 255;
            if (k == MeshBuilder.K_BUILDING || k == MeshBuilder.K_ROOF_TEX) { top = Math.max(top, z); if (z > 2 * MeshBuilder.FLOOR + 1f) ridgeVerts++; }
        }
        check("houses: pitched roofs rise above the walls (ridge " + String.format("%.2f", top - 2 * MeshBuilder.FLOOR) + " up)", ridgeVerts > 20 && top > 2 * MeshBuilder.FLOOR + 1.5f, top);
        CellData c2 = Synth.cell(4, 3);
        MeshBuilder.Mesh wm = new MeshBuilder().build(c2, 8, 7, 0, false, true);
        float whTop = 0;
        for (int i = 0; i < wm.vertexCount; i++) {
            float x = wm.vertices.getFloat(i * 16) + 8 * 128, y = wm.vertices.getFloat(i * 16 + 4) + 7 * 128, z = wm.vertices.getFloat(i * 16 + 8);
            if (Synth.warehouse((int) Math.floor(x - 0.01f), (int) Math.floor(y - 0.01f)) && x > 1057 && x < 1085 && y > 959 && y < 981) whTop = Math.max(whTop, z);
        }
        check("the big warehouse has a flat roof", Math.abs(whTop - MeshBuilder.FLOOR) < 0.01f, whTop);
        // road lines
        float[] along = {0f, -0.85f, -0.5f};
        DHConfig.setExperiments(false, false, true, false, false, false, false);
        int[] noLines = frame(1043, 1075, 9, along, 1010, 1400, 10, out, "lod_road_plain");
        if (art) {
            DHConfig.setExperiments(false, false, true, false, false, false, true);
            int[] lines = frame(1043, 1075, 9, along, 1010, 1400, 10, out, "lod_road_lines");
            int yellow = count(lines, new int[]{0, W, 0, H}, LodTest::yellow) - count(noLines, new int[]{0, W, 0, H}, LodTest::yellow);
            check("the map's painted lines: a yellow centre line", yellow > 300, yellow);
            check("and white lane lines", count(lines, new int[]{0, W, 0, H}, LodTest::whiteish) > count(noLines, new int[]{0, W, 0, H}, LodTest::whiteish) + 100, null);
        }
        float[] west = {-0.85f, 0f, -0.5f};
        DHConfig.setExperiments(false, false, true, false, false, false, false);
        int[] ewPlain = frame(1010, 1021, 9, west, 1010, 1400, 10, out, "lod_road2_plain");
        DHConfig.setExperiments(false, false, true, false, false, false, true);
        int[] ewLines = frame(1010, 1021, 9, west, 1010, 1400, 10, out, "lod_road2_lines");
        check("no paint on the map: a dashed centre line worked out", count(ewLines, new int[]{0, W, 0, H}, LodTest::whiteish) > count(ewPlain, new int[]{0, W, 0, H}, LodTest::whiteish) + 200, null);
        DHConfig.setExperiments(false, false, false, false, false, false, false);

        // unlimited view distance: past 4096 tiles the far ring of merged 512-tile blocks
        float[] level = {0f, -1f, -0.035f};          // towards the horizon (z is up)
        DHConfig.lodDistance = 4096;
        int[] near = frame(1000, 1110, 160, level, 1000, 1110, 20, out, "lod_view_4096");
        check("a 4096-tile view has no far blocks", DHRenderer.farDrawn() == 0, DHRenderer.farDrawn());
        DHConfig.lodDistance = 9000;
        int[] farView = frame(1000, 1110, 160, level, 1000, 1110, 20, out, "lod_view_9000");
        check("a longer view builds the far ring (" + DHRenderer.farDrawn() + " blocks of 512 x 512 tiles)", DHRenderer.farDrawn() > 50, DHRenderer.farDrawn());
        check("and the far ring shows towards the horizon", diff(near, farView) > 400, diff(near, farView));
        DHConfig.lodDistance = 700;

        check("no GL errors", glGetError() == GL_NO_ERROR, null);
        check("GL state handed back", glGetInteger(GL_CURRENT_PROGRAM) == 0 && glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING) == fbo, null);
        System.out.println(DHRenderer.status());
        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed");
        GLFW.glfwTerminate();
        System.exit(failed > 0 ? 1 : 0);
    }

    static float day = 1f;

    static int[] frameNight(double x, double y, double z, float[] d, Path out, String name) throws Exception {
        day = 0f;
        try { return frame(x, y, z, d, 1010, 1400, 20, out, name); } finally { day = 1f; }
    }

    /** Renders until the meshes stop changing (they are built on worker threads). */
    static int[] frame(double x, double y, double z, float[] d, double cutX, double cutY, int inner, Path out, String name) throws Exception {
        int[] px = null;
        for (int i = 0; i < 400; i++) {
            px = once(x, y, z, d, cutX, cutY, inner);
            if (i > 20 && DHRenderer_queued() == 0) { px = once(x, y, z, d, cutX, cutY, inner); break; }
            Thread.sleep(10);
        }
        if (out != null && name != null) {
            java.awt.image.BufferedImage im = new java.awt.image.BufferedImage(W, H, java.awt.image.BufferedImage.TYPE_INT_RGB);
            for (int yy = 0; yy < H; yy++) for (int xx = 0; xx < W; xx++) im.setRGB(xx, H - 1 - yy, px[yy * W + xx]);
            javax.imageio.ImageIO.write(im, "png", out.resolve(name + ".png").toFile());
        }
        return px;
    }

    static int DHRenderer_queued() {
        String s = DHRenderer.status();
        int i = s.indexOf(" queued");
        int j = s.lastIndexOf(", ", i);
        try { return Integer.parseInt(s.substring(j + 2, i).trim()); } catch (Exception e) { return 0; }
    }

    static int[] once(double x, double y, double z, float[] d, double cutX, double cutY, int inner) {
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, W, H);
        float k = 0.08f + 0.92f * day;
        glClearColor(0.62f * k, 0.72f * k, 0.86f * k, 1);
        glClearDepth(1.0);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        DHRenderer.cutX = cutX;
        DHRenderer.cutY = cutY;
        float[] sky = {0.62f * k, 0.72f * k, 0.86f * k};
        float[] sun = {0.4f, 0.3f, 0.86f};
        float[] direct = {0.65f * day, 0.62f * day, 0.58f * day};
        float[] ambient = {0.25f + 0.2f * day, 0.27f + 0.2f * day, 0.32f + 0.2f * day};
        float l = (float) Math.sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]);
        DHRenderer.render(x, y, z, d[0] / l, d[1] / l, d[2] / l, (float) Math.toRadians(60), sky, sun, direct, ambient, inner);
        int[] px = new int[W * H];
        ByteBuffer b = org.lwjgl.BufferUtils.createByteBuffer(W * H * 4);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
        glReadPixels(0, 0, W, H, GL_RGBA, GL_UNSIGNED_BYTE, b);
        for (int i = 0; i < W * H; i++) px[i] = (b.get(i * 4) & 255) << 16 | (b.get(i * 4 + 1) & 255) << 8 | (b.get(i * 4 + 2) & 255);
        return px;
    }

    interface Pix { boolean is(int c); }

    static boolean treeish(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return g > r + 12 && g > b + 12 && g < 150 && r < 110;
    }

    static boolean yellow(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r > 110 && g > 95 && b < r - 40;
    }

    static boolean whiteish(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r > 150 && g > 150 && b > 140 && Math.abs(r - b) < 40;
    }

    static boolean warm(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r > 120 && r > b + 50 && g > b + 20;
    }

    static int treeVerts(MeshBuilder.Mesh m) {
        int n = 0;
        for (int i = 0; i < m.vertexCount; i++) if ((m.vertices.get(i * 16 + 15) & 255) == MeshBuilder.K_TREE) n++;
        return n;
    }

    static int diffIn(int[] a, int[] b, int[] r) {
        int n = 0;
        for (int y = r[2]; y < r[3]; y++) for (int x = r[0]; x < r[1]; x++) {
            int i = y * W + x, p = a[i], q = b[i];
            if (Math.abs(((p >> 16) & 255) - ((q >> 16) & 255)) + Math.abs(((p >> 8) & 255) - ((q >> 8) & 255)) + Math.abs((p & 255) - (q & 255)) > 12) n++;
        }
        return n;
    }

    static int count(int[] px, int[] r, Pix p) {
        int n = 0;
        for (int y = r[2]; y < r[3]; y++) for (int x = r[0]; x < r[1]; x++) if (p.is(px[y * W + x])) n++;
        return n;
    }

    static int diff(int[] a, int[] b) {
        int n = 0;
        for (int i = 0; i < a.length; i++) {
            int x = a[i], y = b[i];
            if (Math.abs(((x >> 16) & 255) - ((y >> 16) & 255)) + Math.abs(((x >> 8) & 255) - ((y >> 8) & 255)) + Math.abs((x & 255) - (y & 255)) > 12) n++;
        }
        return n;
    }

    /** Hard steps between neighbouring pixels in the lower (ground) half: the blocky look. */
    static int blockiness(int[] px) {
        int n = 0;
        for (int y = 2; y < H / 2; y++) for (int x = 1; x < W; x++) {
            int c = px[y * W + x], l = px[y * W + x - 1];
            int d = Math.abs(((c >> 8) & 255) - ((l >> 8) & 255));
            if (d >= 6 && d < 40) n++;
        }
        return n;
    }

    static void check(String name, boolean ok, Object detail) {
        if (ok) passed++; else failed++;
        System.out.println((ok ? "PASS " : "FAIL ") + name + (ok || detail == null ? "" : " (" + detail + ")"));
    }

    /** The made-up map: the game's real wall, roof and road-line sprite names (their art is read in the test). */
    static final class Synth {
        static int grassA, grassB, grassC, dirt, road, wall, wall2, roof, roofFlat, lineWhite, lineYellowW, lineYellowE;

        static void colours() {
            TileColors.putForTest("test_grass_a", rgb(0.36f, 0.47f, 0.20f));
            TileColors.putForTest("test_grass_b", rgb(0.42f, 0.50f, 0.24f));
            TileColors.putForTest("test_grass_c", rgb(0.30f, 0.40f, 0.17f));
            TileColors.putForTest("test_dirt", rgb(0.47f, 0.38f, 0.26f));
            TileColors.putForTest("test_road", rgb(0.24f, 0.24f, 0.25f));
            TileColors.putForTest("walls_exterior_house_01_16", rgb(0.56f, 0.36f, 0.22f));
            TileColors.putForTest("walls_exterior_wooden_01_24", rgb(0.40f, 0.30f, 0.18f));
            TileColors.putForTest("roofs_01_38", rgb(0.36f, 0.22f, 0.18f));
            TileColors.putForTest("roofs_05_0", rgb(0.30f, 0.30f, 0.31f));
            TileColors.putForTest("street_trafficlines_01_0", rgb(0.8f, 0.8f, 0.8f));
            TileColors.putForTest("street_trafficlines_01_16", rgb(0.6f, 0.55f, 0.2f));
            TileColors.putForTest("street_trafficlines_01_20", rgb(0.6f, 0.55f, 0.2f));
            grassA = TileColors.id("test_grass_a"); grassB = TileColors.id("test_grass_b"); grassC = TileColors.id("test_grass_c");
            dirt = TileColors.id("test_dirt"); road = TileColors.id("test_road");
            wall = TileColors.id("walls_exterior_house_01_16"); wall2 = TileColors.id("walls_exterior_wooden_01_24");
            roof = TileColors.id("roofs_01_38"); roofFlat = TileColors.id("roofs_05_0");
            lineWhite = TileColors.id("street_trafficlines_01_0");
            lineYellowW = TileColors.id("street_trafficlines_01_20"); lineYellowE = TileColors.id("street_trafficlines_01_16");
        }

        static int rgb(float r, float g, float b) { return Math.round(r * 255) << 16 | Math.round(g * 255) << 8 | Math.round(b * 255); }

        static float noise(float x, float y, float f) {
            return (float) (0.5 + 0.25 * Math.sin(x * f + Math.sin(y * f * 0.7) * 2.1) + 0.25 * Math.sin(y * f * 1.3 + Math.cos(x * f * 0.6) * 1.7));
        }

        /** Houses along the east-west road: 8 x 9 with a 4 x 4 wing (an L), two floors, every 14 tiles. */
        static boolean house(int wx, int wy) {
            if (wx <= 960 || wx >= 1036) return false;
            int m = ((wx - 990) % 14 + 14) % 14;
            boolean main = wy >= 1005 && wy < 1014 && m < 8;
            boolean wing = wy >= 1001 && wy < 1005 && m < 4;
            return main || wing;
        }

        static boolean warehouse(int wx, int wy) { return wx >= 1056 && wx < 1086 && wy >= 958 && wy < 982; }

        static CellData cell(int cx, int cy) {
            CellData d = new CellData(cx, cy);
            byte lGa = d.localTile(grassA), lGb = d.localTile(grassB), lGc = d.localTile(grassC), lDirt = d.localTile(dirt),
                    lRoad = d.localTile(road), lWall = d.localTile(wall), lWall2 = d.localTile(wall2), lRoof = d.localTile(roof),
                    lRoofFlat = d.localTile(roofFlat), lWhite = d.localTile(lineWhite), lYw = d.localTile(lineYellowW), lYe = d.localTile(lineYellowE);
            for (int y = 0; y < 256; y++) {
                for (int x = 0; x < 256; x++) {
                    int wx = cx * 256 + x, wy = cy * 256 + y, i = y * 256 + x;
                    float n = noise(wx, wy, 0.045f);
                    float riverY = 935 + (float) Math.sin(wx * 0.03) * 14;
                    boolean river = Math.abs(wy - riverY) < 4.5f;
                    boolean roadEW = wy >= 1018 && wy < 1024;
                    boolean roadNS = wx >= 1040 && wx < 1046 && wy >= 990;
                    boolean path = Math.abs(wx - 1004 - Math.sin(wy * 0.08) * 3) < 1.0f && wy < 1018 && wy > 940;
                    if (river && !roadNS) { d.ground[i] = (byte) TileClass.G_WATER; continue; }
                    if (roadEW || roadNS) {
                        d.ground[i] = (byte) TileClass.G_ASPHALT; d.gTile[i] = lRoad;
                        // painted lines on the north-south road: a double yellow centre line (two sprites on
                        // neighbouring tiles), white dashes on the lane edges
                        if (roadNS && !roadEW) {
                            if (wx == 1042) d.mTile[i] = lYw;
                            if (wx == 1043) d.mTile[i] = lYe;
                            if ((wx == 1040 || wx == 1045) && Math.floorMod(wy, 4) < 2) d.mTile[i] = lWhite;
                        }
                        continue;
                    }
                    if (path) { d.ground[i] = (byte) TileClass.G_DIRT; d.gTile[i] = lDirt; continue; }
                    d.ground[i] = (byte) TileClass.G_GRASS;
                    d.gTile[i] = n > 0.62f ? lGb : n < 0.38f ? lGc : lGa;
                    if (house(wx, wy)) {
                        d.flags[i] |= CellData.F_WALL | CellData.F_ROOM | CellData.F_ROOF;
                        d.top[i] = 2;
                        d.wTile[i] = ((wx / 14) & 1) == 0 ? lWall : lWall2;
                        d.rTile[i] = lRoof;
                        continue;
                    }
                    if (warehouse(wx, wy)) {
                        d.flags[i] |= CellData.F_WALL | CellData.F_ROOM | CellData.F_ROOF;
                        d.top[i] = 1;
                        d.wTile[i] = lWall2;
                        d.rTile[i] = lRoofFlat;
                        continue;
                    }
                    boolean wood = noise(wx + 300, wy - 200, 0.02f) > 0.52f || (wy > 1040);
                    if (wood && (MeshHash.h(wx, wy) & 3) != 0) {
                        d.flags[i] |= CellData.F_TREE;
                        if ((MeshHash.h(wy, wx) & 7) == 0) d.flags[i] |= CellData.F_CONIFER;
                    }
                }
            }
            d.source = "test";
            return d;
        }
    }

    static final class MeshHash { static int h(int a, int b) { return MeshBuilder.hash(a, b); } }
}

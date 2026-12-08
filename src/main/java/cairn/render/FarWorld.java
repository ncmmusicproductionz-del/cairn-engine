package cairn.render;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

import cairn.frame.FrameSnapshot;

import static org.lwjgl.opengl.GL33.*;

/**
 * The world beyond full detail, out to the horizon: unlimited draw distance. The game's own world map files hold every
 * building, road, river and forest on the map, so the whole map can stand as a light model: painted ground, plain
 * buildings and groups of trees, fading into the real sky. It is drawn to its own picture and laid into the scene
 * only where nothing nearer was drawn, so the full-detail world always wins.
 */
final class FarWorld {
    private static final int MAP_W = 66 * 300, MAP_H = 53 * 300, TILES_PER_PX = 4;
    private static final float FLOOR = 2.44949f;
    private static final int STRIDE = 9;
    // what a ground pixel is, for planting trees
    private static final int GRASS = rgb(0x5C, 0x72, 0x3B), FOREST = rgb(0x3D, 0x57, 0x2C), WATER = rgb(0x3A, 0x5E, 0x70),
            ROAD = rgb(0x4B, 0x4B, 0x4C), TRAIL = rgb(0x8A, 0x7A, 0x5C), RAIL = rgb(0x3F, 0x3A, 0x35), BASE = rgb(0x55, 0x55, 0x52);
    private static int rgb(int r, int g, int b) { return (r << 16) | (g << 8) | b; }

    private record Feature(float[] xy, String key, String value) {}

    private volatile int[] ground;           // the painted map, RGB
    private volatile float[] houses;         // ready to upload
    private volatile float[] trees;
    private volatile boolean planting;
    private volatile String problem;
    private float treesX = Float.NaN, treesZ, treesScale;
    private final int gw = MAP_W / TILES_PER_PX, gh = MAP_H / TILES_PER_PX;

    // GL, render thread only
    private int program, blitProgram, vao, housesVbo, treesVbo, groundTex, fbo, colorTex, depthRb, fboW, fboH, blitVao;
    private int houseVerts, treeVerts;
    private int uVp, uEye, uSun, uDay, uHaze, uCut, uCutR, uGround, uScale, uBlit;
    private boolean groundReady;
    private final float[] m16 = new float[16];

    /** Reads the map in the background: it never holds up the game. */
    void start(Path media) {
        Path dir = media.resolve("maps/Muldraugh, KY");
        Thread t = new Thread(() -> {
            try {
                long t0 = System.currentTimeMillis();
                List<Feature> f = new ArrayList<>();
                read(dir.resolve("worldmap.xml"), f, false);
                ground = paint(dir, f);
                houses = buildHouses(f);
                System.out.printf("far world: %d features, %d house vertices, ready in %d ms%n", f.size(), houses.length / STRIDE, System.currentTimeMillis() - t0);
            } catch (Throwable e) { problem = String.valueOf(e); System.out.println("far world not built: " + e); }
        }, "cairn far world");
        t.setDaemon(true);
        t.start();
    }

    boolean ready() { return groundReady && houseVerts > 0; }

    // ---------------------------------------------------------------- reading the map
    private static final Pattern CELL = Pattern.compile("<cell x=\"(\\d+)\" y=\"(\\d+)\""), PT = Pattern.compile("<point x=\"(-?[\\d.]+)\" y=\"(-?[\\d.]+)\""), PROP = Pattern.compile("<property name=\"(\\w+)\" value=\"([^\"]*)\"");

    private interface Sink { void shape(float[] xy, String key, String value); }

    private void scan(Path f, Sink out) throws Exception {
        if (!Files.isRegularFile(f)) return;
        int ox = 0, oy = 0, rings = 0, n = 0;
        float[] pts = new float[4096];
        String key = "", value = "";
        List<float[]> shapes = new ArrayList<>();
        try (var lines = Files.lines(f, StandardCharsets.ISO_8859_1)) {
            for (String s : (Iterable<String>) lines::iterator) {
                if (s.contains("<point ")) {
                    Matcher m = PT.matcher(s);
                    if (m.find()) {
                        if (n + 2 > pts.length) pts = java.util.Arrays.copyOf(pts, pts.length * 2);
                        pts[n++] = ox + Float.parseFloat(m.group(1));
                        pts[n++] = oy + Float.parseFloat(m.group(2));
                    }
                } else if (s.contains("</coordinates")) {
                    if (n >= 4) shapes.add(java.util.Arrays.copyOf(pts, n));
                    n = 0;
                } else if (s.contains("<cell ")) {
                    Matcher m = CELL.matcher(s);
                    if (m.find()) { ox = Integer.parseInt(m.group(1)) * 300; oy = Integer.parseInt(m.group(2)) * 300; }
                } else if (s.contains("<property ")) {
                    Matcher m = PROP.matcher(s);
                    if (m.find() && !m.group(1).equals("RoomTone")) { key = m.group(1); value = m.group(2); }
                } else if (s.contains("</feature")) {
                    if (!shapes.isEmpty()) out.shape(shapes.get(0), key, value);
                    shapes.clear(); key = ""; value = ""; n = 0;
                }
            }
        }
    }

    private void read(Path f, List<Feature> into, boolean ignored) throws Exception {
        scan(f, (xy, k, v) -> into.add(new Feature(xy, k, v)));
    }

    private Path2D.Float path(float[] xy, boolean close) {
        Path2D.Float p = new Path2D.Float(Path2D.WIND_EVEN_ODD);
        p.moveTo(xy[0] / TILES_PER_PX, xy[1] / TILES_PER_PX);
        for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i] / TILES_PER_PX, xy[i + 1] / TILES_PER_PX);
        if (close) p.closePath();
        return p;
    }

    private int[] paint(Path dir, List<Feature> features) throws Exception {
        BufferedImage im = new BufferedImage(gw, gh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setColor(new Color(GRASS));
        g.fillRect(0, 0, gw, gh);
        g.setColor(new Color(FOREST));
        scan(dir.resolve("worldmap-forest.xml"), (xy, k, v) -> g.fill(path(xy, true)));
        for (int pass = 0; pass < 3; pass++) for (Feature f : features) {
            String k = f.key(), v = f.value();
            if (pass == 0 && k.equals("water")) { g.setColor(new Color(WATER)); g.fill(path(f.xy(), true)); }
            if (pass == 1 && k.equals("building")) { g.setColor(new Color(BASE)); g.fill(path(f.xy(), true)); }
            if (pass == 2 && k.equals("highway")) { g.setColor(new Color(v.equals("trail") ? TRAIL : ROAD)); g.fill(path(f.xy(), true)); }
            if (pass == 2 && k.equals("railway")) { g.setColor(new Color(RAIL)); g.setStroke(new BasicStroke(1.2f)); g.draw(path(f.xy(), false)); }
        }
        g.dispose();
        return im.getRGB(0, 0, gw, gh, null, 0, gw);
    }

    // ---------------------------------------------------------------- the model
    private static final class Buf {
        float[] a = new float[1 << 16];
        int n;
        void v(float x, float y, float z, float[] c, float s, float t, float m) {
            if (n + STRIDE > a.length) a = java.util.Arrays.copyOf(a, a.length * 2);
            a[n++] = x; a[n++] = y; a[n++] = z; a[n++] = c[0]; a[n++] = c[1]; a[n++] = c[2]; a[n++] = s; a[n++] = t; a[n++] = m;
        }
        float[] done() { return java.util.Arrays.copyOf(a, n); }
    }

    private static final float[][] SIDING = {{0.82f, 0.80f, 0.74f}, {0.74f, 0.70f, 0.60f}, {0.58f, 0.34f, 0.28f}, {0.60f, 0.64f, 0.56f}, {0.62f, 0.66f, 0.70f}, {0.70f, 0.62f, 0.46f}, {0.86f, 0.84f, 0.80f}},
            SHOPS = {{0.60f, 0.42f, 0.33f}, {0.68f, 0.65f, 0.58f}, {0.52f, 0.34f, 0.28f}, {0.74f, 0.72f, 0.66f}},
            WORKS = {{0.50f, 0.50f, 0.48f}, {0.44f, 0.42f, 0.38f}, {0.56f, 0.40f, 0.32f}},
            ROOF = {{0.28f, 0.24f, 0.22f}, {0.33f, 0.33f, 0.34f}, {0.42f, 0.26f, 0.20f}, {0.26f, 0.28f, 0.30f}, {0.46f, 0.40f, 0.34f}};
    private static final float[] FLAT = {0.34f, 0.34f, 0.33f};

    private float[] buildHouses(List<Feature> features) {
        Buf b = new Buf();
        // the ground: the whole map and well past its edges, far enough to reach any horizon
        float e = 300000f, y = -0.06f;
        float[] none = {1, 1, 1};
        b.v(-e, y, -e, none, 0, 0, 0); b.v(-e, y, e, none, 0, 0, 0); b.v(e, y, e, none, 0, 0, 0);
        b.v(-e, y, -e, none, 0, 0, 0); b.v(e, y, e, none, 0, 0, 0); b.v(e, y, -e, none, 0, 0, 0);
        for (Feature f : features) if (f.key().equals("building")) house(b, f);
        return b.done();
    }

    private static int hash(float a, float b) {
        int h = Float.floatToIntBits(a) * 31 + Float.floatToIntBits(b);
        h ^= h >>> 13; h *= 0x5bd1e995; h ^= h >>> 15;
        return h & 0x7fffffff;
    }

    private void house(Buf b, Feature f) {
        float[] xy = f.xy();
        int n = xy.length / 2;
        if (n >= 2 && xy[0] == xy[2 * n - 2] && xy[1] == xy[2 * n - 1]) n--;
        if (n < 3) return;
        float area = 0, x0 = 1e9f, x1 = -1e9f, z0 = 1e9f, z1 = -1e9f;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += xy[2 * i] * xy[2 * j + 1] - xy[2 * j] * xy[2 * i + 1];
            x0 = Math.min(x0, xy[2 * i]); x1 = Math.max(x1, xy[2 * i]);
            z0 = Math.min(z0, xy[2 * i + 1]); z1 = Math.max(z1, xy[2 * i + 1]);
        }
        boolean ccw = area > 0;
        area = Math.abs(area) / 2f;
        if (area < 4f) return;
        int h = hash(x0, z0);
        String v = f.value();
        boolean homes = v.isEmpty() || v.equals("Residential") || v.startsWith("Res");
        boolean works = v.equals("Industrial");
        float[][] palette = works ? WORKS : homes ? SIDING : SHOPS;
        float[] wall = palette[h % palette.length], roof = ROOF[(h >> 5) % ROOF.length];
        int floors = area > 1600f ? 2 + (h >> 9) % 2 : area > 160f && (h >> 9) % 3 == 0 ? 2 : 1;
        float top = floors * FLOOR;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = xy[2 * i], az = xy[2 * i + 1], bx = xy[2 * j], bz = xy[2 * j + 1];
            b.v(ax, 0, az, wall, 0, 0, 1); b.v(bx, 0, bz, wall, 0, 0, 1); b.v(bx, top, bz, wall, 0, 0, 1);
            b.v(ax, 0, az, wall, 0, 0, 1); b.v(bx, top, bz, wall, 0, 0, 1); b.v(ax, top, az, wall, 0, 0, 1);
        }
        boolean box = area > (x1 - x0) * (z1 - z0) * 0.88f;
        if (box && homes && area < 500f) {
            // a plain pitched roof along the long side
            boolean alongX = x1 - x0 >= z1 - z0;
            float rise = Math.min(x1 - x0, z1 - z0) * 0.34f;
            float r0x = alongX ? x0 : (x0 + x1) / 2f, r0z = alongX ? (z0 + z1) / 2f : z0, r1x = alongX ? x1 : r0x, r1z = alongX ? r0z : z1;
            float t2 = top + rise;
            if (alongX) {
                quad(b, x0, top, z0, x1, top, z0, r1x, t2, r1z, r0x, t2, r0z, roof);
                quad(b, x0, top, z1, x1, top, z1, r1x, t2, r1z, r0x, t2, r0z, roof);
                tri(b, x0, top, z0, x0, top, z1, r0x, t2, r0z, wall);
                tri(b, x1, top, z0, x1, top, z1, r1x, t2, r1z, wall);
            } else {
                quad(b, x0, top, z0, x0, top, z1, r1x, t2, r1z, r0x, t2, r0z, roof);
                quad(b, x1, top, z0, x1, top, z1, r1x, t2, r1z, r0x, t2, r0z, roof);
                tri(b, x0, top, z0, x1, top, z0, r0x, t2, r0z, wall);
                tri(b, x0, top, z1, x1, top, z1, r1x, t2, r1z, wall);
            }
        } else {
            lid(b, xy, n, ccw, top, homes ? roof : FLAT);
        }
    }

    private static void quad(Buf b, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float dx, float dy, float dz, float[] c) {
        b.v(ax, ay, az, c, 0, 0, 2); b.v(bx, by, bz, c, 0, 0, 2); b.v(cx, cy, cz, c, 0, 0, 2);
        b.v(ax, ay, az, c, 0, 0, 2); b.v(cx, cy, cz, c, 0, 0, 2); b.v(dx, dy, dz, c, 0, 0, 2);
    }
    private static void tri(Buf b, float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz, float[] c) {
        b.v(ax, ay, az, c, 0, 0, 2); b.v(bx, by, bz, c, 0, 0, 2); b.v(cx, cy, cz, c, 0, 0, 2);
    }

    /** A flat top over any outline, cut into triangles by clipping off its ears. */
    private static void lid(Buf b, float[] xy, int n, boolean ccw, float y, float[] c) {
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        int left = n, guard = n * n + 8, i = 0;
        while (left > 3 && guard-- > 0) {
            int p = idx[(i + left - 1) % left], q = idx[i % left], r = idx[(i + 1) % left];
            float ax = xy[2 * p], az = xy[2 * p + 1], bx = xy[2 * q], bz = xy[2 * q + 1], cx = xy[2 * r], cz = xy[2 * r + 1];
            float turn = (bx - ax) * (cz - az) - (bz - az) * (cx - ax);
            boolean ear = ccw ? turn > 0 : turn < 0;
            if (ear) for (int k = 0; k < left && ear; k++) {
                int o = idx[k];
                if (o == p || o == q || o == r) continue;
                float ox = xy[2 * o], oz = xy[2 * o + 1];
                float d1 = (bx - ax) * (oz - az) - (bz - az) * (ox - ax), d2 = (cx - bx) * (oz - bz) - (cz - bz) * (ox - bx), d3 = (ax - cx) * (oz - cz) - (az - cz) * (ox - cx);
                if (ccw ? d1 >= 0 && d2 >= 0 && d3 >= 0 : d1 <= 0 && d2 <= 0 && d3 <= 0) ear = false;
            }
            if (ear) {
                b.v(ax, y, az, c, 0, 0, 2); b.v(bx, y, bz, c, 0, 0, 2); b.v(cx, y, cz, c, 0, 0, 2);
                int at = i % left;
                System.arraycopy(idx, at + 1, idx, at, left - at - 1);
                left--;
            } else i++;
        }
        if (left == 3) {
            int p = idx[0], q = idx[1], r = idx[2];
            b.v(xy[2 * p], y, xy[2 * p + 1], c, 0, 0, 2); b.v(xy[2 * q], y, xy[2 * q + 1], c, 0, 0, 2); b.v(xy[2 * r], y, xy[2 * r + 1], c, 0, 0, 2);
        }
    }

    private static final float[][] LEAVES = {{0.20f, 0.33f, 0.14f}, {0.25f, 0.38f, 0.16f}, {0.17f, 0.29f, 0.15f}, {0.30f, 0.40f, 0.18f}, {0.22f, 0.36f, 0.20f}};

    /** Trees around you, thinner with distance. More detail means they carry on further. */
    private void plant(float cx, float cz, float scale) {
        int[] g = ground;
        if (g == null) return;
        boolean hills = Ground.on();
        Buf b = new Buf();
        float[][] rings = {{0f, 700f * scale, 9f, 1f, 0.05f}, {700f * scale, 2200f * scale, 18f, 1.4f, 0.03f}, {2200f * scale, 7000f * scale, 44f, 2.4f, 0f}};
        for (float[] ring : rings) {
            float inner = ring[0], outer = ring[1], gap = ring[2], size = ring[3], stray = ring[4];
            int ix0 = (int) Math.floor((cx - outer) / gap), ix1 = (int) Math.floor((cx + outer) / gap), iz0 = (int) Math.floor((cz - outer) / gap), iz1 = (int) Math.floor((cz + outer) / gap);
            for (int iz = iz0; iz <= iz1; iz++) for (int ix = ix0; ix <= ix1; ix++) {
                int h = hash(ix * 1.37f + gap, iz * 2.11f);
                float x = (ix + (h & 255) / 255f) * gap, z = (iz + ((h >> 8) & 255) / 255f) * gap;
                float dx = x - cx, dz = z - cz, d2 = dx * dx + dz * dz;
                if (d2 < inner * inner || d2 >= outer * outer) continue;
                int px = (int) (x / TILES_PER_PX), py = (int) (z / TILES_PER_PX);
                if (px < 0 || py < 0 || px >= gw || py >= gh) continue;
                int here = g[py * gw + px] & 0xffffff;
                if (here != FOREST && !(here == GRASS && ((h >> 16) & 255) < stray * 255f)) continue;
                float tall = (8f + ((h >> 4) & 7)) * size, wide = tall * 0.36f;
                float[] c = LEAVES[(h >> 12) % LEAVES.length];
                float gy = hills ? Ground.at(x, z) : 0f;
                card(b, x - wide, z, x + wide, z, gy, tall, c, h);
                card(b, x, z - wide, x, z + wide, gy, tall, c, h);
            }
        }
        trees = b.done();
        planting = false;
    }

    private static void card(Buf b, float ax, float az, float bx, float bz, float y0, float tall, float[] c, int h) {
        float seed = (h & 1023) / 64f, y1 = y0 + tall;
        b.v(ax, y0, az, c, -1, 0, 3 + seed); b.v(bx, y0, bz, c, 1, 0, 3 + seed); b.v(bx, y1, bz, c, 1, 1, 3 + seed);
        b.v(ax, y0, az, c, -1, 0, 3 + seed); b.v(bx, y1, bz, c, 1, 1, 3 + seed); b.v(ax, y1, az, c, -1, 1, 3 + seed);
    }

    // ---------------------------------------------------------------- drawing
    private static final String VS = """
            #version 330 core
            layout(location=0) in vec3 p; layout(location=1) in vec3 c; layout(location=2) in vec3 u;
            uniform mat4 vp; out vec3 w; out vec3 col; out vec2 uv; flat out float m;
            void main(){ w=p; col=c; uv=u.xy; m=u.z; gl_Position=vp*vec4(p,1.0); }
            """;
    private static final String FS = """
            #version 330 core
            in vec3 w; in vec3 col; in vec2 uv; flat in float m; out vec4 o;
            uniform vec3 eye, sun; uniform float day, haze, cutR; uniform vec2 cut, scale; uniform sampler2D ground;
            float h21(vec2 q){ q=fract(q*vec2(123.34,456.21)); q+=dot(q,q+45.32); return fract(q.x*q.y); }
            float noise(vec2 q){ vec2 i=floor(q), f=fract(q); f=f*f*(3.0-2.0*f);
              return mix(mix(h21(i),h21(i+vec2(1,0)),f.x),mix(h21(i+vec2(0,1)),h21(i+vec2(1,1)),f.x),f.y); }
            void main(){
              if (max(abs(w.x-cut.x),abs(w.z-cut.y))<cutR) discard;
              float dist=length(w-eye);
              float a=exp(-dist*haze);
              if (a<0.004) discard;
              vec3 rgb=col;
              vec3 N=normalize(cross(dFdx(w),dFdy(w)));
              float lit=1.0;
              if (m<0.5) {
                rgb=texture(ground,w.xz*scale).rgb;
                float near=clamp(1.0-dist/1600.0,0.0,1.0);
                float n=noise(w.xz*0.06)*0.6+noise(w.xz*0.31)*0.4;
                rgb*=mix(1.0,0.86+0.28*n,near);
                lit=0.72+0.28*max(sun.y,0.0);
              } else if (m<1.5) {
                float fade=clamp(1.0-dist/900.0,0.0,1.0);
                float along=fract((w.x+w.z)/3.2), up=fract(w.y/2.449);
                if (fade>0.0 && along>0.32 && along<0.68 && up>0.34 && up<0.74) rgb=mix(rgb,vec3(0.10,0.13,0.17),fade);
                lit=0.55+0.45*max(dot(N,sun),-0.2)*sign(dot(N,N)+1.0);
                lit=max(lit,0.42);
              } else if (m<2.5) {
                lit=0.5+0.5*abs(dot(N,sun));
              } else {
                float seed=m-3.0;
                vec2 q=vec2(uv.x,uv.y*2.0-1.25);
                float trunk=step(abs(uv.x),0.07)*step(uv.y,0.3);
                float blob=length(q*vec2(1.0,0.82));
                float edge=0.62+0.34*noise(uv*7.0+seed);
                if (blob>edge && trunk<0.5) discard;
                if (blob>edge) rgb=vec3(0.2,0.15,0.11);
                else rgb*=0.68+0.5*uv.y+0.3*noise(uv*17.0+seed);
                lit=0.78+0.22*max(sun.y,0.0);
              }
              o=vec4(rgb*lit*mix(0.05,1.0,day),a);
            }
            """;
    private static final String BLIT_VS = """
            #version 330 core
            out vec2 t; void main(){ vec2 q=vec2((gl_VertexID<<1)&2,gl_VertexID&2); t=q; gl_Position=vec4(q*2.0-1.0,1.0,1.0); }
            """;
    private static final String BLIT_FS = """
            #version 330 core
            in vec2 t; out vec4 o; uniform sampler2D pic; void main(){ o=texture(pic,t); if (o.a<0.004) discard; }
            """;

    private static int shader(int kind, String src) {
        int s = glCreateShader(kind);
        glShaderSource(s, src);
        glCompileShader(s);
        if (glGetShaderi(s, GL_COMPILE_STATUS) == 0) System.out.println("far world shader: " + glGetShaderInfoLog(s));
        return s;
    }
    private static int link(String vs, String fs) {
        int p = glCreateProgram();
        glAttachShader(p, shader(GL_VERTEX_SHADER, vs));
        glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs));
        glLinkProgram(p);
        if (glGetProgrami(p, GL_LINK_STATUS) == 0) System.out.println("far world program: " + glGetProgramInfoLog(p));
        return p;
    }

    private void setUp() {
        program = link(VS, FS);
        blitProgram = link(BLIT_VS, BLIT_FS);
        uVp = glGetUniformLocation(program, "vp"); uEye = glGetUniformLocation(program, "eye"); uSun = glGetUniformLocation(program, "sun");
        uDay = glGetUniformLocation(program, "day"); uHaze = glGetUniformLocation(program, "haze"); uCut = glGetUniformLocation(program, "cut");
        uCutR = glGetUniformLocation(program, "cutR"); uGround = glGetUniformLocation(program, "ground"); uScale = glGetUniformLocation(program, "scale");
        uBlit = glGetUniformLocation(blitProgram, "pic");
        vao = glGenVertexArrays(); blitVao = glGenVertexArrays();
        housesVbo = glGenBuffers(); treesVbo = glGenBuffers();
    }

    private void bindAttribs(int vbo) {
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        int bytes = STRIDE * 4;
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, bytes, 0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, bytes, 12);
        glEnableVertexAttribArray(2); glVertexAttribPointer(2, 3, GL_FLOAT, false, bytes, 24);
    }

    private void takeReady() {
        if (program == 0) setUp();
        int[] g = ground;
        if (g != null && !groundReady) {
            ByteBuffer px = BufferUtils.createByteBuffer(gw * gh * 4);
            for (int c : g) px.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) 255);
            px.flip();
            groundTex = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, groundTex);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, gw, gh, 0, GL_RGBA, GL_UNSIGNED_BYTE, px);
            glGenerateMipmap(GL_TEXTURE_2D);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_BORDER);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_BORDER);
            glTexParameterfv(GL_TEXTURE_2D, GL_TEXTURE_BORDER_COLOR, new float[]{((GRASS >> 16) & 255) / 255f, ((GRASS >> 8) & 255) / 255f, (GRASS & 255) / 255f, 1f});
            glTexParameterf(GL_TEXTURE_2D, 0x84FE, 8f);     // sharper at a low angle, where the card has it
            while (glGetError() != GL_NO_ERROR) { /* no anisotropy on this card: fine */ }
            glBindTexture(GL_TEXTURE_2D, 0);
            groundReady = true;
        }
        float[] h = houses;
        if (h != null) {
            glBindBuffer(GL_ARRAY_BUFFER, housesVbo);
            glBufferData(GL_ARRAY_BUFFER, h, GL_STATIC_DRAW);
            houseVerts = h.length / STRIDE;
            houses = null;
        }
        float[] t = trees;
        if (t != null) {
            glBindBuffer(GL_ARRAY_BUFFER, treesVbo);
            glBufferData(GL_ARRAY_BUFFER, t, GL_STATIC_DRAW);
            treeVerts = t.length / STRIDE;
            trees = null;
        }
        glBindBuffer(GL_ARRAY_BUFFER, 0);
    }

    private void ensureTarget(int w, int h) {
        if (fbo != 0 && fboW == w && fboH == h) return;
        if (fbo == 0) { fbo = glGenFramebuffers(); colorTex = glGenTextures(); depthRb = glGenRenderbuffers(); }
        fboW = w; fboH = h;
        glBindTexture(GL_TEXTURE_2D, colorTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glBindTexture(GL_TEXTURE_2D, 0);
        glBindRenderbuffer(GL_RENDERBUFFER, depthRb);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, w, h);
        glBindRenderbuffer(GL_RENDERBUFFER, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, colorTex, 0);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, depthRb);
    }

    /** True when it can draw this frame: a perspective camera and everything read. Game thread asks, to know whether to drop the near fog. */
    boolean canDraw() { return ready(); }

    /** Into the scene, behind everything already drawn. Render thread, in the models' pass. */
    private boolean treesHills;
    void draw(FrameSnapshot s, float detail, float hazeBoost) {
        takeReady();
        if (!ready()) return;
        Matrix4f proj = new Matrix4f(ModelPass.proj);
        if (Math.abs(proj.m23()) < 0.5f || Math.abs(proj.m33()) > 0.5f) return;      // the flat iso view has no horizon
        Matrix4f inv = new Matrix4f(ModelPass.view).invert();
        float ex = inv.m30(), ey = inv.m31(), ez = inv.m32();
        // trees follow you
        float scale = detail;
        boolean hillsNow = Ground.on();
        if (!planting && (Float.isNaN(treesX) || Math.hypot(ex - treesX, ez - treesZ) > 120f || treesScale != scale || treesHills != hillsNow)) {
            planting = true; treesX = ex; treesZ = ez; treesScale = scale; treesHills = hillsNow;
            final float tx = ex, tz = ez;
            Thread t = new Thread(() -> plant(tx, tz, scale), "cairn far trees");
            t.setDaemon(true);
            t.start();
        }
        int w = ModelPass.width, h = ModelPass.height;
        if (Ground.on()) {
            glBindFramebuffer(GL_FRAMEBUFFER, ModelPass.fbo);
            glViewport(0, 0, w, h);
            glEnable(GL_DEPTH_TEST);
            glDepthFunc(GL_LEQUAL);
            glDepthMask(true);
            glDisable(GL_BLEND);
            glDisable(GL_CULL_FACE);
            glEnable(GL_POLYGON_OFFSET_FILL);
            glPolygonOffset(2f, 8f);       // the hills' own ground wins where both are drawn
            new Matrix4f(proj).mul(ModelPass.view).get(m16);
            glUseProgram(program);
            glUniformMatrix4fv(uVp, false, m16);
            glUniform3f(uEye, ex, ey, ez);
            float sl0 = (float) Math.sqrt(s.sunDir[0] * s.sunDir[0] + s.sunDir[1] * s.sunDir[1] + s.sunDir[2] * s.sunDir[2]);
            if (sl0 < 1e-3f) sl0 = 1f;
            glUniform3f(uSun, s.sunDir[0] / sl0, s.sunDir[1] / sl0, s.sunDir[2] / sl0);
            glUniform1f(uDay, s.daylight);
            glUniform1f(uHaze, (1f / 13000f) * hazeBoost);
            glUniform2f(uCut, s.statics.centerX, s.statics.centerZ);
            glUniform1f(uCutR, s.statics.radius - 0.5f);
            glUniform1i(uGround, 0);
            glUniform2f(uScale, 1f / MAP_W, 1f / MAP_H);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, groundTex);
            glBindVertexArray(vao);
            bindAttribs(housesVbo);
            glDrawArrays(GL_TRIANGLES, 0, houseVerts);
            if (treeVerts > 0) { bindAttribs(treesVbo); glDrawArrays(GL_TRIANGLES, 0, treeVerts); }
            glDisable(GL_POLYGON_OFFSET_FILL);
            glBindVertexArray(0);
            glBindBuffer(GL_ARRAY_BUFFER, 0);
            glBindTexture(GL_TEXTURE_2D, 0);
            glUseProgram(0);
            glEnable(GL_CULL_FACE);
            return;
        }
        ensureTarget(w, h);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, w, h);
        glDisable(GL_SCISSOR_TEST);
        glColorMask(true, true, true, true);
        glDepthMask(true);
        glClearColor(0f, 0f, 0f, 0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LESS);
        glDisable(GL_BLEND);
        glDisable(GL_CULL_FACE);

        float near = 2f, far = 400000f;
        proj.m22(-(far + near) / (far - near));
        proj.m32(-2f * far * near / (far - near));
        new Matrix4f(proj).mul(ModelPass.view).get(m16);
        glUseProgram(program);
        glUniformMatrix4fv(uVp, false, m16);
        glUniform3f(uEye, ex, ey, ez);
        float sl = (float) Math.sqrt(s.sunDir[0] * s.sunDir[0] + s.sunDir[1] * s.sunDir[1] + s.sunDir[2] * s.sunDir[2]);
        if (sl < 1e-3f) sl = 1f;
        glUniform3f(uSun, s.sunDir[0] / sl, s.sunDir[1] / sl, s.sunDir[2] / sl);
        glUniform1f(uDay, s.daylight);
        glUniform1f(uHaze, (1f / 13000f) * hazeBoost);
        glUniform2f(uCut, s.statics.centerX, s.statics.centerZ);
        glUniform1f(uCutR, s.statics.radius - 0.5f);
        glUniform1i(uGround, 0);
        glUniform2f(uScale, 1f / MAP_W, 1f / MAP_H);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, groundTex);
        glBindVertexArray(vao);
        bindAttribs(housesVbo);
        glDrawArrays(GL_TRIANGLES, 0, houseVerts);
        if (treeVerts > 0) {
            bindAttribs(treesVbo);
            glDrawArrays(GL_TRIANGLES, 0, treeVerts);
        }

        // lay it in wherever nothing nearer was drawn: there the depth buffer still holds its clear value
        glBindFramebuffer(GL_FRAMEBUFFER, ModelPass.fbo);
        glViewport(0, 0, w, h);
        glDepthMask(false);
        glDepthFunc(GL_LEQUAL);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glUseProgram(blitProgram);
        glUniform1i(uBlit, 0);
        glBindTexture(GL_TEXTURE_2D, colorTex);
        glBindVertexArray(blitVao);
        glDrawArrays(GL_TRIANGLES, 0, 3);

        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glBindTexture(GL_TEXTURE_2D, 0);
        glUseProgram(0);
        glDisable(GL_BLEND);
        glDepthMask(true);
        glEnable(GL_CULL_FACE);
    }
}

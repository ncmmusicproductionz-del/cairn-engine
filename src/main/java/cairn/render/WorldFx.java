package cairn.render;

import java.util.ArrayList;
import java.util.List;

import cairn.view.CameraRig;

import static org.lwjgl.opengl.GL11.*;

/**
 * Things mods put into the world to be seen: ground markers (the game's WorldMarkers grid-square markers:
 * a coloured ring on a tile) and coloured lights (the game's IsoLightSource lamps). Any mod can use them,
 * through the Lua runtime (getWorldMarkers, IsoLightSource) or straight from Java.
 */
public final class WorldFx {
    private WorldFx() {}

    public static final class Marker {
        public float x, z, r = 1, g = 1, b = 1, a = 1, size = 1;
        public int level;
        public boolean visible = true;
    }
    public static final class Light {
        public float x, z, y, r = 1, g = 1, b = 1, radius = 3;
        public int level;
        public boolean on = true;
    }

    static final List<Marker> markers = new ArrayList<>();
    static final List<Light> lights = new ArrayList<>();

    /** A blood splat on the ground (a mod's addBloodSplat): a dark red blot. */
    public static final class Blood {
        public float x, z, size = 0.8f, a = 0.55f;
        public int level;
        public long seed;
    }
    static final List<Blood> blood = new ArrayList<>();

    /** A splat on a tile; keeps the last 400 so long fights don't grow without end. */
    public static synchronized Blood addBlood(float x, float z, int level, float size, float alpha) {
        Blood b = new Blood();
        b.x = x; b.z = z; b.level = level; b.size = Math.max(0.3f, Math.min(2f, size)); b.a = Math.max(0.1f, Math.min(0.9f, alpha));
        b.seed = (long) (x * 73856093) ^ (long) (z * 19349663) ^ System.identityHashCode(b);
        blood.add(b);
        if (blood.size() > 400) blood.remove(0);
        return b;
    }
    public static synchronized int bloodCount() { return blood.size(); }
    public static synchronized void clearBlood() { blood.clear(); }

    /** A ring on a tile (x, z = the tile's middle); size 1 fills the tile. */
    public static synchronized Marker addMarker(float x, float z, int level, float r, float g, float b, float a, float size) {
        Marker m = new Marker();
        m.x = x; m.z = z; m.level = level; m.r = r; m.g = g; m.b = b; m.a = a; m.size = size;
        markers.add(m);
        return m;
    }
    public static synchronized void removeMarker(Marker m) { markers.remove(m); }
    /** A coloured light: radius in tiles. */
    public static synchronized Light addLight(float x, float z, int level, float r, float g, float b, float radius) {
        Light l = new Light();
        l.x = x; l.z = z; l.level = level; l.r = r; l.g = g; l.b = b; l.radius = radius;
        lights.add(l);
        return l;
    }
    public static synchronized void removeLight(Light l) { lights.remove(l); }
    public static synchronized int markerCount() { return markers.size(); }
    public static synchronized int lightCount() { return lights.size(); }
    public static synchronized void clear() { markers.clear(); lights.clear(); blood.clear(); }

    /** Into this frame's lights (all-round spots), the nearest first. */
    static synchronized void addLights(cairn.frame.FrameSnapshot s, float px, float pz) {
        List<Light> near = new ArrayList<>(lights);
        near.removeIf(l -> !l.on || Math.hypot(l.x - px, l.z - pz) > 60f);
        near.sort((p, q) -> Double.compare(Math.hypot(p.x - px, p.z - pz), Math.hypot(q.x - px, q.z - pz)));
        for (Light l : near) {
            float y = l.level * CameraRig.LEVEL_HEIGHT + Ground.at(l.x, l.z) + 1.2f;
            if (!s.addSpot(l.x, y, l.z, Math.max(1f, l.radius * 1.6f), 0f, -1f, 0f, -1f, l.r, l.g, l.b, -1f)) break;
        }
    }

    /** The markers, as rings lying on the ground, drawn over the 3D scene. */
    static synchronized void drawMarkers(float px, float pz) {
        if (markers.isEmpty() || ModelPass.view == null || ModelPass.proj == null) return;
        org.joml.Matrix4f vp = new org.joml.Matrix4f(ModelPass.proj).mul(ModelPass.view);
        int seg = 40;
        for (Marker m : markers) {
            if (!m.visible || Math.hypot(m.x - px, m.z - pz) > 70f) continue;
            float y = m.level * CameraRig.LEVEL_HEIGHT + Ground.at(m.x, m.z) + 0.03f;
            float outer = 0.5f * m.size, inner = outer * 0.72f;
            float[][] o = new float[seg + 1][], in = new float[seg + 1][];
            boolean ok = true;
            for (int i = 0; i <= seg && ok; i++) {
                double t = i * Math.PI * 2 / seg;
                o[i] = screen(vp, m.x + (float) Math.cos(t) * outer, y, m.z + (float) Math.sin(t) * outer);
                in[i] = screen(vp, m.x + (float) Math.cos(t) * inner, y, m.z + (float) Math.sin(t) * inner);
                ok = o[i] != null && in[i] != null;
            }
            if (!ok) continue;
            glDisable(GL_TEXTURE_2D);
            // a soft glow inside, a bright ring round it
            float[] mid = screen(vp, m.x, y, m.z);
            if (mid != null) {
                glBegin(GL_TRIANGLE_FAN);
                glColor4f(m.r, m.g, m.b, 0.35f * m.a);
                glVertex2f(mid[0], mid[1]);
                glColor4f(m.r, m.g, m.b, 0.08f * m.a);
                for (int i = 0; i <= seg; i++) glVertex2f(in[i][0], in[i][1]);
                glEnd();
            }
            glBegin(GL_TRIANGLE_STRIP);
            for (int i = 0; i <= seg; i++) {
                glColor4f(m.r, m.g, m.b, 0.95f * m.a); glVertex2f(o[i][0], o[i][1]);
                glColor4f(Math.min(1f, m.r + 0.3f), Math.min(1f, m.g + 0.3f), Math.min(1f, m.b + 0.3f), 0.9f * m.a); glVertex2f(in[i][0], in[i][1]);
            }
            glEnd();
        }
    }
    private static float[] screen(org.joml.Matrix4f vp, float x, float y, float z) {
        org.joml.Vector4f v = new org.joml.Vector4f(x, y, z, 1f).mul(vp);
        if (v.w <= 0.05f) return null;   // behind the camera
        return new float[]{(v.x / v.w * 0.5f + 0.5f) * TestArea.W, (1f - (v.y / v.w * 0.5f + 0.5f)) * TestArea.H};
    }

    /** Blood splats on the ground: dark red blots (the game's addBloodSplat). */
    static synchronized void drawBlood(float px, float pz) {
        if (blood.isEmpty() || ModelPass.view == null || ModelPass.proj == null) {
            return;
        }
        org.joml.Matrix4f vp = new org.joml.Matrix4f(ModelPass.proj).mul(ModelPass.view);
        int seg = 14;
        for (Blood b : blood) {
            if (Math.hypot(b.x - px, b.z - pz) > 55f) continue;
            float y = b.level * CameraRig.LEVEL_HEIGHT + Ground.at(b.x, b.z) + 0.025f;
            org.joml.Vector4f c = new org.joml.Vector4f(b.x, y, b.z, 1f).mul(vp);
            if (c.w <= 0.05f) continue;
            float cx = (c.x / c.w * 0.5f + 0.5f) * TestArea.W, cy = (1f - (c.y / c.w * 0.5f + 0.5f)) * TestArea.H;
            // a rough, lumpy outline so it reads as a splat, not a circle
            float r = b.size * 0.5f;
            float[][] pts = new float[seg + 1][];
            boolean ok = true;
            for (int i = 0; i <= seg && ok; i++) {
                double t = i * Math.PI * 2 / seg;
                float wob = 0.72f + 0.28f * (float) Math.abs(Math.sin(b.seed * 0.001 + i * 1.7));
                pts[i] = screen(vp, b.x + (float) Math.cos(t) * r * wob, y, b.z + (float) Math.sin(t) * r * wob);
                ok = pts[i] != null;
            }
            if (!ok) continue;
            glDisable(GL_TEXTURE_2D);
            glBegin(GL_TRIANGLE_FAN);
            glColor4f(0.28f, 0.02f, 0.02f, b.a);
            glVertex2f(cx, cy);
            glColor4f(0.18f, 0.01f, 0.01f, b.a * 0.85f);
            for (int i = 0; i <= seg; i++) glVertex2f(pts[i][0], pts[i][1]);
            glEnd();
        }
        glColor4f(1f, 1f, 1f, 1f);
    }
}

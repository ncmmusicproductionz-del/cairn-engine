package cairn.render.crowd;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Skeleton, clip sampling and posing (Java port of Cairn Native's src/character.odin, via native/skin.odin). */
final class Skel {
    private Skel() {}

    static boolean quatConj;

    static final class Rig { List<XFile.Frame> frames; final Map<String, Integer> byName = new HashMap<>(); }

    static final class Body {
        Rig rig = new Rig();
        float[][] verts, normals, uvs;
        int[] tris;
        int[][] joint;      // 4 skin bone indices per vertex
        float[][] weight;   // 4 weights per vertex
        int[] skinFrame;    // skin bone -> rig frame
        float[][] offset;   // per skin bone
        float scale = 1, ground;
        float[] bu = {0, 1, 0}, bf = {0, 0, 1}, bs = {1, 0, 0};
        boolean ok;
    }

    static final class Anim { float seconds, tps; XFile.Channel[] ch; boolean ok; }

    static Body bodyLoad(Path path) {
        Body b = new Body();
        XFile f = XFile.load(path);
        if (f == null || f.meshes.isEmpty()) return b;
        b.rig.frames = f.frames;
        for (int i = 0; i < f.frames.size(); i++) b.rig.byName.put(f.frames.get(i).name, i);
        XFile.Mesh m = f.meshes.get(0);
        int nv = m.pos.length;
        b.verts = m.pos; b.normals = m.normal; b.uvs = m.uv; b.tris = m.tris.toArray();
        b.joint = new int[nv][4];
        b.weight = new float[nv][4];
        b.skinFrame = new int[m.skins.size()];
        b.offset = new float[m.skins.size()][];
        for (int si = 0; si < m.skins.size(); si++) {
            XFile.Weight s = m.skins.get(si);
            b.skinFrame[si] = b.rig.byName.getOrDefault(s.bone, 0);
            b.offset[si] = s.offset;
            for (int k = 0; k < s.verts.length; k++) {
                int v = s.verts[k];
                if (v >= nv) continue;
                float w = s.weights[k];
                int slot = 0;
                float low = 1e9f;
                for (int j = 0; j < 4; j++) if (b.weight[v][j] < low) { low = b.weight[v][j]; slot = j; }
                if (w > low) { b.weight[v][slot] = w; b.joint[v][slot] = si; }
            }
        }
        for (float[] w : b.weight) {
            float s = w[0] + w[1] + w[2] + w[3];
            if (s > 0) for (int j = 0; j < 4; j++) w[j] /= s;
        }
        b.ok = true;
        return b;
    }

    static Anim animLoad(Path path, Rig rig) {
        Anim a = new Anim();
        XFile f = XFile.load(path);
        if (f == null || f.clips.isEmpty()) return a;
        XFile.Clip clip = f.clips.get(0);
        a.tps = f.tps > 0 ? f.tps : 4800;
        a.seconds = clip.duration / a.tps;
        a.ch = new XFile.Channel[rig.frames.size()];
        for (XFile.Channel c : clip.channels) {
            Integer i = rig.byName.get(c.bone);
            if (i != null) a.ch[i] = c;
        }
        a.ok = true;
        return a;
    }

    static float[] conj(float[] q) { return new float[]{q[0], -q[1], -q[2], -q[3]}; }

    static float[] sample(List<XFile.Key> keys, float t, boolean rot) {
        if (keys.isEmpty()) return new float[4];
        if (t <= keys.get(0).t || keys.size() == 1) return keys.get(0).v.clone();
        XFile.Key last = keys.get(keys.size() - 1);
        if (t >= last.t) return last.v.clone();
        int lo = 0, hi = keys.size() - 1;
        while (hi - lo > 1) { int m = (lo + hi) / 2; if (keys.get(m).t <= t) lo = m; else hi = m; }
        XFile.Key a = keys.get(lo), b = keys.get(hi);
        float f = (t - a.t) / Math.max(b.t - a.t, 1e-6f);
        if (rot) return M.slerp(a.v, b.v, f);
        float[] o = new float[4];
        for (int i = 0; i < 4; i++) o[i] = a.v[i] + (b.v[i] - a.v[i]) * f;
        return o;
    }

    static void poseLocals(Body b, Anim a, float t, boolean loop, float[][] out) {
        float ticks = a.seconds > 0 ? (loop ? (float) (t % a.seconds) : Math.min(t, a.seconds)) * a.tps : 0;
        for (int i = 0; i < b.rig.frames.size(); i++) {
            XFile.Frame fr = b.rig.frames.get(i);
            XFile.Channel ch = a.ok && a.ch != null && i < a.ch.length ? a.ch[i] : null;
            if (ch == null) { out[i] = fr.local; continue; }
            float[] tr = !ch.t.isEmpty() ? sample(ch.t, ticks, false) : new float[]{fr.local[3], fr.local[7], fr.local[11], 0};
            float[] sc = !ch.s.isEmpty() ? sample(ch.s, ticks, false) : new float[]{1, 1, 1, 0};
            float[] rm;
            if (!ch.r.isEmpty()) {
                float[] k = sample(ch.r, ticks, true);
                if (quatConj) k = conj(k);
                rm = M.fromQuat(k[0], k[1], k[2], k[3]);
            } else {
                rm = fr.local.clone();
                rm[3] = rm[7] = rm[11] = 0;
            }
            out[i] = M.mul(M.mul(M.translate(tr[0], tr[1], tr[2]), rm), M.scale(sc[0], sc[1], sc[2]));
        }
    }

    static void poseSkin(Body b, float[][] locals, float[][] skin) {
        int n = b.rig.frames.size();
        float[][] glob = new float[n][];
        for (int i = 0; i < n; i++) {
            int p = b.rig.frames.get(i).parent;
            glob[i] = p >= 0 ? M.mul(glob[p], locals[i]) : locals[i];
        }
        for (int si = 0; si < b.offset.length; si++) skin[si] = M.mul(glob[b.skinFrame[si]], b.offset[si]);
    }

    /** .X rotation keys: some exporters store the inverse. Pick whichever puts frame 0 closest to the bind pose. */
    static boolean detectQuatConvention(Body b, Anim a) {
        return err(b, a, true) < err(b, a, false);
    }

    private static float err(Body b, Anim a, boolean conj) {
        float e = 0;
        for (int i = 0; i < a.ch.length; i++) {
            XFile.Channel ch = a.ch[i];
            if (ch == null || ch.r.isEmpty()) continue;
            float[] k = ch.r.get(0).v;
            if (conj) k = conj(k);
            float[] r = M.fromQuat(k[0], k[1], k[2], k[3]);
            float[] bl = b.rig.frames.get(i).local;
            for (int rr = 0; rr < 3; rr++) for (int cc = 0; cc < 3; cc++) { float d = r[rr * 4 + cc] - bl[rr * 4 + cc]; e += d * d; }
        }
        return e;
    }

    private static float[] at(Body b, float[][] glob, String... names) {
        for (String nm : names) {
            Integer i = b.rig.byName.get(nm);
            if (i != null) { float[] m = glob[i]; return new float[]{m[3], m[7], m[11]}; }
        }
        return null;
    }

    /** Find the posed body's up/forward/side from its own skeleton (frame 0 of the clip), its size and floor. */
    static void calibrate(Body b, Anim an) {
        int n = b.rig.frames.size();
        float[][] loc = new float[n][];
        poseLocals(b, an, 0, true, loc);
        float[][] glob = new float[n][];
        for (int i = 0; i < n; i++) {
            int p = b.rig.frames.get(i).parent;
            glob[i] = p >= 0 ? M.mul(glob[p], loc[i]) : loc[i];
        }
        float[] head = at(b, glob, "Bip01_Head", "Bip01_Neck");
        float[] lfoot = at(b, glob, "Bip01_L_Foot");
        float[] rfoot = at(b, glob, "Bip01_R_Foot");
        float[] ltoe = at(b, glob, "Bip01_L_Toe0", "Bip01_L_Toe0Nub");
        if (head == null || lfoot == null) {
            b.bu = new float[]{0, 1, 0}; b.bf = new float[]{0, 0, 1}; b.bs = new float[]{1, 0, 0};
        } else {
            if (rfoot == null) rfoot = lfoot;
            float[] feet = {(lfoot[0] + rfoot[0]) / 2, (lfoot[1] + rfoot[1]) / 2, (lfoot[2] + rfoot[2]) / 2};
            b.bu = M.normalize0(new float[]{head[0] - feet[0], head[1] - feet[1], head[2] - feet[2]});
            float[] f = ltoe != null ? new float[]{ltoe[0] - lfoot[0], ltoe[1] - lfoot[1], ltoe[2] - lfoot[2]} : new float[]{0, 0, 1};
            float d = M.dot(f, b.bu);
            f = new float[]{f[0] - b.bu[0] * d, f[1] - b.bu[1] * d, f[2] - b.bu[2] * d};
            b.bf = M.normalize0(f);
            b.bs = M.cross(b.bf, b.bu);
        }
        float[][] skin = new float[b.offset.length][];
        poseSkin(b, loc, skin);
        float lo = 1e9f, hi = -1e9f;
        for (int i = 0; i < b.verts.length; i++) {
            float[] v = b.verts[i];
            float[] q = new float[3];
            for (int j = 0; j < 4; j++) {
                float w = b.weight[i][j];
                if (w == 0) continue;
                float[] p = M.apply(skin[b.joint[i][j]], v[0], v[1], v[2], 1);
                q[0] += p[0] * w; q[1] += p[1] * w; q[2] += p[2] * w;
            }
            float u = M.dot(q, b.bu);
            lo = Math.min(lo, u); hi = Math.max(hi, u);
        }
        float height = hi - lo;
        b.scale = 1.76f / Math.max(height, 0.01f);
        b.ground = lo * b.scale;
    }
}

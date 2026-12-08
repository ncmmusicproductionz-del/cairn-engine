package cairn.render.crowd;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * DirectX .X text files (PZ's models_X and anims_X): frame tree, skinned meshes, animation sets.
 * Java port of Cairn Native's src/xfile.odin. Matrices are float[16] with m[r * 4 + c] in the
 * column-vector convention (the file's row-vector matrix, transposed).
 */
final class XFile {

    static final class Frame { String name; float[] local = M.identity(); int parent; }
    static final class Weight { String bone; float[] offset; int[] verts; float[] weights; }
    static final class Mesh {
        float[][] pos, normal, uv;
        final IntList tris = new IntList();
        final List<Weight> skins = new ArrayList<>();
        String texture = "";
        int frame;
    }
    static final class Key { float t; final float[] v = new float[4]; }
    static final class Channel { String bone = ""; final List<Key> s = new ArrayList<>(), r = new ArrayList<>(), t = new ArrayList<>(); }
    static final class Clip { String name; float duration; final List<Channel> channels = new ArrayList<>(); }

    final List<Frame> frames = new ArrayList<>();
    final List<Mesh> meshes = new ArrayList<>();
    final List<Clip> clips = new ArrayList<>();
    float tps = 4800;

    // ---------------------------------------------------------------- tokens

    private static final byte IDENT = 0, NUM = 1, STR = 2, OPEN = 3, CLOSE = 4;
    private byte[] kind = new byte[1 << 16];
    private float[] num = new float[1 << 16];
    private String[] str = new String[1 << 16];
    private int count, p;
    private Mesh mesh;

    private void add(byte k, float n, String s) {
        if (count == kind.length) {
            kind = java.util.Arrays.copyOf(kind, count * 2);
            num = java.util.Arrays.copyOf(num, count * 2);
            str = java.util.Arrays.copyOf(str, count * 2);
        }
        kind[count] = k; num[count] = n; str[count] = s; count++;
    }

    private static boolean numChar(char c) { return (c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '-' || c == '+'; }

    private void tokens(String src) {
        int i = 0, n = src.length();
        if (src.startsWith("xof ")) while (i < n && src.charAt(i) != '\n') i++;
        while (i < n) {
            char c = src.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == ';' || c == ',') { i++; continue; }
            if ((c == '/' && i + 1 < n && src.charAt(i + 1) == '/') || c == '#') { while (i < n && src.charAt(i) != '\n') i++; continue; }
            if (c == '{') { add(OPEN, 0, null); i++; continue; }
            if (c == '}') { add(CLOSE, 0, null); i++; continue; }
            if (c == '<') { while (i < n && src.charAt(i) != '>') i++; i++; continue; }
            if (c == '"') {
                int j = i + 1;
                while (j < n && src.charAt(j) != '"') j++;
                add(STR, 0, src.substring(i + 1, Math.min(j, n)));
                i = j + 1;
                continue;
            }
            if ((c >= '0' && c <= '9') || c == '-' || c == '.' || c == '+') {
                int j = i + 1;
                while (j < n && numChar(src.charAt(j))) j++;
                float v;
                try { v = Float.parseFloat(src.substring(i, j)); } catch (NumberFormatException e) { v = 0; }
                add(NUM, v, null);
                i = j;
                continue;
            }
            int j = i;
            while (j < n) {
                char d = src.charAt(j);
                if (d == ' ' || d == '\t' || d == '\r' || d == '\n' || d == '{' || d == '}' || d == ';' || d == ',') break;
                j++;
            }
            add(IDENT, 0, src.substring(i, j));
            i = j;
        }
    }

    // ---------------------------------------------------------------- parser

    static XFile load(Path path) {
        String src;
        try { src = new String(Files.readAllBytes(path), StandardCharsets.ISO_8859_1); }
        catch (IOException e) { return null; }
        XFile f = new XFile();
        f.tokens(src);
        while (f.p < f.count) {
            if (f.kind[f.p] == IDENT && "template".equals(f.str[f.p])) { f.skipObject(); continue; }
            if (f.kind[f.p] == IDENT) { f.object(-1); continue; }
            f.p++;
        }
        f.kind = null; f.num = null; f.str = null;
        return f;
    }

    private void skipObject() {
        while (p < count && kind[p] != OPEN) p++;
        int depth = 0;
        while (p < count) {
            byte k = kind[p++];
            if (k == OPEN) depth++;
            else if (k == CLOSE && --depth == 0) return;
        }
    }

    static float[] rowMatrix(float[] n, int off) {
        float[] m = new float[16];
        for (int r = 0; r < 4; r++) for (int c = 0; c < 4; c++) m[c * 4 + r] = n[off + r * 4 + c];
        return m;
    }

    private void object(int parentFrame) {
        String k = str[p++];
        String name = "";
        if (p < count && kind[p] == IDENT) name = str[p++];
        if (p >= count || kind[p] != OPEN) return;
        p++;
        FloatList nums = new FloatList();
        List<String> strs = new ArrayList<>(), refs = new ArrayList<>();
        int frameIdx = parentFrame;
        switch (k) {
            case "Frame" -> {
                Frame fr = new Frame(); fr.name = name; fr.parent = parentFrame;
                frames.add(fr);
                frameIdx = frames.size() - 1;
            }
            case "Mesh" -> { Mesh m = new Mesh(); m.frame = parentFrame; meshes.add(m); mesh = m; }
            case "AnimationSet" -> { Clip c = new Clip(); c.name = name; clips.add(c); }
            case "Animation" -> { if (!clips.isEmpty()) clips.get(clips.size() - 1).channels.add(new Channel()); }
            default -> { }
        }
        while (p < count) {
            switch (kind[p]) {
                case CLOSE -> { p++; finish(k, nums, strs, refs, frameIdx); return; }
                case NUM -> { nums.add(num[p]); p++; }
                case STR -> { strs.add(str[p]); p++; }
                case OPEN -> {
                    if (p + 2 < count && kind[p + 1] == IDENT && kind[p + 2] == CLOSE) { refs.add(str[p + 1]); p += 3; }
                    else p++;
                }
                default -> {
                    if (p + 1 < count && (kind[p + 1] == OPEN || (kind[p + 1] == IDENT && p + 2 < count && kind[p + 2] == OPEN))) object(frameIdx);
                    else p++;
                }
            }
        }
    }

    private void finish(String k, FloatList nl, List<String> strs, List<String> refs, int frameIdx) {
        float[] n = nl.a;
        int nn = nl.n;
        switch (k) {
            case "FrameTransformMatrix" -> { if (nn >= 16 && frameIdx >= 0) frames.get(frameIdx).local = rowMatrix(n, 0); }
            case "AnimTicksPerSecond" -> { if (nn >= 1) tps = n[0]; }
            case "Mesh" -> {
                Mesh m = mesh;
                if (m == null || nn < 1) return;
                int nv = (int) n[0];
                m.pos = new float[nv][];
                for (int i = 0; i < nv; i++) m.pos[i] = new float[]{n[1 + i * 3], n[2 + i * 3], n[3 + i * 3]};
                int at = 1 + nv * 3;
                int nf = (int) n[at++];
                for (int f = 0; f < nf; f++) {
                    int c = (int) n[at++];
                    for (int j = 1; j < c - 1; j++) { m.tris.add((int) n[at]); m.tris.add((int) n[at + j]); m.tris.add((int) n[at + j + 1]); }
                    at += c;
                }
                if (m.uv == null || m.uv.length != nv) { m.uv = new float[nv][]; for (int i = 0; i < nv; i++) m.uv[i] = new float[2]; }
                m.normal = new float[nv][];
                for (int i = 0; i < nv; i++) m.normal[i] = new float[3];
                for (int t = 0; t + 2 < m.tris.n; t += 3) {
                    int a = m.tris.a[t], b = m.tris.a[t + 1], c = m.tris.a[t + 2];
                    if (a >= nv || b >= nv || c >= nv) continue;
                    float[] pa = m.pos[a], pb = m.pos[b], pc = m.pos[c];
                    float ux = pb[0] - pa[0], uy = pb[1] - pa[1], uz = pb[2] - pa[2];
                    float vx = pc[0] - pa[0], vy = pc[1] - pa[1], vz = pc[2] - pa[2];
                    float fx = uy * vz - uz * vy, fy = uz * vx - ux * vz, fz = ux * vy - uy * vx;
                    for (int v : new int[]{a, b, c}) { m.normal[v][0] += fx; m.normal[v][1] += fy; m.normal[v][2] += fz; }
                }
                for (float[] v : m.normal) {
                    float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
                    if (l > 0) { v[0] /= l; v[1] /= l; v[2] /= l; }
                }
            }
            case "MeshTextureCoords" -> {
                Mesh m = mesh;
                if (m == null || nn < 1) return;
                int c = (int) n[0];
                m.uv = new float[c][];
                for (int i = 0; i < c; i++) m.uv[i] = new float[]{n[1 + i * 2], n[2 + i * 2]};
            }
            case "TextureFilename" -> { if (mesh != null && !strs.isEmpty()) mesh.texture = strs.get(0); }
            case "SkinWeights" -> {
                Mesh m = mesh;
                if (m == null || strs.isEmpty() || nn < 1) return;
                int c = (int) n[0];
                Weight w = new Weight();
                w.bone = strs.get(0);
                w.verts = new int[c]; w.weights = new float[c];
                for (int i = 0; i < c; i++) { w.verts[i] = (int) n[1 + i]; w.weights[i] = n[1 + c + i]; }
                w.offset = rowMatrix(n, 1 + 2 * c);
                m.skins.add(w);
            }
            case "Animation" -> {
                if (clips.isEmpty()) return;
                Clip clip = clips.get(clips.size() - 1);
                if (!clip.channels.isEmpty() && !refs.isEmpty()) clip.channels.get(clip.channels.size() - 1).bone = refs.get(0);
            }
            case "AnimationKey" -> {
                if (clips.isEmpty() || nn < 2) return;
                Clip clip = clips.get(clips.size() - 1);
                if (clip.channels.isEmpty()) return;
                Channel ch = clip.channels.get(clip.channels.size() - 1);
                int kindK = (int) n[0], cnt = (int) n[1], at = 2;
                for (int i = 0; i < cnt; i++) {
                    float t = n[at];
                    int vals = (int) n[at + 1];
                    at += 2;
                    Key key = new Key();
                    key.t = t;
                    for (int j = 0; j < Math.min(vals, 4); j++) key.v[j] = n[at + j];
                    at += vals;
                    switch (kindK) {
                        case 0 -> ch.r.add(key);
                        case 1 -> ch.s.add(key);
                        case 2 -> ch.t.add(key);
                        case 4 -> {
                            if (vals == 16) {
                                float[] mm = rowMatrix(n, at - 16);
                                float[][] trs = M.decompose(mm);
                                Key kt = new Key(); kt.t = t; System.arraycopy(trs[0], 0, kt.v, 0, 3); ch.t.add(kt);
                                Key kr = new Key(); kr.t = t; System.arraycopy(trs[1], 0, kr.v, 0, 4); ch.r.add(kr);
                                Key ks = new Key(); ks.t = t; System.arraycopy(trs[2], 0, ks.v, 0, 3); ch.s.add(ks);
                            }
                        }
                        default -> { }
                    }
                    clip.duration = Math.max(clip.duration, t);
                }
            }
            default -> { }
        }
    }

    static final class FloatList {
        float[] a = new float[64]; int n;
        void add(float v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; }
    }

    static final class IntList {
        int[] a = new int[64]; int n;
        void add(int v) { if (n == a.length) a = java.util.Arrays.copyOf(a, n * 2); a[n++] = v; }
        int[] toArray() { return java.util.Arrays.copyOf(a, n); }
    }
}

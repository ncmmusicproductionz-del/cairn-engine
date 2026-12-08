package cairn.render;

import jassimp.*;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static org.lwjgl.opengl.GL11.*;
import static org.lwjgl.opengl.GL13.*;
import static org.lwjgl.opengl.GL15.*;
import static org.lwjgl.opengl.GL20.*;
import static org.lwjgl.opengl.GL30.*;

/**
 * The game's real people, read from the player's own install: body and clothing meshes, skins and
 * animations, drawn skinned inside Cairn's picture with Cairn's camera (the same window the game's
 * own models use). Render thread.
 */
final class Characters {
    static final float TARGET_HEIGHT = 1.76f;
    static final int MAX_BONES = 80;

    final Path media;
    float unit = 0.01f;
    int program;
    int uVP, uModel, uBones, uTex, uSun, uAmbient, uTint, uOverlay, uGrow, uFold, uGhost, uGlassOnly, uEye, uShine, uCut;
    final Map<String, Integer> textures = new HashMap<>();

    Characters(Path media) { this.media = media; }

    static final class Node {
        String name;
        final Matrix4f local = new Matrix4f();
        Node parent;
        final List<Node> kids = new ArrayList<>();
    }
    static final class Channel {
        double[] tp, tr; float[] pos, rot;   // xyz, xyzw
        /** For a clip from another tool: this bone's rest rotation in that clip's own skeleton (null if not known). */
        Quaternionf rest;
    }
    static final class Clip {
        String name;
        double duration, tps;
        Map<String, Channel> ch = new HashMap<>();
        boolean loop = true;
        /** A clip made in another tool (a mod's .glb or .fbx): its bone positions may be in other units, so only its
         *  rotations are used and the bones keep the lengths of Cairn's own skeleton. */
        boolean rotOnly;
        /** Retargeted in world space (a rig whose bones point along other axes than Cairn's): each bone's turn is taken
         *  as the clip's whole-body turn from its rest pose, and laid onto Cairn's rest pose the same way. */
        boolean world;
        String[] srcName; int[] srcParent; Quaternionf[] srcLocal, srcRestG; int[] srcAnimated;
        final Map<String, Integer> srcByName = new HashMap<>();
        final Map<Mesh, Quaternionf> toMesh = new HashMap<>();
        double gTick = Double.NaN; Quaternionf[] gNow;
        final Map<Mesh, float[][]> baked = new HashMap<>();
        int frames;
        float ground;
        float seconds() { return (float) (duration / Math.max(1e-6, tps)); }
    }
    static final class Mesh {
        int vao, count;
        String[] bones;
        Matrix4f[] offsets;
        Node root;
        float[] bindPos;
        int[][] boneIdx; float[][] boneW;
        Map<String, Quaternionf> restG;
        /** Its triangles and texture coordinates, kept for exporting (the seat studio). */
        int[] idx; float[] uv;
    }
    /** Clips (by the start of their file name) to retarget in world space. */
    static final java.util.Set<String> worldRetarget = java.util.concurrent.ConcurrentHashMap.newKeySet();
    /** For world-retargeted clips: how far (radians) the thighs swing outward (a rider astride a horse). */
    static volatile float worldLegSpread;
    /** A person: meshes drawn in order, each with its texture. */
    static final class Look {
        /** Limbs this body has lost ("LArm", "RArm", "LLeg", "RLeg"): drawn as stumps, clothes on them too. */
        java.util.Set<String> lost = java.util.Set.of();
        /** A race body kit (Races: "rustwalker", "swarm"...) or null for a plain human. */
        String kit;
        final List<Mesh> meshes = new ArrayList<>();
        final List<Integer> tex = new ArrayList<>();
        final List<Boolean> overlay = new ArrayList<>();
        final List<float[]> tints = new ArrayList<>();
        final List<Float> inflate = new ArrayList<>();
        final List<String> attach = new ArrayList<>();
        final Map<Integer, Float> attachScale = new HashMap<>();
        void add(Mesh m, int t, boolean o) { add(m, t, o, null, 0f, null); }
        void add(Mesh m, int t, boolean o, float[] tint, float grow, String bone) { meshes.add(m); tex.add(t); overlay.add(o); tints.add(tint); inflate.add(grow); attach.add(bone); }
    }

    static {
        Jassimp.setLibraryLoader(new JassimpLibraryLoader() {
            @Override public void loadLibrary() { System.loadLibrary("jassimp64"); }
        });
    }

    // ---------------------------------------------------------------- reading
    private static final AiBuiltInWrapperProvider W = new AiBuiltInWrapperProvider();

    private static Matrix4f mat(AiMatrix4f m) {
        return new Matrix4f(m.get(0, 0), m.get(1, 0), m.get(2, 0), m.get(3, 0),
                m.get(0, 1), m.get(1, 1), m.get(2, 1), m.get(3, 1),
                m.get(0, 2), m.get(1, 2), m.get(2, 2), m.get(3, 2),
                m.get(0, 3), m.get(1, 3), m.get(2, 3), m.get(3, 3));
    }

    private static Node tree(AiNode n, Node parent) {
        Node o = new Node();
        o.name = n.getName();
        o.parent = parent;
        o.local.set(mat((AiMatrix4f) n.getTransform(W)));
        for (AiNode k : n.getChildren()) o.kids.add(tree(k, o));
        return o;
    }

    static final Set<AiPostProcessSteps> STEPS = EnumSet.of(AiPostProcessSteps.TRIANGULATE, AiPostProcessSteps.LIMIT_BONE_WEIGHTS, AiPostProcessSteps.JOIN_IDENTICAL_VERTICES, AiPostProcessSteps.GEN_SMOOTH_NORMALS);

    private final Map<String, Mesh> meshCache = new HashMap<>();

    /** A model from a game path like skinned\\clothes\\bob_trousers, or null if it can't be read. */
    /** One of the game's hair styles. {@code underHat} names the style it becomes beneath a hat. */
    record Hair(String name, String model, String texture, String underHat) {}
    private final Map<String, Hair> maleHair = new java.util.LinkedHashMap<>(), femaleHair = new java.util.LinkedHashMap<>();
    private void readHair() {
        if (!maleHair.isEmpty()) return;
        try {
            String x = Files.readString(Mods.over(media, "hairStyles/hairStyles.xml"), java.nio.charset.StandardCharsets.UTF_8);
            var m = java.util.regex.Pattern.compile("<(male|female)>(.*?)</\\1>", java.util.regex.Pattern.DOTALL).matcher(x);
            while (m.find()) {
                String b = m.group(2);
                var hat = java.util.regex.Pattern.compile("category=\"default\"\\s+style=\"([^\"]*)\"").matcher(b);
                Hair h = new Hair(tag(b, "name"), tag(b, "model"), tag(b, "texture"), hat.find() ? hat.group(1) : "");
                (m.group(1).equals("male") ? maleHair : femaleHair).put(h.name(), h);
            }
            System.out.println("hair styles: " + maleHair.size() + " male, " + femaleHair.size() + " female");
        } catch (Exception e) { System.out.println("hair styles not read: " + e); }
    }
    private static String tag(String b, String t) { var m = java.util.regex.Pattern.compile("<" + t + ">([^<]*)</" + t + ">").matcher(b); return m.find() ? m.group(1).trim() : ""; }
    Hair hair(boolean female, String name) { readHair(); return (female ? femaleHair : maleHair).get(name); }
    /** A style to give someone: anything but bald or hat hair. */
    String anyHair(boolean female, java.util.Random rnd) {
        readHair();
        List<String> names = new ArrayList<>();
        for (Hair h : (female ? femaleHair : maleHair).values()) if (!h.model().isEmpty() && !h.name().toLowerCase(Locale.ROOT).contains("hat")) names.add(h.name());
        return names.isEmpty() ? "" : names.get(rnd.nextInt(names.size()));
    }
    /** Puts a style on a look, or what it turns into under a hat. */
    void putHair(Look l, boolean female, String style, boolean hatOn, float[] tint) throws Exception {
        Hair h = hair(female, style);
        if (h != null && hatOn) h = hair(female, h.underHat());
        if (h == null || h.model().isEmpty()) return;
        Mesh m = modelFile(h.model());
        int t = texture(h.texture());
        if (m != null && t != 0) l.add(m, t, false, tint, 0.004f, null);     // a little proud of the scalp, or the head hides it
    }

    /** The game's beard styles (beardStyles.xml), and mods' too. */
    private final Map<String, Hair> beards = new java.util.LinkedHashMap<>();
    List<String> beardNames() { readBeards(); return new ArrayList<>(beards.keySet()); }
    private void readBeards() {
        if (!beards.isEmpty()) return;
        for (Path f : Mods.allMedia(media, "hairStyles/beardStyles.xml")) {
            try {
                String x = Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
                var m = java.util.regex.Pattern.compile("<style>(.*?)</style>", java.util.regex.Pattern.DOTALL).matcher(x);
                while (m.find()) { String b = m.group(1); Hair h = new Hair(tag(b, "name"), tag(b, "model"), tag(b, "texture"), ""); if (!h.name().isEmpty()) beards.put(h.name(), h); }
            } catch (Exception e) { System.out.println("beard styles not read: " + f + ": " + e); }
        }
    }
    void putBeard(Look l, String style, float[] tint) throws Exception {
        if (style == null || style.isEmpty()) return;
        readBeards();
        Hair h = beards.get(style);
        if (h == null || h.model().isEmpty()) return;
        Mesh m = modelFile(h.model());
        int t = texture(h.texture());
        if (m != null && t != 0) l.add(m, t, false, tint, 0.004f, null);
    }
    /** Hair style names someone can choose (no hat hair). */
    List<String> hairNames(boolean female) {
        readHair();
        List<String> out = new ArrayList<>();
        for (Hair h : (female ? femaleHair : maleHair).values()) if (!h.name().toLowerCase(Locale.ROOT).contains("hat")) out.add(h.name());
        return out;
    }
    /** Voices from the game's voiceStyles.xml and every mod's: {name, prefix, voice type, body (1 female, 2 male)}. */
    private List<String[]> voices;
    List<String[]> voices() {
        if (voices != null) return voices;
        List<String[]> out = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Path f : Mods.allMedia(media, "voiceStyles/voiceStyles.xml")) {
            try {
                String x = Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
                var m = java.util.regex.Pattern.compile("<style>(.*?)</style>", java.util.regex.Pattern.DOTALL).matcher(x);
                while (m.find()) {
                    String b = m.group(1), n = tag(b, "name");
                    if (n.isEmpty() || !seen.add(n)) continue;
                    out.add(new String[]{n, tag(b, "prefix"), tag(b, "voiceType"), tag(b, "bodyTypeDefault")});
                }
            } catch (Exception e) { System.out.println("voice styles not read: " + f + ": " + e); }
        }
        voices = out;
        System.out.println("voices: " + out.size());
        return out;
    }

    Mesh modelFile(String gamePath) {
        String rel = gamePath.replace((char) 92, '/');
        if (rel.indexOf(':') >= 0) rel = rel.substring(rel.indexOf(':') + 1);      // "x:skinned/..." names the format as well
        int full = rel.toLowerCase(Locale.ROOT).indexOf("models_x/");
        rel = full >= 0 ? rel.substring(full) : "models_X/" + rel;
        if (rel.matches("(?i).*[.](x|fbx)$")) rel = rel.substring(0, rel.lastIndexOf('.'));
        for (String ext : new String[]{".x", ".X", ".fbx"}) {
            if (!Files.isRegularFile(Mods.over(media, rel + ext))) continue;
            try { return mesh(rel + ext); }
            catch (Exception e) { System.out.println("model not read: " + rel + ": " + e); return null; }
        }
        System.out.println("no model file: " + rel);
        return null;
    }

    /** Meshes whose texture V runs the other way (some glTF exports): read with V flipped. */
    static final java.util.Set<String> flipV = java.util.concurrent.ConcurrentHashMap.newKeySet();
    Mesh mesh(String file) throws Exception {
        Mesh cached = meshCache.get(file);
        if (cached != null) return cached;
        Mesh made = readMesh(file);
        meshCache.put(file, made);
        return made;
    }

    private Mesh readMesh(String file) throws Exception {
        Path p = Mods.over(media, file);
        if (!Files.isRegularFile(p)) throw new IllegalStateException("missing " + p);
        AiScene sc = Jassimp.importFile(p.toString(), STEPS);
        boolean flip = flipV.contains(file);
        Mesh out = new Mesh();
        out.root = tree(sc.getSceneRoot(W), null);
        List<String> bones = new ArrayList<>();
        List<Matrix4f> offs = new ArrayList<>();
        int totalV = 0, totalI = 0;
        for (AiMesh m : sc.getMeshes()) { totalV += m.getNumVertices(); totalI += m.getNumFaces() * 3; }
        FloatBuffer vb = BufferUtils.createFloatBuffer(totalV * 16);
        IntBuffer ib = BufferUtils.createIntBuffer(totalI);
        out.bindPos = new float[totalV * 3];
        out.boneIdx = new int[totalV][4]; out.boneW = new float[totalV][4];
        float[] uvAll = new float[totalV * 2];
        int base = 0;
        for (AiMesh m : sc.getMeshes()) {
            int n = m.getNumVertices();
            int[][] bi = new int[n][4]; float[][] bw = new float[n][4];
            for (AiBone b : m.getBones()) {
                int id = bones.indexOf(b.getName());
                if (id < 0) { id = bones.size(); bones.add(b.getName()); offs.add(mat((AiMatrix4f) b.getOffsetMatrix(W))); }
                for (AiBoneWeight w : b.getBoneWeights()) {
                    int v = w.getVertexId();
                    for (int s = 0; s < 4; s++) if (bw[v][s] == 0f) { bw[v][s] = w.getWeight(); bi[v][s] = id; break; }
                }
            }
            FloatBuffer P = m.getPositionBuffer(), N = m.hasNormals() ? m.getNormalBuffer() : null, T = m.hasTexCoords(0) ? m.getTexCoordBuffer(0) : null;
            int nc = T == null ? 2 : m.getNumUVComponents(0);
            for (int v = 0; v < n; v++) {
                float px = P.get(v * 3), py = P.get(v * 3 + 1), pz = P.get(v * 3 + 2);
                out.bindPos[(base + v) * 3] = px; out.bindPos[(base + v) * 3 + 1] = py; out.bindPos[(base + v) * 3 + 2] = pz;
                out.boneIdx[base + v] = bi[v]; out.boneW[base + v] = bw[v];
                vb.put(px).put(py).put(pz);
                if (N != null) vb.put(N.get(v * 3)).put(N.get(v * 3 + 1)).put(N.get(v * 3 + 2)); else vb.put(0).put(1).put(0);
                if (T != null) vb.put(T.get(v * nc)).put(flip ? 1f - T.get(v * nc + 1) : T.get(v * nc + 1)); else vb.put(0).put(0);
                uvAll[(base + v) * 2] = T != null ? T.get(v * nc) : 0f; uvAll[(base + v) * 2 + 1] = T != null ? (flip ? 1f - T.get(v * nc + 1) : T.get(v * nc + 1)) : 0f;
                vb.put(bi[v][0]).put(bi[v][1]).put(bi[v][2]).put(bi[v][3]);
                vb.put(bw[v][0]).put(bw[v][1]).put(bw[v][2]).put(bw[v][3]);
            }
            IntBuffer F = m.getIndexBuffer();
            for (int i = 0; i < m.getNumFaces() * 3; i++) ib.put(base + F.get(i));
            base += n;
        }
        vb.flip(); ib.flip();
        out.uv = uvAll; out.idx = new int[ib.limit()]; ib.get(out.idx); ib.rewind();
        out.bones = bones.toArray(new String[0]);
        out.offsets = offs.toArray(new Matrix4f[0]);
        out.count = ib.limit();
        out.vao = glGenVertexArrays();
        glBindVertexArray(out.vao);
        int vbo = glGenBuffers(), ebo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        glBufferData(GL_ARRAY_BUFFER, vb, GL_STATIC_DRAW);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, ib, GL_STATIC_DRAW);
        int st = 16 * 4;
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, st, 0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, st, 12);
        glEnableVertexAttribArray(2); glVertexAttribPointer(2, 2, GL_FLOAT, false, st, 24);
        glEnableVertexAttribArray(3); glVertexAttribPointer(3, 4, GL_FLOAT, false, st, 32);
        glEnableVertexAttribArray(4); glVertexAttribPointer(4, 4, GL_FLOAT, false, st, 48);
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        return out;
    }

    Clip clip(String file, boolean loop) throws Exception {
        AiScene sc = Jassimp.importFile(Mods.over(media, file).toString());
        AiAnimation a = sc.getAnimations().get(0);
        Clip c = new Clip();
        c.name = file;
        c.duration = a.getDuration();
        c.tps = a.getTicksPerSecond() > 0 ? a.getTicksPerSecond() : 30;
        c.loop = loop;
        c.rotOnly = !file.toLowerCase(Locale.ROOT).endsWith(".x");
        // the clip's own skeleton at rest, to retarget its rotations onto Cairn's
        Map<String, Quaternionf> srcRest = new HashMap<>();
        for (String pre : worldRetarget) if (c.rotOnly && file.startsWith(pre)) c.world = true;
        List<String> sn = new ArrayList<>(); List<Integer> sp = new ArrayList<>(); List<Quaternionf> sl = new ArrayList<>();
        if (c.rotOnly) try {
            java.util.ArrayDeque<AiNode> todo = new java.util.ArrayDeque<>();
            java.util.ArrayDeque<Integer> parents = new java.util.ArrayDeque<>();
            todo.add(sc.getSceneRoot(W)); parents.add(-1);
            while (!todo.isEmpty()) {
                AiNode nd = todo.pop(); int par = parents.pop();
                Quaternionf r = mat((AiMatrix4f) nd.getTransform(W)).getNormalizedRotation(new Quaternionf());
                srcRest.put(nd.getName(), r);
                int me = sn.size(); sn.add(nd.getName()); sp.add(par); sl.add(r);
                for (AiNode kid : nd.getChildren()) { todo.add(kid); parents.add(me); }
            }
        } catch (Exception e) { System.out.println("clip skeleton not read: " + file + ": " + e); }
        if (c.world && !sn.isEmpty()) {
            int n = sn.size();
            c.srcName = sn.toArray(new String[0]); c.srcParent = new int[n]; c.srcLocal = sl.toArray(new Quaternionf[0]); c.srcRestG = new Quaternionf[n];
            for (int i = 0; i < n; i++) {
                c.srcParent[i] = sp.get(i);
                c.srcRestG[i] = c.srcParent[i] < 0 ? new Quaternionf(c.srcLocal[i]) : new Quaternionf(c.srcRestG[c.srcParent[i]]).mul(c.srcLocal[i]);
                c.srcByName.put(c.srcName[i], i);      // the deepest of two with one name is the animated bone (a rig's Bip01 under an armature Bip01)
            }
        }
        for (AiNodeAnim n : a.getChannels()) {
            Channel k = new Channel();
            int np = n.getNumPosKeys(), nr = n.getNumRotKeys();
            k.tp = new double[np]; k.pos = new float[np * 3];
            for (int i = 0; i < np; i++) { k.tp[i] = n.getPosKeyTime(i); k.pos[i * 3] = n.getPosKeyX(i); k.pos[i * 3 + 1] = n.getPosKeyY(i); k.pos[i * 3 + 2] = n.getPosKeyZ(i); }
            k.tr = new double[nr]; k.rot = new float[nr * 4];
            for (int i = 0; i < nr; i++) { k.tr[i] = n.getRotKeyTime(i); k.rot[i * 4] = n.getRotKeyX(i); k.rot[i * 4 + 1] = n.getRotKeyY(i); k.rot[i * 4 + 2] = n.getRotKeyZ(i); k.rot[i * 4 + 3] = n.getRotKeyW(i); }
            k.rest = srcRest.get(n.getNodeName());
            c.ch.put(n.getNodeName(), k);
        }
        c.frames = Math.max(2, (int) Math.ceil(c.seconds() * 30f));
        return c;
    }

    // ---------------------------------------------------------------- posing
    private static int key(double[] t, double time) {
        int i = 0;
        while (i < t.length - 2 && t[i + 1] <= time) i++;
        return i;
    }

    private void pose(Node n, Clip c, double tick, Matrix4f parent, Map<String, Matrix4f> out) {
        Matrix4f local = new Matrix4f(n.local);
        Channel k = c == null ? null : c.ch.get(n.name);
        if (k != null && k.tr.length > 0) {
            Vector3f p = n.local.getTranslation(new Vector3f());     // no position keys: the bone keeps its own length
            if (c.rotOnly) { /* rest length from the skeleton */ }
            else if (k.tp.length == 1) p.set(k.pos[0], k.pos[1], k.pos[2]);
            else if (k.tp.length > 1) {
                int i = key(k.tp, tick);
                float f = (float) Math.max(0, Math.min(1, (tick - k.tp[i]) / Math.max(1e-6, k.tp[i + 1] - k.tp[i])));
                p.set(k.pos[i * 3], k.pos[i * 3 + 1], k.pos[i * 3 + 2]).lerp(new Vector3f(k.pos[i * 3 + 3], k.pos[i * 3 + 4], k.pos[i * 3 + 5]), f);
            }
            Quaternionf q;
            if (k.tr.length == 1) q = new Quaternionf(k.rot[0], k.rot[1], k.rot[2], k.rot[3]);
            else {
                int i = key(k.tr, tick);
                float f = (float) Math.max(0, Math.min(1, (tick - k.tr[i]) / Math.max(1e-6, k.tr[i + 1] - k.tr[i])));
                q = new Quaternionf(k.rot[i * 4], k.rot[i * 4 + 1], k.rot[i * 4 + 2], k.rot[i * 4 + 3]).slerp(new Quaternionf(k.rot[i * 4 + 4], k.rot[i * 4 + 5], k.rot[i * 4 + 6], k.rot[i * 4 + 7]), f);
            }
            if (c.world && c.srcByName.containsKey(n.name)) {
                // world-space retarget: the clip's whole-body turn for this bone, onto Cairn's rest pose
                Quaternionf[] g = srcNow(c, tick);
                int si = c.srcByName.get(n.name);
                Quaternionf C = toMesh(c, n);
                Quaternionf want = new Quaternionf(C).mul(g[si]).mul(new Quaternionf(c.srcRestG[si]).invert()).mul(new Quaternionf(C).invert()).mul(restG(n).get(n.name));
                // a rider's legs: the thighs swung out so the knees clear the horse's barrel (measured in Blender:
                // the clip puts the knees 0.19 m out, the barrel is 0.22-0.26 m)
                if (worldLegSpread != 0f && n.name.endsWith("_Thigh")) {
                    Node calf = null;
                    for (Node kid : n.kids) if (kid.name.contains("Calf")) calf = kid;
                    if (calf != null) {
                        Vector3f along = new Quaternionf(want).transform(calf.local.getTranslation(new Vector3f())).normalize();
                        Vector3f side = parent.getNormalizedRotation(new Quaternionf()).transform(n.local.getTranslation(new Vector3f()));
                        side.sub(new Vector3f(along).mul(side.dot(along)));
                        if (side.lengthSquared() > 1e-10f) {
                            Vector3f axis = new Vector3f(along).cross(side).normalize();
                            want = new Quaternionf().rotateAxis(worldLegSpread, axis).mul(want);
                        }
                    }
                }
                q = parent.getNormalizedRotation(new Quaternionf()).invert().mul(want);
            }
            // retarget: how far the clip turns the bone from ITS rest pose, applied to Cairn's rest pose
            else if (c.rotOnly && k.rest != null) {
                Quaternionf mine = n.local.getNormalizedRotation(new Quaternionf());
                q = mine.mul(new Quaternionf(k.rest).invert().mul(q));
            }
            // characters are moved by the game, not by the animation: the root stays where it is
            if (n.name.equalsIgnoreCase("Translation_Data")) p.set(0, 0, 0);
            if (n.name.equalsIgnoreCase("Bip01")) { p.x = 0; p.z = 0; }
            local.identity().translate(p).rotate(q);
        }
        Matrix4f g = new Matrix4f(parent).mul(local);
        out.put(n.name, g);
        for (Node kid : n.kids) pose(kid, c, tick, g, out);
    }

    /** The clip's bones' whole-body rotations at this tick (its own skeleton). */
    private static Quaternionf[] srcNow(Clip c, double tick) {
        if (tick == c.gTick && c.gNow != null) return c.gNow;
        int n = c.srcName.length;
        Quaternionf[] g = new Quaternionf[n];
        for (int i = 0; i < n; i++) {
            Quaternionf local = c.srcLocal[i];
            Channel k = c.srcByName.get(c.srcName[i]) == i ? c.ch.get(c.srcName[i]) : null;
            if (k != null && k.tr.length > 0) {
                if (k.tr.length == 1) local = new Quaternionf(k.rot[0], k.rot[1], k.rot[2], k.rot[3]);
                else {
                    int a = key(k.tr, tick);
                    float f = (float) Math.max(0, Math.min(1, (tick - k.tr[a]) / Math.max(1e-6, k.tr[a + 1] - k.tr[a])));
                    local = new Quaternionf(k.rot[a * 4], k.rot[a * 4 + 1], k.rot[a * 4 + 2], k.rot[a * 4 + 3]).slerp(new Quaternionf(k.rot[a * 4 + 4], k.rot[a * 4 + 5], k.rot[a * 4 + 6], k.rot[a * 4 + 7]), f);
                }
            }
            g[i] = c.srcParent[i] < 0 ? new Quaternionf(local) : new Quaternionf(g[c.srcParent[i]]).mul(local);
        }
        c.gTick = tick; c.gNow = g;
        return g;
    }
    /** Cairn's skeleton at rest: each bone's whole-body rotation, for the mesh this node belongs to. */
    private static final Map<Node, Map<String, Quaternionf>> restByRoot = new HashMap<>();
    private static Map<String, Quaternionf> restG(Node n) {
        Node root = n; while (root.parent != null) root = root.parent;
        return restByRoot.computeIfAbsent(root, r -> { Map<String, Quaternionf> m = new HashMap<>(); fillRest(r, new Quaternionf(), m); return m; });
    }
    private static void fillRest(Node n, Quaternionf parent, Map<String, Quaternionf> out) {
        Quaternionf g = new Quaternionf(parent).mul(n.local.getNormalizedRotation(new Quaternionf()));
        out.put(n.name, g);
        for (Node k : n.kids) fillRest(k, g, out);
    }
    /** The turn from the clip's world to Cairn's: lines up the two pelvises at rest. */
    private static Quaternionf toMesh(Clip c, Node n) {
        Node root = n; while (root.parent != null) root = root.parent;
        final Node r0 = root;
        Map<String, Quaternionf> rest = restG(n);
        for (Map.Entry<Mesh, Quaternionf> e : c.toMesh.entrySet()) if (e.getKey().root == r0) return e.getValue();
        Quaternionf C = new Quaternionf();
        Integer si = c.srcByName.get("Bip01_Pelvis");
        Quaternionf dst = rest.get("Bip01_Pelvis");
        if (si != null && dst != null) C = new Quaternionf(dst).mul(new Quaternionf(c.srcRestG[si]).invert());
        Mesh holder = new Mesh(); holder.root = r0;
        c.toMesh.put(holder, C);
        return C;
    }

    // ---------------------------------------------------------------- moving between clips
    /** One person's place in their animation: what's playing, what it's fading from, how fast their feet are really going. */
    static final class Anim {
        Clip cur, prev; float t, prevT, w, speed, hold; float lastX = Float.NaN, lastZ; Clip held;
    }
    private Clip fromClip; private float fromT, fromW;
    /** What the next draw fades from. */
    void use(Anim a) { fromClip = a != null && a.w > 0f ? a.prev : null; fromT = a == null ? 0f : a.prevT; fromW = a == null ? 0f : a.w; }
    /** Moves an animation on. A new clip fades in; walking into running keeps the feet in step. */
    static void step(Anim a, Clip want, float dt, float rate, float fade) {
        if (a.cur != want) {
            if (a.cur != null) {
                a.prev = a.cur; a.prevT = a.t; a.w = 1f;
                boolean bothLoop = a.cur.loop && want.loop && a.cur.seconds() > 0f;
                a.t = bothLoop ? (a.t % a.cur.seconds()) / a.cur.seconds() * want.seconds() : 0f;
            }
            a.cur = want;
        }
        a.t += dt * rate;
        if (a.prev != null) a.prevT += dt;
        a.w = Math.max(0f, a.w - dt / Math.max(0.01f, fade));
    }
    /** How far above the ground a pose holds a body: lying-down clips don't all end at floor level. */
    float poseLift(Mesh body, Clip c, float time) {
        float sec = c.seconds();
        float t = sec <= 0 ? 0 : c.loop ? (time % sec) : Math.min(time, sec - 1e-3f);
        int frame = Math.min(c.frames - 1, (int) (t / Math.max(1e-3f, sec) * (c.frames - 1)));
        float low = 1e9f;
        for (String b : new String[]{"Bip01_Pelvis", "Bip01_Spine1", "Bip01_Head", "Bip01_L_Foot", "Bip01_R_Foot", "Bip01_L_Hand", "Bip01_R_Hand"}) low = Math.min(low, boneMatrix(body, c, frame, b).getTranslation(new Vector3f()).y);
        return footY + low * unit - 0.07f;
    }
    /** How fast a clip's planted foot slides back, in tiles a second: the speed its feet are drawn for. */
    float groundSpeed(Mesh body, Clip c) {
        if (c.ground > 0f) return c.ground;
        float best = 0f;
        for (String foot : new String[]{"Bip01_L_Foot", "Bip01_R_Foot"}) {
            float[] xs = new float[c.frames], ys = new float[c.frames], zs = new float[c.frames];
            float lo = 1e9f, hi = -1e9f;
            for (int f = 0; f < c.frames; f++) {
                Vector3f p = boneMatrix(body, c, f, foot).getTranslation(new Vector3f());
                xs[f] = p.x; ys[f] = p.y; zs[f] = p.z;
                lo = Math.min(lo, p.y); hi = Math.max(hi, p.y);
            }
            float sum = 0f; int n = 0;
            float cut = lo + (hi - lo) * 0.2f, dtf = c.seconds() / Math.max(1, c.frames - 1);
            for (int f = 1; f < c.frames; f++) if (ys[f] < cut && ys[f - 1] < cut) { sum += (float) Math.hypot(xs[f] - xs[f - 1], zs[f] - zs[f - 1]) / dtf; n++; }
            if (n > 0) best = Math.max(best, sum / n * unit);
        }
        c.ground = best > 0.05f ? best : 1f;
        return c.ground;
    }
    private float[] bufA = new float[MAX_BONES * 16], bufB = new float[MAX_BONES * 16];
    private float[] sampled(Mesh m, Clip c, float time, float[] buf) {
        float sec = c.seconds();
        float t = sec <= 0 ? 0 : c.loop ? (time % sec) : Math.min(time, sec - 1e-3f);
        if (t < 0f) t = 0f;
        float f = t / Math.max(1e-3f, sec) * (c.frames - 1);
        int a = Math.min(c.frames - 1, (int) f), b = Math.min(c.frames - 1, a + 1);
        float k = f - a;
        float[] pa = palette(m, c, a), pb = palette(m, c, b);
        int n = Math.min(pa.length, buf.length);
        for (int i = 0; i < n; i++) buf[i] = pa[i] + (pb[i] - pa[i]) * k;
        return buf;
    }
    /** The bones for this instant: between baked frames, and part way between two clips while one fades into another. */
    float[] skin(Mesh m, Clip c, float time) {
        sampled(m, c, time, bufA);
        if (fromClip != null && fromW > 0f) {
            sampled(m, fromClip, fromT, bufB);
            float w = fromW * fromW * (3f - 2f * fromW);
            int n = Math.min(m.bones.length * 16, bufA.length);
            for (int i = 0; i < n; i++) bufA[i] += (bufB[i] - bufA[i]) * w;
        }
        return bufA;
    }
    private Matrix4f boneSampled(Mesh root, Clip c, float time, String bone, float[] oa, float[] ob) {
        float sec = c.seconds();
        float t = sec <= 0 ? 0 : c.loop ? (time % sec) : Math.min(time, sec - 1e-3f);
        if (t < 0f) t = 0f;
        float f = t / Math.max(1e-3f, sec) * (c.frames - 1);
        int a = Math.min(c.frames - 1, (int) f), b = Math.min(c.frames - 1, a + 1);
        float k = f - a;
        boneMatrix(root, c, a, bone).get(oa); boneMatrix(root, c, b, bone).get(ob);
        for (int i = 0; i < 16; i++) oa[i] += (ob[i] - oa[i]) * k;
        return new Matrix4f().set(oa);
    }
    /** Where an attached thing's bone is this instant, so hats and glasses stay on the head through every fade. */
    /** A bone's matrix in the body's own space for this moment of one clip (no fading from another). */
    Matrix4f boneOf(Mesh root, Clip c, float time, String bone) { return boneSampled(root, c, time, bone, new float[16], new float[16]); }
    Matrix4f boneNow(Mesh root, Clip c, float time, String bone) {
        float[] oa = new float[16], ob = new float[16];
        Matrix4f m = boneSampled(root, c, time, bone, oa, ob);
        if (fromClip != null && fromW > 0f) {
            float[] pa = new float[16], pb = new float[16];
            float[] from = new float[16];
            boneSampled(root, fromClip, fromT, bone, pa, pb).get(from);
            float[] now = new float[16];
            m.get(now);
            float w = fromW * fromW * (3f - 2f * fromW);
            for (int i = 0; i < 16; i++) now[i] += (from[i] - now[i]) * w;
            m.set(now);
        }
        return m;
    }

    float[] palette(Mesh m, Clip c, int frame) {
        float[][] f = c.baked.computeIfAbsent(m, x -> new float[c.frames][]);
        if (f[frame] != null) return f[frame];
        Map<String, Matrix4f> g = new HashMap<>();
        pose(m.root, c, c.duration * frame / Math.max(1, c.frames - 1), new Matrix4f(), g);
        Matrix4f rootInv = new Matrix4f(m.root.local).invert();
        float[] out = new float[m.bones.length * 16];
        Matrix4f tmp = new Matrix4f();
        for (int b = 0; b < m.bones.length; b++) {
            Matrix4f gb = g.get(m.bones[b]);
            if (gb == null) gb = new Matrix4f();
            tmp.set(rootInv).mul(gb).mul(m.offsets[b]).get(out, b * 16);
        }
        f[frame] = out;
        return out;
    }

    private final Map<String, Matrix4f> boneCache = new HashMap<>();
    Matrix4f boneMatrix(Mesh root, Clip c, int frame, String bone) {
        String key = c.name + "|" + frame + "|" + bone + "|" + System.identityHashCode(root);
        Matrix4f m = boneCache.get(key);
        if (m != null) return m;
        Map<String, Matrix4f> g = new HashMap<>();
        pose(root.root, c, c.duration * frame / Math.max(1, c.frames - 1), new Matrix4f(), g);
        Matrix4f gb = g.get(bone);
        m = new Matrix4f(root.root.local).invert().mul(gb == null ? new Matrix4f() : gb);
        boneCache.put(key, m);
        return m;
    }

    /** Where a skinned mesh's corners are in a clip's first frame: min x,y,z then max x,y,z. */
    float[] posedBounds(Mesh body, Clip c) {
        float[] pal = palette(body, c, 0);
        float[] b = {1e9f, 1e9f, 1e9f, -1e9f, -1e9f, -1e9f};
        org.joml.Vector4f v = new org.joml.Vector4f();
        Matrix4f[] bones = new Matrix4f[body.bones.length];
        for (int i = 0; i < bones.length; i++) bones[i] = new Matrix4f().set(java.util.Arrays.copyOfRange(pal, i * 16, i * 16 + 16));
        for (int i = 0; i < body.boneIdx.length; i++) {
            float x = 0, y = 0, z = 0;
            for (int s = 0; s < 4; s++) {
                float w = body.boneW[i][s];
                if (w == 0f) continue;
                v.set(body.bindPos[i * 3], body.bindPos[i * 3 + 1], body.bindPos[i * 3 + 2], 1f).mul(bones[body.boneIdx[i][s]]);
                x += v.x * w; y += v.y * w; z += v.z * w;
            }
            b[0] = Math.min(b[0], x); b[1] = Math.min(b[1], y); b[2] = Math.min(b[2], z);
            b[3] = Math.max(b[3], x); b[4] = Math.max(b[4], y); b[5] = Math.max(b[5], z);
        }
        return b;
    }
    /** The height of the body in a clip's first frame sets the scale. */
    void measure(Mesh body, Clip c) {
        float[] pal = palette(body, c, 0);
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        org.joml.Vector4f v = new org.joml.Vector4f();
        float xMin = 1e9f, xMax = -1e9f, zMin = 1e9f, zMax = -1e9f;
        Matrix4f[] bones = new Matrix4f[body.bones.length];
        for (int i = 0; i < bones.length; i++) bones[i] = new Matrix4f().set(java.util.Arrays.copyOfRange(pal, i * 16, i * 16 + 16));
        for (int i = 0; i < body.boneIdx.length; i += 3) {
            float x = 0, y = 0, z = 0;
            for (int s = 0; s < 4; s++) {
                float w = body.boneW[i][s];
                if (w == 0f) continue;
                v.set(body.bindPos[i * 3], body.bindPos[i * 3 + 1], body.bindPos[i * 3 + 2], 1f).mul(bones[body.boneIdx[i][s]]);
                x += v.x * w; y += v.y * w; z += v.z * w;
            }
            min = Math.min(min, y); max = Math.max(max, y);
            xMin = Math.min(xMin, x); xMax = Math.max(xMax, x); zMin = Math.min(zMin, z); zMax = Math.max(zMax, z);
        }
        unit = TARGET_HEIGHT / Math.max(1e-4f, max - min);
        footY = -min * unit;
        System.out.printf("character: y %.2f..%.2f, x %.2f..%.2f, z %.2f..%.2f, %d bones, scale %.4f%n", min, max, xMin, xMax, zMin, zMax, body.bones.length, unit);
    }
    float footY;
    /** For models made lying down (animals are built with z up): turned upright when drawn. */
    float tiltX;
    /** A sideways lean (a horse and its rider into a turn), radians. */
    float tiltZ;

    int texture(String relative) throws Exception {
        Integer t = textures.get(relative);
        if (t != null) return t;
        Path p = Mods.over(media, "textures/" + relative + ".png");
        if (!Files.isRegularFile(p)) { System.out.println("no texture " + relative); textures.put(relative, 0); return 0; }
        BufferedImage img = ImageIO.read(p.toFile());
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        for (int c : px) buf.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
        buf.flip();
        int gl = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gl);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        glBindTexture(GL_TEXTURE_2D, 0);
        textures.put(relative, gl);
        return gl;
    }

    void shader() {
        String vs = """
            #version 330 core
            layout(location=0) in vec3 aPos;
            layout(location=1) in vec3 aNormal;
            layout(location=2) in vec2 aUv;
            layout(location=3) in vec4 aBone;
            layout(location=4) in vec4 aWeight;
            uniform mat4 uVP, uModel;
            uniform mat4 uBones[%d];
            uniform float uGrow;
            out vec3 vN; out vec2 vUv; out float vKeep; out vec3 vW;
            void main() {
                mat4 s = uBones[int(aBone.x)] * aWeight.x + uBones[int(aBone.y)] * aWeight.y + uBones[int(aBone.z)] * aWeight.z + uBones[int(aBone.w)] * aWeight.w;
                float sum = aWeight.x + aWeight.y + aWeight.z + aWeight.w;
                if (sum < 0.001) s = mat4(1.0);
                vKeep = length(s[0].xyz);
                vec4 p = s * vec4(aPos, 1.0);
                p.xyz += normalize(mat3(s) * aNormal + vec3(1e-5)) * uGrow;   // clothes sit just outside what's under them
                vN = mat3(uModel) * mat3(s) * aNormal;
                vUv = vec2(aUv.x, 1.0 - aUv.y);   // the loader flips texture rows; our textures are stored top row first
                vW = (uModel * p).xyz;
                gl_Position = uVP * uModel * p;
            }""".formatted(MAX_BONES);
        String fs = """
            #version 330 core
            in vec3 vN; in vec2 vUv; in float vKeep; in vec3 vW;
            uniform vec3 uEye;
            uniform float uShine, uCut;
            uniform sampler2D uTex;
            uniform float uFold, uGhost, uGlassOnly;
            uniform vec3 uSun, uAmbient, uTint;
            uniform float uOverlay;
            out vec4 color;
            void main() {
                if (vKeep < uFold) discard;      // what's folded away leaves no threads behind
                if (uCut > 0.0 && distance(vW, uEye) < uCut) discard;
                vec4 t = texture(uTex, vUv);
                if (t.a < (uOverlay > 0.5 ? 0.02 : 0.35)) discard;
                if (uGlassOnly > 0.5 && t.a > 0.6) discard;
                if (uGhost > 0.5) { color = vec4(0.95, 0.72, 0.38, 0.4); return; }
                float d = max(dot(normalize(vN), uSun), 0.0);
                // Cairn's picture is linear until its final step, like the world's textures
                vec3 lit = pow(t.rgb, vec3(2.2)) * uTint * uAmbient * (0.55 + 0.75 * d);
                if (uShine > 0.001) {
                    // metal and varnish: a hard glint from the sun, a soft sheen from the sky
                    vec3 V = normalize(uEye - vW), N = normalize(vN);
                    if (dot(N, V) < 0.0) N = -N;
                    float dd = max(dot(N, uSun), 0.0);
                    lit = pow(t.rgb, vec3(2.2)) * uTint * uAmbient * (0.5 + 0.8 * dd);
                    vec3 H = normalize(uSun + V);
                    float spec = pow(max(dot(N, H), 0.0), 60.0) * 1.6 + pow(max(dot(N, H), 0.0), 12.0) * 0.14;
                    float rim = pow(1.0 - max(dot(N, V), 0.0), 3.0) * 0.22;
                    float up = 0.5 + 0.5 * N.y;
                    lit += (vec3(1.0, 0.97, 0.92) * spec + uAmbient * vec3(0.72, 0.82, 0.95) * (rim + up * 0.05)) * uShine;
                }
                color = vec4(lit, uOverlay > 0.5 ? t.a : 1.0);
            }""";
        int v = glCreateShader(GL_VERTEX_SHADER), f = glCreateShader(GL_FRAGMENT_SHADER);
        glShaderSource(v, vs); glCompileShader(v);
        if (glGetShaderi(v, GL_COMPILE_STATUS) == 0) throw new IllegalStateException(glGetShaderInfoLog(v));
        glShaderSource(f, fs); glCompileShader(f);
        if (glGetShaderi(f, GL_COMPILE_STATUS) == 0) throw new IllegalStateException(glGetShaderInfoLog(f));
        program = glCreateProgram();
        glAttachShader(program, v); glAttachShader(program, f); glLinkProgram(program);
        if (glGetProgrami(program, GL_LINK_STATUS) == 0) throw new IllegalStateException(glGetProgramInfoLog(program));
        uVP = glGetUniformLocation(program, "uVP"); uModel = glGetUniformLocation(program, "uModel"); uBones = glGetUniformLocation(program, "uBones");
        uTex = glGetUniformLocation(program, "uTex"); uSun = glGetUniformLocation(program, "uSun"); uAmbient = glGetUniformLocation(program, "uAmbient");
        uTint = glGetUniformLocation(program, "uTint"); uOverlay = glGetUniformLocation(program, "uOverlay"); uFold = glGetUniformLocation(program, "uFold"); uCut = glGetUniformLocation(program, "uCut"); uEye = glGetUniformLocation(program, "uEye"); uShine = glGetUniformLocation(program, "uShine"); uGhost = glGetUniformLocation(program, "uGhost"); uGlassOnly = glGetUniformLocation(program, "uGlassOnly"); uGrow = glGetUniformLocation(program, "uGrow");
    }

    // ---------------------------------------------------------------- drawing, inside Cairn's model window
    private final FloatBuffer m16 = BufferUtils.createFloatBuffer(16);
    /** A buffer for what's sent to the GPU every frame (effect lines, glass), kept and grown, never made anew. */
    private FloatBuffer stream;
    private FloatBuffer streamBuf(int floats) {
        if (stream == null || stream.capacity() < floats) stream = BufferUtils.createFloatBuffer(Math.max(floats * 2, 4096));
        stream.clear();
        return stream;
    }
    private final FloatBuffer bonesBuf = BufferUtils.createFloatBuffer(MAX_BONES * 16);

    /** Like beginDraw, into whatever is bound now (the menu), with this camera: for the character creator's preview. */
    void beginPreview(Matrix4f vp, Vector3f eye) {
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDepthMask(true);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        glUseProgram(program);
        m16.clear(); vp.get(m16);
        glUniformMatrix4fv(uVP, false, m16);
        glUniform3f(uSun, 0.4f, 0.8f, 0.45f);
        glUniform3f(uAmbient, 0.85f, 0.83f, 0.8f);
        glUniform1i(uTex, 0);
        glUniform1f(uFold, -1f);
        glUniform1f(uShine, 0f); glUniform1f(uCut, -1f);
        glUniform3f(uEye, eye.x, eye.y, eye.z);
        glActiveTexture(GL_TEXTURE0);
    }

    void beginDraw(float sx, float sy, float sz, float ar, float ag, float ab) {
        glBindFramebuffer(GL_FRAMEBUFFER, ModelPass.fbo);
        glViewport(0, 0, ModelPass.width, ModelPass.height);
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDepthMask(true);
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        glUseProgram(program);
        Matrix4f vp = new Matrix4f(ModelPass.proj).mul(ModelPass.view);
        m16.clear(); vp.get(m16);
        glUniformMatrix4fv(uVP, false, m16);
        glUniform3f(uSun, sx, sy, sz);
        glUniform3f(uAmbient, ar, ag, ab);
        glUniform1i(uTex, 0);
        glUniform1f(uFold, -1f);
        glUniform1f(uShine, 0f); glUniform1f(uCut, -1f);
        { Vector3f eye = new Matrix4f(ModelPass.view).invert().getTranslation(new Vector3f()); glUniform3f(uEye, eye.x, eye.y, eye.z); }
        glActiveTexture(GL_TEXTURE0);
    }

    static final int BODY = 1, ARMS = 2;
    private static boolean armBone(String b) { return b.contains("Clavicle") || b.contains("UpperArm") || b.contains("Forearm") || b.contains("_Hand") || b.contains("Finger") || b.contains("Prop"); }
    private static boolean headBone(String b) { return b.contains("Head") || b.contains("Neck"); }
    private final Map<String, float[]> partCache = new HashMap<>();

    /** A pose with some of the body folded away to a point: no head in your own eyes, no arms twice. */
    private static final float[] STILL = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    private float[] partPalette(Mesh m, Clip c, int frame, int part) {
        String key = System.identityHashCode(m) + "|" + c.name + "|" + frame + "|" + part;
        float[] out = partCache.get(key);
        if (out != null) return out;
        Map<String, Matrix4f> g = new HashMap<>();
        pose(m.root, c, c.duration * frame / Math.max(1, c.frames - 1), new Matrix4f(), g);
        Matrix4f rootInv = new Matrix4f(m.root.local).invert();
        Matrix4f anchor = g.get("Bip01_Spine1");
        Vector3f at = anchor == null ? new Vector3f() : anchor.getTranslation(new Vector3f());
        Matrix4f fold = new Matrix4f().translate(at).scale(0f);
        out = new float[m.bones.length * 16];
        Matrix4f tmp = new Matrix4f();
        for (int b = 0; b < m.bones.length; b++) {
            String name = m.bones[b];
            boolean keep = part == ARMS ? armBone(name) && !name.contains("Clavicle") && !name.contains("UpperArm") : !armBone(name) && !headBone(name);
            Matrix4f gb = g.get(name);
            if (gb == null) gb = new Matrix4f();
            if (keep) tmp.set(rootInv).mul(gb).mul(m.offsets[b]).get(out, b * 16);
            else if (part == ARMS && name.contains("UpperArm") && g.get(name.replace("UpperArm", "Forearm")) != null) tmp.set(rootInv).mul(new Matrix4f().translate(g.get(name.replace("UpperArm", "Forearm")).getTranslation(new Vector3f())).scale(0f)).get(out, b * 16);
            else tmp.set(rootInv).mul(fold).get(out, b * 16);
        }
        partCache.put(key, out);
        return out;
    }

    /** A car's picture: the shell over its paint, with the mask's glass parts see-through. */
    int carTexture(String shellRel, String paintRel, String maskRel, float[] paint, float body) throws Exception {
        java.awt.image.BufferedImage shell = javax.imageio.ImageIO.read(Mods.over(media, "textures/" + shellRel + ".png").toFile());
        java.nio.file.Path pp = Mods.over(media, "textures/" + paintRel + ".png"), mp = Mods.over(media, "textures/" + maskRel + ".png");
        java.awt.image.BufferedImage look = Files.isRegularFile(pp) ? javax.imageio.ImageIO.read(pp.toFile()) : null;
        java.awt.image.BufferedImage mask = Files.isRegularFile(mp) ? javax.imageio.ImageIO.read(mp.toFile()) : null;
        int w = shell.getWidth(), h = shell.getHeight(), glassCount = 0;
        ByteBuffer buf = BufferUtils.createByteBuffer(w * h * 4);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int c = shell.getRGB(x, y);
            int r, g, b, a = 255;
            if ((c >>> 24) > 128) { r = c >> 16 & 255; g = c >> 8 & 255; b = c & 255; }
            else {
                float shade = 0.85f;
                if (look != null && look.getWidth() == w && look.getHeight() == h) { int l = look.getRGB(x, y); shade = Math.max(l >> 16 & 255, Math.max(l >> 8 & 255, l & 255)) / 150f; }
                r = (int) Math.min(255f, (float) Math.pow(paint[0], 1 / 2.2) * shade * 255f); g = (int) Math.min(255f, (float) Math.pow(paint[1], 1 / 2.2) * shade * 255f); b = (int) Math.min(255f, (float) Math.pow(paint[2], 1 / 2.2) * shade * 255f);
            }
            if (mask != null && mask.getWidth() == w && mask.getHeight() == h) {
                int m = mask.getRGB(x, y);
                int mr = m >> 16 & 255, mg = m >> 8 & 255, mb = m & 255;
                boolean half = (near128(mr) || mr < 12) && (near128(mg) || mg < 12) && (near128(mb) || mb < 12) && (near128(mr) || near128(mg) || near128(mb));
                if (half && (m >>> 24) > 128) { a = 70; glassCount++; }
            }
            buf.put((byte) r).put((byte) g).put((byte) b).put((byte) a);
        }
        buf.flip();
        int gl = glGenTextures();
        glBindTexture(GL_TEXTURE_2D, gl);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, buf);
        glGenerateMipmap(GL_TEXTURE_2D);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glBindTexture(GL_TEXTURE_2D, 0);
        System.out.println("car picture " + shellRel + ": glass pixels " + glassCount);
        return gl;
    }
    private static boolean near128(int v) { return v > 110 && v < 150; }

    /** A fixed mesh placed in the world. glass=true draws only its see-through parts, over everything opaque. */
    void drawCar(Mesh m, int tex, Matrix4f place, boolean glass) {
        m16.clear(); place.get(m16);
        glUniformMatrix4fv(uModel, false, m16);
        bonesBuf.clear(); bonesBuf.put(STILL); bonesBuf.flip();
        glUniformMatrix4fv(uBones, false, bonesBuf);
        glUniform1f(uGrow, 0f);
        glUniform3f(uTint, 1f, 1f, 1f);
        glUniform1f(uOverlay, glass ? 1f : 0f);
        glUniform1f(uGlassOnly, glass ? 1f : 0f);
        if (glass) { glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false); }
        glBindTexture(GL_TEXTURE_2D, tex);
        glBindVertexArray(m.vao);
        glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0L);
        if (glass) { glDisable(GL_BLEND); glDepthMask(true); }
        if (SeatStudio.rec != null) SeatStudio.record(m, tex, place, null, glass);
        glUniform1f(uGlassOnly, 0f);
        glUniform1f(uOverlay, 0f);
    }

    /** A fixed mesh from plain data: position, normal, uv. */
    Mesh staticMesh(float[] v, int verts, int[] idx, int count) {
        FloatBuffer vb = BufferUtils.createFloatBuffer(verts * 16);
        for (int i = 0; i < verts; i++) {
            for (int k = 0; k < 8; k++) vb.put(v[i * 8 + k]);
            for (int k = 0; k < 8; k++) vb.put(0f);
        }
        IntBuffer ib = BufferUtils.createIntBuffer(count);
        ib.put(idx, 0, count);
        vb.flip(); ib.flip();
        Mesh out = new Mesh();
        out.bones = new String[0]; out.offsets = new Matrix4f[0];
        // kept for exporting (the studios): positions, texture coordinates, triangles
        out.bindPos = new float[verts * 3]; out.uv = new float[verts * 2];
        for (int i = 0; i < verts; i++) { out.bindPos[i * 3] = v[i * 8]; out.bindPos[i * 3 + 1] = v[i * 8 + 1]; out.bindPos[i * 3 + 2] = v[i * 8 + 2]; out.uv[i * 2] = v[i * 8 + 6]; out.uv[i * 2 + 1] = v[i * 8 + 7]; }
        out.idx = java.util.Arrays.copyOf(idx, count);
        out.count = count;
        out.vao = glGenVertexArrays();
        glBindVertexArray(out.vao);
        int vbo = glGenBuffers(), ebo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo); glBufferData(GL_ARRAY_BUFFER, vb, GL_STATIC_DRAW);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo); glBufferData(GL_ELEMENT_ARRAY_BUFFER, ib, GL_STATIC_DRAW);
        int st = 16 * 4;
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, st, 0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, st, 12);
        glEnableVertexAttribArray(2); glVertexAttribPointer(2, 2, GL_FLOAT, false, st, 24);
        glEnableVertexAttribArray(3); glVertexAttribPointer(3, 4, GL_FLOAT, false, st, 32);
        glEnableVertexAttribArray(4); glVertexAttribPointer(4, 4, GL_FLOAT, false, st, 48);
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        return out;
    }

    /** What's in your hands keeps its own lens: the world can zoom without the gun swelling up. */
    void handsLens(float fovDegrees) {
        Matrix4f p = new Matrix4f(ModelPass.proj);
        float aspect = p.m11() / p.m00(), f = 1f / (float) Math.tan(Math.toRadians(fovDegrees) / 2f);
        p.m11(f); p.m00(f / aspect);
        Matrix4f vp = new Matrix4f(p).mul(ModelPass.view);
        m16.clear(); vp.get(m16);
        glUniformMatrix4fv(uVP, false, m16);
    }
    void worldLens() {
        Matrix4f vp = new Matrix4f(ModelPass.proj).mul(ModelPass.view);
        m16.clear(); vp.get(m16);
        glUniformMatrix4fv(uVP, false, m16);
    }
    /** Fades out anything closer to your eye than this, so a stock doesn't fill the view. */
    void cutNear(float metres) { glUniform1f(uCut, metres); }

    /** Metal and wood: drawn with a highlight. */
    void drawShiny(Mesh m, int tex, Matrix4f place, float shine) {
        m16.clear(); place.get(m16);
        glUniformMatrix4fv(uModel, false, m16);
        bonesBuf.clear(); bonesBuf.put(STILL); bonesBuf.flip();
        glUniformMatrix4fv(uBones, false, bonesBuf);
        glUniform1f(uGrow, 0f); glUniform3f(uTint, 1f, 1f, 1f); glUniform1f(uOverlay, 0f); glUniform1f(uFold, -1f);
        glUniform1f(uShine, shine);
        glBindTexture(GL_TEXTURE_2D, tex);
        glBindVertexArray(m.vao);
        glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0L);
        glUniform1f(uShine, 0f);
        if (SeatStudio.rec != null) SeatStudio.record(m, tex, place, null, false);
    }

    /** Where a named bone is in the body's own space (z forward, y up), for this moment of a clip. */
    Vector3f boneAt(Mesh body, Clip c, float time, String bone) {
        int frame = frameOf(c, time);
        Map<String, Matrix4f> g = new HashMap<>();
        pose(body.root, c, c.duration * frame / Math.max(1, c.frames - 1), new Matrix4f(), g);
        Matrix4f rootInv = new Matrix4f(body.root.local).invert();
        Matrix4f gb = g.get(bone);
        return gb == null ? new Vector3f() : new Matrix4f(rootInv).mul(gb).getTranslation(new Vector3f());
    }
    private static int frameOf(Clip c, float time) {
        float t = c.seconds() <= 0 ? 0 : (c.loop ? (time % c.seconds()) : Math.min(time, c.seconds() - 1e-3f));
        return Math.min(c.frames - 1, (int) (t / Math.max(1e-3f, c.seconds()) * (c.frames - 1)));
    }

    /**
     * Puts both hands where they're wanted: the arm bends at the elbow to reach, the hand turns to its grip.
     * Returns what to do to each arm bone, in the body's own space.
     */
    Map<String, Matrix4f> armsTo(Mesh body, Clip c, float time, Guns.Hold h, float side) {
        int frame = frameOf(c, time);
        Map<String, Matrix4f> g = new HashMap<>();
        pose(body.root, c, c.duration * frame / Math.max(1, c.frames - 1), new Matrix4f(), g);
        Matrix4f rootInv = new Matrix4f(body.root.local).invert();
        Map<String, Matrix4f> out = new HashMap<>();
        solveArm("R", g, rootInv, h.rH, h.rF, h.rT, new Vector3f(side * 0.75f, -1f, -0.35f), out);
        solveArm("L", g, rootInv, h.lH, h.lF, h.lT, new Vector3f(-side * 0.75f, -1f, -0.2f), out);
        return out;
    }
    private static Vector3f at(Map<String, Matrix4f> g, Matrix4f rootInv, String n) {
        Matrix4f m = g.get(n);
        return m == null ? null : new Matrix4f(rootInv).mul(m).getTranslation(new Vector3f());
    }
    private void solveArm(String sd, Map<String, Matrix4f> g, Matrix4f rootInv, Vector3f target, Vector3f wantF, Vector3f wantT, Vector3f pole, Map<String, Matrix4f> out) {
        String pre = "Bip01_" + sd + "_";
        Vector3f S = at(g, rootInv, pre + "UpperArm"), E = at(g, rootInv, pre + "Forearm"), H = at(g, rootInv, pre + "Hand");
        Vector3f F = at(g, rootInv, pre + "Finger1"), T = at(g, rootInv, pre + "Finger0");
        if (S == null || E == null || H == null || F == null || T == null) return;
        float a = S.distance(E), b = E.distance(H);
        Vector3f toT = new Vector3f(target).sub(S);
        float d = Math.max(Math.abs(a - b) + 0.001f, Math.min(a + b - 0.001f, toT.length()));
        Vector3f dir = new Vector3f(toT).normalize();
        Vector3f goal = new Vector3f(S).add(new Vector3f(dir).mul(d));
        float cosA = (a * a + d * d - b * b) / (2f * a * d), sinA = (float) Math.sqrt(Math.max(0f, 1f - cosA * cosA));
        Vector3f perp = new Vector3f(pole).sub(new Vector3f(dir).mul(pole.dot(dir))).normalize();
        Vector3f E2 = new Vector3f(S).add(new Vector3f(dir).mul(a * cosA)).add(new Vector3f(perp).mul(a * sinA));
        Quaternionf q1 = new Quaternionf().rotationTo(new Vector3f(E).sub(S).normalize(), new Vector3f(E2).sub(S).normalize());
        Matrix4f D1 = new Matrix4f().translate(S).rotate(q1).translate(new Vector3f(S).negate());
        Vector3f H1 = D1.transformPosition(new Vector3f(H));
        Quaternionf q2 = new Quaternionf().rotationTo(new Vector3f(H1).sub(E2).normalize(), new Vector3f(goal).sub(E2).normalize());
        Matrix4f D2 = new Matrix4f().translate(E2).rotate(q2).translate(new Vector3f(E2).negate()).mul(D1);
        Vector3f f1 = D2.transformPosition(new Vector3f(F)), t1 = D2.transformPosition(new Vector3f(T));
        Vector3f h2 = D2.transformPosition(new Vector3f(H));
        Vector3f ax = f1.sub(h2, new Vector3f()).normalize(), bx = t1.sub(h2, new Vector3f());
        bx.sub(new Vector3f(ax).mul(bx.dot(ax))).normalize();
        Vector3f cx = ax.cross(bx, new Vector3f());
        Vector3f ay = new Vector3f(wantF).normalize(), by = new Vector3f(wantT);
        by.sub(new Vector3f(ay).mul(by.dot(ay))).normalize();
        Vector3f cy = ay.cross(by, new Vector3f());
        Matrix4f from = new Matrix4f().m00(ax.x).m01(ax.y).m02(ax.z).m10(bx.x).m11(bx.y).m12(bx.z).m20(cx.x).m21(cx.y).m22(cx.z);
        Matrix4f to = new Matrix4f().m00(ay.x).m01(ay.y).m02(ay.z).m10(by.x).m11(by.y).m12(by.z).m20(cy.x).m21(cy.y).m22(cy.z);
        Matrix4f R = new Matrix4f(to).mul(new Matrix4f(from).transpose3x3());
        Matrix4f D3 = new Matrix4f().translate(goal).mul(R).scale(handScale).translate(new Vector3f(h2).negate()).mul(D2);
        out.put(pre + "UpperArm", D1);
        out.put(pre + "Forearm", D2);
        for (String n : new String[]{"Hand", "Finger0", "Finger0Nub", "Finger1", "Finger1Nub"}) out.put(pre + n, D3);
    }

    float handScale = 1f;

    /** A person drawn with their arms moved. part 0 is the whole body. */
    private float armedTime;
    void drawArmed(Look look, Clip c, float time, Matrix4f place, int part, Map<String, Matrix4f> arms) {
        int frame = frameOf(c, time);
        glUniform1f(uFold, part == ARMS ? 0.6f : -1f);
        for (int i = 0; i < look.meshes.size(); i++) {
            Mesh m = look.meshes.get(i);
            Races.Kit fpKit = look == TestArea.playerLook ? Races.kit(this, Races.playerKit) : null;
            if (fpKit != null && fpKit.replace && i > 0 && !Races.keepsMesh(look.attach.get(i))) continue;
            String bone = look.attach.get(i);
            boolean over = look.overlay.get(i);
            if (bone != null && part != 0) continue;
            if (bone != null && armBone(bone)) continue;
            glUniform1f(uGrow, look.inflate.get(i));
            m16.clear();
            if (bone != null) new Matrix4f(place).mul(unscaled(boneNow(look.meshes.get(0), c, time, bone), look.attachScale.get(i))).get(m16);
            else place.get(m16);
            glUniformMatrix4fv(uModel, false, m16);
            armedTime = time;
            float[] pal = m.bones == null || m.bones.length == 0 ? STILL : armedPalette(m, c, frame, part, arms);
            if (look == TestArea.playerLook && pal != STILL) {
                if (i == 0 && Prosthetics.any()) prosPal = pal.clone();
                if (i == 0 && fpKit != null) {
                    Races.draw(this, m, pal.clone(), place, fpKit, playerLost, part == ARMS ? 1 : 2);
                    if (fpKit.replace) continue;      // the race body instead of the human one
                }
                if (!playerLost.isEmpty()) collapseLimbs(m, pal, playerLost);
            }
            bonesBuf.clear(); bonesBuf.put(pal, 0, Math.min(pal.length, MAX_BONES * 16)); bonesBuf.flip();
            glUniformMatrix4fv(uBones, false, bonesBuf);
            glUniform1f(uOverlay, over ? 1f : 0f);
            float[] mt = look.tints.get(i);
            glUniform3f(uTint, mt == null ? 1f : mt[0], mt == null ? 1f : mt[1], mt == null ? 1f : mt[2]);
            if (over) { glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false); }
            glBindTexture(GL_TEXTURE_2D, look.tex.get(i));
            glBindVertexArray(m.vao);
            glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0L);
            if (over) { glDisable(GL_BLEND); glDepthMask(true); }
            if (SeatStudio.rec != null) SeatStudio.record(m, look.tex.get(i), bone != null ? new Matrix4f(place).mul(unscaled(boneNow(look.meshes.get(0), c, time, bone), look.attachScale.get(i))) : new Matrix4f(place), pal == STILL ? null : pal.clone(), over, part == ARMS ? 0.6f : -1f);
        }
        glUniform1f(uFold, -1f);
        if (prosPal != null) { Prosthetics.draw(this, look.meshes.get(0), prosPal, place, part == ARMS || part == 0, part != ARMS); prosPal = null; }
    }
    private float[] armedPalette(Mesh m, Clip c, int frame, int part, Map<String, Matrix4f> arms) {
        Map<String, Matrix4f> g = new HashMap<>();
        pose(m.root, c, c.duration * frame / Math.max(1, c.frames - 1), new Matrix4f(), g);
        Matrix4f rootInv = new Matrix4f(m.root.local).invert();
        float[] out = new float[m.bones.length * 16];
        Matrix4f tmp = new Matrix4f();
        Vector3f spine = g.get("Bip01_Spine1") == null ? new Vector3f() : new Matrix4f(rootInv).mul(g.get("Bip01_Spine1")).getTranslation(new Vector3f());
        for (int b = 0; b < m.bones.length; b++) {
            String name = m.bones[b];
            Matrix4f gb = g.get(name);
            if (gb == null) gb = new Matrix4f();
            Matrix4f M = new Matrix4f(rootInv).mul(gb);
            Matrix4f dd = arms.get(name);
            if (dd != null) M = new Matrix4f(dd).mul(M);
            boolean keep = part == 0 || (part == ARMS ? armBone(name) && !name.contains("Clavicle") && !name.contains("UpperArm") : !armBone(name) && !headBone(name));
            if (keep) tmp.set(M).mul(m.offsets[b]).get(out, b * 16);
            else if (part == ARMS && name.contains("UpperArm")) {
                Matrix4f f = g.get(name.replace("UpperArm", "Forearm"));
                Vector3f e = f == null ? spine : new Matrix4f(rootInv).mul(f).getTranslation(new Vector3f());
                Matrix4f fd = arms.get(name.replace("UpperArm", "Forearm"));
                if (fd != null) fd.transformPosition(e);
                tmp.identity().translate(e).scale(0f).get(out, b * 16);
            } else tmp.identity().translate(spine).scale(0f).get(out, b * 16);
        }
        return out;
    }

    /** A plain wheel: width along x, radius 1, with its picture on the faces. */
    Mesh wheel() {
        int seg = 18;
        FloatBuffer vb = BufferUtils.createFloatBuffer((seg + 1) * 4 * 16);
        IntBuffer ib = BufferUtils.createIntBuffer(seg * 12 + seg * 6);
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i <= seg; i++) {
                float a = (float) (i * Math.PI * 2 / seg), cy = (float) Math.cos(a), sy = (float) Math.sin(a);
                // tread
                vb.put(side * 0.5f).put(cy).put(sy).put(0f).put(cy).put(sy).put(0.02f).put(0.02f).put(0f).put(0f).put(0f).put(0f).put(0f).put(0f).put(0f).put(0f);
                // face
                vb.put(side * 0.5f).put(cy).put(sy).put(side).put(0f).put(0f).put(0.5f + cy * 0.5f).put(0.5f + sy * 0.5f).put(0f).put(0f).put(0f).put(0f).put(0f).put(0f).put(0f).put(0f);
            }
        }
        int ring = (seg + 1) * 2;
        for (int i = 0; i < seg; i++) {
            int a = i * 2, b = (i + 1) * 2;
            ib.put(a).put(b).put(ring + b).put(a).put(ring + b).put(ring + a);
            ib.put(1).put(a + 1).put(b + 1);
            ib.put(ring + 1).put(ring + a + 1).put(ring + b + 1);
        }
        vb.flip(); ib.flip();
        Mesh out = new Mesh();
        out.bones = new String[0]; out.offsets = new Matrix4f[0]; out.bindPos = new float[0];
        out.count = ib.limit();
        out.vao = glGenVertexArrays();
        glBindVertexArray(out.vao);
        int vbo = glGenBuffers(), ebo = glGenBuffers();
        glBindBuffer(GL_ARRAY_BUFFER, vbo); glBufferData(GL_ARRAY_BUFFER, vb, GL_STATIC_DRAW);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo); glBufferData(GL_ELEMENT_ARRAY_BUFFER, ib, GL_STATIC_DRAW);
        int st = 16 * 4;
        glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, st, 0);
        glEnableVertexAttribArray(1); glVertexAttribPointer(1, 3, GL_FLOAT, false, st, 12);
        glEnableVertexAttribArray(2); glVertexAttribPointer(2, 2, GL_FLOAT, false, st, 24);
        glEnableVertexAttribArray(3); glVertexAttribPointer(3, 4, GL_FLOAT, false, st, 32);
        glEnableVertexAttribArray(4); glVertexAttribPointer(4, 4, GL_FLOAT, false, st, 48);
        glBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        return out;
    }

    /** How big a mesh is, lowest and highest on each axis. */
    float[] bounds(Mesh m) {
        float[] b = {1e9f, 1e9f, 1e9f, -1e9f, -1e9f, -1e9f};
        if (m.bindPos != null) for (int i = 0; i + 2 < m.bindPos.length; i += 3) for (int c = 0; c < 3; c++) { b[c] = Math.min(b[c], m.bindPos[i + c]); b[c + 3] = Math.max(b[c + 3], m.bindPos[i + c]); }
        return b;
    }

    private int fxProgram, fxVP, fxVao, fxVbo;
    /** Tracers, sparks and muzzle flashes: position then colour, lines first, then triangles. */
    /** Solid thin shapes in the world (power lines). Same shader as the effects, ordinary blending. */
    void drawLines(float[] v) {
        if (v.length == 0) return;
        drawFx(v, 0, v.length / 7, GL_ONE_MINUS_SRC_ALPHA);
    }
    void drawFx(float[] v, int lineVerts, int triVerts) { drawFx(v, lineVerts, triVerts, GL_ONE); }
    private void drawFx(float[] v, int lineVerts, int triVerts, int blendTo) {
        if (lineVerts + triVerts == 0) return;
        if (fxProgram == 0) {
            int a = glCreateShader(GL_VERTEX_SHADER), b = glCreateShader(GL_FRAGMENT_SHADER);
            glShaderSource(a, "#version 330 core\nlayout(location=0) in vec3 p; layout(location=1) in vec4 k; uniform mat4 vp; out vec4 c; void main(){ c=k; gl_Position=vp*vec4(p,1.0); }");
            glShaderSource(b, "#version 330 core\nin vec4 c; out vec4 o; void main(){ o=c; }");
            glCompileShader(a); glCompileShader(b);
            fxProgram = glCreateProgram();
            glAttachShader(fxProgram, a); glAttachShader(fxProgram, b); glLinkProgram(fxProgram);
            fxVP = glGetUniformLocation(fxProgram, "vp");
            fxVao = glGenVertexArrays(); fxVbo = glGenBuffers();
            glBindVertexArray(fxVao);
            glBindBuffer(GL_ARRAY_BUFFER, fxVbo);
            glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 28, 0);
            glEnableVertexAttribArray(1); glVertexAttribPointer(1, 4, GL_FLOAT, false, 28, 12);
        }
        glUseProgram(fxProgram);
        Matrix4f vp = new Matrix4f(ModelPass.proj).mul(ModelPass.view);
        m16.clear(); vp.get(m16);
        glUniformMatrix4fv(fxVP, false, m16);
        glBindVertexArray(fxVao);
        glBindBuffer(GL_ARRAY_BUFFER, fxVbo);
        FloatBuffer fb = streamBuf((lineVerts + triVerts) * 7);
        fb.put(v, 0, (lineVerts + triVerts) * 7); fb.flip();
        glBufferData(GL_ARRAY_BUFFER, fb, GL_STREAM_DRAW);
        glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, blendTo); glDepthMask(false);
        if (lineVerts > 0) glDrawArrays(GL_LINES, 0, lineVerts);
        if (triVerts > 0) glDrawArrays(GL_TRIANGLES, lineVerts, triVerts);
        glDisable(GL_BLEND); glDepthMask(true);
        glBindVertexArray(0);
        glUseProgram(program);
    }

    private int glassProgram, glassVP, glassVao, glassVbo;
    /** Window panes: faint, and clearer the more squarely you look through them. */
    void drawGlass(float[] panes, int count, float light) {
        if (count == 0) return;
        if (glassProgram == 0) {
            int v = glCreateShader(GL_VERTEX_SHADER), f = glCreateShader(GL_FRAGMENT_SHADER);
            glShaderSource(v, "#version 330 core\nlayout(location=0) in vec3 p; uniform mat4 vp; out vec3 w; void main(){ w=p; gl_Position=vp*vec4(p,1.0); }");
            glShaderSource(f, "#version 330 core\nin vec3 w; uniform float light; out vec4 c; void main(){ float s=0.5+0.5*sin((w.x+w.z)*3.0+w.y*2.0); c=vec4(vec3(0.62,0.74,0.82)*light, 0.1+0.08*s); }");
            glCompileShader(v); glCompileShader(f);
            glassProgram = glCreateProgram();
            glAttachShader(glassProgram, v); glAttachShader(glassProgram, f); glLinkProgram(glassProgram);
            glassVP = glGetUniformLocation(glassProgram, "vp");
            glassVao = glGenVertexArrays(); glassVbo = glGenBuffers();
            glBindVertexArray(glassVao);
            glBindBuffer(GL_ARRAY_BUFFER, glassVbo);
            glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        }
        glUseProgram(glassProgram);
        Matrix4f vp = new Matrix4f(ModelPass.proj).mul(ModelPass.view);
        m16.clear(); vp.get(m16);
        glUniformMatrix4fv(glassVP, false, m16);
        glUniform1f(glGetUniformLocation(glassProgram, "light"), light);
        glBindVertexArray(glassVao);
        glBindBuffer(GL_ARRAY_BUFFER, glassVbo);
        FloatBuffer fb = streamBuf(count * 18);
        fb.put(panes, 0, count * 18); fb.flip();
        glBufferData(GL_ARRAY_BUFFER, fb, GL_STREAM_DRAW);
        glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false);
        glDrawArrays(GL_TRIANGLES, 0, count * 6);
        glDisable(GL_BLEND); glDepthMask(true);
        glBindVertexArray(0);
        glUseProgram(program);
    }

    /** Your outline, showing only where something stands between you and the camera. */
    void drawGhost(Look look, Clip c, float time, float x, float y, float z, float yaw) {
        y += Ground.at(x, z);
        float t = c.seconds() <= 0 ? 0 : (c.loop ? (time % c.seconds()) : Math.min(time, c.seconds() - 1e-3f));
        int frame = Math.min(c.frames - 1, (int) (t / Math.max(1e-3f, c.seconds()) * (c.frames - 1)));
        Mesh m = look.meshes.get(0);
        m16.clear(); new Matrix4f().translate(x, y + footY, z).rotateY(yaw).scale(unit).get(m16);
        glUniformMatrix4fv(uModel, false, m16);
        float[] pal = skin(m, c, armedTime);
        bonesBuf.clear(); bonesBuf.put(pal, 0, Math.min(pal.length, MAX_BONES * 16)); bonesBuf.flip();
        glUniformMatrix4fv(uBones, false, bonesBuf);
        glUniform1f(uGrow, 0f); glUniform1f(uOverlay, 0f); glUniform1f(uGhost, 1f);
        glDepthFunc(GL_GREATER); glDepthMask(false);
        glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glBindTexture(GL_TEXTURE_2D, look.tex.get(0));
        glBindVertexArray(m.vao);
        glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0L);
        glDisable(GL_BLEND); glDepthMask(true); glDepthFunc(GL_LEQUAL);
        glUniform1f(uGhost, 0f);
    }

    /** Draws only part of a person, from a ready-made placement. */
    void drawPart(Look look, Clip c, float time, Matrix4f place, int part) {
        float t = c.seconds() <= 0 ? 0 : (c.loop ? (time % c.seconds()) : Math.min(time, c.seconds() - 1e-3f));
        int frame = Math.min(c.frames - 1, (int) (t / Math.max(1e-3f, c.seconds()) * (c.frames - 1)));
        glUniform1f(uFold, part == ARMS ? 0.6f : -1f);
        for (int i = 0; i < look.meshes.size(); i++) {
            Mesh m = look.meshes.get(i);
            Races.Kit fpKit = look == TestArea.playerLook ? Races.kit(this, Races.playerKit) : null;
            if (fpKit != null && fpKit.replace && i > 0 && !Races.keepsMesh(look.attach.get(i))) continue;
            String bone = look.attach.get(i);
            boolean over = look.overlay.get(i);
            if (bone != null && (part == ARMS) != armBone(bone)) continue;
            if (bone != null && headBone(bone)) continue;
            glUniform1f(uGrow, look.inflate.get(i));
            m16.clear();
            if (bone != null) new Matrix4f(place).mul(unscaled(boneMatrix(look.meshes.get(0), c, frame, bone), look.attachScale.get(i))).get(m16);
            else place.get(m16);
            glUniformMatrix4fv(uModel, false, m16);
            float[] pal = m.bones == null || m.bones.length == 0 ? STILL : partPalette(m, c, frame, part);
            if (look == TestArea.playerLook && pal != STILL) {
                if (i == 0 && Prosthetics.any()) prosPal = pal.clone();
                if (i == 0 && fpKit != null) {
                    Races.draw(this, m, pal.clone(), place, fpKit, playerLost, part == ARMS ? 1 : 2);
                    if (fpKit.replace) continue;      // the race body instead of the human one
                }
                if (!playerLost.isEmpty()) collapseLimbs(m, pal, playerLost);
            }
            bonesBuf.clear(); bonesBuf.put(pal, 0, Math.min(pal.length, MAX_BONES * 16)); bonesBuf.flip();
            glUniformMatrix4fv(uBones, false, bonesBuf);
            glUniform1f(uOverlay, over ? 1f : 0f);
            float[] mt = look.tints.get(i);
            glUniform3f(uTint, mt == null ? 1f : mt[0], mt == null ? 1f : mt[1], mt == null ? 1f : mt[2]);
            if (over) { glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false); }
            glBindTexture(GL_TEXTURE_2D, look.tex.get(i));
            glBindVertexArray(m.vao);
            glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0L);
            if (over) { glDisable(GL_BLEND); glDepthMask(true); }
        }
        glUniform1f(uFold, -1f);
        if (prosPal != null) { Prosthetics.draw(this, look.meshes.get(0), prosPal, place, part == ARMS, part != ARMS); prosPal = null; }
    }

    /** Weapons are modelled at full size: the bone they ride on mustn't shrink them. */
    private static Matrix4f unscaled(Matrix4f g, Float kind) {
        if (kind == null) return g;
        // guns ride at the hand but always point where the body's facing
        if (kind == 2f) return new Matrix4f().translate(g.getTranslation(new Vector3f())).rotateX((float) (Math.PI / 2));
        Vector3f s = g.getScale(new Vector3f());
        return new Matrix4f(g).scale(1f / Math.max(1e-5f, s.x));
    }

    private Map<String, String[]> itemModels;
    /** Any item's world model by the game's scripts: {mesh, texture, scale}, or null. */
    /** Model scripts a mod rewrote at run time (mesh, texture, scale): applied over the scripts' own. */
    static final Map<String, String[]> modelOverrides = new java.util.concurrent.ConcurrentHashMap<>();
    String[] itemModel(String name) {
        String[] o = modelOverrides.get(name);
        if (o != null) return o;
        if (itemModels == null) {
            itemModels = new HashMap<>();
            try (var st = Files.walk(media.resolve("scripts/generated"))) {
                // the brace on its own line (the game's scripts) or on the model's line (many mods')
                var head = java.util.regex.Pattern.compile("(?m)^\\s*model\\s+(\\S+)\\s*(?:\\R\\s*)?\\{([^{}]*)");
                java.util.regex.Pattern me = java.util.regex.Pattern.compile("mesh\\s*=\\s*([^,\\s]+)"), tx = java.util.regex.Pattern.compile("texture\\s*=\\s*([^,\\s]+)"), sc = java.util.regex.Pattern.compile("scale\\s*=\\s*([^,\\s]+)");
                for (var f : (Iterable<java.nio.file.Path>) java.util.stream.Stream.concat(st.filter(p -> p.toString().endsWith(".txt")), Mods.scriptFiles().stream())::iterator) {
                    String t = Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1);
                    if (!t.contains("model ")) continue;
                    var m = head.matcher(t);
                    while (m.find()) {
                        String b = m.group(2);
                        var a = me.matcher(b);
                        if (!a.find()) continue;
                        var c = tx.matcher(b); var d = sc.matcher(b);
                        itemModels.put(m.group(1), new String[]{a.group(1), c.find() ? c.group(1) : a.group(1), d.find() ? d.group(1) : "1"});
                    }
                }
                System.out.println("item models: " + itemModels.size());
            } catch (Exception e) { System.out.println("item models not read: " + e); }
        }
        return itemModels.get(name);
    }

    private Map<String, String[]> weaponModels;
    /** A weapon's model by the game's script: {mesh, texture, bone}, or null. */
    String[] weaponModel(String name) {
        if (weaponModels == null) {
            weaponModels = new HashMap<>();
            try {
                // the game's weapon models, then every enabled mod's model scripts (a mod's own held things: a skateboard, a sword)
                StringBuilder all = new StringBuilder(Files.readString(Mods.over(media, "scripts/generated/models_weapons.txt"), java.nio.charset.StandardCharsets.ISO_8859_1));
                for (java.nio.file.Path f : Mods.scriptFiles()) {
                    String mt = Files.readString(f, java.nio.charset.StandardCharsets.ISO_8859_1);
                    if (mt.contains("model ")) all.append("\n").append(mt);
                }
                String t = all.toString();
                var mm = java.util.regex.Pattern.compile("(?m)^\\s*model\\s+(\\S+)\\s*\\R\\s*\\{").matcher(t);
                java.util.List<int[]> at = new ArrayList<>();
                java.util.List<String> ids = new ArrayList<>();
                while (mm.find()) { at.add(new int[]{mm.end()}); ids.add(mm.group(1)); }
                for (int i = 0; i < ids.size(); i++) {
                    String body = t.substring(at.get(i)[0], i + 1 < ids.size() ? at.get(i + 1)[0] : t.length());
                    var me = java.util.regex.Pattern.compile("mesh\\s*=\\s*([^,\\s]+)").matcher(body);
                    if (!me.find()) continue;
                    var tx = java.util.regex.Pattern.compile("texture\\s*=\\s*([^,\\s]+)").matcher(body);
                    var bn = java.util.regex.Pattern.compile("attachment\\s+(Bip01_Prop\\d)").matcher(body);
                    weaponModels.put(ids.get(i), new String[]{me.group(1), tx.find() ? tx.group(1) : me.group(1), bn.find() ? bn.group(1) : "Bip01_Prop2"});
                }
                System.out.println("weapon models: " + weaponModels.size());
            } catch (Exception e) { System.out.println("weapon models not read: " + e); }
        }
        return weaponModels.get(name);
    }

    void draw(Look look, Clip c, float time, float x, float y, float z, float yaw, float tr, float tg, float tb) {
        y += Ground.at(x, z);
        float t = c.seconds() <= 0 ? 0 : (c.loop ? (time % c.seconds()) : Math.min(time, c.seconds() - 1e-3f));
        int frame = Math.min(c.frames - 1, (int) (t / Math.max(1e-3f, c.seconds()) * (c.frames - 1)));
        Races.Kit kit = Races.kit(this, look == TestArea.playerLook ? Races.playerKit : look.kit);
        Matrix4f model = new Matrix4f().translate(x, y + footY, z).rotateY(yaw).rotateX(tiltX).rotateZ(tiltZ).scale(unit * (kit == null ? 1f : kit.scale));
        java.util.Set<String> lostAll = look == TestArea.playerLook ? playerLost : look.lost;
        float[] kitPal = kit == null ? null : skin(look.meshes.get(0), c, time).clone();
        m16.clear(); model.get(m16);
        glUniformMatrix4fv(uModel, false, m16);
        glUniform3f(uTint, tr, tg, tb);
        for (int i = 0; i < look.meshes.size(); i++) {
            Mesh m = look.meshes.get(i);
            boolean over = look.overlay.get(i);
            String bone = look.attach.get(i);
            if (kit != null && kit.replace && !Races.keepsMesh(bone)) continue;     // a race body stands in for the human one
            glUniform1f(uGrow, look.inflate.get(i));
            if (bone != null) {       // hats, glasses and bags ride on a bone
                Matrix4f g = boneNow(look.meshes.get(0), c, time, bone);
                m16.clear(); new Matrix4f(model).mul(unscaled(g, look.attachScale.get(i))).get(m16);
                glUniformMatrix4fv(uModel, false, m16);
            } else {
                m16.clear(); model.get(m16);
                glUniformMatrix4fv(uModel, false, m16);
            }
            float[] pal = m.bones == null || m.bones.length == 0 ? STILL : skin(m, c, time);
            java.util.Set<String> lostNow = look == TestArea.playerLook ? playerLost : look.lost;
            if (i == 0 && look == TestArea.playerLook && Prosthetics.any() && pal != STILL) prosPal = pal.clone();
            if (!lostNow.isEmpty() && pal != STILL) collapseLimbs(m, pal, lostNow);
            bonesBuf.clear(); bonesBuf.put(pal, 0, Math.min(m.bones == null || m.bones.length == 0 ? pal.length : m.bones.length * 16, MAX_BONES * 16)); bonesBuf.flip();
            glUniformMatrix4fv(uBones, false, bonesBuf);
            glUniform1f(uOverlay, over ? 1f : 0f);
            float[] mt = look.tints.get(i);
            glUniform3f(uTint, tr * (mt == null ? 1f : mt[0]), tg * (mt == null ? 1f : mt[1]), tb * (mt == null ? 1f : mt[2]));
            if (over) { glEnable(GL_BLEND); glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA); glDepthMask(false); }
            glBindTexture(GL_TEXTURE_2D, look.tex.get(i));
            glBindVertexArray(m.vao);
            glDrawElements(GL_TRIANGLES, m.count, GL_UNSIGNED_INT, 0L);
            if (over) { glDisable(GL_BLEND); glDepthMask(true); }
            if (SeatStudio.rec != null) SeatStudio.record(m, look.tex.get(i), bone != null ? new Matrix4f(model).mul(unscaled(boneNow(look.meshes.get(0), c, time, bone), look.attachScale.get(i))) : model, pal == STILL ? null : pal.clone(), over);
        }
        if (kit != null) Races.draw(this, look.meshes.get(0), kitPal, model, kit, lostAll, 0);
        if (kit != null && kit.replace && look == TestArea.playerLook && Prosthetics.any()) prosPal = kitPal;
        if (prosPal != null) { Prosthetics.draw(this, look.meshes.get(0), prosPal, model, true, true); prosPal = null; }
    }
    private float[] prosPal;

    // ---------------------------------------------------------------- lost limbs
    /** The player's lost limbs (the player's look is rebuilt now and then, so they're kept here). */
    static volatile java.util.Set<String> playerLost = java.util.Set.of();
    /** Per limb: the bones that belong to it (by name part) and the one it hangs from. */
    private static final String[][] LIMBS = {
            {"LArm", "L_UpperArm", "L_UpperArm", "L_Fore", "L_Hand", "L_Finger"},
            {"RArm", "R_UpperArm", "R_UpperArm", "R_Fore", "R_Hand", "R_Finger"},
            {"LLeg", "L_Thigh", "L_Thigh", "L_Calf", "L_Foot", "L_Toe"},
            {"RLeg", "R_Thigh", "R_Thigh", "R_Calf", "R_Foot", "R_Toe"}};
    private static final java.util.Map<Mesh, int[][]> limbBones = new java.util.IdentityHashMap<>();

    /** Folds every bone of a lost limb into the joint it hangs from, so the limb (and what's worn on it) isn't drawn. */
    private static void collapseLimbs(Mesh m, float[] pal, java.util.Set<String> lost) {
        if (m.offsets == null) return;
        int[][] map = limbBones.computeIfAbsent(m, k -> {
            int[][] out = new int[LIMBS.length][];
            for (int l = 0; l < LIMBS.length; l++) {
                List<Integer> idx = new ArrayList<>();
                int root = -1;
                for (int b = 0; b < k.bones.length; b++) {
                    String n = k.bones[b] == null ? "" : k.bones[b].replace(' ', '_');
                    if (n.contains(LIMBS[l][1]) && root < 0 && !n.contains("Twist")) root = b;
                    for (int p = 2; p < LIMBS[l].length; p++) if (n.contains(LIMBS[l][p])) { idx.add(b); break; }
                }
                if (root < 0) { out[l] = null; continue; }
                int[] a = new int[idx.size() + 1];
                a[0] = root;
                for (int i = 0; i < idx.size(); i++) a[i + 1] = idx.get(i);
                out[l] = a;
            }
            return out;
        });
        for (int l = 0; l < LIMBS.length; l++) {
            if (map[l] == null || !lost.contains(LIMBS[l][0])) continue;
            int root = map[l][0];
            if (root >= m.offsets.length || m.offsets[root] == null || (root + 1) * 16 > pal.length) continue;
            org.joml.Vector3f joint = new Matrix4f(m.offsets[root]).invert().getTranslation(new org.joml.Vector3f());
            new Matrix4f().set(pal, root * 16).transformPosition(joint);
            for (int i = 1; i < map[l].length; i++) {
                int o = map[l][i] * 16;
                if (o + 16 > pal.length) continue;
                java.util.Arrays.fill(pal, o, o + 16, 0f);
                pal[o + 12] = joint.x; pal[o + 13] = joint.y; pal[o + 14] = joint.z; pal[o + 15] = 1f;
            }
        }
    }

    void endDraw() {
        glBindVertexArray(0);
        glBindTexture(GL_TEXTURE_2D, 0);
        glUseProgram(0);
        glDisable(GL_DEPTH_TEST);
        // hand the frame back the way the game does after drawing its models
        glBindFramebuffer(GL_FRAMEBUFFER, ModelPass.gameFbo);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    }
}

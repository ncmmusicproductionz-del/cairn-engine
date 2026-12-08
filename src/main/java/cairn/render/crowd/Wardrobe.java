package cairn.render.crowd;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Zombie looks for the crowd: the game's own outfits (media/clothing/clothing.xml, clothingItems via
 * fileGuidTable.xml), hair and beards (media/hairStyles), on MaleBody / FemaleBody. A fixed library of looks is
 * rolled once; each zombie wears one. Every mesh (body, clothes, hair, rigid items) shares the male rig and clips.
 */
final class Wardrobe {

    static final int N_LOOKS = 24;

    static final class Item { String male = "", female = "", bone = ""; final List<String> textures = new ArrayList<>(); boolean tint, rigid; }
    static final class Piece { int mesh; String tex; float[] tint; Piece(int m, String t, float[] c) { mesh = m; tex = t; tint = c; } }
    static final class Look { boolean female; final List<Piece> pieces = new ArrayList<>(); }

    final Path media;
    final List<Skel.Body> meshes = new ArrayList<>();
    final Look[] looks = new Look[N_LOOKS];
    int rigidFailed;

    private final Map<String, Path> guidPath = new HashMap<>();
    private final List<List<List<String>>> outfitsM = new ArrayList<>(), outfitsF = new ArrayList<>();
    private final List<List<Float>> probsM = new ArrayList<>(), probsF = new ArrayList<>();
    private final Map<String, Item> items = new HashMap<>();
    private final Map<String, Integer> meshIndex = new HashMap<>();
    private final Map<String, String> rigidTex = new HashMap<>();
    private final List<String[]> hairM = new ArrayList<>(), hairF = new ArrayList<>(), beards = new ArrayList<>();

    Wardrobe(Path media) { this.media = media; }

    // ---------------------------------------------------------------- xml

    static List<String> all(String s, String tag) {
        List<String> out = new ArrayList<>();
        String open = "<" + tag + ">", close = "</" + tag + ">";
        int from = 0;
        while (true) {
            int i = s.indexOf(open, from);
            if (i < 0) break;
            int a = i + open.length(), j = s.indexOf(close, a);
            if (j < 0) break;
            out.add(s.substring(a, j).trim());
            from = j + close.length();
        }
        return out;
    }

    static String one(String s, String tag) { List<String> v = all(s, tag); return v.isEmpty() ? "" : v.get(0); }

    static float numAfter(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) < '0' || s.charAt(i) > '9') && s.charAt(i) != '-') i++;
        int j = i;
        while (j < s.length() && ((s.charAt(j) >= '0' && s.charAt(j) <= '9') || s.charAt(j) == '.' || s.charAt(j) == '-')) j++;
        try { return Float.parseFloat(s.substring(i, j)); } catch (RuntimeException e) { return 0; }
    }

    private static String read(Path p) {
        try { return new String(Files.readAllBytes(p), StandardCharsets.UTF_8); } catch (IOException e) { return null; }
    }

    static String modelRel(String p) {
        String r = p.replace('\\', '/');
        if (r.startsWith("x:") || r.startsWith("X:")) r = r.substring(2);
        for (String pre : new String[]{"media/models_X/", "models_X/"})
            if (r.length() >= pre.length() && r.substring(0, pre.length()).equalsIgnoreCase(pre)) r = r.substring(pre.length());
        if (r.length() > 2 && r.substring(r.length() - 2).equalsIgnoreCase(".x")) r = r.substring(0, r.length() - 2);
        return r;
    }

    Path model(String rel) { return media.resolve("models_X/" + modelRel(rel) + ".x"); }

    // ---------------------------------------------------------------- tables

    void loadTables() {
        Path root = media.getParent();
        String t = read(media.resolve("fileGuidTable.xml"));
        if (t != null) for (String f : all(t, "files")) guidPath.put(one(f, "guid"), root.resolve(one(f, "path")));
        String c = read(media.resolve("clothing/clothing.xml"));
        if (c != null) {
            for (boolean female : new boolean[]{false, true}) {
                for (String block : all(c, female ? "m_FemaleOutfits" : "m_MaleOutfits")) {
                    String name = one(block, "m_Name");
                    if (name.contains("Test") || name.startsWith("1")) continue;
                    List<List<String>> entries = new ArrayList<>();
                    List<Float> probs = new ArrayList<>();
                    for (String it : all(block, "m_items")) {
                        List<String> e = all(it, "itemGUID");
                        if (e.isEmpty()) continue;
                        String ps = one(it, "probability");
                        entries.add(e);
                        probs.add(ps.isEmpty() ? 1f : numAfter(ps));
                    }
                    if (entries.isEmpty()) continue;
                    (female ? outfitsF : outfitsM).add(entries);
                    (female ? probsF : probsM).add(probs);
                }
            }
        }
        String h = read(media.resolve("hairStyles/hairStyles.xml"));
        if (h != null) { hair(h, "male", hairM); hair(h, "female", hairF); }
        String b = read(media.resolve("hairStyles/beardStyles.xml"));
        if (b != null) hair(b, "style", beards);
    }

    private static void hair(String s, String tag, List<String[]> out) {
        for (String b : all(s, tag)) {
            String mdl = one(b, "model");
            if (!mdl.isEmpty()) out.add(new String[]{mdl, one(b, "texture")});
        }
    }

    private Item item(String guid) {
        if (items.containsKey(guid)) return items.get(guid);
        Path p = guidPath.get(guid);
        Item it = null;
        String s = p == null ? null : read(p);
        if (s != null) {
            it = new Item();
            it.male = one(s, "m_MaleModel");
            it.female = one(s, "m_FemaleModel");
            if ("null".equals(it.male)) it.male = "";
            if ("null".equals(it.female)) it.female = "";
            it.tint = "true".equals(one(s, "m_AllowRandomTint")) || "true".equals(one(s, "m_AllowRandomHue"));
            it.rigid = "true".equals(one(s, "m_Static"));
            it.bone = one(s, "m_AttachBone");
            it.textures.addAll(all(s, "textureChoices"));
            it.textures.addAll(all(s, "m_BaseTextures"));
        }
        items.put(guid, it);
        return it;
    }

    // ---------------------------------------------------------------- meshes

    /** A skinned model whose skin bones are re-pointed at the male rig by name (shares its clips). */
    int mesh(String model, Skel.Body base) {
        String key = modelRel(model).toLowerCase(Locale.ROOT);
        Integer known = meshIndex.get(key);
        if (known != null) return known;
        int idx = -1;
        Skel.Body b = Skel.bodyLoad(model(model));
        boolean ok = b.ok && b.offset.length > 0 && b.joint.length >= b.verts.length;
        if (ok) for (int[] j : b.joint) for (int k : j) if (k >= b.offset.length) { ok = false; break; }
        if (ok) {
            for (int i = 0; i < b.skinFrame.length; i++) {
                String name = b.rig.frames.get(b.skinFrame[i]).name;
                Integer f = base.rig.byName.get(name);
                b.skinFrame[i] = f != null ? f : base.rig.byName.getOrDefault("Bip01", 0);
            }
            share(b, base);
            meshes.add(b);
            idx = meshes.size() - 1;
        }
        meshIndex.put(key, idx);
        return idx;
    }

    private static void share(Skel.Body b, Skel.Body base) {
        b.rig = base.rig;
        b.bu = base.bu; b.bf = base.bf; b.bs = base.bs; b.scale = base.scale; b.ground = base.ground;
    }

    /** A rigid item (hat, glasses, bag) as a one-bone skinned mesh on its attach bone; returns {index, texture}. */
    Object[] rigid(String model, String bone, Skel.Body base) {
        String key = "rigid:" + modelRel(model).toLowerCase(Locale.ROOT) + ":" + bone.toLowerCase(Locale.ROOT);
        if (meshIndex.containsKey(key)) return new Object[]{meshIndex.get(key), rigidTex.getOrDefault(key, "")};
        XFile f = XFile.load(model(model));
        if (f == null || f.meshes.isEmpty()) { meshIndex.put(key, -1); return new Object[]{-1, ""}; }
        int nf = f.frames.size();
        float[][] glob = new float[nf][];
        for (int i = 0; i < nf; i++) { int p = f.frames.get(i).parent; glob[i] = p >= 0 ? M.mul(glob[p], f.frames.get(i).local) : f.frames.get(i).local; }
        List<float[]> vs = new ArrayList<>(), ns = new ArrayList<>(), us = new ArrayList<>();
        XFile.IntList ts = new XFile.IntList();
        String tex = "";
        for (XFile.Mesh m : f.meshes) {
            float[] mt = m.frame >= 0 ? glob[m.frame] : M.identity();
            int bv = vs.size();
            for (int i = 0; i < m.pos.length; i++) {
                float[] v = m.pos[i];
                float[] nn = i < m.normal.length ? m.normal[i] : new float[]{0, 1, 0};
                float[] p = M.apply(mt, v[0], v[1], v[2], 1), n = M.apply(mt, nn[0], nn[1], nn[2], 0);
                vs.add(new float[]{p[0], p[1], p[2]});
                ns.add(M.normalize0(new float[]{n[0], n[1], n[2]}));
                us.add(i < m.uv.length ? m.uv[i] : new float[2]);
            }
            for (int t = 0; t < m.tris.n; t++) ts.add(bv + m.tris.a[t]);
            if (tex.isEmpty() && !m.texture.isEmpty()) tex = m.texture.replaceAll("(?i)\\.png$", "");
        }
        if (ts.n == 0) { meshIndex.put(key, -1); return new Object[]{-1, ""}; }
        Skel.Body b = new Skel.Body();
        b.verts = vs.toArray(new float[0][]); b.normals = ns.toArray(new float[0][]); b.uvs = us.toArray(new float[0][]);
        b.tris = ts.toArray();
        b.joint = new int[b.verts.length][4];
        b.weight = new float[b.verts.length][4];
        for (float[] w : b.weight) w[0] = 1;
        Integer bi = base.rig.byName.get(bone.isEmpty() ? "Bip01_Head" : bone);
        if (bi == null) bi = base.rig.byName.getOrDefault("Bip01_Head", 0);
        b.skinFrame = new int[]{bi};
        b.offset = new float[][]{M.identity()};
        share(b, base);
        b.ok = true;
        meshes.add(b);
        int idx = meshes.size() - 1;
        meshIndex.put(key, idx);
        rigidTex.put(key, tex);
        return new Object[]{idx, tex};
    }

    // ---------------------------------------------------------------- looks

    static final float[][] HAIR_COLS = {{0.16f, 0.11f, 0.08f}, {0.38f, 0.24f, 0.14f}, {0.67f, 0.47f, 0.25f}, {0.87f, 0.77f, 0.51f},
            {0.59f, 0.2f, 0.12f}, {0.47f, 0.47f, 0.47f}, {0.08f, 0.08f, 0.09f}, {0.78f, 0.78f, 0.78f}};
    static final float[][] TINTS = {{0.85f, 0.2f, 0.2f}, {0.2f, 0.35f, 0.75f}, {0.25f, 0.55f, 0.3f}, {0.9f, 0.85f, 0.75f}, {0.2f, 0.2f, 0.22f},
            {0.85f, 0.65f, 0.2f}, {0.5f, 0.3f, 0.6f}, {0.45f, 0.6f, 0.7f}, {0.6f, 0.4f, 0.25f}, {0.95f, 0.95f, 0.95f}};

    void roll(Skel.Body male, int maleMesh, int femaleMesh) {
        Random r = new Random(1234);
        for (int li = 0; li < N_LOOKS; li++) {
            boolean fem = femaleMesh >= 0 && li % 2 == 1;
            Look lk = new Look();
            looks[li] = lk;
            lk.female = fem;
            String[] bodies = fem ? new String[]{"Body/F_ZedBody01", "Body/F_ZedBody02", "Body/F_ZedBody03"}
                    : new String[]{"Body/M_ZedBody01", "Body/M_ZedBody02", "Body/M_ZedBody03", "Body/M_ZedBody04"};
            lk.pieces.add(new Piece(fem ? femaleMesh : maleMesh, bodies[li % bodies.length], new float[]{1, 1, 1}));
            List<List<List<String>>> outfits = fem ? outfitsF : outfitsM;
            List<List<Float>> probs = fem ? probsF : probsM;
            if (!outfits.isEmpty()) {
                int oi = r.nextInt(outfits.size());
                List<List<String>> o = outfits.get(oi);
                for (int ei = 0; ei < o.size(); ei++) {
                    if (r.nextFloat() > probs.get(oi).get(ei)) continue;
                    List<String> e = o.get(ei);
                    Item it = item(e.get(r.nextInt(e.size())));
                    if (it == null) continue;
                    String model = fem && !it.female.isEmpty() ? it.female : it.male;
                    if (model.isEmpty()) continue;
                    int mi;
                    String mtex = "";
                    if (it.rigid) {
                        Object[] rr = rigid(model, it.bone, male);
                        mi = (Integer) rr[0];
                        mtex = (String) rr[1];
                        if (mi < 0) { rigidFailed++; continue; }
                    } else {
                        if (it.textures.isEmpty()) continue;
                        mi = mesh(model, male);
                    }
                    if (mi < 0) continue;
                    if (it.textures.isEmpty() && mtex.isEmpty()) continue;
                    float[] tint = it.tint ? TINTS[r.nextInt(TINTS.length)] : new float[]{1, 1, 1};
                    String tx = !it.textures.isEmpty() ? it.textures.get(r.nextInt(it.textures.size())) : mtex;
                    lk.pieces.add(new Piece(mi, tx, tint));
                }
            }
            float[] hc = HAIR_COLS[r.nextInt(HAIR_COLS.length)];
            List<String[]> hl = fem ? hairF : hairM;
            if (!hl.isEmpty()) {
                String[] h = hl.get(r.nextInt(hl.size()));
                int mi = mesh(h[0], male);
                if (mi >= 0) lk.pieces.add(new Piece(mi, hairTex(h[1]), hc));
            }
            if (!fem && !beards.isEmpty() && r.nextFloat() < 0.35f) {
                String[] h = beards.get(r.nextInt(beards.size()));
                int mi = mesh(h[0], male);
                if (mi >= 0) lk.pieces.add(new Piece(mi, hairTex(h[1]), hc));
            }
        }
    }

    String hairTex(String name) {
        for (String cand : new String[]{name, "Body/" + name, "hair/" + name})
            if (Files.isRegularFile(media.resolve("textures/" + cand + ".png"))) return cand;
        return name;
    }
}

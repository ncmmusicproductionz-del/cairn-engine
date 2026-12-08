package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Matrix4f;

/**
 * Prosthetic limbs on your body (Ashborne fits them). The parts were modelled in Blender on the PZ Blender Toolkit's
 * human rig at the body's rest pose, so each is drawn with its bone's own skinning matrix and moves with the limb,
 * in every view. Files: a mod's media/models_X/Ashborne/prosthetics/ (prosthetics.json lists grade -> part -> bone).
 */
final class Prosthetics {
    private Prosthetics() {}

    /** Fitted limbs: "LArm"/"RArm"/"LLeg"/"RLeg" -> grade ("walker"...). */
    static volatile Map<String, String> fitted = Map.of();
    static boolean any() { return !fitted.isEmpty(); }

    record Part(Characters.Mesh mesh, int tex, String bone, float shine) {}
    private static final Map<String, Part[]> parts = new HashMap<>();      // "grade|LArm" -> parts
    private static Map<String, Map<String, String[]>> manifest;             // grade -> "L_UpperArm" -> {file, bone}
    private static Map<String, Float> shine = new HashMap<>();
    private static final String DIR = "models_X/Ashborne/prosthetics/";
    private static final Map<Characters.Mesh, Map<String, Integer>> boneIndex = new HashMap<>();

    private static void readManifest(Characters ch) {
        if (manifest != null) return;
        manifest = new HashMap<>();
        try {
            Path f = Mods.over(ch.media, DIR + "prosthetics.json");
            if (!Files.isRegularFile(f)) { System.out.println("prosthetics: no " + DIR + "prosthetics.json"); return; }
            String s = Files.readString(f);
            // { "grades": { "walker": { "L_UpperArm": {"file": "...", "bone": "..."}, ... } }, "shine": { "walker": 0.6 } }
            Matcher g = Pattern.compile("\"(\\w+)\":\\s*\\{((?:\\s*\"\\w+\":\\s*\\{[^}]*\\},?)+)\\s*\\}").matcher(s);
            while (g.find()) {
                Map<String, String[]> m = new HashMap<>();
                Matcher p = Pattern.compile("\"(\\w+)\":\\s*\\{\\s*\"file\":\\s*\"([^\"]+)\",\\s*\"bone\":\\s*\"([^\"]+)\"").matcher(g.group(2));
                while (p.find()) m.put(p.group(1), new String[]{p.group(2), p.group(3)});
                if (!m.isEmpty()) manifest.put(g.group(1), m);
            }
            Matcher sh = Pattern.compile("\"(\\w+)\":\\s*([0-9.]+)").matcher(s.substring(Math.max(0, s.indexOf("\"shine\""))));
            while (sh.find()) shine.put(sh.group(1), Float.parseFloat(sh.group(2)));
            System.out.println("prosthetics: " + manifest.keySet());
        } catch (Exception e) { System.out.println("prosthetics not read: " + e); }
    }

    private static Part[] partsFor(Characters ch, String grade, String limb) {
        return parts.computeIfAbsent(grade + "|" + limb, k -> {
            readManifest(ch);
            Map<String, String[]> m = manifest.get(grade);
            if (m == null) return new Part[0];
            String side = limb.substring(0, 1);
            String[] segs = limb.endsWith("Arm") ? new String[]{"UpperArm", "Forearm", "Hand"} : new String[]{"Thigh", "Calf", "Foot"};
            Part[] out = new Part[segs.length];
            int tex = 0;
            try { tex = ch.texture("Ashborne/prosthetic_" + grade); } catch (Exception e) { System.out.println("prosthetic texture " + grade + ": " + e); }
            for (int i = 0; i < segs.length; i++) {
                String[] fb = m.get(side + "_" + segs[i]);
                if (fb == null) continue;
                try { out[i] = new Part(ch.mesh(DIR + fb[0]), tex, fb[1], shine.getOrDefault(grade, 0.4f)); }
                catch (Exception e) { System.out.println("prosthetic part " + fb[0] + ": " + e); }
            }
            return out;
        });
    }

    private static int bone(Characters.Mesh body, String name) {
        return boneIndex.computeIfAbsent(body, b -> {
            Map<String, Integer> m = new HashMap<>();
            for (int i = 0; i < b.bones.length; i++) if (b.bones[i] != null) m.put(b.bones[i].replace(' ', '_').toLowerCase(Locale.ROOT), i);
            return m;
        }).getOrDefault(name.toLowerCase(Locale.ROOT), -1);
    }

    /**
     * Draws the fitted prosthetics. pal: the body's skinning matrices this frame (before lost limbs were folded away);
     * model: the body's model matrix; arms/legs: which limbs to draw (first person draws arms and legs separately).
     */
    static void draw(Characters ch, Characters.Mesh body, float[] pal, Matrix4f model, boolean arms, boolean legs) {
        if (fitted.isEmpty() || pal == null || body == null || body.bones == null) return;
        Matrix4f b = new Matrix4f();
        for (Map.Entry<String, String> e : fitted.entrySet()) {
            boolean isArm = e.getKey().endsWith("Arm");
            if (isArm ? !arms : !legs) continue;
            for (Part p : partsFor(ch, e.getValue(), e.getKey())) {
                if (p == null || p.mesh() == null) continue;
                int bi = bone(body, p.bone());
                if (bi < 0 || bi * 16 + 15 >= pal.length) continue;
                b.set(pal, bi * 16);
                ch.drawShiny(p.mesh(), p.tex(), new Matrix4f(model).mul(b), p.shine());
            }
        }
    }
}

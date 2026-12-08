package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Matrix4f;

/**
 * Non-human bodies (a mod's races: robots, insect folk, horned folk...). Modelled in Blender on the PZ Blender
 * Toolkit's rig at the rest pose, one rigid part per bone, so a race body moves with every animation people have.
 * A "replace" kit stands in for the human body and clothes (what's held in the hands stays); the others add parts
 * to it. Files: a mod's media/models_X/Ashborne/races/ (races.json: kit -> replace, scale, shine, texture, parts).
 */
final class Races {
    private Races() {}

    record Part(Characters.Mesh mesh, String bone, int tex, float shine) {}
    static final class Kit { boolean replace; float scale = 1f, shine = 0.3f; int tex; final List<Part> parts = new ArrayList<>(); }

    /** The player's race kit, or null for a plain human. */
    static volatile String playerKit;
    private static volatile Map<String, Kit> kits;
    private static final String DIR = "models_X/Ashborne/races/";

    /** A kit by name; several joined by commas ("iron,outfit_guard": a race body and a faction's layer) make one. */
    static Kit kit(Characters ch, String name) {
        if (name == null || name.isEmpty()) return null;
        if (kits == null) load(ch);
        Kit k = kits.get(name);
        if (k != null || name.indexOf(',') < 0) return k;
        synchronized (Races.class) {
            Kit made = new Kit();
            boolean any = false;
            for (String one : name.split(",")) {
                Kit p = kits.get(one.trim());
                if (p == null) continue;
                any = true; made.replace |= p.replace; made.scale *= p.scale; made.parts.addAll(p.parts);
            }
            if (!any) return null;
            kits.put(name, made);
            return made;
        }
    }
    /** Joins a race kit and a faction layer (either may be null). */
    static String join(String a, String b) { return a == null || a.isEmpty() ? b : b == null || b.isEmpty() ? a : a + "," + b; }

    private static synchronized void load(Characters ch) {
        if (kits != null) return;
        Map<String, Kit> out = new HashMap<>();
        try {
            Path f = Mods.over(ch.media, DIR + "races.json");
            if (Files.isRegularFile(f)) {
                String s = Files.readString(f);
                Matcher k = Pattern.compile("\"(\\w+)\":\\s*\\{\\s*\"replace\":\\s*(true|false),\\s*\"scale\":\\s*([0-9.]+),\\s*\"shine\":\\s*([0-9.]+),\\s*\"texture\":\\s*\"([^\"]+)\",\\s*\"parts\":\\s*\\[(.*?)\\]", Pattern.DOTALL).matcher(s);
                while (k.find()) {
                    Kit kit = new Kit();
                    kit.replace = k.group(2).equals("true"); kit.scale = Float.parseFloat(k.group(3)); kit.shine = Float.parseFloat(k.group(4));
                    try { kit.tex = ch.texture(k.group(5)); } catch (Exception e) { System.out.println("race texture " + k.group(5) + ": " + e); }
                    Matcher p = Pattern.compile("\"file\":\\s*\"([^\"]+)\",\\s*\"bone\":\\s*\"([^\"]+)\"").matcher(k.group(6));
                    while (p.find()) {
                        try { kit.parts.add(new Part(ch.mesh(DIR + p.group(1)), p.group(2), kit.tex, kit.shine)); }
                        catch (Exception e) { System.out.println("race part " + p.group(1) + ": " + e); }
                    }
                    out.put(k.group(1), kit);
                }
            }
        } catch (Exception e) { System.out.println("races not read: " + e); }
        System.out.println("races: " + out.keySet());
        kits = new java.util.concurrent.ConcurrentHashMap<>(out);
    }

    private static final Map<Characters.Mesh, Map<String, Integer>> boneIndex = new HashMap<>();
    private static int bone(Characters.Mesh body, String name) {
        return boneIndex.computeIfAbsent(body, b -> {
            Map<String, Integer> m = new HashMap<>();
            for (int i = 0; i < b.bones.length; i++) if (b.bones[i] != null) m.put(b.bones[i].replace(' ', '_').toLowerCase(Locale.ROOT), i);
            return m;
        }).getOrDefault(name.toLowerCase(Locale.ROOT), -1);
    }

    /** Does this bone belong to a lost limb? */
    private static boolean onLost(String bone, Set<String> lost) {
        if (lost.isEmpty()) return false;
        for (String l : lost) {
            String side = l.substring(0, 1) + "_";
            if (!bone.contains("_" + side)) continue;
            if (l.endsWith("Arm") && (bone.contains("UpperArm") || bone.contains("Forearm") || bone.contains("Hand"))) return true;
            if (l.endsWith("Leg") && (bone.contains("Thigh") || bone.contains("Calf") || bone.contains("Foot"))) return true;
        }
        return false;
    }
    static boolean armBone(String b) { return b.contains("UpperArm") || b.contains("Forearm") || b.contains("Hand"); }

    /** which: 0 everything, 1 the arms only (first person), 2 the body below the neck without the arms (first person). */
    static void draw(Characters ch, Characters.Mesh body, float[] pal, Matrix4f model, Kit k, Set<String> lost, int which) {
        if (k == null || pal == null || body == null || body.bones == null) return;
        Matrix4f b = new Matrix4f();
        for (Part p : k.parts) {
            if (p.mesh() == null || onLost(p.bone(), lost)) continue;
            if (which == 1 && !armBone(p.bone())) continue;
            if (which == 2 && (armBone(p.bone()) || p.bone().contains("Head") || p.bone().contains("Neck") || p.bone().contains("Clavicle") || p.bone().contains("Spine1"))) continue;
            int bi = bone(body, p.bone());
            if (bi < 0 || bi * 16 + 15 >= pal.length) continue;
            b.set(pal, bi * 16);
            ch.drawShiny(p.mesh(), p.tex(), new Matrix4f(model).mul(b), p.shine());
        }
    }

    /** Meshes a replacing kit keeps: what rides the hands (weapons, tools), not the body or clothes. */
    static boolean keepsMesh(String attachBone) { return attachBone != null && (attachBone.contains("Prop") || attachBone.contains("Hand")); }
}

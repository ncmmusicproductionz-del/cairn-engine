package cairn.render;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * The Horse mod's gear on a horse: saddle, saddlebags and reins. Where each sits is the mod's own: the attachment
 * points in its Stallion and Mare model scripts (a bone, an offset, a turn and a scale); what each looks like is the
 * gear item's model script (its mesh and texture). The reins change shape with the gait, as the mod's do.
 */
final class HorseGear {
    private HorseGear() {}

    /** An attachment point on the horse model. */
    record Point(String bone, Vector3f offset, Vector3f turnDeg, float scale) {}
    /** A gear model: mesh, texture, and the factor that brings its units to the horse model's. */
    record Piece(Characters.Mesh mesh, int tex, Matrix4f local) {}

    private static final Map<String, Map<String, Point>> points = new HashMap<>();   // "Stallion"/"Mare" -> name -> point
    private static final Map<String, Piece> pieces = new HashMap<>();
    private static boolean read;

    static boolean isSaddle(String id) { return id.contains("HorseSaddle_"); }
    static boolean isBags(String id) { return id.contains("HorseSaddlebags_"); }
    static boolean isReins(String id) { return id.contains("HorseReins_"); }
    static boolean isGear(String id) { return isSaddle(id) || isBags(id) || isReins(id); }

    /** The attachment points of the mod's horse models, from its scripts. */
    private static void readPoints() {
        if (read) return;
        read = true;
        Pattern att = Pattern.compile("attachment\\s+(\\w+)\\s*\\{([^}]*)\\}");
        for (Path f : Mods.scriptFiles()) {
            String t;
            try { t = Files.readString(f, StandardCharsets.ISO_8859_1); } catch (Exception e) { continue; }
            for (String model : new String[]{"Stallion", "Mare"}) {
                Matcher m = Pattern.compile("(?m)^\\s*model\\s+" + model + "\\s*(?:\\R\\s*)?\\{").matcher(t);
                if (!m.find()) continue;
                // the model's block, braces and all
                int depth = 1, i = m.end();
                while (i < t.length() && depth > 0) { char c = t.charAt(i++); if (c == '{') depth++; else if (c == '}') depth--; }
                Matcher a = att.matcher(t.substring(m.end(), i));
                Map<String, Point> map = points.computeIfAbsent(model, k -> new HashMap<>());
                while (a.find()) {
                    String body = a.group(2);
                    map.put(a.group(1), new Point(word(body, "bone"), vec(body, "offset"), vec(body, "rotate"), num(body, "scale", 1f)));
                }
            }
        }
        System.out.println("horse gear points: stallion " + points.getOrDefault("Stallion", Map.of()).keySet() + ", mare " + points.getOrDefault("Mare", Map.of()).size());
    }
    private static String word(String b, String k) { Matcher m = Pattern.compile(k + "\\s*=\\s*([^,\\s]+)").matcher(b); return m.find() ? m.group(1) : ""; }
    private static float num(String b, String k, float d) { Matcher m = Pattern.compile(k + "\\s*=\\s*(-?[\\d.]+)").matcher(b); return m.find() ? Float.parseFloat(m.group(1)) : d; }
    private static Vector3f vec(String b, String k) {
        Matcher m = Pattern.compile(k + "\\s*=\\s*(-?[\\d.]+)\\s+(-?[\\d.]+)\\s+(-?[\\d.]+)").matcher(b);
        return m.find() ? new Vector3f(Float.parseFloat(m.group(1)), Float.parseFloat(m.group(2)), Float.parseFloat(m.group(3))) : new Vector3f();
    }

    static Point point(boolean mare, String name) {
        readPoints();
        Map<String, Point> m = points.get(mare ? "Mare" : "Stallion");
        Point p = m == null ? null : m.get(name);
        if (p == null && mare) p = points.getOrDefault("Stallion", Map.of()).get(name);
        return p;
    }

    /** A gear model by its model-script name (HorseSaddle_Crude, HorseReins_Crude_Running...), or null. */
    static Piece piece(String modelName) {
        if (pieces.containsKey(modelName)) return pieces.get(modelName);
        Piece p = null;
        try {
            Characters ch = TestArea.people;
            String[] im = ch.itemModel(modelName);
            if (im != null) {
                Characters.Mesh mesh = ch.modelFile(im[0]);
                int tex = ch.texture(im[1]);
                if (mesh != null) {
                    float[] b = ch.bounds(mesh);
                    float big = Math.max(b[3] - b[0], Math.max(b[4] - b[1], b[5] - b[2]));
                    // the file's own node chain carries its scale (x100) and turn: the mesh is drawn through it, as the game does
                    Matrix4f local = new Matrix4f();
                    for (Characters.Node nd = mesh.root; nd != null; nd = nd.kids.isEmpty() ? null : nd.kids.get(0)) local.mul(nd.local);
                    p = new Piece(mesh, tex, local);
                    System.out.printf("horse gear %s: %s, %.2f across raw, %.2f placed%n", modelName, im[0], big, big * local.getScale(new Vector3f()).x);
                    for (Characters.Node nd = mesh.root; nd != null; nd = nd.kids.isEmpty() ? null : nd.kids.get(0)) {
                        org.joml.Vector3f sc = nd.local.getScale(new org.joml.Vector3f());
                        org.joml.Vector3f eu = nd.local.getNormalizedRotation(new org.joml.Quaternionf()).getEulerAnglesXYZ(new org.joml.Vector3f());
                        System.out.printf("   node %s kids %d scale %.3f rot %.0f %.0f %.0f%n", nd.name, nd.kids.size(), sc.x, Math.toDegrees(eu.x), Math.toDegrees(eu.y), Math.toDegrees(eu.z));
                    }
                }
            } else System.out.println("horse gear " + modelName + ": no model script");
        } catch (Exception e) { System.out.println("horse gear " + modelName + " not read: " + e); }
        pieces.put(modelName, p);
        return p;
    }

    /** The model name for a gear item: its own name (the mod names each item's model after it), and for reins the gait's shape. */
    static String modelOf(String itemId, float speed) {
        String bare = itemId.substring(itemId.indexOf('.') + 1);
        if (!isReins(itemId)) return bare;
        if (speed > Horses.TROT + 1f) return bare + "_Running";
        if (speed > Horses.WALK + 0.5f) return bare + "_Troting";
        if (speed > 0.2f) return bare + "_Walking";
        return bare;
    }

    /** Draws a horse's gear: call between ch.use(anim) and ch.use(null), with the horse's own model matrix. */
    static void draw(Characters ch, Characters.Mesh body, Characters.Clip c, float t, Matrix4f horseModel, Horses.Horse h) {
        drawOne(ch, body, c, t, horseModel, h, h.saddle, "saddle");
        drawOne(ch, body, c, t, horseModel, h, h.bags, "saddlebags");
        drawOne(ch, body, c, t, horseModel, h, h.reins, "reins");
    }
    /** The attachment's turn (degrees, x y z). variant: 0 is the game's; the rest are other readings, for a side-by-side test. */
    static Matrix4f turn(Vector3f d, int variant) {
        float x = (float) Math.toRadians(d.x), y = (float) Math.toRadians(d.y), z = (float) Math.toRadians(d.z);
        return switch (variant) {
            // the game's reading (side by side in a test, only this one sits a saddle flat on the back)
            case 0 -> new Matrix4f().rotateZYX(z, y, x);
            case 1 -> new Matrix4f().rotateXYZ(x, y, z);
            case 2 -> new Matrix4f().rotateXYZ(-x, y, z);
            default -> new Matrix4f().rotateZYX(z, y, -x);
        };
    }
    /** Hand-placed corrections, metres in the horse's frame {forward, up}, from the player's placement in Blender. */
    static final Map<String, float[]> NUDGE = new HashMap<>(Map.of("saddle", new float[]{-0.011f, -0.038f}, "saddlebags", new float[]{-0.042f, 0.394f}, "reins", new float[]{0f, 0f}));
    /** Where each piece was last drawn on the ridden horse: {forward, up} from its hooves, for checks. */
    static final Map<String, float[]> lastAt = new HashMap<>();
    private static void drawOne(Characters ch, Characters.Mesh body, Characters.Clip c, float t, Matrix4f horseModel, Horses.Horse h, String item, String at) {
        if (item == null || item.isEmpty()) return;
        Point pt = point(h.mare, at);
        Piece pc = piece(modelOf(item, Math.abs(h.speed)));
        if (pc == null && isReins(item)) pc = piece(modelOf(item, 0f));
        if (pt == null || pc == null) return;
        Matrix4f bone = ch.boneNow(body, c, t, pt.bone());
        Vector3f s = bone.getScale(new Vector3f());
        bone = new Matrix4f(bone).scale(1f / Math.max(1e-5f, s.x));
        float u = Math.max(1e-5f, horseModel.getScale(new Vector3f()).x);
        float[] nd = NUDGE.getOrDefault(at, new float[]{0f, 0f});
        Matrix4f place = new Matrix4f(horseModel).translate(0f, nd[1] / u, nd[0] / u * Horses.forwardSign()).mul(bone)
            .translate(pt.offset())
            .mul(turn(pt.turnDeg(), h.variant))
            // the attachment's scale is the gear's own size: the horse's model scale doesn't carry onto it
            .scale(pt.scale() / Math.max(1e-5f, horseModel.getScale(new Vector3f()).x))
            .mul(pc.local());
        ch.drawShiny(pc.mesh(), pc.tex(), place, 0f);
        if (h == Horses.riding || Horses.riding == null) lastAt.put(at, Horses.inHorseFrame(h, place.getTranslation(new Vector3f())));
    }
}

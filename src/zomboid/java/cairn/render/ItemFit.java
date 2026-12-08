package cairn.render;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * How an item sits in your hands in first person, corrected by hand in the Blender hands studio: per item, a move
 * (metres) and a turn in the item's own frame, kept in editor\item_grips.txt ("id = tx ty tz qx qy qz qw").
 */
final class ItemFit {
    private ItemFit() {}

    private static Map<String, float[]> fits;

    static Path file() { return Mods.dir == null ? Path.of("item_grips.txt") : Mods.dir.getParent().resolve("item_grips.txt"); }

    static synchronized void load() {
        fits = new HashMap<>();
        Path f = file();
        if (!Files.isRegularFile(f)) return;
        try {
            for (String line : Files.readAllLines(f)) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] kv = line.split("=", 2);
                if (kv.length < 2) continue;
                String[] v = kv[1].trim().split("\\s+");
                if (v.length < 7) continue;
                float[] a = new float[7];
                for (int i = 0; i < 7; i++) a[i] = Float.parseFloat(v[i]);
                fits.put(kv[0].trim(), a);
            }
        } catch (Exception e) { System.out.println("item grips not read: " + e); }
        System.out.println("item grips: " + fits.size() + " set by hand");
    }

    /** The correction for an item, or null. */
    static float[] of(String id) { if (fits == null) load(); return fits.get(id); }

    /** world with the item's correction applied in its own frame (world may be scaled: the move stays in metres). */
    static Matrix4f apply(String id, Matrix4f world) {
        float[] f = of(id);
        if (f == null) return world;
        float s = Math.max(1e-6f, world.getScale(new Vector3f()).x);
        return world.translate(f[0] / s, f[1] / s, f[2] / s).rotate(new Quaternionf(f[3], f[4], f[5], f[6]).normalize());
    }

    static String text(String id) {
        float[] f = of(id);
        return f == null ? "[0, 0, 0, 0, 0, 0, 1]" : String.format(Locale.ROOT, "[%.5f, %.5f, %.5f, %.6f, %.6f, %.6f, %.6f]", f[0], f[1], f[2], f[3], f[4], f[5], f[6]);
    }
}

package cairn.host;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * First-person eye in a vehicle: seated height, plus the per-vehicle corrections made in the Blender
 * seat studio (media/cairn/vehicle_seats.txt, "id = across up along pitch", metres).
 */
final class Seats {
    private Seats() { }
    /** Eye height of a seated driver above the character's ground, metres. */
    static final float SEATED_EYE = 1.12f;
    private static Map<String, float[]> fits;

    private static synchronized void load() {
        fits = new HashMap<>();
        try {
            Path f = null;
            for (Path dir : ModFolders.loaded()) {
                Path c = dir.resolve("media").resolve("cairn").resolve("vehicle_seats.txt");
                if (Files.isRegularFile(c)) { f = c; break; }
            }
            if (f == null) return;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(Files.newInputStream(f), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#")) continue;
                    String[] kv = line.split("=", 2);
                    if (kv.length < 2) continue;
                    String[] v = kv[1].trim().split("\s+");
                    if (v.length < 3) continue;
                    fits.put(kv[0].trim(), new float[]{Float.parseFloat(v[0]), Float.parseFloat(v[1]), Float.parseFloat(v[2])});
                }
            }
            CairnHost.log("vehicle seats: " + fits.size() + " set in the seat studio");
        } catch (Exception e) {
            CairnHost.log("vehicle seats not read: " + e);
        }
    }

    /** {across, up, along} for this vehicle, or zeros. */
    static float[] of(zombie.vehicles.BaseVehicle v) {
        if (fits == null) load();
        String id = "";
        try { id = v.getScriptName(); } catch (Throwable ignored) { }
        if (id == null) id = "";
        int dot = id.lastIndexOf('.');
        if (dot >= 0) id = id.substring(dot + 1);
        float[] f = fits.get(id);
        return f == null ? new float[3] : f;
    }
}

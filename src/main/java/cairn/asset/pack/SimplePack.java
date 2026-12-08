/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.pack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * A model pack without any JSON: a folder of model files plus an optional {@code pack.txt}.
 *
 * <pre>
 * MyModels/
 *   pack.txt                         (optional)
 *   models/
 *     furniture_seating_indoor_01_4.glb   a file named after a sprite replaces that sprite
 *     big_chair.obj + big_chair.mtl + big_chair.png
 * </pre>
 *
 * pack.txt (# starts a comment):
 * <pre>
 * name = My Models
 * author = Me
 * description = Better chairs.
 * furniture_seating_indoor_01_5 = models/big_chair.obj  yaw=90  scale=1.1  lift=0
 * fixtures_bathroom_01_* = models/toilet.glb
 * </pre>
 * Model files: .glb / .gltf / .obj (with .mtl). 1 unit = 1 tile, Y up, origin at the tile centre on
 * the floor, front (+Z) facing south; {@code yaw} turns it (degrees, counter-clockwise from above).
 * This builds the same manifest a {@code cairn-pack.json} would hold, so everything else in Cairn
 * treats it like any other model pack.
 */
public final class SimplePack {

    private SimplePack() {}

    public static final String TEXT = "pack.txt";
    private static final List<String> EXT = List.of(".glb", ".gltf", ".obj");

    public record Info(String id, String name, String author, String description, int models, int bindings) {}

    /** Folder name -> pack id (2..48 of a-z 0-9 _ -). */
    public static String idFor(Path dir) {
        String n = dir.getFileName().toString().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_\\-]", "_");
        if (n.length() > 40) n = n.substring(0, 40);
        if (n.length() < 2) n = n + "_p";
        return "user-" + n;
    }

    /** True for a folder this class can read (it has model files and no cairn-pack.json). */
    /** A PZ Voxel Studio / Project Viewpoint package file (package.properties, package-2.properties...). */
    public static boolean isPackageFile(Path p) {
        String n = p.getFileName().toString();
        return n.startsWith("package") && n.endsWith(".properties") && Files.isRegularFile(p);
    }

    public static boolean looksLikeOne(Path dir) {
        if (!Files.isDirectory(dir) || Files.exists(dir.resolve(PackManifest.FILE_NAME))) return false;
        try (Stream<Path> s = Files.list(dir)) {
            if (s.anyMatch(SimplePack::isPackageFile)) return true;
        } catch (IOException ignored) { }
        return !modelFiles(dir).isEmpty();
    }

    static List<Path> modelFiles(Path dir) {
        List<Path> out = new ArrayList<>();
        try (Stream<Path> s = Files.walk(dir, 4)) {
            s.filter(Files::isRegularFile)
                    .filter(p -> EXT.stream().anyMatch(e -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(e)))
                    .sorted().forEach(out::add);
        } catch (IOException ignored) { }
        return out;
    }

    private record Bind(String sprite, String file, float yaw, float scale, float lift, float ox, float oz) {
        Bind(String sprite, String file, float yaw, float scale, float lift) { this(sprite, file, yaw, scale, lift, 0f, 0f); }
    }

    /**
     * PZ Voxel Studio / Project Viewpoint packages ({@code package*.properties}):
     * <pre>
     * name=PZ Voxel Studio models
     * model.ID=folder/model.obj
     * bind.SPRITE=ID,rotation,x,y,z,scale
     * </pre>
     * The OBJ files are Z up (x east, y south, z up, 1 = a tile; ObjLoader turns them Y up). A bind
     * turns the model by {@code rotation} degrees clockwise seen from above, then moves it x east,
     * y south and z up (in tiles). Returns the pack's name, or null when there is no package.
     */
    static String readPackages(Path dir, List<Bind> binds) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(SimplePack::isPackageFile).sorted().forEach(files::add);
        } catch (IOException e) {
            return null;
        }
        if (files.isEmpty()) return null;
        String name = null;
        for (Path f : files) {
            Map<String, String> models = new java.util.HashMap<>();
            List<String[]> lines = new ArrayList<>();
            try {
                for (String raw : Files.readAllLines(f, StandardCharsets.UTF_8)) {
                    String l = raw.trim();
                    int eq = l.indexOf('=');
                    if (l.startsWith("#") || eq < 0) continue;
                    String k = l.substring(0, eq).trim(), v = l.substring(eq + 1).trim();
                    if (k.equals("name") && (name == null || f.getFileName().toString().equals("package.properties"))) name = v;
                    else if (k.startsWith("model.")) models.put(k.substring(6), v.replace('\\', '/'));
                    else if (k.startsWith("bind.")) lines.add(new String[]{k.substring(5), v});
                }
            } catch (IOException e) {
                throw new IllegalStateException("cannot read " + f + ": " + e.getMessage());
            }
            for (String[] b : lines) {
                String[] w = b[1].split(",");
                String file = models.get(w[0].trim());
                if (file == null || !Files.isRegularFile(dir.resolve(file))) continue;
                float rot = 0, x = 0, y = 0, z = 0, sc = 1;
                try {
                    if (w.length > 1) rot = Float.parseFloat(w[1].trim());
                    if (w.length > 4) { x = Float.parseFloat(w[2].trim()); y = Float.parseFloat(w[3].trim()); z = Float.parseFloat(w[4].trim()); }
                    if (w.length > 5) sc = Float.parseFloat(w[5].trim());
                } catch (NumberFormatException ignored) { }
                if (!(sc > 0.01f && sc < 100f)) sc = 1f;
                binds.add(new Bind(b[0], file, -rot, sc, z, x, y));
            }
        }
        return name == null ? dir.getFileName().toString() : name;
    }

    /** Reads pack.txt and the model files; returns the pack's manifest JSON and its summary. */
    public static Object[] build(Path dir) {
        String name = dir.getFileName().toString().replace('_', ' '), author = "", desc = "";
        List<Bind> binds = new ArrayList<>();
        Path txt = dir.resolve(TEXT);
        if (Files.isRegularFile(txt)) {
            try {
                for (String raw : Files.readAllLines(txt, StandardCharsets.UTF_8)) {
                    String line = raw;
                    int hash = line.indexOf('#');
                    if (hash >= 0) line = line.substring(0, hash);
                    line = line.trim();
                    int eq = line.indexOf('=');
                    if (line.isEmpty() || eq < 0) continue;
                    String key = line.substring(0, eq).trim(), val = line.substring(eq + 1).trim();
                    switch (key.toLowerCase(Locale.ROOT)) {
                        case "name" -> name = val;
                        case "author" -> author = val;
                        case "description" -> desc = val;
                        default -> {
                            String[] w = val.split("\\s+");
                            float yaw = 0, scale = 1, lift = 0;
                            for (int i = 1; i < w.length; i++) {
                                String[] kv = w[i].split("=", 2);
                                if (kv.length < 2) continue;
                                try {
                                    switch (kv[0].toLowerCase(Locale.ROOT)) {
                                        case "yaw" -> yaw = Float.parseFloat(kv[1]);
                                        case "scale" -> scale = Float.parseFloat(kv[1]);
                                        case "lift" -> lift = Float.parseFloat(kv[1]);
                                        default -> { }
                                    }
                                } catch (NumberFormatException ignored) { }
                            }
                            for (String sprite : key.split(",")) {
                                if (!sprite.isBlank()) binds.add(new Bind(sprite.trim(), w[0].replace('\\', '/'), yaw, scale, lift));
                            }
                        }
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("cannot read " + txt + ": " + e.getMessage());
            }
        }
        String packaged = readPackages(dir, binds);
        if (packaged != null && name.equals(dir.getFileName().toString().replace('_', ' '))) name = packaged;
        // a model file named after a sprite (furniture_seating_indoor_01_4.glb) stands for that sprite
        List<Path> files = packaged != null ? List.of() : modelFiles(dir);
        java.util.Set<String> listed = new java.util.HashSet<>();
        for (Bind b : binds) listed.add(b.sprite.toLowerCase(Locale.ROOT));
        for (Path f : files) {
            String rel = dir.relativize(f).toString().replace('\\', '/');
            String stem = f.getFileName().toString().replaceFirst("\\.[^.]+$", "");
            // a pack.txt line for the same sprite wins (it may turn or size it)
            if (stem.matches(".*_\\d+$") && !listed.contains(stem.toLowerCase(Locale.ROOT))) binds.add(0, new Bind(stem, rel, 0, 1, 0));
        }
        // one model per file, with every sprite that uses it
        Map<String, List<Bind>> byFile = new LinkedHashMap<>();
        for (Bind b : binds) byFile.computeIfAbsent(b.file, k -> new ArrayList<>()).add(b);
        StringBuilder j = new StringBuilder();
        j.append("{\"cairnPack\":1,\"id\":").append(q(idFor(dir))).append(",\"name\":").append(q(name))
                .append(",\"priority\":100,\"models\":{");
        int m = 0, nb = 0;
        for (Map.Entry<String, List<Bind>> e : byFile.entrySet()) {
            if (m > 0) j.append(',');
            String model = "m" + m + "_" + e.getKey().replaceAll("[^A-Za-z0-9_]", "_");
            j.append(q(model)).append(":{\"mesh\":").append(q(e.getKey())).append(",\"bind\":{\"sprites\":[");
            int k = 0;
            for (Bind b : e.getValue()) {
                if (k++ > 0) j.append(',');
                j.append("{\"sprite\":").append(q(b.sprite)).append(",\"yaw\":").append(b.yaw)
                        .append(",\"scale\":").append(b.scale).append(",\"lift\":").append(b.lift);
                if (b.ox != 0f || b.oz != 0f) j.append(",\"ox\":").append(b.ox).append(",\"oz\":").append(b.oz);
                j.append('}');
                nb++;
            }
            j.append("],\"priority\":10}}");
            m++;
        }
        j.append("}}");
        return new Object[]{j.toString(), new Info(idFor(dir), name, author, desc, m, nb)};
    }

    /** The parsed manifest of a simple pack. */
    public static PackManifest parse(Path dir) {
        Object[] r = build(dir);
        return PackParser.parse(dir, (String) r[0]);
    }

    private static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(' ');
            else b.append(c);
        }
        return b.append('"').toString();
    }
}

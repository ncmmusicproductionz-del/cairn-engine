/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.host;

import cairn.asset.pack.PackManifest;
import cairn.asset.pack.PackParser;
import cairn.asset.pack.SimplePack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Your own 3D model packs: folders in {@code Zomboid/cairn/modelpacks/}, the model version of the
 * shaderpacks and texturepacks folders. Drop a pack folder in, then turn it on in the Cairn menu
 * (Packs > Model packs). Each pack is either
 *  - a simple pack: model files (.glb / .gltf / .obj) named after the sprites they replace, and/or a
 *    {@code pack.txt} listing "sprite = models/file.glb yaw=90 scale=1 lift=0" (see SimplePack), or
 *  - a full pack with {@code cairn-pack.json} (docs/PACK_SCHEMA.md: materials, LODs, swap layers).
 * Packs are off until ticked (setting {@code modelPacks}: comma-separated folder names); the ones a
 * mod ships under media/cairn are always on.
 */
public final class ModelPacks {

    private ModelPacks() {}

    public static Path folder() {
        return TexturePacks.userFolder().getParent().resolve("modelpacks");
    }

    /** Every pack folder in the user folder (made with a README the first time). */
    public static List<Path> scan() {
        Path root = folder();
        ensure(root);
        List<Path> out = new ArrayList<>();
        try (var s = Files.list(root)) {
            for (Path d : (Iterable<Path>) s.sorted()::iterator) {
                String n = d.getFileName().toString();
                if (!Files.isDirectory(d) || n.startsWith(".") || n.startsWith("_")) continue;
                out.add(d);
            }
        } catch (IOException ignored) { }
        return out;
    }

    public static boolean enabled(String id) {
        return ("," + CairnSettings.get("modelPacks", "") + ",").contains("," + id + ",");
    }

    /** The manifests of the ticked packs (errors go to the list). */
    public static List<PackManifest> enabledManifests(List<String> errors) {
        List<PackManifest> out = new ArrayList<>();
        for (Path d : scan()) {
            if (!enabled(d.getFileName().toString())) continue;
            try {
                out.add(manifest(d));
            } catch (RuntimeException e) {
                errors.add("model pack " + d.getFileName() + ": " + e.getMessage());
            }
        }
        return out;
    }

    static PackManifest manifest(Path d) {
        if (Files.isRegularFile(d.resolve(PackManifest.FILE_NAME))) return PackParser.parse(d);
        return SimplePack.parse(d);
    }

    /** For the menu: "folder|name|author|description|models|sprites|on|problem" lines. */
    public static String details() {
        StringBuilder b = new StringBuilder();
        for (Path d : scan()) {
            String folderName = d.getFileName().toString();
            String name = folderName.replace('_', ' '), author = "", desc = "", problem = "";
            int models = 0, sprites = 0;
            try {
                if (Files.isRegularFile(d.resolve(PackManifest.FILE_NAME))) {
                    PackManifest m = PackParser.parse(d);
                    name = m.name();
                    models = m.models().size();
                    for (var md : m.models().values()) sprites += md.bindSprites().size();
                    desc = "Full model pack (cairn-pack.json).";
                } else {
                    Object[] r = SimplePack.build(d);
                    SimplePack.Info info = (SimplePack.Info) r[1];
                    name = info.name(); author = info.author(); desc = info.description();
                    models = info.models(); sprites = info.bindings();
                    PackParser.parse(d, (String) r[0]);     // checks the files exist and load
                }
                if (models == 0) problem = "no model files found (.glb, .gltf or .obj)";
            } catch (RuntimeException e) {
                problem = String.valueOf(e.getMessage());
            }
            if (b.length() > 0) b.append('\n');
            b.append(clean(folderName)).append('|').append(clean(name)).append('|').append(clean(author)).append('|')
                    .append(clean(desc)).append('|').append(models).append('|').append(sprites).append('|')
                    .append(enabled(folderName) ? "on" : "").append('|').append(clean(problem));
        }
        return b.toString();
    }

    private static String clean(String s) { return s == null ? "" : s.replace('|', '/').replace('\n', ' '); }

    public static void setEnabled(String folderName, boolean on) {
        List<String> list = new ArrayList<>();
        for (String x : CairnSettings.get("modelPacks", "").split(",")) if (!x.isBlank() && !x.equals(folderName)) list.add(x);
        if (on) list.add(folderName);
        CairnSettings.set("modelPacks", String.join(",", list));
        CairnHost.reloadModelPacks();
    }

    private static boolean made;

    private static void ensure(Path root) {
        if (made) return;
        made = true;
        try {
            Files.createDirectories(root);
            Path readme = root.resolve("README.txt");
            if (!Files.exists(readme)) {
                Files.writeString(readme, """
                        Cairn360 model packs (by AtomicHD - https://www.youtube.com/atomichd)

                        Put each model pack in its own folder here, then hold F7 in game for the Cairn menu >
                        Packs > Model packs > Rescan, and click the pack to turn it on. It changes the 3D view only.

                        The easy way - no code at all:
                          MyModels/
                            models/furniture_seating_indoor_01_4.glb    a model named after a sprite replaces it
                            models/big_chair.obj (+ big_chair.mtl, big_chair.png)
                            pack.txt                                     optional, see below

                        Model files: .glb, .gltf or .obj (with its .mtl and pictures). Blender, Blockbench and
                        MagicaVoxel all export these. Size: 1 unit = 1 floor tile (Blockbench: 16 pixels = 1
                        tile). Y is up, the origin is the middle of the tile on the floor, the front faces +Z
                        (south in the game). Use the Cairn menu > Sprites page or middle-click names to find
                        a sprite's name.

                        pack.txt:
                          name = My Models
                          author = Me
                          description = Better chairs and a new toilet.
                          furniture_seating_indoor_01_5 = models/big_chair.obj  yaw=90  scale=1.1  lift=0
                          fixtures_bathroom_01_* = models/toilet.glb
                        (sprite name, or several separated by commas, or a name ending in * for a whole family;
                         yaw turns it in degrees, scale sizes it, lift raises it in tiles)

                        The full format (materials, levels of detail, swappable materials) is a cairn-pack.json,
                        described in docs/PACK_SCHEMA.md in the mod folder.
                        """, StandardCharsets.UTF_8);
            }
        } catch (IOException | RuntimeException ignored) { }
    }
}

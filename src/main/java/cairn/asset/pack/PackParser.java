/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset.pack;

import cairn.asset.AssetKey;
import cairn.asset.CairnAssetException;
import cairn.asset.def.AlphaMode;
import cairn.asset.def.ColorSpace;
import cairn.asset.def.MaterialDef;
import cairn.asset.def.MeshDef;
import cairn.asset.def.ModelDef;
import cairn.asset.def.TextureChannel;
import cairn.asset.def.TextureDef;
import cairn.asset.def.TextureSource;
import cairn.asset.gltf.GltfLoader;
import cairn.asset.json.Json;
import cairn.asset.json.JsonView;
import cairn.asset.swap.Glob;
import cairn.asset.swap.MaterialOverride;
import cairn.asset.swap.Selector;
import cairn.asset.swap.SwapRule;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Parses one pack folder's cairn-pack.json into a {@link PackManifest}.
 * See docs/PACK_SCHEMA.md for the full schema. Any problem throws
 * {@link JsonView.SchemaException} naming the file and JSON path.
 */
public final class PackParser {

    private static final Set<String> IMAGE_EXT = Set.of("png", "jpg", "jpeg", "bmp", "gif");
    private static final Set<String> MESH_EXT = Set.of("gltf", "glb", "obj");

    private final Path dir;
    private final String source;
    private String packId;

    private final Map<AssetKey, TextureDef> textures = new LinkedHashMap<>();
    private final Map<AssetKey, MaterialDef> materials = new LinkedHashMap<>();
    private final Map<AssetKey, MeshDef> meshes = new LinkedHashMap<>();
    private final Map<AssetKey, ModelDef> models = new LinkedHashMap<>();
    private final Map<Path, GltfLoader.GltfHeader> headers = new HashMap<>();
    private final List<String> warnings = new ArrayList<>();

    private PackParser(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
        this.source = this.dir.getFileName() + "/" + PackManifest.FILE_NAME;
    }

    public static PackManifest parse(Path packDir) {
        return new PackParser(packDir).run(null);
    }

    /** A pack whose manifest text was made in memory (a simple model pack, see SimplePack). */
    public static PackManifest parse(Path packDir, String manifestJson) {
        return new PackParser(packDir).run(manifestJson);
    }

    private PackManifest run(String given) {
        Path file = dir.resolve(PackManifest.FILE_NAME);
        String text = given;
        if (text == null) {
            try {
                text = Files.readString(file);
            } catch (IOException e) {
                throw new CairnAssetException("Cannot read " + file + ": " + e.getMessage(), e);
            }
        }
        JsonView root;
        try {
            root = new JsonView(Json.parse(text), source, "$");
        } catch (Json.JsonException e) {
            throw new CairnAssetException(source + ": invalid JSON: " + e.getMessage(), e);
        }

        int schema = root.get("cairnPack").asInt();
        if (schema != PackManifest.SCHEMA_VERSION) {
            throw root.get("cairnPack").fail("unsupported schema version " + schema + " (this Cairn reads " + PackManifest.SCHEMA_VERSION + ")");
        }
        JsonView idNode = root.get("id");
        packId = idNode.asString();
        if (!packId.matches("[a-z0-9_\\-]{2,48}")) {
            throw idNode.fail("pack id must be 2-48 chars of lowercase letters, digits, '_' or '-'");
        }
        String name = root.optString("name", packId);
        String version = root.optString("version", "0.0.0");
        int priority = root.optInt("priority", 0);
        List<String> requires = root.has("requires") ? root.get("requires").asStrings() : List.of();
        if (requires.contains(packId)) throw root.get("requires").fail("pack cannot require itself");

        JsonView tex = root.opt("textures");
        if (tex != null) for (String k : tex.keys()) parseTexture(k, tex.get(k));

        JsonView mats = root.opt("materials");
        if (mats != null) for (String k : mats.keys()) parseMaterial(k, mats.get(k));

        JsonView mdl = root.opt("models");
        if (mdl != null) for (String k : mdl.keys()) parseModel(k, mdl.get(k));

        List<PackManifest.LayerDecl> layers = new ArrayList<>();
        JsonView sl = root.opt("swapLayers");
        if (sl != null) for (String k : sl.keys()) layers.add(parseLayer(k, sl.get(k)));

        return new PackManifest(packId, name, version, priority, List.copyOf(requires), dir,
                Map.copyOf(textures), Map.copyOf(materials), Map.copyOf(meshes), Map.copyOf(models),
                List.copyOf(layers), List.copyOf(warnings));
    }

    // ------------------------------------------------------------------ textures

    private void parseTexture(String name, JsonView v) {
        AssetKey key = localKey(name, v);
        String file;
        ColorSpace cs = ColorSpace.SRGB;
        boolean mips = true;
        TextureDef.Wrap wrap = TextureDef.Wrap.REPEAT;
        TextureDef.Filter filter = TextureDef.Filter.LINEAR;
        if (v.isString()) {
            file = v.asString();
        } else {
            file = v.get("file").asString();
            cs = v.optEnum("colorSpace", ColorSpace.class, cs);
            mips = v.optBool("mipmaps", true);
            wrap = v.optEnum("wrap", TextureDef.Wrap.class, wrap);
            filter = v.optEnum("filter", TextureDef.Filter.class, filter);
        }
        Path p = packFile(file, v, IMAGE_EXT);
        textures.put(key, new TextureDef(key, new TextureSource.File(p), cs, mips, wrap, filter));
    }

    /**
     * A texture reference in a material/swap: a declared texture name ("sofa_red"),
     * another pack's texture ("otherpack:sofa_red"), or an inline image path
     * ("textures/sofa_red.png") which is declared implicitly with the channel's color space.
     */
    private AssetKey textureRef(JsonView v, TextureChannel channel) {
        String ref = v.asString();
        if (hasExt(ref, IMAGE_EXT) && ref.indexOf(':') < 0) {
            Path p = packFile(ref, v, IMAGE_EXT);
            AssetKey key = AssetKey.of(packId, normalizeRel(ref));
            TextureDef existing = textures.get(key);
            if (existing == null) {
                textures.put(key, new TextureDef(key, new TextureSource.File(p), channel.defaultColorSpace, true,
                        TextureDef.Wrap.REPEAT, TextureDef.Filter.LINEAR));
            } else if (existing.colorSpace() != channel.defaultColorSpace && existing.source() instanceof TextureSource.File) {
                warnings.add(v.source() + " " + v.path() + ": image " + ref + " is used as both sRGB and linear data; "
                        + "declare it under \"textures\" with an explicit colorSpace");
            }
            return key;
        }
        return refKey(ref, v);
    }

    // ------------------------------------------------------------------ materials

    private void parseMaterial(String name, JsonView v) {
        AssetKey key = localKey(name, v);
        materials.put(key, readMaterialBody(key, v, MaterialDef.defaults(key)));
    }

    private MaterialDef readMaterialBody(AssetKey key, JsonView v, MaterialDef base) {
        AssetKey[] tex = base.textures();
        JsonView orm = v.opt("orm");
        if (orm != null) {
            AssetKey k = textureRef(orm, TextureChannel.METAL_ROUGH);
            tex[TextureChannel.METAL_ROUGH.ordinal()] = k;
            tex[TextureChannel.OCCLUSION.ordinal()] = k;
        }
        for (TextureChannel c : TextureChannel.values()) {
            JsonView t = v.opt(c.jsonName);
            if (t != null) tex[c.ordinal()] = textureRef(t, c);
        }
        for (String k : v.keys()) {
            if (!MATERIAL_KEYS.contains(k)) warnings.add(v.source() + " " + v.path() + ": unknown material field \"" + k + "\"");
        }
        return new MaterialDef(key,
                v.optFloats("baseColor", base.baseColor()),
                clamp01(v.optFloat("metallic", base.metallic())),
                clamp01(v.optFloat("roughness", base.roughness())),
                v.optFloats("emissiveColor", base.emissive()),
                Math.max(0, v.optFloat("emissiveStrength", base.emissiveStrength())),
                v.optFloat("normalScale", base.normalScale()),
                clamp01(v.optFloat("occlusionStrength", base.occlusionStrength())),
                v.optEnum("alpha", AlphaMode.class, base.alphaMode()),
                clamp01(v.optFloat("alphaCutoff", base.alphaCutoff())),
                v.optBool("doubleSided", base.doubleSided()),
                tex);
    }

    private static final Set<String> MATERIAL_KEYS = Set.of("albedo", "normal", "metalRough", "occlusion", "emissive", "orm",
            "baseColor", "metallic", "roughness", "emissiveColor", "emissiveStrength", "normalScale",
            "occlusionStrength", "alpha", "alphaCutoff", "doubleSided", "comment");

    // ------------------------------------------------------------------ meshes & models

    private MeshDef meshFor(String file, JsonView at) {
        Path p = packFile(file, at, MESH_EXT);
        AssetKey key = AssetKey.of(packId, normalizeRel(file));
        MeshDef existing = meshes.get(key);
        if (existing != null) return existing;
        if (cairn.asset.gltf.ObjLoader.isObj(p)) return objMesh(key, p, at, file);
        GltfLoader.GltfHeader h;
        try {
            h = headers.computeIfAbsent(p, GltfLoader::readHeader);
        } catch (RuntimeException e) {
            throw at.fail("cannot read model " + file + ": " + e.getMessage());
        }
        if (h.slots().isEmpty()) throw at.fail(file + " has no triangle meshes in its default scene");
        MeshDef md = new MeshDef(key, p, h.slots());
        meshes.put(key, md);
        // Declare the glTF's own materials/images so models work with no material JSON at all.
        for (GltfLoader.GltfMaterial gm : h.slotMaterials()) declareGltfMaterial(key, p, gm);
        return md;
    }

    /** A Wavefront .obj: its .mtl materials become the slots' materials (colour, picture, see-through). */
    private MeshDef objMesh(AssetKey key, Path p, JsonView at, String file) {
        cairn.asset.gltf.ObjLoader.ObjHeader h;
        try {
            h = cairn.asset.gltf.ObjLoader.readHeader(p);
        } catch (RuntimeException e) {
            throw at.fail("cannot read model " + file + ": " + e.getMessage());
        }
        if (h.slots().isEmpty()) throw at.fail(file + " has no faces");
        MeshDef md = new MeshDef(key, p, h.slots());
        meshes.put(key, md);
        for (cairn.asset.gltf.ObjLoader.ObjMaterial om : h.materials()) {
            AssetKey matKey = gltfMaterialKey(key, om.name());
            if (materials.containsKey(matKey)) continue;
            AssetKey[] tex = new AssetKey[TextureChannel.COUNT];
            if (om.texture() != null) {
                // keyed by the picture file, so models sharing a texture load it once
                Path tp = om.texture().toAbsolutePath().normalize();
                String rel = tp.startsWith(dir) ? dir.relativize(tp).toString().replace('\\', '/') : tp.getFileName().toString();
                AssetKey tk = AssetKey.of(packId, "file/" + rel);
                textures.putIfAbsent(tk, new TextureDef(tk, new TextureSource.File(om.texture()), ColorSpace.SRGB, true,
                        TextureDef.Wrap.REPEAT, TextureDef.Filter.LINEAR));
                tex[TextureChannel.ALBEDO.ordinal()] = tk;
            }
            float[] c = om.color();
            float[] base = {(float) Math.pow(c[0], 2.2), (float) Math.pow(c[1], 2.2), (float) Math.pow(c[2], 2.2), om.opacity()};
            // cut-outs (leaves, fences, Blockbench planes) are common in OBJ exports: alpha mask, both sides
            materials.put(matKey, new MaterialDef(matKey, base, 0f, 0.8f, new float[]{0, 0, 0}, 1f, 1f, 1f,
                    cairn.asset.def.AlphaMode.MASK, 0.5f, true, tex));
        }
        return md;
    }

    private void declareGltfMaterial(AssetKey meshKey, Path file, GltfLoader.GltfMaterial gm) {
        AssetKey matKey = gltfMaterialKey(meshKey, gm.slotName());
        if (materials.containsKey(matKey)) return;
        AssetKey[] tex = new AssetKey[TextureChannel.COUNT];
        tex[TextureChannel.ALBEDO.ordinal()] = gltfImage(meshKey, file, gm.albedoImage(), ColorSpace.SRGB, gm);
        tex[TextureChannel.METAL_ROUGH.ordinal()] = gltfImage(meshKey, file, gm.metalRoughImage(), ColorSpace.LINEAR, gm);
        tex[TextureChannel.NORMAL.ordinal()] = gltfImage(meshKey, file, gm.normalImage(), ColorSpace.LINEAR, gm);
        tex[TextureChannel.OCCLUSION.ordinal()] = gltfImage(meshKey, file, gm.occlusionImage(), ColorSpace.LINEAR, gm);
        tex[TextureChannel.EMISSIVE.ordinal()] = gltfImage(meshKey, file, gm.emissiveImage(), ColorSpace.SRGB, gm);
        materials.put(matKey, new MaterialDef(matKey, gm.baseColor(), gm.metallic(), gm.roughness(), gm.emissive(),
                gm.emissiveStrength(), gm.normalScale(), gm.occlusionStrength(), gm.alphaMode(), gm.alphaCutoff(),
                gm.doubleSided(), tex));
    }

    private AssetKey gltfImage(AssetKey meshKey, Path file, int image, ColorSpace cs, GltfLoader.GltfMaterial gm) {
        if (image < 0) return null;
        AssetKey key = AssetKey.of(packId, meshKey.name() + "#image" + image);
        textures.putIfAbsent(key, new TextureDef(key, new TextureSource.GltfImage(file, image), cs, true, gm.wrap(), gm.filter()));
        return key;
    }

    /** Key of the material auto-declared from a glTF material: "pack:models/sofa.glb#Fabric". */
    public static AssetKey gltfMaterialKey(AssetKey meshKey, String slot) {
        return AssetKey.of(meshKey.pack(), meshKey.name() + "#" + slot);
    }

    private void parseModel(String name, JsonView v) {
        AssetKey key = localKey(name, v);

        // LOD chain: either "mesh": "file.glb" or "lods": [{ "mesh": ..., "maxDistance": ... }]
        List<MeshDef> lodMeshes = new ArrayList<>();
        List<Float> lodDist = new ArrayList<>();
        if (v.has("lods")) {
            if (v.has("mesh")) throw v.fail("use either \"mesh\" or \"lods\", not both");
            float prev = 0;
            for (JsonView l : v.get("lods").items()) {
                lodMeshes.add(meshFor(l.get("mesh").asString(), l.get("mesh")));
                float d = l.optFloat("maxDistance", Float.POSITIVE_INFINITY);
                if (d <= prev) throw l.fail("maxDistance must increase along the LOD chain");
                prev = d;
                lodDist.add(d);
            }
            if (lodMeshes.isEmpty()) throw v.get("lods").fail("needs at least one LOD");
        } else {
            lodMeshes.add(meshFor(v.get("mesh").asString(), v.get("mesh")));
            lodDist.add(v.optFloat("maxDistance", Float.POSITIVE_INFINITY));
        }

        List<String> slots = lodMeshes.get(0).slotNames();
        List<ModelDef.LodLevel> lods = new ArrayList<>();
        for (int i = 0; i < lodMeshes.size(); i++) {
            MeshDef m = lodMeshes.get(i);
            int[] remap = new int[m.slotNames().size()];
            for (int s = 0; s < remap.length; s++) {
                int idx = slots.indexOf(m.slotNames().get(s));
                if (idx < 0) {
                    throw v.fail("LOD " + i + " (" + m.key().name() + ") has material \"" + m.slotNames().get(s)
                            + "\" which LOD 0 doesn't have. LOD 0 slots: " + slots);
                }
                remap[s] = idx;
            }
            lods.add(new ModelDef.LodLevel(m.key(), lodDist.get(i), remap));
        }

        // Default material per slot: the glTF's own material unless overridden in "materials".
        AssetKey[] defaults = new AssetKey[slots.size()];
        for (int s = 0; s < defaults.length; s++) defaults[s] = gltfMaterialKey(lodMeshes.get(0).key(), slots.get(s));
        JsonView mm = v.opt("materials");
        if (mm != null) {
            for (String slot : mm.keys()) {
                AssetKey mat = materialRef(mm.get(slot));
                if (SwapRule.ALL_SLOTS.equals(slot)) {
                    java.util.Arrays.fill(defaults, mat);
                    continue;
                }
                int idx = slots.indexOf(slot);
                if (idx < 0) throw mm.get(slot).fail("model has no slot \"" + slot + "\". Slots: " + slots);
                defaults[idx] = mat;
            }
        }

        List<String> tags = v.has("tags") ? v.get("tags").asStrings() : List.of();
        List<ModelDef.SpriteBind> bind = new ArrayList<>();
        int bindPriority = 0;
        JsonView b = v.opt("bind");
        if (b != null) {
            float defaultYaw = b.optFloat("yaw", 0f);
            float defaultScale = b.optFloat("scale", 1f), defaultLift = b.optFloat("lift", 0f);
            for (JsonView s : b.get("sprites").items()) {
                // "sprite_name" or { "sprite": "sprite_name", "yaw": 90, "scale": 1.2, "lift": 0.5 }
                String pat = s.isString() ? s.asString() : s.get("sprite").asString();
                float yaw = s.isString() ? defaultYaw : s.optFloat("yaw", defaultYaw);
                float scale = s.isString() ? defaultScale : s.optFloat("scale", defaultScale);
                float lift = s.isString() ? defaultLift : s.optFloat("lift", defaultLift);
                float ox = s.isString() ? 0f : s.optFloat("ox", 0f), oz = s.isString() ? 0f : s.optFloat("oz", 0f);
                if (!(scale > 0.01f && scale < 100f)) throw s.fail("scale must be between 0.01 and 100");
                try { Glob.of(pat); } catch (IllegalArgumentException e) { throw s.fail(e.getMessage()); }
                bind.add(new ModelDef.SpriteBind(pat, yaw, scale, lift, ox, oz));
            }
            bindPriority = b.optInt("priority", 0);
        }
        models.put(key, new ModelDef(key, lods, slots, defaults, tags, bind, bindPriority));
    }

    /** A material reference: name, "pack:name", or an inline material object (declared as "<model>/<path>"). */
    private AssetKey materialRef(JsonView v) {
        if (v.isObject()) {
            AssetKey key = AssetKey.of(packId, "inline" + v.path().substring(1).replace('[', '/').replace("]", ""));
            materials.put(key, readMaterialBody(key, v, MaterialDef.defaults(key)));
            return key;
        }
        return refKey(v.asString(), v);
    }

    // ------------------------------------------------------------------ swap layers

    private PackManifest.LayerDecl parseLayer(String name, JsonView v) {
        if (!name.matches("[a-zA-Z0-9_\\-]+")) throw v.fail("layer name may only contain letters, digits, '_' and '-'");
        List<SwapRule> rules = new ArrayList<>();
        for (JsonView r : v.get("rules").items()) rules.add(parseRule(r));
        return new PackManifest.LayerDecl(packId + ":" + name, v.optInt("priority", 100), v.optBool("enabled", true), rules);
    }

    private SwapRule parseRule(JsonView r) {
        JsonView s = r.get("select");
        Selector sel = Selector.ALL;
        if (s.has("model")) sel = sel.andModel(refKey(s.get("model").asString(), s.get("model")));
        if (s.has("sprite")) sel = sel.andSprite(s.get("sprite").asString());
        if (s.has("tag")) sel = sel.andTag(s.get("tag").asString());
        for (String k : s.keys()) {
            if (!Set.of("model", "sprite", "tag").contains(k)) throw s.fail("unknown selector field \"" + k + "\" (model, sprite, tag)");
        }

        MaterialOverride.Builder b = MaterialOverride.builder();
        if (r.has("material")) b.material(materialRef(r.get("material")));
        JsonView t = r.opt("textures");
        if (t != null) {
            for (String ch : t.keys()) {
                if (ch.equals("orm")) {
                    AssetKey k = textureRef(t.get(ch), TextureChannel.METAL_ROUGH);
                    b.texture(TextureChannel.METAL_ROUGH, k).texture(TextureChannel.OCCLUSION, k);
                    continue;
                }
                TextureChannel c = TextureChannel.fromJson(ch);
                if (c == null) throw t.get(ch).fail("unknown texture channel (albedo, normal, metalRough, occlusion, emissive, orm)");
                b.texture(c, textureRef(t.get(ch), c));
            }
        }
        JsonView f = r.opt("factors");
        if (f != null) {
            if (f.has("baseColor")) { float[] c = f.get("baseColor").asFloats(4); b.baseColor(c[0], c[1], c[2], c[3]); }
            if (f.has("metallic")) b.metallic(f.get("metallic").asFloat());
            if (f.has("roughness")) b.roughness(f.get("roughness").asFloat());
            if (f.has("emissiveColor")) { float[] c = f.get("emissiveColor").asFloats(3); b.emissive(c[0], c[1], c[2]); }
            if (f.has("emissiveStrength")) b.emissiveStrength(f.get("emissiveStrength").asFloat());
        }
        MaterialOverride ov = b.build();
        if (ov.isEmpty()) throw r.fail("rule changes nothing: add \"material\", \"textures\" or \"factors\"");
        return new SwapRule(sel, r.optString("slot", SwapRule.ALL_SLOTS), ov);
    }

    // ------------------------------------------------------------------ helpers

    private AssetKey localKey(String name, JsonView at) {
        if (name.indexOf(':') >= 0) throw at.fail("declared names can't contain ':' (they belong to this pack)");
        try {
            return AssetKey.of(packId, name);
        } catch (IllegalArgumentException e) {
            throw at.fail(e.getMessage());
        }
    }

    private AssetKey refKey(String ref, JsonView at) {
        try {
            return AssetKey.resolve(ref, packId);
        } catch (IllegalArgumentException e) {
            throw at.fail(e.getMessage());
        }
    }

    private Path packFile(String rel, JsonView at, Set<String> exts) {
        if (!hasExt(rel, exts)) throw at.fail("expected a file ending in one of " + exts + ", got \"" + rel + "\"");
        Path p = dir.resolve(rel).normalize();
        if (!p.startsWith(dir)) throw at.fail("path escapes the pack folder: " + rel);
        if (!Files.isRegularFile(p)) throw at.fail("file not found: " + rel);
        return p;
    }

    private static String normalizeRel(String rel) {
        return rel.replace('\\', '/').replaceAll("^\\./", "");
    }

    private static boolean hasExt(String s, Set<String> exts) {
        int dot = s.lastIndexOf('.');
        return dot > 0 && exts.contains(s.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static float clamp01(float v) { return Math.max(0f, Math.min(1f, v)); }
}

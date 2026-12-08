/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn.asset;

import cairn.asset.data.TextureData;
import cairn.asset.def.MaterialDef;
import cairn.asset.def.MeshDef;
import cairn.asset.def.ModelDef;
import cairn.asset.def.TextureChannel;
import cairn.asset.def.TextureDef;
import cairn.asset.def.TextureSource;
import cairn.asset.pack.PackManifest;
import cairn.asset.stream.ResourceStreamer;
import cairn.asset.swap.Glob;
import cairn.asset.swap.MaterialOverride;
import cairn.asset.swap.SwapRule;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central asset registry: owns every declared texture, mesh, material and model, and the
 * streamer that brings textures/meshes onto the GPU.
 *
 * Threading: lookups ({@code texture(key)}, {@code materialDef(key)}, ...) are safe from any
 * thread. Everything that changes state (install, acquire/release, update) is render-thread only.
 */
public final class AssetRegistry implements AutoCloseable {

    public static final String BUILTIN_PACK = "cairn";
    public static final AssetKey MISSING_TEXTURE = AssetKey.of(BUILTIN_PACK, "missing_texture");
    public static final AssetKey MISSING_MATERIAL = AssetKey.of(BUILTIN_PACK, "missing_material");

    private final GpuBackend gpu;
    private final ResourceStreamer streamer;
    private final Map<AssetKey, MaterialDef> materials = new ConcurrentHashMap<>();
    private final Map<AssetKey, ModelDef> models = new ConcurrentHashMap<>();
    private final Map<AssetKey, String> origin = new ConcurrentHashMap<>(); // key -> pack id (or "api")
    private final List<Binding> bindings = new ArrayList<>();
    private final Map<String, SpriteModel> bindingCache = new ConcurrentHashMap<>();
    /** Exact sprite names straight to their best binding (packs can bind thousands of sprites). */
    private final Map<String, Binding> exactBindings = new HashMap<>();
    private final EnumMap<TextureChannel.Fallback, Object> fallbacks = new EnumMap<>(TextureChannel.Fallback.class);
    private final List<PackManifest> installed = new ArrayList<>();
    private long frame;

    private record Binding(Glob pattern, AssetKey model, float yaw, float scale, float lift, float ox, float oz, int priority, int order) {}

    /** Result of a sprite lookup: which model, rotated how. */
    public record SpriteModel(AssetKey model, float yaw, float scale, float lift, float ox, float oz) {
        public SpriteModel(AssetKey model, float yaw) { this(model, yaw, 1f, 0f, 0f, 0f); }
        public SpriteModel(AssetKey model, float yaw, float scale, float lift) { this(model, yaw, scale, lift, 0f, 0f); }
    }

    public AssetRegistry(GpuBackend gpu, AssetConfig config) {
        this.gpu = gpu;
        this.streamer = new ResourceStreamer(gpu, config);
        declareBuiltins();
    }

    public ResourceStreamer streamer() { return streamer; }

    // ================================================================== installation

    /** Result of installing packs. Swap layers are handed to the SwapService by the caller. */
    public record InstallReport(List<String> errors, List<String> warnings, List<PackManifest.LayerDecl> swapLayers) {}

    /**
     * Installs packs in the given order (use {@link cairn.asset.pack.PackDiscovery} to get a
     * dependency-sorted list). Broken references are reported and replaced with safe
     * fallbacks so one bad pack never breaks rendering.
     */
    public InstallReport install(List<PackManifest> packs) {
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        List<PackManifest.LayerDecl> layers = new ArrayList<>();

        // Pass 1: declare everything so cross-pack references can resolve.
        for (PackManifest p : packs) {
            for (TextureDef t : p.textures().values()) declareTexture(t, p.id(), errors);
            for (MeshDef m : p.meshes().values()) declareMesh(m, p.id(), errors);
            for (MaterialDef m : p.materials().values()) putDef(materials, m.key(), m, p.id(), errors);
            for (ModelDef m : p.models().values()) putDef(models, m.key(), m, p.id(), errors);
            installed.add(p);
        }

        // Pass 2: validate references, patching broken ones with fallbacks.
        for (PackManifest p : packs) {
            for (MaterialDef m : p.materials().values()) {
                MaterialDef fixed = checkMaterial(m, p, errors, warnings);
                if (fixed != m) materials.put(m.key(), fixed);
            }
            for (ModelDef m : p.models().values()) {
                ModelDef fixed = checkModel(m, p, errors, warnings);
                if (fixed != m) models.put(m.key(), fixed);
            }
            for (PackManifest.LayerDecl l : p.swapLayers()) {
                List<SwapRule> ok = new ArrayList<>();
                for (SwapRule r : l.rules()) {
                    String problem = checkRule(r, p, warnings);
                    if (problem == null) ok.add(r);
                    else errors.add("Pack \"" + p.id() + "\" layer \"" + l.id() + "\": dropped rule " + r.selector() + ": " + problem);
                }
                layers.add(new PackManifest.LayerDecl(l.id(), l.priority(), l.enabled(), List.copyOf(ok)));
            }
        }
        rebuildBindings();
        return new InstallReport(errors, warnings, layers);
    }

    /** Removes every pack-declared asset (e.g. on world unload or a full pack reload). Built-ins stay. */
    public void uninstallAll() {
        for (Map.Entry<AssetKey, String> e : List.copyOf(origin.entrySet())) {
            if (e.getValue().equals(BUILTIN_PACK)) continue;
            AssetKey k = e.getKey();
            Handle<TextureDef> t = streamer.find(AssetKind.TEXTURE, k);
            if (t != null) streamer.undeclare(t);
            Handle<MeshDef> m = streamer.find(AssetKind.MESH, k);
            if (m != null) streamer.undeclare(m);
            materials.remove(k);
            models.remove(k);
            origin.remove(k);
        }
        installed.clear();
        rebuildBindings();
    }

    public List<PackManifest> installedPacks() { return List.copyOf(installed); }

    // ================================================================== runtime registration (API)

    /** Registers an image file at runtime (e.g. from another mod's Lua). Owner is shown in errors. */
    public Handle<TextureDef> registerTextureFile(AssetKey key, Path file, boolean srgb, String owner) {
        if (!Files.isRegularFile(file)) throw new CairnAssetException("Texture file not found: " + file);
        TextureDef def = new TextureDef(key, new TextureSource.File(file),
                srgb ? cairn.asset.def.ColorSpace.SRGB : cairn.asset.def.ColorSpace.LINEAR, true,
                TextureDef.Wrap.REPEAT, TextureDef.Filter.LINEAR);
        return registerTexture(def, owner);
    }

    public Handle<TextureDef> registerTexture(TextureDef def, String owner) {
        if (texture(def.key()) != null) throw new CairnAssetException("Asset already exists: " + def.key());
        origin.put(def.key(), owner);
        return streamer.declare(AssetKind.TEXTURE, def.key(), def);
    }

    public void registerMaterial(MaterialDef def, String owner) {
        if (materials.containsKey(def.key())) throw new CairnAssetException("Asset already exists: " + def.key());
        for (TextureChannel c : TextureChannel.values()) {
            AssetKey t = def.texture(c);
            if (t != null && texture(t) == null) throw new CairnAssetException("Material " + def.key() + " uses unknown texture " + t);
        }
        origin.put(def.key(), owner);
        materials.put(def.key(), def);
    }

    // ================================================================== lookups (any thread)

    public Handle<TextureDef> texture(AssetKey key) { return streamer.find(AssetKind.TEXTURE, key); }
    public Handle<MeshDef> mesh(AssetKey key) { return streamer.find(AssetKind.MESH, key); }
    public MaterialDef materialDef(AssetKey key) { return materials.get(key); }
    public ModelDef modelDef(AssetKey key) { return models.get(key); }
    public boolean exists(AssetKey key) { return origin.containsKey(key); }

    /**
     * Which model renders a host sprite. Exact patterns beat wildcards; then higher
     * bind priority wins; then the later-installed pack wins. Null = no 3D model (sprite stays 2D).
     */
    public AssetKey modelForSprite(String sprite) {
        SpriteModel m = spriteModel(sprite);
        return m == null ? null : m.model();
    }

    /** Like {@link #modelForSprite} but also returns the binding's yaw. Safe from any thread. */
    public SpriteModel spriteModel(String sprite) {
        if (sprite == null) return null;
        SpriteModel hit = bindingCache.get(sprite);
        if (hit != null) return hit == NO_MODEL ? null : hit;
        SpriteModel found = null;
        synchronized (bindings) {
            Binding ex = exactBindings.get(sprite);
            if (ex != null) found = new SpriteModel(ex.model, ex.yaw, ex.scale, ex.lift, ex.ox, ex.oz);
            else for (Binding b : bindings) {
                if (b.pattern.isExact()) continue;
                if (b.pattern.matches(sprite)) { found = new SpriteModel(b.model, b.yaw, b.scale, b.lift, b.ox, b.oz); break; }
            }
        }
        bindingCache.put(sprite, found == null ? NO_MODEL : found);
        return found;
    }

    private static final SpriteModel NO_MODEL = new SpriteModel(AssetKey.of(BUILTIN_PACK, "no_model"), 0f);

    // ================================================================== streaming (render thread)

    public void acquireTexture(Handle<TextureDef> h, int priority) { if (h != null) streamer.acquire(h, priority); }
    public void releaseTexture(Handle<TextureDef> h) { if (h != null) streamer.release(h); }
    public void acquireMesh(Handle<MeshDef> h, int priority) { if (h != null) streamer.acquire(h, priority); }
    public void releaseMesh(Handle<MeshDef> h) { if (h != null) streamer.release(h); }

    public LoadState state(Handle<?> h) { return streamer.state(h); }

    /**
     * The GPU texture to bind for a channel: the real texture when resident, otherwise the
     * channel's neutral fallback (so swaps never show a hole while the new texture streams in).
     * A texture that failed to load shows the magenta checker on the albedo channel.
     */
    public Object textureBinding(Handle<TextureDef> h, TextureChannel channel) {
        ensureFallbacks();
        if (h != null) {
            Object g = streamer.gpu(h);
            if (g != null) return g;
            if (channel == TextureChannel.ALBEDO && streamer.state(h) == LoadState.FAILED) {
                return fallbacks.get(TextureChannel.Fallback.MISSING);
            }
        }
        return fallbacks.get(channel.fallback);
    }

    public Object meshBinding(Handle<MeshDef> h) { return h == null ? null : streamer.gpu(h); }

    public ResourceStreamer.MeshInfo meshInfo(Handle<MeshDef> h) { return streamer.meshInfo(h); }

    /** Call once per frame on the render thread, before the scene is drawn. */
    public void update() {
        ensureFallbacks();
        streamer.update(++frame);
    }

    public long frame() { return frame; }

    @Override public void close() {
        streamer.close();
        for (Object f : fallbacks.values()) gpu.destroy(f);
        fallbacks.clear();
    }

    // ================================================================== internals

    private void declareBuiltins() {
        origin.put(MISSING_TEXTURE, BUILTIN_PACK);
        streamer.declare(AssetKind.TEXTURE, MISSING_TEXTURE, new TextureDef(MISSING_TEXTURE,
                new TextureSource.Generated("missing", TextureData::missing), cairn.asset.def.ColorSpace.SRGB, false,
                TextureDef.Wrap.REPEAT, TextureDef.Filter.NEAREST));
        AssetKey[] tex = new AssetKey[TextureChannel.COUNT];
        tex[TextureChannel.ALBEDO.ordinal()] = MISSING_TEXTURE;
        origin.put(MISSING_MATERIAL, BUILTIN_PACK);
        MaterialDef d = MaterialDef.defaults(MISSING_MATERIAL);
        materials.put(MISSING_MATERIAL, new MaterialDef(MISSING_MATERIAL, d.baseColor(), 0f, 1f, d.emissive(), 1f, 1f, 1f,
                d.alphaMode(), 0.5f, false, tex));
    }

    private void ensureFallbacks() {
        if (!fallbacks.isEmpty()) return;
        fallbacks.put(TextureChannel.Fallback.WHITE, gpu.createTexture(TextureData.solid(255, 255, 255, 255), null));
        fallbacks.put(TextureChannel.Fallback.BLACK, gpu.createTexture(TextureData.solid(0, 0, 0, 255), null));
        fallbacks.put(TextureChannel.Fallback.FLAT_NORMAL, gpu.createTexture(TextureData.solid(128, 128, 255, 255), null));
        fallbacks.put(TextureChannel.Fallback.MISSING, gpu.createTexture(TextureData.missing(), null));
    }

    private void declareTexture(TextureDef t, String pack, List<String> errors) {
        if (texture(t.key()) != null) { errors.add("Duplicate texture " + t.key() + " in pack " + pack); return; }
        origin.put(t.key(), pack);
        streamer.declare(AssetKind.TEXTURE, t.key(), t);
    }

    private void declareMesh(MeshDef m, String pack, List<String> errors) {
        if (streamer.find(AssetKind.MESH, m.key()) != null) { errors.add("Duplicate mesh " + m.key() + " in pack " + pack); return; }
        origin.putIfAbsent(m.key(), pack);
        streamer.declare(AssetKind.MESH, m.key(), m);
    }

    private <T> void putDef(Map<AssetKey, T> map, AssetKey key, T def, String pack, List<String> errors) {
        if (map.containsKey(key)) { errors.add("Duplicate asset " + key + " in pack " + pack); return; }
        origin.put(key, pack);
        map.put(key, def);
    }

    private MaterialDef checkMaterial(MaterialDef m, PackManifest p, List<String> errors, List<String> warnings) {
        AssetKey[] tex = m.textures();
        boolean changed = false;
        for (TextureChannel c : TextureChannel.values()) {
            AssetKey t = tex[c.ordinal()];
            if (t == null) continue;
            if (texture(t) == null) {
                errors.add("Material " + m.key() + ": " + c.jsonName + " texture " + t + " doesn't exist");
                tex[c.ordinal()] = c == TextureChannel.ALBEDO ? MISSING_TEXTURE : null;
                changed = true;
            } else {
                crossPackCheck(t, p, "material " + m.key(), warnings);
            }
        }
        if (!changed) return m;
        return new MaterialDef(m.key(), m.baseColor(), m.metallic(), m.roughness(), m.emissive(), m.emissiveStrength(),
                m.normalScale(), m.occlusionStrength(), m.alphaMode(), m.alphaCutoff(), m.doubleSided(), tex);
    }

    private ModelDef checkModel(ModelDef m, PackManifest p, List<String> errors, List<String> warnings) {
        AssetKey[] mats = m.defaultMaterials();
        boolean changed = false;
        for (int i = 0; i < mats.length; i++) {
            if (materials.containsKey(mats[i])) { crossPackCheck(mats[i], p, "model " + m.key(), warnings); continue; }
            errors.add("Model " + m.key() + " slot \"" + m.slots().get(i) + "\": material " + mats[i] + " doesn't exist");
            mats[i] = MISSING_MATERIAL;
            changed = true;
        }
        if (!changed) return m;
        return new ModelDef(m.key(), m.lods(), m.slots(), mats, m.tags(), m.bindSprites(), m.bindPriority());
    }

    /** @return null if the rule is valid, else the reason it must be dropped */
    private String checkRule(SwapRule r, PackManifest p, List<String> warnings) {
        AssetKey model = r.selector().model();
        if (model != null) {
            ModelDef md = models.get(model);
            if (md == null) return "selector model " + model + " doesn't exist";
            if (!r.allSlots() && md.slotIndex(r.slot()) < 0) return "model " + model + " has no slot \"" + r.slot() + "\" (slots: " + md.slots() + ")";
        }
        MaterialOverride o = r.override();
        if (o.material() != null) {
            if (!materials.containsKey(o.material())) return "material " + o.material() + " doesn't exist";
            crossPackCheck(o.material(), p, "swap rule", warnings);
        }
        for (TextureChannel c : TextureChannel.values()) {
            AssetKey t = o.texture(c);
            if (t == null) continue;
            if (texture(t) == null) return c.jsonName + " texture " + t + " doesn't exist";
            crossPackCheck(t, p, "swap rule", warnings);
        }
        return null;
    }

    private void crossPackCheck(AssetKey ref, PackManifest p, String where, List<String> warnings) {
        String owner = origin.get(ref);
        if (owner == null || owner.equals(p.id()) || owner.equals(BUILTIN_PACK)) return;
        if (!p.requires().contains(owner)) {
            warnings.add("Pack \"" + p.id() + "\" " + where + " uses " + ref + " from pack \"" + owner
                    + "\" without listing it in \"requires\"; load order isn't guaranteed");
        }
    }

    private void rebuildBindings() {
        synchronized (bindings) {
            bindings.clear();
            int order = 0;
            Map<String, Integer> packOrder = new HashMap<>();
            for (PackManifest p : installed) packOrder.put(p.id(), order++);
            for (ModelDef m : models.values()) {
                int po = packOrder.getOrDefault(m.key().pack(), -1);
                for (ModelDef.SpriteBind s : m.bindSprites()) bindings.add(new Binding(Glob.of(s.pattern()), m.key(), s.yaw(), s.scale(), s.lift(), s.ox(), s.oz(), m.bindPriority(), po));
            }
            bindings.sort(Comparator
                    .comparing((Binding b) -> !b.pattern.isExact())           // exact first
                    .thenComparing(b -> -b.priority)                           // then higher priority
                    .thenComparing(b -> -b.order)                              // then later pack
                    .thenComparing(b -> b.model.toString()));                  // deterministic
            exactBindings.clear();
            for (Binding b : bindings) if (b.pattern.isExact()) exactBindings.putIfAbsent(b.pattern.pattern(), b);
        }
        bindingCache.clear();
    }
}
